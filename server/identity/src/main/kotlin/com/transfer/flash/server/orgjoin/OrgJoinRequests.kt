package com.transfer.flash.server.orgjoin

import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.certs.HubAuth
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.EnrollmentService
import com.transfer.flash.server.auth.InviteScope
import com.transfer.flash.server.auth.JvmEcdsaVerifier
import com.transfer.flash.server.auth.Spki
import com.transfer.flash.server.auth.sha256FingerprintHex
import com.transfer.flash.server.http.KeysetCursor
import com.transfer.flash.server.identity.HubIdentifiers
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.longOrNull
import com.transfer.flash.server.storage.query
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.storage.scalarLong
import com.transfer.flash.server.storage.update
import com.transfer.flash.server.text.OneLineText
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.sql.ResultSet
import java.util.Base64
import kotlin.math.abs

/** One join request as the console sees it. Never carries the poll token or the invite token. */
data class OrgJoinRequestView(
    val requestId: String,
    val deviceId: String,
    val displayName: String,
    val note: String,
    /** The stored status, except that a pending or accepted request past its expiry reads `expired` before the sweep. */
    val status: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val decidedAtMs: Long?,
    val decidedBy: String?,
    val departmentId: String?,
    val rejectReason: String?,
)

data class OrgJoinRequestPage(val items: List<OrgJoinRequestView>, val nextCursor: String?)

/** What the applicant's poll learns (§9.2). [enrolToken] only while accepted; [rejectReason] only when rejected. */
data class OrgJoinPollView(val status: String, val expiresAtMs: Long, val enrolToken: String?, val rejectReason: String?)

sealed interface OrgJoinCreateOutcome {
    data class Created(val requestId: String, val pollToken: String, val expiresAtMs: Long) : OrgJoinCreateOutcome

    /** 400: [field] is not valid (shape, the proof, or a `createdAtMs` outside the clock window or not newer than before). */
    data class Invalid(val field: String) : OrgJoinCreateOutcome
    data object AlreadyMember : OrgJoinCreateOutcome
    data object AlreadyWaiting : OrgJoinCreateOutcome
    data object Revoked : OrgJoinCreateOutcome
    data object TooManyWaiting : OrgJoinCreateOutcome
}

sealed interface OrgJoinDecision {
    data class Done(val request: OrgJoinRequestView) : OrgJoinDecision
    data object NotFound : OrgJoinDecision

    /** The request is no longer waiting: decided, cancelled or expired. */
    data object NotPending : OrgJoinDecision

    /** The chosen department was deleted before the accept transaction ran. */
    data object DepartmentNotFound : OrgJoinDecision
}

data class OrgJoinSweep(val pendingExpired: Int, val acceptedExpired: Int, val purged: Int)

/**
 * Join requests (MASTER-MULTITENANT-PLAN §9): a device that is not a member asks, an organisation administrator accepts or
 * rejects, and the device collects the answer by polling with a secret token. Accepting mints a one-use member invite bound
 * to the key the device asked with, in the same transaction as the status change, and keeps its token sealed under the
 * hub's data key until the device enrols (which [IdentityStore.enroll] records) or the request expires.
 *
 * Every write runs under the hub's write lock, and every decision is an update conditioned on the current status, so
 * accept, reject, cancel and expiry cannot both win.
 */
