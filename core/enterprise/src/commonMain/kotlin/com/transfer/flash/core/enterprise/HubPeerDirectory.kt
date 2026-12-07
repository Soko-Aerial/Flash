@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.SystemTimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

    /** The member entry for [deviceId], reading the directory when the cache is stale or does not know the id. */
    public suspend fun lookup(deviceId: String): EnterpriseDirectoryMember? = lock.withLock {
        val now = clock()
        val fresh = loadedAtMs != Long.MIN_VALUE && now - loadedAtMs < ttlMs
        members[deviceId]?.let { if (fresh) return@withLock it }
        refreshLocked(now)
        members[deviceId]?.let { return@withLock it }
        // Plan A2 §3.6: the listing may not contain this id (another department, or a hidden
        // department's member). Resolve it through the single lookup by known id and cache the hit,
        // so a cross-department sender becomes MEMBER without another listing fetch.
        lookupByKnownIdLocked(deviceId)
    }

    /** True when the directory lists [deviceId]; see [HubPeerStanding]. */
    public suspend fun standing(deviceId: String): HubPeerStanding {
        val found = lookup(deviceId)
        if (found != null) return HubPeerStanding.MEMBER
        return if (loadedAtMs == Long.MIN_VALUE) HubPeerStanding.UNAVAILABLE else HubPeerStanding.UNKNOWN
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
    }

    private suspend fun refreshLocked(now: Long) {
        if (lastAttemptMs != Long.MIN_VALUE && now - lastAttemptMs < minRefreshMs) return
        lastAttemptMs = now
        val url = hubUrl() ?: return
        val dept = departmentId?.invoke()?.trim()
        if (dept != null && dept.isEmpty()) {
            refreshFromPeopleLocked(url, now)
            return
        }
        val result = directory.fetchDepartmentMembers(url, dept.orEmpty())
        if (result is FlashResult.Success) {
            members = result.value.associateBy { it.deviceId }
            loadedAtMs = now
        } else if (dept == null) {
            refreshFromPeopleLocked(url, now)
        }
    }

    private suspend fun refreshFromPeopleLocked(url: String, now: Long) {
        val privacy = directory as? DirectoryPrivacyApi ?: return
        val result = privacy.fetchPeople(url, limit = 500)
        if (result is FlashResult.Success && !result.value.hubTooOld) {
            members = result.value.people.associateBy { it.deviceId }
            loadedAtMs = now
        }
    }

    /**
     * Single lookup by known id (caller already holds the lock). A hit is cached alongside
     * the listing rows; a miss/404 changes nothing (stays UNKNOWN or UNAVAILABLE).
     */
    private suspend fun lookupByKnownIdLocked(deviceId: String): EnterpriseDirectoryMember? {
        val now = clock()
        val lastMiss = lastPeerMissMs[deviceId]
        if (lastMiss != null && now - lastMiss in 0 until minPeerRefreshMs) return null
        val privacy = directory as? DirectoryPrivacyApi ?: return null
        val url = hubUrl() ?: return null
        val result = privacy.lookupPerson(url, deviceId)
        val hit = (result as? FlashResult.Success)?.value
        if (hit != null) {
            lastPeerRefreshMs = lastPeerRefreshMs + (deviceId to clock())
            lastPeerMissMs = lastPeerMissMs - deviceId
            members = members + (deviceId to hit)
            return hit
        }
        return null
    }

    public companion object {
        public const val DEFAULT_TTL_MS: Long = 10L * 60L * 1000L
        public const val DEFAULT_MIN_REFRESH_MS: Long = 30L * 1000L
        public const val DEFAULT_MIN_PEER_REFRESH_MS: Long = 10L * 1000L
    }
}
