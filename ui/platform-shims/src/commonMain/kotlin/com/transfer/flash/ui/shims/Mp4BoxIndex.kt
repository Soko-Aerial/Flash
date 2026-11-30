package com.transfer.flash.ui.shims

/**
 * Where the `moov` box of an MP4 sits in a file that may still be arriving (Task 4).
 *
 * A player cannot start before it has the `moov` box: it holds the track table and the seek map. In
 * a "faststart" file it is the second box, so an early prefix is enough; in a file authored by a
 * camera it is usually the **last** box, after the whole `mdat`, so nothing can be played until
 * almost everything has arrived. This walk answers that question without a demuxer.
 */
public sealed interface Moov {

    /**
     * The `moov` box is fully readable.
     *
     * @param offset its first byte (the size field), so a caller can read it as a range
     * @param size its total box size, header included
     */
    public data class Ready(val offset: Long, val size: Long) : Moov

    /**
     * Not decidable yet. [nextOffset] is the first file offset whose byte is still missing: wait
     * until `contiguousBytes()` reaches it and probe again.
     */
    public data class NotYet(val nextOffset: Long) : Moov

    /** This file can never be played progressively; fall back to Download-Only. */
    public data class Impossible(val reason: Reason) : Moov

    /** Why a progressive start is off the table. All of them are "download it first", never a crash. */
    public enum class Reason {
        /** No `ftyp` box, either before the `moov` or at all: not an MP4 this walk understands. */
        NoFtyp,

        /**
         * An `mdat` came before any `moov`. The index is behind the media data, so the player would
         * need the whole file before its first frame — the Download-Only case.
         */
        MdatBeforeMoov,

        /** A box header or a declared size does not make sense (`size` 2..7, past EOF, short read). */
        Unparseable,

        /**
         * A box that runs to EOF was met before the `moov`, so everything after it is unindexable.
         * The usual instance is `mdat` with `size == 0`; the name follows the MP4 spec's own
         * spelling for that case.
         */
        OpenEndedMdat,

        /** More than [Mp4BoxIndex.MAX_BOXES] boxes: this is not a shape worth indexing. */
        TooManyBoxes,
    }
}

/**
 * A bounded, pure walk of the top-level MP4 box list (Task 4).
 *
 * Only the top level is parsed — `ftyp`, then whatever comes next — because that is all that is
 * needed to decide whether a progressive start is possible, and because it never touches the
 * `moov` payload (which may not be on disk yet).
 *
 * Box layout per ISO/IEC 14496-12 §4.2: `size:u32be`, `type:4 ASCII`, then `largesize:u64be` when
 * `size == 1`, and a 16-byte `usertype` when `type == "uuid"`. `size == 0` means "runs to EOF" and
 * `size` in 2..7 is invalid (those values are reserved for the 32-bit and 64-bit forms).
 */
public object Mp4BoxIndex {

    /** Cap on boxes walked before giving up; a normal MP4 has a handful at the top level. */
    public const val MAX_BOXES: Int = 256

    /** Convenience overload for a growing file. */
    public fun probe(media: FlashProgressiveMedia): Moov =
        probe(media::readAt, media.contiguousBytes(), media.totalBytes)

