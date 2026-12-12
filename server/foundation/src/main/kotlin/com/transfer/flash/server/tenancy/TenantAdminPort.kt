package com.transfer.flash.server.tenancy

/**
 * What the master may do to an organisation's console administrators (MASTER-MULTITENANT-PLAN §7.8). It is the reverse of
 * [MasterHooks]: master → hub, in process. `:server:admin` implements it over the hub's own admin store, and the master
 * reaches each organisation's instance through its tenant runtime.
 *
 * Every call that names an existing administrator takes its immutable username (M6 explain-back decision 5), which the master
 * reads from [listAdmins], so a concurrent email change can not redirect an action. The links the calls return are shown once
 * to the master's operator, because mail may be off or land in spam (§7.5 step `ADMIN`).
 */
interface TenantAdminPort {
    /** Every console administrator of the organisation, oldest first. */
    suspend fun listAdmins(): List<AdminSummary>

    /** Clears the sign-in lockout of [username]. Returns false when no such administrator exists. */
    suspend fun unlock(username: String): Boolean

    /**
     * Creates the organisation's first administrator: role `ORG_ADMIN`, the normalised [email], no password yet, and a 72-hour
     * setup link (§7.5 step `ADMIN`). Repeating it for the same address while that administrator still has no password issues
     * a fresh link and voids the older one, so a Retry after a crash is safe. Returns null when the organisation already has
     * another administrator.
     */
    suspend fun createFirstAdmin(email: String): AdminLink?

    /** A new [purpose] link for [username], voiding its older unused ones; null when no such administrator exists. */
    suspend fun createLink(username: String, purpose: AdminLinkPurpose): AdminLink?

    /**
     * Moves [username]'s sign-in email to the normalised [newEmail] and ends every session of that administrator (§7.7 "Change
     * email"). The master reserves the address in its own index first and releases it when this does not answer
     * [AdminEmailChange.Changed].
     */
    suspend fun changeEmail(username: String, newEmail: String): AdminEmailChange

    /** Turns [username]'s authenticator codes off (§7.7, the only way to recover a lost one); null when no such administrator exists. */
    suspend fun removeTotp(username: String): AdminSummary?

    /** Devices enrolled and not revoked: a device limit below this is refused (§7.5). */
    suspend fun activeDevices(): Long

    /** The organisation's numbers for the master's Monitoring page (§7.9); null when this hub cannot tell. */
    suspend fun stats(): TenantStats? = null
}

/** The links the master asks a hub for (§10.2); an email-change link is only ever asked for by the administrator. */
enum class AdminLinkPurpose { SETUP, RESET }

/** A one-time console link for [username] at [email], which works until [expiresAtMs]. */
data class AdminLink(val username: String, val email: String, val link: String, val expiresAtMs: Long)

/** The result of [TenantAdminPort.changeEmail]. */
sealed interface AdminEmailChange {
    /** Done; [oldEmail] was the address before (null for an administrator that had none). */
    data class Changed(val oldEmail: String?) : AdminEmailChange

    /** Another administrator of this organisation has the address. */
    data object Taken : AdminEmailChange

    data object NotFound : AdminEmailChange
}

/**
 * One administrator as the master console shows it. A FULL administrator always has an authenticator; a SIMPLE one may not
 * (§10.1). [email] is the SIMPLE sign-in email (null on a FULL hub), [lastLoginMs] the last successful sign-in.
 */
data class AdminSummary(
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
