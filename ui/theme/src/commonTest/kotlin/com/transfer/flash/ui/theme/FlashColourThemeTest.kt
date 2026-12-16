package com.transfer.flash.ui.theme

import kotlin.test.*

class FlashColourThemeTest {
    @Test
    fun generatedDocumentsSurviveExportAndClampInBothModes() {
        for (hex in listOf("#FFFFFF", "#000000", "#123ABC") + (0..360 step 15).map { FlashColourTheme.fromHue(it.toFloat()) }) {
            val preset = assertNotNull(FlashColourTheme.create("Test colour", hex))
            val exported = FlashThemePresetCodec.encode(preset)
            val result = assertIs<FlashThemeLibrary.ImportResult.Saved>(FlashThemeLibrary.import(exported, emptyList()))
            assertEquals(preset, result.preset)
            assertEquals(exported, FlashThemePresetCodec.encode(result.preset))
            for (dark in listOf(false, true)) {
                val report = FlashThemePresetMath.clampReport(preset, dark)
                assertTrue(report.linkRatio >= 4.5f && report.fillRatio >= 4.5f, "$hex $dark $report")
                assertTrue(report.accentRatio >= 3f && report.secondaryRatio >= 3f)
                if (report.clamped) assertNotNull(FlashThemeLibrary.clampNotice(preset, dark))
            }
        }
    }

    @Test
    fun creationIsBoundedAndNeverReplaces() {
        val hex = "#00FF00"
        assertEquals(120f, FlashColourTheme.hue(FlashThemePresetMath.parseHex(hex)!!))
        assertNull(FlashColourTheme.create("Green", "#XYZ"))
        assertNull(FlashColourTheme.create("", hex))
        val full = (1..8).map { FlashColourTheme.create("Theme $it", hex)!! }
        assertNotNull(FlashColourTheme.problem("theme 1", hex, full.take(1)))
        assertNotNull(FlashColourTheme.problem("Another", hex, full))
        assertNull(FlashColourTheme.problem("Another", hex, full.drop(1)))
        assertEquals(FlashThemeLibrary.importMessage(FlashThemeLibrary.ImportResult.Full),
            FlashColourTheme.problem("", hex, full))
        val legacy = FlashThemePresetCodec.encode(full.first())
        val prior = FlashThemeLibrary.decodeImported(legacy)
        assertIs<FlashThemeLibrary.ImportResult.NameTaken>(FlashColourTheme.insert(legacy, prior))
        val saved = assertIs<FlashThemeLibrary.ImportResult.Saved>(
            FlashColourTheme.insert(FlashThemePresetCodec.encode(full[1]), prior),
        )
        assertEquals(full.take(2), FlashThemeLibrary.decodeImported(FlashThemeLibrary.encodeImported(saved.imported)))
    }
}
