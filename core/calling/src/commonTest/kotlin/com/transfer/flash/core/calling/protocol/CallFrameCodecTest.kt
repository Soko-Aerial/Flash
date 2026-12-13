package com.transfer.flash.core.calling.protocol

import com.transfer.flash.core.calling.model.FlashCallReactionKind
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.perf.FlashNetworkBand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(FlashInternalApi::class)
class CallFrameCodecTest {

    private val callId = "0199c0de-1111-4222-8333-444455556666"
    private val from = "device-uuid-7777"

    @Test
    fun invite_round_trip() {
        val frame = CallWireFrame.Invite(
            callId = callId,
            from = from,
            callerName = "Alice's Phone (5G)",
            video = true,
        )
        assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
    }

    @Test
    fun accept_round_trip() {
        val frame = CallWireFrame.Accept(callId = callId, from = from)
        assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
    }

    @Test
    fun decline_round_trip() {
        val frame = CallWireFrame.Decline(callId = callId, from = from)
        assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
    }

    @Test
    fun hangup_round_trip() {
        val frame = CallWireFrame.Hangup(callId = callId, from = from)
        assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
    }

    @Test
    fun offer_round_trip_with_sdp_special_characters() {
        // Real SDP contains spaces, '=' and '%' — all must survive the round trip.
        // Note: the framing layer trims the frame, so trailing CRLF is lost (harmless
        // for libwebrtc — documented in CallFrameCodec).
        val sdp = "v=0\r\no=- 123 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\na=group:BUNDLE 0 1"
        val frame = CallWireFrame.Offer(callId = callId, from = from, sdp = sdp)
        val decoded = CallFrameCodec.decode(CallFrameCodec.encode(frame))
        assertEquals(frame, decoded)
        assertTrue(CallFrameCodec.encode(frame).startsWith("FLASH_CALL "))
    }

    @Test
    fun answer_round_trip_with_sdp_special_characters() {
        val sdp = "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2"
        val frame = CallWireFrame.Answer(callId = callId, from = from, sdp = sdp)
        assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
    }

    @Test
    fun ice_candidate_round_trip() {
        val frame = CallWireFrame.IceCandidate(
            callId = callId,
            from = from,
            sdpMid = "0",
            sdpMLineIndex = 0,
            candidate = "candidate:1 1 UDP 2122252543 192.168.1.42 54321 typ host",
        )
        assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
    }

    @Test
    fun ice_candidate_with_null_mid_round_trip() {
        val frame = CallWireFrame.IceCandidate(
            callId = callId,
            from = from,
            sdpMid = null,
            sdpMLineIndex = 1,
            candidate = "candidate:2 1 UDP 2122252543 192.168.1.42 54322 typ host",
        )
        assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
    }

    @Test
    fun decode_returns_null_for_non_call_frame() {
        assertNull(CallFrameCodec.decode("FLASH_MSG from=abc body=hello"))
    }

    @Test
    fun decode_returns_null_for_unknown_action() {
        val line = "FLASH_CALL action=futureaction callId=$callId from=$from"
        assertNull(CallFrameCodec.decode(line))
    }

    @Test
    fun decode_invite_defaults_missing_optional_fields() {
        // Forward compatibility: old/foreign senders may omit name/video.
        val line = "FLASH_CALL action=invite callId=$callId from=$from"
        assertEquals(
            CallWireFrame.Invite(callId = callId, from = from, callerName = "Peer", video = false),
            CallFrameCodec.decode(line),
        )
    }

    @Test
    fun decode_returns_null_when_required_fields_missing() {
        assertNull(CallFrameCodec.decode("FLASH_CALL action=invite from=$from"))
        assertNull(CallFrameCodec.decode("FLASH_CALL action=offer callId=$callId from=$from"))
    }

