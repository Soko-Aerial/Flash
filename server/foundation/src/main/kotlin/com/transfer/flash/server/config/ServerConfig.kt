package com.transfer.flash.server.config

import com.transfer.flash.server.security.SecureFiles
import com.transfer.flash.server.http.TrustedProxies
import java.io.File
import java.net.URI
import java.security.SecureRandom
import java.util.Base64

/**
 * Configuration for the Flash Enterprise Hub standalone server (SEC-06, SEC-16).
 *
 * Precedence: command-line arguments > environment variables > defaults. A malformed number or an unknown value is a
 * startup error: the hub never silently falls back to a default for something the operator tried to set.
 *
 * Transport security is explicit, three modes ([tlsMode]):
 * - `proxy` (default): TLS ends at a reverse proxy in front of the hub. `X-Forwarded-Proto/For` are believed ONLY from
 *   addresses listed in [trustedProxies] (`FLASH_TRUSTED_PROXIES`).
 * - `self`: the hub terminates TLS itself (a self-signed certificate it generates in [dataDir], or the keystore you
 *   supply); its SHA-256 fingerprint is printed at start-up so a client can pin it.
 * - `none`: plain HTTP, for local development only. Refused unless [allowInsecure] (`FLASH_ALLOW_INSECURE=true`), and
 *   the hub logs a warning on every start.
 *
 * @property port Public listener (relay WebSocket, REST, enrolment landing).
 * @property adminPort Management listener for `/admin` (see [adminHost], [adminOnPublicPort]).
 * @property host Bind address of the public listener.
 * @property adminHost Bind address of the management listener (default loopback: reach it with an SSH tunnel or a proxy).
 * @property adminOnPublicPort Also serve `/admin` on [port]. Off by default: the admin console is then reachable only on the management listener.
 * @property allowInsecure Permit `tlsMode=none`, an `http://` [externalUrl] and `--dev-embedded-root`.
 * @property trustedProxies CIDR blocks / addresses of the reverse proxies whose forwarded headers are believed.
 * @property delegationFile Path of the root-signed delegation certificate (default `<dataDir>/delegation.cert`).
 * @property devEmbeddedRoot DEVELOPMENT ONLY: the hub mints its own root key and delegation (the very thing SEC-04 removes).
 * @property setupToken Explicit one-time admin setup token; null makes the hub create one in `<dataDir>/setup-token.txt`.
 * @property managementToken Optional bearer token for `/health/detail` and `/metrics` (SERVER-B's guard). Without it only a direct loopback caller (no proxy headers) is allowed.
 * @property requireRootPin Refuse the first delegation unless [rootFingerprint] is set (`FLASH_REQUIRE_ROOT_PIN=true`).
 * @property rootFingerprint Optional pin (SHA-256 hex of the organisation root key): a delegation under another root is refused.
 */
