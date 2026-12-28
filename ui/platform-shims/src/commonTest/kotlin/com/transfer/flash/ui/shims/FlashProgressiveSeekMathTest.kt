package com.transfer.flash.ui.shims

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ERROR-1070: the recovery seek is a time, derived from bytes, and always moves backwards. */
class FlashProgressiveSeekMathTest {

    private val mb = 1024L * 1024L

    @Test
    fun `half the bytes of a minute-long file recover well before thirty seconds`() {
        val safe = FlashProgressiveSeekMath.safeRecoveryPositionMs(
            currentMs = 50_000L,
            durationMs = 60_000L,
            contiguousBytes = 50 * mb,
            totalBytes = 100 * mb,
        )
        // 30 s estimated, minus max(2 s, 5 % of 60 s = 3 s) and the 64 KiB margin.
        assertTrue(safe in 26_000L..27_000L, "was $safe")
    }

    @Test
    fun `the result is never ahead of the current position`() {
        val safe = FlashProgressiveSeekMath.safeRecoveryPositionMs(
            currentMs = 4_000L,
            durationMs = 60_000L,
            contiguousBytes = 90 * mb,
            totalBytes = 100 * mb,
        )
        assertEquals(4_000L, safe)
    }

    @Test
    fun `a byte offset is never returned as a time`() {
        // The defect: a 40 MB frontier became seekTo(40_000_000 ms), eleven hours into a short clip.
        val safe = FlashProgressiveSeekMath.safeRecoveryPositionMs(
            currentMs = Long.MAX_VALUE,
            durationMs = 120_000L,
            contiguousBytes = 40 * mb,
            totalBytes = 400 * mb,
        )
        assertTrue(safe <= 120_000L, "was $safe")
        assertTrue(safe < 12_000L, "was $safe")
    }

    @Test
    fun `unknown duration or size falls back to the start`() {
        assertEquals(0L, FlashProgressiveSeekMath.safeRecoveryPositionMs(9_000L, 0L, 10 * mb, 100 * mb))
        assertEquals(0L, FlashProgressiveSeekMath.safeRecoveryPositionMs(9_000L, 60_000L, 10 * mb, 0L))
    }

    @Test
    fun `a tiny prefix clamps at zero`() {
        assertEquals(0L, FlashProgressiveSeekMath.safeRecoveryPositionMs(9_000L, 60_000L, 10_000L, 100 * mb))
    }

    @Test
    fun `the readable fraction is clamped and safe on a zero size`() {
        assertEquals(0f, FlashProgressiveSeekMath.readableFraction(10L, 0L))
        assertEquals(1f, FlashProgressiveSeekMath.readableFraction(200L, 100L))
        assertEquals(0.25f, FlashProgressiveSeekMath.readableFraction(25L, 100L))
        // TH-05: the painted edge is where the recovery seek may land, margin included.
        val total = 100L * 1024 * 1024
        val until = FlashProgressiveSeekMath.readableUntilMs(60_000L, total / 2, total)
        assertEquals(FlashProgressiveSeekMath.safeRecoveryPositionMs(Long.MAX_VALUE, 60_000L, total / 2, total), until)
        assertEquals(until.toFloat() / 60_000L, FlashProgressiveSeekMath.paintedReadableFraction(60_000L, total / 2, total), 1e-6f)
        assertEquals(0.25f, FlashProgressiveSeekMath.paintedReadableFraction(0L, 25L, 100L), "no duration: the byte fraction")
        assertEquals(0L, FlashProgressiveSeekMath.readableUntilMs(0L, 25L, 100L))
    }
}
