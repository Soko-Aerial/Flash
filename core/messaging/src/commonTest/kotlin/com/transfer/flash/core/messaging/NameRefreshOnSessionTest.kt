package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.OrgLease
import com.transfer.flash.core.enterprise.OrgPeer
import com.transfer.flash.core.enterprise.OrgPeerResolver
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.messaging.protocol.GroupWireFrame
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.persistence.db.dao.ConversationDao
import com.transfer.flash.core.persistence.db.dao.ConversationPreview
import com.transfer.flash.core.persistence.db.dao.ConversationUnread
import com.transfer.flash.core.persistence.db.dao.DraftDao
import com.transfer.flash.core.persistence.db.dao.GroupMemberDao
import com.transfer.flash.core.persistence.db.dao.MessageDao
import com.transfer.flash.core.persistence.db.dao.OutboxDao
import com.transfer.flash.core.persistence.db.dao.ReactionDao
import com.transfer.flash.core.persistence.db.dao.ReceiptDao
import com.transfer.flash.core.persistence.db.dao.RecentSearchDao
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.DraftEntity
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import com.transfer.flash.core.persistence.db.entity.OutboxEntity
import com.transfer.flash.core.persistence.db.entity.ReactionEntity
import com.transfer.flash.core.persistence.db.entity.ReceiptEntity
import com.transfer.flash.core.persistence.db.entity.RecentSearchEntity
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.core.security.trust.VouchVerdict
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/**
 * Tests for [refreshPeerNameIfChanged], [reconcilePeerNameFromDirectory], and inbound name
 * cleaning in [RealFlashChatRepository] (Phase 4 A4.3–A4.5 & edge cases).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NameRefreshOnSessionTest {

    private val reposToClose = mutableListOf<RealFlashChatRepository>()

    @AfterTest
    fun tearDown() {
        reposToClose.forEach { runCatching { it.close() } }
        reposToClose.clear()
    }

    private class FakeTrustStore : FlashTrustStore {
        val trusted = linkedMapOf<FlashDeviceId, String>()
        val revoked = mutableSetOf<FlashDeviceId>()
        var trustPeerCalls = 0

        override fun isTrusted(deviceId: FlashDeviceId): Boolean = deviceId in trusted && deviceId !in revoked

        override fun trustPeer(deviceId: FlashDeviceId, friendlyName: String): FlashResult<Unit> {
            trustPeerCalls++
            revoked -= deviceId
            trusted[deviceId] = friendlyName
            return FlashResult.Success(Unit)
        }

        override fun revokeTrust(deviceId: FlashDeviceId): FlashResult<Unit> {
            trusted -= deviceId
            revoked += deviceId
            return FlashResult.Success(Unit)
        }

        override fun isRevoked(deviceId: FlashDeviceId): Boolean = deviceId in revoked
        override fun getTrustedPeers(): Map<FlashDeviceId, String> = trusted.toMap()
        override fun vouchingGroups(deviceId: FlashDeviceId): Set<String> = emptySet()
        override fun applyVouch(deviceId: FlashDeviceId, fingerprintHex: String, groupId: String): VouchVerdict =
            VouchVerdict.CONFLICT_PAIRED
        override fun revokeVouch(deviceId: FlashDeviceId, groupId: String) = Unit
    }

    private class FakeOrgPeerResolver(
        initialLease: OrgLease = OrgLease.Valid(Long.MAX_VALUE),
    ) : OrgPeerResolver {
        private val _lease = MutableStateFlow(initialLease)
        override val lease: StateFlow<OrgLease> = _lease.asStateFlow()
        val members = linkedMapOf<String, String>()
        val revokedIds = mutableSetOf<String>()

        override fun resolve(deviceId: String): OrgPeer? {
            if (_lease.value !is OrgLease.Valid || deviceId in revokedIds) return null
            val name = members[deviceId] ?: return null
            return OrgPeer(deviceId, name, "eng", "member", "FP-$deviceId", bindingOk = true)
        }

        override fun isKnownColleague(deviceId: String): Boolean =
            _lease.value is OrgLease.Valid && deviceId !in revokedIds && deviceId in members

        override fun displayName(deviceId: String): String? =
            if (deviceId in revokedIds) null else members[deviceId]

        override fun isRevokedColleague(deviceId: String): Boolean = deviceId in revokedIds
        override suspend fun refreshFromSnapshot() = Unit
        override suspend fun clear() {
            _lease.value = OrgLease.None
        }
    }

    private class FakeConversationDao : ConversationDao {
        val rows = linkedMapOf<String, ConversationEntity>()
        var updateDirectTitleCalls = 0

        override suspend fun upsert(conversation: ConversationEntity) {
            rows[conversation.id] = conversation
        }

        override fun observeAll(): Flow<List<ConversationEntity>> = flowOf(rows.values.toList())
        override suspend fun get(id: String): ConversationEntity? = rows[id]
        override suspend fun getByIds(ids: List<String>): List<ConversationEntity> = ids.mapNotNull { rows[it] }
        override suspend fun setArchived(id: String, archived: Boolean) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setMuted(id: String, muted: Boolean) = Unit
        override suspend fun setRadioPolicy(id: String, radioPolicy: String) = Unit
        override suspend fun updateLastReadCursor(id: String, cursor: String) = Unit
        override suspend fun clearLastReadCursor(id: String) = Unit
        override suspend fun deleteConversations(ids: List<String>) {
            ids.forEach { rows.remove(it) }
        }

        override suspend fun updateDirectTitle(id: String, title: String) {
            updateDirectTitleCalls++
            rows[id]?.takeIf { !it.isGroup }?.let { rows[id] = it.copy(title = title) }
        }
    }

    private class FakeGroupMemberDao : GroupMemberDao {
        val rows = linkedMapOf<Pair<String, String>, GroupMemberEntity>()
        var updateMemberDisplayNameCalls = 0

        override suspend fun upsert(member: GroupMemberEntity) {
            rows[member.groupId to member.deviceId] = member
        }

        override fun observeMembers(groupId: String): Flow<List<GroupMemberEntity>> =
            flowOf(rows.values.filter { it.groupId == groupId })

        override suspend fun activeMembers(groupId: String): List<GroupMemberEntity> =
            rows.values.filter { it.groupId == groupId && it.isActive }

        override suspend fun allActiveMembers(): List<GroupMemberEntity> =
            rows.values.filter { it.isActive }

        override suspend fun allMembers(groupId: String): List<GroupMemberEntity> =
            rows.values.filter { it.groupId == groupId }

        override suspend fun member(groupId: String, deviceId: String): GroupMemberEntity? =
            rows[groupId to deviceId]

        override suspend fun activeCount(groupId: String): Int =
            rows.values.count { it.groupId == groupId && it.isActive }

        override suspend fun activeGroupIdsFor(deviceId: String): List<String> =
            rows.values.filter { it.deviceId == deviceId && it.isActive }.map { it.groupId }.distinct()

        override suspend fun updateMemberDisplayName(deviceId: String, newName: String) {
            updateMemberDisplayNameCalls++
            for ((key, row) in rows.entries.toList()) {
                if (key.second == deviceId && row.certSig == null) {
                    rows[key] = row.copy(displayName = newName)
                }
            }
        }
    }

    private class FakeMessageDao : MessageDao {
        val messages = linkedMapOf<String, MessageEntity>()
        private val flow = MutableStateFlow<List<MessageEntity>>(emptyList())

        override suspend fun insert(message: MessageEntity): Long {
            if (message.localId in messages) return -1L
            messages[message.localId] = message
            flow.value = messages.values.toList()
            return 1L
        }

        override fun observeConversation(conversationId: String): Flow<List<MessageEntity>> = flow
        override fun observeConversationPaged(conversationId: String, limit: Int): Flow<List<MessageEntity>> = flow
        override suspend fun countNewerThan(conversationId: String, targetMessageId: String): Int = 0
        override suspend fun historyBefore(conversationId: String, cursorSentAt: Long, cursorLocalId: String, limit: Int): List<MessageEntity> = emptyList()
        override suspend fun historyAfter(conversationId: String, cursorSentAt: Long, cursorLocalId: String, limit: Int): List<MessageEntity> = emptyList()
        override suspend fun getByLocalId(localId: String): MessageEntity? = messages[localId]
        override suspend fun attachHubFileToBare(localId: String, senderId: String, groupId: String, transferId: String, name: String, mime: String, size: Long): Int = 0
        override suspend fun attachmentInMutedChat(transferId: String): Boolean = false
        override suspend fun existsAttachment(transferId: String): Boolean = false
        override suspend fun updateAttachmentPath(transferId: String, path: String): Int = 0
        override suspend fun updateGroupContext(transferId: String, groupId: String, messageId: String, senderId: String, senderName: String): Int = 0
        override suspend fun updateStatus(localId: String, status: String) = Unit
        override suspend fun updateStatusIfUnacknowledged(localId: String, status: String) = Unit
        override suspend fun markReadUpTo(conversationId: String, selfId: String, upToMessageId: String) = Unit
        override suspend fun newestLocalId(conversationId: String): String? = null
        override fun observeUnreadCounts(selfId: String): Flow<List<ConversationUnread>> = flowOf(emptyList())
        override fun observeLatestPreviews(): Flow<List<ConversationPreview>> = flowOf(emptyList())
        override suspend fun markEdited(localId: String, editedAt: Long) = Unit
        override suspend fun markDeleted(localId: String, deletedAt: Long) = Unit
        override suspend fun clearReplyPreviews(localId: String) = Unit
        override suspend fun deleteByConversations(ids: List<String>) = Unit
        override suspend fun searchMessages(query: String, limit: Int): List<MessageEntity> = emptyList()
        override suspend fun searchConversationMessages(conversationId: String, query: String, limit: Int): List<MessageEntity> = emptyList()
    }

    private class FakeOutboxDao : OutboxDao {
        override suspend fun enqueue(item: OutboxEntity): Long = 1L
        override suspend fun dueForDelivery(now: Long, limit: Int): List<OutboxEntity> = emptyList()
        override suspend fun unacknowledgedToPeer(peerId: String, senderId: String): List<String> = emptyList()
        override suspend fun makePendingDue(now: Long) = Unit
        override suspend fun makePendingDueForPeer(peerId: String, senderId: String, now: Long) = Unit
        override suspend fun incrementAttempts(localId: String) = Unit
        override suspend fun rescheduleAttempt(localId: String, nextAttemptAt: Long) = Unit
        override suspend fun delete(localId: String) = Unit
        override fun observeCount(): Flow<Int> = flowOf(0)
    }

    private class FakeReceiptDao : ReceiptDao {
        override suspend fun insert(receipt: ReceiptEntity): Long = 1L
        override fun observeForMessage(messageId: String): Flow<List<ReceiptEntity>> = flowOf(emptyList())
        override suspend fun countForMessage(messageId: String): Int = 0
    }

    private class FakeDraftDao : DraftDao {
        override suspend fun upsert(draft: DraftEntity) = Unit
        override fun observePreviews() = kotlinx.coroutines.flow.flowOf(emptyList<DraftEntity>())
        override fun observeDraft(conversationId: String): Flow<DraftEntity?> = flowOf(null)
        override suspend fun clear(conversationId: String) = Unit
    }

    private class FakeRecentSearchDao : RecentSearchDao {
        override suspend fun upsert(search: RecentSearchEntity) = Unit
        override fun observeRecent(limit: Int): Flow<List<RecentSearchEntity>> = flowOf(emptyList())
        override suspend fun remove(query: String) = Unit
        override suspend fun clearAll() = Unit
    }

    private class FakeReactionDao : ReactionDao {
        override suspend fun upsert(reaction: ReactionEntity) = Unit
        override fun observeForMessage(messageId: String): Flow<List<ReactionEntity>> = flowOf(emptyList())
        override fun observeForConversation(conversationId: String): Flow<List<ReactionEntity>> = flowOf(emptyList())
        override suspend fun get(messageId: String, emoji: String): ReactionEntity? = null
        override suspend fun remove(messageId: String, emoji: String) = Unit
    }

    @Test
    fun `session with new name updates trust direct title and legacy group rows once, same name triggers zero writes`() = runTest {
        val peerId = "peer-1"
        val trust = FakeTrustStore().apply { trusted[FlashDeviceId(peerId)] = "Old Name" }
        val convDao = FakeConversationDao().apply {
            rows[peerId] = ConversationEntity(peerId, "Old Name", isGroup = false, sortOrder = 10L)
        }
        val memberDao = FakeGroupMemberDao().apply {
            rows["g1" to peerId] = GroupMemberEntity("g1", peerId, "Old Name", "member", 1L, 1L, "op1", true, certSig = null)
            rows["g2" to peerId] = GroupMemberEntity("g2", peerId, "Old Name", "member", 1L, 1L, "op2", true, certSig = null)
            rows["g3" to peerId] = GroupMemberEntity("g3", peerId, "Old Name", "member", 1L, 1L, "op3", true, certSig = null)
            // v2 signed row must keep its signed label
            rows["g4-v2" to peerId] = GroupMemberEntity("g4-v2", peerId, "Signed Old", "member", 1L, 1L, "op4", true, certSig = "sig")
        }
        val callbacks = mutableListOf<Pair<String, String>>()

        val changed = refreshPeerNameIfChanged(
            peerId = peerId,
            rawNewName = "  New\u200B Name  ",
            trustStore = trust,
            conversationDao = convDao,
            groupMemberDao = memberDao,
            onTitleChanged = { id, name -> callbacks += id to name },
        )

        assertTrue(changed)
        assertEquals("New Name", trust.getTrustedPeers()[FlashDeviceId(peerId)])
        assertEquals("New Name", convDao.get(peerId)?.title)
        assertEquals("New Name", memberDao.member("g1", peerId)?.displayName)
        assertEquals("New Name", memberDao.member("g2", peerId)?.displayName)
        assertEquals("New Name", memberDao.member("g3", peerId)?.displayName)
        assertEquals("Signed Old", memberDao.member("g4-v2", peerId)?.displayName)
        assertEquals(listOf(peerId to "New Name"), callbacks)
        assertEquals(1, trust.trustPeerCalls)
        assertEquals(1, convDao.updateDirectTitleCalls)
        assertEquals(1, memberDao.updateMemberDisplayNameCalls)

        // Repeated emission with the same cleaned name (including extra whitespace/zero-width) writes nothing.
        val second = refreshPeerNameIfChanged(
            peerId = peerId,
            rawNewName = "\u202ENew   Name\u200B",
            trustStore = trust,
            conversationDao = convDao,
            groupMemberDao = memberDao,
            onTitleChanged = { id, name -> callbacks += id to name },
        )

        assertFalse(second)
        assertEquals(1, trust.trustPeerCalls)
        assertEquals(1, convDao.updateDirectTitleCalls)
        assertEquals(1, memberDao.updateMemberDisplayNameCalls)
        assertEquals(1, callbacks.size)
    }

    @Test
    fun `10KB RTL and zero-width garbage is ignored with zero writes, and overlong names cap to 128 code points`() = runTest {
        val peerId = "peer-1"
        val trust = FakeTrustStore().apply { trusted[FlashDeviceId(peerId)] = "Alice" }
        val convDao = FakeConversationDao().apply {
            rows[peerId] = ConversationEntity(peerId, "Alice", isGroup = false, sortOrder = 10L)
        }
        val memberDao = FakeGroupMemberDao().apply {
            rows["g1" to peerId] = GroupMemberEntity("g1", peerId, "Alice", "member", 1L, 1L, "op1", true)
        }
        val callbacks = mutableListOf<Pair<String, String>>()

        val garbage10Kb = "\u202E\u200B\u2066\uFEFF".repeat(2_500)
        assertFalse(
            refreshPeerNameIfChanged(
                peerId = peerId,
                rawNewName = garbage10Kb,
                trustStore = trust,
                conversationDao = convDao,
                groupMemberDao = memberDao,
                onTitleChanged = { id, name -> callbacks += id to name },
            ),
        )
        assertEquals("Alice", trust.getTrustedPeers()[FlashDeviceId(peerId)])
        assertEquals(0, trust.trustPeerCalls)
        assertEquals(0, convDao.updateDirectTitleCalls)
        assertEquals(0, memberDao.updateMemberDisplayNameCalls)
        assertTrue(callbacks.isEmpty())

        val overlong = "X".repeat(250)
        assertTrue(
            refreshPeerNameIfChanged(
                peerId = peerId,
                rawNewName = overlong,
                trustStore = trust,
                conversationDao = convDao,
                groupMemberDao = memberDao,
                onTitleChanged = { id, name -> callbacks += id to name },
            ),
        )
        assertEquals("X".repeat(HubContract.MAX_NAME_LENGTH), trust.getTrustedPeers()[FlashDeviceId(peerId)])
        assertEquals(1, callbacks.size)
    }

    @Test
    fun `revoked and untrusted non-org devices are never renamed`() = runTest {
        val revokedId = "revoked-peer"
        val untrustedId = "stranger-peer"
        val trust = FakeTrustStore().apply {
            revoked += FlashDeviceId(revokedId)
        }
        val convDao = FakeConversationDao().apply {
            rows[revokedId] = ConversationEntity(revokedId, "Last Known", isGroup = false, sortOrder = 10L)
            rows[untrustedId] = ConversationEntity(untrustedId, "Stranger", isGroup = false, sortOrder = 10L)
        }
        val memberDao = FakeGroupMemberDao().apply {
            rows["g1" to revokedId] = GroupMemberEntity("g1", revokedId, "Last Known", "member", 1L, 1L, "op1", true)
        }
        val callbacks = mutableListOf<Pair<String, String>>()

        assertFalse(
            refreshPeerNameIfChanged(
                peerId = revokedId,
                rawNewName = "Attacker",
                trustStore = trust,
                conversationDao = convDao,
                groupMemberDao = memberDao,
                onTitleChanged = { id, name -> callbacks += id to name },
            ),
        )
        assertFalse(
            refreshPeerNameIfChanged(
                peerId = untrustedId,
                rawNewName = "Spoof",
                trustStore = trust,
                conversationDao = convDao,
                groupMemberDao = memberDao,
                onTitleChanged = { id, name -> callbacks += id to name },
            ),
        )
        assertEquals("Last Known", convDao.get(revokedId)?.title)
        assertEquals("Last Known", memberDao.member("g1", revokedId)?.displayName)
        assertEquals("Stranger", convDao.get(untrustedId)?.title)
        assertEquals(0, trust.trustPeerCalls)
        assertEquals(0, convDao.updateDirectTitleCalls)
        assertEquals(0, memberDao.updateMemberDisplayNameCalls)
        assertTrue(callbacks.isEmpty())
    }

    @Test
    fun `paired and ORG peer converges to Hub directory name and unpaired ORG colleague updates chat rows without pairing`() = runTest {
        val pairedOrgId = "paired-org"
        val unpairedOrgId = "unpaired-org"
        val trust = FakeTrustStore().apply {
            trusted[FlashDeviceId(pairedOrgId)] = "Old Paired"
        }
        val resolver = FakeOrgPeerResolver(OrgLease.Valid(Long.MAX_VALUE)).apply {
            members[pairedOrgId] = "Hub Authoritative"
            members[unpairedOrgId] = "Colleague New"
        }
        val convDao = FakeConversationDao().apply {
            rows[pairedOrgId] = ConversationEntity(pairedOrgId, "Old Paired", isGroup = false, sortOrder = 10L)
            rows[unpairedOrgId] = ConversationEntity(unpairedOrgId, "Colleague Old", isGroup = false, sortOrder = 10L)
        }
        val memberDao = FakeGroupMemberDao().apply {
            rows["g1" to pairedOrgId] = GroupMemberEntity("g1", pairedOrgId, "Old Paired", "member", 1L, 1L, "op1", true)
            rows["g1" to unpairedOrgId] = GroupMemberEntity("g1", unpairedOrgId, "Colleague Old", "member", 1L, 1L, "op2", true)
        }

        // Session hello tries to announce "LAN Self-Reported", but Hub directory says "Hub Authoritative".
        assertTrue(
            refreshPeerNameIfChanged(
                peerId = pairedOrgId,
                rawNewName = "LAN Self-Reported",
                trustStore = trust,
                conversationDao = convDao,
                groupMemberDao = memberDao,
                orgPeerResolver = resolver,
            ),
        )
        assertEquals("Hub Authoritative", trust.getTrustedPeers()[FlashDeviceId(pairedOrgId)])
        assertEquals("Hub Authoritative", convDao.get(pairedOrgId)?.title)
        assertEquals("Hub Authoritative", memberDao.member("g1", pairedOrgId)?.displayName)

        // Unpaired ORG colleague directory sync update updates chat title & group rows without trusting in trustStore.
        val callbacks = mutableListOf<Pair<String, String>>()
        assertTrue(
            refreshPeerNameIfChanged(
                peerId = unpairedOrgId,
                rawNewName = "Colleague New",
                trustStore = trust,
                conversationDao = convDao,
                groupMemberDao = memberDao,
                orgPeerResolver = resolver,
                fromHubDirectory = true,
                onTitleChanged = { id, name -> callbacks += id to name },
            ),
        )
        assertFalse(trust.isTrusted(FlashDeviceId(unpairedOrgId)))
        assertEquals("Colleague New", convDao.get(unpairedOrgId)?.title)
        assertEquals("Colleague New", memberDao.member("g1", unpairedOrgId)?.displayName)
        assertEquals(listOf(unpairedOrgId to "Colleague New"), callbacks)
    }

    @Test
    fun `RealFlashChatRepository cleans inbound TextMessage and GroupWireFrame names`() = runTest {
        val messageDao = FakeMessageDao()
        val convDao = FakeConversationDao()
        val memberDao = FakeGroupMemberDao()
        val notifications = mutableListOf<Triple<String, String?, String>>()
        val repo = RealFlashChatRepository(
            localDeviceId = "self",
            localDisplayName = "Me",
            messageDao = messageDao,
            conversationDao = convDao,
            outboxDao = FakeOutboxDao(),
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            groupMemberDao = memberDao,
            isTrustedPeer = { true },
            peerNameResolver = { id -> if (id == "peer-a") "Resolved Peer A" else null },
            ioDispatcher = Dispatchers.Unconfined,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = 10_000L },
            onInboundTextMessageWithGroupTitle = { cid, sender, text, _ ->
                notifications += Triple(cid, sender, text)
            },
        ).also { reposToClose += it }

        // Dirty inbound TextMessage is cleaned before persisting and notifying.
        repo.onInboundWireFrame(
            MessageWireFrame.TextMessage(
                localId = "m1",
                conversationId = "self",
                senderId = "peer-a",
                senderName = "  Al\u200Bice\u202E  ",
                text = "hello",
                sentAt = 9_000L,
            ),
            transportPeerId = "peer-a",
        )
        assertEquals("Alice", messageDao.getByLocalId("m1")?.senderName)
        assertEquals("Alice", notifications.first().second)

        // 10KB hostile garbage falls back to peerNameResolver for known peer, or null for unknown peer.
        val garbage = "\u202E\u200B".repeat(2_500)
        repo.onInboundWireFrame(
            MessageWireFrame.TextMessage(
                localId = "m2",
                conversationId = "self",
                senderId = "peer-a",
                senderName = garbage,
                text = "fallback",
                sentAt = 9_500L,
            ),
            transportPeerId = "peer-a",
        )
        assertEquals("Resolved Peer A", messageDao.getByLocalId("m2")?.senderName)

        repo.onInboundWireFrame(
            MessageWireFrame.TextMessage(
                localId = "m3",
                conversationId = "self",
                senderId = "peer-unknown",
                senderName = garbage,
                text = "unknown",
                sentAt = 9_600L,
            ),
            transportPeerId = "peer-unknown",
        )
        assertNull(messageDao.getByLocalId("m3")?.senderName)

        // GroupWireFrame.State + GroupWireFrame.Message clean roster and sender names.
        repo.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.State(
                groupId = "g1",
                from = "peer-a",
                operationId = "op-1",
                membershipVersion = 1L,
                name = "Team",
                creatorId = "peer-a",
                members = listOf(
                    GroupWireFrame.RosterEntry("self", "Me", "member", 1L, 1L, "op-1", true),
                    GroupWireFrame.RosterEntry("peer-a", "  Bo\u200Bb\u202E  ", "owner", 1L, 1L, "op-1", true),
                ),
            ),
        )
        assertEquals("Bob", memberDao.member("g1", "peer-a")?.displayName)

        repo.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.Message(
                groupId = "g1",
                messageId = "gm-1",
                from = "peer-a",
                senderName = garbage,
                sentAt = 9_700L,
                text = "hi group",
            ),
        )
        assertEquals("Bob", messageDao.getByLocalId("gm-1")?.senderName)
    }
}
