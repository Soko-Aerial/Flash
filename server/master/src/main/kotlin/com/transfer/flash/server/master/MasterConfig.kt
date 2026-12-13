package com.transfer.flash.server.master

import com.transfer.flash.server.mail.MailConfig
import com.transfer.flash.server.security.SecretFileException
import com.transfer.flash.server.text.ConsoleEmail
import java.net.URI
import java.nio.file.Path

/**
 * The master's own settings (MASTER-MULTITENANT-PLAN §7.2), read from the environment. The database settings, the trusted
 * proxies, the App Link fingerprints and STUN/TURN keep the hub's variable names and are read by the runtime.
 *
 * Both listeners speak plain HTTP and are refused on anything but loopback: the public one sits behind the TLS terminator
 * (the tunnel or Caddy), and the console is reached through an SSH tunnel. Terminating TLS in the master itself
 * (`FLASH_MASTER_TLS_CERT_FILE`) is not built in M3; the refusal says so.
 */
data class MasterConfig(
    val dataDir: Path,
    val publicUrl: String,
    val bindHost: String = LOOPBACK,
    val bindPort: Int = 8443,
    val adminBindHost: String = LOOPBACK,
    val adminBindPort: Int = 8444,
    val tenantPoolSize: Int = 3,
    /** The maintenance database for `CREATE DATABASE`; null uses the master's own database. */
    val dbAdminUrl: String? = null,
    /** The host (and port) tenants connect to; null uses the master's. */
    val tenantDbHost: String? = null,
    /** The SMTP server (`FLASH_SMTP_*`, §10.6.1); null when `FLASH_SMTP_HOST` is unset, and mail is then off. */
    val mail: MailConfig? = null,
    /**
     * `FLASH_MASTER_ALERT_EMAILS` (comma-separated): where operator warnings go, today the Cloudflare usage warning
     * (INTERNET-CALLS-CLOUDFLARE-PLAN §5.3). Master admins sign in with a username only, so they have no address of their own.
     */
    val alertEmails: List<String> = emptyList(),
) {
    /** Where the organisations' data directories live. */
    val orgsDir: Path get() = dataDir.resolve("orgs")

    companion object {
        const val LOOPBACK: String = "127.0.0.1"
        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "::1", "localhost")

        /** Reads the `FLASH_MASTER_*` variables. Throws [MasterSetupException] naming the variable at fault. */
        fun fromEnvironment(env: Map<String, String>): MasterConfig {
            fun value(name: String): String? = env[name]?.trim()?.takeIf { it.isNotEmpty() }
            val dataDir = value("FLASH_MASTER_DATA_DIR") ?: throw MasterSetupException("FLASH_MASTER_DATA_DIR is not set.")
            val publicUrl = value("FLASH_MASTER_PUBLIC_URL") ?: throw MasterSetupException("FLASH_MASTER_PUBLIC_URL is not set.")
            checkPublicUrl(publicUrl)
            val (bindHost, bindPort) = hostPort("FLASH_MASTER_BIND", value("FLASH_MASTER_BIND") ?: "$LOOPBACK:8443")
            val (adminHost, adminPort) = hostPort("FLASH_MASTER_ADMIN_BIND", value("FLASH_MASTER_ADMIN_BIND") ?: "$LOOPBACK:8444")
            if (bindPort == adminPort && bindHost == adminHost) {
                throw MasterSetupException("FLASH_MASTER_BIND and FLASH_MASTER_ADMIN_BIND must differ: the console never shares the public listener.")
            }
            val pool = value("FLASH_TENANT_POOL_SIZE")?.let {
                it.toIntOrNull()?.takeIf { n -> n in 1..20 } ?: throw MasterSetupException("FLASH_TENANT_POOL_SIZE must be a whole number from 1 to 20, was '$it'.")
            } ?: 3
            val adminUrl = value("FLASH_DB_ADMIN_URL")?.also {
                if (!it.startsWith("jdbc:postgresql://")) throw MasterSetupException("FLASH_DB_ADMIN_URL must be a jdbc:postgresql:// URL.")
            }
            val tenantHost = value("FLASH_TENANT_DB_HOST")?.also {
                if (!Regex("""^[A-Za-z0-9.:\[\]-]{1,255}$""").matches(it)) throw MasterSetupException("FLASH_TENANT_DB_HOST must be a host name or host:port.")
            }
            val mail = try {
                MailConfig.fromEnvironment(env)
            } catch (e: IllegalArgumentException) {
                throw MasterSetupException("${e.message}.")
            } catch (e: SecretFileException) {
                throw MasterSetupException(e.message ?: "FLASH_SMTP_PASSWORD_FILE cannot be read.")
            }
            val alerts = value("FLASH_MASTER_ALERT_EMAILS")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.map {
                ConsoleEmail.normalize(it) ?: throw MasterSetupException("FLASH_MASTER_ALERT_EMAILS must be email addresses separated by commas (was '$it').")
            }.orEmpty()
            return MasterConfig(Path.of(dataDir), publicUrl.trimEnd('/'), bindHost, bindPort, adminHost, adminPort, pool, adminUrl, tenantHost, mail, alerts)
        }

        private fun checkPublicUrl(url: String) {
            val uri = runCatching { URI.create(url) }.getOrNull()
            val ok = uri != null && uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.userInfo == null &&
                (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") && uri.rawQuery == null && uri.rawFragment == null
            if (!ok) throw MasterSetupException("FLASH_MASTER_PUBLIC_URL must be an https:// address with no path, like https://flash.example (was '$url').")
        }

        private fun hostPort(name: String, text: String): Pair<String, Int> {
            val host = if (text.startsWith("[")) text.substringBefore("]").removePrefix("[") else text.substringBeforeLast(':')
            val port = text.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw MasterSetupException("$name must be host:port with a port from 1 to 65535 (was '$text').")
            if (host !in LOOPBACK_HOSTS) {
                throw MasterSetupException(
                    "$name must be a loopback address (127.0.0.1 or ::1): the master speaks plain HTTP and sits behind a TLS terminator. " +
                        "Terminating TLS in the master is not available in this version.",
                )
            }
            return host to port
        }
    }
}
