@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.protocol

import com.transfer.flash.core.enterprise.files.HubFileTicket
import com.transfer.flash.core.security.enterprise.HubFileKey
import kotlin.test.Test
import kotlin.test.assertEquals

/** The exact text of the message that carries a hub file's ticket. A change here is a protocol change: see [GroupTextGoldenTest]. */
class HubFileTextGoldenTest {

    @Test
    fun aHubFileTicketIsWrittenExactlyLikeThisAndReadBackTheSame() {
        val ticket = HubFileTicket(
            fileId = "0123456789abcdef0123456789abcdef", key = HubFileKey.decode("hfk1.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJw==")!!, cipherSha256 = "ab".repeat(32),
            plainBytes = 3_000_000L, cipherChunkBytes = 1_048_576, chunkCount = 3, expiresAtMs = 9L,
        )
        val direct = HubFileFrame("m1", "dev-a", "Ada L", 5L, ticket, "a b.pdf", "application/pdf", "")
        val line = "FLASH_HUBFILE v=1 localId=m1 senderId=dev-a senderName=Ada%20L sentAt=5 fileId=0123456789abcdef0123456789abcdef " +
            "key=hfk1.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJw%3D%3D sha256=${"ab".repeat(32)} size=3000000 chunkBytes=1048576 chunks=3 " +
            "expiresAt=9 name=a%20b.pdf mime=application/pdf meta="
        for ((frame, text) in listOf(direct to line, direct.copy(groupId = "g2-x", groupSig = "U0lH") to "$line groupId=g2-x groupSig=U0lH")) {
            assertEquals(text, HubFileFrameCodec.encode(frame))
            // The key has no equality of its own, so the frame is compared by what it writes.
            val back = (HubFileFrameCodec.decode(text) as HubFileFrameCodec.Result.Frame).frame
            assertEquals(text, HubFileFrameCodec.encode(back))
        }
    }
}
