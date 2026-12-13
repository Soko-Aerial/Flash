package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashReaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlashQuickReactionTest {

    private fun message(
        id: String = "m1",
        reactions: List<FlashReaction> = emptyList(),
        status: FlashMessageStatus? = FlashMessageStatus.Delivered,
    ) = FlashMessageUi(
        id = id,
        senderName = "Alice",
        senderInitials = "A",
        timeLabel = "12:00",
        text = "hello",
        isMine = false,
        reactions = reactions,
        deliveryStatus = status,
    )

    @Test
    fun `default quick reaction is thumbs up and gating disables pending failed selection and disallowed`() {
        assertEquals("\uD83D\uDC4D", FlashQuickReaction.EMOJI)
        assertEquals("React with \uD83D\uDC4D", FlashQuickReaction.SEMANTICS_LABEL)

        val allowedStatuses = listOf(null, FlashMessageStatus.Sent, FlashMessageStatus.Delivered, FlashMessageStatus.Read)
        for (status in allowedStatuses) {
            assertTrue(FlashQuickReaction.canQuickReact(inSelectionMode = false, reactionsAllowed = true, deliveryStatus = status))
            assertFalse(FlashQuickReaction.canQuickReact(inSelectionMode = true, reactionsAllowed = true, deliveryStatus = status))
            assertFalse(FlashQuickReaction.canQuickReact(inSelectionMode = false, reactionsAllowed = false, deliveryStatus = status))
        }

        for (blockedStatus in listOf(FlashMessageStatus.Pending, FlashMessageStatus.Failed)) {
            assertFalse(FlashQuickReaction.canQuickReact(inSelectionMode = false, reactionsAllowed = true, deliveryStatus = blockedStatus))
            assertFalse(FlashQuickReaction.canQuickReact(inSelectionMode = true, reactionsAllowed = true, deliveryStatus = blockedStatus))
        }
    }

    @Test
    fun `quick reaction toggle preserves existing different emoji reactions per D6 multi-reaction rule`() {
        val initial = listOf(
            message(
                id = "m1",
                reactions = listOf(FlashReaction(emoji = "❤️", count = 1, isSelfReacted = true)),
            ),
        )

        val added = toggleMessageReaction(initial, "m1", FlashQuickReaction.EMOJI)
        assertEquals(
            listOf(
                FlashReaction(emoji = "❤️", count = 1, isSelfReacted = true),
                FlashReaction(emoji = FlashQuickReaction.EMOJI, count = 1, isSelfReacted = true),
            ),
            added.single().reactions,
        )

        val removed = toggleMessageReaction(added, "m1", FlashQuickReaction.EMOJI)
        assertEquals(
            listOf(FlashReaction(emoji = "❤️", count = 1, isSelfReacted = true)),
            removed.single().reactions,
        )
    }

    @Test
    fun `quick reaction toggle decrements shared reaction without deleting others counts`() {
        val initial = listOf(
            message(
                id = "m1",
                reactions = listOf(FlashReaction(emoji = FlashQuickReaction.EMOJI, count = 2, isSelfReacted = false)),
            ),
        )

        val plusOne = toggleMessageReaction(initial, "m1", FlashQuickReaction.EMOJI)
        assertEquals(
            listOf(FlashReaction(emoji = FlashQuickReaction.EMOJI, count = 3, isSelfReacted = true)),
            plusOne.single().reactions,
        )

        val reverted = toggleMessageReaction(plusOne, "m1", FlashQuickReaction.EMOJI)
        assertEquals(
            listOf(FlashReaction(emoji = FlashQuickReaction.EMOJI, count = 2, isSelfReacted = false)),
            reverted.single().reactions,
        )
    }

    @Test
    fun disabledNeverArmsEvenOnDeliveredMessages() {
        for (status in FlashMessageStatus.entries + null) {
            assertFalse(FlashQuickReaction.canQuickReact(false, true, status, doubleTapEnabled = false))
        }
        assertTrue(FlashQuickReaction.canQuickReact(false, true, FlashMessageStatus.Delivered, doubleTapEnabled = true))
    }
}
