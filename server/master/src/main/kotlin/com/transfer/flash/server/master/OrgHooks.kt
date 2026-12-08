package com.transfer.flash.server.master

import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.tenancy.ListingState
import com.transfer.flash.server.tenancy.MasterHooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One organisation's [MasterHooks] (MASTER-MULTITENANT-PLAN §7.8): its listing switches, read and written in `flash_master`. */
class OrgHooks(
    private val store: MasterStore,
    private val audit: MasterAudit,
    override val orgId: Long,
) : MasterHooks {

    override suspend fun listingState(): ListingState = withContext(Dispatchers.IO) {
        val org = store.org(orgId) ?: return@withContext ListingState(allowedByMaster = false, listedByOrg = false, active = false)
        ListingState(org.listingAllowedByMaster, org.listedByOrg, org.status == OrgStatus.ACTIVE)
    }

    override suspend fun setListedByOrg(listed: Boolean): Unit = withContext(Dispatchers.IO) {
        store.db.immediate { conn ->
            store.setListedByOrg(conn, orgId, listed)
            audit.record(conn, "org:$orgId", "org.listing.org", "org:$orgId", "listed=$listed")
        }
    }
}
