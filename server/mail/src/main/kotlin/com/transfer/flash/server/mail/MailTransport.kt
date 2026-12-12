package com.transfer.flash.server.mail

import jakarta.mail.AuthenticationFailedException
import jakarta.mail.Message
import jakarta.mail.MessagingException
import jakarta.mail.Session
import jakarta.mail.internet.AddressException
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException
import org.eclipse.angus.mail.smtp.SMTPSendFailedException
import java.util.Date
import java.util.Properties
import javax.net.ssl.SSLSocketFactory

/** One email ready to go: the address and the rendered parts. */
data class OutgoingMail(val to: String, val rendered: RenderedMail)

/** What happened to one send (§10.6.1). [code] is the SMTP reply code, or 0 for a network or TLS failure. */
sealed interface SendOutcome {
    data object Sent : SendOutcome

    /** A 4xx reply, a network or TLS failure, or a refused login: the outbox tries again later. */
    data class Temporary(val code: Int, val detail: String) : SendOutcome

    /** A 5xx reply about this message: the outbox gives up at once. */
    data class Permanent(val code: Int, val detail: String) : SendOutcome
}

/** Sends one email. The only real implementation is [AngusMailTransport]; the worker's tests use their own. */
fun interface MailTransport {
    fun send(mail: OutgoingMail): SendOutcome
}

/**
 * SMTP through Eclipse Angus Mail (§10.6.1). STARTTLS is required on a [SmtpSecurity.STARTTLS] server (a server that does not
 * offer it gets nothing, not even the sender address); the server's certificate is always checked against its host name, and
 * nothing is trusted that the JVM's trust store (or [sslSocketFactory], for a private CA) does not trust. Timeouts: 10 s to
 * connect, 20 s for every read and write.
 */
class AngusMailTransport(
    private val config: MailConfig,
    /** The TLS sockets to use instead of the JVM's default, for a server whose certificate comes from a private CA. */
    private val sslSocketFactory: SSLSocketFactory? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : MailTransport {

    private val session: Session = Session.getInstance(
        Properties().apply {
            put("mail.smtp.host", config.host)
            put("mail.smtp.port", config.port.toString())
            put("mail.smtp.connectiontimeout", CONNECT_TIMEOUT_MS.toString())
            put("mail.smtp.timeout", READ_TIMEOUT_MS.toString())
            put("mail.smtp.writetimeout", READ_TIMEOUT_MS.toString())
            put("mail.smtp.auth", (config.user != null).toString())
            put("mail.smtp.ssl.checkserveridentity", "true")
            put("mail.smtp.ssl.protocols", "TLSv1.3 TLSv1.2")
            when (config.security) {
                SmtpSecurity.STARTTLS -> {
                    put("mail.smtp.starttls.enable", "true")
                    put("mail.smtp.starttls.required", "true")
                }
                SmtpSecurity.TLS -> put("mail.smtp.ssl.enable", "true")
            }
            if (sslSocketFactory != null) put("mail.smtp.ssl.socketFactory", sslSocketFactory)
        },
    )

    override fun send(mail: OutgoingMail): SendOutcome {
        return try {
            val message = MimeMessage(session).apply {
                setFrom(config.from)
                config.replyTo?.let { replyTo = arrayOf(it) }
                setRecipient(Message.RecipientType.TO, InternetAddress(mail.to, true))
                setSubject(mail.rendered.subject, Charsets.UTF_8.name())
                sentDate = Date(clock())
                setContent(
                    MimeMultipart("alternative").apply {
                        addBodyPart(MimeBodyPart().apply { setText(mail.rendered.text, Charsets.UTF_8.name()) })
                        addBodyPart(MimeBodyPart().apply { setText(mail.rendered.html, Charsets.UTF_8.name(), "html") })
                    },
                )
            }
            session.getTransport("smtp").use { transport ->
                transport.connect(config.host, config.port, config.user, config.password())
                transport.sendMessage(message, message.allRecipients)
            }
            SendOutcome.Sent
        } catch (e: AddressException) {
            SendOutcome.Permanent(501, "invalid email address")
        } catch (e: MessagingException) {
            classify(e)
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS: Int = 10_000
        const val READ_TIMEOUT_MS: Int = 20_000
        private const val DETAIL_CHARS = 120

        /**
         * A reply code in the chain decides: 5xx is permanent, anything else temporary. A refused login is temporary too: it is
         * the master's configuration, not this message, so the retries give the operator time to fix it.
         */
        internal fun classify(e: MessagingException): SendOutcome {
            val code = generateSequence<Throwable>(e) { t -> (t as? MessagingException)?.nextException ?: t.cause }
                .take(8)
                .firstNotNullOfOrNull { t ->
                    when (t) {
                        is SMTPSendFailedException -> t.returnCode
                        is SMTPAddressFailedException -> t.returnCode
                        else -> null
                    }
                } ?: 0
            val detail = (e.message ?: e.javaClass.simpleName).replace(Regex("\\s+"), " ").take(DETAIL_CHARS)
            return if (code in 500..599 && e !is AuthenticationFailedException) {
                SendOutcome.Permanent(code, detail)
            } else {
                SendOutcome.Temporary(code, detail)
            }
        }
    }
}
