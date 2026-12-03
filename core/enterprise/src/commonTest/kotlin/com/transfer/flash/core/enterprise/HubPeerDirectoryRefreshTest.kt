@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 2 D1 unit tests for [HubPeerDirectory.refresh]:
 * - targeted single-id replacement (does not wipe other cached entries, bypasses 10m TTL)
 * - per-id minimum interval (10s default) and independent per-peer tracking
 * - negative clock delta allows refresh
 * - failure / exception retains old cached row without throwing (CancellationException rethrown)
 * - null (removed/hidden peer) removes only that peer's cached row -> standing UNKNOWN
 * - 50-coroutine lookup + refresh concurrency with no deadlock
 */
class HubPeerDirectoryRefreshTest {

    private class ScriptedPrivacyApi(
        private val deptMembers: MutableList<EnterpriseDirectoryMember> = mutableListOf(),
        private val people: MutableMap<String, EnterpriseDirectoryMember?> = mutableMapOf(),
    ) : HubDirectoryApi, DirectoryPrivacyApi {
        private val statsLock = Mutex()
        var departmentCalls: Int = 0
        var lookupPersonCalls: Int = 0
        val lookupCallsById: MutableMap<String, Int> = mutableMapOf()
        var nextLookupResult: ((String) -> FlashResult<EnterpriseDirectoryMember?>)? = null
        var onLookupPerson: (suspend (String) -> Unit)? = null
        var yieldDuringLookup: Boolean = false

        override suspend fun fetchVisibleGroups(
            hubUrl: String,
            deviceId: String,
            department: String?,
        ): FlashResult<List<EnterpriseDirectoryGroup>> = FlashResult.Success(emptyList())

        override suspend fun fetchDepartmentMembers(
            hubUrl: String,
            departmentId: String,
        ): FlashResult<List<EnterpriseDirectoryMember>> {
            val rows = statsLock.withLock {
                departmentCalls++
                deptMembers.filter { it.department == departmentId }
            }
            if (yieldDuringLookup) yield()
            return FlashResult.Success(rows)
        }

        override suspend fun fetchDepartments(hubUrl: String): FlashResult<List<EnterpriseDepartment>> =
            FlashResult.Success(emptyList())

        override suspend fun requestJoin(
            hubUrl: String,
            groupId: String,
            message: String?,
        ): FlashResult<EnterpriseJoinResult> =
            FlashResult.Success(EnterpriseJoinResult(EnterpriseJoinStatus.PENDING, groupId))

        override suspend fun fetchJoinRequests(
            hubUrl: String,
            groupId: String?,
        ): FlashResult<List<EnterpriseJoinRequest>> = FlashResult.Success(emptyList())

        override suspend fun decideJoinRequest(
            hubUrl: String,
            requestId: String,
            approve: Boolean,
            reason: String?,
        ): FlashResult<EnterpriseJoinResult> =
            FlashResult.Success(EnterpriseJoinResult(EnterpriseJoinStatus.JOINED, requestId))

        override suspend fun fetchPeople(
            hubUrl: String,
            cursor: String?,
            limit: Int,
            q: String?,
            departmentId: String?,
        ): FlashResult<PeoplePage> {
            val rows = statsLock.withLock { people.values.filterNotNull() }
            return FlashResult.Success(PeoplePage(rows, nextCursor = null))
        }

        override suspend fun lookupPerson(
            hubUrl: String,
            deviceId: String,
        ): FlashResult<EnterpriseDirectoryMember?> {
            val (override, snapshot, callback) = statsLock.withLock {
                lookupPersonCalls++
                lookupCallsById[deviceId] = (lookupCallsById[deviceId] ?: 0) + 1
                Triple(nextLookupResult, people[deviceId], onLookupPerson)
            }
            if (yieldDuringLookup) yield()
            callback?.invoke(deviceId)
            override?.let { return it(deviceId) }
            return FlashResult.Success(snapshot)
        }
    }

    private fun member(id: String, dept: String, key: String = "key-$id-1"): EnterpriseDirectoryMember =
        EnterpriseDirectoryMember(
            deviceId = id,
            friendlyName = id,
            department = dept,
            sealingPublicKey = key,
        )

