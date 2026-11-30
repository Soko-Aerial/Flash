package com.transfer.flash.ui.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T8: the pure motion maths — hero interpolation, send-morph gating and reaction-flight arcs. */
class FlashMotionPolishTest {

    private val origin = Rect(left = 20f, top = 100f, right = 220f, bottom = 300f)

    @Test
    fun `the hero starts on the thumbnail and ends on the viewport`() {
        val viewport = Size(1080f, 1920f)

        val start = FlashHeroTransitionMath.transform(origin, viewport, 0f)
        val end = FlashHeroTransitionMath.transform(origin, viewport, 1f)

        // At the end the page is the viewport exactly.
        assertEquals(1f, end.scale)
        assertEquals(0f, end.translationX, 0.0001f)
        assertEquals(0f, end.translationY, 0.0001f)

        // At the start the page centre sits on the thumbnail centre.
        val expectedScale = maxOf(origin.width / viewport.width, origin.height / viewport.height)
        assertEquals(expectedScale, start.scale, 0.0001f)
        assertEquals(origin.center.x - viewport.width / 2f, start.translationX, 0.0001f)
        assertEquals(origin.center.y - viewport.height / 2f, start.translationY, 0.0001f)
    }

    @Test
    fun `the hero is monotonic and clamped`() {
        val viewport = Size(1080f, 1920f)
        val mid = FlashHeroTransitionMath.transform(origin, viewport, 0.5f)
        val over = FlashHeroTransitionMath.transform(origin, viewport, 4f)

        assertTrue(mid.scale in 0f..1f)
        assertTrue(abs(mid.translationX) < abs(FlashHeroTransitionMath.transform(origin, viewport, 0f).translationX))
        assertEquals(1f, over.scale)
    }

    @Test
    fun `the hero is skipped for reduced motion, the ultra-low tier and a missing origin`() {
        assertTrue(FlashHeroTransitionMath.enabled(false, false, origin))
        assertFalse(FlashHeroTransitionMath.enabled(true, false, origin))
        assertFalse(FlashHeroTransitionMath.enabled(false, true, origin))
        assertFalse(FlashHeroTransitionMath.enabled(false, false, null))
        assertFalse(FlashHeroTransitionMath.enabled(false, false, Rect(0f, 0f, 0f, 0f)))
    }

    @Test
    fun `a degenerate viewport falls back to identity`() {
        assertEquals(
            FlashHeroTransform.Identity,
            FlashHeroTransitionMath.transform(origin, Size(0f, 0f), 0.5f),
        )
    }

    @Test
    fun `the send morph only runs for one plain text send with both rects`() {
        val composer = Rect(0f, 1600f, 1080f, 1700f)
        val bubble = Rect(600f, 900f, 1000f, 960f)

        assertTrue(FlashSendMorphMath.enabled(false, false, false, true, composer, bubble))
        assertFalse(FlashSendMorphMath.enabled(true, false, false, true, composer, bubble))
        assertFalse(FlashSendMorphMath.enabled(false, true, false, true, composer, bubble))
        assertFalse(FlashSendMorphMath.enabled(false, false, true, true, composer, bubble))
        assertFalse(FlashSendMorphMath.enabled(false, false, false, false, composer, bubble))
        assertFalse(FlashSendMorphMath.enabled(false, false, false, true, null, bubble))
        assertFalse(FlashSendMorphMath.enabled(false, false, false, true, composer, null))
    }

    @Test
    fun `the morph overlay travels from the composer to the bubble and fades at the end`() {
        val composer = Rect(0f, 1600f, 1080f, 1700f)
        val bubble = Rect(600f, 900f, 1000f, 960f)

        assertEquals(composer, FlashSendMorphMath.overlayRect(composer, bubble, 0f))
        assertEquals(bubble, FlashSendMorphMath.overlayRect(composer, bubble, 1f))
        val mid = FlashSendMorphMath.overlayRect(composer, bubble, 0.5f)
        assertEquals((composer.top + bubble.top) / 2f, mid.top, 0.0001f)

        assertEquals(1f, FlashSendMorphMath.overlayAlpha(0f))
        assertEquals(1f, FlashSendMorphMath.overlayAlpha(0.5f))
        assertTrue(FlashSendMorphMath.overlayAlpha(0.95f) < 0.2f)
        assertEquals(0f, FlashSendMorphMath.overlayAlpha(1f))
    }

    @Test
    fun `the reaction flight arcs above the straight line and lands on the target`() {
        val from = Offset(100f, 800f)
        val to = Offset(900f, 200f)
        val peak = FlashReactionFlightMath.peakOffset(from, to)

        assertEquals(from, FlashReactionFlightMath.pointAt(from, to, 0f, peak))
        assertEquals(to, FlashReactionFlightMath.pointAt(from, to, 1f, peak))
        val mid = FlashReactionFlightMath.pointAt(from, to, 0.5f, peak)
        val straightMidY = (from.y + to.y) / 2f
        assertTrue(mid.y < straightMidY, "the glyph must rise above the straight line")
        assertTrue(peak in 12f..120f)
    }

    @Test
    fun `flights expire and the newest three are kept`() {
        val from = Offset.Zero
        val to = Offset(10f, 10f)
        val flights = (1..5).map { index ->
            FlashReactionFlight("e$index", from, to, startedAtMs = index * 10L)
        }

        val capped = flights.fold(emptyList<FlashReactionFlight>()) { acc, flight ->
            FlashReactionFlightMath.add(acc, flight)
        }
        assertEquals(listOf("e3", "e4", "e5"), capped.map { it.emoji })

        val now = 1_000L
        val live = FlashReactionFlightMath.active(
            listOf(
                FlashReactionFlight("old", from, to, now - FlashReactionFlightMath.DURATION_MS - 1),
                FlashReactionFlight("new", from, to, now - 10),
            ),
            now,
        )
        assertEquals(listOf("new"), live.map { it.emoji })
    }
}
