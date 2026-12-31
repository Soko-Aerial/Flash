@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.model.FlashPeerPresence
import com.transfer.flash.core.common.protocol.InviteAppLink
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.HubDirectoryApi
import com.transfer.flash.core.enterprise.HubGroupRoster
import com.transfer.flash.core.enterprise.HubGroupRosterView
import com.transfer.flash.core.enterprise.HubRosterOfferPayload
import com.transfer.flash.core.enterprise.RosterAdoption
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.rest.GroupJoinLinkTarget
import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.core.messaging.protocol.GroupCanonical
import com.transfer.flash.core.messaging.protocol.GroupPolicy
import com.transfer.flash.core.messaging.protocol.GroupWireFrame
import com.transfer.flash.core.messaging.protocol.TestGroupCrypto
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Targeted tests covering every audit fix for local / LAN / hybrid group invitations:
 * L-IF-04, L-IF-19, L-IF-21, L-IF-22, L-IF-28, L-IF-35, L-IF-36, L-IF-42,
 * H-IF-19, H-IF-27, and H-IF-28.
 */
class GroupInviteAuditFixesTest {

    private val dispatcher = Executors.newFixedThreadPool(4).asCoroutineDispatcher()
    private val names = mapOf(
        "dev-a" to "Ada",
        "dev-b" to "Bo",
        "dev-c" to "Cy",
        "dev-d" to "Di",
        "dev-eve" to "Eve",
    )
    private val cryptos = names.keys.associateWith { TestGroupCrypto() }
    private val pairedWith = ConcurrentHashMap<String, MutableSet<String>>()
    private val joinPolicies = ConcurrentHashMap<String, String>()
    private val nodes = LinkedHashMap<String, TestNode>()
    private val wire = ConcurrentLinkedQueue<Envelope>()
    private val liveSessions = ConcurrentHashMap.newKeySet<String>()
    private val repoScopes = mutableListOf<CoroutineScope>()

    private data class Envelope(val from: String, val to: String, val frame: GroupWireFrame)

    private class MutableTestTimeSource(var now: Long = 1_000_000L) : FlashTimeSource {
        override fun nowMs(): Long = now
    }

