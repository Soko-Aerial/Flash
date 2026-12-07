package com.transfer.flash.ui.shims

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The numeric half of the voice-note playback contract.
 *
 * These four cases are the ones a device cannot prove cheaply: the Android actual hands the speed to
 * an ExoPlayer renderer, which throws on an out-of-range value, and the restart decision only shows
 * up as "tapping a finished bubble does nothing". Both are pure, so they are pinned here — on every
 * target, without a decoder, a mixer or a phone.
 */
class FlashAudioPlaybackTest {

    @Test
    fun `clamps playback speed into the range the player accepts`() {
        // 0.1x is what a stale preference or a future slow-motion pill could ask for; 9x likewise.
        assertEquals(0.5f, FlashAudioPlayback.clampSpeed(0.1f))
        assertEquals(3f, FlashAudioPlayback.clampSpeed(9f))
        // The three speeds the pill actually offers pass through untouched.
        assertEquals(1f, FlashAudioPlayback.clampSpeed(1f))
        assertEquals(1.5f, FlashAudioPlayback.clampSpeed(1.5f))
        assertEquals(2f, FlashAudioPlayback.clampSpeed(2f))
    }

    @Test
    fun `falls back to one times for non finite speeds`() {
        // `coerceIn` propagates NaN unchanged, so the guard has to come first.
        assertEquals(1f, FlashAudioPlayback.clampSpeed(Float.NaN))
        assertEquals(1f, FlashAudioPlayback.clampSpeed(Float.POSITIVE_INFINITY))
        assertEquals(1f, FlashAudioPlayback.clampSpeed(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun `a finished clip restarts at zero and a paused one keeps its position`() {
        assertEquals(0L, FlashAudioPlayback.restartPositionMs(playbackEnded = true, positionMs = 41_000L))
        assertEquals(0L, FlashAudioPlayback.restartPositionMs(playbackEnded = true, positionMs = 0L))
        // A paused clip resumes exactly where it stopped; a seek reuses the same normalisation.
        assertEquals(12_500L, FlashAudioPlayback.restartPositionMs(playbackEnded = false, positionMs = 12_500L))
        assertEquals(0L, FlashAudioPlayback.restartPositionMs(playbackEnded = false, positionMs = 0L))
    }

    @Test
    fun `a negative position is normalised to zero`() {
        // A player that has not prepared yet reports -1 (Media3 uses C.TIME_UNSET for "unknown"), and
        // the waveform must not render a negative scrub.
        assertEquals(0L, FlashAudioPlayback.restartPositionMs(playbackEnded = false, positionMs = -1L))
        assertEquals(0L, FlashAudioPlayback.restartPositionMs(playbackEnded = false, positionMs = Long.MIN_VALUE))
    }

    @Test
    fun `the accepted range is the one the speed pill is expected to stay inside`() {
        // MIN_SPEED..MAX_SPEED is a hard contract, not a suggestion: this is the range the UI test in
        // `:ui:chat` asserts every offered speed falls into, so a widened player clamp is free.
        assertTrue(FlashAudioPlayback.MIN_SPEED < FlashAudioPlayback.MAX_SPEED)
        assertEquals(FlashAudioPlayback.MIN_SPEED, FlashAudioPlayback.clampSpeed(Float.MIN_VALUE))
    }
}
