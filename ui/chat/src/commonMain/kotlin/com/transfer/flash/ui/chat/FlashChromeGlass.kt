package com.transfer.flash.ui.chat

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.theme.FlashChromeGlassMode
import com.transfer.flash.ui.theme.FlashChromeGlassPolicy
import com.transfer.flash.ui.theme.FlashChromeMaterial
import com.transfer.flash.ui.theme.FlashChromeRole
import com.transfer.flash.ui.theme.FlashTheme

/** The platform's API level (0 on desktop), used only by the chrome-glass capability policy. */
internal expect fun flashPlatformApiLevel(): Int

/**
 * T9: the translucent chrome material for the chat header and composer.
 *
 * The material is a role-specific tint of the theme surface plus a 1 px top rim and a bottom
 * hairline. It is applied to exactly those two surfaces: never to message bubbles, and never to a
 * password, security or enrolment sheet (the policy test pins the call sites).
 *
 * The mode comes from [FlashChromeGlassPolicy]: reduced motion, minimal chrome, the ultra-low tier
 * or a disabled preference keep the current opaque [fallback]. Below API 31 the tint is the crisp
 * static surface; the blur/AGSL backdrop path is not shipped yet (see ADR-380).
 */
@Composable
internal fun Modifier.flashChromeGlass(
    role: FlashChromeRole,
    fallback: Color,
): Modifier {
    val colors = FlashTheme.colors
    val tokens = FlashChromeMaterial.tokens(role)
    val mode = FlashChromeGlassPolicy.mode(
        apiLevel = flashPlatformApiLevel(),
        minimalChrome = FlashTheme.minimalChrome,
        ultraLowUi = FlashTheme.ultraLowUi,
        reduceMotion = FlashTheme.motion.reduceMotion,
        userEnabled = true,
    )
    if (mode == FlashChromeGlassMode.None) return background(fallback)
    return background(fallback.copy(alpha = tokens.surfaceAlpha))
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
