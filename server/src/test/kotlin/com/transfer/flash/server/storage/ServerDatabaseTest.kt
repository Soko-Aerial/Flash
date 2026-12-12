package com.transfer.flash.server.storage

import com.transfer.flash.server.mailbox.MailboxLimits
import com.transfer.flash.server.mailbox.MailboxQueue
import com.transfer.flash.server.testing.PostgresTestDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertFailsWith

/**
 * The Postgres [ServerDatabase] (M1, ADR-394, MASTER-MULTITENANT-PLAN §5.3/§5.6). The SQLite-only tests that lived here
 * (pragmas, WAL, auto-vacuum, incremental vacuum) were replaced: Postgres has none of them (autovacuum does the work).
 */
class ServerDatabaseTest {

    private lateinit var database: ServerDatabase
    private val extra = mutableListOf<ServerDatabase>()

    @Before
    fun setUp() {
        database = PostgresTestDatabase.fresh(poolSize = 1)
    }

    @After
    fun tearDown() {
        database.close()
        extra.forEach { runCatching { it.close() } }
    }

    private fun db(pool: Int = 4): ServerDatabase = PostgresTestDatabase.fresh(poolSize = pool).also { extra += it }

    private fun tables(conn: Connection): Set<String> = conn.query(
        "SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema()",
    ) { it.getString(1) }.toSet()

    private fun columnTypes(conn: Connection, table: String): Map<String, String> = conn.query(
        "SELECT column_name, data_type FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = ?",
        table,
    ) { it.getString(1) to it.getString(2) }.toMap()

    private fun indexes(conn: Connection, table: String): Set<String> =
        conn.query("SELECT indexname FROM pg_indexes WHERE schemaname = current_schema() AND tablename = ?", table) { it.getString(1) }.toSet()

    private fun createScratchTable(db: ServerDatabase) {
        db.withConnection { it.createStatement().use { st -> st.execute("CREATE TABLE t(x BIGINT)") } }
    }

    private fun count(db: ServerDatabase): Long = db.withConnection { it.scalarLong("SELECT COUNT(*) FROM t") }

    @Test
    fun theDatabaseItselfOwnsOnlyTheLegacyComponent() {
        database.withConnection { conn ->
            val tables = tables(conn)
            assertTrue("device_registry table should exist", tables.contains("device_registry"))
            assertTrue("audit_log table should exist", tables.contains("audit_log"))
            assertTrue(tables.contains("schema_migrations"))
            assertFalse("the mailbox schema belongs to the mailbox migrations, not ServerDatabase", tables.contains("mailbox_envelopes"))
            assertEquals(1L, conn.scalarLong("SELECT version FROM schema_migrations WHERE component = 'legacy'"))
        }
    }

    @Test
    fun theMailboxBaselineCreatesTheCurrentSchemaWithItsIndexesAndConstraint() {
        MailboxQueue(database, MailboxLimits())
        database.withConnection { conn ->
            val columns = columnTypes(conn, "mailbox_envelopes")
            assertEquals("bigint", columns["seq"])
            assertEquals("bytea", columns["payload"])
            assertEquals("bigint", columns["payload_bytes"])
            assertEquals("bigint", columns["expires_at"])
            assertEquals("text", columns["group_id"])
            assertEquals("bigint", columns["sealed"])
            assertEquals("text", columns["undeliverable_reason"])
            assertFalse("the delivered flag is gone: a delivered row is deleted", columns.containsKey("delivered"))
            assertFalse(columns.containsKey("auth_tag"))

            val idx = indexes(conn, "mailbox_envelopes")
            assertTrue(idx.contains("idx_mailbox_target_seq"))
            assertTrue("deleteExpired needs an index on expires_at (REL-11)", idx.contains("idx_mailbox_expires"))
            assertTrue(idx.contains("idx_mailbox_origin"))
            assertTrue(idx.contains("idx_mailbox_target_deliverable"))
            val unique = conn.scalarLong(
                "SELECT COUNT(*) FROM pg_constraint WHERE conrelid = 'mailbox_envelopes'::regclass AND contype = 'u'",
            )
            assertEquals("the dedup key must be a UNIQUE constraint", 1L, unique)
        }
    }

