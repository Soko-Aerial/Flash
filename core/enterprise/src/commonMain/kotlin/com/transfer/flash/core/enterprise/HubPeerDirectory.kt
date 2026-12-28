@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.SystemTimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the device may conclude about a hub-stamped sender id. */
@FlashInternalApi
public enum class HubPeerStanding {
    /** The authenticated directory lists this device. */
    MEMBER,

    /** The directory was read and does NOT list this device. */
    UNKNOWN,

    /** The directory could not be read (offline, signed out); no conclusion is possible yet. */
    UNAVAILABLE,
}

/**
 * A short-lived cache of the organisation's authenticated member directory (CLI-14, CLI-05).
 *
 * The hub stamps every delivered message with the sender's authenticated device id, but that alone does not make the
 * sender someone this device wants messages from: a hub-only 1:1 message is accepted only from a device the directory
 * lists (or one the user paired with, which the caller checks first). The same cache supplies the sender's certified
 * key and sealing key.
 *
 * A miss triggers one refresh (at most one per [minRefreshMs]), so a new colleague is recognised promptly without a
 * hub round trip per message; an unavailable directory yields [HubPeerStanding.UNAVAILABLE], never a guess.
 */
@FlashInternalApi
public class HubPeerDirectory(
    private val directory: HubDirectoryApi,
    private val hubUrl: () -> String?,
    private val clock: () -> Long = { SystemTimeSource.nowMs() },
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val minRefreshMs: Long = DEFAULT_MIN_REFRESH_MS,
    private val departmentId: (() -> String?)? = null,
    private val minPeerRefreshMs: Long = DEFAULT_MIN_PEER_REFRESH_MS,
) {
    private val lock = Mutex()
    private var members: Map<String, EnterpriseDirectoryMember> = emptyMap()
    private var loadedAtMs: Long = Long.MIN_VALUE
    private var lastAttemptMs: Long = Long.MIN_VALUE
    private var lastPeerRefreshMs: Map<String, Long> = emptyMap()
    private var lastPeerMissMs: Map<String, Long> = emptyMap()
    private var groupMembers: Map<String, Pair<EnterpriseDirectoryMember, Long>> = emptyMap()
    private var lastGroupPeerRefreshMs: Map<String, Long> = emptyMap()
    private var lastPeerLookupMs: Map<String, Long> = emptyMap()
    private var lastListingOk: Boolean = false
    private var listingInFlight: CompletableDeferred<Boolean>? = null
    private var generation: Long = 0L
    private var lastPruneMs: Long = Long.MIN_VALUE

    /**
     * F-04: the per-id maps are keyed by ids other devices supply, so they are bounded. A throttle stamp older than its
     * window no longer throttles anything, and a group-member entry older than [ttlMs] is never served, so both are
     * dropped (at most once per [minPeerRefreshMs]); past [MAX_TRACKED_IDS] the oldest entries go. Caller holds [lock].
     */
    private fun pruneLocked(now: Long) {
        val overCap = lastPeerRefreshMs.size > MAX_TRACKED_IDS || lastPeerMissMs.size > MAX_TRACKED_IDS ||
            groupMembers.size > MAX_TRACKED_IDS || lastGroupPeerRefreshMs.size > MAX_TRACKED_IDS ||
            lastPeerLookupMs.size > MAX_TRACKED_IDS
        if (!overCap && lastPruneMs != Long.MIN_VALUE && now - lastPruneMs in 0 until minPeerRefreshMs) return
        lastPruneMs = now
        val window = maxOf(minPeerRefreshMs, 1L)
        fun Map<String, Long>.fresh(): Map<String, Long> =
            filterValues { now - it in 0 until window }.newest(MAX_TRACKED_IDS) { it }
        lastPeerRefreshMs = lastPeerRefreshMs.fresh()
        lastPeerMissMs = lastPeerMissMs.fresh()
        lastGroupPeerRefreshMs = lastGroupPeerRefreshMs.fresh()
        lastPeerLookupMs = lastPeerLookupMs.fresh()
        groupMembers = groupMembers.filterValues { (_, at) -> now - at in 0 until ttlMs }.newest(MAX_TRACKED_IDS) { it.second }
    }

    internal suspend fun trackedIdsForTesting(): Int = lock.withLock {
        maxOf(lastPeerRefreshMs.size, lastPeerMissMs.size, groupMembers.size, lastGroupPeerRefreshMs.size, lastPeerLookupMs.size)
    }

    private inline fun <V> Map<String, V>.newest(limit: Int, crossinline stamp: (V) -> Long): Map<String, V> =
        if (size <= limit) this else entries.sortedByDescending { stamp(it.value) }.take(limit).associate { it.key to it.value }

    /** The member entry for [deviceId], reading the directory when the cache is stale or does not know the id. */
    public suspend fun lookup(deviceId: String): EnterpriseDirectoryMember? =
        (resolve(deviceId) as? Resolution.Found)?.member

    /**
     * What the directory says about [deviceId]; see [HubPeerStanding].
     *
     * [HubPeerStanding.UNKNOWN] is returned only when a read in this attempt (or a recent confirmed miss) showed the
     * device is absent. A failed, skipped or still-running read gives [HubPeerStanding.UNAVAILABLE], so a transient hub
     * error never turns a colleague's message into a rejection (F-01).
     */
    public suspend fun standing(deviceId: String): HubPeerStanding = when (resolve(deviceId)) {
        is Resolution.Found -> HubPeerStanding.MEMBER
        Resolution.Absent -> HubPeerStanding.UNKNOWN
        Resolution.Unavailable -> HubPeerStanding.UNAVAILABLE
    }

    private sealed interface Resolution {
        data class Found(val member: EnterpriseDirectoryMember) : Resolution
        data object Absent : Resolution
        data object Unavailable : Resolution
    }

    /** Never holds [lock] across network I/O (F-02). */
    private suspend fun resolve(deviceId: String): Resolution {
        lock.withLock {
            val now = clock()
            val fresh = loadedAtMs != Long.MIN_VALUE && now - loadedAtMs < ttlMs
            members[deviceId]?.let { if (fresh) return Resolution.Found(it) }
        }
        val listingUsable = refreshListing()
        lock.withLock { members[deviceId]?.let { return Resolution.Found(it) } }
        // Plan A2 §3.6: the listing may not contain this id (another department, or a hidden
        // department's member). Resolve it through the single lookup by known id and cache the hit,
        // so a cross-department sender becomes MEMBER without another listing fetch.
        val privacy = directory as? DirectoryPrivacyApi
            ?: return if (listingUsable) Resolution.Absent else Resolution.Unavailable
        return lookupByKnownId(privacy, deviceId)
    }

    /** True when the directory currently holds a cached row for [deviceId]. */
    public suspend fun isCached(deviceId: String): Boolean = lock.withLock { deviceId in members }

    /**
     * Targeted refresh for a single [deviceId] (D1), bypassing the global [ttlMs] cache while enforcing a per-id
     * minimum interval ([minPeerRefreshMs]) so loops or repeated failures cannot hammer the Hub.
     *
     * Never calls [lookup] and never holds [lock] across network I/O. Replaces or removes only [deviceId]'s cached
     * row (never the whole cache). On lookup failure (including non-cancellation exceptions), keeps the existing
     * cached row and returns it without throwing. On a confirmed null result (peer removed or hidden), removes only
     * [deviceId] from the cache so [standing] reports [HubPeerStanding.UNKNOWN].
     */
    public suspend fun refresh(deviceId: String): EnterpriseDirectoryMember? {
        if (deviceId.isBlank()) return null
        val url: String
        val existing: EnterpriseDirectoryMember?
        lock.withLock {
            existing = members[deviceId]
            val now = clock()
            val last = lastPeerRefreshMs[deviceId]
            if (last != null && now - last in 0 until minPeerRefreshMs) {
                return existing
            }
            val currentUrl = hubUrl() ?: return existing
            pruneLocked(now)
            lastPeerRefreshMs = lastPeerRefreshMs + (deviceId to now)
            url = currentUrl
        }

        val privacy = directory as? DirectoryPrivacyApi
        if (privacy == null) {
            return refreshViaDepartmentListing(url, deviceId, existing)
        }

        val result = try {
            privacy.lookupPerson(url, deviceId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return existing
        }

        return when (result) {
            is FlashResult.Success -> {
                val hit = result.value
                lock.withLock {
                    val updatedAt = clock()
                    if (hit != null) {
                        members = members + (deviceId to hit)
                        lastPeerMissMs = lastPeerMissMs - deviceId
                    } else {
                        members = members - deviceId
                        lastPeerMissMs = lastPeerMissMs + (deviceId to updatedAt)
                    }
                    if (loadedAtMs == Long.MIN_VALUE) loadedAtMs = updatedAt
                    hit
                }
            }
            is FlashResult.Failure -> existing
        }
    }

    private suspend fun refreshViaDepartmentListing(
        url: String,
        deviceId: String,
        existing: EnterpriseDirectoryMember?,
    ): EnterpriseDirectoryMember? {
        val dept = departmentId?.invoke()?.trim()
        if (dept != null && dept.isEmpty()) return existing
        val result = try {
            directory.fetchDepartmentMembers(url, dept.orEmpty())
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return existing
        }
        if (result !is FlashResult.Success) return existing
        val hit = result.value.firstOrNull { it.deviceId == deviceId }
        return lock.withLock {
            val updatedAt = clock()
            if (hit != null) {
                members = members + (deviceId to hit)
                lastPeerMissMs = lastPeerMissMs - deviceId
            } else {
                members = members - deviceId
                lastPeerMissMs = lastPeerMissMs + (deviceId to updatedAt)
            }
            if (loadedAtMs == Long.MIN_VALUE) loadedAtMs = updatedAt
            hit
        }
    }

    /**
     * Group-aware member lookup for hub-linked groups (Q2b, ERROR-1096).
     *
     * Resolves via `GET /api/v1/directory/members?deviceId=<deviceId>` (or `?groupId=<groupId>`) so a member
     * in a hidden, closed department who shares a hub-linked group still resolves their sealing and identity
     * keys. Cached separately from [members] so 1:1 [standing] and [lookup] stay closed for hidden departments.
     */
    public suspend fun lookupGroupMember(groupId: String, deviceId: String): EnterpriseDirectoryMember? {
        if (deviceId.isBlank()) return null
        lock.withLock {
            val now = clock()
            val freshDirect = loadedAtMs != Long.MIN_VALUE && now - loadedAtMs < ttlMs
            if (freshDirect) {
                members[deviceId]?.let { if (it.sealingPublicKey != null) return it }
            }
            groupMembers[deviceId]?.let { (cached, cachedAt) ->
                if (now - cachedAt < ttlMs) return cached
            }
        }
        return refreshGroupMember(groupId, deviceId)
    }

    /**
     * Targeted refresh for a group member's sealing/identity key record via `/api/v1/directory/members?deviceId=`
     * (falling back to `?groupId=` when [groupId] is non-blank), enforcing the per-id [minPeerRefreshMs] interval.
     * Never writes to [members] so 1:1 [standing] stays isolated.
     */
    public suspend fun refreshGroupMember(groupId: String, deviceId: String): EnterpriseDirectoryMember? {
        if (deviceId.isBlank()) return null
        val url: String
        val existing: EnterpriseDirectoryMember?
        lock.withLock {
            existing = groupMembers[deviceId]?.first ?: members[deviceId]
            val now = clock()
            val last = lastGroupPeerRefreshMs[deviceId]
            if (last != null && now - last in 0 until minPeerRefreshMs) {
                return existing
            }
            val currentUrl = hubUrl() ?: return existing
            pruneLocked(now)
            lastGroupPeerRefreshMs = lastGroupPeerRefreshMs + (deviceId to now)
            url = currentUrl
        }

        val byDeviceResult = try {
            directory.lookupGroupMember(url, deviceId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return existing
        }

        when (byDeviceResult) {
            is FlashResult.Success -> {
                val hit = byDeviceResult.value
                if (hit != null) {
                    return lock.withLock {
                        groupMembers = groupMembers + (deviceId to (hit to clock()))
                        hit
                    }
                }
            }
            is FlashResult.Failure -> return existing
        }

        if (groupId.isNotBlank()) {
            val byGroupResult = try {
                directory.fetchGroupMembers(url, groupId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                return existing
            }
            when (byGroupResult) {
                is FlashResult.Success -> {
                    val list = byGroupResult.value
                    return lock.withLock {
                        val now = clock()
                        if (list.isNotEmpty()) {
                            val updated = LinkedHashMap(groupMembers)
                            for (m in list) {
                                updated[m.deviceId] = m to now
                            }
                            if (list.none { it.deviceId == deviceId }) {
                                updated.remove(deviceId)
                            }
                            groupMembers = updated
                            list.firstOrNull { it.deviceId == deviceId }
                        } else {
                            groupMembers = groupMembers - deviceId
                            null
                        }
                    }
                }
                is FlashResult.Failure -> return existing
            }
        }

        return lock.withLock {
            groupMembers = groupMembers - deviceId
            null
        }
    }

    /** Drops the cache (after enrol, unenrol or a revocation) so the next lookup reads the directory again. */
    public suspend fun invalidate(): Unit = lock.withLock {
        members = emptyMap()
        loadedAtMs = Long.MIN_VALUE
        lastAttemptMs = Long.MIN_VALUE
        lastPeerRefreshMs = emptyMap()
        lastPeerMissMs = emptyMap()
        groupMembers = emptyMap()
        lastGroupPeerRefreshMs = emptyMap()
        lastPeerLookupMs = emptyMap()
        lastListingOk = false
        listingInFlight = null
        generation++
    }

    /**
     * Reads the listing when [minRefreshMs] allows, single-flight: a caller that finds a read running waits for it
     * instead of issuing another. Returns true when the cache now reflects a successful, unexpired read.
     */
    private suspend fun refreshListing(): Boolean {
        var running: CompletableDeferred<Boolean>? = null
        val own: CompletableDeferred<Boolean>
        val url: String
        val dept: String?
        val gen: Long
        val startedAt: Long
        lock.withLock {
            running = listingInFlight
            if (running == null) {
                val now = clock()
                if (lastAttemptMs != Long.MIN_VALUE && now - lastAttemptMs < minRefreshMs) {
                    return lastListingOk && loadedAtMs != Long.MIN_VALUE && now - loadedAtMs < ttlMs
                }
                lastAttemptMs = now
                val currentUrl = hubUrl()
                if (currentUrl == null) {
                    lastListingOk = false
                    return false
                }
                url = currentUrl
                dept = departmentId?.invoke()?.trim()
                gen = generation
                startedAt = now
                own = CompletableDeferred<Boolean>().also { listingInFlight = it }
            } else {
                url = ""
                dept = null
                gen = 0L
                startedAt = 0L
                own = CompletableDeferred()
            }
        }
        running?.let { return it.await() }

        var ok = false
        try {
            val rows = fetchListing(url, dept)
            ok = lock.withLock {
                if (generation != gen) return@withLock false
                if (rows != null) {
                    members = rows
                    loadedAtMs = startedAt
                }
                lastListingOk = rows != null
                rows != null
            }
        } finally {
            withContext(NonCancellable) {
                lock.withLock { if (listingInFlight === own) listingInFlight = null }
                own.complete(ok)
            }
        }
        return ok
    }

    /** The listing rows, or null when the read failed. */
    private suspend fun fetchListing(url: String, dept: String?): Map<String, EnterpriseDirectoryMember>? = try {
        if (dept != null && dept.isEmpty()) {
            fetchPeopleListing(url)
        } else {
            when (val result = directory.fetchDepartmentMembers(url, dept.orEmpty())) {
                is FlashResult.Success -> result.value.associateBy { it.deviceId }
                is FlashResult.Failure -> if (dept == null) fetchPeopleListing(url) else null
            }
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }

    private suspend fun fetchPeopleListing(url: String): Map<String, EnterpriseDirectoryMember>? {
        val privacy = directory as? DirectoryPrivacyApi ?: return null
        val result = privacy.fetchPeople(url, limit = 500)
        return if (result is FlashResult.Success && !result.value.hubTooOld) {
            result.value.people.associateBy { it.deviceId }
        } else {
            null
        }
    }

    /**
     * Single lookup by known id. A hit is cached alongside the listing rows; a confirmed miss is remembered for
     * [minPeerRefreshMs] (F-03), and so is an attempt, so a burst of frames from one id costs one request. A failed
     * read is [Resolution.Unavailable], never [Resolution.Absent] (F-01).
     */
    private suspend fun lookupByKnownId(privacy: DirectoryPrivacyApi, deviceId: String): Resolution {
        val url: String
        val gen: Long
        lock.withLock {
            val now = clock()
            val lastMiss = lastPeerMissMs[deviceId]
            if (lastMiss != null && now - lastMiss in 0 until minPeerRefreshMs) return Resolution.Absent
            val lastLookup = lastPeerLookupMs[deviceId]
            if (lastLookup != null && now - lastLookup in 0 until minPeerRefreshMs) return Resolution.Unavailable
            url = hubUrl() ?: return Resolution.Unavailable
            pruneLocked(now)
            lastPeerLookupMs = lastPeerLookupMs + (deviceId to now)
            gen = generation
        }
        val result = try {
            privacy.lookupPerson(url, deviceId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return Resolution.Unavailable
        }
        if (result !is FlashResult.Success) return Resolution.Unavailable
        val hit = result.value
        return lock.withLock {
            if (generation != gen) return@withLock Resolution.Unavailable
            val now = clock()
            if (hit != null) {
                lastPeerRefreshMs = lastPeerRefreshMs + (deviceId to now)
                lastPeerMissMs = lastPeerMissMs - deviceId
                lastPeerLookupMs = lastPeerLookupMs - deviceId
                members = members + (deviceId to hit)
                Resolution.Found(hit)
            } else {
                lastPeerMissMs = lastPeerMissMs + (deviceId to now)
                Resolution.Absent
            }
        }
    }

    public companion object {
        /** F-04: the most ids any one per-id map keeps. */
        internal const val MAX_TRACKED_IDS: Int = 4_096
        public const val DEFAULT_TTL_MS: Long = 10L * 60L * 1000L
        public const val DEFAULT_MIN_REFRESH_MS: Long = 30L * 1000L
        public const val DEFAULT_MIN_PEER_REFRESH_MS: Long = 10L * 1000L
    }
}
