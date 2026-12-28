package com.transfer.flash.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

private val LocalFlashColors = compositionLocalOf { FlashColors.light() }
private val LocalFlashTypography = compositionLocalOf { FlashTypography.default() }
private val LocalFlashMotion = compositionLocalOf { FlashMotion(reduceMotion = false) }
private val LocalPowerEffects = compositionLocalOf { FlashEffects() }
private val LocalFlashMinimalChrome = compositionLocalOf { false }
private val LocalFlashUltraLowUi = compositionLocalOf { false }
private val LocalFlashDark = compositionLocalOf { false }
private val LocalFlashChromeGlass = compositionLocalOf { true }
private val LocalFlashSystemTransparency = compositionLocalOf { true }
private val LocalFlashBlurCapability = compositionLocalOf { FlashBlurCapability.Unsupported }
private val LocalFlashHighTier = compositionLocalOf { true }

/**
 * Access Flash chat design tokens. Do not use MaterialTheme.colorScheme for chat-visible styling.
 */
object FlashTheme {
    val colors: FlashColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashColors.current

    val typography: FlashTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashTypography.current

    /** Temporary, presentation-only restrictions from the battery observer. */
    val powerEffects: FlashEffects
        @Composable
        @ReadOnlyComposable
        get() = LocalPowerEffects.current

    val motion: FlashMotion
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashMotion.current

    /**
     * True when this device cannot afford decorative render work — drop-shadows, gradient washes,
     * blur layers (ERROR-033).
     *
     * Distinct from [motion]'s `reduceMotion`, which removes *change over time*: a shadow costs the
     * same on a still frame as on a moving one, so switching animations off does not pay for it.
     * A call site should draw the flat equivalent, never nothing — this is a budget for ornament,
     * not for information.
     */
    val minimalChrome: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashMinimalChrome.current

    /**
     * True on severely constrained hardware (BelFone SCP810, Android <= 8.1, <= 2GB RAM).
     * Bypasses offscreen buffers (saveLayer), non-rectangular clipping, graphics layers,
     * gradient shaders, and loop-based canvas drawing.
     */
    val ultraLowUi: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashUltraLowUi.current

    /**
     * True when the authored dark palette is active.
     *
     * Exposed because the chat wallpaper (ADR-355) has its own light and dark ground per preset and
     * is painted outside the semantic colour slots; deriving it from a surface's luminance would
     * break the moment a preset's ground is intentionally deep in light mode.
     */
    val isDark: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashDark.current

    /**
     * The persisted "Translucent chat bars" preference (ADR-380 amendment 2026-12-01). The chrome
     * glass still applies its own tier gates on top; this is only the user's opt-out.
     */
    val chromeGlass: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashChromeGlass.current

    /**
     * Whether the operating system allows transparency effects (Windows "Transparency effects").
     * False keeps the chat bars opaque whatever [chromeGlass] says (CHROME-BACKDROP-BLUR Q5,
     * owner 2026-12-01). True on every host that has no such setting.
     */
    val systemTransparency: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashSystemTransparency.current

    /** What this host can blur cheaply (Android API 31+, a desktop GPU renderer). Default: nothing. */
    val blurCapability: FlashBlurCapability
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashBlurCapability.current

    /** True only on the HIGH performance tier (D5 / Q1: backdrop blur is HIGH-tier only). */
    val highTier: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalFlashHighTier.current
}

/**
 * Provides Flash-owned semantic colors and typography for premium chat UI.
 *
 * @param darkTheme Renders the authored Flash Pulse dark palette (UI-035). Not an inversion
 *   of light: graphite/void layered surfaces with brighter accents.
 * @param dynamicAccent UI-036. When true on Android 12+ (SDK 31), tints only
 *   [FlashColors.accentPrimary], [FlashColors.accentSecondary] and [FlashColors.textLink]
 *   from the system wallpaper scheme; surfaces, neutrals, bubbles and all other slots stay
 *   Flash-owned per ADR-005. Default false — Flash Pulse identity first.
 * @param hapticsEnabled UI-039/UI-049 user preference. False silences every
 *   [rememberFlashHaptics] call site in the subtree without touching the call sites.
 * @param minimalChrome ERROR-033. True strips decorative render work from the subtree — see
 *   [FlashTheme.minimalChrome]. The host derives it from the device performance tier
 *   (`FlashPerformanceMode.minimalChrome`); default false keeps the full Flash Pulse look.
 * @param chromeGlass the user's "Translucent chat bars" preference, exposed as
 *   [FlashTheme.chromeGlass]. Default true.
 * @param systemTransparency the OS transparency-effects switch, exposed as
 *   [FlashTheme.systemTransparency]. Default true (hosts without such a setting).
 * @param blurCapability whether the host can blur cheaply, exposed as [FlashTheme.blurCapability].
 *   Default [FlashBlurCapability.Unsupported] (Tint).
 * @param animatePalette when true, a change of [colors], [darkTheme] or the dynamic accent
 *   crossfades over [PALETTE_CROSSFADE_MS] — but only on the HIGH tier: reduced motion,
 *   [minimalChrome] and [ultraLowUi] always switch instantly. Default false so previews, tests and
 *   transient windows never animate; the two app roots opt in.
 */
