package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * TGFIX-CHAT: behavioural tests for the folder fixes (ERROR-1087 selection lost on recreation,
 * ERROR-1088 rapid edits lost in the sheet, pruning, duplicate names, archived chooser, search scope).
 */
class FlashChatFolderFixesTest {

    private fun chat(id: String, isGroup: Boolean = false) = FlashChatListItemUi(
        id = id,
        title = id,
        avatarInitials = id.take(2).uppercase(),
        previewText = "p",
        timestamp = "10:00",
        isGroup = isGroup,
    )

    private val work = FlashChatFolder(id = "f1", name = "Work", includeIds = setOf("a", "b"))
    private val home = FlashChatFolder(id = "f2", name = "Home", includeIds = setOf("c"))

    // --- ERROR-1087 -------------------------------------------------------------------------------

    @Test
    fun `a loading frame never clears a custom selection`() {
        // Android's first frame: DataStore has not emitted, the folder list is empty.
        assertFalse(FlashChatFolderMath.shouldResetSelection(emptyList(), "f1", foldersLoaded = false))
        // Once loaded, the folder resolves and nothing is reset.
        assertFalse(FlashChatFolderMath.shouldResetSelection(listOf(work), "f1", foldersLoaded = true))
    }

    @Test
    fun `a selection whose folder was really deleted is cleared once loaded`() {
        assertTrue(FlashChatFolderMath.shouldResetSelection(listOf(home), "f1", foldersLoaded = true))
        // An empty store that has loaded is "no folders", not "still loading".
        assertTrue(FlashChatFolderMath.shouldResetSelection(emptyList(), "f1", foldersLoaded = true))
    }

    @Test
    fun `built-in and All selections are never reset`() {
        assertFalse(FlashChatFolderMath.shouldResetSelection(emptyList(), null, foldersLoaded = true))
        assertFalse(FlashChatFolderMath.shouldResetSelection(emptyList(), FlashChatFolderMath.ALL_ID, true))
        assertFalse(FlashChatFolderMath.shouldResetSelection(emptyList(), FlashChatFolderMath.UNREAD_ID, true))
    }

    // --- ERROR-1088 -------------------------------------------------------------------------------

    @Test
    fun `rapid edits A then B survive the echo of A`() {
        val sync = FlashChatFolderDraftSync(emptyList())
        val a = listOf(work)
        val b = listOf(work, home)
        sync.commit(a)
        sync.commit(b)
        assertEquals(b, sync.draft)
        // The host has written A and emits it while B is still in flight: the draft must stay B.
        assertFalse(sync.onHost(a))
        assertEquals(b, sync.draft)
        assertEquals(1, sync.pendingCount)
        // B's echo retires the queue.
        sync.onHost(b)
        assertEquals(b, sync.draft)
        assertEquals(0, sync.pendingCount)
    }

    @Test
    fun `a stale emission written before the edits does not rewind the draft`() {
        val sync = FlashChatFolderDraftSync(listOf(home))
        sync.commit(listOf(home, work))
        // The store re-emits its old value (e.g. lifecycle restart of the collector).
        assertFalse(sync.onHost(listOf(home)))
        assertEquals(listOf(home, work), sync.draft)
    }

    @Test
    fun `an edit back to the stored state does not wait for an echo that never comes`() {
        val sync = FlashChatFolderDraftSync(listOf(home))
        sync.commit(listOf(home))
        assertEquals(0, sync.pendingCount)
        // A change from elsewhere is adopted because nothing is in flight.
        assertTrue(sync.onHost(listOf(work)))
        assertEquals(listOf(work), sync.draft)
    }

    @Test
    fun `a foreign change is adopted when nothing is in flight`() {
        val sync = FlashChatFolderDraftSync(listOf(home))
        assertTrue(sync.onHost(listOf(home, work)))
        assertEquals(listOf(home, work), sync.draft)
    }

    @Test
    fun `revert shows what the host stores`() {
        val sync = FlashChatFolderDraftSync(listOf(home))
        sync.commit(listOf(home, work))
        sync.revertToHost()
        assertEquals(listOf(home), sync.draft)
        assertEquals(0, sync.pendingCount)
    }

