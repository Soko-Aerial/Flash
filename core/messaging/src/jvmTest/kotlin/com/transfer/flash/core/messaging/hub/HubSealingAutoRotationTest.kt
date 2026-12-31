@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.hub

import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashLogLevel
import com.transfer.flash.core.common.logging.FlashLogSink
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.model.FlashDeviceId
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
import com.transfer.flash.core.enterprise.RealOrgPeerResolver
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.messaging.MessageTransportSink
import com.transfer.flash.core.messaging.RealFlashChatRepository
import com.transfer.flash.core.messaging.RepositoryScopes
import com.transfer.flash.core.messaging.model.FlashHubNoticeKind
import com.transfer.flash.core.messaging.protocol.GroupWireFrame
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.persistence.db.FlashDatabase
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.OrgDirectoryMemberEntity
import com.transfer.flash.core.persistence.db.entity.OrgSyncStateEntity
import com.transfer.flash.core.persistence.db.openEncryptedFlashDatabase
import com.transfer.flash.core.persistence.db.runInWriteTransaction
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.crypto.FlashEcKeyPair
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import com.transfer.flash.core.security.enterprise.HubSealing
import com.transfer.flash.core.security.enterprise.HubSealingFingerprint
import com.transfer.flash.core.security.enterprise.HubSealingKeyPair
import com.transfer.flash.core.security.enterprise.HubSealingPin
import com.transfer.flash.core.security.enterprise.HubSealingPins
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import com.transfer.flash.core.security.enterprise.MemoryHubSealingPinStore
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.core.security.trust.VouchVerdict
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 3 (D3, A3.1–A3.5) tests for automatic sealing-key rotation under anchored identities,
 * probe emission (`hub.sealing.rotated`), quiet single system line in [RealFlashChatRepository],
 * concurrency races, and adversarial security checks.
 */
class HubSealingAutoRotationTest {

    private val probes = ConcurrentLinkedQueue<String>()
    private var previousLevel = FlashLogLevel.INFO
    private val tempDirs = mutableListOf<File>()
    private val openDbs = mutableListOf<FlashDatabase>()
    private val openRepos = mutableListOf<RealFlashChatRepository>()
    private val scopes = RepositoryScopes()

    @BeforeTest
    fun setUp() {
        previousLevel = FlashLog.minLevel()
        FlashLog.setMinLevel(FlashLogLevel.INFO)
        FlashLog.installSink(
            FlashLogSink { _, tag, message, _ ->
                if (tag == FlashProbe.TAG) probes += message
            },
        )
    }

    @AfterTest
    fun tearDown() {
        openRepos.forEach { it.close() }
        scopes.cancelAndJoin()
        openDbs.forEach { it.close() }
        tempDirs.forEach { it.deleteRecursively() }
        FlashLog.setMinLevel(previousLevel)
        FlashLog.installSink(FlashLogSink { _, _, _, _ -> })
    }

    private fun rotationProbes(): List<String> = probes.filter { it.startsWith("hub.sealing.rotated ") }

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

    private class Peer(
        val id: String,
        val displayName: String = id.replaceFirstChar { it.uppercase() },
        var department: String = "dept-a",
    ) {
        var crypto = JdkCrypto()
        var sealingKey: HubSealingKeyPair = HubSealingKeyPair.generate()
        var customEntry: EnterpriseDirectoryMember? = null

        val identityFp: String
            get() = HubSealingRotationPolicy.sha256Hex(crypto.identityPublicKeyEncoded)

        val sealingFp: String
            get() = HubSealingFingerprint.of(sealingKey.publicKeyEncoded)

        fun rotateSealingKey(): HubSealingKeyPair {
            val next = HubSealingKeyPair.generate()
            sealingKey = next
            customEntry = null
            return next
        }

        fun entry(): EnterpriseDirectoryMember = customEntry ?: EnterpriseDirectoryMember(
            deviceId = id,
            friendlyName = displayName,
            department = department,
            role = "member",
            online = true,
            subjectPublicKey = Base64.encode(crypto.identityPublicKeyEncoded),
            sealingPublicKey = Base64.encode(sealingKey.publicKeyEncoded),
            sealingSignature = sealingKey.bindingSignature(crypto, id),
        )
    }

