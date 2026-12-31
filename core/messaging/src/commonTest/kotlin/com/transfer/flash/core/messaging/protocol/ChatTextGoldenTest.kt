package com.transfer.flash.core.messaging.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The exact text of every one-to-one chat line (docs/protocol.md). Installed apps read these, so a changed letter breaks
 * chats with them. A deliberate change needs an optional field or a feature name in the greeting, and an ADR.
 */
class ChatTextGoldenTest {

    @Test
    fun everyChatLineIsWrittenExactlyLikeThisAndReadBackTheSame() {
        val lines: Map<MessageWireFrame, String> = mapOf(
            MessageWireFrame.TextMessage("m1", "dev-b", "dev-a", "Ama", "1 + 1 = 2, 100%\nyes", 5L) to
                "FLASH_MSG localId=m1 conversationId=dev-b senderId=dev-a senderName=Ama sentAt=5 " +
                "text=1%20+%201%20%3D%202,%20100%25%0Ayes replyToId= replyToPreview=",
            MessageWireFrame.TextMessage("m2", "dev-b", "dev-a", "Ama", "ok", 6L, replyToId = "m1", replyToPreview = "1 +\n1") to
                "FLASH_MSG localId=m2 conversationId=dev-b senderId=dev-a senderName=Ama sentAt=6 text=ok replyToId=m1 replyToPreview=1%20+%0A1",
            MessageWireFrame.DeliveryReceipt("m1", "dev-b", "dev-b", 7L) to
                "FLASH_RCPT messageId=m1 conversationId=dev-b memberId=dev-b deliveredAt=7",
            MessageWireFrame.ReadReceipt("dev-b", "dev-b", "m1", 8L) to
                "FLASH_READ conversationId=dev-b memberId=dev-b upToMessageId=m1 readAt=8",
            MessageWireFrame.ReactionFrame("m1", "dev-b", "dev-b", "👍", isAdded = true) to
                "FLASH_REACT messageId=m1 conversationId=dev-b memberId=dev-b emoji=👍 isAdded=true",
            MessageWireFrame.TypingFrame("dev-b", "dev-a", "Ama", isTyping = true, timestampMs = 9L) to
                "FLASH_TYPING conversationId=dev-b memberId=dev-a memberName=Ama isTyping=true timestampMs=9",
        )
        for ((frame, line) in lines) {
            assertEquals(line, ChatTextFrameCodec.encode(frame))
            assertEquals(ChatTextFrameCodec.DecodeResult.Frame(frame), ChatTextFrameCodec.decode(line, nowMs = 0L, transportPeerId = "x"))
        }
    }

    /** A name goes into lists and log lines, so a line break in it stays written out (ERROR-1179). */
    @Test
    fun onlyWhatAPersonWroteGetsItsLineBreaksBack() {
        val line = "FLASH_MSG localId=m%0A1 conversationId=c senderId=a senderName=Ama%0AAdmin sentAt=5 text=a%0Ab%09c%0D%00%1B replyToId= replyToPreview="
        val back = (ChatTextFrameCodec.decode(line, 0L, "x") as ChatTextFrameCodec.DecodeResult.Frame).frame as MessageWireFrame.TextMessage
        assertEquals("a\nb\tc\r%00%1B", back.text)
        assertEquals("Ama%0AAdmin", back.senderName)
        assertEquals("m%0A1", back.localId)
    }

    @Test
    fun aDeleteForEveryoneIsWrittenExactlyLikeThisAndReadBackTheSame() {
        val frame = MessageWireFrame.DeleteForEveryone("m1", "dev-b", "dev-a")
        val line = "FLASH_DACT action=delete messageId=m1 conversationId=dev-b from=dev-a"
        assertEquals(line, DirectMessageActionCodec.encode(frame))
        assertEquals(frame, DirectMessageActionCodec.decode(line))
    }

    @Test
    fun aChatLookIsWrittenExactlyLikeThisAndReadBackTheSame() {
        val id = "lk1-" + "0a".repeat(24)
        val frame = MessageWireFrame.Look(id, "custom", "AABBCC", null)
        assertEquals("FLASH_LOOK 1|$id|custom|AABBCC|-", FlashLookCodec.encode(frame))
        assertEquals(frame, FlashLookCodec.decode("FLASH_LOOK 1|$id|custom|AABBCC|-"))
    }
}
