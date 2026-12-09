package com.transfer.flash.server.master

import com.transfer.flash.server.mail.MailOutbox
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.update
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.tenancy.MailUnavailableException
import com.transfer.flash.server.text.ConsoleEmail
import com.transfer.flash.server.tenancy.ListingState
import com.transfer.flash.server.tenancy.LogoBlob
import com.transfer.flash.server.tenancy.MasterHooks
import com.transfer.flash.server.text.OrgDescription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.HexFormat

/**
 * One organisation's [MasterHooks] (MASTER-MULTITENANT-PLAN §7.8): its listing switches and description, kept in `flash_master`,
 * its email, queued in the master's outbox under the organisation's id, its console sign-ins in the email index, and its
 * logo. With no [outbox] (no SMTP server) mail is off.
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
            val mine = store.reserveConsoleLogin(conn, address, orgId)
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

    /** The hub normalised [png] (§10.7); the master checks only that it is a PNG whose hash is [sha256], then stores it. */
    override suspend fun setLogo(png: ByteArray, sha256: String): Unit = withContext(Dispatchers.IO) {
        require(png.size in PNG_SIGNATURE.size..MAX_LOGO_BYTES && png.copyOfRange(0, PNG_SIGNATURE.size).contentEquals(PNG_SIGNATURE)) { "not a PNG logo" }
        require(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)) == sha256) { "the logo hash does not match its bytes" }
        store.db.immediate { conn ->
            store.setLogo(conn, orgId, png, sha256)
            audit.record(conn, "org:$orgId", "org.logo.set", "org:$orgId", "sha256=${sha256.take(12)} bytes=${png.size}")
        }
    }

    override suspend fun removeLogo(): Boolean = withContext(Dispatchers.IO) {
        store.db.immediate { conn ->
            store.removeLogo(conn, orgId).also { if (it) audit.record(conn, "org:$orgId", "org.logo.remove", "org:$orgId", "") }
        }
    }

    override suspend fun logo(): LogoBlob? = withContext(Dispatchers.IO) { store.logo(orgId) }

    override suspend fun logoSha256(): String? = withContext(Dispatchers.IO) { store.logoSha256(orgId) }

    private companion object {
        val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        /** A normalised 256×256 ARGB PNG is far below this; anything bigger did not come from the hub's normaliser. */
        const val MAX_LOGO_BYTES = 1024 * 1024
    }
}