    private class ScriptedDir(
        private val peers: MutableMap<String, Peer>,
    ) : HubDirectoryApi, DirectoryPrivacyApi {
        override suspend fun fetchVisibleGroups(
            hubUrl: String,
            deviceId: String,
            department: String?,
        ): FlashResult<List<EnterpriseDirectoryGroup>> = FlashResult.Success(emptyList())

        override suspend fun fetchDepartmentMembers(
            hubUrl: String,
            departmentId: String,
        ): FlashResult<List<EnterpriseDirectoryMember>> =
            FlashResult.Success(peers.values.filter { it.department == departmentId }.map { it.entry() })

        override suspend fun fetchDepartments(hubUrl: String): FlashResult<List<EnterpriseDepartment>> =
            FlashResult.Success(emptyList())

        override suspend fun requestJoin(hubUrl: String, groupId: String, message: String?): FlashResult<EnterpriseJoinResult> =
            FlashResult.Success(EnterpriseJoinResult(EnterpriseJoinStatus.PENDING, groupId))

        override suspend fun fetchJoinRequests(hubUrl: String, groupId: String?): FlashResult<List<EnterpriseJoinRequest>> =
            FlashResult.Success(emptyList())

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
        ): FlashResult<PeoplePage> =
            FlashResult.Success(PeoplePage(peers.values.map { it.entry() }, nextCursor = null))

