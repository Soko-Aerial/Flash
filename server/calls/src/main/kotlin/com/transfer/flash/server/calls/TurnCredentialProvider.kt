@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.rest.HubIceServerDto

/**
 * Where a hub gets the TURN part of its ICE configuration (INTERNET-CALLS-CLOUDFLARE-PLAN §4.1, ADR-398). [CallIceService] asks
 * it on every `GET /api/v1/calls/ice-config` and does not know which provider it has: [CoturnProvider] (coturn REST HMAC),
 * a cached [CloudflareTurnProvider] (standalone, `FLASH_TURN_PROVIDER=cloudflare`) or a [PooledTurnProvider] (a master's
 * account pool, §4.5).
 *
 * Public because the runtime and `:server:master` create the providers.
 */
public interface TurnCredentialProvider {
    /**
     * Returns ICE servers valid for at least [ttlSeconds] (a provider may clamp it to its own range), or null when the provider
     * is down: a timeout, a refused request or an answer it could not read. Never throws for those; the caller falls back.
     */
    public suspend fun iceServersFor(deviceId: String, ttlSeconds: Long): TurnIssue?
}

/** [expiresAtMs] is absolute; [CallIceService] returns the *remaining* lifetime, never the original one. */
public data class TurnIssue(val servers: List<HubIceServerDto>, val expiresAtMs: Long)
