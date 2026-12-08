package com.transfer.flash.server.testing

import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.WRITE_LOCK_KEY
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import java.security.SecureRandom
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

/**
 * One embedded PostgreSQL per test JVM (real binaries, no Docker; MASTER-MULTITENANT-PLAN §5.6). Each test gets its own
 * hub database through [fresh]: a SCHEMA of the JVM's one test database, reached with `currentSchema=` in the URL (the
 * hub resolves every table through `current_schema()`). [open] reopens an existing one to simulate a hub restart.
 *
 * Resource control: a test JVM creates hundreds of schemas, and many tests never close theirs. Pools are small and
 * shrink to zero when idle, and when more than [MAX_LIVE] pools are open the oldest are closed and their schemas
 * dropped. Tests run one at a time inside a JVM (`maxParallelForks` gives each fork its own server), so the oldest
 * pools belong to tests that already finished. A test that keeps a database across many tests (a shared companion
 * fixture) must use [fresh] with `keep = true`.
 *
 * A test that reopens "the same database file" (a restart, a second store on the hub's file) uses [forKey] with that file's
 * path, or [withDatabase] for a hub built from a [ServerConfig] (keyed by its data directory). Keyed schemas are never
 * dropped, so a later reopen finds the data.
 *
 * Write-lock guard (§5.3): `template1` carries an event trigger that attaches a statement trigger to every table any
 * test creates. The statement trigger raises unless the session holds the hub's write lock ([WRITE_LOCK_KEY]), so a write
 * that bypasses the lock (auto-commit, or a transaction that forgot it) fails the existing suite instead of slipping
 * through. The shared test database is a copy of `template1`, so every schema's tables are guarded. All schemas share
 * the database's one advisory lock, so tests of one JVM that write at the same moment serialise: slower, never wrong.
 */
object PostgresTestDatabase {
    const val USER: String = "postgres"
    const val PASSWORD: String = "postgres"
    private const val MAX_LIVE: Int = 64
    private const val DB_NAME: String = "flash_test"

    init {
        // Idle connections of finished tests are reclaimed within seconds instead of Hikari's 30 s housekeeping period.
        System.setProperty("com.zaxxer.hikari.housekeeping.periodMs", "1000")
    }

    private val server: EmbeddedPostgres by lazy {
        EmbeddedPostgres.builder()
            .setServerConfig("max_connections", "300")
            .setServerConfig("fsync", "off")
            .setServerConfig("synchronous_commit", "off")
            .setServerConfig("full_page_writes", "off")
            .start()
            .also { pg ->
                Runtime.getRuntime().addShutdownHook(Thread { runCatching { pg.close() } })
                DriverManager.getConnection(pg.getJdbcUrl(USER, "template1"), USER, PASSWORD).use { c ->
                    c.createStatement().use { st -> GUARD_SQL.forEach(st::execute) }
                }
            }
    }

    /** The write-lock guard installed in `template1` (see the class comment). */
    private val GUARD_SQL: List<String> by lazy {
        val classId = (WRITE_LOCK_KEY ushr 32) and 0xFFFF_FFFFL
        val objId = WRITE_LOCK_KEY and 0xFFFF_FFFFL
        listOf(
            """
            CREATE OR REPLACE FUNCTION flash_test_require_write_lock() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF NOT EXISTS (
                SELECT 1 FROM pg_locks
                WHERE locktype = 'advisory' AND pid = pg_backend_pid() AND granted
                  AND classid = $classId AND objid = $objId AND objsubid = 1
              ) THEN
                RAISE EXCEPTION 'write to % without the hub write lock (MASTER-MULTITENANT-PLAN 5.3)', TG_TABLE_NAME;
              END IF;
              RETURN NULL;
            END $$
            """.trimIndent(),
            """
            CREATE OR REPLACE FUNCTION flash_test_attach_guard() RETURNS event_trigger LANGUAGE plpgsql AS $$
            DECLARE r record;
            BEGIN
              FOR r IN SELECT object_identity FROM pg_event_trigger_ddl_commands() WHERE command_tag = 'CREATE TABLE' LOOP
                EXECUTE format(
                  'CREATE TRIGGER flash_test_write_lock BEFORE INSERT OR UPDATE OR DELETE ON %s ' ||
                  'FOR EACH STATEMENT EXECUTE FUNCTION public.flash_test_require_write_lock()', r.object_identity);
              END LOOP;
            END $$
            """.trimIndent(),
            "DROP EVENT TRIGGER IF EXISTS flash_test_guard",
            "CREATE EVENT TRIGGER flash_test_guard ON ddl_command_end WHEN TAG IN ('CREATE TABLE') EXECUTE FUNCTION flash_test_attach_guard()",
        )
    }

