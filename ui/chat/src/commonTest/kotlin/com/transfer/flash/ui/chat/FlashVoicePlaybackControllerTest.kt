package com.transfer.flash.ui.chat

import com.transfer.flash.ui.shims.FlashAudioFailure
import com.transfer.flash.ui.shims.FlashAudioPlaybackState
import com.transfer.flash.ui.shims.FlashAudioPlayer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * UI-019 revision 2026-12-01 (TGFIX voice findings 1 and 2, ADR-384): the controller shows what the
 * player does, the failed state carries a reason and a retry, and the playhead interpolates between
 * samples without stepping back.
 */
class FlashVoicePlaybackControllerTest {
    private var now = 1_000_000_000L
    private val keys = mutableListOf<String>()

    @AfterTest
    fun releaseClaims() {
        keys.forEach { FlashVoicePlaybackCoordinator.release(it) }
    }

    private fun controller(player: FlashAudioPlayer?, durationMs: Long = 10_000L, key: String = "k${keys.size}") =
        FlashVoicePlaybackController(key, player, durationMs, clockNanos = { now }).also { keys += key }

    private fun advanceMs(ms: Long) {
        now += ms * 1_000_000L
    }

    // ------------------------------------------------------------------ single source of truth

    @Test
    fun `scrubbing a finished note follows a player that resumes by itself and keeps the claim honest`() {
        // Media3 before the ERROR-1079 fix: playWhenReady stays true at the end, so a seek resumes.
        val player = Media3LikePlayer(autoResumeAfterEnd = true)
        val c = controller(player)
        c.play()
        player.finish()
        advanceMs(100)
        c.frame()
        assertEquals(FlashAudioPlaybackState.Ended, c.state)
        assertNull(FlashVoicePlaybackCoordinator.activePlaybackKey)

        c.seek(0.5f)

        assertEquals(FlashAudioPlaybackState.Playing, c.state, "the card showed Paused while audio played")
        assertTrue(c.isPlaying)
        assertEquals(c.key, FlashVoicePlaybackCoordinator.activePlaybackKey, "a playing note held no claim")
        // And another note still pauses it.
        FlashVoicePlaybackCoordinator.claim("other")
        keys += "other"
        c.onActiveKeyChanged("other")
        assertFalse(player.playWhenReady)
        assertEquals(FlashAudioPlaybackState.Paused, c.state)
    }

    @Test
    fun `scrubbing a finished note stays paused with the fixed player`() {
        val player = Media3LikePlayer(autoResumeAfterEnd = false)
        val c = controller(player)
        c.play()
        player.finish()
        advanceMs(100)
        c.frame()

        c.seek(0.25f)

        assertEquals(FlashAudioPlaybackState.Paused, c.state)
        assertFalse(c.isPlaying)
        assertNull(FlashVoicePlaybackCoordinator.activePlaybackKey)
        assertEquals(2_500L, c.effectiveMs())
    }

    @Test
    fun `play after the end replays from zero and pause re-reads the player`() {
        val player = Media3LikePlayer(autoResumeAfterEnd = false)
        val c = controller(player)
        c.play()
        player.finish()
        advanceMs(100)
        c.frame()

        c.play()
        assertEquals(listOf("seek:0"), player.seeks.takeLast(1))
        assertEquals(FlashAudioPlaybackState.Playing, c.state)
        assertEquals(0L, c.effectiveMs())

        c.pause()
        assertEquals(FlashAudioPlaybackState.Paused, c.state)
        assertNull(FlashVoicePlaybackCoordinator.activePlaybackKey)
    }

    // ------------------------------------------------------------------ failure and retry

