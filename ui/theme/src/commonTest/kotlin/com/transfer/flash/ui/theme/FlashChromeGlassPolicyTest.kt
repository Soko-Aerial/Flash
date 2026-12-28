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
        // CHANGED 2026-12-13 (ADR-403): `Blur` is back in the enum; it is only returned once the renderer ships.
        assertEquals(
            listOf(FlashChromeGlassMode.None, FlashChromeGlassMode.Tint, FlashChromeGlassMode.Blur),
            FlashChromeGlassMode.entries,
        )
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

    // TH-04 (review 2026-12-17): a call site that does not name the tier never gets blur.
    @Test
    fun `leaving out highTier never blurs`() {
        val mode = FlashChromeGlassPolicy.mode(
            minimalChrome = false,
            ultraLowUi = false,
            reduceMotion = false,
            userEnabled = true,
            systemTransparency = true,
            blurCapability = FlashBlurCapability(true),
        )
        assertEquals(FlashChromeGlassMode.Tint, mode)
    }

    @Test
    fun `the full truth table never returns Blur while the renderer is not shipped and obeys every gate once it is`() {
        val flags = listOf(false, true)
        for (minimal in flags) for (ultra in flags) for (reduce in flags) for (user in flags) {
            for (transparency in flags) for (canBlur in flags) for (highTier in flags) {
                val mode = FlashChromeGlassPolicy.mode(
                    minimalChrome = minimal,
                    ultraLowUi = ultra,
                    reduceMotion = reduce,
                    userEnabled = user,
                    systemTransparency = transparency,
                    blurCapability = FlashBlurCapability(canBlur),
                    highTier = highTier,
                )
                val gatesOpen = !minimal && !ultra && !reduce && transparency
                val expected = when {
                    !user || !gatesOpen -> FlashChromeGlassMode.None
                    FlashChromeGlassPolicy.BLUR_RENDERER_SHIPPED && highTier && canBlur -> FlashChromeGlassMode.Blur
                    else -> FlashChromeGlassMode.Tint
                }
                assertEquals(
                    expected,
                    mode,
                    "min=$minimal ultra=$ultra reduce=$reduce user=$user transp=$transparency canBlur=$canBlur highTier=$highTier",
                )
                if (!FlashChromeGlassPolicy.BLUR_RENDERER_SHIPPED) assertTrue(mode != FlashChromeGlassMode.Blur)
            }
        }
    }

    @Test
    fun `the renderer-shipped flag is pinned per phase`() {
        // CHANGED 2026-12-13 (ADR-403 Phase 3): renderer is now wired to header and composer.
        assertTrue(FlashChromeGlassPolicy.BLUR_RENDERER_SHIPPED)
        assertEquals(
            FlashChromeGlassMode.Blur,
            FlashChromeGlassPolicy.mode(
                minimalChrome = false,
                ultraLowUi = false,
                reduceMotion = false,
                userEnabled = true,
                systemTransparency = true,
                blurCapability = FlashBlurCapability.Supported,
                highTier = true, // TH-04: blur is asked for, never a default
            ),
        )
    }

    @Test
    fun `android blur capability starts at API 31 and the default is unsupported`() {
        assertFalse(FlashBlurCapability.forAndroid(24).canBlur)
        assertFalse(FlashBlurCapability.forAndroid(30).canBlur)
        assertTrue(FlashBlurCapability.forAndroid(31).canBlur)
        assertTrue(FlashBlurCapability.forAndroid(35).canBlur)
        assertFalse(FlashBlurCapability.Unsupported.canBlur)
    }

    @Test
    fun `blur tint keeps text at 4_5 and icons at 3 over pure black and white and every wallpaper preset stop`() {
        // D6 / A1.2: worst-case grounds include black, white, saturated hues, every wallpaper
        // preset's lightest & darkest stop (light + dark: Graphite, Signal, Blueprint, Draft,
        // Pulse, Aurora, Ember), and all six Custom colours.
        val wallpaperGrounds = listOf(
            Color(0xFFEBEDF2), Color(0xFF101218), // Graphite
            Color(0xFFEDF0F4), Color(0xFF0D1014), // Signal
            Color(0xFFE6EEEF), Color(0xFF0A211F), // Blueprint
            Color(0xFFF2EEE6), Color(0xFF171310), // Draft
            Color(0xFFE6F7F4), Color(0xFF07211F), // Pulse
            Color(0xFFDFF1EC), Color(0xFFEEE8F6), // Aurora light stops (min/max)
            Color(0xFF0B1B24), Color(0xFF17162D), // Aurora dark stops (min/max)
            Color(0xFFF7EEE0), Color(0xFFEFDCD3), // Ember light stops (min/max)
            Color(0xFF1C1410), Color(0xFF281912), // Ember dark stops (min/max)
            Color(0xFFE7E9EC), Color(0xFFE4EDE3), Color(0xFFF2E8D8), // Custom Stone, Sage, Sand
            Color(0xFFF0E1DC), Color(0xFFDFF1EC), Color(0xFFDEE9F2), // Custom Clay, Mint, Sky
        )
        val grounds = listOf(Color.Black, Color.White, Color(0xFFFF0000), Color(0xFF0D9488)) + wallpaperGrounds
        for (colors in listOf(FlashColors.light(), FlashColors.dark())) {
            for (role in FlashChromeRole.entries) {
                val tokens = FlashChromeMaterial.tokens(role)
                assertTrue(tokens.blurSurfaceAlpha in 0.8f..0.98f, "$role blurSurfaceAlpha=${tokens.blurSurfaceAlpha}")
                assertTrue(tokens.blurSurfaceAlpha <= tokens.surfaceAlpha, "$role blur tint must not be more opaque")
                val surface = if (role == FlashChromeRole.Composer) colors.composerSurface else colors.backgroundSurface
                for (ground in grounds + listOf(colors.chatBgOutgoing, colors.chatBgIncoming, colors.backgroundApp, colors.backgroundChat)) {
                    for (text in listOf(colors.textPrimary, colors.textSecondary)) {
                        val ratio = FlashChromeGlassPolicy.foregroundRatio(tokens, surface, ground, text, blur = true)
                        assertTrue(ratio >= 4.5f, "$role blur text $text over $ground was $ratio")
                    }
                    val icon = FlashChromeGlassPolicy.foregroundRatio(tokens, surface, ground, colors.textTertiary, blur = true)
                    assertTrue(icon >= 3f, "$role blur icon over $ground was $icon")
                }
            }
        }
    }

    @Test
    fun `the blur radius and downsample are the measured design point`() {
        assertEquals(16, FlashChromeBlur.RADIUS_DP)
        assertEquals(4, FlashChromeBlur.DOWNSAMPLE)
    }
}
