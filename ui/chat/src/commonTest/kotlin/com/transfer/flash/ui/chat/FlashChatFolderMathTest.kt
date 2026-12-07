package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Task 7c: the pure folder rules — membership, counts, reorder and identity. */
class FlashChatFolderMathTest {

    private fun chat(
        id: String,
        title: String = id,
        isGroup: Boolean = false,
        unreadCount: Int = 0,
        isMuted: Boolean = false,
        isColleague: Boolean = false,
        isArchived: Boolean = false,
    ) = FlashChatListItemUi(
        id = id,
        title = title,
        avatarInitials = title.take(2).uppercase(),
        previewText = "preview $id",
        timestamp = "10:00",
        unreadCount = unreadCount,
        isMuted = isMuted,
        isGroup = isGroup,
        isColleague = isColleague,
        isArchived = isArchived,
    )

    private val inbox = listOf(
        chat("alex", "Alex Chen", unreadCount = 2),
        chat("design", "Design Team", isGroup = true, unreadCount = 5),
        chat("quiet", "Quiet Group", isGroup = true, isMuted = true, unreadCount = 1),
        chat("dana", "Dana Scully", isColleague = true),
        chat("build", "Build Bot", isGroup = true),
    )

    private fun folder(kind: FlashChatFolderKind, include: Set<String> = emptySet()) =
        FlashChatFolder(id = "f-$kind", name = kind.name, kind = kind, includeIds = include)

    @Test
    fun `null and All return every item in the list's own order`() {
        assertEquals(inbox.map { it.id }, FlashChatFolderMath.filter(inbox, null).map { it.id })
        assertEquals(
            inbox.map { it.id },
            FlashChatFolderMath.filter(inbox, folder(FlashChatFolderKind.All)).map { it.id },
        )
    }

    @Test
    fun `Unread keeps every chat with unread messages, muted ones included`() {
        val result = FlashChatFolderMath.filter(inbox, folder(FlashChatFolderKind.Unread))
        // Muted means "no ping", not "not unread": hiding a muted unread chat would lose the only
        // place its count is visible.
        assertEquals(listOf("alex", "design", "quiet"), result.map { it.id })
    }

    @Test
    fun `Direct keeps one-to-one chats and counts a colleague as direct`() {
        val result = FlashChatFolderMath.filter(inbox, folder(FlashChatFolderKind.Direct))
        assertEquals(listOf("alex", "dana"), result.map { it.id })
        assertTrue(result.none { it.isGroup })
        assertTrue(result.any { it.isColleague })
    }

    @Test
    fun `Groups keeps only group chats`() {
        val result = FlashChatFolderMath.filter(inbox, folder(FlashChatFolderKind.Groups))
        assertEquals(listOf("design", "quiet", "build"), result.map { it.id })
        assertTrue(result.all { it.isGroup })
    }

    @Test
    fun `Custom keeps the included ids and ignores ids that are not in the list`() {
        val custom = folder(FlashChatFolderKind.Custom, include = setOf("design", "deleted-chat", "dana"))
        val result = FlashChatFolderMath.filter(inbox, custom)
        // Order comes from the chat list, not from the include set.
        assertEquals(listOf("design", "dana"), result.map { it.id })
    }

    @Test
    fun `an empty custom folder returns an empty list`() {
        val custom = folder(FlashChatFolderKind.Custom)
        assertTrue(FlashChatFolderMath.filter(inbox, custom).isEmpty())
    }

    @Test
    fun `the archive swap happens before the filter`() {
        val archived = listOf(
            chat("old-group", "Old Group", isGroup = true, isArchived = true),
            chat("old-peer", "Old Peer", isArchived = true, unreadCount = 4),
        )
        // What the screen does: swap first, then filter.
        val active = archived // viewingArchived = true
        assertEquals(
            listOf("old-peer"),
            FlashChatFolderMath.filter(active, folder(FlashChatFolderKind.Direct)).map { it.id },
        )
        assertEquals(
            listOf("old-group"),
            FlashChatFolderMath.filter(active, folder(FlashChatFolderKind.Groups)).map { it.id },
        )
        // The same folder over the inbox never sees the archive.
        assertEquals(
            listOf("alex", "dana"),
            FlashChatFolderMath.filter(inbox, folder(FlashChatFolderKind.Direct)).map { it.id },
        )
    }

    @Test
    fun `unread counts sum the chats each folder contains`() {
        assertEquals(8, FlashChatFolderMath.unreadCount(inbox, null))
        assertEquals(8, FlashChatFolderMath.unreadCount(inbox, folder(FlashChatFolderKind.Unread)))
        assertEquals(2, FlashChatFolderMath.unreadCount(inbox, folder(FlashChatFolderKind.Direct)))
        assertEquals(6, FlashChatFolderMath.unreadCount(inbox, folder(FlashChatFolderKind.Groups)))
        assertEquals(
            5,
            FlashChatFolderMath.unreadCount(
                inbox,
                folder(FlashChatFolderKind.Custom, include = setOf("design", "dana")),
            ),
        )
        assertEquals(0, FlashChatFolderMath.unreadCount(inbox, folder(FlashChatFolderKind.Custom)))
    }

    @Test
    fun `a negative unread count on a row never reduces the total`() {
        val odd = listOf(chat("a", unreadCount = 3), chat("b", unreadCount = -2))
        assertEquals(3, FlashChatFolderMath.unreadCount(odd, null))
    }

