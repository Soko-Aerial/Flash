package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Phase 2 pure math tests for [FlashBackdropMath] (A2.1, D2, D4, D8).
 */
class FlashBackdropMathTest {

    @Test
    fun `sourceRect clamps at top edge and expands below header by blur radius`() {
        val content = FlashBackdropRect(0f, 0f, 1080f, 2400f)
        val header = FlashBackdropRect(0f, 0f, 1080f, 192f)
        val out = FlashBackdropRect()

        assertTrue(FlashBackdropMath.sourceRect(header, content, radiusPx = 48f, out = out))
        assertEquals(0f, out.left)
        assertEquals(0f, out.top)
        assertEquals(1080f, out.right)
        assertEquals(240f, out.bottom)
    }

    @Test
    fun `sourceRect expands above composer and clamps at bottom edge`() {
        val content = FlashBackdropRect(0f, 0f, 1080f, 2400f)
        val composer = FlashBackdropRect(0f, 2196f, 1080f, 2400f)
        val out = FlashBackdropRect()

        assertTrue(FlashBackdropMath.sourceRect(composer, content, radiusPx = 48f, out = out))
        assertEquals(0f, out.left)
        assertEquals(2148f, out.top)
        assertEquals(1080f, out.right)
        assertEquals(2400f, out.bottom)
    }

    @Test
    fun `sourceRect converts window coordinates with status bar and split-screen insets`() {
        // Content pane starts at (120, 88) in window space (desktop split pane / Android status bar inset).
        val content = FlashBackdropRect(120f, 88f, 1020f, 988f)
        // Composer shifted up by IME, sitting in the middle of the pane.
        val composer = FlashBackdropRect(120f, 500f, 1020f, 580f)
        val out = FlashBackdropRect()

        assertTrue(FlashBackdropMath.sourceRect(composer, content, radiusPx = 32f, out = out))
        // Local x = 0..900, local y = (500-88)-32 = 380 .. (580-88)+32 = 524
        assertEquals(0f, out.left)
        assertEquals(380f, out.top)
        assertEquals(900f, out.right)
        assertEquals(524f, out.bottom)
    }

    @Test
    fun `sourceRect at radius 0 matches chrome bounds exactly and handles negative or NaN radius`() {
        val content = FlashBackdropRect(0f, 0f, 500f, 800f)
        val chrome = FlashBackdropRect(20f, 100f, 480f, 180f)
        val out = FlashBackdropRect()

        for (r in listOf(0f, -10f, Float.NaN)) {
            assertTrue(FlashBackdropMath.sourceRect(chrome, content, radiusPx = r, out = out))
            assertEquals(20f, out.left)
            assertEquals(100f, out.top)
            assertEquals(480f, out.right)
            assertEquals(180f, out.bottom)
        }
    }

    @Test
    fun `sourceRect returns false and clears holder for empty, minimized, or non-overlapping bounds`() {
        val content = FlashBackdropRect(0f, 0f, 500f, 800f)
        val out = FlashBackdropRect(1f, 2f, 3f, 4f)

        assertFalse(FlashBackdropMath.sourceRect(FlashBackdropRect(0f, 0f, 0f, 0f), content, 16f, out))
        assertTrue(out.isEmpty)

        out.set(1f, 2f, 3f, 4f)
        assertFalse(FlashBackdropMath.sourceRect(FlashBackdropRect(0f, 0f, 500f, 64f), FlashBackdropRect(), 16f, out))
        assertTrue(out.isEmpty)

        // Chrome completely outside content even after radius expansion
        out.set(1f, 2f, 3f, 4f)
        assertFalse(FlashBackdropMath.sourceRect(FlashBackdropRect(0f, 900f, 500f, 964f), content, 16f, out))
        assertTrue(out.isEmpty)
    }

