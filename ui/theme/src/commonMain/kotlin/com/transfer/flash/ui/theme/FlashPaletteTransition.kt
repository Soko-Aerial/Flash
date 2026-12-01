package com.transfer.flash.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * 2026-12-01 (UI-075 polish): the whole-palette crossfade when the theme, accent or light/dark mode
 * changes.
 *
 * ONE progress animation drives every token: [animateFlashColors] keeps the palette the screen
 * was showing when the change arrived ([from]) and the new one ([to]) and hands out
 * [lerpFlashColors] of the two. That is one `Animatable<Float>`, not sixty `animateColorAsState`
 * calls, and it allocates one [FlashColors] per frame for [PALETTE_CROSSFADE_MS] only.
 *
 * Cost, stated rather than measured: during the crossfade every composable that reads
 * `FlashTheme.colors` recomposes once per frame (about 21 frames at 60 Hz). That is why it is gated
 * to the HIGH tier: reduced motion, `minimalChrome` and `ultraLowUi` switch instantly, and the first
 * composition never animates.
 */
public const val PALETTE_CROSSFADE_MS: Int = 350

/** Every [FlashColors] token interpolated in the same colour space `Color.lerp` uses (Oklab). */
public fun lerpFlashColors(from: FlashColors, to: FlashColors, fraction: Float): FlashColors {
    if (fraction <= 0f) return from
    if (fraction >= 1f) return to
    return FlashColors(
        accentPrimary = lerp(from.accentPrimary, to.accentPrimary, fraction),
        accentSecondary = lerp(from.accentSecondary, to.accentSecondary, fraction),
        accentFill = lerp(from.accentFill, to.accentFill, fraction),
        onAccentFill = lerp(from.onAccentFill, to.onAccentFill, fraction),
        textPrimary = lerp(from.textPrimary, to.textPrimary, fraction),
        textSecondary = lerp(from.textSecondary, to.textSecondary, fraction),
        textTertiary = lerp(from.textTertiary, to.textTertiary, fraction),
        textOnAccent = lerp(from.textOnAccent, to.textOnAccent, fraction),
        textLink = lerp(from.textLink, to.textLink, fraction),
        textError = lerp(from.textError, to.textError, fraction),
        textSuccess = lerp(from.textSuccess, to.textSuccess, fraction),
        backgroundApp = lerp(from.backgroundApp, to.backgroundApp, fraction),
        backgroundChat = lerp(from.backgroundChat, to.backgroundChat, fraction),
        backgroundSurface = lerp(from.backgroundSurface, to.backgroundSurface, fraction),
        backgroundSurfaceSubtle = lerp(from.backgroundSurfaceSubtle, to.backgroundSurfaceSubtle, fraction),
        backgroundSurfaceStrong = lerp(from.backgroundSurfaceStrong, to.backgroundSurfaceStrong, fraction),
        borderSubtle = lerp(from.borderSubtle, to.borderSubtle, fraction),
        borderDefault = lerp(from.borderDefault, to.borderDefault, fraction),
        borderStrong = lerp(from.borderStrong, to.borderStrong, fraction),
        chatBgIncoming = lerp(from.chatBgIncoming, to.chatBgIncoming, fraction),
        chatBgOutgoing = lerp(from.chatBgOutgoing, to.chatBgOutgoing, fraction),
        chatBgAttachmentIncoming = lerp(from.chatBgAttachmentIncoming, to.chatBgAttachmentIncoming, fraction),
        chatBgAttachmentOutgoing = lerp(from.chatBgAttachmentOutgoing, to.chatBgAttachmentOutgoing, fraction),
        chatBorderIncoming = lerp(from.chatBorderIncoming, to.chatBorderIncoming, fraction),
        chatTextIncoming = lerp(from.chatTextIncoming, to.chatTextIncoming, fraction),
        chatTextOutgoing = lerp(from.chatTextOutgoing, to.chatTextOutgoing, fraction),
        chatTextTimestamp = lerp(from.chatTextTimestamp, to.chatTextTimestamp, fraction),
        chatTextTimestampOutgoing = lerp(from.chatTextTimestampOutgoing, to.chatTextTimestampOutgoing, fraction),
        chatTextUsername = lerp(from.chatTextUsername, to.chatTextUsername, fraction),
        chatTextSystem = lerp(from.chatTextSystem, to.chatTextSystem, fraction),
        composerInputBackground = lerp(from.composerInputBackground, to.composerInputBackground, fraction),
        composerSurface = lerp(from.composerSurface, to.composerSurface, fraction),
        sheetSurface = lerp(from.sheetSurface, to.sheetSurface, fraction),
        scrim = lerp(from.scrim, to.scrim, fraction),
        mediaViewerBackdrop = lerp(from.mediaViewerBackdrop, to.mediaViewerBackdrop, fraction),
        mediaViewerChromeText = lerp(from.mediaViewerChromeText, to.mediaViewerChromeText, fraction),
        avatarPlaceholderBackground = lerp(from.avatarPlaceholderBackground, to.avatarPlaceholderBackground, fraction),
        avatarPlaceholderText = lerp(from.avatarPlaceholderText, to.avatarPlaceholderText, fraction),
        avatarPaletteBackgrounds = lerpList(from.avatarPaletteBackgrounds, to.avatarPaletteBackgrounds, fraction),
        avatarPaletteForegrounds = lerpList(from.avatarPaletteForegrounds, to.avatarPaletteForegrounds, fraction),
        statusOnline = lerp(from.statusOnline, to.statusOnline, fraction),
        statusOffline = lerp(from.statusOffline, to.statusOffline, fraction),
        statusTransfer = lerp(from.statusTransfer, to.statusTransfer, fraction),
    )
}

private fun lerpList(from: List<Color>, to: List<Color>, fraction: Float): List<Color> =
    if (from.size != to.size) {
        if (fraction < 0.5f) from else to
    } else {
        List(to.size) { index -> lerp(from[index], to[index], fraction) }
    }

/**
 * Returns [target], crossfaded from the previously shown palette when [animate] is true.
 * With [animate] false the target is returned synchronously (no one-frame lag, no animation).
 */
@Composable
public fun animateFlashColors(target: FlashColors, animate: Boolean): FlashColors {
    val transition = remember { PaletteTransition(target) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target, animate) {
        if (target == transition.to) return@LaunchedEffect
        if (!animate) {
            transition.from = target
            transition.to = target
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        // Start from whatever is on screen right now, so a change during a crossfade bends
        // smoothly instead of jumping back to the older palette.
        transition.from = lerpFlashColors(transition.from, transition.to, progress.value)
        transition.to = target
        progress.snapTo(0f)
        progress.animateTo(1f, tween(PALETTE_CROSSFADE_MS, easing = FastOutSlowInEasing))
    }
    if (!animate) return target
    val fraction = progress.value
    return if (fraction >= 1f) transition.to else lerpFlashColors(transition.from, transition.to, fraction)
}

private class PaletteTransition(initial: FlashColors) {
    var from by mutableStateOf(initial)
    var to by mutableStateOf(initial)
}
