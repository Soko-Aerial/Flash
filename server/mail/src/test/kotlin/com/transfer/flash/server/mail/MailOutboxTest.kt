package com.transfer.flash.server.mail

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.testing.PostgresTestDatabase
import kotlinx.coroutines.test.runTest
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** §10.6.1 and §15 M6 guard 5: the sealed outbox and its worker, against a transport that answers what each test needs. */
class MailOutboxTest {

    private var now = 1_800_000_000_000L
    private val db: ServerDatabase = PostgresTestDatabase.fresh()
    private val kek = SecretBox.ofKey(ByteArray(32) { 3 })
    private val templates = MailTemplates.load()
    private val outbox = MailOutbox(db, kek, templates) { now }
    private val link = "https://flash.test/o/acme/console/#/reset/TOKEN-abcdef123456"

    /** Answers from [answers] in order and remembers what it was given. */
    private class ScriptedTransport(vararg answers: SendOutcome) : MailTransport {
        private val queue = ArrayDeque(answers.toList())
        val sent = ArrayList<OutgoingMail>()
        override fun send(mail: OutgoingMail): SendOutcome {
            sent += mail
            return queue.removeFirstOrNull() ?: SendOutcome.Sent
        }
    }

    private var paces = 0

    private fun worker(transport: MailTransport) = MailWorker(outbox, templates, transport, { now }, { paces++ })

    private fun queueReset(to: String = "Bob@Example.com"): Long = db.immediate { conn ->
        outbox.queue(conn, 7, to, MailTemplateId.PASSWORD_RESET, mapOf("org" to "Acme", "email" to "bob@example.com", "link" to link))
    }

    private fun row(id: Long): Row = db.withConnection { conn ->
        conn.queryOne("SELECT status, attempts, next_attempt_at_ms, last_error, params_sealed, to_address, sent_at_ms FROM master_mail_outbox WHERE id = ?", id) { rs ->
            Row(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getBytes(5), rs.getString(6), rs.getLong(7))
        }!!
    }

    private class Row(val status: String, val attempts: Long, val nextAt: Long, val error: String?, val sealed: ByteArray, val to: String, val sentAt: Long)

    @Test
    fun aQueuedLinkIsSealedAndWipedOnceSent() = runTest {
        val id = queueReset()
        val queued = row(id)
        assertEquals("bob@example.com", queued.to, "the address is stored lower-cased")
        assertFalse(String(queued.sealed, Charsets.ISO_8859_1).contains("TOKEN-abcdef"), "the link is not readable at rest")
        val transport = ScriptedTransport()
        assertEquals(1, worker(transport).sendDue())
        assertTrue(transport.sent.single().rendered.text.contains(link))
        val sent = row(id)
        assertEquals("sent", sent.status)
        assertEquals(now, sent.sentAt)
        val uuid = db.withConnection { c -> c.queryOne("SELECT mail_uuid FROM master_mail_outbox WHERE id = ?", id) { it.getString(1) }!! }
        assertContentEquals(ByteArray(0), kek.openBytes(sent.sealed, "flash-master-mail-v1|$uuid|password_reset|bob@example.com"))
        assertEquals(0, worker(transport).sendDue(), "a sent email is never sent again")
    }

    @Test
    fun sealedParametersCannotBeMovedToAnotherRow() {
        val first = queueReset()
        val second = queueReset("carl@example.com")
        db.immediate { conn ->
            conn.prepareStatement("UPDATE master_mail_outbox SET params_sealed = ? WHERE id = ?").use { st ->
                st.setBytes(1, row(first).sealed); st.setLong(2, second); st.executeUpdate()
            }
        }
        val moved = outbox.due(10).single { it.id == second }
        assertFailsWith<SecurityException> { outbox.params(moved) }
    }

    @Test
    fun aTemporaryFailureRetriesAfter1_5_15_60And240MinutesThenFails() = runTest {
        val id = queueReset()
        val busy = SendOutcome.Temporary(451, "4.3.0 try again later")
        val transport = ScriptedTransport(busy, busy, busy, busy, busy, busy)
        val w = worker(transport)
        for (minutes in MailWorker.RETRY_MINUTES) {
            assertEquals(1, w.sendDue())
            val r = row(id)
            assertEquals("queued", r.status)
            assertEquals(now + minutes * 60_000, r.nextAt)
            assertEquals(0, w.sendDue(), "not before its time")
            now = r.nextAt
        }
        assertEquals(1, w.sendDue())
        val failed = row(id)
        assertEquals("failed", failed.status)
        assertEquals(6, failed.attempts)
        assertTrue(failed.error!!.startsWith("451 "))
        assertEquals(6, transport.sent.size)
    }

    @Test
    fun aPermanentFailureFailsAtOnceAndWipesTheLink() = runTest {
        val id = queueReset()
        assertEquals(1, worker(ScriptedTransport(SendOutcome.Permanent(550, "5.1.1 no such user"))).sendDue())
        val r = row(id)
        assertEquals("failed", r.status)
        assertEquals(1, r.attempts)
        assertEquals("550 5.1.1 no such user", r.error)
        assertEquals(0, worker(ScriptedTransport()).sendDue())
    }

