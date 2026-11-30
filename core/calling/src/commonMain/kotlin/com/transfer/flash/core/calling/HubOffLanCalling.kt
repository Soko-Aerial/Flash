package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.BundlePolicy
import com.shepeliev.webrtckmp.IceServer
import com.shepeliev.webrtckmp.IceTransportPolicy
import com.shepeliev.webrtckmp.RtcConfiguration
import com.shepeliev.webrtckmp.RtcpMuxPolicy
import com.transfer.flash.core.common.time.SystemTimeSource

/**
 * Policy governing how an off-LAN Hub-signaled call constructs its WebRTC ICE transport.
 */
public enum class CallMediaPathPolicy {
    /** Allow host/srflx candidates without relay servers (LAN or direct reflexive connectivity only). */
    DIRECT_ONLY,

    /** Prefer direct/reflexive connectivity and fall back to TURN relay when symmetric NAT blocks direct media. */
    DIRECT_PREFERRED_RELAY_FALLBACK,

    /** Force WebRTC ICE transport exclusively through configured TURN relays (`IceTransportPolicy.Relay`). */
    RELAY_ONLY,
}

/**
 * Parses a Hub wire policy string into [CallMediaPathPolicy], defaulting safely to
 * [CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK] for unknown/omitted values.
 */
public fun parseCallMediaPathPolicy(raw: String?): CallMediaPathPolicy = when (raw?.trim()?.uppercase()) {
    "DIRECT_ONLY" -> CallMediaPathPolicy.DIRECT_ONLY
    "RELAY_ONLY" -> CallMediaPathPolicy.RELAY_ONLY
    else -> CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK
}

/**
 * Outcome of resolving ICE transport settings for a specific peer leg.
 */
public sealed interface CallIceResolution {
    public data class Ready(
        public val rtcConfiguration: RtcConfiguration,
        public val isOffLan: Boolean,
        public val mediaPolicy: CallMediaPathPolicy,
        public val ttlSeconds: Long? = null,
    ) : CallIceResolution {
        public val iceServers: List<IceServer> get() = rtcConfiguration.iceServers
        public val iceTransportPolicy: IceTransportPolicy get() = rtcConfiguration.iceTransportPolicy
    }

    public data class Unavailable(
        public val reason: OffLanCallEligibility.Unavailable.Reason,
    ) : CallIceResolution
}

/**
 * Client-side ICE server descriptor decoded from Hub `/api/v1/calls/ice-config` or test configuration.
 */
public data class CallIceServerSpec(
    public val urls: List<String>,
    public val username: String = "",
    public val credential: String = "",
) {
    init {
        require(urls.isNotEmpty() && urls.all { it.isNotBlank() }) {
            "CallIceServerSpec requires at least one non-blank URL"
        }
    }

    public fun toWebRtcIceServer(): IceServer = IceServer(
        urls = urls,
        username = username,
        password = credential,
    )
}

/**
 * Result of checking whether an off-LAN call action can be offered/started for a peer.
 */
public sealed interface OffLanCallEligibility {
    public data class Supported(
        public val iceServers: List<CallIceServerSpec>,
        public val mediaPolicy: CallMediaPathPolicy,
        public val hasRelayServer: Boolean,
    ) : OffLanCallEligibility

    public data class Unavailable(
        public val reason: Reason,
    ) : OffLanCallEligibility {
        public enum class Reason {
            HUB_DISCONNECTED,
            HUB_CALLING_UNSUPPORTED,
            PEER_NOT_ENROLLED_FOR_HUB,
            PEER_REVOKED,
            NO_COMPATIBLE_ROUTE,
        }
    }
}

/**
 * Whether any of [specs] is a TURN relay (`turn:`/`turns:`), which is the only thing that can hide
 * this device's address from the peer. A `stun:`-only configuration cannot.
 */