    private class Live(val name: String, val db: ServerDatabase, val keep: Boolean)

    /** Databases bound to a key (a former SQLite file path or a data directory); never dropped. */
    private val keyed = HashMap<String, String>()

    /** Schemas handed out by [freshUrl]: the test owns them and reopens them, so the sweep never drops them. */
    private val owned = HashSet<String>()

    private val live = ArrayDeque<Live>()
    private val random = SecureRandom()

    /** A new, empty database and a [ServerDatabase] on it. */
    @Synchronized
    fun fresh(poolSize: Int = 4, keep: Boolean = false): ServerDatabase {
        val name = freshName()
        return open(urlOf(name), poolSize, keep)
    }

    /** The JDBC URL of a new, empty database (for tests that open and reopen it themselves through [open]). */
    @Synchronized
    fun freshUrl(): String = urlOf(freshName().also { owned += it })

    /** A [ServerDatabase] on an existing test database (e.g. the same one again, to simulate a restart). */
    @Synchronized
    fun open(url: String, poolSize: Int = 4, keep: Boolean = false): ServerDatabase {
        sweep()
        val db = ServerDatabase(
            jdbcUrl = url,
            user = USER,
            password = PASSWORD,
            maxPoolSize = poolSize,
            minimumIdle = 0,
            idleTimeoutMs = 10_000L,
            maxLifetimeMs = 60_000L,
            poolName = "test-" + schemaOf(url),
        )
        live.addLast(Live(schemaOf(url), db, keep))
        return db
    }

    /** The JDBC URL of the database bound to [key] (created on first use, then the same database every time). */
    @Synchronized
    fun urlForKey(key: String): String = urlOf(keyed.getOrPut(File(key).absoluteFile.normalize().path) { freshName() })

    /** A [ServerDatabase] on the database bound to [key]: what `ServerDatabase("jdbc:sqlite:<file>")` was before M1. */
    @Synchronized
    fun forKey(key: String, poolSize: Int = 4): ServerDatabase = open(urlForKey(key), poolSize)

    /** A password file for [USER] (the hub reads `FLASH_DB_PASSWORD_FILE`; tests can not set environment variables). */
    val passwordFile: String by lazy {
        val f = Files.createTempFile("flash-test-db", ".pw").toFile()
        f.writeText(PASSWORD)
        f.setReadable(false, false); f.setReadable(true, true)
        f.setWritable(false, false); f.setWritable(true, true)
        f.deleteOnExit()
        f.absolutePath
    }

    /** [config] pointed at the database bound to its data directory, as a hub restart on the same directory expects. */
    fun withDatabase(config: ServerConfig): ServerConfig =
        config.copy(dbUrl = urlForKey(hubDbKey(config.dataDir)), dbUser = USER, dbPasswordFile = passwordFile)

    /** The command-line arguments of [withDatabase], for tests that build their config with `ServerConfig.fromEnvironment`. */
    fun dbArgs(dataDir: String): Array<String> =
        arrayOf("--db-url", urlForKey(hubDbKey(dataDir)), "--db-user", USER, "--db-password-file", passwordFile)

