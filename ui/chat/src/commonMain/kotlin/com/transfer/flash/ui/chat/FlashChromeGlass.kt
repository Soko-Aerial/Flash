package com.transfer.flash.ui.chat

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.theme.FlashChromeBlur
import com.transfer.flash.ui.theme.FlashChromeGlassMode
import com.transfer.flash.ui.theme.FlashChromeGlassPolicy
import com.transfer.flash.ui.theme.FlashChromeMaterial
import com.transfer.flash.ui.theme.FlashChromeRole
import com.transfer.flash.ui.theme.FlashTheme

/**
 * T9 / ADR-403: the translucent chrome material for the chat header and composer.
 *
 * The material is a role-specific tint of the theme surface plus a 1 px top rim and a bottom
 * hairline, optionally backed by a live downsampled backdrop blur ([FlashChromeGlassMode.Blur])
 * when [backdrop] is provided and the device capability policy selects `Blur`. It is applied to
 * exactly those two surfaces: never to message bubbles, and never to a password, security or
 * enrolment sheet (pinned by `FlashChromeGlassWiringTest`).
 *
 * The mode comes from [FlashChromeGlassPolicy]: reduced motion, minimal chrome, the ultra-low tier,
 * the "Translucent chat bars" preference ([FlashTheme.chromeGlass]) or the OS transparency switch
 * ([FlashTheme.systemTransparency], Windows "Transparency effects") keep the opaque [fallback].
 * Capable HIGH-tier hosts with a live [backdrop] blur the conversation content under
 * `blurSurfaceAlpha` (falling back to `surfaceAlpha` Tint when a non-capturable surface intersects
 * the sampling area per D8); all other eligible hosts draw the crisp `Tint`.
 */
@Composable
internal fun Modifier.flashChromeGlass(
    role: FlashChromeRole,
    fallback: Color,
    backdrop: FlashBackdrop? = LocalFlashBackdrop.current,
): Modifier {
    val colors = FlashTheme.colors
    val tokens = FlashChromeMaterial.tokens(role)
    val mode = FlashChromeGlassPolicy.mode(
        minimalChrome = FlashTheme.minimalChrome,
        ultraLowUi = FlashTheme.ultraLowUi,
        reduceMotion = FlashTheme.motion.reduceMotion,
        userEnabled = FlashTheme.chromeGlass,
        systemTransparency = FlashTheme.systemTransparency,
        blurCapability = FlashTheme.blurCapability,
        highTier = FlashTheme.highTier,
    )
    if (mode == FlashChromeGlassMode.None) return background(fallback)
    val surfaceModifier = if (mode == FlashChromeGlassMode.Blur && backdrop != null) {
        flashBackdropBlur(
            backdrop = backdrop,
            radius = FlashChromeBlur.RADIUS_DP.dp,
            downsample = FlashChromeBlur.DOWNSAMPLE,
            blurTint = fallback.copy(alpha = tokens.blurSurfaceAlpha),
            fallbackTint = fallback.copy(alpha = tokens.surfaceAlpha),
        )
    } else {
        background(fallback.copy(alpha = tokens.surfaceAlpha))
    }
    return surfaceModifier
        .drawWithCache {
            val rim = colors.backgroundSurfaceStrong.copy(alpha = tokens.rimAlpha)
            val hairline = colors.borderSubtle.copy(alpha = tokens.hairlineAlpha)
            val lineWidth = 1.dp.toPx()
            onDrawBehind {
                drawLine(rim, Offset(0f, 0f), Offset(size.width, 0f), lineWidth)
                drawLine(hairline, Offset(0f, size.height), Offset(size.width, size.height), lineWidth)
            }
        }
}
