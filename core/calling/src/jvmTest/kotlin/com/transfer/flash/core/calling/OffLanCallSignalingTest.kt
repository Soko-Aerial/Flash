@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.IceTransportPolicy
import com.shepeliev.webrtckmp.OfferAnswerOptions
import com.shepeliev.webrtckmp.PeerConnection
import com.shepeliev.webrtckmp.SessionDescriptionType
import com.transfer.flash.core.calling.model.FlashCallState
import com.transfer.flash.core.calling.protocol.CallFrameCodec
import com.transfer.flash.core.calling.protocol.CallWireFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test

class OffLanCallSignalingTest {

    @Test
    fun `capability negotiation gates off-LAN UI honestly while preserving direct LAN calling`() {
        val turnSpec = CallIceServerSpec(
            urls = listOf("turn:turn.flash.local:3478?transport=udp"),
            username = "1700000300:alice",
            credential = "hmac-sig",
        )

        // Direct LAN remains clickable even if Hub is disconnected
        val lanOnly = CallRouteCapabilities(
            isDirectLanReachable = true,
            isHubConnected = false,
            hubSupportsOffLanCalling = false,
            peerSupportsOffLanCalling = false,
            isPeerRevoked = false,
        )
        assertTrue(lanOnly.shouldShowCallActions())
        assertTrue(lanOnly.evaluateOffLanEligibility() is OffLanCallEligibility.Unavailable)

        // Hub-only peer with unconfigured Hub hides call buttons honestly
        val hubNoIce = CallRouteCapabilities(
            isDirectLanReachable = false,
            isHubConnected = true,
            hubSupportsOffLanCalling = false,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = false,
        )
        assertFalse(hubNoIce.shouldShowCallActions())

        // RELAY_ONLY without any TURN URL refuses off-LAN calling
        val relayOnlyWithoutTurn = CallRouteCapabilities(
            isDirectLanReachable = false,
            isHubConnected = true,
            hubSupportsOffLanCalling = true,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = false,
            mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
            iceServers = listOf(CallIceServerSpec(urls = listOf("stun:stun.flash.local:3478"))),
        )
        assertFalse(relayOnlyWithoutTurn.shouldShowCallActions())

        // Revoked peer refuses call actions even on LAN
        val revoked = CallRouteCapabilities(
            isDirectLanReachable = true,
            isHubConnected = true,
            hubSupportsOffLanCalling = true,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = true,
            iceServers = listOf(turnSpec),
        )
        assertFalse(revoked.shouldShowCallActions())

        // Valid TURN configuration enables off-LAN calling and builds Relay RtcConfiguration when requested
        val relayReady = CallRouteCapabilities(
            isDirectLanReachable = false,
            isHubConnected = true,
            hubSupportsOffLanCalling = true,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = false,
            mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
            iceServers = listOf(turnSpec),
        )
        assertTrue(relayReady.shouldShowCallActions())
        val eligibility = relayReady.evaluateOffLanEligibility()
        assertTrue(eligibility is OffLanCallEligibility.Supported && eligibility.hasRelayServer)
        val rtc = relayReady.toRtcConfiguration()
        assertEquals(IceTransportPolicy.Relay, rtc.iceTransportPolicy)
        assertEquals(1, rtc.iceServers.size)
        assertEquals("1700000300:alice", rtc.iceServers.first().username)
    }

    @Test
    fun `offLan signal guard rejects expired, skewed, replayed, stale sequence, and terminal signals`() {
        val guard = OffLanCallSignalGuard(maxFutureSkewMs = 30_000L, maxTtlMs = 60_000L)
        val baseNow = 1_700_000_000_000L

        fun sig(
            signalId: String = "sig-1",
            callId: String = "call-1",
            from: String = "bob",
            seq: Long = 1L,
            issuedAtMs: Long = baseNow,
            ttlMs: Long = 15_000L,
            payload: String = "FLASH_CALL action=invite callId=call-1 from=bob name=Bob video=false",
        ) = InboundOffLanCallSignal(signalId, callId, from, seq, issuedAtMs, ttlMs, payload)

        assertEquals(OffLanSignalVerdict.Accepted, guard.validateInbound(sig(signalId = "s1", seq = 1L), nowMs = baseNow))

        // Duplicate signalId replay rejected
        val replay = guard.validateInbound(sig(signalId = "s1", seq = 2L), nowMs = baseNow + 100L)
        assertEquals(OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.REPLAYED_SIGNAL_ID), replay)

