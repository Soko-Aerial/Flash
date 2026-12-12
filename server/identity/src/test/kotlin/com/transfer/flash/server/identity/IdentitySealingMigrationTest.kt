package com.transfer.flash.server.identity

import com.transfer.flash.server.storage.Migrator
import com.transfer.flash.server.storage.ServerDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.transfer.flash.server.testing.PostgresTestDatabase

/**
 * ADR-124: the sealing-key tables and their cleanup triggers. The SQLite step 2 is part of the M1 Postgres baseline
 * (ADR-394); this checks that a device row that existed before any key was published (as an imported 2.3.x row) still
 * gets working sealing storage and that the triggers fire for it.
 */
class IdentitySealingMigrationTest {

    private fun tableExists(db: ServerDatabase, name: String): Boolean = db.withConnection { c ->
        c.prepareStatement("SELECT 1 FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = ?").use { s ->
            s.setString(1, name)
            s.executeQuery().use { it.next() }
        }
    }

    @Test
    fun aDeviceThatExistedBeforeAnyKeyGainsWorkingSealingStorage() {
        PostgresTestDatabase.fresh().use { db ->
            // The v1 baseline (ADR-394), as a hub that predates every later identity step left it.
            Migrator(db).apply { register(IdentityStore.COMPONENT, IdentityStore.MIGRATIONS.take(1)); migrate() }
            assertEquals(1, Migrator(db).currentVersion(IdentityStore.COMPONENT))
            db.withTransaction { c ->
                c.createStatement().use {
                    it.execute(
                        "INSERT INTO hub_devices(device_id, subject_public_key, serial, name, department, role, enrolled_at, cert_expiry, " +
                            "status, status_changed_at) VALUES('dev-old','AAAA',1,'Old phone','eng','member',1,2,'ACTIVE',1)",
                    )
                }
            }

            val store = IdentityStore.open(db)

            assertEquals(IdentityStore.MIGRATIONS.size, Migrator(db).currentVersion(IdentityStore.COMPONENT))
            assertTrue(tableExists(db, "hub_sealing_keys") && tableExists(db, "hub_sealing_retired"))
            assertNotNull(store.device("dev-old"), "the enrolled device survived the upgrade")
            assertNull(store.sealingKey("dev-old"), "no key until the device publishes one")

            val stored = store.putSealingKey("dev-old", "SPKI", "SIG", "FP1", 10L)
            assertTrue(stored is SealingPutOutcome.Stored)
            assertNotNull(store.sealingKey("dev-old"))
            // the cleanup trigger created by the migration fires for a device that existed BEFORE it
            store.setStatus("dev-old", DeviceStatus.REVOKED, 20L)
            assertNull(store.sealingKey("dev-old"), "revoking a pre-existing device removes its key")
            // and re-running the migration is a no-op
            IdentityStore.open(db)
            assertEquals(IdentityStore.MIGRATIONS.size, Migrator(db).currentVersion(IdentityStore.COMPONENT))
        }
    }
}
