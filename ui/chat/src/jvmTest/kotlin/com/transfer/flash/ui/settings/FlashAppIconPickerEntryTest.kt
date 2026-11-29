package com.transfer.flash.ui.settings

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Structural UI contract for the Android-only App Icon picker inside [FlashSettingsScreen]. */
class FlashAppIconPickerEntryTest {

    private fun settingsScreenSource(): String {
        val rel = "src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashSettingsScreen.kt"
        val file = listOf(File(rel), File("ui/chat/$rel")).firstOrNull { it.isFile }
        assertTrue(file != null, "FlashSettingsScreen.kt must be found from the test working directory")
        return file.readText()
    }

    @Test
    fun pickerDefaultsHiddenForDesktopAndGatesRenderingOnHostCallbacks() {
        val src = settingsScreenSource()
        assertTrue(src.contains("appIcons: List<FlashLauncherIconOption> = emptyList()"))
        assertTrue(src.contains("onSelectAppIcon: ((String) -> Unit)? = null"))
        assertTrue(src.contains("if (showAppIconRow && FlashSettingsMath.rowVisible("))
        assertTrue(src.contains("AppIconPicker("))
    }

    @Test
    fun pickerUsesAccessibleRadioSelectionAndWiresClicksToOnSelected() {
        val src = settingsScreenSource()
        val pickerBlock = src.substringAfter("private fun AppIconPicker(")
            .substringBefore("private fun AppIconPreviewBadge(")
        assertTrue(pickerBlock.contains(".selectableGroup()"))
        assertTrue(pickerBlock.contains("role = Role.RadioButton"))
        assertTrue(pickerBlock.contains("contentDescription = \"\${icon.label} app icon\""))
        assertTrue(pickerBlock.contains("stateDescription = if (isSelected) \"Selected\" else \"Not selected\""))
        assertTrue(pickerBlock.contains("onSelected(icon.id)"))
    }
}
