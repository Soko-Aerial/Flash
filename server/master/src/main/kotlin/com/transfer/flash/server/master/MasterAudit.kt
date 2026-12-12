package com.transfer.flash.server.master

import com.transfer.flash.server.security.AuditChain
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.query
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.storage.scalarLong
import com.transfer.flash.server.storage.update
import java.sql.Connection

/** One line of the master's audit log. */
data class MasterAuditEntry(
    val id: Long,
    val atMs: Long,
    val actor: String,
    val action: String,
    val target: String,
    val details: String,
    val prevHash: String,
    val entryHash: String,
)

/** The result of re-hashing the whole chain: [firstBrokenId] is the first entry whose hash or link does not match. */
data class MasterAuditVerification(val ok: Boolean, val entries: Long, val firstBrokenId: Long?)

/**
 * The master's hash-chained audit log, `master_audit` (MASTER-MULTITENANT-PLAN §7.3). It uses the hub's chain hash
 * ([AuditChain], version 2) and does not copy it. The target is hashed with the details as `<target>\n<details>`; a target
 * never contains a line break, so the two fields cannot be confused.
 *
 * Appends hold the database's write lock, so two masters' console requests can never fork the chain.
 */
class MasterAudit(private val db: ServerDatabase, private val clock: () -> Long = System::currentTimeMillis) {

    fun record(actor: String, action: String, target: String, details: String = ""): MasterAuditEntry =
        db.immediate { conn -> append(conn, actor, action, target, details) }

    /** Appends inside the caller's transaction, so the change and its audit line commit together. */
    fun record(conn: Connection, actor: String, action: String, target: String, details: String = ""): MasterAuditEntry =
        append(conn, actor, action, target, details)

    private fun append(conn: Connection, actor: String, action: String, target: String, details: String): MasterAuditEntry {
        val cleanActor = clean(actor, 128)
        val cleanAction = clean(action, 128)
        val cleanTarget = clean(target, 200)
        val cleanDetails = clean(details, MAX_DETAILS_CHARS)
        val prev = conn.queryOne("SELECT entry_hash FROM master_audit ORDER BY id DESC LIMIT 1") { it.getString(1) }
            ?: AuditChain.GENESIS_HASH
        val at = clock()
        val hash = AuditChain.hash(AuditChain.VERSION, prev, at, cleanActor, cleanAction, "$cleanTarget\n$cleanDetails")
        val id = conn.queryOne(
            "INSERT INTO master_audit(at_ms, actor, action, target, details, prev_hash, entry_hash) VALUES(?,?,?,?,?,?,?) RETURNING id",
            at, cleanActor, cleanAction, cleanTarget, cleanDetails, prev, hash,
        ) { it.getLong(1) } ?: error("INSERT ... RETURNING id returned no row")
        return MasterAuditEntry(id, at, cleanActor, cleanAction, cleanTarget, cleanDetails, prev, hash)
    }

    /** Newest first. */
    fun page(limit: Int, offset: Int): List<MasterAuditEntry> = db.withConnection { conn ->
        conn.query(
            "SELECT * FROM master_audit ORDER BY id DESC LIMIT ? OFFSET ?",
            limit.coerceIn(1, 200), offset.coerceAtLeast(0), map = ::row,
        )
    }

    fun count(): Long = db.withConnection { it.scalarLong("SELECT COUNT(*) FROM master_audit") }

    private data class VerifiedTip(val lastId: Long, val lastHash: String, val entries: Long)

    @Volatile
    private var tip: VerifiedTip = VerifiedTip(0L, AuditChain.GENESIS_HASH, 0L)

    /** Re-hashes every entry in order. Reads in pages, so a long log never sits in memory at once. */
    fun verify(): MasterAuditVerification = verifyFrom(0L, AuditChain.GENESIS_HASH, 0L)

    /**
     * Verifies only entries appended since the last verified tip (O(new rows) per audit page view). Falls back to a full
     * verification if rows disappeared or a link breaks.
     */
    @Synchronized
    fun verifyCached(): MasterAuditVerification {
        val current = tip
        val total = count()
        if (total < current.entries) {
            tip = VerifiedTip(0L, AuditChain.GENESIS_HASH, 0L)
            return verify()
        }
        val res = verifyFrom(current.lastId, current.lastHash, current.entries)
        if (!res.ok) tip = VerifiedTip(0L, AuditChain.GENESIS_HASH, 0L)
        return res
    }

    private fun verifyFrom(startId: Long, startPrev: String, startSeen: Long): MasterAuditVerification = db.withConnection { conn ->
        var prev = startPrev
        var lastId = startId
        var seen = startSeen
        while (true) {
            val batch = conn.query("SELECT * FROM master_audit WHERE id > ? ORDER BY id LIMIT 1000", lastId, map = ::row)
            if (batch.isEmpty()) break
            for (e in batch) {
                val expected = AuditChain.hash(AuditChain.VERSION, prev, e.atMs, e.actor, e.action, "${e.target}\n${e.details}")
                if (e.prevHash != prev || e.entryHash != expected) return@withConnection MasterAuditVerification(false, seen, e.id)
                prev = e.entryHash
                lastId = e.id
                seen++
            }
        }
        tip = VerifiedTip(lastId, prev, seen)
        MasterAuditVerification(true, seen, null)
    }

    private fun row(rs: java.sql.ResultSet) = MasterAuditEntry(
        id = rs.getLong("id"),
        atMs = rs.getLong("at_ms"),
        actor = rs.getString("actor"),
        action = rs.getString("action"),
        target = rs.getString("target"),
        details = rs.getString("details"),
        prevHash = rs.getString("prev_hash"),
        entryHash = rs.getString("entry_hash"),
    )

    private fun clean(text: String, max: Int): String =
        text.map { if (it.code < 0x20 || it.code == 0x7F) ' ' else it }.joinToString("").take(max)

    companion object {
        const val MAX_DETAILS_CHARS: Int = 2000
    }
}
