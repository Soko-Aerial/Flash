package com.transfer.flash.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Task 7a: applying a preset may only change accents, and the WCAG clamp is recomputed. */
class FlashThemePresetMathTest {

    private val aaAccent = Color(0xFF006A60)
    private val darkAccent = Color(0xFFD0BCFF)

    private fun preset(light: Color, dark: Color = light, secondary: Color = light) = FlashThemePreset(
        name = "Test",
        light = FlashThemeAccent(light, secondary),
        dark = FlashThemeAccent(dark, secondary),
    )

    @Test
    fun `an already compliant accent is applied exactly`() {
        val applied = FlashThemePresetMath.apply(preset(light = aaAccent, dark = darkAccent), dark = false)
        assertEquals(aaAccent, applied.accentFill)
        assertEquals(aaAccent, applied.textLink)

        val darkApplied = FlashThemePresetMath.apply(preset(light = aaAccent, dark = darkAccent), dark = true)
        assertEquals(darkAccent, darkApplied.accentFill)
        assertEquals(darkAccent, darkApplied.textLink)
    }

    @Test
    fun `an extreme accent keeps fill text and link at 4_5 to 1 in light and dark`() {
        val lightApplied = FlashThemePresetMath.apply(preset(light = Color.White), dark = false)
        assertTrue(
            flashContrastRatio(lightApplied.onAccentFill, lightApplied.accentFill) >= 4.5f,
            "light fill text",
        )
        listOf(
            lightApplied.backgroundApp,
            lightApplied.backgroundChat,
            lightApplied.backgroundSurface,
            lightApplied.backgroundSurfaceSubtle,
        ).forEach { background ->
            assertTrue(
                flashContrastRatio(lightApplied.textLink, background) >= 4.5f,
                "light link on $background",
            )
        }

        val darkApplied = FlashThemePresetMath.apply(preset(light = Color.Black), dark = true)
        assertTrue(
            flashContrastRatio(darkApplied.onAccentFill, darkApplied.accentFill) >= 4.5f,
            "dark fill text",
        )
        assertTrue(
            flashContrastRatio(darkApplied.accentFill, darkApplied.backgroundSurfaceStrong) >= 4.5f,
            "dark fill on surface",
        )
        listOf(
            darkApplied.backgroundApp,
            darkApplied.backgroundChat,
            darkApplied.backgroundSurface,
            darkApplied.backgroundSurfaceSubtle,
            darkApplied.backgroundSurfaceStrong,
        ).forEach { background ->
            assertTrue(
                flashContrastRatio(darkApplied.textLink, background) >= 4.5f,
                "dark link on $background",
            )
        }
    }

    @Test
    fun `every non accent slot is unchanged from the base palette`() {
        val base = FlashColors.light()
        val applied = FlashThemePresetMath.apply(
            preset(light = aaAccent, dark = darkAccent, secondary = base.accentSecondary),
            dark = false,
        )
        assertEquals(
            base,
            applied.copy(
                accentPrimary = base.accentPrimary,
                accentSecondary = base.accentSecondary,
                accentFill = base.accentFill,
                onAccentFill = base.onAccentFill,
                textOnAccent = base.textOnAccent,
                textLink = base.textLink,
            ),
        )
    }

    @Test
    fun `clampReport is not clamped for an AA accent and clamped for white in light`() {
        val aa = FlashThemePresetMath.clampReport(preset(light = aaAccent), dark = false)
        assertFalse(aa.clamped)
        assertEquals(aa.requestedFill, aa.appliedFill)
        assertEquals(aa.requestedLink, aa.appliedLink)
        assertTrue(aa.fillRatio >= 4.5f)
        assertTrue(aa.linkRatio >= 4.5f)

        val white = FlashThemePresetMath.clampReport(preset(light = Color.White), dark = false)
        assertTrue(white.clamped)
        assertTrue(white.appliedFill != white.requestedFill)
        assertTrue(white.fillRatio >= 4.5f)
    }

    @Test
    fun `an extreme accent never leaves the raw accent invisible and is reported`() {
        val whiteLight = FlashThemePresetMath.clampReport(preset(light = Color.White), dark = false)
        assertTrue(whiteLight.clamped)
        assertTrue(
            whiteLight.accentRatio >= 3f,
            "white on a light surface must be darkened for icons, ratio=${whiteLight.accentRatio}",
        )
        assertTrue(whiteLight.appliedAccent != whiteLight.requestedAccent)
        assertTrue(whiteLight.secondaryRatio >= 3f)

        val blackDark = FlashThemePresetMath.clampReport(preset(light = Color.Black), dark = true)
        assertTrue(blackDark.clamped)
        assertTrue(
            blackDark.accentRatio >= 3f,
            "black on a dark surface must be lightened for icons, ratio=${blackDark.accentRatio}",
        )
        assertTrue(blackDark.appliedAccent != blackDark.requestedAccent)
    }

