package com.transfer.flash.server

import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.mailbox.EnqueueResult
import com.transfer.flash.server.mailbox.MailboxLimits
import com.transfer.flash.server.mailbox.MailboxMessage
import com.transfer.flash.server.mailbox.MailboxQueue
import com.transfer.flash.server.mailbox.DeviceRegistry
import com.transfer.flash.server.storage.Migrator
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.query
import com.transfer.flash.server.storage.scalarLong
import com.transfer.flash.server.testing.PostgresTestDatabase
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * `migrate-from-sqlite` against a SQLite file built by the 2.3.x schema code (`sqlite-2.3.x-schema.sql`, produced in M0
 * from the code before M1 changed it). MASTER-MULTITENANT-PLAN §5.7.
 */
class SqliteImportTest {

    private val dirs = mutableListOf<File>()
    private val dbs = mutableListOf<ServerDatabase>()

    @AfterTest
    fun cleanUp() {
        dbs.forEach { runCatching { it.close() } }
        dirs.forEach { it.deleteRecursively() }
    }

    private fun tempDir(): File = Files.createTempDirectory("flash-import").toFile().also { dirs += it }

    /** The fixture's statements; a trigger body (BEGIN ... END;) holds semicolons of its own. */
    private fun fixtureStatements(): List<String> {
        val text = SqliteImportTest::class.java.classLoader.getResource("sqlite-2.3.x-schema.sql")!!.readText()
        val out = ArrayList<String>()
        val current = StringBuilder()
        for (line in text.lines()) {
            if (line.startsWith("--") || (line.isBlank() && current.isEmpty())) continue
            current.appendLine(line)
            val stmt = current.toString().trim()
            val inTrigger = stmt.startsWith("CREATE TRIGGER", ignoreCase = true)
            if (stmt.endsWith(";") && (!inTrigger || stmt.endsWith("END;", ignoreCase = true))) {
                out += stmt.removeSuffix(";")
                current.clear()
            }
        }
        check(current.isBlank()) { "unterminated statement in the fixture: $current" }
        return out
    }

    private fun sqliteFile(populate: (Connection) -> Unit = ::populate): File {
        val file = File(tempDir(), "flash-hub.db")
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { c ->
            c.createStatement().use { st -> fixtureStatements().forEach(st::execute) }
            populate(c)
        }
        return file
    }

    private fun Connection.exec(sql: String, vararg params: Any?) = prepareStatement(sql).use { st ->
        params.forEachIndexed { i, p -> st.setObject(i + 1, p) }
        st.executeUpdate()
    }

