package com.transfer.flash.server.mail

import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.Migration
import com.transfer.flash.server.storage.Migrator
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.query
import com.transfer.flash.server.storage.update
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.text.ConsoleEmail
import jakarta.mail.internet.AddressException
import jakarta.mail.internet.InternetAddress
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.sql.Connection
import java.util.UUID

/** One row of the outbox as the master console lists it: the address masked, no parameters. */
data class OutboxRow(
    val id: Long,
    val orgId: Long?,
    val to: String,
    val template: String,
    val status: String,
    val attempts: Int,
    val lastError: String?,
    val createdAtMs: Long,
    val nextAttemptAtMs: Long,
    val sentAtMs: Long?,
)

/** One queued email the worker may send now. The parameters stay sealed until [MailOutbox.params] opens them. */
class DueMail internal constructor(
    val id: Long,
    val mailUuid: String,
    val to: String,
    val template: MailTemplateId?,
    val rawTemplate: String,
    val attempts: Int,
    internal val sealedParams: ByteArray,
)

/**
 * `master_mail_outbox` (§10.6.1, migration component `mail`): no email is lost to a temporary SMTP failure, and no link waits
 * readable on disk. The parameters (links included) are sealed with the master's KEK under the context
 * `flash-master-mail-v1|<mail_uuid>`, so a row's parameters cannot be moved to another row, and are replaced by an empty sealed
 * value once the email is sent or has failed for good.
 *
 * `org_id` has no foreign key to `master_orgs`, so this module never depends on the master's schema (M6 explain-back decision 6).
 */
