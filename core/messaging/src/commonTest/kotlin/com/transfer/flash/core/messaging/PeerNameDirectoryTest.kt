package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.enterprise.ExpiredReason
import com.transfer.flash.core.enterprise.OrgLease
import com.transfer.flash.core.enterprise.OrgPeer
import com.transfer.flash.core.enterprise.OrgPeerResolver
import com.transfer.flash.core.persistence.db.dao.ConversationDao
import com.transfer.flash.core.persistence.db.dao.GroupMemberDao
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.core.security.trust.VouchVerdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/**
 * Tests for [PeerNameDirectory] / [DefaultPeerNameDirectory] (D8 6-level precedence and
 * Hub-vs-trust conflict reconciliation, A4.2).
 */
class PeerNameDirectoryTest {

    private class FakeTrustStore : FlashTrustStore {
        val trusted = linkedMapOf<FlashDeviceId, String>()
        val revoked = mutableSetOf<FlashDeviceId>()
        var trustWrites = 0

        override fun isTrusted(deviceId: FlashDeviceId): Boolean = deviceId in trusted && deviceId !in revoked

        override fun trustPeer(deviceId: FlashDeviceId, friendlyName: String): FlashResult<Unit> {
            trustWrites++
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

        fun setLease(lease: OrgLease) {
            _lease.value = lease
        }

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
        var directTitleUpdates = 0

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
            directTitleUpdates++
            rows[id]?.takeIf { !it.isGroup }?.let { rows[id] = it.copy(title = title) }
        }
    }

