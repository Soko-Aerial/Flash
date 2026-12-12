package com.transfer.flash.server.master

import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.mail.MailOutbox
import com.transfer.flash.server.mail.MailTemplates
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.query
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.tenancy.MailUnavailableException
import com.transfer.flash.server.tenancy.MasterHooks
import com.transfer.flash.server.tenancy.NotATenantException
import com.transfer.flash.server.tenancy.ListingState
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One organisation's hooks as its hub calls them (MASTER-MULTITENANT-PLAN §7.8, §8.3). */
class OrgHooksTest {
    private val db = freshMasterDatabase()
    private val store = MasterStore(db).also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db)
    private val listing = OrgListing(db, FlashCrypto.generateEcKeyPair().private, "https://flash.test")

    @AfterTest
    fun cleanUp() = db.close()

    private fun org(slug: String): Long = db.immediate { conn ->
        val id = store.nextOrgId(conn)
        store.insertProvisioning(conn, id, slug, slug.uppercase(), 10, "/tmp/$slug")
        store.setRootFingerprint(conn, id, "%064X".format(id))
        store.setListingAllowed(conn, id, true)
        store.setStatus(conn, id, OrgStatus.ACTIVE)
        id
    }

    @Test
    fun theOrganisationsSwitchAndDescriptionReachTheListAndTheAudit() = runBlocking {
        val id = org("acme")
        val hooks = OrgHooks(store, audit, id)
        assertEquals(ListingState(allowedByMaster = true, listedByOrg = false, active = true, description = ""), hooks.listingState())

        hooks.setListedByOrg(true)
        hooks.setDescription("  Builders \n of things. ")
        assertEquals(ListingState(allowedByMaster = true, listedByOrg = true, active = true, description = "Builders of things."), hooks.listingState())
        assertEquals("Builders of things.", assertNotNull(listing.entry("acme")).description)

        val actions = audit.page(limit = 10, offset = 0).map { it.action }
        assertTrue("org.listing.org" in actions && "org.description" in actions, actions.toString())
    }

    @Test
    fun aDescriptionTooLongIsRefusedAndNothingChanges() = runBlocking {
        val id = org("acme")
        val hooks = OrgHooks(store, audit, id)
        hooks.setDescription("Kept.")
        assertFailsWith<IllegalArgumentException> { hooks.setDescription("x".repeat(281)) }
        assertEquals("Kept.", hooks.listingState().description)
    }

    @Test
    fun anotherOrganisationsHooksTouchOnlyTheirOwnRow() = runBlocking {
        val a = org("alpha")
        val b = org("bravo")
        OrgHooks(store, audit, a).setDescription("Alpha only.")
        assertEquals("", OrgHooks(store, audit, b).listingState().description)
        assertEquals("Alpha only.", store.org(a)!!.description)
    }

    // ------------------------------------------------------------------------------------------------ logo (M6, §10.7)

    @Test
    fun aLogoIsCheckedStoredListedAndRemovedWithAnAuditLine() = runBlocking<Unit> {
        val id = org("acme")
        val other = org("bravo")
        val hooks = OrgHooks(store, audit, id)
        hooks.setListedByOrg(true)
        val logo = TestLogo()
        assertNull(hooks.logo())
        assertNull(hooks.logoSha256())

        // The master stores only a PNG whose hash is the one given: anything else is a hub bug, refused and not stored.
        assertFailsWith<IllegalArgumentException> { hooks.setLogo(logo.png, TestLogo(0x112233).sha256) }
        assertFailsWith<IllegalArgumentException> { hooks.setLogo("GIF89a-not-a-png".toByteArray(), logo.sha256) }
        assertNull(hooks.logo())

        hooks.setLogo(logo.png, logo.sha256)
        assertContentEquals(logo.png, assertNotNull(hooks.logo()).png)
        assertEquals(logo.sha256, hooks.logoSha256())
        assertEquals(logo.sha256, assertNotNull(listing.entry("acme")).logoSha256)
        assertContentEquals(logo.png, assertNotNull(listing.logo("acme")).png)
        assertNull(OrgHooks(store, audit, other).logo(), "one organisation's logo is never another's")

        val replacement = TestLogo(0xAA0000)
        hooks.setLogo(replacement.png, replacement.sha256)
        assertEquals(replacement.sha256, assertNotNull(listing.entry("acme")).logoSha256)

        assertTrue(hooks.removeLogo())
        assertFalse(hooks.removeLogo())
        assertNull(assertNotNull(listing.entry("acme")).logoSha256)
        assertNull(listing.logo("acme"))
        val actions = audit.page(limit = 20, offset = 0).map { it.action }
        assertEquals(2, actions.count { it == "org.logo.set" }, actions.toString())
        assertEquals(1, actions.count { it == "org.logo.remove" }, actions.toString())
    }

    @Test
    fun aStandaloneHubHasNoLogoAndCannotSetOne() = runBlocking<Unit> {
        assertNull(MasterHooks.None.logo())
        assertNull(MasterHooks.None.logoSha256())
        assertFailsWith<NotATenantException> { MasterHooks.None.setLogo(TestLogo().png, TestLogo().sha256) }
        assertFailsWith<NotATenantException> { MasterHooks.None.removeLogo() }
    }

    // ------------------------------------------------------------------------------------------------ mail (M6, §10.6)

    private val kek = SecretBox.ofKey(ByteArray(32) { 9 })
    private val outbox by lazy { MailOutbox(db, kek, MailTemplates.load()) }

    @Test
    fun aHubQueuesMailUnderItsOwnOrganisationAndTheMasterNamesIt() = runBlocking {
        val id = org("acme")
        val hooks = OrgHooks(store, audit, id, outbox)
        assertTrue(hooks.mailEnabled)
        hooks.queueMail("Ann@Example.com", MailTemplateId.ADMIN_INVITE, mapOf("inviter" to "Bob", "link" to "https://flash.test/o/acme/console/#/setup/T", "org" to "Spoofed"))
        val due = outbox.due(10).single()
        assertEquals("ann@example.com", due.to)
        assertEquals("ACME", outbox.params(due)["org"], "the master's record names the organisation, not the hub")
        val rows = db.withConnection { c -> c.query("SELECT org_id FROM master_mail_outbox") { it.getLong(1) } }
        assertEquals(listOf(id), rows)
        val queued = audit.page(limit = 10, offset = 0).single { it.action == "mail.queue" }
        assertTrue(queued.details.contains("a***@example.com"), queued.details)
        assertFalse(queued.details.contains("ann@") || queued.details.contains("setup/T"), queued.details)
    }

    @Test
    fun withoutAMailServerOrAsAStandaloneHubMailIsRefused() = runBlocking {
        val id = org("acme")
        val off = OrgHooks(store, audit, id)
        assertFalse(off.mailEnabled)
        assertFailsWith<MailUnavailableException> { off.queueMail("ann@example.com", MailTemplateId.PASSWORD_CHANGED, mapOf("email" to "ann@example.com", "time" to "t")) }
        assertFalse(MasterHooks.None.mailEnabled)
        assertFailsWith<NotATenantException> { MasterHooks.None.queueMail("ann@example.com", MailTemplateId.PASSWORD_CHANGED, mapOf("email" to "ann@example.com", "time" to "t")) }
        val on = OrgHooks(store, audit, id, outbox)
        assertFailsWith<IllegalArgumentException> { on.queueMail("ann@example.com", MailTemplateId.MASTER_TEST, mapOf("time" to "t")) }
        assertFailsWith<IllegalArgumentException> { on.queueMail("not an address", MailTemplateId.PASSWORD_CHANGED, mapOf("email" to "x", "time" to "t")) }
        assertTrue(outbox.due(10).isEmpty())
        assertTrue(audit.page(limit = 10, offset = 0).none { it.action == "mail.queue" }, "nothing is audited that was not queued")
    }

    private fun owner(email: String): Long? = db.withConnection { conn ->
        conn.query("SELECT org_id FROM master_console_logins WHERE email_lower = ?", email) { it.getLong(1) }.firstOrNull()
    }

    @Test
    fun aConsoleEmailBelongsToOneOrganisationAndOnlyItsOwnerReleasesIt() = runBlocking<Unit> {
        val acme = OrgHooks(store, audit, org("acme"))
        val other = OrgHooks(store, audit, org("other"))
        assertTrue(acme.reserveConsoleEmail(" Ann@Example.com "))
        assertEquals(acme.orgId, owner("ann@example.com"), "stored lower-case")
        assertTrue(acme.reserveConsoleEmail("ann@example.com"), "reserving your own address again is fine")
        assertFalse(other.reserveConsoleEmail("ANN@example.com"), "another organisation cannot have it")
        other.releaseConsoleEmail("ann@example.com")
        assertEquals(acme.orgId, owner("ann@example.com"), "and cannot release it")
        acme.releaseConsoleEmail("ann@example.com")
        assertEquals(null, owner("ann@example.com"))
        assertTrue(other.reserveConsoleEmail("ann@example.com"), "a released address is free again")
        assertFailsWith<IllegalArgumentException> { acme.reserveConsoleEmail("not an address") }
        other.releaseConsoleEmail("not an address")
        val actions = audit.page(limit = 20, offset = 0).map { it.action to it.details }
        assertTrue(actions.contains("console.email.reserve" to "email=a***@example.com result=taken"), actions.toString())
        assertTrue(actions.none { "ann@example.com" in it.second }, "the audit masks the address")
        assertFailsWith<NotATenantException> { MasterHooks.None.reserveConsoleEmail("ann@example.com") }
    }
}
