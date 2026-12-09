package com.transfer.flash.server.mail

import com.transfer.flash.server.security.SecureFiles
import jakarta.mail.internet.AddressException
import jakarta.mail.internet.InternetAddress
import java.nio.file.Paths

/** How the connection to the SMTP server is secured (§10.6.1). Neither ever falls back to plain text. */
enum class SmtpSecurity(val defaultPort: Int) {
    /** Port 587: the session starts plain and must upgrade with STARTTLS before anything is sent. */
    STARTTLS(587),

    /** Port 465: TLS from the first byte. */
    TLS(465),
}

/**
 * The master's SMTP server (§10.6.1), from `FLASH_SMTP_*`. [fromEnvironment] returns null when `FLASH_SMTP_HOST` is unset: mail
 * is then off, and every flow that would email shows its link instead. The password is read from a permission-checked file and
 * is never printed by [toString].
 */
class MailConfig(
    val host: String,
    val port: Int,
    val security: SmtpSecurity,
    val user: String?,
    private val password: String?,
    val from: InternetAddress,
    val replyTo: InternetAddress?,
) {
    init {
        require(host.isNotBlank()) { "FLASH_SMTP_HOST is empty" }
        require(port in 1..65535) { "FLASH_SMTP_PORT must be 1..65535" }
        require((user == null) == (password == null)) { "FLASH_SMTP_USER and FLASH_SMTP_PASSWORD_FILE go together" }
    }

    /** The SMTP password, for the transport only. */
    internal fun password(): String? = password

    override fun toString(): String = "MailConfig(host=$host, port=$port, security=$security, user=$user, from=${from.address})"

    companion object {
        /**
         * The configuration in [env], or null when `FLASH_SMTP_HOST` is unset. Throws [IllegalArgumentException] with an operator
         * sentence when a value is wrong, and `SecretFileException` when the password file is missing, empty or open to others.
         */
        fun fromEnvironment(env: Map<String, String>): MailConfig? {
            fun value(name: String): String? = env[name]?.trim()?.takeIf { it.isNotEmpty() }
            val host = value("FLASH_SMTP_HOST") ?: return null
            val security = when (val raw = value("FLASH_SMTP_SECURITY")?.lowercase()) {
                null, "starttls" -> SmtpSecurity.STARTTLS
                "tls" -> SmtpSecurity.TLS
                else -> throw IllegalArgumentException("FLASH_SMTP_SECURITY must be starttls or tls, was: '$raw'")
            }
            val port = value("FLASH_SMTP_PORT")?.let { raw ->
                raw.toIntOrNull()?.takeIf { it in 1..65535 } ?: throw IllegalArgumentException("FLASH_SMTP_PORT must be 1..65535, was: '$raw'")
            } ?: security.defaultPort
            val user = value("FLASH_SMTP_USER")
            val password = value("FLASH_SMTP_PASSWORD_FILE")?.let { SecureFiles.readSecretFile(Paths.get(it), "FLASH_SMTP_PASSWORD_FILE") }
            require((user == null) == (password == null)) { "FLASH_SMTP_USER and FLASH_SMTP_PASSWORD_FILE go together: set both or neither" }
            val from = address("FLASH_SMTP_FROM", value("FLASH_SMTP_FROM") ?: throw IllegalArgumentException("FLASH_SMTP_FROM is required with FLASH_SMTP_HOST"))
            val replyTo = value("FLASH_SMTP_REPLY_TO")?.let { address("FLASH_SMTP_REPLY_TO", it) }
            return MailConfig(host, port, security, user, password, from, replyTo)
        }

        private fun address(name: String, raw: String): InternetAddress = try {
            InternetAddress(raw, true)
        } catch (e: AddressException) {
            throw IllegalArgumentException("$name is not an email address: '$raw'", e)
        }
    }
}
