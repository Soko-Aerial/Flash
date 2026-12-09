package com.transfer.flash.server.admin

import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.tenancy.AdminSummary
import com.transfer.flash.server.tenancy.TenantAdminPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The master's view of this hub's console administrators (MASTER-MULTITENANT-PLAN §7.8, M3). The runtime builds one per hub
 * from its [AdminAuthService]. The master audits what it does through it; this hub's audit log records the unlock too, so
 * the organisation sees that its operator acted.
 */
class AdminTenantPort(
    private val admins: AdminAuthService,
    private val audit: AuditLogger,
    private val identities: IdentityStore,
) : TenantAdminPort {

    override suspend fun listAdmins(): List<AdminSummary> = withContext(Dispatchers.IO) {
        admins.listAdmins().map { admin ->
            AdminSummary(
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
        }
    }

    override suspend fun unlock(username: String): Boolean = withContext(Dispatchers.IO) {
        val admin = admins.listAdmins().firstOrNull { it.username.equals(username.trim(), ignoreCase = true) }
            ?: return@withContext false
        admins.resetLockout(admin.username)
        audit.log("master", "admin.unlock", "username=${admin.username}")
        true
    }

    override suspend fun setupCode(): String? = withContext(Dispatchers.IO) { admins.openSetupToken() }

    override suspend fun activeDevices(): Long = withContext(Dispatchers.IO) { identities.activeDeviceCount() }
}