        @Test
        fun offer_sdp_round_trip_byte_for_byte() {
            // Real SDP with CRLF, spaces, equals — must survive base64 encode/decode.
            val sdp = "v=0\r\no=- 123 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\na=group:BUNDLE 0 1"
            val frame = CallWireFrame.Offer(callId = callId, from = from, sdp = sdp)
            val encoded = CallFrameCodec.encode(frame)
            // Verify the wire format has base64 (not raw SDP).
            assertTrue(encoded.contains("sdp="), "encoded should contain sdp field: $encoded")
            assertTrue(!encoded.contains("v=0"), "encoded should NOT contain 'v=0'")
            // Decode and verify full byte-for-byte match.
            val decoded = CallFrameCodec.decode(encoded) as CallWireFrame.Offer
            assertEquals(frame, decoded)
            assertEquals(sdp, decoded.sdp)
        }

        @Test
        fun answer_sdp_round_trip_byte_for_byte() {
            val sdp = "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2"
            val frame = CallWireFrame.Answer(callId = callId, from = from, sdp = sdp)
            val encoded = CallFrameCodec.encode(frame)
            assertTrue(encoded.contains("sdp="))
            assertTrue(!encoded.contains("m=audio"), "encoded should NOT contain raw SDP")
            val decoded = CallFrameCodec.decode(encoded) as CallWireFrame.Answer
            assertEquals(frame, decoded)
            assertEquals(sdp, decoded.sdp)
        }

        @Test
        fun decode_legacy_raw_sdp_fallback() {
            // Peers on old builds send raw SDP (not base64) — decodeSdp must fall back.
                    // Note: %0d/%0a are NOT in the Flash escape set, so they pass through raw.
                    val raw = "FLASH_CALL action=offer callId=$callId from=$from sdp=v=0%0d%0ao=-%20123%202%20IN%20IP4%20127.0.0.1"
                    val decoded = CallFrameCodec.decode(raw) as CallWireFrame.Offer
                    assertEquals(decoded.sdp, "v=0%0d%0ao=- 123 2 IN IP4 127.0.0.1")
        }

        @Test
        fun group_invite_round_trip() {
            val frame = CallWireFrame.GroupInvite(
                callId = callId,
                from = from,
                groupId = "group-123",
                callerName = "Alice",
                video = true,
            )
            assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
        }

        @Test
        fun group_accept_round_trip() {
            val frame = CallWireFrame.GroupAccept(callId = callId, from = from, groupId = "group-123")
            assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
        }

        @Test
        fun group_decline_round_trip() {
            val frame = CallWireFrame.GroupDecline(callId = callId, from = from, groupId = "group-123")
            assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
        }

        @Test
        fun group_join_round_trip() {
            val frame = CallWireFrame.GroupJoin(callId = callId, from = from, groupId = "group-123", participantName = "Bob")
            assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
        }

        @Test
        fun group_hangup_round_trip() {
            val frame = CallWireFrame.GroupHangup(callId = callId, from = from, groupId = "group-123")
            assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
        }

        @Test
        fun group_presence_round_trip() {
            val frame = CallWireFrame.GroupPresence(
                callId = callId,
                from = from,
                groupId = "group-123",
                callerName = "Alice",
                video = true,
                participantCount = 3,
            )
            assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
        }

        @Test
        fun group_frames_carry_the_network_band() {
            val presence = CallWireFrame.GroupPresence(
                callId = callId, from = from, groupId = "group-123", callerName = "Alice", video = true,
                band = FlashNetworkBand.WIFI_5GHZ,
            )
            assertEquals(presence, CallFrameCodec.decode(CallFrameCodec.encode(presence)))
            val join = CallWireFrame.GroupJoin(callId = callId, from = from, groupId = "group-123", participantName = "Bob", band = FlashNetworkBand.ETHERNET)
            assertEquals(join, CallFrameCodec.decode(CallFrameCodec.encode(join)))
            // An old client sends no band (null); a newer band this build does not know reads as UNKNOWN.
            val accept = CallWireFrame.GroupAccept(callId = callId, from = from, groupId = "group-123")
            assertTrue("band=" !in CallFrameCodec.encode(accept))
            assertNull((CallFrameCodec.decode(CallFrameCodec.encode(accept)) as CallWireFrame.GroupAccept).band)
            val future = CallFrameCodec.encode(accept.copy(band = FlashNetworkBand.WIFI_2_4GHZ)).replace("band=2g", "band=60g")
            assertEquals(FlashNetworkBand.UNKNOWN, (CallFrameCodec.decode(future) as CallWireFrame.GroupAccept).band)
        }

