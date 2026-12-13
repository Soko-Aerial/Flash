package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.IceTransportPolicy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * CFTURN-05, the client half (INTERNET-CALLS-CLOUDFLARE-PLAN §2: "offline and LAN calls never touch Cloudflare"). The hub only
 * asks its TURN provider (Cloudflare or coturn) inside `GET /api/v1/calls/ice-config`, so a call that never fetches a fresh ICE
 * configuration and gathers with no ICE servers cannot reach Cloudflare at all:
 * - a LAN call with the relay-only setting off reads only the cached configuration (no request to the hub) and gathers with
 *   **no** ICE servers, even when that cached configuration holds Cloudflare's TURN URLs, so no TURN allocation is made;
 * - a device with no hub (offline, not enrolled) reads neither.
 * The server half (the only path from a request to a provider) is `CloudflareIsolationTest` in `:server:calls`.
 *
 * Written without a build, not compiled or run.
 */
class LanCallNeverTouchesTurnTest {
    private val cloudflare = HubCallIceSnapshot(
        offLanCallingSupported = true,
        mediaPolicy = "DIRECT_PREFERRED_RELAY_FALLBACK",
        iceServers = listOf(
            CallIceServerSpec(listOf("stun:stun.cloudflare.com:3478")),
            CallIceServerSpec(listOf("turn:turn.cloudflare.com:3478?transport=udp", "turns:turn.cloudflare.com:443?transport=tcp"), "u", "c"),
        ),
        ttlSeconds = 7_200L,
    )

    @Test
    fun aLanCallFetchesNothingAndGathersWithNoIceServers() = runTest {
        var fresh = 0
        val res = resolvePeerCallIce(
            userRelayOnly = false, isRevoked = false, isEnrolled = true, hasLanSession = true, discoveredOnLan = true,
            isHubConnected = true, peerSupportsOffLanCalling = true,
            cachedConfig = { cloudflare }, freshConfig = { fresh++; cloudflare },
        )
        val ready = assertIs<CallIceResolution.Ready>(res)
        assertEquals(0, fresh, "no ice-config request, so the hub never asks Cloudflare")
        assertTrue(ready.iceServers.isEmpty(), "no TURN server, so no allocation on Cloudflare either")
        assertEquals(IceTransportPolicy.All, ready.iceTransportPolicy)
        assertEquals(false, ready.isOffLan)
    }

    @Test
    fun aDeviceWithoutAHubReadsNoConfigurationAtAll() = runTest {
        var reads = 0
        val res = resolvePeerCallIce(
            userRelayOnly = false, isRevoked = false, isEnrolled = false, hasLanSession = true, discoveredOnLan = true,
            isHubConnected = false, peerSupportsOffLanCalling = false,
            cachedConfig = { reads++; cloudflare }, freshConfig = { reads++; cloudflare },
        )
        assertEquals(0, reads)
        assertTrue(assertIs<CallIceResolution.Ready>(res).iceServers.isEmpty())
    }
}
