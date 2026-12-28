package com.transfer.flash.core.engine

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import okio.Buffer
import okio.Source
import okio.Timeout

/**
 * Opens [uriString] positioned at [byteOffset] for a resumed send (ADR-252).
 *
 * Returns `null` when this URI simply has no positional form, which every caller treats as
 * "cannot seek, use the linear skip":
 *
 * * **Pipes.** A provider that streams (`content://` over a socket or a Bluetooth socket) has no
 *   offset to jump to; `openFileDescriptor` succeeds but the descriptor is not seekable.
 * * **Sub-section providers.** A provider whose document is a range of another file may throw
 *   from `openFileDescriptor`. This function catches the exception and returns `null`.
 * * **Unknown size.** `ParcelFileDescriptor.getStatSize()` returns -1 for those, so there is no
 *   way to know the offset is in range.
 * * **Invalid offset.** A negative offset or an offset beyond the file size cannot be opened.
 *
 * Nothing here changes permissions or requires one: the descriptor is opened through the
 * `ContentResolver` with the read grant the file picker already handed this app. `minSdk` is 24
 * and every API used here exists at or below it.
 *
 * ## Descriptor ownership
 *
 * `ContentResolver.openFileDescriptor` returns a descriptor shared with the `FileInputStream`
 * built over it. Closing the stream closes that fd and Android marks the descriptor closed, so
 * the follow-up `ParcelFileDescriptor.close()` is a no-op. Both are closed, in that order,
 * because either one alone leaves a resource behind: the stream alone keeps the pfd object
 * registered, the pfd alone closes the fd under a stream that may still read.
 *
 * Reads are positional (`FileChannel.read` with an explicit position instead of the channel's
 * shared cursor), so nothing depends on the channel's own position after the probe.
 */
public fun openSeekableSource(uriString: String, context: Context, byteOffset: Long): Source? {
    if (byteOffset < 0L) return null
    val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
    val scheme = uri.scheme ?: return null
    if (!scheme.equals("content", ignoreCase = true) && !scheme.equals("file", ignoreCase = true)) {
        return null
    }
    val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
        ?: return null
    val size = runCatching { pfd.statSize }.getOrDefault(-1L)
    if (size < 0L || byteOffset > size) {
        closeQuietly(pfd)
        return null
    }
    val stream = runCatching { FileInputStream(pfd.fileDescriptor) }.getOrNull()
    if (stream == null) {
        closeQuietly(pfd)
        return null
    }
    val channel = stream.channel
    // The probe is the only way to find out whether the descriptor is seekable at all: a pipe
    // accepts position() silently on some API levels, and an IOException here is a normal,
    // expected outcome rather than a failure. The probe position is not used for reading - every
    // read below states its own position - so a channel that ignores it is still correct.
    // ENG-04 (review 2026-12-17): probe the way the source reads, with one positional read. A pipe whose provider reports a
    // positive size accepts position() but refuses a positional read (ESPIPE); found here it falls back to the linear skip
    // instead of failing the transfer on its first block. At the end of the file -1 is a valid, seekable answer.
    val probe = runCatching {
        channel.position(byteOffset)
        channel.read(ByteBuffer.allocate(1), byteOffset)
    }
    if (probe.isFailure) {
        closeQuietly(stream)
        closeQuietly(pfd)
        return null
    }
    return PositionedFileSource(channel, pfd, stream, byteOffset)
}

/**
 * Reads [FileChannel] from an explicit position, so the offset survives independently of the
 * channel cursor and the read never depends on the probe in [openSeekableSource].
 */
private class PositionedFileSource(
    private val channel: FileChannel,
    private val pfd: ParcelFileDescriptor,
    private val stream: FileInputStream,
    startOffset: Long,
) : Source {

    private val scratch = ByteArray(READ_BUFFER_BYTES)
    private var position = startOffset
    private var closed = false

    override fun read(sink: Buffer, byteCount: Long): Long {
        require(byteCount >= 0L) { "byteCount must be >= 0, was $byteCount" }
        if (closed) throw IOException("closed")
        if (byteCount == 0L) return 0L
        val want = minOf(byteCount, scratch.size.toLong()).toInt()
        val read = channel.read(ByteBuffer.wrap(scratch, 0, want), position)
        if (read < 0) return -1L
        if (read == 0) {
            // A regular file's positional read never legitimately returns 0 for a positive
            // request: it means the file shrank underneath us. Report EOF instead of letting the
            // caller's readFully loop spin on zero-progress reads; the length mismatch then fails
            // the transfer with a sentence rather than hanging it.
            return -1L
        }
        position += read
        sink.write(scratch, 0, read)
        return read.toLong()
    }

    override fun timeout(): Timeout = Timeout.NONE

    override fun close() {
        if (closed) return
        closed = true
        closeQuietly(stream)
        closeQuietly(pfd)
    }

    private companion object {
        /** One buffer per open source; 64 KiB matches the default chunk size. */
        const val READ_BUFFER_BYTES = 64 * 1024
    }
}

private fun closeQuietly(closeable: java.io.Closeable) {
    try {
        closeable.close()
    } catch (_: IOException) {
        // Best-effort: a failed close must not mask the read failure that caused the teardown.
    }
}
