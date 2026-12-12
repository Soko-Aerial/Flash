package com.transfer.flash.server.mail

import com.transfer.flash.server.tenancy.MailTemplateId
import jakarta.mail.internet.InternetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** §15 M6 guard 5: Angus against a real SMTP socket. STARTTLS is required and the certificate must name the server. */
class AngusMailTransportTest {

    private val templates = MailTemplates.load()
    private val mail = OutgoingMail(
        "ann@example.com",
        templates.render(MailTemplateId.ADMIN_WELCOME, mapOf("org" to "Acme <Works>", "link" to "https://flash.test/o/acme/console/#/setup/TOKEN-123")),
    )

    private fun config(port: Int) = MailConfig(
        host = "localhost", port = port, security = SmtpSecurity.STARTTLS, user = null, password = null,
        from = InternetAddress("Flash <no-reply@flash.test>"), replyTo = InternetAddress("help@flash.test"),
    )

    @Test
    fun sendsOverStartTlsWithBothPartsAndTheAddressesSet() {
        val cert = TestCertificate("localhost")
        TestSmtpServer(cert).use { server ->
            val outcome = AngusMailTransport(config(server.port), cert.trustingFactory()).send(mail)
            assertEquals(SendOutcome.Sent, outcome)
            assertTrue(server.tlsUsed)
            val firstAfterTls = server.commands.indexOfFirst { it.uppercase() == "STARTTLS" }
            val mailFrom = server.commands.indexOfFirst { it.uppercase().startsWith("MAIL FROM") }
            assertTrue(firstAfterTls in 0 until mailFrom, "nothing about the message is sent before TLS: ${server.commands}")
            val data = server.data!!
            assertTrue(data.contains("multipart/alternative"))
            assertTrue(data.contains("text/plain") && data.contains("text/html"))
            assertTrue(data.contains("Reply-To: help@flash.test"))
            assertTrue(data.contains("To: ann@example.com"))
            assertTrue(data.contains("Acme &lt;Works&gt;"), "the HTML part escapes parameters")
        }
    }

    @Test
    fun aServerThatOffersNoStartTlsGetsNothing() {
        val cert = TestCertificate("localhost")
        TestSmtpServer(cert, offerStartTls = false).use { server ->
            val outcome = AngusMailTransport(config(server.port), cert.trustingFactory()).send(mail)
            assertIs<SendOutcome.Temporary>(outcome)
            assertFalse(server.commands.any { it.uppercase().startsWith("MAIL") || it.uppercase().startsWith("RCPT") }, "${server.commands}")
            assertNull(server.data)
        }
    }

    @Test
    fun aCertificateForAnotherNameIsRefused() {
        val cert = TestCertificate("wrong.example")
        TestSmtpServer(cert).use { server ->
            val outcome = AngusMailTransport(config(server.port), cert.trustingFactory()).send(mail)
            assertIs<SendOutcome.Temporary>(outcome)
            assertEquals(0, outcome.code)
            assertFalse(server.commands.any { it.uppercase().startsWith("MAIL") }, "${server.commands}")
            assertNull(server.data)
        }
    }

    @Test
    fun aCertificateTheClientDoesNotTrustIsRefused() {
        val cert = TestCertificate("localhost")
        val other = TestCertificate("localhost")
        TestSmtpServer(cert).use { server ->
            assertIs<SendOutcome.Temporary>(AngusMailTransport(config(server.port), other.trustingFactory()).send(mail))
            assertNull(server.data)
        }
    }

    @Test
    fun aRejectedRecipientIsPermanentAndABusyServerTemporary() {
        val cert = TestCertificate("localhost")
        TestSmtpServer(cert, rcptReply = "550 5.1.1 no such user").use { server ->
            val outcome = AngusMailTransport(config(server.port), cert.trustingFactory()).send(mail)
            assertEquals(550, assertIs<SendOutcome.Permanent>(outcome).code)
        }
        TestSmtpServer(cert, rcptReply = "451 4.3.0 try again later").use { server ->
            val outcome = AngusMailTransport(config(server.port), cert.trustingFactory()).send(mail)
            assertEquals(451, assertIs<SendOutcome.Temporary>(outcome).code)
        }
    }

    @Test
    fun aServerThatIsNotThereIsTemporary() {
        val closed = java.net.ServerSocket(0).use { it.localPort }
        assertIs<SendOutcome.Temporary>(AngusMailTransport(config(closed)).send(mail))
    }
}