    @Test
    fun `a failure shows its reason once and a retry clears it`() {
        val player = Media3LikePlayer(autoResumeAfterEnd = false)
        val c = controller(player)
        player.failOnPlay = FlashAudioFailure.UnsupportedFormat

        c.play()

        assertTrue(c.isFailed)
        assertEquals(FlashAudioFailure.UnsupportedFormat, c.failure)
        assertEquals("Can't play this format on this device", FlashVoiceMath.failureSentence(c.failure))
        assertEquals(1, c.failureSerial)
        assertNull(FlashVoicePlaybackCoordinator.activePlaybackKey)
        advanceMs(100)
        c.frame()
        assertEquals(1, c.failureSerial, "a repeated sample of the same failure must not shake again")

        player.failOnPlay = null
        c.toggle() // the Retry badge

        assertFalse(c.isFailed)
        assertNull(c.failure)
        assertEquals(FlashAudioPlaybackState.Playing, c.state)
        assertEquals(2, player.plays)
    }

    @Test
    fun `a failure while playing is picked up by the next sample`() {
        val player = Media3LikePlayer(autoResumeAfterEnd = false)
        val c = controller(player)
        c.play()
        player.failNow(FlashAudioFailure.OutputUnavailable)
        advanceMs(100)
        c.frame()

        assertTrue(c.isFailed)
        assertEquals(FlashAudioFailure.OutputUnavailable, c.failure)
        assertFalse(c.isPlaying)
        assertNull(FlashVoicePlaybackCoordinator.activePlaybackKey)
    }

    @Test
    fun `every failure has a sentence`() {
        val sentences = (FlashAudioFailure.entries.map { it } + listOf<FlashAudioFailure?>(null))
            .map(FlashVoiceMath::failureSentence)
        assertTrue(sentences.all { it.isNotBlank() && it.length <= 40 }, sentences.toString())
        assertEquals(FlashAudioFailure.entries.size, sentences.dropLast(1).toSet().size)
    }

    // ------------------------------------------------------------------ frame interpolation

    @Test
    fun `frames between samples advance at the playback speed and never step back`() {
        val player = Media3LikePlayer(autoResumeAfterEnd = false)
        val c = controller(player)
        c.cycleSpeed() // 1.5x
        c.play()
        player.position = 1_000L
        advanceMs(100)
        c.frame() // sample at 1000
        assertEquals(1_000f, c.displayMs)

        advanceMs(16)
        c.frame()
        assertEquals(1_024f, c.displayMs, 0.5f)

        repeat(5) {
            advanceMs(16)
            c.frame()
        }
        assertEquals(1_144f, c.displayMs, 0.5f)

        // The next sample is a little behind the display (desktop per-write steps): no backward step.
        player.position = 1_120L
        advanceMs(4)
        c.frame()
        assertTrue(c.displayMs >= 1_144f - 0.5f, "display stepped back to ${c.displayMs}")
    }

    @Test
    fun `a stalled sampler cannot run the playhead away`() {
        assertEquals(
            1_250f,
            FlashVoiceMath.interpolatePositionMs(1_000f, 0L, 5_000_000_000L, speed = 2f, durationMs = 10_000L),
        )
        assertEquals(
            10_000f,
            FlashVoiceMath.interpolatePositionMs(9_900f, 0L, 200_000_000L, speed = 1f, durationMs = 10_000L),
        )
        assertEquals(500f, FlashVoiceMath.interpolatePositionMs(500f, 10L, 5L, speed = 1f, durationMs = 10_000L))
    }

    @Test
    fun `reconcile keeps a slightly ahead display but snaps to seeks and stalls`() {
        assertEquals(1_100f, FlashVoiceMath.reconcilePositionMs(displayedMs = 1_100f, sampledMs = 1_000f))
        assertEquals(1_200f, FlashVoiceMath.reconcilePositionMs(displayedMs = 1_100f, sampledMs = 1_200f))
        assertEquals(500f, FlashVoiceMath.reconcilePositionMs(displayedMs = 1_100f, sampledMs = 500f))
    }

    @Test
    fun `demo playback advances on the clock at speed and ends`() {
        val c = controller(player = null, durationMs = 1_000L)
        c.play()
        assertEquals(c.key, FlashVoicePlaybackCoordinator.activePlaybackKey)
        advanceMs(400)
        c.frame()
        assertEquals(400f, c.displayMs, 0.5f)
        c.cycleSpeed() // 1.5x
        advanceMs(200)
        c.frame()
        assertEquals(700f, c.displayMs, 0.5f)
        advanceMs(400)
        c.frame()
        assertEquals(FlashAudioPlaybackState.Ended, c.state)
        assertEquals(1_000f, c.displayMs)
        assertNull(FlashVoicePlaybackCoordinator.activePlaybackKey)
    }

