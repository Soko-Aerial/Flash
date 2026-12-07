package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashContrast

/**
 * Task 7d (redesigned 2026-12-01, ADR-377 amendment 2): the outgoing-bubble wash.
 *
 * The wash is ONE window-tall vertical gradient shared by every outgoing bubble: the top of the
 * window carries a small amount of [FlashColors.accentFill] and the bottom (where the newest
 * messages and the composer are) the most. Each bubble draws the same shader translated by its own
 * window position, so adjacent bubbles agree and a bubble's colour drifts as it scrolls — without
 * a per-bubble or per-frame brush (see [FlashViewportAnchor]).
 *
 * Two restraint gates keep it off where it does not belong: [enabled] is false for incoming
 * messages, inside `minimalChrome` and under `ultraLowUi`.
 *
 * Readability is proved, not assumed: [viewportStops] clamps the accent mix so every foreground the
 * outgoing bubble draws ([outgoingForegrounds]) keeps its WCAG minimum against every colour the
 * gradient can produce — including the colours BETWEEN two stops, because the whole mix range
 * `0..max` is checked, not only the stop values. An imported `#000000` or `#FFFF00` accent can
 * therefore only shrink the wash, never the text contrast.
 */
public object FlashBubbleGradientMath {

    public const val STOP_COUNT: Int = 4

    /** Accent mix at the bottom of the window (the newest messages). */
    private const val LIGHT_PEAK_MIX = 0.18f
    private const val DARK_PEAK_MIX = 0.14f

    /** Mix at the top of the window, so the wash never fully disappears. */
    private const val EDGE_MIX = 0.04f

    /** Scan granularity for [safeMix]; 0.25 % of the accent is far below a visible step. */
    private const val SCAN_STEP = 0.0025f

    /** Head-room above the WCAG minimum so 8-bit rounding of the shader cannot dip below it. */
    private const val MARGIN = 0.05f

    /** True only for an outgoing bubble with both restraint gates off. */
    public fun enabled(isMine: Boolean, minimalChrome: Boolean, ultraLowUi: Boolean): Boolean =
        isMine && !minimalChrome && !ultraLowUi

    /** The requested (unclamped) mix at window fraction [t] (0 = top, 1 = bottom). */
    public fun requestedMix(dark: Boolean, t: Float): Float {
        val peak = if (dark) DARK_PEAK_MIX else LIGHT_PEAK_MIX
        return EDGE_MIX + (peak - EDGE_MIX) * t.coerceIn(0f, 1f)
    }

    /**
     * Every colour an outgoing bubble paints on its fill, with the minimum contrast it needs:
     * body text and the timestamp are small text (4.5:1), the read tick is an icon (3:1).
     */
    public fun outgoingForegrounds(colors: FlashColors): List<Pair<Color, Float>> = listOf(
        colors.chatTextOutgoing to FlashContrast.TEXT_AA,
        colors.chatTextTimestampOutgoing to FlashContrast.TEXT_AA,
        colors.accentPrimary to FlashContrast.NON_TEXT,
    )

    /**
     * The largest mix `m <= requested` such that every mix in `0..m` keeps each foreground at or
     * above `min(required + margin, ratioOnPlainFill)`. A foreground that is already below its
     * minimum on the plain fill (not the case for the authored palettes) may not get any worse.
     */
    public fun safeMix(
        base: Color,
        accent: Color,
        requested: Float,
        foregrounds: List<Pair<Color, Float>>,
    ): Float {
        val goal = requested.coerceIn(0f, 1f)
        val floors = FloatArray(foregrounds.size) { index ->
            val (foreground, required) = foregrounds[index]
            val plain = FlashContrast.ratio(foreground, base)
            if (plain >= required + MARGIN) required + MARGIN else plain
        }
        var safe = 0f
        var step = 1
        while (step * SCAN_STEP <= goal + 1e-6f) {
            val mix = step * SCAN_STEP
            val candidate = lerp(base, accent, mix)
            for (index in foregrounds.indices) {
                if (FlashContrast.ratio(foregrounds[index].first, candidate) < floors[index]) return safe
            }
            safe = mix
            step++
        }
        // Every scanned mix passed; the goal itself sits within one scan step of the last one.
        val last = lerp(base, accent, goal)
        for (index in foregrounds.indices) {
            if (FlashContrast.ratio(foregrounds[index].first, last) < floors[index]) return safe
        }
        return goal
    }

    /**
     * [STOP_COUNT] opaque stops for the shared window-tall wash, top to bottom, with the mix
     * clamped by [safeMix]. Pure and deterministic; called only when the shared shader is rebuilt
     * (window height or palette change), never per frame.
     */
    public fun viewportStops(colors: FlashColors, dark: Boolean): List<Color> {
        val base = colors.chatBgOutgoing.copy(alpha = 1f)
        val accent = colors.accentFill.copy(alpha = 1f)
        val ceiling = safeMix(base, accent, requestedMix(dark, 1f), outgoingForegrounds(colors))
        return List(STOP_COUNT) { index ->
            val t = index / (STOP_COUNT - 1).toFloat()
            val mix = minOf(requestedMix(dark, t), ceiling)
            // Both inputs are opaque and lerp preserves alpha, but pin it: a translucent future
            // token must not turn this into a see-through bubble.
            lerp(base, accent, mix).copy(alpha = 1f)
        }
    }
}