public fun hasRelayServer(specs: List<CallIceServerSpec>): Boolean = specs.any { spec ->
    spec.urls.any { url ->
        url.startsWith("turn:", ignoreCase = true) || url.startsWith("turns:", ignoreCase = true)
    }
}

/**
 * The media policy a leg actually runs under.
 *
 * The user's "Calls only through a relay" choice wins **when a relay exists**; otherwise the hub's
 * route policy stands. When no relay exists the user's choice is a refusal, which
 * [CallRouteCapabilities.resolveCallIce] enforces — this helper only decides which policy wins, and
 * it never invents a relay that is not configured.
 */
public fun effectiveMediaPolicy(
    userRelayOnly: Boolean,
    relayAvailable: Boolean,
    routePolicy: CallMediaPathPolicy,
): CallMediaPathPolicy = if (userRelayOnly && relayAvailable) {
    CallMediaPathPolicy.RELAY_ONLY
} else {
    routePolicy
}

/**
 * Snapshot of Hub and peer state needed to decide whether off-LAN calling is usable and truthful to surface in UI.
 */
public data class CallRouteCapabilities(
    public val isDirectLanReachable: Boolean,
    public val isHubConnected: Boolean,
    public val hubSupportsOffLanCalling: Boolean,
    public val peerSupportsOffLanCalling: Boolean,
    public val isPeerRevoked: Boolean,
    public val mediaPolicy: CallMediaPathPolicy = CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK,
    public val iceServers: List<CallIceServerSpec> = emptyList(),
    /**
     * Settings → Calling → "Calls only through a relay": the user's own privacy choice.
     *
     * Deliberately separate from [mediaPolicy], which is the *hub route's* policy. The two are not
     * interchangeable: a peer that is reachable on the LAN still calls direct under a hub
     * `RELAY_ONLY` policy, because that policy describes the route the hub picked. Only this flag
     * makes a direct path unacceptable.
     */
    public val userRelayOnly: Boolean = false,
) {
    public fun evaluateOffLanEligibility(): OffLanCallEligibility {
        if (isPeerRevoked) {
            return OffLanCallEligibility.Unavailable(OffLanCallEligibility.Unavailable.Reason.PEER_REVOKED)
        }
        // The user's privacy switch is checked before any hub question: with no TURN server there is
        // no path that hides this device's address, so an off-LAN signal must not leave the device at
        // all (a STUN-only candidate exposes it).
        if (userRelayOnly && !hasRelayServer(iceServers)) {
            return OffLanCallEligibility.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE)
        }
        if (!isHubConnected) {
            return OffLanCallEligibility.Unavailable(OffLanCallEligibility.Unavailable.Reason.HUB_DISCONNECTED)
        }
        if (!hubSupportsOffLanCalling) {
            return OffLanCallEligibility.Unavailable(OffLanCallEligibility.Unavailable.Reason.HUB_CALLING_UNSUPPORTED)
        }
        if (!peerSupportsOffLanCalling) {
            return OffLanCallEligibility.Unavailable(OffLanCallEligibility.Unavailable.Reason.PEER_NOT_ENROLLED_FOR_HUB)
        }
        val hasRelay = hasRelayServer(iceServers)
        if (mediaPolicy == CallMediaPathPolicy.RELAY_ONLY && !hasRelay) {
            return OffLanCallEligibility.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE)
        }
        if (iceServers.isEmpty()) {
            return OffLanCallEligibility.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE)
        }
        return OffLanCallEligibility.Supported(
            iceServers = iceServers,
            mediaPolicy = mediaPolicy,
            hasRelayServer = hasRelay,
        )
    }

    /**
     * Call buttons remain visible whenever direct LAN calling works OR off-LAN calling is genuinely supported
     * and neither party is revoked.
     *
     * A forced-relay call with no TURN server is the one case where neither holds: the call would be
     * refused by [resolveCallIce], so offering the button would be a dead tap.
     */
    public fun shouldShowCallActions(): Boolean {
        if (isPeerRevoked) return false
        if (userRelayOnly && !hasRelayServer(iceServers)) return false
        return isDirectLanReachable || evaluateOffLanEligibility() is OffLanCallEligibility.Supported
    }

    public fun toRtcConfiguration(iceCandidatePoolSize: Int = 1): RtcConfiguration {
        val poolSize = iceCandidatePoolSize.coerceIn(0, CallIcePolicy.MAX_POOL)
        val iceTransportPolicy = when (mediaPolicy) {
            CallMediaPathPolicy.RELAY_ONLY -> IceTransportPolicy.Relay
            CallMediaPathPolicy.DIRECT_ONLY,
            CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK -> IceTransportPolicy.All
        }
        return RtcConfiguration(
            bundlePolicy = BundlePolicy.MaxBundle,
            rtcpMuxPolicy = RtcpMuxPolicy.Require,
            iceTransportPolicy = iceTransportPolicy,
            iceServers = iceServers.map(CallIceServerSpec::toWebRtcIceServer),
            iceCandidatePoolSize = poolSize,
        )
    }

    /**
     * Resolves the WebRTC ICE configuration for a specific peer leg:
     * - Revoked peers are refused unconditionally.
     * - A forced relay ([userRelayOnly]) refuses when no TURN server is configured, and otherwise
     *   forces `IceTransportPolicy.Relay` regardless of how reachable the peer is on the LAN.
     * - Direct LAN peers use host/all-interface ICE without forcing Hub relay policy.
     * - Off-LAN peers require [evaluateOffLanEligibility] to pass so invalid/unconfigured
     *   configs (e.g. `RELAY_ONLY` without TURN) never fall back silently to broken ICE.
     *
     * The forced-relay case goes through [evaluateOffLanEligibility] only when the peer is **not**
     * reachable on the LAN: a hub that cannot carry the route (disconnected, no off-LAN support, an
     * unenrolled peer) means the relayed path cannot be signalled either, so the call is refused
     * rather than attempted. A LAN peer keeps the user's forced relay (the media is relayed even
     * though a direct path exists), because the hub's route policy says nothing about it.
     */
    public fun resolveCallIce(
        ttlSeconds: Long? = null,
        iceCandidatePoolSize: Int = 1,
    ): CallIceResolution {
        // A public knob: never let a caller ask for an absurd pool (it only opens sockets).
        val poolSize = iceCandidatePoolSize.coerceIn(0, CallIcePolicy.MAX_POOL)
        if (isPeerRevoked) {
            return CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.PEER_REVOKED)
        }
        val relayAvailable = hasRelayServer(iceServers)
        val policy = effectiveMediaPolicy(userRelayOnly, relayAvailable, mediaPolicy)
        if (userRelayOnly) {
            // Refuse, don't leak: without a TURN relay there is no path that hides this device's
            // address, and falling back to a direct candidate is exactly what the switch forbids.
            if (!relayAvailable) {
                return CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE)
            }
            // A relayed off-LAN call still needs the hub to carry its signalling and the peer to be
            // enrolled: without them the forced-relay path cannot be established, and returning
            // Ready here would produce a call that never connects.
            if (!isDirectLanReachable) {
                when (val eligibility = evaluateOffLanEligibility()) {
                    is OffLanCallEligibility.Unavailable ->
                        return CallIceResolution.Unavailable(eligibility.reason)
                    is OffLanCallEligibility.Supported -> Unit
                }
            }
            return CallIceResolution.Ready(
                rtcConfiguration = RtcConfiguration(
                    bundlePolicy = BundlePolicy.MaxBundle,
                    rtcpMuxPolicy = RtcpMuxPolicy.Require,
                    iceTransportPolicy = IceTransportPolicy.Relay,
                    iceServers = iceServers.map(CallIceServerSpec::toWebRtcIceServer),
                    iceCandidatePoolSize = poolSize,
                ),
                // Still true when the peer happens to be on the LAN: the media is relayed, even
                // though a direct path exists.
                isOffLan = !isDirectLanReachable,
                mediaPolicy = policy, // RELAY_ONLY — the user's choice wins over the route policy
                ttlSeconds = ttlSeconds,
            )
        }
        if (isDirectLanReachable) {
            // A hub policy of RELAY_ONLY says nothing about a peer we can reach directly, so a LAN
            // peer keeps `All` with no servers (route policy ≠ user policy).
            return CallIceResolution.Ready(
                rtcConfiguration = RtcConfiguration(
                    bundlePolicy = BundlePolicy.MaxBundle,
                    rtcpMuxPolicy = RtcpMuxPolicy.Require,
                    iceTransportPolicy = IceTransportPolicy.All,
                    iceServers = emptyList(),
                    iceCandidatePoolSize = poolSize,
                ),
                isOffLan = false,
                mediaPolicy = CallMediaPathPolicy.DIRECT_ONLY,
                ttlSeconds = null,
            )
        }
        return when (val eligibility = evaluateOffLanEligibility()) {
            is OffLanCallEligibility.Supported -> CallIceResolution.Ready(
                rtcConfiguration = toRtcConfiguration(iceCandidatePoolSize),
                isOffLan = true,
                mediaPolicy = eligibility.mediaPolicy,
                ttlSeconds = ttlSeconds,
            )
            is OffLanCallEligibility.Unavailable -> CallIceResolution.Unavailable(eligibility.reason)
        }
    }
}

