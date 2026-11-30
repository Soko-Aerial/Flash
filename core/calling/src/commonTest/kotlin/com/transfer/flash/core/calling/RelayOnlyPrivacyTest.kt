package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.IceTransportPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The user's "Calls only through a relay" switch, behaviourally.
 *
 * The switch is a privacy promise: with no TURN server there is no candidate that hides this
 * device's address, so an off-LAN signal must be refused rather than sent with a STUN-only
 * configuration. The three ways that used to be violated were: eligibility ignored the switch,
 * `resolveCallIce` returned `Ready` for an off-LAN peer without asking the hub, and the call
 * buttons were offered for a call that could not be placed.
 */
class RelayOnlyPrivacyTest {

    private fun spec(url: String) = CallIceServerSpec(urls = listOf(url), username = "u", credential = "c")

    private val turn = spec("turn:turn.flash.local:3478?transport=udp")
    private val stun = spec("stun:stun.flash.local:3478")

    private fun caps(
        relayOnly: Boolean = false,
        servers: List<CallIceServerSpec> = listOf(turn),
        lan: Boolean = false,
        hub: Boolean = true,
        hubSupports: Boolean = true,
        peerSupports: Boolean = true,
        revoked: Boolean = false,
        mediaPolicy: CallMediaPathPolicy = CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK,
    ) = CallRouteCapabilities(
        isDirectLanReachable = lan,
        isHubConnected = hub,
        hubSupportsOffLanCalling = hubSupports,
        peerSupportsOffLanCalling = peerSupports,
        isPeerRevoked = revoked,
        mediaPolicy = mediaPolicy,
        iceServers = servers,
        userRelayOnly = relayOnly,
    )

    @Test
    fun `a relay-only switch with no TURN refuses off-LAN eligibility even when the hub is healthy`() {
        val eligibility = caps(relayOnly = true, servers = listOf(stun)).evaluateOffLanEligibility()

        assertEquals(
            OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE,
            assertIs<OffLanCallEligibility.Unavailable>(eligibility).reason,
        )
    }

    @Test
    fun `a relay-only off-LAN call to a disconnected hub is refused instead of returned Ready`() {
        val resolved = caps(relayOnly = true, hub = false).resolveCallIce()

        assertEquals(
            OffLanCallEligibility.Unavailable.Reason.HUB_DISCONNECTED,
            assertIs<CallIceResolution.Unavailable>(resolved).reason,
        )
    }

    @Test
    fun `a relay-only off-LAN call to an unenrolled peer is refused`() {
        val resolved = caps(relayOnly = true, peerSupports = false).resolveCallIce()

        assertEquals(
            OffLanCallEligibility.Unavailable.Reason.PEER_NOT_ENROLLED_FOR_HUB,
            assertIs<CallIceResolution.Unavailable>(resolved).reason,
        )
    }

    @Test
    fun `a relay-only off-LAN call to a hub that cannot carry calls is refused`() {
        val resolved = caps(relayOnly = true, hubSupports = false).resolveCallIce()

        assertEquals(
            OffLanCallEligibility.Unavailable.Reason.HUB_CALLING_UNSUPPORTED,
            assertIs<CallIceResolution.Unavailable>(resolved).reason,
        )
    }

    @Test
    fun `a relay-only off-LAN call with TURN and a healthy hub is Ready and relayed`() {
        val ready = assertIs<CallIceResolution.Ready>(caps(relayOnly = true).resolveCallIce())

        assertEquals(IceTransportPolicy.Relay, ready.iceTransportPolicy)
        assertTrue(ready.isOffLan)
        assertEquals(CallMediaPathPolicy.RELAY_ONLY, ready.mediaPolicy)
    }

    @Test
    fun `a relay-only LAN call keeps the forced relay and is not treated as off-LAN`() {
        val ready = assertIs<CallIceResolution.Ready>(caps(relayOnly = true, lan = true).resolveCallIce())

        // The hub's route policy says nothing about a peer we can reach directly, but the user's
        // switch does: the media is relayed even though a direct path exists.
        assertEquals(IceTransportPolicy.Relay, ready.iceTransportPolicy)
        assertFalse(ready.isOffLan)
        assertEquals(CallMediaPathPolicy.RELAY_ONLY, ready.mediaPolicy)
    }

    @Test
    fun `a relay-only switch without TURN hides call actions even on the LAN`() {
        assertFalse(caps(relayOnly = true, servers = listOf(stun), lan = true).shouldShowCallActions())
        assertTrue(caps(relayOnly = false, servers = listOf(stun), lan = true).shouldShowCallActions())
        assertTrue(caps(relayOnly = true, servers = listOf(turn)).shouldShowCallActions())
    }

    @Test
    fun `the switch does not change a normal off-LAN call`() {
        val ready = assertIs<CallIceResolution.Ready>(caps(relayOnly = false).resolveCallIce())

        assertEquals(IceTransportPolicy.All, ready.iceTransportPolicy)
        assertTrue(ready.isOffLan)
    }

    @Test
    fun `a revoked peer is refused before the relay question`() {
        val resolved = caps(relayOnly = true, revoked = true).resolveCallIce()

        assertEquals(
            OffLanCallEligibility.Unavailable.Reason.PEER_REVOKED,
            assertIs<CallIceResolution.Unavailable>(resolved).reason,
        )
    }

    @Test
    fun `the refusal copy names the relay-only cause`() {
        assertEquals(
            FlashCallRefusalText.RELAY_ONLY_WITHOUT_RELAY,
            FlashCallRefusalText.forRefusal(relayOnly = true, relayAvailable = false),
        )
        assertEquals(
            FlashCallRefusalText.GENERIC,
            FlashCallRefusalText.forRefusal(relayOnly = true, relayAvailable = true),
        )
        assertEquals(
            FlashCallRefusalText.GENERIC_VIDEO,
            FlashCallRefusalText.forRefusal(relayOnly = false, relayAvailable = true, video = true),
        )
        assertEquals(
            FlashCallRefusalText.RELAY_ONLY_WITHOUT_RELAY,
            FlashCallRefusalText.forRefusal(relayOnly = true, relayAvailable = false, video = true),
        )
    }
}
