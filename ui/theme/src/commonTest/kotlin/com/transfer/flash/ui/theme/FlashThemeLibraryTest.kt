package com.transfer.flash.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 2026-12-01: the imported-theme library, BOM import and built-in round trips (ERROR-1085). */
class FlashThemeLibraryTest {

    private fun preset(name: String, accent: Long = 0xFF7C3AED) = FlashThemePreset(
        name = name,
        light = FlashThemeAccent(Color(accent)),
        dark = FlashThemeAccent(Color(accent)),
    )

    @Test
    fun `a BOM-prefixed document imports like a plain one`() {
        val text = FlashThemePresetCodec.encode(preset("Violet"))
        val withBom = "﻿" + text
        assertEquals(FlashThemePresetCodec.decode(text), FlashThemePresetCodec.decode(withBom))
        assertNotNull(FlashThemePresetCodec.decode(withBom))
        val result = FlashThemeLibrary.import(withBom, emptyList())
        assertIs<FlashThemeLibrary.ImportResult.Saved>(result)
        assertEquals("Violet", result.preset.name)
    }

    @Test
    fun `an exported built-in re-imports by selecting the built-in`() {
        for (builtIn in FlashThemePresetMath.builtInPresets) {
            val exported = FlashThemePresetCodec.encode(builtIn)
            val result = FlashThemeLibrary.import(exported, emptyList())
            assertIs<FlashThemeLibrary.ImportResult.SelectBuiltIn>(result, builtIn.name)
            assertEquals(builtIn.name, result.preset.name)
        }
    }

    @Test
    fun `a reserved name with other colours is refused with a sentence`() {
        val fake = FlashThemePresetCodec.encode(preset("teal", 0xFFFF0000))
        val result = FlashThemeLibrary.import(fake, emptyList())
        assertIs<FlashThemeLibrary.ImportResult.NameTaken>(result)
        assertNotNull(FlashThemeLibrary.importMessage(result))
        assertIs<FlashThemeLibrary.ImportResult.NameTaken>(
            FlashThemeLibrary.import(FlashThemePresetCodec.encode(preset("Default")), emptyList()),
        )
    }

    @Test
    fun `several themes are kept, a same name replaces in place, and the cap is explicit`() {
        var library = emptyList<FlashThemePreset>()
        repeat(FlashThemeLibrary.MAX_IMPORTED) { index ->
            val result = FlashThemeLibrary.import(FlashThemePresetCodec.encode(preset("T$index")), library)
            assertIs<FlashThemeLibrary.ImportResult.Saved>(result)
            library = result.imported
        }
        assertEquals(FlashThemeLibrary.MAX_IMPORTED, library.size)
        val full = FlashThemeLibrary.import(FlashThemePresetCodec.encode(preset("One more")), library)
        assertEquals(FlashThemeLibrary.ImportResult.Full, full)
        assertNotNull(FlashThemeLibrary.importMessage(full))

        val replaced = FlashThemeLibrary.import(FlashThemePresetCodec.encode(preset("t3", 0xFF0000FF)), library)
        assertIs<FlashThemeLibrary.ImportResult.Saved>(replaced)
        assertTrue(replaced.replaced)
        assertEquals(library.size, replaced.imported.size)
        assertEquals(3, replaced.imported.indexOfFirst { it.name == "t3" })
    }

    @Test
    fun `the stored array round-trips and a legacy single document still reads`() {
        val themes = listOf(preset("Violet"), preset("Sunset", 0xFFE8950A))
        val stored = FlashThemeLibrary.encodeImported(themes)
        assertEquals(themes, FlashThemeLibrary.decodeImported(stored))
        assertEquals("", FlashThemeLibrary.encodeImported(emptyList()))
        assertEquals(emptyList(), FlashThemeLibrary.decodeImported(""))

        // The pre-2026-12-01 slot held exactly one document.
        val legacy = FlashThemePresetCodec.encodeSelection(preset("Violet"))
        assertEquals(listOf(preset("Violet")), FlashThemeLibrary.decodeImported(legacy))
    }

    @Test
    fun `decode is total and drops duplicates, reserved names and garbage`() {
        assertEquals(emptyList(), FlashThemeLibrary.decodeImported("not json"))
        assertEquals(emptyList(), FlashThemeLibrary.decodeImported("[1,2,3]"))
        val dup = "[" + FlashThemePresetCodec.encode(preset("A")) + "," +
            FlashThemePresetCodec.encode(preset("a", 0xFF00FF00)) + "," +
            FlashThemePresetCodec.encode(preset("Pulse")) + "]"
        assertEquals(listOf("A"), FlashThemeLibrary.decodeImported(dup).map { it.name })
    }

    @Test
    fun `resolve, delete and isImported`() {
        val library = listOf(preset("Violet"), preset("Sunset"))
        assertNull(FlashThemeLibrary.resolve(null, library))
        assertEquals("Teal", FlashThemeLibrary.resolve("Teal", library)?.name)
        assertEquals("Sunset", FlashThemeLibrary.resolve("Sunset", library)?.name)
        assertTrue(FlashThemeLibrary.isImported("Violet", library))
        assertTrue(!FlashThemeLibrary.isImported("Teal", library))
        assertEquals(listOf("Sunset"), FlashThemeLibrary.delete("Violet", library).map { it.name })
        assertEquals(library, FlashThemeLibrary.delete("Teal", library))
        assertEquals(
            FlashThemePresetMath.builtInPresets.map { it.name } + listOf("Violet", "Sunset"),
            FlashThemeLibrary.catalog(library).map { it.name },
        )
    }

    @Test
    fun `the clamp notice is for imported themes only`() {
        assertNull(FlashThemeLibrary.clampNotice(null, dark = false))
        for (builtIn in FlashThemePresetMath.builtInPresets) {
            assertNull(FlashThemeLibrary.clampNotice(builtIn, dark = false))
            assertNull(FlashThemeLibrary.clampNotice(builtIn, dark = true))
        }
        assertNotNull(FlashThemeLibrary.clampNotice(preset("White", 0xFFFFFFFF), dark = false))
    }
}
