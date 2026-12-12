package com.transfer.flash.server.master

import com.transfer.flash.server.mail.MailConfig
import com.transfer.flash.server.mail.MailOutbox
import com.transfer.flash.server.mail.OutboxRow
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.text.ConsoleEmail

/** The answer of [MasterMail.sendTest]. */
sealed interface MailTestOutcome {
    data class Queued(val message: String) : MailTestOutcome
    /** [invalid] when the address itself is malformed. */
    data class Refused(val message: String, val invalid: Boolean = false) : MailTestOutcome
}

/**
 * The master console's Mail page (MASTER-MULTITENANT-PLAN §7.7): whether SMTP is configured (host and port only, never the
 * user or the password), the newest outbox rows with masked addresses, a test email, and "Retry now" for a waiting row.
 */
class MasterMail(
    private val config: MailConfig?,
    private val outbox: MailOutbox,
    private val store: MasterStore,
    private val audit: MasterAudit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val configured: Boolean get() = config != null
    val host: String? get() = config?.host
    val port: Int? get() = config?.port

    fun recent(): List<OutboxRow> = outbox.recent(MailOutbox.MAX_RECENT)

    /** Queues `master_test` to [email] under no organisation. Refused with mail off or a malformed address. */
    fun sendTest(email: String, actor: String): MailTestOutcome {
        if (config == null) return MailTestOutcome.Refused(MasterStrings.MAIL_OFF)
        val address = ConsoleEmail.normalize(email) ?: return MailTestOutcome.Refused(MasterStrings.EMAIL_INVALID, invalid = true)
        store.db.immediate { conn ->
            val id = outbox.queue(conn, null, address, MailTemplateId.MASTER_TEST, mapOf("time" to MailTemplateId.time(clock())))
            audit.record(conn, actor, "master.mail.test", "mail:$id", "to=${ConsoleEmail.mask(address)}")
        }
        return MailTestOutcome.Queued(MasterStrings.fill(MasterStrings.MAIL_TEST_SENT, "email" to address))
    }

    /** "Retry now" on a row that waits for its next attempt; false otherwise. */
    fun retryNow(id: Long, actor: String): Boolean {
        if (!outbox.retryNow(id)) return false
        audit.record(actor, "master.mail.retry", "mail:$id", "")
        return true
    }
}
