package com.transfer.flash.core.ptt.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The exact text of every push-to-talk line (docs/protocol.md). Installed apps read these, so a changed letter breaks
 * them. A deliberate change needs an optional field or a new action, and an ADR; the lines here must go on decoding.
 */
class PttTextGoldenTest {

    private val session: Map<PttSessionFrame, String> = mapOf(
        PttSessionFrame.Start("s1", "dev-a", "Ama = 1", 5L, 16_000, 20) to
            "FLASH_PTSS action=start sessionId=s1 from=dev-a name=Ama%20%3D%201 sentAt=5 rate=16000 pms=20",
        PttSessionFrame.Stop("s1", "dev-a", 6L) to "FLASH_PTSS action=stop sessionId=s1 from=dev-a sentAt=6",
        PttSessionFrame.Leave("s1", "dev-a", 6L) to "FLASH_PTSS action=leave sessionId=s1 from=dev-a sentAt=6",
        PttSessionFrame.Heartbeat("s1", "dev-a", 3L, 7L, rttMs = null) to "FLASH_PTSS action=hb sessionId=s1 from=dev-a seq=3 sentAt=7",
        PttSessionFrame.Heartbeat("s1", "dev-a", 3L, 7L, rttMs = 12L) to
            "FLASH_PTSS action=hb sessionId=s1 from=dev-a seq=3 sentAt=7 rtt=12",
        PttSessionFrame.HeartbeatAck("s1", "dev-a", 3L, 7L) to "FLASH_PTSS action=hb-ack sessionId=s1 from=dev-a seq=3 sentAt=7",
    )

    @Test
    fun `every session line is written exactly like this and read back the same`() {
        for ((frame, line) in session) {
            assertEquals(line, PttSessionCodec.encode(frame))
            assertEquals(frame, PttSessionCodec.decode(line))
        }
    }

    @Test
    fun `a ping is written exactly like this and read back the same`() {
        val frame = PttPingFrame(eventId = "e1", from = "dev-a", senderName = "Ama", sentAt = 5L)
        val line = "FLASH_PTT action=ping eventId=e1 from=dev-a senderName=Ama sentAt=5"
        assertEquals(line, PttFrameCodec.encode(frame))
        assertEquals(frame, PttFrameCodec.decode(line))
    }
}
