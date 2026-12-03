@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.relay.FlashRelayClient
import com.transfer.flash.core.enterprise.relay.ScriptedRelayTransport
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.HubRoles
import com.transfer.flash.core.hubprotocol.certs.OrgMemberStatement
import com.transfer.flash.core.hubprotocol.rest.DirectoryMemberSyncDto
import com.transfer.flash.core.hubprotocol.rest.DirectorySyncDto
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.PeoplePageDto
import com.transfer.flash.core.hubprotocol.rest.PersonDto
import com.transfer.flash.core.persistence.db.dao.OrgDirectoryDao
import com.transfer.flash.core.persistence.db.dao.OrgMemberSummary
import com.transfer.flash.core.persistence.db.dao.toSummary
import com.transfer.flash.core.persistence.db.entity.HubGroupRosterEntity
import com.transfer.flash.core.persistence.db.entity.OrgDepartmentEntity
import com.transfer.flash.core.persistence.db.entity.OrgDirectoryMemberEntity
import com.transfer.flash.core.persistence.db.entity.OrgSyncStateEntity
import com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Phase 2 D2(d) tests for:
 * 1. [OrgDirectorySync.onMemberChanged] + [EnterpriseHub.onDirectoryMemberChanged] refreshing [HubPeerDirectory]
 *    when a sync batch reports a changed key fingerprint, department, role/status, removal, or bumped serial.
 * 2. [EnterpriseHub.pollHubPresence] refreshing cached peers whose hub online status changes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrgDirectorySyncMemberChangeTest {

    private class InMemoryOrgDirectoryDao : OrgDirectoryDao {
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
        departmentId: String,
        subjectCrypto: TestCrypto,
        serial: Long,
        role: String = HubRoles.MEMBER,
        nowMs: Long = TestOrg.T0,
    ): DirectoryMemberSyncDto {
        val unsigned = OrgMemberStatement(
            deviceId = deviceId,
            subjectPublicKey = Base64.encode(subjectCrypto.identityPublicKeyEncoded),
            departmentId = departmentId,
            role = role,
            issuedAtMs = nowMs,
            statementSerial = serial,
            issuerSignature = "",
        )
        val sig = Base64.encode(org.hubCrypto.sign(unsigned.canonicalBytes()))
        return DirectoryMemberSyncDto(
            deviceId = deviceId,
            displayName = displayName,
            departmentId = departmentId,
            role = role,
            statement = unsigned.copy(issuerSignature = sig),
        )
    }

    @Test
    fun syncBatchHooksTriggerTargetedPeerRefreshOnDepartmentKeySerialAndRemovalChanges() = runTest {
        val org = TestOrg()
        val nowMs = TestOrg.T0
        val verifier = FlashCryptoEcdsaVerifier(org.hubCrypto)
        val localCrypto = TestCrypto()
        val peerCrypto1 = TestCrypto()
        val peerCrypto2 = TestCrypto()
        val creds = org.credentialsFor("local-dev", localCrypto, validTo = nowMs + 30 * TestOrg.DAY)
        val dao = InMemoryOrgDirectoryDao()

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

        val observedChanges = mutableListOf<DirectoryMemberChange>()
        val refreshedIds = mutableListOf<String>()

        // Round 1: initial full resync with peer-a (dept-1) and peer-b (dept-1) -> no spurious refreshes.
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 1L,
                fromVersion = 0L,
                fullResync = true,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(
                    signedMember(org, "peer-a", "Peer A", "dept-1", peerCrypto1, serial = 1L),
                    signedMember(org, "peer-b", "Peer B", "dept-1", peerCrypto2, serial = 1L),
                ),
            ),
        )
        val sync = OrgDirectorySync(
            directoryClient = syncApi,
            orgDirectoryDao = dao,
            credentialsProvider = { creds },
            verifier = verifier,
            scope = this,
            clock = { nowMs },
            onMemberChanged = { change ->
                observedChanges += change
                if (change.shouldRefreshPeerCache) {
                    refreshedIds += change.deviceId
                }
            },
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        assertTrue(observedChanges.isEmpty(), "initial cold fullResync must not flood member-change hooks")

        // Round 2: delta sync with:
        // - peer-a moved department (dept-1 -> dept-2)
        // - peer-b same department, serial bumped (same-dept re-enrolment)
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 2L,
                fromVersion = 1L,
                fullResync = false,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(
                    signedMember(org, "peer-a", "Peer A", "dept-2", peerCrypto1, serial = 2L),
                    signedMember(org, "peer-b", "Peer B", "dept-1", peerCrypto2, serial = 2L),
                ),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        assertEquals(listOf("peer-a", "peer-b"), refreshedIds)
        val changeA = observedChanges.first { it.deviceId == "peer-a" }
        assertTrue(changeA.departmentChanged)
        assertFalse(changeA.displayNameChanged)
        val changeB = observedChanges.first { it.deviceId == "peer-b" }
        assertTrue(changeB.serialChanged)
        assertFalse(changeB.departmentChanged)

        // Round 3: display name change only (same serial/dept/key) -> displayNameChanged=true, shouldRefreshPeerCache=false.
        observedChanges.clear()
        refreshedIds.clear()
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 3L,
                fromVersion = 2L,
                fullResync = false,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(
                    signedMember(org, "peer-a", "Peer A Renamed", "dept-2", peerCrypto1, serial = 2L),
                ),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        val renameChange = observedChanges.single()
        assertTrue(renameChange.displayNameChanged)
        assertEquals("Peer A Renamed", renameChange.displayName)
        assertTrue(refreshedIds.isEmpty(), "display-name-only delta carries name without triggering key refresh")

        // Round 4: key fingerprint change + removal.
        observedChanges.clear()
        refreshedIds.clear()
        val peerCrypto1New = TestCrypto()
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "e-1",
                version = 4L,
                fromVersion = 3L,
                fullResync = false,
                serverTimeMs = nowMs,
                delegationChain = listOf(org.delegation()),
                members = listOf(
                    signedMember(org, "peer-a", "Peer A Renamed", "dept-2", peerCrypto1New, serial = 3L),
                ),
                removedDeviceIds = listOf("peer-b"),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        assertEquals(listOf("peer-a", "peer-b"), refreshedIds)
        assertTrue(observedChanges.first { it.deviceId == "peer-a" }.keyFingerprintChanged)
        val removedB = observedChanges.first { it.deviceId == "peer-b" }
        assertEquals(DirectoryMemberChange.Kind.REMOVED, removedB.kind)
        assertTrue(removedB.statusChanged)
    }

    @Test
    fun presenceUpdateRefreshesCachedPeerOnStatusTransitionAndDirectoryHookUpdatesPeersCache() = runTest {
        val org = TestOrg()
        var now = TestOrg.T0
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher)
        val device = TestCrypto()
        val fake = FakeHub()
        val store = MemoryEnterpriseTrustStore()
        store.saveCredentials(org.credentialsFor("dev-1", device, validTo = now + 30 * TestOrg.DAY))

        var peerOnline = true
        var personDept = "dept-a"
        fake.on("GET", FakeHub.CHALLENGE) { HttpStatusCode.OK to FakeHub.challenge(org.fingerprint) }
        fake.on("POST", FakeHub.VERIFY) { HttpStatusCode.OK to FakeHub.verified("dev-1", "tok-1") }
        fake.on("GET", HubContract.PATH_DIRECTORY_MEMBERS) { HttpStatusCode.OK to "[]" }
        fake.on("GET", HubContract.PATH_DIRECTORY_PEOPLE) {
            HttpStatusCode.OK to HubRestCodec.encode(
                PeoplePageDto(
                    people = listOf(
                        PersonDto("cached-peer", "Cached Peer", personDept, "", online = peerOnline),
                        PersonDto("uncached-peer", "Uncached Peer", "dept-b", "", online = peerOnline),
                    ),
                ),
            )
        }
        fake.on("GET", "${HubContract.PATH_DIRECTORY_PEOPLE}/cached-peer") {
            HttpStatusCode.OK to HubRestCodec.encode(
                PersonDto("cached-peer", "Cached Peer", personDept, "", online = peerOnline),
            )
        }

        val hub = EnterpriseHub(
            deviceId = "dev-1",
            friendlyName = "Desktop",
            crypto = device,
            trustStore = store,
            scope = scope,
            httpClient = fake.client(),
            clock = { now },
            ioDispatcher = dispatcher,
            reauthJitterMs = { 0L },
            relayFactory = { idp ->
                FlashRelayClient(
                    deviceId = "dev-1",
                    friendlyName = "Desktop",
                    hubUrl = "",
                    identityProvider = idp,
                    transport = ScriptedRelayTransport { now },
                    timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
                    ioDispatcher = dispatcher,
                    scope = CoroutineScope(dispatcher),
                    jitter = { it },
                )
            },
            hubPresencePollMs = 1_000L,
            tickMs = 60_000L,
        )

        try {
            // Pre-cache cached-peer in dept-a (uncached-peer stays uncached).
            assertEquals("dept-a", hub.peers.lookup("cached-peer")?.department)
            val initialPersonLookups = fake.count("${HubContract.PATH_DIRECTORY_PEOPLE}/cached-peer")

            // Move cached-peer to dept-b and advance past D1's 10s minPeerRefreshMs.
            personDept = "dept-b"
            now += 15_000L

            hub.start()
            runCurrent() // Poll 1: establishes baseline (online) -> no extra refresh yet.
            assertEquals(initialPersonLookups, fake.count("${HubContract.PATH_DIRECTORY_PEOPLE}/cached-peer"))

            // Poll 2: cached-peer and uncached-peer flip online -> offline.
            peerOnline = false
            now += 1_000L
            advanceTimeBy(1_000L)
            runCurrent()

            assertEquals(
                initialPersonLookups + 1,
                fake.count("${HubContract.PATH_DIRECTORY_PEOPLE}/cached-peer"),
                "presence transition must refresh cached peer",
            )
            assertEquals(
                0,
                fake.count("${HubContract.PATH_DIRECTORY_PEOPLE}/uncached-peer"),
                "presence transition must not fetch uncached peers",
            )
            assertEquals("dept-b", hub.peers.lookup("cached-peer")?.department)

            // Also verify EnterpriseHub.onDirectoryMemberChanged updates peers cache on sync delta.
            personDept = "dept-c"
            now += 15_000L
            hub.onDirectoryMemberChanged(
                DirectoryMemberChange(
                    deviceId = "cached-peer",
                    kind = DirectoryMemberChange.Kind.UPDATED,
                    departmentId = "dept-c",
                    previousDepartmentId = "dept-b",
                ),
            )
            assertEquals("dept-c", hub.peers.lookup("cached-peer")?.department)
        } finally {
            hub.shutdown()
            scope.cancel()
        }
    }
}
