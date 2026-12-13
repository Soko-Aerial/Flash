package com.transfer.flash.server.calls

import org.slf4j.LoggerFactory

/**
 * TURN credentials from Cloudflare Realtime (INTERNET-CALLS-CLOUDFLARE-PLAN §4.1 step 3): one `generate-ice-servers` request for
 * the TURN key [keyId] with its API token [keyToken], through [CloudflareApi]. The device id is never sent to Cloudflare.
 *
 * Not cached by itself: wrap it in [CachedTurnProvider] (standalone) or use it through [PooledTurnProvider] (master), because
 * every call is an API request. The TTL is clamped to [MIN_TTL_SECONDS]..[MAX_TTL_SECONDS] (§4.1 step 4; Cloudflare documents no
 * bound, so the range is ours). A non-2xx answer or one that cannot be read returns null; the probe line has the status, never
 * the body.
 */
public class CloudflareTurnProvider(
    private val keyId: String,
    private val keyToken: String,
    private val api: CloudflareApi,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : TurnCredentialProvider {

    override suspend fun iceServersFor(deviceId: String, ttlSeconds: Long): TurnIssue? {
        val ttl = ttlSeconds.coerceIn(MIN_TTL_SECONDS, MAX_TTL_SECONDS)
        val requestedAtMs = clockMs()
        val answer = api.generateIceServers(keyId, keyToken, ttl)
        if (!answer.ok) return null
        val parsed = CloudflareJson.parseIceServers(answer.body)
        if (parsed == null) {
            log.warn("cf.api op=turn status={} parse=failed key={}", answer.status, keyId.take(6))
            return null
        }
        if (parsed.dropped > 0) log.warn("cf.api op=turn drop={} key={}", parsed.dropped, keyId.take(6))
        if (parsed.servers.isEmpty()) {
            log.warn("cf.api op=turn status={} parse=empty key={}", answer.status, keyId.take(6))
            return null
        }
        // Measured from before the request: the issue is never believed to live longer than Cloudflare made it.
        return TurnIssue(parsed.servers, requestedAtMs + ttl * 1000L)
    }

    override fun toString(): String = "CloudflareTurnProvider(key=${keyId.take(6)}…)"

    public companion object {
        public const val MIN_TTL_SECONDS: Long = 600L
        public const val MAX_TTL_SECONDS: Long = 86_400L
        private val log = LoggerFactory.getLogger(CloudflareTurnProvider::class.java)
    }
}
