package com.transfer.flash.ui.theme

import com.transfer.flash.ui.avatar.flashAvatarPaletteIndex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashSenderColorTest {

    private val light = FlashColors.light()
    private val dark = FlashColors.dark()

    @Test
    fun `palette index matches avatar seed mapping across 1000 seeds including Int MIN_VALUE`() {
        val seeds = (0 until 999).map { "sender-$it" } + "polygenelubricants" // hashCode() == Int.MIN_VALUE
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        for (seed in seeds) {
            val expected = (abs(seed.hashCode().toLong()) % light.avatarPaletteBackgrounds.size).toInt()
            val actual = flashAvatarPaletteIndex(seed, light.avatarPaletteBackgrounds.size)
            assertEquals(expected, actual, "Mismatch for seed=$seed")
            assertTrue(actual in light.avatarPaletteBackgrounds.indices)
            assertEquals(light.senderColor(seed, isDark = false), light.senderColor(seed, isDark = false))
            assertEquals(dark.senderColor(seed, isDark = true), dark.senderColor(seed, isDark = true))
        }
        assertEquals(0, flashAvatarPaletteIndex("any", 0))
    }

    @Test
    fun `all palette slots produce distinct sender colors and meet WCAG contrast in light and dark themes`() {
        val representativeSeeds = (0 until 50)
            .map { "peer-$it" }
            .groupBy { flashAvatarPaletteIndex(it, 5) }
            .also { assertEquals(5, it.size, "Expected all 5 palette slots represented") }
            .values
            .map { it.first() }

        for ((isDark, themeColors) in listOf(false to light, true to dark)) {
            val textColors = representativeSeeds.map { themeColors.senderColor(it, isDark = isDark, forBar = false) }
            val barColors = representativeSeeds.map { themeColors.senderColor(it, isDark = isDark, forBar = true) }
            assertEquals(5, textColors.toSet().size, "Expected 5 distinct sender text colors (isDark=$isDark)")
            assertEquals(5, barColors.toSet().size, "Expected 5 distinct sender bar colors (isDark=$isDark)")

            for (seed in representativeSeeds) {
                val textColor = themeColors.senderColor(seed, isDark = isDark, forBar = false)
                assertTrue(
                    FlashContrast.ratio(textColor, themeColors.chatBgIncoming) >= FlashContrast.TEXT_AA,
                    "Text contrast failed on chatBgIncoming (isDark=$isDark, seed=$seed)",
                )
                assertTrue(
                    FlashContrast.ratio(textColor, themeColors.backgroundSurfaceSubtle) >= FlashContrast.TEXT_AA,
                    "Text contrast failed on backgroundSurfaceSubtle (isDark=$isDark, seed=$seed)",
                )
                assertTrue(
                    FlashContrast.ratio(textColor, themeColors.backgroundChat) >= FlashContrast.TEXT_AA,
                    "Text contrast failed on backgroundChat (isDark=$isDark, seed=$seed)",
                )

                val barColor = themeColors.senderColor(seed, isDark = isDark, forBar = true)
                assertTrue(
                    FlashContrast.ratio(barColor, themeColors.chatBgIncoming) >= FlashContrast.NON_TEXT,
                    "Bar contrast failed on chatBgIncoming (isDark=$isDark, seed=$seed)",
                )
                assertTrue(
                    FlashContrast.ratio(barColor, themeColors.backgroundSurfaceSubtle) >= FlashContrast.NON_TEXT,
                    "Bar contrast failed on backgroundSurfaceSubtle (isDark=$isDark, seed=$seed)",
                )
            }
        }
    }

    @Test
    fun `senderColor adjusts luminosity if theme surfaces lower initial contrast`() {
        val customLight = light.copy(chatBgIncoming = FlashPalette.graphite150)
        val customDark = dark.copy(chatBgIncoming = FlashPalette.surface3)
        for (i in 0 until 20) {
            val lightColor = customLight.senderColor("custom-$i", isDark = false, forBar = false)
            assertTrue(
                FlashContrast.ratio(lightColor, customLight.chatBgIncoming) >= FlashContrast.TEXT_AA,
                "Expected AA contrast after adjustment for custom light-$i",
            )
            val darkColor = customDark.senderColor("custom-$i", isDark = true, forBar = false)
            assertTrue(
                FlashContrast.ratio(darkColor, customDark.chatBgIncoming) >= FlashContrast.TEXT_AA,
                "Expected AA contrast after adjustment for custom dark-$i",
            )
        }
    }
}
