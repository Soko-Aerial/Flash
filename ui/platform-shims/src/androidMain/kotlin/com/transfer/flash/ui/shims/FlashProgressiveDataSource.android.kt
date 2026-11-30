package com.transfer.flash.ui.shims

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import java.io.IOException

/**
 * A Media3 `DataSource` that can read a file which is still being received (Task 4).
 *
 * Media3 re-opens its `DataSource` for every load, so nothing here may cache a position across
 * loads: `open` is the only place a position arrives, and `read` is the only place bytes leave. The
 * waiting itself lives in [FlashProgressiveReader].
 *
 * Two error shapes matter and they are not interchangeable:
 *
 * - "the bytes are not here yet" is thrown as a **plain `IOException`**, which
 *   `DefaultLoadErrorHandlingPolicy` backs off and retries (1 s, 2 s, 3 s);
 * - a position past the end of the file is a [DataSourceException] with
 *   [DataSourceException.POSITION_OUT_OF_RANGE], which that policy deliberately does **not** retry.
 *
 * Reporting the first as the second is what turns a slow chunk into "this video is broken".
 *
 * The media is never closed here: the viewer opened it, the viewer closes it.
 */
@Suppress("DEPRECATION")
@androidx.annotation.OptIn(UnstableApi::class)
internal class FlashProgressiveDataSource(
    private val media: FlashProgressiveMedia,
    private val mediaUri: Uri,
    private val fallback: DataSource,
    // Injectable only for host tests: the production values are the reader's own defaults (a 2 s
    // bounded wait at a 40 ms poll). A test must never really sleep for seconds.
    private val readTimeoutMs: Long = 2_000L,
    private val pollMs: Long = 40L,
    private val nowMs: () -> Long = ::flashMonotonicNowMs,
    private val sleepMs: (Long) -> Unit = ::flashSleepMillis,
) : BaseDataSource(/* isNetwork = */ true) {

    private var reader: FlashProgressiveReader? = null
    private var fallbackSource: DataSource? = null
    private var position: Long = 0L
    private var endPosition: Long = 0L
    private var reading = false

    override fun open(dataSpec: DataSpec): Long {
        close()
        if (dataSpec.uri != mediaUri) {
            // Anything that is not our partial file (a sidecar, a resolved content:// form) takes the
            // normal path; this DataSource only exists to add one capability, not to replace one.
            val opened = fallback.open(dataSpec)
            fallbackSource = fallback
            return opened
        }
        if (dataSpec.position > media.totalBytes) {
            throw DataSourceException(DataSourceException.POSITION_OUT_OF_RANGE)
        }
        position = dataSpec.position
        endPosition = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            media.totalBytes
        } else if (dataSpec.length > media.totalBytes - position) {
            media.totalBytes
        } else {
            position + dataSpec.length
        }
        reader = FlashProgressiveReader(media, readTimeoutMs, pollMs, nowMs, sleepMs)
        reading = true
        transferStarted(dataSpec)
        return endPosition - position
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        fallbackSource?.let { return it.read(buffer, offset, length) }
        // Media3's `DataReader` contract: a zero-length request is satisfied by zero bytes, never by
        // end-of-input. Returning -1 here makes a player treat an empty probe as "the file ended".
        if (length <= 0) return 0
        val activeReader = reader ?: return C.RESULT_END_OF_INPUT
        val room = endPosition - position
        if (room <= 0L) return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), room).toInt()
        val read = try {
            activeReader.read(position, buffer, offset, want)
        } catch (unavailable: FlashProgressiveUnavailable) {
            // Plain IOException: retryable by DefaultLoadErrorHandlingPolicy. See the class KDoc.
            throw IOException("progressive media not readable yet", unavailable)
        } catch (terminal: FlashProgressiveTerminal) {
            // The transfer stopped: this is NOT "not yet", so it must never be retried. Media3
            // 1.6.1 exposes exactly one non-retryable DataSourceException reason, and
            // DefaultLoadErrorHandlingPolicy refuses to retry it — a plain IOException would burn
            // three back-offs and then hand the player a hole of zeros.
            throw DataSourceException(
                "progressive transfer stopped before this position",
                terminal,
                DataSourceException.POSITION_OUT_OF_RANGE,
            )
        } catch (interrupted: FlashProgressiveInterrupted) {
            // The loader is being torn down. Non-retryable for the same reason: retrying cannot
            // un-interrupt the thread.
            throw DataSourceException(
                "progressive read interrupted",
                interrupted,
                DataSourceException.POSITION_OUT_OF_RANGE,
            )
        } catch (io: IOException) {
            throw io
        } catch (other: Throwable) {
            // A read error (handle gone, storage unmounted) is not "not yet": retrying it cannot
            // make the byte appear. Media3 1.6's public `DataSourceException` only exposes
            // POSITION_OUT_OF_RANGE — the non-retryable read reason lives in FileDataSource's own
            // private exception — so this is the plain IOException shape with the cause kept. The
            // policy retries it a couple of times and then surfaces the error banner.
            throw IOException("progressive media read failed", other)
        }
        if (read < 0) return C.RESULT_END_OF_INPUT
        position += read
        // Media3 1.6: `BaseDataSource.bytesTransferred` takes an Int, not a Long.
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = fallbackSource?.getUri() ?: mediaUri

    override fun close() {
        reader?.close()
        reader = null
        if (reading) {
            reading = false
            transferEnded()
        }
        fallbackSource?.let { source ->
            fallbackSource = null
            runCatching { source.close() }
        }
    }
}

/** Builds one [FlashProgressiveDataSource] per Media3 load, with the normal file resolver behind it. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class FlashProgressiveDataSourceFactory(
    private val context: Context,
    private val media: FlashProgressiveMedia,
    private val mediaUri: Uri,
    private val fallback: DataSource.Factory = DefaultDataSource.Factory(context),
) : DataSource.Factory {

    override fun createDataSource(): DataSource =
        FlashProgressiveDataSource(media, mediaUri, fallback.createDataSource())
}
