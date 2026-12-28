package com.transfer.flash.ui.shims

/**
 * Byte-to-time arithmetic for a video that is still arriving (ERROR-1070).
 *
 * The player speaks milliseconds; the transfer speaks bytes. The progressive recovery used to pass a
 * byte offset straight to `seekTo(ms)`, which for any real file is far past the end of the media, so
 * the "seek back into the received part" never moved backwards. Pure and allocation-free so both the
 * player listener and the scrubber can call it per frame.
 */
public object FlashProgressiveSeekMath {

    /** Bytes kept behind the frontier so the keyframe before it is inside the readable part. */
    public const val MARGIN_BYTES: Long = 64L * 1024L

    /** Minimum time kept behind the estimated frontier: a GOP is usually 1-2 s. */
    public const val MARGIN_MS: Long = 2_000L

    /** Extra relative margin for variable bitrate (a busy scene packs more bytes per second). */
    public const val MARGIN_FRACTION: Double = 0.05

    /**
     * Fraction `[0, 1]` of the file that is verified and readable. Zero when the size is unknown.
     */
    public fun readableFraction(contiguousBytes: Long, totalBytes: Long): Float {
        if (totalBytes <= 0L) return 0f
        return (contiguousBytes.coerceIn(0L, totalBytes).toDouble() / totalBytes).toFloat()
    }

    /**
     * The media time a recovery may seek back to: at most [currentMs], and safely behind the time
     * the verified prefix is estimated to cover.
     *
     * The estimate is proportional (`duration * bytes / total`), which is honest for constant
     * bitrate and optimistic for a variable one, so it is pulled back by the larger of [MARGIN_MS]
     * and [MARGIN_FRACTION] of the duration. With no duration (the player never parsed the index)
     * the only safe position is the start.
     */
    public fun safeRecoveryPositionMs(
        currentMs: Long,
        durationMs: Long,
        contiguousBytes: Long,
        totalBytes: Long,
    ): Long {
        val current = currentMs.coerceAtLeast(0L)
        if (durationMs <= 0L || totalBytes <= 0L) return 0L
        return minOf(current, safeUntilMs(durationMs, contiguousBytes, totalBytes))
    }

    /** The furthest media time a seek may land on: the byte estimate less the VBR margin. Needs a duration and size. */
    private fun safeUntilMs(durationMs: Long, contiguousBytes: Long, totalBytes: Long): Long {
        val safeBytes = (contiguousBytes.coerceIn(0L, totalBytes) - MARGIN_BYTES).coerceAtLeast(0L)
        val estimated = (durationMs.toDouble() * safeBytes / totalBytes).toLong()
        val margin = maxOf(MARGIN_MS, (durationMs * MARGIN_FRACTION).toLong())
        return (estimated - margin).coerceIn(0L, durationMs)
    }

    /**
     * TH-05 (review 2026-12-17): the fraction the scrubber paints as playable. With a duration it is the same safe
     * position the recovery seek uses, so scrubbing to the painted edge does not jump back; without one it is the raw
     * byte fraction (the only estimate there is).
     */
    public fun paintedReadableFraction(durationMs: Long, contiguousBytes: Long, totalBytes: Long): Float {
        if (durationMs <= 0L || totalBytes <= 0L) return readableFraction(contiguousBytes, totalBytes)
        return (safeUntilMs(durationMs, contiguousBytes, totalBytes).toDouble() / durationMs).toFloat()
    }

    /**
     * The media time the verified prefix is estimated to reach, for the scrubber's buffered track.
     * Unknown duration or size reads as zero (draw nothing rather than a guess).
     */
    public fun readableUntilMs(durationMs: Long, contiguousBytes: Long, totalBytes: Long): Long {
        if (durationMs <= 0L || totalBytes <= 0L) return 0L
        return safeUntilMs(durationMs, contiguousBytes, totalBytes)
    }
}
