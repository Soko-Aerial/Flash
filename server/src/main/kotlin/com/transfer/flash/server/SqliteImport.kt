package com.transfer.flash.server

import com.transfer.flash.server.admin.AdminAuthService
import com.transfer.flash.server.admin.AuditLogger
import com.transfer.flash.server.announcements.AnnouncementStore
import com.transfer.flash.server.directory.HubGroupJoinLinks
import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.files.FileStore
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.orgjoin.OrgJoinSchema
import com.transfer.flash.server.mailbox.MailboxSchema
import com.transfer.flash.server.storage.Migration
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.SqliteImportVersions
import com.transfer.flash.server.storage.lockedTransaction
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.Types
import java.util.Properties

/** `migrate-from-sqlite` refused or failed; the message says why and what to do. Nothing was written to the target. */
class SqliteImportException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** One table's row counts after an import. */
data class ImportedTable(val table: String, val sourceRows: Long, val targetRows: Long)

/**
 * Copies a 2.3.x SQLite hub database (`flash-hub.db`) into an EMPTY PostgreSQL database (MASTER-MULTITENANT-PLAN §5.7,
 * M1, ADR-394).
 *
 * 1. The source is opened read-only and never modified.
 * 2. Every component of the source must be at the version a 2.3.x hub leaves ([SqliteImportVersions]).
 * 3. The target must hold no tables at all.
 * 4. The Postgres baselines, the copy of every table, the sequence fix-ups and the mailbox totals happen in ONE
 *    transaction that holds the hub's write lock: a failure leaves the target exactly as empty as it was.
 * 5. `rowid` becomes `row_seq` where the hub restores insertion order from it (M0 S-A4); identity sequences continue after
 *    the largest copied value, or after SQLite's `sqlite_sequence` value when that is larger (AUTOINCREMENT never reuses).
 * 6. The row counts are compared table by table; any difference fails the import (and rolls it back).
 */
object SqliteImport {

    /** Every component's Postgres steps, in the order they must be applied (group authorization needs directory + mailbox). */
    internal fun components(): List<Pair<String, List<Migration>>> = listOf(
        "legacy" to ServerDatabase.legacyMigrations(),
        IdentityStore.COMPONENT to IdentityStore.MIGRATIONS,
        OrgJoinSchema.COMPONENT to OrgJoinSchema.MIGRATIONS,
        OrganizationDirectory.COMPONENT to OrganizationDirectory.MIGRATIONS,
        HubGroupJoinLinks.COMPONENT to HubGroupJoinLinks.MIGRATIONS,
        AdminAuthService.COMPONENT to AdminAuthService.MIGRATIONS,
        AuditLogger.COMPONENT to AuditLogger.MIGRATIONS,
        AnnouncementStore.COMPONENT to AnnouncementStore.MIGRATIONS,
        FileStore.COMPONENT to FileStore.MIGRATIONS,
        MailboxSchema.COMPONENT to MailboxSchema.steps(),
        MailboxSchema.GROUP_AUTHORIZATION_COMPONENT to MailboxSchema.groupAuthorizationSteps(),
    )

    /**
     * Columns added after the last SQLite hub (2.3.x), so no SQLite file has them; each one's default is what a row from before
     * it means. `hub_invites.bound_spki_sha256` (M5): an invite from 2.3.x is bound to no key (null).
     * `admin_users.email`, `totp_enabled`, `last_login_at` (M6): a 2.3.x administrator is a FULL one, with no email, an authenticator
     * (1) and no recorded sign-in.
     */
    private val POSTGRES_ERA_COLUMNS: Map<String, Set<String>> = mapOf(
        "hub_invites" to setOf("bound_spki_sha256"),
        "admin_users" to setOf("email", "totp_enabled", "last_login_at"),
    )

    /** Tables whose order the hub reads from `rowid` (now `row_seq`). */
    private val ROW_SEQ_TABLES = setOf("dir_departments", "dir_groups", "dir_group_members", "dir_members", "dir_join_requests")

    /** SQLite tables that are not copied: bookkeeping, the FTS5 index (Postgres uses a generated column) and the totals row
     *  (recomputed from the copied envelopes). */
    private fun skipped(table: String): Boolean =
        table.startsWith("sqlite_") || table == "schema_migrations" || table == "mailbox_totals" || table.startsWith("announcement_fts")

    private const val BATCH = 1_000

    /** Opens [sqliteFile] read-only (the source is never written, not even its journal mode). */
    internal fun openSource(sqliteFile: Path): Connection {
        if (!Files.isRegularFile(sqliteFile)) throw SqliteImportException("The SQLite file $sqliteFile does not exist.")
        runCatching { Class.forName("io.github.willena.sqlite.JdbcDriver") }.recoverCatching { Class.forName("org.sqlite.JDBC") }
        val props = Properties().apply { setProperty("open_mode", "1") } // SQLITE_OPEN_READONLY
        return DriverManager.getConnection("jdbc:sqlite:${sqliteFile.toAbsolutePath()}", props).also { it.isReadOnly = true }
    }