    /** Representative 2.3.x rows: insertion order that is NOT alphabetical, AUTOINCREMENT gaps, BLOBs, the totals row. */
    private fun populate(c: Connection) {
        c.exec("INSERT INTO hub_counters(name, value) VALUES('device_serial', 1042)")
        c.exec("INSERT INTO hub_meta(k, v) VALUES('hub-name', 'Acme')")
        c.exec(
            "INSERT INTO hub_invites(invite_id, token_hash, department, role, created_at, expires_at, max_uses, uses, note, created_by) " +
                "VALUES('inv-1', 'hash-1', 'zeta', 'member', 1, 2, 1, 0, 'Desk', 'boss')",
        )
        c.exec(
            "INSERT INTO hub_devices(device_id, subject_public_key, serial, name, department, role, enrolled_at, cert_expiry, status, status_changed_at, delegation_serial) " +
                "VALUES('dev-b', 'spki-b', 1041, 'Bea', 'ops', 'MEMBER', 1760000000000, 1762592000000, 'ACTIVE', 1760000000000, 1)",
        )
        c.exec("INSERT INTO hub_revocations(id, kind, subject, reason, revoked_at, revoked_by) VALUES(1, 'DEVICE', 'old-1', 'lost', 1, 'root')")
        c.exec("INSERT INTO hub_revocations(id, kind, subject, reason, revoked_at, revoked_by) VALUES(7, 'DEVICE', 'old-7', 'lost', 2, 'root')")
        c.exec("DELETE FROM hub_revocations WHERE id = 7") // sqlite_sequence keeps 7: ids are never reused
        for ((id, name) in listOf("zeta" to "Zeta", "alpha" to "Alpha", "mid" to "Mid")) {
            c.exec("INSERT INTO dir_departments(id, name, admin_ids, version, hidden, external_contact) VALUES(?, ?, '', 1, 0, 0)", id, name)
        }
        c.exec("INSERT INTO dir_members(device_id, department_id, display_name, role, subject_public_key, version) VALUES('dev-b', 'zeta', 'Bea', 'MEMBER', 'spki-b', 1)")
        c.exec("INSERT INTO dir_members(device_id, department_id, display_name, role, subject_public_key, version) VALUES('dev-a', 'alpha', 'Ann', 'MEMBER', 'spki-a', 1)")
        c.exec("INSERT INTO dir_groups(id, name, department_id, visibility, join_mode, admin_ids, created_at, version, join_link_revision) VALUES('g2', 'Two', 'zeta', 'LISTED', 'OPEN_IN_SCOPE', '', 5, 1, 1)")
        c.exec("INSERT INTO dir_groups(id, name, department_id, visibility, join_mode, admin_ids, created_at, version, join_link_revision) VALUES('g1', 'One', 'zeta', 'LISTED', 'OPEN_IN_SCOPE', '', 5, 1, 1)")
        c.exec("INSERT INTO dir_group_members(group_id, device_id) VALUES('g2', 'dev-b')")
        c.exec("INSERT INTO dir_group_members(group_id, device_id) VALUES('g2', 'dev-a')")
        c.exec("INSERT INTO directory_state(id, current_version, epoch_id, last_bumped_at_ms) VALUES(1, 9, 'epoch-1', 1)")
        c.exec("INSERT INTO org_member_statement(device_id, statement_serial, issued_at_ms, statement_bytes, signature_bytes, delegation_serial, version) VALUES('dev-b', 3, 1, ?, 'sig', 1, 1)", byteArrayOf(0, 1, 2, -1))
        c.exec(
            "INSERT INTO announcement(id, scope, department_id, title, body, author_kind, author_ref, author_name, author_role, created_at, updated_at, seq) " +
                "VALUES('a1', 'org', NULL, 'Fire drill', 'Meet at the parking lot', 'admin', 'root', 'Root', 'ADMIN', 1, 1, 1)",
        )
        c.exec("INSERT INTO announcement_state(key, value) VALUES('epoch', 'e-1'), ('seq', '1')")
        c.exec(
            "INSERT INTO mailbox_envelopes(seq, origin_device_id, target_device_id, msg_id, kind, payload, payload_bytes, group_id, sent_at, created_at, expires_at, sealed) " +
                "VALUES(40, 'dev-a', 'dev-b', 'm1', 'MSG_TEXT', ?, 3, NULL, 1, 1, 9999999999999, 0)",
            "abc".toByteArray(),
        )
        c.exec("INSERT INTO audit_log(timestamp, actor, action, target, details, prev_hash, entry_hash) VALUES(1, 'a', 'b', 'c', 'd', 'p', 'h')")
        c.exec("INSERT INTO admin_audit(idx, ts, actor, action, details, prev_hash, hash, sig, chain_ver) VALUES(0, 1, 'console', 'X', 'd', '0', 'h', NULL, 1)")
    }

    private fun sha256(file: File): String = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    private fun target(url: String): Connection = DriverManager.getConnection(url, PostgresTestDatabase.USER, PostgresTestDatabase.PASSWORD)

    private fun runImport(file: File, url: String): List<ImportedTable> =
        SqliteImport.openSource(file.toPath()).use { src -> target(url).use { SqliteImport.import(src, it, PrintStream(ByteArrayOutputStream())) } }

    private fun tableCount(url: String): Long = target(url).use { it.scalarLong("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = current_schema()") }

