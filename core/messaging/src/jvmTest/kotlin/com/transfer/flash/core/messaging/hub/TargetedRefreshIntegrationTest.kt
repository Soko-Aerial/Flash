@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.hub

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.DirectoryPrivacyApi
import com.transfer.flash.core.enterprise.EnterpriseDepartment
import com.transfer.flash.core.enterprise.EnterpriseDirectoryGroup
import com.transfer.flash.core.enterprise.EnterpriseDirectoryMember
import com.transfer.flash.core.enterprise.EnterpriseJoinRequest
import com.transfer.flash.core.enterprise.EnterpriseJoinResult
import com.transfer.flash.core.enterprise.EnterpriseJoinStatus
import com.transfer.flash.core.enterprise.HubDirectoryApi
import com.transfer.flash.core.enterprise.HubPeerDirectory
import com.transfer.flash.core.enterprise.HubPeerStanding
import com.transfer.flash.core.enterprise.PeoplePage
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.crypto.FlashEcKeyPair
import com.transfer.flash.core.security.enterprise.HubSealing
import com.transfer.flash.core.security.enterprise.HubSealingFingerprint
import com.transfer.flash.core.security.enterprise.HubSealingKeyPair
import com.transfer.flash.core.security.enterprise.HubSealingPin
import com.transfer.flash.core.security.enterprise.HubSealingPins
import com.transfer.flash.core.security.enterprise.MemoryHubSealingPinStore
import kotlinx.coroutines.test.runTest
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Phase 2 targeted refresh integration tests (A2.1, A2.2, A2.5, D2a, D2b, D2e) exercising the real
 * [HubPeerDirectory], [DirectoryHubSealing], [HubSealingPins], and [HubChatBridge].
 */
class TargetedRefreshIntegrationTest {

    private class JdkCrypto : FlashCrypto {
        private val pair: KeyPair = KeyPairGenerator.getInstance("EC")
            .apply { initialize(ECGenParameterSpec("secp256r1")) }
            .generateKeyPair()

        override val identityPublicKeyEncoded: ByteArray get() = pair.public.encoded

        override fun sign(data: ByteArray): ByteArray =
            Signature.getInstance("SHA256withECDSA").apply {
                initSign(pair.private)
                update(data)
            }.sign()

