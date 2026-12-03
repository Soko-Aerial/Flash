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
import com.transfer.flash.core.enterprise.relay.FlashRelayClient
import com.transfer.flash.core.enterprise.relay.RelayIdentity
import com.transfer.flash.core.enterprise.relay.RelaySessionState
import com.transfer.flash.core.enterprise.relay.RelayTransport
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.relay.AckStatus
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.core.hubprotocol.relay.RelayFrameCodec
import com.transfer.flash.core.messaging.MessageTransportSink
import com.transfer.flash.core.messaging.PeerTrustPolicy
import com.transfer.flash.core.messaging.RealFlashChatRepository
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
import com.transfer.flash.core.security.enterprise.HubSealingKeyPair
import com.transfer.flash.core.security.enterprise.HubSealingPins
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import com.transfer.flash.core.security.enterprise.MemoryHubGroupEpochKeyStore
import com.transfer.flash.core.security.enterprise.MemoryHubSealingPinStore
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.core.security.trust.VouchVerdict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
 * Phase 4 & Phase 4A steps 6-7 verification suite:
 * - A4.1: `HubWaitReason.NOT_VISIBLE` set by `canSignal` & `canCarry` and mapped via `HubNoticeMath`.
 * - A4.2: `NOT_VISIBLE` covers both directory lookup miss (`UNKNOWN`) and Hub `ERR_UNKNOWN_RECIPIENT` refusal.
 * - A4.3: Inbound unknown-sender rejection emits `hub.inbound.rejected peer=<8> reason=unknown_sender` (no content).
 * - A4.4: ERROR-1096 group visibility & Q2b exemption, partial `NOT_VISIBLE` skip, `setWaiting` isolation, group move regression.
 * - A4A.4: `externalContact` toggle on -> targeted refresh makes peer reachable without restart (and 1-shot retry on `ERR_UNKNOWN_RECIPIENT`).
 * - A4A.7: Old client handling of wire `AckStatus.REJECTED` + `ERR_UNKNOWN_RECIPIENT` (no crash, no retry storm).
 * - A4A.8: ORG-tier LAN check without pairing for hidden-department peer absent from org snapshot vs Q2a paired LAN allowed.
 */
class Phase4VisibilityAndRefusalTest {

    private val probes = ConcurrentLinkedQueue<String>()
    private var previousLevel = FlashLogLevel.INFO
    private val tempDirs = mutableListOf<File>()
    private val openDbs = mutableListOf<FlashDatabase>()
    private val openRepos = mutableListOf<RealFlashChatRepository>()
    private val openScopes = mutableListOf<CoroutineScope>()

    @BeforeTest
    fun setUp() {
        probes.clear()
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
        openScopes.forEach { scope ->
            scope.cancel()
            runBlocking { scope.coroutineContext[Job]?.join() }
        }
        openDbs.forEach { it.close() }
        openRepos.clear()
        openScopes.clear()
        openDbs.clear()
        tempDirs.forEach { it.deleteRecursively() }
        tempDirs.clear()
        FlashLog.setMinLevel(previousLevel)
        FlashLog.installSink(FlashLogSink { _, _, _, _ -> })
    }