@Composable
fun FlashTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicAccent: Boolean = false,
    hapticsEnabled: Boolean = true,
    minimalChrome: Boolean = false,
    ultraLowUi: Boolean = false,
    colors: FlashColors = if (darkTheme) FlashColors.dark() else FlashColors.light(),
    typography: FlashTypography = FlashTypography.default(),
    motion: FlashMotion = rememberFlashMotion(),
    chromeGlass: Boolean = true,
    systemTransparency: Boolean = true,
    blurCapability: FlashBlurCapability = FlashBlurCapability.Unsupported,
    // TH-04: only the HIGH tier may blur; hosts pass their performance mode, everything else stays off.
    highTier: Boolean = false,
    animatePalette: Boolean = false,
    powerEffects: FlashEffects = LocalPowerEffects.current,
    content: @Composable () -> Unit,
) {
    val dynamicScheme = if (dynamicAccent) flashDynamicColorScheme(dark = darkTheme) else null
    val resolvedColors = remember(colors, dynamicScheme) {
        resolveAccent(
            dynamicAccent = dynamicAccent,
            // Was `Build.VERSION.SDK_INT`. [flashDynamicColorScheme] already returns null below
            // SDK 31, so a non-null scheme *proves* the device is >= 31 and a null one leaves the
            // predicate false either way — the resolved colors are identical for every
            // (dynamicAccent, sdkInt) pair the old code could see. The check stays because
            // [resolveAccent] is the unit-tested seam and its 5 tests drive `sdkInt` directly.
            sdkInt = dynamicScheme?.let { DYNAMIC_ACCENT_MIN_SDK } ?: 0,
            dynamicPrimary = dynamicScheme?.primary,
            dynamicSecondary = dynamicScheme?.secondary,
            fallback = colors,
        )
    }
    val shownColors = animateFlashColors(
        target = resolvedColors,
        animate = animatePalette && !powerEffects.disableCrossfade && !motion.reduceMotion && !minimalChrome && !ultraLowUi,
    )
    val rememberedTypography = remember(typography) { typography }
    val rememberedMotion = if (powerEffects.forceReducedMotion) rememberFlashMotion(true) else motion

    CompositionLocalProvider(
        LocalFlashColors provides shownColors,
        LocalFlashTypography provides rememberedTypography,
        LocalFlashMotion provides rememberedMotion,
        LocalPowerEffects provides powerEffects,
        LocalFlashMinimalChrome provides minimalChrome,
        LocalFlashUltraLowUi provides ultraLowUi,
        LocalFlashHapticsEnabled provides hapticsEnabled,
        LocalFlashDark provides darkTheme,
        LocalFlashChromeGlass provides (chromeGlass && !powerEffects.disableGlass),
        LocalFlashSystemTransparency provides systemTransparency,
        LocalFlashBlurCapability provides (if (powerEffects.disableBlur) FlashBlurCapability.Unsupported else blurCapability),
        LocalFlashHighTier provides highTier,
        content = content,
    )
}

/**
 * The system wallpaper-derived Material scheme, or `null` when the platform has none (UI-036).
 *
 * Android returns `dynamicDarkColorScheme`/`dynamicLightColorScheme` on SDK 31+ and `null`
 * below it — so the SDK gate that used to live inline in [FlashTheme] now lives in the `actual`.
 * Desktop always returns `null`: there is no OS wallpaper-palette API behind Compose Desktop, so
 * `dynamicAccent = true` is simply inert there rather than an error.
 *
 * `@Composable` because the Android side needs `LocalContext`. Only accent slots are consumed
 * from the result ([resolveAccent]); Flash never adopts a system scheme wholesale (ADR-005).
 */
@Composable
internal expect fun flashDynamicColorScheme(dark: Boolean): ColorScheme?

/** `android.os.Build.VERSION_CODES.S` — a literal, so [resolveAccent] stays platform-free. */
internal const val DYNAMIC_ACCENT_MIN_SDK = 31

/**
 * Pure decision logic for UI-036 accent tinting; unit-testable without Robolectric.
 *
 * Returns [fallback] untouched unless [dynamicAccent] is enabled, the device SDK meets
 * Android 12 ([DYNAMIC_ACCENT_MIN_SDK]), and a dynamic primary was actually produced.
 * Only accentPrimary/accentSecondary/textLink are re-tinted ([FlashColors.withAccent]);
 * a missing secondary falls back to the primary hue.
 */
internal fun resolveAccent(
    dynamicAccent: Boolean,
    sdkInt: Int,
    dynamicPrimary: Color?,
    dynamicSecondary: Color?,
    fallback: FlashColors,
): FlashColors =
    if (dynamicAccent && sdkInt >= DYNAMIC_ACCENT_MIN_SDK && dynamicPrimary != null) {
        fallback.withAccent(accent = dynamicPrimary, secondary = dynamicSecondary ?: dynamicPrimary)
    } else {
        fallback
    }
