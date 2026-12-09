package com.transfer.flash.server.master

import com.transfer.flash.server.mail.MailOutbox
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.storage.update
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.tenancy.MailUnavailableException
import com.transfer.flash.server.text.ConsoleEmail
import com.transfer.flash.server.tenancy.ListingState
import com.transfer.flash.server.tenancy.MasterHooks
import com.transfer.flash.server.text.OrgDescription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One organisation's [MasterHooks] (MASTER-MULTITENANT-PLAN §7.8): its listing switches and description, kept in `flash_master`,
 * and its email, queued in the master's outbox under the organisation's id. With no [outbox] (no SMTP server) mail is off.
 */
class OrgHooks(
    private val store: MasterStore,
    private val audit: MasterAudit,
    override val orgId: Long,
    private val outbox: MailOutbox? = null,
) : MasterHooks {

    override val mailEnabled: Boolean get() = outbox != null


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

    /** The master fills `org` from its own record; a hub may not send the operator's test email. Audited without the parameters. */
    override suspend fun queueMail(to: String, template: MailTemplateId, params: Map<String, String>): Unit = withContext(Dispatchers.IO) {
        val outbox = outbox ?: throw MailUnavailableException()
        require(template != MailTemplateId.MASTER_TEST) { "a hub cannot send the master's test email" }
        val org = checkNotNull(store.org(orgId)) { "organisation $orgId is gone" }
        val full = if ("org" in template.params) params + ("org" to org.displayName) else params
        store.db.immediate { conn ->
            val id = outbox.queue(conn, orgId, to, template, full)
            audit.record(conn, "org:$orgId", "mail.queue", "org:$orgId", "template=${template.id} to=${ConsoleEmail.mask(to)} mail=$id")
        }
    }

    override suspend fun reserveConsoleEmail(email: String): Boolean = withContext(Dispatchers.IO) {
        val address = requireNotNull(ConsoleEmail.normalize(email)) { "not an email address" }
        store.db.immediate { conn ->
            conn.update(
                "INSERT INTO master_console_logins(email_lower, org_id, created_at_ms) VALUES(?,?,?) ON CONFLICT (email_lower) DO NOTHING",
                address, orgId, System.currentTimeMillis(),
            )
            val owner = conn.queryOne("SELECT org_id FROM master_console_logins WHERE email_lower = ?", address) { it.getLong(1) }
            val mine = owner == orgId
            audit.record(conn, "org:$orgId", "console.email.reserve", "org:$orgId", "email=${ConsoleEmail.mask(address)} result=${if (mine) "ok" else "taken"}")
            mine
        }
    }

    override suspend fun releaseConsoleEmail(email: String): Unit = withContext(Dispatchers.IO) {
        val address = ConsoleEmail.normalize(email) ?: return@withContext
        store.db.immediate { conn ->
            if (conn.update("DELETE FROM master_console_logins WHERE email_lower = ? AND org_id = ?", address, orgId) > 0) {
                audit.record(conn, "org:$orgId", "console.email.release", "org:$orgId", "email=${ConsoleEmail.mask(address)}")
            }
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
