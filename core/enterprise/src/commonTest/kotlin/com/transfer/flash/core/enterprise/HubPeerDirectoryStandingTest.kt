@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * F-01..F-03 (review 2026-12-17): [HubPeerDirectory.standing] says UNKNOWN only after a read that showed the device is
 * absent. A failed read is UNAVAILABLE so the hub keeps the message for a retry instead of the bridge acking a reject.
 */
class HubPeerDirectoryStandingTest {

    private class FlakyDirectory : HubDirectoryApi, DirectoryPrivacyApi {
        val listing: MutableList<EnterpriseDirectoryMember> = mutableListOf()
        val people: MutableMap<String, EnterpriseDirectoryMember> = mutableMapOf()
        var listingFails: Boolean = false
        var lookupFails: Boolean = false
        var lookupThrows: Boolean = false
        var listingGate: CompletableDeferred<Unit>? = null
        var listingCalls: Int = 0
        var lookupCalls: Int = 0

        override suspend fun fetchVisibleGroups(hubUrl: String, deviceId: String, department: String?): FlashResult<List<EnterpriseDirectoryGroup>> =
            FlashResult.Success(emptyList())

        override suspend fun fetchDepartmentMembers(hubUrl: String, departmentId: String): FlashResult<List<EnterpriseDirectoryMember>> {
            listingCalls++
            listingGate?.await()
            return if (listingFails) FlashResult.Failure(FlashError.NetworkUnavailable("503")) else FlashResult.Success(listing.toList())
        }

        override suspend fun fetchDepartments(hubUrl: String): FlashResult<List<EnterpriseDepartment>> = FlashResult.Success(emptyList())
        override suspend fun requestJoin(hubUrl: String, groupId: String, message: String?) = throw UnsupportedOperationException()
        override suspend fun fetchJoinRequests(hubUrl: String, groupId: String?): FlashResult<List<EnterpriseJoinRequest>> =
            FlashResult.Success(emptyList())
        override suspend fun decideJoinRequest(hubUrl: String, requestId: String, approve: Boolean, reason: String?) =
            throw UnsupportedOperationException()
        override suspend fun fetchPeople(hubUrl: String, cursor: String?, limit: Int, q: String?, departmentId: String?) =
            FlashResult.Success(PeoplePage(emptyList(), null))

        override suspend fun lookupPerson(hubUrl: String, deviceId: String): FlashResult<EnterpriseDirectoryMember?> {
            lookupCalls++
            if (lookupThrows) throw IllegalStateException("socket reset")
            if (lookupFails) return FlashResult.Failure(FlashError.NetworkUnavailable("timeout"))
            return FlashResult.Success(people[deviceId])
        }
    }

    private fun member(id: String, dept: String = "dept-a") = EnterpriseDirectoryMember(id, id, dept)

