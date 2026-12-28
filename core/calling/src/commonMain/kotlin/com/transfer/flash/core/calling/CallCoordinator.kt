@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.BundlePolicy
import com.shepeliev.webrtckmp.IceServer
import com.shepeliev.webrtckmp.IceTransportPolicy
import com.shepeliev.webrtckmp.RtcConfiguration
import com.shepeliev.webrtckmp.RtcpMuxPolicy
import com.transfer.flash.core.calling.e2ee.GroupMediaKeyProvider
import com.transfer.flash.core.calling.model.FlashCallDirection
import com.transfer.flash.core.calling.model.FlashCallEndReason
import com.transfer.flash.core.calling.model.FlashCallLogEntry
import com.transfer.flash.core.calling.model.FlashCallReactionKind
import com.transfer.flash.core.calling.model.FlashCallState
import com.transfer.flash.core.calling.model.FlashCallUiState
import com.transfer.flash.core.calling.model.OngoingGroupCallUi
import com.transfer.flash.core.calling.protocol.CallFrameCodec
import com.transfer.flash.core.calling.protocol.CallWireFrame
import com.transfer.flash.core.calling.sfu.GroupCallRoute
import com.transfer.flash.core.calling.sfu.GroupCallRouteSelector
import com.transfer.flash.core.calling.sfu.SfuPeerConnectionFactory
import com.transfer.flash.core.calling.sfu.SfuSignalingClient
import com.transfer.flash.core.common.concurrent.SyncMap
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.perf.FlashNetworkBand
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.common.perf.FlashVideoProfile
import com.transfer.flash.core.common.time.SystemTimeSource
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Process-level owner of at most one live [FlashCallSession] (C7, ADR-025, UI-050).
 *
 * The standard [FlashCalling] implementation. Bridges the pure call session to the host app: it
 * keys sessions by call id, routes inbound `FLASH_CALL` frames, enforces the one-call-at-a-time
 * rule (a second invite while a call is live is auto-declined "busy"), and exposes the active
 * call's UI state as a single [StateFlow] the navigation layer can push/pop a route on.
 *
 * The host wires [sendFrame] to the WS mesh (non-blocking sendTextAsync pattern) and
 * delivers every decoded `FLASH_CALL` text frame to [onInboundText]. Frames for dead
 * or unknown call ids are dropped silently — the session that cared is gone.
 */
