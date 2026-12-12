package com.transfer.flash.server.admin

import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.tenancy.AdminEmailChange
import com.transfer.flash.server.tenancy.AdminLink
import com.transfer.flash.server.tenancy.AdminLinkPurpose
import com.transfer.flash.server.tenancy.AdminSummary
import com.transfer.flash.server.tenancy.TenantAdminPort
import com.transfer.flash.server.tenancy.TenantStats
import com.transfer.flash.server.text.ConsoleEmail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * The master's view of this hub's console administrators (MASTER-MULTITENANT-PLAN §7.8). The runtime builds one per hub from
 * its [AdminAuthService] and [ConsoleAccounts]. The master audits what it does through it; this hub's audit log records each
 * change too, with the actor `master`, so the organisation sees that its operator acted.
 */
class AdminTenantPort(
    private val admins: AdminAuthService,
    private val accounts: ConsoleAccounts,
    private val audit: AuditLogger,
    private val identities: IdentityStore,
    /** Reads the hub's numbers for [stats]; the runtime passes it, because the counts live in stores this module does not own. */
    private val readStats: (() -> TenantStats)? = null,
) : TenantAdminPort {

    override suspend fun stats(): TenantStats? = readStats?.let { read -> runInterruptible(Dispatchers.IO) { read() } }

    override suspend fun listAdmins(): List<AdminSummary> = withContext(Dispatchers.IO) { admins.listAdmins().map(::summary) }

    override suspend fun unlock(username: String): Boolean = withContext(Dispatchers.IO) {
        val admin = admins.listAdmins().firstOrNull { it.username.equals(username.trim(), ignoreCase = true) } ?: return@withContext false
        admins.resetLockout(admin.username)
        audit.log(MASTER, "admin.unlock", "username=${admin.username}")
        true
    }

    override suspend fun createFirstAdmin(email: String): AdminLink? = withContext(Dispatchers.IO) {
        val address = requireNotNull(ConsoleEmail.normalize(email)) { "not an email address" }
        val created = accounts.createFirstAdmin(address) ?: return@withContext null
        audit.log(MASTER, "admin.create", "admin=${created.admin.username} role=${created.admin.role} email=${ConsoleEmail.mask(address)} first=true")
        AdminLink(created.admin.username, address, accounts.linkUrl(LinkPurpose.SETUP, created.link.token), created.link.expiresAtMs)
    }

    override suspend fun createLink(username: String, purpose: AdminLinkPurpose): AdminLink? = withContext(Dispatchers.IO) {
        val admin = admins.getAdmin(username) ?: return@withContext null
        val email = admin.email ?: return@withContext null
        val kind = when (purpose) {
            AdminLinkPurpose.SETUP -> LinkPurpose.SETUP
            AdminLinkPurpose.RESET -> LinkPurpose.RESET
        }
        val link = accounts.createLink(admin.username, kind, null, LINK_BY_MASTER)
        audit.log(MASTER, "admin.link", "admin=${admin.username} purpose=${kind.dbValue}")
        AdminLink(admin.username, email, accounts.linkUrl(kind, link.token), link.expiresAtMs)
    }

    override suspend fun changeEmail(username: String, newEmail: String): AdminEmailChange = withContext(Dispatchers.IO) {
        val address = requireNotNull(ConsoleEmail.normalize(newEmail)) { "not an email address" }
        val admin = admins.getAdmin(username) ?: return@withContext AdminEmailChange.NotFound
        if (admin.email == address) return@withContext AdminEmailChange.Changed(address)
        if (!accounts.setEmail(admin.username, address)) return@withContext AdminEmailChange.Taken
        audit.log(MASTER, "admin.email.change", "admin=${admin.username} ${admin.email?.let(ConsoleEmail::mask)} -> ${ConsoleEmail.mask(address)}")
        AdminEmailChange.Changed(admin.email)
    }

    override suspend fun removeTotp(username: String): AdminSummary? = withContext(Dispatchers.IO) {
        val admin = admins.getAdmin(username) ?: return@withContext null
        if (!admins.clearTotp(admin.username)) return@withContext null
        audit.log(MASTER, "admin.totp.remove", "admin=${admin.username}")
        admins.getAdmin(admin.username)?.let(::summary)
    }

    override suspend fun activeDevices(): Long = withContext(Dispatchers.IO) { identities.activeDeviceCount() }

    private fun summary(admin: AdminUser) = AdminSummary(
        username = admin.username,
        displayName = admin.displayName,
        role = admin.role,
        totpEnabled = admin.totpEnabled,
        disabled = admin.disabled,
        locked = admins.isLockedOut(admin.username).isLocked,
        createdAtMs = admin.createdAtMs,
        email = admin.email,
        lastLoginMs = admin.lastLoginAtMs,
    )

    private companion object {
        /** The actor this hub's audit names for a change the master's operator made. */
        const val MASTER = "master"
    }
}