    @Test
    fun refreshReplacesOnlyTargetIdWithinTtlWithoutWipingOtherCachedPeers() = kotlinx.coroutines.test.runTest {
        var now = 1_000_000L
        val alice = member("alice", "dept-a", "k-alice-1")
        val bob = member("bob", "dept-b", "k-bob-1")
        val api = ScriptedPrivacyApi(
            deptMembers = mutableListOf(alice),
            people = mutableMapOf("alice" to alice, "bob" to bob),
        )
        val dir = HubPeerDirectory(
            directory = api,
            hubUrl = { "https://hub.example" },
            clock = { now },
            departmentId = { "dept-a" },
        )

        assertEquals("k-alice-1", dir.lookup("alice")?.sealingPublicKey)
        assertEquals("k-bob-1", dir.lookup("bob")?.sealingPublicKey)
        assertEquals(1, api.departmentCalls)
        assertEquals(1, api.lookupPersonCalls)

        // Advance only 1 minute (< 10 minute global TTL) and rotate both peers on the server.
        now += 60_000L
        api.people["bob"] = member("bob", "dept-c", "k-bob-2")
        val updatedAlice = member("alice", "dept-a", "k-alice-2")
        api.deptMembers[0] = updatedAlice
        api.people["alice"] = updatedAlice

        // Refreshing bob must replace bob's row while keeping alice's existing cached row untouched.
        val refreshedBob = dir.refresh("bob")
        assertNotNull(refreshedBob)
        assertEquals("k-bob-2", refreshedBob.sealingPublicKey)
        assertEquals("dept-c", refreshedBob.department)
        assertEquals("k-bob-2", dir.lookup("bob")?.sealingPublicKey)
        assertEquals("k-alice-1", dir.lookup("alice")?.sealingPublicKey, "other cached rows must not be wiped")
        assertEquals(1, api.departmentCalls, "refresh must not trigger a listing refresh")
        assertEquals(2, api.lookupPersonCalls)
    }

    @Test
    fun refreshEnforcesPerIdIntervalAndAllowsOtherIdsAndNegativeClockDelta() = kotlinx.coroutines.test.runTest {
        var now = 5_000_000L
        val bob1 = member("bob", "dept-b", "k-bob-1")
        val carol1 = member("carol", "dept-b", "k-carol-1")
        val api = ScriptedPrivacyApi(
            people = mutableMapOf("bob" to bob1, "carol" to carol1),
        )
        val dir = HubPeerDirectory(
            directory = api,
            hubUrl = { "https://hub.example" },
            clock = { now },
            departmentId = { "dept-a" },
            minPeerRefreshMs = 10_000L,
        )

        // Warm cache via refresh for bob, then issue 100 rapid refreshes within 10s -> at most 1 lookupPerson call.
        assertEquals("k-bob-1", dir.refresh("bob")?.sealingPublicKey)
        api.people["bob"] = member("bob", "dept-b", "k-bob-2")
        repeat(99) {
            now += 50L
            assertEquals("k-bob-1", dir.refresh("bob")?.sealingPublicKey)
        }
        assertEquals(1, api.lookupCallsById["bob"])

        // Different id (carol) has its own independent interval.
        assertEquals("k-carol-1", dir.refresh("carol")?.sealingPublicKey)
        assertEquals(1, api.lookupCallsById["carol"])

        // Once 10s elapses for bob, the next refresh fetches k-bob-2.
        now = 5_010_000L
        assertEquals("k-bob-2", dir.refresh("bob")?.sealingPublicKey)
        assertEquals(2, api.lookupCallsById["bob"])

        // Negative clock delta (clock jumped backwards) must allow refresh instead of wedging the interval.
        api.people["bob"] = member("bob", "dept-b", "k-bob-3")
        now -= 60_000L
        assertEquals("k-bob-3", dir.refresh("bob")?.sealingPublicKey)
        assertEquals(3, api.lookupCallsById["bob"])
    }

    @Test
    fun refreshFailureAndExceptionKeepOldRowWithoutThrowingAndRetryNextInterval() = kotlinx.coroutines.test.runTest {
        var now = 1_000_000L
        val alice = member("alice", "dept-a", "k-alice-1")
        val bob = member("bob", "dept-b", "k-bob-1")
        val api = ScriptedPrivacyApi(
            deptMembers = mutableListOf(alice),
            people = mutableMapOf("alice" to alice, "bob" to bob),
        )
        val dir = HubPeerDirectory(
            directory = api,
            hubUrl = { "https://hub.example" },
            clock = { now },
            departmentId = { "dept-a" },
        )

        assertEquals(HubPeerStanding.MEMBER, dir.standing("bob"))

        // 1. FlashResult.Failure keeps old cached row and standing = MEMBER.
        now += 20_000L
        api.nextLookupResult = { FlashResult.Failure(FlashError.NetworkUnavailable("offline")) }
        val afterFailure = dir.refresh("bob")
        assertEquals("k-bob-1", afterFailure?.sealingPublicKey)
        assertEquals(HubPeerStanding.MEMBER, dir.standing("bob"))
        assertEquals("k-bob-1", dir.lookup("bob")?.sealingPublicKey)

        // 2. Runtime exception during lookupPerson keeps old row and does not throw.
        now += 20_000L
        api.nextLookupResult = { throw IllegalStateException("socket reset") }
        val afterThrow = dir.refresh("bob")
        assertEquals("k-bob-1", afterThrow?.sealingPublicKey)
        assertEquals(HubPeerStanding.MEMBER, dir.standing("bob"))

        // 3. Recovery after the interval updates to the new row.
        now += 20_000L
        api.nextLookupResult = null
        api.people["bob"] = member("bob", "dept-c", "k-bob-2")
        assertEquals("k-bob-2", dir.refresh("bob")?.sealingPublicKey)
        assertEquals("k-bob-2", dir.lookup("bob")?.sealingPublicKey)

        // 4. CancellationException must still propagate cleanly.
        now += 20_000L
        api.nextLookupResult = { throw CancellationException("cancelled") }
        assertFailsWith<CancellationException> {
            dir.refresh("bob")
        }
    }

