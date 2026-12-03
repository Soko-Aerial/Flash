@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.hub

import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashLogLevel
import com.transfer.flash.core.common.logging.FlashLogSink
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.HubPeerStanding
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.security.enterprise.UnsealedPayload
import kotlinx.coroutines.test.runTest
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Phase 0 step 1a (`hub.carry` probe): verifies that 1:1 carry refusals emit
 * `hub.carry peer=<8 chars> result=refused reason=<...>` once per peer per reason change
 * and never include message content.
 */
class HubCarryProbeTest {

    private val clock = object : FlashTimeSource {
        override fun nowMs(): Long = 1_700_000_000_000L
    }

    private val probes = ConcurrentLinkedQueue<String>()
    private var previousLevel = FlashLogLevel.INFO

    @BeforeTest
    fun installProbeSink() {
        previousLevel = FlashLog.minLevel()
        FlashLog.setMinLevel(FlashLogLevel.INFO)
        FlashLog.installSink(
            FlashLogSink { _, tag, message, _ ->
                if (tag == FlashProbe.TAG) probes += message
            },
        )
    }

    @AfterTest
    fun restoreProbeSink() {
        FlashLog.setMinLevel(previousLevel)
        FlashLog.installSink(FlashLogSink { _, _, _, _ -> })
    }

    private fun carryProbes(): List<String> = probes.filter { it.startsWith("hub.carry ") }

