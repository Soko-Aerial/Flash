package com.transfer.flash.server.master

import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.tenancy.ListingState
import com.transfer.flash.server.tenancy.MasterHooks
import com.transfer.flash.server.text.OrgDescription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One organisation's [MasterHooks] (MASTER-MULTITENANT-PLAN §7.8): its listing switches and description, kept in `flash_master`. */
class OrgHooks(
    private val store: MasterStore,
    private val audit: MasterAudit,
    override val orgId: Long,
) : MasterHooks {

    override suspend fun listingState(): ListingState = withContext(Dispatchers.IO) {
        val org = store.org(orgId) ?: return@withContext ListingState(allowedByMaster = false, listedByOrg = false, active = false)
        ListingState(org.listingAllowedByMaster, org.listedByOrg, org.status == OrgStatus.ACTIVE, org.description)
    }

    override suspend fun setListedByOrg(listed: Boolean): Unit = withContext(Dispatchers.IO) {
        store.db.immediate { conn ->
            store.setListedByOrg(conn, orgId, listed)
            audit.record(conn, "org:$orgId", "org.listing.org", "org:$orgId", "listed=$listed")
        }
    }

    override suspend fun setDescription(text: String): Unit = withContext(Dispatchers.IO) {
        val clean = requireNotNull(OrgDescription.clean(text)) { "the description is longer than ${OrgDescription.MAX_CODE_POINTS} characters" }
        store.db.immediate { conn ->
            store.setDescription(conn, orgId, clean)
            audit.record(conn, "org:$orgId", "org.description", "org:$orgId", "length=${clean.codePointCount(0, clean.length)}")
        }
    }
}
