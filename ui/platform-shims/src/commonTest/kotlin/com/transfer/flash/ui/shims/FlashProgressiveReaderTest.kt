package com.transfer.flash.ui.shims

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Task 4: the bounded wait between a player asking for a byte and that byte existing.
 *
 * The reader is synchronous by contract (Media3 calls it from its loader thread), so every scenario
 * here is a plain call with an injected clock and sleeper — no coroutines, no real waiting.
 */
class FlashProgressiveReaderTest {

    private class FakeMedia(
        override val totalBytes: Long,
        var contiguous: Long,
        var terminal: Boolean = false,
    ) : FlashProgressiveMedia {
        var closed: Boolean = false

        override fun contiguousBytes(): Long = contiguous

        override fun isComplete(): Boolean = contiguous >= totalBytes

        override fun isTerminal(): Boolean = terminal

        override fun readAt(offset: Long, into: ByteArray, length: Int): Int {
            if (offset >= totalBytes) return -1
            val count = minOf(length.toLong(), totalBytes - offset).toInt()
            for (i in 0 until count) into[i] = (offset + i).toByte()
            return count
        }

        override fun close() {
            closed = true
        }
    }

    /** Manual clock: the reader never advances time on its own. */
    private class Clock {
        var now: Long = 0L
        var sleeps: Int = 0
        val sleptFor: MutableList<Long> = mutableListOf()

        fun read(): Long = now

        fun sleep(millis: Long) {
            sleeps++
            sleptFor += millis
            now += millis
        }
    }

    private fun reader(
        media: FlashProgressiveMedia,
        clock: Clock,
        onSleep: ((Int) -> Unit)? = null,
    ) = FlashProgressiveReader(
        media = media,
        readTimeoutMs = 200L,
        pollMs = 40L,
        nowMs = clock::read,
        sleepMs = { millis ->
            clock.sleep(millis)
            onSleep?.invoke(clock.sleeps)
        },
    )

