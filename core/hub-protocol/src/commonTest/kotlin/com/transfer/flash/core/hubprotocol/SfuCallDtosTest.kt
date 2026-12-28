@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.hubprotocol

import com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto
import com.transfer.flash.core.hubprotocol.rest.HubInfo
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.SfuLeaveRequest
import com.transfer.flash.core.hubprotocol.rest.SfuLeaveResponse
import com.transfer.flash.core.hubprotocol.rest.SfuPublishRequest
import com.transfer.flash.core.hubprotocol.rest.SfuPublishResponse
import com.transfer.flash.core.hubprotocol.rest.SfuPublishTrackSpecDto
import com.transfer.flash.core.hubprotocol.rest.SfuPublishedTrackInfoDto
import com.transfer.flash.core.hubprotocol.rest.SfuRenegotiateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuRenegotiateResponse
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateResponse
import com.transfer.flash.core.hubprotocol.rest.SfuSessionDescriptionDto
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeResponse
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeTrackSpecDto
import com.transfer.flash.core.hubprotocol.rest.SfuTrackResultDto
import com.transfer.flash.core.hubprotocol.rest.SfuUnsubscribeRequest
import com.transfer.flash.core.hubprotocol.rest.SfuUnsubscribeResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SfuCallDtosTest {

    @Test
    fun allSfuDtosRoundTripCleanly() {
        val createReq = SfuSessionCreateRequest(groupId = "grp-1", generation = 2, video = true)
        assertEquals(createReq, HubRestCodec.decode<SfuSessionCreateRequest>(HubRestCodec.encode(createReq)))

        val createResp = SfuSessionCreateResponse(
            callId = "call-1234",
            cfSessionId = "cf-sess-abc",
            generation = 2,
            publishedTracks = listOf(SfuPublishedTrackInfoDto("dev-a", "audio", 1)),
        )
        assertEquals(createResp, HubRestCodec.decode<SfuSessionCreateResponse>(HubRestCodec.encode(createResp)))

        val pubReq = SfuPublishRequest(
            generation = 2,
            sessionDescription = SfuSessionDescriptionDto("offer", "v=0\r\n"),
            tracks = listOf(SfuPublishTrackSpecDto("0", "audio"), SfuPublishTrackSpecDto("1", "video")),
        )
        assertEquals(pubReq, HubRestCodec.decode<SfuPublishRequest>(HubRestCodec.encode(pubReq)))

        val pubResp = SfuPublishResponse(
            generation = 2,
            sessionDescription = SfuSessionDescriptionDto("answer", "v=0\r\n"),
            requiresImmediateRenegotiation = false,
            tracks = listOf(
                SfuTrackResultDto(mid = "0", kind = "audio", trackName = "call1234-dev12345-audio-2"),
                SfuTrackResultDto(mid = "1", kind = "video", errorCode = "invalid_track", errorDescription = "bad mid"),
            ),
        )
        val pubDecoded = HubRestCodec.decode<SfuPublishResponse>(HubRestCodec.encode(pubResp))
        assertEquals(pubResp, pubDecoded)
        assertTrue(pubDecoded.tracks[0].ok)
        assertFalse(pubDecoded.tracks[1].ok)

        val subReq = SfuSubscribeRequest(
            generation = 2,
            tracks = listOf(SfuSubscribeTrackSpecDto("dev-b", "video")),
        )
        assertEquals(subReq, HubRestCodec.decode<SfuSubscribeRequest>(HubRestCodec.encode(subReq)))

        val subResp = SfuSubscribeResponse(
            generation = 2,
            sessionDescription = SfuSessionDescriptionDto("offer", "v=0\r\n"),
            requiresImmediateRenegotiation = true,
            tracks = listOf(SfuTrackResultDto(mid = "2", kind = "video", trackName = "t1", publisherDeviceId = "dev-b")),
        )
        assertEquals(subResp, HubRestCodec.decode<SfuSubscribeResponse>(HubRestCodec.encode(subResp)))

        val renegReq = SfuRenegotiateRequest(2, SfuSessionDescriptionDto("answer", "v=0\r\n"))
        assertEquals(renegReq, HubRestCodec.decode<SfuRenegotiateRequest>(HubRestCodec.encode(renegReq)))
        val renegResp = SfuRenegotiateResponse(ok = true, generation = 2)
        assertEquals(renegResp, HubRestCodec.decode<SfuRenegotiateResponse>(HubRestCodec.encode(renegResp)))

        val unsubReq = SfuUnsubscribeRequest(generation = 2, mids = listOf("2", "3"), force = true)
        assertEquals(unsubReq, HubRestCodec.decode<SfuUnsubscribeRequest>(HubRestCodec.encode(unsubReq)))
        val unsubResp = SfuUnsubscribeResponse(generation = 2, tracks = listOf(SfuTrackResultDto(mid = "2")))
        assertEquals(unsubResp, HubRestCodec.decode<SfuUnsubscribeResponse>(HubRestCodec.encode(unsubResp)))

        val leaveReq = SfuLeaveRequest(generation = 2)
        assertEquals(leaveReq, HubRestCodec.decode<SfuLeaveRequest>(HubRestCodec.encode(leaveReq)))
        val leaveResp = SfuLeaveResponse(ok = true, closedTracks = 3)
        assertEquals(leaveResp, HubRestCodec.decode<SfuLeaveResponse>(HubRestCodec.encode(leaveResp)))
    }

    @Test
    fun legacyHubInfoAndIceConfigDefaultSfuSupportedFalse() {
        val oldIce = HubRestCodec.decode<HubIceConfigDto>("""{"offLanCallingSupported":true,"mediaPolicy":"RELAY_ONLY","ttlSeconds":600,"iceServers":[]}""")
        assertFalse(oldIce.sfuSupported)

        val oldHub = HubRestCodec.decode<HubInfo>("""{"serverId":"srv-1","name":"Test"}""")
        assertFalse(oldHub.sfuSupported)
    }

    @Test
    fun malformedPayloadsFailCleanly() {
        assertNull(HubRestCodec.decodeOrNull<SfuPublishRequest>("""{"generation":1}"""))
        assertNull(HubRestCodec.decodeOrNull<SfuSubscribeRequest>("""not-json"""))
        assertNull(HubRestCodec.decodeOrNull<SfuRenegotiateRequest>("""{"sessionDescription":"wrong-type"}"""))
    }

    @Test
    fun sfuContractPathsAndConstantsArePinned() {
        assertEquals("sfu1", HubContract.FEATURE_CALL_SFU)
        assertEquals(65_536, HubContract.MAX_SFU_SDP_BYTES)
        assertEquals(4, HubContract.MAX_SFU_PUBLISHED_TRACKS)
        assertEquals("/api/v1/calls/c1/sfu/session", HubContract.pathCallSfuSession("c1"))
        assertEquals("/api/v1/calls/c1/sfu/publish", HubContract.pathCallSfuPublish("c1"))
        assertEquals("/api/v1/calls/c1/sfu/subscribe", HubContract.pathCallSfuSubscribe("c1"))
        assertEquals("/api/v1/calls/c1/sfu/renegotiate", HubContract.pathCallSfuRenegotiate("c1"))
        assertEquals("/api/v1/calls/c1/sfu/unsubscribe", HubContract.pathCallSfuUnsubscribe("c1"))
        assertEquals("/api/v1/calls/c1/sfu/leave", HubContract.pathCallSfuLeave("c1"))
    }

    // SCH-07 (review 2026-12-17): a call id is one path segment; anything that would reach another endpoint is refused.
    @Test
    fun sfuPathHelpersRefuseAnIdThatLeavesItsSegment() {
        assertEquals("${HubContract.PATH_CALLS}/call-1/sfu/publish", HubContract.pathCallSfuPublish("call-1"))
        for (hostile in listOf("", " ", ".", "..", "a/b", "../admin", "x?y=1", "x#y", "x%2F", "x\\y", "a".repeat(HubContract.MAX_ID_LENGTH + 1))) {
            assertFailsWith<IllegalArgumentException>(hostile) { HubContract.pathCallSfuLeave(hostile) }
        }
    }
}
