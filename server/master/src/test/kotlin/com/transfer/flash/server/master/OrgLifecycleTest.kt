package com.transfer.flash.server.master

import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.tenancy.ListingState
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Suspend, resume, restart and the listing switches (MASTER-MULTITENANT-PLAN §7.6–§7.8). */
class OrgLifecycleTest {
    private val db = freshMasterDatabase()
    private val root = Files.createTempDirectory("orgs")
    private val kek = SecretBox.ofKey(ByteArray(32) { 4 })
    private val store = MasterStore(db).also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db)
    private val databases = TestMasterRole.databases()
    private val runtimes = FakeRuntimes()
    private val delegations = OrgDelegations(store, audit, kek)
    private val provisioner = OrgProvisioner(store, audit, kek, databases, runtimes, delegations, root, TestHooks(store, audit)::hooksFor)
    private val operations = OrgOperations(store, audit, delegations, runtimes)

    @AfterTest
    fun cleanUp() {
        store.orgs().forEach { databases.drop(it.dbName) }
        db.close()
        root.toFile().deleteRecursively()
    }

    private fun org(): OrgRecord = assertIs<ProvisionOutcome.Ready>(runBlocking { provisioner.create(NewOrg("Acme", "acme", 10, "boss@acme.example"), "ops") }).org

    @Test
    fun aSuspendedOrganisationsHubStopsAndResumeStartsItAgain() {
        val org = org()
        assertTrue(runBlocking { operations.suspend(org.orgId, "unpaid\ninvoice", "ops") })
        assertEquals(OrgStatus.SUSPENDED, store.org(org.orgId)!!.status)
        assertEquals("unpaid invoice", store.org(org.orgId)!!.suspendedReason)
        assertNull(runtimes.running(org.orgId))
        assertFalse(runBlocking { operations.suspend(org.orgId, "again", "ops") }, "only an active one")

        assertTrue(runBlocking { operations.resume(org.orgId, "ops") })
        assertEquals(OrgStatus.ACTIVE, store.org(org.orgId)!!.status)
        assertNull(store.org(org.orgId)!!.suspendedReason)
        assertTrue(runtimes.running(org.orgId) != null)
        assertFalse(runBlocking { operations.resume(org.orgId, "ops") }, "only a suspended one")
        assertEquals(listOf("org.resume", "org.suspend"), audit.page(2, 0).map { it.action })
    }

    @Test
    fun aResumedOrganisationWhoseHubFailsStaysActive() {
        val org = org()
        runBlocking { operations.suspend(org.orgId, "x", "ops") }
        runtimes.failStart = "port taken"
        assertTrue(runBlocking { operations.resume(org.orgId, "ops") })
        assertEquals(OrgStatus.ACTIVE, store.org(org.orgId)!!.status)
        assertNull(runtimes.running(org.orgId))
    }

    @Test
    fun restartStopsAndStartsTheHubAndReportsAFailure() {
        val org = org()
        assertNull(runBlocking { operations.restart(org.orgId, "ops") })
        assertEquals(listOf(org.orgId), runtimes.stopped)
        runtimes.failStart = "port taken"
        assertEquals("port taken", runBlocking { operations.restart(org.orgId, "ops") })
        runBlocking { operations.suspend(org.orgId, "x", "ops") }
        assertEquals(MasterStrings.ORG_SUSPENDED, runBlocking { operations.restart(org.orgId, "ops") })
    }

    @Test
    fun theOrganisationIsListedOnlyWhenBothSwitchesAreOnAndItIsActive() {
        val org = org()
        val hooks = OrgHooks(store, audit, org.orgId)
        assertEquals(ListingState(allowedByMaster = false, listedByOrg = false, active = true), runBlocking { hooks.listingState() })
        runBlocking { hooks.setListedByOrg(true) }
        assertFalse(runBlocking { hooks.listingState() }.visible)
        assertTrue(operations.setListingAllowed(org.orgId, true, "ops"))
        assertTrue(runBlocking { hooks.listingState() }.visible)
        runBlocking { operations.suspend(org.orgId, "x", "ops") }
        assertFalse(runBlocking { hooks.listingState() }.visible, "a suspended organisation is never listed")
        assertEquals("org.listing.org", audit.page(10, 0).first { it.actor == "org:${org.orgId}" }.action)
        assertFalse(operations.setListingAllowed(424242, true, "ops"))
        assertEquals(ListingState(false, false, false), runBlocking { OrgHooks(store, audit, 424242).listingState() })
    }

    @Test
    fun concurrentRestartAndSuspendNeverLeavesASuspendedHubRunning() = runBlocking {
        val org = org()
        val enteredStart = CompletableDeferred<Unit>()
        val releaseStart = CompletableDeferred<Unit>()
        runtimes.startHook = {
            enteredStart.complete(Unit)
            releaseStart.await()
        }
        val restartJob = async(Dispatchers.Default) { operations.restart(org.orgId, "ops") }
        enteredStart.await()
        val suspendJob = async(Dispatchers.Default) { operations.suspend(org.orgId, "unpaid", "ops") }
        releaseStart.complete(Unit)
        restartJob.await()
        assertTrue(suspendJob.await())
        assertEquals(OrgStatus.SUSPENDED, store.org(org.orgId)!!.status)
        assertNull(runtimes.running(org.orgId), "a suspended organisation must not stay running")
    }
}
