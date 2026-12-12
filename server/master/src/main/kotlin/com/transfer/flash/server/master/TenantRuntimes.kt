package com.transfer.flash.server.master

import com.transfer.flash.server.tenancy.TenantAdminPort

/**
 * One organisation's running hub, as the master sees it (MASTER-MULTITENANT-PLAN §7.6). The runtime module builds it over
 * `HubServices`; the master never touches a hub's classes directly (§15 M3 decision 1).
 */
interface TenantRuntime {
    val orgId: Long

    /** The hub's console administrators, its first-run setup code and its device count. */
    val admins: TenantAdminPort

    /** True when the hub's database answers. Runs in process, never over HTTP. */
    suspend fun probe(): Boolean

    /** Stops the hub's listeners and closes its database. Safe to call twice. */
    fun stop()
}

/** The organisations' running hubs. `TenantRuntimeManager` is the one implementation the master runs. */
interface TenantRuntimes {
    /** The running hub of [orgId], or null. */
    fun running(orgId: Long): TenantRuntime?

    /** Starts [org]'s hub, or returns the one already running. Throws with the reason when it cannot start. */
    suspend fun start(org: OrgRecord): TenantRuntime

    /** Stops [orgId]'s hub when one runs. */
    suspend fun stop(orgId: Long)
}
