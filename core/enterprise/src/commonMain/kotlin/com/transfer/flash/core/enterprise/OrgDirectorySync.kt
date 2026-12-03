@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.hubprotocol.certs.GroupRosterStatement
import com.transfer.flash.core.hubprotocol.certs.RosterStatus
import com.transfer.flash.core.hubprotocol.rest.GroupRosterDto
import com.transfer.flash.core.persistence.db.entity.HubGroupRosterEntity
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.text.foldForSearch
import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.hubprotocol.certs.ChainStatus
import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.EcdsaVerifier
import com.transfer.flash.core.hubprotocol.certs.RevocationList
import com.transfer.flash.core.hubprotocol.rest.DepartmentSyncDto
import com.transfer.flash.core.hubprotocol.rest.DirectoryMemberSyncDto
import com.transfer.flash.core.hubprotocol.rest.DirectorySyncDto
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.persistence.db.dao.OrgDirectoryDao
import com.transfer.flash.core.persistence.db.dao.OrgMemberSummary
import com.transfer.flash.core.persistence.db.dao.toSummary
import com.transfer.flash.core.persistence.db.entity.OrgDepartmentEntity
import com.transfer.flash.core.persistence.db.entity.OrgDirectoryMemberEntity
import com.transfer.flash.core.persistence.db.entity.OrgSyncStateEntity
import com.transfer.flash.core.security.crypto.FlashFingerprint
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.random.Random

/**
 * Outcome of a directory synchronization round (Plan B, ADR-134).
 */
@FlashInternalApi
public sealed interface OrgSyncOutcome {
    public data class Success(
        val membersUpserted: Int,
        val membersRemoved: Int,
        val departmentsUpserted: Int,
        val departmentsRemoved: Int,
        val fullResync: Boolean,
        val partialFailures: Int = 0,
    ) : OrgSyncOutcome

    public data object NotEnrolled : OrgSyncOutcome
    public data object Offline : OrgSyncOutcome
    public data object HubUnsupported : OrgSyncOutcome
    public data class RateLimited(val retryAfterSeconds: Long?) : OrgSyncOutcome
    public data class HardSecurityError(val reason: String) : OrgSyncOutcome
    public data class AuthFailed(val statusCode: Int, val message: String) : OrgSyncOutcome
    public data class NetworkError(val message: String) : OrgSyncOutcome
    public data class StorageFailed(val message: String) : OrgSyncOutcome
    public data class ServerError(val statusCode: Int, val message: String) : OrgSyncOutcome
}

/**
 * Describes a verified member change observed when [OrgDirectorySync] applies a sync batch (D2d).
 * Shared by targeted peer-cache refresh (changed key fingerprint, department, status, or serial)
 * and display-name change propagation.
 */
@FlashInternalApi
public data class DirectoryMemberChange(
    public val deviceId: String,
    public val kind: Kind,
    public val displayName: String? = null,
    public val previousDisplayName: String? = null,
    public val departmentId: String? = null,
    public val previousDepartmentId: String? = null,
    public val subjectPublicKeyFingerprint: String? = null,
    public val previousKeyFingerprint: String? = null,
    public val role: String? = null,
    public val previousRole: String? = null,
    public val statementSerial: Long? = null,
    public val previousStatementSerial: Long? = null,
) {
    /** Whether the member was added, updated, or removed in the batch. */
    @FlashInternalApi
    public enum class Kind {
        ADDED,
        UPDATED,
        REMOVED,
    }

    /** True when the member's display name changed from the previously synced snapshot. */
    public val displayNameChanged: Boolean
        get() = kind == Kind.UPDATED && displayName != null && displayName != previousDisplayName

    /** True when the member moved to a different department. */
    public val departmentChanged: Boolean
        get() = kind == Kind.UPDATED && departmentId != null && departmentId != previousDepartmentId

    /** True when the member's certified identity key fingerprint changed. */
    public val keyFingerprintChanged: Boolean
        get() = kind == Kind.UPDATED && subjectPublicKeyFingerprint != null && subjectPublicKeyFingerprint != previousKeyFingerprint

    /** True when the member was added, removed, or changed role/status. */
    public val statusChanged: Boolean
        get() = kind == Kind.REMOVED || kind == Kind.ADDED || (kind == Kind.UPDATED && role != null && role != previousRole)

    /** True when the member's statement serial increased (e.g. re-enrolment with a new sealing key). */
    public val serialChanged: Boolean
        get() = kind == Kind.UPDATED && statementSerial != null && previousStatementSerial != null && statementSerial > previousStatementSerial

    /** True when [HubPeerDirectory.refresh] should be triggered for [deviceId]. */
    public val shouldRefreshPeerCache: Boolean
        get() = kind == Kind.REMOVED ||
            kind == Kind.ADDED ||
            keyFingerprintChanged ||
            departmentChanged ||
            statusChanged ||
            serialChanged
}

