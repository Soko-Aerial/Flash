package com.transfer.flash.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min

@Immutable
data class FlashColors(
    val accentPrimary: Color,
    val accentSecondary: Color,
    /**
     * The fill for a control that carries text or a glyph (send key, a primary button), and the
     * colour that sits on it. One step darker than [accentPrimary] in light (5.21:1 with white) and
     * `pulse400`/`pulse900` in dark (5.85:1), because `white on pulse500` is 3.74:1 and fails AA for
     * a 16sp label. [withAccent] adapts both [accentFill] and [onAccentFill] from the dynamic
     * accent while enforcing at least 4.5:1 WCAG AA contrast.
     */
    val accentFill: Color,
    val onAccentFill: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textOnAccent: Color,
    val textLink: Color,
    val textError: Color,
    val textSuccess: Color,
    val backgroundApp: Color,
    val backgroundChat: Color,
    val backgroundSurface: Color,
    val backgroundSurfaceSubtle: Color,
    val backgroundSurfaceStrong: Color,
    val borderSubtle: Color,
    val borderDefault: Color,
    val borderStrong: Color,
    val chatBgIncoming: Color,
    val chatBgOutgoing: Color,
    val chatBgAttachmentIncoming: Color,
    val chatBgAttachmentOutgoing: Color,
    val chatBorderIncoming: Color,
    val chatTextIncoming: Color,
    val chatTextOutgoing: Color,
    val chatTextTimestamp: Color,
    val chatTextTimestampOutgoing: Color,
    val chatTextUsername: Color,
    val chatTextSystem: Color,
    val composerInputBackground: Color,
    val composerSurface: Color,
    val sheetSurface: Color,
    val scrim: Color,
    /** UI-018: full-screen media viewer backdrop — deliberately near-black in both themes. */
    val mediaViewerBackdrop: Color,
    /** UI-018: media viewer chrome text over the always-dark backdrop. */
    val mediaViewerChromeText: Color,
    val avatarPlaceholderBackground: Color,
    val avatarPlaceholderText: Color,
    val avatarPaletteBackgrounds: List<Color>,
    val avatarPaletteForegrounds: List<Color>,
    val statusOnline: Color,
    val statusOffline: Color,
    val statusTransfer: Color,
) {
    /**
     * UI-036: re-tints accent tokens from the dynamic scheme while keeping neutral/surface slots
     * Flash-owned per ADR-005. [secondary] defaults to [accent] so single-color callers keep
     * working (accentSecondary follows the primary hue).
     *
     * [accentFill], [onAccentFill], and [textLink] are derived from [accent] and adjusted in
     * luminance if needed so button fills and link text maintain at least 4.5:1 WCAG AA contrast
     * against their foregrounds and theme surfaces.
     *
     * [accentPrimary] and [accentSecondary] are adjusted the same way, but only to the 3:1 WCAG
     * non-text minimum: they are used for icons, indicators and fills over the theme surfaces, so an
     * imported `#FFFFFF` in the light theme (or `#000000` in the dark one) can never disappear. Text
     * call sites use [textLink] (4.5:1) rather than the raw accent, and amber text uses [statusTransfer]
     * rather than [accentSecondary] (TH-01).
     */
    fun withAccent(accent: Color, secondary: Color = accent): FlashColors {
        val opaqueAccent = accent.copy(alpha = 1f)
        val opaqueSecondary = secondary.copy(alpha = 1f)
        val isDark = backgroundApp.luminance() < 0.5f
        // The surfaces an accent can be drawn over. Hoisted so the raw-accent clamp below can use
        // the same set the fill/link clamp does.
        val darkSurfaces = listOf(
            backgroundApp,
            backgroundChat,
            backgroundSurface,
            backgroundSurfaceSubtle,
            backgroundSurfaceStrong,
        )
        // TH-02: selected rows and panes sit on backgroundSurfaceStrong in light too; it must be in the set.
        val lightSurfaces = listOf(
            backgroundApp,
            backgroundChat,
            backgroundSurface,
            backgroundSurfaceSubtle,
            backgroundSurfaceStrong,
        )
        val adaptedFill: Color
        val adaptedOnFill: Color
        val adaptedLink: Color
        if (isDark) {
            val darkInk = FlashPalette.graphite900
            adaptedFill = adjustColorToward(
                base = opaqueAccent,
                target = FlashPalette.white,
                meetsMin = { candidate ->
                    flashContrastRatio(darkInk, candidate) >= MIN_AA_CONTRAST &&
                        flashContrastRatio(candidate, backgroundSurfaceStrong) >= MIN_AA_CONTRAST
                },
                meetsTarget = { candidate ->
                    flashContrastRatio(darkInk, candidate) >= TARGET_AA_CONTRAST &&
                        flashContrastRatio(candidate, backgroundSurfaceStrong) >= TARGET_AA_CONTRAST
                },
            )
            adaptedOnFill = darkInk
            adaptedLink = adjustColorToward(
                base = opaqueAccent,
                target = FlashPalette.white,
                meetsMin = { candidate ->
                    darkSurfaces.all { bg -> flashContrastRatio(candidate, bg) >= MIN_AA_CONTRAST }
                },
                meetsTarget = { candidate ->
                    darkSurfaces.all { bg -> flashContrastRatio(candidate, bg) >= TARGET_AA_CONTRAST }
                },
            )
        } else {
            val lightInk = FlashPalette.white
            adaptedFill = adjustColorToward(
                base = opaqueAccent,
                target = FlashPalette.black,
                meetsMin = { candidate ->
                    flashContrastRatio(lightInk, candidate) >= MIN_AA_CONTRAST
                },
                meetsTarget = { candidate ->
                    flashContrastRatio(lightInk, candidate) >= TARGET_AA_CONTRAST
                },
            )
            adaptedOnFill = lightInk
            adaptedLink = adjustColorToward(
                base = opaqueAccent,
                target = FlashPalette.black,
                meetsMin = { candidate ->
                    lightSurfaces.all { bg -> flashContrastRatio(candidate, bg) >= MIN_AA_CONTRAST }
                },
                meetsTarget = { candidate ->
                    lightSurfaces.all { bg -> flashContrastRatio(candidate, bg) >= TARGET_AA_CONTRAST }
                },
            )
        }
        // The raw accent is what presets and per-chat accents hand back, so it must stay visible on
        // the surfaces it is drawn over. 3:1 is the WCAG non-text minimum; text uses textLink above.
        val accentSurfaces = if (isDark) darkSurfaces else lightSurfaces
        val accentTarget = if (isDark) FlashPalette.white else FlashPalette.black
        fun visibleAccent(base: Color): Color = adjustColorToward(
            base = base,
            target = accentTarget,
            meetsMin = { candidate ->
                accentSurfaces.all { bg -> flashContrastRatio(candidate, bg) >= MIN_NON_TEXT_CONTRAST }
            },
            meetsTarget = { candidate ->
                accentSurfaces.all { bg -> flashContrastRatio(candidate, bg) >= TARGET_NON_TEXT_CONTRAST }
            },
        )
        val adaptedAccent = visibleAccent(opaqueAccent)
        val adaptedSecondary = visibleAccent(opaqueSecondary)
        return copy(
            accentPrimary = adaptedAccent,
            accentSecondary = adaptedSecondary,
            accentFill = adaptedFill,
            onAccentFill = adaptedOnFill,
            textOnAccent = adaptedOnFill,
            textLink = adaptedLink,
        )
    }

    /**
     * Resolves a per-sender hue for group message headers and quoted replies (B4, D5).
     *
     * Index selection shares [com.transfer.flash.ui.avatar.flashAvatarPaletteIndex] so the
     * sender's avatar, header name, and quoted-reply bar/name never disagree, while adjusting
     * luminance when necessary to guarantee WCAG AA (4.5:1) for text or non-text (3.0:1)
     * contrast for the reply accent bar across incoming bubble surfaces.
     */
    public fun senderColor(seed: String, isDark: Boolean, forBar: Boolean = false): Color {
        val basePalette = if (isDark) SENDER_DARK_SEEDS else SENDER_LIGHT_SEEDS
        val index = com.transfer.flash.ui.avatar.flashAvatarPaletteIndex(seed, basePalette.size)
        val base = basePalette[index]
        val surfaces = if (forBar) {
            listOf(chatBgIncoming, backgroundSurfaceSubtle)
        } else {
            listOf(chatBgIncoming, backgroundSurfaceSubtle, backgroundChat)
        }
        val minContrast = if (forBar) MIN_NON_TEXT_CONTRAST else MIN_AA_CONTRAST
        val targetContrast = if (forBar) TARGET_NON_TEXT_CONTRAST else TARGET_AA_CONTRAST
        val preferredTarget = if (isDark) FlashPalette.white else FlashPalette.black
        val target = if (surfaces.all { bg -> flashContrastRatio(preferredTarget, bg) >= minContrast }) {
            preferredTarget
        } else {
            val alt = if (isDark) FlashPalette.black else FlashPalette.white
            if (surfaces.all { bg -> flashContrastRatio(alt, bg) >= minContrast }) alt else preferredTarget
        }
        return adjustColorToward(
            base = base,
            target = target,
            meetsMin = { candidate ->
                surfaces.all { bg -> flashContrastRatio(candidate, bg) >= minContrast }
            },
            meetsTarget = { candidate ->
                surfaces.all { bg -> flashContrastRatio(candidate, bg) >= targetContrast }
            },
        )
    }

    companion object {
        private val SENDER_LIGHT_SEEDS = listOf(
            FlashPalette.pulse700,
            FlashPalette.cyan700,
            FlashPalette.violet700,
            FlashPalette.spark700,
            FlashPalette.success700,
        )

        private val SENDER_DARK_SEEDS = listOf(
            FlashPalette.pulse300,
            FlashPalette.cyan150,
            FlashPalette.violet150,
            FlashPalette.spark400,
            FlashPalette.success400,
        )

        fun light(): FlashColors = FlashColors(
            // TH-02: pulse500 is 2.72:1 on backgroundSurfaceStrong (selected rows); pulse600 is >= 3.79:1 on every light surface.
            accentPrimary = FlashPalette.pulse600,
            accentSecondary = FlashPalette.spark500,
            accentFill = FlashPalette.pulse600,
            onAccentFill = FlashPalette.white,
            textPrimary = FlashPalette.graphite900,
            textSecondary = FlashPalette.graphite700,
            textTertiary = FlashPalette.graphite600,
            textOnAccent = FlashPalette.white,
            // TH-03: pulse600 was 4.45:1 on backgroundChat (graphite100), under AA; pulse700 clears it on every light surface.
            textLink = FlashPalette.pulse700,
            textError = FlashPalette.error600,
            textSuccess = FlashPalette.success700,
            backgroundApp = FlashPalette.graphite50,
            backgroundChat = FlashPalette.graphite100,
            backgroundSurface = FlashPalette.white,
            backgroundSurfaceSubtle = FlashPalette.graphite50,
            backgroundSurfaceStrong = FlashPalette.graphite150,
            borderSubtle = FlashPalette.graphite100,
            borderDefault = FlashPalette.graphite150,
            borderStrong = FlashPalette.graphite300,
            chatBgIncoming = FlashPalette.white,
            chatBgOutgoing = FlashPalette.pulse100,
            chatBgAttachmentIncoming = FlashPalette.graphite150,
            chatBgAttachmentOutgoing = FlashPalette.pulse150,
            chatBorderIncoming = FlashPalette.graphite150,
            chatTextIncoming = FlashPalette.graphite900,
            chatTextOutgoing = FlashPalette.pulse900,
            chatTextTimestamp = FlashPalette.graphite600,
            chatTextTimestampOutgoing = FlashPalette.pulse700,
            chatTextUsername = FlashPalette.graphite700,
            chatTextSystem = FlashPalette.graphite700,
            composerInputBackground = FlashPalette.graphite50,
            composerSurface = FlashPalette.white,
            sheetSurface = FlashPalette.white,
            scrim = FlashPalette.scrimLight,
            mediaViewerBackdrop = FlashPalette.mediaBackdropLight,
            mediaViewerChromeText = FlashPalette.white,
            avatarPlaceholderBackground = FlashPalette.graphite150,
            avatarPlaceholderText = FlashPalette.graphite600,
            avatarPaletteBackgrounds = listOf(
                FlashPalette.pulse150,
                FlashPalette.cyan150,
                FlashPalette.violet150,
                FlashPalette.spark150,
                FlashPalette.success150,
            ),
            avatarPaletteForegrounds = listOf(
                FlashPalette.pulse900,
                FlashPalette.cyan900,
                FlashPalette.violet900,
                FlashPalette.spark900,
                FlashPalette.success900,
            ),
            statusOnline = FlashPalette.success500,
            statusOffline = FlashPalette.graphite500,
            statusTransfer = FlashPalette.spark700,
        )

        fun dark(): FlashColors = FlashColors(
            accentPrimary = FlashPalette.pulse400,
            accentSecondary = FlashPalette.spark400,
            accentFill = FlashPalette.pulse400,
            onAccentFill = FlashPalette.pulse900,
            textPrimary = FlashPalette.graphite50,
            textSecondary = FlashPalette.graphite300,
            textTertiary = FlashPalette.graphite400,
            // UI-035 audit fix: was white — only 2.5:1 on pulse400; pulse900 is ~5.9:1.
            textOnAccent = FlashPalette.pulse900,
            textLink = FlashPalette.pulse300,
            textError = FlashPalette.error400,
            textSuccess = FlashPalette.success400,
            backgroundApp = FlashPalette.void,
            backgroundChat = FlashPalette.surface0,
            backgroundSurface = FlashPalette.surface1,
            backgroundSurfaceSubtle = FlashPalette.surface0,
            backgroundSurfaceStrong = FlashPalette.surface2,
            borderSubtle = FlashPalette.surface2,
            borderDefault = FlashPalette.surface3,
            borderStrong = FlashPalette.graphite700,
            chatBgIncoming = FlashPalette.surface2,
            chatBgOutgoing = FlashPalette.pulse800,
            chatBgAttachmentIncoming = FlashPalette.surface3,
            chatBgAttachmentOutgoing = FlashPalette.pulse700,
            chatBorderIncoming = FlashPalette.surface3,
            chatTextIncoming = FlashPalette.graphite50,
            chatTextOutgoing = FlashPalette.pulse100,
            chatTextTimestamp = FlashPalette.graphite400,
            chatTextTimestampOutgoing = FlashPalette.pulse300,
            chatTextUsername = FlashPalette.graphite300,
            chatTextSystem = FlashPalette.graphite300,
            composerInputBackground = FlashPalette.surface0,
            composerSurface = FlashPalette.surface1,
            sheetSurface = FlashPalette.surface1,
            scrim = FlashPalette.scrimDark,
            mediaViewerBackdrop = FlashPalette.mediaBackdropDark,
            mediaViewerChromeText = FlashPalette.white,
            // UI-035 audit fix: graphite500 was 2.8:1 on surface3; graphite300 is ~5.8:1.
            avatarPlaceholderBackground = FlashPalette.surface3,
            avatarPlaceholderText = FlashPalette.graphite300,
            avatarPaletteBackgrounds = listOf(
                FlashPalette.pulse700,
                FlashPalette.cyan700,
                FlashPalette.violet700,
                FlashPalette.spark700,
                FlashPalette.success700,
            ),
            avatarPaletteForegrounds = listOf(
                FlashPalette.pulse100,
                FlashPalette.cyan100,
                FlashPalette.violet100,
                FlashPalette.spark100,
                FlashPalette.success100,
            ),
            statusOnline = FlashPalette.success400,
            statusOffline = FlashPalette.graphite500,
            statusTransfer = FlashPalette.spark400,
        )
    }
}

