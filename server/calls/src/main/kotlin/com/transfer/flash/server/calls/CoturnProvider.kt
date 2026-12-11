@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.rest.HubIceServerDto
import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * HR9: short-lived, device-scoped coturn REST credentials (`--use-auth-secret`):
 * `username = "<expiryEpochSeconds>:<deviceId>"`, `credential = base64(HMAC-SHA1(secret, username))`.
 *
 * Moved out of [CallIceService] without changing a byte of its output (INTERNET-CALLS-CLOUDFLARE-PLAN §4.1 step 2; the golden
 * test `CoturnProviderGoldenTest` pins both values). Local and free, so it is never cached. [TurnIssue.expiresAtMs] is
 * `now + ttl`, so the hub returns exactly the TTL it was given, as before the move.
 */
public class CoturnProvider(
    turnUrls: List<String>,
    private val sharedSecret: String,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : TurnCredentialProvider {
    private val urls: List<String> = turnUrls.map { it.trim() }.filter { it.isNotEmpty() }

    init {
        require(urls.isNotEmpty()) { "coturn needs at least one TURN URL" }
        require(sharedSecret.isNotBlank()) { "coturn needs its shared secret" }
    }

    override suspend fun iceServersFor(deviceId: String, ttlSeconds: Long): TurnIssue {
        val nowMs = clockMs()
        val expirySeconds = (nowMs / 1000L) + ttlSeconds
        val username = "$expirySeconds:$deviceId"
        val credential = hmacSha1Base64(sharedSecret, username)
        return TurnIssue(listOf(HubIceServerDto(urls = urls, username = username, credential = credential)), nowMs + ttlSeconds * 1000L)
    }

    public companion object {
        /** The provider for these settings, or null when TURN is not configured (no URL or no secret): today's rule. */
        public fun orNull(turnUrls: List<String>, sharedSecret: String?, clockMs: () -> Long = System::currentTimeMillis): CoturnProvider? {
            val urls = turnUrls.map { it.trim() }.filter { it.isNotEmpty() }
            if (urls.isEmpty() || sharedSecret.isNullOrBlank()) return null
            return CoturnProvider(urls, sharedSecret, clockMs)
        }

        public fun hmacSha1Base64(secret: String, data: String): String {
            val mac = Mac.getInstance("HmacSHA1")
            mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA1"))
            val raw = mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
            return Base64.getEncoder().encodeToString(raw)
        }
    }
}
