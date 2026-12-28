package com.transfer.flash.core.hubprotocol

import com.transfer.flash.core.common.annotation.FlashInternalApi

/**
 * The one place that names every path, header, version number and limit of the Flash enterprise-hub contract
 * (ADR-107, ADR-109). The `:server` routes and the client transports both reference these constants; neither side
 * may hard-code a path string.
 *
 * Public paths that already existed before the contract was extracted keep their spelling. Paths marked NEW
 * are defined here first and served by a later phase; a client must treat a 404 on them as "hub too old".
 */
@FlashInternalApi
public object HubContract {

    // ---- versions -------------------------------------------------------------------------------------------

    /** Relay wire version carried in the handshake frames (`v`). v1 was the unauthenticated query-string wire. */
    public const val RELAY_WIRE_VERSION: Int = 2

    /** REST API version, the `v1` in `/api/v1`. */
    public const val REST_API_VERSION: Int = 1

    // ---- paths ----------------------------------------------------------------------------------------------

    /** WebSocket relay endpoint. No query string carries identity (CLI-10): identity is proven by the handshake. */
    public const val PATH_RELAY: String = "/flash-relay"

    public const val PATH_API: String = "/api/v1"

    /** Browser landing page for an invite link (`GET`, existing; not part of the machine contract). */
    public const val PATH_ENROLL_LANDING: String = "/enroll"

    /** `GET` liveness probe (existing). The public body is [com.transfer.flash.core.hubprotocol.rest.HealthLite] at most. */
    public const val PATH_HEALTH: String = "/health"

    /** `GET` NEW: [com.transfer.flash.core.hubprotocol.rest.HubInfo]. Unauthenticated, no operational detail. */
    public const val PATH_HUB_INFO: String = "$PATH_API/hub"

    /**
     * The organisation's logo for an enrolled device (MASTER-MULTITENANT-PLAN §10.7): the PNG whose SHA-256 is
     * [com.transfer.flash.core.hubprotocol.rest.HubInfo.logoSha256], bearer only, 404 when there is none.
     */
    public const val PATH_HUB_LOGO: String = "$PATH_HUB_INFO/logo"

    /** `GET` or `POST` (existing, both spellings kept): returns an [com.transfer.flash.core.hubprotocol.rest.AuthChallengeResponse]. */
    public const val PATH_AUTH_CHALLENGE: String = "$PATH_API/auth/challenge"

    /** `POST` (existing path, new body): [com.transfer.flash.core.hubprotocol.rest.AuthVerifyRequest] -> bearer token. */
    public const val PATH_AUTH_VERIFY: String = "$PATH_API/auth/verify"

    /** `POST` (existing path, new body with proof of possession): single-use invite token -> device certificate. */
    public const val PATH_ENROLL: String = "$PATH_API/enroll"

    /** `POST` NEW: renewal with a valid or recently-expired certificate; returns a certificate with a NEW serial. */
    public const val PATH_ENROLL_RENEW: String = "$PATH_API/enroll/renew"

    /** `GET` NEW, Bearer: the signed [com.transfer.flash.core.hubprotocol.certs.RevocationList]. 404 when none was published yet. */
    public const val PATH_REVOCATIONS: String = "$PATH_API/revocations"

    /**
     * `POST`, Bearer: the authenticated device leaves the organisation (CLI-09). Answers [com.transfer.flash.core.hubprotocol.rest.OkResponse].
     * The hub revokes the device's certificate and drops its mailbox and directory entries.
     */
    public const val PATH_DEVICE_UNENROLL: String = "$PATH_API/device/unenroll"

    /**
     * `PUT`, Bearer: [com.transfer.flash.core.hubprotocol.rest.SealingKeyRequest] publishes the device's end-to-end sealing
     * public key with the identity-key signature that binds it to the device (ADR-121, ADR-124). The hub verifies the
     * binding before it stores or serves the key; it never sees a private key. Answers [com.transfer.flash.core.hubprotocol.rest.OkResponse].
     * `DELETE` removes the key (the device stops being a sealing recipient).
     */
    public const val PATH_DEVICE_SEALING_KEY: String = "$PATH_API/device/sealing-key"

