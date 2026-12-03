@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.hub

import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.HubPeerStanding
import com.transfer.flash.core.security.enterprise.UnsealedPayload
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Multiplatform (commonTest -> jvmTest + androidHostTest) unit tests for [HubChatBridge] Phase 2 D2(b) & D2(e)
 * targeted refresh hooks.
 */
class HubChatBridgeRefreshTest {

    private class MutableClock(var now: Long = 1_700_000_000_000L) : FlashTimeSource {
        override fun nowMs(): Long = now
    }

    private class FakeSealing(
        var status: HubSealingStatus = HubSealingStatus.NOT_PUBLISHED,
        var openResult: UnsealedPayload? = null,
        var mayClearOnOpenFailure: Boolean = false,
    ) : HubSealingPort {
        override suspend fun canSealFor(recipientDeviceId: String): Boolean = status == HubSealingStatus.AVAILABLE
        override suspend fun statusFor(recipientDeviceId: String): HubSealingStatus = status
        override suspend fun seal(
            recipientDeviceId: String,
            msgId: String,
            sentAt: Long,
            innerType: String,
            body: String,
        ): String? = null

        override suspend fun open(
            senderDeviceId: String,
            msgId: String,
            sentAt: Long,
            payload: String,
        ): UnsealedPayload? = openResult

        override suspend fun openFailureMayClear(senderDeviceId: String): Boolean = mayClearOnOpenFailure
    }

    @Test
    fun d2eRefreshesOnceAfterTwoMinutesWithUnchangedReasonThenWaits() = runTest {
        val clock = MutableClock()
        val relay = FakeHubRelay()
        val refreshed = mutableListOf<String>()
        val sealing = FakeSealing(status = HubSealingStatus.NOT_PUBLISHED)
        val bridge = HubChatBridge(
            localDeviceId = "local",
            port = relay,
            timeSource = clock,
            contentViaHub = { false },
            sealing = sealing,
            standing = { HubPeerStanding.MEMBER },
            refreshPeer = { id -> refreshed += id },
        )

        // Initial refusal (NEEDS_UPDATE) -> starts 2-minute timer.
        assertFalse(bridge.canCarry("peer-1"))
        assertEquals(emptyList(), refreshed)

        // Up to exactly 2 minutes -> still no refresh.
        clock.now += HubChatBridge.STALE_WAIT_REFRESH_MS
        assertFalse(bridge.canCarry("peer-1"))
        assertEquals(emptyList(), refreshed)

        // Past 2 minutes -> refreshes exactly once.
        clock.now += 1L
        assertFalse(bridge.canCarry("peer-1"))
        assertEquals(listOf("peer-1"), refreshed)

        // Further ticks with the same unchanged reason -> stays at 1 ("one refresh, then wait").
        clock.now += 5L * 60_000L
        assertFalse(bridge.canCarry("peer-1"))
        assertEquals(listOf("peer-1"), refreshed)

        // Reason changes (NEEDS_UPDATE -> KEY_CHANGED) -> resets 2-minute timer for the new reason.
        sealing.status = HubSealingStatus.KEY_CHANGED
        assertFalse(bridge.canCarry("peer-1"))
        clock.now += HubChatBridge.STALE_WAIT_REFRESH_MS + 1L
        assertFalse(bridge.canCarry("peer-1"))
        assertEquals(listOf("peer-1", "peer-1"), refreshed)
    }

    @Test
    fun d2eDoesNotRefreshWhenRelayNotUsableAndSupportsPostRestartQueuedForMs() = runTest {
        val clock = MutableClock()
        val relay = FakeHubRelay().apply { usable = false }
        val refreshed = mutableListOf<String>()
        val sealing = FakeSealing(status = HubSealingStatus.KEY_CHANGED)
        val bridge = HubChatBridge(
            localDeviceId = "local",
            port = relay,
            timeSource = clock,
            sealing = sealing,
            standing = { HubPeerStanding.MEMBER },
            refreshPeer = { id -> refreshed += id },
        )

        // Relay offline (NOT_USABLE) for > 2 minutes must not trigger peer refresh.
        assertFalse(bridge.canCarry("peer-2"))
        clock.now += HubChatBridge.STALE_WAIT_REFRESH_MS + 10_000L
        assertFalse(bridge.canCarry("peer-2"))
        assertTrue(refreshed.isEmpty())

        // Relay comes online with a post-restart message already queued > 2 minutes.
        relay.usable = true
        assertFalse(bridge.canCarry("peer-2"))
        assertTrue(bridge.refreshIfWaitStale("peer-2", HubChatBridge.STALE_WAIT_REFRESH_MS + 1L))
        assertEquals(listOf("peer-2"), refreshed)
        assertFalse(bridge.refreshIfWaitStale("peer-2", HubChatBridge.STALE_WAIT_REFRESH_MS + 5_000L))
        assertEquals(listOf("peer-2"), refreshed)
    }

    @Test
    fun d2bOpenFailureInvokesRefreshPeerForSender() = runTest {
        val clock = MutableClock()
        val relay = FakeHubRelay()
        val refreshed = mutableListOf<String>()
        val sealing = FakeSealing(openResult = null, mayClearOnOpenFailure = false)
        val bridge = HubChatBridge(
            localDeviceId = "local",
            port = relay,
            timeSource = clock,
            sealing = sealing,
            standing = { HubPeerStanding.MEMBER },
            refreshPeer = { id -> refreshed += id },
        )
        val sink = object : HubInboundSink {
            override suspend fun direct(frame: com.transfer.flash.core.messaging.protocol.MessageWireFrame, from: String) = Unit
            override suspend fun group(frame: com.transfer.flash.core.messaging.protocol.GroupWireFrame, from: String) = Unit
        }

        val outcome = bridge.handleInbound(
            HubInbound(
                from = "sender-1",
                id = "msg-1",
                type = com.transfer.flash.core.security.enterprise.HubSealing.ENVELOPE_TYPE,
                sentAt = clock.now,
                payload = "bad-envelope",
            ),
            sink,
        )
        assertEquals(HubInboundOutcome.REJECTED, outcome)
        assertEquals(listOf("sender-1"), refreshed)
    }
}