class MailOutbox(
    private val db: ServerDatabase,
    private val kek: SecretBox,
    private val templates: MailTemplates,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    init {
        Migrator(db).apply { register(COMPONENT, MIGRATIONS) }.migrate()
    }

    /**
     * Queues [template] to [to] inside the caller's transaction [conn], so the email and whatever caused it commit together.
     * Throws [IllegalArgumentException] for an address [ConsoleEmail] refuses or parameters the template does not take.
     */
    fun queue(conn: Connection, orgId: Long?, to: String, template: MailTemplateId, params: Map<String, String>): Long {
        val address = requireNotNull(ConsoleEmail.normalize(to)) { "not an email address" }
        try {
            InternetAddress(address, true)
        } catch (e: AddressException) {
            throw IllegalArgumentException("not an email address", e)
        }
        templates.render(template, params)
        val uuid = UUID.randomUUID().toString()
        val now = clock()
        val sealed = kek.sealBytes(Json.encodeToString(PARAMS, params).toByteArray(Charsets.UTF_8), context(uuid, address, template.id))
        return conn.prepareStatement(
            "INSERT INTO master_mail_outbox (org_id, to_address, template, mail_uuid, params_sealed, status, attempts, next_attempt_at_ms, created_at_ms) " +
                "VALUES (?, ?, ?, ?, ?, 'queued', 0, ?, ?) RETURNING id",
        ).use { st ->
            if (orgId == null) st.setNull(1, java.sql.Types.BIGINT) else st.setLong(1, orgId)
            st.setString(2, address)
            st.setString(3, template.id)
            st.setString(4, uuid)
            st.setBytes(5, sealed)
            st.setLong(6, now)
            st.setLong(7, now)
            st.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
        }
    }

    /** At most [limit] queued emails whose time has come, oldest due first. */
    fun due(limit: Int): List<DueMail> = db.withConnection { conn ->
        conn.query(
            "SELECT id, mail_uuid, to_address, template, attempts, params_sealed FROM master_mail_outbox " +
                "WHERE status = 'queued' AND next_attempt_at_ms <= ? ORDER BY next_attempt_at_ms, id LIMIT ?",
            clock(), limit,
        ) { rs ->
            val rawTemplate = rs.getString("template")
            DueMail(
                rs.getLong("id"), rs.getString("mail_uuid"), rs.getString("to_address"),
                MailTemplateId.of(rawTemplate), rawTemplate,
                rs.getLong("attempts").toInt(), rs.getBytes("params_sealed"),
            )
        }
    }

    /** The opened parameters of [mail]. Throws [SecurityException] when they do not authenticate under the KEK. */
    fun params(mail: DueMail): Map<String, String> =
        Json.decodeFromString(PARAMS, String(kek.openBytes(mail.sealedParams, context(mail.mailUuid, mail.to, mail.rawTemplate)), Charsets.UTF_8))

    /**
     * Runs [block] while holding a PostgreSQL session advisory lock for mail delivery, so two overlapping master processes
     * cannot send the same queued row twice. Returns null without running [block] when another process holds the lock.
     */
    suspend fun <T> withSendLock(block: suspend () -> T): T? {
        val conn = db.dataSource.connection
        var locked = false
        return try {
            locked = conn.prepareStatement("SELECT pg_try_advisory_lock(?)").use { st ->
                st.setLong(1, MAIL_SEND_LOCK_KEY)
                st.executeQuery().use { rs -> rs.next() && rs.getBoolean(1) }
            }
            if (!locked) return null
            block()
        } finally {
            if (locked) {
                runCatching {
                    conn.prepareStatement("SELECT pg_advisory_unlock(?)").use { st ->
                        st.setLong(1, MAIL_SEND_LOCK_KEY)
                        st.execute()
                    }
                }
            }
            runCatching { conn.close() }
        }
    }

    /** [mail] went out: its parameters are wiped. */
    fun markSent(mail: DueMail) {
        db.immediate { conn ->
            conn.update(
                "UPDATE master_mail_outbox SET status = 'sent', attempts = attempts + 1, sent_at_ms = ?, last_error = NULL, params_sealed = ? WHERE id = ?",
                clock(), wiped(mail), mail.id,
            )
        }
    }

    /** A temporary failure: [mail] is tried again at [nextAttemptAtMs]. */
    fun markRetry(mail: DueMail, nextAttemptAtMs: Long, error: String) {
        val safeError = ConsoleEmail.redactAddresses(error).take(ERROR_CHARS)
        db.immediate { conn ->
            conn.update(
                "UPDATE master_mail_outbox SET attempts = attempts + 1, next_attempt_at_ms = ?, last_error = ? WHERE id = ?",
                nextAttemptAtMs, safeError, mail.id,
            )
        }
    }

    /** [mail] failed for good: its parameters are wiped, as nobody will send it any more. */
    fun markFailed(mail: DueMail, error: String) {
        val safeError = ConsoleEmail.redactAddresses(error).take(ERROR_CHARS)
        db.immediate { conn ->
            conn.update(
                "UPDATE master_mail_outbox SET status = 'failed', attempts = attempts + 1, last_error = ?, params_sealed = ? WHERE id = ?",
                safeError, wiped(mail), mail.id,
            )
        }
    }

    /**
     * The newest [limit] rows for the master console's Mail page (§7.7), addresses masked. The parameters are not read: a page
     * that lists mail never sees a link.
     */
    fun recent(limit: Int): List<OutboxRow> = db.withConnection { conn ->
        conn.query(
            "SELECT id, org_id, to_address, template, status, attempts, last_error, created_at_ms, next_attempt_at_ms, sent_at_ms " +
                "FROM master_mail_outbox ORDER BY id DESC LIMIT ?",
            limit.coerceIn(1, MAX_RECENT),
        ) { rs ->
            OutboxRow(
                id = rs.getLong("id"),
                orgId = rs.getLong("org_id").takeUnless { rs.wasNull() },
                to = ConsoleEmail.mask(rs.getString("to_address")),
                template = rs.getString("template"),
                status = rs.getString("status"),
                attempts = rs.getLong("attempts").toInt(),
                lastError = rs.getString("last_error"),
                createdAtMs = rs.getLong("created_at_ms"),
                nextAttemptAtMs = rs.getLong("next_attempt_at_ms"),
                sentAtMs = rs.getLong("sent_at_ms").takeUnless { rs.wasNull() },
            )
        }
    }

    /**
     * Brings a mail that waits for its next attempt forward to now ("Retry now"). False when [id] is not waiting: a sent mail
     * is done, and a failed one has had its parameters wiped, so it is sent again by repeating the action that made it.
     */
    fun retryNow(id: Long): Boolean = db.immediate { conn ->
        conn.update("UPDATE master_mail_outbox SET next_attempt_at_ms = ? WHERE id = ? AND status = 'queued'", clock(), id) == 1
    }

    /** Deletes rows created more than 30 days ago, whatever their state; returns how many. */
    fun purge(): Int = db.immediate { conn -> conn.update("DELETE FROM master_mail_outbox WHERE created_at_ms < ?", clock() - RETENTION_MS) }

    private fun wiped(mail: DueMail): ByteArray = kek.sealBytes(ByteArray(0), context(mail.mailUuid, mail.to, mail.rawTemplate))

    companion object {
        const val COMPONENT: String = "mail"
        const val RETENTION_MS: Long = 30L * 24 * 60 * 60 * 1000
        private const val ERROR_CHARS = 160
        const val MAX_RECENT: Int = 100
        private const val CONTEXT_PREFIX = "flash-master-mail-v1|"
        private const val MAIL_SEND_LOCK_KEY: Long = 73918271L
        private val PARAMS = MapSerializer(String.serializer(), String.serializer())

        private fun context(mailUuid: String, toAddress: String, template: String): String =
            "$CONTEXT_PREFIX$mailUuid|$template|$toAddress"

        val MIGRATIONS: List<Migration> = listOf(
            Migration(1, "mail: the master's outbox") { conn ->
                conn.createStatement().use { st ->
                    st.execute(
                        """
                        CREATE TABLE IF NOT EXISTS master_mail_outbox (
                          id                 BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                          org_id             BIGINT,
                          to_address         TEXT   NOT NULL,
                          template           TEXT   NOT NULL,
                          mail_uuid          TEXT   NOT NULL UNIQUE,
                          params_sealed      BYTEA  NOT NULL,
                          status             TEXT   NOT NULL CHECK (status IN ('queued','sent','failed')),
                          attempts           BIGINT NOT NULL DEFAULT 0,
                          next_attempt_at_ms BIGINT NOT NULL,
                          last_error         TEXT,
                          created_at_ms      BIGINT NOT NULL,
                          sent_at_ms         BIGINT
                        )
                        """.trimIndent(),
                    )
                    st.execute("CREATE INDEX IF NOT EXISTS master_mail_due ON master_mail_outbox(status, next_attempt_at_ms)")
                }
            },
        )
    }
}