    @Test
    fun aTwoThreeHubFileIsImportedWithOrderSequencesAndCountsKeptAndTheSourceUnchanged() {
        val file = sqliteFile()
        val before = sha256(file)
        val url = PostgresTestDatabase.freshUrl()

        val report = runImport(file, url)

        assertEquals(before, sha256(file), "the SQLite file must never be modified")
        assertTrue(report.all { it.sourceRows == it.targetRows }, report.toString())
        assertEquals(3L, report.single { it.table == "dir_departments" }.targetRows)
        assertTrue(report.none { it.table.startsWith("announcement_fts") || it.table == "mailbox_totals" })

        val db = PostgresTestDatabase.open(url).also { dbs += it }
        // Every component is at its newest step, so opening the stores applies nothing and refuses nothing.
        db.withConnection { c ->
            val versions = c.query("SELECT component, version FROM schema_migrations") { it.getString(1) to it.getLong(2) }.toMap()
            assertEquals(SqliteImport.components().associate { (name, steps) -> name to steps.maxOf { it.version }.toLong() }, versions)
        }
        Migrator(db).apply { SqliteImport.components().forEach { (name, steps) -> register(name, steps) } }.migrate()

        // Insertion order (rowid -> row_seq) survives: departments come back as inserted, not sorted.
        val directory = OrganizationDirectory.open(db)
        assertEquals(listOf("zeta", "alpha", "mid"), directory.listDepartments().map { it.id })
        assertEquals(listOf("g2", "g1"), directory.listGroups().filter { it.departmentId == "zeta" }.map { it.id }, "equal created_at: rowid breaks the tie")
        assertEquals(listOf("dev-b", "dev-a"), directory.listGroups().single { it.id == "g2" }.memberDeviceIds)

        db.withConnection { c ->
            assertEquals(1042L, c.scalarLong("SELECT value FROM hub_counters WHERE name = 'device_serial'"), "the copy replaced the baseline seed")
            assertEquals(
                1L,
                c.scalarLong("SELECT COUNT(*) FROM hub_invites WHERE invite_id = 'inv-1' AND note = 'Desk' AND bound_spki_sha256 IS NULL"),
                "a 2.3.x invite has no key binding (M5): the column added after SQLite takes its default",
            )
            val blob = c.query("SELECT statement_bytes FROM org_member_statement WHERE device_id = 'dev-b'") { it.getBytes(1) }.single()
            assertTrue(byteArrayOf(0, 1, 2, -1).contentEquals(blob), "BLOB -> BYTEA keeps the bytes")
            assertEquals(1L, c.scalarLong("SELECT COUNT(*) FROM announcement WHERE search @@ to_tsquery('simple', 'park:*')"), "the search column covers imported rows")
            assertEquals(1L, c.scalarLong("SELECT rows FROM mailbox_totals WHERE k = 1"))
            assertEquals(3L, c.scalarLong("SELECT bytes FROM mailbox_totals WHERE k = 1"))
        }
        // Identity sequences continue after the imported values (and after sqlite_sequence's 7, not the surviving max 1).
        val nextRevocation = db.immediate { c ->
            c.query("INSERT INTO hub_revocations(kind, subject, reason, revoked_at, revoked_by) VALUES('DEVICE', 'new', '', 3, 'root') RETURNING id") { it.getLong(1) }.single()
        }
        assertEquals(8L, nextRevocation)
        val queue = MailboxQueue(db, MailboxLimits(), registry = DeviceRegistry.AcceptAll)
        val queued = assertIs<EnqueueResult.Queued>(runBlocking { queue.enqueue(MailboxMessage("dev-a", "dev-b", "m2", "MSG_TEXT", "{}", 1L)) })
        assertTrue(queued.seq > 40L, "a new envelope is delivered after the imported ones (seq ${queued.seq})")
    }

    @Test
    fun aFileNotAtTheTwoThreeVersionsIsRefusedByName() {
        val file = sqliteFile { c ->
            populate(c)
            c.exec("UPDATE schema_migrations SET version = 4 WHERE component = 'identity'")
        }
        val url = PostgresTestDatabase.freshUrl()
        val e = assertFailsWith<SqliteImportException> { runImport(file, url) }
        assertTrue(e.message!!.contains("identity is at 4, expected 5"), e.message)
        assertTrue(e.message!!.contains("Start the 2.3.x hub once on this file"), e.message)
        assertEquals(0L, tableCount(url), "nothing was written")
    }

    @Test
    fun aTargetThatIsNotEmptyIsRefused() {
        val file = sqliteFile()
        val url = PostgresTestDatabase.freshUrl()
        runImport(file, url)
        val e = assertFailsWith<SqliteImportException> { runImport(file, url) }
        assertTrue(e.message!!.contains("not empty"), e.message)
    }

    @Test
    fun aFailureHalfwayRollsBackTheBaselinesToo() {
        val file = sqliteFile { c ->
            populate(c)
            c.exec("ALTER TABLE hub_meta ADD COLUMN surprise TEXT")
        }
        val url = PostgresTestDatabase.freshUrl()
        val e = assertFailsWith<SqliteImportException> { runImport(file, url) }
        assertTrue(e.message!!.contains("surprise"), e.message)
        assertEquals(0L, tableCount(url), "the Postgres baselines were rolled back with the copy")
    }

    @Test
    fun theCommandNeedsItsArgumentsAndImportsThroughMain() {
        assertEquals(2, migrateFromSqlite(emptyArray(), env = emptyMap()))
        val file = sqliteFile()
        assertEquals(2, migrateFromSqlite(arrayOf("--sqlite", file.path), env = emptyMap()), "no database URL")
        val url = PostgresTestDatabase.freshUrl()
        val args = arrayOf(
            "--sqlite", file.path, "--db-url", url, "--db-user", PostgresTestDatabase.USER,
            "--db-password-file", PostgresTestDatabase.passwordFile,
        )
        val original = System.out
        System.setOut(PrintStream(ByteArrayOutputStream()))
        try {
            assertEquals(0, migrateFromSqlite(args, env = emptyMap()))
            assertEquals(1, migrateFromSqlite(args, env = emptyMap()), "a second import into the same database is refused")
        } finally {
            System.setOut(original)
        }
    }
}
