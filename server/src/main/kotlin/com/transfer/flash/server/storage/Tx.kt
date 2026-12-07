package com.transfer.flash.server.storage

import java.sql.Connection

/**
 * The hub's one write lock (ADR-394): a transaction-scoped Postgres advisory lock with this key. Every write in the hub
 * takes it, so writes are serialised exactly as SQLite's `BEGIN IMMEDIATE` serialised them before M1, and no store's
 * check-then-write logic had to change. The key is per database, so two organisations' databases never wait for each
 * other. "FLASHUB1" in ASCII.
 *
 * Do not narrow it casually: the mailbox delivery cursor (`mailbox_envelopes.seq`) is only safe because commit order
 * equals `seq` order under one writer (M0 inventory Part C).
 */
const val WRITE_LOCK_KEY: Long = 0x464C_4153_4855_4231L

/**
 * Runs [block] on [conn] inside a transaction that first takes [WRITE_LOCK_KEY]. Commits when [block] returns, rolls
 * back when it throws, and always restores the connection's auto-commit flag. The single implementation behind
 * [ServerDatabase.withTransaction], [immediate], [ServerDatabase.ioTransaction] and the migrator.
 *
 * A second write on ANOTHER connection from inside [block] waits for this lock and fails after `lock_timeout` (5 s,
 * set on every pooled connection): pass [conn] along instead.
 */
internal fun <T> lockedTransaction(conn: Connection, block: (Connection) -> T): T {
    val wasAutoCommit = conn.autoCommit
    conn.autoCommit = false
    try {
        conn.prepareStatement("SELECT pg_advisory_xact_lock(?)").use { st ->
            st.setLong(1, WRITE_LOCK_KEY)
            st.executeQuery().close()
        }
        val result = block(conn)
        conn.commit()
        return result
    } catch (t: Throwable) {
        try {
            conn.rollback()
        } catch (_: Throwable) {
            // The original failure is the one that matters.
        }
        throw t
    } finally {
        try {
            conn.autoCommit = wasAutoCommit
        } catch (_: Throwable) {
            // A broken connection is evicted by the pool; the original outcome stands.
        }
    }
}

/**
 * Runs [block] in a write transaction holding the hub's write lock ([WRITE_LOCK_KEY]). Every write goes through here or
 * through [ServerDatabase.withTransaction] (the same function), including single-statement writes: a write in
 * auto-commit mode would bypass the lock (M1, MASTER-MULTITENANT-PLAN §5.3).
 *
 * Commits when [block] returns, rolls back when it throws. Never open a second connection from inside [block]; pass
 * the [Connection] along instead.
 */
fun <T> ServerDatabase.immediate(block: (Connection) -> T): T = withConnection { conn -> lockedTransaction(conn, block) }
