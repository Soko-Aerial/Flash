package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashVoiceAttachmentUi
import com.transfer.flash.ui.shims.FlashAudioPlayback
import com.transfer.flash.ui.shims.FlashAudioPlaybackState
import com.transfer.flash.ui.shims.FlashAudioPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlashVoiceLogicTest {

    @Test
    fun `duration formats as m-ss`() {
        assertEquals("0:00", FlashVoiceMath.formatDuration(0L))
        assertEquals("0:05", FlashVoiceMath.formatDuration(5_000L))
        assertEquals("0:59", FlashVoiceMath.formatDuration(59_999L))
        assertEquals("1:00", FlashVoiceMath.formatDuration(60_000L))
        assertEquals("23:04", FlashVoiceMath.formatDuration(1_384_000L))
        assertEquals("0:00", FlashVoiceMath.formatDuration(-3_000L))
    }

    @Test
    fun `amplitudes resample to exactly the requested bar count`() {
        val amplitudes = List(120) { it % 100 }
        val bars = FlashVoiceMath.bucketAmplitudes(amplitudes, 40)

        assertEquals(40, bars.size)
        assertTrue(bars.all { it in FlashVoiceMath.MIN_BAR_HEIGHT..1f })
    }

    @Test
    fun `bucketing preserves peaks within each bucket`() {
        // 4 samples -> 2 buckets; bucket 0 covers samples 0-1 (peak 80), bucket 1 covers 2-3 (peak 100)
        val bars = FlashVoiceMath.bucketAmplitudes(listOf(10, 80, 5, 100), 2)

        assertEquals(0.8f, bars[0])
        assertEquals(1.0f, bars[1])
    }

    @Test
    fun `empty amplitudes produce minimal visible bars`() {
        val bars = FlashVoiceMath.bucketAmplitudes(emptyList(), 12)

        assertEquals(12, bars.size)
        assertTrue(bars.all { it == FlashVoiceMath.MIN_BAR_HEIGHT })
    }

    @Test
    fun `tap fraction clamps into zero one range`() {
        assertEquals(0f, FlashVoiceMath.fractionForTap(tapX = -20f, widthPx = 400f))
        assertEquals(0.25f, FlashVoiceMath.fractionForTap(tapX = 100f, widthPx = 400f))
        assertEquals(1f, FlashVoiceMath.fractionForTap(tapX = 500f, widthPx = 400f))
        assertEquals(0f, FlashVoiceMath.fractionForTap(tapX = 50f, widthPx = 0f))
    }

    @Test
    fun `tap maps to snapped bar index`() {
        assertEquals(0, FlashVoiceMath.barIndexForTap(tapX = 5f, widthPx = 400f, barCount = 40))
        assertEquals(10, FlashVoiceMath.barIndexForTap(tapX = 100f, widthPx = 400f, barCount = 40))
        assertEquals(39, FlashVoiceMath.barIndexForTap(tapX = 399f, widthPx = 400f, barCount = 40))
        assertEquals(0, FlashVoiceMath.barIndexForTap(tapX = 100f, widthPx = 0f, barCount = 40))
    }

    @Test
    fun `elapsed derives from seek fraction`() {
        assertEquals(0L, FlashVoiceMath.elapsedForFraction(0f, 23_000L))
        assertEquals(11_500L, FlashVoiceMath.elapsedForFraction(0.5f, 23_000L))
        assertEquals(23_000L, FlashVoiceMath.elapsedForFraction(1.5f, 23_000L))
        assertEquals(0L, FlashVoiceMath.elapsedForFraction(0.5f, 0L))
    }

    @Test
    fun `speed cycles one x one point five two back`() {
        assertEquals(1.5f, FlashVoiceMath.nextPlaybackSpeed(1.0f))
        assertEquals(2.0f, FlashVoiceMath.nextPlaybackSpeed(1.5f))
        assertEquals(1.0f, FlashVoiceMath.nextPlaybackSpeed(2.0f))
    }

    @Test
    fun `speed labels match cycle values`() {
        assertEquals("1×", FlashVoiceMath.speedLabel(1.0f))
        assertEquals("1.5×", FlashVoiceMath.speedLabel(1.5f))
        assertEquals("2×", FlashVoiceMath.speedLabel(2.0f))
    }

    @Test
    fun `every speed the pill can offer falls inside the player's accepted range`() {
        // The UI↔player contract behind Task 3. The pill only ever produces 1x/1.5x/2x, and the
        // player clamps defensively (`FlashAudioPlayback.clampSpeed`) because the Android decoder
        // throws outside 0.5x..3x. Both may drift independently — a new 3x pill, a future 0.25x —
        // so this walks the whole plausible input space (`nextPlaybackSpeed` is defined for any
        // Float, including the stale/restored values the bubble can hold) and asserts the two sides
        // agree. Widening a clamp or adding a speed therefore fails here, in one cheap common test,
        // instead of on a phone where the note just stops playing.
        var step = -12
        while (step <= 20) {
            val requested = step * 0.25f
            val offered = FlashVoiceMath.nextPlaybackSpeed(requested)
            assertTrue(
                offered in FlashAudioPlayback.MIN_SPEED..FlashAudioPlayback.MAX_SPEED,
                "nextPlaybackSpeed($requested) offered $offered, outside " +
                    "${FlashAudioPlayback.MIN_SPEED}..${FlashAudioPlayback.MAX_SPEED}",
            )
            step++
        }
    }

    @Test
    fun `legacy elapsed heuristic retains its contract for callers without an explicit state`() {
        assertFalse(FlashVoiceMath.playbackEnded(elapsedMs = 4_000L, durationMs = 23_000L, playerReportsPlaying = false))
        assertTrue(FlashVoiceMath.playbackEnded(elapsedMs = 23_000L, durationMs = 23_000L, playerReportsPlaying = false))
        assertFalse(FlashVoiceMath.playbackEnded(elapsedMs = 22_999L, durationMs = 23_000L, playerReportsPlaying = true))
        assertTrue(FlashVoiceMath.playbackEnded(elapsedMs = 1_000L, durationMs = 0L, playerReportsPlaying = false))
        assertFalse(FlashVoiceMath.playbackEnded(elapsedMs = 1_000L, durationMs = 0L, playerReportsPlaying = true))
    }

    @Test
    fun `a short decoder EOF releases the claim and replays from zero`() {
        val coordinator = FlashVoicePlaybackCoordinator
        val audio = TestAudioPlayer(state = FlashAudioPlaybackState.Ended, position = 2_250L)
        val key = "voice-with-inexact-duration"
        coordinator.claim(key)
        try {
            val ended = coordinator.sample(key, audio)
            assertEquals(FlashAudioPlaybackState.Ended, ended)
            assertFalse(ended.keepsVoicePlaybackClaim)
            assertNull(coordinator.activePlaybackKey)
            assertEquals(23_000L, FlashVoiceMath.playbackElapsedMs(ended, audio.positionMs(), 23_000L))
            assertEquals(2_250L, FlashVoiceMath.playbackElapsedMs(ended, audio.positionMs(), 0L))

            coordinator.play(key, audio, replay = ended == FlashAudioPlaybackState.Ended)
            assertEquals(listOf("seek:0", "play"), audio.calls)
            assertEquals(key, coordinator.activePlaybackKey)
        } finally {
            coordinator.release(key)
        }
    }

    @Test
    fun `buffering and transient focus loss retain the claim while pause and failure release it`() {
        val coordinator = FlashVoicePlaybackCoordinator
        val audio = TestAudioPlayer(state = FlashAudioPlaybackState.Buffering, position = 3_100L)
        val key = "voice-with-focus-change"
        try {
            for (state in listOf(FlashAudioPlaybackState.Buffering, FlashAudioPlaybackState.PausedTransient)) {
                coordinator.claim(key)
                audio.state = state
                val observed = coordinator.sample(key, audio)
                assertTrue(observed.keepsVoicePlaybackClaim)
                assertEquals(key, coordinator.activePlaybackKey)
                assertEquals(3_100L, FlashVoiceMath.playbackElapsedMs(observed, audio.positionMs(), 23_000L))
            }
            for (state in listOf(FlashAudioPlaybackState.Paused, FlashAudioPlaybackState.Failed)) {
                coordinator.claim(key)
                audio.state = state
                val observed = coordinator.sample(key, audio)
                assertFalse(observed.keepsVoicePlaybackClaim)
                assertNull(coordinator.activePlaybackKey)
                assertEquals(3_100L, FlashVoiceMath.playbackElapsedMs(observed, audio.positionMs(), 23_000L))
            }
            coordinator.play(key, audio, replay = false)
            assertEquals(listOf("play"), audio.calls)
        } finally {
            coordinator.release(key)
        }
    }

    private class TestAudioPlayer(
        var state: FlashAudioPlaybackState,
        private var position: Long,
    ) : FlashAudioPlayer {
        val calls = mutableListOf<String>()

        override fun play() {
            calls += "play"
        }

        override fun pause() = Unit
        override fun seekTo(ms: Long) {
            position = ms
            calls += "seek:$ms"
        }

        override fun setSpeed(speed: Float) = Unit
        override fun positionMs(): Long = position
        override fun isPlaying(): Boolean = state == FlashAudioPlaybackState.Playing
        override fun playbackState(): FlashAudioPlaybackState = state
        override fun release() = Unit
    }

    @Test
    fun `trailing label shows total when untouched or finished`() {
        assertEquals("0:23", FlashVoiceMath.trailingLabel(elapsedMs = 0L, durationMs = 23_000L, hasStarted = false))
        assertEquals("0:23", FlashVoiceMath.trailingLabel(elapsedMs = 23_000L, durationMs = 23_000L, hasStarted = true))
    }

    @Test
    fun `trailing label shows remaining countdown while mid-playback`() {
        assertEquals("-0:12", FlashVoiceMath.trailingLabel(elapsedMs = 11_000L, durationMs = 23_000L, hasStarted = true))
        assertEquals("-0:23", FlashVoiceMath.trailingLabel(elapsedMs = 0L, durationMs = 23_000L, hasStarted = true))
    }

    @Test
    fun `played bar count tracks progress and clamps`() {
        assertEquals(0, FlashVoiceMath.playedBarCount(elapsedMs = 0L, durationMs = 23_000L, barCount = 40))
        assertEquals(20, FlashVoiceMath.playedBarCount(elapsedMs = 11_500L, durationMs = 23_000L, barCount = 40))
        assertEquals(40, FlashVoiceMath.playedBarCount(elapsedMs = 30_000L, durationMs = 23_000L, barCount = 40))
        assertEquals(0, FlashVoiceMath.playedBarCount(elapsedMs = 5_000L, durationMs = 0L, barCount = 40))
    }

    @Test
    fun `voice attachment model carries waveform metadata`() {
        val voice = FlashVoiceAttachmentUi(
            id = "voice-9",
            uri = "file://voice/clip.aac",
            durationMs = 41_500L,
            amplitudes = listOf(10, 90, 50),
        )

        assertEquals("voice-9", voice.id)
        assertEquals(41_500L, voice.durationMs)
        assertEquals(3, voice.amplitudes.size)
        assertEquals("audio/aac", voice.mimeType)
    }

    @Test
    fun `demo elapsed advances proportionally at 1_5x and 2x speeds`() {
        // 1.5f.toLong() used to truncate to 1L and play at 1x speed.
        assertEquals(150L, FlashVoiceMath.advanceDemoElapsedMs(0L, 10_000L, tickMs = 100L, playbackSpeed = 1.5f))
        assertEquals(200L, FlashVoiceMath.advanceDemoElapsedMs(0L, 10_000L, tickMs = 100L, playbackSpeed = 2.0f))
        assertEquals(10_000L, FlashVoiceMath.advanceDemoElapsedMs(9_950L, 10_000L, tickMs = 100L, playbackSpeed = 1.5f))
    }

    @Test
    fun `playback coordinator tracks single active key and ignores stale release`() {
        FlashVoicePlaybackCoordinator.claim("card-a")
        assertEquals("card-a", FlashVoicePlaybackCoordinator.activePlaybackKey)

        FlashVoicePlaybackCoordinator.claim("card-b")
        assertEquals("card-b", FlashVoicePlaybackCoordinator.activePlaybackKey)

        FlashVoicePlaybackCoordinator.release("card-a")
        assertEquals("card-b", FlashVoicePlaybackCoordinator.activePlaybackKey)

        FlashVoicePlaybackCoordinator.release("card-b")
        assertEquals(null, FlashVoicePlaybackCoordinator.activePlaybackKey)
    }

    @Test
    fun `trailing display second key stays stable across sub-second ticks and matches trailingLabel`() {
        val durationMs = 23_000L
        // Untouched & finished encode total duration sentinel identically.
        assertEquals(
            FlashVoiceMath.trailingDisplaySecondKey(0L, durationMs, hasStarted = false),
            FlashVoiceMath.trailingDisplaySecondKey(durationMs, durationMs, hasStarted = true),
        )
        assertEquals(
            FlashVoiceMath.trailingLabel(0L, durationMs, hasStarted = false),
            FlashVoiceMath.formatTrailingKey(FlashVoiceMath.trailingDisplaySecondKey(0L, durationMs, hasStarted = false)),
        )

        // Sub-second 100ms ticks inside remaining 22s (elapsed 100..1000ms) yield the exact same key.
        val keyAt100 = FlashVoiceMath.trailingDisplaySecondKey(100L, durationMs, hasStarted = true)
        val keyAt500 = FlashVoiceMath.trailingDisplaySecondKey(500L, durationMs, hasStarted = true)
        val keyAt1000 = FlashVoiceMath.trailingDisplaySecondKey(1_000L, durationMs, hasStarted = true)
        assertEquals(keyAt100, keyAt500)
        assertEquals(keyAt100, keyAt1000)
        assertEquals("-0:22", FlashVoiceMath.formatTrailingKey(keyAt100))

        // Crossing into the next whole second (1100ms -> remaining 21.9s) changes the key.
        val keyAt1100 = FlashVoiceMath.trailingDisplaySecondKey(1_100L, durationMs, hasStarted = true)
        assertEquals(21L, keyAt1100)
        assertEquals("-0:21", FlashVoiceMath.formatTrailingKey(keyAt1100))

        // Verify parity with trailingLabel across every 100ms tick of a 5-second clip.
        for (elapsed in 0L..5_500L step 100L) {
            for (started in listOf(false, true)) {
                val expected = FlashVoiceMath.trailingLabel(elapsed, 5_000L, started)
                val actual = FlashVoiceMath.formatTrailingKey(
                    FlashVoiceMath.trailingDisplaySecondKey(elapsed, 5_000L, started),
                )
                assertEquals(expected, actual, "Mismatch at elapsed=$elapsed started=$started")
            }
        }
    }
}
