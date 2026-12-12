package com.transfer.flash.server.master

import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.immediate
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The organisations' hubs (MASTER-MULTITENANT-PLAN §7.6). */
class TenantRuntimeManagerTest {
    private val db = freshMasterDatabase()
    private val kek = SecretBox.ofKey(ByteArray(32) { 2 })
    private val store = MasterStore(db).also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db)
    private val specs = ConcurrentHashMap<Long, TenantSpec>()
    private val failing = ConcurrentHashMap.newKeySet<String>()
    private val inFlight = AtomicInteger()
    private val maxInFlight = AtomicInteger()
    private val stopped = ConcurrentHashMap.newKeySet<Long>()
    private val factory = TenantRuntimeFactory { spec ->
        maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
        try {
            Thread.sleep(50)
            if (spec.slug in failing) error("Address already in use")
            specs[spec.orgId] = spec
            object : TenantRuntime by FakeRuntime(spec.orgId, FakeRuntimes()) {
                override fun stop() { stopped += spec.orgId }
            }
        } finally {
            inFlight.decrementAndGet()
        }
    }
    private val manager = TenantRuntimeManager(store, kek, TestMasterRole.databases(), factory, "https://flash.example", 3) { OrgHooks(store, audit, it) }

    @AfterTest
    fun cleanUp() = db.close()

    private fun org(slug: String, status: OrgStatus = OrgStatus.ACTIVE): OrgRecord = db.immediate { conn ->
        val id = store.nextOrgId(conn)
        store.insertProvisioning(conn, id, slug, "Org $slug", 10, Files.createTempDirectory("org").toString())
        store.insertSecrets(conn, id, kek.sealBytes("pw-$id".toByteArray(), MasterSeal.dbPassword(id)), 1)
        store.setRootFingerprint(conn, id, "%064X".format(id))
        store.setStatus(conn, id, status)
        store.org(conn, id)!!
    }

    @Test
    fun aHubIsStartedWithTheMastersSettingsForThatOrganisation() {
        val org = org("acme")
        val runtime = runBlocking { manager.start(org) }
        assertSame(runtime, manager.running(org.orgId))
        assertSame(runtime, runBlocking { manager.start(org) }, "starting twice returns the running hub")
        val spec = specs.getValue(org.orgId)
        assertEquals("https://flash.example/o/acme", spec.externalUrl)
        assertEquals("/o/acme", spec.publicBasePath)
        assertEquals("/o/acme/console", spec.consoleBasePath)
        assertEquals(org.publicPort to org.adminPort, spec.publicPort to spec.adminPort)
        assertEquals("pw-${org.orgId}", spec.dbPassword)
        assertEquals(org.dbRole, spec.dbUser)
        assertTrue(spec.jdbcUrl.endsWith("/${org.dbName}"))
        assertEquals("%064X".format(org.orgId), spec.rootFingerprint)
        assertEquals(org.orgId, spec.hooks.orgId)
        assertFalse(spec.toString().contains("pw-"), "the password is never printed")
        assertEquals(TenantState.Running, manager.state(org.orgId))
    }

    @Test
    fun aHubThatCannotStartIsDegradedAloneUntilItStarts() {
        val good = org("acme")
        val bad = org("beta")
        failing += "beta"
        runBlocking { manager.startAll() }
        assertEquals(TenantState.Running, manager.state(good.orgId))
        assertEquals(TenantState.Degraded("Address already in use"), manager.state(bad.orgId))
        assertTrue(manager.anyDegraded())
        assertEquals("Address already in use", assertFailsWith<IllegalStateException> { runBlocking { manager.start(bad) } }.message)

        failing.clear()
        runBlocking { manager.start(bad) }
        assertEquals(TenantState.Running, manager.state(bad.orgId))
        assertFalse(manager.anyDegraded())
    }

    @Test
    fun onlyActiveOrganisationsStartAndAtMostFourAtATime() {
        val active = (1..9).map { org("org-$it") }
        org("paused", OrgStatus.SUSPENDED)
        org("newco", OrgStatus.PROVISIONING)
        runBlocking { manager.startAll() }
        assertEquals(active.map { it.orgId }.toSet(), specs.keys)
        assertTrue(maxInFlight.get() in 2..TenantRuntimeManager.MAX_PARALLEL_STARTS, "in parallel, bounded: ${maxInFlight.get()}")
    }

    @Test
    fun stoppingAndRestartingAHub() {
        val org = org("acme")
        val first = runBlocking { manager.start(org) }
        runBlocking { manager.stop(org.orgId) }
        assertNull(manager.running(org.orgId))
        assertEquals(TenantState.Stopped, manager.state(org.orgId))
        assertEquals(setOf(org.orgId), stopped)
        runBlocking { manager.stop(org.orgId) } // nothing running: nothing happens
        val again = runBlocking { manager.restart(org) }
        assertTrue(first !== again)
        runBlocking { manager.stopAll() }
        assertNull(manager.running(org.orgId))
    }
}
