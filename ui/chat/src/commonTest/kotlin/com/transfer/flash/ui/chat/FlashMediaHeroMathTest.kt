package com.transfer.flash.ui.chat

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Hero v2 (media-viewer.md, ADR-382): crop morph, return target, drag and release. */
class FlashMediaHeroMathTest {
    private val viewportW = 1000f
    private val viewportH = 2000f
    private val tile = Rect(100f, 400f, 400f, 700f) // 300 x 300 square tile

    private fun near(expected: Float, actual: Float, eps: Float = 0.01f) =
        assertTrue(abs(expected - actual) <= eps, "expected $expected, got $actual")

    @Test
    fun `reduced motion, ultra-low, minimal chrome and a missing rect all fall back to the fade`() {
        assertTrue(FlashMediaHeroMath.enabled(false, false, false, tile))
        assertFalse(FlashMediaHeroMath.enabled(true, false, false, tile))
        assertFalse(FlashMediaHeroMath.enabled(false, true, false, tile))
        assertFalse(FlashMediaHeroMath.enabled(false, false, true, tile))
        assertFalse(FlashMediaHeroMath.enabled(false, false, false, null))
        assertFalse(FlashMediaHeroMath.enabled(false, false, false, Rect(10f, 10f, 10f, 40f)))
    }

    @Test
    fun `at progress 0 the clipped photo covers exactly the tile, centred on it`() {
        val frame = FlashHeroFrame()
        // A 2:1 landscape photo fits the viewport as 1000 x 500.
        FlashMediaHeroMath.fill(frame, tile, viewportW, viewportH, 2000, 1000, 0f, 36f)
        // Cover: the 500 px tall fitted photo is scaled to the 300 px tile height.
        near(0.6f, frame.scale)
        near(tile.center.x - viewportW / 2f, frame.translationX)
        near(tile.center.y - viewportH / 2f, frame.translationY)
        // The clip, once scaled, is the tile itself (a centre crop of the wider photo).
        near(300f, frame.clipWidth * frame.scale)
        near(300f, frame.clipHeight * frame.scale)
        // The corner stays the tile's radius on screen.
        near(36f, frame.cornerRadius * frame.scale)
        assertTrue(frame.clipping)
    }

    @Test
    fun `at progress 1 the page is the unclipped fitted photo`() {
        val frame = FlashHeroFrame()
        FlashMediaHeroMath.fill(frame, tile, viewportW, viewportH, 2000, 1000, 1f, 36f)
        near(1f, frame.scale)
        near(0f, frame.translationX)
        near(0f, frame.translationY)
        near(1000f, frame.clipWidth)
        near(500f, frame.clipHeight)
        near(0f, frame.cornerRadius)
        assertFalse(frame.clipping, "a fully open page is never clipped, so pinch-zoom is not cropped")
    }

    @Test
    fun `progress is monotone and spring overshoot is clamped`() {
        val frame = FlashHeroFrame()
        var lastScale = 0f
        for (step in 0..10) {
            FlashMediaHeroMath.fill(frame, tile, viewportW, viewportH, 2000, 1000, step / 10f, 36f)
            assertTrue(frame.scale >= lastScale)
            lastScale = frame.scale
        }
        FlashMediaHeroMath.fill(frame, tile, viewportW, viewportH, 2000, 1000, 1.08f, 36f)
        near(1f, frame.scale)
        FlashMediaHeroMath.fill(frame, tile, viewportW, viewportH, 2000, 1000, -0.05f, 36f)
        near(0.6f, frame.scale)
    }

    @Test
    fun `an unknown photo size uses the whole viewport, and bad geometry is the identity`() {
        val frame = FlashHeroFrame()
        FlashMediaHeroMath.fill(frame, tile, viewportW, viewportH, 0, 0, 0f, 0f)
        // Cover the 300 px tile with a 1000 x 2000 viewport: max(0.3, 0.15).
        near(0.3f, frame.scale)
        FlashMediaHeroMath.fill(frame, Rect.Zero, viewportW, viewportH, 10, 10, 0f, 0f)
        near(1f, frame.scale)
        assertFalse(frame.clipping)
    }

