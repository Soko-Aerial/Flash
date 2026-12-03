@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 4 / Q2b tests for [HubPeerDirectory.lookupGroupMember] and [HubPeerDirectory.refreshGroupMember]:
 * - resolves hidden-department group mates via `lookupGroupMember` (`/api/v1/directory/members?deviceId=`)
 *   and `fetchGroupMembers` (`?groupId=`)
 * - never pollutes 1:1 [HubPeerDirectory.standing] or [HubPeerDirectory.lookup] (stays UNKNOWN / null for hidden dept)
 * - enforces per-id [minPeerRefreshMs] and preserves existing cached group member row on network failure
 */
class HubPeerDirectoryGroupLookupTest {

    private class FakeGroupPrivacyDirectory : HubDirectoryApi, DirectoryPrivacyApi {
        var lookupPersonCalls: Int = 0
        var lookupGroupMemberCalls: Int = 0
        var fetchGroupMembersCalls: Int = 0
        val people: MutableMap<String, EnterpriseDirectoryMember?> = mutableMapOf()
        val groupMemberByDevice: MutableMap<String, EnterpriseDirectoryMember?> = mutableMapOf()
        val groupRosters: MutableMap<String, List<EnterpriseDirectoryMember>> = mutableMapOf()
        var failGroupLookups: Boolean = false

        override suspend fun fetchVisibleGroups(
            hubUrl: String,
            deviceId: String,
            department: String?,
        ): FlashResult<List<EnterpriseDirectoryGroup>> = FlashResult.Success(emptyList())

        override suspend fun fetchDepartmentMembers(
            hubUrl: String,
            departmentId: String,
        ): FlashResult<List<EnterpriseDirectoryMember>> = FlashResult.Success(emptyList())

        override suspend fun fetchDepartments(hubUrl: String): FlashResult<List<EnterpriseDepartment>> =
            FlashResult.Success(emptyList())

        override suspend fun requestJoin(
            hubUrl: String,
            groupId: String,
            message: String?,
        ): FlashResult<EnterpriseJoinResult> = FlashResult.Success(EnterpriseJoinResult(EnterpriseJoinStatus.PENDING, groupId))

        override suspend fun fetchJoinRequests(
            hubUrl: String,
            groupId: String?,
        ): FlashResult<List<EnterpriseJoinRequest>> = FlashResult.Success(emptyList())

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
        ): FlashResult<PeoplePage> = FlashResult.Success(PeoplePage(emptyList(), nextCursor = null))

        override suspend fun lookupPerson(
            hubUrl: String,
            deviceId: String,
        ): FlashResult<EnterpriseDirectoryMember?> {
            lookupPersonCalls++
            return FlashResult.Success(people[deviceId])
        }

        override suspend fun lookupGroupMember(
            hubUrl: String,
            deviceId: String,
        ): FlashResult<EnterpriseDirectoryMember?> {
            lookupGroupMemberCalls++
            if (failGroupLookups) return FlashResult.Failure(FlashError.NetworkUnavailable("offline"))
            return FlashResult.Success(groupMemberByDevice[deviceId])
        }

        override suspend fun fetchGroupMembers(
            hubUrl: String,
            groupId: String,
        ): FlashResult<List<EnterpriseDirectoryMember>> {
            fetchGroupMembersCalls++
            if (failGroupLookups) return FlashResult.Failure(FlashError.NetworkUnavailable("offline"))
            return FlashResult.Success(groupRosters[groupId].orEmpty())
        }
    }

    @Test
    fun hiddenGroupMateResolvesKeysWithoutOpeningDirectStanding() = runTest {
        var now = 1_700_000_000_000L
        val api = FakeGroupPrivacyDirectory()
        val hiddenMate = EnterpriseDirectoryMember(
            deviceId = "phone-hidden",
            friendlyName = "phone-hidden",
            department = "",
            role = "",
            online = false,
            subjectPublicKey = "SPKI-PHONE",
            sealingPublicKey = "SEAL-PHONE-1",
            sealingSignature = "SIG-PHONE-1",
        )
        // 1:1 /people/{id} returns 404 (null), while /members?deviceId= returns redacted key-only record.
        api.people["phone-hidden"] = null
        api.groupMemberByDevice["phone-hidden"] = hiddenMate

        val peers = HubPeerDirectory(
            directory = api,
            hubUrl = { "https://hub.example" },
            clock = { now },
            departmentId = { "dept-a" },
        )

        val resolved = peers.lookupGroupMember("grp-shared", "phone-hidden")
        assertNotNull(resolved)
        assertEquals("SEAL-PHONE-1", resolved.sealingPublicKey)
        assertEquals("SPKI-PHONE", resolved.subjectPublicKey)
        assertEquals(1, api.lookupGroupMemberCalls)

        // 1:1 standing and cache must remain completely isolated and closed (UNKNOWN / null).
        assertFalse(peers.isCached("phone-hidden"))
        assertEquals(HubPeerStanding.UNKNOWN, peers.standing("phone-hidden"))
        assertNull(peers.lookup("phone-hidden"))
    }

    @Test
    fun groupLookupFallsBackToGroupRosterEnforcesIntervalAndKeepsRowOnFailure() = runTest {
        var now = 1_700_000_000_000L
        val api = FakeGroupPrivacyDirectory()
        val mate = EnterpriseDirectoryMember(
            deviceId = "bob-hidden",
            friendlyName = "bob-hidden",
            department = "",
            subjectPublicKey = "SPKI-BOB",
            sealingPublicKey = "SEAL-BOB-1",
            sealingSignature = "SIG-BOB-1",
        )
        api.groupRosters["grp-1"] = listOf(mate)

        val peers = HubPeerDirectory(
            directory = api,
            hubUrl = { "https://hub.example" },
            clock = { now },
            departmentId = { "dept-a" },
            minPeerRefreshMs = 10_000L,
        )

        // ?deviceId= returned null, fallback ?groupId=grp-1 resolves bob-hidden.
        val first = peers.lookupGroupMember("grp-1", "bob-hidden")
        assertEquals("SEAL-BOB-1", first?.sealingPublicKey)
        assertEquals(1, api.lookupGroupMemberCalls)
        assertEquals(1, api.fetchGroupMembersCalls)

        // Rate-limited inside 10s interval -> returns cached row without hitting API again.
        repeat(20) {
            assertEquals("SEAL-BOB-1", peers.refreshGroupMember("grp-1", "bob-hidden")?.sealingPublicKey)
        }
        assertEquals(1, api.lookupGroupMemberCalls)

        // Past 10s interval, failure keeps old row.
        now += 10_001L
        api.failGroupLookups = true
        assertEquals("SEAL-BOB-1", peers.refreshGroupMember("grp-1", "bob-hidden")?.sealingPublicKey)
        assertEquals(2, api.lookupGroupMemberCalls)

        // Past another 10s interval, confirmed removal clears group cache entry.
        now += 10_001L
        api.failGroupLookups = false
        api.groupRosters["grp-1"] = emptyList()
        assertNull(peers.refreshGroupMember("grp-1", "bob-hidden"))
        assertTrue(api.lookupGroupMemberCalls >= 3)
    }
}