    private class MutableHubSealing(
        val statuses: MutableMap<String, HubSealingStatus> = mutableMapOf(),
        var confirmResult: Boolean = false,
    ) : HubSealingPort {
        override suspend fun canSealFor(recipientDeviceId: String): Boolean =
            statusFor(recipientDeviceId) == HubSealingStatus.AVAILABLE

        override suspend fun statusFor(recipientDeviceId: String): HubSealingStatus =
            statuses[recipientDeviceId] ?: HubSealingStatus.NOT_PUBLISHED

        override suspend fun confirmKeyChange(recipientDeviceId: String, expectedFingerprint: String): Boolean =
            confirmResult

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
        ): UnsealedPayload? = null
    }

    @Test
    fun emitsOncePerReasonChangeAcrossAllRefusalReasons() = runTest {
        val relay = FakeHubRelay()
        var currentStanding = HubPeerStanding.UNKNOWN
        val sealing = MutableHubSealing()
        val peerId = "adb2d87d-1122-3344-5566-77889900aabb"
        val bridge = HubChatBridge(
            localDeviceId = "local-dev-01",
            port = relay,
            timeSource = clock,
            contentViaHub = { false },
            sealing = sealing,
            standing = { currentStanding },
        )

        // 1. NOT_USABLE (repeats in retry loop must not duplicate)
        relay.usable = false
        assertFalse(bridge.canCarry(peerId))
        assertFalse(bridge.canCarry(peerId))
        assertFalse(bridge.canCarry(peerId))

        // 2. STANDING_UNKNOWN
        relay.usable = true
        currentStanding = HubPeerStanding.UNKNOWN
        assertFalse(bridge.canCarry(peerId))
        assertFalse(bridge.canCarry(peerId))

        // 3. STANDING_UNAVAILABLE
        currentStanding = HubPeerStanding.UNAVAILABLE
        assertFalse(bridge.canCarry(peerId))
        assertFalse(bridge.canCarry(peerId))

        // 4. NEEDS_UPDATE (MEMBER, sealing present, NOT_PUBLISHED, contentViaHub=false)
        currentStanding = HubPeerStanding.MEMBER
        sealing.statuses[peerId] = HubSealingStatus.NOT_PUBLISHED
        assertFalse(bridge.canCarry(peerId))
        assertFalse(bridge.canCarry(peerId))

        // 5. KEY_CHANGED
        sealing.statuses[peerId] = HubSealingStatus.KEY_CHANGED
        assertFalse(bridge.canCarry(peerId))
        assertFalse(bridge.canCarry(peerId))

        // 6. IDENTITY_MISMATCH
        sealing.statuses[peerId] = HubSealingStatus.IDENTITY_MISMATCH
        assertFalse(bridge.canCarry(peerId))
        assertFalse(bridge.canCarry(peerId))

        // 7. Transition back to an earlier reason emits again
        currentStanding = HubPeerStanding.UNKNOWN
        assertFalse(bridge.canCarry(peerId))

        // 8. SWITCHED_OFF (sealing == null, contentViaHub=false)
        val noSealingBridge = HubChatBridge(
            localDeviceId = "local-dev-01",
            port = relay,
            timeSource = clock,
            contentViaHub = { false },
            sealing = null,
            standing = { HubPeerStanding.MEMBER },
        )
        assertFalse(noSealingBridge.canCarry(peerId))
        assertFalse(noSealingBridge.canCarry(peerId))

        assertEquals(
            listOf(
                "hub.carry peer=adb2d87d result=refused reason=NOT_USABLE",
                "hub.carry peer=adb2d87d result=refused reason=STANDING_UNKNOWN",
                "hub.carry peer=adb2d87d result=refused reason=STANDING_UNAVAILABLE",
                "hub.carry peer=adb2d87d result=refused reason=NEEDS_UPDATE",
                "hub.carry peer=adb2d87d result=refused reason=KEY_CHANGED",
                "hub.carry peer=adb2d87d result=refused reason=IDENTITY_MISMATCH",
                "hub.carry peer=adb2d87d result=refused reason=STANDING_UNKNOWN",
                "hub.carry peer=adb2d87d result=refused reason=SWITCHED_OFF",
            ),
            carryProbes(),
        )
    }

    @Test
    fun tracksEachPeerIndependentlyAndResetsAfterSuccessOrKeyConfirmation() = runTest {
        val relay = FakeHubRelay()
        val standings = mutableMapOf(
            "samepref-peer-alpha" to HubPeerStanding.UNKNOWN,
            "samepref-peer-beta" to HubPeerStanding.UNAVAILABLE,
        )
        val sealing = MutableHubSealing(confirmResult = true)
        val bridge = HubChatBridge(
            localDeviceId = "local-dev-01",
            port = relay,
            timeSource = clock,
            contentViaHub = { false },
            sealing = sealing,
            standing = { standings[it] ?: HubPeerStanding.UNKNOWN },
        )

        // Two peers sharing the same 8-char prefix are still tracked independently by full device id.
        assertFalse(bridge.canCarry("samepref-peer-alpha"))
        assertFalse(bridge.canCarry("samepref-peer-beta"))
        assertFalse(bridge.canCarry("samepref-peer-alpha"))
        assertFalse(bridge.canCarry("samepref-peer-beta"))

        // Peer alpha becomes carryable -> resets refusal tracking without emitting a probe.
        standings["samepref-peer-alpha"] = HubPeerStanding.MEMBER
        sealing.statuses["samepref-peer-alpha"] = HubSealingStatus.AVAILABLE
        assertTrue(bridge.canCarry("samepref-peer-alpha"))

        // Peer alpha becomes STANDING_UNKNOWN again -> logs once again.
        standings["samepref-peer-alpha"] = HubPeerStanding.UNKNOWN
        assertFalse(bridge.canCarry("samepref-peer-alpha"))

        // Key change -> confirmed -> immediate new key change logs again.
        standings["samepref-peer-alpha"] = HubPeerStanding.MEMBER
        sealing.statuses["samepref-peer-alpha"] = HubSealingStatus.KEY_CHANGED
        assertFalse(bridge.canCarry("samepref-peer-alpha"))
        assertTrue(bridge.confirmKeyChange("samepref-peer-alpha", "FP-NEW"))
        assertFalse(bridge.canCarry("samepref-peer-alpha"))

        assertEquals(
            listOf(
                "hub.carry peer=samepref result=refused reason=STANDING_UNKNOWN",
                "hub.carry peer=samepref result=refused reason=STANDING_UNAVAILABLE",
                "hub.carry peer=samepref result=refused reason=STANDING_UNKNOWN",
                "hub.carry peer=samepref result=refused reason=KEY_CHANGED",
                "hub.carry peer=samepref result=refused reason=KEY_CHANGED",
            ),
            carryProbes(),
        )
    }

    @Test
    fun groupChecksDoNotEmitOrResetDirectPeerProbes() = runTest {
        val relay = FakeHubRelay()
        val peerId = "peer1234-full-device-id"
        var currentStanding = HubPeerStanding.UNKNOWN
        val bridge = HubChatBridge(
            localDeviceId = "local-dev-01",
            port = relay,
            timeSource = clock,
            contentViaHub = { true },
            sealing = null,
            standing = { currentStanding },
            groupE2eeMode = { HubChatBridge.GROUP_E2EE_MODE_HUB_INSPECTABLE },
        )

        assertFalse(bridge.canCarry(peerId, group = true))
        assertTrue(carryProbes().isEmpty(), "group=true refusals must not emit 1:1 hub.carry probes")

        assertFalse(bridge.canCarry(peerId, group = false))
        assertEquals(1, carryProbes().size)

        // Group carry succeeds while 1:1 standing is MEMBER, then returns to UNKNOWN.
        currentStanding = HubPeerStanding.MEMBER
        assertTrue(bridge.canCarry(peerId, group = true))

        currentStanding = HubPeerStanding.UNKNOWN
        assertFalse(bridge.canCarry(peerId, group = false))

        assertEquals(
            listOf("hub.carry peer=peer1234 result=refused reason=STANDING_UNKNOWN"),
            carryProbes(),
        )
    }

    @Test
    fun probeContainsNoMessageContentOrFullPeerId() = runTest {
        val relay = FakeHubRelay()
        val fullPeerId = "peer9999-secret-suffix"
        val secretText = "classified-budget-memo-42"
        val bridge = HubChatBridge(
            localDeviceId = "local-dev-01",
            port = relay,
            timeSource = clock,
            contentViaHub = { false },
            sealing = ScriptedHubSealing(HubSealingStatus.KEY_CHANGED),
            standing = { HubPeerStanding.MEMBER },
        )

        val frame = MessageWireFrame.TextMessage(
            localId = "msg-1",
            conversationId = fullPeerId,
            senderId = "local-dev-01",
            senderName = "Local",
            text = secretText,
            sentAt = 1_700_000_000_000L,
        )
        assertFalse(bridge.canCarry(fullPeerId))
        assertFalse(bridge.sendDirect(fullPeerId, frame.localId, frame.sentAt, frame))

        val lines = carryProbes()
        assertEquals(1, lines.size)
        val line = lines.single()
        assertEquals("hub.carry peer=peer9999 result=refused reason=KEY_CHANGED", line)
        assertFalse(line.contains(secretText))
        assertFalse(line.contains("secret-suffix"))
    }
}
