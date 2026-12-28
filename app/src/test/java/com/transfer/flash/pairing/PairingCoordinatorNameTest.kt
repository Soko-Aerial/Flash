@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.pairing

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.security.pairing.FlashPairingFrame
import com.transfer.flash.core.security.pairing.PairingWireCodec
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.core.security.trust.VouchVerdict
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Verifies Phase 4 Android `PairingCoordinator` name handling:
 * - Duplicate trusted peer names receive a 4-char fingerprint suffix in [NearbyTrustedPeerUi] (A4.6)
 * - Unique trusted peer names remain unsuffixed
 * - [peerNameResolver] overrides stale trust-store names on display and revoke notices (A4.1)
 * - [PairingCoordinator.updateLocalName] cleans dirty names and rejects control-only input
 */
class PairingCoordinatorNameTest {

    private class FakeTrustStore : FlashTrustStore {
        val trusted = ConcurrentHashMap<FlashDeviceId, String>()
        val pins = ConcurrentHashMap<FlashDeviceId, String>()
        val verified: MutableSet<FlashDeviceId> = ConcurrentHashMap.newKeySet()

        override fun vouchingGroups(deviceId: FlashDeviceId): Set<String> = emptySet()
        override fun applyVouch(deviceId: FlashDeviceId, fingerprintHex: String, groupId: String): VouchVerdict =
            VouchVerdict.INVALID
        override fun revokeVouch(deviceId: FlashDeviceId, groupId: String) = Unit
        override fun isTrusted(deviceId: FlashDeviceId): Boolean = trusted.containsKey(deviceId)
        override fun isRevoked(deviceId: FlashDeviceId): Boolean = false
        override fun trustPeer(deviceId: FlashDeviceId, friendlyName: String): FlashResult<Unit> {
            trusted[deviceId] = friendlyName
            return FlashResult.Success(Unit)
        }
        override fun revokeTrust(deviceId: FlashDeviceId): FlashResult<Unit> {
            trusted.remove(deviceId)
            return FlashResult.Success(Unit)
        }
        override fun getTrustedPeers(): Map<FlashDeviceId, String> = trusted.toMap()
        override fun getPin(deviceId: FlashDeviceId): String? = pins[deviceId]
        override fun savePin(deviceId: FlashDeviceId, fingerprintHex: String): FlashResult<Unit> {
            pins[deviceId] = fingerprintHex
            return FlashResult.Success(Unit)
        }
        override fun markVerified(deviceId: FlashDeviceId): FlashResult<Unit> {
            verified += deviceId
            return FlashResult.Success(Unit)
        }
        override fun isVerified(deviceId: FlashDeviceId): Boolean = deviceId in verified
    }

