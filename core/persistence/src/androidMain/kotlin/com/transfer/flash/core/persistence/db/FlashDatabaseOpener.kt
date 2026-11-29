@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.persistence.db

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.perf.AndroidDeviceProfile
import com.transfer.flash.core.common.perf.FlashPerformanceClassifier
import com.transfer.flash.core.common.perf.MemoryGovernor
import com.transfer.flash.core.common.perf.MemoryTrimLevel
import com.transfer.flash.core.common.perf.MemoryTrimListener
import net.zetetic.database.sqlcipher.SQLiteConnection
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * Supplies the raw database passphrase bytes. Keystore wrapping (AndroidKeyStore-wrapped AES
 * key unwrapping the SQLCipher passphrase) is implemented in `:app` (C1.4 note); this module
 * stays Keystore-free per R2.
 */
public fun interface PassphraseProvider {
    public fun passphrase(): ByteArray
}

/**
 * Open paths for [FlashDatabase].
 *
 * Encrypted path: SQLCipher for Android (`net.zetetic.database.sqlcipher.SupportOpenHelperFactory`)
 * wired in as the Room `SupportSQLiteOpenHelper.Factory`. The native library must be loaded
 * before any SQLCipher class touches SQLite; `System.loadLibrary("sqlcipher")` is a no-op when
 * already loaded, so repeated calls are safe. The passphrase byte array is retained by the
 * factory until first open — callers must not zero/reuse it immediately after returning.
 *
 * The passphrase itself is never logged by this class.
 */
public object FlashDatabaseOpener {

    /**
     * Production path: full-database encryption via SQLCipher (decision D2). No destructive
     * fallback — unknown schema versions fail fast; migrations are supplied explicitly
     * (empty at v1) and expanded from v2 onward per C1.7.
     */
    public fun openEncrypted(
        context: Context,
        passphraseProvider: PassphraseProvider,
        vararg migrations: Migration,
    ): FlashDatabase {
        System.loadLibrary("sqlcipher")
        val databaseHook = object : SQLiteDatabaseHook {
            override fun preKey(connection: SQLiteConnection) = Unit

            override fun postKey(connection: SQLiteConnection) {
                // PRAGMA secure_delete is per-connection (not persisted in the DB header), so
                // setting it in postKey applies to every connection opened by SQLCipher's
                // connection pool (primary writer and WAL readers) right after PRAGMA key unlock.
                try {
                    connection.executeForLong("PRAGMA secure_delete = ON;", null, null)
                } catch (e: Throwable) {
                    FlashLog.w("DATABASE", "Failed to set SQLite pragma 'PRAGMA secure_delete = ON;' in postKey: ${e.message}")
                }
            }
        }
        val openHelperFactory = SupportOpenHelperFactory(
            passphraseProvider.passphrase(),
            databaseHook,
            false,
        )
        val mode = FlashPerformanceClassifier.classify(AndroidDeviceProfile.read(context.applicationContext)).mode
        val cacheSizeKb = mode.transfer.sqliteCacheSizeKb
        val trim = DatabaseTrimRegistration()
        val queryExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "FlashDbQueryCallback").apply { isDaemon = true }
        }
        return Room.databaseBuilder(
            context.applicationContext,
            FlashDatabase::class.java,
            FlashDatabase.DATABASE_NAME,
        )
            .openHelperFactory(openHelperFactory)
            .addMigrations(*migrations)
            .setQueryCallback(
                RoomDatabase.QueryCallback { sqlQuery, _ -> SlowQueryTelemetry.onQuery(sqlQuery) },
                queryExecutor,
            )
            .addCallback(object : RoomDatabase.Callback() {
                /**
                 * O23-05: `auto_vacuum` only applies to a file that still has no pages, and Room's
                 * `onCreate` runs AFTER the tables are created - so the pragma is recorded here but
                 * stays pending until a VACUUM rewrites the file. `VACUUM` cannot run inside the
                 * `onCreate` transaction, hence the one-shot attempt in [onOpen].
                 */
                private var justCreated = false

                override fun onCreate(db: SupportSQLiteDatabase) {
                    super.onCreate(db)
                    justCreated = true
                    try {
                        db.execSQL("PRAGMA auto_vacuum = INCREMENTAL;")
                    } catch (e: Throwable) {
                        FlashLog.w("DATABASE", "Failed to set auto_vacuum on create: ${e.message}")
                    }
                }

                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    if (justCreated) {
                        justCreated = false
                        // Applies the pending auto_vacuum value. A brand-new file holds only the
                        // schema, so this VACUUM is a few pages.
                        runCatching { db.execSQL("VACUUM;") }
                            .onSuccess { FlashLog.i("DATABASE", "Applied auto_vacuum after create") }
                            .onFailure { FlashLog.w("DATABASE", "VACUUM after create failed: ${it.message}") }
                    }
                    applyPragmas(db, cacheSizeKb, mode.key)
                    trim.attach(isOpen = { db.isOpen }, shrink = {
                        runCatching { db.query("PRAGMA shrink_memory;").use { it.moveToFirst() } }
                            .recoverCatching { db.execSQL("PRAGMA shrink_memory;") }
                        // Returns at most `cache_size` free pages to the filesystem per call; without
                        // it the auto_vacuum setting above never reclaims anything.
                        runCatching { db.query("PRAGMA incremental_vacuum;").use { it.moveToFirst() } }
                            .recoverCatching { db.execSQL("PRAGMA incremental_vacuum;") }
                    })
                }
            })
            .build()
            .also {
                it.trimRegistration = trim
                it.queryCallbackRegistration = AutoCloseable { queryExecutor.shutdown() }
            }
    }

    /**
     * In-memory path for JVM unit tests only (Robolectric): no SQLCipher factory because the
     * native sqlcipher .so cannot load on the JVM; the framework SQLite driver is used.
     */
    public fun openInMemory(context: Context): FlashDatabase {
        val mode = FlashPerformanceClassifier.classify(AndroidDeviceProfile.read(context.applicationContext)).mode
        val cacheSizeKb = mode.transfer.sqliteCacheSizeKb
        val trim = DatabaseTrimRegistration()
        return Room.inMemoryDatabaseBuilder(context.applicationContext, FlashDatabase::class.java)
            // !!! TEST-ONLY: destructive fallback exists here ONLY so ad-hoc test schemas never
            // wedge the JVM suite. PRODUCTION FORBIDS destructive migration from v2 onward
            // (plan C1.7 / docs/decisions.md). Never copy this line into openEncrypted().
            .fallbackToDestructiveMigration(true)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    applyPragmas(db, cacheSizeKb, mode.key)
                    trim.attach(isOpen = { db.isOpen }, shrink = {
                        runCatching { db.query("PRAGMA shrink_memory;").use { it.moveToFirst() } }
                            .recoverCatching { db.execSQL("PRAGMA shrink_memory;") }
                    })
                }
            })
            .build()
            .also { it.trimRegistration = trim }
    }

    private fun applyPragmas(db: SupportSQLiteDatabase, cacheSizeKb: Int, modeKey: String) {
        val pragmas = listOf(
            "PRAGMA secure_delete = ON;",
            "PRAGMA cache_size = -$cacheSizeKb;",
            "PRAGMA synchronous = NORMAL;",
            "PRAGMA temp_store = MEMORY;",
            "PRAGMA wal_autocheckpoint = 250;",
            "PRAGMA journal_size_limit = 4194304;",
        )
        for (pragma in pragmas) {
            try {
                // Statements that return a result row (e.g. secure_delete, wal_autocheckpoint)
                // throw IllegalArgumentException on Android when executed with execSQL.
                // Execute via query with cursor consumption first, falling back to execSQL.
                val cursor = runCatching { db.query(pragma) }.getOrNull()
                if (cursor != null) {
                    cursor.use { it.moveToFirst() }
                } else {
                    db.execSQL(pragma)
                }
            } catch (e: Throwable) {
                FlashLog.w("DATABASE", "Failed to set SQLite pragma '$pragma': ${e.message}")
            }
        }
        FlashLog.i("DATABASE", "Configured SQLite pragmas (secure_delete = ON, cache_size = -$cacheSizeKb KiB, synchronous = NORMAL, temp_store = MEMORY, wal_autocheckpoint = 250, journal_size_limit = 4194304) for mode $modeKey")
    }

    /** Manually detaches the memory trim registration from a database. */
    public fun detachTrim(database: FlashDatabase) {
        database.trimRegistration?.close()
        database.trimRegistration = null
    }
}

