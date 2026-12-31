package com.transfer.flash.core.calling

import com.transfer.flash.core.calling.protocol.CallFrameCodec
import com.transfer.flash.core.calling.protocol.CallWireFrame
import com.transfer.flash.core.calling.protocol.VideoDenyReason
import com.transfer.flash.core.calling.model.FlashCallReactionKind
import com.transfer.flash.core.common.perf.FlashNetworkBand
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The exact text of every `FLASH_CALL` line (docs/protocol.md, calls). Devices of different ages call each other, so a
 * changed letter here breaks calls with every app already installed. A deliberate change needs a new optional field or a
 * feature name in the greeting, an ADR, and then a new line here; the old lines must go on decoding.
 */
class CallFrameGoldenTest {

    private val lines: Map<CallWireFrame, String> = mapOf(
        CallWireFrame.Invite("c1", "dev-a", "Ama = 100%", video = true) to
            "FLASH_CALL action=invite callId=c1 from=dev-a name=Ama%20%3D%20100%25 video=true",
        CallWireFrame.Accept("c1", "dev-a") to "FLASH_CALL action=accept callId=c1 from=dev-a",
        CallWireFrame.Decline("c1", "dev-a") to "FLASH_CALL action=decline callId=c1 from=dev-a",
        CallWireFrame.Hangup("c1", "dev-a") to "FLASH_CALL action=hangup callId=c1 from=dev-a",
        CallWireFrame.Offer("c1", "dev-a", "v=0\r\n") to "FLASH_CALL action=offer callId=c1 from=dev-a sdp=dj0wDQo%3D",
        CallWireFrame.Answer("c1", "dev-a", "v=0\r\n") to "FLASH_CALL action=answer callId=c1 from=dev-a sdp=dj0wDQo%3D",
        CallWireFrame.IceCandidate("c1", "dev-a", "0", 1, "candidate:1 1 udp") to
            "FLASH_CALL action=ice callId=c1 from=dev-a mid=0 index=1 candidate=candidate:1%201%20udp",
        CallWireFrame.GroupInvite("c1", "dev-a", "g1", "Ama", video = false) to
            "FLASH_CALL action=ginvite callId=c1 groupId=g1 from=dev-a name=Ama video=false",
        CallWireFrame.GroupInvite(
            "c1", "dev-a", "g1", "Ama", video = true, members = listOf("dev-a", "dev-b"), band = FlashNetworkBand.WIFI_5GHZ,
            videoRequests = true, sfu = true,
        ) to "FLASH_CALL action=ginvite callId=c1 groupId=g1 from=dev-a name=Ama video=true members=dev-a,dev-b " +
            "band=5g vr=1 sfu=1",
        CallWireFrame.GroupAccept("c1", "dev-a", "g1") to "FLASH_CALL action=gaccept callId=c1 groupId=g1 from=dev-a",
        CallWireFrame.GroupDecline("c1", "dev-a", "g1") to "FLASH_CALL action=gdecline callId=c1 groupId=g1 from=dev-a",
        CallWireFrame.GroupFull("c1", "dev-a", "g1", 8) to "FLASH_CALL action=gfull callId=c1 groupId=g1 from=dev-a max=8",
        CallWireFrame.GroupJoin("c1", "dev-a", "g1", "Ama", videoRequests = true) to
            "FLASH_CALL action=gjoin callId=c1 groupId=g1 from=dev-a name=Ama vr=1",
        CallWireFrame.GroupHangup("c1", "dev-a", "g1") to "FLASH_CALL action=ghangup callId=c1 groupId=g1 from=dev-a",
        CallWireFrame.GroupPresence("c1", "dev-a", "g1", "Ama", video = true, participantCount = 3, videoFree = 2) to
            "FLASH_CALL action=gpresence callId=c1 groupId=g1 from=dev-a name=Ama video=true count=3 vfree=2",
        CallWireFrame.VideoRequest("c1", "dev-a", 7L, 2, focus = true) to
            "FLASH_CALL action=vreq callId=c1 from=dev-a seq=7 q=2 focus=1",
        CallWireFrame.VideoGrant("c1", "dev-a", 7L, 2) to "FLASH_CALL action=vgrant callId=c1 from=dev-a seq=7 q=2",
        CallWireFrame.VideoDeny("c1", "dev-a", 7L, VideoDenyReason.SENDER_AT_CAPACITY) to
            "FLASH_CALL action=vdeny callId=c1 from=dev-a seq=7 reason=busy",
        CallWireFrame.VideoRelease("c1", "dev-a", 7L) to "FLASH_CALL action=vrel callId=c1 from=dev-a seq=7",
        CallWireFrame.GroupQuery("c1", "dev-a", "g1") to "FLASH_CALL action=gquery callId=c1 groupId=g1 from=dev-a",
        CallWireFrame.Status("c1", "dev-a", micOn = false, cameraOn = true) to
            "FLASH_CALL action=status callId=c1 from=dev-a mic=0 cam=1",
        CallWireFrame.Status(
            "c1", "dev-a", handRaised = true, receiveVideo = false, reaction = FlashCallReactionKind.LIKE,
            reactionSeq = 4L, videoUpgrade = true, sharing = true, shareStartedAt = 9L,
        ) to "FLASH_CALL action=status callId=c1 from=dev-a hand=1 rv=0 react=like " +
            "rseq=4 vu=1 ss=1 sst=9",
    )

    @Test
    fun `every call line is written exactly like this and read back the same`() {
        for ((frame, line) in lines) {
            assertEquals(line, CallFrameCodec.encode(frame))
            assertEquals(frame, CallFrameCodec.decode(line))
        }
    }

    @Test
    fun `every kind of call frame has a line here`() {
        val kinds = CallWireFrame::class.java.declaredClasses.filter { CallWireFrame::class.java.isAssignableFrom(it) }
        assertEquals(kinds.map { it.simpleName }.toSet(), lines.keys.map { it::class.java.simpleName }.toSet())
    }

    @Test
    fun `the words for a band, a reaction and a refusal do not change`() {
        assertEquals(BANDS, FlashNetworkBand.entries.joinToString { "${it.name}=${it.wire}" })
        assertEquals(REACTIONS, FlashCallReactionKind.entries.joinToString { "${it.name}=${it.wire}" })
        assertEquals("CAMERA_OFF=camera, SENDER_AT_CAPACITY=busy, THERMAL=thermal", VideoDenyReason.entries.joinToString { "${it.name}=${it.wire}" })
    }

    private companion object {
        const val BANDS = "ETHERNET=eth, WIFI_6GHZ=6g, WIFI_5GHZ=5g, WIFI_2_4GHZ=2g, UNKNOWN=unk"
        const val REACTIONS = "LIKE=like, LOVE=love, WOW=wow"
    }
}
