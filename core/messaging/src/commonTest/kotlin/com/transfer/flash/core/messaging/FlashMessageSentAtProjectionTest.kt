package com.transfer.flash.core.messaging

import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Task 7d (part two): `FlashMessageUi.sentAtMs` is what lets the chat list fold an album; it must come
 * from the stored entity (never from the formatted label), and it must stay optional for every other
 * producer.
 */
class FlashMessageSentAtProjectionTest {

    private fun projector(): IncrementalConversationProjector = IncrementalConversationProjector(
        localDeviceId = "self",
        computeInitials = { it.take(2).uppercase() },
        formatTime = { "12:00" },
        mapStatus = { FlashMessageStatus.Sent },
        applyCallEvent = { msg, _ -> msg },
        resolveAttachmentProgress = { entity, map -> entity.attachmentTransferId?.let { map[it] } },
        applyAttachmentWithLive = { msg, _, _ -> msg },
        decodeReactions = { emptyList() },
        memberNameOf = { null },
    )

    private fun entity(id: String, sentAt: Long): MessageEntity = MessageEntity(
        localId = id,
        conversationId = "c1",
        senderId = "peer",
        senderName = "Alice",
        text = "",
        sentAt = sentAt,
        status = "SENT",
    )

    @Test
    fun `the projector carries the entity send time onto the message`() {
        val projector = projector()
        // Newest first, as the paging query returns them.
        val base = projector.projectBase(
            entitiesNewestFirst = listOf(entity("m2", 2_000L), entity("m1", 1_000L)),
            nowMs = 1_500_000L,
        )

        assertEquals(1_000L, base.baseMessages[0].sentAtMs)
        assertEquals(2_000L, base.baseMessages[1].sentAtMs)

        // Overlays reuse the base instance, so the time survives a reaction/progress tick unchanged.
        val projected = projector.applyOverlays(
            base = base,
            progressByTransfer = emptyMap(),
            reactionRows = emptyList(),
            deliveryCounts = emptyList(),
            radioNotes = emptyMap(),
        )
        assertEquals(1_000L, projected.messages[0].sentAtMs)
        assertEquals(2_000L, projected.messages[1].sentAtMs)
    }

    @Test
    fun `a message built without a send time reports unknown`() {
        val message = FlashMessageUi(
            id = "m1",
            senderName = "Alice",
            senderInitials = "AL",
            timeLabel = "12:00",
            text = "",
            isMine = false,
        )

        assertEquals(0L, message.sentAtMs)
    }
}
