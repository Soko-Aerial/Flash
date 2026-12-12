package com.transfer.flash.server.master

import com.transfer.flash.server.tenancy.AdminEmailChange
import com.transfer.flash.server.tenancy.AdminLink
import com.transfer.flash.server.tenancy.AdminLinkPurpose
import com.transfer.flash.server.tenancy.AdminSummary
import com.transfer.flash.server.tenancy.TenantAdminPort

/** In-memory hubs for the master's own tests; the runtime module's tests run real ones. */
internal class FakeRuntimes : TenantRuntimes {
    val started = ArrayList<Long>()
    val stopped = ArrayList<Long>()
    val runtimes = HashMap<Long, FakeRuntime>()
    var failStart: String? = null
    var startHook: (suspend (OrgRecord) -> Unit)? = null
    var devices: Long = 0

    override fun running(orgId: Long): TenantRuntime? = runtimes[orgId]

    override suspend fun start(org: OrgRecord): TenantRuntime {
        startHook?.invoke(org)
        failStart?.let { throw IllegalStateException(it) }
        return runtimes.getOrPut(org.orgId) { started += org.orgId; FakeRuntime(org.orgId, this) }
    }

    override suspend fun stop(orgId: Long) {
        runtimes.remove(orgId)?.let { stopped += orgId }
    }
}

internal class FakeRuntime(override val orgId: Long, owner: FakeRuntimes) : TenantRuntime {
    val port = FakeAdminPort(orgId) { owner.devices }
    val unlocked: List<String> get() = port.unlocked

    override val admins: TenantAdminPort = port

    override suspend fun probe(): Boolean = true

    override fun stop() = Unit
}

/**
 * A hub's administrators in memory, as [TenantAdminPort] shows them: [adminList] is what [listAdmins] answers, [links]
 * counts the links issued. The rules are the hub's (`ConsoleAccounts`): one first admin, a fresh link while it has no password.
 */
internal class FakeAdminPort(private val orgId: Long, private val devices: () -> Long) : TenantAdminPort {
    val adminList: MutableList<AdminSummary> = java.util.Collections.synchronizedList(ArrayList())
    val unlocked = ArrayList<String>()
    var links = 0
    /** What [stats] answers; null like a hub that cannot tell. */
    var statsAnswer: com.transfer.flash.server.tenancy.TenantStats? = null
    /** Optional override for [stats] (e.g. a blocking call to test monitoring timeouts). */
    var statsHook: (suspend () -> com.transfer.flash.server.tenancy.TenantStats?)? = null

    override suspend fun stats(): com.transfer.flash.server.tenancy.TenantStats? =
        statsHook?.invoke() ?: statsAnswer

    private fun link(admin: AdminSummary, page: String) = AdminLink(
        admin.username, admin.email!!, "https://flash.example/o/org$orgId/console/#/$page/token-${++links}", 1_900_000_000_000L,
    )

    override suspend fun listAdmins(): List<AdminSummary> = adminList.toList()

    override suspend fun unlock(username: String): Boolean {
        val i = adminList.indexOfFirst { it.username == username }
        if (i < 0) return false
        adminList[i] = adminList[i].copy(locked = false)
        unlocked += username
        return true
    }

    override suspend fun createFirstAdmin(email: String): AdminLink? {
        val existing = adminList.singleOrNull()
        if (existing != null) return if (existing.email == email && existing.lastLoginMs == null) link(existing, "setup") else null
        val admin = AdminSummary("adm_$orgId", "", "ORG_ADMIN", false, false, false, 0L, email = email)
        adminList += admin
        return link(admin, "setup")
    }

    override suspend fun createLink(username: String, purpose: AdminLinkPurpose): AdminLink? =
        adminList.firstOrNull { it.username == username }?.let { link(it, purpose.name.lowercase()) }

    override suspend fun changeEmail(username: String, newEmail: String): AdminEmailChange {
        val i = adminList.indexOfFirst { it.username == username }
        if (i < 0) return AdminEmailChange.NotFound
        if (adminList.any { it.email == newEmail && it.username != username }) return AdminEmailChange.Taken
        val old = adminList[i].email
        adminList[i] = adminList[i].copy(email = newEmail)
        return AdminEmailChange.Changed(old)
    }

    override suspend fun removeTotp(username: String): AdminSummary? {
        val i = adminList.indexOfFirst { it.username == username }
        if (i < 0) return null
        adminList[i] = adminList[i].copy(totpEnabled = false)
        return adminList[i]
    }

    override suspend fun activeDevices(): Long = devices()
}
