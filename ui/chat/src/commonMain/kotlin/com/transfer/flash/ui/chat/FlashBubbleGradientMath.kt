package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.transfer.flash.ui.theme.FlashColors

/**
 * Task 7d: the optional, viewport-anchored gradient on an outgoing bubble.
 *
 * The bubble stays one opaque surface; the gradient is the same base colour with a small amount of
 * [FlashColors.accentFill] mixed in, and the mix's emphasis follows where the row sits on screen. A
 * bubble near the top of the viewport is tinted towards its top edge, one near the bottom towards
 * its bottom edge — the effect reads as one wash behind the thread rather than a per-bubble decor.
 *
 * Two gates keep it restrained and cheap: [enabled] is false for incoming messages, inside
 * `minimalChrome` (a low-chrome device asked for less paint, not more) and under `ultraLowUi` (which
 * has its own flat bubble path). The mix is capped at 18 % in light and 14 % in dark. That cap is
 * the readability argument this module can actually make: `:ui:chat` has no contrast helper —
 * `flashContrastRatio` is internal to `:ui:theme` — so the mix is deliberately kept well below the
 * point where `chatTextOutgoing`/`chatTextTimestampOutgoing` (both >= 4.5:1 on the plain fill by
 * `FlashDarkPaletteTest`) could lose their AA margin.
 *
 * The maths is pure, deterministic and allocation-light: the same inputs always produce the same
 * four opaque stops.
 */
public object FlashBubbleGradientMath {

    private const val STOP_COUNT = 4

    /** Peak accent mix, at the middle of the viewport. */
    private const val LIGHT_PEAK_MIX = 0.18f
    private const val DARK_PEAK_MIX = 0.14f

    /** Mix at the viewport's top/bottom edges, so the wash never fully disappears. */
    private const val EDGE_MIX = 0.05f

    /**
     * How much of the viewport one bubble represents. Bubbles are much shorter than the list, so a
     * small span keeps the four stops close together instead of stretching the whole viewport wash
     * into every row (which would make adjacent bubbles band).
     */
    private const val VIEWPORT_SPAN = 0.42f

    /** True only for an outgoing bubble with both restraint gates off. */
    public fun enabled(isMine: Boolean, minimalChrome: Boolean, ultraLowUi: Boolean): Boolean =
        isMine && !minimalChrome && !ultraLowUi

    /**
     * Four opaque stops for a bubble whose centre sits at [centreFraction] of the viewport
     * (0 = row at the viewport top, 1 = bottom; clamped to that range).
     */
    public fun stops(colors: FlashColors, dark: Boolean, centreFraction: Float): List<Color> {
        val centre = centreFraction.coerceIn(0f, 1f)
        val base = colors.chatBgOutgoing.copy(alpha = 1f)
        val accent = colors.accentFill.copy(alpha = 1f)
        val peak = if (dark) DARK_PEAK_MIX else LIGHT_PEAK_MIX
        return List(STOP_COUNT) { index ->
            val local = index / (STOP_COUNT - 1).toFloat()
            // Project this stop onto a viewport-tall wash centred on the row, then clamp so a row
            // at an edge samples the edge of the wash instead of an extrapolated colour.
            val viewport = (centre + (local - 0.5f) * VIEWPORT_SPAN).coerceIn(0f, 1f)
            val distanceFromCentre = kotlin.math.abs(viewport - 0.5f) * 2f
            val mix = peak - (peak - EDGE_MIX) * distanceFromCentre
            // Both inputs are opaque and lerp preserves alpha, but pin it: a future token with a
            // translucent fill must not silently turn this into a see-through bubble.
            lerp(base, accent, mix).copy(alpha = 1f)
        }
    }
}
