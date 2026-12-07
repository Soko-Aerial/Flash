package com.transfer.flash.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the process-local transcript behind conversation notifications.
 *
 * Plain JUnit on purpose: the history is deliberately free of Android types, so the behaviour that decides
 * what a notification shows (order, collapse, bounds, eviction) is testable without a device.
 */
class FlashNotificationConversationHistoryTest {

    @Test
    fun `entries keep arrival order oldest first`() {
        val history = FlashNotificationConversationHistory()
        history.append("conv", "Ada", "one", 1_000L, 1L)
        history.append("conv", "Bo", "two", 2_000L, 2L)
        history.append("conv", "Ada", "three", 3_000L, 3L)

        assertEquals(
            listOf("one", "two", "three"),
            history.entries("conv").map { it.body },
        )
        assertEquals(
            listOf("Ada", "Bo", "Ada"),
            history.entries("conv").map { it.senderName },
        )
        assertEquals(listOf(1_000L, 2_000L, 3_000L), history.entries("conv").map { it.timestampMs })
    }

    @Test
    fun `identical consecutive messages are two messages`() {
        // TGFIX-NOTIF / ERROR-1078: the repository fires the inbound callback once per inserted row, so
        // "ok", "ok" from the same person is two real messages and the shade must show both.
        val history = FlashNotificationConversationHistory()

        assertTrue(history.append("conv", "Ada", "hello", 1_000L, 1L))
        assertTrue(history.append("conv", "Ada", "hello", 2_000L, 2L))
        assertEquals(listOf("hello", "hello"), history.entries("conv").map { it.body })
    }

    @Test
    fun `the same message id is recorded once`() {
        val history = FlashNotificationConversationHistory()

        assertTrue(history.append("conv", "Me", "hi", 1_000L, 1L, messageId = "m-1", fromSelf = true))
        assertFalse(history.append("conv", "Me", "hi", 2_000L, 2L, messageId = "m-1", fromSelf = true))
        assertTrue(history.append("conv", "Me", "hi", 3_000L, 3L, messageId = "m-2", fromSelf = true))
        assertEquals(listOf("m-1", "m-2"), history.entries("conv").map { it.messageId })
    }

    @Test
    fun `an own reply that is retried updates its line in place`() {
        val history = FlashNotificationConversationHistory()
        history.append("conv", "Ada", "question", 1_000L, 1L)
        history.upsertOwn("conv", "c-1", "Me", "answer", 2_000L, 2L, NotificationLineState.NotSent, retryable = true)
        history.append("conv", "Ada", "later", 3_000L, 3L)

        history.upsertOwn("conv", "c-1", "Me", "answer", 4_000L, 4L, NotificationLineState.Shown)

        val entries = history.entries("conv")
        assertEquals(listOf("question", "answer", "later"), entries.map { it.body })
        assertEquals(NotificationLineState.Shown, entries[1].state)
        assertTrue(entries[1].fromSelf)
    }

    @Test
    fun `seeding restores a lost transcript only when nothing is tracked`() {
        val history = FlashNotificationConversationHistory()
        history.seedIfEmpty("conv", listOf(NotificationMessageEntry("Ada", "old", 1L, 1L)))
        history.seedIfEmpty("conv", listOf(NotificationMessageEntry("Ada", "ignored", 2L, 2L)))

        assertEquals(listOf("old"), history.entries("conv").map { it.body })
    }

    @Test
    fun `same body from a different sender is a real message`() {
        val history = FlashNotificationConversationHistory()
        history.append("conv", "Ada", "hello", 1_000L, 1L)

        assertTrue(history.append("conv", "Bo", "hello", 1_000L, 2L))
        assertEquals(listOf("Ada", "Bo"), history.entries("conv").map { it.senderName })
    }

    @Test
    fun `one conversation keeps at most ten entries dropping the oldest`() {
        val history = FlashNotificationConversationHistory()
        repeat(12) { index ->
            history.append("conv", "Ada", "m$index", index.toLong(), index.toLong())
        }

        val bodies = history.entries("conv").map { it.body }
        assertEquals(10, bodies.size)
        assertEquals("m2", bodies.first())
        assertEquals("m11", bodies.last())
    }

    @Test
    fun `only eight conversations are tracked and the least recently used is evicted`() {
        val history = FlashNotificationConversationHistory()
        repeat(8) { index ->
            history.append("c$index", "Ada", "m$index", index.toLong(), index.toLong())
        }
        assertEquals(8, history.conversationIds().size)

        // c0 is the least recently used, so appending a ninth conversation drops it.
        history.append("c8", "Ada", "m8", 9L, 9L)

        assertEquals(setOf("c1", "c2", "c3", "c4", "c5", "c6", "c7", "c8"), history.conversationIds().toSet())
        assertTrue(history.entries("c0").isEmpty())
        assertEquals(8, history.conversationIds().size)
    }

    @Test
    fun `reading a conversation protects it from eviction`() {
        val history = FlashNotificationConversationHistory()
        repeat(8) { index ->
            history.append("c$index", "Ada", "m$index", index.toLong(), index.toLong())
        }

        // The person's notification list reads c0 last, so c0 becomes the most recent and c1 must go.
        history.entries("c0")
        history.append("c8", "Ada", "m8", 9L, 9L)

        val tracked = history.conversationIds()
        assertTrue("c0 was read most recently", tracked.contains("c0"))
        assertFalse("c1 became the least recently used", tracked.contains("c1"))
        assertEquals("c8", tracked.first())
    }

    @Test
    fun `conversation ids are listed most recent first`() {
        val history = FlashNotificationConversationHistory()
        history.append("a", "Ada", "1", 1L, 1L)
        history.append("b", "Ada", "2", 2L, 2L)
        history.append("a", "Ada", "3", 3L, 3L)

        assertEquals(listOf("a", "b"), history.conversationIds())
    }

    @Test
    fun `entries sharing a timestamp are distinguished by arrival sequence`() {
        val history = FlashNotificationConversationHistory()
        history.append("conv", "Ada", "first", 5_000L, 1L)
        history.append("conv", "Ada", "second", 5_000L, 2L)

        val entries = history.entries("conv")
        assertEquals(2, entries.size)
        assertEquals(listOf(5_000L, 5_000L), entries.map { it.timestampMs })
        assertEquals(listOf(1L, 2L), entries.map { it.arrivalSeq })
    }

    @Test
    fun `clear drops one conversation and clearAll drops every conversation`() {
        val history = FlashNotificationConversationHistory()
        history.append("a", "Ada", "1", 1L, 1L)
        history.append("b", "Ada", "2", 2L, 2L)

        history.clear("a")
        assertTrue(history.entries("a").isEmpty())
        assertEquals(listOf("b"), history.conversationIds())

        // Clearing an unknown conversation is a no-op rather than an error.
        history.clear("missing")
        assertEquals(listOf("b"), history.conversationIds())

        history.clearAll()
        assertTrue(history.conversationIds().isEmpty())
        assertTrue(history.entries("b").isEmpty())
    }

    @Test
    fun `entries snapshot does not change when the conversation grows`() {
        val history = FlashNotificationConversationHistory()
        history.append("conv", "Ada", "one", 1L, 1L)

        val snapshot = history.entries("conv")
        history.append("conv", "Bo", "two", 2L, 2L)

        assertEquals(1, snapshot.size)
        assertEquals(2, history.entries("conv").size)
    }
}