/** Raw palette — composables must use [FlashColors] semantic tokens. */
internal object FlashPalette {
    val white = Color(0xFFFFFFFF)
    val black = Color(0xFF000000)
    val void = Color(0xFF07080A)

    val pulse50 = Color(0xFFE8FAF7)
    val pulse100 = Color(0xFFC8F0EA)
    val pulse150 = Color(0xFF9FE0D6)
    val pulse300 = Color(0xFF4ECCBE)
    val pulse400 = Color(0xFF1FB8A6)
    val pulse500 = Color(0xFF0D9488)
    val pulse600 = Color(0xFF0A7A70)
    val pulse700 = Color(0xFF085F58)
    val pulse800 = Color(0xFF0F3D38)
    val pulse900 = Color(0xFF042F2B)

    val spark100 = Color(0xFFFFF0D6)
    val spark150 = Color(0xFFFFE0A8)
    val spark400 = Color(0xFFFFB84D)
    val spark500 = Color(0xFFE8950A)
    val spark700 = Color(0xFF9A6200)
    val spark900 = Color(0xFF4A3000)

    val cyan100 = Color(0xFFD4F5F8)
    val cyan150 = Color(0xFFA8E8EF)
    val cyan700 = Color(0xFF006970)
    val cyan900 = Color(0xFF002124)