public class CallCoordinator(
    private val localDeviceId: String,
    private val localName: String,
    private val scope: CoroutineScope,
    /**
     * Sends an encoded signaling frame to a specific peer. The destination is explicit
     * because call frames carry only `callId` + `from` (our own id) on the wire — the
     * host resolves the WS session for `peerId`, which may differ from the live call's
     * peer (busy-decline to a new inviter, ADR-025 / protocol.md).
     */
    private val sendFrame: suspend (CallWireFrame, peerId: String) -> Boolean,
    /**
     * Closes the call trust gap (group Phase 0): when supplied, an outbound call to an untrusted
     * peer is refused and an inbound invite from one is auto-declined without ever ringing. The
     * default (everything trusted) preserves source compatibility for existing constructors.
     */
    private val isTrustedPeer: (peerId: String) -> Boolean = { true },
    /**
     * ADR-044 V2: whether [peerId] may take part in a call of group [groupId]. A member of a v2 group that the
     * group owner vouched for is trusted there without being paired; 1:1 calls keep using [isTrustedPeer]. The
     * default (paired only) is what a host without vouched groups wants. Suspend: the answer comes from the
     * group roster, which lives in the chat database.
     */
    private val isGroupTrustedPeer: suspend (peerId: String, groupId: String) -> Boolean =
        { peerId, _ -> isTrustedPeer(peerId) },
    /**
     * Called once per finished call, with everything needed to write a call row into the
     * chat thread. Fired for every session that terminates, including declined and missed
     * ones, so a call log has no holes in it.
     *
     * Deliberately a plain callback over a plain record: `core:calling` must not know that
     * `core:messaging` exists (port/adapter inversion, ADR-024). Runs on whichever thread
     * ended the call — possibly a WebRTC callback thread — so an implementation must hand
     * off rather than block.
     */
    private val onCallLog: (FlashCallLogEntry) -> Unit = {},
    /**
     * Reads the user's "Prioritise voice quality" setting for every session this coordinator
     * creates (default on).
     *
     * A lambda rather than a value so a mid-call flip is honoured, and so `core:calling` keeps
     * knowing nothing about DataStore — the host owns the preference and passes a reader in
     * (port/adapter inversion, ADR-024).
     */
    private val prioritiseVoice: () -> Boolean = { true },
    /**
     * Reads the device's performance tier for every session this coordinator creates (ERROR-033).
     *
     * Capture resolution, Opus packetization and the call-recovery windows all come from here, so a
     * 2 GB API-27 handset stops trying to capture 1080p30 and stops paying 100 packets/second of
     * header overhead for 25 kbit/s of speech.
     *
     * A lambda for the same two reasons as [prioritiseVoice]: a tier change (auto-detect resolving,
     * or the user pinning a mode) must reach the next call without re-wiring anything, and
     * `core:calling` must keep knowing nothing about DataStore (ADR-024).
     *
     * Defaults to [FlashPerformanceMode.HIGH], whose profiles are the pre-tiering constants, so a
     * caller that does not tier behaves exactly as before.
     */
    private val performanceMode: () -> FlashPerformanceMode = { FlashPerformanceMode.HIGH },
    private val peerNameResolver: (peerId: String) -> String? = { null },
    /**
     * The names a group's roster stores for its active members (device id to display name). A group call labels a
     * member by [peerNameResolver] first (paired or discovered), then by this, so a member this device is not paired
     * with shows its roster name rather than "Member (a1b2)". Suspend because the roster lives in the chat database;
     * it is read once when a group call is started, joined or received, never on a UI thread. Default: no names.
     */
    private val groupRosterNames: suspend (groupId: String) -> Map<String, String> = { emptyMap() },
    /**
     * This device's network band (G2) for group calls. Must be cheap and must not block: it is read
     * for every group announcement (every 4 s). The default keeps callers that do not detect it
     * sending UNKNOWN, which the other end treats as "decide by my own band".
     */
    private val networkBand: () -> FlashNetworkBand = { FlashNetworkBand.UNKNOWN },
    /**
     * Reads the user's "Send smaller video in groups" setting (ADR-053, default off) for every
     * group call: a lambda for the same reasons as [prioritiseVoice].
     */
    private val smallerVideoForMany: () -> Boolean = { false },
    /**
     * ERROR-088: whether [peerId] belongs to group [groupId]'s call at all (an active roster member this device trusts or
     * was introduced to by the group owner), with or without a session to it right now. [isGroupTrustedPeer] is the
     * narrower "may a frame go to or come from this live connection" (a vouched member needs a session whose key is the
     * certified one). A call's members are chosen with this and the narrow gate is applied when an announcement is
     * sent or received, so a member that is not paired with this device and not connected yet is still invited.
     * The default is the narrow gate: what a host without vouched groups wants.
     */
    private val isGroupMember: suspend (peerId: String, groupId: String) -> Boolean =
        { peerId, groupId -> isGroupTrustedPeer(peerId, groupId) },
    /**
     * ERROR-088: makes sure a session to [peerId] exists, dialing it when it does not (`AutoConnector.ensureSession`), and
     * says whether one exists on return. Called when a group call's announcement (or a connection's offer) has no
     * session to go to, so a member that has not been connected yet can still be invited and can still join. Must be
     * cheap when a session is live. The default dials nothing.
     */
    private val reachPeer: suspend (peerId: String) -> Boolean = { false },
    /**
     * ADR-078: the HELLO feature tokens [peerId] advertised on its live session. A 1:1 call offers "Turn on camera" only
     * to a peer that advertised [FEATURE_VIDEO_UPGRADE], so an older build is never sent a video section it cannot
     * answer. The default (nothing advertised) offers it to nobody.
     */
    private val peerFeatures: (peerId: String) -> Set<String> = { emptySet() },
    /**
     * ADR-390/403: the same H.264 capability used for our HELLO. A leg prefers H.264 only
     * when both peers advertise [FEATURE_HW_VIDEO].
     */
    private val localHardwareVideo: Boolean = false,
    /**
     * Audit 2026-12-04 §3 item 1: the camera profile for a 1:1 call when it differs from the tier's
     * (the desktop sends MEDIUM unless a tier is pinned). Null keeps `performanceMode().video`.
     */
    private val callVideoProfile: (() -> FlashVideoProfile)? = null,
    /** ADR-102: what a session presents the screen with. The default is the platform's capturer (desktop only today). */
    private val screenCapture: ScreenCaptureProvider = defaultScreenCaptureProvider(),
    /** HR9: resolves ICE servers and transport policy for off-LAN/relayed calls (empty = host/LAN candidates). */
    private val iceConfigProvider: suspend (peerId: String) -> Pair<List<IceServer>, IceTransportPolicy> = {
        emptyList<IceServer>() to IceTransportPolicy.All
    },
    /** HR9: stateful guard for Hub-relayed ephemeral signaling (TTL, replay, sequence, terminal calls, revocations). */
    private val offLanSignalGuard: OffLanCallSignalGuard = OffLanCallSignalGuard(),
    /**
     * HR9: full per-peer ICE resolution using [CallRouteCapabilities] (LAN host ICE, off-LAN policy + TURN TTL,
     * or explicit refusal when a route is unavailable). When null, falls back to [iceConfigProvider].
     */
    private val callIceResolver: (suspend (peerId: String) -> CallIceResolution)? = null,
    /**
     * ADR-381: reads Settings -> Calling -> "Calls only through a relay" once per call. **Null means
     * the host has not loaded the persisted value yet**; resolvers must treat it as "on" (fail
     * closed, [resolvePeerCallIce]). The value read when a call starts is frozen for that call's
     * whole life and handed to [callRouteResolver] on every later resolution (TURN renewal, leg
     * rebuild, ICE restart), so a mid-call toggle applies to the next call, as documented.
     */
    private val userRelayOnly: () -> Boolean? = { false },
    /**
     * ADR-381: the per-peer resolver that takes the call's frozen relay-only value. Preferred over
     * [callIceResolver] when both are supplied; hosts wire it to [resolvePeerCallIce].
     */
    private val callRouteResolver: (suspend (peerId: String, userRelayOnly: Boolean?) -> CallIceResolution)? = null,
    /** Stream C (C3, ADR-398): whether the connected hub advertised `sfu1` / `sfuSupported = true`. */
    private val hubSupportsSfu: () -> Boolean = { false },
    /** Stream C (C3, ADR-398): client for the 6 hub `/api/v1/calls/{callId}/sfu/...` endpoints. */
    private val sfuClient: SfuSignalingClient? = null,
    /** Stream C (C3-E2EE, OD-2): supplies `GROUP_SEALED_V1` epoch keys; required before SFU is ever used. */
    private val groupMediaKeyProvider: GroupMediaKeyProvider? = null,
    /** Optional test hook overriding the SFU PeerConnection factory. */
    private val sfuPcFactory: SfuPeerConnectionFactory? = null,
) : FlashCalling {
    /** When each refusal line (see [logRefusal]) was last written. */
    private val refusalLoggedAt = SyncMap<String, Long>()

    private val _activeCall = MutableStateFlow<FlashCallUiState?>(null)
    override val activeCall: StateFlow<FlashCallUiState?> = _activeCall.asStateFlow()

    private val _ongoingGroupCalls = MutableStateFlow<Map<String, OngoingGroupCallUi>>(emptyMap())
    override val ongoingGroupCalls: StateFlow<Map<String, OngoingGroupCallUi>> = _ongoingGroupCalls.asStateFlow()

    /**
     * Group calls this device knows are over (callId to when it learned so): one it was in that ended, or one whose
     * participant said goodbye to a device that was not in it. An invite for such a call is a late retry that lost the race
     * with the hangup, and must not ring a phone for a call nobody is in.
     */
    private val endedGroupCalls = SyncMap<String, Long>()

    private fun rememberEndedGroupCall(callId: String) {
        val now = SystemTimeSource.nowMs()
        endedGroupCalls.toMap().forEach { (id, at) -> if (now - at > ENDED_CALL_MEMORY_MS) endedGroupCalls.remove(id) }
        endedGroupCalls[callId] = now
    }

    private fun isEndedGroupCall(callId: String): Boolean {
        val at = endedGroupCalls[callId] ?: return false
        return SystemTimeSource.nowMs() - at <= ENDED_CALL_MEMORY_MS
    }

    /**
     * A participant of a group call this device is not in said goodbye. The "join" banner for that call counts one
     * participant fewer, and goes at once when that was the last one, instead of waiting out the presence expiry for a
     * call nobody can join any more. A call that still has participants keeps its banner, and their next presence
     * restates the count.
     */
    private fun onGroupHangupOutsideCall(frame: CallWireFrame.GroupHangup) {
        _ongoingGroupCalls.update { map ->
            val entry = map[frame.groupId]?.takeIf { it.callId == frame.callId } ?: return@update map
            val remaining = entry.participantCount - 1
            if (remaining <= 0) {
                map - frame.groupId
            } else {
                map + (frame.groupId to entry.copy(participantCount = remaining))
            }
        }
    }

    init {
        scope.launch {
            while (true) {
                delay(5_000L)
                val now = SystemTimeSource.nowMs()
                val current = _ongoingGroupCalls.value
                val filtered = current.filterValues { now - it.lastSeenTimestamp < 12_000L }
                if (filtered.size != current.size) {
                    _ongoingGroupCalls.value = filtered
                }
            }
        }
    }

    /**
     * Renderable media for the live call, if any. Read by the UI layer to bind renderers and the
     * quality badge; the concrete session type stays inside this module.
     */
    override val media: FlashCallMedia?
        get() = currentSession ?: currentGroupSession

    @Volatile
    private var currentSession: FlashCallSession? = null

    @Volatile
    private var currentGroupSession: FlashGroupCallSession? = null

    private var stateCollector: Job? = null

    @Volatile
    private var _lastStartRefusal: CallStartRefusal? = null

    override val lastStartRefusal: CallStartRefusal?
        get() = _lastStartRefusal

    /** Records why a start/join was refused and returns false, so every refusal sets a cause. */
    private fun refuse(refusal: CallStartRefusal): Boolean {
        _lastStartRefusal = refusal
        return false
    }

    private suspend fun resolveCallIce(
        peerId: String,
        groupLegs: Int = 1,
        relayOnly: Boolean? = userRelayOnly(),
    ): CallIceResolution {
        val resolved = callRouteResolver?.let { it(peerId, relayOnly) }
            ?: callIceResolver?.let { it(peerId) }
            ?: fallbackCallIce(peerId)
        if (resolved !is CallIceResolution.Ready) return resolved
        // Pre-gather only where it hides a real STUN/TURN round trip and the device can afford it
        // (see [CallIcePolicy]). Every caller of this funnel — 1:1 and group legs alike — gets the
        // same number, so a call cannot end up with two different pools on two of its connections.
        //
        // "LAN only" means no relay candidates are gathered, not merely "the peer is on the LAN":
        // a user-forced relay call to a LAN peer still gathers through TURN and benefits from the
        // pool, while an off-LAN STUN-only call has no relay round trip to hide. Deriving it from
        // the transport policy was wrong: a normal off-LAN call runs `All` with a TURN server and
        // was therefore pre-gathering nothing.
        val pool = CallIcePolicy.poolForRoute(
            lowPower = CallIcePolicy.isLowPower(performanceMode()),
            iceServers = resolved.iceServers,
            groupLegs = groupLegs,
        )
        return resolved.copy(
            rtcConfiguration = resolved.rtcConfiguration.copy(iceCandidatePoolSize = pool),
        )
    }

    /** The ICE configuration used when the host supplied no [callIceResolver]. */
    private suspend fun fallbackCallIce(peerId: String): CallIceResolution {
        val (iceServers, icePolicy) = iceConfigProvider(peerId)
        return CallIceResolution.Ready(
            rtcConfiguration = RtcConfiguration(
                bundlePolicy = BundlePolicy.MaxBundle,
                rtcpMuxPolicy = RtcpMuxPolicy.Require,
                iceTransportPolicy = icePolicy,
                iceServers = iceServers,
                iceCandidatePoolSize = 1,
            ),
            isOffLan = iceServers.isNotEmpty(),
            mediaPolicy = if (icePolicy == IceTransportPolicy.Relay) {
                CallMediaPathPolicy.RELAY_ONLY
            } else {
                CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK
            },
            ttlSeconds = null,
        )
    }

    /**
     * Where one call's ICE configurations come from, for its whole life (ADR-381).
     *
     * - [relayOnly] is the relay-only value read when the call started; every later resolution
     *   (TURN renewal, a group leg's rebuild, an inbound re-offer, an ICE restart) passes the same
     *   value, so the call's transport policy never changes mid-call while its credentials still
     *   refresh.
     * - `initial` holds the resolutions the pre-flight already made (a group plan). Each is handed
     *   out **once** - to the leg's first connection - and every later request resolves afresh.
     *   Returning the snapshot forever was the F5 regression: a TURN renewal or a leg rebuild got
     *   the pre-call credentials back and never renewed.
     * - [groupLegs] is the same number for every resolution of the call, so the pre-flight and a
     *   rebuilt leg compute the same candidate pool.
     */
    internal inner class CallIceSource(
        private val relayOnly: Boolean?,
        initial: Map<String, CallIceResolution> = emptyMap(),
        private val groupLegs: Int = 1,
    ) {
        private val pending = SyncMap<String, CallIceResolution>().also { map ->
            initial.forEach { (id, res) -> map[id] = res }
        }

        suspend fun resolve(peerId: String): CallIceResolution =
            pending.remove(peerId) ?: resolveCallIce(peerId, groupLegs = groupLegs, relayOnly = relayOnly)

        /**
         * CALL-01: the ICE configuration for the one connection to the Cloudflare SFU, which is never on the LAN. A member's
         * route is not it: a member reachable on the LAN resolves to `All` with no servers, which can never reach the SFU.
         * The first member route that carries ICE servers is used; when every member is on the LAN, the relayed route is
         * asked for (it carries the hub's TURN servers) and keeps `All` unless the person forced relay.
         */
        suspend fun resolveSfu(peerIds: Collection<String>): CallIceResolution {
            var first: CallIceResolution? = null
            for (id in peerIds) {
                val resolved = resolveCallIce(id, groupLegs = groupLegs, relayOnly = relayOnly)
                if (resolved is CallIceResolution.Ready && resolved.iceServers.isNotEmpty()) return resolved
                if (first == null) first = resolved
            }
            for (id in peerIds) {
                val relayed = resolveCallIce(id, groupLegs = groupLegs, relayOnly = true)
                if (relayed !is CallIceResolution.Ready || relayed.iceServers.isEmpty()) continue
                if (relayOnly == true) return relayed
                return relayed.copy(
                    rtcConfiguration = relayed.rtcConfiguration.copy(iceTransportPolicy = IceTransportPolicy.All),
                    isOffLan = true,
                    mediaPolicy = CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK,
                )
            }
            return first ?: CallIceResolution.Unavailable(OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE)
        }
    }

    /** ADR-390: H.264-first only when both ends have hardware video ([FEATURE_HW_VIDEO]). */
    internal fun hardwareVideoFor(peerId: String): Boolean =
        localHardwareVideo && FEATURE_HW_VIDEO in peerFeatures(peerId)

    /** Test seam: the ICE source a call started with [relayOnly] and pre-flight [initial] would use. */
    internal fun iceSourceForTesting(
        relayOnly: Boolean?,
        initial: Map<String, CallIceResolution> = emptyMap(),
        groupLegs: Int = 1,
    ): CallIceSource = CallIceSource(relayOnly, initial, groupLegs)

    /** Outgoing call entry point (chat header call / video-call buttons). */
    override suspend fun startCall(peerId: String, peerName: String, video: Boolean): Boolean {
        _lastStartRefusal = null
        // trust gate: only paired peers are callable
        if (!isTrustedPeer(peerId)) return refuse(CallStartRefusal.NotCallable)
        clearEndedGroupSession()
        // one call at a time
        if (currentSession != null || currentGroupSession != null) return refuse(CallStartRefusal.Busy)
        val iceSource = CallIceSource(relayOnly = userRelayOnly())
        val iceRes = iceSource.resolve(peerId)
        if (iceRes is CallIceResolution.Unavailable) {
            FlashLog.w("CALL_OFFLAN", "Outgoing call to $peerId refused: ${iceRes.reason}")
            return refuse(CallStartRefusal.NoRoute(iceRes.reason))
        }
        val resolvedName = peerNameResolver(peerId)?.ifBlank { null }
            ?: peerName.takeIf { it.isNotBlank() && it != peerId }
            ?: peerId
        val session = newSession(
            callId = com.transfer.flash.core.common.id.UuidIdGenerator.newId(),
            peerId = peerId,
            peerName = resolvedName,
            direction = FlashCallDirection.OUTGOING,
            video = video,
            iceResolution = iceRes as CallIceResolution.Ready,
            iceSource = iceSource,
        )
        currentSession = session
        observeSession(session)
        return session.startOutgoing()
    }

    /** Outgoing group call entry point (group chat header call buttons). */
    override suspend fun startGroupCall(
        groupId: String,
        groupName: String,
        memberIds: List<String>,
        video: Boolean,
    ): Boolean {
        _lastStartRefusal = null
        clearEndedGroupSession()
        // one call at a time
        if (currentSession != null || currentGroupSession != null) return refuse(CallStartRefusal.Busy)
        val callable = callMembers(groupId, memberIds, "start")
        val members = callable.members
        if (members.isEmpty()) {
            FlashLog.w("GROUP_CALL", "Group call refused: group=$groupId has no member this device may call (${memberIds.size} listed)")
            return refuse(CallStartRefusal.NotCallable)
        }

        // Resolve every leg before a session exists: a call that no member can be reached for (a
        // relay-only switch with no TURN server, a disconnected hub, an unenrolled peer) must be
        // refused before the microphone opens or a single GroupInvite is fanned out.
        val relayOnly = userRelayOnly()
        val plan = resolveGroupIce(members, "start", groupId, relayOnly)
        val reachable = plan.reachable
        if (reachable.isEmpty()) {
            FlashLog.w("GROUP_CALL", "Group call refused: group=$groupId has no member with a usable ICE route (relay-only or hub route unavailable)")
            return refuse(CallStartRefusal.NoRoute(plan.firstRefusal ?: NO_ROUTE))
        }
        val iceSource = CallIceSource(relayOnly, plan.resolved, groupLegs = members.size)
        val unavailable = callable.leftOut +
            members.filterNot { it in reachable }.associateWith { NO_USABLE_ROUTE_NOTE }

        val currentMap = _ongoingGroupCalls.value.toMutableMap()
        currentMap.remove(groupId)
        _ongoingGroupCalls.value = currentMap

        warmRosterNames(groupId)
        val allLanReachable = reachable.all { peer ->
            (plan.resolved[peer] as? CallIceResolution.Ready)?.isOffLan == false
        }
        val allMembersSupportSfu = reachable.all { peer ->
            FEATURE_CALL_SFU in peerFeatures(peer)
        }
        val hasGroupMediaKey = groupMediaKeyProvider?.currentKey(groupId) != null
        val route = GroupCallRouteSelector.selectOutgoingRoute(
            allLanReachable = allLanReachable,
            userRelayOnly = relayOnly != false,
            hubSupportsSfu = hubSupportsSfu() && sfuClient != null,
            allMembersSupportSfu = allMembersSupportSfu,
            hasGroupMediaKey = hasGroupMediaKey,
        )
        val useSfu = route == GroupCallRoute.CLOUDFLARE_SFU
        FlashLog.i(
            "GROUP_CALL",
            "Group call route group=$groupId route=$route allLan=$allLanReachable sfuCap=$allMembersSupportSfu hasKey=$hasGroupMediaKey",
        )
        val callId = com.transfer.flash.core.common.id.UuidIdGenerator.newId()
        val session = FlashGroupCallSession(
            callId = callId,
            groupId = groupId,
            groupName = groupName,
            direction = FlashCallDirection.OUTGOING,
            video = video,
            localDeviceId = localDeviceId,
            localName = localName,
            scope = scope,
            sendFrame = { frame, peerId -> sendGroupFrame(groupId, frame, peerId) },
            onEnded = ::onGroupSessionEnded,
            performanceMode = performanceMode,
            peerNameResolver = groupNameResolver(groupId),
            isGroupMember = { id -> isGroupMember(id, groupId) },
            networkBand = networkBand,
            smallerVideoForMany = smallerVideoForMany,
            prioritiseVoice = prioritiseVoice,
            screenCapture = screenCapture,
            iceConfigForPeer = iceSource::resolve,
            sfuIceConfig = iceSource::resolveSfu,
            hardwareVideoCodecs = ::hardwareVideoFor,
            sfuEnabled = useSfu,
            sfuClient = sfuClient,
            groupMediaKeyProvider = groupMediaKeyProvider,
            sfuPcFactory = sfuPcFactory,
        )
        currentGroupSession = session
        observeGroupSession(session)
        return session.startOutgoing(reachable, unavailable = unavailable)
    }

    /** Joins an ongoing group call announced by peers. */
    override suspend fun joinGroupCall(
        groupId: String,
        callId: String,
        memberIds: List<String>,
        video: Boolean,
    ): Boolean {
        _lastStartRefusal = null
        clearEndedGroupSession()
        if (currentSession != null || currentGroupSession != null) return refuse(CallStartRefusal.Busy)
        val members = callMembers(groupId, memberIds, "join").members
        if (members.isEmpty()) {
            FlashLog.w("GROUP_CALL", "Group call join refused: group=$groupId call=$callId has no member this device may call (${memberIds.size} listed)")
            return refuse(CallStartRefusal.NotCallable)
        }

        // Same pre-flight as startGroupCall: no session, no microphone and no GroupJoin until at
        // least one member has a usable route.
        val relayOnly = userRelayOnly()
        val plan = resolveGroupIce(members, "join", groupId, relayOnly)
        val reachable = plan.reachable
        if (reachable.isEmpty()) {
            FlashLog.w("GROUP_CALL", "Group call join refused: group=$groupId call=$callId has no member with a usable ICE route")
            return refuse(CallStartRefusal.NoRoute(plan.firstRefusal ?: NO_ROUTE))
        }
        val iceSource = CallIceSource(relayOnly, plan.resolved, groupLegs = members.size)

        val groupCallUi = _ongoingGroupCalls.value[groupId]
        val groupName = groupCallUi?.groupName ?: "Group Call"
        val joinRoute = GroupCallRouteSelector.resolveInboundRoute(
            inviteRequestsSfu = groupCallUi?.sfu == true,
            localSupportsSfu = sfuClient != null && groupMediaKeyProvider != null,
            hubSupportsSfu = hubSupportsSfu(),
            hasGroupMediaKey = groupMediaKeyProvider?.currentKey(groupId) != null,
        )
        if (joinRoute == null) {
            FlashLog.w("GROUP_CALL", "Group call join refused: group=$groupId call=$callId requires SFU E2EE but local/hub/key support is unavailable")
            return refuse(CallStartRefusal.NoRoute(NO_ROUTE))
        }
        warmRosterNames(groupId)

        val session = FlashGroupCallSession(
            callId = callId,
            groupId = groupId,
            groupName = groupName,
            direction = FlashCallDirection.OUTGOING,
            video = video,
            localDeviceId = localDeviceId,
            localName = localName,
            scope = scope,
            sendFrame = { frame, peerId -> sendGroupFrame(groupId, frame, peerId) },
            onEnded = ::onGroupSessionEnded,
            performanceMode = performanceMode,
            peerNameResolver = groupNameResolver(groupId),
            isGroupMember = { id -> isGroupMember(id, groupId) },
            networkBand = networkBand,
            smallerVideoForMany = smallerVideoForMany,
            prioritiseVoice = prioritiseVoice,
            screenCapture = screenCapture,
            iceConfigForPeer = iceSource::resolve,
            sfuIceConfig = iceSource::resolveSfu,
            hardwareVideoCodecs = ::hardwareVideoFor,
            sfuEnabled = joinRoute == GroupCallRoute.CLOUDFLARE_SFU,
            sfuClient = sfuClient,
            groupMediaKeyProvider = groupMediaKeyProvider,
            sfuPcFactory = sfuPcFactory,
        )
        currentGroupSession = session
        observeGroupSession(session)

        val currentMap = _ongoingGroupCalls.value.toMutableMap()
        currentMap.remove(groupId)
        _ongoingGroupCalls.value = currentMap

        return session.joinExisting(reachable)
    }

    /** Queries online members of a group to discover if an active call is ongoing. */
    override suspend fun queryGroupCall(groupId: String, memberIds: List<String>) {
        val members = callMembers(groupId, memberIds, "query").members
        val frame = CallWireFrame.GroupQuery(from = localDeviceId, groupId = groupId)
        members.forEach { peerId ->
            sendGroupFrame(groupId, frame, peerId)
        }
    }

    /**
     * Host calls this with every inbound `FLASH_CALL` text frame. Returns true when
     * the frame was consumed (a live call exists or an invite was handled), false when
     * the text is not a call frame at all.
     *
     * - Invite with no live call → creates the incoming session (RINGING).
     * - GroupInvite with no live call → creates the incoming group session (RINGING).
     * - Invite while a call is live → auto-declined "busy" so the caller's UI does not hang.
     * - Frame matching the live call id → routed to the session.
     * - Frame for any other call id → dropped (stale frame for a dead call).
     */
    override suspend fun onInboundText(peerId: String, text: String): Boolean {
        val frame = CallFrameCodec.decode(text) ?: return false

        // SENTINEL: Fail closed on claimed-author vs transport-peer mismatch for all non-relayed call frames,
        // and enforce trust check on group presence/query frames to prevent unauthenticated info leaks/UI spoofing.
        if (frame !is CallWireFrame.GroupJoin && frame.from != peerId) return false

        if (frame is CallWireFrame.GroupPresence) {
            if (!isGroupTrustedPeer(peerId, frame.groupId)) {
                FlashLog.w("GROUP_CALL", "Presence from $peerId for group=${frame.groupId} call=${frame.callId} dropped: ${refusalReason(peerId, frame.groupId)}")
                return false
            }
            currentGroupSession?.takeIf { it.callId == frame.callId }?.let { live ->
                live.onInboundFrame(frame, peerId)
                return true
            }
            val currentMap = _ongoingGroupCalls.value.toMutableMap()
            currentMap[frame.groupId] = OngoingGroupCallUi(
                callId = frame.callId,
                groupId = frame.groupId,
                groupName = frame.callerName,
                initiatorId = frame.from,
                video = frame.video,
                participantCount = frame.participantCount,
                lastSeenTimestamp = SystemTimeSource.nowMs(),
                sfu = frame.sfu,
            )
            _ongoingGroupCalls.value = currentMap
            return true
        }

        if (frame is CallWireFrame.GroupQuery) {
            if (!isGroupTrustedPeer(peerId, frame.groupId)) {
                FlashLog.w("GROUP_CALL", "Query from $peerId for group=${frame.groupId} dropped: ${refusalReason(peerId, frame.groupId)}")
                return false
            }
            val liveSession = currentGroupSession
            if (liveSession != null && liveSession.groupId == frame.groupId && !liveSession.isSessionEnded) {
                sendFrame(liveSession.presenceFrame(), peerId)
                return true
            }
            return false
        }

        // A participant of a call this device is not in left. Only its own live session handles a hangup of its own call.
        if (frame is CallWireFrame.GroupHangup && currentGroupSession?.callId != frame.callId) {
            if (!isGroupTrustedPeer(peerId, frame.groupId)) return false
            rememberEndedGroupCall(frame.callId)
            onGroupHangupOutsideCall(frame)
            return true
        }

        // A retried invite that arrives after its call ended (or after this device left or declined it) is stale.
        if (frame is CallWireFrame.GroupInvite && isEndedGroupCall(frame.callId)) {
            FlashLog.i("GROUP_CALL", "Invite from $peerId for call=${frame.callId} ignored: that call has already ended")
            return true
        }

        // ERROR-095: an ended group session that was never cleared would answer every invite "busy". The start
        // paths already drop it; an inbound invite is the other way a call begins.
        clearEndedGroupSession()
        val p2pSession = currentSession
        val groupSession = currentGroupSession

        // 1. If currently in a 1:1 call
        if (p2pSession != null) {
            if (frame.callId == p2pSession.callId) {
                if (peerId != p2pSession.peerId || frame.from != p2pSession.peerId) return false
                if (frame is CallWireFrame.Invite) return true // duplicate invite
                p2pSession.onInboundFrame(frame)
                return true
            }
            if (frame is CallWireFrame.Invite) {
                sendFrame(CallWireFrame.Decline(callId = frame.callId, from = localDeviceId), peerId)
                return true
            }
            if (frame is CallWireFrame.GroupInvite) {
                FlashLog.i("GROUP_CALL", "Invite from $peerId for group=${frame.groupId} call=${frame.callId} declined: busy in a 1:1 call ${p2pSession.callId}")
                sendFrame(CallWireFrame.GroupDecline(callId = frame.callId, from = localDeviceId, groupId = frame.groupId), peerId)
                return true
            }
            return false
        }

        // 2. If currently in a group call
        if (groupSession != null) {
            if (frame.callId == groupSession.callId) {
                groupSession.onInboundFrame(frame, peerId)
                return true
            }
            if (frame is CallWireFrame.Invite) {
                sendFrame(CallWireFrame.Decline(callId = frame.callId, from = localDeviceId), peerId)
                return true
            }
            if (frame is CallWireFrame.GroupInvite) {
                FlashLog.i("GROUP_CALL", "Invite from $peerId for group=${frame.groupId} call=${frame.callId} declined: busy in group call ${groupSession.callId} of group=${groupSession.groupId}")
                sendFrame(CallWireFrame.GroupDecline(callId = frame.callId, from = localDeviceId, groupId = frame.groupId), peerId)
                return true
            }
            return false
        }

        // 3. Neither 1:1 nor group call is active
        if (frame is CallWireFrame.Invite) {
            if (!isTrustedPeer(peerId)) {
                sendFrame(CallWireFrame.Decline(callId = frame.callId, from = localDeviceId), peerId)
                return true
            }
            if (isEndedGroupCall(frame.callId)) {
                // CALL-10 (review 2026-12-17): a replayed invite for a call already refused here is declined again, quietly;
                // it used to write a second missed-call row.
                sendFrame(CallWireFrame.Decline(callId = frame.callId, from = localDeviceId), peerId)
                return true
            }
            startIncoming(peerId = peerId, frame = frame)
            return true
        }

        if (frame is CallWireFrame.GroupInvite) {
            if (!isGroupTrustedPeer(peerId, frame.groupId)) {
                FlashLog.w("GROUP_CALL", "Invite from $peerId for group=${frame.groupId} call=${frame.callId} declined silently: ${refusalReason(peerId, frame.groupId)}")
                sendFrame(CallWireFrame.GroupDecline(callId = frame.callId, from = localDeviceId, groupId = frame.groupId), peerId)
                return true
            }
            startIncomingGroup(peerId = peerId, frame = frame)
            return true
        }

        return false
    }

    /**
     * HR9: Validates a Hub-relayed ephemeral [InboundOffLanCallSignal] against TTL, clock skew, replay/sequence
     * rules, revocation state, and terminal-call locks before forwarding its wrapped `FLASH_CALL` payload.
     */
    public suspend fun onInboundOffLanSignal(
        signal: InboundOffLanCallSignal,
        nowMs: Long = SystemTimeSource.nowMs(),
    ): Boolean {
        val innerFrame = CallFrameCodec.decode(signal.payloadText)
        if (
            innerFrame == null ||
            innerFrame.callId != signal.callId ||
            innerFrame.from != signal.fromPeerId ||
            offLanSignalGuard.isCallTerminal(innerFrame.callId, nowMs)
        ) {
            FlashLog.w(
                "CALL_OFFLAN",
                "Dropped off-LAN signal callId=${signal.callId} from=${signal.fromPeerId} innerCallId=${innerFrame?.callId}: envelope mismatch or terminal call",
            )
            return false
        }
        val verdict = offLanSignalGuard.validateInbound(signal, nowMs)
        if (verdict is OffLanSignalVerdict.Rejected) {
            FlashLog.w("CALL_OFFLAN", "Dropped off-LAN signal callId=${signal.callId} from=${signal.fromPeerId} seq=${signal.seq}: ${verdict.reason}")
            return false
        }
        return onInboundText(signal.fromPeerId, signal.payloadText)
    }

    /**
     * HR9: Marks [peerId] revoked so future off-LAN signals are refused, and tears down any live 1:1 call with
     * that peer immediately.
     */
    public suspend fun terminateCallsForRevokedPeer(peerId: String) {
        offLanSignalGuard.markPeerRevoked(peerId)
        if (currentSession?.peerId == peerId) {
            FlashLog.w("CALL_OFFLAN", "Terminating active call with revoked peer=$peerId")
            hangUp()
        }
        currentGroupSession?.let { groupSession ->
            if (groupSession.hasParticipant(peerId)) {
                FlashLog.w("CALL_OFFLAN", "Removing revoked peer=$peerId from active group call ${groupSession.callId}")
                groupSession.terminateRevokedPeer(peerId)
            }
        }
    }

    /** Local user accepted the incoming call. */
    override suspend fun accept(audioOnly: Boolean): Boolean {
        currentGroupSession?.let { return it.accept(audioOnly) }
        return currentSession?.accept(audioOnly) ?: false
    }

    /** Local user declined the incoming call. */
    override suspend fun decline(): Boolean {
        currentGroupSession?.let {
            it.decline()
            return true
        }
        val session = currentSession ?: return false
        session.decline()
        return true
    }

    /** An external action can only operate on the specific call it displayed. */
    public suspend fun respondToRingingCall(callId: String, accept: Boolean): Boolean {
        val group = currentGroupSession
        if (group != null) {
            if (group.callId != callId || group.state.value.state != FlashCallState.RINGING) return false
            if (accept) return group.accept()
            group.decline()
            return true
        }
        val direct = currentSession ?: return false
        if (direct.callId != callId || direct.state.value.state != FlashCallState.RINGING) return false
        if (accept) return direct.accept()
        direct.decline()
        return true
    }

    /** Local user hung up / ended the call. */
    override suspend fun hangUp(): Boolean {
        currentGroupSession?.let { session ->
            try {
                session.hangUp()
            } finally {
                // Defense in depth (ERROR-086): once a session is over it must not stay the live call,
                // whatever its own teardown did. The button the user pressed always has an effect.
                clearEndedGroupSession()
            }
            return true
        }
        val session = currentSession ?: return false
        session.hangUp()
        return true
    }

    override fun toggleMute(): Boolean {
        currentGroupSession?.let { return it.toggleMute() }
        return currentSession?.toggleMute() ?: false
    }

    override fun toggleCamera(): Boolean {
        currentGroupSession?.let { return it.toggleCamera() }
        return currentSession?.toggleCamera() ?: false
    }

    override suspend fun switchCamera() {
        currentGroupSession?.switchCamera()
        currentSession?.switchCamera()
    }

    override suspend fun upgradeToVideo(): Boolean = currentSession?.upgradeToVideo() ?: false

    override suspend fun listShareSources(): List<ShareSource> {
        currentGroupSession?.let { return it.listShareSources() }
        return currentSession?.listShareSources() ?: emptyList()
    }

    override val shareUsesSystemPicker: Boolean get() = screenCapture.usesSystemPicker

    override suspend fun startScreenShare(source: ShareSource, quality: ShareQuality, takeOver: Boolean): Boolean {
        currentGroupSession?.let { return it.startScreenShare(source, quality, takeOver) }
        return currentSession?.startScreenShare(source, quality, takeOver) ?: false
    }

    override suspend fun stopScreenShare() {
        currentGroupSession?.stopScreenShare()
        currentSession?.stopScreenShare()
    }

    override fun setShareQuality(quality: ShareQuality) {
        currentGroupSession?.setShareQuality(quality)
        currentSession?.setShareQuality(quality)
    }

    override fun dismissShareNotice() {
        currentGroupSession?.dismissShareNotice()
        currentSession?.dismissShareNotice()
    }

    override fun setSpeaker(on: Boolean) {
        currentGroupSession?.setSpeaker(on)
        currentSession?.setSpeaker(on)
    }

    override fun setVideoFocus(peerId: String?) {
        currentGroupSession?.setVideoFocus(peerId)
    }

    override fun setShowFewerVideos(on: Boolean) {
        currentGroupSession?.setShowFewerVideos(on)
    }

    override fun setHandRaised(raised: Boolean) {
        currentGroupSession?.setHandRaised(raised)
        currentSession?.setHandRaised(raised)
    }

    override fun sendReaction(kind: FlashCallReactionKind): Boolean {
        currentGroupSession?.let { return it.sendReaction(kind) }
        return currentSession?.sendReaction(kind) ?: false
    }

    override fun setDataSaver(on: Boolean) {
        currentGroupSession?.setDataSaver(on)
        currentSession?.setDataSaver(on)
    }

    /** Host calls this when the WS signaling session to the call peer died. */
    override fun onSignalingLost(peerId: String) {
        if (currentSession?.peerId == peerId) {
            currentSession?.onSignalingLost()
        }
        currentGroupSession?.onSignalingLost(peerId)
    }

    /**
     * Host calls this when a WS signaling session to the call peer came up — on every session
     * establishment, not only after an [onSignalingLost]. Harmless when no call is waiting on one.
     */
    override fun onSignalingRestored(peerId: String) {
        if (currentSession?.peerId == peerId) {
            currentSession?.onSignalingRestored()
        }
        currentGroupSession?.onSignalingRestored(peerId)
    }

    private suspend fun newSession(
        callId: String,
        peerId: String,
        peerName: String,
        direction: FlashCallDirection,
        video: Boolean,
        iceResolution: CallIceResolution.Ready,
        iceSource: CallIceSource,
    ): FlashCallSession {
        return FlashCallSession(
            callId = callId,
            peerId = peerId,
            peerName = peerName,
            direction = direction,
            video = video,
            localDeviceId = localDeviceId,
            localName = localName,
            scope = scope,
            // Bind the session's single peer into the sendFrame call so the coordinator's
            // (CallWireFrame, peerId) signature is transparent to the session.
            sendFrame = { frame -> sendFrame(frame, peerId) },
            prioritiseVoice = prioritiseVoice,
            performanceMode = performanceMode,
            peerCanUpgrade = { FEATURE_VIDEO_UPGRADE in peerFeatures(peerId) },
            videoProfile = callVideoProfile ?: { performanceMode().video },
            hardwareVideoCodecs = { hardwareVideoFor(peerId) },
            screenCapture = screenCapture,
            iceServers = iceResolution.iceServers,
            iceTransportPolicy = iceResolution.iceTransportPolicy,
            // The pool resolved once for this call's whole life: WebRTC forbids changing it after
            // setLocalDescription, and a mid-call settings change applies to the next call.
            iceCandidatePoolSize = iceResolution.rtcConfiguration.iceCandidatePoolSize,
            initialIceTtlSeconds = iceResolution.ttlSeconds,
            // ADR-381: the same source the call started from, so a renewal keeps the relay-only value
            // frozen at call start (the transport policy cannot change mid-call; credentials can).
            refreshIceConfig = { iceSource.resolve(peerId) },
            onEnded = { ended ->
                offLanSignalGuard.markCallTerminal(ended.callId)
                publishCallLog(ended)
                if (currentSession === ended) {
                    currentSession = null
                    stateCollector?.cancel()
                    stateCollector = null
                    // Show the final ENDED state briefly (e.g. "Call ended") before
                    // clearing the overlay. The state collector may not have had a
                    // chance to collect the ENDED emission before cancellation.
                    _activeCall.value = ended.state.value
                    scope.launch {
                        kotlinx.coroutines.delay(2_000L)
                        // A new call (1:1 or group) may have started within the window; only
                        // clear if no live session replaced the ended one (RVW22 F24).
                        if (currentSession == null && currentGroupSession == null) _activeCall.value = null
                    }
                }
            },
        )
    }

    /**
     * Hands a finished call to [onCallLog].
     *
     * Duration comes from `connectedAt`, which is only set once media actually flowed — so a
     * declined or unanswered call reports zero and reads as "missed"/"not answered" in the
     * thread rather than as a zero-second conversation. Both devices compute this
     * independently from state they already hold, which is why a call log needs no wire
     * frame of its own.
     */
    private fun publishCallLog(session: FlashCallSession) {
        val state = session.state.value
        val endedAt = SystemTimeSource.nowMs()
        val durationMs = state.connectedAt?.let { (endedAt - it).coerceAtLeast(0L) } ?: 0L
        onCallLog(
            FlashCallLogEntry(
                callId = session.callId,
                peerId = session.peerId,
                peerName = session.peerName,
                direction = session.direction,
                video = session.video,
                endReason = state.endReason ?: FlashCallEndReason.NORMAL,
                durationMs = durationMs,
                endedAt = endedAt,
            ),
        )
    }

    /**
     * A group session finished: hand its last state to the UI, free the coordinator for the next
     * call, and clear the overlay shortly after. The one place this is done (it was copied three
     * times). Idempotent, and a no-op for a session that is no longer the live one.
     */
    private fun onGroupSessionEnded(ended: FlashGroupCallSession) {
        if (currentGroupSession !== ended) return
        offLanSignalGuard.markCallTerminal(ended.callId)
        rememberEndedGroupCall(ended.callId)
        currentGroupSession = null
        stateCollector?.cancel()
        stateCollector = null
        _activeCall.value = ended.state.value
        scope.launch {
            delay(2_000L)
            if (currentSession == null && currentGroupSession == null) {
                _activeCall.value = null
            }
        }
    }

    /** Test seam: makes [session] the live group call without the media a real start needs. */
    internal fun installGroupSessionForTesting(session: FlashGroupCallSession) {
        currentGroupSession = session
        observeGroupSession(session)
    }

    /** Drops a live-call slot held by a group session that has already ended (ERROR-086's zombie). */
    private fun clearEndedGroupSession() {
        currentGroupSession?.takeIf { it.isSessionEnded }?.let(::onGroupSessionEnded)
    }

    private fun observeSession(session: FlashCallSession) {
        stateCollector?.cancel()
        stateCollector = scope.launch {
            session.state.collect { state ->
                _activeCall.value = state
            }
        }
    }

    private fun observeGroupSession(session: FlashGroupCallSession) {
        stateCollector?.cancel()
        stateCollector = scope.launch {
            session.state.collect { state ->
                _activeCall.value = state
            }
        }
    }

    private suspend fun startIncoming(peerId: String, frame: CallWireFrame.Invite) {
        val iceSource = CallIceSource(relayOnly = userRelayOnly())
        val iceRes = iceSource.resolve(peerId)
        val resolvedName = peerNameResolver(peerId)?.ifBlank { null }
            ?: frame.callerName.takeIf { it.isNotBlank() && it != peerId }
            ?: peerId
        if (iceRes is CallIceResolution.Unavailable) {
            FlashLog.w("CALL_OFFLAN", "Incoming call ${frame.callId} from $peerId declined: ${iceRes.reason}")
            sendFrame(CallWireFrame.Decline(callId = frame.callId, from = localDeviceId), peerId)
            // CALL-10: remembered like a group refusal, so a duplicate invite is not a second missed call.
            rememberEndedGroupCall(frame.callId)
            // The local user must learn a call was turned away for them: a missed-call row in the thread.
            publishRefusedIncoming(frame.callId, peerId, resolvedName, frame.video, groupId = null)
            return
        }
        val session = newSession(
            callId = frame.callId,
            peerId = peerId,
            peerName = resolvedName,
            direction = FlashCallDirection.INCOMING,
            video = frame.video,
            iceResolution = iceRes as CallIceResolution.Ready,
            iceSource = iceSource,
        )
        currentSession = session
        observeSession(session)
    }

    /**
     * An incoming call (1:1 or group) this device declined because it had no usable ICE route (the
     * relay-only switch, a disconnected hub, an unenrolled peer). The decline used to be a log line
     * only, so the user never knew someone had tried: it now becomes a missed-call row through the
     * same [onCallLog] port every finished call uses (zero duration + INCOMING = "Missed").
     */
    private fun publishRefusedIncoming(
        callId: String,
        peerId: String,
        peerName: String,
        video: Boolean,
        groupId: String?,
    ) {
        onCallLog(
            FlashCallLogEntry(
                callId = callId,
                peerId = peerId,
                peerName = peerName,
                direction = FlashCallDirection.INCOMING,
                video = video,
                endReason = FlashCallEndReason.ERROR,
                durationMs = 0L,
                endedAt = SystemTimeSource.nowMs(),
                groupId = groupId,
            ),
        )
    }

    /**
     * The members a call of [groupId] is built for (ERROR-088): everyone listed that [isGroupMember] accepts. Not the
     * live-key gate: a member this device is not paired with and has no session to yet is still a member of the call,
     * dialed and checked when a frame is sent. Each member left out is logged with the reason.
     */
    /**
     * The members a group call may actually reach, and the ICE resolution each one got.
     *
     * Resolved once, before the session exists, so the same answer drives both the pre-flight
     * refusal and every leg's `PeerConnection` (re-resolving inside the session could answer
     * differently for the same peer). A member whose route is unavailable is left out with
     * [NO_USABLE_ROUTE_NOTE] on the caller's tile.
     */
    internal class GroupIcePlan(
        val reachable: List<String>,
        val resolved: Map<String, CallIceResolution>,
        /** The first member's refusal reason, for the host's sentence when nobody is reachable. */
        val firstRefusal: OffLanCallEligibility.Unavailable.Reason? = null,
    )

    /**
     * Resolves every member **concurrently**: each resolution may refresh the hub's ICE config, and
     * done one after another an unreachable hub cost one network timeout per member before the user
     * learned anything. In parallel the waits overlap, and the hub client coalesces concurrent
     * refreshes into one fetch (`EnterpriseHub.ensureFreshCallIceConfig`). The result keeps the
     * members' order.
     */
    internal suspend fun resolveGroupIce(
        members: List<String>,
        purpose: String,
        groupId: String,
        relayOnly: Boolean? = userRelayOnly(),
    ): GroupIcePlan {
        val reachable = ArrayList<String>(members.size)
        val resolved = LinkedHashMap<String, CallIceResolution>(members.size)
        var firstRefusal: OffLanCallEligibility.Unavailable.Reason? = null
        val answers = coroutineScope {
            members.map { id ->
                async { id to resolveCallIce(id, groupLegs = members.size, relayOnly = relayOnly) }
            }.awaitAll()
        }
        for ((id, ice) in answers) {
            if (ice is CallIceResolution.Ready) {
                reachable += id
                resolved[id] = ice
            } else {
                val reason = (ice as? CallIceResolution.Unavailable)?.reason
                if (firstRefusal == null) firstRefusal = reason
                FlashLog.w(
                    "GROUP_CALL",
                    "Group call $purpose group=$groupId: member $id has no usable ICE route (reason=$reason)",
                )
            }
        }
        return GroupIcePlan(reachable, resolved, firstRefusal)
    }

    internal suspend fun callMembers(groupId: String, memberIds: List<String>, purpose: String): CallMembers {
        val members = ArrayList<String>()
        val leftOut = LinkedHashMap<String, String>()
        for (id in memberIds.distinct()) {
            if (id == localDeviceId) continue
            if (isGroupMember(id, groupId)) {
                members += id
            } else {
                // ERROR-095: a legacy group has no way to trust a member this device is not paired with, and the call
                // used to leave that member out with nothing but this line. The caller's screen now names them.
                leftOut[id] = NOT_PAIRED_NOTE
                FlashLog.w("GROUP_CALL", "Group call $purpose group=$groupId: member $id left out (not an active roster member this device trusts or was introduced to)")
            }
        }
        if (leftOut.isNotEmpty()) {
            FlashLog.w("GROUP_CALL", "Group call $purpose group=$groupId: ${members.size} member(s) callable, ${leftOut.size} left out: ${leftOut.keys}")
        }
        return CallMembers(members, leftOut)
    }

    /** The members a call is built for, and the roster members this device had to leave out with the reason for the caller. */
    internal class CallMembers(val members: List<String>, val leftOut: Map<String, String>)

    /** Why [isGroupTrustedPeer] said no, for the log: by construction it implies [isGroupMember], so the two answers name the cause. */
    private suspend fun refusalReason(peerId: String, groupId: String): String =
        if (isGroupMember(peerId, groupId)) {
            "member of the group, but its live session does not present the key its certificate names (or there is no live session)"
        } else {
            "not an active roster member this device trusts or was introduced to"
        }

    /**
     * Every frame of a group call goes through here (ERROR-088). An announcement (invite, presence, accept, join) reveals
     * that the call exists, so it only goes to a roster member whose live session presents the key its certificate names;
     * the session is dialed first when there is none, which is what lets a member that is not paired with this device
     * and not connected yet be invited and join. Everything else (offers, candidates, farewells) is sent as before and
     * never dials: an announcement always precedes a connection, so its session exists by then, and a dial must not hold
     * a leg's lock or the media thread.
     */
    internal suspend fun sendGroupFrame(groupId: String, frame: CallWireFrame, peerId: String): Boolean {
        if (frame is CallWireFrame.GroupInvite || frame is CallWireFrame.GroupPresence ||
            frame is CallWireFrame.GroupAccept || frame is CallWireFrame.GroupJoin || frame is CallWireFrame.GroupQuery
        ) {
            if (!isGroupMember(peerId, groupId)) {
                logRefusal(peerId, groupId, frame, deferred = false)
                return false
            }
            dialIfNeeded(peerId)
            if (!isGroupTrustedPeer(peerId, groupId)) {
                logRefusal(peerId, groupId, frame, deferred = true)
                return false
            }
            return sendFrame(frame, peerId)
        }
        return sendFrame(frame, peerId)
    }

    /**
     * Writes why an announcement was not sent, at most once per [REFUSAL_LOG_INTERVAL_MS] for the same peer, group, frame and
     * cause: the presence tick offers the call to a member that cannot be reached every 4 s for as long as the call lasts.
     */
    private suspend fun logRefusal(peerId: String, groupId: String, frame: CallWireFrame, deferred: Boolean) {
        val key = "$peerId|$groupId|${frame.frameName()}|$deferred"
        val now = SystemTimeSource.nowMs()
        val last = refusalLoggedAt[key]
        if (last != null && now - last < REFUSAL_LOG_INTERVAL_MS) return
        refusalLoggedAt[key] = now
        val reason = refusalReason(peerId, groupId)
        if (deferred) {
            FlashLog.i("GROUP_CALL", "${frame.frameName()} to $peerId for group=$groupId not sent yet: $reason")
        } else {
            FlashLog.w("GROUP_CALL", "${frame.frameName()} to $peerId for group=$groupId not sent: $reason")
        }
    }

    private suspend fun dialIfNeeded(peerId: String): Boolean = try {
        reachPeer(peerId)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        FlashLog.w("GROUP_CALL", "Dial on demand to $peerId failed: ${t.message}")
        false
    }

    private fun CallWireFrame.frameName(): String = this::class.simpleName ?: "frame"

    /** Roster names read so far, keyed `groupId/deviceId`. Copy-on-write so a session may read it from any thread. */
    private val rosterNames = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Reads group [groupId]'s roster names into [rosterNames]. A failed read leaves the fallback label, never a failed call. */
    private suspend fun warmRosterNames(groupId: String) {
        val names = try {
            groupRosterNames(groupId)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FlashLog.w("GROUP_CALL", "Roster names for group=$groupId unavailable: ${t.message}")
            return
        }
        if (names.isEmpty()) return
        rosterNames.update { current -> current + names.mapKeys { (id, _) -> "$groupId/$id" } }
    }

    /** The name resolver a group session uses: paired or discovered first, then the group's roster. */
    private fun groupNameResolver(groupId: String): (String) -> String? = { id ->
        peerNameResolver(id)?.ifBlank { null } ?: rosterNames.value["$groupId/$id"]
    }

    private suspend fun startIncomingGroup(peerId: String, frame: CallWireFrame.GroupInvite) {
        // The legs this device would open: every other member the invite names (at least the caller).
        val groupLegs = frame.members.count { it != localDeviceId }.coerceAtLeast(1)
        val probe = CallIceSource(relayOnly = userRelayOnly(), groupLegs = groupLegs)
        val firstIce = probe.resolve(peerId)
        // CALL-09 (review 2026-12-17): the caller's leg uses the resolution this check validated, not a second fetch that
        // could carry different credentials or TTL.
        val iceSource = CallIceSource(relayOnly = userRelayOnly(), initial = mapOf(peerId to firstIce), groupLegs = groupLegs)
        if (firstIce is CallIceResolution.Unavailable) {
            FlashLog.w("GROUP_CALL", "Incoming group call ${frame.callId} from $peerId declined: ICE route unavailable (reason=${firstIce.reason})")
            sendFrame(CallWireFrame.GroupDecline(callId = frame.callId, from = localDeviceId, groupId = frame.groupId), peerId)
            // Retries of this invite are stale now: one missed-call row, not one per retry.
            rememberEndedGroupCall(frame.callId)
            publishRefusedIncoming(
                callId = frame.callId,
                peerId = peerId,
                peerName = peerNameResolver(peerId)?.ifBlank { null } ?: frame.callerName,
                video = frame.video,
                groupId = frame.groupId,
            )
            return
        }
        val inboundRoute = GroupCallRouteSelector.resolveInboundRoute(
            inviteRequestsSfu = frame.sfu,
            localSupportsSfu = sfuClient != null && groupMediaKeyProvider != null,
            hubSupportsSfu = hubSupportsSfu(),
            hasGroupMediaKey = groupMediaKeyProvider?.currentKey(frame.groupId) != null,
        )
        if (inboundRoute == null) {
            FlashLog.w("GROUP_CALL", "Incoming SFU group call ${frame.callId} from $peerId declined: local/hub SFU or E2EE key unavailable")
            sendFrame(CallWireFrame.GroupDecline(callId = frame.callId, from = localDeviceId, groupId = frame.groupId), peerId)
            rememberEndedGroupCall(frame.callId)
            publishRefusedIncoming(
                callId = frame.callId,
                peerId = peerId,
                peerName = peerNameResolver(peerId)?.ifBlank { null } ?: frame.callerName,
                video = frame.video,
                groupId = frame.groupId,
            )
            return
        }
        warmRosterNames(frame.groupId)
        val session = FlashGroupCallSession(
            callId = frame.callId,
            groupId = frame.groupId,
            groupName = frame.callerName, // or groupId if name unavailable
            direction = FlashCallDirection.INCOMING,
            video = frame.video,
            localDeviceId = localDeviceId,
            localName = localName,
            scope = scope,
            sendFrame = { out, to -> sendGroupFrame(frame.groupId, out, to) },
            onEnded = ::onGroupSessionEnded,
            performanceMode = performanceMode,
            peerNameResolver = groupNameResolver(frame.groupId),
            isGroupMember = { id -> isGroupMember(id, frame.groupId) },
            networkBand = networkBand,
            smallerVideoForMany = smallerVideoForMany,
            prioritiseVoice = prioritiseVoice,
            screenCapture = screenCapture,
            iceConfigForPeer = iceSource::resolve,
            sfuIceConfig = iceSource::resolveSfu,
            hardwareVideoCodecs = ::hardwareVideoFor,
            sfuEnabled = inboundRoute == GroupCallRoute.CLOUDFLARE_SFU,
            sfuClient = sfuClient,
            groupMediaKeyProvider = groupMediaKeyProvider,
            sfuPcFactory = sfuPcFactory,
        )
        currentGroupSession = session
        observeGroupSession(session)
        session.startIncomingRinging(peerId = peerId, callerName = frame.callerName, members = frame.members)
    }

    private companion object {
        /** The same refusal is written to the log once a minute (see [logRefusal]). */
        const val REFUSAL_LOG_INTERVAL_MS = 60_000L

        /** What a caller reads on the tile of a roster member it cannot call (ERROR-095). */
        const val NOT_PAIRED_NOTE = "Not paired with you"

        /** What a caller reads on the tile of a member whose ICE route could not be resolved. */
        const val NO_USABLE_ROUTE_NOTE = "No usable call route"

        val NO_ROUTE = OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE

        /** How long an ended group call is remembered; longer than an invite rings (45 s) and its retries. */
        const val ENDED_CALL_MEMORY_MS = 120_000L
    }
}