    @Test
    fun `a read inside the verified prefix returns bytes immediately`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 8L)
        val clock = Clock()
        val reader = reader(media, clock)
        val buffer = ByteArray(4)

        val read = reader.read(position = 2L, into = buffer, offset = 0, length = 4)

        assertEquals(4, read)
        assertEquals(listOf<Byte>(2, 3, 4, 5), buffer.toList())
        assertEquals(0, clock.sleeps)
    }

    @Test
    fun `a read at the end of the file is EOF without waiting`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 16L)
        val clock = Clock()
        val reader = reader(media, clock)

        assertEquals(-1, reader.read(position = 16L, into = ByteArray(8), offset = 0, length = 8))
        assertEquals(0, clock.sleeps)
    }

    @Test
    fun `a read past the verified prefix waits and then succeeds`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 0L)
        val clock = Clock()
        // The third poll is when the sender's chunk lands.
        val reader = reader(media, clock) { sleeps -> if (sleeps == 3) media.contiguous = 16L }
        val buffer = ByteArray(4)

        val read = reader.read(position = 0L, into = buffer, offset = 0, length = 4)

        assertEquals(4, read)
        assertEquals(3, clock.sleeps)
        assertEquals(listOf<Byte>(0, 1, 2, 3), buffer.toList())
    }

    @Test
    fun `a wait that never fills throws FlashProgressiveUnavailable`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 0L)
        val clock = Clock()
        val reader = reader(media, clock)

        val failure = assertFailsWith<FlashProgressiveUnavailable> {
            reader.read(position = 0L, into = ByteArray(4), offset = 0, length = 4)
        }

        assertEquals(0L, failure.position)
        assertEquals(0L, failure.contiguous)
        // 200 ms timeout at a 40 ms poll: five sleeps, then the deadline is reached.
        assertEquals(5, clock.sleeps)
        assertTrue(clock.sleptFor.all { it == 40L })
    }

    @Test
    fun `closing during a wait returns EOF instead of spinning`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 0L)
        val clock = Clock()
        lateinit var active: FlashProgressiveReader
        active = reader(media, clock) { sleeps -> if (sleeps == 2) active.close() }

        assertEquals(-1, active.read(position = 0L, into = ByteArray(4), offset = 0, length = 4))
        assertEquals(2, clock.sleeps)
    }

    @Test
    fun `a terminal transfer aborts instead of waiting for bytes that will not come`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 0L, terminal = true)
        val clock = Clock()

        val failure = assertFailsWith<FlashProgressiveTerminal> {
            reader(media, clock).read(position = 0L, into = ByteArray(4), offset = 0, length = 4)
        }

        // A stopped transfer is NOT end-of-file: a clean -1 would let the player finish the video as
        // if it had ended, and a retryable IOException would burn three back-offs first.
        assertEquals(0L, failure.position)
        assertEquals(0L, failure.contiguous)
        assertEquals(0, clock.sleeps)
    }

    @Test
    fun `a terminal transfer still serves the verified prefix it already has`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 8L, terminal = true)
        val clock = Clock()
        val buffer = ByteArray(4)

        val read = reader(media, clock).read(position = 2L, into = buffer, offset = 0, length = 4)

        assertEquals(4, read)
        assertEquals(listOf<Byte>(2, 3, 4, 5), buffer.toList())
        assertEquals(0, clock.sleeps)
        // ...and the very next read, which needs the hole, is the terminal one.
        assertFailsWith<FlashProgressiveTerminal> {
            reader(media, clock).read(position = 8L, into = ByteArray(4), offset = 0, length = 4)
        }
    }

    @Test
    fun `a completed transfer is never terminal even when the row reports one`() {
        val media = object : FlashProgressiveMedia {
            override val totalBytes: Long = 4L
            override fun contiguousBytes(): Long = 4L
            override fun isComplete(): Boolean = true
            override fun isTerminal(): Boolean = true
            override fun readAt(offset: Long, into: ByteArray, length: Int): Int {
                for (i in 0 until length) into[i] = (offset + i).toByte()
                return length
            }
            override fun close() = Unit
        }

        assertEquals(4, FlashProgressiveReader(media).read(0L, ByteArray(4), 0, 4))
    }

    @Test
    fun `a zero length read is zero bytes, never end of input`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 16L)
        val clock = Clock()

        // Media3's DataReader contract: a zero-length request is satisfied by zero bytes. Returning
        // -1 made a player treat an empty probe as "the file ended".
        assertEquals(0, reader(media, clock).read(position = 0L, into = ByteArray(4), offset = 0, length = 0))
        assertEquals(0, clock.sleeps)
    }

    @Test
    fun `an interrupted wait aborts the read and closes the reader`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 0L)
        val clock = Clock()
        val interrupted = FlashProgressiveReader(
            media = media,
            readTimeoutMs = 200L,
            pollMs = 40L,
            nowMs = clock::read,
            sleepMs = { throw FlashProgressiveInterrupted() },
        )

        // Not a retryable error and not a terminal failure: the loader thread is going away, and the
        // DataSource turns this into the non-retryable shape.
        assertFailsWith<FlashProgressiveInterrupted> {
            interrupted.read(position = 0L, into = ByteArray(4), offset = 0, length = 4)
        }
        assertTrue(interrupted.isClosed)
        assertFalse(media.closed)
    }

    @Test
    fun `a read never reports zero bytes for a hole`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 0L)
        val clock = Clock()
        val reader = reader(media, clock) { sleeps -> if (sleeps == 1) media.contiguous = 1L }

        // One byte is available after the first poll: the reader returns it rather than turning a
        // hole into a zero-length read (which a player treats as "no progress" and spins on).
        val into = ByteArray(8) { 0x7F }
        val read = reader.read(position = 0L, into = into, offset = 2, length = 8)

        assertEquals(1, read)
        assertEquals(1, clock.sleeps)
        // The caller's destination offset must be honoured: byte 0 belongs at index 2, not index 0.
        assertEquals(0.toByte(), into[2])
        assertEquals(0x7F.toByte(), into[0])
        assertEquals(0x7F.toByte(), into[1])
    }

    @Test
    fun `closing the reader leaves the media open because the viewer owns it`() {
        val media = FakeMedia(totalBytes = 16L, contiguous = 16L)
        val reader = reader(media, Clock())

        reader.close()

        assertTrue(reader.isClosed)
        assertFalse(media.closed)
    }
}