/**
 * Validated inbound off-LAN call signal metadata checked before mutating coordinator/session state.
 */
public data class InboundOffLanCallSignal(
    public val signalId: String,
    public val callId: String,
    public val fromPeerId: String,
    public val seq: Long,
    public val issuedAtMs: Long,
    public val ttlMs: Long,
    public val payloadText: String,
    public val senderCapabilities: Set<String> = emptySet(),
)

/**
 * Verdict from [OffLanCallSignalGuard.validateInbound].
 */
public sealed interface OffLanSignalVerdict {
    public data object Accepted : OffLanSignalVerdict
    public data class Rejected(public val reason: RejectionReason) : OffLanSignalVerdict {
        public enum class RejectionReason {
            REVOKED_PEER,
            EXPIRED_TTL,
            CLOCK_SKEW,
            REPLAYED_SIGNAL_ID,
            STALE_SEQUENCE,
            TERMINAL_CALL,
            EMPTY_PAYLOAD,
            REPLAY_WINDOW_FULL,
        }
    }
}

/**
 * Serializes replay and sequence checks across relay, revocation and call-end callbacks.
 */
public class OffLanCallSignalGuard(
    private val maxFutureSkewMs: Long = DEFAULT_MAX_FUTURE_SKEW_MS,
    private val maxTtlMs: Long = DEFAULT_MAX_TTL_MS,
) {
    private class ReplayState(var expiresAt: Long) {
        val signalIds = HashMap<String, Long>()
        val peerSequences = HashMap<String, Long>()
    }

    private val monitor = PlatformMonitor()
    private val revokedPeers = LinkedHashSet<String>()
    private val replayByCall = HashMap<String, ReplayState>()
    private val terminalCalls = LinkedHashMap<String, Long>()

    public fun markPeerRevoked(peerId: String): Unit = monitor.withLock {
        if (peerId.isBlank()) return@withLock
        revokedPeers.remove(peerId)
        revokedPeers.add(peerId)
        while (revokedPeers.size > MAX_REVOKED_PEERS) {
            val oldest = revokedPeers.firstOrNull() ?: break
            revokedPeers.remove(oldest)
        }
    }

    public fun clearPeerRevocation(peerId: String): Unit = monitor.withLock {
        revokedPeers.remove(peerId)
    }

    public fun isPeerRevoked(peerId: String): Boolean = monitor.withLock { peerId in revokedPeers }

    public fun markCallTerminal(callId: String): Unit = markCallTerminal(callId, SystemTimeSource.nowMs())

    public fun markCallTerminal(callId: String, nowMs: Long): Unit = monitor.withLock {
        if (callId.isBlank()) return@withLock
        replayByCall.remove(callId)
        terminalCalls.entries.removeAll { it.value < nowMs }
        terminalCalls[callId] = nowMs + maxTtlMs + maxFutureSkewMs
        while (terminalCalls.size > MAX_TRACKED_CALLS) {
            val oldest = terminalCalls.keys.firstOrNull() ?: break
            terminalCalls.remove(oldest)
        }
    }

    public fun isCallTerminal(callId: String, nowMs: Long = SystemTimeSource.nowMs()): Boolean = monitor.withLock {
        terminalCalls[callId]?.let { it >= nowMs } == true
    }

    public fun validateInbound(
        signal: InboundOffLanCallSignal,
        nowMs: Long,
    ): OffLanSignalVerdict = monitor.withLock {
        if (signal.payloadText.isBlank() ||
            signal.signalId.isBlank() ||
            signal.callId.isBlank() ||
            signal.fromPeerId.isBlank()
        ) {
            return@withLock OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.EMPTY_PAYLOAD)
        }
        if (signal.fromPeerId in revokedPeers) {
            return@withLock OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.REVOKED_PEER)
        }
        if (terminalCalls[signal.callId]?.let { it >= nowMs } == true) {
            return@withLock OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.TERMINAL_CALL)
        }
        if (signal.issuedAtMs > nowMs + maxFutureSkewMs) {
            return@withLock OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.CLOCK_SKEW)
        }
        val effectiveTtl = signal.ttlMs.coerceIn(1L, maxTtlMs)
        if (signal.issuedAtMs < nowMs - effectiveTtl || signal.ttlMs <= 0L || signal.ttlMs > maxTtlMs) {
            return@withLock OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.EXPIRED_TTL)
        }
        replayByCall.entries.removeAll { it.value.expiresAt < nowMs }
        val expiresAt = nowMs + maxTtlMs + maxFutureSkewMs
        val state = replayByCall[signal.callId] ?: run {
            if (replayByCall.size >= MAX_TRACKED_CALLS) {
                return@withLock OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.REPLAY_WINDOW_FULL)
            }
            ReplayState(expiresAt).also { replayByCall[signal.callId] = it }
        }
        val previousSeq = state.peerSequences[signal.fromPeerId]
        if (previousSeq != null && signal.seq <= previousSeq) {
            return@withLock OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.STALE_SEQUENCE)
        }
        state.signalIds.entries.removeAll { it.value < nowMs }
        if (signal.signalId in state.signalIds) {
            return@withLock OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.REPLAYED_SIGNAL_ID)
        }
        if (state.signalIds.size >= MAX_SIGNALS_PER_CALL ||
            (previousSeq == null && state.peerSequences.size >= MAX_PEERS_PER_CALL)
        ) {
            return@withLock OffLanSignalVerdict.Rejected(OffLanSignalVerdict.Rejected.RejectionReason.REPLAY_WINDOW_FULL)
        }
        state.signalIds[signal.signalId] = expiresAt
        state.peerSequences[signal.fromPeerId] = signal.seq
        state.expiresAt = expiresAt
        OffLanSignalVerdict.Accepted
    }

    public companion object {
        public const val DEFAULT_MAX_FUTURE_SKEW_MS: Long = 30_000L
        public const val DEFAULT_MAX_TTL_MS: Long = 60_000L
        private const val MAX_TRACKED_CALLS = 256
        private const val MAX_SIGNALS_PER_CALL = 512
        private const val MAX_PEERS_PER_CALL = 64
        private const val MAX_REVOKED_PEERS = 4096
    }
}
