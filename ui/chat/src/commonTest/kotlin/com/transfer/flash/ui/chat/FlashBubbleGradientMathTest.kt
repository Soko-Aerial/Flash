package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashContrast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Task 7d (redesigned 2026-12-01): the shared outgoing wash's gates, stops and contrast clamp.
 *
 * Most cases pin what the wash must NOT do: paint an incoming bubble, paint under `minimalChrome`
 * or `ultraLowUi`, produce a translucent stop, or push any outgoing foreground below its WCAG
 * minimum, even with an extreme imported accent (ERROR-1084).
 */
class FlashBubbleGradientMathTest {

    @Test
    fun `enabled only for an outgoing bubble with both restraint gates off`() {
        assertTrue(FlashBubbleGradientMath.enabled(isMine = true, minimalChrome = false, ultraLowUi = false))
        assertFalse(FlashBubbleGradientMath.enabled(isMine = false, minimalChrome = false, ultraLowUi = false))
        assertFalse(FlashBubbleGradientMath.enabled(isMine = true, minimalChrome = true, ultraLowUi = false))
        assertFalse(FlashBubbleGradientMath.enabled(isMine = true, minimalChrome = false, ultraLowUi = true))
        assertFalse(FlashBubbleGradientMath.enabled(isMine = false, minimalChrome = true, ultraLowUi = true))
    }

    @Test
    fun `four opaque stops in both themes`() {
        for (colors in listOf(FlashColors.light(), FlashColors.dark())) {
            for (dark in listOf(false, true)) {
                val stops = FlashBubbleGradientMath.viewportStops(colors, dark)
                assertEquals(FlashBubbleGradientMath.STOP_COUNT, stops.size)
                assertTrue(stops.all { it.alpha == 1f }, "every stop must be opaque: $stops")
            }
        }
    }

    @Test
    fun `every stop is a restrained accent mix and never decreases towards the bottom`() {
        for ((colors, dark, cap) in listOf(
            Triple(FlashColors.light(), false, 0.18f),
            Triple(FlashColors.dark(), true, 0.14f),
        )) {
            val base = colors.chatBgOutgoing
            val accent = colors.accentFill
            val mixes = FlashBubbleGradientMath.viewportStops(colors, dark).map { mixFraction(it, base, accent) }
            for ((index, mix) in mixes.withIndex()) {
                assertTrue(mix <= cap + 0.002f, "stop $index mixed $mix of the accent (cap $cap)")
            }
            assertTrue(mixes.zipWithNext().all { (a, b) -> b >= a - 0.002f }, "mixes must not decrease: $mixes")
        }
    }

    @Test
    fun `the authored dark palette keeps a visible wash`() {
        val colors = FlashColors.dark()
        val mixes = FlashBubbleGradientMath.viewportStops(colors, dark = true)
            .map { mixFraction(it, colors.chatBgOutgoing, colors.accentFill) }
        // Stops are 8-bit colours, so mixFraction reports the lowest mix that rounds to the same
        // colour (0.036 for the real 0.04 here). The tolerance is that quantisation, not slack.
        assertTrue(mixes.first() >= 0.04f - 0.006f, "top of the dark wash: $mixes")
        assertTrue(mixes.last() > mixes.first() + 0.05f, "the dark wash must grow: $mixes")
    }

    @Test
    fun `the authored light palette is clamped by the read tick instead of painting it under 3 to 1`() {
        // ERROR-1084: Default light's read tick (pulse500 on pulse100) is 3.05:1 on the plain fill,
        // so the old 18 % wash took it to about 2.4:1. The clamp holds it at 3:1 instead.
        val colors = FlashColors.light()
        for (stop in FlashBubbleGradientMath.viewportStops(colors, dark = false)) {
            assertTrue(FlashContrast.ratio(colors.accentPrimary, stop) >= 3f, "tick on $stop")
        }
    }

