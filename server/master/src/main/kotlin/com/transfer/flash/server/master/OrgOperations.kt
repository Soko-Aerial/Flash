package com.transfer.flash.server.master

import com.transfer.flash.server.storage.immediate

sealed interface MaxDevicesOutcome {
    data class Saved(val org: OrgRecord, val maxDevices: Int) : MaxDevicesOutcome
    data class Refused(val message: String) : MaxDevicesOutcome
}

/**
 * What the operator changes on an organisation (MASTER-MULTITENANT-PLAN §7.5–§7.7): the device limit, suspend, resume,
 * restart and the operator's listing switch. Every change is audited in the same transaction as the row it changes.
 */
class OrgOperations(
    private val store: MasterStore,
    private val audit: MasterAudit,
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

    /**
     * Suspends an active organisation: its hub stops and the front door answers 403 "This organisation is suspended."
     * (§7.6). The reason is for the operators only. Returns false when the organisation is not active.
     */
    suspend fun suspend(orgId: Long, reason: String, actor: String): Boolean {
        val org = store.org(orgId)?.takeIf { it.status == OrgStatus.ACTIVE } ?: return false
        val cleaned = reason.map { if (it.code < 0x20) ' ' else it }.joinToString("").trim().take(MAX_REASON_CHARS)
        store.db.immediate { conn ->
            store.setStatus(conn, orgId, OrgStatus.SUSPENDED, cleaned)
            audit.record(conn, actor, "org.suspend", "org:$orgId", "reason=$cleaned")
        }
        runtimes.stop(org.orgId)
        return true
    }

    /** Resumes a suspended organisation and starts its hub. A hub that fails to start leaves it active and degraded. */
    suspend fun resume(orgId: Long, actor: String): Boolean {
        store.org(orgId)?.takeIf { it.status == OrgStatus.SUSPENDED } ?: return false
        store.db.immediate { conn ->
            store.setStatus(conn, orgId, OrgStatus.ACTIVE)
            audit.record(conn, actor, "org.resume", "org:$orgId")
        }
        runCatching { runtimes.start(store.org(orgId) ?: return false) }
        return true
    }

    /** Stops and starts an active organisation's hub (the console's Restart). Returns the start failure, or null. */
    suspend fun restart(orgId: Long, actor: String): String? {
        val org = store.org(orgId)?.takeIf { it.status == OrgStatus.ACTIVE } ?: return MasterStrings.ORG_SUSPENDED
        audit.record(actor, "org.restart", "org:$orgId")
        runtimes.stop(orgId)
        return runCatching { runtimes.start(org) }.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
    }

    /** The operator's listing switch (D-6 switch 1). */
    fun setListingAllowed(orgId: Long, allowed: Boolean, actor: String): Boolean {
        store.org(orgId)?.takeIf { it.status != OrgStatus.DELETED } ?: return false
        store.db.immediate { conn ->
            store.setListingAllowed(conn, orgId, allowed)
            audit.record(conn, actor, "org.listing.master", "org:$orgId", "allowed=$allowed")
        }
        return true
    }

    companion object {
        const val MAX_REASON_CHARS: Int = 200
    }
}
