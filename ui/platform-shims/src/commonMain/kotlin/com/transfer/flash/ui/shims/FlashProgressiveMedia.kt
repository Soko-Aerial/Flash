package com.transfer.flash.ui.shims

/**
 * A local file that a player may read **while it is still being written** (Task 4: play an incoming
 * video before it has finished downloading).
 *
 * Deliberately free of Media3 and Android types so the reader and the MP4 box walk below stay pure
 * and unit-testable on both targets. The Android implementation is a `RandomAccessFile` over the
 * pre-allocated destination of a direct receive, backed by the transfer repository's verified-chunk
 * bitfield.
 *
 * The contract a caller must respect:
 *
 * - [totalBytes] is the **final** file size, not the current number of bytes on disk. A receive
 *   destination is pre-allocated at its full size and zero-filled, so "how long is the file" says
 *   nothing about progress.
 * - [contiguousBytes] is the only safe read frontier: every byte in `[0, contiguousBytes)` was
 *   written and hash-verified. A hole later in the file does not move it.
 * - [isTerminal] means no more bytes will ever arrive (failed or cancelled); a waiting reader must
 *   stop rather than poll out its timeout.
 * - [playableUri] is the file the player should open **now**. It is normally the uri the source was
 *   asked about, but a completed receive moves its file into the published folder, so a viewer
 *   restoring its state after a rotation may still hold the old partial path.
 */
public interface FlashProgressiveMedia {

    /** Final size of the file, whether or not it has all arrived yet. */
    public val totalBytes: Long

    /**
     * The path/uri a player should open for this file, when it differs from the uri the source was
     * requested with. `null` means "use the uri you already have".
     */
    public val playableUri: String?
        get() = null

    /** Length of the verified, hole-free prefix `[0, n)` that may be read right now. */
    public fun contiguousBytes(): Long

    /** Every byte of [totalBytes] has been verified: no more waiting is needed. */
    public fun isComplete(): Boolean

    /**
     * The transfer failed or was cancelled, or its row is gone: no further bytes will ever be
     * written. A source that has not observed [isComplete] must treat this as a hard stop, never as
     * a slow chunk.
     */
    public fun isTerminal(): Boolean

    /**
     * Reads up to [length] bytes at [offset] into [into], starting at index 0 of that array.
     *
     * @return the number of bytes read, or -1 at end of file.
     */
    public fun readAt(offset: Long, into: ByteArray, length: Int): Int

    /** Releases the underlying handle. Idempotent; the reader never calls it (the viewer owns it). */
    public fun close()
}
