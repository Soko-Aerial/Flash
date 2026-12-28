package com.transfer.flash.server.mailbox

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.observability.MailboxStats
import com.transfer.flash.server.observability.RelayMetrics
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.scalarLong
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import java.sql.Connection
import java.util.concurrent.atomic.AtomicLong

/**
 * Length-prefix each component so a sealed payload cannot be moved to a different message. Public since M2b: the runtime's
 * `HubDataKey` check opens a stored payload with it (ADR-400).
 */
fun mailboxPayloadContext(origin: String, target: String, msgId: String): String =
    "mailbox_envelopes.payload|${origin.length}:$origin|${target.length}:$target|${msgId.length}:$msgId"

/**
 * Durable store-and-forward mailbox over [ServerDatabase] (schema: [MailboxSchema]).
 *
 * What this class guarantees (ADR-112, REL-02/03/07/08/09/11):
 * - **Idempotent enqueue.** `UNIQUE(origin_device_id, msg_id, target_device_id)` plus `ON CONFLICT DO NOTHING`: a retry
 *   returns [EnqueueResult.DuplicateQueued], concurrent duplicates store ONE row.
 * - **Atomic quotas.** The duplicate check, the per-recipient / per-sender / global caps and the insert run in one
 *   `BEGIN IMMEDIATE` transaction, so two concurrent senders can not both pass a cap that only has room for one.
 * - **Server time only.** `created_at` and `expires_at` come from [clock]; the sender's `sentAt` is stored as
 *   informational data and clamped when absurd, and a client can never lengthen the lifetime ([limits]`.ttlMs` is the cap).
 * - **Ack-driven removal.** [fetchPage] never removes; [acknowledge] (from `FLASH_RECV_ACK`) deletes; [deleteExpired]
 *   deletes the rest. Delivered payloads do not linger (REL-11).
 * - **Opaque payload.** Stored as the UTF-8 bytes of the string the sender wrote and returned verbatim.
 * - **Off the event loop.** Every suspend function runs its JDBC on `Dispatchers.IO`.
 *
 * Construction applies the `mailbox` migrations (idempotent) and throws if one fails, so the hub does not start on a
 * schema it can not use.
 *
 * @param registry rejects a recipient that was never enrolled (REL-08). The default accepts everything: production
 *   wiring must pass a real registry (see `DeviceRegistry`).
 */