    /**
     * @param readAt fills a buffer from an offset, returning the count read or -1
     * @param contiguous verified, hole-free prefix of the file; never read past it
     * @param total final file size (the receive destination is pre-allocated)
     */
    public fun probe(
        readAt: (Long, ByteArray, Int) -> Int,
        contiguous: Long,
        total: Long,
    ): Moov {
        if (total <= 0L) return Moov.Impossible(Moov.Reason.NoFtyp)
        val frontier = contiguous.coerceIn(0L, total)
        val header = ByteArray(16)
        var offset = 0L
        var sawFtyp = false
        var boxes = 0

        while (true) {
            if (boxes >= MAX_BOXES) return Moov.Impossible(Moov.Reason.TooManyBoxes)
            if (offset >= total) {
                // Ran out of file without meeting moov. At offset 0 that is an empty/foreign file.
                return Moov.Impossible(if (sawFtyp) Moov.Reason.Unparseable else Moov.Reason.NoFtyp)
            }

            // ---- 8-byte short header -------------------------------------------------------------
            if (offset + 8L > frontier) {
                if (offset + 8L > total) {
                    // The header straddles EOF, so it can never complete.
                    return Moov.Impossible(
                        if (offset == 0L) Moov.Reason.NoFtyp else Moov.Reason.Unparseable,
                    )
                }
                return Moov.NotYet(offset + 8L)
            }
            if (!fill(readAt, offset, header, 8)) return Moov.Impossible(Moov.Reason.Unparseable)
            val size32 = u32(header, 0)
            val type = typeName(header, 4)
            var headerLength = 8L
            var openEnded = false
            val boxSize = when {
                size32 == 1L -> {
                    // 64-bit size: `size==1`, `type`, then `largesize`.
                    if (offset + 16L > frontier) {
                        if (offset + 16L > total) return Moov.Impossible(Moov.Reason.Unparseable)
                        return Moov.NotYet(offset + 16L)
                    }
                    if (!fill(readAt, offset, header, 16)) {
                        return Moov.Impossible(Moov.Reason.Unparseable)
                    }
                    headerLength = 16L
                    u64(header, 8)
                }
                // Runs to EOF: legal, and the marker of a streamed or truncated mdat.
                size32 == 0L -> {
                    openEnded = true
                    total - offset
                }
                size32 in 2L..7L -> return Moov.Impossible(Moov.Reason.Unparseable)
                else -> size32
            }
            if (type == "uuid") headerLength += 16L
            if (boxSize < headerLength) return Moov.Impossible(Moov.Reason.Unparseable)
            if (boxSize > total - offset) return Moov.Impossible(Moov.Reason.Unparseable)

            when (type) {
                "ftyp" -> sawFtyp = true
                "moov" -> {
                    if (!sawFtyp) return Moov.Impossible(Moov.Reason.NoFtyp)
                    // The payload must ALL be readable: a half-indexed moov describes tracks whose
                    // samples the player then cannot reach, which is exactly the moov-last file.
                    val end = offset + boxSize
                    if (end > frontier) return Moov.NotYet(end)
                    return Moov.Ready(offset, boxSize)
                }
                "mdat" -> return Moov.Impossible(Moov.Reason.MdatBeforeMoov)
                else -> if (openEnded) return Moov.Impossible(Moov.Reason.OpenEndedMdat)
            }

            offset += boxSize
            boxes++
        }
    }

    /**
     * Reads exactly [count] bytes at [offset]; false on a short read.
     *
     * `RandomAccessFile.read` is allowed to return fewer bytes than asked for even when more are
     * available, so one call is not enough: the box header must be assembled from as many reads as
     * it takes, and only a real end of file (`-1`/`0`) may fail the walk. `readAt` always fills at
     * index 0 by contract, hence the small staging buffer (a header is 8 or 16 bytes).
     */
    private fun fill(
        readAt: (Long, ByteArray, Int) -> Int,
        offset: Long,
        into: ByteArray,
        count: Int,
    ): Boolean {
        if (count <= 0) return true
        val staging = ByteArray(count)
        var done = 0
        while (done < count) {
            val read = readAt(offset + done, staging, count - done)
            if (read <= 0) return false
            val chunk = read.coerceAtMost(count - done)
            staging.copyInto(into, done, 0, chunk)
            done += chunk
        }
        return true
    }

    private fun u32(bytes: ByteArray, at: Int): Long =
        ((bytes[at].toLong() and 0xFFL) shl 24) or
            ((bytes[at + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[at + 2].toLong() and 0xFFL) shl 8) or
            (bytes[at + 3].toLong() and 0xFFL)

    private fun u64(bytes: ByteArray, at: Int): Long =
        (u32(bytes, at) shl 32) or u32(bytes, at + 4)

    private fun typeName(bytes: ByteArray, at: Int): String = buildString(4) {
        for (i in 0 until 4) append((bytes[at + i].toInt() and 0xFF).toChar())
    }
}
