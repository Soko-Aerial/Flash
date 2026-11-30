package com.transfer.flash.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/** Which chrome surface a glass material is being applied to. */
public enum class FlashChromeRole { Header, Composer, FloatingControl }

/**
 * The translucency of one chrome surface.
 *
 * [surfaceAlpha] is how much of the theme surface covers the ground; [rimAlpha] is the 1 px top
 * highlight; [hairlineAlpha] the bottom separator; [blurRadiusDp] is the radius a backdrop blur
 * would use when the platform supports one.
 */
@Immutable
public data class FlashChromeTokens(
    public val surfaceAlpha: Float,
    public val rimAlpha: Float,
    public val hairlineAlpha: Float,
    public val blurRadiusDp: Float,
)

/**
 * Role-specific chrome tokens.
 *
 * Deliberately restrained: the header is the calmest, the composer slightly more opaque (text is
 * typed into it), and a floating control is the most translucent. Every value keeps the theme's own
 * foreground colours above the WCAG AA ratio because the tint is composited over a theme surface,
 * not over arbitrary media.
 */
public object FlashChromeMaterial {

    public val Header: FlashChromeTokens = FlashChromeTokens(
        surfaceAlpha = 0.88f,
        rimAlpha = 0.10f,
        hairlineAlpha = 0.55f,
        blurRadiusDp = 18f,
    )

    public val Composer: FlashChromeTokens = FlashChromeTokens(
        surfaceAlpha = 0.92f,
        rimAlpha = 0.08f,
        hairlineAlpha = 0.45f,
        blurRadiusDp = 14f,
    )

    public val FloatingControl: FlashChromeTokens = FlashChromeTokens(
        surfaceAlpha = 0.86f,
        rimAlpha = 0.12f,
        hairlineAlpha = 0.50f,
        blurRadiusDp = 12f,
    )

    public fun tokens(role: FlashChromeRole): FlashChromeTokens = when (role) {
        FlashChromeRole.Header -> Header
        FlashChromeRole.Composer -> Composer
        FlashChromeRole.FloatingControl -> FloatingControl
    }
}

/**
 * How much glass a chrome surface may use.
 *
 * [None] keeps today's opaque surface (reduced motion, minimal chrome, the ultra-low tier, or a
 * disabled preference). [Tint] is the crisp translucent surface every platform can draw. [Blur] is
 * the same material with a bounded backdrop blur, available from API 31.
 */
public enum class FlashChromeGlassMode { None, Tint, Blur }

/**
 * The capability policy for the chrome glass.
 *
 * The single predicate `api >= 33 && !minimalChrome && !ultraLowUi && !reduceMotion` from the audit
 * is split into a mode: API 33+ also reports [supportsAgs l] so a future AGSL material can opt in
 * without changing the gate, while the current material uses [FlashChromeGlassMode.Blur] from API
 * 31 and [FlashChromeGlassMode.Tint] below it. Desktop (API 0) always gets the crisp tint.
 */
public object FlashChromeGlassPolicy {

    public const val BLUR_MIN_API: Int = 31
    public const val AGSL_MIN_API: Int = 33

    public fun mode(
        apiLevel: Int,
        minimalChrome: Boolean,
        ultraLowUi: Boolean,
        reduceMotion: Boolean,
        userEnabled: Boolean,
    ): FlashChromeGlassMode = when {
        !userEnabled || minimalChrome || ultraLowUi || reduceMotion -> FlashChromeGlassMode.None
        apiLevel >= BLUR_MIN_API -> FlashChromeGlassMode.Blur
        else -> FlashChromeGlassMode.Tint
    }

    /** Whether the platform can run an AGSL runtime shader (API 33+). */
    public fun supportsAgsl(apiLevel: Int): Boolean = apiLevel >= AGSL_MIN_API

    /**
     * The cache key for a shader/effect instance. Bounds, theme and tint are the only inputs, so an
     * idle settled chrome reuses the same instance instead of allocating per frame.
     */
    public fun cacheKey(
        widthPx: Int,
        heightPx: Int,
        isDark: Boolean,
        tintArgb: Long,
    ): String = "${widthPx}x${heightPx}:${if (isDark) "d" else "l"}:${tintArgb.toString(16)}"

    /** WCAG contrast of [foreground] over the chrome's composited surface. */
    public fun foregroundRatio(
        tokens: FlashChromeTokens,
        surface: Color,
        ground: Color,
        foreground: Color,
    ): Float {
        val composited = surface.copy(alpha = tokens.surfaceAlpha).compositeOver(ground)
        return flashContrastRatio(foreground, composited)
    }
}