    /**
     * `PUT`, Bearer: [com.transfer.flash.core.hubprotocol.rest.DeviceNameRequest] updates the authenticated device's
     * display name on the hub and its directory projection; answers
     * [com.transfer.flash.core.hubprotocol.rest.DeviceNameResponse] (or `409 ERR_CONFLICT` when admin-locked).
     */
    public const val PATH_DEVICE_NAME: String = "$PATH_API/device/name"

    /**
     * `GET` lists the step-up approvals waiting for THIS device; `POST <path>/{challengeId}` submits its signature (ADR-131, FO-14).
     * Only an administrator's enrolled approver phone gets any: for every other device the list is empty and a submit is refused.
     */
    public const val PATH_APPROVALS: String = "$PATH_API/approvals"

    /** `GET`, Bearer (existing path): departments. */
    public const val PATH_DIRECTORY_DEPARTMENTS: String = "$PATH_API/directory/departments"

    /** `GET`, Bearer (existing path): groups visible to the authenticated principal. */
    public const val PATH_DIRECTORY_GROUPS: String = "$PATH_API/directory/groups"

    /** `GET`, Bearer (existing path): members of `?departmentId=`. */
    public const val PATH_DIRECTORY_MEMBERS: String = "$PATH_API/directory/members"

    /** `GET`, Bearer (Plan A2): org-wide people list `?cursor=&limit=&q=&departmentId=`. */
    public const val PATH_DIRECTORY_PEOPLE: String = "$PATH_API/directory/people"

    /** `GET`, Bearer: [com.transfer.flash.core.hubprotocol.rest.DirectorySyncDto] synchronisation stream. */
    public const val PATH_DIRECTORY_SYNC: String = "$PATH_API/directory/sync"

    /** `POST`, Bearer (existing path): [com.transfer.flash.core.hubprotocol.rest.JoinRequestBody]. */
    public const val PATH_GROUP_JOIN_REQUEST: String = "$PATH_API/groups/join-request"

    /** `GET`, Bearer, group admin only. NEW: pending [com.transfer.flash.core.hubprotocol.rest.JoinRequestDto] list (`?groupId=`). */
    public const val PATH_GROUP_JOIN_REQUESTS: String = "$PATH_API/groups/join-requests"

    /** `POST`, Bearer, group admin only. NEW: [com.transfer.flash.core.hubprotocol.rest.JoinDecisionBody]. */
    public const val PATH_GROUP_JOIN_DECISION: String = "$PATH_API/groups/join-requests/decision"

    /** `GET`, Bearer: [com.transfer.flash.core.hubprotocol.rest.MeDto], the caller's own directory identity (hub-derived, never client-asserted). */
    public const val PATH_DIRECTORY_ME: String = "$PATH_API/directory/me"

    /** `GET`, Bearer (HR9): [com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto] short-lived ICE/TURN credentials and media policy. */
    public const val PATH_CALL_ICE: String = "$PATH_API/calls/ice-config"

    /** Stream C (C3, ADR-398): Cloudflare Realtime SFU control-plane routes under `/api/v1/calls/{callId}/sfu/...`. */
    public const val PATH_CALLS: String = "$PATH_API/calls"
    public const val PATH_CALL_SFU_SESSION: String = "$PATH_CALLS/{callId}/sfu/session"
    public const val PATH_CALL_SFU_PUBLISH: String = "$PATH_CALLS/{callId}/sfu/publish"
    public const val PATH_CALL_SFU_SUBSCRIBE: String = "$PATH_CALLS/{callId}/sfu/subscribe"
    public const val PATH_CALL_SFU_RENEGOTIATE: String = "$PATH_CALLS/{callId}/sfu/renegotiate"
    public const val PATH_CALL_SFU_UNSUBSCRIBE: String = "$PATH_CALLS/{callId}/sfu/unsubscribe"
    public const val PATH_CALL_SFU_LEAVE: String = "$PATH_CALLS/{callId}/sfu/leave"

