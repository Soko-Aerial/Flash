@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.hubprotocol.certs.HubRoles
import com.transfer.flash.core.hubprotocol.certs.OrgMemberStatement
import com.transfer.flash.core.hubprotocol.rest.DepartmentSyncDto
import com.transfer.flash.core.hubprotocol.rest.DirectoryMemberSyncDto
import com.transfer.flash.core.hubprotocol.rest.DirectorySyncDto
import com.transfer.flash.core.persistence.db.dao.OrgDirectoryDao
import com.transfer.flash.core.persistence.db.dao.OrgMemberSummary
import com.transfer.flash.core.persistence.db.dao.toSummary
import com.transfer.flash.core.persistence.db.entity.HubGroupRosterEntity
import com.transfer.flash.core.persistence.db.entity.OrgDepartmentEntity
import com.transfer.flash.core.persistence.db.entity.OrgDirectoryMemberEntity
import com.transfer.flash.core.persistence.db.entity.OrgSyncStateEntity
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 0 C1 check for `docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md`:
 * verifies whether [OrgDirectorySync] keeps an old row or tombstone for a `deviceId`
 * that leaves the organisation and re-enrols into a different department with the same identity key.
 */
class OrgDirectorySyncReEnrolCheckTest {

    private val testOrg = TestOrg()
    private val verifier = FlashCryptoEcdsaVerifier(testOrg.hubCrypto)
    private val nowMs = TestOrg.T0

    private val creds = EnrollmentCredentials(
        hubUrl = "https://hub.acme.test",
        rootFingerprint = testOrg.fingerprint,
        rootPublicKey = testOrg.rootKey,
        deviceCert = testOrg.deviceCert(deviceId = "local-device", subjectKey = testOrg.hubKey),
        delegationChain = listOf(testOrg.delegation()),
        enrolledAtMs = nowMs - 100_000L,
        hubName = "Acme Test Hub",
    )

    private class FakeDirectorySyncApi : DirectorySyncApi {
        val pages = ArrayDeque<DirectorySyncPageResult>()

        override suspend fun fetchDirectorySync(
            hubUrl: String,
            since: Long,
            epoch: String?,
            cursor: String?,
            limit: Int,
        ): DirectorySyncPageResult =
            if (pages.isEmpty()) DirectorySyncPageResult.ServerError(404, "Page not found")
            else pages.removeFirst()
    }

    private class FakeOrgDirectoryDao : OrgDirectoryDao {
        val storedRosters = LinkedHashMap<String, HubGroupRosterEntity>()
        val members = LinkedHashMap<String, OrgDirectoryMemberEntity>()
        val departments = LinkedHashMap<String, OrgDepartmentEntity>()
        var syncState: OrgSyncStateEntity? = null

        override suspend fun allGroupRosters(): List<HubGroupRosterEntity> = storedRosters.values.toList()
        override suspend fun groupRoster(groupId: String): HubGroupRosterEntity? = storedRosters[groupId]
        override suspend fun upsertGroupRosters(rosters: List<HubGroupRosterEntity>) {
            rosters.forEach { storedRosters[it.groupId] = it }
        }
        override suspend fun clearGroupRosters() {
            storedRosters.clear()
        }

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
            members.values.filter { it.departmentId == departmentId }.sortedBy { it.displayName }

        override suspend fun listAllMembers(): List<OrgDirectoryMemberEntity> =
            members.values.sortedBy { it.displayName }

        override suspend fun listMemberSummaries(): List<OrgMemberSummary> =
            members.values.sortedBy { it.displayName }.map { it.toSummary() }

        override suspend fun upsertDepartments(departments: List<OrgDepartmentEntity>) {
            departments.forEach { this.departments[it.id] = it }
        }

        override suspend fun deleteDepartments(ids: List<String>) {
            ids.forEach { departments.remove(it) }
        }

        override suspend fun listDepartments(): List<OrgDepartmentEntity> =
            departments.values.sortedBy { it.name }

