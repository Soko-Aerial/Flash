package com.transfer.flash.core.transfer.chunked

import okio.Buffer
import okio.FileHandle
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Source
import okio.Timeout

/**
 * Opens [path] as a [Source] that starts reading at [byteOffset] (ADR-252).
 *
 * This is the path-based half of positional resume: hosts that address files by path
 * (`:desktop`, tests) call it instead of reading and discarding the prefix of a resumed send, and
 * wire it into `FileSourceOpener.openAt` / [SeekableChunkSource.openAt]. Hosts that hold a URI
 * descriptor (Android) implement the same seam over their own provider handle.
 *
 * ## Descriptor ownership (why the caller's `close()` matters)
 *
 * okio 3.4.0 releases the OS resource only when BOTH the [FileHandle] and every [Source] opened
 * from it are closed: `FileHandle.close()` returns early while any stream is still open, and a
 * stream closing first cannot release the handle because the handle was never marked closed. So
 * closing only the returned [Source] leaks the fd. The returned source therefore owns the handle
 * and closes both, in that order, on `close()`; the same idiom [FileSystem.openReadOnly]'s other
 * consumers in this module use.
 *
 * @throws IllegalArgumentException if [byteOffset] is negative.
 * @throws IOException if the file cannot be opened or [byteOffset] is past EOF.
 */
public fun FileSystem.openSourceAt(path: Path, byteOffset: Long): Source {
    require(byteOffset >= 0) { "byteOffset must be >= 0, was $byteOffset" }
    val handle = openReadOnly(path)
    val source = try {
        if (byteOffset > handle.size()) throw IOException("byteOffset $byteOffset is past EOF")
        handle.source(byteOffset)
    } catch (e: Throwable) {
        // A handle opened for a source that could not be created would otherwise be the only
        // owner left and never closed: release it before propagating.
        try {
            handle.close()
        } catch (_: IOException) {
            // Best-effort; the original failure is the one worth reporting.
        }
        throw e
    }
    return HandleBackedSource(source, handle)
}

/**
 * [Source] that reads through an offset-positioned [FileHandle] stream and owns that stream's
 * handle, so [close] releases the descriptor exactly once (see [openSourceAt]).
 */
private class HandleBackedSource(
    private val source: Source,
    private val handle: FileHandle,
) : Source {

    private var closed = false

    override fun read(sink: Buffer, byteCount: Long): Long = source.read(sink, byteCount)

    override fun timeout(): Timeout = source.timeout()

    override fun close() {
        if (closed) return
        closed = true
        try {
            source.close()
        } catch (_: IOException) {
            // Best-effort: the handle close below is what actually frees the fd, and abort paths
            // must not mask the failure that caused them.
        }
        try {
            handle.close()
        } catch (_: IOException) {
            // Best-effort for the same reason.
        }
    }
}
