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
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
}
