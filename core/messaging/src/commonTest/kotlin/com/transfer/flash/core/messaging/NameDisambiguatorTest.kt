package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.text.foldForSearch
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.messaging.hub.HubFacade
import com.transfer.flash.core.messaging.hub.HubTabSources
import com.transfer.flash.core.persistence.db.dao.ConversationDao
import com.transfer.flash.core.persistence.db.dao.ConversationPreview
import com.transfer.flash.core.persistence.db.dao.ConversationUnread
import com.transfer.flash.core.persistence.db.dao.DraftDao
import com.transfer.flash.core.persistence.db.dao.GroupMemberDao
import com.transfer.flash.core.persistence.db.dao.MessageDao
import com.transfer.flash.core.persistence.db.dao.OrgDirectoryDao
import com.transfer.flash.core.persistence.db.dao.OrgMemberSummary
import com.transfer.flash.core.persistence.db.dao.OutboxDao
import com.transfer.flash.core.persistence.db.dao.ReactionDao
import com.transfer.flash.core.persistence.db.dao.ReceiptDao
import com.transfer.flash.core.persistence.db.dao.RecentSearchDao
import com.transfer.flash.core.persistence.db.dao.toSummary
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.DraftEntity
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import com.transfer.flash.core.persistence.db.entity.HubGroupRosterEntity
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import com.transfer.flash.core.persistence.db.entity.OrgDepartmentEntity
import com.transfer.flash.core.persistence.db.entity.OrgDirectoryMemberEntity
import com.transfer.flash.core.persistence.db.entity.OrgSyncStateEntity
import com.transfer.flash.core.persistence.db.entity.OutboxEntity
import com.transfer.flash.core.persistence.db.entity.ReactionEntity
import com.transfer.flash.core.persistence.db.entity.ReceiptEntity
import com.transfer.flash.core.persistence.db.entity.RecentSearchEntity
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/**
 * Tests for [PeerNameDisambiguator] and its wiring into [HubFacade] People and
 * [RealFlashChatRepository.groupMembers] (A4.6).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NameDisambiguatorTest {

    private data class Row(val id: String, val name: String, val fp: String? = null)

    @Test
    fun `duplicate names get 4-char fingerprint suffix and unique names do not`() {
        val items = listOf(
            Row("dev-1", "Sam", "00:11:22:33:A1:F3"),
            Row("dev-2", "Sam", "44:55:66:77:B2:E4"),
            Row("dev-3", "Alex", "88:99:AA:BB:C3:D5"),
        )
        val result = PeerNameDisambiguator.disambiguate(
            items = items,
            deviceIdOf = { it.id },
            nameOf = { it.name },
            fingerprintOf = { it.fp },
            applyName = { row, name -> row.copy(name = name) },
        )
        assertEquals(
            listOf("Sam (a1f3)", "Sam (b2e4)", "Alex"),
            result.map { it.name },
        )
    }

    @Test
    fun `missing fingerprint falls back to device id suffix and same deviceId does not collide`() {
        val items = listOf(
            Row("device-0001-a9b8", "Sam", null),
            Row("device-0002-c7d6", "Sam", ""),
        )
        val mapped = PeerNameDisambiguator.disambiguateMap(
            items = items,
            deviceIdOf = { it.id },
            nameOf = { it.name },
            fingerprintOf = { it.fp },
        )
        assertEquals("Sam (a9b8)", mapped["device-0001-a9b8"])
        assertEquals("Sam (c7d6)", mapped["device-0002-c7d6"])

        val repeatedSameId = listOf(
            Row("device-0001-a9b8", "Sam", null),
            Row("device-0001-a9b8", "Sam", null),
        )
        val singleIdMapped = PeerNameDisambiguator.disambiguateMap(
            items = repeatedSameId,
            deviceIdOf = { it.id },
            nameOf = { it.name },
        )
        assertEquals("Sam", singleIdMapped["device-0001-a9b8"])
    }

    @Test
    fun `peer colliding with local user own name in remote list has no suffix`() {
        // Local user's own name is "Sam", while remote Nearby list only has one remote "Sam".
        val remotePeers = listOf(
            Row("remote-1", "Sam", "AA:BB:CC:DD:11:22"),
            Row("remote-2", "Dana", "EE:FF:00:11:33:44"),
        )
        val result = PeerNameDisambiguator.disambiguate(
            items = remotePeers,
            deviceIdOf = { it.id },
            nameOf = { it.name },
            fingerprintOf = { it.fp },
            applyName = { row, name -> row.copy(name = name) },
        )
        assertEquals(listOf("Sam", "Dana"), result.map { it.name })
    }

    @Test
    fun `HubFacade People appends 4-char fingerprint suffix only on visible duplicate names`() = runTest {
        val dao = object : OrgDirectoryDao {
            val rows = listOf(
                member("d1", "Sam", "eng", "AA:BB:CC:DD:A1:F3"),
                member("d2", "Sam", "eng", "AA:BB:CC:DD:B2:E4"),
                member("d3", "Alex", "eng", "AA:BB:CC:DD:C3:D5"),
                member("d4", "Alex", "sec", "AA:BB:CC:DD:D4:C6"), // hidden department
            )
            override suspend fun upsertMembers(members: List<OrgDirectoryMemberEntity>) = Unit
            override suspend fun deleteMembers(deviceIds: List<String>) = Unit
            override suspend fun findMemberByDeviceId(deviceId: String) = rows.firstOrNull { it.deviceId == deviceId }
            override suspend fun findMemberByFingerprint(fingerprint: String) = null
            override suspend fun searchMembers(prefix: String, limit: Int) = emptyList<OrgDirectoryMemberEntity>()
            override suspend fun listMembersByDepartment(departmentId: String) = rows.filter { it.departmentId == departmentId }
            override suspend fun listAllMembers() = rows
            override suspend fun listMemberSummaries(): List<OrgMemberSummary> = rows.map { it.toSummary() }
            override suspend fun upsertDepartments(departments: List<OrgDepartmentEntity>) = Unit
            override suspend fun deleteDepartments(ids: List<String>) = Unit
            override suspend fun listDepartments() = listOf(
                OrgDepartmentEntity("eng", "Eng", 3, "[]", hidden = false),
                OrgDepartmentEntity("sec", "Sec", 1, "[]", hidden = true),
            )
            override suspend fun getSyncState(): OrgSyncStateEntity? = null
            override suspend fun setSyncState(state: OrgSyncStateEntity) = Unit
            override suspend fun clearMembers() = Unit
            override suspend fun clearDepartments() = Unit
            override suspend fun clearSyncState() = Unit
            override suspend fun allGroupRosters() = emptyList<HubGroupRosterEntity>()
            override suspend fun groupRoster(groupId: String) = null
            override suspend fun upsertGroupRosters(rosters: List<HubGroupRosterEntity>) = Unit
            override suspend fun clearGroupRosters() = Unit
        }
        val creds = EnrollmentCredentials(
            hubUrl = "https://hub.example.com",
            rootFingerprint = "ROOT",
            rootPublicKey = "PK",
            deviceCert = DeviceCert(
                deviceId = "dev-self",
                subjectPublicKey = "PKS",
                role = "member",
                department = "eng",
                validFrom = 0L,
                validTo = Long.MAX_VALUE,
                serial = 1L,
                issuerPublicKey = "PK",
                issuerSignature = "sig",
            ),
            hubName = "Acme",
        )
        val facade = HubFacade(
            sources = HubTabSources(directoryDao = dao),
            credentials = MutableStateFlow(creds),
            resolver = null,
            localDeviceId = "dev-self",
            isPaired = { false },
            liveIds = MutableStateFlow(emptySet()),
            reachableIds = MutableStateFlow(emptySet()),
            linkedGroupIds = MutableStateFlow(emptySet()),
            pendingJoins = MutableStateFlow(emptyMap()),
            refreshAnnouncements = { FlashResult.Success(Unit) },
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = 1_000L },
            scope = backgroundScope,
            ioDispatcher = Dispatchers.Unconfined,
        )

        val people = facade.people.first { it.isNotEmpty() }.associateBy { it.deviceId }
        assertEquals("Sam (a1f3)", people.getValue("d1").displayName)
        assertEquals("Sam (b2e4)", people.getValue("d2").displayName)
        // Only one Alex is visible (d4 is in hidden dept "sec"), so no suffix on d3.
        assertEquals("Alex", people.getValue("d3").displayName)
        // Stored row remains un-suffixed.
        assertEquals("Sam", dao.findMemberByDeviceId("d1")?.displayName)
    }

    @Test
    fun `RealFlashChatRepository groupMembers disambiguates duplicate names using pinned fingerprint`() = runTest {
        val convDao = object : ConversationDao {
            private val row = ConversationEntity("g1", "Team", isGroup = true, sortOrder = 1L)
            override suspend fun upsert(conversation: ConversationEntity) = Unit
            override fun observeAll(): Flow<List<ConversationEntity>> = flowOf(listOf(row))
            override suspend fun get(id: String): ConversationEntity? = if (id == "g1") row else null
            override suspend fun getByIds(ids: List<String>) = listOf(row)
            override suspend fun setArchived(id: String, archived: Boolean) = Unit
            override suspend fun setPinned(id: String, pinned: Boolean) = Unit
            override suspend fun setMuted(id: String, muted: Boolean) = Unit
            override suspend fun setRadioPolicy(id: String, radioPolicy: String) = Unit
            override suspend fun updateLastReadCursor(id: String, cursor: String) = Unit
            override suspend fun clearLastReadCursor(id: String) = Unit
            override suspend fun deleteConversations(ids: List<String>) = Unit
            override suspend fun updateDirectTitle(id: String, title: String) = Unit
        }
        val memberRows = listOf(
            GroupMemberEntity("g1", "m1", "Sam", "member", 1L, 1L, "op1", true),
            GroupMemberEntity("g1", "m2", "Sam", "member", 2L, 1L, "op2", true),
            GroupMemberEntity("g1", "m3", "Dana", "owner", 3L, 1L, "op3", true),
        )
        val memberDao = object : GroupMemberDao {
            override suspend fun upsert(member: GroupMemberEntity) = Unit
            override fun observeMembers(groupId: String) = flowOf(memberRows)
            override suspend fun activeMembers(groupId: String) = memberRows
            override suspend fun allActiveMembers() = memberRows
            override suspend fun allMembers(groupId: String) = memberRows
            override suspend fun member(groupId: String, deviceId: String) = memberRows.firstOrNull { it.deviceId == deviceId }
            override suspend fun activeCount(groupId: String) = memberRows.size
            override suspend fun activeGroupIdsFor(deviceId: String) = listOf("g1")
            override suspend fun updateMemberDisplayName(deviceId: String, newName: String) = Unit
        }
        val msgDao = object : MessageDao {
            override suspend fun insert(message: MessageEntity) = 1L
            override fun observeConversation(conversationId: String) = flowOf(emptyList<MessageEntity>())
            override fun observeConversationPaged(conversationId: String, limit: Int) = flowOf(emptyList<MessageEntity>())
            override suspend fun countNewerThan(conversationId: String, targetMessageId: String) = 0
            override suspend fun historyBefore(conversationId: String, cursorSentAt: Long, cursorLocalId: String, limit: Int) = emptyList<MessageEntity>()
            override suspend fun historyAfter(conversationId: String, cursorSentAt: Long, cursorLocalId: String, limit: Int) = emptyList<MessageEntity>()
            override suspend fun getByLocalId(localId: String): MessageEntity? = null
            override suspend fun attachHubFileToBare(localId: String, senderId: String, groupId: String, transferId: String, name: String, mime: String, size: Long) = 0
            override suspend fun attachmentInMutedChat(transferId: String): Boolean = false
            override suspend fun existsAttachment(transferId: String) = false
            override suspend fun updateAttachmentPath(transferId: String, path: String) = 0
            override suspend fun updateGroupContext(transferId: String, groupId: String, messageId: String, senderId: String, senderName: String) = 0
            override suspend fun updateStatus(localId: String, status: String) = Unit
            override suspend fun updateStatusIfUnacknowledged(localId: String, status: String) = Unit
            override suspend fun markReadUpTo(conversationId: String, selfId: String, upToMessageId: String) = Unit
            override suspend fun newestLocalId(conversationId: String): String? = null
            override fun observeUnreadCounts(selfId: String) = flowOf(emptyList<ConversationUnread>())
            override fun observeLatestPreviews() = flowOf(emptyList<ConversationPreview>())
            override suspend fun markEdited(localId: String, editedAt: Long) = Unit
            override suspend fun markDeleted(localId: String, deletedAt: Long) = Unit
            override suspend fun clearReplyPreviews(localId: String) = Unit
            override suspend fun deleteByConversations(ids: List<String>) = Unit
            override suspend fun searchMessages(query: String, limit: Int) = emptyList<MessageEntity>()
            override suspend fun searchConversationMessages(conversationId: String, query: String, limit: Int) = emptyList<MessageEntity>()
        }
        val outboxDao = object : OutboxDao {
            override suspend fun enqueue(item: OutboxEntity) = 1L
            override suspend fun dueForDelivery(now: Long, limit: Int) = emptyList<OutboxEntity>()
            override suspend fun unacknowledgedToPeer(peerId: String, senderId: String) = emptyList<String>()
            override suspend fun makePendingDue(now: Long) = Unit
            override suspend fun makePendingDueForPeer(peerId: String, senderId: String, now: Long) = Unit
            override suspend fun incrementAttempts(localId: String) = Unit
            override suspend fun rescheduleAttempt(localId: String, nextAttemptAt: Long) = Unit
            override suspend fun delete(localId: String) = Unit
            override fun observeCount() = flowOf(0)
        }
        val receiptDao = object : ReceiptDao {
            override suspend fun insert(receipt: ReceiptEntity) = 1L
            override fun observeForMessage(messageId: String) = flowOf(emptyList<ReceiptEntity>())
            override suspend fun countForMessage(messageId: String) = 0
        }
        val draftDao = object : DraftDao {
            override suspend fun upsert(draft: DraftEntity) = Unit
            override fun observePreviews() = kotlinx.coroutines.flow.flowOf(emptyList<DraftEntity>())
            override fun observeDraft(conversationId: String) = flowOf<DraftEntity?>(null)
            override suspend fun clear(conversationId: String) = Unit
        }
        val searchDao = object : RecentSearchDao {
            override suspend fun upsert(search: RecentSearchEntity) = Unit
            override fun observeRecent(limit: Int) = flowOf(emptyList<RecentSearchEntity>())
            override suspend fun remove(query: String) = Unit
            override suspend fun clearAll() = Unit
        }
        val reactionDao = object : ReactionDao {
            override suspend fun upsert(reaction: ReactionEntity) = Unit
            override fun observeForMessage(messageId: String) = flowOf(emptyList<ReactionEntity>())
            override fun observeForConversation(conversationId: String) = flowOf(emptyList<ReactionEntity>())
            override suspend fun get(messageId: String, emoji: String): ReactionEntity? = null
            override suspend fun remove(messageId: String, emoji: String) = Unit
        }

        val repo = RealFlashChatRepository(
            localDeviceId = "m3",
            localDisplayName = "Dana",
            messageDao = msgDao,
            conversationDao = convDao,
            outboxDao = outboxDao,
            receiptDao = receiptDao,
            draftDao = draftDao,
            recentSearchDao = searchDao,
            reactionDao = reactionDao,
            groupMemberDao = memberDao,
            pinnedFingerprint = { id ->
                when (id) {
                    "m1" -> "00:11:22:33:A1:F3"
                    "m2" -> "44:55:66:77:B2:E4"
                    else -> null
                }
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        try {
            val uiMembers = repo.groupMembers("g1").associateBy { it.id }
            assertEquals("Sam (a1f3)", uiMembers.getValue("m1").name)
            assertEquals("SA", uiMembers.getValue("m1").initials)
            assertEquals("Sam (b2e4)", uiMembers.getValue("m2").name)
            assertEquals("Dana", uiMembers.getValue("m3").name)
            assertEquals("Sam", memberRows.first().displayName)
        } finally {
            repo.close()
        }
    }

    private fun member(id: String, name: String, dept: String, fp: String) = OrgDirectoryMemberEntity(
        deviceId = id,
        displayName = name,
        displayNameFolded = foldForSearch(name),
        departmentId = dept,
        role = "member",
        subjectPublicKeyFingerprint = fp,
        statementBytes = ByteArray(0),
        statementSerial = 1L,
        statementIssuedAtMs = 0L,
        statementDelegationSerial = 1L,
        lastSyncedAtMs = 0L,
    )

    // MSG-05 (review 2026-12-17): fingerprints that share their last four hex digits still give two different labels.
    @Test
    fun equalShortSuffixesAreWidened() {
        data class P(val id: String, val name: String, val fp: String)
        val people = listOf(P("device-aaaa1111", "Sam", "0123a1f3"), P("device-bbbb2222", "Sam", "9876a1f3"))
        val names = PeerNameDisambiguator.disambiguateMap(people, { it.id }, { it.name }, { it.fp })
        assertEquals(2, names.values.toSet().size, names.toString())
        assertTrue(names.values.all { it.startsWith("Sam (a1f3") }, names.toString())
    }
}
