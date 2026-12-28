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
 * ## Why a group leg gets a *smaller* pool than a 1:1 call (ADR-381)
 *
 * Every connection runs `BundlePolicy.MaxBundle` + `RtcpMuxPolicy.Require`, so a connection uses
 * exactly one ICE transport. The pool holds pre-gathered port-allocator sessions: the transport takes
 * one when it starts gathering, and an ICE restart takes the next one if any is left. A 1:1 relayed
 * call therefore keeps [RELAY_ROUTE] = 2 (the initial transport plus one ICE restart, the renewal
 * path of ADR-373). A group leg keeps [GROUP_LEG_ROUTE] = 1: N legs already hold N TURN allocations,
 * and a second pooled set per leg would double the hub's TURN quota for a restart that a group leg
 * can simply gather fresh. The old rule (2 × legs, capped at 4 *per leg*) did the opposite — it made
 * a five-person call hold up to 16 pooled allocations of which at most 4 were ever used.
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

    /**
     * Per leg of a group call (two or more legs): the initial transport only. See the class KDoc —
     * with MaxBundle a leg uses one transport, and a restart on one leg of many can gather fresh.
     */
    public const val GROUP_LEG_ROUTE: Int = 1

    /** The ceiling: more pre-gathered candidates than this are wasted work on a phone. */
    public const val MAX_POOL: Int = 4

    /**
     * The `iceCandidatePoolSize` a leg should start with.
     *
     * @param lowPower the device tier forbids background pre-gathering ([isLowPower]).
     * @param lanOnly the leg has no relay servers (direct/LAN path).
     * @param groupLegs how many peer connections the call opens. Each leg has its own pool, so two
     *   or more legs each get [GROUP_LEG_ROUTE] — the total pre-gathered work grows with the group,
     *   the per-leg pool does not.
     */
    public fun iceCandidatePoolSizeFor(
        lowPower: Boolean,
        lanOnly: Boolean,
        groupLegs: Int = 1,
    ): Int {
        // Low power first: it is the one input that must never be overridden by a relay route.
        if (lowPower) return NO_PREFETCH
        if (lanOnly) return DIRECT_ROUTE
        val pool = if (groupLegs >= 2) GROUP_LEG_ROUTE else RELAY_ROUTE
        return pool.coerceAtMost(MAX_POOL)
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
     * Both backends honour it (desktop `webrtc-java` 1.0.2 has `iceCandidatePoolSize`). JSEP forbids changing the pool
     * after `setLocalDescription`, so a connection keeps the value it was created with for its whole life on every
     * platform, ICE restarts and TURN renewals included (CALL-03, CALL-13).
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
