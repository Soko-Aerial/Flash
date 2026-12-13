package com.transfer.flash.server.calls

import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.security.SecureFiles
import org.slf4j.LoggerFactory
import java.nio.file.Paths

/**
 * Loads Cloudflare Realtime SFU credentials from server-only secret files (Stream C Phase C3, ADR-398).
 * Never logs the app secret or full app id (first 6 characters only).
 */
public object SfuProviders {
    private val log = LoggerFactory.getLogger(SfuProviders::class.java)

    public const val APP_ID_ENV: String = "FLASH_CF_SFU_APP_ID_FILE"
    public const val APP_SECRET_ENV: String = "FLASH_CF_SFU_APP_SECRET_FILE"

    /**
     * Returns a [CloudflareSfuBackend] when both SFU secret files are configured, or `null` when SFU is off.
     * Throws on unreadable/insecure files or malformed credentials so startup fails loudly.
     */
    public fun standalone(config: ServerConfig, api: CloudflareApi = CloudflareApi()): SfuBackend? {
        val idPath = config.cfSfuAppIdFile?.takeIf { it.isNotBlank() } ?: return null
        val secretPath = config.cfSfuAppSecretFile?.takeIf { it.isNotBlank() } ?: return null
        val appId = SecureFiles.readSecretFile(Paths.get(idPath), APP_ID_ENV)
        val appSecret = SecureFiles.readSecretFile(Paths.get(secretPath), APP_SECRET_ENV)
        require(CloudflareApi.isSafeId(appId)) { "$APP_ID_ENV does not hold a valid SFU app id (letters, digits, '-' or '_', up to 64)" }
        require(CloudflareApi.isSafeToken(appSecret)) { "$APP_SECRET_ENV does not hold a valid SFU app secret (8 to 512 visible ASCII characters)" }
        log.info("Calls: SFU from Cloudflare, app {}…", appId.take(6))
        return CloudflareSfuBackend(appId, appSecret, api)
    }
}
