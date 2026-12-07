@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.hubprotocol.certs.HubRoles
import com.transfer.flash.core.hubprotocol.certs.OrgMemberStatement
import com.transfer.flash.core.hubprotocol.rest.DirectoryMemberSyncDto
import com.transfer.flash.core.hubprotocol.rest.DirectorySyncDto
import com.transfer.flash.core.persistence.db.dao.OrgDirectoryDao
import com.transfer.flash.core.persistence.db.dao.OrgMemberSummary
import com.transfer.flash.core.persistence.db.dao.toSummary
import com.transfer.flash.core.persistence.db.entity.HubGroupRosterEntity
import com.transfer.flash.core.persistence.db.entity.OrgDepartmentEntity
import com.transfer.flash.core.persistence.db.entity.OrgDirectoryMemberEntity
import com.transfer.flash.core.persistence.db.entity.OrgSyncStateEntity
import com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Phase 3/4 tests for [OrgDirectorySync] display-name cleaning (`HubNames.clean`), preserving old names on
 * control-only/blank inbound names, and firing `onDisplayNameChanged` / `onMemberChanged` only on real changes.
 */
class OrgDirectorySyncNameChangeTest {

    private class TestOrgDirectoryDao : OrgDirectoryDao {
        val members = LinkedHashMap<String, OrgDirectoryMemberEntity>()
        val departments = LinkedHashMap<String, OrgDepartmentEntity>()
        val rosters = LinkedHashMap<String, HubGroupRosterEntity>()
        var syncState: OrgSyncStateEntity? = null

        override suspend fun upsertMembers(members: List<OrgDirectoryMemberEntity>) {
            members.forEach { this.members[it.deviceId] = it }
        }

        override suspend fun deleteMembers(deviceIds: List<String>) {
            deviceIds.forEach { members.remove(it) }
        }

        override suspend fun findMemberByDeviceId(deviceId: String): OrgDirectoryMemberEntity? = members[deviceId]
        override suspend fun findMemberByFingerprint(fingerprint: String): OrgDirectoryMemberEntity? =
            members.values.firstOrNull { it.subjectPublicKeyFingerprint == fingerprint }

        override suspend fun searchMembers(prefix: String, limit: Int): List<OrgDirectoryMemberEntity> =
            members.values.filter { it.displayNameFolded.startsWith(prefix) }.take(limit)

        override suspend fun listMembersByDepartment(departmentId: String): List<OrgDirectoryMemberEntity> =
            members.values.filter { it.departmentId == departmentId }

        override suspend fun listAllMembers(): List<OrgDirectoryMemberEntity> = members.values.toList()
        override suspend fun listMemberSummaries(): List<OrgMemberSummary> = members.values.map { it.toSummary() }
        override suspend fun upsertDepartments(departments: List<OrgDepartmentEntity>) {
            departments.forEach { this.departments[it.id] = it }
        }

        override suspend fun deleteDepartments(ids: List<String>) {
            ids.forEach { departments.remove(it) }
        }

        override suspend fun listDepartments(): List<OrgDepartmentEntity> = departments.values.toList()
        override suspend fun getSyncState(): OrgSyncStateEntity? = syncState
        override suspend fun setSyncState(state: OrgSyncStateEntity) {
            syncState = state
        }

        override suspend fun clearMembers() = members.clear()
        override suspend fun clearDepartments() = departments.clear()
        override suspend fun clearSyncState() {
            syncState = null
        }

        override suspend fun allGroupRosters(): List<HubGroupRosterEntity> = rosters.values.toList()
        override suspend fun groupRoster(groupId: String): HubGroupRosterEntity? = rosters[groupId]
        override suspend fun upsertGroupRosters(rosters: List<HubGroupRosterEntity>) {
            rosters.forEach { this.rosters[it.groupId] = it }
        }

        override suspend fun clearGroupRosters() = rosters.clear()
    }

    private fun signedMember(
        org: TestOrg,
        deviceId: String,
        displayName: String,
        subjectCrypto: TestCrypto,
        serial: Long = 1L,
    ): DirectoryMemberSyncDto {
        val unsigned = OrgMemberStatement(
            deviceId = deviceId,
            subjectPublicKey = Base64.encode(subjectCrypto.identityPublicKeyEncoded),
            departmentId = "dept-1",
            role = HubRoles.MEMBER,
            issuedAtMs = TestOrg.T0,
            statementSerial = serial,
            issuerSignature = "",
        )
        val sig = Base64.encode(org.hubCrypto.sign(unsigned.canonicalBytes()))
        return DirectoryMemberSyncDto(
            deviceId = deviceId,
            displayName = displayName,
            departmentId = "dept-1",
            role = HubRoles.MEMBER,
            statement = unsigned.copy(issuerSignature = sig),
        )
    }

