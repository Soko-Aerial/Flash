package com.transfer.flash.server.mail

import com.transfer.flash.server.tenancy.MailTemplateId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

/**
 * Sends the outbox (§10.6.1): every 10 s it sends the due emails one at a time, at most 5 a second. A temporary failure is
 * tried again after 1, 5, 15, 60 and 240 minutes and then fails; a permanent one fails at once. Rows older than 30 days are
 * purged once a day.
 *
 * It logs `PROBE: mail.send template=<id> status=sent|retry|failed code=<smtp>` and nothing else about a message: never an
 * address, a parameter or a link (docs/testing/PROBES.md).
 */
class MailWorker(
    private val outbox: MailOutbox,
    private val templates: MailTemplates,
    private val transport: MailTransport,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Waits between two sends; the rate limit. */
    private val pace: suspend () -> Unit = { delay(SEND_SPACING_MS) },
) {
    private val log = LoggerFactory.getLogger(MailWorker::class.java)

    /** Sends every email due now, each at most once per pass; returns how many it tried (0 if another process holds the lock). */
    suspend fun sendDue(): Int = outbox.withSendLock {
        var tried = 0
        val seen = HashSet<Long>()
        while (true) {
            val batch = withContext(Dispatchers.IO) { outbox.due(BATCH) }.filter { seen.add(it.id) }
            if (batch.isEmpty()) return@withSendLock tried
            for (mail in batch) {
                if (tried > 0) pace()
                withContext(Dispatchers.IO) { send(mail) }
                tried++
            }
        }
        @Suppress("UNREACHABLE_CODE")
        tried
    } ?: 0

    private fun send(mail: DueMail) {
        val template = mail.template ?: return fail(mail, 0, "unknown mail template")
        val rendered = try {
            templates.render(template, outbox.params(mail))
        } catch (e: SecurityException) {
            return fail(mail, 0, "the parameters do not open under the master key")
        } catch (e: IllegalArgumentException) {
            return fail(mail, 0, "the parameters do not fit the template")
        } catch (e: Exception) {
            return fail(mail, 0, "the email could not be prepared")
        }
        val outcome = try {
            transport.send(OutgoingMail(mail.to, rendered))
        } catch (e: Exception) {
            return fail(mail, 0, "unexpected send failure: ${e.javaClass.simpleName}")
        }
        when (outcome) {
            SendOutcome.Sent -> {
                outbox.markSent(mail)
                probe(mail.rawTemplate, "sent", 250)
            }
            is SendOutcome.Permanent -> fail(mail, outcome.code, "${outcome.code} ${outcome.detail}")
            is SendOutcome.Temporary -> {
                val attempt = mail.attempts + 1
                if (attempt > RETRY_MINUTES.size) {
                    fail(mail, outcome.code, "${outcome.code} ${outcome.detail}")
                } else {
                    outbox.markRetry(mail, clock() + RETRY_MINUTES[attempt - 1] * MINUTE_MS, "${outcome.code} ${outcome.detail}")
                    probe(mail.rawTemplate, "retry", outcome.code)
                }
            }
        }
    }

    private fun fail(mail: DueMail, code: Int, error: String) {
        outbox.markFailed(mail, error)
        probe(mail.rawTemplate, "failed", code)
    }

    private fun probe(templateId: String, status: String, code: Int) {
        log.info("PROBE: mail.send template={} status={} code={}", templateId, status, code)
    }

    /** Runs until [scope] ends: a send pass every 10 s and a purge every day. A failing pass is logged and the loop goes on. */
    fun start(scope: CoroutineScope): Job = scope.launch {
        var lastPurge = 0L
        while (isActive) {
            runCatching { sendDue() }.onFailure { log.warn("mail.worker pass failed: {}", it.javaClass.simpleName) }
            if (clock() - lastPurge >= DAY_MS) {
                runCatching { withContext(Dispatchers.IO) { outbox.purge() } }
                    .onSuccess { if (it > 0) log.info("mail.purge rows={}", it) }
                    .onFailure { log.warn("mail.purge failed: {}", it.javaClass.simpleName) }
                lastPurge = clock()
            }
            delay(POLL_MS)
        }
    }

    companion object {
        const val POLL_MS: Long = 10_000
        const val SEND_SPACING_MS: Long = 200
        /** The waits after the 1st..5th temporary failure; the 6th fails the email. */
        val RETRY_MINUTES: List<Long> = listOf(1, 5, 15, 60, 240)
        private const val BATCH = 20
        private const val MINUTE_MS = 60_000L
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