    /** The key of a hub's database: its 2.3.x file `<dataDir>/flash-hub.db`, so a test that opened that file reaches it. */
    fun hubDbKey(dataDir: String): String = File(dataDir, "flash-hub.db").path

    /**
     * Every value stored in [db]'s public tables, one byte array per non-null cell (`bytea` as stored, everything else as
     * UTF-8 text). Since M1 the hub's rows live in PostgreSQL, not in `<dataDir>`, so a "this secret is nowhere in the
     * hub's data" scan must cover these as well as the data directory's files (the keys and file chunks stay there).
     */
    fun storedValues(db: ServerDatabase): List<ByteArray> = db.withConnection { c ->
        val columns = c.prepareStatement(
            "SELECT table_name, column_name, data_type FROM information_schema.columns WHERE table_schema = current_schema() ORDER BY table_name, ordinal_position",
        ).use { st -> st.executeQuery().use { rs -> buildList { while (rs.next()) add(Triple(rs.getString(1), rs.getString(2), rs.getString(3))) } } }
        buildList {
            for ((table, column, type) in columns) {
                val expr = if (type == "bytea") "\"$column\"" else "CAST(\"$column\" AS TEXT)"
                c.createStatement().use { st ->
                    st.executeQuery("SELECT $expr FROM \"$table\" WHERE \"$column\" IS NOT NULL").use { rs ->
                        while (rs.next()) add(if (type == "bytea") rs.getBytes(1) else rs.getString(1).toByteArray(Charsets.UTF_8))
                    }
                }
            }
        }
    }

    /** Server-level JDBC URL of the maintenance database (for tests that inspect the server). */
    fun adminUrl(): String = server.getJdbcUrl(USER, "postgres")

    /**
     * The one database every test of this JVM shares (a copy of the guarded `template1`). Each test gets its own SCHEMA
     * in it: `CREATE DATABASE` copies some 300 files, which cost 3+ s per test on Windows, while `CREATE SCHEMA` is a
     * catalog insert. The hub finds its tables through `current_schema()` everywhere, so a schema is a whole hub.
     */
    private val database: String by lazy {
        admin { st -> st.execute("CREATE DATABASE $DB_NAME") }
        DB_NAME
    }

    private fun freshName(): String {
        val bytes = ByteArray(8).also(random::nextBytes)
        val name = "t_" + bytes.joinToString("") { "%02x".format(it) }
        inTestDatabase { st -> st.execute("CREATE SCHEMA $name") }
        return name
    }

    private fun urlOf(schema: String): String {
        val base = server.getJdbcUrl(USER, database)
        return base + (if ('?' in base) "&" else "?") + "currentSchema=" + schema
    }

    private fun schemaOf(url: String): String = url.substringAfter("currentSchema=", url.substringAfterLast('/')).substringBefore('&')

    /** Closes the pools a finished test left open once there are too many, and drops the databases of closed pools. */
    private fun sweep() {
        while (live.count { !it.keep && !it.db.isClosed } > MAX_LIVE) {
            live.first { !it.keep && !it.db.isClosed }.db.close()
        }
        val dead = live.filter { it.db.isClosed && !it.keep }
        // A database is dropped only when no other live pool still uses it (a test may reopen the same database).
        for (d in dead) {
            live.remove(d)
            if (live.none { it.name == d.name } && d.name !in keyed.values && d.name !in owned) {
                runCatching { inTestDatabase { st -> st.execute("SET lock_timeout = '2s'"); st.execute("DROP SCHEMA IF EXISTS ${d.name} CASCADE") } }
            }
        }
    }

    private fun admin(block: (java.sql.Statement) -> Unit) {
        DriverManager.getConnection(adminUrl(), USER, PASSWORD).use { c -> c.createStatement().use(block) }
    }

    private fun inTestDatabase(block: (java.sql.Statement) -> Unit) {
        DriverManager.getConnection(server.getJdbcUrl(USER, database), USER, PASSWORD).use { c -> c.createStatement().use(block) }
    }
}