        // Stale/out-of-order seq rejected
        val staleSeq = guard.validateInbound(sig(signalId = "s2", seq = 1L), nowMs = baseNow + 200L)
        assertEquals(OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.STALE_SEQUENCE), staleSeq)

        // Expired TTL rejected
        val expired = guard.validateInbound(sig(signalId = "s3", seq = 3L, issuedAtMs = baseNow - 20_000L, ttlMs = 10_000L), nowMs = baseNow)
        assertEquals(OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.EXPIRED_TTL), expired)

        // Excessive future skew rejected
        val skewed = guard.validateInbound(sig(signalId = "s4", seq = 4L, issuedAtMs = baseNow + 60_000L), nowMs = baseNow)
        assertEquals(OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.CLOCK_SKEW), skewed)

        // Terminal call blocks late signaling
        guard.markCallTerminal("call-1")
        val afterEnd = guard.validateInbound(sig(signalId = "s5", seq = 5L), nowMs = baseNow + 300L)
        assertEquals(OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.TERMINAL_CALL), afterEnd)

        // Revoked peer rejected on any call
        guard.markPeerRevoked("bob")
        val revoked = guard.validateInbound(sig(signalId = "s6", callId = "call-2", seq = 1L), nowMs = baseNow + 300L)
        assertEquals(OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.REVOKED_PEER), revoked)
    }

    @Test
    fun `coordinator handles off-LAN ring, decline idempotency, late signals, and active teardown on peer revocation`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sentFrames = mutableListOf<Pair<String, CallWireFrame>>()
        val coordinator = CallCoordinator(
            localDeviceId = "alice",
            localName = "Alice",
            scope = scope,
            sendFrame = { frame, peerId ->
                sentFrames += peerId to frame
                true
            },
        )
        try {
            val now = 1_700_000_000_000L
            val invite = CallFrameCodec.encode(
                CallWireFrame.Invite(callId = "offlan-call-1", from = "bob", callerName = "Bob", video = true),
            )
            assertTrue(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("sig-1", "offlan-call-1", "bob", seq = 1L, issuedAtMs = now, ttlMs = 15_000L, payloadText = invite),
                    nowMs = now,
                ),
            )
            val ringing = withTimeout(2_000L) {
                coordinator.activeCall.first { it?.state == FlashCallState.RINGING }
            }
            assertEquals(FlashCallState.RINGING, ringing?.state)

            // Duplicate invite signalId rejected safely before hitting coordinator state
            assertFalse(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("sig-1", "offlan-call-1", "bob", seq = 2L, issuedAtMs = now, ttlMs = 15_000L, payloadText = invite),
                    nowMs = now + 50L,
                ),
            )

            // Decline and verify idempotent second decline
            assertTrue(coordinator.decline())
            assertFalse(coordinator.decline())
            assertTrue(sentFrames.any { it.first == "bob" && it.second is CallWireFrame.Decline })

            // Subsequent offer for already-terminated call must be rejected by guard
            val lateOffer = CallFrameCodec.encode(
                CallWireFrame.Offer(callId = "offlan-call-1", from = "bob", sdp = "v=0\r\n"),
            )
            assertFalse(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("sig-3", "offlan-call-1", "bob", seq = 3L, issuedAtMs = now + 100L, ttlMs = 15_000L, payloadText = lateOffer),
                    nowMs = now + 150L,
                ),
            )

            // New call torn down immediately on peer revocation
            val invite2 = CallFrameCodec.encode(
                CallWireFrame.Invite(callId = "offlan-call-2", from = "bob", callerName = "Bob", video = false),
            )
            assertTrue(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("sig-4", "offlan-call-2", "bob", seq = 1L, issuedAtMs = now + 500L, ttlMs = 15_000L, payloadText = invite2),
                    nowMs = now + 500L,
                ),
            )
            coordinator.terminateCallsForRevokedPeer("bob")
            assertFalse(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("sig-5", "offlan-call-2", "bob", seq = 2L, issuedAtMs = now + 600L, ttlMs = 15_000L, payloadText = invite2),
                    nowMs = now + 600L,
                ),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `native PeerConnection accepts relay-only RTCConfiguration with TURN credentials and generates valid offer`() = runBlocking {
        assumeFalse(
            "native WebRTC smoke test skipped on CI (set FLASH_HW_TESTS=1 to run)",
            System.getenv("CI") == "true" && System.getenv("FLASH_HW_TESTS") != "1",
        )
        val caps = CallRouteCapabilities(
            isDirectLanReachable = false,
            isHubConnected = true,
            hubSupportsOffLanCalling = true,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = false,
            mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
            iceServers = listOf(
                CallIceServerSpec(
                    urls = listOf("turn:127.0.0.1:3478?transport=udp"),
                    username = "1700000300:alice",
                    credential = "test-cred",
                ),
            ),
        )
        val pc = PeerConnection(caps.toRtcConfiguration())
        try {
            pc.createDataChannel("offlan-media-smoke")
            val offer = pc.createOffer(OfferAnswerOptions(offerToReceiveAudio = true, offerToReceiveVideo = false))
            assertEquals(SessionDescriptionType.Offer, offer.type)
            assertTrue(offer.sdp.contains("m=application"))
            pc.setLocalDescription(offer)
        } finally {
            pc.close()
        }
    }

    @Test
    fun `revoking peer terminates active group call leg and blocks late group signaling`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = CallCoordinator(
            localDeviceId = "alice",
            localName = "Alice",
            scope = scope,
            sendFrame = { _, _ -> true },
        )
        try {
            val now = 1_700_000_000_000L
            val groupInvite = CallFrameCodec.encode(
                CallWireFrame.GroupInvite(
                    callId = "grp-call-rev-1",
                    from = "bob",
                    groupId = "grp-1",
                    callerName = "Bob",
                    video = false,
                    members = listOf("alice", "bob"),
                ),
            )
            assertTrue(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("gsig-1", "grp-call-rev-1", "bob", seq = 1L, issuedAtMs = now, ttlMs = 15_000L, payloadText = groupInvite),
                    nowMs = now,
                ),
            )
            val ringing = withTimeout(2_000L) {
                coordinator.activeCall.first { it?.state == FlashCallState.RINGING && it.groupId == "grp-1" }
            }
            assertEquals("grp-1", ringing?.groupId)

            coordinator.terminateCallsForRevokedPeer("bob")
            withTimeout(2_000L) {
                coordinator.activeCall.first { it == null || it.state == FlashCallState.ENDED }
            }
            assertFalse(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("gsig-2", "grp-call-rev-1", "bob", seq = 2L, issuedAtMs = now + 50L, ttlMs = 15_000L, payloadText = groupInvite),
                    nowMs = now + 50L,
                ),
            )
            // A call that ended refuses its own late signals anyway. A new call must be refused because of who sends it.
            val newCall = groupInvite.replace("grp-call-rev-1", "grp-call-rev-2")
            assertFalse(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("gsig-3", "grp-call-rev-2", "bob", seq = 1L, issuedAtMs = now + 60L, ttlMs = 15_000L, payloadText = newCall),
                    nowMs = now + 60L,
                ),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `captured invite for ended call wrapped in different envelope callId is rejected before replay state or dispatch while matching and LAN frames work`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sentFrames = mutableListOf<Pair<String, CallWireFrame>>()
        val coordinator = CallCoordinator(
            localDeviceId = "alice",
            localName = "Alice",
            scope = scope,
            sendFrame = { frame, peerId ->
                sentFrames += peerId to frame
                true
            },
        )
        try {
            val now = 1_700_000_000_000L
            val capturedInvite = CallFrameCodec.encode(
                CallWireFrame.Invite(
                    callId = "call-ended-1",
                    from = "bob",
                    callerName = "Bob",
                    video = false,
                ),
            )
            // Deliver initial call cleanly and terminate it via decline
            assertTrue(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("sig-1", "call-ended-1", "bob", seq = 1L, issuedAtMs = now, ttlMs = 15_000L, payloadText = capturedInvite),
                    nowMs = now,
                ),
            )
            withTimeout(2_000L) {
                coordinator.activeCall.first { it?.state == FlashCallState.RINGING }
            }
            assertTrue(coordinator.decline())
            withTimeout(2_000L) {
                coordinator.activeCall.first { it == null || it.state == FlashCallState.ENDED }
            }

            // Attacker wraps the captured invite for terminal call-ended-1 in a brand-new envelope callId ("call-fresh-env")
            assertFalse(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("sig-new-env", "call-fresh-env", "bob", seq = 1L, issuedAtMs = now + 100L, ttlMs = 15_000L, payloadText = capturedInvite),
                    nowMs = now + 100L,
                ),
            )
            assertFalse(coordinator.activeCall.value?.callId == "call-ended-1" && coordinator.activeCall.value?.state == FlashCallState.RINGING)

            // Prove replay state (sig-new-env, seq=1) was NOT recorded for call-fresh-env: a valid matching invite still succeeds
            val matchingInvite = CallFrameCodec.encode(
                CallWireFrame.Invite(
                    callId = "call-fresh-env",
                    from = "bob",
                    callerName = "Bob",
                    video = false,
                ),
            )
            assertTrue(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("sig-new-env", "call-fresh-env", "bob", seq = 1L, issuedAtMs = now + 120L, ttlMs = 15_000L, payloadText = matchingInvite),
                    nowMs = now + 120L,
                ),
            )
            val ringing = withTimeout(2_000L) {
                coordinator.activeCall.first { it?.callId == "call-fresh-env" && it.state == FlashCallState.RINGING }
            }
            assertEquals("call-fresh-env", ringing?.callId)
            assertTrue(coordinator.decline())

            // Direct LAN signaling continues working normally
            val lanInvite = CallFrameCodec.encode(
                CallWireFrame.Invite(
                    callId = "lan-call-1",
                    from = "carol",
                    callerName = "Carol",
                    video = false,
                ),
            )
            assertTrue(coordinator.onInboundText("carol", lanInvite))
            val lanRinging = withTimeout(2_000L) {
                coordinator.activeCall.first { it?.callId == "lan-call-1" && it.state == FlashCallState.RINGING }
            }
            assertEquals("lan-call-1", lanRinging?.callId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `call setup awaits suspending iceConfigProvider before initializing session`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var fetchedForPeers = mutableListOf<String>()
        val coordinator = CallCoordinator(
            localDeviceId = "alice",
            localName = "Alice",
            scope = scope,
            sendFrame = { _, _ -> true },
            isTrustedPeer = { true },
            peerNameResolver = { "Bob" },
            iceConfigProvider = { peerId ->
                kotlinx.coroutines.delay(15L)
                fetchedForPeers += peerId
                listOf(
                    CallIceServerSpec(
                        urls = listOf("stun:stun.flash.local:3478"),
                    ).toWebRtcIceServer(),
                ) to IceTransportPolicy.Relay
            },
        )
        try {
            val now = 2_000_000L
            val inboundInvite = CallFrameCodec.encode(
                CallWireFrame.Invite(callId = "call-ice-suspend", from = "bob", callerName = "Bob", video = false),
            )
            assertTrue(
                coordinator.onInboundOffLanSignal(
                    InboundOffLanCallSignal("sig-ice-1", "call-ice-suspend", "bob", seq = 1L, issuedAtMs = now, ttlMs = 30_000L, payloadText = inboundInvite),
                    nowMs = now,
                ),
            )
            val ringing = withTimeout(2_000L) {
                coordinator.activeCall.first { it?.callId == "call-ice-suspend" && it.state == FlashCallState.RINGING }
            }
            assertEquals("call-ice-suspend", ringing?.callId)
            assertEquals(listOf("bob"), fetchedForPeers)
            assertTrue(coordinator.decline())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `resolveCallIce enforces off-LAN policy and preserves direct LAN ICE even when Hub is RELAY_ONLY`() {
        val turnSpec = CallIceServerSpec(
            urls = listOf("turn:turn.flash.local:3478?transport=udp"),
            username = "1700000300:alice",
            credential = "cred-1",
        )

        val lanPeerUnderRelayOnlyHub = CallRouteCapabilities(
            isDirectLanReachable = true,
            isHubConnected = true,
            hubSupportsOffLanCalling = true,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = false,
            mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
            iceServers = listOf(turnSpec),
        ).resolveCallIce(ttlSeconds = 3600L)
        assertTrue(lanPeerUnderRelayOnlyHub is CallIceResolution.Ready)
        lanPeerUnderRelayOnlyHub as CallIceResolution.Ready
        assertFalse(lanPeerUnderRelayOnlyHub.isOffLan)
        assertEquals(IceTransportPolicy.All, lanPeerUnderRelayOnlyHub.iceTransportPolicy)
        assertTrue(lanPeerUnderRelayOnlyHub.iceServers.isEmpty())

        val offLanRelayWithoutTurn = CallRouteCapabilities(
            isDirectLanReachable = false,
            isHubConnected = true,
            hubSupportsOffLanCalling = true,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = false,
            mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
            iceServers = listOf(CallIceServerSpec(urls = listOf("stun:stun.flash.local:3478"))),
        ).resolveCallIce()
        assertEquals(
            CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE),
            offLanRelayWithoutTurn,
        )

        val revokedEvenOnLan = CallRouteCapabilities(
            isDirectLanReachable = true,
            isHubConnected = true,
            hubSupportsOffLanCalling = true,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = true,
            iceServers = listOf(turnSpec),
        ).resolveCallIce()
        assertEquals(
            CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.PEER_REVOKED),
            revokedEvenOnLan,
        )
    }

    @Test
    fun `user relay only forces the relay transport when TURN exists`() {
        val turnSpec = CallIceServerSpec(
            urls = listOf("turn:turn.flash.local:3478?transport=udp"),
            username = "1700000300:alice",
            credential = "cred-1",
        )
        // The route policy says "prefer direct". The user's switch must still win, otherwise the
        // address this device promised to hide would be offered as a host candidate.
        val forced = CallRouteCapabilities(
            isDirectLanReachable = false,
            isHubConnected = true,
            hubSupportsOffLanCalling = true,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = false,
            mediaPolicy = CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK,
            iceServers = listOf(turnSpec),
            userRelayOnly = true,
        ).resolveCallIce(ttlSeconds = 1800L, iceCandidatePoolSize = 4)

        assertTrue(forced is CallIceResolution.Ready)
        forced as CallIceResolution.Ready
        assertEquals(IceTransportPolicy.Relay, forced.iceTransportPolicy)
        assertEquals(CallMediaPathPolicy.RELAY_ONLY, forced.mediaPolicy)
        assertTrue(forced.isOffLan)
        assertEquals(1, forced.iceServers.size)
        assertEquals("cred-1", forced.iceServers.first().password)
        assertEquals(1800L, forced.ttlSeconds)
        assertEquals(4, forced.rtcConfiguration.iceCandidatePoolSize)

        // Same forced policy for a peer that happens to be reachable on the LAN: relaying is still
        // what was asked for, so the media does not fall back to host candidates.
        val forcedOnLan = CallRouteCapabilities(
            isDirectLanReachable = true,
            isHubConnected = true,
            hubSupportsOffLanCalling = true,
            peerSupportsOffLanCalling = true,
            isPeerRevoked = false,
            mediaPolicy = CallMediaPathPolicy.DIRECT_ONLY,
            iceServers = listOf(turnSpec),
            userRelayOnly = true,
        ).resolveCallIce()
        assertTrue(forcedOnLan is CallIceResolution.Ready)
        forcedOnLan as CallIceResolution.Ready
        assertEquals(IceTransportPolicy.Relay, forcedOnLan.iceTransportPolicy)
        assertFalse(forcedOnLan.isOffLan)
        assertTrue(forcedOnLan.iceServers.isNotEmpty())
    }

    @Test
    fun `user relay only without TURN refuses instead of exposing the address`() {
        val stunOnly = listOf(CallIceServerSpec(urls = listOf("stun:stun.flash.local:3478")))
        val expected = CallIceResolution.Unavailable(
            OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE,
        )
        // Refused whether or not a direct path exists: "calls only through a relay" with no relay
        // must not quietly become a direct call.
        for (directLan in listOf(false, true)) {
            for (servers in listOf(stunOnly, emptyList())) {
                val caps = CallRouteCapabilities(
                    isDirectLanReachable = directLan,
                    isHubConnected = true,
                    hubSupportsOffLanCalling = true,
                    peerSupportsOffLanCalling = true,
                    isPeerRevoked = false,
                    // Even a hub that itself insists on a relay cannot help without a TURN server.
                    mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
                    iceServers = servers,
                    userRelayOnly = true,
                )
                assertEquals(expected, caps.resolveCallIce())
                // A dead call button is worse than no button: it is not offered either.
                assertFalse(caps.shouldShowCallActions())
            }
        }
    }

    @Test
    fun `effectiveMediaPolicy prefers the user choice and otherwise keeps the route policy`() {
        val route = CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK
        assertEquals(route, effectiveMediaPolicy(userRelayOnly = false, relayAvailable = false, routePolicy = route))
        assertEquals(route, effectiveMediaPolicy(userRelayOnly = false, relayAvailable = true, routePolicy = route))
        assertEquals(route, effectiveMediaPolicy(userRelayOnly = true, relayAvailable = false, routePolicy = route))
        assertEquals(
            CallMediaPathPolicy.RELAY_ONLY,
            effectiveMediaPolicy(userRelayOnly = true, relayAvailable = true, routePolicy = route),
        )
        assertEquals(
            CallMediaPathPolicy.RELAY_ONLY,
            effectiveMediaPolicy(userRelayOnly = true, relayAvailable = true, routePolicy = CallMediaPathPolicy.RELAY_ONLY),
        )
        assertEquals(
            CallMediaPathPolicy.RELAY_ONLY,
            effectiveMediaPolicy(userRelayOnly = false, relayAvailable = false, routePolicy = CallMediaPathPolicy.RELAY_ONLY),
        )
    }

    @Test
    fun `hasRelayServer detects turn and turns but not stun`() {
        fun spec(vararg urls: String) = CallIceServerSpec(urls = urls.toList())

        assertTrue(hasRelayServer(listOf(spec("turn:turn.flash.local:3478?transport=udp"))))
        assertTrue(hasRelayServer(listOf(spec("turns:turn.flash.local:5349"))))
        assertTrue(hasRelayServer(listOf(spec("TURN:turn.flash.local:3478"))))
        assertFalse(hasRelayServer(listOf(spec("stun:stun.flash.local:3478"))))
        assertFalse(hasRelayServer(emptyList()))
        assertTrue(hasRelayServer(listOf(spec("stun:stun.flash.local:3478"), spec("turns:turn.flash.local:5349"))))
    }

    @Test
    fun `a refreshed resolution cannot change the latched candidate pool`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var credentialVersion = 1
        // Pool 2 for this connection. The refresher deliberately resolves with a different pool (0),
        // exactly what a host would return after the device tier or setting changed mid-call.
        val session = FlashCallSession(
            callId = "latched-pool-1",
            peerId = "bob",
            peerName = "Bob",
            direction = com.transfer.flash.core.calling.model.FlashCallDirection.OUTGOING,
            video = false,
            localDeviceId = "alice",
            localName = "Alice",
            scope = scope,
            sendFrame = { true },
            iceServers = listOf(
                CallIceServerSpec(
                    urls = listOf("turn:127.0.0.1:3478?transport=udp"),
                    username = "v1:alice",
                    credential = "cred-1",
                ).toWebRtcIceServer(),
            ),
            iceTransportPolicy = IceTransportPolicy.Relay,
            iceCandidatePoolSize = 2,
            initialIceTtlSeconds = 60L,
            refreshIceConfig = {
                credentialVersion++
                CallRouteCapabilities(
                    isDirectLanReachable = false,
                    isHubConnected = true,
                    hubSupportsOffLanCalling = true,
                    peerSupportsOffLanCalling = true,
                    isPeerRevoked = false,
                    mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
                    iceServers = listOf(
                        CallIceServerSpec(
                            urls = listOf("turn:127.0.0.1:3478?transport=udp"),
                            username = "v$credentialVersion:alice",
                            credential = "cred-$credentialVersion",
                        ),
                    ),
                ).resolveCallIce(ttlSeconds = 60L, iceCandidatePoolSize = 0)
            },
        )
        try {
            val initial = session.currentIceConfigForTesting()
            assertEquals(2, initial.iceCandidatePoolSize)
            assertEquals("v1:alice", initial.iceServers.first().username)

            assertTrue(session.renewIceOnceForTesting())
            val refreshed = session.currentIceConfigForTesting()
            // The credentials refreshed...
            assertEquals("v2:alice", refreshed.iceServers.first().username)
            assertEquals("cred-2", refreshed.iceServers.first().password)
            // ...and the pool did not move, because WebRTC would reject the whole configuration.
            assertEquals(2, refreshed.iceCandidatePoolSize)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `group legs keep their own latched pool`() {
        val legConfig = com.shepeliev.webrtckmp.RtcConfiguration(
            iceServers = listOf(
                CallIceServerSpec(
                    urls = listOf("turn:127.0.0.1:3478?transport=udp"),
                    username = "v1:alice",
                    credential = "cred-1",
                ).toWebRtcIceServer(),
            ),
            iceCandidatePoolSize = 4,
        )
        val renewed = com.shepeliev.webrtckmp.RtcConfiguration(
            iceServers = listOf(
                CallIceServerSpec(
                    urls = listOf("turn:127.0.0.1:3478?transport=udp"),
                    username = "v2:alice",
                    credential = "cred-2",
                ).toWebRtcIceServer(),
            ),
            iceCandidatePoolSize = 0,
        )
        val latched = latchedLegIceConfig(legConfig, renewed)
        assertEquals(4, latched.iceCandidatePoolSize)
        assertEquals("v2:alice", latched.iceServers.first().username)
        assertEquals("cred-2", latched.iceServers.first().password)

        // A leg with no configuration yet takes the refreshed one unchanged.
        assertEquals(renewed, latchedLegIceConfig(null, renewed))
        // An unchanged pool is passed through as-is (no needless copy).
        assertEquals(renewed, latchedLegIceConfig(renewed.copy(iceCandidatePoolSize = 0), renewed))
    }

    @Test
    fun `group call resolves ICE per peer leg instead of passing groupId for LAN-only and mixed-route calls`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val requestedIds = mutableListOf<String>()
        val coordinator = CallCoordinator(
            localDeviceId = "alice",
            localName = "Alice",
            scope = scope,
            sendFrame = { _, _ -> true },
            isTrustedPeer = { true },
            callIceResolver = { peerId ->
                requestedIds += peerId
                when (peerId) {
                    "lan-bob" -> CallRouteCapabilities(
                        isDirectLanReachable = true,
                        isHubConnected = true,
                        hubSupportsOffLanCalling = true,
                        peerSupportsOffLanCalling = true,
                        isPeerRevoked = false,
                        mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
                    ).resolveCallIce()
                    "hub-carol" -> CallRouteCapabilities(
                        isDirectLanReachable = false,
                        isHubConnected = true,
                        hubSupportsOffLanCalling = true,
                        peerSupportsOffLanCalling = true,
                        isPeerRevoked = false,
                        mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
                        iceServers = listOf(
                            CallIceServerSpec(
                                urls = listOf("turn:turn.flash.local:3478?transport=udp"),
                                username = "u1",
                                credential = "c1",
                            ),
                        ),
                    ).resolveCallIce(ttlSeconds = 600L)
                    else -> CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE)
                }
            },
        )
        try {
            val groupInvite = CallFrameCodec.encode(
                CallWireFrame.GroupInvite(
                    callId = "grp-mixed-1",
                    from = "lan-bob",
                    groupId = "group-xyz",
                    callerName = "Bob",
                    video = false,
                    members = listOf("alice", "lan-bob", "hub-carol"),
                ),
            )
            assertTrue(coordinator.onInboundText("lan-bob", groupInvite))
            withTimeout(2_000L) {
                coordinator.activeCall.first { it?.callId == "grp-mixed-1" && it.state == FlashCallState.RINGING }
            }
            // Inviter "lan-bob" was checked by peerId, never by "group-xyz".
            assertFalse("groupId must not be passed to ICE resolver: $requestedIds", "group-xyz" in requestedIds)
            assertTrue("lan-bob" in requestedIds)

            // Verify FlashGroupCallSession resolves distinct per-leg ICE for mixed LAN + Hub peers.
            val groupSession = FlashGroupCallSession(
                callId = "grp-mixed-2",
                groupId = "group-xyz",
                groupName = "Team",
                direction = com.transfer.flash.core.calling.model.FlashCallDirection.OUTGOING,
                video = false,
                localDeviceId = "alice",
                localName = "Alice",
                scope = scope,
                sendFrame = { _, _ -> true },
                onEnded = {},
                iceConfigForPeer = { id ->
                    when (id) {
                        "lan-bob" -> CallRouteCapabilities(
                            isDirectLanReachable = true,
                            isHubConnected = true,
                            hubSupportsOffLanCalling = true,
                            peerSupportsOffLanCalling = true,
                            isPeerRevoked = false,
                            mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
                        ).resolveCallIce()
                        "hub-carol" -> CallRouteCapabilities(
                            isDirectLanReachable = false,
                            isHubConnected = true,
                            hubSupportsOffLanCalling = true,
                            peerSupportsOffLanCalling = true,
                            isPeerRevoked = false,
                            mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
                            iceServers = listOf(
                                CallIceServerSpec(
                                    urls = listOf("turn:turn.flash.local:3478?transport=udp"),
                                    username = "u1",
                                    credential = "c1",
                                ),
                            ),
                        ).resolveCallIce(ttlSeconds = 600L)
                        else -> CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE)
                    }
                },
            )
            val bobIce = groupSession.resolveLegIceForTesting("lan-bob") as CallIceResolution.Ready
            assertFalse(bobIce.isOffLan)
            assertEquals(IceTransportPolicy.All, bobIce.iceTransportPolicy)
            assertTrue(bobIce.iceServers.isEmpty())

            val carolIce = groupSession.resolveLegIceForTesting("hub-carol") as CallIceResolution.Ready
            assertTrue(carolIce.isOffLan)
            assertEquals(IceTransportPolicy.Relay, carolIce.iceTransportPolicy)
            assertEquals(1, carolIce.iceServers.size)
            assertEquals(600L, carolIce.ttlSeconds)

            // CALL-01 (review 2026-12-17): the SFU is never on the LAN. A LAN member listed first must not hand the SFU
            // connection an empty server list; the first route that carries servers configures it.
            val sfuIce = groupSession.resolveSfuIceForTesting(listOf("lan-bob", "hub-carol")) as CallIceResolution.Ready
            assertEquals(1, sfuIce.iceServers.size)
            assertTrue(sfuIce.isOffLan)

            val badIce = groupSession.resolveLegIceForTesting("bad-dave")
            assertTrue(badIce is CallIceResolution.Unavailable)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `coordinator refuses outgoing and declines incoming calls when off-LAN ICE is unavailable`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sentFrames = mutableListOf<Pair<String, CallWireFrame>>()
        val coordinator = CallCoordinator(
            localDeviceId = "alice",
            localName = "Alice",
            scope = scope,
            sendFrame = { frame, peerId ->
                sentFrames += peerId to frame
                true
            },
            isTrustedPeer = { true },
            callIceResolver = {
                CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE)
            },
        )
        try {
            assertFalse(coordinator.startCall("bob", "Bob", video = false))
            assertEquals(null, coordinator.activeCall.value)

            val invite = CallFrameCodec.encode(
                CallWireFrame.Invite(callId = "unavailable-in-1", from = "bob", callerName = "Bob", video = false),
            )
            coordinator.onInboundText("bob", invite)
            assertEquals(null, coordinator.activeCall.value)
            assertTrue(sentFrames.any { it.first == "bob" && it.second is CallWireFrame.Decline })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `mid-call ICE credential renewal updates PeerConnection configuration`() = runBlocking {
        assumeFalse(
            "native WebRTC smoke test skipped on CI (set FLASH_HW_TESTS=1 to run)",
            System.getenv("CI") == "true" && System.getenv("FLASH_HW_TESTS") != "1",
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var credentialVersion = 1
        val session = FlashCallSession(
            callId = "renew-call-1",
            peerId = "bob",
            peerName = "Bob",
            direction = com.transfer.flash.core.calling.model.FlashCallDirection.OUTGOING,
            video = false,
            localDeviceId = "alice",
            localName = "Alice",
            scope = scope,
            sendFrame = { true },
            iceServers = listOf(
                CallIceServerSpec(
                    urls = listOf("turn:127.0.0.1:3478?transport=udp"),
                    username = "v1:alice",
                    credential = "cred-1",
                ).toWebRtcIceServer(),
            ),
            iceTransportPolicy = IceTransportPolicy.Relay,
            initialIceTtlSeconds = 60L,
            refreshIceConfig = {
                credentialVersion++
                CallRouteCapabilities(
                    isDirectLanReachable = false,
                    isHubConnected = true,
                    hubSupportsOffLanCalling = true,
                    peerSupportsOffLanCalling = true,
                    isPeerRevoked = false,
                    mediaPolicy = CallMediaPathPolicy.RELAY_ONLY,
                    iceServers = listOf(
                        CallIceServerSpec(
                            urls = listOf("turn:127.0.0.1:3478?transport=udp"),
                            username = "v$credentialVersion:alice",
                            credential = "cred-$credentialVersion",
                        ),
                    ),
                ).resolveCallIce(ttlSeconds = 60L)
            },
        )
        try {
            assertEquals("v1:alice", session.currentIceConfigForTesting().iceServers.first().username)
            assertTrue(session.renewIceOnceForTesting())
            assertEquals("v2:alice", session.currentIceConfigForTesting().iceServers.first().username)
            assertEquals("cred-2", session.currentIceConfigForTesting().iceServers.first().password)

            // Verify native PeerConnection accepts mid-call setConfiguration + iceRestart offer
            val pc = PeerConnection(session.currentIceConfigForTesting())
            try {
                pc.createDataChannel("renew-smoke")
                assertTrue(
                    pc.setConfiguration(
                        session.currentIceConfigForTesting().copy(
                            iceServers = listOf(
                                CallIceServerSpec(
                                    urls = listOf("turn:127.0.0.1:3478?transport=udp"),
                                    username = "v3:alice",
                                    credential = "cred-3",
                                ).toWebRtcIceServer(),
                            ),
                        ),
                    ),
                )
                val restartOffer = pc.createOffer(OfferAnswerOptions(iceRestart = true))
                assertEquals(SessionDescriptionType.Offer, restartOffer.type)
            } finally {
                pc.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `offLan signal guard rejects blank identifiers and supports deterministic terminal clock`() {
        val guard = OffLanCallSignalGuard()
        val now = 1_700_000_000_000L
        val blankSigId = guard.validateInbound(
            InboundOffLanCallSignal("", "c1", "bob", 1L, now, 10_000L, "payload"),
            nowMs = now,
        )
        assertEquals(OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.EMPTY_PAYLOAD), blankSigId)

        guard.markCallTerminal("c1", nowMs = now)
        assertTrue(guard.isCallTerminal("c1", nowMs = now))
        assertFalse(guard.isCallTerminal("c1", nowMs = now + 200_000L))
    }
}
