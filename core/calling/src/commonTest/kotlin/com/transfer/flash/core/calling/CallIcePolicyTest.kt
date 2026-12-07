package com.transfer.flash.core.calling

import com.transfer.flash.core.common.perf.FlashPerformanceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pure tests for the tiered ICE pre-gather policy (see [CallIcePolicy]). */
class CallIcePolicyTest {

    @Test
    fun `a constrained device never pre-gathers on any route`() {
        for (mode in listOf(FlashPerformanceMode.LOW, FlashPerformanceMode.ULTRA_LOW)) {
            assertTrue(CallIcePolicy.isLowPower(mode))
            assertEquals(
                0,
                CallIcePolicy.iceCandidatePoolSizeFor(lowPower = true, lanOnly = false, groupLegs = 1),
                "LOW/ULTRA_LOW must not spend cores on candidate gathering",
            )
            assertEquals(0, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = true, lanOnly = true))
            assertEquals(0, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = true, lanOnly = false, groupLegs = 4))
        }
    }

    @Test
    fun `a medium or high tier pre-gathers only on a relayed route`() {
        for (mode in listOf(FlashPerformanceMode.MEDIUM, FlashPerformanceMode.HIGH)) {
            assertEquals(false, CallIcePolicy.isLowPower(mode))
            assertEquals(0, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = true))
            assertEquals(2, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false))
        }
    }

    @Test
    fun `a direct route gathers nothing because there is no round trip to hide`() {
        assertEquals(CallIcePolicy.DIRECT_ROUTE, 0)
        assertEquals(
            CallIcePolicy.NO_PREFETCH,
            CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = true, groupLegs = 3),
        )
    }

    @Test
    fun `one relay leg pre-gathers two and every group leg pre-gathers one`() {
        // ADR-381: MaxBundle uses one transport per connection; a 1:1 call keeps one spare set for an
        // ICE restart, a group leg does not (N legs already hold N allocations).
        assertEquals(CallIcePolicy.RELAY_ROUTE, 2)
        assertEquals(CallIcePolicy.GROUP_LEG_ROUTE, 1)
        assertEquals(2, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false, groupLegs = 1))
        assertEquals(1, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false, groupLegs = 2))
        assertEquals(1, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false, groupLegs = 3))
        assertEquals(1, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false, groupLegs = 1_000))
    }

    @Test
    fun `the per-leg pool never grows with the group`() {
        val oneToOne = CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false, groupLegs = 1)
        for (legs in 2..32) {
            val perLeg = CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false, groupLegs = legs)
            assertTrue(perLeg <= oneToOne, "legs=$legs perLeg=$perLeg")
        }
    }

    @Test
    fun `a nonsensical leg count is treated as one leg and the result never exceeds the ceiling`() {
        assertEquals(2, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false, groupLegs = 0))
        assertEquals(2, CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false, groupLegs = -5))
        for (legs in 0..64) {
            val pool = CallIcePolicy.iceCandidatePoolSizeFor(lowPower = false, lanOnly = false, groupLegs = legs)
            assertTrue(pool in 0..CallIcePolicy.MAX_POOL, "pool=$pool legs=$legs")
        }
    }

    @Test
    fun `the low-power truth table names exactly the two constrained tiers`() {
        val lowPower = FlashPerformanceMode.entries.filter { CallIcePolicy.isLowPower(it) }
        assertEquals(listOf(FlashPerformanceMode.ULTRA_LOW, FlashPerformanceMode.LOW), lowPower)
        assertEquals(false, CallIcePolicy.isLowPower(FlashPerformanceMode.MEDIUM))
        assertEquals(false, CallIcePolicy.isLowPower(FlashPerformanceMode.HIGH))
    }

    private fun server(vararg urls: String) = CallIceServerSpec(urls = urls.toList()).toWebRtcIceServer()

    @Test
    fun `a normal off-LAN call with a TURN server pre-gathers`() {
        // The regression this pins: the caller used to derive "LAN only" from
        // `iceTransportPolicy != Relay`, so a DIRECT_PREFERRED_RELAY_FALLBACK call with TURN ran
        // `All` and gathered nothing even though it had a TURN round trip to hide.
        val servers = listOf(server("stun:stun.flash.local:3478", "turn:turn.flash.local:3478"))

        assertEquals(2, CallIcePolicy.poolForRoute(lowPower = false, iceServers = servers))
        assertEquals(1, CallIcePolicy.poolForRoute(lowPower = false, iceServers = servers, groupLegs = 2))
        assertEquals(1, CallIcePolicy.poolForRoute(lowPower = false, iceServers = servers, groupLegs = 9))
    }

    @Test
    fun `a STUN-only or server-less route pre-gathers nothing`() {
        assertEquals(
            0,
            CallIcePolicy.poolForRoute(
                lowPower = false,
                iceServers = listOf(server("stun:stun.flash.local:3478")),
            ),
            "no TURN means no relay round trip to hide",
        )
        assertEquals(0, CallIcePolicy.poolForRoute(lowPower = false, iceServers = emptyList()))
    }

    @Test
    fun `a constrained tier never pre-gathers even with TURN`() {
        val servers = listOf(server("turn:turn.flash.local:3478"))

        assertEquals(0, CallIcePolicy.poolForRoute(lowPower = true, iceServers = servers, groupLegs = 4))
    }

    @Test
    fun `only turn and turns URLs count as a relay`() {
        assertTrue(CallIcePolicy.hasRelayServer(listOf(server("turn:turn.flash.local:3478"))))
        assertTrue(CallIcePolicy.hasRelayServer(listOf(server("TURNS:turn.flash.local:5349"))))
        assertFalse(CallIcePolicy.hasRelayServer(listOf(server("stun:stun.flash.local:3478"))))
        assertFalse(CallIcePolicy.hasRelayServer(emptyList()))
    }
}
