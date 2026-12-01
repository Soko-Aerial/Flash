package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.IceTransportPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.test.runTest

/**
 * The host-side per-peer ICE rule shared by Android and Desktop (ADR-381).
 *
 * Pins two defects: an unknown relay-only setting (a background-booted process that has not read
 * the settings store yet) must fail closed, and a LAN-discovered peer with no session yet must be
 * callable under relay-only when a TURN server can carry it.
 */
class PeerCallIceResolverTest {

    private val turn = HubCallIceSnapshot(
        offLanCallingSupported = true,
        mediaPolicy = "DIRECT_PREFERRED_RELAY_FALLBACK",
        iceServers = listOf(CallIceServerSpec(listOf("turn:turn.flash.local:3478"), "u", "c")),
        ttlSeconds = 600L,
    )
    private val stunOnly = turn.copy(iceServers = listOf(CallIceServerSpec(listOf("stun:stun.flash.local:3478"))))

    private suspend fun resolve(
        relayOnly: Boolean?,
        enrolled: Boolean = true,
        session: Boolean = false,
        discovered: Boolean = false,
        hubConnected: Boolean = false,
        peerOnHub: Boolean = false,
        cfg: HubCallIceSnapshot? = turn,
        onFresh: () -> Unit = {},
    ): CallIceResolution = resolvePeerCallIce(
        userRelayOnly = relayOnly,
        isRevoked = false,
        isEnrolled = enrolled,
        hasLanSession = session,
        discoveredOnLan = discovered,
        isHubConnected = hubConnected,
        peerSupportsOffLanCalling = peerOnHub,
        cachedConfig = { cfg },
        freshConfig = { onFresh(); cfg },
    )

    @Test
    fun anUnknownSettingFailsClosedInsteadOfLeakingADirectPath() = runTest {
        // A LAN session exists, so with the setting OFF this would be a direct `All` call.
        assertEquals(
            IceTransportPolicy.All,
            assertIs<CallIceResolution.Ready>(resolve(relayOnly = false, session = true)).iceTransportPolicy,
        )
        // Unknown: relayed through TURN when one exists …
        assertEquals(
            IceTransportPolicy.Relay,
            assertIs<CallIceResolution.Ready>(resolve(relayOnly = null, session = true)).iceTransportPolicy,
        )
        // … and refused when none does — never `All`.
        assertIs<CallIceResolution.Unavailable>(resolve(relayOnly = null, session = true, cfg = stunOnly))
        assertIs<CallIceResolution.Unavailable>(resolve(relayOnly = null, session = true, cfg = null))
        assertIs<CallIceResolution.Unavailable>(resolve(relayOnly = null, enrolled = false, session = true))
    }

    @Test
    fun anIncomingHubCallWithTheSettingOnIsRelayedEvenOffTheLan() = runTest {
        val res = resolve(relayOnly = true, hubConnected = true, peerOnHub = true)
        assertEquals(IceTransportPolicy.Relay, assertIs<CallIceResolution.Ready>(res).iceTransportPolicy)
    }

    @Test
    fun aDiscoveredLanPeerWithoutASessionIsCallableUnderRelayOnlyWhenTurnExists() = runTest {
        // Hub down and the peer unknown to it: the off-LAN route is refused, but the host dials the LAN
        // peer on demand, so a relayed call over that session works.
        val res = resolve(relayOnly = true, discovered = true, hubConnected = false)
        val ready = assertIs<CallIceResolution.Ready>(res)
        assertEquals(IceTransportPolicy.Relay, ready.iceTransportPolicy)
        assertEquals(CallMediaPathPolicy.RELAY_ONLY, ready.mediaPolicy)
        assertEquals(600L, ready.ttlSeconds, "a relayed leg must keep its TTL so its credentials renew")
    }

    @Test
    fun theLanRescueNeverTurnsARelayOnlyRefusalIntoADirectCall() = runTest {
        assertIs<CallIceResolution.Unavailable>(resolve(relayOnly = true, discovered = true, cfg = stunOnly))
        assertIs<CallIceResolution.Unavailable>(resolve(relayOnly = true, discovered = true, cfg = null))
    }

    @Test
    fun withTheSettingOffADiscoveredPeerStillCallsDirect() = runTest {
        val res = resolve(relayOnly = false, discovered = true)
        assertEquals(IceTransportPolicy.All, assertIs<CallIceResolution.Ready>(res).iceTransportPolicy)
    }

    @Test
    fun anOrdinaryLanCallNeverWaitsOnTheHub() = runTest {
        var fresh = 0
        resolve(relayOnly = false, session = true, onFresh = { fresh++ })
        assertEquals(0, fresh, "a direct LAN call reads the cached config only")
        resolve(relayOnly = true, session = true, onFresh = { fresh++ })
        assertEquals(1, fresh, "a forced relay needs current TURN credentials")
    }

    @Test
    fun aRevokedPeerIsAlwaysRefused() = runTest {
        val res = resolvePeerCallIce(
            userRelayOnly = false, isRevoked = true, isEnrolled = false, hasLanSession = true,
            discoveredOnLan = true, isHubConnected = true, peerSupportsOffLanCalling = true,
            cachedConfig = { turn }, freshConfig = { turn },
        )
        assertEquals(
            OffLanCallEligibility.Unavailable.Reason.PEER_REVOKED,
            assertIs<CallIceResolution.Unavailable>(res).reason,
        )
    }
}
