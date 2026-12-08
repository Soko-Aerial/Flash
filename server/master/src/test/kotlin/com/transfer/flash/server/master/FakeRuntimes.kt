package com.transfer.flash.server.master

import com.transfer.flash.server.tenancy.AdminSummary
import com.transfer.flash.server.tenancy.TenantAdminPort

/** In-memory hubs for the master's own tests; the runtime module's tests run real ones. */
internal class FakeRuntimes : TenantRuntimes {
    val started = ArrayList<Long>()
    val stopped = ArrayList<Long>()
    val runtimes = HashMap<Long, FakeRuntime>()
    var failStart: String? = null
    var devices: Long = 0

    override fun running(orgId: Long): TenantRuntime? = runtimes[orgId]

    override suspend fun start(org: OrgRecord): TenantRuntime {
        failStart?.let { throw IllegalStateException(it) }
        return runtimes.getOrPut(org.orgId) { started += org.orgId; FakeRuntime(org.orgId, this) }
    }

    override suspend fun stop(orgId: Long) {
        runtimes.remove(orgId)?.let { stopped += orgId }
    }
}

internal class FakeRuntime(override val orgId: Long, private val owner: FakeRuntimes) : TenantRuntime {
    var setupCode: String? = "setup-code-$orgId-0123456789"
    val unlocked = ArrayList<String>()

    override val admins: TenantAdminPort = object : TenantAdminPort {
        override suspend fun listAdmins(): List<AdminSummary> = emptyList()
        override suspend fun unlock(username: String): Boolean = unlocked.add(username)
        override suspend fun setupCode(): String? = setupCode
        override suspend fun activeDevices(): Long = owner.devices
    }

    override suspend fun probe(): Boolean = true

    override fun stop() = Unit
}
