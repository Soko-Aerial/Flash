package com.transfer.flash.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T9: the chrome-glass capability policy, its cache key and the material's contrast. */
class FlashChromeGlassPolicyTest {

    @Test
    fun `reduced motion, minimal chrome, the ultra-low tier and a disabled preference all opt out`() {
        assertEquals(
            FlashChromeGlassMode.None,
            FlashChromeGlassPolicy.mode(33, minimalChrome = false, ultraLowUi = false, reduceMotion = true, userEnabled = true),
        )
        assertEquals(
            FlashChromeGlassMode.None,
            FlashChromeGlassPolicy.mode(33, minimalChrome = true, ultraLowUi = false, reduceMotion = false, userEnabled = true),
        )
        assertEquals(
            FlashChromeGlassMode.None,
            FlashChromeGlassPolicy.mode(33, minimalChrome = false, ultraLowUi = true, reduceMotion = false, userEnabled = true),
        )
        assertEquals(
            FlashChromeGlassMode.None,
            FlashChromeGlassPolicy.mode(33, minimalChrome = false, ultraLowUi = false, reduceMotion = false, userEnabled = false),
        )
    }

    @Test
    fun `the mode follows the API level`() {
        fun mode(api: Int) = FlashChromeGlassPolicy.mode(
            apiLevel = api,
            minimalChrome = false,
            ultraLowUi = false,
            reduceMotion = false,
            userEnabled = true,
        )

        assertEquals(FlashChromeGlassMode.Tint, mode(24))
        assertEquals(FlashChromeGlassMode.Tint, mode(30))
        assertEquals(FlashChromeGlassMode.Blur, mode(31))
        assertEquals(FlashChromeGlassMode.Blur, mode(32))
        assertEquals(FlashChromeGlassMode.Blur, mode(33))
        // Desktop (API 0) keeps the crisp tint.
        assertEquals(FlashChromeGlassMode.Tint, mode(0))
    }

    @Test
    fun `AGSL capability starts at API 33`() {
        assertFalse(FlashChromeGlassPolicy.supportsAgsl(32))
        assertTrue(FlashChromeGlassPolicy.supportsAgsl(33))
        assertTrue(FlashChromeGlassPolicy.supportsAgsl(34))
    }

    @Test
    fun `the cache key changes only with bounds, theme or tint`() {
        val key = FlashChromeGlassPolicy.cacheKey(1080, 180, isDark = false, tintArgb = 0xFF102030)
        assertEquals(key, FlashChromeGlassPolicy.cacheKey(1080, 180, isDark = false, tintArgb = 0xFF102030))
        assertTrue(key != FlashChromeGlassPolicy.cacheKey(1081, 180, isDark = false, tintArgb = 0xFF102030))
        assertTrue(key != FlashChromeGlassPolicy.cacheKey(1080, 181, isDark = false, tintArgb = 0xFF102030))
        assertTrue(key != FlashChromeGlassPolicy.cacheKey(1080, 180, isDark = true, tintArgb = 0xFF102030))
        assertTrue(key != FlashChromeGlassPolicy.cacheKey(1080, 180, isDark = false, tintArgb = 0xFF102031))
    }

    @Test
    fun `the chrome keeps the theme's primary text above AA on both themes`() {
        for (colors in listOf(FlashColors.light(), FlashColors.dark())) {
            val tokens = FlashChromeMaterial.Header
            val ratio = FlashChromeGlassPolicy.foregroundRatio(
                tokens = tokens,
                surface = colors.backgroundSurface,
                ground = colors.backgroundApp,
                foreground = colors.textPrimary,
            )
            assertTrue(ratio >= 4.5f, "header text contrast was $ratio")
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
            assertTrue(tokens.blurRadiusDp in 8f..24f)
        }
        // The composer is the most opaque because text is typed into it.
        assertTrue(FlashChromeMaterial.Composer.surfaceAlpha >= FlashChromeMaterial.Header.surfaceAlpha)
    }
}