/**
 * The memory-trim listener of ONE database instance (R-18, sweep 2026-10-09).
 *
 * `RoomDatabase.Callback.onOpen` can run more than once per process (a close and reopen, recovery), and every run used to
 * register a NEW listener in the process-wide [MemoryGovernor] that captured its own handle and was never removed, so
 * listeners and the closed handles they held accumulated. Now each built database owns one registration: [attach] drops
 * the previous listener before registering the one for the handle that was just opened, so at most one stays registered.
 */
internal class DatabaseTrimRegistration(
    private val register: (MemoryTrimListener) -> Unit = MemoryGovernor::registerListener,
    private val unregister: (MemoryTrimListener) -> Unit = MemoryGovernor::unregisterListener,
) : AutoCloseable {
    private var current: MemoryTrimListener? = null

    @Synchronized
    fun attach(isOpen: () -> Boolean, shrink: () -> Unit) {
        current?.let(unregister)
        val listener = MemoryTrimListener { level ->
            if (level == MemoryTrimLevel.RUNNING_LOW ||
                level == MemoryTrimLevel.RUNNING_CRITICAL ||
                level == MemoryTrimLevel.COMPLETE
            ) {
                try {
                    if (isOpen()) shrink()
                } catch (e: Throwable) {
                    FlashLog.w("DATABASE", "Failed to execute PRAGMA shrink_memory: ${e.message}")
                }
            }
        }
        current = listener
        register(listener)
    }

    @Synchronized
    fun detach() {
        current?.let(unregister)
        current = null
    }

    override fun close() {
        detach()
    }
}

/**
 * Slow-statement telemetry (OPT-O28-05).
 *
 * Room reports a statement through the query callback *before* it runs, so a duration cannot be
 * measured here. The value below is the **idle gap to the next statement on the same callback
 * thread**, including screen-off and OEM-freezer time; it is not the query's runtime. The old text
 * called it `slow statement`, and a 70-minute gap was read as a 70-minute database lock in the
 * 2026-11-05 phone log. The line is renamed so nobody repeats that diagnosis.
 */
private object SlowQueryTelemetry {
    private const val THRESHOLD_MS = 100L

    private class Pending(val sql: String, val startedNs: Long)

    private val pending = ThreadLocal<Pending?>()

    fun onQuery(sqlQuery: String) {
        val nowNs = System.nanoTime()
        pending.get()?.let { previous ->
            val elapsedMs = (nowNs - previous.startedNs) / 1_000_000
            if (elapsedMs >= THRESHOLD_MS) {
                FlashLog.w("DATABASE", "database idle gap ${elapsedMs}ms before: ${previous.sql.take(180)}")
            }
        }
        pending.set(Pending(sqlQuery, nowNs))
    }
}
