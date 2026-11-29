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
@androidx.annotation.OptIn(UnstableApi::class)
internal class FlashProgressiveDataSource(
    private val media: FlashProgressiveMedia,
    private val mediaUri: Uri,
    private val fallback: DataSource,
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
        reader = FlashProgressiveReader(media)
        reading = true
        transferStarted(dataSpec)
        return endPosition - position
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        fallbackSource?.let { return it.read(buffer, offset, length) }
        if (length <= 0) return C.RESULT_END_OF_INPUT
        val activeReader = reader ?: return C.RESULT_END_OF_INPUT
        val room = endPosition - position
        if (room <= 0L) return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), room).toInt()
        val read = try {
            activeReader.read(position, buffer, offset, want)
        } catch (unavailable: FlashProgressiveUnavailable) {
            // Plain IOException: retryable by DefaultLoadErrorHandlingPolicy. See the class KDoc.
            throw IOException("progressive media not readable yet", unavailable)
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
        if (read <= 0) return C.RESULT_END_OF_INPUT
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
