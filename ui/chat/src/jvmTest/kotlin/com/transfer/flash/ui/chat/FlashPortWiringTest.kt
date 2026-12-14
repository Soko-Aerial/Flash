package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class FlashPortWiringTest {
    private val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .first { it.resolve("ui/chat/src/commonMain").isDirectory }
    private fun ui(path: String) = root.resolve("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/$path.kt").readText()
    private fun hosts() = listOf(
        root.resolve("app/src/main/java/com/transfer/flash/MainActivity.kt").readText(),
        root.resolve("desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt").readText(),
    )

    @Test
    fun wallpaperScopesAndBackdrop() {
        val (android, desktop) = hosts()
        assertTrue("FlashChatWallpaperCodec.with(it, id, choice)" in android)
        assertTrue("FlashChatWallpaperCodec.with(it.chatWallpapers, id, choice)" in desktop)
        assertTrue("store.setWallpaperChoice(choice.preset, choice.custom)" in android)
        assertTrue("it.copy(chatWallpaper = choice.preset, chatWallpaperCustom = choice.custom)" in desktop)
        hosts().forEach {
            assertTrue("localWallpaper = remember(chatWallpapers," in it)
        }
        val sheet = ui("chat/FlashChatAppearanceSheet")
        assertTrue("if (thisChat.value) onLocalWallpaper?.invoke(value) else setGlobal(value)" in sheet)
        assertTrue("onLocalWallpaper?.invoke(openedLocal)" in sheet)
        val screen = ui("chat/FlashConversationScreen")
        assertTrue("flashChatWallpaperGround(activeWallpaper.preset, activeWallpaper.custom)" in screen)
        assertTrue("wallpaper = activeWallpaper.preset" in screen.substringAfter(".flashBackdropSource("))
    }

    @Test
    fun bothListsUseDensityAndKeepTheMenu() {
        hosts().forEach {
            assertTrue("chatDensity = FlashChatDensity.resolve(storedChatDensity," in it)
            assertTrue("onChatDensityChanged =" in it)
        }
        val screen = ui("chat/FlashChatListScreen")
        assertTrue(screen.split("density = chatDensity,").size == 3)
        val row = ui("chat/FlashChatListRow")
        assertTrue("maxLines = density.lines," in row)
        assertTrue("TextOverflow.Ellipsis" in row.substringAfter("maxLines = density.lines,").take(100))
        assertTrue("FlashPopupMenu(" in row && "rememberFlashPressScale(pressed)" in row)
    }

    @Test
    fun themeCreatorSavesBothHosts() {
        hosts().forEach {
            assertTrue("FlashThemeLibrary.import(text," in it)
            assertTrue("FlashColourTheme.insert(text," in it && "onCreateThemePreset =" in it)
            assertTrue("FlashThemeLibrary.encodeImported(result.imported)" in it)
            assertTrue("onDeleteThemePreset =" in it)
        }
        val editor = ui("settings/FlashColourEditor")
        assertTrue("ThemePresetMiniChat(palette)" in editor && "FlashThemePresetMath.clampReport" in editor)
        assertTrue("onSave(FlashThemePresetCodec.encode(preset))" in editor)
    }

    @Test
    fun sampledPhotoIsInsideTheCachedBackdropAndOutsideBackup() {
        hosts().forEach { assertTrue("photoHost = com.transfer.flash.ui.chat.FlashPhotoHost(" in it) }
        val conversation = ui("chat/FlashConversationScreen").substringAfter(".flashBackdropSource(")
        assertTrue("wallpaperImage = photoFrame.image" in conversation)
        val wall = ui("chat/FlashChatWallpaper").substringAfter("if (image != null && !flat)")
        assertTrue("FlashPhotoMath.crop" in wall.substringAfter("Modifier.drawWithCache").substringBefore("onDrawBehind"))
        assertTrue("drawImage(image" in wall.substringAfter("onDrawBehind"))
        val xml = root.resolve("app/src/main/res/xml")
        for ((file, count) in listOf("backup_rules" to 1, "data_extraction_rules" to 2)) {
            assertTrue(xml.resolve("$file.xml").readText().split("path=\"wallpapers\"").size == count + 1)
        }
    }

    @Test
    fun sharedFolderIconsAndDesktopOnlyRail() {
        val (android, desktop) = hosts()
        assertTrue("folderRail =" !in android && "onFolderLayoutChanged" !in android)
        assertTrue("folderRail = FlashFolderLayout.stored(folderLayout).usesRail(" in desktop)
        assertTrue("it.copy(folderLayout = choice.token)" in desktop)
        assertTrue("FlashFolderLayout.stored(desktopSettings.folderLayout)" in desktop)
        val list = ui("chat/FlashChatListScreen")
        assertTrue("showFilters && folderRail" in list && "showFilters && !folderRail" in list)
        val bar = ui("chat/FlashChatFolderBar")
        assertTrue(bar.split("folder.icon?.let").size == 3)
        assertTrue(".verticalScroll(" in bar && "Key.DirectionUp" in bar && "Key.DirectionDown" in bar)
        assertTrue("FlashChatFolderMath.unreadCount(items, folder)" in bar.substringAfter("fun FlashFolderRail("))
        assertTrue("it.copy(icon = icon)" in ui("chat/FlashChatFoldersSheet"))
    }

    @Test
    fun negotiatedLooksStayLocalUntilTheRecipientAnswers() {
        val holder = root.resolve("app/src/main/java/com/transfer/flash/debug/DiscoveryEngineHolder.kt").readText()
        val engine = root.resolve("desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopEngine.kt").readText()
        for (src in listOf(holder, engine)) {
            assertTrue("\"hrs1\", \"lk1\"" in src)
            assertTrue("\"lk1\" !in session.peer.features" in src)
            assertTrue("FlashLookInbox.receive(" in src)
            assertTrue("FlashLookInbox.without(" in src)
        }
        for (src in hosts()) {
            assertTrue("FlashLookInbox.answer(" in src && "mayAcceptLook(peer)" in src)
        }
        assertTrue("look.repository.canSuggestLook(look.peer)" in ui("chat/FlashChatAppearanceSheet"))
        assertTrue("incomingLook?.let { FlashLookServiceRow(it) }" in ui("chat/FlashMessageList"))
        assertTrue("FlashConversationAccentMath.tokens(conversationAccent" in ui("chat/FlashConversationScreen"))
    }
}
