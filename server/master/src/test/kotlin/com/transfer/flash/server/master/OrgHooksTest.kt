package com.transfer.flash.server.master

import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.tenancy.ListingState
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
}