public data class ServerConfig(
    val port: Int = DEFAULT_PORT,
    val adminPort: Int = DEFAULT_ADMIN_PORT,
    val host: String = DEFAULT_HOST,
    val dataDir: String = DEFAULT_DATA_DIR,
    val tlsMode: String = DEFAULT_TLS_MODE,
    val setupToken: String? = null,
    val challengeTimeoutMs: Long = DEFAULT_CHALLENGE_TIMEOUT_MS,
    val mailboxTtlDays: Int = DEFAULT_MAILBOX_TTL_DAYS,
    val externalUrl: String = resolveDefaultExternalUrl(host, port, if (tlsMode == TLS_NONE) "http" else "https"),
    val adminHost: String = DEFAULT_ADMIN_HOST,
    val adminOnPublicPort: Boolean = false,
    val allowInsecure: Boolean = false,
    val trustedProxies: List<String> = emptyList(),
    val delegationFile: String? = null,
    val devEmbeddedRoot: Boolean = false,
    val tlsKeystoreFile: String? = null,
    val tlsKeystorePassword: String? = null,
    val hubName: String = DEFAULT_HUB_NAME,
    val deviceQuota: Int = DEFAULT_DEVICE_QUOTA,
    /** How long a new device certificate lives, in days (`FLASH_DEVICE_CERT_VALIDITY_DAYS`, 1..365, default 30; ADR-222). */
    val deviceCertValidityDays: Int = DEFAULT_DEVICE_CERT_VALIDITY_DAYS,
    /** Renewal opens this many days before expiry; null derives it from the lifetime (`max(1 day, 10 %)`). */
    val renewEarlyDays: Int? = null,
    /** Renewal stays open this many days after expiry; null derives it from the lifetime (`max(3 days, 5 %)`). */
    val renewGraceDays: Int? = null,
    val rootFingerprint: String? = null,
    /** Refuse the first delegation unless [rootFingerprint] is set: no trust on first use of whatever file appears (REV-16). */
    val requireRootPin: Boolean = false,
    val managementToken: String? = null,
    /** HR9: Optional STUN server URLs advertised for off-LAN calling (e.g. `stun:stun.example:3478`). */
    val stunUrls: List<String> = emptyList(),
    /** HR9: Optional TURN relay URLs advertised for off-LAN calling (e.g. `turns:turn.example:5349`). */
    val turnUrls: List<String> = emptyList(),
    /** HR9: Shared HMAC-SHA1 secret matching coturn `--use-auth-secret` for ephemeral credentials. Never logged or sent. */
    val turnSharedSecret: String? = null,
    /** HR9: Validity lifetime (seconds) for minted ephemeral TURN credentials. */
    val callIceTtlSeconds: Long = DEFAULT_CALL_ICE_TTL_SECONDS,
    /** HR9: Off-LAN media policy: `DIRECT_PREFERRED_RELAY_FALLBACK`, `RELAY_ONLY`, or `DIRECT_ONLY`. */
    val callMediaPolicy: String = DEFAULT_CALL_MEDIA_POLICY,
    /** Public SHA-256 signing certificate fingerprints served for this Hub's App Links. */
    val inviteSigningFingerprints: List<String> = emptyList(),
    /** When false, clients must not link personal/local groups to this Hub. */
    val allowPersonalHubLink: Boolean = true,
    /** Group E2EE policy: `E2EE_REQUIRED` (default) or `HUB_INSPECTABLE`. */
    val groupE2eeMode: String = DEFAULT_GROUP_E2EE_MODE,
    /** The hub database, `jdbc:postgresql://<host>:5432/<db>` (`FLASH_DB_URL`, required to start; M1, ADR-394). */
    val dbUrl: String? = null,
    /** The database role (`FLASH_DB_USER`, required to start). */
    val dbUser: String? = null,
    /** A file holding the database password (`FLASH_DB_PASSWORD_FILE`). The password itself is never kept in this class. */
    val dbPasswordFile: String? = null,
    /** Hikari maximum pool size (`FLASH_DB_POOL_SIZE`, default 10). */
    val dbPoolSize: Int = DEFAULT_DB_POOL_SIZE,
    /**
     * The path this hub is published under, for example `/o/acme` behind a master's proxy (`FLASH_PUBLIC_BASE_PATH`, M2).
     * Empty for a standalone hub at `/`. The proxy strips it, so routes stay at the root. It is used only for what the hub
     * generates: [externalUrl] must end with it.
     */
    val publicBasePath: String = "",
    /**
     * The path a browser opens the console under (`FLASH_CONSOLE_BASE_PATH`, M2). The default is `/admin`. A master proxy maps
     * `/o/<slug>/console/...` to the hub's `/admin/...`, so the hub must be told the outside path for its links, cookies and
     * redirects.
     */
    val consoleBasePath: String = DEFAULT_CONSOLE_BASE_PATH,
    /**
     * Refuse `http://` invite links. The default is the opposite of [allowInsecure], which is the standalone behaviour
     * unchanged. A master's tenant runs plain HTTP on loopback behind the front door's TLS, so it sets `allowInsecure` and
     * still requires HTTPS invites (MASTER-MULTITENANT-PLAN §7.6).
     */
    val requireHttpsInvites: Boolean = !allowInsecure,
    /** Announce first-run setup on stdout. A master's tenant sets false: its setup goes through the master (§7.6). */
    val printSetupTokenToConsole: Boolean = true,
    /** The master's id of this organisation when the hub runs as a master's tenant; null for a standalone hub (M3). */
    val masterOrgId: Long? = null,
    /** Netty event loop sizes; null keeps Ktor's defaults (standalone). A master gives each tenant small fixed sizes (§7.6). */
    val nettyThreads: NettyThreads? = null,
    /**
     * Which console this hub serves (MASTER-MULTITENANT-PLAN §10.1, D-13). [ConsoleProfile.FULL] is the self-hosted console,
     * unchanged; [ConsoleProfile.SIMPLE] is for a master's tenant only, because its mail and authenticator resets come from
     * the master. A hub without [masterOrgId] can not be SIMPLE.
     */
    val consoleProfile: ConsoleProfile = ConsoleProfile.FULL,
    /**
     * Where TURN credentials come from (`FLASH_TURN_PROVIDER`, INTERNET-CALLS-CLOUDFLARE-PLAN §4.2): [TURN_COTURN], [TURN_CLOUDFLARE]
     * or [TURN_NONE]. Null keeps the behaviour before C1: coturn when [turnSharedSecret] is set, otherwise none ([effectiveTurnProvider]).
     */
    val turnProvider: String? = null,
    /** A file holding the Cloudflare TURN key id (`FLASH_CF_TURN_KEY_ID_FILE`); required with [TURN_CLOUDFLARE]. */
    val cfTurnKeyIdFile: String? = null,
    /** A file holding that key's API token (`FLASH_CF_TURN_API_TOKEN_FILE`, permission-checked); the token is never kept here. */
    val cfTurnApiTokenFile: String? = null,
    /** Stream C (C3, ADR-398): a file holding the Cloudflare Realtime SFU app id (`FLASH_CF_SFU_APP_ID_FILE`). */
    val cfSfuAppIdFile: String? = null,
    /** Stream C (C3, ADR-398): a file holding the Cloudflare Realtime SFU app secret (`FLASH_CF_SFU_APP_SECRET_FILE`, permission-checked). */
    val cfSfuAppSecretFile: String? = null,
) {
    /** Netty event loop group sizes of one hub ([ServerConfig.nettyThreads]). */
    data class NettyThreads(val connectionGroup: Int, val workerGroup: Int, val callGroup: Int) {
        init {
            require(connectionGroup in 1..64 && workerGroup in 1..64 && callGroup in 1..64) {
                "Netty thread group sizes must be between 1 and 64, were $connectionGroup/$workerGroup/$callGroup"
            }
        }
    }

    /** True when the console is published somewhere other than `/admin`, so that its cookie and browser storage need tenant-specific names. */
    val consolePrefixed: Boolean get() = consoleBasePath != DEFAULT_CONSOLE_BASE_PATH

    /**
     * The tenant part of the console cookie and browser storage names when [consolePrefixed]: the last segment of
     * [publicBasePath] (the slug), or the console path's segments joined with `_` when there is no public path.
     */
    val consoleSlug: String
        get() = publicBasePath.substringAfterLast('/').ifEmpty { consoleBasePath.trim('/').replace('/', '_') }

    init {
        require(BASE_PATH.matches(publicBasePath)) {
            "publicBasePath must be empty or like /o/acme (lowercase letters, digits and '-', no trailing '/'), was: '$publicBasePath'"
        }
        require(consoleBasePath.isNotEmpty() && BASE_PATH.matches(consoleBasePath)) {
            "consoleBasePath must be like /admin or /o/acme/console (lowercase letters, digits and '-', no trailing '/'), was: '$consoleBasePath'"
        }
        require(publicBasePath.split('/').none { it == RELAY_SEGMENT }) {
            "publicBasePath may not contain a '$RELAY_SEGMENT' segment: clients would take the hub address for its relay address"
        }
        val externalPath = runCatching { URI(externalUrl).rawPath.orEmpty().trimEnd('/') }.getOrDefault("")
        require(externalPath.endsWith(publicBasePath)) {
            "externalUrl must end with publicBasePath '$publicBasePath' (the address devices are given), was: '$externalUrl'"
        }
        require(inviteSigningFingerprints.all { it.matches(Regex("(?:[0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}")) }) {
            "FLASH_INVITE_ANDROID_FINGERPRINTS must contain comma-separated SHA-256 certificate fingerprints"
        }
        if (inviteSigningFingerprints.isNotEmpty()) {
            val origin = URI(externalUrl)
            require(origin.scheme == "https" && origin.host != null && origin.port in listOf(-1, 443)) {
                "Serving Android association requires a public HTTPS hostname on port 443"
            }
        }
        require(consoleProfile == ConsoleProfile.FULL || masterOrgId != null) { MSG_SIMPLE_NEEDS_MASTER }
        require(turnProvider == null || turnProvider in TURN_PROVIDERS) {
            "FLASH_TURN_PROVIDER must be one of $TURN_PROVIDERS, was: '$turnProvider'"
        }
        if (turnProvider == TURN_CLOUDFLARE) {
            require(!cfTurnKeyIdFile.isNullOrBlank()) { "FLASH_TURN_PROVIDER=cloudflare needs FLASH_CF_TURN_KEY_ID_FILE (a file holding the TURN key id)" }
            require(!cfTurnApiTokenFile.isNullOrBlank()) { "FLASH_TURN_PROVIDER=cloudflare needs FLASH_CF_TURN_API_TOKEN_FILE (a file holding the TURN key's API token)" }
        }
        if (turnProvider == TURN_COTURN) {
            require(turnUrls.isNotEmpty() && !turnSharedSecret.isNullOrBlank()) { "FLASH_TURN_PROVIDER=coturn needs FLASH_TURN_URLS and FLASH_TURN_SECRET" }
        }
        val hasSfuId = !cfSfuAppIdFile.isNullOrBlank()
        val hasSfuSecret = !cfSfuAppSecretFile.isNullOrBlank()
        if (hasSfuId != hasSfuSecret) {
            val missing = if (!hasSfuId) "FLASH_CF_SFU_APP_ID_FILE" else "FLASH_CF_SFU_APP_SECRET_FILE"
            throw IllegalArgumentException("Cloudflare SFU configuration is incomplete; missing $missing")
        }
        require(port in 1..65535) { "port must be between 1 and 65535, was: $port" }
        require(dbPoolSize in 1..MAX_DB_POOL_SIZE) { "dbPoolSize must be between 1 and $MAX_DB_POOL_SIZE, was: $dbPoolSize" }
        require(adminPort in 1..65535) { "adminPort must be between 1 and 65535, was: $adminPort" }
        require(host.isNotBlank()) { "host must not be blank" }
        require(adminHost.isNotBlank()) { "adminHost must not be blank" }
        require(dataDir.isNotBlank()) { "dataDir must not be blank" }
        require(tlsMode in TLS_MODES) { "tlsMode must be one of $TLS_MODES, was: '$tlsMode'" }
        require(groupE2eeMode in GROUP_E2EE_MODES) { "groupE2eeMode must be one of $GROUP_E2EE_MODES, was: '$groupE2eeMode'" }
        require(setupToken == null || setupToken.length >= MIN_SETUP_TOKEN_CHARS) {
            "setupToken must be at least $MIN_SETUP_TOKEN_CHARS characters"
        }
        require(managementToken == null || managementToken.length >= MIN_SETUP_TOKEN_CHARS) {
            "managementToken must be at least $MIN_SETUP_TOKEN_CHARS characters"
        }
        require(challengeTimeoutMs > 0) { "challengeTimeoutMs must be positive, was: $challengeTimeoutMs" }
        require(mailboxTtlDays > 0) { "mailboxTtlDays must be positive, was: $mailboxTtlDays" }
        require(deviceQuota > 0) { "deviceQuota must be positive, was: $deviceQuota" }
        require(deviceCertValidityDays in MIN_DEVICE_CERT_VALIDITY_DAYS..MAX_DEVICE_CERT_VALIDITY_DAYS) {
            "deviceCertValidityDays must be between $MIN_DEVICE_CERT_VALIDITY_DAYS and $MAX_DEVICE_CERT_VALIDITY_DAYS, was: $deviceCertValidityDays"
        }
        require(renewEarlyDays == null || renewEarlyDays in 1..MAX_DEVICE_CERT_VALIDITY_DAYS) { "renewEarlyDays must be between 1 and $MAX_DEVICE_CERT_VALIDITY_DAYS, was: $renewEarlyDays" }
        require(renewGraceDays == null || renewGraceDays in 1..MAX_DEVICE_CERT_VALIDITY_DAYS) { "renewGraceDays must be between 1 and $MAX_DEVICE_CERT_VALIDITY_DAYS, was: $renewGraceDays" }
        require(externalUrl.isNotBlank()) { "externalUrl must not be blank" }
        val scheme = runCatching { URI(externalUrl).scheme?.lowercase() }.getOrNull()
        require(scheme == "https" || scheme == "http") { "externalUrl must be an http(s) URL, was: '$externalUrl'" }
        require(tlsMode != TLS_NONE || allowInsecure) {
            "tlsMode 'none' sends everything in clear text. Set FLASH_ALLOW_INSECURE=true to run it anyway (development only)."
        }
        require(scheme == "https" || allowInsecure) {
            "externalUrl must be https:// (invites and QR codes carry it). Set FLASH_EXTERNAL_URL to the public https address, " +
                "or FLASH_ALLOW_INSECURE=true for local development."
        }
        require(!devEmbeddedRoot || allowInsecure) {
            "--dev-embedded-root keeps the organisation root key ON the server: development only, needs FLASH_ALLOW_INSECURE=true."
        }
        require(adminOnPublicPort || adminPort != port) { "adminPort must differ from port unless adminOnPublicPort is set" }
        // Throws IllegalArgumentException for a malformed entry: a typo must not silently trust everything or nothing.
        TrustedProxies(trustedProxies)
        require(rootFingerprint == null || rootFingerprint.matches(Regex("^[0-9a-fA-F]{64}$"))) {
            "rootFingerprint must be 64 hex characters (SHA-256 of the root public key)"
        }
    }

    /**
     * A sentence to log loudly when the hub sits behind a proxy it does not know (REV-10): with `tlsMode=proxy` and no
     * `FLASH_TRUSTED_PROXIES` every client appears to come from the proxy's address, so every per-address limit (sign-in lockout,
     * connection cap, enrolment) is shared by the whole organisation: one noisy or hostile device locks everybody out.
     */
    fun proxyMisconfigurationWarning(): String? =
        if (tlsMode == TLS_PROXY && trustedProxies.isEmpty()) {
            "TLS mode 'proxy' without FLASH_TRUSTED_PROXIES: the hub cannot see client addresses. Every device and administrator " +
                "shares the proxy's address in the rate limits (a few failed sign-ins lock EVERYONE out, and the per-address connection " +
                "cap applies to the whole organisation). Set FLASH_TRUSTED_PROXIES to the proxy's address or CIDR block."
        } else {
            null
        }

    /** The TURN provider in force: [turnProvider], or coturn when only `FLASH_TURN_SECRET` is set (the default before C1), or none. */
    val effectiveTurnProvider: String get() = turnProvider ?: if (!turnSharedSecret.isNullOrBlank()) TURN_COTURN else TURN_NONE

    /** True when requests reach the hub over TLS terminated by the hub itself. */
    val directTls: Boolean get() = tlsMode == TLS_SELF

    /** The delegation certificate file this configuration reads. */
    val delegationPath: File get() = File(delegationFile ?: File(dataDir, "delegation.cert").path)

    /** The setup token file of this data directory. */
    val setupTokenPath: File get() = File(dataDir, SETUP_TOKEN_FILENAME)

    public companion object {
        public const val DEFAULT_PORT: Int = 8443
        public const val DEFAULT_ADMIN_PORT: Int = 8444
        public const val DEFAULT_HOST: String = "0.0.0.0"
        public const val DEFAULT_ADMIN_HOST: String = "127.0.0.1"
        public const val DEFAULT_DATA_DIR: String = "./data"
        public const val DEFAULT_TLS_MODE: String = "proxy"
        public const val DEFAULT_CHALLENGE_TIMEOUT_MS: Long = 60_000L
        public const val DEFAULT_MAILBOX_TTL_DAYS: Int = 7
        public const val DEFAULT_HUB_NAME: String = "Flash Hub"
        public const val DEFAULT_DEVICE_QUOTA: Int = 1000
        public const val DEFAULT_DEVICE_CERT_VALIDITY_DAYS: Int = 30
        public const val MIN_DEVICE_CERT_VALIDITY_DAYS: Int = 1
        public const val MAX_DEVICE_CERT_VALIDITY_DAYS: Int = 365
        public const val DEFAULT_CALL_ICE_TTL_SECONDS: Long = 3600L
        public const val DEFAULT_CALL_MEDIA_POLICY: String = "DIRECT_PREFERRED_RELAY_FALLBACK"
        public const val DEFAULT_GROUP_E2EE_MODE: String = com.transfer.flash.core.hubprotocol.HubContract.GROUP_E2EE_REQUIRED
        public const val DEFAULT_DB_POOL_SIZE: Int = 10
        public const val DEFAULT_CONSOLE_BASE_PATH: String = "/admin"

        /** A base path: empty, or `/segment` repeated, each segment lowercase letters, digits and `-` (M2). */
        private val BASE_PATH = Regex("^(/[a-z0-9-]+)*$")
        private const val RELAY_SEGMENT = "flash-relay"
        public const val MAX_DB_POOL_SIZE: Int = 200
        public val GROUP_E2EE_MODES: List<String> = listOf(
            com.transfer.flash.core.hubprotocol.HubContract.GROUP_E2EE_REQUIRED,
            com.transfer.flash.core.hubprotocol.HubContract.GROUP_E2EE_HUB_INSPECTABLE,
        )

        public const val TURN_COTURN: String = "coturn"
        public const val TURN_CLOUDFLARE: String = "cloudflare"
        public const val TURN_NONE: String = "none"
        public val TURN_PROVIDERS: List<String> = listOf(TURN_COTURN, TURN_CLOUDFLARE, TURN_NONE)

        public const val TLS_PROXY: String = "proxy"
        public const val TLS_SELF: String = "self"
        public const val TLS_NONE: String = "none"
        public val TLS_MODES: List<String> = listOf(TLS_PROXY, TLS_SELF, TLS_NONE)

        public const val MIN_SETUP_TOKEN_CHARS: Int = 16
        public const val SETUP_TOKEN_FILENAME: String = "setup-token.txt"

        /**
         * Parses [ServerConfig] from CLI arguments, environment variables and defaults. Throws
         * [IllegalArgumentException] with a message naming the offending setting.
         */
        public fun fromEnvironment(
            args: Array<String> = emptyArray(),
            env: Map<String, String> = System.getenv(),
        ): ServerConfig {
            val cli = parseCliArgs(args)

            fun text(vararg keys: String, envName: String): String? =
                keys.firstNotNullOfOrNull { cli[it] } ?: env[envName]?.takeIf { it.isNotBlank() }

            fun int(vararg keys: String, envName: String, default: Int): Int {
                val raw = text(*keys, envName = envName) ?: return default
                return raw.trim().toIntOrNull() ?: throw IllegalArgumentException("$envName must be a whole number, was: '$raw'")
            }

            fun long(vararg keys: String, envName: String, default: Long): Long {
                val raw = text(*keys, envName = envName) ?: return default
                return raw.trim().toLongOrNull() ?: throw IllegalArgumentException("$envName must be a whole number, was: '$raw'")
            }

            fun bool(vararg keys: String, envName: String): Boolean {
                val raw = (keys.firstNotNullOfOrNull { cli[it] } ?: env[envName])?.trim()?.lowercase() ?: return false
                return when (raw) {
                    "true", "1", "yes" -> true
                    "false", "0", "no", "" -> false
                    else -> throw IllegalArgumentException("$envName must be true or false, was: '$raw'")
                }
            }

            val dataDir = text("data-dir", "dataDir", envName = "FLASH_DATA_DIR") ?: DEFAULT_DATA_DIR
            val port = int("port", envName = "FLASH_PORT", default = DEFAULT_PORT)
            val host = text("host", envName = "FLASH_HOST") ?: DEFAULT_HOST
            val tlsMode = (text("tls-mode", "tlsMode", envName = "FLASH_TLS_MODE") ?: DEFAULT_TLS_MODE).lowercase()
            val allowInsecure = bool("allow-insecure", "allowInsecure", envName = "FLASH_ALLOW_INSECURE")
            val publicBasePath = text("public-base-path", "publicBasePath", envName = "FLASH_PUBLIC_BASE_PATH")?.trim().orEmpty()
            val externalUrl = text("external-url", "externalUrl", envName = "FLASH_EXTERNAL_URL")
                ?: (resolveDefaultExternalUrl(host, port, if (tlsMode == TLS_NONE) "http" else "https") + publicBasePath)

            return ServerConfig(
                port = port,
                adminPort = int("admin-port", "adminPort", envName = "FLASH_ADMIN_PORT", default = DEFAULT_ADMIN_PORT),
                host = host,
                dataDir = dataDir,
                tlsMode = tlsMode,
                setupToken = text("setup-token", "setupToken", envName = "FLASH_SETUP_TOKEN"),
                managementToken = text("management-token", "managementToken", envName = "FLASH_MANAGEMENT_TOKEN"),
                challengeTimeoutMs = long("challenge-timeout-ms", "challengeTimeoutMs", envName = "FLASH_CHALLENGE_TIMEOUT_MS", default = DEFAULT_CHALLENGE_TIMEOUT_MS),
                mailboxTtlDays = int("mailbox-ttl-days", "mailboxTtlDays", envName = "FLASH_MAILBOX_TTL_DAYS", default = DEFAULT_MAILBOX_TTL_DAYS),
                externalUrl = externalUrl,
                inviteSigningFingerprints = text("invite-android-fingerprints", envName = "FLASH_INVITE_ANDROID_FINGERPRINTS")
                    .orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
                adminHost = text("admin-host", "adminHost", envName = "FLASH_ADMIN_HOST") ?: DEFAULT_ADMIN_HOST,
                adminOnPublicPort = bool("admin-on-public-port", "adminOnPublicPort", envName = "FLASH_ADMIN_ON_PUBLIC_PORT"),
                allowInsecure = allowInsecure,
                trustedProxies = (text("trusted-proxies", "trustedProxies", envName = "FLASH_TRUSTED_PROXIES") ?: "")
                    .split(',').map { it.trim() }.filter { it.isNotEmpty() },
                delegationFile = text("delegation-file", "delegationFile", envName = "FLASH_DELEGATION_FILE"),
                devEmbeddedRoot = bool("dev-embedded-root", "devEmbeddedRoot", envName = "FLASH_DEV_EMBEDDED_ROOT"),
                tlsKeystoreFile = text("tls-keystore", "tlsKeystore", envName = "FLASH_TLS_KEYSTORE"),
                tlsKeystorePassword = text("tls-keystore-password", "tlsKeystorePassword", envName = "FLASH_TLS_KEYSTORE_PASSWORD"),
                hubName = text("hub-name", "hubName", envName = "FLASH_HUB_NAME") ?: DEFAULT_HUB_NAME,
                deviceQuota = int("device-quota", "deviceQuota", envName = "FLASH_DEVICE_QUOTA", default = DEFAULT_DEVICE_QUOTA),
                deviceCertValidityDays = int(
                    "device-cert-validity-days", "deviceCertValidityDays",
                    envName = "FLASH_DEVICE_CERT_VALIDITY_DAYS", default = DEFAULT_DEVICE_CERT_VALIDITY_DAYS,
                ),
                renewEarlyDays = text("renew-early-days", "renewEarlyDays", envName = "FLASH_RENEW_EARLY_DAYS")?.let {
                    it.trim().toIntOrNull() ?: throw IllegalArgumentException("FLASH_RENEW_EARLY_DAYS must be a whole number, was: '$it'")
                },
                renewGraceDays = text("renew-grace-days", "renewGraceDays", envName = "FLASH_RENEW_GRACE_DAYS")?.let {
                    it.trim().toIntOrNull() ?: throw IllegalArgumentException("FLASH_RENEW_GRACE_DAYS must be a whole number, was: '$it'")
                },
                rootFingerprint = text("root-fingerprint", "rootFingerprint", envName = "FLASH_ROOT_FINGERPRINT"),
                requireRootPin = text("require-root-pin", "requireRootPin", envName = "FLASH_REQUIRE_ROOT_PIN")?.equals("true", ignoreCase = true) == true,
                stunUrls = (text("stun-urls", "stunUrls", envName = "FLASH_STUN_URLS") ?: "")
                    .split(',').map { it.trim() }.filter { it.isNotEmpty() },
                turnUrls = (text("turn-urls", "turnUrls", envName = "FLASH_TURN_URLS") ?: "")
                    .split(',').map { it.trim() }.filter { it.isNotEmpty() },
                turnSharedSecret = text("turn-secret", "turnSecret", envName = "FLASH_TURN_SECRET")?.takeIf { it.isNotBlank() },
                callIceTtlSeconds = long("call-ice-ttl-seconds", "callIceTtlSeconds", envName = "FLASH_CALL_ICE_TTL_SECONDS", default = DEFAULT_CALL_ICE_TTL_SECONDS),
                callMediaPolicy = text("call-media-policy", "callMediaPolicy", envName = "FLASH_CALL_MEDIA_POLICY")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: DEFAULT_CALL_MEDIA_POLICY,
                allowPersonalHubLink = text("allow-personal-hub-link", "allowPersonalHubLink", envName = "FLASH_ALLOW_PERSONAL_HUB_LINK")?.let { !it.equals("false", ignoreCase = true) } ?: true,
                groupE2eeMode = text("group-e2ee-mode", "groupE2eeMode", envName = "FLASH_GROUP_E2EE_MODE")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: DEFAULT_GROUP_E2EE_MODE,
                dbUrl = text("db-url", "dbUrl", envName = "FLASH_DB_URL")?.trim(),
                dbUser = text("db-user", "dbUser", envName = "FLASH_DB_USER")?.trim(),
                dbPasswordFile = text("db-password-file", "dbPasswordFile", envName = "FLASH_DB_PASSWORD_FILE")?.trim(),
                dbPoolSize = int("db-pool-size", "dbPoolSize", envName = "FLASH_DB_POOL_SIZE", default = DEFAULT_DB_POOL_SIZE),
                publicBasePath = publicBasePath,
                consoleBasePath = text("console-base-path", "consoleBasePath", envName = "FLASH_CONSOLE_BASE_PATH")?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: DEFAULT_CONSOLE_BASE_PATH,
                consoleProfile = ConsoleProfile.parse(text("console-profile", "consoleProfile", envName = "FLASH_CONSOLE_PROFILE")),
                turnProvider = text("turn-provider", "turnProvider", envName = "FLASH_TURN_PROVIDER")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
                cfTurnKeyIdFile = text("cf-turn-key-id-file", "cfTurnKeyIdFile", envName = "FLASH_CF_TURN_KEY_ID_FILE")?.trim(),
                cfTurnApiTokenFile = text("cf-turn-api-token-file", "cfTurnApiTokenFile", envName = "FLASH_CF_TURN_API_TOKEN_FILE")?.trim(),
                cfSfuAppIdFile = text("cf-sfu-app-id-file", "cfSfuAppIdFile", envName = "FLASH_CF_SFU_APP_ID_FILE")?.trim(),
                cfSfuAppSecretFile = text("cf-sfu-app-secret-file", "cfSfuAppSecretFile", envName = "FLASH_CF_SFU_APP_SECRET_FILE")?.trim(),
            )
        }

        /**
         * Resolves the default external URL of this hub in [scheme]: the bind host when it is a real address, else the
         * detected LAN IPv4 (so phones on the same network can reach it), else `localhost`. This is only a guess:
         * production sets FLASH_EXTERNAL_URL to the public https address.
         */
        public fun resolveDefaultExternalUrl(host: String, port: Int, scheme: String = "https"): String {
            if (host != "0.0.0.0" && host != "127.0.0.1" && host != "localhost") {
                return "$scheme://$host:$port"
            }
            val lanIp = detectLanIpv4()
            return if (lanIp != null) "$scheme://$lanIp:$port" else "$scheme://localhost:$port"
        }

        /** Detects the non-loopback IPv4 address for local LAN testing. */
        public fun detectLanIpv4(): String? {
            return runCatching {
                val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return null
                val candidates = mutableListOf<String>()
                for (iface in interfaces) {
                    if (iface.isLoopback || !iface.isUp) continue
                    for (addr in iface.inetAddresses) {
                        if (addr is java.net.Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) return ip
                            candidates.add(ip)
                        }
                    }
                }
                candidates.firstOrNull()
            }.getOrNull()
        }

        /**
         * The setup token of [dataDir]: read from `setup-token.txt` or created there (owner-only permissions). The
         * token is written to that FILE and never to the console or the log: the operator reads the file. A file that
         * can not be created is an error (the hub must not hand out a token nobody can read back).
         */
        public fun generateOrLoadSetupToken(dataDir: String): String {
            val dir = File(dataDir)
            dir.mkdirs()
            val tokenFile = File(dir, SETUP_TOKEN_FILENAME)
            if (tokenFile.isFile) {
                val existing = tokenFile.readText().trim()
                if (existing.length >= MIN_SETUP_TOKEN_CHARS) return existing
            }
            val bytes = ByteArray(24).also(SecureRandom()::nextBytes)
            val generated = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            SecureFiles.writeOwnerOnly(tokenFile.toPath(), generated.encodeToByteArray())
            return generated
        }

        private fun parseCliArgs(args: Array<String>): Map<String, String> {
            val map = mutableMapOf<String, String>()
            var i = 0
            while (i < args.size) {
                val arg = args[i]
                if (arg.startsWith("--")) {
                    val eqIndex = arg.indexOf('=')
                    if (eqIndex != -1) {
                        map[arg.substring(2, eqIndex)] = arg.substring(eqIndex + 1)
                    } else if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                        map[arg.substring(2)] = args[i + 1]
                        i++
                    } else {
                        map[arg.substring(2)] = "true" // a bare flag such as --dev-embedded-root
                    }
                }
                i++
            }
            return map
        }
    }
}

/** The tenant console's profile (MASTER-MULTITENANT-PLAN §10.1). */
enum class ConsoleProfile {
    /** The self-hosted console: username, mandatory authenticator, step-up, approver phone, recovery codes, key screens. */
    FULL,

    /** A master's tenant: email sign-in, optional authenticator, no step-up; mail and authenticator resets come from the master. */
    SIMPLE,
    ;

    /** The value of `data-profile` on the console page. */
    val attribute: String get() = name.lowercase()

    companion object {
        /** `FLASH_CONSOLE_PROFILE`: blank or `full` is FULL. `simple` is refused, because only a master starts a SIMPLE hub. */
        fun parse(raw: String?): ConsoleProfile = when (raw?.trim()?.lowercase()) {
            null, "", "full" -> FULL
            "simple" -> throw IllegalArgumentException(MSG_SIMPLE_NEEDS_MASTER)
            else -> throw IllegalArgumentException("FLASH_CONSOLE_PROFILE must be full, was: '${raw.trim()}'")
        }
    }
}

internal const val MSG_SIMPLE_NEEDS_MASTER: String =
    "FLASH_CONSOLE_PROFILE=simple needs a master: only a hub a master runs has the simple console"
