package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.IceServer
import com.transfer.flash.core.common.perf.FlashPerformanceMode

/**
 * How many ICE candidates a call gathers ahead of time (`RtcConfiguration.iceCandidatePoolSize`).
 *
 * ## Why a pool at all, and why it is not always on
 *
 * A non-zero pool makes the browser/PC gather host, srflx and relay candidates as soon as the
 * configuration is applied instead of waiting for the first `setLocalDescription`, which removes
 * most of the STUN/TURN round trip from the time-to-media of a call. That is worth paying for on a
 * relayed call, where the offer → answer → connectivity-check sequence already waits on a TURN
 * allocation. It is *not* worth paying for on a direct path:
 *
 * - A LAN call has no STUN/TURN exchange to hide — connectivity checks start against host
 *   candidates that are already local.
 * - Every pooled relay allocation is a TURN binding held open against the organisation hub's
 *   quota and the handset's radio, and it is gathered again on every refreshed credential.
 * - A group call opens one `PeerConnection` per leg, so the cost multiplies by the number of peers.
 *
 * ## Why low-power wins over everything
 *
 * On a constrained device the pool is pure background work on the same cores that capture and
 * encode the call (see [FlashPerformanceMode]). A call that takes 200 ms longer to connect is a
 * better outcome there than one that starts dropping audio because candidate gathering competes
 * with the encoder, so the [LOW] and [ULTRA_LOW] tiers never pre-gather.
 *
 * The value is only a *hint*: WebRTC must not change it after `setLocalDescription`, so a session
 * latches the value it started with and re-applies it to every refreshed configuration
 * ([FlashCallSession] and [FlashGroupCallSession] do the latching).
 */
public object CallIcePolicy {

    /** Pre-gather nothing. Used for LAN/direct calls and on constrained hardware. */
    public const val NO_PREFETCH: Int = 0

    /** The value for a direct route: no STUN/TURN round trip exists to hide. */
    public const val DIRECT_ROUTE: Int = 0

    /** Per relay leg: enough pre-gathered candidates to hide one TURN allocation round trip. */
    public const val RELAY_ROUTE: Int = 2

    /** The ceiling: more pre-gathered candidates than this are wasted work on a phone. */
    public const val MAX_POOL: Int = 4

    /**
     * The `iceCandidatePoolSize` a leg should start with.
     *
     * @param lowPower the device tier forbids background pre-gathering ([isLowPower]).
     * @param lanOnly the leg has no relay servers (direct/LAN path).
     * @param groupLegs how many peer connections the call opens; a group call gathers per leg, so
     *   two or more legs already hit [MAX_POOL].
     */
    public fun iceCandidatePoolSizeFor(
        lowPower: Boolean,
        lanOnly: Boolean,
        groupLegs: Int = 1,
    ): Int {
        // Low power first: it is the one input that must never be overridden by a relay route.
        if (lowPower) return NO_PREFETCH
        if (lanOnly) return DIRECT_ROUTE
        return (RELAY_ROUTE * maxOf(1, groupLegs)).coerceAtMost(MAX_POOL)
    }

    /**
     * Whether [iceServers] contains a TURN relay, the only candidate type that hides this device's
     * address from the peer. A `stun:`-only list cannot.
     *
     * This — not the ICE transport policy — is what "LAN only" means for [iceCandidatePoolSizeFor]:
     * a normal off-LAN call runs `DIRECT_PREFERRED_RELAY_FALLBACK` with `IceTransportPolicy.All` and
     * still has a TURN allocation to hide, while a STUN-only route has nothing to pre-gather for.
     */
    public fun hasRelayServer(iceServers: List<IceServer>): Boolean = iceServers.any { server ->
        server.urls.any { url ->
            url.startsWith("turn:", ignoreCase = true) || url.startsWith("turns:", ignoreCase = true)
        }
    }

    /**
     * The pool for a resolved leg, derived from the servers it actually gathered against.
     *
     * Desktop's `webrtc-java` 0.19 has no `iceCandidatePoolSize` field, so the value is honoured on
     * Android only; the coordinator still computes it uniformly so both hosts agree on the policy.
     */
    public fun poolForRoute(
        lowPower: Boolean,
        iceServers: List<IceServer>,
        groupLegs: Int = 1,
    ): Int = iceCandidatePoolSizeFor(
        lowPower = lowPower,
        lanOnly = !hasRelayServer(iceServers),
        groupLegs = groupLegs,
    )

    /** Whether this tier is too constrained to spend cores on pre-gathering ICE candidates. */
    public fun isLowPower(mode: FlashPerformanceMode): Boolean =
        mode == FlashPerformanceMode.LOW || mode == FlashPerformanceMode.ULTRA_LOW
}