    private class TestNode(
        val id: String,
        val messageDao: InMemoryMessageDao = InMemoryMessageDao(),
        val conversationDao: InMemoryConversationDao = InMemoryConversationDao(),
        val outboxDao: InMemoryOutboxDao = InMemoryOutboxDao(),
        val memberDao: InMemoryGroupMemberDao = InMemoryGroupMemberDao(),
        val deliveryDao: InMemoryGroupDeliveryDao = InMemoryGroupDeliveryDao(),
        val readCursorDao: InMemoryReadCursorDao = InMemoryReadCursorDao(),
        val inviteDao: InMemoryGroupInviteDao = InMemoryGroupInviteDao(),
        val joinRequestDao: InMemoryGroupJoinRequestDao = InMemoryGroupJoinRequestDao(),
        val secretStore: InMemoryGroupSecretStore = InMemoryGroupSecretStore(),
        val rotationDao: InMemoryGroupRotationDao = InMemoryGroupRotationDao(),
        val vouching: TestVouching,
        val time: MutableTestTimeSource = MutableTestTimeSource(),
        val onlineFlow: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet()),
        val reachableFlow: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet()),
        val hubOnlineFlow: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet()),
        val dialedWithHints: MutableList<Pair<String, List<String>>> = mutableListOf(),
    ) {
        lateinit var repo: RealFlashChatRepository
    }

    @After
    fun tearDown() {
        repoScopes.forEach { it.cancel() }
        dispatcher.close()
    }

    private fun fingerprintHex(key: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(key).joinToString("") { "%02X".format(it) }

    private fun pinOf(id: String): String? =
        cryptos[id]?.publicKey?.let { fingerprintHex(it) }

    private fun node(
        id: String,
        useAsyncHintsDialer: Boolean = false,
        onAsyncHintDial: ((String, List<String>) -> Unit)? = null,
    ): TestNode = nodes.getOrPut(id) {
        val pairs = pairedWith.getOrPut(id) { ConcurrentHashMap.newKeySet() }
        val vouching = TestVouching(
            isPaired = { peer -> peer in pairs },
            pairedPin = { peer -> pinOf(peer) },
        )
        val created = TestNode(id, vouching = vouching)
        created.repo = buildRepoForNode(created, pairs, useAsyncHintsDialer, onAsyncHintDial)
        created
    }

    private fun buildRepoForNode(
        n: TestNode,
        pairs: MutableSet<String> = pairedWith.getOrPut(n.id) { ConcurrentHashMap.newKeySet() },
        useAsyncHintsDialer: Boolean = false,
        onAsyncHintDial: ((String, List<String>) -> Unit)? = null,
    ): RealFlashChatRepository {
        val scope = CoroutineScope(dispatcher + SupervisorJob())
        repoScopes += scope
        val id = n.id
        return RealFlashChatRepository(
            localDeviceId = id,
            localDisplayName = names[id] ?: id,
            messageDao = n.messageDao,
            conversationDao = n.conversationDao,
            outboxDao = n.outboxDao,
            receiptDao = NoopReceiptDao(),
            draftDao = NoopDraftDao(),
            recentSearchDao = NoopRecentSearchDao(),
            reactionDao = NoopReactionDao(),
            groupMemberDao = n.memberDao,
            groupDeliveryDao = n.deliveryDao,
            readCursorDao = n.readCursorDao,
            groupInviteDao = n.inviteDao,
            groupJoinRequestDao = n.joinRequestDao,
            groupSecretStore = n.secretStore,
            groupRotationDao = n.rotationDao,
            peerFeatures = { setOf("gs1") },
            groupJoinPolicy = { gid -> joinPolicies[gid] ?: "approve" },
            isTrustedPeer = { peer -> peer in pairs },
            groupTransportSink = GroupTransportSink { target, frame -> transmit(id, target, frame) },
            transportSink = MessageTransportSink { _, _ -> true },
            scope = scope,
            ioDispatcher = dispatcher,
            onlinePeerIds = n.onlineFlow,
            reachablePeerIds = n.reachableFlow,
            hubOnlinePeerIds = n.hubOnlineFlow,
            timeSource = n.time,
            peerNameResolver = { names[it] },
            groupCrypto = cryptos[id],
            pinnedFingerprint = { peer -> pinOf(peer) },
            peerGroupProtocol = { GroupPolicy.V2_PROTOCOL },
            peerIdentityKey = { peer -> cryptos[peer]?.publicKey },
            groupVouching = n.vouching,
            localAddressHints = { listOf("192.168.1.100:4433") },
            onConnectPeerWithHints = if (useAsyncHintsDialer || onAsyncHintDial != null) {
                { peerId, hints ->
                    n.dialedWithHints.add(peerId to hints)
                    onAsyncHintDial?.invoke(peerId, hints)
                }
            } else {
                null
            },
        )
    }

    private fun pair(a: String, b: String) {
        pairedWith.getOrPut(a) { ConcurrentHashMap.newKeySet() }.add(b)
        pairedWith.getOrPut(b) { ConcurrentHashMap.newKeySet() }.add(a)
    }

    private fun pairKey(x: String, y: String): String = listOf(x, y).sorted().joinToString("|")

    private fun isConnected(x: String, y: String): Boolean = pairKey(x, y) in liveSessions

    private fun transmit(from: String, to: String, frame: GroupWireFrame): Boolean {
        if (!isConnected(from, to)) return false
        wire.add(Envelope(from, to, overTheWire(frame)))
        return true
    }

    private suspend fun connect(x: String, y: String) {
        val nx = node(x)
        val ny = node(y)
        liveSessions.add(pairKey(x, y))
        nx.onlineFlow.value = nx.onlineFlow.value + y
        ny.onlineFlow.value = ny.onlineFlow.value + x
        for ((self, peer) in listOf(x to y, y to x)) {
            val repo = nodes.getValue(self).repo
            repo.notifyPeerSessionUp(peer)
            repo.sendGroupSyncRequests(peer)
            repo.reconcileGroupMembership(peer)
        }
        settle()
    }

    private suspend fun disconnect(x: String, y: String) {
        liveSessions.remove(pairKey(x, y))
        nodes[x]?.let { it.onlineFlow.value = it.onlineFlow.value - y }
        nodes[y]?.let { it.onlineFlow.value = it.onlineFlow.value - x }
        nodes[x]?.repo?.notifyPeerSessionDown(y)
        nodes[y]?.repo?.notifyPeerSessionDown(x)
        settle()
    }

    private suspend fun drain() {
        var safety = 100
        while (safety-- > 0) {
            val env = wire.poll() ?: break
            nodes[env.to]?.repo?.onInboundGroupWireFrame(env.from, env.frame)
        }
    }

    private suspend fun settle(cycles: Int = 10, pauseMs: Long = 60) {
        repeat(cycles) {
            drain()
            delay(pauseMs)
        }
    }

    @Test
    fun lIf28_spoofedOrUnauthorizedJoinDecisionIsRejectedWhileSignedOwnerAndAdminDecisionsWork() = runBlocking {
        val a = node("dev-a")
        val c = node("dev-c")
        val eve = node("dev-eve")

        val groupId = (a.repo.createGroupForInvite("Sec Check Group") as FlashResult.Success).value
        val inviteUrl = (a.repo.inviteFor(groupId) as FlashResult.Success).value
        assertTrue(c.repo.acceptInvite(inviteUrl) is FlashResult.Success)
        val initialSecret = c.secretStore.current(groupId)
        assertNotNull(initialSecret)
        assertTrue(groupId in c.vouching.groupsOf("dev-a"))

        // Unauthenticated attacker ("dev-eve") tries to spoof a refusal claiming decidedBy="dev-eve"
        val now = 2_000_000L
        val decBytesEve = GroupCanonical.joinDecisionBytes(groupId, "dev-c", false, "spoofed", "dev-eve", now)!!
        val eveSig = GroupCanonical.encode(cryptos.getValue("dev-eve").sign(decBytesEve))
        c.repo.onInboundGroupWireFrame(
            "dev-eve",
            GroupWireFrame.GsJoinDecision(
                groupId = groupId,
                from = "dev-eve",
                subjectId = "dev-c",
                approved = false,
                reason = "spoofed",
                decidedBy = "dev-eve",
                decidedAtMs = now,
                signature = eveSig,
            ),
        )

        // Attacker also tries forging decidedBy="dev-a" signed by Eve's key!
        val decBytesFakeAda = GroupCanonical.joinDecisionBytes(groupId, "dev-c", false, "spoofed", "dev-a", now)!!
        val fakeAdaSig = GroupCanonical.encode(cryptos.getValue("dev-eve").sign(decBytesFakeAda))
        c.repo.onInboundGroupWireFrame(
            "dev-eve",
            GroupWireFrame.GsJoinDecision(
                groupId = groupId,
                from = "dev-eve",
                subjectId = "dev-c",
                approved = false,
                reason = "spoofed",
                decidedBy = "dev-a",
                decidedAtMs = now,
                signature = fakeAdaSig,
            ),
        )
        settle(cycles = 4)

        // Neither spoofed refusal wipes invite, secret, or vouch!
        assertEquals("PENDING_CONTACT", c.inviteDao.getByGroupId(groupId)?.state)
        assertNotNull(c.secretStore.current(groupId))
        assertTrue(groupId in c.vouching.groupsOf("dev-a"))

        // Now Cy connects to Ada -> sends request -> Ada genuinely refuses (valid signature)
        connect("dev-a", "dev-c")
        settle(cycles = 10)
        assertTrue(a.repo.refuseJoinRequest(groupId, "dev-c", "declined") is FlashResult.Success)
        settle(cycles = 8)

        assertEquals("REFUSED", c.inviteDao.getByGroupId(groupId)?.state)
        assertNull(c.secretStore.current(groupId))
        assertFalse(groupId in c.vouching.groupsOf("dev-a"))
    }

    @Test
    fun lIf19_asyncHintDialerDoesNotMarkExhaustedPrematurelyAndProbesConnectedNonInviterMember() = runBlocking {
        // Part A: async onConnectPeerWithHints without onConnectPeerHint must NOT falsely mark hintsExhausted
        val a = node("dev-a")
        val groupId = (a.repo.createGroupForInvite("Hint Race") as FlashResult.Success).value
        val inviteUrl = (a.repo.inviteFor(groupId) as FlashResult.Success).value

        val c = node("dev-c", useAsyncHintsDialer = true)
        assertTrue(c.repo.acceptInvite(inviteUrl) is FlashResult.Success)
        delay(450)
        assertEquals("Connecting to inviter…", c.repo.inviteStatusSentence(groupId))

        // Part B: Cy already connected to active non-inviter member Bo while inviter Ada is offline
        pair("dev-a", "dev-b")
        val a2 = node("dev-a")
        val b = node("dev-b")
        val g2 = (a2.repo.createGroup("Mesh Provers", setOf("dev-b")) as FlashResult.Success).value
        connect("dev-a", "dev-b")
        settle(cycles = 12)
        disconnect("dev-a", "dev-b")
        val invite2 = (a2.repo.inviteFor(g2) as FlashResult.Success).value

        val d = node("dev-d")
        // Di connects to Bo BEFORE accepting Ada's invite
        connect("dev-d", "dev-b")
        settle(cycles = 6)

        assertTrue(d.repo.acceptInvite(invite2) is FlashResult.Success)
        settle(cycles = 12)

        assertEquals("PENDING_APPROVAL", d.inviteDao.getByGroupId(g2)?.state)
        assertTrue(b.joinRequestDao.getAllForGroup(g2).any { it.subjectId == "dev-d" && it.state == "PENDING" })
    }

    @Test
    fun lIf21_forwardedApproveCompletesViaNonAdminMemberWithoutDirectAdminLink() = runBlocking {
        pair("dev-a", "dev-b")
        val a = node("dev-a")
        val b = node("dev-b")
        val c = node("dev-c")

        val groupId = (a.repo.createGroup("Bridge Group", setOf("dev-b")) as FlashResult.Success).value
        connect("dev-a", "dev-b")
        settle(cycles = 12)

        val inviteUrl = (a.repo.inviteFor(groupId) as FlashResult.Success).value
        assertTrue(c.repo.acceptInvite(inviteUrl) is FlashResult.Success)

        // Cy connects ONLY to non-admin member Bo (NO direct link between Ada and Cy!)
        connect("dev-c", "dev-b")
        settle(cycles = 15)

        assertEquals(1, a.joinRequestDao.getAllForGroup(groupId).size)
        assertEquals("PENDING", a.joinRequestDao.getAllForGroup(groupId)[0].state)

        // Ada approves while NO session exists between Ada and Cy!
        assertTrue(a.repo.approveJoinRequest(groupId, "dev-c") is FlashResult.Success)
        settle(cycles = 15)

        // Bo relays approval + bundle to Cy -> Cy becomes active member WITHOUT connecting to Ada!
        val cyMember = c.memberDao.member(groupId, "dev-c")
        assertNotNull("Cy became a member via Bo relay", cyMember)
        assertTrue("Cy is active", cyMember!!.isActive)
        assertTrue(c.inviteDao.getByGroupId(groupId)?.state in setOf("APPROVED", "JOINED"))
        assertEquals("APPROVED", b.joinRequestDao.getAllForGroup(groupId).firstOrNull { it.subjectId == "dev-c" }?.state)
    }

    @Test
    fun lIf22_forwardedRefuseRelayedViaNonAdminMemberAndDoesNotInfinitelyReforward() = runBlocking {
        pair("dev-a", "dev-b")
        val a = node("dev-a")
        val b = node("dev-b")
        val c = node("dev-c")

        val groupId = (a.repo.createGroup("Refuse Relay", setOf("dev-b")) as FlashResult.Success).value
        connect("dev-a", "dev-b")
        settle(cycles = 12)

        val inviteUrl = (a.repo.inviteFor(groupId) as FlashResult.Success).value
        assertTrue(c.repo.acceptInvite(inviteUrl) is FlashResult.Success)
        connect("dev-c", "dev-b")
        settle(cycles = 15)

        assertEquals(1, a.joinRequestDao.getAllForGroup(groupId).size)

        // Ada refuses while NO direct session exists between Ada and Cy
        assertTrue(a.repo.refuseJoinRequest(groupId, "dev-c", "not allowed") is FlashResult.Success)
        settle(cycles = 15)

        // Bo updates its row to REFUSED and relays refusal to Cy
        assertEquals("REFUSED", b.joinRequestDao.getAllForGroup(groupId).firstOrNull { it.subjectId == "dev-c" }?.state)
        assertEquals("REFUSED", c.inviteDao.getByGroupId(groupId)?.state)
        assertNull(c.secretStore.current(groupId))
        assertFalse(groupId in c.vouching.groupsOf("dev-a"))

        // Reconnect Bo and Ada: Bo must NOT re-forward the refused request back to PENDING!
        disconnect("dev-a", "dev-b")
        connect("dev-a", "dev-b")
        settle(cycles = 8)
        assertEquals("REFUSED", a.joinRequestDao.getAllForGroup(groupId).firstOrNull { it.subjectId == "dev-c" }?.state)
    }

    @Test
    fun lIf04_newGroupWithMembersInitializesEpoch1SecretSoNonAdminCanInviteImmediately() = runBlocking {
        pair("dev-a", "dev-b")
        val a = node("dev-a")
        val b = node("dev-b")

        // Ada creates group via createGroup (NOT createGroupForInvite, and Ada never calls inviteFor!)
        val groupId = (a.repo.createGroup("Immediate Share", setOf("dev-b")) as FlashResult.Success).value
        assertNotNull("Owner has epoch-1 secret immediately", a.secretStore.current(groupId))

        connect("dev-a", "dev-b")
        settle(cycles = 12)

        // Default SHARERS_ALL: Bo can generate an invite immediately without Ada opening or inviting first
        assertNotNull("Member Bo received epoch-1 secret", b.secretStore.current(groupId))
        val boInvite = b.repo.inviteFor(groupId)
        assertTrue("Non-admin Bo can generate invite immediately: $boInvite", boInvite is FlashResult.Success)
    }

    @Test
    fun lIf42_readmittedRemovedMemberCanReceiveCurrentSecretHandover() = runBlocking {
        pair("dev-a", "dev-b")
        val a = node("dev-a")
        val b = node("dev-b")

        val groupId = (a.repo.createGroup("Rejoin Group", setOf("dev-b")) as FlashResult.Success).value
        connect("dev-a", "dev-b")
        settle(cycles = 10)

        // Remove Bo (rotates epoch to 2 with removedIds=[dev-b])
        assertTrue(a.repo.removeGroupMember(groupId, "dev-b") is FlashResult.Success)
        settle(cycles = 10)
        assertFalse(b.memberDao.member(groupId, "dev-b")?.isActive ?: true)

        // Clear Bo's old secrets and re-add Bo while disconnected, then reconnect
        b.secretStore.forget(groupId)
        assertTrue(a.repo.addGroupMembers(groupId, setOf("dev-b")) is FlashResult.Success)
        settle(cycles = 12)

        assertTrue("Bo is active again", b.memberDao.member(groupId, "dev-b")?.isActive == true)
        val epoch = a.secretStore.current(groupId)?.epoch ?: error("missing epoch")

        // Send GsSecretRequest from Bo to Ada over wire
        a.repo.onInboundGroupWireFrame(
            "dev-b",
            GroupWireFrame.GsSecretRequest(groupId, "dev-b", epoch),
        )
        settle(cycles = 8)

        assertNotNull(
            "Re-admitted member Bo received current group secret despite earlier removedIds rotation",
            b.secretStore.get(groupId, epoch),
        )
    }

    @Test
    fun lIf36_reAcceptingInviteDoesNotRegressPendingApproval() = runBlocking {
        val a = node("dev-a")
        val c = node("dev-c")

        val groupId = (a.repo.createGroupForInvite("No Regress") as FlashResult.Success).value
        val inviteUrl = (a.repo.inviteFor(groupId) as FlashResult.Success).value

        assertTrue(c.repo.acceptInvite(inviteUrl) is FlashResult.Success)
        connect("dev-a", "dev-c")
        settle(cycles = 10)
        assertEquals("PENDING_APPROVAL", c.inviteDao.getByGroupId(groupId)?.state)

        // Re-accept the same invite while approval is pending
        assertTrue(c.repo.acceptInvite(inviteUrl) is FlashResult.Success)
        settle(cycles = 5)
        assertEquals("PENDING_APPROVAL", c.inviteDao.getByGroupId(groupId)?.state)
    }

    @Test
    fun lIf35_pendingInviteGroupNameAndAddressHintsSurviveRepositoryRestart() = runBlocking {
        val a = node("dev-a")
        val groupId = (a.repo.createGroupForInvite("Restart Persistence Club") as FlashResult.Success).value
        val inviteUrl = (a.repo.inviteFor(groupId) as FlashResult.Success).value

        val sharedInviteDao = InMemoryGroupInviteDao()
        val sharedSecretStore = InMemoryGroupSecretStore()
        val sharedVouching = TestVouching(isPaired = { false }, pairedPin = { null })
        val hintsDialedAfterRestart = mutableListOf<Pair<String, String>>()

        fun createCyRepo(onHint: (String, String) -> Boolean): RealFlashChatRepository {
            val scope = CoroutineScope(dispatcher + SupervisorJob())
            repoScopes += scope
            return RealFlashChatRepository(
                localDeviceId = "dev-c",
                localDisplayName = "Cy",
                messageDao = InMemoryMessageDao(),
                conversationDao = InMemoryConversationDao(),
                outboxDao = InMemoryOutboxDao(),
                receiptDao = NoopReceiptDao(),
                draftDao = NoopDraftDao(),
                recentSearchDao = NoopRecentSearchDao(),
                reactionDao = NoopReactionDao(),
                groupMemberDao = InMemoryGroupMemberDao(),
                groupDeliveryDao = InMemoryGroupDeliveryDao(),
                readCursorDao = InMemoryReadCursorDao(),
                groupInviteDao = sharedInviteDao,
                groupJoinRequestDao = InMemoryGroupJoinRequestDao(),
                groupSecretStore = sharedSecretStore,
                groupRotationDao = InMemoryGroupRotationDao(),
                peerFeatures = { setOf("gs1") },
                isTrustedPeer = { false },
                groupTransportSink = GroupTransportSink { _, _ -> false },
                transportSink = MessageTransportSink { _, _ -> true },
                scope = scope,
                ioDispatcher = dispatcher,
                groupCrypto = cryptos.getValue("dev-c"),
                pinnedFingerprint = { null },
                peerGroupProtocol = { GroupPolicy.V2_PROTOCOL },
                peerIdentityKey = { cryptos[it]?.publicKey },
                groupVouching = sharedVouching,
                onConnectPeerHint = { p, h -> onHint(p, h) },
            )
        }

        val repo1 = createCyRepo { _, _ -> false }
        assertTrue(repo1.acceptInvite(inviteUrl) is FlashResult.Success)
        delay(200)

        val persisted = sharedInviteDao.getByGroupId(groupId)
        assertEquals("Restart Persistence Club", persisted?.groupName)
        assertTrue(persisted?.addressHintsJson?.contains("192.168.1.100:4433") == true)

        // Simulate app restart with a brand new repository reading the same persisted DAOs
        val repo2 = createCyRepo { peerId, hint ->
            hintsDialedAfterRestart.add(peerId to hint)
            false
        }
        delay(200)

        repo2.retryPendingInviteHints()
        delay(200)
        assertTrue(
            "Persisted address hints dialed on retry after restart: $hintsDialedAfterRestart",
            hintsDialedAfterRestart.contains("dev-a" to "192.168.1.100:4433"),
        )
        val status = repo2.inviteStatusSentence(groupId)
        assertTrue(
            "Group name restored from persistence after restart (got: $status)",
            status?.contains("Restart Persistence Club") == true,
        )
    }

    @Test
    fun hIf19_wrongHubOriginLinkFailsImmediatelyWithoutCallingHubDirectory() = runBlocking {
        var resolveCalls = 0
        val directoryApi = object : HubDirectoryApi {
            override suspend fun fetchVisibleGroups(hubUrl: String, deviceId: String, department: String?) =
                FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseDirectoryGroup>())
            override suspend fun fetchDepartmentMembers(hubUrl: String, departmentId: String) =
                FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseDirectoryMember>())
            override suspend fun fetchDepartments(hubUrl: String) =
                FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseDepartment>())
            override suspend fun requestJoin(hubUrl: String, groupId: String, message: String?) =
                FlashResult.Failure(FlashError.Unknown("unused"))
            override suspend fun fetchJoinRequests(hubUrl: String, groupId: String?) =
                FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseJoinRequest>())
            override suspend fun decideJoinRequest(hubUrl: String, requestId: String, approve: Boolean, reason: String?) =
                FlashResult.Failure(FlashError.Unknown("unused"))
            override suspend fun resolveGroupJoinLink(hubUrl: String, token: String): FlashResult<GroupJoinLinkTarget> {
                resolveCalls++
                return FlashResult.Success(GroupJoinLinkTarget("hub-g1", "Alpha"))
            }
        }
        val trustStore = MemoryEnterpriseTrustStore(
            EnrollmentCredentials(
                hubUrl = "https://hub-a.example.org",
                rootFingerprint = "fp",
                rootPublicKey = "root",
                deviceCert = DeviceCert(
                    deviceId = "dev-c",
                    subjectPublicKey = "pk",
                    role = "member",
                    department = "Ops",
                    validFrom = 1L,
                    validTo = Long.MAX_VALUE / 2,
                    serial = 1L,
                    issuerPublicKey = "hub",
                    issuerSignature = "sig",
                ),
            ),
        )
        val scope = CoroutineScope(dispatcher + SupervisorJob())
        repoScopes += scope
        val repo = RealFlashChatRepository(
            localDeviceId = "dev-c",
            localDisplayName = "Cy",
            messageDao = InMemoryMessageDao(),
            conversationDao = InMemoryConversationDao(),
            outboxDao = InMemoryOutboxDao(),
            receiptDao = NoopReceiptDao(),
            draftDao = NoopDraftDao(),
            recentSearchDao = NoopRecentSearchDao(),
            reactionDao = NoopReactionDao(),
            groupMemberDao = InMemoryGroupMemberDao(),
            enterpriseTrustStore = trustStore,
            enterpriseDirectoryClient = directoryApi,
            scope = scope,
            ioDispatcher = dispatcher,
        )

        val wrongHubLink = InviteAppLink.wrap("hub-b.example.org", InviteAppLink.hubGroupInvite("tok123")!!)!!
        val res = repo.acceptInvite(wrongHubLink)
        assertTrue(res is FlashResult.Failure)
        assertEquals(0, resolveCalls)
        assertEquals(
            "This invite belongs to a different Hub (hub-b.example.org).",
            ((res as FlashResult.Failure).error as FlashError.Unknown).message,
        )
    }

    @Test
    fun hIf27_and_hIf28_hubGroupHeaderAvoidsRelayStickinessAndProjectsClearPendingJoin() = runBlocking {
        val hubGroupId = "hub-grp-audit"
        val convDao = InMemoryConversationDao()
        val memberDao = InMemoryGroupMemberDao()
        convDao.upsert(ConversationEntity(id = hubGroupId, title = "Platform", isGroup = true, sortOrder = 1L))
        memberDao.upsert(GroupMemberEntity(hubGroupId, "dev-c", "Cy", "member", 1L, 1L, "hub_roster_1", true))
        memberDao.upsert(GroupMemberEntity(hubGroupId, "dev-b", "Bo", "member", 1L, 1L, "hub_roster_1", true))

        val trustStore = MemoryEnterpriseTrustStore()
        trustStore.linkGroupToHub(hubGroupId)
        trustStore.setPendingJoin(hubGroupId, "Platform")

        val roster = HubGroupRoster(hubGroupId, "Platform", 2L, setOf("dev-c", "dev-b", "dev-a"), setOf("dev-a"), Long.MAX_VALUE / 2)
        val rosterView = object : HubGroupRosterView {
            override fun current(groupId: String, nowMs: Long) = roster.takeIf { it.groupId == groupId }
            override fun isHubGroup(groupId: String) = groupId == hubGroupId
            override fun revocationBlocks(groupId: String) = false
            override fun offerFor(groupId: String, nowMs: Long): HubRosterOfferPayload? = null
            override fun groupIds() = setOf(hubGroupId)
            override suspend fun refresh() {}
            override suspend fun clear() {}
            override suspend fun adopt(offer: HubRosterOfferPayload, offeredBy: String?) = RosterAdoption.INVALID
        }

        val onlineFlow = MutableStateFlow<Set<String>>(emptySet())
        val reachableFlow = MutableStateFlow<Set<String>>(emptySet())
        val hubOnlineFlow = MutableStateFlow(setOf("dev-a"))

        val scope = CoroutineScope(dispatcher + SupervisorJob())
        repoScopes += scope
        val repo = RealFlashChatRepository(
            localDeviceId = "dev-c",
            localDisplayName = "Cy",
            messageDao = InMemoryMessageDao(),
            conversationDao = convDao,
            outboxDao = InMemoryOutboxDao(),
            receiptDao = NoopReceiptDao(),
            draftDao = NoopDraftDao(),
            recentSearchDao = NoopRecentSearchDao(),
            reactionDao = NoopReactionDao(),
            groupMemberDao = memberDao,
            enterpriseTrustStore = trustStore,
            hubGroupRosters = rosterView,
            onlinePeerIds = onlineFlow,
            reachablePeerIds = reachableFlow,
            hubOnlinePeerIds = hubOnlineFlow,
            scope = scope,
            ioDispatcher = dispatcher,
        )

        // H-IF-28: projecting hub roster clears pendingJoin immediately
        repo.refreshHubGroupRosters()
        assertNull("pendingJoin cleared once roster membership is projected", trustStore.pendingJoins.value[hubGroupId])

        // H-IF-27: strictly Hub-only ("dev-a" on Hub, no LAN peer discovered or connecting) -> Relay
        repo.openConversation(hubGroupId)
        val relayHeader = withTimeout(5_000) {
            repo.conversationState.first { it.header.title == "Platform" && it.header.onlineCount == 1 }.header
        }
        assertEquals(FlashNetworkTransport.Relay, relayHeader.transport)
        assertEquals(FlashPeerPresence.Online, relayHeader.presence)

        // When member Bo ("dev-b") is locally discovered on LAN (reachablePeerIds), header does NOT stick on Relay
        reachableFlow.value = setOf("dev-b")
        val lanReachableHeader = withTimeout(5_000) {
            repo.conversationState.first { it.header.transport != FlashNetworkTransport.Relay }.header
        }
        assertEquals(FlashNetworkTransport.Unknown, lanReachableHeader.transport)
        assertEquals(FlashPeerPresence.Reachable, lanReachableHeader.presence)

        // Once live LAN session opens -> Lan + Online
        onlineFlow.value = setOf("dev-b")
        val lanLiveHeader = withTimeout(5_000) {
            repo.conversationState.first { it.header.transport == FlashNetworkTransport.Lan }.header
        }
        assertEquals(FlashNetworkTransport.Lan, lanLiveHeader.transport)
        assertEquals(FlashPeerPresence.Online, lanLiveHeader.presence)
    }

    @Test
    fun demotedAndRemovedAdminCannotUseStaleAdminCertToForgeJoinDecision() = runBlocking {
        pair("dev-a", "dev-b")
        pair("dev-a", "dev-d")
        val a = node("dev-a")
        val b = node("dev-b")
        val c = node("dev-c")
        val d = node("dev-d")

        val groupId = (a.repo.createGroup("Stale Cert Guard", setOf("dev-b", "dev-d")) as FlashResult.Success).value
        connect("dev-a", "dev-b")
        connect("dev-a", "dev-d")
        settle(cycles = 10)

        // Promote Bo to admin and capture the owner-signed admin certificate before demotion/removal.
        assertTrue(a.repo.promoteAdmin(groupId, "dev-b") is FlashResult.Success)
        settle(cycles = 10)
        val boAdminRow = a.memberDao.member(groupId, "dev-b")!!
        val staleAdminCert = com.transfer.flash.core.messaging.protocol.MemberCert(
            groupId = boAdminRow.groupId,
            subjectId = boAdminRow.deviceId,
            subjectKey = boAdminRow.subjectKey!!,
            label = boAdminRow.displayName,
            role = boAdminRow.role,
            seq = boAdminRow.membershipVersion,
            opId = boAdminRow.operationId,
            active = boAdminRow.isActive,
            issuerId = boAdminRow.issuerId!!,
            sig = boAdminRow.certSig!!,
        )
        val conv = a.conversationDao.get(groupId)!!
        val charter = com.transfer.flash.core.messaging.protocol.GroupCharter(
            groupId = groupId,
            name = conv.title,
            ownerId = conv.groupCreatedBy!!,
            ownerKey = conv.groupOwnerKey!!,
            createdAt = conv.groupCreatedAt!!,
            nonce = conv.groupNonce!!,
            proto = conv.groupProto,
            sig = conv.groupCharterSig!!,
        )

        val inviteUrl = (a.repo.inviteFor(groupId) as FlashResult.Success).value
        assertTrue(c.repo.acceptInvite(inviteUrl) is FlashResult.Success)

        // Connect Cy to Di (non-admin) so Di holds a PENDING join request for Cy.
        connect("dev-c", "dev-d")
        settle(cycles = 10)
        assertEquals("PENDING", d.joinRequestDao.getAllForGroup(groupId).firstOrNull { it.subjectId == "dev-c" }?.state)

        // 1. Demote Bo back to member; Di receives the updated roster.
        assertTrue(a.repo.demoteAdmin(groupId, "dev-b") is FlashResult.Success)
        settle(cycles = 10)
        assertEquals("member", d.memberDao.member(groupId, "dev-b")?.role)

        // Demoted Bo signs a GsJoinDecision approving Cy and attaches the old adminCert -> Di must reject it!
        val now = 3_000_000L
        val decBytes1 = GroupCanonical.joinDecisionBytes(groupId, "dev-c", true, "approved", "dev-b", now)!!
        val boSig1 = GroupCanonical.encode(cryptos.getValue("dev-b").sign(decBytes1))
        d.repo.onInboundGroupWireFrame(
            "dev-b",
            GroupWireFrame.GsJoinDecision(
                groupId = groupId,
                from = "dev-b",
                subjectId = "dev-c",
                approved = true,
                reason = "approved",
                decidedBy = "dev-b",
                decidedAtMs = now,
                signature = boSig1,
                charter = charter,
                adminCert = staleAdminCert,
            ),
        )
        settle(cycles = 4)
        assertEquals("PENDING", d.joinRequestDao.getAllForGroup(groupId).firstOrNull { it.subjectId == "dev-c" }?.state)
        assertNull(c.memberDao.member(groupId, "dev-c"))

        // 2. Remove Bo from the group; Di has Bo as inactive. Bo presenting staleAdminCert is still rejected.
        assertTrue(a.repo.removeGroupMember(groupId, "dev-b") is FlashResult.Success)
        settle(cycles = 10)
        assertFalse(d.memberDao.member(groupId, "dev-b")?.isActive ?: true)

        val now2 = 3_100_000L
        val decBytes2 = GroupCanonical.joinDecisionBytes(groupId, "dev-c", false, "forged-refuse", "dev-b", now2)!!
        val boSig2 = GroupCanonical.encode(cryptos.getValue("dev-b").sign(decBytes2))
        d.repo.onInboundGroupWireFrame(
            "dev-b",
            GroupWireFrame.GsJoinDecision(
                groupId = groupId,
                from = "dev-b",
                subjectId = "dev-c",
                approved = false,
                reason = "forged-refuse",
                decidedBy = "dev-b",
                decidedAtMs = now2,
                signature = boSig2,
                charter = charter,
                adminCert = staleAdminCert,
            ),
        )
        // Also simulate Cy having a local inactive roster row for Bo and receiving Bo's stale adminCert directly.
        c.memberDao.upsert(a.memberDao.member(groupId, "dev-b")!!)
        c.repo.onInboundGroupWireFrame(
            "dev-b",
            GroupWireFrame.GsJoinDecision(
                groupId = groupId,
                from = "dev-b",
                subjectId = "dev-c",
                approved = false,
                reason = "forged-refuse",
                decidedBy = "dev-b",
                decidedAtMs = now2,
                signature = boSig2,
                charter = charter,
                adminCert = staleAdminCert,
            ),
        )
        settle(cycles = 4)
        assertEquals("PENDING", d.joinRequestDao.getAllForGroup(groupId).firstOrNull { it.subjectId == "dev-c" }?.state)
        assertEquals("PENDING_APPROVAL", c.inviteDao.getByGroupId(groupId)?.state)
        assertNotNull(c.secretStore.current(groupId))
    }

    @Test
    fun cancelPendingInviteCleansLocalAndHubPendingState() = runBlocking {
        // Part A: Local invite cancellation cleans invite state, secret (when not active member), and group vouch without breaking paired peers
        val a = node("dev-a")
        val c = node("dev-c")
        val groupId = (a.repo.createGroupForInvite("Cancel Local") as FlashResult.Success).value
        val inviteUrl = (a.repo.inviteFor(groupId) as FlashResult.Success).value

        assertTrue(c.repo.acceptInvite(inviteUrl) is FlashResult.Success)
        assertNotNull(c.secretStore.current(groupId))
        assertTrue(groupId in c.vouching.groupsOf("dev-a"))
        assertEquals("PENDING_CONTACT", c.inviteDao.getByGroupId(groupId)?.state)

        // Cancelling clears local state and marks ABANDONED
        assertTrue(c.repo.cancelPendingInvite(groupId) is FlashResult.Success)
        assertEquals("ABANDONED", c.inviteDao.getByGroupId(groupId)?.state)
        assertNull(c.secretStore.current(groupId))
        assertFalse(groupId in c.vouching.groupsOf("dev-a"))
        assertEquals("Cancelled", c.repo.inviteStatusSentence(groupId))

        // Paired peer's pin survives vouch revocation on cancel
        pair("dev-b", "dev-c")
        val b = node("dev-b")
        val g2 = (b.repo.createGroupForInvite("Cancel Paired") as FlashResult.Success).value
        val invite2 = (b.repo.inviteFor(g2) as FlashResult.Success).value
        assertTrue(c.repo.acceptInvite(invite2) is FlashResult.Success)
        assertTrue(c.repo.cancelPendingInvite(g2) is FlashResult.Success)
        assertEquals(pinOf("dev-b"), c.vouching.pinOf("dev-b"))

        // If already an active member, cancelPendingInvite must NOT wipe the active group's secret
        c.memberDao.upsert(GroupMemberEntity(groupId, "dev-c", "Cy", "member", 1L, 1L, "op-1", true))
        c.secretStore.put(
            com.transfer.flash.core.messaging.group.StoredGroupSecret(
                groupId = groupId,
                epoch = 1L,
                secret = com.transfer.flash.core.security.group.GroupSecret.fromBytes(ByteArray(32) { 7 }),
                source = com.transfer.flash.core.messaging.group.GroupSecretSource.INVITE,
                receivedAtMs = 1L,
            ),
        )
        assertTrue(c.repo.cancelPendingInvite(groupId) is FlashResult.Success)
        assertNotNull(c.secretStore.current(groupId))

        // Part B: Hub pending join cancellation clears enterpriseTrustStore + observable pendingEnterpriseJoins
        val trustStore = MemoryEnterpriseTrustStore()
        trustStore.setPendingJoin("hub-pending-1", "Ops Team")
        val scope = CoroutineScope(dispatcher + SupervisorJob())
        repoScopes += scope
        val hubRepo = RealFlashChatRepository(
            localDeviceId = "dev-c",
            localDisplayName = "Cy",
            messageDao = InMemoryMessageDao(),
            conversationDao = InMemoryConversationDao(),
            outboxDao = InMemoryOutboxDao(),
            receiptDao = NoopReceiptDao(),
            draftDao = NoopDraftDao(),
            recentSearchDao = NoopRecentSearchDao(),
            reactionDao = NoopReactionDao(),
            groupMemberDao = InMemoryGroupMemberDao(),
            groupInviteDao = InMemoryGroupInviteDao(),
            enterpriseTrustStore = trustStore,
            scope = scope,
            ioDispatcher = dispatcher,
        )

        assertEquals("Ops Team", hubRepo.pendingEnterpriseJoins.value["hub-pending-1"])
        assertTrue(hubRepo.inviteStatusSentence("hub-pending-1")?.contains("Ops Team") == true)
        assertTrue(hubRepo.cancelPendingInvite("hub-pending-1") is FlashResult.Success)
        assertNull(trustStore.pendingJoins.value["hub-pending-1"])
        assertNull(hubRepo.pendingEnterpriseJoins.value["hub-pending-1"])
        assertNull(hubRepo.inviteStatusSentence("hub-pending-1"))
        assertTrue(hubRepo.cancelPendingInvite("unknown-group") is FlashResult.Failure)
    }

    @Test
    fun concurrentAcceptAndNetworkRetryDeduplicateInFlightHintDials() = runBlocking {
        val a = node("dev-a")
        val groupId = (a.repo.createGroupForInvite("Hint Dedup") as FlashResult.Success).value
        val inviteUrl = (a.repo.inviteFor(groupId) as FlashResult.Success).value

        val dialCount = java.util.concurrent.atomic.AtomicInteger(0)
        val scope = CoroutineScope(dispatcher + SupervisorJob())
        repoScopes += scope
        val repo = RealFlashChatRepository(
            localDeviceId = "dev-c",
            localDisplayName = "Cy",
            messageDao = InMemoryMessageDao(),
            conversationDao = InMemoryConversationDao(),
            outboxDao = InMemoryOutboxDao(),
            receiptDao = NoopReceiptDao(),
            draftDao = NoopDraftDao(),
            recentSearchDao = NoopRecentSearchDao(),
            reactionDao = NoopReactionDao(),
            groupMemberDao = InMemoryGroupMemberDao(),
            groupDeliveryDao = InMemoryGroupDeliveryDao(),
            readCursorDao = InMemoryReadCursorDao(),
            groupInviteDao = InMemoryGroupInviteDao(),
            groupJoinRequestDao = InMemoryGroupJoinRequestDao(),
            groupSecretStore = InMemoryGroupSecretStore(),
            groupRotationDao = InMemoryGroupRotationDao(),
            peerFeatures = { setOf("gs1") },
            isTrustedPeer = { false },
            groupTransportSink = GroupTransportSink { _, _ -> false },
            transportSink = MessageTransportSink { _, _ -> true },
            scope = scope,
            ioDispatcher = dispatcher,
            groupCrypto = cryptos.getValue("dev-c"),
            pinnedFingerprint = { null },
            peerGroupProtocol = { GroupPolicy.V2_PROTOCOL },
            peerIdentityKey = { cryptos[it]?.publicKey },
            onConnectPeerHint = { _, _ ->
                dialCount.incrementAndGet()
                Thread.sleep(250L)
                false
            },
        )

        assertTrue(repo.acceptInvite(inviteUrl) is FlashResult.Success)
        delay(40L)
        repo.retryPendingInviteHints()
        repo.onNetworkChanged()
        delay(350L)

        assertEquals("Concurrent accept + retry must dial each hint only once while in flight", 1, dialCount.get())
    }
}