        override suspend fun getSyncState(): OrgSyncStateEntity? = syncState

        override suspend fun setSyncState(state: OrgSyncStateEntity) {
            syncState = state
        }

        override suspend fun clearMembers() {
            members.clear()
        }

        override suspend fun clearDepartments() {
            departments.clear()
        }

        override suspend fun clearSyncState() {
            syncState = null
        }
    }

    private fun createStatement(
        deviceId: String,
        subjectCrypto: TestCrypto,
        serial: Long,
        departmentId: String,
        issuedAtMs: Long = nowMs,
        role: String = HubRoles.MEMBER,
    ): OrgMemberStatement {
        val spki = Base64.encode(subjectCrypto.identityPublicKeyEncoded)
        val unsigned = OrgMemberStatement(
            deviceId = deviceId,
            subjectPublicKey = spki,
            departmentId = departmentId,
            role = role,
            issuedAtMs = issuedAtMs,
            statementSerial = serial,
            issuerSignature = "",
        )
        val sig = Base64.encode(testOrg.hubCrypto.sign(unsigned.canonicalBytes()))
        return unsigned.copy(issuerSignature = sig)
    }

    @Test
    fun `C1 re-enrolled same deviceId in new department after removal leaves no stale tombstone Guard`() = runBlocking {
        val fakeApi = FakeDirectorySyncApi()
        val dao = FakeOrgDirectoryDao()
        val sync = OrgDirectorySync(
            directoryClient = fakeApi,
            orgDirectoryDao = dao,
            credentialsProvider = { creds },
            verifier = verifier,
            scope = this,
            clock = { nowMs },
        )

        val phoneCrypto = TestCrypto()
        val initialStmt = createStatement(
            deviceId = "dev-phone",
            subjectCrypto = phoneCrypto,
            serial = 1L,
            departmentId = "dept-a",
        )

        // 1. Initial sync: dev-phone is enrolled in dept-a.
        fakeApi.pages.addLast(
            DirectorySyncPageResult.Success(
                DirectorySyncDto(
                    directoryEpoch = "epoch-1",
                    version = 10L,
                    fromVersion = 0L,
                    fullResync = true,
                    nextCursor = null,
                    serverTimeMs = nowMs,
                    delegationChain = listOf(testOrg.delegation()),
                    members = listOf(
                        DirectoryMemberSyncDto(
                            deviceId = "dev-phone",
                            displayName = "Phone",
                            departmentId = "dept-a",
                            statement = initialStmt,
                        ),
                    ),
                    departments = listOf(
                        DepartmentSyncDto(id = "dept-a", name = "Dept A", memberCount = 1),
                        DepartmentSyncDto(id = "dept-b", name = "Dept B", memberCount = 0),
                    ),
                ),
            ),
        )

        val initialOutcome = sync.syncOnce()
        assertTrue(initialOutcome is OrgSyncOutcome.Success)
        val initialStored = dao.findMemberByDeviceId("dev-phone")
        assertNotNull(initialStored)
        assertEquals("dept-a", initialStored.departmentId)
        assertEquals(listOf("dev-phone"), dao.listMembersByDepartment("dept-a").map { it.deviceId })
        assertTrue(dao.listMembersByDepartment("dept-b").isEmpty())

        // 2. Delta sync after unenrol: dev-phone is listed in removedDeviceIds.
        fakeApi.pages.addLast(
            DirectorySyncPageResult.Success(
                DirectorySyncDto(
                    directoryEpoch = "epoch-1",
                    version = 11L,
                    fromVersion = 10L,
                    fullResync = false,
                    nextCursor = null,
                    serverTimeMs = nowMs + 1_000L,
                    delegationChain = listOf(testOrg.delegation()),
                    members = emptyList(),
                    removedDeviceIds = listOf("dev-phone"),
                ),
            ),
        )

        val removedOutcome = sync.syncOnce()
        assertTrue(removedOutcome is OrgSyncOutcome.Success)
        assertEquals(1, removedOutcome.membersRemoved)
        assertNull(dao.findMemberByDeviceId("dev-phone"))
        assertTrue(dao.listMembersByDepartment("dept-a").isEmpty())

        // 3. Delta sync after re-enrol into dept-b with the same deviceId & identity key.
        // Even with statementSerial = 1L, no tombstone from step 2 blocks re-insertion.
        val reEnrolledStmt = createStatement(
            deviceId = "dev-phone",
            subjectCrypto = phoneCrypto,
            serial = 1L,
            departmentId = "dept-b",
            issuedAtMs = nowMs + 2_000L,
        )
        fakeApi.pages.addLast(
            DirectorySyncPageResult.Success(
                DirectorySyncDto(
                    directoryEpoch = "epoch-1",
                    version = 12L,
                    fromVersion = 11L,
                    fullResync = false,
                    nextCursor = null,
                    serverTimeMs = nowMs + 2_000L,
                    delegationChain = listOf(testOrg.delegation()),
                    members = listOf(
                        DirectoryMemberSyncDto(
                            deviceId = "dev-phone",
                            displayName = "Phone",
                            departmentId = "dept-b",
                            statement = reEnrolledStmt,
                        ),
                    ),
                ),
            ),
        )

        val reEnrolOutcome = sync.syncOnce()
        assertTrue(reEnrolOutcome is OrgSyncOutcome.Success)
        assertEquals(1, reEnrolOutcome.membersUpserted)
        assertEquals(0, reEnrolOutcome.membersRemoved)

        val updated = dao.findMemberByDeviceId("dev-phone")
        assertNotNull(updated)
        assertEquals("dept-b", updated.departmentId)
        assertEquals(initialStored.subjectPublicKeyFingerprint, updated.subjectPublicKeyFingerprint)
        assertTrue(dao.listMembersByDepartment("dept-a").isEmpty())
        assertEquals(listOf("dev-phone"), dao.listMembersByDepartment("dept-b").map { it.deviceId })
        assertEquals(1, dao.listAllMembers().size)
    }