    @Test
    fun `downsampledSize and scaledRadius cover factors 1, 2, 4, resize, and edge cases`() {
        val size = FlashBackdropIntSize()

        // Factor 1
        assertTrue(FlashBackdropMath.downsampledSize(412f, 80f, factor = 1, out = size))
        assertEquals(412, size.width)
        assertEquals(80, size.height)
        assertEquals(16f, FlashBackdropMath.scaledRadius(16f, factor = 1))

        // Factor 2
        assertTrue(FlashBackdropMath.downsampledSize(412f, 81f, factor = 2, out = size))
        assertEquals(206, size.width)
        assertEquals(41, size.height)
        assertEquals(8f, FlashBackdropMath.scaledRadius(16f, factor = 2))

        // Factor 4 (our design point)
        assertTrue(FlashBackdropMath.downsampledSize(1080f, 240f, factor = 4, out = size))
        assertEquals(270, size.width)
        assertEquals(60, size.height)
        assertEquals(4f, FlashBackdropMath.scaledRadius(16f, factor = 4))

        // Resize to narrow pane + odd dimensions
        assertTrue(FlashBackdropMath.downsampledSize(321f, 65f, factor = 4, out = size))
        assertEquals(81, size.width)
        assertEquals(17, size.height)

        // Tiny valid 1x1 still produces at least 1x1
        assertTrue(FlashBackdropMath.downsampledSize(1f, 1f, factor = 4, out = size))
        assertEquals(1, size.width)
        assertEquals(1, size.height)

        // Invalid dimensions and non-positive radii
        assertFalse(FlashBackdropMath.downsampledSize(0f, 80f, factor = 4, out = size))
        assertTrue(size.isEmpty)
        assertEquals(0f, FlashBackdropMath.scaledRadius(0f, factor = 4))
        assertEquals(0f, FlashBackdropMath.scaledRadius(-4f, factor = 4))
        assertEquals(0f, FlashBackdropMath.scaledRadius(Float.NaN, factor = 4))
        assertEquals(16f, FlashBackdropMath.scaledRadius(16f, factor = 0))
    }

    @Test
    fun `holder reuse mutates the exact same instances across frames and resizes`() {
        val outRect = FlashBackdropRect()
        val outSize = FlashBackdropIntSize()
        val initialRectRef = outRect
        val initialSizeRef = outSize

        val content1 = FlashBackdropRect(0f, 0f, 400f, 800f)
        val header1 = FlashBackdropRect(0f, 0f, 400f, 64f)
        assertTrue(FlashBackdropMath.sourceRect(header1, content1, 16f, outRect))
        assertTrue(FlashBackdropMath.downsampledSize(outRect, 4, outSize))
        assertEquals(80f, outRect.height)
        assertEquals(100, outSize.width)
        assertEquals(20, outSize.height)

        // Simulate window resize to 1280x720
        val content2 = FlashBackdropRect(0f, 0f, 1280f, 720f)
        val header2 = FlashBackdropRect(0f, 0f, 1280f, 72f)
        assertTrue(FlashBackdropMath.sourceRect(header2, content2, 16f, outRect))
        assertTrue(FlashBackdropMath.downsampledSize(outRect, 4, outSize))
        assertSame(initialRectRef, outRect)
        assertSame(initialSizeRef, outSize)
        assertEquals(1280f, outRect.width)
        assertEquals(88f, outRect.height)
        assertEquals(320, outSize.width)
        assertEquals(22, outSize.height)
    }

    @Test
    fun `D8 videoIntersects detects non-capturable surfaces inside the chrome sampling margin`() {
        val header = FlashBackdropRect(0f, 0f, 400f, 64f)
        // Video well below header + 16 px margin (starts at y = 100 > 80)
        val farVideo = FlashBackdropRect(20f, 100f, 380f, 300f)
        assertFalse(FlashBackdropMath.videoIntersects(header, farVideo, marginPx = 16f))

        // Video enters the 16 px blur margin below header (starts at y = 75 < 80)
        val marginVideo = FlashBackdropRect(20f, 75f, 380f, 275f)
        assertTrue(FlashBackdropMath.videoIntersects(header, marginVideo, marginPx = 16f))
        assertFalse(FlashBackdropMath.videoIntersects(header, marginVideo, marginPx = 0f))

        // Video directly behind header
        val underHeader = FlashBackdropRect(20f, 30f, 380f, 230f)
        assertTrue(FlashBackdropMath.videoIntersects(header, underHeader, marginPx = 16f))

        // List overload
        assertFalse(FlashBackdropMath.videoIntersects(header, emptyList(), marginPx = 16f))
        assertFalse(FlashBackdropMath.videoIntersects(header, listOf(farVideo), marginPx = 16f))
        assertTrue(FlashBackdropMath.videoIntersects(header, listOf(farVideo, marginVideo), marginPx = 16f))

        // Empty video or chrome rect never intersects
        assertFalse(FlashBackdropMath.videoIntersects(header, FlashBackdropRect(), marginPx = 16f))
        assertFalse(FlashBackdropMath.videoIntersects(FlashBackdropRect(), underHeader, marginPx = 16f))
    }

    @Test
    fun `estimatedLayerBytes matches RGBA8888 formula`() {
        assertEquals(270L * 60L * 4L, FlashBackdropMath.estimatedLayerBytes(270, 60))
        assertEquals(0L, FlashBackdropMath.estimatedLayerBytes(-5, 60))
    }
}
