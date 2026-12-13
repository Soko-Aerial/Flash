package com.transfer.flash.server.calls

import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.security.SecretFileException
import com.transfer.flash.server.security.SecureFiles
import org.slf4j.LoggerFactory
import java.nio.file.Paths

/** Builds a standalone hub's TURN provider from its configuration (INTERNET-CALLS-CLOUDFLARE-PLAN §4.2). */
public object TurnProviders {
    private val log = LoggerFactory.getLogger(TurnProviders::class.java)

    /**
     * The provider [config] asks for, or null when TURN is off:
     * - `coturn`: [CoturnProvider] (null when the URLs or the secret are missing, as before C1);
     * - `cloudflare`: a [CloudflareTurnProvider] behind a [CachedTurnProvider]. Both secret files are read once, now, through
     *   [SecureFiles.readSecretFile] (a file others can read is restricted first). The log shows the key id's first 6 characters.
     * - `none`: null.
     *
     * Throws [SecretFileException] naming the variable when a file is missing, empty or cannot be made private, and
     * [IllegalArgumentException] when its content cannot be a key id or a token. The caller turns both into a startup refusal.
     */
    public fun standalone(config: ServerConfig, api: CloudflareApi = CloudflareApi(), clockMs: () -> Long = System::currentTimeMillis): TurnCredentialProvider? =
        when (config.effectiveTurnProvider) {
            ServerConfig.TURN_COTURN -> CoturnProvider.orNull(config.turnUrls, config.turnSharedSecret, clockMs)
            ServerConfig.TURN_CLOUDFLARE -> cloudflare(config, api, clockMs)
            else -> null
        }

    private fun cloudflare(config: ServerConfig, api: CloudflareApi, clockMs: () -> Long): TurnCredentialProvider {
        val keyId = SecureFiles.readSecretFile(Paths.get(requireNotNull(config.cfTurnKeyIdFile)), KEY_ID_ENV)
        val token = SecureFiles.readSecretFile(Paths.get(requireNotNull(config.cfTurnApiTokenFile)), TOKEN_ENV)
        require(CloudflareApi.isSafeId(keyId)) { "$KEY_ID_ENV does not hold a TURN key id (letters, digits, '-' or '_', up to 64)" }
        require(CloudflareApi.isSafeToken(token)) { "$TOKEN_ENV does not hold an API token (8 to 512 visible characters, no spaces)" }
        log.info("Calls: TURN from Cloudflare, key {}…, ICE TTL {} s", keyId.take(6), config.callIceTtlSeconds)
        return CachedTurnProvider(CloudflareTurnProvider(keyId, token, api, clockMs), TurnIssueCache(clockMs = clockMs))
    }

    /** The coturn provider of a master's shared settings, the fallback of an organisation with no Cloudflare primary (§4.5). */
    public fun masterFallback(base: ServerConfig, clockMs: () -> Long = System::currentTimeMillis): TurnCredentialProvider? =
        if (base.turnProvider == ServerConfig.TURN_NONE) null else CoturnProvider.orNull(base.turnUrls, base.turnSharedSecret, clockMs)

    public const val KEY_ID_ENV: String = "FLASH_CF_TURN_KEY_ID_FILE"
    public const val TOKEN_ENV: String = "FLASH_CF_TURN_API_TOKEN_FILE"
}