    @Test
    fun `an oversized document is refused by the codec so the sheet can revert`() {
        val ids = (0 until 3_000).map { "conversation-id-$it" }.toSet()
        val huge = (1..20).map { FlashChatFolder(id = "f$it", name = "Folder $it", includeIds = ids) }
        assertNull(FlashChatFolderCodec.encodeOrNull(huge))
    }

    // --- pruning, names, chooser, search scope ----------------------------------------------------

    @Test
    fun `deleting chats prunes them from every folder`() {
        val folders = listOf(work, home)
        val pruned = FlashChatFolderMath.pruneDeleted(folders, setOf("a", "c"))
        assertEquals(setOf("b"), pruned[0].includeIds)
        assertEquals(emptySet(), pruned[1].includeIds)
        // Nothing to prune keeps the same instance, so the host is not asked to write.
        assertSame(folders, FlashChatFolderMath.pruneDeleted(folders, setOf("zzz")))
    }

    @Test
    fun `new and renamed folders refuse duplicate names case-insensitively`() {
        val folders = listOf(work, home)
        assertTrue(FlashChatFolderMath.isDuplicateName(folders, "work"))
        assertTrue(FlashChatFolderMath.isDuplicateName(folders, "UNREAD"))
        assertFalse(FlashChatFolderMath.isDuplicateName(folders, "Work", exceptId = "f1"))
        assertFalse(FlashChatFolderMath.isDuplicateName(folders, "Family"))
    }

    @Test
    fun `the chooser lists the inbox plus archived members of the folder`() {
        val inbox = listOf(chat("a"), chat("x"))
        val archived = listOf(chat("b"), chat("z"))
        val ids = FlashChatFolderMath.chooserItems(inbox, archived, work).map { it.id }
        assertEquals(listOf("a", "x", "b"), ids)
    }

    @Test
    fun `search in a folder is scoped until widened and the archive is never folder-filtered`() {
        assertEquals(work, FlashChatFolderMath.listFolder(work, viewingArchived = false, searchingAllFolders = false))
        assertNull(FlashChatFolderMath.listFolder(work, viewingArchived = false, searchingAllFolders = true))
        assertNull(FlashChatFolderMath.listFolder(work, viewingArchived = true, searchingAllFolders = false))
        assertEquals("Searching in Work", FlashChatFolderMath.searchScopeLabel(work))
        assertNull(FlashChatFolderMath.searchScopeLabel(null))
    }

    @Test
    fun `the folder bar hides during search, archive and selection`() {
        assertTrue(FlashChatFolderMath.showsFolderBar(true, viewingArchived = false, isSearching = false, selectionMode = false))
        assertFalse(FlashChatFolderMath.showsFolderBar(false, false, false, false))
        assertFalse(FlashChatFolderMath.showsFolderBar(true, viewingArchived = true, isSearching = false, selectionMode = false))
        assertFalse(FlashChatFolderMath.showsFolderBar(true, viewingArchived = false, isSearching = true, selectionMode = false))
        assertFalse(FlashChatFolderMath.showsFolderBar(true, viewingArchived = false, isSearching = false, selectionMode = true))
    }

    @Test
    fun `tab index follows the bar order and the indicator stretches toward the move`() {
        val hidden = home.copy(showInTabBar = false)
        val folders = listOf(hidden, work)
        assertEquals(0, FlashChatFolderMath.tabIndex(folders, null))
        assertEquals(2, FlashChatFolderMath.tabIndex(folders, FlashChatFolderMath.DIRECT_ID))
        assertEquals(FlashChatFolderMath.BUILT_IN_COUNT, FlashChatFolderMath.tabIndex(folders, "f1"))
        assertEquals(0, FlashChatFolderMath.tabIndex(folders, "f2"))
        val (left, right) = FlashFolderIndicatorMath.stiffnesses(towardEnd = true)
        assertTrue(right > left, "moving right, the right edge leads")
        val (left2, right2) = FlashFolderIndicatorMath.stiffnesses(towardEnd = false)
        assertTrue(left2 > right2, "moving left, the left edge leads")
    }
}