    @Test
    fun syncBatchWithRenamedMemberFiresCallbacksOnceWithCleanedNameAndIgnoresUnchangedOrGarbage() = runTest {
        val org = TestOrg()
        val nowMs = TestOrg.T0
        val verifier = FlashCryptoEcdsaVerifier(org.hubCrypto)
        val localCrypto = TestCrypto()
        val peerCrypto = TestCrypto()
        val creds = org.credentialsFor("local-dev", localCrypto, validTo = nowMs + 30 * TestOrg.DAY)
        val dao = TestOrgDirectoryDao()

        val pages = ArrayDeque<DirectorySyncDto>()
        val syncApi = object : DirectorySyncApi {
            override suspend fun fetchDirectorySync(
                hubUrl: String,
                since: Long,
                epoch: String?,
                cursor: String?,
                limit: Int,
            ): DirectorySyncPageResult = DirectorySyncPageResult.Success(pages.removeFirst())
        }

        val nameChanges = mutableListOf<Pair<String, String>>()
        val memberChanges = mutableListOf<DirectoryMemberChange>()

        val sync = OrgDirectorySync(
            directoryClient = syncApi,
            orgDirectoryDao = dao,
            credentialsProvider = { creds },
            verifier = verifier,
            scope = this,
            clock = { nowMs },
            onMemberChanged = { memberChanges += it },
            onDisplayNameChanged = { id, newName -> nameChanges += id to newName },
        )

        // 1. Initial full resync with dirty whitespace/control chars -> stored cleaned, no change flood.
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 1L,
                fromVersion = 0L,
                fullResync = true,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(signedMember(org, "peer-a", "  Alice\u0007  ", peerCrypto)),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        assertEquals("Alice", dao.findMemberByDeviceId("peer-a")?.displayName)
        assertTrue(nameChanges.isEmpty())
        assertTrue(memberChanges.isEmpty())

        // 2. Delta sync renaming peer-a with control & bidi override chars -> fires once with cleaned name.
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 2L,
                fromVersion = 1L,
                fullResync = false,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(signedMember(org, "peer-a", "  Aurora\u202E\u0007  ", peerCrypto)),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        assertEquals("Aurora", dao.findMemberByDeviceId("peer-a")?.displayName)
        assertEquals(listOf("peer-a" to "Aurora"), nameChanges)
        assertEquals(1, memberChanges.size)
        assertTrue(memberChanges.single().displayNameChanged)
        assertEquals("Aurora", memberChanges.single().displayName)
        assertEquals("Alice", memberChanges.single().previousDisplayName)

        // 3. Delta sync whose cleaned name equals "Aurora" -> stays quiet.
        nameChanges.clear()
        memberChanges.clear()
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 3L,
                fromVersion = 2L,
                fullResync = false,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(signedMember(org, "peer-a", "  Aurora \u200B ", peerCrypto)),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        assertEquals("Aurora", dao.findMemberByDeviceId("peer-a")?.displayName)
        assertTrue(nameChanges.isEmpty())
        assertTrue(memberChanges.isEmpty())

        // 4. Delta sync with garbage/control-only inbound name -> keeps old name "Aurora", fires nothing.
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 4L,
                fromVersion = 3L,
                fullResync = false,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(signedMember(org, "peer-a", "\u0000\u0007\u202E\u200B   ", peerCrypto)),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        assertEquals("Aurora", dao.findMemberByDeviceId("peer-a")?.displayName)
        assertTrue(nameChanges.isEmpty())
        assertTrue(memberChanges.isEmpty())
    }

    @Test
    fun garbageInboundNameKeepsOldNameEvenWithoutCallbacks() = runTest {
        val org = TestOrg()
        val nowMs = TestOrg.T0
        val verifier = FlashCryptoEcdsaVerifier(org.hubCrypto)
        val localCrypto = TestCrypto()
        val peerCrypto = TestCrypto()
        val creds = org.credentialsFor("local-dev", localCrypto, validTo = nowMs + 30 * TestOrg.DAY)
        val dao = TestOrgDirectoryDao()

        val pages = ArrayDeque<DirectorySyncDto>()
        val syncApi = object : DirectorySyncApi {
            override suspend fun fetchDirectorySync(
                hubUrl: String,
                since: Long,
                epoch: String?,
                cursor: String?,
                limit: Int,
            ): DirectorySyncPageResult = DirectorySyncPageResult.Success(pages.removeFirst())
        }

        val sync = OrgDirectorySync(
            directoryClient = syncApi,
            orgDirectoryDao = dao,
            credentialsProvider = { creds },
            verifier = verifier,
            scope = this,
            clock = { nowMs },
        )

        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 1L,
                fromVersion = 0L,
                fullResync = true,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(signedMember(org, "peer-a", "Aurora", peerCrypto)),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        assertEquals("Aurora", dao.findMemberByDeviceId("peer-a")?.displayName)

        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 2L,
                fromVersion = 1L,
                fullResync = false,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(signedMember(org, "peer-a", "\u0000\u200B\u202E  ", peerCrypto)),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        assertFalse(dao.findMemberByDeviceId("peer-a")?.displayName.isNullOrBlank())
        assertEquals("Aurora", dao.findMemberByDeviceId("peer-a")?.displayName)
    }
}