    @Test
    fun `moveUp and moveDown swap one place and are stable at the ends`() {
        val folders = listOf(
            FlashChatFolder("f1", "One"),
            FlashChatFolder("f2", "Two"),
            FlashChatFolder("f3", "Three"),
        )
        assertEquals(listOf("f2", "f1", "f3"), FlashChatFolderMath.moveUp(folders, "f2").map { it.id })
        assertEquals(listOf("f1", "f3", "f2"), FlashChatFolderMath.moveDown(folders, "f2").map { it.id })
        // At the ends the list is returned unchanged.
        assertEquals(listOf("f1", "f2", "f3"), FlashChatFolderMath.moveUp(folders, "f1").map { it.id })
        assertEquals(listOf("f1", "f2", "f3"), FlashChatFolderMath.moveDown(folders, "f3").map { it.id })
        // An unknown id changes nothing.
        assertEquals(listOf("f1", "f2", "f3"), FlashChatFolderMath.moveUp(folders, "nope").map { it.id })
        assertEquals(listOf("f1", "f2", "f3"), FlashChatFolderMath.moveDown(folders, "nope").map { it.id })
        assertTrue(FlashChatFolderMath.moveUp(emptyList(), "f1").isEmpty())
        assertTrue(FlashChatFolderMath.moveDown(emptyList(), "f1").isEmpty())
    }

    @Test
    fun `nextFolderId skips ids that are already used`() {
        assertEquals("f1", FlashChatFolderMath.nextFolderId(emptyList()))
        assertEquals("f1", FlashChatFolderMath.nextFolderId(listOf(FlashChatFolder("x", "X"))))
        assertEquals(
            "f2",
            FlashChatFolderMath.nextFolderId(
                listOf(FlashChatFolder("f1", "One"), FlashChatFolder("f3", "Three")),
            ),
        )
        assertEquals(
            "f4",
            FlashChatFolderMath.nextFolderId(
                listOf(
                    FlashChatFolder("f1", "One"),
                    FlashChatFolder("f2", "Two"),
                    FlashChatFolder("f3", "Three"),
                ),
            ),
        )
    }

    @Test
    fun `resolve maps All to null and a deleted custom folder back to All`() {
        val custom = FlashChatFolder("f1", "Work")
        assertNull(FlashChatFolderMath.resolve(listOf(custom), null))
        assertNull(FlashChatFolderMath.resolve(listOf(custom), FlashChatFolderMath.ALL_ID))
        assertEquals(FlashChatFolderKind.Unread, FlashChatFolderMath.resolve(emptyList(), FlashChatFolderMath.UNREAD_ID)?.kind)
        assertEquals(FlashChatFolderKind.Groups, FlashChatFolderMath.resolve(emptyList(), FlashChatFolderMath.GROUPS_ID)?.kind)
        assertEquals("f1", FlashChatFolderMath.resolve(listOf(custom), "f1")?.id)
        // Deleted (or never stored): All, so the list is not filtered by nothing.
        assertNull(FlashChatFolderMath.resolve(listOf(custom), "f9"))
        // A stored non-custom folder never resolves through the custom path.
        assertNull(FlashChatFolderMath.resolve(listOf(FlashChatFolder("f2", "Odd", FlashChatFolderKind.Groups)), "f2"))
    }

    @Test
    fun `the four built-ins exist and their ids cannot collide with a custom folder`() {
        assertEquals(FlashChatFolderMath.BUILT_IN_COUNT, FlashChatFolderMath.builtInFolders.size)
        assertEquals(
            listOf("all", "unread", "direct", "groups"),
            FlashChatFolderMath.builtInFolders.map { it.id },
        )
        assertEquals(4, FlashChatFolderMath.builtInIds.size)
        // A generated id is never a built-in id.
        assertFalse(FlashChatFolderMath.nextFolderId(emptyList()) in FlashChatFolderMath.builtInIds)
    }

    @Test
    fun `chip label appends the count only when there is one`() {
        val unread = FlashChatFolder("unread", "Unread", FlashChatFolderKind.Unread)
        assertEquals("Unread", FlashChatFolderMath.chipLabel(unread, 0))
        assertEquals("Unread · 3", FlashChatFolderMath.chipLabel(unread, 3))
        assertEquals("Unread · 12", FlashChatFolderMath.chipLabel(unread, 12))
    }

    @Test
    fun `names are 1 to 24 visible characters with no leading or trailing space`() {
        assertTrue(FlashChatFolderMath.isValidName("Work"))
        assertTrue(FlashChatFolderMath.isValidName("Family & friends"))
        assertTrue(FlashChatFolderMath.isValidName("A".repeat(FlashChatFolderMath.MAX_NAME_LENGTH)))
        assertFalse(FlashChatFolderMath.isValidName(""))
        assertFalse(FlashChatFolderMath.isValidName("A".repeat(FlashChatFolderMath.MAX_NAME_LENGTH + 1)))
        assertFalse(FlashChatFolderMath.isValidName(" Work"))
        assertFalse(FlashChatFolderMath.isValidName("Work "))
        assertFalse(FlashChatFolderMath.isValidName("Work\nchat"))
        assertFalse(FlashChatFolderMath.isValidName("Work\u0000chat"))
        assertFalse(FlashChatFolderMath.isValidName("Work\u202Echat"))
        assertFalse(FlashChatFolderMath.isValidName("Work\u2066chat"))
        assertFalse(FlashChatFolderMath.isValidName("Work\u200Bchat"))
        assertFalse(FlashChatFolderMath.isValidName("Work\uFEFFchat"))
    }

    @Test
    fun `customFolders ignores stored non-custom folders`() {
        val mixed = listOf(
            FlashChatFolder("f1", "Work"),
            FlashChatFolder("unread", "Unread", FlashChatFolderKind.Unread),
            FlashChatFolder("f2", "Quiet"),
        )
        assertEquals(listOf("f1", "f2"), FlashChatFolderMath.customFolders(mixed).map { it.id })
    }
}