    @Test
    fun `a compliant raw accent is left exactly as requested`() {
        val report = FlashThemePresetMath.clampReport(preset(light = aaAccent), dark = false)

        assertEquals(report.requestedAccent, report.appliedAccent)
        assertEquals(report.requestedSecondary, report.appliedSecondary)
        assertFalse(report.clamped)
    }

    @Test
    fun `every built in preset keeps its raw accents visible on both themes`() {
        for (preset in FlashThemePresetMath.builtInPresets) {
            for (dark in listOf(false, true)) {
                val report = FlashThemePresetMath.clampReport(preset, dark)
                assertTrue(
                    report.accentRatio >= 3f,
                    "${preset.name} dark=$dark primary ratio=${report.accentRatio}",
                )
                assertTrue(
                    report.secondaryRatio >= 3f,
                    "${preset.name} dark=$dark secondary ratio=${report.secondaryRatio}",
                )
            }
        }
    }

    @Test
    fun `reserved preset names are matched case insensitively and trimmed`() {
        assertTrue(FlashThemePresetNames.isReserved("Default"))
        assertTrue(FlashThemePresetNames.isReserved("default"))
        assertTrue(FlashThemePresetNames.isReserved("  PULSE "))
        for (preset in FlashThemePresetMath.builtInPresets) {
            assertTrue(FlashThemePresetNames.isReserved(preset.name.lowercase()))
        }
        assertFalse(FlashThemePresetNames.isReserved("Sunset"))
        assertFalse(FlashThemePresetNames.isReserved(""))
        assertFalse(FlashThemePresetNames.isReserved("   "))
    }

    @Test
    fun `colourToHex and parseHex round trip every channel boundary`() {
        val boundaries = listOf(0, 1, 0x7F, 0x80, 0xFE, 0xFF)
        for (red in boundaries) {
            for (green in boundaries) {
                for (blue in boundaries) {
                    val original = Color(0xFF000000.toInt() or (red shl 16) or (green shl 8) or blue)
                    val hex = FlashThemePresetMath.colourToHex(original)
                    assertEquals(7, hex.length)
                    assertTrue(hex.startsWith("#"))
                    assertEquals(original, FlashThemePresetMath.parseHex(hex), hex)
                }
            }
        }
        assertEquals("#000000", FlashThemePresetMath.colourToHex(Color.Black))
        assertEquals("#FFFFFF", FlashThemePresetMath.colourToHex(Color.White))
        assertNull(FlashThemePresetMath.parseHex("#FFF"))
        assertNull(FlashThemePresetMath.parseHex("#80FF0000"))
        assertNull(FlashThemePresetMath.parseHex("red"))
        assertNull(FlashThemePresetMath.parseHex(""))
    }

    @Test
    fun `presetFromCurrent applies back to the same rendered fill and link`() {
        val current = FlashColors.light().withAccent(aaAccent)
        val fromCurrent = FlashThemePresetMath.presetFromCurrent("Current", current)
        val applied = FlashThemePresetMath.apply(fromCurrent, dark = false)
        assertEquals(current.accentFill, applied.accentFill)
        assertEquals(current.textLink, applied.textLink)
    }

    @Test
    fun `every built in preset stays AA in both themes`() {
        assertTrue(FlashThemePresetMath.builtInPresets.isNotEmpty())
        assertEquals(
            listOf("Pulse", "Amber", "Teal"),
            FlashThemePresetMath.builtInPresets.map { it.name },
        )
        for (preset in FlashThemePresetMath.builtInPresets) {
            for (dark in listOf(false, true)) {
                val applied = FlashThemePresetMath.apply(preset, dark)
                assertTrue(
                    flashContrastRatio(applied.onAccentFill, applied.accentFill) >= 4.5f,
                    "${preset.name} dark=$dark fill text",
                )
                val surfaces = if (dark) {
                    listOf(
                        applied.backgroundApp,
                        applied.backgroundChat,
                        applied.backgroundSurface,
                        applied.backgroundSurfaceSubtle,
                        applied.backgroundSurfaceStrong,
                    )
                } else {
                    listOf(
                        applied.backgroundApp,
                        applied.backgroundChat,
                        applied.backgroundSurface,
                        applied.backgroundSurfaceSubtle,
                    )
                }
                surfaces.forEach { background ->
                    assertTrue(
                        flashContrastRatio(applied.textLink, background) >= 4.5f,
                        "${preset.name} dark=$dark link on $background",
                    )
                }
                if (dark) {
                    assertTrue(
                        flashContrastRatio(applied.accentFill, applied.backgroundSurfaceStrong) >= 4.5f,
                        "${preset.name} dark fill separation",
                    )
                }
            }
        }
    }
}