    // ------------------------------------------------------------------ motion math

    @Test
    fun `rise-in staggers bars, overshoots a little and settles at full height`() {
        assertEquals(0f, FlashVoiceMath.riseScale(0f, bar = 0), 1e-4f)
        assertEquals(0f, FlashVoiceMath.riseScale(100f, bar = 10), 1e-4f) // bar 10 starts at 120 ms
        var peak = 0f
        var t = 0f
        while (t <= FlashVoiceMath.ENTRANCE_BAR_MS) {
            peak = maxOf(peak, FlashVoiceMath.riseScale(t, bar = 0))
            t += 1f
        }
        assertTrue(peak in 1.05f..1.12f, "peak $peak")
        assertEquals(1f, FlashVoiceMath.riseScale(FlashVoiceMath.ENTRANCE_TOTAL_MS, bar = 39), 1e-4f)
    }

    @Test
    fun `scrub lift magnifies the bar under the finger most and fades over two neighbours`() {
        assertEquals(0.6f, FlashVoiceMath.scrubLift(5, 5))
        assertEquals(0.33f, FlashVoiceMath.scrubLift(4, 5))
        assertEquals(0.12f, FlashVoiceMath.scrubLift(7, 5))
        assertEquals(0f, FlashVoiceMath.scrubLift(8, 5))
        assertEquals(0f, FlashVoiceMath.scrubLift(5, -1))
    }

    @Test
    fun `the entrance plays once per id and the registry stays bounded`() {
        val id = "entrance-${now}"
        assertTrue(FlashVoiceEntranceRegistry.claim(id))
        assertFalse(FlashVoiceEntranceRegistry.claim(id))
        repeat(200) { FlashVoiceEntranceRegistry.claim("filler-$now-$it") }
        // Evicted after 128 newer ids: bounded, and a note far out of the window may play again.
        assertTrue(FlashVoiceEntranceRegistry.claim(id))
    }

    /**
     * Models the Media3 behaviour that matters here: `play()` -> Playing, the end parks the player at
     * Ended, and (with [autoResumeAfterEnd]) a seek after the end resumes because `playWhenReady`
     * stayed true.
     */
    private class Media3LikePlayer(private val autoResumeAfterEnd: Boolean) : FlashAudioPlayer {
        var playWhenReady = false
        var position = 0L
        var plays = 0
        var failOnPlay: FlashAudioFailure? = null
        val seeks = mutableListOf<String>()
        private var state = FlashAudioPlaybackState.Idle
        private var failure: FlashAudioFailure? = null

        fun finish() {
            position = 10_000L
            state = FlashAudioPlaybackState.Ended
            if (!autoResumeAfterEnd) playWhenReady = false
        }

        fun failNow(reason: FlashAudioFailure) {
            state = FlashAudioPlaybackState.Failed
            failure = reason
            playWhenReady = false
        }

        override fun play() {
            plays++
            failure = null
            failOnPlay?.let {
                failNow(it)
                return
            }
            playWhenReady = true
            state = FlashAudioPlaybackState.Playing
        }

        override fun pause() {
            playWhenReady = false
            if (state != FlashAudioPlaybackState.Ended) state = FlashAudioPlaybackState.Paused
        }

        override fun seekTo(ms: Long) {
            seeks += "seek:$ms"
            position = ms
            if (state == FlashAudioPlaybackState.Ended) {
                state = if (playWhenReady) FlashAudioPlaybackState.Playing else FlashAudioPlaybackState.Paused
            }
        }

        override fun setSpeed(speed: Float) = Unit
        override fun positionMs(): Long = position
        override fun isPlaying(): Boolean = state == FlashAudioPlaybackState.Playing
        override fun playbackState(): FlashAudioPlaybackState = state
        override fun failure(): FlashAudioFailure? = failure
        override fun release() = Unit
    }
}
