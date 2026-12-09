package com.transfer.flash.server.tenancy

/**
 * What the master may do to an organisation's console administrators (MASTER-MULTITENANT-PLAN §7.8). It is the reverse of
 * [MasterHooks]: master → hub, in process. `:server:admin` implements it over the hub's own admin store, and the master
 * reaches each organisation's instance through its tenant runtime.
 *
 * M3 can list the administrators, unlock one, read the first-run setup code and count the enrolled devices. Creating the first admin by email, setup and reset links, changing an
 * email and removing an authenticator need the SIMPLE console identity (§10.1a) and arrive in M6 (§15, M3 explain-back
 * decision 3). Until then administrators are named by their console username.
 */
interface TenantAdminPort {
    /** Every console administrator of the organisation, oldest first. */
    suspend fun listAdmins(): List<AdminSummary>

    /** Clears the sign-in lockout of [username]. Returns false when no such administrator exists. */
    suspend fun unlock(username: String): Boolean

    /**
     * The hub's one-time first-run setup code while it has no administrator, else null. The master shows it to its
     * operator, because a hub under a master never prints it (§15 M3 decision 2; M6 replaces it with an emailed link).
     */
    suspend fun setupCode(): String?

    /** Devices enrolled and not revoked: a device limit below this is refused (§7.5). */
    suspend fun activeDevices(): Long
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
