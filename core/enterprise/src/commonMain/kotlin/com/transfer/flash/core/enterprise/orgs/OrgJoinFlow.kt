@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.enterprise.EnrollFailureReason
import com.transfer.flash.core.enterprise.EnrollmentOutcome
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.enterprise.HubClientAuth
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Where this device's request to join an organisation stands (§11.2). */
@FlashInternalApi
public sealed interface OrgJoinState {
    /** No request, and no outcome to show. */
    public data object Idle : OrgJoinState

    /** The request for [org] is on its way. */
    public data class Submitting(val org: OrgListing) : OrgJoinState

    /** Waiting for [join]'s admin. Network failures while polling stay here. */
    public data class Pending(val join: PendingOrgJoin) : OrgJoinState

    /** Accepted; enrolling through `EnterpriseHub.enroll`. */
    public data class Enrolling(val join: PendingOrgJoin) : OrgJoinState

    public data class Enrolled(val orgName: String) : OrgJoinState
    public data class Rejected(val orgName: String, val reason: String?) : OrgJoinState
    public data class Expired(val orgName: String) : OrgJoinState
    public data class Cancelled(val orgName: String) : OrgJoinState

    /**
     * Something did not work. [join] is the request still waiting (an enrolment that failed keeps it, so the next poll
     * retries), or null when nothing was kept (a request that was never created).
     */
    public data class Failed(
        val failure: OrgJoinFailure,
        val join: PendingOrgJoin?,
        val enrollFailure: EnrollFailureReason? = null,
    ) : OrgJoinState
}

@FlashInternalApi
public enum class OrgJoinFailure {
    /** No answer, or an answer that makes no sense (`ojr_send_failed`). */
    SEND_FAILED,

    /** `400`: a field, the proof or the clock was refused (`ojr_refused`). */
    REFUSED,

    /** `ojr_already_member`. */
    ALREADY_MEMBER,

    /** The hub has one waiting from this device, or this device already keeps one (`ojr_already_waiting`). */
    ALREADY_WAITING,

    /** `ojr_not_listed`. */
    NOT_LISTED,

    /** `ojr_too_many`. */
    TOO_MANY,

    /** D-2: this device is in an organisation (`ojr_already_in_org`). */
    ALREADY_IN_ORG,

    /** Accepted, but enrolling failed; the request is kept until it expires. */
    ENROLL_FAILED,

    /** The hub marked this request enrolled, but this device has no credentials (`ojr_enroll_lost`). */
    ENROLL_LOST,

    /** The request was created but could not be stored; it was cancelled on the hub again. */
    STORAGE_FAILED,
}

/** Something a person should be told about even when no screen is open (a notification). */
@FlashInternalApi
public sealed interface OrgJoinEvent {
    public data class Accepted(val orgName: String) : OrgJoinEvent
    public data class Rejected(val orgName: String, val reason: String?) : OrgJoinEvent
    public data class Expired(val orgName: String) : OrgJoinEvent
}

/** What [OrgJoinFlow.cancel] did. */
@FlashInternalApi
public enum class OrgJoinCancelOutcome { CANCELLED, OFFLINE, NOTHING_WAITING }

/**
 * The request-to-join state machine (MASTER-MULTITENANT-PLAN §11.2), the same on every host:
 *
 * ```text
 * Idle → Submitting → Pending ─┬─► Enrolling → Enrolled
 *                              ├─► Rejected(reason?)
 *                              ├─► Expired
 *                              ├─► Cancelled
 *                              └─► Failed(reason)      (network failures stay in Pending and retry)
 * ```
 *
 * - The record is kept in [store] (sealed at rest) the moment the hub created it, so a restart continues in Pending
 *   ([restore]).
 * - Accepting enrols through [enroll], which is `EnterpriseHub.enroll`: there is no second enrolment path. The enrolment
 *   token is never stored. If enrolling fails, the next poll answers `accepted` with the token again, so a retry needs
 *   nothing kept.
 * - A `429` pauses polling for `max(5 min, Retry-After)`, at most an hour.
 * - D-2: no request while [currentOrgName] is not null, and only one request at a time.
 *
 * Every operation is serialised; the clock is injected so tests run without waiting.
 */
