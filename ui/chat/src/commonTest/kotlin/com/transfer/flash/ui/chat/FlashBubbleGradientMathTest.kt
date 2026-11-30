package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.transfer.flash.ui.theme.FlashColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Task 7d: the outgoing-bubble gradient's gates and stops.
 *
 * The gradient is an enhancement with two vetoes, so most of these cases are about what it must NOT
 * do: paint an incoming bubble, paint under `minimalChrome` or `ultraLowUi`, or produce a translucent
 * stop that would let the wallpaper show through the bubble.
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
                val stops = FlashBubbleGradientMath.stops(colors, dark, centreFraction = 0.5f)
                assertEquals(4, stops.size)
                assertTrue(stops.all { it.alpha == 1f }, "every stop must be opaque: $stops")
            }
        }
    }

    @Test
    fun `every stop is a restrained accent mix in both themes`() {
        // "Subtle enough for the text" is a mix cap, not a palette: find the accent fraction each
        // stop actually used. `lerp` interpolates in Oklab, so the fraction is recovered by fitting
        // the same lerp instead of dividing sRGB channel deltas.
        for ((colors, dark, cap) in listOf(
            Triple(FlashColors.light(), false, 0.18f),
            Triple(FlashColors.dark(), true, 0.14f),
        )) {
            val base = colors.chatBgOutgoing
            val accent = colors.accentFill
            val stops = FlashBubbleGradientMath.stops(colors, dark, centreFraction = 0.5f)
            for ((index, stop) in stops.withIndex()) {
                val mix = mixFraction(stop, base, accent)
                assertTrue(mix <= cap + 0.001f, "stop $index mixed $mix of the accent (cap $cap)")
                assertTrue(mix >= 0.05f - 0.001f, "stop $index lost the wash: mix $mix")
            }
            // And there is a visible direction to the wash rather than four identical stops.
            assertNotEquals(stops.first(), stops[1])
        }
    }

    @Test
    fun `the viewport fraction shifts the first stop`() {
        val colors = FlashColors.light()
        val top = FlashBubbleGradientMath.stops(colors, dark = false, centreFraction = 0f)
        val bottom = FlashBubbleGradientMath.stops(colors, dark = false, centreFraction = 1f)
        assertNotEquals(top.first(), bottom.first())
        // The last stop mirrors the first: a row at the top is tinted downwards, at the bottom upwards.
        assertNotEquals(top.last(), bottom.last())
    }

    @Test
    fun `out of range fractions are clamped`() {
        val colors = FlashColors.dark()
        assertEquals(
            FlashBubbleGradientMath.stops(colors, dark = true, centreFraction = 0f),
            FlashBubbleGradientMath.stops(colors, dark = true, centreFraction = -4f),
        )
        assertEquals(
            FlashBubbleGradientMath.stops(colors, dark = true, centreFraction = 1f),
            FlashBubbleGradientMath.stops(colors, dark = true, centreFraction = 9f),
        )
    }

    @Test
    fun `the same inputs always produce the same stops`() {
        val colors = FlashColors.light()
        val first = FlashBubbleGradientMath.stops(colors, dark = false, centreFraction = 0.37f)
        val second = FlashBubbleGradientMath.stops(colors, dark = false, centreFraction = 0.37f)
        assertEquals(first, second)
        assertEquals(first.map { it.value }, second.map { it.value })
        // No global/static state: a different colours instance at the same fraction is a real input.
        assertNotEquals(
            first.first(),
            FlashBubbleGradientMath.stops(FlashColors.dark(), dark = false, centreFraction = 0.37f).first(),
        )
    }

    @Test
    fun `dark mode mixes less accent than light so outgoing text keeps its margin`() {
        // The cap in the maths is the readability argument; this pins the direction and size of it.
        fun peakMix(colors: FlashColors, dark: Boolean): Float {
            val stops = FlashBubbleGradientMath.stops(colors, dark, centreFraction = 0.5f)
            return stops.maxOf { mixFraction(it, colors.chatBgOutgoing, colors.accentFill) }
        }

        val lightMix = peakMix(FlashColors.light(), dark = false)
        val darkMix = peakMix(FlashColors.dark(), dark = true)
        assertTrue(lightMix > darkMix)
        assertTrue(lightMix <= 0.18f + 0.001f, "light accent mix must stay capped at 18 %: $lightMix")
        assertTrue(darkMix <= 0.14f + 0.001f, "dark accent mix must stay capped at 14 %: $darkMix")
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