    /**
     * Imports [source] (a read-only SQLite connection) into [target] (a Postgres connection in auto-commit mode). Returns the
     * per-table counts; throws [SqliteImportException] (and leaves the target untouched) when it refuses or a count differs.
     */
    fun import(source: Connection, target: Connection, out: PrintStream = System.out): List<ImportedTable> {
        checkSourceVersions(source)
        checkTargetEmpty(target)
        val sourceTables = sourceTables(source).filterNot(::skipped)
        val report = try {
            lockedTransaction(target) { tx ->
                applyBaselines(tx)
                val targetTables = targetTables(tx)
                val unknown = sourceTables.filter { it !in targetTables }
                if (unknown.isNotEmpty()) throw SqliteImportException("The SQLite file has tables this hub does not know: $unknown.")
                val counts = sourceTables.map { table -> copyTable(source, tx, table) }
                fixSequences(source, tx)
                recomputeMailboxTotals(tx)
                val mismatched = counts.filter { it.sourceRows != it.targetRows }
                if (mismatched.isNotEmpty()) throw SqliteImportException("Row counts differ after the copy: $mismatched. Nothing was imported.")
                counts
            }
        } catch (e: SqliteImportException) {
            throw e
        } catch (e: Exception) {
            throw SqliteImportException("The import failed and was rolled back (${e.javaClass.simpleName}: ${e.message}). Nothing was imported.", e)
        }
        out.println(String.format("%-36s %12s %12s", "table", "sqlite", "postgres"))
        report.forEach { out.println(String.format("%-36s %12d %12d", it.table, it.sourceRows, it.targetRows)) }
        out.println("Imported ${report.size} tables, ${report.sumOf { it.targetRows }} rows. The SQLite file was not changed.")
        return report
    }

    private fun checkSourceVersions(source: Connection) {
        val stored = runCatching {
            source.createStatement().use { st ->
                st.executeQuery("SELECT component, version FROM schema_migrations").use { rs ->
                    buildMap { while (rs.next()) put(rs.getString(1), rs.getInt(2)) }
                }
            }
        }.getOrElse { throw SqliteImportException("The file has no schema_migrations table: it is not a Flash hub database.", it) }
        val expected = SqliteImportVersions.EXPECTED.filterValues { it > 0 }
        val problems = buildList {
            for ((component, version) in expected) {
                val have = stored[component]
                if (have != version) add("$component is at ${have ?: "nothing"}, expected $version")
            }
            for (component in stored.keys - expected.keys) add("$component is not a 2.3.x component")
        }
        if (problems.isNotEmpty()) {
            throw SqliteImportException(
                "This SQLite file is not at the 2.3.x schema (${problems.joinToString("; ")}). " +
                    "Start the 2.3.x hub once on this file to bring it up to date, then retry.",
            )
        }
    }

    private fun checkTargetEmpty(target: Connection) {
        val tables = targetTables(target)
        if (tables.isNotEmpty()) {
            throw SqliteImportException(
                "The target database is not empty (${tables.size} tables, e.g. ${tables.sorted().take(5)}). " +
                    "Import only into a new, empty database.",
            )
        }
    }

    private fun applyBaselines(tx: Connection) {
        tx.createStatement().use { it.execute("CREATE TABLE IF NOT EXISTS schema_migrations(component TEXT PRIMARY KEY, version BIGINT NOT NULL)") }
        for ((component, steps) in components()) {
            for (step in steps) step.apply(tx)
            val newest = steps.lastOrNull()?.version ?: continue
            tx.prepareStatement("INSERT INTO schema_migrations(component, version) VALUES(?, ?)").use {
                it.setString(1, component)
                it.setLong(2, newest.toLong())
                it.executeUpdate()
            }
        }
    }

