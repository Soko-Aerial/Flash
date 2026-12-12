package com.transfer.flash.server.master

import com.transfer.flash.server.auth.DelegationManager
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.immediate
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Delegations renewed before they run out, and the device limit change (MASTER-MULTITENANT-PLAN §7.5). */
class DelegationRenewerTest {
    private val db = freshMasterDatabase()
    private val root = Files.createTempDirectory("orgs")
    private var now = 1_765_000_000_000L
    private val kek = SecretBox.ofKey(ByteArray(32) { 5 })
    private val store = MasterStore(db) { now }.also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db) { now }
    private val databases = TestMasterRole.databases()
    private val runtimes = FakeRuntimes()
    private val delegations = OrgDelegations(store, audit, kek) { now }
    private val provisioner = OrgProvisioner(store, audit, kek, databases, runtimes, delegations, root, TestHooks(store, audit)::hooksFor, clock = { now })
    private val renewer = DelegationRenewer(store, audit, delegations) { now }
    private val operations = OrgOperations(store, audit, delegations, runtimes) { now }
    private val day = DelegationManager.DAY_MS

    @AfterTest
    fun cleanUp() {
        store.orgs().forEach { databases.drop(it.dbName) }
        db.close()
        root.toFile().deleteRecursively()
    }

    private fun org(slug: String = "acme"): OrgRecord =
        assertIs<ProvisionOutcome.Ready>(runBlocking { provisioner.create(NewOrg(slug.uppercase(), slug, 50, "admin@$slug.example"), "ops") }).org

    private fun file(org: OrgRecord): Path = delegations.file(org)

    @Test
    fun aDelegationIsRenewedWhenFewerThan30DaysAreLeftAndNotBefore() {
        val org = org()
        val start = now
        now = start + 59 * day // 31 days left
        assertEquals(emptyList(), renewer.renewDue())
        assertEquals(1, delegations.current(org)!!.serial)

        now = start + 61 * day // 29 days left
        assertEquals(listOf(org.orgId), renewer.renewDue())
        val renewed = delegations.current(org)!!
        assertEquals(2, renewed.serial)
        assertEquals(now + 90 * day, renewed.validTo)
        assertEquals(50, renewed.maxDevices)
        assertEquals(2, store.secrets(org.orgId)!!.delegationSerial)
        assertEquals("org.delegation.renew", audit.page(1, 0).single().action)
        assertEquals(emptyList(), renewer.renewDue(), "renewed once")
    }

    @Test
    fun theDebugCommandRenewsOneOrganisationNowWhateverItsEndDate() {
        val org = org("acme")
        val other = org("beta")
        now += 3 * day // 87 days left: the daily run would not renew it
        val out = java.io.ByteArrayOutputStream()
        assertTrue(MasterCommands.debugRenew(store, renewer, "acme", java.io.PrintStream(out, true)))
        val renewed = delegations.current(org)!!
        assertEquals(2, renewed.serial)
        assertEquals(now + 90 * day, renewed.validTo)
        assertEquals(50, renewed.maxDevices)
        assertEquals(1, delegations.current(other)!!.serial, "only the named organisation")
        val entry = audit.page(1, 0).single()
        assertEquals("org.delegation.renew", entry.action)
        assertEquals(MasterCommands.DEBUG_ACTOR, entry.actor)
        assertTrue(out.toString().contains("serial 2"), out.toString())
    }

    @Test
    fun theDebugCommandRefusesAnUnknownSlugAndAnOrganisationWithNoLiveDelegation() {
        // A deleted organisation is hidden from orgBySlug (while its slug stays reserved in master_orgs), so it reads as unknown.
        val deleted = org("acme")
        db.immediate { store.setStatus(it, deleted.orgId, OrgStatus.DELETED, "gone") }
        runtimes.failStart = "no"
        assertIs<ProvisionOutcome.Stopped>(runBlocking { provisioner.create(NewOrg("Gamma", "gamma", 5, "admin@gamma.example"), "ops") })
        for ((slug, why) in listOf("nobody" to "There is no organisation", "acme" to "There is no organisation 'acme'", "gamma" to "is provisioning")) {
            val out = java.io.ByteArrayOutputStream()
            assertEquals(false, MasterCommands.debugRenew(store, renewer, slug, java.io.PrintStream(out, true)), slug)
            assertTrue(out.toString().contains(why), out.toString())
        }
        assertEquals(1, delegations.current(deleted)!!.serial, "nothing issued")
    }

    @Test
    fun suspendedOrganisationsAreRenewedAndOnesBeingSetUpAreNot() {
        val active = org("acme")
        val suspended = org("beta")
        db.immediate { store.setStatus(it, suspended.orgId, OrgStatus.SUSPENDED, "unpaid") }
        runtimes.failStart = "no"
        val stopped = assertIs<ProvisionOutcome.Stopped>(runBlocking { provisioner.create(NewOrg("Gamma", "gamma", 5, "admin@gamma.example"), "ops") }).org
        now += 89 * day
        assertEquals(listOf(active.orgId, suspended.orgId), renewer.renewDue())
        assertEquals(1, store.secrets(stopped.orgId)!!.delegationSerial)
    }

    @Test
    fun aFailedWriteRecordsNothingKeepsWhatWasThereAndTheOthersAreStillRenewed() {
        val broken = org("acme")
        val healthy = org("beta")
        val before = Files.readAllBytes(file(broken))
        Files.delete(file(broken))
        Files.createDirectories(file(broken).resolve("blocker")) // a non-empty directory where the file goes: the move fails
        now += 89 * day
        assertEquals(listOf(healthy.orgId), renewer.renewDue())
        assertEquals(1, store.secrets(broken.orgId)!!.delegationSerial, "nothing recorded for the failed one")
        assertEquals("org.delegation.renew_failed", audit.page(2, 0).first { it.target == "org:${broken.orgId}" }.action)
        assertTrue(Files.isDirectory(file(broken).resolve("blocker")), "what was there is untouched")
        assertEquals(listOf(file(broken).resolve("blocker")), Files.list(file(broken)).toList(), "no temporary file is left")

        file(broken).toFile().deleteRecursively()
        Files.write(file(broken), before)
        assertEquals(listOf(broken.orgId), renewer.renewDue(), "the next run tries again")
        assertEquals(2, delegations.current(broken)!!.serial)
    }

    @Test
    fun theSerialNeverRepeatsEvenWhenTheFileIsAheadOfTheDatabase() {
        val org = org()
        now += 61 * day
        renewer.renewDue()
        val ahead = Files.readAllBytes(file(org))
        // A crash after the file was written but before the row committed: put the database one serial back.
        db.immediate { it.prepareStatement("UPDATE master_org_secrets SET delegation_serial = 1").use { st -> st.executeUpdate() } }
        now += 61 * day
        renewer.renewDue()
        assertEquals(3, delegations.current(org)!!.serial)
        assertTrue(!ahead.contentEquals(Files.readAllBytes(file(org))))
    }

    @Test
    fun theDeviceLimitIsChangedBySigningANewDelegationWithTheSameEnd() {
        val org = org()
        val end = delegations.current(org)!!.validTo
        runtimes.devices = 12
        now += day
        val saved = assertIs<MaxDevicesOutcome.Saved>(runBlocking { operations.changeMaxDevices(org.orgId, 200, "ops") })
        assertEquals(200, saved.org.maxDevices)
        val cert = delegations.current(org)!!
        assertEquals(2, cert.serial)
        assertEquals(200, cert.maxDevices)
        assertEquals(end, cert.validTo)
        assertEquals("org.max_devices", audit.page(1, 0).single().action)

        assertEquals(
            MaxDevicesOutcome.Refused("ACME already has 12 devices."),
            runBlocking { operations.changeMaxDevices(org.orgId, 11, "ops") },
        )
        assertIs<MaxDevicesOutcome.Saved>(runBlocking { operations.changeMaxDevices(org.orgId, 12, "ops") }, "exactly the count is allowed")
        assertEquals(MaxDevicesOutcome.Refused(MasterStrings.MAX_DEVICES_RANGE), runBlocking { operations.changeMaxDevices(org.orgId, 100_001, "ops") })
        assertEquals(12, store.org(org.orgId)!!.maxDevices)
    }

    @Test
    fun aLimitChangeCloseToTheEndAlsoRenews() {
        val org = org()
        now += 70 * day
        assertIs<MaxDevicesOutcome.Saved>(runBlocking { operations.changeMaxDevices(org.orgId, 80, "ops") })
        assertEquals(now + 90 * day, delegations.current(org)!!.validTo)
    }

    @Test
    fun noLimitChangeWhileTheHubIsStopped() {
        val org = org()
        val before = Files.readAllBytes(file(org))
        runBlocking { runtimes.stop(org.orgId) }
        assertEquals(
            MaxDevicesOutcome.Refused("ACME isn't running: its hub is stopped"),
            runBlocking { operations.changeMaxDevices(org.orgId, 80, "ops") },
        )
        assertContentEquals(before, Files.readAllBytes(file(org)))
        assertEquals(50, store.org(org.orgId)!!.maxDevices)
    }

    @Test
    fun renewUsesTheCurrentMaxDevicesEvenWhenGivenAStaleOrgSnapshot() {
        val snapshot = org()
        assertEquals(50, snapshot.maxDevices)
        // Operator raises max_devices after the snapshot was read (serial 2 with maxDevices=120).
        now += day
        assertIs<MaxDevicesOutcome.Saved>(runBlocking { operations.changeMaxDevices(snapshot.orgId, 120, "ops") })
        assertEquals(120, delegations.current(snapshot)!!.maxDevices)

        // Renewing with the stale snapshot (which still says 50) must read 120 inside the write lock.
        val renewed = renewer.renew(snapshot, "master")
        assertEquals(3, renewed.serial)
        assertEquals(120, renewed.maxDevices)
        assertEquals(120, delegations.current(snapshot)!!.maxDevices)
    }
}