        @Test
        fun video_request_frames_round_trip() {
            val frames = listOf(
                CallWireFrame.VideoRequest(callId = callId, from = from, seq = 1_727_000_000_123L, quality = 720, focus = true),
                CallWireFrame.VideoRequest(callId = callId, from = from, seq = 5L, quality = 540),
                CallWireFrame.VideoGrant(callId = callId, from = from, seq = 5L, quality = 540),
                CallWireFrame.VideoDeny(callId = callId, from = from, seq = 5L, reason = VideoDenyReason.CAMERA_OFF),
                CallWireFrame.VideoDeny(callId = callId, from = from, seq = 6L, reason = VideoDenyReason.SENDER_AT_CAPACITY),
                CallWireFrame.VideoRelease(callId = callId, from = from, seq = 7L),
            )
            frames.forEach { assertEquals(it, CallFrameCodec.decode(CallFrameCodec.encode(it))) }
            // A reason this build does not know reads as "busy"; a frame without seq is dropped.
            val future = CallFrameCodec.encode(frames[3]).replace("reason=camera", "reason=solar")
            assertEquals(VideoDenyReason.SENDER_AT_CAPACITY, (CallFrameCodec.decode(future) as CallWireFrame.VideoDeny).reason)
            assertNull(CallFrameCodec.decode("FLASH_CALL action=vreq callId=$callId from=$from q=540"))
        }

        @Test
        fun group_frames_carry_the_video_request_capability() {
            val presence = CallWireFrame.GroupPresence(
                callId = callId, from = from, groupId = "group-123", callerName = "Alice", video = true,
                videoRequests = true, videoFree = 2,
            )
            assertEquals(presence, CallFrameCodec.decode(CallFrameCodec.encode(presence)))
            val join = CallWireFrame.GroupJoin(callId = callId, from = from, groupId = "group-123", participantName = "Bob", videoRequests = true)
            assertEquals(join, CallFrameCodec.decode(CallFrameCodec.encode(join)))
            // An old client's frames carry neither field.
            val old = CallWireFrame.GroupAccept(callId = callId, from = from, groupId = "group-123")
            val text = CallFrameCodec.encode(old)
            assertTrue("vr=" !in text)
            assertEquals(false, (CallFrameCodec.decode(text) as CallWireFrame.GroupAccept).videoRequests)
            val oldPresence = CallFrameCodec.encode(presence.copy(videoRequests = false, videoFree = null))
            assertTrue("vfree=" !in oldPresence && "vr=" !in oldPresence)
        }

        @Test
        fun group_query_round_trip() {
            val frame = CallWireFrame.GroupQuery(
                callId = callId,
                from = from,
                groupId = "group-123",
            )
            assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
        }
    
    @Test
    fun group_full_round_trips_and_needs_its_max() {
        val frame = CallWireFrame.GroupFull(callId = "c1", from = "a", groupId = "g", max = 8)
        val text = CallFrameCodec.encode(frame)
        assertEquals(frame, CallFrameCodec.decode(text))
        assertEquals(null, CallFrameCodec.decode(text.replace(Regex(".max=8"), "")))
    }

    // ---- ADR-067 status frame

    @Test
    fun status_round_trip_with_every_field() {
        val frame = CallWireFrame.Status(
            callId = callId,
            from = from,
            micOn = false,
            cameraOn = true,
            handRaised = true,
            receiveVideo = false,
            reaction = FlashCallReactionKind.LOVE,
            reactionSeq = 1_790_000_000_123L,
        )
        assertEquals(frame, CallFrameCodec.decode(CallFrameCodec.encode(frame)))
    }

