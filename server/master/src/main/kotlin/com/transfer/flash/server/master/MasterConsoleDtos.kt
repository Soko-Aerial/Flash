package com.transfer.flash.server.master

import kotlinx.serialization.Serializable

/*
 * The master console's JSON (MASTER-MULTITENANT-PLAN §7.7). It is the master's own API on the admin bind, never part of
 * the hub wire: a hub's devices never see it, so it lives here and not in `:core:hub-protocol`.
 */

@Serializable
data class MasterLoginRequest(val username: String = "", val password: String = "", val code: String = "")

@Serializable
data class MasterSessionDto(val username: String, val csrf: String, val expiresAtMs: Long)

@Serializable
data class MasterOrgDto(
    val orgId: Long,
    val slug: String,
    val displayName: String,
    /** `provisioning`, `active` or `suspended`. */
    val status: String,
    /** The step setting up stopped at, while [status] is `provisioning`. */
    val step: String? = null,
    /** `running`, `stopped` or `degraded`. */
    val runtime: String,
    val runtimeError: String? = null,
    /** Enrolled, not revoked devices; null while the hub is not running. */
    val devices: Long? = null,
    val maxDevices: Int,
    val listingAllowed: Boolean,
    val listedByOrg: Boolean,
    val createdAtMs: Long,
    /** `<public URL>/o/<slug>`. */
    val address: String,
)

@Serializable
data class MasterOrgListDto(val orgs: List<MasterOrgDto>, val publicUrl: String)

@Serializable
data class MasterCreateOrgRequest(val displayName: String = "", val slug: String = "", val maxDevices: Long = 0, val adminEmail: String = "")

/**
 * A console link the operator sees once (§7.5 step `ADMIN`, §7.7): the address it was made for, when it stops working, and
 * whether it was also emailed. With mail off the console shows `m_mail_off` next to it.
 */
@Serializable
data class MasterLinkDto(val email: String, val link: String, val expiresAtMs: Long, val mailSent: Boolean)

@Serializable
data class MasterOrgCreatedDto(val org: MasterOrgDto, val firstAdmin: MasterLinkDto? = null)

/** A refused field of the create form: [field] is `name`, `slug`, `maxDevices` or `adminEmail`. */
@Serializable
data class MasterFieldErrorDto(val code: String, val field: String, val message: String)

/** Setting up stopped at [step]; [message] is the plan's `m_org_retry` sentence. */
@Serializable
data class MasterOrgStoppedDto(val code: String, val org: MasterOrgDto, val step: String, val message: String)

@Serializable
data class MasterAdminDto(
    val username: String,
    val displayName: String,
    val role: String,
    val totpEnabled: Boolean,
    val disabled: Boolean,
    val locked: Boolean,
    val createdAtMs: Long,
    val email: String? = null,
    val lastLoginMs: Long? = null,
)

@Serializable
data class MasterOrgDetailDto(
    val org: MasterOrgDto,
    val suspendedReason: String? = null,
    val rootFingerprint: String? = null,
    val delegationSerial: Long? = null,
    val delegationValidToMs: Long? = null,
    /** True while the running hub has no administrator: the page offers "Add the first admin" (§15 M6 decision 7). */
    val firstAdminNeeded: Boolean = false,
    /** Null while the hub is not running: they are read from the hub itself. */
    val admins: List<MasterAdminDto>? = null,
)

@Serializable
data class MasterSuspendRequest(val reason: String = "")

@Serializable
data class MasterListingRequest(val allowed: Boolean = false)

@Serializable
data class MasterMaxDevicesRequest(val maxDevices: Long = 0)

@Serializable
data class MasterAuditEntryDto(val id: Long, val atMs: Long, val actor: String, val action: String, val target: String, val details: String)

@Serializable
data class MasterAuditPageDto(
    val entries: List<MasterAuditEntryDto>,
    val total: Long,
    val chainOk: Boolean,
    val firstBrokenId: Long? = null,
)

/** The operator's "Add the first admin" and "Change email" forms. */
@Serializable
data class MasterEmailRequest(val email: String = "")

/** The answer of an admin action; [link] is set when it made one. */
@Serializable
data class MasterAdminActionDto(val link: MasterLinkDto? = null)

/** One outbox row on the Mail page: the address masked, never the parameters. */
@Serializable
data class MasterMailRowDto(
    val id: Long,
    val orgId: Long? = null,
    val to: String,
    val template: String,
    val status: String,
    val attempts: Int,
    val lastError: String? = null,
    val createdAtMs: Long,
    val nextAttemptAtMs: Long,
    val sentAtMs: Long? = null,
)

/** The Mail page (§7.7): SMTP host and port only, and the newest rows. */
@Serializable
data class MasterMailDto(val configured: Boolean, val host: String? = null, val port: Int? = null, val rows: List<MasterMailRowDto>)

@Serializable
data class MasterMessageDto(val message: String)
