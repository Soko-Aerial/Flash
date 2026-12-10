package com.transfer.flash.core.hubprotocol.rest

import com.transfer.flash.core.common.annotation.FlashInternalApi
import kotlinx.serialization.Serializable

/**
 * `POST /api/v1/org-join-requests` (MASTER-MULTITENANT-PLAN §9.2, M5): a device that is not a member asks an organisation
 * to let it in. [proof] is Base64 DER ECDSA by the key in [subjectPublicKey] over `HubAuth.orgJoinProofBytes(deviceId,
 * subjectPublicKey, serverId, displayName, note, createdAtMs)`, so the request names a key its sender holds, and the
 * invite an administrator's accept mints can be bound to it.
 */
@FlashInternalApi
@Serializable
public data class OrgJoinRequestCreateDto(
    public val deviceId: String,
    public val subjectPublicKey: String,
    public val displayName: String,
    public val note: String = "",
    public val createdAtMs: Long,
    public val proof: String,
)

/** `201` answer to a create. Keep [pollToken] secret: it is the only way to read the result or cancel the request. */
@FlashInternalApi
@Serializable
public data class OrgJoinRequestCreatedDto(
    public val requestId: String,
    public val pollToken: String,
    public val status: String = OrgJoinStatus.PENDING,
    public val expiresAtMs: Long,
)

/**
 * `GET /api/v1/org-join-requests/{id}` with `X-Flash-Poll-Token`. [enrolToken] is present only while [status] is
 * [OrgJoinStatus.ACCEPTED]: the device enrols with it at `POST /api/v1/enroll`, with the same key it asked with.
 * [rejectReason] is the administrator's optional reason, present only when [status] is [OrgJoinStatus.REJECTED].
 */
@FlashInternalApi
@Serializable
public data class OrgJoinRequestStatusDto(
    public val status: String,
    public val expiresAtMs: Long,
    public val enrolToken: String? = null,
    public val rejectReason: String? = null,
)

/** The states of a join request on the wire and in the tenant database. */
@FlashInternalApi
public object OrgJoinStatus {
    public const val PENDING: String = "pending"
    public const val ACCEPTED: String = "accepted"
    public const val REJECTED: String = "rejected"
    public const val CANCELLED: String = "cancelled"
    public const val EXPIRED: String = "expired"
    public const val ENROLLED: String = "enrolled"

    public val ALL: Set<String> = setOf(PENDING, ACCEPTED, REJECTED, CANCELLED, EXPIRED, ENROLLED)

    /** The header that carries the poll token. Never `Authorization`: the hub's gate reads that as a device bearer. */
    public const val POLL_TOKEN_HEADER: String = "X-Flash-Poll-Token"

    /** Longest [OrgJoinRequestCreateDto.note] and reject reason, in code points after cleaning. */
    public const val MAX_NOTE_CHARS: Int = 200

    /** How far [OrgJoinRequestCreateDto.createdAtMs] may be from the hub's clock. */
    public const val MAX_CLOCK_SKEW_MS: Long = 5L * 60 * 1000

    /**
     * The two `409 ERR_CONFLICT` answers of a create (§9.2) differ only in their message, so both sides read these. The
     * app shows its own sentence for each; these are the wire's.
     */
    public const val CONFLICT_ALREADY_MEMBER: String = "This device is already a member."
    public const val CONFLICT_ALREADY_WAITING: String = "A request from this device is already waiting."
}