    public fun pathCallSfuSession(callId: String): String = "$PATH_CALLS/${sfuCallSegment(callId)}/sfu/session"
    public fun pathCallSfuPublish(callId: String): String = "$PATH_CALLS/${sfuCallSegment(callId)}/sfu/publish"
    public fun pathCallSfuSubscribe(callId: String): String = "$PATH_CALLS/${sfuCallSegment(callId)}/sfu/subscribe"
    public fun pathCallSfuRenegotiate(callId: String): String = "$PATH_CALLS/${sfuCallSegment(callId)}/sfu/renegotiate"
    public fun pathCallSfuUnsubscribe(callId: String): String = "$PATH_CALLS/${sfuCallSegment(callId)}/sfu/unsubscribe"
    public fun pathCallSfuLeave(callId: String): String = "$PATH_CALLS/${sfuCallSegment(callId)}/sfu/leave"

    /**
     * SCH-07 (review 2026-12-17): the call id is one path segment. An id with `/`, `?`, `#`, `%` or `\`, a dot segment,
     * a blank or an over-long id would reach another endpoint with the bearer, so it is refused here.
     */
    private fun sfuCallSegment(callId: String): String {
        require(callId.isNotBlank() && callId.length <= MAX_ID_LENGTH) { "invalid call id" }
        require(callId != "." && callId != "..") { "invalid call id" }
        require(callId.none { it in "/?#%\\" || it.isWhitespace() || it.code < 0x20 }) { "invalid call id" }
        return callId
    }

    /** Feature token advertised by hubs and clients that support E2EE group calls over Cloudflare Realtime SFU (C3, ADR-398). */
    public const val FEATURE_CALL_SFU: String = "sfu1"

    /** Maximum SDP string size accepted on SFU publish/renegotiate/unsubscribe requests (64 KiB, plan §6.2). */
    public const val MAX_SFU_SDP_BYTES: Int = 64 * 1024

    /** Maximum local tracks one member may publish in an SFU call (plan §6.2). */
    public const val MAX_SFU_PUBLISHED_TRACKS: Int = 4

    /** Relay HELLO/WELCOME feature flag advertising short-lived authenticated off-LAN call signaling. */
    public const val FEATURE_HUB_CALLING: String = "hub_calling.v1"

    /** Default lifetime of an ephemeral `FLASH_CALL_SIGNAL` frame. */
    public const val CALL_SIGNAL_DEFAULT_TTL_MS: Long = 30_000L

    /** Hard ceiling for `FLASH_CALL_SIGNAL.ttlMs`; longer signals are rejected as stale/oversized leases. */
    public const val CALL_SIGNAL_MAX_TTL_MS: Long = 60_000L

    /**
     * `POST`, Bearer, organisation admin or the department's admin: [com.transfer.flash.core.hubprotocol.rest.CreateDepartmentBody] (create).
     * Departments and groups are also administered from the admin console (`/admin/api/v1`); these are the device-side equivalents.
     */
    public const val PATH_DEPARTMENTS: String = "$PATH_API/departments"

    /** `POST` create ([com.transfer.flash.core.hubprotocol.rest.CreateGroupBody]), `PUT /{id}` update, `DELETE /{id}` delete; Bearer, group/department/organisation admin as the directory rules say. */
    public const val PATH_GROUPS: String = "$PATH_API/groups"
    public const val PATH_GROUP_CREATE_WITH_MEMBERS: String = "$PATH_GROUPS/create-with-members"
    public const val PATH_GROUP_JOIN_LINKS: String = "$PATH_GROUPS/join-links"
    public const val PATH_GROUP_JOIN_LINK_RESOLVE: String = "$PATH_GROUP_JOIN_LINKS/resolve"

    /** `POST`, Bearer, group admin: [com.transfer.flash.core.hubprotocol.rest.GroupMemberBody] adds or removes a member. */
    public const val PATH_GROUP_MEMBERS: String = "$PATH_API/groups/members"

    /** `GET`, `POST`: announcements feed and posting (Plan A3, ADR-138). */
    public const val PATH_ANNOUNCEMENTS: String = "$PATH_API/announcements"

