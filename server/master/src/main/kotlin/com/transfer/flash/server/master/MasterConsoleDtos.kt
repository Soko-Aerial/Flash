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
data class MasterCreateOrgRequest(val displayName: String = "", val slug: String = "", val maxDevices: Long = 0)

@Serializable
data class MasterSetupDto(val address: String, val code: String)

@Serializable
data class MasterOrgCreatedDto(val org: MasterOrgDto, val setup: MasterSetupDto? = null)

/** A refused field of the create form: [field] is `name`, `slug` or `maxDevices`. */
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
)

@Serializable
data class MasterOrgDetailDto(
    val org: MasterOrgDto,
    val suspendedReason: String? = null,
    val rootFingerprint: String? = null,
    val delegationSerial: Long? = null,
    val delegationValidToMs: Long? = null,
    /** Shown while the organisation has no administrator (§15 M3 decision 2). */
    val setup: MasterSetupDto? = null,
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