    @Test
    fun `fill reuses the one frame it is given`() {
        val frame = FlashHeroFrame()
        val before = frame
        FlashMediaHeroMath.fill(frame, tile, viewportW, viewportH, 2000, 1000, 0.5f, 36f)
        assertSame(before, frame)
    }

    @Test
    fun `window rects move into the viewer's own coordinates`() {
        val local = FlashMediaHeroMath.toViewerSpace(Rect(168f, 500f, 368f, 700f), rootLeft = 68f, rootTop = 100f)
        assertEquals(Rect(100f, 400f, 300f, 600f), local)
    }

    @Test
    fun `the close flies only to a tile that is mostly on screen`() {
        assertEquals(tile, FlashMediaHeroMath.visibleCloseTarget(tile, viewportW, viewportH))
        assertNull(FlashMediaHeroMath.visibleCloseTarget(null, viewportW, viewportH))
        // Scrolled above the viewer.
        assertNull(FlashMediaHeroMath.visibleCloseTarget(Rect(100f, -900f, 400f, -600f), viewportW, viewportH))
        // Only a tenth still visible at the bottom edge.
        assertNull(FlashMediaHeroMath.visibleCloseTarget(Rect(100f, 1970f, 400f, 2270f), viewportW, viewportH))
        // Half visible is enough.
        val half = Rect(100f, 1850f, 400f, 2150f)
        assertEquals(half, FlashMediaHeroMath.visibleCloseTarget(half, viewportW, viewportH))
    }

    @Test
    fun `release is velocity aware in both directions`() {
        val threshold = 480f
        assertFalse(FlashMediaHeroMath.shouldDismiss(100f, 100f, threshold), "short slow drag settles")
        assertTrue(FlashMediaHeroMath.shouldDismiss(100f, 1500f, threshold), "short fast flick dismisses")
        assertTrue(FlashMediaHeroMath.shouldDismiss(-100f, -1500f, threshold), "an upward flick dismisses too")
        assertTrue(FlashMediaHeroMath.shouldDismiss(500f, 0f, threshold), "past the threshold dismisses")
        assertFalse(FlashMediaHeroMath.shouldDismiss(500f, -1200f, threshold), "a flick back toward the centre settles")
    }

    @Test
    fun `scrim and chrome fade with drag, chrome first`() {
        val threshold = 480f
        near(1f, FlashMediaHeroMath.scrimAlpha(1f, 0f, threshold))
        near(0.75f, FlashMediaHeroMath.scrimAlpha(1f, 240f, threshold))
        near(0.5f, FlashMediaHeroMath.chromeAlpha(1f, 240f, threshold))
        near(0f, FlashMediaHeroMath.chromeAlpha(1f, 480f, threshold))
        near(0f, FlashMediaHeroMath.scrimAlpha(1f, 5000f, threshold))
        // The scrim follows the open progress.
        near(0.5f, FlashMediaHeroMath.scrimAlpha(0.5f, 0f, threshold))
        near(FlashMediaHeroMath.DRAG_MIN_SCALE, FlashMediaHeroMath.dragScale(-960f, threshold))
        near(1f, FlashMediaHeroMath.dragScale(0f, threshold))
    }

    @Test
    fun `close velocity always points toward the tile and is capped`() {
        assertTrue(FlashMediaHeroMath.closeProgressVelocity(2000f, 800f) < 0f)
        assertTrue(FlashMediaHeroMath.closeProgressVelocity(-2000f, 800f) < 0f)
        near(-8f, FlashMediaHeroMath.closeProgressVelocity(1_000_000f, 800f))
        near(0f, FlashMediaHeroMath.closeProgressVelocity(0f, 800f))
    }

    @Test
    fun `a fling away leaves in the drag direction`() {
        near(2000f, FlashMediaHeroMath.flingAwayTarget(10f, 900f, 2000f))
        near(-2000f, FlashMediaHeroMath.flingAwayTarget(10f, -900f, 2000f))
        near(-2000f, FlashMediaHeroMath.flingAwayTarget(-50f, 0f, 2000f))
        near(2000f, FlashMediaHeroMath.flingAwayTarget(0f, 0f, 2000f))
    }
}