class MailboxQueue(
    private val database: ServerDatabase,
    val limits: MailboxLimits = MailboxLimits(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val registry: DeviceRegistry = DeviceRegistry.AcceptAll,
    private val metrics: RelayMetrics? = null,
    /** The hub data key (ADR-130): payloads are stored sealed when it is active. [SecretBox.None] stores them as given (tests). */
    private val secrets: SecretBox = SecretBox.None,
    private val enforceGroupMembership: Boolean = false,
    /** Cross-department contact predicate for 1:1 messages (`group == null`); group traffic is exempt (Q2b). */
    private val mayContact: (senderDevice: String, recipientDevice: String) -> Boolean = { _, _ -> true },
) : MailboxStore, MailboxStats {

    private val logger = LoggerFactory.getLogger(MailboxQueue::class.java)
    private val delivered = AtomicLong()
    private val expired = AtomicLong()
    private val dropped = AtomicLong()
    private val quarantined = AtomicLong()

    init {
        MailboxSchema.migrate(database, clock)
        if (enforceGroupMembership) MailboxSchema.migrateGroupAuthorization(database)
        sealLegacyPayloads()
    }

    /**
     * ADR-130: rows written before the data key was used for payloads are sealed in place at startup, in small transactions. Idempotent
     * (it only touches `sealed = 0`); a hub without a data key leaves them alone.
     */
    private fun sealLegacyPayloads() {
        if (!secrets.isActive) return
        var total = 0
        while (true) {
            val batch = database.withTransaction { conn ->
                val rows = conn.prepareStatement(
                    "SELECT seq, origin_device_id, target_device_id, msg_id, payload FROM mailbox_envelopes WHERE sealed = 0 LIMIT 200",
                ).use { st ->
                    st.executeQuery().use { rs ->
                        val out = ArrayList<Array<Any?>>()
                        while (rs.next()) out.add(arrayOf(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBytes(5)))
                        out
                    }
                }
                conn.prepareStatement("UPDATE mailbox_envelopes SET payload = ?, sealed = 1 WHERE seq = ?").use { up ->
                    for (r in rows) {
                        val plain = (r[4] as ByteArray?) ?: ByteArray(0)
                        up.setBytes(1, secrets.sealBytes(plain, mailboxPayloadContext(r[1] as String, r[2] as String, r[3] as String)))
                        up.setLong(2, r[0] as Long)
                        up.addBatch()
                    }
                    up.executeBatch()
                }
                rows.size
            }
            total += batch
            if (batch < 200) break
        }
        if (total > 0) logger.info("Sealed {} queued message payload(s) that were stored in plain form (ADR-130)", total)
    }

    // ---- MailboxStore ----------------------------------------------------------------------------------------

    override suspend fun enqueue(message: MailboxMessage, ttlOverrideMs: Long?): EnqueueResult {
        val payloadBytes = message.payload.toByteArray(Charsets.UTF_8)
        if (payloadBytes.size > limits.maxPayloadBytes) {
            return refused(QuotaScope.PAYLOAD, "payload of ${payloadBytes.size} bytes exceeds ${limits.maxPayloadBytes}")
        }
        if (message.group == null && !mayContact(message.origin, message.target)) {
            dropped.incrementAndGet()
            metrics?.inc(RelayMetrics.MAILBOX_EVENTS, 1, "event" to "dropped")
            return EnqueueResult.UnknownRecipient
        }
        val known = try {
            registry.isEnrolled(message.target)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return failed("registry", t)
        }
        if (!known) {
            dropped.incrementAndGet()
            metrics?.inc(RelayMetrics.MAILBOX_EVENTS, 1, "event" to "dropped")
            return EnqueueResult.UnknownRecipient
        }
        val result = try {
            database.ioTransaction { conn -> insert(conn, message, payloadBytes, ttlOverrideMs) }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return failed("enqueue", t)
        }
        if (result is EnqueueResult.QuotaExceeded) {
            dropped.incrementAndGet()
            metrics?.inc(RelayMetrics.MAILBOX_EVENTS, 1, "event" to "dropped")
        }
        return result
    }

    /**
     * SRV-02: an offline group fan-out used to cost one write transaction per member under the database's single write
     * lock while the sender waited. The checks that need no write run first; the rows are then inserted [BATCH_ROWS] at a
     * time, each with [insert]'s full quota, membership and duplicate rules. If a batch throws, its messages are retried
     * one by one, so one bad row cannot fail the others.
     */
    override suspend fun enqueueAll(messages: List<MailboxMessage>): List<EnqueueResult> {
        if (messages.size <= 1) return messages.map { enqueue(it) }
        val results = arrayOfNulls<EnqueueResult>(messages.size)
        val pending = ArrayList<Pair<Int, ByteArray>>(messages.size)
        for ((i, message) in messages.withIndex()) {
            val payloadBytes = message.payload.toByteArray(Charsets.UTF_8)
            if (payloadBytes.size > limits.maxPayloadBytes) {
                results[i] = refused(QuotaScope.PAYLOAD, "payload of ${payloadBytes.size} bytes exceeds ${limits.maxPayloadBytes}")
                continue
            }
            if (message.group == null && !mayContact(message.origin, message.target)) {
                dropped.incrementAndGet()
                metrics?.inc(RelayMetrics.MAILBOX_EVENTS, 1, "event" to "dropped")
                results[i] = EnqueueResult.UnknownRecipient
                continue
            }
            val known = try {
                registry.isEnrolled(message.target)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                results[i] = failed("registry", t)
                continue
            }
            if (!known) {
                dropped.incrementAndGet()
                metrics?.inc(RelayMetrics.MAILBOX_EVENTS, 1, "event" to "dropped")
                results[i] = EnqueueResult.UnknownRecipient
                continue
            }
            pending += i to payloadBytes
        }
        for (batch in pending.chunked(BATCH_ROWS)) {
            val inserted = try {
                database.ioTransaction { conn -> batch.map { (i, bytes) -> insert(conn, messages[i], bytes, null) } }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                logger.warn("Mailbox batch of {} failed ({}); storing them one by one", batch.size, t.javaClass.simpleName)
                null
            }
            if (inserted == null) {
                for ((i, _) in batch) results[i] = enqueue(messages[i])
                continue
            }
            for ((k, result) in inserted.withIndex()) {
                if (result is EnqueueResult.QuotaExceeded) {
                    dropped.incrementAndGet()
                    metrics?.inc(RelayMetrics.MAILBOX_EVENTS, 1, "event" to "dropped")
                }
                results[batch[k].first] = result
            }
        }
        return results.map { it ?: EnqueueResult.Failed(IllegalStateException("not stored")) }
    }

    private fun refused(scope: QuotaScope, reason: String): EnqueueResult {
        dropped.incrementAndGet()
        metrics?.inc(RelayMetrics.MAILBOX_EVENTS, 1, "event" to "dropped")
        return EnqueueResult.QuotaExceeded(scope, reason)
    }

    private fun failed(operation: String, t: Throwable): EnqueueResult {
        dropped.incrementAndGet()
        metrics?.inc(RelayMetrics.DB_ERRORS, 1, "op" to operation)
        logger.error("Mailbox {} failed: {}", operation, t.toString())
        return EnqueueResult.Failed(t)
    }

    private fun insert(conn: Connection, m: MailboxMessage, payload: ByteArray, ttlOverrideMs: Long?): EnqueueResult {
        val now = clock()
        if (enforceGroupMembership && m.group != null && conn.scalarLong(
                "SELECT COUNT(*) FROM dir_group_members WHERE group_id = ? AND device_id = ?",
                m.group, m.target,
            ) == 0L
        ) return EnqueueResult.UnknownRecipient

        // A quarantined copy (RLY-01) is not a delivery in progress: the sender was told DROPPED, so its resend must not be swallowed
        // as a duplicate of a row that will never be delivered. Nor is a row whose lifetime has run out but which the sweeper has not
        // removed yet: no recipient can fetch it, so answering the resend "duplicate" would lose the message when the sweep runs.
        conn.prepareStatement(
            "DELETE FROM mailbox_envelopes WHERE origin_device_id = ? AND msg_id = ? AND target_device_id = ? " +
                "AND (undeliverable_reason IS NOT NULL OR expires_at <= ?)",
        ).use { stmt ->
            stmt.setString(1, m.origin)
            stmt.setString(2, m.msgId)
            stmt.setString(3, m.target)
            stmt.setLong(4, now)
            stmt.executeUpdate()
        }
        existingSeq(conn, m)?.let { return EnqueueResult.DuplicateQueued(it) }

        val size = payload.size.toLong()
        val (recipientRows, recipientBytes) = usage(conn, "target_device_id", m.target, now)
        if (recipientRows >= limits.perRecipientRows) {
            return EnqueueResult.QuotaExceeded(QuotaScope.RECIPIENT, "recipient mailbox holds ${limits.perRecipientRows} messages")
        }
        if (recipientBytes + size > limits.perRecipientBytes) {
            return EnqueueResult.QuotaExceeded(QuotaScope.RECIPIENT, "recipient mailbox byte quota ${limits.perRecipientBytes} exceeded")
        }
        // SEC-D15-01: one sender may hold at most half of a recipient's mailbox, so a single (compromised or buggy)
        // device cannot fill it and starve everyone else's messages to that recipient. Tiny test-sized quotas keep
        // the plain recipient rule.
        if (limits.perRecipientRows >= PAIR_SHARE_MIN_ROWS && limits.perRecipientBytes >= PAIR_SHARE_MIN_BYTES) {
            val (pairRows, pairBytes) = pairUsage(conn, m.origin, m.target, now)
            if (pairRows >= limits.perRecipientRows / 2 || pairBytes + size > limits.perRecipientBytes / 2) {
                return EnqueueResult.QuotaExceeded(QuotaScope.SENDER, "sender already holds its share of this recipient's mailbox")
            }
        }
        val (senderRows, senderBytes) = usage(conn, "origin_device_id", m.origin, now)
        if (senderRows >= limits.perSenderRows) {
            return EnqueueResult.QuotaExceeded(QuotaScope.SENDER, "sender has ${limits.perSenderRows} undelivered messages")
        }
        if (senderBytes + size > limits.perSenderBytes) {
            return EnqueueResult.QuotaExceeded(QuotaScope.SENDER, "sender byte quota ${limits.perSenderBytes} exceeded")
        }
        val (totalRows, totalBytes) = totals(conn)
        if (totalRows >= limits.globalRows || totalBytes + size > limits.globalBytes) {
            return EnqueueResult.QuotaExceeded(QuotaScope.GLOBAL, "hub mailbox is full")
        }

        val lifetime = ttlOverrideMs?.takeIf { it > 0 }?.coerceAtMost(limits.ttlMs) ?: limits.ttlMs
        val sentAt = if (m.sentAt in 1..(now + limits.maxClockSkewMs)) m.sentAt else now

        // RETURNING gives the new seq; no row means the unique key already existed (a duplicate send).
        val insertedSeq: Long? = conn.prepareStatement(
            """
            INSERT INTO mailbox_envelopes
                (origin_device_id, target_device_id, msg_id, kind, payload, payload_bytes, group_id, sent_at, created_at, expires_at, sealed)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(origin_device_id, msg_id, target_device_id) DO NOTHING
            RETURNING seq
            """.trimIndent(),
        ).use { stmt ->
            stmt.setString(1, m.origin)
            stmt.setString(2, m.target)
            stmt.setString(3, m.msgId)
            stmt.setString(4, m.type)
            stmt.setBytes(5, if (secrets.isActive) secrets.sealBytes(payload, mailboxPayloadContext(m.origin, m.target, m.msgId)) else payload)
            stmt.setLong(6, size)
            stmt.setString(7, m.group)
            stmt.setLong(8, sentAt)
            stmt.setLong(9, now)
            stmt.setLong(10, now + lifetime)
            stmt.setInt(11, if (secrets.isActive) 1 else 0)
            stmt.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else null }
        }
        if (insertedSeq == null) return EnqueueResult.DuplicateQueued(existingSeq(conn, m) ?: 0L)
        return EnqueueResult.Queued(insertedSeq)
    }

    private fun existingSeq(conn: Connection, m: MailboxMessage): Long? =
        conn.prepareStatement(
            "SELECT seq FROM mailbox_envelopes WHERE origin_device_id = ? AND msg_id = ? AND target_device_id = ?",
        ).use { stmt ->
            stmt.setString(1, m.origin)
            stmt.setString(2, m.msgId)
            stmt.setString(3, m.target)
            stmt.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else null }
        }

    /**
     * Unexpired rows and bytes still waiting for/by [who] (`column` is a fixed internal name, never client input).
     *
     * A quarantined row (RLY-01) is NOT waiting: its sender was told `DROPPED` and its recipient will never receive it, so it must not
     * count against [MailboxLimits.perRecipientRows]/[MailboxLimits.perSenderRows]. Before this filter a hub whose data key changed
     * locked each affected device out of its own mailbox for the whole TTL, once 1,000 unopenable rows had piled up (2026-10-22 review F1).
     * The rows still occupy disk until the TTL sweeps them, so [totals] (the global budget) keeps counting them — it is the triggers in
     * [MailboxSchema] that maintain it, never this class.
     */
    private fun usage(conn: Connection, column: String, who: String, now: Long): Pair<Long, Long> =
        conn.prepareStatement(
            "SELECT COUNT(*), CAST(COALESCE(SUM(payload_bytes), 0) AS BIGINT) FROM mailbox_envelopes " +
                "WHERE $column = ? AND expires_at > ? AND undeliverable_reason IS NULL",
        ).use { stmt ->
            stmt.setString(1, who)
            stmt.setLong(2, now)
            stmt.executeQuery().use { rs -> rs.next(); rs.getLong(1) to rs.getLong(2) }
        }

    private fun pairUsage(conn: Connection, origin: String, target: String, now: Long): Pair<Long, Long> =
        conn.prepareStatement(
            "SELECT COUNT(*), CAST(COALESCE(SUM(payload_bytes), 0) AS BIGINT) FROM mailbox_envelopes " +
                "WHERE origin_device_id = ? AND target_device_id = ? AND expires_at > ? AND undeliverable_reason IS NULL",
        ).use { stmt ->
            stmt.setString(1, origin)
            stmt.setString(2, target)
            stmt.setLong(3, now)
            stmt.executeQuery().use { rs -> rs.next(); rs.getLong(1) to rs.getLong(2) }
        }

    private fun totals(conn: Connection): Pair<Long, Long> =
        conn.createStatement().use { st ->
            st.executeQuery("SELECT rows, bytes FROM mailbox_totals WHERE k = 1").use { rs ->
                if (rs.next()) rs.getLong(1) to rs.getLong(2) else 0L to 0L
            }
        }

    override suspend fun fetchPage(target: String, afterSeq: Long, limit: Int): List<QueuedMessage> =
        fetchPageDetailed(target, afterSeq, limit).messages

    /**
     * RLY-01 (ADR-222): a row that can not be opened is quarantined (`undeliverable_reason`) and skipped, and the page is filled from the
     * rows behind it, so `LIMIT` counts only rows that can be delivered and one bad page can not end a drain. The quarantined rows are
     * returned so the router can tell the senders. If marking a row fails the exception reaches the caller (the router cuts the session
     * and the device drains afresh); it is never swallowed into an endless loop.
     */
    override suspend fun fetchPageDetailed(target: String, afterSeq: Long, limit: Int): MailboxPage {
        val wanted = limit.coerceIn(1, 1000)
        val messages = ArrayList<QueuedMessage>(wanted)
        val bad = ArrayList<QuarantinedRow>()
        var cursor = afterSeq
        var rounds = 0
        while (messages.size < wanted && rounds++ < MAX_QUARANTINE_ROUNDS) {
            val ask = wanted - messages.size
            val scan = scanRows(target, cursor, ask)
            messages += scan.messages
            if (scan.bad.isNotEmpty()) {
                markQuarantined(scan.bad)
                bad += scan.bad.map { it.row }
            }
            if (scan.scanned < ask) break // fewer rows than asked for: nothing is left behind them
            cursor = scan.lastSeq
        }
        if (bad.isNotEmpty()) {
            quarantined.addAndGet(bad.size.toLong())
            metrics?.inc(RelayMetrics.MAILBOX_EVENTS, bad.size.toLong(), "event" to "quarantined")
            logger.error(
                "Mailbox of device {}: {} queued message(s) cannot be opened (data key lost or changed?); quarantined, the senders are told DROPPED, the rows expire with the TTL",
                target.take(DEVICE_ID_LOG_CHARS), bad.size,
            )
        }
        return MailboxPage(messages, bad)
    }

    private class BadRow(val row: QuarantinedRow, val reason: String)

    private class Scan(val messages: List<QueuedMessage>, val bad: List<BadRow>, val scanned: Int, val lastSeq: Long)

    private suspend fun scanRows(target: String, afterSeq: Long, limit: Int): Scan {
        val now = clock()
        return database.io { conn ->
            conn.prepareStatement(
                """
                SELECT seq, origin_device_id, target_device_id, msg_id, kind, payload, sent_at, created_at, expires_at, group_id, sealed
                FROM mailbox_envelopes
                WHERE target_device_id = ? AND seq > ? AND expires_at > ? AND undeliverable_reason IS NULL
                ORDER BY seq ASC
                LIMIT ?
                """.trimIndent(),
            ).use { stmt ->
                stmt.setString(1, target)
                stmt.setLong(2, afterSeq)
                stmt.setLong(3, now)
                stmt.setInt(4, limit)
                stmt.executeQuery().use { rs ->
                    val rows = ArrayList<QueuedMessage>(limit)
                    val bad = ArrayList<BadRow>()
                    var scanned = 0
                    var lastSeq = afterSeq
                    while (rs.next()) {
                        scanned++
                        lastSeq = rs.getLong(1)
                        val raw = rs.getBytes(6) ?: ByteArray(0)
                        val plain = if (rs.getInt(11) == 1) {
                            try {
                                secrets.openBytes(raw, mailboxPayloadContext(rs.getString(2), rs.getString(3), rs.getString(4)))
                            } catch (e: RuntimeException) {
                                // Wrong or missing data key, or a tampered row. Only the exception class is kept, never payload bytes.
                                bad.add(
                                    BadRow(
                                        QuarantinedRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                                        "unopenable:" + e.javaClass.simpleName,
                                    ),
                                )
                                continue
                            }
                        } else {
                            raw
                        }
                        rows.add(
                            QueuedMessage(
                                seq = rs.getLong(1),
                                origin = rs.getString(2),
                                target = rs.getString(3),
                                msgId = rs.getString(4),
                                type = rs.getString(5),
                                payload = String(plain, Charsets.UTF_8),
                                sentAt = rs.getLong(7),
                                createdAt = rs.getLong(8),
                                expiresAt = rs.getLong(9),
                                group = rs.getString(10),
                            ),
                        )
                    }
                    Scan(rows, bad, scanned, lastSeq)
                }
            }
        }
    }

    private suspend fun markQuarantined(rows: List<BadRow>) {
        database.ioTransaction { conn ->
            conn.prepareStatement("UPDATE mailbox_envelopes SET undeliverable_reason = ? WHERE seq = ?").use { stmt ->
                for (r in rows) {
                    stmt.setString(1, r.reason)
                    stmt.setLong(2, r.row.seq)
                    stmt.addBatch()
                }
                stmt.executeBatch()
            }
        }
    }

    override suspend fun acknowledge(target: String, msgId: String, origin: String?): List<AckedRow> =
        acknowledgeBatch(target, listOf(msgId), origin)

    override suspend fun dropForPolicy(row: QueuedMessage): Boolean {
        val removed = database.ioTransaction { conn ->
            conn.prepareStatement("DELETE FROM mailbox_envelopes WHERE seq = ? AND undeliverable_reason IS NULL").use { stmt ->
                stmt.setLong(1, row.seq)
                stmt.executeUpdate() == 1
            }
        }
        if (removed) noteDropped()
        return removed
    }

    override suspend fun retireReadableGroupRows(): List<QuarantinedRow> {
        val retired = ArrayList<QuarantinedRow>()
        while (true) {
            val batch = database.ioTransaction { conn ->
                val found = conn.prepareStatement(
                    """
                    SELECT seq, origin_device_id, target_device_id, msg_id
                    FROM mailbox_envelopes
                    WHERE undeliverable_reason IS NULL
                      AND kind <> ?
                      AND (group_id IS NOT NULL OR kind IN (?, ?))
                    ORDER BY seq ASC
                    LIMIT 500
                    """.trimIndent(),
                ).use { stmt ->
                    stmt.setString(1, HubContract.GROUP_SEALED_ENVELOPE_TYPE)
                    stmt.setString(2, HubContract.GROUP_FRAME_TYPE)
                    stmt.setString(3, HubContract.LEGACY_GROUP_FRAME_TYPE)
                    stmt.executeQuery().use { rs ->
                        val rows = ArrayList<QuarantinedRow>()
                        while (rs.next()) {
                            rows.add(QuarantinedRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                        }
                        rows
                    }
                }
                if (found.isNotEmpty()) {
                    conn.prepareStatement("DELETE FROM mailbox_envelopes WHERE seq = ? AND undeliverable_reason IS NULL").use { del ->
                        for (row in found) {
                            del.setLong(1, row.seq)
                            del.addBatch()
                        }
                        del.executeBatch()
                    }
                }
                found
            }
            if (batch.isEmpty()) break
            noteDropped(batch.size)
            retired += batch
            if (batch.size < 500) break
        }
        return retired
    }

    override suspend fun mayReplay(row: QueuedMessage): Boolean {
        if (!enforceGroupMembership || row.group == null) return true
        return database.io { conn ->
            conn.scalarLong(
                "SELECT COUNT(*) FROM mailbox_envelopes WHERE seq = ? AND expires_at > ? AND undeliverable_reason IS NULL",
                row.seq, clock(),
            ) != 0L
        }
    }

    override suspend fun acknowledgeBatch(target: String, msgIds: List<String>, origin: String?): List<AckedRow> {
        if (msgIds.isEmpty()) return emptyList()
        val rows = database.ioTransaction { conn ->
            val foundRows = ArrayList<Pair<Long, AckedRow>>(msgIds.size)
            conn.prepareStatement(
                "SELECT seq, origin_device_id, created_at FROM mailbox_envelopes WHERE target_device_id = ? AND msg_id = ? AND undeliverable_reason IS NULL" +
                    (if (origin != null) " AND origin_device_id = ?" else "") + " ORDER BY seq LIMIT 1",
            ).use { stmt ->
                stmt.setString(1, target)
                if (origin != null) stmt.setString(3, origin)
                for (msgId in msgIds) {
                    stmt.setString(2, msgId)
                    stmt.executeQuery().use { rs ->
                        if (rs.next()) {
                            foundRows.add(rs.getLong(1) to AckedRow(rs.getString(2), msgId, rs.getLong(3)))
                        }
                    }
                }
            }
            if (foundRows.isNotEmpty()) {
                conn.prepareStatement("DELETE FROM mailbox_envelopes WHERE seq = ?").use { stmt ->
                    for ((seq, _) in foundRows) {
                        stmt.setLong(1, seq)
                        stmt.addBatch()
                    }
                    stmt.executeBatch()
                }
            }
            val result = ArrayList<AckedRow>(foundRows.size)
            for (p in foundRows) result.add(p.second)
            result
        }
        if (rows.isNotEmpty()) {
            delivered.addAndGet(rows.size.toLong())
            metrics?.inc(RelayMetrics.MAILBOX_EVENTS, rows.size.toLong(), "event" to "delivered")
            val now = clock()
            for (r in rows) metrics?.mailboxResidence?.observeSeconds((now - r.createdAt) / 1000.0)
        }
        return rows
    }

    override suspend fun deleteExpired(limit: Int): List<ExpiredRow> {
        val now = clock()
        val rows = database.ioTransaction { conn ->
            val cap = limit.coerceIn(1, 5000)
            val found = conn.prepareStatement(
                "SELECT seq, origin_device_id, target_device_id, msg_id, undeliverable_reason FROM mailbox_envelopes WHERE expires_at <= ? ORDER BY expires_at LIMIT ?",
            ).use { stmt ->
                stmt.setLong(1, now)
                stmt.setInt(2, cap)
                stmt.executeQuery().use { rs ->
                    val list = ArrayList<Triple<Long, ExpiredRow, String?>>(cap)
                    while (rs.next()) {
                        val seq = rs.getLong(1)
                        val origin = rs.getString(2)
                        val target = rs.getString(3)
                        val msgId = rs.getString(4)
                        val reason = rs.getString(5)
                        list.add(Triple(seq, ExpiredRow(origin, target, msgId, reason == MailboxSchema.GROUP_MEMBER_REMOVED), reason))
                    }
                    list
                }
            }
            if (found.isNotEmpty()) {
                conn.prepareStatement("DELETE FROM mailbox_envelopes WHERE seq = ?").use { stmt ->
                    for ((seq, _, _) in found) {
                        stmt.setLong(1, seq)
                        stmt.addBatch()
                    }
                    stmt.executeBatch()
                }
            }
            // F39 / ERROR-775: Quarantined rows are deleted from disk by their own rule (ADR-223),
            // but must not be returned to emit an EXPIRED event because they were already reported
            // as DROPPED when quarantined (RLY-01, ADR-222).
            found.filter { it.third == null || it.second.membershipRemoved }.map { it.second }
        }
        val expiredCount = rows.count { !it.membershipRemoved }
        if (expiredCount > 0) {
            expired.addAndGet(expiredCount.toLong())
            metrics?.inc(RelayMetrics.MAILBOX_EVENTS, expiredCount.toLong(), "event" to "expired")
        }
        val retiredCount = rows.size - expiredCount
        if (retiredCount > 0) noteDropped(retiredCount)
        return rows
    }

    override fun noteDropped(count: Int) {
        dropped.addAndGet(count.toLong())
        metrics?.inc(RelayMetrics.MAILBOX_EVENTS, count.toLong(), "event" to "dropped")
    }

    /** Messages still deliverable to [target] (unexpired and not quarantined). */
    suspend fun pendingCount(target: String): Int = database.io { conn -> usage(conn, "target_device_id", target, clock()).first.toInt() }

    // ---- MailboxStats ----------------------------------------------------------------------------------------

    override fun queuedCount(): Long = database.withConnection { totals(it).first }

    override fun queuedBytes(): Long = database.withConnection { totals(it).second }

    override fun oldestAgeMs(deviceId: String): Long? = database.withConnection { conn ->
        val now = clock()
        conn.prepareStatement(
            "SELECT created_at FROM mailbox_envelopes WHERE target_device_id = ? AND expires_at > ? AND undeliverable_reason IS NULL " +
                "ORDER BY seq ASC LIMIT 1",
        ).use { stmt ->
            stmt.setString(1, deviceId)
            stmt.setLong(2, now)
            stmt.executeQuery().use { rs -> if (rs.next()) (now - rs.getLong(1)).coerceAtLeast(0) else null }
        }
    }

    override fun oldestAgesMs(limit: Int): Map<String, Long> = database.withConnection { conn ->
        val now = clock()
        conn.prepareStatement(
            """
            SELECT target_device_id, MIN(created_at) AS oldest FROM mailbox_envelopes
            WHERE expires_at > ? AND undeliverable_reason IS NULL GROUP BY target_device_id ORDER BY oldest ASC LIMIT ?
            """.trimIndent(),
        ).use { stmt ->
            stmt.setLong(1, now)
            stmt.setInt(2, limit.coerceIn(1, 1000))
            stmt.executeQuery().use { rs ->
                val map = LinkedHashMap<String, Long>()
                while (rs.next()) map[rs.getString(1)] = (now - rs.getLong(2)).coerceAtLeast(0)
                map
            }
        }
    }

    override fun deliveredTotal(): Long = delivered.get()

    override fun expiredTotal(): Long = expired.get()

    override fun droppedTotal(): Long = dropped.get()

    override fun quarantinedTotal(): Long = quarantined.get()

    override fun quarantinedOutstanding(): Long = database.withConnection { conn ->
        val now = clock()
        conn.prepareStatement(
            "SELECT COUNT(*) FROM mailbox_envelopes WHERE expires_at > ? AND undeliverable_reason IS NOT NULL AND undeliverable_reason <> ?",
        ).use { stmt ->
            stmt.setLong(1, now)
            stmt.setString(2, MailboxSchema.GROUP_MEMBER_REMOVED)
            stmt.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else 0L }
        }
    }

    private companion object {
        /** SRV-02: rows one fan-out transaction writes, so the write lock is never held for a whole large group. */
        const val BATCH_ROWS = 64

        /** Pages of a single fetch spent skipping quarantined rows; the router simply asks again after that. */
        const val MAX_QUARANTINE_ROUNDS = 20

        /** The per-sender share of one recipient's mailbox applies from this recipient quota upwards. */
        const val PAIR_SHARE_MIN_ROWS = 100
        const val PAIR_SHARE_MIN_BYTES = 1_000_000L

        /** A device id is logged by its first characters only. */
        const val DEVICE_ID_LOG_CHARS = 8
    }
}