    @Test
    fun `the same inputs always produce the same stops`() {
        val colors = FlashColors.light()
        assertEquals(
            FlashBubbleGradientMath.viewportStops(colors, dark = false),
            FlashBubbleGradientMath.viewportStops(colors, dark = false),
        )
        assertNotEquals(
            FlashBubbleGradientMath.viewportStops(colors, dark = false).last(),
            FlashBubbleGradientMath.viewportStops(FlashColors.dark(), dark = false).last(),
        )
    }

    @Test
    fun `dark mode requests less accent than light`() {
        assertTrue(
            FlashBubbleGradientMath.requestedMix(dark = true, t = 1f) <
                FlashBubbleGradientMath.requestedMix(dark = false, t = 1f),
        )
        assertEquals(0.18f, FlashBubbleGradientMath.requestedMix(dark = false, t = 1f), 1e-4f)
        assertEquals(0.14f, FlashBubbleGradientMath.requestedMix(dark = true, t = 1f), 1e-4f)
        assertEquals(0.04f, FlashBubbleGradientMath.requestedMix(dark = true, t = 0f), 1e-4f)
    }

    @Test
    fun `extreme accents never push outgoing text below AA anywhere in the wash`() {
        val extremes = listOf(
            Color(0xFF000000), Color(0xFFFFFFFF), Color(0xFFFFFF00), Color(0xFF0000FF),
            Color(0xFFFF0000), Color(0xFF00FF00),
        )
        for (dark in listOf(false, true)) {
            for (raw in extremes) {
                val colors = (if (dark) FlashColors.dark() else FlashColors.light()).withAccent(raw)
                val stops = FlashBubbleGradientMath.viewportStops(colors, dark)
                val base = colors.chatBgOutgoing
                val peak = stops.maxOf { mixFraction(it, base, colors.accentFill) }
                // Every colour the shader can produce lies on lerp(base, accent, 0..peak).
                for (step in 0..100) {
                    val sample = lerp(base, colors.accentFill, peak * step / 100f)
                    for ((foreground, required) in FlashBubbleGradientMath.outgoingForegrounds(colors)) {
                        val floor = minOf(required, FlashContrast.ratio(foreground, base))
                        val ratio = FlashContrast.ratio(foreground, sample)
                        assertTrue(
                            ratio >= floor - 0.01f,
                            "dark=$dark accent=$raw: $foreground on $sample is $ratio (needs $floor)",
                        )
                    }
                }
                for (stop in stops) {
                    assertTrue(FlashContrast.ratio(colors.chatTextOutgoing, stop) >= 4.5f, "text on $stop")
                    assertTrue(FlashContrast.ratio(colors.chatTextTimestampOutgoing, stop) >= 4.5f, "time on $stop")
                }
            }
        }
    }

    @Test
    fun `safeMix shrinks the mix when the accent would hurt the text and keeps it otherwise`() {
        val base = Color(0xFFC8F0EA)
        val text = Color(0xFF042F2B)
        // A black accent darkens the fill towards the dark text: the clamp must bite.
        val clamped = FlashBubbleGradientMath.safeMix(base, Color(0xFF000000), 0.9f, listOf(text to 4.5f))
        assertTrue(clamped < 0.9f, "a black accent must be clamped: $clamped")
        assertTrue(FlashContrast.ratio(text, lerp(base, Color(0xFF000000), clamped)) >= 4.5f)
        // A white accent only lightens the fill under dark text: no clamp needed.
        assertEquals(0.18f, FlashBubbleGradientMath.safeMix(base, Color(0xFFFFFFFF), 0.18f, listOf(text to 4.5f)))
    }

    private fun mixFraction(stop: Color, base: Color, accent: Color): Float {
        var best = 0f
        var bestDistance = Float.MAX_VALUE
        for (step in 0..1000) {
            val candidate = step / 1000f
            val delta = distance(lerp(base, accent, candidate), stop)
            if (delta < bestDistance) {
                bestDistance = delta
                best = candidate
            }
        }
        return best
    }

    private fun distance(a: Color, b: Color): Float =
        kotlin.math.abs(a.red - b.red) + kotlin.math.abs(a.green - b.green) + kotlin.math.abs(a.blue - b.blue)
}
