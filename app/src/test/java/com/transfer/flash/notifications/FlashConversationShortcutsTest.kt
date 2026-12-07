package com.transfer.flash.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for conversation shortcut identity, labels and budget. */
class FlashConversationShortcutsTest {

    @Test
    fun `spec links the shortcut to its conversation and to the enabled launcher alias`() {
        val spec = conversationShortcutSpec(
            conversationId = "conv-42",
            title = "Ada Lovelace",
            personName = "Ada Lovelace",
            activityClassName = "com.transfer.flash.LauncherMidnight",
            rank = 1,
        )

        assertEquals("flash-conversation:conv-42", spec.id)
        assertEquals(shortcutIdFor("conv-42"), spec.id)
        assertEquals("com.transfer.flash.LauncherMidnight", spec.activityClassName)
        assertEquals("Ada Lovelace", spec.personName)
        assertEquals("conv-42", spec.conversationId)
        assertEquals(1, spec.rank)
        assertEquals(ACTION_VIEW_CONVERSATION, spec.intentAction)
        assertEquals("com.transfer.flash.action.VIEW_CONVERSATION", spec.intentAction)
        // The launcher deep-links through the very extra a notification tap uses.
        assertEquals("conv-42", spec.intentExtraConversationId)
        assertEquals(FlashNotificationManager.EXTRA_CONVERSATION_ID, "com.transfer.flash.EXTRA_CONVERSATION_ID")
    }

    @Test
    fun `labels are shortened for the launcher without losing the visible start of the name`() {
        val long = conversationShortcutSpec(
            conversationId = "conv",
            title = "The very long group title that goes on",
            personName = "The very long group title that goes on",
            activityClassName = "com.transfer.flash.LauncherDefault",
            rank = 0,
        )

        assertEquals("The very…", long.shortLabel)
        assertTrue(long.shortLabel.length <= 10)
        assertEquals("The very long group titl…", long.longLabel)
        assertEquals(25, long.longLabel.length)
        assertTrue(long.longLabel.endsWith("…"))

        val short = conversationShortcutSpec(
            conversationId = "conv",
            title = "Team",
            personName = "Team",
            activityClassName = "com.transfer.flash.LauncherDefault",
            rank = 0,
        )
        assertEquals("Team", short.shortLabel)
        assertEquals("Team", short.longLabel)
        // A short name is never padded and never ellipsized.
        assertFalse(short.shortLabel.contains("…"))
    }

    @Test
    fun `dynamic shortcut budget reserves the three static shortcuts and stays between one and two`() {
        // A launcher that reports exactly enough for the statics still gets one conversation shortcut: the
        // feature must not be silently disabled by an off-by-one in the reported limit.
        assertEquals(1, shortcutBudget(4))
        assertEquals(2, shortcutBudget(5))
        assertEquals(1, shortcutBudget(3))
        assertEquals(1, shortcutBudget(0))
        // Never more than two, however generous the launcher is.
        assertEquals(2, shortcutBudget(15))
        // An unusual static count can still be expressed.
        assertEquals(2, shortcutBudget(10, staticCount = 8))
    }

}