@FlashInternalApi
public class OrgJoinFlow(
    private val deviceId: String,
    private val crypto: FlashCrypto,
    private val client: OrgJoinRequestClient,
    private val store: PendingOrgJoinStore,
    private val masterUrl: String,
    /** The organisation this device is enrolled in, or null (D-2). */
    private val currentOrgName: () -> String?,
    private val enroll: suspend (EnrollmentInvite) -> EnrollmentOutcome,
    private val clock: () -> Long,
) {
    private val lock = Mutex()
    private val mutableState = MutableStateFlow<OrgJoinState>(OrgJoinState.Idle)
    private val record = MutableStateFlow<PendingOrgJoin?>(null)
    private val mutableEvents = MutableSharedFlow<OrgJoinEvent>(extraBufferCapacity = 16)
    private var restored = false
    private var lastPollAtMs = 0L
    private var backoffUntilMs = 0L

    public val state: StateFlow<OrgJoinState> = mutableState.asStateFlow()

    /** The request that is waiting (Pending, Enrolling, or a Failed that kept it), or null. Drives polling and the cards. */
    public val pending: StateFlow<PendingOrgJoin?> = record.asStateFlow()

    /** Outcomes to notify about; delivered to whoever collects at the time. */
    public val events: SharedFlow<OrgJoinEvent> = mutableEvents.asSharedFlow()

    /** Loads the stored request once per process; later calls do nothing. */
    public suspend fun restore(): Unit = lock.withLock { restoreLocked() }

    /**
     * Sends a request to join [org] as [displayName] with [note]. Both are trimmed; the caller enables the button only for
     * a name of 1..[MAX_NAME_CODE_POINTS] and a note of at most [MAX_NOTE_CODE_POINTS] code points ([isValidRequest]).
     */
    public suspend fun submit(org: OrgListing, displayName: String, note: String): OrgJoinState = lock.withLock {
        restoreLocked()
        val name = displayName.trim()
        val text = note.trim()
        require(isValidRequest(name, text)) { "name or note outside its limits" }
        if (currentOrgName() != null) return@withLock fail(OrgJoinFailure.ALREADY_IN_ORG, record.value)
        record.value?.let { return@withLock fail(OrgJoinFailure.ALREADY_WAITING, it) }

        mutableState.value = OrgJoinState.Submitting(org)
        val createdAt = clock()
        val spki = Base64.encode(crypto.identityPublicKeyEncoded)
        val proof = HubClientAuth.signOrgJoinProof(crypto, deviceId, spki, org.rootFingerprint, name, text, createdAt)
        val request = OrgJoinRequestCreateDto(deviceId, spki, name, text, createdAt, proof)
        when (val answer = client.create(org.hubUrl, request)) {
            is OrgJoinCreateResult.Created -> {
                val join = PendingOrgJoin(
                    masterUrl = masterUrl, slug = org.slug, orgName = org.name, hubUrl = org.hubUrl,
                    rootFingerprint = org.rootFingerprint, requestId = answer.created.requestId,
                    pollToken = answer.created.pollToken, createdAtMs = createdAt, expiresAtMs = answer.created.expiresAtMs,
                    logoSha256 = org.logoSha256,
                )
                val saved = try {
                    store.put(join)
                    true
                } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                    throw ce // F-08: cancellation is not a storage failure.
                } catch (e: Exception) {
                    FlashProbe.emit(PROBE, "step", "store_failed", "error", e::class.simpleName)
                    false
                }
                if (!saved) {
                    // A request this device cannot remember would wait for ever with nobody polling it.
                    client.cancel(join.hubUrl, join.requestId, join.pollToken)
                    return@withLock fail(OrgJoinFailure.STORAGE_FAILED, null)
                }
                record.value = join
                lastPollAtMs = createdAt
                backoffUntilMs = 0L
                FlashProbe.emit(PROBE, "step", "created", "request", join.requestId.take(8))
                OrgJoinState.Pending(join).also { mutableState.value = it }
            }
            OrgJoinCreateResult.AlreadyMember -> fail(OrgJoinFailure.ALREADY_MEMBER, null)
            OrgJoinCreateResult.AlreadyWaiting -> fail(OrgJoinFailure.ALREADY_WAITING, null)
            OrgJoinCreateResult.NotListed -> fail(OrgJoinFailure.NOT_LISTED, null)
            is OrgJoinCreateResult.TooMany -> fail(OrgJoinFailure.TOO_MANY, null)
            OrgJoinCreateResult.Refused -> fail(OrgJoinFailure.REFUSED, null)
            OrgJoinCreateResult.Offline -> fail(OrgJoinFailure.SEND_FAILED, null)
        }
    }

    /**
     * Asks the hub once how the waiting request stands, unless a `429` asked to wait. An acceptance enrols here, in the
     * same call. Returns the state afterwards.
     */
    public suspend fun poll(): OrgJoinState = lock.withLock {
        restoreLocked()
        val join = record.value ?: return@withLock mutableState.value
        val now = clock()
        if (join.expiresAtMs > 0L && now >= join.expiresAtMs + EXPIRY_GRACE_MS) {
            finish(join, OrgJoinState.Expired(join.orgName), OrgJoinEvent.Expired(join.orgName), "local_expired")
            return@withLock mutableState.value
        }
        if (now < backoffUntilMs) return@withLock mutableState.value
        lastPollAtMs = now
        when (val answer = client.status(join.hubUrl, join.requestId, join.pollToken)) {
            OrgJoinPollResult.Offline -> Unit
            is OrgJoinPollResult.RateLimited -> {
                val waitMs = maxOf(MIN_BACKOFF_MS, (answer.retryAfterSeconds ?: 0) * 1000L).coerceAtMost(MAX_BACKOFF_MS)
                backoffUntilMs = now + waitMs
                FlashProbe.emit(PROBE, "step", "backoff", "seconds", waitMs / 1000)
            }
            OrgJoinPollResult.Gone -> finish(join, OrgJoinState.Expired(join.orgName), OrgJoinEvent.Expired(join.orgName), "gone")
            is OrgJoinPollResult.Status -> {
                val latest = if (answer.status.expiresAtMs > 0L && answer.status.expiresAtMs != join.expiresAtMs) {
                    join.copy(expiresAtMs = answer.status.expiresAtMs).also { updated ->
                        record.value = updated
                        try {
                            store.put(updated)
                        } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                            // The new expiry lives in memory; the next status answer writes it again.
                        }
                    }
                } else {
                    join
                }
                onStatus(latest, answer.status.status, answer.status.enrolToken, answer.status.rejectReason)
            }
        }
        mutableState.value
    }

    /** Cancels the waiting request on the hub. Offline leaves it waiting, so the person can try again. */
    public suspend fun cancel(): OrgJoinCancelOutcome = lock.withLock {
        restoreLocked()
        val join = record.value ?: return@withLock OrgJoinCancelOutcome.NOTHING_WAITING
        when (client.cancel(join.hubUrl, join.requestId, join.pollToken)) {
            OrgJoinCancelResult.OFFLINE -> OrgJoinCancelOutcome.OFFLINE
            // Cancelled, or already decided or gone: either way nothing is waiting any more.
            OrgJoinCancelResult.CANCELLED, OrgJoinCancelResult.NOT_PENDING, OrgJoinCancelResult.GONE -> {
                finish(join, OrgJoinState.Cancelled(join.orgName), null, "cancelled")
                OrgJoinCancelOutcome.CANCELLED
            }
        }
    }

    /**
     * An invite link wins over a waiting request (§11.2 `ojr_pending_vs_invite`): the request is cancelled when the hub can
     * be reached and forgotten either way, so enrolling by the link is never blocked by a request nobody will poll.
     */
    public suspend fun abandonForInvite(): Unit = lock.withLock {
        restoreLocked()
        val join = record.value ?: return@withLock
        client.cancel(join.hubUrl, join.requestId, join.pollToken)
        forget()
        mutableState.value = OrgJoinState.Idle
        FlashProbe.emit(PROBE, "step", "abandoned_for_invite")
    }

    /** Clears a shown outcome (rejected, expired, cancelled, enrolled, a failure): back to the waiting request or Idle. */
    public suspend fun dismissOutcome(): Unit = lock.withLock {
        val current = mutableState.value
        if (current is OrgJoinState.Submitting || current is OrgJoinState.Enrolling) return@withLock
        mutableState.value = record.value?.let { OrgJoinState.Pending(it) } ?: OrgJoinState.Idle
    }

    /**
     * How long until the next poll, or null when nothing is waiting: [FOREGROUND_POLL_MS] while a screen shows the request,
     * [RUNNING_POLL_MS] otherwise, and never before a `429` backoff ends.
     */
    public fun pollDelayMs(screenVisible: Boolean): Long? {
        if (record.value == null) return null
        val base = if (screenVisible) FOREGROUND_POLL_MS else RUNNING_POLL_MS
        val next = maxOf(lastPollAtMs + base, backoffUntilMs)
        return (next - clock()).coerceAtLeast(0L)
    }

    /**
     * Polls for as long as the caller's coroutine lives (the app's process scope). Sleeps while nothing is waiting, and
     * re-plans when [screenVisible] changes, so opening the waiting card shortens the wait to [FOREGROUND_POLL_MS].
     */
    public suspend fun runPolling(screenVisible: StateFlow<Boolean>) {
        restore()
        while (currentCoroutineContext().isActive) {
            val visible = screenVisible.value
            val wait = pollDelayMs(visible)
            if (wait == null) {
                record.first { it != null }
                continue
            }
            if (wait > 0) {
                val changed = withTimeoutOrNull(wait) { screenVisible.first { it != visible } }
                if (changed != null) continue
            }
            poll()
        }
    }

    private suspend fun onStatus(join: PendingOrgJoin, status: String, enrolToken: String?, rejectReason: String?) {
        FlashProbe.emit(PROBE, "step", "poll", "status", status)
        when (status) {
            OrgJoinStatus.PENDING -> mutableState.value = OrgJoinState.Pending(join)
            OrgJoinStatus.ACCEPTED -> {
                // D-2 second line of defence: if this device joined another organisation meanwhile, stop without enrolling.
                if (currentOrgName() != null) {
                    finish(join, OrgJoinState.Failed(OrgJoinFailure.ALREADY_IN_ORG, null), null, "already_in_org")
                    return
                }
                // An accepted answer without a token breaks the hub's own rule (§9.2); keep waiting for one that has it.
                val token = enrolToken?.takeIf { it.isNotBlank() } ?: return
                mutableState.value = OrgJoinState.Enrolling(join)
                when (val outcome = enroll(EnrollmentInvite(serverUrl = join.hubUrl, token = token, rootFingerprint = join.rootFingerprint))) {
                    is EnrollmentOutcome.Enrolled ->
                        finish(join, OrgJoinState.Enrolled(join.orgName), OrgJoinEvent.Accepted(join.orgName), "enrolled")
                    is EnrollmentOutcome.Failed -> {
                        FlashProbe.emit(PROBE, "step", "enroll_failed", "reason", outcome.reason.name)
                        if (isRetryableEnrollFailure(outcome.reason)) {
                            mutableState.value = OrgJoinState.Failed(OrgJoinFailure.ENROLL_FAILED, join, outcome.reason)
                        } else {
                            finish(join, OrgJoinState.Failed(OrgJoinFailure.ENROLL_FAILED, null, outcome.reason), null, "enroll_permanent")
                        }
                    }
                }
            }
            OrgJoinStatus.REJECTED -> finish(
                join, OrgJoinState.Rejected(join.orgName, rejectReason?.takeIf { it.isNotBlank() }),
                OrgJoinEvent.Rejected(join.orgName, rejectReason?.takeIf { it.isNotBlank() }), "rejected",
            )
            OrgJoinStatus.EXPIRED -> finish(join, OrgJoinState.Expired(join.orgName), OrgJoinEvent.Expired(join.orgName), "expired")
            OrgJoinStatus.CANCELLED -> finish(join, OrgJoinState.Cancelled(join.orgName), null, "cancelled")
            // Used: by this device when its credentials exist (a crash between enrolling and clearing), else the hub finished
            // enrolling while this device never saved the credentials (lost response / storage error): tell the person clearly
            // without falsely saying the request expired or emitting an Expired notification.
            OrgJoinStatus.ENROLLED -> if (currentOrgName() != null) {
                finish(join, OrgJoinState.Enrolled(join.orgName), null, "enrolled")
            } else {
                finish(join, OrgJoinState.Failed(OrgJoinFailure.ENROLL_LOST, null), null, "enroll_lost")
            }
        }
    }

    private suspend fun finish(join: PendingOrgJoin, next: OrgJoinState, event: OrgJoinEvent?, step: String) {
        forget()
        mutableState.value = next
        FlashProbe.emit(PROBE, "step", step, "request", join.requestId.take(8))
        if (event != null) mutableEvents.tryEmit(event)
    }

    /** Drops the record here and on disk. A failed delete is logged: the next poll of the old record answers 404 and ends it. */
    private suspend fun forget() {
        record.value = null
        backoffUntilMs = 0L
        try {
            store.clear()
        } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
            throw ce
        } catch (e: Exception) {
            FlashProbe.emit(PROBE, "step", "clear_failed", "error", e::class.simpleName)
        }
    }

    private fun fail(failure: OrgJoinFailure, kept: PendingOrgJoin?): OrgJoinState {
        FlashProbe.emit(PROBE, "step", "failed", "reason", failure.name)
        return OrgJoinState.Failed(failure, kept).also { mutableState.value = it }
    }

    private suspend fun restoreLocked() {
        if (restored) return
        // F-07: only a read that finished marks the flow restored; a cancelled first read is retried by the next call.
        val stored = store.get()
        restored = true
        if (stored == null) return
        record.value = stored
        mutableState.value = OrgJoinState.Pending(stored)
    }

    private fun isRetryableEnrollFailure(reason: EnrollFailureReason): Boolean = when (reason) {
        EnrollFailureReason.UNREACHABLE,
        EnrollFailureReason.RATE_LIMITED,
        EnrollFailureReason.HUB_ERROR,
        EnrollFailureReason.UNEXPECTED_RESPONSE,
        EnrollFailureReason.STORAGE_FAILED -> true
        EnrollFailureReason.INVITE_NOT_PINNED,
        EnrollFailureReason.CLEARTEXT_REFUSED,
        EnrollFailureReason.INVALID_ADDRESS,
        EnrollFailureReason.INVITE_EXPIRED,
        EnrollFailureReason.INVITE_USED,
        EnrollFailureReason.INVITE_REJECTED,
        EnrollFailureReason.HUB_NOT_ALLOWED,
        EnrollFailureReason.QUOTA_FULL,
        EnrollFailureReason.WRONG_ORGANISATION,
        EnrollFailureReason.WRONG_DEVICE,
        EnrollFailureReason.CERTIFICATE_INVALID -> false
    }

    @FlashInternalApi
    public companion object {
        /** §11.3: "Your name" is 1–64 characters. The hub accepts up to 128 after cleaning. */
        public const val MAX_NAME_CODE_POINTS: Int = 64
        public const val MAX_NOTE_CODE_POINTS: Int = OrgJoinStatus.MAX_NOTE_CHARS
        /** 30 s = 120/h, matching the hub's per-request poll budget so leaving the card open never trips 429. */
        public const val FOREGROUND_POLL_MS: Long = 30_000L
        public const val RUNNING_POLL_MS: Long = 60_000L
        /** Grace past `expiresAtMs` before an unreachable/abandoned request expires locally instead of polling forever. */
        public const val EXPIRY_GRACE_MS: Long = 24L * 60 * 60 * 1000
        public const val MIN_BACKOFF_MS: Long = 5L * 60 * 1000
        public const val MAX_BACKOFF_MS: Long = 60L * 60 * 1000
        public const val PROBE: String = "org.join"

        /** True when [displayName] and [note] (both trimmed by the caller) are within the request's limits. */
        public fun isValidRequest(displayName: String, note: String): Boolean =
            displayName.isNotBlank() &&
                HubNames.codePointCount(displayName) <= MAX_NAME_CODE_POINTS &&
                HubNames.codePointCount(note) <= MAX_NOTE_CODE_POINTS
    }
}
