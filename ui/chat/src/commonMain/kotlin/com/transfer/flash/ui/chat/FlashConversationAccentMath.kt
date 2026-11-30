package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import com.transfer.flash.ui.theme.FlashColors

/**
 * Task 7b: the three colours one optional conversation accent contributes to a chat.
 *
 * Each is already resolved for the active theme, so a call site never has to decide whether it is
 * in light or dark: [senderName] is usable as text on the incoming bubble, [bar] as a 3 dp accent
 * bar inside the quoted-reply card, and [swatch] as the picker chip's dot.
 */
public data class FlashConversationAccentTokens(
    /** The sender name in a group bubble, and the conversation title in the header. */
    val senderName: Color,
    /** The quoted-reply accent bar (never its background or snippet). */
    val bar: Color,
    /** The opaque colour a picker chip paints, before any theme adaptation. */
    val swatch: Color,
)

/**
 * Pure presentation maths for the per-conversation accent (Task 7b).
 *
 * The accent is a tint, not a palette. Rather than hand-rolling contrast maths here (a second
 * implementation that could drift from the design system), [tokens] feeds the seed through
 * [FlashColors.withAccent]: that single clamp keeps `textLink` at >= 4.5:1 against the theme
 * surfaces in *both* themes — and the incoming bubble fill (`chatBgIncoming`) is
 * `backgroundSurface` in light and `backgroundSurfaceStrong` in dark, both of which are in the
 * clamp's surface sets. The default chat ground (`backgroundChat`) is in the set too, so a tinted
 * sender name is AA in light and dark without product-side contrast code. The one caveat is a
 * user-chosen Custom wallpaper, whose raw ground colour is deliberately outside Flash's palette;
 * there the tint inherits exactly the exposure the untinted sender name already had.
 */
public object FlashConversationAccentMath {

    /**
     * The tokens for [accent], or null when no accent is set — null means "leave the theme's own
     * colours untouched", which is exactly today's rendering.
     */
    public fun tokens(accent: Color?, colors: FlashColors): FlashConversationAccentTokens? {
        if (accent == null) return null
        val adapted = colors.withAccent(accent)
        return FlashConversationAccentTokens(
            senderName = adapted.textLink,
            bar = adapted.accentFill,
            swatch = accent.copy(alpha = 1f),
        )
    }

    /**
     * The chips the picker offers: five named avatar hues, kept here in one place.
     *
     * `:ui:theme`'s `FlashPalette` is `internal`, and [FlashColors.avatarPaletteBackgrounds] is a
     * per-instance list whose values differ between light and dark, so it cannot be the stored
     * seed. These five are therefore fixed opaque mid-tone hues of the shipped families (Teal,
     * Cyan, Violet, Amber, Green) rather than one theme's avatar backgrounds: the stored `#RRGGBB`
     * means the same thing on both hosts, and [tokens] adapts it per theme.
     */
    public val pickerColours: List<Color> = listOf(
        Color(0xFF0D9488), // Teal
        Color(0xFF006970), // Cyan
        Color(0xFF553BD8), // Violet
        Color(0xFFE8950A), // Amber
        Color(0xFF1A9B52), // Green
    )
}
