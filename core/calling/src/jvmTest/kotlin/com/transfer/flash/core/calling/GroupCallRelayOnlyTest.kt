package com.transfer.flash.core.calling

import com.transfer.flash.core.calling.protocol.CallWireFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/**
 * F5: a group call must be refused **before** the session exists.
 *
 * `FlashGroupCallSession.startOutgoing` acquires the microphone and then fans out `GroupInvite`;
 * `joinExisting` acquires it and then sends `GroupJoin`. Resolving ICE only per leg (the old
 * behaviour) left the media open and the invites sent when no route existed at all — for example
 * the relay-only switch with no TURN server, which `resolveCallIce` refuses for every peer.
 */
class GroupCallRelayOnlyTest {

    private fun coordinator(
        scope: CoroutineScope,
        sent: MutableList<Pair<String, CallWireFrame>>,
        ice: suspend (String) -> CallIceResolution,
    ) = CallCoordinator(
        localDeviceId = "me",
        localName = "Me",
        scope = scope,
        sendFrame = { frame, peerId ->
            sent += peerId to frame
            true
        },
        isGroupMember = { _, _ -> true },
        callIceResolver = ice,
    )

    private fun readyLan(): CallIceResolution = CallRouteCapabilities(
        isDirectLanReachable = true,
        isHubConnected = false,
        hubSupportsOffLanCalling = false,
        peerSupportsOffLanCalling = false,
        isPeerRevoked = false,
    ).resolveCallIce()

    private fun refused(): CallIceResolution =
        CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE)

    @Test
    fun `a group call is refused before any invite when no member has a usable route`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sent = mutableListOf<Pair<String, CallWireFrame>>()
        val coordinator = coordinator(scope, sent) { refused() }
        try {
            assertFalse(coordinator.startGroupCall("g", "G", listOf("a", "b"), video = false))
            assertFalse(coordinator.joinGroupCall("g", "call-1", listOf("a", "b"), video = false))

            assertTrue(sent.isEmpty(), "no GroupInvite/GroupJoin may leave the device")
            assertNull(coordinator.activeCall.value)
            assertTrue(coordinator.ongoingGroupCalls.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `only members with a usable route are planned and the rest are noted`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = coordinator(scope, mutableListOf()) { id ->
            if (id == "a") readyLan() else refused()
        }
        try {
            val plan = coordinator.resolveGroupIce(listOf("a", "b"), "start", "g")

            assertEquals(listOf("a"), plan.reachable)
            assertEquals(setOf("a"), plan.resolved.keys)
            assertTrue(plan.resolved.getValue("a") is CallIceResolution.Ready)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a fully reachable plan keeps every member`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = coordinator(scope, mutableListOf()) { readyLan() }
        try {
            val plan = coordinator.resolveGroupIce(listOf("a", "b"), "join", "g")

            assertEquals(listOf("a", "b"), plan.reachable)
            assertEquals(2, plan.resolved.size)
        } finally {
            scope.cancel()
        }
    }
}
