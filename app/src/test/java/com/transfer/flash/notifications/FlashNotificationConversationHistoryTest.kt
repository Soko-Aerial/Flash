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
    fun `identical consecutive message is collapsed because the callback carries no message id`() {
        val history = FlashNotificationConversationHistory()

        assertTrue(history.append("conv", "Ada", "hello", 1_000L, 1L))
        // Same sender + same body = the duplicate the wire cannot distinguish, so it is dropped.
        assertFalse(history.append("conv", "Ada", "hello", 2_000L, 2L))
        assertEquals(1, history.entries("conv").size)

        // Still one entry when the body differs.
        assertTrue(history.append("conv", "Ada", "hello there", 3_000L, 3L))
        assertEquals(listOf("hello", "hello there"), history.entries("conv").map { it.body })

        // A repeat that is not adjacent is a real message.
        assertTrue(history.append("conv", "Ada", "hello", 4_000L, 4L))
        assertEquals(3, history.entries("conv").size)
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
