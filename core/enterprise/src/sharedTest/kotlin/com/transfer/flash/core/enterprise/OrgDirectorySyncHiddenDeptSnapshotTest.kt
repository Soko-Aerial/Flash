@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.result.FlashResult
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
import com.transfer.flash.core.security.crypto.FlashFingerprint
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.core.security.trust.VouchVerdict
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 4A step 7 / A4A.8 enterprise-layer check:
 * Verifies that an outsider's [OrgDirectorySync] snapshot (from `/api/v1/directory/sync`, which
 * omits hidden-department rows per server `DirectoryVisibility.canListMember`) leaves hidden-department
 * members absent from [OrgDirectoryDao] and [RealOrgPeerResolver] (`isOrgPeer == false`), even when
 * an attacker's TLS pin is known via TOFU, so ORG-tier LAN chat cannot reach them without pairing.
 */
class OrgDirectorySyncHiddenDeptSnapshotTest {

    private val testOrg = TestOrg()
    private val verifier = FlashCryptoEcdsaVerifier(testOrg.hubCrypto)
    private val nowMs = TestOrg.T0

    private val localCrypto = TestCrypto()
    private val visiblePeerCrypto = TestCrypto()
    private val hiddenPeerCrypto = TestCrypto()

    private val creds = EnrollmentCredentials(
        hubUrl = "https://hub.acme.test",
        rootFingerprint = testOrg.fingerprint,
        rootPublicKey = testOrg.rootKey,
        deviceCert = testOrg.deviceCert(deviceId = "desktop-dept-a", subjectKey = Base64.encode(localCrypto.identityPublicKeyEncoded)),
        delegationChain = listOf(testOrg.delegation()),
        enrolledAtMs = nowMs - 100_000L,
        hubName = "Acme Test Hub",
    )

    private class InMemoryDao : OrgDirectoryDao {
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
        override suspend fun setSyncState(state: OrgSyncStateEntity) { syncState = state }
        override suspend fun clearMembers() = members.clear()
        override suspend fun clearDepartments() = departments.clear()
        override suspend fun clearSyncState() { syncState = null }
        override suspend fun allGroupRosters(): List<HubGroupRosterEntity> = rosters.values.toList()
        override suspend fun groupRoster(groupId: String): HubGroupRosterEntity? = rosters[groupId]
        override suspend fun upsertGroupRosters(rosters: List<HubGroupRosterEntity>) {
            rosters.forEach { this.rosters[it.groupId] = it }
        }
        override suspend fun clearGroupRosters() = rosters.clear()
    }

    private class TestTrustStore : FlashTrustStore {
        val pins = mutableMapOf<String, String>()
        val trusted = mutableSetOf<String>()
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

    private fun statement(deviceId: String, crypto: TestCrypto, dept: String, serial: Long): OrgMemberStatement {
        val unsigned = OrgMemberStatement(
            deviceId = deviceId,
            subjectPublicKey = Base64.encode(crypto.identityPublicKeyEncoded),
            departmentId = dept,
            role = HubRoles.MEMBER,
            issuedAtMs = nowMs,
            statementSerial = serial,
            issuerSignature = "",
        )
        val sig = Base64.encode(testOrg.hubCrypto.sign(unsigned.canonicalBytes()))
        return unsigned.copy(issuerSignature = sig)
    }

    private fun spkiHex(crypto: TestCrypto): String =
        FlashFingerprint.fingerprint(crypto.identityPublicKeyEncoded)
            .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase() }

    @Test
    fun `A4A_8 outsider org snapshot omits hidden closed department so resolver denies ORG LAN trust without pairing`() = runBlocking {
        val dao = InMemoryDao()
        val trustStore = TestTrustStore()

        // Server /api/v1/directory/sync for outsider in dept-a omits hidden dept-b and its member phone-hidden-b.
        val visibleDto = DirectoryMemberSyncDto(
            deviceId = "alice-dept-a",
            displayName = "Alice",
            departmentId = "dept-a",
            role = HubRoles.MEMBER,
            statement = statement("alice-dept-a", visiblePeerCrypto, "dept-a", serial = 1L),
            online = true,
        )
        val syncApi = object : DirectorySyncApi {
            override suspend fun fetchDirectorySync(
                hubUrl: String,
                since: Long,
                epoch: String?,
                cursor: String?,
                limit: Int,
            ): DirectorySyncPageResult = DirectorySyncPageResult.Success(
                DirectorySyncDto(
                    directoryEpoch = "ep-1",
                    version = 2L,
                    fromVersion = 0L,
                    fullResync = true,
                    nextCursor = null,
                    serverTimeMs = nowMs,
                    offlineGraceDays = 30,
                    delegationChain = listOf(testOrg.delegation()),
                    members = listOf(visibleDto),
                    departments = listOf(DepartmentSyncDto(id = "dept-a", name = "Dept A", memberCount = 1, hidden = false)),
                ),
            )
        }

        val sync = OrgDirectorySync(
            directoryClient = syncApi,
            orgDirectoryDao = dao,
            credentialsProvider = { creds },
            verifier = verifier,
            scope = this,
            clock = { nowMs },
        )
        val outcome = sync.syncOnce()
        assertTrue(outcome is OrgSyncOutcome.Success)

        val resolver = RealOrgPeerResolver(
            dao = dao,
            trustStore = trustStore,
            isEnrolled = { true },
            clock = { nowMs },
            enrolledRoot = { testOrg.fingerprint },
        )
        resolver.refreshFromSnapshot()

        // Even if the devices meet on LAN and record TOFU TLS key pins, hidden-department member is NOT in snapshot.
        trustStore.savePin(FlashDeviceId("alice-dept-a"), spkiHex(visiblePeerCrypto))
        trustStore.savePin(FlashDeviceId("phone-hidden-b"), spkiHex(hiddenPeerCrypto))

        assertTrue(resolver.isOrgPeer("alice-dept-a"))
        assertNull(dao.findMemberByDeviceId("phone-hidden-b"))
        assertNull(resolver.resolve("phone-hidden-b"))
        assertFalse(resolver.isKnownColleague("phone-hidden-b"))
        assertFalse(resolver.isOrgPeer("phone-hidden-b"))
    }
}
