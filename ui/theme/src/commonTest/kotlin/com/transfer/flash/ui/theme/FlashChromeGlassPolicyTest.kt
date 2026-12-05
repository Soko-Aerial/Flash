package com.transfer.flash.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T9 (amended 2026-12-01): the chrome-glass policy and the material's contrast over any content. */
class FlashChromeGlassPolicyTest {

    @Test
    fun `reduced motion, minimal chrome, the ultra-low tier and a disabled preference all opt out`() {
        assertEquals(
            FlashChromeGlassMode.None,
            FlashChromeGlassPolicy.mode(minimalChrome = false, ultraLowUi = false, reduceMotion = true, userEnabled = true),
        )
        assertEquals(
            FlashChromeGlassMode.None,
            FlashChromeGlassPolicy.mode(minimalChrome = true, ultraLowUi = false, reduceMotion = false, userEnabled = true),
        )
        assertEquals(
            FlashChromeGlassMode.None,
            FlashChromeGlassPolicy.mode(minimalChrome = false, ultraLowUi = true, reduceMotion = false, userEnabled = true),
        )
        assertEquals(
            FlashChromeGlassMode.None,
            FlashChromeGlassPolicy.mode(minimalChrome = false, ultraLowUi = false, reduceMotion = false, userEnabled = false),
        )
    }

    @Test
    fun `the high tier with the preference on gets the tint on every platform`() {
        assertEquals(
            FlashChromeGlassMode.Tint,
            FlashChromeGlassPolicy.mode(minimalChrome = false, ultraLowUi = false, reduceMotion = false, userEnabled = true),
        )
        assertEquals(listOf(FlashChromeGlassMode.None, FlashChromeGlassMode.Tint), FlashChromeGlassMode.entries)
    }

    @Test
    fun `availability ignores the preference and follows the tier`() {
        assertTrue(FlashChromeGlassPolicy.available(minimalChrome = false, ultraLowUi = false, reduceMotion = false))
        assertFalse(FlashChromeGlassPolicy.available(minimalChrome = true, ultraLowUi = false, reduceMotion = false))
        assertFalse(FlashChromeGlassPolicy.available(minimalChrome = false, ultraLowUi = true, reduceMotion = false))
        assertFalse(FlashChromeGlassPolicy.available(minimalChrome = false, ultraLowUi = false, reduceMotion = true))
    }

    @Test
    fun `windows transparency effects off makes the bars solid, not tinted (blur plan Q5)`() {
        for (userEnabled in listOf(true, false)) {
            assertEquals(
                FlashChromeGlassMode.None,
                FlashChromeGlassPolicy.mode(
                    minimalChrome = false,
                    ultraLowUi = false,
                    reduceMotion = false,
                    userEnabled = userEnabled,
                    systemTransparency = false,
                ),
            )
        }
        assertFalse(
            FlashChromeGlassPolicy.available(
                minimalChrome = false,
                ultraLowUi = false,
                reduceMotion = false,
                systemTransparency = false,
            ),
        )
        assertEquals(
            FlashChromeGlassMode.Tint,
            FlashChromeGlassPolicy.mode(
                minimalChrome = false,
                ultraLowUi = false,
                reduceMotion = false,
                userEnabled = true,
                systemTransparency = true,
            ),
        )
    }

    @Test
    fun `the chrome keeps primary and secondary text above AA over any content behind it`() {
        val grounds = listOf(Color.Black, Color.White, Color(0xFFFF0000), Color(0xFF0D9488))
        for (colors in listOf(FlashColors.light(), FlashColors.dark())) {
            for (role in FlashChromeRole.entries) {
                val tokens = FlashChromeMaterial.tokens(role)
                val surface = if (role == FlashChromeRole.Composer) colors.composerSurface else colors.backgroundSurface
                for (ground in grounds + listOf(colors.chatBgOutgoing, colors.chatBgIncoming, colors.backgroundApp)) {
                    for (foreground in listOf(colors.textPrimary, colors.textSecondary)) {
                        val ratio = FlashChromeGlassPolicy.foregroundRatio(tokens, surface, ground, foreground)
                        assertTrue(ratio >= 4.5f, "$role text $foreground over $ground was $ratio")
                    }
                }
            }
        }
    }

    @Test
    fun `each role has its own restrained tokens`() {
        assertEquals(3, FlashChromeRole.entries.size)
        for (role in FlashChromeRole.entries) {
            val tokens = FlashChromeMaterial.tokens(role)
            assertTrue(tokens.surfaceAlpha in 0.8f..0.98f, "$role surfaceAlpha=${tokens.surfaceAlpha}")
            assertTrue(tokens.rimAlpha in 0f..0.2f)
            assertTrue(tokens.hairlineAlpha in 0f..0.8f)
        }
        // The composer is the most opaque because text is typed into it.
        assertTrue(FlashChromeMaterial.Composer.surfaceAlpha >= FlashChromeMaterial.Header.surfaceAlpha)
    }
}
