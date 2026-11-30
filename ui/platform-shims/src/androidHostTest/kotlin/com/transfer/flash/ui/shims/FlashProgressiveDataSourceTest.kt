package com.transfer.flash.ui.shims

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Task 4: the Media3 `DataSource` seam over a still-arriving file.
 *
 * Behavioural on purpose — it drives the real `FlashProgressiveDataSource`, the real
 * `FlashProgressiveReader` and the real `DataSourceException` shapes, with only the clock, the
 * sleeper and the backing bytes faked. The three error classes are not interchangeable:
 *
 * - a hole inside the wait budget is a plain `IOException` (retried with back-off);
 * - a stopped transfer and an interrupted loader are `POSITION_OUT_OF_RANGE`, the one shape
 *   `DefaultLoadErrorHandlingPolicy` refuses to retry;
 * - a zero-length read is `0`, never end-of-input.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@androidx.annotation.OptIn(UnstableApi::class)
class FlashProgressiveDataSourceTest {

    private val uri: Uri = Uri.parse("file:///tmp/partial.mp4")

    private class FakeMedia(
        override val totalBytes: Long,
        var contiguous: Long,
        var terminal: Boolean = false,
        var interruptOnRead: Boolean = false,
        override val playableUri: String? = null,
    ) : FlashProgressiveMedia {
        override fun contiguousBytes(): Long = contiguous
        override fun isComplete(): Boolean = contiguous >= totalBytes
        override fun isTerminal(): Boolean = terminal
        override fun readAt(offset: Long, into: ByteArray, length: Int): Int {
            if (interruptOnRead) throw FlashProgressiveInterrupted()
            if (offset >= contiguous) return -1
            val count = minOf(length.toLong(), contiguous - offset).toInt()
            for (i in 0 until count) into[i] = (offset + i).toByte()
            return count
        }

        override fun close() = Unit
    }

    private class FakeFallback : DataSource {
        var opened: DataSpec? = null
        var closed = false

        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long {
            opened = dataSpec
            return 9L
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = 9
        override fun getUri(): Uri = Uri.parse("content://fallback/item")
        override fun close() {
            closed = true
        }
    }

    /** A clock that advances only when the (injected) sleeper is called. */
    private class Clock {
        var now = 0L
        fun sleep(millis: Long) {
            now += millis
        }
    }

    private fun source(
        media: FakeMedia,
        timeoutMs: Long = 100L,
        clock: Clock = Clock(),
        sleep: (Long) -> Unit = clock::sleep,
    ) = FlashProgressiveDataSource(
        media = media,
        mediaUri = uri,
        fallback = FakeFallback(),
        readTimeoutMs = timeoutMs,
        pollMs = 10L,
        nowMs = { clock.now },
        sleepMs = sleep,
    )

    private fun DataSource.readFully(length: Int): Int {
        val buffer = ByteArray(length)
        return read(buffer, 0, length)
    }

    @Test
    fun `a zero length read is zero bytes, never end of input`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 16L)
        val ds = source(media)
        ds.open(DataSpec(uri))

        assertEquals(0, ds.read(ByteArray(4), 0, 0))
    }

    @Test
    fun `a read inside the verified prefix returns the bytes`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 8L)
        val ds = source(media)
        ds.open(DataSpec(uri, 2L, 4L))
        val buffer = ByteArray(4)

        assertEquals(4, ds.read(buffer, 0, 4))
        assertEquals(listOf<Byte>(2, 3, 4, 5), buffer.toList())
    }

    @Test
    fun `a stopped transfer is a non-retryable position error, not end of input`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 0L, terminal = true)
        val ds = source(media)
        ds.open(DataSpec(uri))

        val failure = assertIs<DataSourceException>(
            runCatching { ds.readFully(4) }.exceptionOrNull(),
        )

        assertTrue(
            DataSourceException.isCausedByPositionOutOfRange(failure),
            "DefaultLoadErrorHandlingPolicy only refuses to retry this shape",
        )
        assertIs<FlashProgressiveTerminal>(failure.cause)
    }

    @Test
    fun `an interrupted loader is a non-retryable abort`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 0L)
        val ds = source(media, sleep = { throw FlashProgressiveInterrupted() })
        ds.open(DataSpec(uri))

        val failure = assertIs<DataSourceException>(
            runCatching { ds.readFully(4) }.exceptionOrNull(),
        )

        assertTrue(DataSourceException.isCausedByPositionOutOfRange(failure))
        assertIs<FlashProgressiveInterrupted>(failure.cause)
    }

    @Test
    fun `a read error inside the reader is also non-retryable`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 8L, interruptOnRead = true)
        val ds = source(media)
        ds.open(DataSpec(uri))

        val failure = assertIs<DataSourceException>(runCatching { ds.readFully(4) }.exceptionOrNull())

        assertTrue(DataSourceException.isCausedByPositionOutOfRange(failure))
    }

    @Test
    fun `a hole that outlives the wait is a retryable IOException`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 0L)
        val ds = source(media, timeoutMs = 20L)
        ds.open(DataSpec(uri))

        val failure = assertIs<IOException>(runCatching { ds.readFully(4) }.exceptionOrNull())

        assertFalse(
            DataSourceException.isCausedByPositionOutOfRange(failure),
            "not-yet must stay retryable; dressing it as a position error is 'this video is broken'",
        )
        assertIs<FlashProgressiveUnavailable>(failure.cause)
    }

    @Test
    fun `a seek past the end of the file is a position error`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 16L)
        val ds = source(media)

        val failure = assertIs<DataSourceException>(
            runCatching { ds.open(DataSpec(uri, 17L, 4L)) }.exceptionOrNull(),
        )

        assertEquals(DataSourceException.POSITION_OUT_OF_RANGE, failure.reason)
    }

    @Test
    fun `another uri is handed to the fallback untouched`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 16L)
        val fallback = FakeFallback()
        val ds = FlashProgressiveDataSource(media, uri, fallback)
        val other = Uri.parse("content://other/item")

        assertEquals(9L, ds.open(DataSpec(other)))
        assertEquals(other, fallback.opened?.uri)
        assertEquals(9, ds.readFully(4))
        ds.close()
        assertTrue(fallback.closed)
    }
}