    private fun sourceTables(source: Connection): List<String> = source.createStatement().use { st ->
        st.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").use { rs ->
            buildList { while (rs.next()) add(rs.getString(1)) }
        }
    }

    private fun targetTables(target: Connection): Set<String> = target.createStatement().use { st ->
        st.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'").use { rs ->
            buildSet { while (rs.next()) add(rs.getString(1)) }
        }
    }

    private class TargetColumn(val name: String, val type: String, val generated: Boolean)

    private fun targetColumns(tx: Connection, table: String): List<TargetColumn> =
        tx.prepareStatement(
            "SELECT column_name, data_type, is_generated FROM information_schema.columns " +
                "WHERE table_schema = current_schema() AND table_name = ? ORDER BY ordinal_position",
        ).use { st ->
            st.setString(1, table)
            st.executeQuery().use { rs ->
                buildList { while (rs.next()) add(TargetColumn(rs.getString(1), rs.getString(2), rs.getString(3) == "ALWAYS")) }
            }
        }

    private fun sourceColumns(source: Connection, table: String): Set<String> = source.createStatement().use { st ->
        st.executeQuery("SELECT name FROM pragma_table_info('${table.replace("'", "''")}')").use { rs ->
            buildSet { while (rs.next()) add(rs.getString(1)) }
        }
    }

    private fun copyTable(source: Connection, tx: Connection, table: String): ImportedTable {
        val target = targetColumns(tx, table).filterNot { it.generated }
        val sourceCols = sourceColumns(source, table)
        val usesRowSeq = table in ROW_SEQ_TABLES
        val missingInTarget = sourceCols - target.map { it.name }.toSet()
        if (missingInTarget.isNotEmpty()) throw SqliteImportException("Table $table has columns this hub does not know: $missingInTarget.")
        // Every target column comes from the source, except row_seq (from rowid) and the columns added after the SQLite era,
        // whose default is the right value for every 2.3.x row; anything else would silently take a default.
        val newer = POSTGRES_ERA_COLUMNS[table].orEmpty()
        val copied = target.filter { it.name in sourceCols || (usesRowSeq && it.name == "row_seq") }
        val leftOut = target.map { it.name } - copied.map { it.name }.toSet() - newer
        if (leftOut.isNotEmpty()) throw SqliteImportException("Table $table in the SQLite file lacks the columns $leftOut.")

        val selectList = copied.joinToString(", ") { if (it.name == "row_seq") "rowid AS row_seq" else "\"${it.name}\"" }
        val quoted = "\"${table.replace("\"", "\"\"")}\""
        // A baseline may have seeded the table (hub_counters): the copy replaces it with the hub's own rows.
        tx.createStatement().use { it.executeUpdate("DELETE FROM $quoted") }
        val insert = "INSERT INTO $quoted(${copied.joinToString(", ") { "\"${it.name}\"" }}) VALUES(${copied.joinToString(", ") { "?" }})"
        var sourceRows = 0L
        tx.prepareStatement(insert).use { ins ->
            source.createStatement().use { st ->
                st.executeQuery("SELECT $selectList FROM $quoted").use { rs ->
                    var pending = 0
                    while (rs.next()) {
                        copied.forEachIndexed { i, col -> bind(ins, i + 1, col.type, rs, i + 1) }
                        ins.addBatch()
                        sourceRows++
                        if (++pending == BATCH) {
                            ins.executeBatch()
                            pending = 0
                        }
                    }
                    if (pending > 0) ins.executeBatch()
                }
            }
        }
        val targetRows = tx.createStatement().use { st -> st.executeQuery("SELECT COUNT(*) FROM $quoted").use { it.next(); it.getLong(1) } }
        return ImportedTable(table, sourceRows, targetRows)
    }

    private fun bind(ins: java.sql.PreparedStatement, index: Int, type: String, rs: ResultSet, column: Int) {
        when (type) {
            "bigint" -> {
                val v = rs.getLong(column)
                if (rs.wasNull()) ins.setNull(index, Types.BIGINT) else ins.setLong(index, v)
            }
            "bytea" -> {
                val v = rs.getBytes(column)
                if (v == null) ins.setNull(index, Types.BINARY) else ins.setBytes(index, v)
            }
            "text" -> {
                val v = rs.getString(column)
                if (v == null) ins.setNull(index, Types.VARCHAR) else ins.setString(index, v)
            }
            else -> throw SqliteImportException("Column type $type has no import rule.")
        }
    }

    /** Identity columns continue after the copied rows (M0 S4/S-A4). */
    private fun fixSequences(source: Connection, tx: Connection) {
        val autoincrement = runCatching {
            source.createStatement().use { st ->
                st.executeQuery("SELECT name, seq FROM sqlite_sequence").use { rs -> buildMap { while (rs.next()) put(rs.getString(1), rs.getLong(2)) } }
            }
        }.getOrDefault(emptyMap())
        val identities = tx.createStatement().use { st ->
            st.executeQuery(
                "SELECT table_name, column_name FROM information_schema.columns " +
                    "WHERE table_schema = current_schema() AND is_identity = 'YES'",
            ).use { rs -> buildList { while (rs.next()) add(rs.getString(1) to rs.getString(2)) } }
        }
        for ((table, column) in identities) {
            val max = tx.createStatement().use { st ->
                st.executeQuery("SELECT COALESCE(MAX(\"$column\"), 0) FROM \"$table\"").use { it.next(); it.getLong(1) }
            }
            val next = maxOf(max, autoincrement[table] ?: 0L)
            if (next <= 0L) continue
            tx.prepareStatement("SELECT setval(pg_get_serial_sequence(?, ?), ?, true)").use {
                it.setString(1, table)
                it.setString(2, column)
                it.setLong(3, next)
                it.executeQuery().close()
            }
        }
    }

    private fun recomputeMailboxTotals(tx: Connection) {
        tx.createStatement().use {
            it.executeUpdate(
                "UPDATE mailbox_totals SET rows = s.r, bytes = s.b FROM " +
                    "(SELECT COUNT(*) AS r, CAST(COALESCE(SUM(payload_bytes), 0) AS BIGINT) AS b FROM mailbox_envelopes) s WHERE k = 1",
            )
        }
    }
}