/**
 * Client-side synchronization engine for the offline Organization Directory snapshot (Plan B §B1.4).
 *
 * Responsibilities:
 * - Multi-page pagination and atomic staging: all pages are fetched and verified in memory before
 *   any database transaction is committed (satisfying failure atomicity).
 * - Cryptographic verification: verifies each member statement against the response's delegation chain
 *   anchored to the enrolled organisation root public key.
 * - Hard security alert: rejects the entire sync if the delegation chain root does not match the pinned
 *   enrolled root key, locking out automatic retries for 1 hour.
 * - Stale serial protection: never allows an incoming row with an older serial to overwrite a newer one.
 * - Conflict resolution (Rule 8): drops both records and logs a conflict if the same device ID presents
 *   two different public keys in the snapshot.
 * - Clock skew detection: compares server timestamp with local device clock and notifies if |skew| > 5 min,
 *   using bounded timestamp math for the snapshot lease.
 * - Concurrency & single-flight: concurrent sync requests join the active in-flight operation.
 * - Exponential backoff: 30s, 2m, 10m, 1h with ±20% jitter, respecting 429 Retry-After headers.
 */
@FlashInternalApi
public class OrgDirectorySync(
    private val directoryClient: DirectorySyncApi,
    private val orgDirectoryDao: OrgDirectoryDao,
    private val credentialsProvider: () -> EnrollmentCredentials?,
    private val verifier: EcdsaVerifier,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { SystemTimeSource.nowMs() },
    private val isOnline: () -> Boolean = { true },
    private val revocationsProvider: () -> RevocationList? = { null },
    private val onClockSkewDetected: ((skewMs: Long) -> Unit)? = null,
    private val onHardSecurityError: ((reason: String) -> Unit)? = null,
    private val onMemberChanged: (suspend (DirectoryMemberChange) -> Unit)? = null,
    private val onDisplayNameChanged: (suspend (deviceId: String, newDisplayName: String) -> Unit)? = null,
) {
    private val singleFlightMutex = Mutex()
    private var inFlightSync: Deferred<OrgSyncOutcome>? = null

    private val _isSyncing = MutableStateFlow(false)
    public val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _lastOutcome = MutableStateFlow<OrgSyncOutcome?>(null)
    public val lastOutcome: StateFlow<OrgSyncOutcome?> = _lastOutcome.asStateFlow()

    private val _clockSkewDetected = MutableStateFlow(false)
    public val clockSkewDetected: StateFlow<Boolean> = _clockSkewDetected.asStateFlow()

    private val _clockSkewMs = MutableStateFlow(0L)
    public val clockSkewMs: StateFlow<Long> = _clockSkewMs.asStateFlow()

    private val _lastSuccessfulSyncAtMs = MutableStateFlow(0L)
    public val lastSuccessfulSyncAtMs: StateFlow<Long> = _lastSuccessfulSyncAtMs.asStateFlow()

    @kotlin.concurrent.Volatile
    private var failureAttemptCount: Int = 0
    @kotlin.concurrent.Volatile
    private var nextAllowedAttemptMs: Long = 0L
    @kotlin.concurrent.Volatile
    private var hardErrorUntilMs: Long = 0L

    public val isBackedOff: Boolean get() = nextAllowedAttemptMs > clock()


    private data class StagedMember(
        val member: DirectoryMemberSyncDto,
        val delegationSerial: Long,
        val isConflict: Boolean = false,
    )

    /**
     * Executes one synchronization round. Concurrent callers join the in-flight execution.
     *
     * @param force when true, bypasses failure backoff (but never bypasses a hard security lockout).
     */
    public suspend fun syncOnce(force: Boolean = false): OrgSyncOutcome {
        val job = singleFlightMutex.withLock {
            inFlightSync?.let { return@withLock it }
            lateinit var deferred: Deferred<OrgSyncOutcome>
            deferred = scope.async {
                _isSyncing.value = true
                try {
                    val outcome = executeSync(force)
                    _lastOutcome.value = outcome
                    outcome
                } finally {
                    _isSyncing.value = false
                    singleFlightMutex.withLock {
                        if (inFlightSync === deferred) {
                            inFlightSync = null
                        }
                    }
                }
            }
            inFlightSync = deferred
            deferred
        }
        return job.await()
    }

    private suspend fun executeSync(force: Boolean): OrgSyncOutcome {
        val creds = credentialsProvider() ?: return OrgSyncOutcome.NotEnrolled
        val now = clock()

        if (hardErrorUntilMs > now) {
            return OrgSyncOutcome.HardSecurityError("This server is not the one you joined")
        }

        if (!force && nextAllowedAttemptMs > now) {
            val remainingSec = ((nextAllowedAttemptMs - now) / 1000L).coerceAtLeast(1L)
            return OrgSyncOutcome.RateLimited(remainingSec)
        }

        if (!isOnline()) {
            return OrgSyncOutcome.Offline
        }

        val localState = orgDirectoryDao.getSyncState()
        val sinceVersion = localState?.lastSyncedVersion ?: 0L
        val currentEpoch = localState?.directoryEpoch

        FlashProbe.emit(
            "org.sync.start",
            "since" to sinceVersion,
            "force" to force,
        )

        var cursor: String? = null
        var isFirstPage = true
        var isFullResync = false
        var serverVersion = 0L
        var serverEpoch = ""
        var serverTimeMs = 0L
        var responseOfflineGraceDays = DirectorySyncDto.DEFAULT_OFFLINE_GRACE_DAYS
        var totalPartialFailures = 0

        val accumulatedMembers = LinkedHashMap<String, StagedMember>()
        val accumulatedRemovedMemberIds = LinkedHashSet<String>()
        val accumulatedDepartments = LinkedHashMap<String, OrgDepartmentEntity>()
        val accumulatedRemovedDeptIds = LinkedHashSet<String>()
        val accumulatedDelegations = LinkedHashMap<Long, DelegationCert>()
        val offeredRosters = ArrayList<GroupRosterDto>()
        var rostersTruncated = false

        while (true) {
            val pageResult = directoryClient.fetchDirectorySync(
                hubUrl = creds.hubUrl,
                since = sinceVersion,
                epoch = currentEpoch,
                cursor = cursor,
                limit = HubContract.DIRECTORY_SYNC_PAGE_LIMIT,
            )

            when (pageResult) {
                is DirectorySyncPageResult.HubUnsupported -> {
                    FlashProbe.emit("org.sync.fail", "reason" to "hub_unsupported")
                    return OrgSyncOutcome.HubUnsupported
                }
                is DirectorySyncPageResult.RateLimited -> {
                    recordFailure("rate_limited", pageResult.retryAfterSeconds)
                    FlashProbe.emit("org.sync.fail", "reason" to "rate_limited")
                    return OrgSyncOutcome.RateLimited(pageResult.retryAfterSeconds)
                }
                is DirectorySyncPageResult.AuthRefused -> {
                    recordFailure("auth_refused")
                    FlashProbe.emit("org.sync.fail", "reason" to "auth_refused", "status" to pageResult.statusCode)
                    return OrgSyncOutcome.AuthFailed(pageResult.statusCode, pageResult.message)
                }
                is DirectorySyncPageResult.Unreachable -> {
                    recordFailure("unreachable")
                    FlashProbe.emit("org.sync.fail", "reason" to "unreachable")
                    return OrgSyncOutcome.NetworkError(pageResult.message)
                }
                is DirectorySyncPageResult.ServerError -> {
                    recordFailure("server_error")
                    FlashProbe.emit("org.sync.fail", "reason" to "server_error", "status" to pageResult.statusCode)
                    return OrgSyncOutcome.ServerError(pageResult.statusCode, pageResult.message)
                }
                is DirectorySyncPageResult.Success -> {
                    val dto = pageResult.dto
                    if (isFirstPage) {
                        isFirstPage = false
                        isFullResync = dto.fullResync
                        serverVersion = dto.version
                        serverEpoch = dto.directoryEpoch
                        serverTimeMs = dto.serverTimeMs
                        responseOfflineGraceDays = dto.offlineGraceDays

                        val skew = serverTimeMs - now
                        if (abs(skew) > MAX_ALLOWED_CLOCK_SKEW_MS) {
                            _clockSkewDetected.value = true
                            _clockSkewMs.value = skew
                            onClockSkewDetected?.invoke(skew)
                        } else {
                            _clockSkewDetected.value = false
                            _clockSkewMs.value = 0L
                        }
                    }

                    // Accumulate delegation certs, deduplicating by serial across pages
                    for (cert in dto.delegationChain) {
                        accumulatedDelegations[cert.serial] = cert
                    }

                    // Hard security check on delegation chain:
                    // If delegations were sent, verify that none claim a different root key than enrolled
                    if (dto.delegationChain.isNotEmpty()) {
                        val mismatch = dto.delegationChain.any { it.rootPublicKey != creds.rootPublicKey }
                        val anyValid = dto.delegationChain.any { it.verifySignature(verifier) }
                        if (mismatch || !anyValid) {
                            triggerHardSecurityError("This server is not the one you joined")
                            FlashProbe.emit("org.sync.fail", "reason" to "hard_security_error")
                            return OrgSyncOutcome.HardSecurityError("This server is not the one you joined")
                        }
                    }

                    offeredRosters.addAll(dto.groupRosters)
                    if (dto.rostersTruncated) rostersTruncated = true

                    // Removals first, then what the page lists: an id that is both removed and present is present (DIR-03; an older
                    // hub could send both for a device that was removed and enrolled again).
                    for (deptId in dto.removedDepartmentIds) {
                        accumulatedRemovedDeptIds.add(deptId)
                        accumulatedDepartments.remove(deptId)
                    }
                    for (removedId in dto.removedDeviceIds) {
                        accumulatedRemovedMemberIds.add(removedId)
                        accumulatedMembers.remove(removedId)
                    }

                    // Process departments
                    for (dept in dto.departments) {
                        accumulatedRemovedDeptIds.remove(dept.id)
                        accumulatedDepartments[dept.id] = OrgDepartmentEntity(
                            id = dept.id,
                            name = dept.name,
                            memberCount = dept.memberCount,
                            headDeviceIdsJson = HubRestCodec.encode(dept.headDeviceIds),
                            hidden = dept.hidden,
                        )
                    }

                    // Process members
                    val preVerifiedDelegations = accumulatedDelegations.values.filter {
                        it.rootPublicKey == creds.rootPublicKey && it.verifySignature(verifier)
                    }.toSet()

                    var pageVerifiedCount = 0
                    for (member in dto.members) {
                        val statement = member.statement
                        if (statement.deviceId != member.deviceId) {
                            totalPartialFailures++
                            continue
                        }

                        val (verifyStatus, matchingDelegation) = statement.verifyWithDelegation(
                            delegationChain = accumulatedDelegations.values.toList(),
                            rootPublicKey = creds.rootPublicKey,
                            verifier = verifier,
                            nowMs = now,
                            revocations = revocationsProvider(),
                            preVerifiedDelegations = preVerifiedDelegations,
                        )

                        if (verifyStatus != ChainStatus.OK || matchingDelegation == null) {
                            totalPartialFailures++
                            continue
                        }



                        pageVerifiedCount++
                        accumulatedRemovedMemberIds.remove(member.deviceId)
                        val delegationSerial = matchingDelegation.serial

                        val existing = accumulatedMembers[member.deviceId]
                        if (existing != null) {
                            if (existing.isConflict) {
                                // Rule 8 is sticky: K1, K2, K1 must not clear the flag (verifier defect 6).
                                continue
                            }
                            if (existing.member.statement.subjectPublicKey != statement.subjectPublicKey) {
                                // Rule 8: Same deviceId, two different keys in snapshot -> drop both, mark conflict
                                accumulatedMembers[member.deviceId] = existing.copy(isConflict = true)
                            } else {
                                if (statement.statementSerial >= existing.member.statement.statementSerial) {
                                    accumulatedMembers[member.deviceId] = StagedMember(member, delegationSerial)
                                }
                            }
                        } else {
                            accumulatedMembers[member.deviceId] = StagedMember(member, delegationSerial)
                        }
                    }

                    // If members were present on this page but none verified, fail the sync (never mark success when whole page failed)
                    if (dto.members.isNotEmpty() && pageVerifiedCount == 0) {
                        recordFailure()
                        FlashProbe.emit("org.sync.fail", "reason" to "all_members_invalid")
                        return OrgSyncOutcome.ServerError(400, "All member statements on page failed verification")
                    }

                    cursor = dto.nextCursor
                    if (cursor.isNullOrBlank()) {
                        break
                    }
                }
            }
        }

        // All pages fetched & verified successfully in memory -> Atomic apply to database
        // OPT-O16-02: Stream and project entities on-demand during Room insertion instead of
        // preallocating 20,000 serialized statement byte arrays and folded strings in heap memory.
        val nonConflicted = accumulatedMembers.values.filterNot { it.isConflict }.toList()
        val conflictedIds = accumulatedMembers.filterValues { it.isConflict }.keys
        val memberIdsToDelete = (accumulatedRemovedMemberIds + conflictedIds).toList()
        val previousById = if (onMemberChanged != null || onDisplayNameChanged != null) {
            loadPreviousMemberSummaries(
                fullResync = isFullResync,
                upserted = nonConflicted,
                deletedIds = memberIdsToDelete,
            )
        } else {
            val uncleanedIds = nonConflicted.mapNotNull { staged ->
                if (HubNames.clean(staged.member.displayName) == null) staged.member.deviceId else null
            }
            if (uncleanedIds.isEmpty()) {
                emptyMap()
            } else {
                val map = LinkedHashMap<String, OrgMemberSummary>(uncleanedIds.size)
                for (id in uncleanedIds) {
                    orgDirectoryDao.findMemberByDeviceId(id)?.let { map[it.deviceId] = it.toSummary() }
                }
                map
            }
        }
        val membersToUpsert = object : AbstractList<OrgDirectoryMemberEntity>() {
            override val size: Int get() = nonConflicted.size
            override fun get(index: Int): OrgDirectoryMemberEntity {
                val staged = nonConflicted[index]
                val member = staged.member
                val statement = member.statement
                val fingerprintHex = subjectFingerprintHex(statement.subjectPublicKeyBytes)
                val resolvedName = resolveDisplayName(member, previousById)
                val folded = foldForSearch(resolvedName)
                val statementBytes = HubRestCodec.encode(statement).encodeToByteArray()
                return OrgDirectoryMemberEntity(
                    deviceId = member.deviceId,
                    displayName = resolvedName,
                    displayNameFolded = folded,
                    departmentId = member.departmentId,
                    role = member.role,
                    subjectPublicKeyFingerprint = fingerprintHex,
                    statementBytes = statementBytes,
                    statementSerial = statement.statementSerial,
                    statementIssuedAtMs = statement.issuedAtMs,
                    statementDelegationSerial = staged.delegationSerial,
                    lastSyncedAtMs = now,
                )
            }
        }
        val clampedGraceDays = responseOfflineGraceDays.coerceIn(
            DirectorySyncDto.MIN_OFFLINE_GRACE_DAYS,
            DirectorySyncDto.MAX_OFFLINE_GRACE_DAYS,
        )

        val successMs = if (abs(serverTimeMs - now) > MAX_ALLOWED_CLOCK_SKEW_MS) {
            minOf(now, serverTimeMs + MAX_ALLOWED_CLOCK_SKEW_MS)
        } else {
            now
        }

        val newState = OrgSyncStateEntity(
            id = 1,
            orgRootFingerprint = creds.rootFingerprint,
            directoryEpoch = serverEpoch,
            lastSyncedVersion = serverVersion,
            offlineGraceDays = clampedGraceDays,
            lastSyncSuccessMs = successMs,
            lastSyncAttemptMs = now,
            lastErrorKind = null,
        )

        val rosters = try {
            verifiedRosters(
                offeredRosters, accumulatedDelegations.values.toList(), creds, now,
                authoritative = isFullResync, truncated = rostersTruncated,
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            // Failure atomicity (verifier B4 defect 21): a decode or storage error while checking the rosters keeps what is
            // stored; it must never wipe every group roster.
            runCatching { orgDirectoryDao.allGroupRosters() }.getOrDefault(emptyList())
        }

        try {
            orgDirectoryDao.applySyncBatchWithRosters(
                fullResync = isFullResync,
                membersToUpsert = membersToUpsert,
                // A conflicted device is dropped from the snapshot, so a row stored by an earlier sync goes too.
                memberIdsToDelete = memberIdsToDelete,
                departmentsToUpsert = accumulatedDepartments.values.toList(),
                departmentIdsToDelete = accumulatedRemovedDeptIds.toList(),
                newState = newState,
                rosters = rosters,
            )
            FlashProbe.emit(
                "org.snapshot.applied",
                "org" to creds.rootFingerprint,
                "version" to serverVersion,
                "membersCount" to membersToUpsert.size,
                "revocationsCount" to accumulatedRemovedMemberIds.size,
                "signer" to "hub-root",
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            recordFailure()
            FlashProbe.emit("org.sync.fail", "reason" to "storage_failed")
            return OrgSyncOutcome.StorageFailed(e.message ?: "Database write failed")
        }

        val memberCallback = onMemberChanged
        val nameCallback = onDisplayNameChanged
        if (memberCallback != null || nameCallback != null) {
            val changes = computeMemberChanges(
                fullResync = isFullResync,
                previousById = previousById,
                upserted = nonConflicted,
                deletedIds = memberIdsToDelete,
            )
            for (change in changes) {
                if (memberCallback != null) {
                    try {
                        memberCallback(change)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        FlashLog.w("ORG_SYNC", "onMemberChanged failed for id=${FlashProbe.short(change.deviceId)}: ${t::class.simpleName}")
                    }
                }
                if (nameCallback != null && change.displayNameChanged) {
                    val updatedName = change.displayName
                    if (updatedName != null) {
                        try {
                            nameCallback(change.deviceId, updatedName)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            FlashLog.w("ORG_SYNC", "onDisplayNameChanged failed for id=${FlashProbe.short(change.deviceId)}: ${t::class.simpleName}")
                        }
                    }
                }
            }
        }

        resetBackoff()
        _lastSuccessfulSyncAtMs.value = successMs

        FlashProbe.emit(
            "org.sync.ok",
            "version" to serverVersion,
            "members" to membersToUpsert.size,
            "fullResync" to isFullResync,
        )

        return OrgSyncOutcome.Success(
            membersUpserted = membersToUpsert.size,
            membersRemoved = accumulatedRemovedMemberIds.size,
            departmentsUpserted = accumulatedDepartments.size,
            departmentsRemoved = accumulatedRemovedDeptIds.size,
            fullResync = isFullResync,
            partialFailures = totalPartialFailures,
        )
    }

    /**
     * Every roster offered by the hub, checked here on its own (root, chain, signature, window, revocations; plan section 10),
     * never trusting the hub's say-so. A group's stored statement is replaced only by one with a version at least as high
     * (a lower version never replaces a higher one), and a group the hub no longer lists is dropped with this commit.
     */
    private suspend fun verifiedRosters(
        offered: List<GroupRosterDto>,
        delegations: List<DelegationCert>,
        creds: EnrollmentCredentials,
        now: Long,
        authoritative: Boolean = false,
        truncated: Boolean = false,
    ): List<HubGroupRosterEntity> {
        if (offered.isEmpty() && !truncated) return emptyList()
        val stored = orgDirectoryDao.allGroupRosters().associateBy { it.groupId }
        val preVerified = delegations.filter { it.rootPublicKey == creds.rootPublicKey && it.verifySignature(verifier) }.toSet()
        val best = LinkedHashMap<String, Pair<GroupRosterStatement, String>>()
        for (dto in offered) {
            val statement = try {
                HubRestCodec.decode<GroupRosterStatement>(dto.statement)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                continue
            }
            if (statement.groupId != dto.groupId) continue
            val status = statement.verify(
                delegationChain = delegations,
                rootPublicKey = creds.rootPublicKey,
                verifier = verifier,
                nowMs = now,
                revocations = revocationsProvider(),
                preVerifiedDelegations = preVerified,
            )
            if (status != RosterStatus.OK) {
                FlashProbe.emit("org.roster.rejected", "group" to dto.groupId, "reason" to status.name)
                continue
            }
            val current = best[statement.groupId]
            if (current == null || statement.version > current.first.version) best[statement.groupId] = statement to dto.statement
        }
        val chainJson = HubRestCodec.encode(preVerified.toList().sortedBy { it.serial })
        val fresh = best.values.mapNotNull { (statement, json) ->
            val old = stored[statement.groupId]
            // After a full resync (epoch reset, restored hub database) the hub's versions start over, so its statement wins
            // (verifier B4 defect 19); otherwise a lower version never replaces a higher one.
            if (!authoritative && old != null && old.version > statement.version) old
            else HubGroupRosterEntity(statement.groupId, statement.version, json, chainJson, statement.validUntilMs)
        }
        if (!truncated) return fresh
        // The hub said the list is not the full set (DIR-05): a group missing from it is NOT a group the device left. Keep
        // its stored roster until its own validity window ends, which is how a truly stale one ages out.
        val offeredIds = fresh.mapTo(HashSet()) { it.groupId }
        return fresh + stored.values.filter { it.groupId !in offeredIds && it.validUntilMs > now }
    }

    private fun triggerHardSecurityError(reason: String) {
        hardErrorUntilMs = clock() + HARD_SECURITY_LOCKOUT_MS
        onHardSecurityError?.invoke(reason)
    }

    private suspend fun recordFailure(reason: String? = null, retryAfterSeconds: Long? = null) {
        failureAttemptCount++
        val baseSeconds = when (failureAttemptCount) {
            1 -> 30L
            2 -> 120L
            3 -> 600L
            else -> 3600L
        }
        val effectiveSeconds = if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            maxOf(baseSeconds, retryAfterSeconds)
        } else {
            baseSeconds
        }
        val jitter = 0.8 + (Random.nextDouble() * 0.4)
        val backoffMs = (effectiveSeconds * 1000.0 * jitter).toLong()
        nextAllowedAttemptMs = clock() + backoffMs
        if (reason != null) {
            runCatching {
                orgDirectoryDao.getSyncState()?.let { current ->
                    orgDirectoryDao.setSyncState(
                        current.copy(
                            lastSyncAttemptMs = clock(),
                            lastErrorKind = reason,
                        )
                    )
                }
            }
        }
    }

    private fun resetBackoff() {
        failureAttemptCount = 0
        nextAllowedAttemptMs = 0L
    }

    /**
     * Clears all cached organization directory data, reset backoff, and wipes lease state.
     */
    public suspend fun clearSnapshot() {
        orgDirectoryDao.clearAll()
        resetBackoff()
        hardErrorUntilMs = 0L
        _lastSuccessfulSyncAtMs.value = 0L
        _clockSkewDetected.value = false
        _clockSkewMs.value = 0L
        _lastOutcome.value = null
    }

    private fun subjectFingerprintHex(spkiBytes: ByteArray): String =
        FlashFingerprint.fingerprint(spkiBytes).joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
        }

    private suspend fun loadPreviousMemberSummaries(
        fullResync: Boolean,
        upserted: List<StagedMember>,
        deletedIds: List<String>,
    ): Map<String, OrgMemberSummary> {
        if (!fullResync && upserted.size + deletedIds.size <= DELTA_SUMMARY_LOOKUP_THRESHOLD) {
            val map = LinkedHashMap<String, OrgMemberSummary>(upserted.size + deletedIds.size)
            for (staged in upserted) {
                orgDirectoryDao.findMemberByDeviceId(staged.member.deviceId)?.let { map[it.deviceId] = it.toSummary() }
            }
            for (id in deletedIds) {
                if (id !in map) {
                    orgDirectoryDao.findMemberByDeviceId(id)?.let { map[it.deviceId] = it.toSummary() }
                }
            }
            return map
        }
        return orgDirectoryDao.listMemberSummaries().associateBy { it.deviceId }
    }

    private fun resolveDisplayName(
        member: DirectoryMemberSyncDto,
        previousById: Map<String, OrgMemberSummary>,
    ): String = HubNames.clean(member.displayName)
        ?: previousById[member.deviceId]?.displayName?.takeIf { it.isNotBlank() }
        ?: member.deviceId

    private fun computeMemberChanges(
        fullResync: Boolean,
        previousById: Map<String, OrgMemberSummary>,
        upserted: List<StagedMember>,
        deletedIds: List<String>,
    ): List<DirectoryMemberChange> {
        val changes = ArrayList<DirectoryMemberChange>()
        val upsertedIds = HashSet<String>(upserted.size)
        for (staged in upserted) {
            val member = staged.member
            val statement = member.statement
            upsertedIds += member.deviceId
            val prev = previousById[member.deviceId]
            if (!fullResync && prev != null && statement.statementSerial < prev.statementSerial) {
                continue
            }
            val incomingName = resolveDisplayName(member, previousById)
            val incomingFp = subjectFingerprintHex(statement.subjectPublicKeyBytes)
            if (prev == null) {
                if (!fullResync) {
                    changes += DirectoryMemberChange(
                        deviceId = member.deviceId,
                        kind = DirectoryMemberChange.Kind.ADDED,
                        displayName = incomingName,
                        departmentId = member.departmentId,
                        subjectPublicKeyFingerprint = incomingFp,
                        role = member.role,
                        statementSerial = statement.statementSerial,
                    )
                }
            } else {
                val changed = incomingName != prev.displayName ||
                    member.departmentId != prev.departmentId ||
                    incomingFp != prev.subjectPublicKeyFingerprint ||
                    member.role != prev.role ||
                    statement.statementSerial > prev.statementSerial
                if (changed) {
                    changes += DirectoryMemberChange(
                        deviceId = member.deviceId,
                        kind = DirectoryMemberChange.Kind.UPDATED,
                        displayName = incomingName,
                        previousDisplayName = prev.displayName,
                        departmentId = member.departmentId,
                        previousDepartmentId = prev.departmentId,
                        subjectPublicKeyFingerprint = incomingFp,
                        previousKeyFingerprint = prev.subjectPublicKeyFingerprint,
                        role = member.role,
                        previousRole = prev.role,
                        statementSerial = statement.statementSerial,
                        previousStatementSerial = prev.statementSerial,
                    )
                }
            }
        }
        val deletedSeen = HashSet<String>(deletedIds.size)
        for (id in deletedIds) {
            if (!deletedSeen.add(id)) continue
            val prev = previousById[id]
            if (prev != null || !fullResync) {
                changes += DirectoryMemberChange(
                    deviceId = id,
                    kind = DirectoryMemberChange.Kind.REMOVED,
                    previousDisplayName = prev?.displayName,
                    previousDepartmentId = prev?.departmentId,
                    previousKeyFingerprint = prev?.subjectPublicKeyFingerprint,
                    previousRole = prev?.role,
                    previousStatementSerial = prev?.statementSerial,
                )
            }
        }
        if (fullResync) {
            for (prev in previousById.values) {
                if (prev.deviceId !in upsertedIds && deletedSeen.add(prev.deviceId)) {
                    changes += DirectoryMemberChange(
                        deviceId = prev.deviceId,
                        kind = DirectoryMemberChange.Kind.REMOVED,
                        previousDisplayName = prev.displayName,
                        previousDepartmentId = prev.departmentId,
                        previousKeyFingerprint = prev.subjectPublicKeyFingerprint,
                        previousRole = prev.role,
                        previousStatementSerial = prev.statementSerial,
                    )
                }
            }
        }
        return changes
    }

    public companion object {
        public const val MAX_ALLOWED_CLOCK_SKEW_MS: Long = 5L * 60 * 1000 // 5 minutes
        public const val HARD_SECURITY_LOCKOUT_MS: Long = 60L * 60 * 1000 // 1 hour
        private const val DELTA_SUMMARY_LOOKUP_THRESHOLD: Int = 32
    }
}
