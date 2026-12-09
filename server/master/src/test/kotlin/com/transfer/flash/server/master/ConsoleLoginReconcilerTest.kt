package com.transfer.flash.server.master

import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.tenancy.AdminSummary
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The console-email index follows the hubs' own administrators (MASTER-MULTITENANT-PLAN §7.8). */
class ConsoleLoginReconcilerTest {
    private val db = freshMasterDatabase()
    private val kek = SecretBox.ofKey(ByteArray(32) { 5 })
    private val store = MasterStore(db).also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db)
    private val runtimes = FakeRuntimes()
    private val reconciler = ConsoleLoginReconciler(store, audit, runtimes)

    @AfterTest
    fun cleanUp() = db.close()

    private fun org(slug: String, status: OrgStatus = OrgStatus.ACTIVE, vararg emails: String): OrgRecord {
        val org = db.immediate { conn ->
            val id = store.nextOrgId(conn)
            store.insertProvisioning(conn, id, slug, slug.uppercase(), 10, Files.createTempDirectory("org").toString()).also {
                store.insertSecrets(conn, id, kek.sealBytes("pw".toByteArray(), MasterSeal.dbPassword(id)), 1)
                store.setStatus(conn, id, status)
            }
        }
        val runtime = runBlocking { runtimes.start(org) } as FakeRuntime
        emails.forEachIndexed { i, e -> runtime.port.adminList += AdminSummary("adm_$slug$i", "", "ORG_ADMIN", false, false, false, 0L, email = e) }
        return org
    }

    private fun reserve(email: String, orgId: Long) = db.immediate { assertTrue(store.reserveConsoleLogin(it, email, orgId)) }

    @Test
    fun aCrashBetweenTheReservationAndTheHubIsRepairedBothWays() = runBlocking<Unit> {
        val acme = org("acme", OrgStatus.ACTIVE, "lena@acme.example", "new@acme.example")
        // An email change reserved its new address, the hub wrote it, and the master stopped before releasing the old one;
        // another change reserved an address and stopped before the hub wrote it.
        reserve("lena@acme.example", acme.orgId)
        reserve("old@acme.example", acme.orgId)
        reserve("half@acme.example", acme.orgId)

        assertEquals(3, reconciler.reconcile(), "one added, two removed")
        assertEquals(listOf("lena@acme.example", "new@acme.example"), store.consoleLogins(acme.orgId))
        val entry = audit.page(1, 0).single()
        assertEquals("console.email.reconcile" to "added=1 removed=2 conflicts=", entry.action to entry.details)
        assertEquals(0, reconciler.reconcile(), "a second run changes nothing")
        assertEquals(1L, audit.count(), "and audits nothing")
    }

    @Test
    fun anAddressAnotherOrganisationHoldsStaysWithItAndIsReported() = runBlocking<Unit> {
        val acme = org("acme", OrgStatus.ACTIVE, "shared@example.com")
        val beta = org("beta", OrgStatus.ACTIVE)
        reserve("shared@example.com", beta.orgId)
        runtimes.stop(beta.orgId)

        assertEquals(0, reconciler.reconcile())
        assertEquals(beta.orgId, store.consoleLoginOrg("shared@example.com"), "never moved")
        val entry = audit.page(1, 0).single()
        assertEquals("added=0 removed=0 conflicts=s***@example.com", entry.details)
        assertFalse(entry.details.contains("shared@example.com"), "masked")
        assertEquals(emptyList(), store.consoleLogins(acme.orgId))
    }

    @Test
    fun anOrganisationBeingSetUpOrNotRunningKeepsItsRows() = runBlocking<Unit> {
        val setup = org("setup", OrgStatus.PROVISIONING)
        reserve("first@setup.example", setup.orgId)
        val stopped = org("stopped", OrgStatus.ACTIVE)
        reserve("boss@stopped.example", stopped.orgId)
        runtimes.stop(stopped.orgId)

        assertEquals(0, reconciler.reconcile())
        assertEquals(listOf("first@setup.example"), store.consoleLogins(setup.orgId), "the first admin's address reserved at create")
        assertEquals(listOf("boss@stopped.example"), store.consoleLogins(stopped.orgId), "a hub that does not answer is not read as empty")
        assertNull(store.consoleLoginOrg("nobody@example.com"))
    }
}
