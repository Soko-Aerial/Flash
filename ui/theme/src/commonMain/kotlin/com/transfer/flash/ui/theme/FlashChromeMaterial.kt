package com.transfer.flash.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/** Which chrome surface a glass material is being applied to. */
public enum class FlashChromeRole { Header, Composer, FloatingControl }

/**
 * The translucency of one chrome surface.
 *
 * [surfaceAlpha] is how much of the theme surface covers the content behind it; [rimAlpha] is the
 * 1 px top highlight; [hairlineAlpha] the bottom separator. There is no blur radius: the backdrop
 * blur is deliberately not shipped (ADR-380 amendment), so no token pretends otherwise.
 */
@Immutable
public data class FlashChromeTokens(
    public val surfaceAlpha: Float,
    public val rimAlpha: Float,
    public val hairlineAlpha: Float,
)

/**
 * Role-specific chrome tokens.
 *
 * Deliberately restrained: the header is the calmest, the composer slightly more opaque (text is
 * typed into it), and a floating control is the most translucent. The surface alpha is high enough
 * that the theme's own foreground colours keep WCAG AA over ANY content scrolling behind the bar,
 * pure black and pure white included (pinned by `FlashChromeGlassPolicyTest`).
 */
public object FlashChromeMaterial {

    public val Header: FlashChromeTokens = FlashChromeTokens(
        surfaceAlpha = 0.88f,
        rimAlpha = 0.10f,
        hairlineAlpha = 0.55f,
    )

    public val Composer: FlashChromeTokens = FlashChromeTokens(
        surfaceAlpha = 0.92f,
        rimAlpha = 0.08f,
        hairlineAlpha = 0.45f,
    )

    public val FloatingControl: FlashChromeTokens = FlashChromeTokens(
        surfaceAlpha = 0.86f,
        rimAlpha = 0.12f,
        hairlineAlpha = 0.50f,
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
 * [None] keeps the opaque surface (reduced motion, minimal chrome, the ultra-low tier, or the user
 * turned "Translucent chat bars" off). [Tint] is the crisp translucent surface every platform draws
 * identically. A separate `Blur` mode existed until 2026-12-01 but rendered exactly like [Tint]
 * because the backdrop blur is not shipped; it was removed rather than left to imply a blur.
 */
public enum class FlashChromeGlassMode { None, Tint }

/**
 * The capability policy for the chrome glass (ADR-380, amended 2026-12-01).
 *
 * The material is a static tint, so it does not depend on the API level: the inputs are the
 * performance gates, the persisted user preference and the OS transparency switch.
 */
public object FlashChromeGlassPolicy {

    /**
     * @param systemTransparency the OS transparency-effects switch (Windows "Transparency
     *   effects"). False gives [FlashChromeGlassMode.None]: the owner chose solid bars, not a
     *   tint, when the OS asks for no transparency (CHROME-BACKDROP-BLUR Q5, 2026-12-01).
     */
    public fun mode(
        minimalChrome: Boolean,
        ultraLowUi: Boolean,
        reduceMotion: Boolean,
        userEnabled: Boolean,
        systemTransparency: Boolean = true,
    ): FlashChromeGlassMode = when {
        !userEnabled || !available(minimalChrome, ultraLowUi, reduceMotion, systemTransparency) ->
            FlashChromeGlassMode.None
        else -> FlashChromeGlassMode.Tint
    }

    /** True when this device tier and OS can show the glass at all (the Settings row explains otherwise). */
    public fun available(
        minimalChrome: Boolean,
        ultraLowUi: Boolean,
        reduceMotion: Boolean,
        systemTransparency: Boolean = true,
    ): Boolean = !minimalChrome && !ultraLowUi && !reduceMotion && systemTransparency

    /** WCAG contrast of [foreground] over the chrome surface composited on [ground]. */
    internal fun foregroundRatio(
        tokens: FlashChromeTokens,
        surface: Color,
        ground: Color,
        foreground: Color,
    ): Float {
        val composited = surface.copy(alpha = tokens.surfaceAlpha).compositeOver(ground)
        return flashContrastRatio(foreground, composited)
    }
}
