package com.transfer.flash.core.calling

/**
 * The hub's call ICE configuration as the call resolver needs it, independent of the hub DTO.
 *
 * Hosts map `HubIceConfigDto` into this so the per-peer resolution rule ([resolvePeerCallIce]) lives
 * once in `core:calling` and is unit-tested, instead of being copied into the Android holder and the
 * Desktop engine where the two copies drifted.
 */
public data class HubCallIceSnapshot(
    public val offLanCallingSupported: Boolean,
    public val mediaPolicy: String?,
    public val iceServers: List<CallIceServerSpec>,
    public val ttlSeconds: Long?,
)

/**
 * Resolves the ICE configuration for one peer leg on a host (ADR-373 + ADR-381).
 *
 * @param userRelayOnly Settings → Calling → "Calls only through a relay". **Null means the host has
 *   not loaded the persisted value yet** (a background-booted process before the settings store
 *   answered). Null fails closed: it is treated as "on", so a call resolved in that window can only
 *   ever be relayed or refused — it never offers a host/srflx candidate the user may have forbidden.
 * @param hasLanSession a live, authenticated WS session to the peer exists.
 * @param discoveredOnLan discovery currently sees the peer on the local network (no session yet).
 * @param cachedConfig the cached hub ICE config (no I/O).
 * @param freshConfig a hub ICE config refreshed when stale (network I/O; only called when it can
 *   change the answer).
 */
public suspend fun resolvePeerCallIce(
    userRelayOnly: Boolean?,
    isRevoked: Boolean,
    isEnrolled: Boolean,
    hasLanSession: Boolean,
    discoveredOnLan: Boolean,
    isHubConnected: Boolean,
    peerSupportsOffLanCalling: Boolean,
    cachedConfig: () -> HubCallIceSnapshot?,
    freshConfig: suspend () -> HubCallIceSnapshot?,
): CallIceResolution {
    if (isRevoked) {
        return CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.PEER_REVOKED)
    }
    val relayOnly = userRelayOnly ?: true
    // A device with no hub can still only call directly; an enrolled device is direct only while it
    // holds a session to the peer.
    val directLan = hasLanSession || !isEnrolled
    // Only fetch when the answer can change: a direct LAN call that is not forced through the relay
    // reads the cached config, so an unreachable hub cannot stall an ordinary LAN call on I/O.
    val cfg = when {
        !isEnrolled -> null
        directLan && !relayOnly -> cachedConfig()
        else -> freshConfig() ?: cachedConfig()
    }
    val caps = CallRouteCapabilities(
        isDirectLanReachable = directLan,
        isHubConnected = isHubConnected,
        hubSupportsOffLanCalling = cfg?.offLanCallingSupported == true,
        peerSupportsOffLanCalling = peerSupportsOffLanCalling,
        isPeerRevoked = false,
        mediaPolicy = parseCallMediaPathPolicy(cfg?.mediaPolicy),
        iceServers = cfg?.iceServers.orEmpty(),
        userRelayOnly = relayOnly,
    )
    val resolved = caps.resolveCallIce(ttlSeconds = cfg?.ttlSeconds)
    // "Discovered on LAN ⇒ dial on demand": the host dials the peer before the invite is sent, so the
    // call's signalling rides the LAN session and needs no hub. Under relay-only this rescue is still
    // safe — CallRouteCapabilities.resolveCallIce with userRelayOnly returns IceTransportPolicy.Relay or
    // a refusal, never a direct path — so it is allowed (ADR-381): refusing a LAN peer that a TURN
    // server could carry was a dead button, not privacy.
    return if (resolved is CallIceResolution.Unavailable && discoveredOnLan) {
        caps.copy(isDirectLanReachable = true).resolveCallIce(ttlSeconds = cfg?.ttlSeconds)
    } else {
        resolved
    }
}
