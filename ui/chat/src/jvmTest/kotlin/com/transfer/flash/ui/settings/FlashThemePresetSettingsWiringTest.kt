package com.transfer.flash.ui.settings

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Task 7a: the preset UI must be reachable and reset must clear the selection. */
class FlashThemePresetSettingsWiringTest {

    private fun settingsScreenSource(): String {
        val candidates = listOf(
            File("src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashSettingsScreen.kt"),
            File("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashSettingsScreen.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate FlashSettingsScreen.kt from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `reset clears the selected theme preset`() {
        val source = settingsScreenSource()
        val resetBlock = source.substringAfter("if (showResetConfirmation) {").substringBefore("if (showClearStorageConfirmation)")
        assertTrue(
            resetBlock.contains("onSelectThemePreset?.invoke(d.selectedThemePreset)"),
            "Reset to defaults must return the preset selection to the default palette",
        )
    }

    @Test
    fun `the import dialog and export action are reachable from the preset card`() {
        val source = settingsScreenSource()
        assertTrue(source.contains("ThemePresetCard("))
        assertTrue(source.contains("ThemeImportDialog("))
        assertTrue(source.contains("showThemeImportDialog = true"))
        assertTrue(source.contains("onImportThemePreset?.invoke(text)"))
        assertTrue(source.contains("onExportThemePreset"))
        assertTrue(source.contains("ThemePresetChip("))
        // The chip row and the notice are wired through, not just declared as parameters.
        assertTrue(source.contains("presets = model.themePresets"))
        assertTrue(source.contains("selected = model.selectedThemePreset"))
        assertTrue(source.contains("notice = themePresetNotice"))
    }

    @Test
    fun creationUsesTheLiveCatalogAndImportPath() {
        assertTrue("FlashColourEditor(model.themePresetCatalog, onCreateThemePreset)" in settingsScreenSource())
    }
}