    @Test
    fun refreshNullRemovesOnlyTargetRowSoStandingBecomesUnknown() = kotlinx.coroutines.test.runTest {
        var now = 1_000_000L
        val alice = member("alice", "dept-a", "k-alice-1")
        val bob = member("bob", "dept-b", "k-bob-1")
        val api = ScriptedPrivacyApi(
            deptMembers = mutableListOf(alice),
            people = mutableMapOf("alice" to alice, "bob" to bob),
        )
        val dir = HubPeerDirectory(
            directory = api,
            hubUrl = { "https://hub.example" },
            clock = { now },
            departmentId = { "dept-a" },
        )

        assertEquals(HubPeerStanding.MEMBER, dir.standing("alice"))
        assertEquals(HubPeerStanding.MEMBER, dir.standing("bob"))
        assertTrue(dir.isCached("bob"))

        // Peer removed (or moved to a hidden department): lookupPerson returns Success(null).
        now += 20_000L
        api.people.remove("bob")
        assertNull(dir.refresh("bob"))
        assertFalse(dir.isCached("bob"))
        assertEquals(HubPeerStanding.UNKNOWN, dir.standing("bob"))
        assertTrue(dir.isCached("alice"), "removing bob must not drop alice")
        assertEquals(HubPeerStanding.MEMBER, dir.standing("alice"))
    }

    @Test
    fun concurrentLookupAndRefreshFromFiftyCoroutinesNeverDeadlocks() = kotlinx.coroutines.test.runTest {
        val alice = member("alice", "dept-a", "k-alice-1")
        val bob = member("bob", "dept-b", "k-bob-1")
        val api = ScriptedPrivacyApi(
            deptMembers = mutableListOf(alice),
            people = mutableMapOf("alice" to alice, "bob" to bob),
        ).apply { yieldDuringLookup = true }
        val dir = HubPeerDirectory(
            directory = api,
            hubUrl = { "https://hub.example" },
            clock = { 1_000_000L },
            departmentId = { "dept-a" },
            minPeerRefreshMs = 0L,
        )

        withContext(Dispatchers.Default.limitedParallelism(8)) {
            withTimeout(5_000L) {
                coroutineScope {
                    (0 until 50).map { i ->
                        async {
                            when (i % 4) {
                                0 -> dir.refresh("bob")
                                1 -> dir.lookup("bob")
                                2 -> dir.standing("bob")
                                else -> dir.lookup("alice")
                            }
                        }
                    }.awaitAll()
                }
            }
        }
        assertEquals(HubPeerStanding.MEMBER, dir.standing("bob"))

        // Also verify refresh does NOT hold lock across lookupPerson (calling isCached inside lookupPerson succeeds).
        var observedCachedDuringRefresh = false
        api.onLookupPerson = {
            observedCachedDuringRefresh = dir.isCached("bob")
        }
        dir.refresh("bob")
        assertTrue(observedCachedDuringRefresh, "old row stays cached during in-flight refresh and lock is not held")
    }

    @Test
    fun blankIdOrMissingHubUrlAndInvalidateEdgeCases() = kotlinx.coroutines.test.runTest {
        var now = 1_000_000L
        var hubUrl: String? = null
        val bob = member("bob", "dept-b", "k-bob-1")
        val api = ScriptedPrivacyApi(people = mutableMapOf("bob" to bob))
        val dir = HubPeerDirectory(
            directory = api,
            hubUrl = { hubUrl },
            clock = { now },
            departmentId = { "dept-a" },
        )

        assertNull(dir.refresh(""))
        assertNull(dir.refresh("   "))
        assertNull(dir.refresh("bob"))
        assertEquals(0, api.lookupPersonCalls, "missing hubUrl must not consume interval or call API")

        // Now connect hubUrl at the exact same timestamp -> refresh succeeds immediately.
        hubUrl = "https://hub.example"
        assertEquals("k-bob-1", dir.refresh("bob")?.sealingPublicKey)
        assertEquals(1, api.lookupPersonCalls)

        // invalidate() clears per-id interval too, allowing immediate refresh after re-enrol.
        api.people["bob"] = member("bob", "dept-b", "k-bob-2")
        dir.invalidate()
        assertFalse(dir.isCached("bob"))
        assertEquals("k-bob-2", dir.refresh("bob")?.sealingPublicKey)
        assertEquals(2, api.lookupPersonCalls)
    }
}
