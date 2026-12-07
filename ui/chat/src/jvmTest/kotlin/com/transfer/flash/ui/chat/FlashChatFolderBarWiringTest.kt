package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Task 7c: structural contracts for the chat folder bar.
 *
 * These are the parts a pure unit test cannot see: that the bar is actually hidden where it must be
 * (search owns the top bar, the archive has its own), that its chips are radio buttons rather than
 * buttons, and that the folder filter is applied to the rows the list renders instead of only to a
 * count somewhere.
 */
class FlashChatFolderBarWiringTest {

    private fun uiChatFile(relativePath: String): File {
        val candidates = listOf(
            File("src/commonMain/kotlin/com/transfer/flash/ui/$relativePath"),
            File("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    private fun stripComments(source: String): String =
        source
            .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            .lineSequence()
            .map { line -> line.replace(Regex("//.*$"), "") }
            .joinToString("\n")

    @Test
    fun `the folder bar is hidden while searching and in the archive`() {
        val screen = stripComments(uiChatFile("chat/FlashChatListScreen.kt").readText())
        // TGFIX-CHAT: the rule itself is behaviour-tested in FlashChatFolderFixesTest
        // (`the folder bar hides during search, archive and selection`); this pins that the list uses it.
        assertTrue(
            screen.contains("FlashChatFolderMath.showsFolderBar(") &&
                screen.contains("hostSupportsFolders = onSelectFolder != null") &&
                screen.contains("viewingArchived = viewingArchived") &&
                screen.contains("isSearching = isSearching") &&
                screen.contains("selectionMode = state.selectionMode"),
            "The folder bar must render only in the inbox, not while searching, not in the archive and not during selection",
        )
        // And it is the first row of the list, above the pending-join rows.
        val barIndex = screen.indexOf("\"flash-chat-folder-bar\"")
        val pendingIndex = screen.indexOf("if (showPending)")
        assertTrue(barIndex >= 0 && pendingIndex >= 0 && barIndex < pendingIndex)
    }

    @Test
    fun `the folder filter is applied before the rows are chosen`() {
        val screen = stripComments(uiChatFile("chat/FlashChatListScreen.kt").readText())
        assertTrue(screen.contains("FlashChatFolderMath.filter(activeItems, effectiveFolder)"))
        assertTrue(screen.contains("FlashChatListSearchMath.filterChats(visibleItems,"))
        assertTrue(
            screen.contains("FlashChatListSearchMath.filterChats(visibleItems, searchQuery, colleagueMatchIds = colleagueMatchIds)"),
        )
        // The archive swap must still come first, or a folder would be applied to the wrong list.
        assertTrue(
            screen.indexOf("val activeItems = if (viewingArchived) state.archivedItems else state.items") <
                screen.indexOf("FlashChatFolderMath.filter(activeItems, effectiveFolder)"),
        )
        // F7: the archive view itself is never filtered by a folder.
        // TGFIX-CHAT: the archive / widened-search rule is behaviour-tested in FlashChatFolderFixesTest.
        assertTrue(
            screen.contains("val effectiveFolder = FlashChatFolderMath.listFolder(") &&
                screen.contains("viewingArchived = viewingArchived,"),
            "opening the archive must drop the folder filter",
        )
    }

    @Test
    fun `the chips are radio buttons with 48 dp targets`() {
        val bar = stripComments(uiChatFile("chat/FlashChatFolderBar.kt").readText())
        assertTrue(bar.contains(".selectable(") && bar.contains("role = Role.RadioButton,"))
        // Compact bar: the 48 dp box takes the touch, the visible chip is the 32 dp pill inside it.
        assertTrue(bar.contains("private val FOLDER_CHIP_HEIGHT = 32.dp"))
        assertTrue(bar.contains("minHeight = FOLDER_CHIP_HEIGHT"))
        assertTrue(
            bar.contains(
                "defaultMinSize(minWidth = FlashDimensions.minTouchTarget, minHeight = FlashDimensions.minTouchTarget)",
            ),
        )
        // The Edit chip is an action, not a filter, so it is a button.
        assertTrue(bar.contains("clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)"))
        // Each chip counts against the whole list it was handed, not an already-filtered one.
        assertTrue(bar.contains("FlashChatFolderMath.unreadCount(items, folder)"))
    }

    @Test
    fun `the folder files avoid subcomposition and intrinsic measurement`() {
        for (relative in listOf("chat/FlashChatFolderBar.kt", "chat/FlashChatFoldersSheet.kt")) {
            val content = stripComments(uiChatFile(relative).readText())
            assertFalse(content.contains("BoxWithConstraints"), "$relative must not use BoxWithConstraints")
            assertFalse(content.contains("IntrinsicSize.Min"), "$relative must not use IntrinsicSize.Min")
        }
    }

    @Test
    fun `the manager sheet only replaces the list and never calls a repository`() {
        val sheet = stripComments(uiChatFile("chat/FlashChatFoldersSheet.kt").readText())
        assertTrue(sheet.contains("onFoldersChanged: (List<FlashChatFolder>) -> Unit"))
        assertTrue(sheet.contains("FlashChatFolderMath.nextFolderId("))
        assertTrue(sheet.contains("FlashChatFolderMath.moveUp("))
        assertTrue(sheet.contains("FlashChatFolderMath.moveDown("))
        // Reorder is disabled at the ends rather than silently wrapping.
        assertTrue(sheet.contains("canMoveUp = index > 0"))
        assertTrue(sheet.contains("canMoveDown = index < customFolders.lastIndex"))
        assertFalse(sheet.contains("Repository"))
    }
}