    val violet100 = Color(0xFFEDE8FF)
    val violet150 = Color(0xFFD4CBFF)
    val violet700 = Color(0xFF553BD8)
    val violet900 = Color(0xFF1A114D)

    val success100 = Color(0xFFD4F5E0)
    val success150 = Color(0xFFA8E8C0)
    val success400 = Color(0xFF4ADE80)
    val success500 = Color(0xFF1A9B52)
    val success700 = Color(0xFF0F6B38)
    val success900 = Color(0xFF002213)

    val error400 = Color(0xFFF87171)
    val error500 = Color(0xFFD64545)
    val error600 = Color(0xFFB32626)
    val errorContainerLight = Color(0xFFFEE2E2)
    val errorContainerDark = Color(0xFF5C1919)
    val onErrorContainerDark = Color(0xFFFEE2E2)

    val graphite50 = Color(0xFFF5F6F8)
    val graphite100 = Color(0xFFEBEDF2)
    val graphite150 = Color(0xFFD8DCE4)
    val graphite300 = Color(0xFFA8B0C0)
    val graphite400 = Color(0xFF929BAE)
    val graphite500 = Color(0xFF6E778A)
    val graphite600 = Color(0xFF586173)
    val graphite700 = Color(0xFF454C5C)
    val graphite900 = Color(0xFF171A22)