    @Test
    fun `C1 re-enrolled same deviceId in same delta batch as removal replaces old department row Guard`() = runBlocking {
        val fakeApi = FakeDirectorySyncApi()
        val dao = FakeOrgDirectoryDao()
        val sync = OrgDirectorySync(
            directoryClient = fakeApi,
            orgDirectoryDao = dao,
            credentialsProvider = { creds },
            verifier = verifier,
            scope = this,
            clock = { nowMs },
        )

        val phoneCrypto = TestCrypto()
        val initialStmt = createStatement(
            deviceId = "dev-phone",
            subjectCrypto = phoneCrypto,
            serial = 1L,
            departmentId = "dept-a",
        )

        fakeApi.pages.addLast(
            DirectorySyncPageResult.Success(
                DirectorySyncDto(
                    directoryEpoch = "epoch-1",
                    version = 10L,
                    fromVersion = 0L,
                    fullResync = true,
                    nextCursor = null,
                    serverTimeMs = nowMs,
                    delegationChain = listOf(testOrg.delegation()),
                    members = listOf(
                        DirectoryMemberSyncDto(
                            deviceId = "dev-phone",
                            displayName = "Phone",
                            departmentId = "dept-a",
                            statement = initialStmt,
                        ),
                    ),
                ),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)

        // Unenrol and re-enrol both occur before the client's next delta sync:
        // removedDeviceIds contains dev-phone AND members contains dev-phone in dept-b.
        val reEnrolledStmt = createStatement(
            deviceId = "dev-phone",
            subjectCrypto = phoneCrypto,
            serial = 2L,
            departmentId = "dept-b",
            issuedAtMs = nowMs + 1_000L,
        )
        fakeApi.pages.addLast(
            DirectorySyncPageResult.Success(
                DirectorySyncDto(
                    directoryEpoch = "epoch-1",
                    version = 12L,
                    fromVersion = 10L,
                    fullResync = false,
                    nextCursor = null,
                    serverTimeMs = nowMs + 1_000L,
                    delegationChain = listOf(testOrg.delegation()),
                    members = listOf(
                        DirectoryMemberSyncDto(
                            deviceId = "dev-phone",
                            displayName = "Phone",
                            departmentId = "dept-b",
                            statement = reEnrolledStmt,
                        ),
                    ),
                    removedDeviceIds = listOf("dev-phone"),
                ),
            ),
        )

        val outcome = sync.syncOnce()
        assertTrue(outcome is OrgSyncOutcome.Success)
        assertEquals(1, outcome.membersUpserted)
        assertEquals(0, outcome.membersRemoved)

        val updated = dao.findMemberByDeviceId("dev-phone")
        assertNotNull(updated)
        assertEquals("dept-b", updated.departmentId)
        assertEquals(2L, updated.statementSerial)
        assertTrue(dao.listMembersByDepartment("dept-a").isEmpty())
        assertEquals(listOf("dev-phone"), dao.listMembersByDepartment("dept-b").map { it.deviceId })
        assertEquals(1, dao.listAllMembers().size)
    }

    @Test
    fun `C1 direct department update in delta sync replaces old row without duplicates Guard`() = runBlocking {
        val fakeApi = FakeDirectorySyncApi()
        val dao = FakeOrgDirectoryDao()
        val sync = OrgDirectorySync(
            directoryClient = fakeApi,
            orgDirectoryDao = dao,
            credentialsProvider = { creds },
            verifier = verifier,
            scope = this,
            clock = { nowMs },
        )

        val phoneCrypto = TestCrypto()
        val initialStmt = createStatement(
            deviceId = "dev-phone",
            subjectCrypto = phoneCrypto,
            serial = 1L,
            departmentId = "dept-a",
        )

        fakeApi.pages.addLast(
            DirectorySyncPageResult.Success(
                DirectorySyncDto(
                    directoryEpoch = "epoch-1",
                    version = 10L,
                    fromVersion = 0L,
                    fullResync = true,
                    nextCursor = null,
                    serverTimeMs = nowMs,
                    delegationChain = listOf(testOrg.delegation()),
                    members = listOf(
                        DirectoryMemberSyncDto(
                            deviceId = "dev-phone",
                            displayName = "Phone",
                            departmentId = "dept-a",
                            statement = initialStmt,
                        ),
                    ),
                ),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)

        val movedStmt = createStatement(
            deviceId = "dev-phone",
            subjectCrypto = phoneCrypto,
            serial = 2L,
            departmentId = "dept-b",
            issuedAtMs = nowMs + 1_000L,
        )
        fakeApi.pages.addLast(
            DirectorySyncPageResult.Success(
                DirectorySyncDto(
                    directoryEpoch = "epoch-1",
                    version = 11L,
                    fromVersion = 10L,
                    fullResync = false,
                    nextCursor = null,
                    serverTimeMs = nowMs + 1_000L,
                    delegationChain = listOf(testOrg.delegation()),
                    members = listOf(
                        DirectoryMemberSyncDto(
                            deviceId = "dev-phone",
                            displayName = "Phone",
                            departmentId = "dept-b",
                            statement = movedStmt,
                        ),
                    ),
                ),
            ),
        )

        val outcome = sync.syncOnce()
        assertTrue(outcome is OrgSyncOutcome.Success)
        assertEquals(1, outcome.membersUpserted)

        val updated = dao.findMemberByDeviceId("dev-phone")
        assertNotNull(updated)
        assertEquals("dept-b", updated.departmentId)
        assertEquals(2L, updated.statementSerial)
        assertTrue(dao.listMembersByDepartment("dept-a").isEmpty())
        assertEquals(listOf("dev-phone"), dao.listMembersByDepartment("dept-b").map { it.deviceId })
        assertEquals(1, dao.listAllMembers().size)
    }
}