    @Test
    fun duplicateTrustedPeerNamesReceiveFourCharSuffixWhileUniqueStayUntouched() {
        val store = FakeTrustStore()
        val id1 = "aaaa1111aaaa1111"
        val id2 = "bbbb2222bbbb2222"
        val id3 = "cccc3333cccc3333"
        store.trustPeer(FlashDeviceId(id1), "Sam")
        store.trustPeer(FlashDeviceId(id2), "sam")
        store.trustPeer(FlashDeviceId(id3), "Zoe")
        store.savePin(FlashDeviceId(id1), "0011:2233:4455:A1F3")
        store.savePin(FlashDeviceId(id2), "6677:8899:AABB:B9E2")
        store.savePin(FlashDeviceId(id3), "1122:3344:5566:C7D8")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coordinator = PairingCoordinator(
                localFingerprintHex = "0000111122223333",
                localDeviceId = "local-dev",
                localName = "Phone",
                localModel = "Pixel",
                ephemeralPublicKey = byteArrayOf(1, 2, 3),
                trustStore = store,
                scope = scope,
                sendToPeer = { _, _ -> true },
                timeSource = SystemTimeSource,
            )
            val byId = coordinator.trustedPeers.value.associateBy { it.id }
            assertEquals("Sam (a1f3)", byId[id1]?.name)
            assertEquals("sam (b9e2)", byId[id2]?.name)
            assertEquals("Zoe", byId[id3]?.name)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun peerNameResolverUpdatesTrustedListAndRevokeNotice() = runBlocking {
        val store = FakeTrustStore()
        val peerId = "peer-org-1"
        store.trustPeer(FlashDeviceId(peerId), "Stale Local Name")
        store.savePin(FlashDeviceId(peerId), "0011223344556677")
        var directoryName = "Hub Authoritative"

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coordinator = PairingCoordinator(
                localFingerprintHex = "0000111122223333",
                localDeviceId = "local-dev",
                localName = "Phone",
                localModel = "Pixel",
                ephemeralPublicKey = byteArrayOf(1, 2, 3),
                trustStore = store,
                scope = scope,
                sendToPeer = { _, _ -> true },
                peerNameResolver = { id -> if (id == peerId) directoryName else null },
            )
            assertEquals("Hub Authoritative", coordinator.trustedPeers.value.single().name)

            directoryName = "Hub Updated"
            coordinator.refreshTrustedPeers()
            assertEquals("Hub Updated", coordinator.trustedPeers.value.single().name)

            val nextMessage = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(2_000L) { coordinator.messages.first() } }
            coordinator.onInbound(peerId, PairingWireCodec.encode(FlashPairingFrame.PairRevoke()))
            assertEquals("Hub Updated no longer trusts you. Pair again to reconnect.", nextMessage.await())
        } finally {
            scope.cancel()
        }
    }

    // SCH-11 (review 2026-12-17): the receiving side's prompt prefers a verified name to the device's own claim, and for
    // an unknown device prefers the claim in the request to a live name from before a rename.
    @Test
    fun thePromptPrefersAVerifiedNameThenTheRequestThenALiveName() = runBlocking {
        assertEquals("Alice Hub Corp", promptNameFor(claimed = "Your Bank", verified = "Alice Hub Corp", stored = "Existing Alice"))
        assertEquals("Existing Alice", promptNameFor(claimed = "Your Bank", stored = "Existing Alice"))
        assertEquals("Ada Desktop", promptNameFor(claimed = "Ada Desktop"))
    }

    /** Sends a pairing request from a device calling itself [claimed] and returns the name on the other device's prompt. */
    private suspend fun promptNameFor(claimed: String, verified: String? = null, stored: String? = null): String {
        val senderId = "sender-device"
        val receiverId = "receiver-device"
        val senderFp = "aa".repeat(32)
        val receiverFp = "bb".repeat(32)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            lateinit var sender: PairingCoordinator
            val receiver = PairingCoordinator(
                localFingerprintHex = receiverFp,
                localDeviceId = receiverId,
                localName = "Receiver",
                localModel = "Pixel",
                ephemeralPublicKey = byteArrayOf(4, 5, 6),
                trustStore = FakeTrustStore().apply {
                    pins[FlashDeviceId(senderId)] = senderFp
                    stored?.let { trusted[FlashDeviceId(senderId)] = it }
                },
                scope = scope,
                sendToPeer = { _, text -> sender.onInbound(receiverId, text); true },
                peerNameResolver = { "Name Before Rename" },
                verifiedNameResolver = { verified },
            )
            sender = PairingCoordinator(
                localFingerprintHex = senderFp,
                localDeviceId = senderId,
                localName = claimed,
                localModel = "Pixel",
                ephemeralPublicKey = byteArrayOf(1, 2, 3),
                trustStore = FakeTrustStore().apply { pins[FlashDeviceId(receiverId)] = receiverFp },
                scope = scope,
                sendToPeer = { _, text -> receiver.onInbound(senderId, text); true },
            )
            sender.onSessionUp(receiverId)
            receiver.onSessionUp(senderId)
            sender.beginPair(receiverId, "Receiver")
            return withTimeout(5_000L) { receiver.pairing.first { it != null } }!!.request.peerName
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun updateLocalNameCleansAndRejectsControlOnlyInput() = runBlocking {
        val store = FakeTrustStore()
        val sent = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coordinator = PairingCoordinator(
                localFingerprintHex = "0000111122223333",
                localDeviceId = "local-dev",
                localName = "  Initial\u200B  ",
                localModel = "Pixel",
                ephemeralPublicKey = byteArrayOf(1, 2, 3),
                trustStore = store,
                scope = scope,
                sendToPeer = { _, text ->
                    sent += text
                    true
                },
            )
            val peerId = "peer-2"
            coordinator.onInbound(peerId, PairingWireCodec.encodeHello("AABBCCDDEEFF0011"))

            // Control-only rename is ignored; cleaned rename is sent in PairRequest.
            coordinator.updateLocalName("\u0000\u200B  ")
            coordinator.updateLocalName("  Alice\u0007   Clean  ")
            coordinator.beginPair(peerId, "Peer Two")

            val reqFrame = sent.mapNotNull {
                (PairingWireCodec.decode(it) as? PairingWireCodec.Inbound.Frame)?.frame as? FlashPairingFrame.PairRequest
            }.single()
            assertEquals("Alice Clean", reqFrame.senderName)
        } finally {
            scope.cancel()
        }
    }
}
