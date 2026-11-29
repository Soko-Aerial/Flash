package com.transfer.flash.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the pure builders behind conversation notifications.
 *
 * `NotificationCompat.MessagingStyle` and `Person` are plain Java objects (no `Context`, no binder), so the
 * style can be inspected here directly — which is why the builders were extracted from
 * `FlashNotificationManager` in the first place: what a notification *says* is testable, what it is *posted
 * with* is not (that needs a device).
 */
class FlashConversationNotificationsTest {

    @Test
    fun `direct conversation style carries the user, both messages and no conversation title`() {
        val style = buildConversationStyle(
            localUserName = "Me",
            conversationTitle = "Ada",
            isGroup = false,
            messages = listOf(
                FlashConversationMessageSpec("Ada", "first", 1_000L),
                FlashConversationMessageSpec("Ada", "second", 2_000L),
            ),
        )

        assertEquals("Me", style.user?.name?.toString())
        assertFalse(style.isGroupConversation)
        // A direct chat's title *is* the sender, so a conversation title would duplicate it in the shade.
        assertNull(style.conversationTitle)
        assertEquals(listOf("first", "second"), style.messages.map { it.text.toString() })
        assertEquals(listOf("Ada", "Ada"), style.messages.map { it.person?.name?.toString() })
        assertEquals(listOf(1_000L, 2_000L), style.messages.map { it.timestamp })
    }

    @Test
    fun `group conversation style carries the group title and the member names in order`() {
        val style = buildConversationStyle(
            localUserName = "Me",
            conversationTitle = "Team",
            isGroup = true,
            messages = listOf(
                FlashConversationMessageSpec("Ada", "hello", 1_000L),
                FlashConversationMessageSpec("Bo", "Photo: cat.jpg", 2_000L),
            ),
        )

        assertTrue(style.isGroupConversation)
        assertEquals("Team", style.conversationTitle?.toString())
        assertEquals(listOf("Ada", "Bo"), style.messages.map { it.person?.name?.toString() })
    }

    @Test
    fun `group style without a resolved title still renders its messages`() {
        val style = buildConversationStyle(
            localUserName = "Me",
            conversationTitle = null,
            isGroup = true,
            messages = listOf(FlashConversationMessageSpec("Ada", "hello", 1_000L)),
        )

        assertTrue(style.isGroupConversation)
        assertNull(style.conversationTitle)
        assertEquals(1, style.messages.size)
    }

    @Test
    fun `blank names never produce an empty user or sender`() {
        val style = buildConversationStyle(
            localUserName = "   ",
            conversationTitle = null,
            isGroup = false,
            messages = listOf(FlashConversationMessageSpec("", "hello", 1_000L)),
        )

        assertEquals("You", style.user?.name?.toString())
        assertEquals("Unknown", style.messages.single().person?.name?.toString())
    }

    @Test
    fun `empty message list still yields a usable style`() {
        val style = buildConversationStyle(
            localUserName = "Me",
            conversationTitle = "Team",
            isGroup = true,
            messages = emptyList(),
        )

        assertTrue(style.messages.isEmpty())
        assertEquals("Team", style.conversationTitle?.toString())
    }

    @Test
    fun `notice body keeps the established single-line wording`() {
        assertEquals(
            FlashNotificationContent("Alex", "Hello"),
            messageBodyForNotice("peer-a", "Alex", "Hello", null),
        )
        assertEquals(
            FlashNotificationContent("Team", "Alex: Hello"),
            messageBodyForNotice("group-a", "Alex", "Hello", "Team"),
        )
        assertEquals(
            FlashNotificationContent("peer-a", "Hello"),
            messageBodyForNotice("peer-a", "", "Hello", null),
        )
    }

    @Test
    fun `attachment reply body maps each mime family to its sentence`() {
        assertEquals("Photo: cat.jpg", replyBodyForAttachment("cat.jpg", "image/jpeg"))
        assertEquals("Voice message: note.m4a", replyBodyForAttachment("note.m4a", "audio/mp4"))
        assertEquals("Video: clip.mp4", replyBodyForAttachment("clip.mp4", "video/mp4"))
        assertEquals("File: report.pdf", replyBodyForAttachment("report.pdf", "application/pdf"))
        assertEquals("File: unknown.bin", replyBodyForAttachment("unknown.bin", ""))
    }

    @Test
    fun `shortcut labels are shortened with an ellipsis and short ones are untouched`() {
        assertEquals("Team", truncateShortcutLabel("Team", 10))
        assertEquals("Conversat…", truncateShortcutLabel("Conversation", 10))
        assertEquals(10, truncateShortcutLabel("Conversation", 10).length)
        // Trimming happens before measuring so trailing whitespace never eats a visible character.
        assertEquals("Team", truncateShortcutLabel("  Team  ", 10))
        // Degenerate widths still produce something the launcher can draw.
        assertEquals("…", truncateShortcutLabel("Conversation", 1))
        assertEquals("", truncateShortcutLabel("Conversation", 0))
        assertEquals("", truncateShortcutLabel("", 10))
    }

    @Test
    fun `shortcut id is stable and cannot collide across conversations`() {
        assertEquals("flash-conversation:peer-1", shortcutIdFor("peer-1"))
        assertEquals(shortcutIdFor("peer-1"), shortcutIdFor("peer-1"))
        assertFalse(shortcutIdFor("peer-1") == shortcutIdFor("peer-2"))
        // The colon is the separator, so an id that already contains one stays unambiguous.
        assertEquals("flash-conversation:g:1", shortcutIdFor("g:1"))
    }

    @Test
    fun `reply action keys are name-spaced constants`() {
        assertEquals("com.transfer.flash.notification.KEY_TEXT_REPLY", KEY_TEXT_REPLY)
        assertEquals("com.transfer.flash.action.REPLY_MESSAGE", ACTION_REPLY)
    }
}
