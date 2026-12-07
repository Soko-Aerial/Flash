package com.transfer.flash.ui.chat

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.transfer.flash.ui.shims.FlashAudioFailure
import com.transfer.flash.ui.shims.FlashAudioPlaybackState
import com.transfer.flash.ui.shims.FlashAudioPlayer

/**
 * Playback state of one voice note on screen, shared by [FlashVoiceMessageCard] and the Shared content
 * audio row (UI-019 revision 2026-12-01, ADR-384).
 *
 * The **player** is the single source of truth: after every command and on every sample the controller
 * re-reads `playbackState()` instead of keeping its own "is playing" flag. The card used to keep one, and
 * when the two disagreed (Android scrubbing a finished note restarted audio by itself, ERROR-1079) the UI
 * showed Paused, held no coordinator claim and froze its progress while audio played.
 *
 * With no player (previews, the sample conversation) the controller simulates playback on [clockNanos].
 *
 * [displayMs] is updated on every display frame while playing and must only be read in the draw phase
 * (or through `derivedStateOf`), so the card does not recompose per frame. Not thread-safe: every call
 * comes from the UI thread.
 */
@Stable
internal class FlashVoicePlaybackController(
    val key: String,
    private val player: FlashAudioPlayer?,
    val durationMs: Long,
    private val clockNanos: () -> Long = { System.nanoTime() },
) {
    /** The player's last reported state (a simulated one in demo mode). */
    var state: FlashAudioPlaybackState by mutableStateOf(player?.playbackState() ?: FlashAudioPlaybackState.Idle)
        private set

    /** Why the last attempt failed, while [state] is `Failed`. */
    var failure: FlashAudioFailure? by mutableStateOf(null)
        private set

    /** Increments on every new failure, so the card can shake once per failure and not per recomposition. */
    var failureSerial: Int by mutableIntStateOf(0)
        private set

    var speed: Float by mutableFloatStateOf(1f)
        private set

    /** True after the first play or seek: the label then counts down instead of showing the total. */
    var hasStarted: Boolean by mutableStateOf(false)
        private set

    /** Fraction under the finger while scrubbing; the committed seek happens on release. */
    var scrubFraction: Float? by mutableStateOf(null)
        private set

    private val display = mutableFloatStateOf(0f)

    /** Frame-interpolated position in ms. Read in draw only. */
    val displayMs: Float get() = display.floatValue

    private var anchorMs = 0f
    private var anchorNanos = 0L
    private var lastSampleNanos = Long.MIN_VALUE
    private var lastDemoNanos = Long.MIN_VALUE

    /** Showing Pause and holding the claim: playing, buffering, or paused by a transient focus loss. */
    val isPlaying: Boolean get() = state.keepsVoicePlaybackClaim

    val isFailed: Boolean get() = state == FlashAudioPlaybackState.Failed

    /** Position the UI shows: the scrub preview while dragging, else the interpolated position. */
    fun effectiveMs(): Long =
        scrubFraction?.let { FlashVoiceMath.elapsedForFraction(it, durationMs) } ?: displayMs.toLong()

    /** Played fraction 0..1 for drawing. */
    fun progressFraction(): Float =
        if (durationMs <= 0L) 0f else (effectiveMs().toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

    fun toggle() {
        if (isPlaying) pause() else play()
    }

    /** Plays, replays a finished note from zero, or retries a failed one. */
    fun play() {
        val now = clockNanos()
        val replay = state == FlashAudioPlaybackState.Ended
        if (replay) setDisplay(0f, now)
        hasStarted = true
        if (player == null) {
            if (durationMs > 0L && displayMs >= durationMs) setDisplay(0f, now)
            FlashVoicePlaybackCoordinator.claim(key)
            lastDemoNanos = now
            publish(FlashAudioPlaybackState.Playing)
            return
        }
        player.setSpeed(speed)
        FlashVoicePlaybackCoordinator.play(key, player, replay)
        sample(now)
    }

    fun pause() {
        val now = clockNanos()
        FlashVoicePlaybackCoordinator.pause(key, player)
        if (player == null) {
            publish(FlashAudioPlaybackState.Paused)
            setDisplay(displayMs, now)
        } else {
            sample(now)
        }
    }

    /** Another note took the single playback claim. */
    fun onActiveKeyChanged(active: String?) {
        if (isPlaying && active != key) pause()
    }

    fun scrub(fraction: Float) {
        scrubFraction = fraction.coerceIn(0f, 1f)
    }

    /** Commits the scrub preview, if any. */
    fun endScrub() {
        scrubFraction?.let { seek(it) }
        scrubFraction = null
    }

    fun seek(fraction: Float) {
        val now = clockNanos()
        scrubFraction = null
        val ms = FlashVoiceMath.elapsedForFraction(fraction, durationMs)
        hasStarted = true
        setDisplay(ms.toFloat(), now)
        if (player == null) {
            if (state == FlashAudioPlaybackState.Ended) publish(FlashAudioPlaybackState.Paused)
            return
        }
        player.seekTo(ms)
        // Re-read the player rather than assuming: a seek must never be what starts audio (ERROR-1079).
        val observed = player.playbackState()
        publish(observed)
        // Whatever the player did, the UI follows it: a player that resumed by itself is shown playing
        // and holds the claim (so another note still pauses it), one that did not is shown paused.
        if (observed.keepsVoicePlaybackClaim) {
            FlashVoicePlaybackCoordinator.claim(key)
        } else {
            FlashVoicePlaybackCoordinator.release(key)
        }
        lastSampleNanos = now
    }

    fun cycleSpeed() {
        val now = clockNanos()
        speed = FlashVoiceMath.nextPlaybackSpeed(speed)
        player?.setSpeed(speed)
        // Re-anchor so the new rate applies from now, not retroactively.
        setDisplay(displayMs, now)
        lastDemoNanos = now
    }

    /**
     * Advances the display. The card calls this on every display frame while [isPlaying] (or every
     * [FlashVoiceMath.TICK_MS] under reduce motion / ultra-low). The player is sampled at most every
     * [FlashVoiceMath.TICK_MS]; frames in between interpolate from the last sample.
     */
    fun frame() {
        val now = clockNanos()
        if (player == null) {
            advanceDemo(now)
            return
        }
        if (lastSampleNanos == Long.MIN_VALUE || now - lastSampleNanos >= TICK_NANOS) sample(now)
        if (state == FlashAudioPlaybackState.Playing) {
            display.floatValue = FlashVoiceMath.interpolatePositionMs(anchorMs, anchorNanos, now, speed, durationMs)
        }
    }

    private fun sample(now: Long) {
        val player = player ?: return
        val observed = FlashVoicePlaybackCoordinator.sample(key, player)
        publish(observed)
        val sampled = FlashVoiceMath.playbackElapsedMs(observed, player.positionMs(), durationMs).toFloat()
        val anchor = if (observed == FlashAudioPlaybackState.Playing) {
            FlashVoiceMath.reconcilePositionMs(displayMs, sampled)
        } else {
            sampled
        }
        setDisplay(anchor, now)
        lastSampleNanos = now
    }

    private fun advanceDemo(now: Long) {
        if (state != FlashAudioPlaybackState.Playing) return
        val last = if (lastDemoNanos == Long.MIN_VALUE) now else lastDemoNanos
        lastDemoNanos = now
        val next = displayMs + (now - last).coerceAtLeast(0L) / 1_000_000f * speed
        if (durationMs <= 0L || next >= durationMs) {
            setDisplay(durationMs.coerceAtLeast(0L).toFloat(), now)
            publish(FlashAudioPlaybackState.Ended)
            FlashVoicePlaybackCoordinator.release(key)
        } else {
            display.floatValue = next
        }
    }

    private fun publish(observed: FlashAudioPlaybackState) {
        if (observed == FlashAudioPlaybackState.Failed) {
            if (state != FlashAudioPlaybackState.Failed || failure == null) {
                failure = player?.failure() ?: FlashAudioFailure.PlaybackError
                failureSerial++
            }
        } else {
            failure = null
        }
        state = observed
    }

    private fun setDisplay(ms: Float, now: Long) {
        display.floatValue = ms
        anchorMs = ms
        anchorNanos = now
    }

    private companion object {
        const val TICK_NANOS = FlashVoiceMath.TICK_MS * 1_000_000L
    }
}