    @Test
    fun failedReadAfterAnEarlierSuccessIsUnavailableNotUnknown() = runTest {
        var now = 1_000_000L
        val api = FlakyDirectory().apply { listing += member("alice") }
        val dir = HubPeerDirectory(api, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        assertEquals(HubPeerStanding.MEMBER, dir.standing("alice"))

        // The hub's REST routes now fail while the relay still delivers a new colleague's frame.
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1
        api.listingFails = true
        api.lookupFails = true
        assertEquals(HubPeerStanding.UNAVAILABLE, dir.standing("carol"))
        // A stale but known member is still recognised while the hub is unhappy.
        assertEquals(HubPeerStanding.MEMBER, dir.standing("alice"))
    }

    @Test
    fun aThrowingLookupIsUnavailable() = runTest {
        val api = FlakyDirectory().apply { lookupThrows = true }
        val dir = HubPeerDirectory(api, { "https://hub.example" }, clock = { 0L }, departmentId = { "dept-a" })
        assertEquals(HubPeerStanding.UNAVAILABLE, dir.standing("carol"))
    }

    @Test
    fun aConfirmedMissIsUnknownAndARecoveredHubThenFindsTheColleague() = runTest {
        var now = 1_000_000L
        val api = FlakyDirectory().apply { lookupFails = true }
        val dir = HubPeerDirectory(api, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        assertEquals(HubPeerStanding.UNAVAILABLE, dir.standing("carol"))

        now += HubPeerDirectory.DEFAULT_MIN_PEER_REFRESH_MS
        api.lookupFails = false
        assertEquals(HubPeerStanding.UNKNOWN, dir.standing("carol"), "the hub answered: not a member")

        now += HubPeerDirectory.DEFAULT_MIN_PEER_REFRESH_MS
        api.people["carol"] = member("carol", "dept-b")
        assertEquals(HubPeerStanding.MEMBER, dir.standing("carol"))
    }

    // F-04 (review 2026-12-17): ids come from other devices; stamps that no longer throttle anything are dropped.
    @Test
    fun perIdStampsAreDroppedOnceTheyNoLongerThrottle() = runTest {
        var now = 1_000_000L
        val api = FlakyDirectory()
        val dir = HubPeerDirectory(api, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        repeat(50) { assertEquals(HubPeerStanding.UNKNOWN, dir.standing("stranger-$it")) }
        assertEquals(50, dir.trackedIdsForTesting())

        now += HubPeerDirectory.DEFAULT_MIN_PEER_REFRESH_MS + 1
        dir.standing("one-more")
        assertEquals(1, dir.trackedIdsForTesting(), "only the id read in this window is still tracked")
    }

    @Test
    fun aBurstFromOneUnknownIdCostsOneSingleIdRequest() = runTest {
        val api = FlakyDirectory()
        val dir = HubPeerDirectory(api, { "https://hub.example" }, clock = { 5_000L }, departmentId = { "dept-a" })
        repeat(20) { assertEquals(HubPeerStanding.UNKNOWN, dir.standing("ghost")) }
        assertEquals(1, api.lookupCalls)

        api.lookupFails = true
        repeat(20) { assertEquals(HubPeerStanding.UNAVAILABLE, dir.standing("ghost-2")) }
        assertEquals(2, api.lookupCalls, "a failed attempt is throttled too")
    }

    @Test
    fun withoutTheSingleIdRouteAFailedListingIsUnavailable() = runTest {
        var now = 1_000_000L
        val plain = object : HubDirectoryApi {
            var fail = false
            override suspend fun fetchVisibleGroups(hubUrl: String, deviceId: String, department: String?): FlashResult<List<EnterpriseDirectoryGroup>> =
                FlashResult.Success(emptyList())
            override suspend fun fetchDepartmentMembers(hubUrl: String, departmentId: String): FlashResult<List<EnterpriseDirectoryMember>> =
                if (fail) FlashResult.Failure(FlashError.NetworkUnavailable("503")) else FlashResult.Success(listOf(member("alice")))
            override suspend fun fetchDepartments(hubUrl: String): FlashResult<List<EnterpriseDepartment>> = FlashResult.Success(emptyList())
            override suspend fun requestJoin(hubUrl: String, groupId: String, message: String?) = throw UnsupportedOperationException()
            override suspend fun fetchJoinRequests(hubUrl: String, groupId: String?): FlashResult<List<EnterpriseJoinRequest>> =
                FlashResult.Success(emptyList())
            override suspend fun decideJoinRequest(hubUrl: String, requestId: String, approve: Boolean, reason: String?) =
                throw UnsupportedOperationException()
        }
        val dir = HubPeerDirectory(plain, { "https://hub.example" }, clock = { now }, departmentId = { "dept-a" })
        assertEquals(HubPeerStanding.UNKNOWN, dir.standing("ghost"))
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1
        plain.fail = true
        assertEquals(HubPeerStanding.UNAVAILABLE, dir.standing("ghost"))
    }

    @Test
    fun aSlowListingHoldsNoLockAndConcurrentCallersShareIt() = runTest {
        val api = FlakyDirectory().apply {
            listing += member("alice")
            listingGate = CompletableDeferred()
        }
        val dir = HubPeerDirectory(api, { "https://hub.example" }, clock = { 1_000L }, departmentId = { "dept-a" })
        val first = async { dir.standing("alice") }
        val second = async { dir.standing("alice") }
        testScheduler.runCurrent()
        // The listing is suspended inside the network call: the cache is still usable.
        withTimeout(1_000L) { assertFalse(dir.isCached("alice")) }
        api.listingGate!!.complete(Unit)
        assertEquals(HubPeerStanding.MEMBER, first.await())
        assertEquals(HubPeerStanding.MEMBER, second.await())
        assertEquals(1, api.listingCalls, "single-flight listing")
        assertTrue(dir.isCached("alice"))
    }

    @Test
    fun invalidateDuringAReadDiscardsItsRows() = runTest {
        val api = FlakyDirectory().apply {
            listing += member("alice")
            listingGate = CompletableDeferred()
        }
        val dir = HubPeerDirectory(api, { "https://hub.example" }, clock = { 1_000L }, departmentId = { "dept-a" })
        val pending = async { dir.standing("alice") }
        testScheduler.runCurrent()
        dir.invalidate()
        api.listingGate!!.complete(Unit)
        pending.await()
        assertFalse(dir.isCached("alice"), "rows read before the unenrol must not survive it")
    }
}