    private class FakeGroupMemberDao : GroupMemberDao {
        val rows = linkedMapOf<Pair<String, String>, GroupMemberEntity>()
        var renameCalls = 0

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
            renameCalls++
            for ((key, row) in rows.entries.toList()) {
                if (key.second == deviceId && row.certSig == null) {
                    rows[key] = row.copy(displayName = newName)
                }
            }
        }
    }

    private data class PrecedenceCase(
        val label: String,
        val alias: String? = null,
        val orgName: String? = null,
        val lease: OrgLease = OrgLease.Valid(Long.MAX_VALUE),
        val trustName: String? = null,
        val revokedInTrust: Boolean = false,
        val session: String? = null,
        val discovered: String? = null,
        val expectedName: String?,
        val expectedNameOrId: String = expectedName ?: PEER_ID,
    )

    @Test
    fun verifiedNamesLeaveOutWhatThePeerSaidAboutItself() { // SCH-11 (review 2026-12-17)
        val trust = FakeTrustStore().apply { trusted[FlashDeviceId("paired")] = "Stored Name" }
        val org = FakeOrgPeerResolver().apply { members["colleague"] = "Hub Name" }
        val names = DefaultPeerNameDirectory(trust, org, sessionName = { "Live Name" }, discoveredName = { "Advert Name" })
        assertEquals("Hub Name", names.verifiedNameOf("colleague"))
        assertEquals("Stored Name", names.verifiedNameOf("paired"))
        assertEquals(null, names.verifiedNameOf("stranger"))
        assertEquals("Live Name", names.nameOf("stranger"))
    }

    @Test
    fun `D8 six-level precedence table across isolated and combined sources`() {
        val cases = listOf(
            PrecedenceCase(
                label = "all six levels present -> level 1 alias wins",
                alias = "Alias One",
                orgName = "Hub Two",
                trustName = "Trust Three",
                session = "Session Four",
                discovered = "Nsd Five",
                expectedName = "Alias One",
            ),
            PrecedenceCase(
                label = "levels 2..5 present -> level 2 Hub directory wins",
                orgName = "Hub Two",
                trustName = "Trust Three",
                session = "Session Four",
                discovered = "Nsd Five",
                expectedName = "Hub Two",
            ),
            PrecedenceCase(
                label = "expired org lease skips level 2 -> level 3 trust wins",
                orgName = "Hub Two",
                lease = OrgLease.Expired(100L, ExpiredReason.TIME),
                trustName = "Trust Three",
                session = "Session Four",
                discovered = "Nsd Five",
                expectedName = "Trust Three",
            ),
            PrecedenceCase(
                label = "OrgLease.None skips level 2 -> level 3 trust wins",
                orgName = "Hub Two",
                lease = OrgLease.None,
                trustName = "Trust Three",
                session = "Session Four",
                discovered = "Nsd Five",
                expectedName = "Trust Three",
            ),
            PrecedenceCase(
                label = "levels 3..5 present -> level 3 trust wins",
                trustName = "Trust Three",
                session = "Session Four",
                discovered = "Nsd Five",
                expectedName = "Trust Three",
            ),
            PrecedenceCase(
                label = "revoked trust skips level 3 -> level 4 session wins",
                trustName = "Trust Three",
                revokedInTrust = true,
                session = "Session Four",
                discovered = "Nsd Five",
                expectedName = "Session Four",
            ),
            PrecedenceCase(
                label = "levels 4..5 present -> level 4 session wins",
                session = "Session Four",
                discovered = "Nsd Five",
                expectedName = "Session Four",
            ),
            PrecedenceCase(
                label = "only level 5 discovered present -> discovered wins",
                discovered = "Nsd Five",
                expectedName = "Nsd Five",
            ),
            PrecedenceCase(
                label = "nothing known -> nameOf null and nameOrId falls back to id",
                expectedName = null,
                expectedNameOrId = PEER_ID,
            ),
            PrecedenceCase(
                label = "hostile garbage at higher levels falls through to clean lower level",
                alias = "\u202E\u200B\u0000",
                orgName = "   ",
                trustName = "  Clean\u200B Trust  ",
                session = "Session Four",
                expectedName = "Clean Trust",
            ),
        )

        for (tc in cases) {
            val trust = FakeTrustStore()
            if (tc.trustName != null) {
                trust.trusted[FlashDeviceId(PEER_ID)] = tc.trustName
            }
            if (tc.revokedInTrust) {
                trust.revoked += FlashDeviceId(PEER_ID)
            }
            val resolver = FakeOrgPeerResolver(tc.lease)
            if (tc.orgName != null) {
                resolver.members[PEER_ID] = tc.orgName
            }
            val directory = DefaultPeerNameDirectory(
                trustStore = trust,
                orgPeerResolver = resolver,
                localAlias = { id -> if (id == PEER_ID) tc.alias else null },
                sessionName = { id -> if (id == PEER_ID) tc.session else null },
                discoveredName = { id -> if (id == PEER_ID) tc.discovered else null },
            )
            assertEquals(tc.expectedName, directory.nameOf(PEER_ID), tc.label)
            assertEquals(tc.expectedNameOrId, directory.nameOrId(PEER_ID), "${tc.label} (nameOrId)")
        }
    }

    @Test
    fun `blank id returns null from nameOf`() {
        val directory = DefaultPeerNameDirectory(
            localAlias = { "Should Not Match" },
        )
        assertNull(directory.nameOf(""))
        assertNull(directory.nameOf("   "))
    }

    @Test
    fun `Hub-vs-trust conflict returns Hub name and reconciliation updates trust and chat rows once`() = runTest {
        val trust = FakeTrustStore().apply {
            trusted[FlashDeviceId(PEER_ID)] = "Alice Old"
        }
        val resolver = FakeOrgPeerResolver(OrgLease.Valid(Long.MAX_VALUE)).apply {
            members[PEER_ID] = "Alice\u200B Corp  "
        }
        val conversationDao = FakeConversationDao().apply {
            rows[PEER_ID] = ConversationEntity(id = PEER_ID, title = "Alice Old", isGroup = false, sortOrder = 10L)
        }
        val groupMemberDao = FakeGroupMemberDao().apply {
            rows["g1" to PEER_ID] = GroupMemberEntity("g1", PEER_ID, "Alice Old", "member", 1L, 1L, "op1", true)
        }

        val directory = DefaultPeerNameDirectory(
            trustStore = trust,
            orgPeerResolver = resolver,
            sessionName = { "Alice LAN" },
        )

        // D8: Hub directory name wins immediately and conflict is reported.
        assertEquals("Alice Corp", directory.nameOf(PEER_ID))
        assertEquals("Alice Corp", directory.conflictingDirectoryName(PEER_ID))

        val titleNotifications = mutableListOf<Pair<String, String>>()
        val updated = reconcilePeerNameFromDirectory(
            peerId = PEER_ID,
            trustStore = trust,
            conversationDao = conversationDao,
            groupMemberDao = groupMemberDao,
            orgPeerResolver = resolver,
            onTitleChanged = { id, name -> titleNotifications += id to name },
        )

        assertEquals(true, updated)
        assertEquals("Alice Corp", trust.getTrustedPeers()[FlashDeviceId(PEER_ID)])
        assertEquals("Alice Corp", conversationDao.get(PEER_ID)?.title)
        assertEquals("Alice Corp", groupMemberDao.member("g1", PEER_ID)?.displayName)
        assertEquals(listOf(PEER_ID to "Alice Corp"), titleNotifications)
        assertNull(directory.conflictingDirectoryName(PEER_ID))

        // Second reconciliation with no change triggers zero writes.
        val trustWritesBefore = trust.trustWrites
        val titleUpdatesBefore = conversationDao.directTitleUpdates
        val groupRenamesBefore = groupMemberDao.renameCalls

        val secondUpdated = reconcilePeerNameFromDirectory(
            peerId = PEER_ID,
            trustStore = trust,
            conversationDao = conversationDao,
            groupMemberDao = groupMemberDao,
            orgPeerResolver = resolver,
            onTitleChanged = { id, name -> titleNotifications += id to name },
        )

        assertEquals(false, secondUpdated)
        assertEquals(trustWritesBefore, trust.trustWrites)
        assertEquals(titleUpdatesBefore, conversationDao.directTitleUpdates)
        assertEquals(groupRenamesBefore, groupMemberDao.renameCalls)
        assertEquals(1, titleNotifications.size)
    }

    private companion object {
        const val PEER_ID: String = "peer-1234-abcd"
    }
}
