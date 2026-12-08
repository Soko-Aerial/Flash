package com.transfer.flash.server.master

import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.testing.PostgresTestDatabase
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicLong

/** A fresh `flash_master` for one test: a schema of the test server, without the hub's own tables. */
internal fun freshMasterDatabase(): ServerDatabase =
    ServerDatabase(PostgresTestDatabase.freshUrl(), PostgresTestDatabase.USER, PostgresTestDatabase.PASSWORD, maxPoolSize = 4, legacySchema = false)

/**
 * The master's own PostgreSQL role as production has it: `LOGIN CREATEROLE CREATEDB` and not a superuser, so the tests
 * prove the provisioning statements work with exactly the privileges the deploy guide grants (§7.2).
 */
internal object TestMasterRole {
    const val NAME: String = "flash_master_test"
    const val PASSWORD: String = "master-test-password"

    /** The server's maintenance database, without the `user=` option the fixture's URL carries. */
    val url: String by lazy {
        val admin = PostgresTestDatabase.adminUrl()
        DriverManager.getConnection(admin, PostgresTestDatabase.USER, PostgresTestDatabase.PASSWORD).use { c ->
            c.createStatement().use { st ->
                st.execute(
                    "DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '$NAME') THEN " +
                        "CREATE ROLE $NAME LOGIN CREATEROLE CREATEDB NOSUPERUSER PASSWORD '$PASSWORD'; END IF; END $$",
                )
            }
        }
        admin.substringBefore('?')
    }

    fun databases(): TenantDatabases = TenantDatabases(url, NAME, PASSWORD)

    private val nextId = AtomicLong(1)

    /**
     * Moves [db]'s organisation id sequence to ids no other test of this JVM uses, because every test's `flash_org_<id>`
     * database and role live on the one shared server (schemas are per test, roles and databases are not).
     */
    fun reserveOrgIds(db: ServerDatabase, count: Long = 20) {
        val start = nextId.getAndAdd(count)
        db.withConnection { c ->
            c.createStatement().use { it.execute("SELECT setval(pg_get_serial_sequence('master_orgs', 'org_id'), $start, false)") }
        }
    }
}