    private fun inboundRejectedProbes(): List<String> =
        probes.filter { it.startsWith("hub.inbound.rejected ") }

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
        var department: String = "dept-a",
        var hiddenClosed: Boolean = false,
        var publishKey: Boolean = true,
    ) {
        val crypto = JdkCrypto()
        var sealingKey: HubSealingKeyPair = HubSealingKeyPair.generate()

        val identityFp: String
            get() = HubSealingRotationPolicy.sha256Hex(crypto.identityPublicKeyEncoded)

        fun moveTo(newDepartment: String, hiddenClosed: Boolean) {
            department = newDepartment
            this.hiddenClosed = hiddenClosed
            sealingKey = HubSealingKeyPair.generate()
        }

        fun memberEntry(): EnterpriseDirectoryMember = EnterpriseDirectoryMember(
            deviceId = id,
            friendlyName = id.replaceFirstChar { it.uppercase() },
            department = department,
            role = "member",
            online = true,
            subjectPublicKey = Base64.encode(crypto.identityPublicKeyEncoded),
            sealingPublicKey = if (publishKey) Base64.encode(sealingKey.publicKeyEncoded) else null,
            sealingSignature = if (publishKey) sealingKey.bindingSignature(crypto, id) else null,
            hidden = hiddenClosed,
        )

        fun redactedGroupEntry(): EnterpriseDirectoryMember = EnterpriseDirectoryMember(
            deviceId = id,
            friendlyName = id,
            department = "",
            role = "",
            online = false,
            subjectPublicKey = Base64.encode(crypto.identityPublicKeyEncoded),
            sealingPublicKey = if (publishKey) Base64.encode(sealingKey.publicKeyEncoded) else null,
            sealingSignature = if (publishKey) sealingKey.bindingSignature(crypto, id) else null,
            hidden = hiddenClosed,
        )
    }

    private class ScriptedDirectory(
        private val nodes: MutableMap<String, PeerNode>,
        private val sharedGroups: MutableMap<String, Set<String>> = mutableMapOf(),
    ) : HubDirectoryApi, DirectoryPrivacyApi {
        var lookupPersonCalls: Int = 0
        var lookupGroupMemberCalls: Int = 0

        override suspend fun fetchVisibleGroups(
            hubUrl: String,
            deviceId: String,
            department: String?,
        ): FlashResult<List<EnterpriseDirectoryGroup>> = FlashResult.Success(emptyList())

        override suspend fun fetchDepartmentMembers(
            hubUrl: String,
            departmentId: String,
        ): FlashResult<List<EnterpriseDirectoryMember>> = FlashResult.Success(
            nodes.values.filter { it.department == departmentId && !it.hiddenClosed }.map { it.memberEntry() },
        )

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
        ): FlashResult<EnterpriseJoinResult> = FlashResult.Success(EnterpriseJoinResult(EnterpriseJoinStatus.JOINED, requestId))

        override suspend fun fetchPeople(
            hubUrl: String,
            cursor: String?,
            limit: Int,
            q: String?,
            departmentId: String?,
        ): FlashResult<PeoplePage> = FlashResult.Success(
            PeoplePage(nodes.values.filter { !it.hiddenClosed }.map { it.memberEntry() }, nextCursor = null),
        )

        override suspend fun lookupPerson(hubUrl: String, deviceId: String): FlashResult<EnterpriseDirectoryMember?> {
            lookupPersonCalls++
            return FlashResult.Success(nodes[deviceId]?.takeUnless { it.hiddenClosed }?.memberEntry())
        }

        override suspend fun lookupGroupMember(hubUrl: String, deviceId: String): FlashResult<EnterpriseDirectoryMember?> {
            lookupGroupMemberCalls++
            val target = nodes[deviceId] ?: return FlashResult.Success(null)
            if (!target.hiddenClosed) return FlashResult.Success(target.memberEntry())
            val shared = sharedGroups.values.any { deviceId in it }
            return FlashResult.Success(if (shared) target.redactedGroupEntry() else null)
        }

        override suspend fun fetchGroupMembers(hubUrl: String, groupId: String): FlashResult<List<EnterpriseDirectoryMember>> {
            val members = sharedGroups[groupId].orEmpty().mapNotNull { id ->
                val target = nodes[id] ?: return@mapNotNull null
                if (target.hiddenClosed) target.redactedGroupEntry() else target.memberEntry()
            }
            return FlashResult.Success(members)
        }
    }

    private class RecordingSink : HubInboundSink {
        val direct = mutableListOf<Pair<MessageWireFrame, String>>()
        val group = mutableListOf<Pair<GroupWireFrame, String>>()
        override suspend fun direct(frame: MessageWireFrame, from: String) { direct += frame to from }
        override suspend fun group(frame: GroupWireFrame, from: String) { group += frame to from }
    }

    private class TestTrustStore : FlashTrustStore {
        private val pins = mutableMapOf<String, String>()
        private val trusted = mutableSetOf<String>()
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
        override fun vouchingGroups(deviceId: FlashDeviceId): Set<String> = emptySet()
        override fun applyVouch(deviceId: FlashDeviceId, fingerprintHex: String, groupId: String): VouchVerdict = VouchVerdict.CONFLICT_PAIRED
        override fun revokeVouch(deviceId: FlashDeviceId, groupId: String) = Unit
    }

    private fun testCredentials(deviceId: String, crypto: JdkCrypto, department: String = "dept-a"): EnrollmentCredentials =
        EnrollmentCredentials(
            hubUrl = "https://hub.example",
            rootFingerprint = "ORG_ROOT_FP",
            rootPublicKey = "root-pk",
            deviceCert = DeviceCert(
                deviceId = deviceId,
                subjectPublicKey = Base64.encode(crypto.identityPublicKeyEncoded),
                role = "member",
                department = department,
                validFrom = 1L,
                validTo = Long.MAX_VALUE / 2,
                serial = 1L,
                issuerPublicKey = "hub",
                issuerSignature = "sig",
            ),
        )

    @Test
    fun a4_3_inboundUnknownSenderEmitsProbeWithoutContentAndRejects() = runTest {
        val now = 1_700_000_000_000L
        val secretContent = "confidential-quarterly-salary-table"
        val senderId = "stranger9-full-device-id-xyz"
        val relay = FakeHubRelay()
        val bridge = HubChatBridge(
            localDeviceId = "desktop-d",
            port = relay,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
            contentViaHub = { true },
            standing = { HubPeerStanding.UNKNOWN },
            isPaired = { false },
        )
        val sink = RecordingSink()
        val outcome = bridge.handleInbound(
            HubInbound(senderId, "msg-unknown-1", HubSealing.ENVELOPE_TYPE, now, "SEALED.$secretContent"),
            sink,
        )
        assertEquals(HubInboundOutcome.REJECTED, outcome)
        assertEquals(listOf("msg-unknown-1"), relay.recvAcks)
        assertTrue(sink.direct.isEmpty())

        val lines = inboundRejectedProbes()
        assertEquals(1, lines.size)
        val probe = lines.single()
        assertEquals("hub.inbound.rejected peer=stranger reason=unknown_sender", probe)
        assertFalse(secretContent in probe)
        assertFalse(senderId in probe)

        // Spoofed "gk-" envelope from unknown sender must also reject and emit hub.inbound.rejected.
        val spoofOutcome = bridge.handleInbound(
            HubInbound(senderId, "gk-spoof-1", HubSealing.ENVELOPE_TYPE, now, "SEALED.$secretContent"),
            sink,
        )
        assertEquals(HubInboundOutcome.REJECTED, spoofOutcome)
        assertEquals(2, inboundRejectedProbes().size)
    }

    @Test
    fun a4_4_groupSkipsOnlyInvisibleMemberIsolatesSetWaitingAndPreservesQ2bAndMoveRegression() = runTest {
        var now = 1_700_000_000_000L
        val desktop = PeerNode("desktop-d", department = "dept-a")
        val alice = PeerNode("alice-a", department = "dept-a")
        val outsiderNotInHubGroup = PeerNode("hidden-outsider", department = "dept-b", hiddenClosed = true)
        val hiddenGroupMate = PeerNode("phone-hidden", department = "dept-b", hiddenClosed = true)
        val dir = ScriptedDirectory(
            nodes = mutableMapOf(
                desktop.id to desktop,
                alice.id to alice,
                outsiderNotInHubGroup.id to outsiderNotInHubGroup,
                hiddenGroupMate.id to hiddenGroupMate,
            ),
            sharedGroups = mutableMapOf("grp-q2b" to setOf(desktop.id, alice.id, hiddenGroupMate.id)),
        )

        fun makePeersAndBridge(
            owner: PeerNode,
            activeGroups: Map<String, Set<String>>,
        ): Triple<HubPeerDirectory, HubChatBridge, FakeHubRelay> {
            val relay = FakeHubRelay()
            val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { owner.department })
            val sealing = DirectoryHubSealing(
                crypto = owner.crypto,
                localDeviceId = owner.id,
                ownKey = { owner.sealingKey },
                pins = HubSealingPins(MemoryHubSealingPinStore()),
                refresh = { peers.refresh(it) },
                groupMemberLookup = { gid, id -> peers.lookupGroupMember(gid, id) },
                groupMemberRefresh = { gid, id -> peers.refreshGroupMember(gid, id) },
                lookup = { peers.lookup(it) },
            )
            val e2ee = HubGroupE2eeCoordinator(owner.id, owner.crypto, MemoryHubGroupEpochKeyStore())
            val bridge = HubChatBridge(
                localDeviceId = owner.id,
                port = relay,
                timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
                sealing = sealing,
                standing = { peers.standing(it) },
                isPaired = { false },
                groupLinked = { it in activeGroups },
                groupE2ee = e2ee,
                groupMembershipProvider = { gid -> activeGroups[gid]?.let { it to 1L } },
                groupMemberAllowed = { gid, id -> activeGroups[gid]?.contains(id) == true },
                refreshPeer = { peers.refresh(it) },
            )
            return Triple(peers, bridge, relay)
        }

        // 1. Partial visibility + setWaiting isolation:
        // Local roster has desktop, alice (visible), and outsiderNotInHubGroup (NOT_VISIBLE even via /members).
        val (_, dBridge, dRelay) = makePeersAndBridge(
            desktop,
            mapOf("grp-partial" to setOf(desktop.id, alice.id, outsiderNotInHubGroup.id)),
        )
        // Seed a 1:1 waiting reason on outsiderNotInHubGroup (NOT_VISIBLE) and alice (if KEY_CHANGED/etc).
        assertFalse(dBridge.canCarry(outsiderNotInHubGroup.id))
        assertEquals(HubWaitReason.NOT_VISIBLE, dBridge.waiting.value[outsiderNotInHubGroup.id])

        val msg = GroupWireFrame.Message("grp-partial", "gm-1", desktop.id, "Desktop", now, "hello visible team")
        // Visible member alice receives; invisible outsider is skipped; group state stays NOT_VISIBLE (never LEGACY).
        assertFalse(dBridge.sendGroup(outsiderNotInHubGroup.id, "gm-1", now, msg))
        assertTrue(dBridge.sendGroup(alice.id, "gm-1", now, msg))
        assertEquals(2, dRelay.sent.size) // gk- + GROUP_SEALED_V1 for alice only
        assertTrue(dRelay.sent.all { it.to == alice.id })
        val partialState = dBridge.groupE2eeStates.value["grp-partial"]!!
        assertEquals(GroupE2eeCompatStatus.NOT_VISIBLE, partialState.status)
        assertEquals(listOf(outsiderNotInHubGroup.id), partialState.notVisibleMembers)
        assertTrue(partialState.legacyMembers.isEmpty())
        assertEquals(
            "1 member can't be reached through the Hub. Other members still receive end-to-end encrypted messages.",
            partialState.userDisclosure(),
        )
        // Verify setWaiting isolation: sending to alice in group must not clear or alter 1:1 waiting map.
        assertEquals(HubWaitReason.NOT_VISIBLE, dBridge.waiting.value[outsiderNotInHubGroup.id])

        // 2. Q2b bidirectional E2EE with hidden, closed department member who shares hub-linked grp-q2b:
        val (_, q2bDesktopBridge, q2bDesktopRelay) = makePeersAndBridge(
            desktop,
            mapOf("grp-q2b" to setOf(desktop.id, alice.id, hiddenGroupMate.id)),
        )
        val (_, q2bPhoneBridge, q2bPhoneRelay) = makePeersAndBridge(
            hiddenGroupMate,
            mapOf("grp-q2b" to setOf(desktop.id, alice.id, hiddenGroupMate.id)),
        )
        val q2bMsg = GroupWireFrame.Message("grp-q2b", "gm-q2b-1", desktop.id, "Desktop", now, "q2b secret")
        assertTrue(q2bDesktopBridge.canCarry(hiddenGroupMate.id, group = true, groupId = "grp-q2b"))
        assertTrue(q2bDesktopBridge.sendGroup(hiddenGroupMate.id, "gm-q2b-1", now, q2bMsg))
        assertEquals(GroupE2eeCompatStatus.ENCRYPTED, q2bDesktopBridge.groupE2eeStates.value["grp-q2b"]?.status)

        val phoneSink = RecordingSink()
        for (sent in q2bDesktopRelay.sent.filter { it.to == hiddenGroupMate.id }) {
            assertEquals(
                HubInboundOutcome.STORED,
                q2bPhoneBridge.handleInbound(HubInbound(desktop.id, sent.id, sent.type, sent.sentAt, sent.payload), phoneSink),
            )
        }
        assertEquals(1, phoneSink.group.size)
        assertEquals("q2b secret", (phoneSink.group.single().first as GroupWireFrame.Message).text)

        // Reverse direction: hidden-closed phone sends sealed group message back to desktop -> desktop accepts via Q2b!
        val replyMsg = GroupWireFrame.Message("grp-q2b", "gm-q2b-2", hiddenGroupMate.id, "Phone", now + 100L, "q2b reply")
        assertTrue(q2bPhoneBridge.canCarry(desktop.id, group = true, groupId = "grp-q2b"))
        assertTrue(q2bPhoneBridge.sendGroup(desktop.id, "gm-q2b-2", now + 100L, replyMsg))
        val desktopSink = RecordingSink()
        for (sent in q2bPhoneRelay.sent.filter { it.to == desktop.id }) {
            assertEquals(
                HubInboundOutcome.STORED,
                q2bDesktopBridge.handleInbound(HubInbound(hiddenGroupMate.id, sent.id, sent.type, sent.sentAt, sent.payload), desktopSink),
            )
        }
        assertEquals(1, desktopSink.group.size)
        assertEquals("q2b reply", (desktopSink.group.single().first as GroupWireFrame.Message).text)

        // 3. Regression: hiddenGroupMate re-enrols into dept-c (still hidden) -> targeted refresh keeps Q2b working!
        hiddenGroupMate.moveTo("dept-c", hiddenClosed = true)
        now += 15_000L // past 10s minPeerRefreshMs
        val moveMsg = GroupWireFrame.Message("grp-q2b", "gm-q2b-3", desktop.id, "Desktop", now, "after move")
        assertTrue(q2bDesktopBridge.sendGroup(hiddenGroupMate.id, "gm-q2b-3", now, moveMsg))
        for (sent in q2bDesktopRelay.sent.filter { it.to == hiddenGroupMate.id && (it.id.contains("gm-q2b-3") || it.sentAt == now) }) {
            assertEquals(
                HubInboundOutcome.STORED,
                q2bPhoneBridge.handleInbound(HubInbound(desktop.id, sent.id, sent.type, sent.sentAt, sent.payload), phoneSink),
            )
        }
        assertTrue(phoneSink.group.any { (it.first as GroupWireFrame.Message).text == "after move" })
    }

    @Test
    fun a4_2_and_a4a_4_hubUnknownRecipientRefusalTriggersRateLimitedRefreshAndMapsOrRetriesWithoutRestart(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("flash-p4a-refusal").toFile().also { tempDirs += it }
        val db = openEncryptedFlashDatabase(File(tempDir, "desktop.db"), "desktop-key").also { openDbs += it }
        val desktop = PeerNode("desktop-d", department = "dept-a")
        val phone = PeerNode("phone-p", department = "dept-b", hiddenClosed = false)
        var now = 1_700_000_000_000L

        val dir = ScriptedDirectory(mutableMapOf(desktop.id to desktop, phone.id to phone))
        val peers = HubPeerDirectory(dir, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        val sealing = DirectoryHubSealing(
            crypto = desktop.crypto,
            localDeviceId = desktop.id,
            ownKey = { desktop.sealingKey },
            pins = HubSealingPins(MemoryHubSealingPinStore()),
            refresh = { peers.refresh(it) },
            lookup = { peers.lookup(it) },
        )
        val relay = FakeHubRelay()
        val trust = MemoryEnterpriseTrustStore(testCredentials(desktop.id, desktop.crypto, "dept-a"))
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { openScopes += it }
        val repo = RealFlashChatRepository(
            localDeviceId = desktop.id,
            localDisplayName = "Desktop",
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
            isOrgPeer = { false },
            peerNameResolver = { "Phone" },
            transportSink = MessageTransportSink { _, _ -> false },
            scope = repoScope,
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trust,
            hubRelay = relay,
            enterpriseDirectoryClient = dir,
            hubPeers = peers,
            hubSealing = sealing,
        ).also { openRepos += it }

        // Warm cache while phone is visible, then 10s+ later (still well inside 10m TTL) close phone's hidden department.
        assertEquals(HubPeerStanding.MEMBER, peers.standing(phone.id))
        now += HubPeerDirectory.DEFAULT_MIN_PEER_REFRESH_MS + 1L
        phone.hiddenClosed = true
        dir.lookupPersonCalls = 0

        db.conversationDao().upsert(ConversationEntity(id = phone.id, title = "Phone", isGroup = false))
        repo.openConversation(phone.id)
        assertTrue(repo.sendTextToPersisted(phone.id, "msg while stale cache"))
        val deadline1 = System.currentTimeMillis() + 5_000L
        while (
            (relay.sent.size < 1 || db.messageDao().getByLocalId(relay.sent.single().id)?.status != "SENT") &&
            System.currentTimeMillis() < deadline1
        ) {
            delay(20)
        }
        val firstId = relay.sent.single().id

        // Hub refuses with ERR_UNKNOWN_RECIPIENT -> triggers 1 rate-limited refresh -> phone is UNKNOWN -> NOT_VISIBLE, FAILED (no retry storm).
        relay.ackEvents.emit(HubAckEvent(firstId, phone.id, HubAckKind.REFUSED, HubErrorCodes.ERR_UNKNOWN_RECIPIENT))
        val deadlineFail = System.currentTimeMillis() + 5_000L
        while (db.messageDao().getByLocalId(firstId)?.status != "FAILED" && System.currentTimeMillis() < deadlineFail) {
            delay(20)
        }
        assertEquals("FAILED", db.messageDao().getByLocalId(firstId)?.status)
        assertTrue(
            db.outboxDao().dueForDelivery(Long.MAX_VALUE, 100).none { it.localId == firstId },
            "refused closed-dept send must leave outbox so it never storms",
        )
        assertEquals(1, dir.lookupPersonCalls)
        assertEquals(
            "This colleague can't be reached through the Hub. Their department may be hidden or closed to other departments.",
            repo.hubDeliveryNotes.value[firstId]?.text,
        )
        val notice = repo.conversationState.value.hubNotice
        assertEquals(FlashHubNoticeKind.PEER_NOT_VISIBLE, notice?.kind)

        // Burst of extra REFUSED acks inside 10s interval causes ZERO extra lookupPerson calls (rate-limited).
        repeat(20) { idx ->
            relay.ackEvents.emit(HubAckEvent("extra-$idx", phone.id, HubAckKind.REFUSED, HubErrorCodes.ERR_UNKNOWN_RECIPIENT))
        }
        delay(100)
        assertEquals(1, dir.lookupPersonCalls)

        // A4A.4: Department head switches on externalContact = true; after targeted refresh interval, peer becomes reachable without restart!
        phone.hiddenClosed = false
        now += HubPeerDirectory.DEFAULT_MIN_PEER_REFRESH_MS + 1L
        assertNotNull(peers.refresh(phone.id))
        assertEquals(HubPeerStanding.MEMBER, peers.standing(phone.id))

        assertTrue(repo.sendTextToPersisted(phone.id, "msg after externalContact opened"))
        val deadline2 = System.currentTimeMillis() + 5_000L
        while (relay.sent.size < 2 && System.currentTimeMillis() < deadline2) delay(20)
        assertEquals(2, relay.sent.size)
        val openedPayload = relay.sent.last()
        assertEquals(HubSealing.ENVELOPE_TYPE, openedPayload.type)
        assertNotNull(
            HubSealing.open(
                phone.sealingKey,
                desktop.crypto.identityPublicKeyEncoded,
                desktop.id,
                phone.id,
                openedPayload.id,
                openedPayload.sentAt,
                openedPayload.payload,
            ),
        )
    }

    @Test
    fun a4a_7_wireUnknownRecipientAckMapsCleanlyToRefusedWithNoCrashOrRetryStorm() = runBlocking {
        // Verify wire codec -> FlashRelayClient -> FlashRelayHubPort.acks -> HubChatBridge (both old-style no-refresh and new-style).
        val wireJson = RelayFrameCodec.encode(
            RelayFrame.Ack(
                id = "m-wire-refuse",
                to = "phone-p",
                status = AckStatus.REJECTED,
                ts = 1_700_000_000_000L,
                reason = HubErrorCodes.ERR_UNKNOWN_RECIPIENT,
            ),
        )
        val decoded = RelayFrameCodec.decode(wireJson) as RelayFrame.Ack
        assertEquals(AckStatus.REJECTED, decoded.status)
        assertEquals(HubErrorCodes.ERR_UNKNOWN_RECIPIENT, decoded.reason)

        val frames = MutableSharedFlow<RelayFrame>(extraBufferCapacity = 8)
        val transport = object : RelayTransport {
            private val _state = MutableStateFlow(RelaySessionState.CONNECTED)
            override val state: StateFlow<RelaySessionState> = _state.asStateFlow()
            override val incomingFrames: Flow<RelayFrame> = frames.asSharedFlow()
            override suspend fun connect(hubUrl: String, identity: RelayIdentity): Boolean = true
            override suspend fun sendFrame(frame: RelayFrame): Boolean = true
            override suspend fun sendRaw(rawText: String): Boolean = true
            override suspend fun disconnect(reason: String) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { openScopes += it }
        val client = FlashRelayClient("desktop-d", "Desktop", "https://hub.example", transport = transport, scope = scope)
        val port = FlashRelayHubPort(client) { true }

        // Emulate old client bridge (no refreshPeer) and verify HubAckKind.REFUSED terminates with failure note and no crash/loop.
        val ackEventDeferred = kotlinx.coroutines.CompletableDeferred<HubAckEvent>()
        val collectJob = scope.launch {
            val ev = port.acks.first()
            ackEventDeferred.complete(ev)
        }
        frames.emit(decoded)
        val ackEvent = ackEventDeferred.await()
        collectJob.cancel()
        assertEquals(HubAckKind.REFUSED, ackEvent.kind)
        assertEquals(HubErrorCodes.ERR_UNKNOWN_RECIPIENT, ackEvent.reason)
        assertTrue(ackEvent.kind.isFailure)

        // Old client bridge (with refreshPeer = null and reason ignored): returns failed note, no crash, no retry.
        val oldBridge = HubChatBridge(
            localDeviceId = "desktop-d",
            port = FakeHubRelay(),
            standing = { HubPeerStanding.MEMBER },
            refreshPeer = null,
        )
        val oldNote = oldBridge.onAck(ackEvent.copy(reason = null), "Phone")
        assertTrue(oldNote.failed)
        assertFalse(oldBridge.isHubAccepted(ackEvent.id))

        // New client bridge: maps ERR_UNKNOWN_RECIPIENT to NOT_VISIBLE when standing is UNKNOWN, without storming.
        val newBridge = HubChatBridge(
            localDeviceId = "desktop-d",
            port = FakeHubRelay(),
            standing = { HubPeerStanding.UNKNOWN },
            refreshPeer = null,
        )
        val retry = newBridge.onAckAndCheckRetry(ackEvent, "Phone")
        assertFalse(retry)
        assertEquals(HubWaitReason.NOT_VISIBLE, newBridge.waiting.value["phone-p"])
        assertEquals(HubDeliveryText.NOT_VISIBLE, newBridge.notes.value[ackEvent.id]?.text)
    }

    @Test
    fun a4a_8_orgTierLanChatCannotReachHiddenClosedDepartmentWithoutPairingWhilePairedLanWorks(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("flash-p4a-lan").toFile().also { tempDirs += it }
        val db = openEncryptedFlashDatabase(File(tempDir, "outsider.db"), "outsider-key").also { openDbs += it }
        val desktop = PeerNode("desktop-d", department = "dept-a")
        val visibleColleague = PeerNode("alice-a", department = "dept-a")
        val hiddenPeer = PeerNode("phone-hidden-b", department = "dept-b", hiddenClosed = true)
        val pairedHiddenPeer = PeerNode("phone-paired-b", department = "dept-b", hiddenClosed = true)
        val now = 1_700_000_000_000L

        // Org snapshot synced by outsider desktop-d contains ONLY dept-a (server DirectoryVisibility.canListMember omits hidden dept-b).
        db.orgDirectoryDao().setSyncState(
            OrgSyncStateEntity(
                id = 1,
                orgRootFingerprint = "ORG_ROOT_FP",
                directoryEpoch = "ep-1",
                lastSyncedVersion = 1L,
                offlineGraceDays = 30,
                lastSyncSuccessMs = now,
                lastSyncAttemptMs = now,
            ),
        )
        db.orgDirectoryDao().upsertMembers(
            listOf(
                OrgDirectoryMemberEntity(
                    deviceId = visibleColleague.id,
                    displayName = "Alice",
                    displayNameFolded = "alice",
                    departmentId = "dept-a",
                    role = "member",
                    subjectPublicKeyFingerprint = visibleColleague.identityFp,
                    statementBytes = byteArrayOf(1),
                    statementSerial = 1L,
                    statementIssuedAtMs = now,
                    statementDelegationSerial = 1L,
                    lastSyncedAtMs = now,
                ),
            ),
        )
        val trustStore = TestTrustStore().apply {
            savePin(FlashDeviceId(visibleColleague.id), visibleColleague.identityFp)
            savePin(FlashDeviceId(hiddenPeer.id), hiddenPeer.identityFp)
            // Explicit pairing (Q2a) only for pairedHiddenPeer
            trustPeer(FlashDeviceId(pairedHiddenPeer.id), "Paired Phone")
            savePin(FlashDeviceId(pairedHiddenPeer.id), pairedHiddenPeer.identityFp)
        }
        val resolver = RealOrgPeerResolver(
            dao = db.orgDirectoryDao(),
            trustStore = trustStore,
            isEnrolled = { true },
            clock = { now },
            enrolledRoot = { "ORG_ROOT_FP" },
        )
        resolver.refreshFromSnapshot()

        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { openScopes += it }
        val repo = RealFlashChatRepository(
            localDeviceId = desktop.id,
            localDisplayName = "Desktop",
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
            isTrustedPeer = { id -> trustStore.isTrusted(FlashDeviceId(id)) },
            isOrgPeer = { id -> resolver.isOrgPeer(id) },
            orgPeerResolver = resolver,
            peerNameResolver = { id -> resolver.displayName(id) },
            transportSink = MessageTransportSink { _, _ -> false },
            scope = repoScope,
            runInTransaction = { block -> db.runInWriteTransaction(block) },
        ).also { openRepos += it }

        // Unpaired hidden-department peer is NOT in org snapshot -> ORG-tier LAN chat is DENIED.
        assertFalse(resolver.isOrgPeer(hiddenPeer.id))
        assertFalse(PeerTrustPolicy.mayChat(isPaired = false, isOrg = resolver.isOrgPeer(hiddenPeer.id)))
        repo.onInboundWireFrame(
            MessageWireFrame.TextMessage("lan-hidden-1", hiddenPeer.id, hiddenPeer.id, "Hidden", "unauthorized", now),
            transportPeerId = hiddenPeer.id,
        )
        assertNull(db.messageDao().getByLocalId("lan-hidden-1"), "unpaired hidden peer must be rejected on LAN")

        // Visible colleague in org snapshot -> ORG-tier LAN chat is ALLOWED.
        assertTrue(resolver.isOrgPeer(visibleColleague.id))
        assertTrue(PeerTrustPolicy.mayChat(isPaired = false, isOrg = resolver.isOrgPeer(visibleColleague.id)))
        repo.onInboundWireFrame(
            MessageWireFrame.TextMessage("lan-org-1", visibleColleague.id, visibleColleague.id, "Alice", "hi colleague", now),
            transportPeerId = visibleColleague.id,
        )
        assertNotNull(db.messageDao().getByLocalId("lan-org-1"))

        // Explicitly paired hidden-department peer -> LAN chat stays ALLOWED (Q2a).
        assertFalse(resolver.isOrgPeer(pairedHiddenPeer.id))
        assertTrue(PeerTrustPolicy.mayChat(isPaired = trustStore.isTrusted(FlashDeviceId(pairedHiddenPeer.id)), isOrg = false))
        repo.onInboundWireFrame(
            MessageWireFrame.TextMessage("lan-paired-1", pairedHiddenPeer.id, pairedHiddenPeer.id, "Paired", "hi paired", now),
            transportPeerId = pairedHiddenPeer.id,
        )
        assertNotNull(db.messageDao().getByLocalId("lan-paired-1"))
    }
}
