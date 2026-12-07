package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.transfer.flash.core.common.model.FlashChatWallpaper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Task 7d: the wallpaper presets gained gradient stops and a named pattern.
 *
 * These cases hold the contract the drawing code and the sheet rely on: a preset is either flat (one
 * stop) or a four-stop wash, the single-colour accessor is always the first stop (a Scaffold and the
 * overscroll glow read it), the dark set is the dark set, and the pattern lookup covers every enum
 * entry without throwing — including `Custom`, which has no preset row of its own.
 */
class FlashChatWallpaperPresetTest {

    private val gradientWallpapers = setOf(FlashChatWallpaper.Aurora, FlashChatWallpaper.Ember)

    @Test
    fun `every preset declares one or four stops for both themes`() {
        for (preset in FlashChatWallpaperPresets) {
            assertTrue(
                preset.lightStops.size == 1 || preset.lightStops.size == 4,
                "${preset.label} light stops must be flat (1) or a wash (4), was ${preset.lightStops.size}",
            )
            assertTrue(
                preset.darkStops.size == 1 || preset.darkStops.size == 4,
                "${preset.label} dark stops must be flat (1) or a wash (4), was ${preset.darkStops.size}",
            )
            assertEquals(
                preset.lightStops.first(),
                preset.lightGround,
                "${preset.label}: lightGround must be the first light stop so the two never drift",
            )
            assertEquals(
                preset.darkStops.first(),
                preset.darkGround,
                "${preset.label}: darkGround must be the first dark stop so the two never drift",
            )
        }
    }

    @Test
    fun `the gradient presets declare exactly four stops`() {
        for (wallpaper in gradientWallpapers) {
            val preset = presetFor(wallpaper)
            assertEquals(wallpaper, preset.wallpaper)
            assertEquals(4, preset.lightStops.size, "${preset.label} must be a four-stop light wash")
            assertEquals(4, preset.darkStops.size, "${preset.label} must be a four-stop dark wash")
            // Four genuinely different stops, or it is a flat ground wearing a list.
            assertEquals(4, preset.lightStops.toSet().size, "${preset.label} light stops must differ")
            assertEquals(4, preset.darkStops.toSet().size, "${preset.label} dark stops must differ")
        }
    }

    @Test
    fun `the plain presets stay flat`() {
        for (preset in FlashChatWallpaperPresets) {
            if (preset.wallpaper in gradientWallpapers) continue
            assertEquals(1, preset.lightStops.size, "${preset.label} should have stayed flat in light")
            assertEquals(1, preset.darkStops.size, "${preset.label} should have stayed flat in dark")
        }
    }

    @Test
    fun `the ground is always the first stop`() {
        for (wallpaper in FlashChatWallpaper.entries) {
            for (dark in listOf(false, true)) {
                assertEquals(
                    chatWallpaperStops(wallpaper, dark).first(),
                    chatWallpaperGround(wallpaper, dark),
                    "$wallpaper dark=$dark: the single-colour accessor must be stops.first()",
                )
            }
        }
    }

    @Test
    fun `the dark request returns the dark set`() {
        for (wallpaper in FlashChatWallpaper.entries) {
            if (wallpaper == FlashChatWallpaper.Custom) continue
            val preset = presetFor(wallpaper)
            assertEquals(preset.lightStops, chatWallpaperStops(wallpaper, dark = false))
            assertEquals(preset.darkStops, chatWallpaperStops(wallpaper, dark = true))
            assertNotEquals(preset.lightStops.first(), preset.darkStops.first())
        }
    }

    @Test
    fun `a custom colour keeps its 0_82 dark lerp and never becomes a gradient`() {
        val custom = "#DEE9F2"
        val base = parseFlashWallpaperColour(custom)!!
        val darkGround = lerp(base, Color(0xFF101218), 0.82f)

        assertEquals(listOf(base), chatWallpaperStops(FlashChatWallpaper.Custom, dark = false, custom = custom))
        assertEquals(
            listOf(darkGround),
            chatWallpaperStops(FlashChatWallpaper.Custom, dark = true, custom = custom),
        )
        assertEquals(darkGround, chatWallpaperGround(FlashChatWallpaper.Custom, dark = true, custom = custom))
        // A stored value that cannot be parsed falls back to the documented default colour.
        assertEquals(
            chatWallpaperGround(FlashChatWallpaper.Custom, dark = false),
            chatWallpaperGround(FlashChatWallpaper.Custom, dark = false, custom = "not a colour"),
        )
    }

    @Test
    fun `the pattern resolves for every wallpaper entry`() {
        val expected = mapOf(
            FlashChatWallpaper.Graphite to FlashChatWallpaperPattern.None,
            FlashChatWallpaper.Signal to FlashChatWallpaperPattern.Dots,
            FlashChatWallpaper.Blueprint to FlashChatWallpaperPattern.Hatch,
            FlashChatWallpaper.Draft to FlashChatWallpaperPattern.Grid,
            FlashChatWallpaper.Pulse to FlashChatWallpaperPattern.Rings,
            FlashChatWallpaper.Aurora to FlashChatWallpaperPattern.None,
            FlashChatWallpaper.Ember to FlashChatWallpaperPattern.Hatch,
            // Custom has no preset row; the lookup must answer None rather than borrow Graphite's.
            FlashChatWallpaper.Custom to FlashChatWallpaperPattern.None,
        )
        assertEquals(FlashChatWallpaper.entries.toSet(), expected.keys)
        for (wallpaper in FlashChatWallpaper.entries) {
            assertEquals(expected[wallpaper], wallpaperPatternFor(wallpaper), "pattern for $wallpaper")
        }
    }

    @Test
    fun `the new storage keys round trip and an unknown key reads as Graphite`() {
        assertEquals(FlashChatWallpaper.Aurora, FlashChatWallpaper.fromStorageKey("aurora"))
        assertEquals(FlashChatWallpaper.Ember, FlashChatWallpaper.fromStorageKey("ember"))
        for (wallpaper in FlashChatWallpaper.entries) {
            assertEquals(wallpaper, FlashChatWallpaper.fromStorageKey(wallpaper.storageKey))
        }
        // An older build reading a key it does not know must degrade to the flat default.
        assertEquals(FlashChatWallpaper.Graphite, FlashChatWallpaper.fromStorageKey("not-a-preset"))
        assertEquals(FlashChatWallpaper.Graphite, FlashChatWallpaper.fromStorageKey(null))
        assertEquals(FlashChatWallpaper.Graphite, FlashChatWallpaper.fromStorageKey(""))
    }
}
