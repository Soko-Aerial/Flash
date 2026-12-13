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

/** `GET /monitor` (§7.9): the master process, its database, its mail and every organisation, read when asked. */
@Serializable
data class MasterMonitorDto(
    val generatedAtMs: Long,
    val host: MasterMonitorHostDto,
    val database: MasterMonitorDatabaseDto,
    val mail: MasterMonitorMailDto,
    val orgs: List<MasterMonitorOrgDto>,
)

@Serializable
data class MasterMonitorHostDto(
    val uptimeMs: Long,
    val heapUsedBytes: Long,
    val heapMaxBytes: Long,
    val threads: Int,
    val processors: Int,
    /** The machine's one-minute load average; null where the platform has none. */
    val loadAverage: Double? = null,
    /** This process's CPU use, 0.0–1.0; null where the JVM cannot tell. */
    val processCpu: Double? = null,
    /** Free and total bytes of the disk holding the data directory. */
    val diskFreeBytes: Long? = null,
    val diskTotalBytes: Long? = null,
    val version: String,
)

@Serializable
data class MasterMonitorDatabaseDto(val connections: Int? = null, val maxConnections: Int? = null, val masterBytes: Long? = null)

/** Counts over the most recent mail rows (the outbox keeps the latest [com.transfer.flash.server.mail.MailOutbox.MAX_RECENT]). */
@Serializable
data class MasterMonitorMailDto(val configured: Boolean, val queued: Int, val failed: Int, val sent: Int)

/** One organisation; every count is null while its hub is not running or did not answer in time. */
@Serializable
data class MasterMonitorOrgDto(
    val orgId: Long,
    val slug: String,
    val displayName: String,
    val status: String,
    val runtime: String,
    val runtimeError: String? = null,
    /** The hub's database answered an in-process probe within the time limit. */
    val answers: Boolean = false,
    val probeMs: Long? = null,
    val maxDevices: Int,
    val activeDevices: Long? = null,
    val revokedDevices: Long? = null,
    val onlineDevices: Int? = null,
    val waitingToJoin: Int? = null,
    val pendingInvites: Int? = null,
    val departments: Int? = null,
    val groups: Int? = null,
    val queuedMessages: Long? = null,
    val queuedBytes: Long? = null,
    val consoleAdmins: Int? = null,
    val delegationValidToMs: Long? = null,
    val databaseBytes: Long? = null,
    /** Both listing switches are on, so the organisation shows in the app's list. */
    val listed: Boolean = false,
)

// ------------------------------------------------------------------------------------------------- Cloudflare pool (Stream C)

/** "Add account" (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5). The token is never sent back. */
@Serializable
data class MasterCfAddRequest(val label: String = "", val accountId: String = "", val apiToken: String = "", val includedGb: Long = 1000) {
    override fun toString(): String = "MasterCfAddRequest($label)"
}

/** "Edit account": a missing field keeps its value; [apiToken] replaces the token after it is verified. */
@Serializable
data class MasterCfEditRequest(
    val label: String? = null,
    val includedGb: Long? = null,
    val warnPercent: Long? = null,
    val active: Boolean? = null,
    val apiToken: String? = null,
) {
    override fun toString(): String = "MasterCfEditRequest($label)"
}

/** An organisation that uses an account, with its usage in that account this month. */
@Serializable
data class MasterCfAssignedDto(
    val orgId: Long,
    val slug: String,
    val displayName: String,
    /** `primary` or `backup`. */
    val role: String,
    val egressBytes: Long,
    val ingressBytes: Long,
)

@Serializable
data class MasterCfAccountDto(
    val cfId: Long,
    val label: String,
    /** The first 8 characters of the Cloudflare account id. */
    val accountIdShort: String,
    val active: Boolean,
    val includedGb: Long,
    val warnPercent: Long,
    val lastCheckAtMs: Long? = null,
    /** The status of the last failed check (an HTTP status, `timeout`, `graphql`...); null when it worked. */
    val lastCheckError: String? = null,
    val egressBytes: Long,
    val ingressBytes: Long,
    /** Whole percent of [includedGb] used (egress, as billed); null when the account includes 0 GB. */
    val percentUsed: Int? = null,
    val warn: Boolean,
    /** "Other keys in this account". */
    val otherEgressBytes: Long,
    val orgs: List<MasterCfAssignedDto>,
)

/** The Cloudflare page and the Organisations tile, for [month] (`YYYY-MM`, UTC). */
@Serializable
data class MasterCfOverviewDto(
    val month: String,
    val accounts: List<MasterCfAccountDto>,
    val totalEgressBytes: Long,
    val totalIngressBytes: Long,
    /** Accounts past their warn percent this month. */
    val warnings: Int,
)

@Serializable
data class MasterCfChoiceDto(val cfId: Long, val label: String, val active: Boolean)

@Serializable
data class MasterCfMonthDto(val month: String, val egressBytes: Long, val ingressBytes: Long)

/** "Organisation detail → Cloudflare". [months] is newest first, 6 of them. */
@Serializable
data class MasterOrgCfDto(
    val primaryCfId: Long? = null,
    val backupCfId: Long? = null,
    val accounts: List<MasterCfChoiceDto>,
    val months: List<MasterCfMonthDto>,
)

@Serializable
data class MasterOrgCfRequest(val primaryCfId: Long? = null, val backupCfId: Long? = null)
