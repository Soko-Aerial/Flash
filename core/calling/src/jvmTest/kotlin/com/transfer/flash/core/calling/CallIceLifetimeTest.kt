package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.IceTransportPolicy
import com.transfer.flash.core.calling.model.FlashCallDirection
import com.transfer.flash.core.calling.model.FlashCallLogEntry
import com.transfer.flash.core.calling.protocol.CallFrameCodec
import com.transfer.flash.core.calling.protocol.CallWireFrame
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * ADR-381: how a call's ICE configuration is resolved over the call's whole life.
 *
 * - A group plan's pre-flight resolution is used once, then every later request (TURN renewal, leg
 *   rebuild, inbound re-offer) resolves fresh credentials (finding 2).
 * - The relay-only value is frozen at call start (finding 6).
 * - A group leg pre-gathers one candidate set, a 1:1 relayed call two (finding 5).
 * - Group members resolve concurrently (finding 7).
 * - An incoming call refused for want of a route leaves a missed-call row (finding 4).
 */
class CallIceLifetimeTest {

    private fun turnReady(username: String, relay: Boolean = false): CallIceResolution = CallRouteCapabilities(
        isDirectLanReachable = false,
        isHubConnected = true,
        hubSupportsOffLanCalling = true,
        peerSupportsOffLanCalling = true,
        isPeerRevoked = false,
        iceServers = listOf(CallIceServerSpec(listOf("turn:turn.flash.local:3478"), username, "secret")),
        userRelayOnly = relay,
    ).resolveCallIce(ttlSeconds = 600L)

    private fun refused(reason: OffLanCallEligibility.Unavailable.Reason) = CallIceResolution.Unavailable(reason)

    private class Rig(
        val relayOnly: () -> Boolean? = { false },
        val trusted: Boolean = true,
        val resolver: suspend (String, Boolean?) -> CallIceResolution,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sent = CopyOnWriteArrayList<Pair<String, CallWireFrame>>()
        val logs = CopyOnWriteArrayList<FlashCallLogEntry>()
        val coordinator = CallCoordinator(
            localDeviceId = "me",
            localName = "Me",
            scope = scope,
            sendFrame = { frame, peerId ->
                sent += peerId to frame
                true
            },
            isTrustedPeer = { trusted },
            isGroupMember = { _, _ -> trusted },
            onCallLog = { logs += it },
            userRelayOnly = relayOnly,
            callRouteResolver = resolver,
        )
    }

    private fun rig(
        relayOnly: () -> Boolean? = { false },
        trusted: Boolean = true,
        resolver: suspend (String, Boolean?) -> CallIceResolution,
        block: suspend (Rig) -> Unit,
    ) = runBlocking {
        val r = Rig(relayOnly, trusted, resolver)
        try {
            block(r)
        } finally {
            r.scope.cancel()
        }
    }

    private fun ready(res: CallIceResolution): CallIceResolution.Ready = assertIs<CallIceResolution.Ready>(res)

    @Test
    fun `a group plan's pre-flight answer is used once and every later leg resolution renews`() {
        val calls = AtomicInteger()
        rig(resolver = { _, _ -> turnReady("u-${calls.incrementAndGet()}") }) { r ->
            val plan = r.coordinator.resolveGroupIce(listOf("a", "b"), "start", "g")
            assertEquals(2, calls.get())
            val source = r.coordinator.iceSourceForTesting(relayOnly = false, initial = plan.resolved, groupLegs = 2)

            // The leg's first connection gets the planned configuration without another lookup.
            val first = ready(source.resolve("a"))
            assertEquals(2, calls.get())
            assertEquals(ready(plan.resolved.getValue("a")), first)

            // A TURN renewal, a rebuild or a re-offer must get fresh credentials, not the snapshot again.
            val renewed = ready(source.resolve("a"))
            val again = ready(source.resolve("a"))
            assertEquals(4, calls.get())
            assertEquals("u-3", renewed.iceServers.single().username)
            assertEquals("u-4", again.iceServers.single().username)
        }
    }

    @Test
    fun `the relay-only value read at call start is the one every later resolution uses`() {
        var setting: Boolean? = false
        val seen = CopyOnWriteArrayList<Boolean?>()
        rig(relayOnly = { setting }, resolver = { _, relay -> seen += relay; turnReady("u", relay == true) }) { r ->
            val source = r.coordinator.iceSourceForTesting(relayOnly = setting)
            assertEquals(IceTransportPolicy.All, ready(source.resolve("p")).iceTransportPolicy)

            // The user turns the switch ON mid-call: the live call keeps its policy (ADR-381) …
            setting = true
            assertEquals(IceTransportPolicy.All, ready(source.resolve("p")).iceTransportPolicy)
            // … and the next call picks the new value up.
            val next = r.coordinator.iceSourceForTesting(relayOnly = setting)
            assertEquals(IceTransportPolicy.Relay, ready(next.resolve("p")).iceTransportPolicy)

            assertEquals(listOf<Boolean?>(false, false, true), seen.toList())
        }
    }