class OrgJoinRequests(
    private val db: ServerDatabase,
    private val identities: IdentityStore,
    private val enrollment: EnrollmentService,
    /** The hub's data key (`data.key`). A box without a key would keep invite tokens in the clear, so it is refused. */
    private val sealer: SecretBox,
    /** The hub's public URL, for the same invite checks a console invite gets. */
    private val serverUrl: String,
    private val random: SecureRandom = SecureRandom(),
) {
    init {
        require(sealer.isActive) { "join requests need the hub's data key to seal invite tokens" }
    }

    // ------------------------------------------------------------------------------------------------ applicant

    /**
     * A new request, or the same waiting request with a new poll token when the same device asks again with the same key
     * (the previous token stops working). [clientAddressHash] is kept for rate limiting only.
     */
    fun create(body: OrgJoinRequestCreateDto, clientAddressHash: String, nowMs: Long): OrgJoinCreateOutcome {
        if (!HubIdentifiers.isValidDeviceId(body.deviceId)) return OrgJoinCreateOutcome.Invalid("deviceId")
        // SCH-09 (review 2026-12-17): the proof's text fields are UTF-8 encoded, where a lone surrogate becomes '?'. Refuse
        // malformed text so the signature covers exactly one value, not every string that encodes the same.
        if (!wellFormedUtf16(body.displayName)) return OrgJoinCreateOutcome.Invalid("displayName")
        if (!wellFormedUtf16(body.note)) return OrgJoinCreateOutcome.Invalid("note")
        val key = Spki.parseP256(body.subjectPublicKey) ?: return OrgJoinCreateOutcome.Invalid("subjectPublicKey")
        val name = HubNames.clean(body.displayName) ?: return OrgJoinCreateOutcome.Invalid("displayName")
        val note = OneLineText.clean(body.note, OrgJoinStatus.MAX_NOTE_CHARS) ?: return OrgJoinCreateOutcome.Invalid("note")
        if (abs(nowMs - body.createdAtMs) > OrgJoinStatus.MAX_CLOCK_SKEW_MS) return OrgJoinCreateOutcome.Invalid("createdAtMs")
        // The proof covers the fields as sent, so cleaning can never make a signature cover text the device did not sign.
        val signed = HubAuth.orgJoinProofBytes(body.deviceId, body.subjectPublicKey, enrollment.serverId, body.displayName, body.note, body.createdAtMs)
        val proofOk = runCatching { JvmEcdsaVerifier.verify(key.encoded, signed, Base64.getDecoder().decode(body.proof)) }.getOrDefault(false)
        if (!proofOk) return OrgJoinCreateOutcome.Invalid("proof")

        val spkiSha256 = FlashCrypto.sha256FingerprintHex(body.subjectPublicKey)
        val pollToken = newSecret()
        return db.immediate { conn ->
            // Refuse a revoked key (same or different device id) only after proof verification, so no outsider learns anything.
            val keyRevoked = conn.scalarLong(
                "SELECT COUNT(*) FROM hub_devices WHERE subject_public_key = ? AND status = 'REVOKED'",
                body.subjectPublicKey,
            ) > 0
            if (keyRevoked) return@immediate OrgJoinCreateOutcome.Revoked
            // Only disclose AlreadyMember when the proof key matches the active member's stored key, so another key
            // cannot probe which organisations a colleague's deviceId belongs to.
            val activeKey = conn.queryOne(
                "SELECT subject_public_key FROM hub_devices WHERE device_id = ? AND status = 'ACTIVE'",
                body.deviceId,
            ) { it.getString(1) }
            if (activeKey != null && activeKey == body.subjectPublicKey) return@immediate OrgJoinCreateOutcome.AlreadyMember
            // A captured request replayed inside the clock window is refused: each create must be newer than the last.
            val newest = conn.queryOne(
                "SELECT MAX(proof_created_at_ms) AS newest FROM org_join_requests WHERE device_id = ?", body.deviceId,
            ) { it.longOrNull("newest") }
            if (newest != null && body.createdAtMs <= newest) return@immediate OrgJoinCreateOutcome.Invalid("createdAtMs")

            val waiting = conn.queryOne(
                "SELECT request_id, spki_sha256, expires_at_ms FROM org_join_requests WHERE device_id = ? AND status = 'pending'",
                body.deviceId,
            ) { Triple(it.getString(1), it.getString(2), it.getLong(3)) }
            if (waiting != null) {
                val (requestId, waitingKey, expiresAtMs) = waiting
                if (expiresAtMs > nowMs) {
                    if (waitingKey != spkiSha256) return@immediate OrgJoinCreateOutcome.AlreadyWaiting
                    conn.update(
                        "UPDATE org_join_requests SET poll_token_hash = ?, proof_created_at_ms = ? WHERE request_id = ?",
                        hashOf(pollToken), body.createdAtMs, requestId,
                    )
                    return@immediate OrgJoinCreateOutcome.Created(requestId, pollToken, expiresAtMs)
                }
                conn.update("UPDATE org_join_requests SET status = 'expired' WHERE request_id = ?", requestId)
            }
            val waitingCount = conn.scalarLong(
                "SELECT COUNT(*) FROM org_join_requests WHERE status = 'pending' AND expires_at_ms > ?", nowMs,
            )
            if (waitingCount >= MAX_PENDING) return@immediate OrgJoinCreateOutcome.TooManyWaiting

            val requestId = newRequestId()
            val expiresAtMs = nowMs + PENDING_TTL_MS
            conn.update(
                "INSERT INTO org_join_requests(request_id, device_id, subject_public_key, spki_sha256, display_name, note, status, " +
                    "poll_token_hash, created_at_ms, proof_created_at_ms, expires_at_ms, client_ip_hash) " +
                    "VALUES(?,?,?,?,?,?,'pending',?,?,?,?,?)",
                requestId, body.deviceId, body.subjectPublicKey, spkiSha256, name, note,
                hashOf(pollToken), nowMs, body.createdAtMs, expiresAtMs, clientAddressHash,
            )
            OrgJoinCreateOutcome.Created(requestId, pollToken, expiresAtMs)
        }
    }

    /** The applicant's view, or null for an unknown id **or** a wrong token (one answer, one code path). Read-only: takes no write lock. */
    fun poll(requestId: String, pollToken: String, nowMs: Long): OrgJoinPollView? = db.withConnection { conn ->
        val row = rowFor(conn, requestId, pollToken) ?: return@withConnection null
        val status = effectiveStatus(row.status, row.expiresAtMs, nowMs)
        val enrolToken = if (status == OrgJoinStatus.ACCEPTED) {
            row.sealedToken?.let { String(sealer.openBytes(it, tokenContext(row.requestId)), Charsets.UTF_8) }
        } else {
            null
        }
        OrgJoinPollView(status, row.expiresAtMs, enrolToken, row.rejectReason.takeIf { status == OrgJoinStatus.REJECTED })
    }

    /** The applicant withdraws a waiting request. */
    fun cancel(requestId: String, pollToken: String, nowMs: Long): OrgJoinDecision = db.immediate { conn ->
        rowFor(conn, requestId, pollToken) ?: return@immediate OrgJoinDecision.NotFound
        val changed = conn.update(
            "UPDATE org_join_requests SET status = 'cancelled' WHERE request_id = ? AND status = 'pending' AND expires_at_ms > ?",
            requestId, nowMs,
        )
        if (changed == 0) OrgJoinDecision.NotPending else OrgJoinDecision.Done(view(conn, requestId, nowMs)!!)
    }

    // ------------------------------------------------------------------------------------------------ administrator

    /** One page in `(created_at_ms, request_id)` order. [status] is one of [OrgJoinStatus.ALL]; a bad cursor is null. */
    fun list(status: String, cursor: String?, limit: Int, nowMs: Long): OrgJoinRequestPage? {
        require(status in OrgJoinStatus.ALL) { "unknown status" }
        require(limit in 1..MAX_PAGE) { "limit must be 1..$MAX_PAGE" }
        val after = if (cursor == null) {
            null
        } else {
            val position = KeysetCursor.decode(cursor) ?: return null
            (position.key.toLongOrNull() ?: return null) to position.tieBreak
        }
        val where = StringBuilder()
        val params = ArrayList<Any?>()
        when (status) {
            // Read the same way as one row: past its expiry a request is expired before the sweep has run.
            OrgJoinStatus.PENDING, OrgJoinStatus.ACCEPTED -> {
                where.append("status = ? AND expires_at_ms > ?")
                params += status
                params += nowMs
            }
            OrgJoinStatus.EXPIRED -> {
                where.append("(status = 'expired' OR (status IN ('pending','accepted') AND expires_at_ms <= ?))")
                params += nowMs
            }
            else -> {
                where.append("status = ?")
                params += status
            }
        }
        if (after != null) {
            where.append(" AND (created_at_ms > ? OR (created_at_ms = ? AND request_id COLLATE \"C\" > ?))")
            params += after.first
            params += after.first
            params += after.second
        }
        params += limit + 1
        val rows = db.withConnection { conn ->
            conn.query(
                "SELECT * FROM org_join_requests WHERE $where ORDER BY created_at_ms, request_id COLLATE \"C\" LIMIT ?",
                *params.toTypedArray(),
            ) { viewOf(it, nowMs) }
        }
        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { KeysetCursor.encode(it.createdAtMs.toString(), it.requestId) } else null
        return OrgJoinRequestPage(page, next)
    }

    /** How many requests wait for an answer now (the console's "Waiting to join"), read like [list] reads `pending`. */
    fun pendingCount(nowMs: Long): Int = db.withConnection { conn ->
        conn.queryOne("SELECT count(*) FROM org_join_requests WHERE status = ? AND expires_at_ms > ?", OrgJoinStatus.PENDING, nowMs) { it.getInt(1) }
    } ?: 0

    fun get(requestId: String, nowMs: Long): OrgJoinRequestView? = db.withConnection { conn -> view(conn, requestId, nowMs) }

    /**
     * Accepts a waiting request: in one transaction, a one-use invite with [role] in [departmentId] bound to the request's key
     * (valid [ACCEPTED_TTL_MS]), its token sealed into the row, and the status `accepted`. [role] is [DeviceCert.ROLE_MEMBER] or
     * [DeviceCert.ROLE_DEPT_ADMIN] (a department head, which needs a department); an administrator device is never minted here.
     * The caller has checked that [departmentId] exists. Throws what [EnrollmentService.validateInviteScope] throws when the
     * hub cannot issue that role.
     */
    fun accept(
        requestId: String,
        departmentId: String?,
        admin: String,
        nowMs: Long,
        role: String = DeviceCert.ROLE_MEMBER,
        departmentExists: (Connection, String) -> Boolean = { _, _ -> true },
    ): OrgJoinDecision {
        require(role in ACCEPT_ROLES) { "a join request is accepted as a member or a department head" }
        require(role != DeviceCert.ROLE_DEPT_ADMIN || departmentId != null) { "a department head needs a department" }
        val expiresAtMs = nowMs + ACCEPTED_TTL_MS
        enrollment.validateInviteScope(serverUrl, InviteScope(department = departmentId, role = role, expiry = expiresAtMs), nowMs)
        return db.immediate { conn ->
            if (departmentId != null && !departmentExists(conn, departmentId)) {
                return@immediate OrgJoinDecision.DepartmentNotFound
            }
            val row = conn.queryOne(
                "SELECT spki_sha256 FROM org_join_requests WHERE request_id = ? AND status = 'pending' AND expires_at_ms > ?",
                requestId, nowMs,
            ) { it.getString(1) }
            if (row == null) return@immediate notWaiting(conn, requestId)
            val token = enrollment.newInviteToken()
            val invite = identities.createInvite(
                conn, token, departmentId, role, emptySet(), emptySet(), expiresAtMs, 1, nowMs,
                note = "Join request ${requestId.take(8)}", createdBy = admin, boundSpkiSha256 = row,
            )
            conn.update(
                "UPDATE org_join_requests SET status = 'accepted', decided_at_ms = ?, decided_by = ?, department_id = ?, invite_id = ?, " +
                    "invite_token_sealed = ?, expires_at_ms = ? WHERE request_id = ? AND status = 'pending'",
                nowMs, admin, departmentId, invite.inviteId, sealer.sealBytes(token.toByteArray(Charsets.UTF_8), tokenContext(requestId)),
                expiresAtMs, requestId,
            )
            OrgJoinDecision.Done(view(conn, requestId, nowMs)!!)
        }
    }

    /** Rejects a waiting request with an optional [reason], already cleaned by the caller (0..[OrgJoinStatus.MAX_NOTE_CHARS]). */
    fun reject(requestId: String, reason: String, admin: String, nowMs: Long): OrgJoinDecision = db.immediate { conn ->
        val changed = conn.update(
            "UPDATE org_join_requests SET status = 'rejected', decided_at_ms = ?, decided_by = ?, reject_reason = ? " +
                "WHERE request_id = ? AND status = 'pending' AND expires_at_ms > ?",
            nowMs, admin, reason, requestId, nowMs,
        )
        if (changed == 0) notWaiting(conn, requestId) else OrgJoinDecision.Done(view(conn, requestId, nowMs)!!)
    }

    /** Rejects every waiting request that has not expired, returning how many were rejected. */
    fun rejectAllPending(reason: String, admin: String, nowMs: Long): Int = db.immediate { conn ->
        conn.update(
            "UPDATE org_join_requests SET status = 'rejected', decided_at_ms = ?, decided_by = ?, reject_reason = ? " +
                "WHERE status = 'pending' AND expires_at_ms > ?",
            nowMs, admin, reason, nowMs,
        )
    }

    // ------------------------------------------------------------------------------------------------ housekeeping

    /**
     * Pending past its expiry → expired. Accepted but not enrolled past its expiry → expired, its invite revoked and its
     * token dropped. Finished requests are deleted [RETENTION_MS] after their expiry.
     */
    fun sweep(nowMs: Long): OrgJoinSweep = db.immediate { conn ->
        val pending = conn.update("UPDATE org_join_requests SET status = 'expired' WHERE status = 'pending' AND expires_at_ms <= ?", nowMs)
        conn.update(
            "UPDATE hub_invites SET revoked_at = ? WHERE revoked_at IS NULL AND invite_id IN " +
                "(SELECT invite_id FROM org_join_requests WHERE status = 'accepted' AND expires_at_ms <= ?)",
            nowMs, nowMs,
        )
        val accepted = conn.update(
            "UPDATE org_join_requests SET status = 'expired', invite_token_sealed = NULL WHERE status = 'accepted' AND expires_at_ms <= ?",
            nowMs,
        )
        val purged = conn.update(
            "DELETE FROM org_join_requests WHERE status IN ('rejected','cancelled','expired','enrolled') AND expires_at_ms < ?",
            nowMs - RETENTION_MS,
        )
        OrgJoinSweep(pending, accepted, purged)
    }

    // ------------------------------------------------------------------------------------------------ internals

    private class Row(val requestId: String, val status: String, val expiresAtMs: Long, val sealedToken: ByteArray?, val rejectReason: String?)

    /** The row when [pollToken] is its token. Unknown ids compare against a fixed hash, so both misses take the same path. */
    private fun rowFor(conn: Connection, requestId: String, pollToken: String): Row? {
        val found = if (requestId.length in 1..MAX_ID_CHARS) {
            conn.queryOne(
                "SELECT request_id, status, expires_at_ms, invite_token_sealed, reject_reason, poll_token_hash FROM org_join_requests WHERE request_id = ?",
                requestId,
            ) { Row(it.getString(1), it.getString(2), it.getLong(3), it.getBytes(4), it.getString(5)) to it.getString(6) }
        } else {
            null
        }
        val stored = found?.second ?: DUMMY_HASH
        val matches = MessageDigest.isEqual(hashOf(pollToken).toByteArray(), stored.toByteArray())
        return found?.first?.takeIf { matches }
    }

    private fun notWaiting(conn: Connection, requestId: String): OrgJoinDecision =
        if (conn.scalarLong("SELECT COUNT(*) FROM org_join_requests WHERE request_id = ?", requestId) == 0L) {
            OrgJoinDecision.NotFound
        } else {
            OrgJoinDecision.NotPending
        }

    private fun view(conn: Connection, requestId: String, nowMs: Long): OrgJoinRequestView? =
        conn.queryOne("SELECT * FROM org_join_requests WHERE request_id = ?", requestId) { viewOf(it, nowMs) }

    private fun viewOf(rs: ResultSet, nowMs: Long) = OrgJoinRequestView(
        requestId = rs.getString("request_id"),
        deviceId = rs.getString("device_id"),
        displayName = rs.getString("display_name"),
        note = rs.getString("note"),
        status = effectiveStatus(rs.getString("status"), rs.getLong("expires_at_ms"), nowMs),
        createdAtMs = rs.getLong("created_at_ms"),
        expiresAtMs = rs.getLong("expires_at_ms"),
        decidedAtMs = rs.longOrNull("decided_at_ms"),
        decidedBy = rs.getString("decided_by"),
        departmentId = rs.getString("department_id"),
        rejectReason = rs.getString("reject_reason"),
    )

    private fun newSecret(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(SECRET_BYTES).also(random::nextBytes))

    private fun newRequestId(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(ID_BYTES).also(random::nextBytes))

    companion object {
        /** Waiting requests per organisation; the next create answers 429 (§9.2). */
        const val MAX_PENDING: Long = 500
        const val PENDING_TTL_MS: Long = 14L * 24 * 60 * 60 * 1000
        const val ACCEPTED_TTL_MS: Long = 7L * 24 * 60 * 60 * 1000

        /** How long a finished request stays readable (the applicant learns a rejection) before it is deleted. */
        const val RETENTION_MS: Long = 30L * 24 * 60 * 60 * 1000
        const val MAX_PAGE: Int = 100

        /** The roles an accepted request can enrol with: never an administrator device. */
        val ACCEPT_ROLES: Set<String> = setOf(DeviceCert.ROLE_MEMBER, DeviceCert.ROLE_DEPT_ADMIN)
        private const val SECRET_BYTES = 32
        private const val ID_BYTES = 16
        private const val MAX_ID_CHARS = 64

        private val DUMMY_HASH = hashOf("flash-org-join-no-such-request")

        private fun hashOf(secret: String): String =
            MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        private fun tokenContext(requestId: String) = "org_join_requests:$requestId:invite_token"

        private fun effectiveStatus(stored: String, expiresAtMs: Long, nowMs: Long): String =
            if ((stored == OrgJoinStatus.PENDING || stored == OrgJoinStatus.ACCEPTED) && expiresAtMs <= nowMs) OrgJoinStatus.EXPIRED else stored
    }
}

/** True when [text] has no unpaired UTF-16 surrogate (SCH-09). */
internal fun wellFormedUtf16(text: String?): Boolean {
    if (text == null) return true
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c.isHighSurrogate()) {
            if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return false
            i += 2
        } else {
            if (c.isLowSurrogate()) return false
            i++
        }
    }
    return true
}