    val surface0 = Color(0xFF101218)
    val surface1 = Color(0xFF181C26)
    val surface2 = Color(0xFF222836)
    val surface3 = Color(0xFF2C3244)

    val scrimLight = Color(0x66000000)
    val scrimDark = Color(0x99000000)
    val mediaBackdropLight = Color(0xFF0A0C0E)
    val mediaBackdropDark = Color(0xFF050607)
}

private const val MIN_AA_CONTRAST = 4.5f
// Slight margin above 4.5:1 prevents 8-bit colour rounding from dipping below WCAG AA.
private const val TARGET_AA_CONTRAST = 4.55f

/** WCAG non-text contrast (UI components and graphical objects), for the raw accent tokens. */
private const val MIN_NON_TEXT_CONTRAST = 3f
private const val TARGET_NON_TEXT_CONTRAST = 3.05f

/**
 * The public face of the WCAG contrast maths, for modules that derive colours from the palette
 * (the outgoing-bubble wash in `:ui:chat`) and must prove they keep text readable.
 */
public object FlashContrast {
    /** WCAG AA for body and small text. */
    public const val TEXT_AA: Float = MIN_AA_CONTRAST

    /** WCAG non-text minimum (icons, indicators) and large text. */
    public const val NON_TEXT: Float = MIN_NON_TEXT_CONTRAST

    /** WCAG contrast ratio of [foreground] over [background]; alpha is ignored. */
    public fun ratio(foreground: Color, background: Color): Float = flashContrastRatio(foreground, background)
}

internal fun flashContrastRatio(foreground: Color, background: Color): Float {
    val lf = foreground.luminance()
    val lb = background.luminance()
    return (max(lf, lb) + 0.05f) / (min(lf, lb) + 0.05f)
}

private fun adjustColorToward(
    base: Color,
    target: Color,
    meetsMin: (Color) -> Boolean,
    meetsTarget: (Color) -> Boolean,
): Color {
    if (meetsMin(base)) return base
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) * 0.5f
        val candidate = lerp(base, target, mid)
        if (meetsTarget(candidate)) hi = mid else lo = mid
    }
    val adjusted = lerp(base, target, hi)
    return if (meetsMin(adjusted)) adjusted else target
}