    @Test
    fun status_writes_only_the_fields_it_states() {
        val text = CallFrameCodec.encode(CallWireFrame.Status(callId = callId, from = from, micOn = false))
        assertTrue("mic=0" in text, text)
        assertTrue("cam=" !in text && "hand=" !in text && "rv=" !in text && "react=" !in text && "rseq=" !in text, text)
        val back = CallFrameCodec.decode(text) as CallWireFrame.Status
        assertEquals(false, back.micOn)
        assertNull(back.cameraOn)
        assertNull(back.handRaised)
        assertNull(back.receiveVideo)
        assertNull(back.reaction)
    }

    @Test
    fun `status carries the video upgrade request only when it is made, and an old frame has none`() {
        val asked = CallFrameCodec.encode(CallWireFrame.Status(callId = callId, from = from, cameraOn = true, videoUpgrade = true))
        assertTrue("vu=1" in asked, asked)
        assertEquals(true, (CallFrameCodec.decode(asked) as CallWireFrame.Status).videoUpgrade)

        val plain = CallFrameCodec.encode(CallWireFrame.Status(callId = callId, from = from, micOn = true))
        assertTrue("vu=" !in plain, plain)
        assertNull((CallFrameCodec.decode(plain) as CallWireFrame.Status).videoUpgrade)
        assertNull((CallFrameCodec.decode("FLASH_CALL action=status callId=$callId from=$from vu=maybe") as CallWireFrame.Status).videoUpgrade)
    }

    @Test
    fun status_with_garbage_flags_reads_as_not_stated() {
        val back = CallFrameCodec.decode("FLASH_CALL action=status callId=$callId from=$from mic=maybe cam=2 hand=x react=confetti rseq=x") as CallWireFrame.Status
        assertNull(back.micOn)
        assertNull(back.cameraOn)
        assertNull(back.handRaised)
        assertNull(back.reaction, "a reaction kind this build does not know is not shown as another one")
        assertEquals(0L, back.reactionSeq)
    }

    @Test
    fun status_needs_the_common_fields_like_every_frame() {
        assertNull(CallFrameCodec.decode("FLASH_CALL action=status from=$from mic=1"))
        assertNull(CallFrameCodec.decode("FLASH_CALL action=status callId=$callId mic=1"))
    }

    // ---- Stream C Phase C3: sfu=1 and sg=<gen> signaling fields

    @Test
    fun group_frames_round_trip_sfu_and_generation_and_stay_backward_compatible() {
        val inviteSfu = CallWireFrame.GroupInvite(
            callId = callId,
            from = from,
            groupId = "grp-sfu",
            callerName = "Alice",
            video = true,
            members = listOf("a", "b"),
            sfu = true,
        )
        val encodedInvite = CallFrameCodec.encode(inviteSfu)
        assertTrue("sfu=1" in encodedInvite, encodedInvite)
        assertEquals(inviteSfu, CallFrameCodec.decode(encodedInvite))

        val inviteMesh = inviteSfu.copy(sfu = false)
        val encodedMesh = CallFrameCodec.encode(inviteMesh)
        assertTrue("sfu=" !in encodedMesh, encodedMesh)
        assertEquals(inviteMesh, CallFrameCodec.decode(encodedMesh))

        val acceptSfu = CallWireFrame.GroupAccept(
            callId = callId,
            from = from,
            groupId = "grp-sfu",
            sfu = true,
            sfuGeneration = 2,
        )
        val encodedAccept = CallFrameCodec.encode(acceptSfu)
        assertTrue("sfu=1" in encodedAccept && "sg=2" in encodedAccept, encodedAccept)
        assertEquals(acceptSfu, CallFrameCodec.decode(encodedAccept))

        val joinSfu = CallWireFrame.GroupJoin(
            callId = callId,
            from = from,
            groupId = "grp-sfu",
            participantName = "Bob",
            sfu = true,
            sfuGeneration = 3,
        )
        assertEquals(joinSfu, CallFrameCodec.decode(CallFrameCodec.encode(joinSfu)))

        val presenceSfu = CallWireFrame.GroupPresence(
            callId = callId,
            from = from,
            groupId = "grp-sfu",
            callerName = "Team",
            video = true,
            participantCount = 4,
            sfu = true,
            sfuGeneration = 4,
        )
        assertEquals(presenceSfu, CallFrameCodec.decode(CallFrameCodec.encode(presenceSfu)))
    }
}
