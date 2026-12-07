package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Task 4 (F4): the viewer-side policy for a page whose file is still arriving.
 *
 * These replace the old source-grep checks with behaviour: the same `FlashMediaViewerMath`,
 * `FlashVideoPlayerMath` and `FlashVideoPlayback` the viewer calls, driven directly.
 */
class FlashProgressiveVideoWiringTest {

    @Test
    fun `a progressive page never offers save, share, forward or the system player`() {
        // Every one of those handlers uses the item's uri, which for an in-progress receive is the
        // pre-allocated, zero-filled destination.
        assertFalse(FlashMediaViewerMath.allowFileActions(progressiveActive = true))
        assertTrue(FlashMediaViewerMath.allowFileActions(progressiveActive = false))
    }

    @Test
    fun `a progressive stall keeps the scrubber so the user can seek back`() {
        // A broken local file hides the controls (there is nothing to do but close). A file that is
        // still arriving must keep them: seeking back into the received part is the recovery.
        assertFalse(FlashVideoPlayerMath.showPlaybackControls("Couldn't play this video"))
        assertTrue(FlashVideoPlayerMath.showPlaybackControls("Couldn't play this video", progressive = true))
        assertTrue(FlashVideoPlayerMath.showPlaybackControls(null))
    }

    @Test
    fun `dragging the scrubber after a stall retries playback`() {
        val playback = FlashVideoPlayback(autoPlay = true)
        // The player reported a duration before it stalled; the seek target is clamped to it.
        playback.update(duration = 10_000L, position = 0L, atEnd = false)
        playback.fail("The transfer stopped before this part arrived")
        assertEquals("The transfer stopped before this part arrived", playback.error)
        assertFalse(playback.playing)

        playback.dragPositionMs = 1_000L
        playback.finishSeek()

        // A stale error would keep the surface torn down; the retry re-prepares from the new spot.
        assertNull(playback.error)
        assertTrue(playback.playing)
        assertEquals(1_000L, playback.seekToMs)
        assertEquals(1_000L, playback.positionMs)
    }

    @Test
    fun `an ordinary seek does not resurrect a broken file`() {
        val playback = FlashVideoPlayback(autoPlay = true)
        playback.update(duration = 10_000L, position = 0L, atEnd = false)
        playback.dragPositionMs = 500L
        playback.finishSeek()

        assertNull(playback.error)
        assertEquals(500L, playback.seekToMs)
    }
}
