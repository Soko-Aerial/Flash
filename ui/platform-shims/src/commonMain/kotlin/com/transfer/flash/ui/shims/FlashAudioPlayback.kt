package com.transfer.flash.ui.shims

/**
 * The two numeric decisions every voice-note player has to agree on, kept pure and shared.
 *
 * Why this exists rather than being inlined in each actual: the Android player hands the speed
 * straight to a native decoder (an `IllegalArgumentException` there kills playback), and the UI's
 * speed pill decides which values it is ever asked to apply. Pinning the accepted range here means a
 * bogus value (a stale preference, a future 4x pill, a corrupt restored state) degrades to normal
 * speed instead of throwing, and a test can prove it without a device, a decoder or a mixer.
 *
 * **The UI never asks for 0.5x or 3x.** The pill cycles 1x / 1.5x / 2x (`FlashVoiceMath.nextPlaybackSpeed`).
 * [MIN_SPEED]/[MAX_SPEED] are the *accepted* bounds, not offered speeds: they keep both players and
 * `StreamingWsola` safe for a corrupt or future value, and the WSOLA tests exercise them so the
 * bounds stay correct. No product path reaches them today (ADR-384).
 */
public object FlashAudioPlayback {
    public const val MIN_SPEED: Float = 0.5f
    public const val MAX_SPEED: Float = 3.0f

    /**
     * Clamps a requested speed; NaN/±Infinity fall back to 1x.
     *
     * The non-finite guard is not defensive noise: a speed derived by dividing by a zero-length
     * duration (`elapsed / duration`) is exactly how a half-written voice attachment produces `NaN`,
     * and `coerceIn` propagates `NaN` unchanged rather than rejecting it.
     */
    public fun clampSpeed(speed: Float): Float {
        if (speed.isNaN() || speed.isInfinite()) return 1f
        return speed.coerceIn(MIN_SPEED, MAX_SPEED)
    }

    /**
     * 0 when a finished clip must restart, otherwise the unchanged position.
     *
     * A note that has played to its end is parked at its last millisecond; asking a player to start
     * from there is a silent no-op, so both hosts restart from zero instead — the behaviour
     * `android.media.MediaPlayer.start()` had, and what tapping a finished bubble must keep doing.
     */
    public fun restartPositionMs(playbackEnded: Boolean, positionMs: Long): Long =
        if (playbackEnded) 0L else positionMs.coerceAtLeast(0L)
}