    /** §5.3: every pooled connection waits at most 5 s for a lock, so a nested writer fails instead of hanging. */
    @Test
    fun everyPooledConnectionCarriesTheLockTimeout() {
        val db = db(pool = 4)
        val open = mutableListOf<Connection>()
        try {
            repeat(4) { open += db.dataSource.connection } // four AT ONCE, so four distinct connections exist
            assertEquals(4, open.map { System.identityHashCode(it) }.toSet().size)
            for (conn in open) {
                assertEquals("5s", conn.queryOne("SHOW lock_timeout") { it.getString(1) })
                assertEquals("ESCAPE '\\' relies on it (M0 S-A7)", "on", conn.queryOne("SHOW standard_conforming_strings") { it.getString(1) })
            }
        } finally {
            open.forEach { runCatching { it.close() } }
        }
    }

    /** §5.3: the advisory lock serialises writers exactly as SQLite's BEGIN IMMEDIATE did. */
    @Test
    fun writeTransactionsAreSerialisedByTheHubWriteLock() {
        val db = db(pool = 8)
        createScratchTable(db)
        val inside = AtomicInteger(0)
        val maxInside = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(6)
        val start = CountDownLatch(1)
        try {
            val futures = (1..6).map { i ->
                pool.submit {
                    start.await()
                    repeat(5) {
                        db.withTransaction { conn ->
                            val now = inside.incrementAndGet()
                            maxInside.accumulateAndGet(now) { a, b -> maxOf(a, b) }
                            conn.update("INSERT INTO t(x) VALUES(?)", i.toLong())
                            Thread.sleep(5)
                            inside.decrementAndGet()
                        }
                    }
                }
            }
            start.countDown()
            futures.forEach { it.get(60, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals("never two writers inside the lock at once", 1, maxInside.get())
        assertEquals(30L, count(db))
    }

    /** M0 S7: a second write on ANOTHER connection from inside a write fails within lock_timeout (5 s), never hangs. */
    @Test
    fun aNestedWriterOnAnotherConnectionFailsWithinSixSeconds() {
        val db = db(pool = 2)
        createScratchTable(db)
        val started = System.nanoTime()
        val failure = assertFailsWith<SQLException> {
            db.immediate { _ -> db.immediate { inner -> inner.update("INSERT INTO t(x) VALUES (1)") } }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("the nested writer must give up after lock_timeout, took $elapsedMs ms", elapsedMs < 6_000)
        assertEquals("lock_not_available", "55P03", failure.sqlState)
        assertEquals(0L, count(db))
    }

    /** The test guard (template1 event trigger) refuses a write that bypasses the lock, so the suite catches one. */
    @Test
    fun aWriteWithoutTheLockIsRefusedByTheTestGuard() {
        val db = db()
        createScratchTable(db)
        val e = assertFailsWith<SQLException> { db.withConnection { it.update("INSERT INTO t(x) VALUES (1)") } }
        assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("without the hub write lock"))
        db.withTransaction { it.update("INSERT INTO t(x) VALUES (1)") }
        assertEquals(1L, count(db))
    }

    @Test
    fun bigintValuesRoundTripBeyondThirtyTwoBits() {
        val db = db()
        createScratchTable(db)
        val values = listOf(Long.MAX_VALUE, Long.MIN_VALUE, 1L shl 40, 1_760_000_000_000L, -1L)
        db.withTransaction { conn -> values.forEach { conn.update("INSERT INTO t(x) VALUES (?)", it) } }
        val read = db.withConnection { it.query("SELECT x FROM t") { rs -> rs.getLong(1) } }.toSet()
        assertEquals(values.toSet(), read)
    }

    @Test
    fun withTransactionRollsBackOnAnyThrowable() {
        val db = db()
        createScratchTable(db)
        assertFailsWith<IllegalStateException> {
            db.withTransaction { conn ->
                conn.update("INSERT INTO t VALUES (1)")
                error("boom")
            }
        }
        assertEquals(0L, count(db))
        // The connection went back to the pool in autocommit mode, without the lock: the next write works.
        db.withTransaction { conn -> conn.update("INSERT INTO t VALUES (2)") }
        assertEquals(1L, count(db))
    }

    @Test
    fun aUniqueViolationIsReportedAsSqlState23505AndRollsBackTheWholeTransaction() {
        val db = db()
        db.withConnection { it.createStatement().use { st -> st.execute("CREATE TABLE u(k TEXT PRIMARY KEY)") } }
        val e = assertFailsWith<SQLException> {
            db.withTransaction { conn ->
                conn.update("INSERT INTO u(k) VALUES ('a')")
                conn.update("INSERT INTO u(k) VALUES ('a')")
            }
        }
        assertEquals("unique_violation", "23505", e.sqlState)
        assertEquals(0L, db.withConnection { it.scalarLong("SELECT COUNT(*) FROM u") })
    }

    @Test
    fun probeReportsHealthWithoutWalFieldsAndThenFailureAfterClose() {
        val db = db()
        val ok = db.probe()
        assertTrue(ok.ok)
        assertNull(ok.error)
        assertNull("Postgres has no WAL file to report (docs/protocol.md)", ok.walPages)
        assertNull(ok.walCheckpointedPages)
        db.close()
        val down = db.probe()
        assertFalse("a closed database must be reported down", down.ok)
        assertNotNull(down.error)
    }

    @Test
    fun closeIsIdempotentAndTheDataSurvivesAReopen() {
        val url = PostgresTestDatabase.freshUrl()
        val first = PostgresTestDatabase.open(url).also { extra += it }
        first.registerDevice(DeviceRegistryRecord("d1", "n", "MEMBER", "eng", 1L, 1L, 1L))
        first.close()
        first.close() // second close must not throw
        assertTrue(first.isClosed)
        val reopened = PostgresTestDatabase.open(url).also { extra += it }
        assertEquals("n", reopened.getDevice("d1")?.friendlyName)
    }

    @Test
    fun onlyAPostgresUrlIsAccepted() {
        assertFailsWith<IllegalArgumentException> { ServerDatabase("jdbc:sqlite:hub.db", "u", "p") }
    }

    @Test
    fun describeNeverIncludesUrlParameters() {
        assertEquals("db.example:5432/hub", ServerDatabase.describe("jdbc:postgresql://db.example:5432/hub?password=secret&ssl=true"))
    }

    @Test
    fun testDeviceRegistryCrudOperations() {
        val now = System.currentTimeMillis()
        val device = DeviceRegistryRecord(
            deviceId = "dev-alpha-001",
            friendlyName = "Alpha Pixel 9",
            role = "FIELD_OPERATOR",
            department = "LOGISTICS",
            certSerial = 100245L,
            enrolledAt = now,
            lastSeenAt = now,
        )

        database.registerDevice(device)

        val retrieved = database.getDevice("dev-alpha-001")
        assertNotNull(retrieved)
        assertEquals("Alpha Pixel 9", retrieved?.friendlyName)
        assertEquals("FIELD_OPERATOR", retrieved?.role)
        assertEquals("LOGISTICS", retrieved?.department)
        assertEquals(100245L, retrieved?.certSerial)

        val updatedTime = now + 5000L
        val updated = database.updateDeviceLastSeen("dev-alpha-001", updatedTime)
        assertTrue(updated)

        val updatedRecord = database.getDevice("dev-alpha-001")
        assertEquals(updatedTime, updatedRecord?.lastSeenAt)

        assertNull(database.getDevice("non-existent-device"))
    }

    @Test
    fun testAuditLogChaining() {
        val entry1 = AuditLogRecord(
            timestamp = 1000L,
            actor = "admin-root",
            action = "DEVICE_ENROLLED",
            target = "dev-alpha-001",
            details = "Enrolled via offline token",
            prevHash = "GENESIS_HASH",
            entryHash = "HASH_ENTRY_1",
        )
        val id1 = database.insertAuditLog(entry1)
        assertTrue(id1 > 0)

        val entry2 = AuditLogRecord(
            timestamp = 2000L,
            actor = "admin-root",
            action = "DEVICE_REVOKED",
            target = "dev-alpha-001",
            details = "Compromised credential reported",
            prevHash = "HASH_ENTRY_1",
            entryHash = "HASH_ENTRY_2",
        )
        val id2 = database.insertAuditLog(entry2)
        assertTrue(id2 > id1)

        val latest = database.getLatestAuditLog()
        assertNotNull(latest)
        assertEquals(id2, latest?.id)
        assertEquals("DEVICE_REVOKED", latest?.action)
        assertEquals("HASH_ENTRY_1", latest?.prevHash)
        assertEquals("HASH_ENTRY_2", latest?.entryHash)
    }
}
