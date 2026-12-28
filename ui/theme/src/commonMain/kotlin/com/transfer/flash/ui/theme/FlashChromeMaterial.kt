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
 * 1 px top highlight; [hairlineAlpha] the bottom separator. [blurSurfaceAlpha] is the tint over
 * the blurred backdrop in [FlashChromeGlassMode.Blur]; it may sit below [surfaceAlpha] because the
 * blur already softens the content, but it is pinned by `FlashChromeGlassPolicyTest` to keep
 * 4.5:1 for text and 3:1 for icons over the worst-case ground (pure black or white, ADR-403 / D6).
 */
@Immutable
public data class FlashChromeTokens(
    public val surfaceAlpha: Float,
    public val rimAlpha: Float,
    public val hairlineAlpha: Float,
    public val blurSurfaceAlpha: Float = surfaceAlpha,
)

/** Blur radius in dp and downsample factor chosen by EXP-148 (docs/plans/CHROME-BACKDROP-BLUR.md section 14.3). */
public object FlashChromeBlur {
    public const val RADIUS_DP: Int = 16
    public const val DOWNSAMPLE: Int = 4
}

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
        blurSurfaceAlpha = 0.84f,
    )

    public val Composer: FlashChromeTokens = FlashChromeTokens(
        surfaceAlpha = 0.92f,
        rimAlpha = 0.08f,
        hairlineAlpha = 0.45f,
        blurSurfaceAlpha = 0.88f,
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
 * [None] keeps the opaque surface (reduced motion, minimal chrome, the ultra-low tier, the OS
 * asking for no transparency, or the user turned "Translucent chat bars" off). [Tint] is the crisp
 * translucent surface every platform draws identically. [Blur] shows the messages and wallpaper
 * behind the bar blurred and tinted. `Blur` was removed on 2026-12-01 because it drew exactly like
 * Tint with no renderer behind it; it is back (ADR-403) and the policy only returns it while
 * [FlashChromeGlassPolicy.BLUR_RENDERER_SHIPPED] is true, so it can never again be a name without
 * a blur.
 */
public enum class FlashChromeGlassMode { None, Tint, Blur }

/**
 * What this host can blur cheaply. Built by each host (Android: API level 31+; desktop: Skiko
 * reports a GPU renderer) so [FlashChromeGlassPolicy] stays pure and testable.
 */
@Immutable
public data class FlashBlurCapability(public val canBlur: Boolean) {
    public companion object {
        /** Android's `RenderEffect` blur starts at API 31 (Android 12). */
        public const val ANDROID_MIN_SDK: Int = 31

        public val Unsupported: FlashBlurCapability = FlashBlurCapability(false)
        public val Supported: FlashBlurCapability = FlashBlurCapability(true)

        public fun forAndroid(sdkInt: Int): FlashBlurCapability = FlashBlurCapability(sdkInt >= ANDROID_MIN_SDK)
    }
}

/**
 * The capability policy for the chrome glass (ADR-380, ADR-403).
 *
 * Inputs are the performance gates, the persisted user preference, the OS transparency switch and
 * the host's [FlashBlurCapability].
 */
public object FlashChromeGlassPolicy {

    /**
     * True once the backdrop renderer is wired into the header and the composer (ADR-403 Phase 3).
     * While false [mode] never returns [FlashChromeGlassMode.Blur].
     */
    public const val BLUR_RENDERER_SHIPPED: Boolean = true

    /**
     * @param systemTransparency the OS transparency-effects switch (Windows "Transparency
     *   effects"). False gives [FlashChromeGlassMode.None]: the owner chose solid bars, not a
     *   tint, when the OS asks for no transparency (CHROME-BACKDROP-BLUR Q5, 2026-12-01).
     * @param blurCapability whether the host can blur cheaply; Tint when it cannot.
     * @param highTier D5 / Q1: only the HIGH performance tier may blur; lower eligible tiers stay
     *   on [FlashChromeGlassMode.Tint] until Phase 4 proves them within budget and the owner signs off.
     */
    public fun mode(
        minimalChrome: Boolean,
        ultraLowUi: Boolean,
        reduceMotion: Boolean,
        userEnabled: Boolean,
        systemTransparency: Boolean = true,
        blurCapability: FlashBlurCapability = FlashBlurCapability.Unsupported,
        // TH-04: only the HIGH tier may blur, so a call site that does not say must not get it.
        highTier: Boolean = false,
    ): FlashChromeGlassMode = when {
        !userEnabled || !available(minimalChrome, ultraLowUi, reduceMotion, systemTransparency) ->
            FlashChromeGlassMode.None
        BLUR_RENDERER_SHIPPED && highTier && blurCapability.canBlur -> FlashChromeGlassMode.Blur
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
        blur: Boolean = false,
    ): Float {
        val alpha = if (blur) tokens.blurSurfaceAlpha else tokens.surfaceAlpha
        val composited = surface.copy(alpha = alpha).compositeOver(ground)
        return flashContrastRatio(foreground, composited)
    }
}
