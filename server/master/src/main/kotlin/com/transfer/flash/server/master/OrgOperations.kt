package com.transfer.flash.server.master

sealed interface MaxDevicesOutcome {
    data class Saved(val org: OrgRecord, val maxDevices: Int) : MaxDevicesOutcome
    data class Refused(val message: String) : MaxDevicesOutcome
}

/**
 * What the operator changes on an active organisation (MASTER-MULTITENANT-PLAN §7.5 and §7.7). Suspend, resume and restart
 * are added with the runtime manager.
 */
class OrgOperations(
    private val store: MasterStore,
    private val delegations: OrgDelegations,
    private val runtimes: TenantRuntimes,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * Changes the device limit. The limit lives in the signed delegation, so this issues a new one (serial + 1, the same
     * end of validity unless fewer than 30 days are left, then 90 days as a renewal would) and the hub reloads it. A limit
     * below the devices the organisation already has is refused, and so is a change while its hub is not running, because
     * the count cannot be read then.
     */
    suspend fun changeMaxDevices(orgId: Long, requested: Long, actor: String): MaxDevicesOutcome {
        val maxDevices = when (val r = OrgRules.maxDevices(requested)) {
            is OrgRules.Result.Ok -> r.value
            is OrgRules.Result.Refused -> return MaxDevicesOutcome.Refused(r.message)
        }
        val org = store.org(orgId)?.takeIf { it.status == OrgStatus.ACTIVE }
            ?: return MaxDevicesOutcome.Refused(MasterStrings.fill(MasterStrings.ORG_DEGRADED, "org" to (store.org(orgId)?.displayName ?: "org $orgId"), "error" to "it is not active"))
        val runtime = runtimes.running(orgId)
            ?: return MaxDevicesOutcome.Refused(MasterStrings.fill(MasterStrings.ORG_DEGRADED, "org" to org.displayName, "error" to "its hub is stopped"))
        val devices = runtime.admins.activeDevices()
        if (maxDevices < devices) {
            return MaxDevicesOutcome.Refused(MasterStrings.fill(MasterStrings.MAX_DEVICES_LOW, "org" to org.displayName, "n" to devices))
        }
        val storedEnd = store.secrets(orgId)?.delegationValidToMs ?: 0L
        val now = clock()
        val validTo = if (storedEnd - now < OrgDelegations.RENEW_BEFORE_DAYS * OrgDelegations.DAY_MS) {
            now + OrgDelegations.VALID_DAYS * OrgDelegations.DAY_MS
        } else {
            storedEnd
        }
        delegations.issue(org, delegations.hubPublicKey(org), maxDevices, validTo, actor, "org.max_devices") { conn ->
            store.setMaxDevices(conn, orgId, maxDevices)
        }
        return MaxDevicesOutcome.Saved(store.org(orgId) ?: org, maxDevices)
    }
}
