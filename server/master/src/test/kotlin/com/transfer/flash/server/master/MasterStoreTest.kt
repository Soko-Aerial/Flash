package com.transfer.flash.server.master

import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.query
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `flash_master`'s organisation rows (MASTER-MULTITENANT-PLAN §7.3). */
class MasterStoreTest {
    private val db = freshMasterDatabase()
    private var now = 1_765_000_000_000L
    private val store = MasterStore(db) { now }

    @AfterTest
    fun cleanUp() = db.close()

    private fun create(slug: String, name: String = slug.uppercase()): OrgRecord = db.immediate { conn ->
        val id = store.nextOrgId(conn)
        store.insertProvisioning(conn, id, slug, name, 1000, "/data/orgs/$id")
    }

    @Test
    fun theMasterDatabaseHoldsOnlyMasterTables() {
        val tables = db.withConnection { c ->
            c.query("SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema() ORDER BY table_name") { it.getString(1) }
        }
        assertEquals(
            listOf(
                "master_admins", "master_audit", "master_console_logins", "master_meta", "master_org_logos", "master_org_secrets", "master_orgs",
                "master_sessions", "schema_migrations",
            ),
            tables,
        )
        MasterStore(db) // a second start migrates nothing and fails nothing
    }

    @Test
    fun aNewOrganisationGetsItsNamesAndPortsFromItsId() {
        val org = create("acme", "Acme Works")
        assertEquals(OrgStatus.PROVISIONING, org.status)
        assertEquals(ProvisioningStep.ROW, org.provisioningStep)
        assertEquals("flash_org_${org.orgId}", org.dbName)
        assertEquals(org.dbName, org.dbRole)
        assertEquals(OrgRules.publicPort(org.orgId), org.publicPort)
        assertEquals(OrgRules.adminPort(org.orgId), org.adminPort)
        assertEquals(now, org.createdAtMs)
        assertEquals(org, store.orgBySlug("acme"))
        assertEquals(listOf(org), store.orgs())
        assertNull(store.orgBySlug("beta"))
    }

    @Test
    fun aSlugIsUsedOnce() {
        create("acme")
        assertEquals(MasterStrings.SLUG_TAKEN, assertFailsWith<SlugTakenException> { create("acme") }.message)
        assertEquals(1, store.orgs().size)
    }

    @Test
    fun aStatusChangeClearsTheStepWhenActiveAndKeepsTheReasonWhenSuspended() {
        val org = create("acme")
        db.immediate { store.setStep(it, org.orgId, ProvisioningStep.RUNTIME) }
        assertEquals(ProvisioningStep.RUNTIME, store.org(org.orgId)?.provisioningStep)
        now += 5
        db.immediate { store.setStatus(it, org.orgId, OrgStatus.ACTIVE) }
        val active = store.org(org.orgId)!!
        assertEquals(OrgStatus.ACTIVE, active.status)
        assertNull(active.provisioningStep)
        assertEquals(now, active.updatedAtMs)
        db.immediate { store.setStatus(it, org.orgId, OrgStatus.SUSPENDED, "unpaid") }
        assertEquals("unpaid", store.org(org.orgId)?.suspendedReason)
    }

    @Test
    fun theDelegationSerialOnlyGoesUp() {
        val org = create("acme")
        db.immediate { store.insertSecrets(it, org.orgId, byteArrayOf(1, 2), kekVersion = 1) }
        db.immediate { store.setDelegation(it, org.orgId, 1, now + 1000) }
        db.immediate { store.setDelegation(it, org.orgId, 2, now + 2000) }
        assertFailsWith<IllegalStateException> { db.immediate { store.setDelegation(it, org.orgId, 2, now + 3000) } }
        assertFailsWith<IllegalStateException> { db.immediate { store.setDelegation(it, org.orgId, 1, now + 3000) } }
        val secrets = store.secrets(org.orgId)!!
        assertEquals(2, secrets.delegationSerial)
        assertEquals(now + 2000, secrets.delegationValidToMs)
    }

    @Test
    fun onlyAnOrganisationStillBeingSetUpCanBeDiscarded() {
        val a = create("acme")
        val b = create("beta")
        db.immediate { store.insertSecrets(it, a.orgId, byteArrayOf(1), 1) }
        db.immediate { store.deleteProvisioning(it, a.orgId) }
        assertNull(store.org(a.orgId))
        assertNull(store.secrets(a.orgId))
        db.immediate { store.setStatus(it, b.orgId, OrgStatus.ACTIVE) }
        assertFailsWith<IllegalStateException> { db.immediate { store.deleteProvisioning(it, b.orgId) } }
        assertEquals(OrgStatus.ACTIVE, store.org(b.orgId)?.status)
    }

    @Test
    fun theListingSwitchesAndMetaArePersisted() {
        val org = create("acme")
        db.immediate { store.setListingAllowed(it, org.orgId, true) }
        db.immediate { store.setListedByOrg(it, org.orgId, true) }
        db.immediate { store.setMaxDevices(it, org.orgId, 250) }
        val read = MasterStore(db) { now }.org(org.orgId)!!
        assertTrue(read.listingAllowedByMaster && read.listedByOrg)
        assertEquals(250, read.maxDevices)
        assertNull(store.meta("k"))
        store.putMeta("k", "1")
        store.putMeta("k", "2")
        assertEquals("2", store.meta("k"))
    }
}
