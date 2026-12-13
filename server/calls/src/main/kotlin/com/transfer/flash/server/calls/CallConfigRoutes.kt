@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto
import com.transfer.flash.core.hubprotocol.rest.HubIceServerDto
import com.transfer.flash.server.auth.RevocationService
import com.transfer.flash.server.http.HubPrincipalResolver
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.http.requirePrincipal
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import org.slf4j.LoggerFactory

/**
 * HR9 + Stream C (INTERNET-CALLS-CLOUDFLARE-PLAN §4.1, ADR-398): the ICE configuration of `GET /api/v1/calls/ice-config`.
 *
 * The TURN part comes from [provider], whichever it is ([CoturnProvider], a cached [CloudflareTurnProvider], a
 * [PooledTurnProvider]); this class does not know. The output rules:
 * - [isSupported] is unchanged: STUN or a provider, and a provider under `RELAY_ONLY`;
 * - STUN is listed first, except under `RELAY_ONLY`, where every URL that is not `turn:` or `turns:` is removed, the
 *   provider's own `stun:` entries included;
 * - [HubIceConfigDto.ttlSeconds] is the issue's *remaining* lifetime, so a client handed a cached issue renews at 75 % of what
 *   is really left;
 * - when the provider returns null: STUN only (logged `cf.api op=turn fallback=stun`), or `offLanCallingSupported = false`
 *   without STUN or under `RELAY_ONLY`, so the app shows "internet calls unavailable" instead of a call that cannot connect.
 *
 * LAN calls never ask for this configuration, so they never reach a provider (CFTURN-05).
 */
public class CallIceService(
    stunUrls: List<String> = emptyList(),
    private val provider: TurnCredentialProvider? = null,
    private val ttlSeconds: Long = 3600L,
    private val mediaPolicy: String = DEFAULT_MEDIA_POLICY,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val sfuSupported: Boolean = false,
) {
    private val sanitizedStunUrls = stunUrls.map { it.trim() }.filter { it.isNotEmpty() }
    private val hasTurn = provider != null
    private val hasStun = sanitizedStunUrls.isNotEmpty()
    private val relayOnly = mediaPolicy == RELAY_ONLY

    public val isSupported: Boolean
        get() = (hasTurn || hasStun) && (!relayOnly || hasTurn)

    public suspend fun configFor(deviceId: String): HubIceConfigDto {
        if (!isSupported || deviceId.isBlank()) return unavailable()
        val safeTtl = ttlSeconds.coerceIn(MIN_TTL_SECONDS, MAX_TTL_SECONDS)
        val stun = if (hasStun && !relayOnly) listOf(HubIceServerDto(urls = sanitizedStunUrls)) else emptyList()
        val turn = provider ?: return HubIceConfigDto(
            offLanCallingSupported = stun.isNotEmpty(),
            mediaPolicy = mediaPolicy,
            ttlSeconds = safeTtl,
            iceServers = stun,
            sfuSupported = sfuSupported && stun.isNotEmpty(),
        )
        val issue = turn.iceServersFor(deviceId, safeTtl)
        val remaining = issue?.let { (it.expiresAtMs - clockMs()) / 1000L } ?: 0L
        val servers = if (issue == null || remaining <= 0L) emptyList() else if (relayOnly) relayOnlyServers(issue.servers) else issue.servers
        if (servers.isEmpty()) {
            if (stun.isEmpty()) return unavailable()
            log.warn("cf.api op=turn fallback=stun")
            return HubIceConfigDto(
                offLanCallingSupported = true,
                mediaPolicy = mediaPolicy,
                ttlSeconds = safeTtl,
                iceServers = stun,
                sfuSupported = sfuSupported,
            )
        }
        return HubIceConfigDto(
            offLanCallingSupported = true,
            mediaPolicy = mediaPolicy,
            ttlSeconds = remaining,
            iceServers = stun + servers,
            sfuSupported = sfuSupported,
        )
    }

    private fun unavailable() = HubIceConfigDto(
        offLanCallingSupported = false,
        mediaPolicy = mediaPolicy,
        ttlSeconds = 0L,
        iceServers = emptyList(),
    )

    public companion object {
        public const val DEFAULT_MEDIA_POLICY: String = "DIRECT_PREFERRED_RELAY_FALLBACK"
        public const val RELAY_ONLY: String = "RELAY_ONLY"
        private const val MIN_TTL_SECONDS: Long = 60L
        private const val MAX_TTL_SECONDS: Long = 86_400L
        private val log = LoggerFactory.getLogger(CallIceService::class.java)

        /** Today's coturn settings as a service: the legacy route of `FlashServerEngine` and tests. */
        public fun coturn(
            stunUrls: List<String> = emptyList(),
            turnUrls: List<String> = emptyList(),
            turnSharedSecret: String? = null,
            ttlSeconds: Long = 3600L,
            mediaPolicy: String = DEFAULT_MEDIA_POLICY,
            clockMs: () -> Long = System::currentTimeMillis,
        ): CallIceService = CallIceService(stunUrls, CoturnProvider.orNull(turnUrls, turnSharedSecret, clockMs), ttlSeconds, mediaPolicy, clockMs)

        public fun hmacSha1Base64(secret: String, data: String): String = CoturnProvider.hmacSha1Base64(secret, data)

        /** Only `turn:` and `turns:` URLs; an entry left with none is dropped. */
        internal fun relayOnlyServers(servers: List<HubIceServerDto>): List<HubIceServerDto> = servers.mapNotNull { s ->
            val urls = s.urls.filter { it.startsWith("turn:", ignoreCase = true) || it.startsWith("turns:", ignoreCase = true) }
            if (urls.isEmpty()) null else s.copy(urls = urls)
        }
    }
}

fun Route.callConfigRoutes(
    iceService: CallIceService,
    principalResolver: HubPrincipalResolver,
    revocations: RevocationService = RevocationService.None,
    limits: HubRateLimits = HubRateLimits(),
) {
    get(HubContract.PATH_CALL_ICE) {
        val principal = call.requirePrincipal(principalResolver) ?: return@get
        if (revocations.isRevoked(principal.certSerial, principal.deviceId)) {
            call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_REVOKED, "Device certificate has been revoked")
            return@get
        }
        // Its own bucket (§4.3): every cache miss can cost a Cloudflare request, so it no longer shares directorySync's budget.
        if (!limits.callIce.tryAcquire(principal.deviceId)) {
            val retryAfter = limits.callIce.retryAfterSeconds(principal.deviceId)
            call.response.header(HttpHeaders.RetryAfter, retryAfter.toString())
            call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many ICE config requests")
            return@get
        }
        call.respondJson(iceService.configFor(principal.deviceId))
    }
}