    @Test
    fun sendsArePacedAndTheLogNamesNoAddressOrLink() = runTest {
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(MailWorker::class.java) as Logger
        logger.addAppender(appender)
        try {
            repeat(3) { queueReset() }
            assertEquals(3, worker(ScriptedTransport(SendOutcome.Temporary(0, "connect timed out bob@example.com"))).sendDue())
            assertEquals(2, paces, "a pause between sends, none before the first")
            val lines = appender.list.map { it.formattedMessage }
            assertEquals(
                listOf("PROBE: mail.send template=password_reset status=retry code=0", "PROBE: mail.send template=password_reset status=sent code=250", "PROBE: mail.send template=password_reset status=sent code=250"),
                lines,
            )
            assertFalse(lines.any { it.contains("TOKEN") || it.contains("example.com") })
        } finally {
            logger.detachAppender(appender)
        }
    }

    @Test
    fun aBadAddressOrParameterIsRefusedAtQueueTime() {
        for (bad in listOf("not an address", "a,b@example.com", "a;b@example.com", "a(b)@example.com", "\"a\"@example.com")) {
            assertFailsWith<IllegalArgumentException>(bad) { queueReset(bad) }
        }
        assertFailsWith<IllegalArgumentException> {
            db.immediate { conn -> outbox.queue(conn, 7, "bob@example.com", MailTemplateId.PASSWORD_RESET, mapOf("org" to "Acme", "link" to link)) }
        }
        assertEquals(0L, db.withConnection { c -> c.queryOne("SELECT count(*) FROM master_mail_outbox") { it.getLong(1) }!! })
    }

    @Test
    fun aMalformedAddressOrUnknownTemplateDoesNotStopLaterMail() = runTest {
        // Insert a pre-existing malformed address row and an unknown template row directly in the outbox table,
        // followed by a valid email, and run the real AngusMailTransport against TestSmtpServer.
        val badAddrId = queueReset("placeholder@example.com")
        val badTplId = queueReset("placeholder2@example.com")
        db.immediate { conn ->
            conn.prepareStatement("UPDATE master_mail_outbox SET to_address = ? WHERE id = ?").use { st ->
                st.setString(1, "a;b@example.com"); st.setLong(2, badAddrId); st.executeUpdate()
            }
            conn.prepareStatement("UPDATE master_mail_outbox SET template = ? WHERE id = ?").use { st ->
                st.setString(1, "removed_template"); st.setLong(2, badTplId); st.executeUpdate()
            }
        }
        val goodId = queueReset("ok@example.com")
        val cert = TestCertificate("localhost")
        TestSmtpServer(cert).use { server ->
            val cfg = MailConfig(
                host = "localhost", port = server.port, security = SmtpSecurity.STARTTLS, user = null, password = null,
                from = jakarta.mail.internet.InternetAddress("Flash <no-reply@flash.test>"), replyTo = null,
            )
            val realTransport = AngusMailTransport(cfg, cert.trustingFactory()) { now }
            assertEquals(3, worker(realTransport).sendDue())
            assertEquals("failed", row(badAddrId).status)
            assertEquals("failed", row(badTplId).status)
            assertEquals("sent", row(goodId).status)
            assertTrue(server.data!!.contains("To: ok@example.com"))
            // #7 direct transport check on malformed address: permanent 501 without throwing.
            val badRendered = MailTemplates.load().render(MailTemplateId.PASSWORD_RESET, mapOf("org" to "Acme", "email" to "x@e.com", "link" to link))
            val direct = realTransport.send(OutgoingMail("a;b@example.com", badRendered))
            assertEquals(501, assertIs<SendOutcome.Permanent>(direct).code)
        }
    }

    @Test
    fun redirectingAnOutboxRowInSqlFailsSealingAndLastErrorMasksAddressesAndSendLockSerialises() = runTest {
        // #20: changing to_address in SQL breaks the seal context, so the reset link is never sent to attacker@evil.example.
        val redirectedId = queueReset("victim@example.com")
        db.immediate { conn ->
            conn.prepareStatement("UPDATE master_mail_outbox SET to_address = ? WHERE id = ?").use { st ->
                st.setString(1, "attacker@evil.example"); st.setLong(2, redirectedId); st.executeUpdate()
            }
        }
        val transport = ScriptedTransport(SendOutcome.Sent)
        assertEquals(1, worker(transport).sendDue())
        assertEquals("failed", row(redirectedId).status)
        assertEquals(0, transport.sent.size, "tampered row must never be delivered")

        // #21: full email addresses in SMTP error details are redacted before storing in last_error.
        val errId = queueReset("bob@example.com")
        assertEquals(1, worker(ScriptedTransport(SendOutcome.Permanent(550, "5.1.1 <bob@example.com> user unknown"))).sendDue())
        val storedErr = row(errId).error!!
        assertFalse(storedErr.contains("bob@example.com"), "raw address leaked into last_error: $storedErr")
        assertTrue(storedErr.contains("b***@example.com"), "masked address kept: $storedErr")

        // #22: when another connection holds the advisory send lock, sendDue skips cleanly instead of double-sending.
        queueReset("carol@example.com")
        val second = ScriptedTransport(SendOutcome.Sent)
        outbox.withSendLock {
            assertEquals(0, worker(second).sendDue())
        }
        assertEquals(0, second.sent.size)
        assertEquals(1, worker(second).sendDue())
        assertEquals(1, second.sent.size)
    }

    @Test
    fun rowsOlderThanThirtyDaysArePurged() {
        val old = queueReset()
        now += MailOutbox.RETENTION_MS - 1
        val young = queueReset()
        now += 2
        assertEquals(1, outbox.purge())
        val left = db.withConnection { c -> c.queryOne("SELECT string_agg(id::text, ',') FROM master_mail_outbox") { it.getString(1) } }
        assertEquals(young.toString(), left)
        assertTrue(old < young)
    }
}