    /** Admin console announcements routes (Plan A3). */
    public const val PATH_ADMIN_ANNOUNCEMENTS: String = "/admin/api/v1/announcements"

    /** Feature capability for announcement push over WebSocket relay (Plan A3 §3.7). */
    public const val FEATURE_ANNOUNCEMENTS_V1: String = "ann1"

    /** Feature capability & relay envelope type for E2EE Hub-relayed group messages (HR10). */
    public const val FEATURE_GROUP_E2EE: String = "hge1"
    public const val GROUP_SEALED_ENVELOPE_TYPE: String = "GROUP_SEALED_V1"
    public const val GROUP_FRAME_TYPE: String = "GROUP_FRAME"
    public const val LEGACY_GROUP_FRAME_TYPE: String = "GROUP_MSG"
    public const val GROUP_E2EE_REQUIRED: String = "E2EE_REQUIRED"
    public const val GROUP_E2EE_HUB_INSPECTABLE: String = "HUB_INSPECTABLE"

    // ---- sealed files (ADR-215) -----------------------------------------------------------------------------

    /**
     * `POST` creates a sealed upload; `/{fileId}` reads or cancels it; `/{fileId}/chunks/{index}` moves bytes;
     * `/{fileId}/complete` finishes the upload. See `docs/plans/HUB-FILES-PLAN.md`.
     */
    public const val PATH_FILES: String = "$PATH_API/files"

    /**
     * The master's signed organisation list (MASTER-MULTITENANT-PLAN §8.2): `GET` with `q`, `cursor` and `limit` answers
     * [com.transfer.flash.core.hubprotocol.rest.OrgListingPageDto]; `GET /{slug}` one entry. Served by the master's front
     * door only, never by a hub.
     */
    public const val PATH_ORGS: String = "$PATH_API/orgs"

    /**
     * A device that is not a member asks an organisation to let it in (MASTER-MULTITENANT-PLAN §9.2): `POST` creates,
     * `GET /{id}` and `DELETE /{id}` read or cancel with the poll token in
     * [com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus.POLL_TOKEN_HEADER]. Answered only by a hub a master runs;
     * creation only while the organisation is listed.
     */
    public const val PATH_ORG_JOIN_REQUESTS: String = "$PATH_API/org-join-requests"

    /** Largest body a client may send to `PUT .../chunks/{index}`, and the largest chunk size it may declare. */
    public const val MAX_CHUNK_BYTES: Int = 1024 * 1024

    /** Most chunks one file may be split into (a 1 MiB chunk size gives 4 GiB; the byte cap is what actually binds). */
    public const val MAX_FILE_CHUNKS: Int = 4096

    /** Default cap on one file; the administrator may change it (`maxFileBytes` in the console). */
    public const val DEFAULT_MAX_FILE_BYTES: Long = 50L * 1024 * 1024

    /** Highest value an administrator may set for `maxFileBytes` (a hub is not a file server). */
    public const val MAX_FILE_BYTES_CEILING: Long = 2L * 1024 * 1024 * 1024

    /** Smallest value an administrator may set for `maxFileBytes` (one chunk). */
    public const val MIN_FILE_BYTES_FLOOR: Long = MAX_CHUNK_BYTES.toLong()

    /**
     * Bytes the client's sealing adds to every chunk (the AES-GCM tag, `HubFileSealing`). The hub allows
     * `maxFileBytes + chunkCount * SEALED_CHUNK_OVERHEAD_BYTES` of ciphertext, so `maxFileBytes` is the largest PLAINTEXT
     * file a member may send: "50 MB" in the console means a 50 MB file goes through, not 800 bytes less.
     */
    public const val SEALED_CHUNK_OVERHEAD_BYTES: Int = 16

    /** Optional `PUT .../chunks/{index}` header: 64 lowercase hex, the SHA-256 of the body, compared by the hub. */
    public const val HEADER_CHUNK_SHA256: String = "X-Flash-Chunk-Sha256"


    // ---- headers --------------------------------------------------------------------------------------------

    public const val HEADER_AUTHORIZATION: String = "Authorization"
    public const val BEARER_PREFIX: String = "Bearer "
    public const val HEADER_RETRY_AFTER: String = "Retry-After"

