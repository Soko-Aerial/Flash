package com.transfer.flash.core.network

import com.transfer.flash.core.network.mode.LinkCodec
import com.transfer.flash.core.network.mode.LinkFrame
import com.transfer.flash.core.network.presence.PresenceCodec
import com.transfer.flash.core.network.presence.PresenceEndpoint
import com.transfer.flash.core.network.presence.PresenceEntry
import com.transfer.flash.core.network.presence.PresenceFrame
import com.transfer.flash.core.network.presence.PresenceReportState
import com.transfer.flash.core.network.tcp.LanProbeMessages
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The exact text of the connection lines: presence, link control and the LAN probe (docs/protocol.md). Installed apps
 * read these, so a changed letter breaks them. A deliberate change needs a version or an optional field, and an ADR.
 */
class NetworkTextGoldenTest {

    @Test
    fun `every presence line is written exactly like this and read back the same`() {
        val salt = "00112233445566778899aabbccddeeff"
        val lines = mapOf(
            PresenceFrame.Hello(share = true, salt = salt, refreshMs = 10_000L) to
                "FLASH_PRES v=1 t=hello share=1 salt=$salt r=10000",
            PresenceFrame.Hello(share = false, salt = null) to "FLASH_PRES v=1 t=hello share=0",
            PresenceFrame.Want(setOf("ffeeddccbbaa9988", "0011223344556677")) to
                "FLASH_PRES v=1 t=want h=0011223344556677,ffeeddccbbaa9988",
            PresenceFrame.Report(
                full = true,
                entries = listOf(
                    PresenceEntry("dev-a", 1_500L, PresenceReportState.Connected, 1, PresenceEndpoint("192.168.1.9", 45_821)),
                    PresenceEntry("dev-b", 0L, PresenceReportState.Seen, 2),
                ),
            ) to "FLASH_PRES v=1 t=digest e=dev-a|1500|c|1|192.168.1.9:45821;dev-b|0|s|2|",
            PresenceFrame.Report(full = false, entries = listOf(PresenceEntry("dev-a", 0L, PresenceReportState.Gone, 1))) to
                "FLASH_PRES v=1 t=delta e=dev-a|0|x|1|",
        )
        for ((frame, line) in lines) {
            assertEquals(line, PresenceCodec.encode(frame))
            assertEquals(frame, PresenceCodec.decode(line))
        }
    }

    @Test
    fun `every link line is written exactly like this and read back the same`() {
        val lines = mapOf(
            LinkFrame.Park to "FLASH_LINK v=1 t=park",
            LinkFrame.ParkOk to "FLASH_LINK v=1 t=park-ok",
            LinkFrame.Keep to "FLASH_LINK v=1 t=keep",
        )
        assertEquals(LinkFrame.entries.toSet(), lines.keys)
        for ((frame, line) in lines) {
            assertEquals(line, LinkCodec.encode(frame))
            assertEquals(frame, LinkCodec.decode(line))
        }
    }

    @Test
    fun `every probe line is written exactly like this`() {
        val who = "version=1 deviceId=dev-a name=Ama%20%25"
        assertEquals("FLASH_HELLO $who", LanProbeMessages.hello(1, "dev-a", "Ama %"))
        assertEquals("FLASH_OK $who", LanProbeMessages.ok(1, "dev-a", "Ama %"))
        assertEquals("FLASH_DISCONNECT $who", LanProbeMessages.disconnect(1, "dev-a", "Ama %"))
        assertEquals("FLASH_PING $who", LanProbeMessages.ping(1, "dev-a", "Ama %"))
        assertEquals("FLASH_PONG $who", LanProbeMessages.pong(1, "dev-a", "Ama %"))
        assertEquals("FLASH_ACK $who frameId=f1", LanProbeMessages.ack(1, "dev-a", "Ama %", "f1"))
        assertEquals("FLASH_DATA $who frameId=f1", LanProbeMessages.data(1, "dev-a", "Ama %", "f1"))
        assertEquals("Ama %", LanProbeMessages.parseHello("FLASH_HELLO $who")?.friendlyName)
        assertEquals("f1", LanProbeMessages.parseData("FLASH_DATA $who frameId=f1")?.frameId)
    }
}
