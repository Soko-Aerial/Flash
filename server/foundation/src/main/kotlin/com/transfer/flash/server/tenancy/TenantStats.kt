package com.transfer.flash.server.tenancy

/**
 * One organisation's numbers for the master's Monitoring page (MASTER-MULTITENANT-PLAN §7.9). Counts only: no names, no
 * device ids, nothing an organisation's people wrote. Read in process from the hub's own stores when the page asks.
 */
data class TenantStats(
    val activeDevices: Long,
    val revokedDevices: Long,
    /** Active devices with a live relay session now. */
    val onlineDevices: Int,
    val pendingInvites: Int,
    /** Join requests waiting for an administrator (§9). */
    val waitingToJoin: Int,
    val departments: Int,
    val groups: Int,
    /** Messages held for offline devices, and their bytes. */
    val queuedMessages: Long,
    val queuedBytes: Long,
    val consoleAdmins: Int,
)
