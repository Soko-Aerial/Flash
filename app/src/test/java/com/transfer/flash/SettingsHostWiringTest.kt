package com.transfer.flash

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Structural host-wiring contracts for Android Settings, Hub, DisplayName, and TranssionGuideDialog. */
class SettingsHostWiringTest {

    private fun repoFile(relativePath: String): String {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath).readText()
    }

    @Test
    fun `MainActivity wires Settings rows without dead taps or duplicated Material3 rename dialog`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        val settingsCall = main.substringAfter("FlashSettingsScreen(").substringBefore("val hubPendingJoins")
        assertTrue(settingsCall.contains("onOpenEncryption = { showEncryptionSheet = true }"))
        assertTrue(settingsCall.contains("onOpenTrustedPeers = { nav.selectTab(FlashDestination.NearbyDevices) }"))
        assertTrue(settingsCall.contains("onPickSaveLocation = null"))
        assertTrue(settingsCall.contains("appIcons = appIcons"))
        assertTrue(settingsCall.contains("selectedAppIconId = selectedAppIconId"))
        assertTrue(settingsCall.contains("onSelectAppIcon = onSelectAppIcon"))
        assertTrue(main.contains("FlashLauncherIconController(settingsContext)"))
        assertTrue(main.contains("saveLocationLabel = \"App storage / FlashReceived\""))
        assertTrue(main.contains("FlashDisplayNameDialog("))
        assertTrue(main.contains("FlashEncryptionSheet("))
        assertFalse(main.contains("private fun DisplayNameDialog("))
    }

    @Test
    fun `MainActivity passes bottomInset to FlashHubRoute and hosts TranssionGuideDialog inside FlashTheme`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        val hubCall = main.substringAfter("com.transfer.flash.ui.hub.FlashHubRoute(").substringBefore("val openSearchHit")
        assertTrue(hubCall.contains("bottomInset = tabBottomInset"))
        assertFalse(hubCall.contains("Modifier.padding(bottom = tabBottomInset)"))

        val flashAppBody = main.substringAfter("fun FlashApp(").substringBefore("private fun FlashShell(")
        assertTrue(flashAppBody.contains("TranssionGuideDialog("))
        assertTrue(flashAppBody.indexOf("FlashTheme(") < flashAppBody.indexOf("TranssionGuideDialog("))
    }

    @Test
    fun `MainActivity wires the relay-only calls switch and persists it only while a relay exists`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        val settingsCall = main.substringAfter("FlashSettingsScreen(").substringBefore("val hubPendingJoins")
        assertTrue(settingsCall.contains("onCallsRelayOnlyChanged = {"))
        // The model carries both halves: the stored choice and whether the hub offers a relay at all.
        assertTrue(main.contains("callsRelayOnly = callsRelayOnly,"))
        assertTrue(main.contains("relayAvailable = relayAvailable,"))
        // The switch's false state must not travel to a later call when no relay is configured.
        val persist = main.substringAfter("private suspend fun persistSettingsChange(")
            .substringBefore("private fun buildPairedRecipients(")
        assertTrue(persist.contains("store.setCallsRelayOnly(updated.callsRelayOnly)"))
        assertTrue(persist.contains("updated.relayAvailable"))
    }

    @Test
    fun `MainActivity wires shareable theme presets and persists the selection`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        val settingsCall = main.substringAfter("FlashSettingsScreen(").substringBefore("val hubPendingJoins")
        assertTrue(settingsCall.contains("onSelectThemePreset = {"))
        assertTrue(settingsCall.contains("onImportThemePreset = importThemePresetText"))
        assertTrue(settingsCall.contains("onPickThemeFile = {"))
        assertTrue(settingsCall.contains("onExportThemePreset = {"))
        assertTrue(settingsCall.contains("themePresetNotice = themePresetNotice"))
        // Selection and import both persist the document itself, so an imported preset survives restart.
        assertTrue(main.contains("store.setThemePreset("))
        // The imported document lives in its own slot so a built-in selection cannot erase it.
        assertTrue(main.contains("store.setThemePresetImported("))
        assertTrue(main.contains("FlashThemePresetCodec.decodeSelection"))
        assertTrue(main.contains("FlashThemePresetMath.apply"))
        // The preset must reach the ONE theme scope that owns the shell.
        assertTrue(main.contains("colors = flashColors"))
    }

    /**
     * Task 7b: the per-conversation accent. Both hosts must decode it from their own stored map and
     * write back through the shared codec, and the appearance sheet's section must be absent unless
     * a host supplies a callback (previews and older callers stay unchanged).
     */
    @Test
    fun `both hosts wire the per-conversation accent into the conversation screen`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        val convBlock = main.substringAfter("val conversationScreenForEntry:")
            .substringBefore("val conversationScreenContent:")
        val convCall = convBlock.substringAfter("FlashConversationScreen(")
        assertTrue(convCall.contains("conversationAccent = conversationAccent"))
        assertTrue(convCall.contains("onConversationAccentChanged = onConversationAccentChanged"))
        assertTrue(convBlock.contains("val conversationAccent = remember(chatAccents, conversationId)"))
        assertTrue(convBlock.contains("FlashChatAccentCodec.get(chatAccents, it)"))
        // F6: the write is one atomic DataStore edit, not a read followed by a separate write.
        assertTrue(convBlock.contains("store.updateChatAccents { current ->"))
        assertTrue(main.contains("FlashChatAccentCodec.with(current, cid, accent)"))

        val desktop = repoFile("desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt")
        val desktopPane = desktop.substringAfter("private fun DesktopConversationPane(")
            .substringBefore("private fun DesktopTransfersTabPane(")
        val desktopCall = desktopPane.substringAfter("FlashConversationScreen(")
        assertTrue(desktopCall.contains("conversationAccent = remember(chatAppearance.third, convId)"))
        assertTrue(desktopCall.contains("onConversationAccentChanged = remember(convId, engine)"))
        assertTrue(desktopPane.contains("engine.updateSettings {"))
        assertTrue(desktopPane.contains("it.copy(chatAccents = FlashChatAccentCodec.with("))
        assertTrue(desktop.contains("it.chatAccents"))
    }

    @Test
    fun `the appearance sheet hides the conversation colour section without a host callback`() {
        val sheet = repoFile(
            "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashChatAppearanceSheet.kt",
        )
        assertTrue(sheet.contains("onAccent: ((Color?) -> Unit)? = null"))
        assertTrue(sheet.contains("val accentPicker = onAccent"))
        assertTrue(sheet.contains("if (accentPicker != null) {"))
        assertTrue(sheet.contains("accentPicker?.invoke("))
        assertTrue(sheet.contains("FlashConversationAccentMath.pickerColours"))
        assertTrue(sheet.contains("\"Conversation colour\""))
    }

    /**
     * Task 7c: the user's chat folders. Both hosts must decode the stored string through the shared
     * codec, pass the folders and the change callback into the list, and keep the selection so a
     * recreated list reopens on the same tab.
     */
    @Test
    fun `both hosts wire chat folders into the chat list`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        val chatListCall = main.substringAfter("FlashChatListScreen(")
            .substringBefore("val callStateFlow")
        assertTrue(chatListCall.contains("folders = chatFolders"))
        assertTrue(chatListCall.contains("selectedFolderId = selectedChatFolderId"))
        assertTrue(chatListCall.contains("onSelectFolder = { folderId -> selectedChatFolderId = folderId }"))
        assertTrue(chatListCall.contains("onFoldersChanged = {"))
        // Decode on read, encode on write, both through the shared codec, both in the list scope.
        assertTrue(main.contains("FlashChatFolderCodec.decode(chatFoldersText.orEmpty())"))
        assertTrue(main.contains("FlashChatFolderCodec.encodeOrNull(next)"))
        assertTrue(main.contains("store.setChatFolders(encoded)"))
        assertTrue(main.contains("folderWriteMutex.withLock"))
        assertTrue(main.contains("store.chatFolders.collectAsStateWithLifecycle"))

        val desktop = repoFile("desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt")
        val desktopPane = desktop.substringAfter("private fun DesktopChatListPane(")
            .substringBefore("private fun DesktopConversationPane(")
        val desktopCall = desktopPane.substringAfter("FlashChatListScreen(")
        assertTrue(desktopCall.contains("folders = chatFolders"))
        assertTrue(desktopCall.contains("selectedFolderId = selectedChatFolderId"))
        assertTrue(desktopCall.contains("onSelectFolder = { folderId -> selectedChatFolderId = folderId }"))
        assertTrue(desktopCall.contains("onFoldersChanged = {"))
        assertTrue(desktopPane.contains("FlashChatFolderCodec.decode(chatFoldersText)"))
        assertTrue(desktopPane.contains("FlashChatFolderCodec.encodeOrNull(next)"))
        assertTrue(desktopPane.contains("it.copy(chatFolders = encoded)"))
        assertTrue(desktop.contains("it.chatFolders"))

        // The screen owns the bar, the manager sheet and the honest empty state.
        val screen = repoFile("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashChatListScreen.kt")
        assertTrue(screen.contains("FlashChatFolderBar("))
        assertTrue(screen.contains("\"flash-chat-folder-bar\""))
        assertTrue(screen.contains("FlashChatFoldersSheet("))
        assertTrue(screen.contains("FlashChatFolderEmptyState("))
        assertTrue(screen.contains("\"flash-chat-folder-empty\""))
    }

    @Test
    fun `TranssionGuideDialog uses FlashTheme tokens instead of MaterialTheme defaults`() {
        val guide = repoFile("app/src/main/java/com/transfer/flash/debug/TranssionGuideDialog.kt")
        assertTrue(guide.contains("FlashTheme.colors"))
        assertTrue(guide.contains("FlashTheme.typography"))
        assertTrue(guide.contains("FlashShapes"))
        assertTrue(guide.contains("FlashText("))
        assertTrue(guide.contains("colors.accentFill"))
        assertTrue(guide.contains("colors.onAccentFill"))
        assertFalse(guide.contains("MaterialTheme"))
        assertFalse(guide.contains("material3.Text"))
        assertFalse(guide.contains("TextButton("))
    }
}
