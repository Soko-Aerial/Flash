package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class FlashVideoPlayerMathTest {

    @Test
    fun `forward jumps accumulate and stop at the end without starting paused playback`() {
        val playback = FlashVideoPlayback(autoPlay = true)
        playback.update(duration = 24_000, position = 2_000, atEnd = false)
        playback.pause()

        assertEquals(10_000L, playback.skipForward())
        playback.update(duration = 24_000, position = 2_050, atEnd = false)
        assertEquals(10_000L, playback.skipForward())
        assertEquals(2_000L, playback.skipForward())
        assertEquals(0L, playback.skipForward())
        assertEquals(24_000L, playback.seekToMs)
        assertEquals(false, playback.playing)
    }

    @Test
    fun `play click toggles play state during normal playback without seeking`() {
        val pausedResult = FlashVideoPlayerMath.onPlayClick(isCompleted = false, isPlaying = true)
        assertEquals(false, pausedResult.isCompleted)
        assertEquals(false, pausedResult.isPlaying)
        assertNull(pausedResult.seekToTarget)

        val resumedResult = FlashVideoPlayerMath.onPlayClick(isCompleted = false, isPlaying = false)
        assertEquals(false, resumedResult.isCompleted)
        assertEquals(true, resumedResult.isPlaying)
        assertNull(resumedResult.seekToTarget)
    }

    @Test
    fun `replay click resets completed, targets 0L seek, and starts playing`() {
        val replayResult = FlashVideoPlayerMath.onPlayClick(isCompleted = true, isPlaying = false)
        assertEquals(false, replayResult.isCompleted)
        assertEquals(true, replayResult.isPlaying)
        assertEquals(0L, replayResult.seekToTarget)
    }

    @Test
    fun `onSeekHandled resets seek target to null`() {
        val reset = FlashVideoPlayerMath.onSeekHandled()
        assertNull(reset)
    }

    @Test
    fun `subsequent replays trigger seek change when reset on handled`() {
        var seekTarget: Long? = null

        // 1. First replay
        val firstClick = FlashVideoPlayerMath.onPlayClick(isCompleted = true, isPlaying = false)
        seekTarget = firstClick.seekToTarget
        assertEquals(0L, seekTarget)

        // 2. Platform surface dispatches seek and clears target
        seekTarget = FlashVideoPlayerMath.onSeekHandled()
        assertNull(seekTarget)

        // 3. Second replay after completing playback again
        val secondClick = FlashVideoPlayerMath.onPlayClick(isCompleted = true, isPlaying = false)
        val previousTarget = seekTarget
        seekTarget = secondClick.seekToTarget

        // State changes from null -> 0L, ensuring LaunchedEffect(seekToMs) fires on subsequent replays
        assertEquals(0L, seekTarget)
        assertNotEquals(previousTarget, seekTarget)
    }

    @Test
    fun `unhandled seek target causes subsequent replay to skip state change`() {
        var seekTarget: Long? = null

        // 1. First replay
        val firstClick = FlashVideoPlayerMath.onPlayClick(isCompleted = true, isPlaying = false)
        seekTarget = firstClick.seekToTarget
        assertEquals(0L, seekTarget)

        // Bug scenario (F47): onSeekHandled is omitted, leaving seekTarget = 0L
        // 2. Second replay
        val secondClick = FlashVideoPlayerMath.onPlayClick(isCompleted = true, isPlaying = false)
        val previousTarget = seekTarget
        seekTarget = secondClick.seekToTarget

        // Bug evidence: target did not change (0L == 0L), skipping seek on subsequent replay
        assertEquals(previousTarget, seekTarget)
    }

    @Test
    fun `error state hides playback controls while keeping top close bar visible`() {
        assertEquals(false, FlashVideoPlayerMath.showPlaybackControls("Video playback isn't available yet"))
        assertEquals(true, FlashVideoPlayerMath.showPlaybackControls(null))
        assertEquals(
            true,
            FlashVideoPlayerMath.showTopBar(
                errorMessage = "Video playback isn't available yet",
                controlsVisible = false,
                isPlaying = false,
            ),
        )
        assertEquals(
            false,
            FlashVideoPlayerMath.showTopBar(
                errorMessage = null,
                controlsVisible = false,
                isPlaying = true,
            ),
        )
        assertEquals(
            true,
            FlashVideoPlayerMath.showTopBar(
                errorMessage = null,
                controlsVisible = true,
                isPlaying = true,
            ),
        )
    }

    @Test
    fun `mute state toggles and restored playback seeks to saved position`() {
        val playback = FlashVideoPlayback(
            autoPlay = true,
            initialStarted = true,
            initialPositionMs = 12_500L,
            initialCompleted = false,
            initialMuted = true,
        )
        assertEquals(true, playback.started)
        assertEquals(true, playback.playing)
        assertEquals(12_500L, playback.positionMs)
        assertEquals(12_500L, playback.seekToMs)
        assertEquals(true, playback.isMuted)

        playback.toggleMute()
        assertEquals(false, playback.isMuted)
        playback.toggleMute()
        assertEquals(true, playback.isMuted)
    }

    @Test
    fun `the playhead advances between reports only while playing and never past a stall cap`() {
        fun at(now: Long, advancing: Boolean = true, matches: Boolean = true) =
            FlashVideoPlayerMath.interpolatedPositionMs(
                reportedMs = 10_000L,
                reportedAtFrameMs = 1_000L,
                frameNowMs = now,
                sampleMatches = matches,
                advancing = advancing,
                durationMs = 60_000L,
            )
        kotlin.test.assertEquals(10_000L, at(1_000L))
        kotlin.test.assertEquals(10_150L, at(1_150L))
        kotlin.test.assertEquals(10_000L + FlashVideoPlayerMath.MAX_INTERPOLATION_MS, at(5_000L), "a stall stops the playhead")
        kotlin.test.assertEquals(10_000L, at(1_150L, advancing = false), "paused or buffering does not move")
        kotlin.test.assertEquals(10_000L, at(1_150L, matches = false), "a new report is shown as reported")
        kotlin.test.assertEquals(
            60_000L,
            FlashVideoPlayerMath.interpolatedPositionMs(59_900L, 0L, 300L, true, true, 60_000L),
            "never past the end",
        )
    }

    @Test
    fun `the buffering pill quotes the received share and never claims 100 percent`() {
        kotlin.test.assertEquals(null, FlashVideoPlayerMath.receivingLabel(-1f))
        kotlin.test.assertEquals("Receiving · 43%", FlashVideoPlayerMath.receivingLabel(0.43f))
        kotlin.test.assertEquals("Receiving · 99%", FlashVideoPlayerMath.receivingLabel(1f))
    }
}
