package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashReaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlashReactionLogicTest {

    private val sampleMessage = FlashMessageUi(
        id = "msg-1",
        senderName = "Alex",
        senderInitials = "A",
        timeLabel = "10:00 AM",
        text = "Hello Flash!",
        isMine = false,
        reactions = emptyList(),
    )

    @Test
    fun `toggle reaction adds new reaction to message without reactions`() {
        val initial = listOf(sampleMessage)
        val updated = toggleMessageReaction(initial, "msg-1", "❤️")

        assertEquals(1, updated[0].reactions.size)
        val reaction = updated[0].reactions[0]
        assertEquals("❤️", reaction.emoji)
        assertEquals(1, reaction.count)
        assertTrue(reaction.isSelfReacted)
    }

    @Test
    fun `toggle reaction increments count and sets selfReacted when peer reacted first`() {
        val messageWithPeerReaction = sampleMessage.copy(
            reactions = listOf(
                FlashReaction(emoji = "👍", count = 2, isSelfReacted = false),
            ),
        )
        val initial = listOf(messageWithPeerReaction)
        val updated = toggleMessageReaction(initial, "msg-1", "👍")

        assertEquals(1, updated[0].reactions.size)
        val reaction = updated[0].reactions[0]
        assertEquals("👍", reaction.emoji)
        assertEquals(3, reaction.count)
        assertTrue(reaction.isSelfReacted)
    }

    @Test
    fun `toggle reaction decrements count and unsets selfReacted when count greater than 1`() {
        val messageWithSelfReaction = sampleMessage.copy(
            reactions = listOf(
                FlashReaction(emoji = "🔥", count = 3, isSelfReacted = true),
            ),
        )
        val initial = listOf(messageWithSelfReaction)
        val updated = toggleMessageReaction(initial, "msg-1", "🔥")

        assertEquals(1, updated[0].reactions.size)
        val reaction = updated[0].reactions[0]
        assertEquals("🔥", reaction.emoji)
        assertEquals(2, reaction.count)
        assertFalse(reaction.isSelfReacted)
    }

    @Test
    fun `toggle reaction removes reaction completely when only self reacted`() {
        val messageWithSoloReaction = sampleMessage.copy(
            reactions = listOf(
                FlashReaction(emoji = "🎉", count = 1, isSelfReacted = true),
            ),
        )
        val initial = listOf(messageWithSoloReaction)
        val updated = toggleMessageReaction(initial, "msg-1", "🎉")

        assertTrue(updated[0].reactions.isEmpty())
    }

    @Test
    fun `toggle reaction preserves other reactions on the message`() {
        val messageWithMultiple = sampleMessage.copy(
            reactions = listOf(
                FlashReaction(emoji = "❤️", count = 2, isSelfReacted = false),
                FlashReaction(emoji = "👍", count = 1, isSelfReacted = true),
            ),
        )
        val initial = listOf(messageWithMultiple)
        // Untoggle thumbs up
        val updated = toggleMessageReaction(initial, "msg-1", "👍")

        assertEquals(1, updated[0].reactions.size)
        assertEquals("❤️", updated[0].reactions[0].emoji)
        assertEquals(2, updated[0].reactions[0].count)
    }

    @Test
    fun `toggle reaction only modifies target message and leaves other messages intact`() {
        val msg1 = sampleMessage.copy(id = "msg-1")
        val msg2 = sampleMessage.copy(id = "msg-2", text = "Second message")
        val initial = listOf(msg1, msg2)

        val updated = toggleMessageReaction(initial, "msg-1", "🚀")

        assertEquals(1, updated[0].reactions.size)
        assertEquals("🚀", updated[0].reactions[0].emoji)
        assertTrue(updated[1].reactions.isEmpty())
    }

    // F3 (review 2026-12-17): a toggle survives a reseed from a durable list that has not echoed it yet.
    @Test
    fun `a pending toggle survives a reseed and settles on the echo`() {
        val pending = FlashPendingReactions.record(emptyMap(), "msg-1", "❤️", selfReacted = true)
        val reseeded = listOf(sampleMessage.copy(timeLabel = "10:01 AM"), sampleMessage.copy(id = "msg-2"))

        val shown = FlashPendingReactions.apply(reseeded, pending)
        assertTrue(shown[0].reactions.single().isSelfReacted, "the local toggle is still on screen")
        assertEquals(pending, FlashPendingReactions.settle(reseeded, pending), "not echoed yet")

        val echoed = listOf(sampleMessage.copy(reactions = listOf(FlashReaction(emoji = "❤️", count = 1, isSelfReacted = true))))
        assertEquals(echoed, FlashPendingReactions.apply(echoed, pending), "applying an echoed toggle changes nothing")
        assertTrue(FlashPendingReactions.settle(echoed, pending).isEmpty())
        assertTrue(FlashPendingReactions.settle(emptyList(), pending).isEmpty(), "a deleted message drops its toggles")
    }
}