        override fun verify(signature: ByteArray, data: ByteArray, peerPublicKey: ByteArray): Boolean = try {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerPublicKey))
            Signature.getInstance("SHA256withECDSA").apply {
                initVerify(key)
                update(data)
            }.verify(signature)
        } catch (_: Throwable) {
            false
        }

        override fun generateEphemeralEcdhKeyPair(): FlashEcKeyPair = throw UnsupportedOperationException()
        override fun ecdhSessionKey(selfEphemeral: FlashEcKeyPair, peerEphemeralPublicKey: ByteArray): ByteArray =
            throw UnsupportedOperationException()
    }

    private class PeerNode(
        val id: String,
        var department: String,
        var visibleInLookup: Boolean = true,
    ) {
        val crypto = JdkCrypto()
        var sealingKey: HubSealingKeyPair = HubSealingKeyPair.generate()
        var publishSealingKey: Boolean = true

        fun member(): EnterpriseDirectoryMember = EnterpriseDirectoryMember(
            deviceId = id,
            friendlyName = id,
            department = department,
            role = "member",
            online = true,
            subjectPublicKey = Base64.encode(crypto.identityPublicKeyEncoded),
            sealingPublicKey = if (publishSealingKey) Base64.encode(sealingKey.publicKeyEncoded) else null,
            sealingSignature = if (publishSealingKey) sealingKey.bindingSignature(crypto, id) else null,
        )
    }

    private class ScriptedDir(
        val peers: MutableMap<String, PeerNode>,
        val deptListingRows: MutableMap<String, List<EnterpriseDirectoryMember>> = mutableMapOf(),
    ) : HubDirectoryApi, DirectoryPrivacyApi {
        var lookupPersonCalls: Int = 0
        val lookupPersonById: MutableMap<String, Int> = mutableMapOf()

        override suspend fun fetchVisibleGroups(
            hubUrl: String,
            deviceId: String,
            department: String?,
        ): FlashResult<List<EnterpriseDirectoryGroup>> = FlashResult.Success(emptyList())

        override suspend fun fetchDepartmentMembers(
            hubUrl: String,
            departmentId: String,
        ): FlashResult<List<EnterpriseDirectoryMember>> =
            FlashResult.Success(
                deptListingRows[departmentId] ?: peers.values.filter { it.department == departmentId }.map { it.member() },
            )

        override suspend fun fetchDepartments(hubUrl: String): FlashResult<List<EnterpriseDepartment>> =
            FlashResult.Success(emptyList())

        override suspend fun requestJoin(
            hubUrl: String,
            groupId: String,
            message: String?,
        ): FlashResult<EnterpriseJoinResult> =
            FlashResult.Success(EnterpriseJoinResult(EnterpriseJoinStatus.PENDING, groupId))

        override suspend fun fetchJoinRequests(
            hubUrl: String,
            groupId: String?,
        ): FlashResult<List<EnterpriseJoinRequest>> = FlashResult.Success(emptyList())

        override suspend fun decideJoinRequest(
            hubUrl: String,
            requestId: String,
            approve: Boolean,
            reason: String?,
        ): FlashResult<EnterpriseJoinResult> =
            FlashResult.Success(EnterpriseJoinResult(EnterpriseJoinStatus.JOINED, requestId))

        override suspend fun fetchPeople(
            hubUrl: String,
            cursor: String?,
            limit: Int,
            q: String?,
            departmentId: String?,
        ): FlashResult<PeoplePage> = FlashResult.Success(PeoplePage(emptyList(), nextCursor = null))

        override suspend fun lookupPerson(
            hubUrl: String,
            deviceId: String,
        ): FlashResult<EnterpriseDirectoryMember?> {
            lookupPersonCalls++
            lookupPersonById[deviceId] = (lookupPersonById[deviceId] ?: 0) + 1
            return FlashResult.Success(peers[deviceId]?.takeIf { it.visibleInLookup }?.member())
        }
    }

    private class Sink : HubInboundSink {
        val direct = mutableListOf<MessageWireFrame>()
        override suspend fun direct(frame: MessageWireFrame, from: String) {
            direct += frame
        }

        override suspend fun group(frame: com.transfer.flash.core.messaging.protocol.GroupWireFrame, from: String) = Unit
    }

    @Test
    fun d2a_refreshesStaleRowBeforeReportingKeyChangedAndSealsWithRefreshedKey() = runTest {
        var now = 1_700_000_000_000L
        val desktop = PeerNode("desktop-d", "dept-a")
        val phone = PeerNode("phone-p", "dept-a")
        val k1 = phone.sealingKey
        val staleMember = phone.member()

        // Phone re-enrolled with K2 into dept-b, and D's pin store already holds K2,
        // while D's department listing cache still serves the stale K1 row.
        val k2 = HubSealingKeyPair.generate()
        phone.sealingKey = k2
        phone.department = "dept-b"
        val dir = ScriptedDir(
            peers = mutableMapOf(desktop.id to desktop, phone.id to phone),
            deptListingRows = mutableMapOf("dept-a" to listOf(desktop.member(), staleMember)),
        )
        val pins = HubSealingPins(
            MemoryHubSealingPinStore(
                mapOf(phone.id to HubSealingPin(pinned = HubSealingFingerprint.of(k2.publicKeyEncoded))),
            ),
        )
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val sealing = DirectoryHubSealing(
            crypto = desktop.crypto,
            localDeviceId = desktop.id,
            ownKey = { desktop.sealingKey },
            pins = pins,
            lookup = { peers.lookup(it) },
            refresh = { peers.refresh(it) },
        )
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = desktop.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            sealing = sealing,
            standing = { peers.standing(it) },
            refreshPeer = { peers.refresh(it) },
        )

        // Warm cache with the stale dept-a listing (K1).
        assertEquals(HubSealingFingerprint.of(k1.publicKeyEncoded), HubSealingFingerprint.of(Base64.decode(peers.lookup(phone.id)!!.sealingPublicKey!!)))
        assertEquals(0, dir.lookupPersonCalls)

        // D2(a): statusFor sees K1 != pinned(K2), calls peers.refresh(phone.id) once -> gets K2 -> AVAILABLE.
        assertEquals(HubSealingStatus.AVAILABLE, sealing.statusFor(phone.id))
        assertEquals(1, dir.lookupPersonCalls)
        assertFalse(pins.isBlocked(phone.id), "stale row must not leave a pending key-change block")

        // seal() uses the refreshed K2 row, so P opens it cleanly.
        assertTrue(bridge.canCarry(phone.id))
        assertTrue(bridge.sendDirect(phone.id, "m-d2a", now, MessageWireFrame.TextMessage("m-d2a", phone.id, desktop.id, "Desktop", "fresh key", now)))
        val wire = relay.sent.single()
        val opened = HubSealing.open(k2, desktop.crypto.identityPublicKeyEncoded, desktop.id, phone.id, wire.id, wire.sentAt, wire.payload)
        assertNotNull(opened, "envelope must be sealed to the refreshed K2 key")
    }

    @Test
    fun a2_2_hundredQueuedSendsToKeyChangedPeerCauseAtMostOneLookupPersonCall() = runTest {
        var now = 1_700_000_000_000L
        val desktop = PeerNode("desktop-d", "dept-a")
        val phone = PeerNode("phone-p", "dept-b")
        val dir = ScriptedDir(mutableMapOf(desktop.id to desktop, phone.id to phone))
        val pins = HubSealingPins(MemoryHubSealingPinStore())
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val sealing = DirectoryHubSealing(
            crypto = desktop.crypto,
            localDeviceId = desktop.id,
            ownKey = { desktop.sealingKey },
            pins = pins,
            lookup = { peers.lookup(it) },
            refresh = { peers.refresh(it) },
        )
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = desktop.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            sealing = sealing,
            standing = { peers.standing(it) },
            refreshPeer = { peers.refresh(it) },
        )

        // Initial send caches P and pins K1.
        assertTrue(bridge.canCarry(phone.id))
        assertTrue(bridge.sendDirect(phone.id, "m-0", now, MessageWireFrame.TextMessage("m-0", phone.id, desktop.id, "D", "init", now)))

        // P rotates to K2 and D's cache refreshes once; reset call counter, then queue 100 sends within 10s.
        phone.sealingKey = HubSealingKeyPair.generate()
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L
        // First lookup fetches K2 via lookupByKnownIdLocked; reset counter right before the 100-send storm
        // where cache still holds K2 (different from pinned K1 -> KEY_CHANGED -> D2a calls refresh() 100 times).
        assertFalse(bridge.canCarry(phone.id))
        dir.lookupPersonCalls = 0

        now += 15_000L
        repeat(100) { idx ->
            now += 10L
            assertFalse(bridge.canCarry(phone.id))
            assertFalse(bridge.sendDirect(phone.id, "m-q-$idx", now, MessageWireFrame.TextMessage("m-q-$idx", phone.id, desktop.id, "D", "queued $idx", now)))
        }

        assertEquals(1, dir.lookupPersonCalls, "100 queued sends within 10s must cause at most 1 lookupPerson call")
    }

    @Test
    fun a2_5_openFailureFromSenderTriggersExactlyOneRefreshAndRecoversCacheForNextSend() = runTest {
        var now = 1_700_000_000_000L
        val desktop = PeerNode("desktop-d", "dept-a")
        val phone = PeerNode("phone-p", "dept-a")
        val oldPhoneKey = phone.sealingKey
        val dir = ScriptedDir(mutableMapOf(desktop.id to desktop, phone.id to phone))
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val sealing = DirectoryHubSealing(
            crypto = desktop.crypto,
            localDeviceId = desktop.id,
            ownKey = { desktop.sealingKey },
            pins = null,
            lookup = { peers.lookup(it) },
            refresh = { peers.refresh(it) },
        )
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = desktop.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            sealing = sealing,
            standing = { peers.standing(it) },
            refreshPeer = { peers.refresh(it) },
        )
        val sink = Sink()

        // D caches P in dept-a with oldPhoneKey (< 10m TTL).
        assertEquals(HubPeerStanding.MEMBER, peers.standing(phone.id))
        assertEquals(0, dir.lookupPersonCalls)

        // Within 1 minute (< 10m TTL), P re-enrols into dept-b with a new sealing key K2.
        now += 60_000L
        val k2 = HubSealingKeyPair.generate()
        phone.sealingKey = k2
        phone.department = "dept-b"

        // An envelope from P fails to open on D (e.g., encrypted for a discarded local key / stale envelope).
        // Deliver 5 times inside the 10s rate-limit window -> must trigger exactly 1 lookupPerson refresh of P.
        val bogusKey = HubSealingKeyPair.generate()
        repeat(5) { idx ->
            val badPayload = HubSealing.seal(
                phone.crypto,
                phone.id,
                desktop.id,
                bogusKey.publicKeyEncoded,
                "bad-$idx",
                now,
                HubChatBridge.CHAT_FRAME,
                """{"type":"text","text":"hi"}""",
            )!!
            val outcome = bridge.handleInbound(HubInbound(phone.id, "bad-$idx", HubSealing.ENVELOPE_TYPE, now, badPayload), sink)
            assertEquals(HubInboundOutcome.REJECTED, outcome)
        }
        assertEquals(1, dir.lookupPersonById[phone.id], "open failure must trigger exactly 1 refresh of sender within interval")

        // D's cache now holds P's new dept-b / K2 entry without waiting for the 10m TTL!
        val cachedAfter = peers.lookup(phone.id)!!
        assertEquals("dept-b", cachedAfter.department)
        assertEquals(
            HubSealingFingerprint.of(k2.publicKeyEncoded),
            HubSealingFingerprint.of(Base64.decode(cachedAfter.sealingPublicKey!!)),
        )
        assertTrue(bridge.sendDirect(phone.id, "m-reply", now, MessageWireFrame.TextMessage("m-reply", phone.id, desktop.id, "D", "after open fail", now)))
        val sentWire = relay.sent.single()
        assertNotNull(HubSealing.open(k2, desktop.crypto.identityPublicKeyEncoded, desktop.id, phone.id, sentWire.id, sentWire.sentAt, sentWire.payload))
        assertFalse(oldPhoneKey == k2)
    }

    @Test
    fun d2e_twoMinuteUnchangedWaitTriggersOneRefreshAndUnblocksWhenPeerAppears() = runTest {
        var now = 1_700_000_000_000L
        val desktop = PeerNode("desktop-d", "dept-a")
        val phone = PeerNode("phone-p", "dept-b", visibleInLookup = false)
        val dir = ScriptedDir(mutableMapOf(desktop.id to desktop, phone.id to phone))
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val sealing = DirectoryHubSealing(
            crypto = desktop.crypto,
            localDeviceId = desktop.id,
            ownKey = { desktop.sealingKey },
            pins = null,
            lookup = { peers.lookup(it) },
            refresh = { peers.refresh(it) },
        )
        val relay = FakeHubRelay()
        var refreshCalls = 0
        val bridge = HubChatBridge(
            localDeviceId = desktop.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            sealing = sealing,
            standing = { peers.standing(it) },
            refreshPeer = { id ->
                refreshCalls++
                phone.visibleInLookup = true
                peers.refresh(id)
            },
        )

        // Warm dept-a listing first so phone-p is cached/known as absent (STANDING_UNKNOWN without hitting lookupPerson in wait).
        assertEquals(HubPeerStanding.MEMBER, peers.standing(desktop.id))

        // t = 0: first refusal (STANDING_UNKNOWN).
        assertFalse(bridge.canCarry(phone.id))
        assertEquals(0, refreshCalls)

        // t = 60s and t = 120s (not strictly > 2m): no D2e refresh yet.
        now += 60_000L
        assertFalse(bridge.canCarry(phone.id))
        now += 60_000L
        assertFalse(bridge.canCarry(phone.id))
        assertEquals(0, refreshCalls)

        // Phone becomes visible on the Hub when the >2m D2(e) refresh runs (120_001 ms).
        now += 1L
        assertTrue(bridge.canCarry(phone.id), "D2(e) refresh at >2m must make peer carryable on the same tick")
        assertEquals(1, refreshCalls)
    }
}
