package com.transfer.flash.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Structural host-wiring contracts for Desktop Settings and Hub bottomInset integration. */
class DesktopSettingsWiringTest {

    private fun desktopShellSource(): String {
        val rel = "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt"
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, rel).isFile }
        return File(base, rel).readText()
    }

    private fun desktopMainSource(): String {
        val rel = "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopMain.kt"
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, rel).isFile }
        return File(base, rel).readText()
    }

    @Test
    fun `desktop settings hides Android-only battery and haptics rows and wires Security and Save rows`() {
        val shell = desktopShellSource()
        val settingsBlock = shell.substringAfter("private fun DesktopSettingsDestination(")
        assertTrue(settingsBlock.contains("onHapticsChanged = null"))
        assertTrue(settingsBlock.contains("showHapticsToggle = false"))
        assertTrue(settingsBlock.contains("onOpenBatterySettings = null"))
        assertTrue(settingsBlock.contains("showBatteryOptimization = false"))
        assertTrue(settingsBlock.contains("onOpenEncryption = onOpenEncryption"))
        assertTrue(settingsBlock.contains("onOpenTrustedPeers = onOpenTrustedPeers"))
        assertTrue(settingsBlock.contains("onPickSaveLocation = {"))
        assertTrue(shell.contains("FlashEncryptionSheet("))
        assertTrue(shell.contains("onOpenEncryption = { showEncryptionSheet = true }"))
        assertTrue(shell.contains("onOpenTrustedPeers = { nav.selectTab(FlashDestination.NearbyDevices) }"))
    }

    @Test
    fun `desktop Hub route receives bottomInset directly instead of outer padding clip`() {
        val shell = desktopShellSource()
        val hubCall = shell.substringAfter("com.transfer.flash.ui.hub.FlashHubRoute(")
            .substringBefore("FlashDestination.Conversation ->")
        assertTrue(hubCall.contains("bottomInset = tabBottomInset"))
        assertFalse(hubCall.contains("Modifier.padding(bottom = tabBottomInset)"))
    }

    /** Settings → Calling → "Calls only through a relay" reaches the shared settings screen. */
    @Test
    fun `desktop settings wires the relay-only calls switch`() {
        val shell = desktopShellSource()
        val settingsBlock = shell.substringAfter("private fun DesktopSettingsDestination(")
        assertTrue(settingsBlock.contains("onCallsRelayOnlyChanged = {"))
        assertTrue(settingsBlock.contains("callsRelayOnly = desktopSettings.callsRelayOnly"))
        assertTrue(settingsBlock.contains("relayAvailable = relayAvailable"))
    }

    /** Task 7a: the preset chips, import and export reach the shared settings screen. */
    @Test
    fun `desktop settings wires the shareable theme presets`() {
        val shell = desktopShellSource()
        val settingsBlock = shell.substringAfter("private fun DesktopSettingsDestination(")
        assertTrue(settingsBlock.contains("onSelectThemePreset = {"))
        assertTrue(settingsBlock.contains("onImportThemePreset = importThemePresetText"))
        assertTrue(settingsBlock.contains("onPickThemeFile = {"))
        assertTrue(settingsBlock.contains("onExportThemePreset = {"))
        assertTrue(settingsBlock.contains("themePresetNotice = themePresetNotice"))
        assertTrue(settingsBlock.contains("themePresets = themePresetCatalog.map { it.name }"))
        assertTrue(settingsBlock.contains("themePresetCatalog = themePresetCatalog"))
        assertTrue(settingsBlock.contains("onDeleteThemePreset = {"))
        assertTrue(settingsBlock.contains("onChromeGlassChanged = {"))
        assertTrue(settingsBlock.contains("dynamicAccentBlockedBy = themePreset?.name"))
        // 2026-12-01: import decisions live in FlashThemeLibrary (unit-tested there), not inline.
        assertTrue(settingsBlock.contains("FlashThemeLibrary.import(text, importedThemePresets)"))
        // Fix 8: the picked file is read through a bounded buffer, never by trusting file.length().
        assertTrue(settingsBlock.contains("FlashThemePresetCodec.MAX_BYTES + 1"))
        assertFalse(settingsBlock.contains("file.length() > FlashThemePresetCodec.MAX_BYTES"))
        assertTrue(settingsBlock.contains("selectedThemePreset = themePreset?.name"))
        assertTrue(settingsBlock.contains(".flashtheme"))
        // F6: the imported document is a separate slot and the chips list it independently.
        assertTrue(settingsBlock.contains("importedThemePresets"))
        assertTrue(settingsBlock.contains("themePresetImported"))
    }

    /** Task 7a: both desktop theme scopes (main window and toast) must render the preset. */
    @Test
    fun `both desktop FlashTheme sites receive preset colours`() {
        val main = desktopMainSource()
        assertEquals(2, Regex("FlashTheme\\(").findAll(main).count())
        assertEquals(2, Regex("FlashThemePresetCodec.decodeSelection").findAll(main).count())
        assertEquals(2, Regex("FlashThemePresetMath.apply").findAll(main).count())
        assertTrue(main.contains("colors = themedColors"))
        assertTrue(main.contains("colors = toastColors"))
    }
}