        override suspend fun lookupPerson(hubUrl: String, deviceId: String): FlashResult<EnterpriseDirectoryMember?> =
            FlashResult.Success(peers[deviceId]?.entry())
    }

    private class TestTrustStore : FlashTrustStore {
        private val pins = mutableMapOf<String, String>()
        private val trusted = mutableSetOf<String>()
        private val vouched = mutableMapOf<String, MutableSet<String>>()

        override fun isTrusted(deviceId: FlashDeviceId): Boolean = deviceId.value in trusted
        override fun trustPeer(deviceId: FlashDeviceId, friendlyName: String): FlashResult<Unit> {
            trusted += deviceId.value
            return FlashResult.Success(Unit)
        }
        override fun revokeTrust(deviceId: FlashDeviceId): FlashResult<Unit> {
            trusted -= deviceId.value
            return FlashResult.Success(Unit)
        }
        override fun getTrustedPeers(): Map<FlashDeviceId, String> = trusted.associate { FlashDeviceId(it) to it }
        override fun savePin(deviceId: FlashDeviceId, fingerprintHex: String): FlashResult<Unit> {
            pins[deviceId.value] = fingerprintHex
            return FlashResult.Success(Unit)
        }
        override fun getPin(deviceId: FlashDeviceId): String? = pins[deviceId.value]
        override fun vouchingGroups(deviceId: FlashDeviceId): Set<String> = vouched[deviceId.value].orEmpty()
        override fun applyVouch(deviceId: FlashDeviceId, fingerprintHex: String, groupId: String): VouchVerdict =
            VouchVerdict.ACCEPT
        override fun revokeVouch(deviceId: FlashDeviceId, groupId: String) {
            vouched[deviceId.value]?.remove(groupId)
        }
    }

    private class Sink : HubInboundSink {
        val direct = mutableListOf<MessageWireFrame>()
        override suspend fun direct(frame: MessageWireFrame, from: String) {
            direct += frame
        }
        override suspend fun group(frame: GroupWireFrame, from: String) = Unit
    }

    @Test
    fun unanchoredIdentityNeverAutoAccepts() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pinStore = MemoryHubSealingPinStore()
        val pins = HubSealingPins(pinStore)
        var now = 1_700_000_000_000L
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val rotations = mutableListOf<HubKeyRotationEvent>()
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = pins,
            pairedIdentityFingerprint = { null },
            orgStatementIdentityFingerprint = { null },
            refresh = { peers.refresh(it) },
            onAutoRotated = { rotations += it },
            lookup = { peers.lookup(it) },
        )
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = alice.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            contentViaHub = { true },
            sealing = sealing,
            standing = { peers.standing(it) },
            refreshPeer = { peers.refresh(it) },
        )

        val k1Fp = bob.sealingFp
        assertTrue(bridge.canCarry(bob.id))
        assertTrue(bridge.sendDirect(bob.id, "m-1", now, MessageWireFrame.TextMessage("m-1", bob.id, alice.id, "Alice", "hi", now)))
        assertEquals(HubSealingPin(pinned = k1Fp, pending = null), pins.pinOf(bob.id)?.copy(identity = null))

        // Unanchored peer rotates sealing key with a valid binding signature under directory identity key.
        bob.rotateSealingKey()
        val k2Fp = bob.sealingFp
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L

        assertFalse(bridge.canCarry(bob.id), "A3.2: unanchored identity must never auto-accept")
        assertFalse(bridge.sendDirect(bob.id, "m-2", now, MessageWireFrame.TextMessage("m-2", bob.id, alice.id, "Alice", "blocked", now)))
        assertEquals(HubSealingStatus.KEY_CHANGED, sealing.statusFor(bob.id))
        assertEquals(HubWaitReason.KEY_CHANGED, bridge.waiting.value[bob.id])
        assertEquals(HubSealingPin(pinned = k1Fp, pending = k2Fp), pins.pinOf(bob.id)?.copy(identity = null))
        assertEquals(1, relay.sent.size, "message must be held and never downgraded")
        assertTrue(rotations.isEmpty())
        assertTrue(rotationProbes().isEmpty())
    }

    /**
     * ERROR-1105: the identity a pinned key was bound to used to live only in memory, so after a restart the D3
     * "same identity" check passed with nothing recorded. A hub that then served a new identity key, an org statement
     * for it and a sealing key it signed was auto-accepted for an unpaired colleague.
     */
    @Test
    fun aRestartDoesNotLetTheHubSwapAnUnpairedColleaguesIdentity() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pinStore = MemoryHubSealingPinStore()
        val now = 1_700_000_000_000L
        val rotations = mutableListOf<HubKeyRotationEvent>()
        // Each boot is a fresh process: new pins over the same store, a new directory cache, a new sealing port.
        fun boot(): DirectoryHubSealing {
            val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
            return DirectoryHubSealing(
                crypto = alice.crypto,
                localDeviceId = alice.id,
                ownKey = { alice.sealingKey },
                pins = HubSealingPins(pinStore),
                // The hub signs a statement for whatever identity it serves now.
                orgStatementIdentityFingerprint = { id -> if (id == bob.id) bob.identityFp else null },
                refresh = { peers.refresh(it) },
                onAutoRotated = { rotations += it },
                lookup = { peers.lookup(it) },
            )
        }

        assertEquals(HubSealingStatus.AVAILABLE, boot().statusFor(bob.id))
        val k1Fp = bob.sealingFp
        val id1 = bob.identityFp
        assertEquals(HubSealingPin(pinned = k1Fp, identity = id1), pinStore.load()[bob.id])

        val restarted = boot()
        bob.crypto = JdkCrypto()
        bob.rotateSealingKey()

        assertEquals(HubSealingStatus.KEY_CHANGED, restarted.statusFor(bob.id))
        assertEquals(HubSealingPin(pinned = k1Fp, pending = bob.sealingFp, identity = id1), pinStore.load()[bob.id])
        assertTrue(rotations.isEmpty())
        assertTrue(rotationProbes().isEmpty())
    }

    /** The persisted identity keeps D3 working after a restart when the identity really is unchanged. */
    @Test
    fun aRestartStillAutoRotatesForTheSameAnchoredIdentity() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pinStore = MemoryHubSealingPinStore()
        val now = 1_700_000_000_000L
        val rotations = mutableListOf<HubKeyRotationEvent>()
        fun boot(): DirectoryHubSealing {
            val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
            return DirectoryHubSealing(
                crypto = alice.crypto,
                localDeviceId = alice.id,
                ownKey = { alice.sealingKey },
                pins = HubSealingPins(pinStore),
                orgStatementIdentityFingerprint = { id -> if (id == bob.id) bob.identityFp else null },
                refresh = { peers.refresh(it) },
                onAutoRotated = { rotations += it },
                lookup = { peers.lookup(it) },
            )
        }

        assertEquals(HubSealingStatus.AVAILABLE, boot().statusFor(bob.id))
        val k1Fp = bob.sealingFp
        val restarted = boot()
        bob.rotateSealingKey()

        assertEquals(HubSealingStatus.AVAILABLE, restarted.statusFor(bob.id))
        assertEquals(HubSealingPin(pinned = bob.sealingFp, identity = bob.identityFp), pinStore.load()[bob.id])
        assertEquals(listOf(k1Fp), rotations.map { it.oldFingerprint })
    }

    /**
     * A pin from before ERROR-1105 has no recorded identity. If the first check after the upgrade already sees a new
     * key, nothing proves the identity is the old one, so the change is shown instead of being accepted.
     */
    @Test
    fun aPinWithNoRecordedIdentityAsksInsteadOfAutoRotating() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val k1Fp = bob.sealingFp
        val pinStore = MemoryHubSealingPinStore(mapOf(bob.id to HubSealingPin(pinned = k1Fp)))
        val now = 1_700_000_000_000L
        val rotations = mutableListOf<HubKeyRotationEvent>()
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = HubSealingPins(pinStore),
            orgStatementIdentityFingerprint = { id -> if (id == bob.id) bob.identityFp else null },
            refresh = { peers.refresh(it) },
            onAutoRotated = { rotations += it },
            lookup = { peers.lookup(it) },
        )
        bob.rotateSealingKey()

        assertEquals(HubSealingStatus.KEY_CHANGED, sealing.statusFor(bob.id))
        assertEquals(HubSealingPin(pinned = k1Fp, pending = bob.sealingFp), pinStore.load()[bob.id])
        assertTrue(rotations.isEmpty())
    }

    @Test
    fun identityKeyItselfChangedRemainsIdentityMismatchForPairedPeer() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val originalBobFp = bob.identityFp
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pins = HubSealingPins(MemoryHubSealingPinStore())
        var now = 1_700_000_000_000L
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val rotations = mutableListOf<HubKeyRotationEvent>()
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = pins,
            pairedIdentityFingerprint = { id -> if (id == bob.id) originalBobFp else null },
            // Even if a hostile Hub or stale cache claimed org verification for the swapped key,
            // paired mismatch MUST win and refuse with IDENTITY_MISMATCH.
            orgStatementIdentityFingerprint = { id -> if (id == bob.id) bob.identityFp else null },
            refresh = { peers.refresh(it) },
            onAutoRotated = { rotations += it },
            lookup = { peers.lookup(it) },
        )
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = alice.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            contentViaHub = { true },
            sealing = sealing,
            standing = { peers.standing(it) },
            isPaired = { it == bob.id },
            refreshPeer = { peers.refresh(it) },
        )

        assertTrue(bridge.canCarry(bob.id))
        val k1Fp = bob.sealingFp

        // Hub swaps Bob's identity key AND sealing key.
        bob.crypto = JdkCrypto()
        bob.rotateSealingKey()
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L

        assertEquals(HubSealingStatus.IDENTITY_MISMATCH, sealing.statusFor(bob.id))
        assertFalse(bridge.canCarry(bob.id))
        assertEquals(HubWaitReason.IDENTITY_MISMATCH, bridge.waiting.value[bob.id])
        assertEquals(HubSealingPin(pinned = k1Fp, pending = null), pins.pinOf(bob.id)?.copy(identity = null))
        assertTrue(rotations.isEmpty())
        assertTrue(rotationProbes().isEmpty())
    }

    @Test
    fun unpairedPeerWhoseIdentityKeyChangedSinceInitialPinIsNotAutoAccepted() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pins = HubSealingPins(MemoryHubSealingPinStore())
        var now = 1_700_000_000_000L
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val rotations = mutableListOf<HubKeyRotationEvent>()
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = pins,
            pairedIdentityFingerprint = { null },
            orgStatementIdentityFingerprint = { id -> if (id == bob.id) bob.identityFp else null },
            refresh = { peers.refresh(it) },
            onAutoRotated = { rotations += it },
            lookup = { peers.lookup(it) },
        )

        assertEquals(HubSealingStatus.AVAILABLE, sealing.statusFor(bob.id))
        val k1Fp = bob.sealingFp

        // Identity key itself changed after K1 was pinned under the old identity key.
        bob.crypto = JdkCrypto()
        bob.rotateSealingKey()
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L

        assertEquals(HubSealingStatus.KEY_CHANGED, sealing.statusFor(bob.id))
        assertEquals(HubSealingPin(pinned = k1Fp, pending = bob.sealingFp), pins.pinOf(bob.id)?.copy(identity = null))
        assertTrue(rotations.isEmpty())
        assertTrue(rotationProbes().isEmpty())
    }

    @Test
    fun newKeySignatureInvalidIsRefusedMessageHeldAndNoPinChange() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pins = HubSealingPins(MemoryHubSealingPinStore())
        var now = 1_700_000_000_000L
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val rotations = mutableListOf<HubKeyRotationEvent>()
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = pins,
            pairedIdentityFingerprint = { id -> if (id == bob.id) bob.identityFp else null },
            orgStatementIdentityFingerprint = { id -> if (id == bob.id) bob.identityFp else null },
            refresh = { peers.refresh(it) },
            onAutoRotated = { rotations += it },
            lookup = { peers.lookup(it) },
        )
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = alice.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            contentViaHub = { false },
            sealing = sealing,
            standing = { peers.standing(it) },
            refreshPeer = { peers.refresh(it) },
        )

        assertTrue(bridge.canCarry(bob.id))
        val k1Fp = bob.sealingFp

        // Serve a new sealing key whose signature was forged / does not verify.
        val forgedKey = HubSealingKeyPair.generate()
        bob.customEntry = bob.entry().copy(
            sealingPublicKey = Base64.encode(forgedKey.publicKeyEncoded),
            sealingSignature = bob.sealingKey.bindingSignature(bob.crypto, bob.id), // old signature over K1, invalid for forgedKey!
        )
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L

        assertFalse(bridge.canCarry(bob.id))
        assertFalse(bridge.sendDirect(bob.id, "m-bad", now, MessageWireFrame.TextMessage("m-bad", bob.id, alice.id, "Alice", "hold", now)))
        assertNull(sealing.seal(bob.id, "m-bad", now, HubChatBridge.CHAT_FRAME, "hold"))
        assertEquals(HubSealingPin(pinned = k1Fp, pending = null), pins.pinOf(bob.id)?.copy(identity = null))
        assertTrue(relay.sent.isEmpty())
        assertTrue(rotations.isEmpty())
        assertTrue(rotationProbes().isEmpty())
    }

    @Test
    fun oldPinAlreadyInUnconfirmedChangedStateAutoAcceptsWhenAnchoredAndClearsPending() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pins = HubSealingPins(MemoryHubSealingPinStore())
        var now = 1_700_000_000_000L
        var orgAnchored = false
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val rotations = mutableListOf<HubKeyRotationEvent>()
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = pins,
            pairedIdentityFingerprint = { null },
            orgStatementIdentityFingerprint = { id -> if (orgAnchored && id == bob.id) bob.identityFp else null },
            refresh = { peers.refresh(it) },
            onAutoRotated = { rotations += it },
            lookup = { peers.lookup(it) },
        )
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = alice.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            contentViaHub = { false },
            sealing = sealing,
            standing = { peers.standing(it) },
            refreshPeer = { peers.refresh(it) },
        )

        assertTrue(bridge.canCarry(bob.id))
        val k1Fp = bob.sealingFp

        // First rotation while unanchored -> enters unconfirmed KEY_CHANGED state (pinned=K1, pending=K2).
        bob.rotateSealingKey()
        val k2Fp = bob.sealingFp
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L
        assertFalse(bridge.canCarry(bob.id))
        assertEquals(HubWaitReason.KEY_CHANGED, bridge.waiting.value[bob.id])
        assertEquals(HubSealingPin(pinned = k1Fp, pending = k2Fp), pins.pinOf(bob.id)?.copy(identity = null))
        assertTrue(sealing.pendingKeyChanges.value.containsKey(bob.id))

        // Later, org snapshot arrives and anchors Bob's identity, and Bob rotates again to K3.
        orgAnchored = true
        bob.rotateSealingKey()
        val k3 = bob.sealingKey
        val k3Fp = bob.sealingFp
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L

        assertTrue(bridge.canCarry(bob.id))
        assertNull(bridge.waiting.value[bob.id])
        assertFalse(pins.isBlocked(bob.id))
        assertTrue(sealing.pendingKeyChanges.value.isEmpty())
        assertEquals(HubSealingPin(pinned = k3Fp, pending = null), pins.pinOf(bob.id)?.copy(identity = null))
        assertTrue(bridge.sendDirect(bob.id, "m-ok", now, MessageWireFrame.TextMessage("m-ok", bob.id, alice.id, "Alice", "cleared", now)))
        val sent = relay.sent.single()
        val opened = HubSealing.open(k3, alice.crypto.identityPublicKeyEncoded, alice.id, bob.id, sent.id, sent.sentAt, sent.payload)
        assertNotNull(opened)
        assertEquals(1, rotations.size)
        assertEquals(k1Fp, rotations.single().oldFingerprint)
        assertEquals(k3Fp, rotations.single().newFingerprint)
        assertEquals(1, rotationProbes().size)
    }

    @Test
    fun twoRotationsInARowK1ToK2ToK3AutoAcceptCleanly() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pins = HubSealingPins(MemoryHubSealingPinStore())
        var now = 1_700_000_000_000L
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val rotations = mutableListOf<HubKeyRotationEvent>()
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = pins,
            orgStatementIdentityFingerprint = { id -> if (id == bob.id) bob.identityFp else null },
            refresh = { peers.refresh(it) },
            onAutoRotated = { rotations += it },
            lookup = { peers.lookup(it) },
        )
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = alice.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            sealing = sealing,
            standing = { peers.standing(it) },
            refreshPeer = { peers.refresh(it) },
        )

        val k1Fp = bob.sealingFp
        assertTrue(bridge.sendDirect(bob.id, "m-1", now, MessageWireFrame.TextMessage("m-1", bob.id, alice.id, "Alice", "k1", now)))

        val k2 = bob.rotateSealingKey()
        val k2Fp = bob.sealingFp
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L
        assertTrue(bridge.sendDirect(bob.id, "m-2", now, MessageWireFrame.TextMessage("m-2", bob.id, alice.id, "Alice", "k2", now)))
        assertEquals(HubSealingPin(pinned = k2Fp, pending = null), pins.pinOf(bob.id)?.copy(identity = null))
        assertNotNull(HubSealing.open(k2, alice.crypto.identityPublicKeyEncoded, alice.id, bob.id, "m-2", now, relay.sent.last().payload))

        val k3 = bob.rotateSealingKey()
        val k3Fp = bob.sealingFp
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L
        assertTrue(bridge.sendDirect(bob.id, "m-3", now, MessageWireFrame.TextMessage("m-3", bob.id, alice.id, "Alice", "k3", now)))
        assertEquals(HubSealingPin(pinned = k3Fp, pending = null), pins.pinOf(bob.id)?.copy(identity = null))
        assertNotNull(HubSealing.open(k3, alice.crypto.identityPublicKeyEncoded, alice.id, bob.id, "m-3", now, relay.sent.last().payload))

        assertEquals(listOf(k1Fp to k2Fp, k2Fp to k3Fp), rotations.map { it.oldFingerprint to it.newFingerprint })
        assertEquals(2, rotationProbes().size)
    }

    @Test
    fun orgStatementExpiredOrWrongClockIsNotAnchored() = runBlocking {
        val tempDir = Files.createTempDirectory("flash-autorot-lease").toFile().also { tempDirs += it }
        val db = openEncryptedFlashDatabase(File(tempDir, "lease.db"), "lease-key").also { openDbs += it }
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob")
        val t0 = 1_700_000_000_000L
        var now = t0

        db.orgDirectoryDao().setSyncState(
            OrgSyncStateEntity(
                id = 1,
                orgRootFingerprint = "ORG_ROOT_FP",
                directoryEpoch = "epoch-1",
                lastSyncedVersion = 1L,
                offlineGraceDays = 1,
                lastSyncSuccessMs = t0,
                lastSyncAttemptMs = t0,
            ),
        )
        db.orgDirectoryDao().upsertMembers(
            listOf(
                OrgDirectoryMemberEntity(
                    deviceId = bob.id,
                    displayName = "Bob",
                    displayNameFolded = "bob",
                    departmentId = "dept-a",
                    role = "member",
                    subjectPublicKeyFingerprint = bob.identityFp,
                    statementBytes = byteArrayOf(1),
                    statementSerial = 1L,
                    statementIssuedAtMs = t0,
                    statementDelegationSerial = 1L,
                    lastSyncedAtMs = t0,
                ),
            ),
        )
        val resolver = RealOrgPeerResolver(
            dao = db.orgDirectoryDao(),
            trustStore = TestTrustStore(),
            isEnrolled = { true },
            clock = { now },
            enrolledRoot = { "ORG_ROOT_FP" },
        )
        resolver.refreshFromSnapshot()

        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pins = HubSealingPins(MemoryHubSealingPinStore())
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = pins,
            orgStatementIdentityFingerprint = { id -> resolver.resolve(id)?.keyFingerprint },
            refresh = { peers.refresh(it) },
            lookup = { peers.lookup(it) },
        )

        // Initial pin of K1 while lease is valid.
        assertEquals(HubSealingStatus.AVAILABLE, sealing.statusFor(bob.id))
        val k1Fp = bob.sealingFp

        // 1. Lease expired (past graceDays=1 day) -> NOT anchored -> KEY_CHANGED.
        bob.rotateSealingKey()
        now = t0 + 86_400_000L + 60_000L
        assertEquals(HubSealingStatus.KEY_CHANGED, sealing.statusFor(bob.id))
        assertEquals(HubSealingPin(pinned = k1Fp, pending = bob.sealingFp), pins.pinOf(bob.id)?.copy(identity = null))

        // 2. Clock jumped backwards past SKEW_TOLERANCE_MS (5m) -> CLOCK expired -> NOT anchored -> KEY_CHANGED.
        bob.rotateSealingKey()
        now = t0 - RealOrgPeerResolver.SKEW_TOLERANCE_MS - 60_000L
        assertEquals(HubSealingStatus.KEY_CHANGED, sealing.statusFor(bob.id))
        assertEquals(HubSealingPin(pinned = k1Fp, pending = bob.sealingFp), pins.pinOf(bob.id)?.copy(identity = null))

        // 3. Clock returns inside valid lease -> auto-accepts and clears pending!
        now = t0 + 10_000L
        assertEquals(HubSealingStatus.AVAILABLE, sealing.statusFor(bob.id))
        assertEquals(HubSealingPin(pinned = bob.sealingFp, pending = null), pins.pinOf(bob.id)?.copy(identity = null))
    }

    @Test
    fun concurrentSendsRacingOnSameKeyChangeRotateAndEmitProbeAndCallbackOnce() = runTest {
        val alice = Peer("alice-dev-01", "Alice")
        val bob = Peer("bob-dev-0001", "Bob", department = "dept-b")
        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pins = HubSealingPins(MemoryHubSealingPinStore())
        var now = 1_700_000_000_000L
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val rotations = ConcurrentLinkedQueue<HubKeyRotationEvent>()
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = pins,
            orgStatementIdentityFingerprint = { id -> if (id == bob.id) bob.identityFp else null },
            refresh = { peers.refresh(it) },
            onAutoRotated = { rotations += it },
            lookup = { peers.lookup(it) },
        )
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = alice.id,
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            sealing = sealing,
            standing = { peers.standing(it) },
            refreshPeer = { peers.refresh(it) },
        )

        assertTrue(bridge.canCarry(bob.id))
        val k2 = bob.rotateSealingKey()
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L

        val results = (1..12).map { idx ->
            async {
                val allowed = bridge.canCarry(bob.id)
                val sent = bridge.sendDirect(
                    bob.id,
                    "m-race-$idx",
                    now,
                    MessageWireFrame.TextMessage("m-race-$idx", bob.id, alice.id, "Alice", "secret message $idx", now),
                )
                allowed && sent
            }
        }.awaitAll()

        assertTrue(results.all { it })
        assertEquals(12, relay.sent.size)
        assertEquals(1, rotations.size, "rotation callback must fire once even when 12 sends race")
        assertEquals(1, rotationProbes().size, "probe must emit once even when 12 sends race")
        val probe = rotationProbes().single()
        assertTrue("auto=true" in probe)
        assertFalse("Bob" in probe, "probe must not include full names: $probe")
        assertFalse("secret" in probe, "probe must not include message content: $probe")
        assertFalse(bob.id in probe, "probe must truncate peer id to 8 chars: $probe")
        assertFalse(bob.sealingFp in probe, "probe must truncate fingerprints to 16 chars: $probe")
        assertNotNull(HubSealing.open(k2, alice.crypto.identityPublicKeyEncoded, alice.id, bob.id, "m-race-1", now, relay.sent.first().payload))
    }

    @Test
    fun realChatRepositoryRecordsQuietSystemLineOnceAndDeliversMessageOnAutoRotation() = runBlocking {
        val tempDir = Files.createTempDirectory("flash-autorot-repo").toFile().also { tempDirs += it }
        val db = openEncryptedFlashDatabase(File(tempDir, "alice.db"), "alice-key").also { openDbs += it }
        val alice = Peer("alice-dev-01", "Alice", department = "dept-a")
        val bob = Peer("bob-dev-0001", "Bob", department = "dept-b")
        val t0 = 1_700_000_000_000L
        var now = t0

        db.orgDirectoryDao().setSyncState(
            OrgSyncStateEntity(
                id = 1,
                orgRootFingerprint = "ORG_ROOT_FP",
                directoryEpoch = "epoch-1",
                lastSyncedVersion = 1L,
                offlineGraceDays = 30,
                lastSyncSuccessMs = t0,
                lastSyncAttemptMs = t0,
            ),
        )
        db.orgDirectoryDao().upsertMembers(
            listOf(
                OrgDirectoryMemberEntity(
                    deviceId = bob.id,
                    displayName = "Bob",
                    displayNameFolded = "bob",
                    departmentId = "dept-b",
                    role = "member",
                    subjectPublicKeyFingerprint = bob.identityFp,
                    statementBytes = byteArrayOf(1),
                    statementSerial = 1L,
                    statementIssuedAtMs = t0,
                    statementDelegationSerial = 1L,
                    lastSyncedAtMs = t0,
                ),
            ),
        )
        val resolver = RealOrgPeerResolver(
            dao = db.orgDirectoryDao(),
            trustStore = TestTrustStore(),
            isEnrolled = { true },
            clock = { now },
            enrolledRoot = { "ORG_ROOT_FP" },
        )
        resolver.refreshFromSnapshot()

        val dir = ScriptedDir(mutableMapOf(alice.id to alice, bob.id to bob))
        val pins = HubSealingPins(MemoryHubSealingPinStore())
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val sealing = DirectoryHubSealing(
            crypto = alice.crypto,
            localDeviceId = alice.id,
            ownKey = { alice.sealingKey },
            pins = pins,
            orgStatementIdentityFingerprint = { id -> resolver.resolve(id)?.keyFingerprint },
            refresh = { peers.refresh(it) },
            lookup = { peers.lookup(it) },
        )
        val relay = FakeHubRelay()
        val trust = MemoryEnterpriseTrustStore(
            EnrollmentCredentials(
                hubUrl = "https://hub.example",
                rootFingerprint = "ORG_ROOT_FP",
                rootPublicKey = "root-pk",
                deviceCert = DeviceCert(
                    deviceId = alice.id,
                    subjectPublicKey = "pk-alice",
                    role = "member",
                    department = "dept-a",
                    validFrom = 1L,
                    validTo = Long.MAX_VALUE / 2,
                    serial = 1L,
                    issuerPublicKey = "hub",
                    issuerSignature = "sig",
                ),
            ),
        )
        val notifications = mutableListOf<String>()
        val repo = RealFlashChatRepository(
            localDeviceId = alice.id,
            localDisplayName = "Alice",
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            groupMemberDao = db.groupMemberDao(),
            groupDeliveryDao = db.groupDeliveryDao(),
            isTrustedPeer = { false },
            isOrgPeer = { resolver.isOrgPeer(it) },
            orgPeerResolver = resolver,
            peerNameResolver = { id -> resolver.displayName(id) },
            transportSink = MessageTransportSink { _, _ -> false },
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            onInboundTextMessageWithGroupTitle = { _, _, text, _ -> notifications += text },
            enterpriseTrustStore = trust,
            hubRelay = relay,
            enterpriseDirectoryClient = dir,
            hubPeers = peers,
            hubSealing = sealing,
            scope = scopes.open(),
        ).also { openRepos += it }

        db.conversationDao().upsert(ConversationEntity(id = bob.id, title = "Bob", isGroup = false))
        repo.openConversation(bob.id)
        assertTrue(repo.sendTextToPersisted(bob.id, "hello on k1"))
        val deadline1 = System.currentTimeMillis() + 5_000L
        while (relay.sent.size < 1 && System.currentTimeMillis() < deadline1) delay(20)
        assertEquals(1, relay.sent.size)
        val wire1 = relay.sent.single()
        assertEquals(HubSealingPin(pinned = bob.sealingFp, pending = null), pins.pinOf(bob.id)?.copy(identity = null))

        // Bob re-enrols with K2; TTL passes so Alice's next sends hit D3 auto-rotation.
        val k2 = bob.rotateSealingKey()
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L
        assertTrue(repo.sendTextToPersisted(bob.id, "hello on k2"))
        assertTrue(repo.sendTextToPersisted(bob.id, "second on k2"))

        val deadline2 = System.currentTimeMillis() + 5_000L
        while (relay.sent.count { it.id != wire1.id } < 2 && System.currentTimeMillis() < deadline2) delay(20)
        val afterRotationWires = relay.sent.filter { it.id != wire1.id }
        assertTrue(afterRotationWires.size >= 2, "both post-rotation messages must be sent")

        val deadlineUi = System.currentTimeMillis() + 5_000L
        while (repo.conversationState.value.messages.none { it.text == "Bob's security key was updated." } &&
            System.currentTimeMillis() < deadlineUi
        ) {
            delay(20)
        }

        val state = repo.conversationState.value
        val systemLines = state.messages.filter { it.text == "Bob's security key was updated." }
        assertEquals(1, systemLines.size, "quiet system line must appear exactly once")
        assertFalse(systemLines.single().isMine)
        assertTrue(
            state.hubNotice == null || state.hubNotice?.kind != FlashHubNoticeKind.KEY_CHANGED,
            "auto-rotated key must remain non-blocking with no KEY_CHANGED banner",
        )
        assertTrue(notifications.isEmpty(), "quiet system line must not emit push notification")
        assertEquals(0, repo.chatListState.value.items.firstOrNull { it.id == bob.id }?.unreadCount ?: 0)
        assertEquals(HubSealingPin(pinned = bob.sealingFp, pending = null), pins.pinOf(bob.id)?.copy(identity = null))
        assertEquals(1, rotationProbes().size)

        // Confirm Bob can open the messages sent after rotation with K2.
        for (wire in afterRotationWires) {
            assertNotNull(HubSealing.open(k2, alice.crypto.identityPublicKeyEncoded, alice.id, bob.id, wire.id, wire.sentAt, wire.payload))
        }
    }
}