    @Test
    fun `a call that started relay-only stays relay-only when the switch is turned off`() {
        var setting: Boolean? = true
        rig(relayOnly = { setting }, resolver = { _, relay -> turnReady("u", relay != false) }) { r ->
            val source = r.coordinator.iceSourceForTesting(relayOnly = setting)
            setting = false
            assertEquals(IceTransportPolicy.Relay, ready(source.resolve("p")).iceTransportPolicy)
        }
    }

    @Test
    fun `a group leg pre-gathers one candidate set and a relayed 1-1 call two`() {
        rig(resolver = { _, _ -> turnReady("u") }) { r ->
            val group = r.coordinator.resolveGroupIce(listOf("a", "b", "c"), "start", "g")
            group.resolved.values.forEach {
                assertEquals(CallIcePolicy.GROUP_LEG_ROUTE, ready(it).rtcConfiguration.iceCandidatePoolSize)
            }
            // A rebuilt leg of the same call computes the same pool as the pre-flight.
            val source = r.coordinator.iceSourceForTesting(relayOnly = false, groupLegs = 3)
            assertEquals(CallIcePolicy.GROUP_LEG_ROUTE, ready(source.resolve("a")).rtcConfiguration.iceCandidatePoolSize)

            val oneToOne = r.coordinator.iceSourceForTesting(relayOnly = false)
            assertEquals(CallIcePolicy.RELAY_ROUTE, ready(oneToOne.resolve("a")).rtcConfiguration.iceCandidatePoolSize)
        }
    }

    @Test
    fun `group members are resolved concurrently, not one timeout after another`() {
        val entered = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        rig(resolver = { _, _ ->
            entered.incrementAndGet()
            gate.await()
            turnReady("u")
        }) { r ->
            val plan = r.scope.async { r.coordinator.resolveGroupIce(listOf("a", "b", "c"), "start", "g") }
            // Sequential resolution would park on the first member and never let the others in.
            withTimeout(5_000L) { while (entered.get() < 3) delay(5L) }
            gate.complete(Unit)
            assertEquals(listOf("a", "b", "c"), plan.await().reachable)
        }
    }

    @Test
    fun `a refused start names the first member's reason`() {
        rig(resolver = { _, _ -> refused(OffLanCallEligibility.Unavailable.Reason.HUB_DISCONNECTED) }) { r ->
            assertFalse(r.coordinator.startGroupCall("g", "G", listOf("a", "b"), video = false))
            assertEquals(
                CallStartRefusal.NoRoute(OffLanCallEligibility.Unavailable.Reason.HUB_DISCONNECTED),
                r.coordinator.lastStartRefusal,
            )
            assertFalse(r.coordinator.startCall("a", "A", video = false))
            assertEquals(
                CallStartRefusal.NoRoute(OffLanCallEligibility.Unavailable.Reason.HUB_DISCONNECTED),
                r.coordinator.lastStartRefusal,
            )
            assertTrue(r.sent.isEmpty())
        }
        rig(trusted = false, resolver = { _, _ -> turnReady("u") }) { r ->
            assertFalse(r.coordinator.startCall("a", "A", video = false))
            assertEquals(CallStartRefusal.NotCallable, r.coordinator.lastStartRefusal)
            assertFalse(r.coordinator.startGroupCall("g", "G", listOf("a"), video = false))
            assertEquals(CallStartRefusal.NotCallable, r.coordinator.lastStartRefusal)
        }
    }

    @Test
    fun `an incoming call refused for want of a route becomes a missed-call row`() {
        rig(resolver = { _, _ -> refused(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE) }) { r ->
            val invite = CallWireFrame.Invite(callId = "c1", from = "peer", callerName = "Peer", video = true)
            assertTrue(r.coordinator.onInboundText("peer", CallFrameCodec.encode(invite)))

            assertNull(r.coordinator.activeCall.value, "nothing rings")
            assertIs<CallWireFrame.Decline>(r.sent.single().second)
            val row = r.logs.single()
            assertEquals("c1", row.callId)
            assertEquals("peer", row.peerId)
            assertEquals(FlashCallDirection.INCOMING, row.direction)
            assertTrue(row.missed)
            assertTrue(row.video)
            assertNull(row.groupId)
        }
    }

    @Test
    fun `an incoming group call refused for want of a route leaves one missed-call row in the group`() {
        rig(resolver = { _, _ -> refused(OffLanCallEligibility.Unavailable.Reason.HUB_DISCONNECTED) }) { r ->
            val invite = CallWireFrame.GroupInvite(
                callId = "gc1",
                from = "peer",
                groupId = "g",
                callerName = "Peer",
                video = false,
                members = listOf("peer", "me", "other"),
            )
            val text = CallFrameCodec.encode(invite)
            assertTrue(r.coordinator.onInboundText("peer", text))
            // The caller retries its invite: still one row, no second decline storm.
            assertTrue(r.coordinator.onInboundText("peer", text))

            assertNull(r.coordinator.activeCall.value)
            assertEquals(1, r.sent.count { it.second is CallWireFrame.GroupDecline })
            val row = r.logs.single()
            assertEquals("g", row.groupId)
            assertEquals("peer", row.peerId)
            assertTrue(row.missed)
        }
    }
}