    /** Optional request header; the server echoes it (or invents one) into [com.transfer.flash.core.hubprotocol.rest.ErrorBody.correlationId]. */
    public const val HEADER_CORRELATION_ID: String = "X-Correlation-Id"

    // ---- timing ---------------------------------------------------------------------------------------------

    /** Both ends give up on an unfinished relay handshake after this long (REL-04, CLI-08). */
    public const val HANDSHAKE_TIMEOUT_MS: Long = 10_000L

    /** A REST or relay server nonce is valid this long and for ONE use. */
    public const val CHALLENGE_TTL_SECONDS: Long = 60L

    /** Lifetime of the opaque bearer token returned by `/auth/verify`. */
    public const val BEARER_TTL_SECONDS: Long = 15L * 60L

    /** Renewal opens this long BEFORE the certificate's `validTo`... */
    public const val RENEW_EARLY_WINDOW_MS: Long = 24L * 60L * 60L * 1000L

    /** ...and stays open this long AFTER it (the server may configure a different grace; these are the defaults). */
    public const val RENEW_GRACE_MS: Long = 72L * 60L * 60L * 1000L

    /** Clock-skew tolerance applied at both ends of every validity window. */
    public const val CLOCK_SKEW_MS: Long = 60_000L

    // ---- message freshness (SEC-D15-02) ----------------------------------------------------------------------

    /**
     * How long a hub mailbox keeps an undelivered message, by default (`ServerConfig.mailboxTtlDays` is 7). A hub
     * announces its own value in [com.transfer.flash.core.hubprotocol.relay.RelayLimits.mailboxTtlMs]; this is what a
     * client assumes when the hub announced none (an older hub).
     */
    public const val DEFAULT_MAILBOX_TTL_MS: Long = 7L * 24L * 60L * 60L * 1000L

    /**
     * Slack added to the mailbox retention before a recipient calls a delivery stale: clock difference between two
     * devices and the queue-to-socket delay. Without it, a message delivered at the very end of its retention would be
     * refused by a slightly fast clock.
     */
    public const val MESSAGE_AGE_GRACE_MS: Long = 5L * 60L * 1000L

    // ---- sizes (REL-04, SEC-16) -----------------------------------------------------------------------------

    /** Largest relay text frame, in UTF-8 bytes, in either direction. Both WebSocket stacks set this as `maxFrameSize`. */
    public const val MAX_FRAME_BYTES: Int = 256 * 1024

    /** Largest `payload` of one `FLASH_RELAY`/`FLASH_DELIVER`, in UTF-8 bytes. */
    public const val MAX_PAYLOAD_BYTES: Int = 64 * 1024

    /** Largest frame accepted before the handshake completes (a HELLO with a certificate chain is a few KiB). */
    public const val MAX_HANDSHAKE_FRAME_BYTES: Int = 16 * 1024

    /** Largest REST request or response body, in UTF-8 bytes. */
    public const val MAX_REST_BODY_BYTES: Int = 64 * 1024

    /**
     * Largest `GET /api/v1/directory/sync` response body, in UTF-8 bytes (DIR-04). Only this route may exceed
     * [MAX_REST_BODY_BYTES]: one signed member statement is ~600 bytes, so a 64 KiB bound refused a page of ~110 members.
     * The client passes it explicitly to the decoder; every other REST body keeps the 64 KiB default.
     */
    public const val MAX_DIRECTORY_SYNC_BODY_BYTES: Int = 2 * 1024 * 1024

    /**
     * SCH-10 (review 2026-12-17): body cap for one org-listing page. Fifty entries at their declared per-field caps
     * (2048-char hub URL, name, description, signature) reach about 195 KiB of JSON; at 64 KiB a legal page read as
     * "offline".
     */
    public const val MAX_ORG_LIST_BODY_BYTES: Int = 256 * 1024

    /**
     * What the hub spends on `members` in one directory sync page, in encoded bytes. The rest of a page (departments,
     * removals, up to [MAX_DIRECTORY_SYNC_ROSTERS] rosters, the delegation chain) is bounded separately and fits in the
     * remainder of [MAX_DIRECTORY_SYNC_BODY_BYTES]: a hub must never emit a body its own client is defined to refuse.
     */
    public const val DIRECTORY_SYNC_MEMBER_BUDGET_BYTES: Int = 1024 * 1024

    /** Members a device asks for per directory sync page (about 115 KB); the hub may return fewer to honour the byte budget. */
    public const val DIRECTORY_SYNC_PAGE_LIMIT: Int = 200

    /** Most group rosters one directory sync carries; a device in more groups gets `rostersTruncated = true`. */
    public const val MAX_DIRECTORY_SYNC_ROSTERS: Int = 64

    /** Longest identifier (device id, message id, group id, nonce) accepted in any field. */
    public const val MAX_ID_LENGTH: Int = 128

    /** Longest display name accepted in any field. */
    public const val MAX_NAME_LENGTH: Int = 128
}

/**
 * Closed set of machine-readable error codes. Appear in relay `FLASH_ERROR.code`, in REST
 * [com.transfer.flash.core.hubprotocol.rest.ErrorBody.code] and in logs. A code never carries raw exception text.
 */
@FlashInternalApi
public object HubErrorCodes {
    /** Authentication failed: bad signature, unknown or untrusted issuer, malformed credentials. */
    public const val ERR_AUTH: String = "ERR_AUTH"

    /** The device certificate (or the delegation above it) is revoked. Terminal for the client until re-enrolled. */
    public const val ERR_REVOKED: String = "ERR_REVOKED"

    /** The device certificate (or its delegation) is outside its validity window. Renew, do not retry blindly. */
    public const val ERR_EXPIRED: String = "ERR_EXPIRED"

    public const val ERR_RATE_LIMIT: String = "ERR_RATE_LIMIT"
    public const val ERR_TOO_LARGE: String = "ERR_TOO_LARGE"

    /** The frame or body is malformed, out of sequence or of an unknown type. */
    public const val ERR_PROTOCOL: String = "ERR_PROTOCOL"

    public const val ERR_UNSUPPORTED_VERSION: String = "ERR_UNSUPPORTED_VERSION"

    /** The handshake did not finish within [HubContract.HANDSHAKE_TIMEOUT_MS]. */
    public const val ERR_HANDSHAKE_TIMEOUT: String = "ERR_HANDSHAKE_TIMEOUT"

    /** The caller is not a member of the group/department the request names. */
    public const val ERR_NOT_MEMBER: String = "ERR_NOT_MEMBER"

    /** The addressed device is not enrolled in this realm. */
    public const val ERR_UNKNOWN_RECIPIENT: String = "ERR_UNKNOWN_RECIPIENT"

    public const val ERR_QUOTA_EXCEEDED: String = "ERR_QUOTA_EXCEEDED"
    public const val ERR_FORBIDDEN: String = "ERR_FORBIDDEN"

    /** Enrolment: the hub's delegation does not include the scope needed to issue the invite's role (ERROR-400). */
    public const val ERR_ROLE_NOT_ALLOWED: String = "ERR_ROLE_NOT_ALLOWED"
    public const val ERR_NOT_FOUND: String = "ERR_NOT_FOUND"
    public const val ERR_CONFLICT: String = "ERR_CONFLICT"
    public const val ERR_PIN_LIMIT: String = "ERR_PIN_LIMIT"

    /** Request-level validation failure (REST). */
    public const val ERR_BAD_REQUEST: String = "ERR_BAD_REQUEST"

    public const val ERR_INTERNAL: String = "ERR_INTERNAL"

    /**
     * A master's organisation is temporarily unreachable: its hub is not running (503) or did not answer the front door
     * (502). Retry later (MASTER-MULTITENANT-PLAN §7.6).
     */
    public const val ERR_UNAVAILABLE: String = "ERR_UNAVAILABLE"

    /** Codes after which a client must NOT reconnect on its own. */
    public val TERMINAL: Set<String> = setOf(ERR_REVOKED, ERR_UNSUPPORTED_VERSION)
}
