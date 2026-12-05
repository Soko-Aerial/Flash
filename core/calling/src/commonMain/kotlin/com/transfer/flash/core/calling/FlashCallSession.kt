package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.AudioStreamTrack
import com.shepeliev.webrtckmp.BundlePolicy
import com.shepeliev.webrtckmp.IceCandidate
import com.shepeliev.webrtckmp.IceServer
import com.shepeliev.webrtckmp.IceTransportPolicy
import com.shepeliev.webrtckmp.MediaDevices
import com.shepeliev.webrtckmp.MediaStream
import com.shepeliev.webrtckmp.MediaStreamTrackKind
import com.shepeliev.webrtckmp.OfferAnswerOptions
import com.shepeliev.webrtckmp.PeerConnection
import com.shepeliev.webrtckmp.PeerConnectionState
import com.shepeliev.webrtckmp.RtcConfiguration
import com.shepeliev.webrtckmp.RtcpMuxPolicy
import com.shepeliev.webrtckmp.RtpSender
import com.shepeliev.webrtckmp.SessionDescription
import com.shepeliev.webrtckmp.SessionDescriptionType
import com.shepeliev.webrtckmp.VideoStreamTrack
import com.shepeliev.webrtckmp.audioTracks
import com.shepeliev.webrtckmp.onConnectionStateChange
import com.shepeliev.webrtckmp.onEnded
import com.shepeliev.webrtckmp.onIceCandidate
import com.shepeliev.webrtckmp.onTrack
import com.shepeliev.webrtckmp.videoTracks
import com.transfer.flash.core.calling.model.FlashCallDirection
import com.transfer.flash.core.calling.model.FlashCameraProblem
import com.transfer.flash.core.calling.model.FlashCallEndReason
import com.transfer.flash.core.calling.model.FlashCallNotice
import com.transfer.flash.core.calling.model.FlashCallReactionKind
import com.transfer.flash.core.calling.model.FlashCallState
import com.transfer.flash.core.calling.model.FlashCallStats
import com.transfer.flash.core.calling.model.FlashCallUiState
import com.transfer.flash.core.calling.protocol.CallWireFrame
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.common.perf.FlashTransportProfile
import com.transfer.flash.core.common.perf.FlashVideoProfile
import com.transfer.flash.core.common.perf.ThermalGovernor
import com.transfer.flash.core.common.time.SystemTimeSource
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
/**
 * One 1:1 WebRTC call session (C7, ADR-025).
 *
 * Owns the [PeerConnection], local media (getUserMedia), the SDP/ICE exchange, and the
 * call state machine. Signaling frames are sent through [sendFrame] (host wires this to
 * the WS mesh) and delivered inbound through [onInboundFrame].
 *
 * The session is single-use: once [state] reaches [FlashCallState.ENDED] it cannot be
 * restarted; the host creates a new session per call.
 *
 * Media transport: WebRTC with EMPTY iceServers — Flash is LAN/hotspot-only, host
 * candidates connect on-link (ADR-025). No STUN/TURN.
 *
 * Verified against webrtc-kmp 0.125.11 commonMain/androidMain sources:
 * - `signalingState` is a plain property (not a Flow).
 * - `addTrack(track, vararg streams: MediaStream)`.
 * - `onTrack` emits [com.shepeliev.webrtckmp.TrackEvent] (track + streams list).
 * - `createOffer/createAnswer(options)` require [OfferAnswerOptions].
 * - SDP types are [SessionDescriptionType] (no "SdpType" in 0.125.11).
 * - `IceCandidate(sdpMid: String, ...)` — mid is non-null on the wire ("" when absent).
 * - `VideoStreamTrack.switchCamera()` is suspend.
 * - Permissions are checked at getUserMedia time (throws on missing).
 */
@OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)
public class FlashCallSession(
    public val callId: String,
    public val peerId: String,
    public val peerName: String,
    public val direction: FlashCallDirection,
    public val video: Boolean,
    /**
     * This device's id — every outbound frame's `from` field (protocol.md: `from` is
     * always the SENDER's device id; the WS session's peer id is the conversation).
     */
    private val localDeviceId: String,
    /** Local display name — the invite's `name` field. */
    private val localName: String,
    private val scope: CoroutineScope,
    private val sendFrame: suspend (CallWireFrame) -> Boolean,
    /** Called exactly once when the session terminates, on the session scope. */
    private val onEnded: (FlashCallSession) -> Unit = {},
    /**
     * Reads this device's performance tier (ERROR-033). Everything a weak device or a contended
     * radio cannot afford is derived from here: capture geometry, the encoder's bitrate window,
     * Opus packetization, the stats sampling rate and the three recovery windows below.
     *
     * A lambda for the same reasons as [prioritiseVoice] — a tier change (auto-detect resolving, or
     * the user pinning a mode) must reach the next call without re-wiring anything, and
     * `core:calling` must keep knowing nothing about DataStore (ADR-024).
     *
     * Defaults to [FlashPerformanceMode.HIGH], whose profiles are the pre-tiering constants, so a
     * caller that does not tier behaves as it did before.
     */
    private val performanceMode: () -> FlashPerformanceMode = { FlashPerformanceMode.HIGH },
    /**
     * The camera profile for this call. Defaults to the tier's; the desktop passes a lower one when
     * no tier is pinned, because its WebRTC build has no hardware video encoder
     * (`docs/audit/2026-12-04-webrtc-video-call-cpu-review.md` §3 item 1).
     */
    private val videoProfile: () -> FlashVideoProfile = { performanceMode().video },
    /**
     * Whether this call may negotiate hardware video codecs (H.264 first) instead of VP8 only: true
     * only when both devices advertised [FEATURE_HW_VIDEO] (see [CallSdp.applyCodecPolicy]).
     */
    private val hardwareVideoCodecs: () -> Boolean = { false },
    /**
     * Ring timeout for outgoing calls (ms) — auto NO_ANSWER hangup.
     *
     * Deliberately *not* tiered: this is how long a person is willing to let a phone ring, which
     * has nothing to do with how much RAM the phone has.
     */
    private val dialTimeoutMs: Long = 45_000L,
    /**
     * Grace window after ICE Disconnected before the call is declared lost (ms).
     *
     * Tier-sized, and the one recovery number that grew at *every* tier including HIGH: an ICE
     * restart now happens inside this window, and 5 s was not enough for one to complete on a
     * mesh roam (see [FlashTransportProfile.callDisconnectGraceMs]).
     */
    private val disconnectGraceMs: Long = performanceMode().transport.callDisconnectGraceMs,
    /**
     * Ceiling on the CONNECTING phase (ms). SDP+ICE on a LAN completes in well under a
     * second; if it has not, something is wrong (lost signaling frame, blocked ICE, peer
     * crash) and the call must fail VISIBLY instead of hanging on "Connecting…" forever.
     *
     * Longer at LOW: on a 2 GB handset the first `PeerConnectionFactory` init, the camera open and
     * the encoder init are all slow enough to eat a double-digit share of this budget.
     */
    private val connectTimeoutMs: Long = performanceMode().transport.callConnectTimeoutMs,
    /**
     * Reads the user's "Prioritise voice quality" setting (Settings, default on) — a lambda,
     * not a value, because it is consulted once a second for the life of the call and must
     * follow a mid-call flip of the switch.
     *
     * When it returns true, voice outranks video in the bandwidth allocator and
     * [CallQualityGovernor] trades picture away to keep speech intelligible. When false, both
     * senders keep WebRTC's symmetric defaults and the governor never runs.
     *
     * A lambda also keeps this module free of any persistence dependency (ADR-024): the host
     * owns the DataStore and passes a reader in.
     */
    private val prioritiseVoice: () -> Boolean = { true },
    /**
     * ADR-078: whether the peer advertised `cv1` (it can take a camera added mid-call). A lambda because the peer's
     * features are read from its live session and must not be asked for before the call is connected. The default
     * (false) hides the "Turn on camera" button, which is what a host that does not advertise `cv1` wants.
     */
    private val peerCanUpgrade: () -> Boolean = { false },
    /** ADR-102: what this device can present with. The default is the platform's capturer (desktop only today). */
    private val screenCapture: ScreenCaptureProvider = defaultScreenCaptureProvider(),
    /** The wall clock the screen-share rules read (the start counter and the first-frame watchdog); a test drives it. */
    private val shareNowMs: () -> Long = { SystemTimeSource.nowMs() },
    /** HR9: ICE servers + transport policy for off-LAN calls (default empty = host/LAN candidates only). */
    private val iceServers: List<IceServer> = emptyList(),
    private val iceTransportPolicy: IceTransportPolicy = IceTransportPolicy.All,
    /**
     * IceCandidatePoolSize for this call, resolved once by the host (see `CallIcePolicy`).
     *
     * Latched rather than re-resolved: WebRTC throws on `setConfiguration` when this value differs
     * from the one that was in force at `setLocalDescription`, and every mid-call refresh is wrapped
     * in `runCatching`, so a changed pool would silently drop the refreshed TURN credentials instead
     * of crashing. [latched] therefore stamps this value onto every refreshed configuration.
     */
    private val iceCandidatePoolSize: Int = 1,
    /** HR9: Initial TTL (seconds) for TURN credentials and optional mid-call ICE config refresher. */
    private val initialIceTtlSeconds: Long? = null,
    private val refreshIceConfig: (suspend () -> CallIceResolution)? = null,
) : FlashCallMedia {
    private val _state = MutableStateFlow(
        FlashCallUiState(
            callId = callId,
            peerId = peerId,
            peerName = peerName,
            direction = direction,
            video = video,
            state = if (direction == FlashCallDirection.OUTGOING) {
                FlashCallState.DIALING
            } else {
                FlashCallState.RINGING
            },
            // A video call is held at arm's length, so it starts on the speaker; a voice
            // call starts on the earpiece. The host applies the actual routing (ADR-025).
            speakerOn = video,
        ),
    )
    public val state: StateFlow<FlashCallUiState> = _state.asStateFlow()

    private val _stats = MutableStateFlow<FlashCallStats?>(null)

    /**
     * Live transport metrics, resampled every second while the call is connected; null
     * before the first sample and after teardown.
     *
     * This is the call screen's latency readout. Sampling is driven from here rather than
     * from the UI because `getStats()` needs the [PeerConnection], which the UI never sees,
     * and because a metric stream that survives recomposition must not be owned by a
     * composable.
     */
    override val stats: StateFlow<FlashCallStats?> = _stats.asStateFlow()

    private val _localVideoStreamTrack = MutableStateFlow<VideoStreamTrack?>(null)

    /**
     * Local camera track — OBSERVABLE, because the renderer that binds it is composed
     * before the track can possibly exist.
     *
     * This used to be a plain getter, i.e. a snapshot: the call screen read it once at
     * composition time, got null (media takes ~130 ms to start, the screen appears
     * immediately) and nothing ever told it to look again. Null for audio calls and after
     * [releaseMedia].
     */
    override val localVideoStreamTrack: StateFlow<VideoStreamTrack?> = _localVideoStreamTrack.asStateFlow()

    private val _remoteVideoStreamTrack = MutableStateFlow<VideoStreamTrack?>(null)

    /**
     * Remote camera track, published from [PeerConnection.onTrack].
     *
     * Fed from the event's own track rather than `event.streams.first().videoTracks`:
     * webrtc-kmp builds a FRESH wrapper [MediaStream] on every `onAddTrack` callback out
     * of whatever the native stream holds at that instant, so the audio callback's wrapper
     * carries no video track at all and the ordering of the two callbacks decides whether
     * a stream snapshot ever contains video. The track in hand always does.
     */
    override val remoteVideoStreamTrack: StateFlow<VideoStreamTrack?> = _remoteVideoStreamTrack.asStateFlow()

    private var peerConnection: PeerConnection? = null
    private var localStream: MediaStream? = null
    private var remoteAudio: AudioStreamTrack? = null
    private var currentIceConfig: RtcConfiguration = latched(
        RtcConfiguration(
            iceServers = iceServers,
            iceTransportPolicy = iceTransportPolicy,
            bundlePolicy = BundlePolicy.MaxBundle,
            rtcpMuxPolicy = RtcpMuxPolicy.Require,
            iceCandidatePoolSize = iceCandidatePoolSize,
        ),
    )

    /**
     * Stamps the pool this call started with onto [config].
     *
     * A refreshed resolution recomputes the pool from current settings and device tier, but JSEP
     * forbids changing it after `setLocalDescription`. Passing the changed value to
     * `setConfiguration` would throw and (because the call sites swallow exceptions) lose the
     * refreshed TURN credentials, so the latched value wins for the life of the connection.
     */
    private fun latched(config: RtcConfiguration): RtcConfiguration =
        if (config.iceCandidatePoolSize == iceCandidatePoolSize) {
            config
        } else {
            config.copy(iceCandidatePoolSize = iceCandidatePoolSize)
        }

    private var iceRenewalJob: Job? = null

    /**
     * Our own RTP senders, kept because tuning them is not a one-shot act (D8).
     *
     * The audio sender used to be thrown away — `pc.addTrack(...)`'s return value was simply
     * unused — which meant voice had no priority, no ceiling and no way to be protected. The
     * video sender is retained so the governor can retune it once a second without walking
     * `pc.getSenders()`.
     */
    private var audioSender: RtpSender? = null
    private var videoSender: RtpSender? = null

    /**
     * Whether this call carries video right now. [video] is what the call was placed as (the call log and the invite
     * keep it); a voice call becomes a video call mid-call (ADR-078) when either end adds a camera, so every rule that
     * is about "is there video in this call" reads this instead.
     */
    @Volatile
    private var videoActive: Boolean = video

    /**
     * ADR-078 retry state. The CALLER owes an offer for a video section that was added ([upgradeOfferPending]); it stays
     * set until an offer is delivered, and is tried again when the connection or signaling comes back (an ICE restart or
     * a lost session swallows the first try). The CALLEE repeats its `vu=1` request on every status
     * ([upgradeRequestPending]) until an answer to an offer with a video section has gone out.
     */
    @Volatile
    private var upgradeOfferPending: Boolean = false

    @Volatile
    private var upgradeRequestPending: Boolean = false

    /** Caller: a video offer went out and its answer has not come back. A repeated `vu=1` in that window is not a new request. */
    @Volatile
    private var videoOfferAwaitingAnswer: Boolean = false

    /** Decides when to trade video away for voice. Pure; see [CallQualityGovernor]. */
    private val governor = CallQualityGovernor(
        recoveryCooldownMs = 8_000L,
        nowMs = { SystemTimeSource.nowMs() },
    )

    /** The governor's rung last applied, so a peer's data saver can re-apply it without waiting for the next verdict. */
    @Volatile
    private var concession: VideoConcession = VideoConcession.FULL

    /** The last "stats flow" state logged (null: none yet) and when, in report microseconds. */
    private var lastStatsFlowing: Boolean? = null
    private var lastStatsFlowLogUs: Long = 0L

    /** Device-load step-down (CPU and heat), combined with [concession]. Media thread only. */
    private val loadGovernor = CallLoadGovernor()

    @Volatile
    private var loadStep: LoadStep = LoadStep.NONE
    private var lastCpuNanos: Long? = null
    private var lastCpuAtMs: Long = 0L

    /** What the other end's controls say (ADR-067): mic, camera, hand, data saver, reactions. */
    private val statusBook = CallStatusBook()

    // ---- ADR-102 screen share: the presenter side. See docs/calling/SCREEN-SHARE-DESIGN.md.
    private val shareArbiter = ShareArbiter(localDeviceId, shareNowMs)
    private val shareRun = ScreenShareRun(screenCapture, nowMs = shareNowMs)

    /** Serialises start and stop, so a second tap or a take-over never interleaves with an opening capture. */
    private val shareMutex = Mutex()

    /** The camera track kept (disabled) during a share when the camera was off; null when it was stopped or never there. */
    private var cameraStashedForShare: VideoStreamTrack? = null

    /** The camera was on when the share began, so it is opened again when the share ends. */
    private var cameraWasOnBeforeShare = false
    private var shareWatchdogJob: Job? = null

    /** A share was stated once, so later statuses say `ss=0` too (an older peer ignores it; a newer one needs the end). */
    @Volatile
    private var shareAnnounced = false

    /** Local microphone track once media is started; null before/after. Not public: an audio
     *  track is not renderable, so nothing outside this module has a use for it. */
    private val localAudioStreamTrack: AudioStreamTrack? get() = localStream?.audioTracks?.firstOrNull()

    /** ICE candidates that arrived before the remote description was set (trickle buffer). */
    private val pendingIce = mutableListOf<IceCandidate>()
    private val iceMutex = Mutex()

    /**
     * Serialises the signaling state machine: media startup vs. inbound frames.
     *
     * The bug this closes: [accept] used to announce readiness (send `Accept`) and only
     * THEN await [startMedia]. The caller offers the instant it sees `Accept` — one LAN
     * RTT (~2 ms) — while `getUserMedia` plus the first `PeerConnectionFactory` init take
     * >100 ms. So the offer landed while `peerConnection` was still null, [onOffer]
     * returned silently, no answer was ever produced, and BOTH devices sat in CONNECTING
     * forever. Media now starts before `Accept` leaves the device, and inbound signaling
     * waits behind media startup instead of racing it.
     */
    private val signalMutex = Mutex()

    /**
     * Serializes media acquisition against native teardown: the next call's [startMedia] cannot
     * enter while the previous call's [releaseMedia] is still inside `close()`/track-stop, and
     * vice versa. Both already run on the single media thread (ordering), but a suspend point
     * inside either could otherwise interleave them on that thread (atomicity) — and cross-thread
     * end()/acquire pairs (UI hangup vs inbound-answer acquire) have no dispatcher ordering at
     * all. Non-reentrant by construction: holders never call a locking entry point (see
     * [releaseMediaLocked]).
     */
    private val mediaLifecycleMutex = Mutex()

    /**
     * Confines [block] to [callMediaDispatcher]: every native WebRTC touch in this session
     * goes through here. Hosts call into the session from UI threads, IO-pool collectors and
     * timer jobs; without this each of those would drive WASAPI/COM from a different OS
     * thread (silent buzz + dead capture on Windows). Nesting is safe — `withContext` on
     * the media thread from the media thread suspends and re-queues.
     */
    private suspend fun <T> onMediaThread(block: suspend CoroutineScope.() -> T): T =
        withContext(callMediaDispatcher, block)

    /**
     * Signaling frames that arrived before the [PeerConnection] existed. Replayed in
     * order once media is up — never dropped: a dropped offer is an unrecoverable call
     * that hangs in CONNECTING, which is exactly the failure this session is designed
     * to make impossible.
     *
     * Copy-on-write because [end] can clear it from a WebRTC callback thread while the
     * signaling path is appending under [signalMutex].
     */
    private val deferredFrames = SyncList<CallWireFrame>()

    private val eventJobs = SyncList<Job>()
    private var dialTimeoutJob: Job? = null
    private var connectTimeoutJob: Job? = null
    private var disconnectGraceJob: Job? = null
    private var signalingGraceJob: Job? = null
    private var statsJob: Job? = null

    /**
     * Override point for the `getStats()` sampler's dispatcher (tests). Defaults to
     * [callMediaDispatcher] at arming: the sampler's `getStats()` is a native call and belongs
     * on the pinned media thread, and sharing that thread keeps the sampler off the host's
     * transfer/crypto/Room pools (the S2e rationale, now satisfied without a second thread).
     * Nulled in [releaseMedia]; a finished call holds no thread.
     */
    private var statsDispatcher: CoroutineDispatcher? = null

    /**
     * Wall clock of the last ICE restart offer, so a link that flaps cannot become an offer storm.
     *
     * Deliberately survives a recovery episode rather than resetting with it: two `Disconnected`
     * transitions one second apart are one bad link, not two independent failures, and the second
     * one has nothing new to offer the peer.
     */
    private var lastIceRestartAtMs: Long = 0L

    /** Previous stats sample, for differencing byte counters into a bitrate. */
    private var lastStatsAtUs: Long = 0L
    private var lastBytesReceived: Long = 0L
    private var lastBytesSent: Long = 0L
    /** Previous mic witnesses (see sampleStats): split "no frames" from "silent frames". */
    private var lastAudioEnergy: Long = 0L
    private var lastAudioDurationS: Double = 0.0
    /**
     * One-shot report-shape dump, reset per arming. webrtc-java's report field names are
     * assumed (not verified) identical to Android's libwebrtc — if the desktop badge stays
     * empty while calls connect, this line says whether the fields exist at all and whether
     * any bytes are moving in either direction.
     */
    private var loggedReportShape: Boolean = false

    /** Device-test logging (`CALL_DIAG`), fed by the stats sampler. */
    private val diagnostics = CallDiagnostics()
    private var loggedVideoCodecs: String? = null

    /**
     * Previous packet counters, and the loss fraction over the LAST interval only.
     *
     * [FlashCallStats.packetLoss] is cumulative over the whole call — right for a readout, wrong
     * for a control loop, because a cumulative fraction can only be paid down and one early
     * burst would pin the governor at its lowest rung forever.
     */
    private var lastPacketsLost: Long = 0L
    private var lastPacketsReceived: Long = 0L
    private var lastIntervalLoss: Double? = null
    private var ended = false

    // ------------------------------------------------------------------ outbound

    /**
     * OUTGOING call entry point: sends the invite. The host calls this after creating
     * the session; media is NOT started until the callee accepts (permissions are only
     * requested once the call is actually going ahead).
     */
    public suspend fun startOutgoing(): Boolean {
        check(direction == FlashCallDirection.OUTGOING) { "startOutgoing on incoming session" }
        val sent = sendFrame(
            CallWireFrame.Invite(
                callId = callId,
                from = localDeviceId,
                callerName = localName,
                video = video,
            ),
        )
        if (!sent) {
            end(FlashCallEndReason.ERROR, notifyPeer = false)
            return false
        }
        dialTimeoutJob = scope.launch {
            delay(dialTimeoutMs)
            if (_state.value.state == FlashCallState.DIALING) {
                end(FlashCallEndReason.NO_ANSWER, notifyPeer = true)
            }
        }
        return true
    }

    /**
     * INCOMING call: local user accepted. Starts media + WebRTC FIRST, then sends accept,
     * then waits for the caller's offer. Returns false if media could not start
     * (permissions denied / device error) — the session is ended in that case.
     *
     * Ordering is load-bearing: the caller sends its offer as soon as it sees `Accept`,
     * so the [PeerConnection] must already exist when that frame goes out. Any frame that
     * still races in (duplicate accept, early ICE) is buffered by [onInboundFrame] and
     * replayed here.
     */
    public suspend fun accept(audioOnly: Boolean = false): Boolean = signalMutex.withLock {
        if (_state.value.state != FlashCallState.RINGING) return@withLock false
        // CONNECTING before the slow media start: a second Accept tap becomes a no-op and
        // the UI stops advertising a call we have already answered.
        updateState { it.copy(state = FlashCallState.CONNECTING) }
        armConnectTimeout()
        val mediaFailure = startMedia(audioOnly)
        if (mediaFailure != null) {
            FlashLog.w("CALL", "accept: media start failed ($mediaFailure), declining call=$callId")
            // Tell the caller explicitly — otherwise it rings until its dial timeout.
            sendFrame(CallWireFrame.Decline(callId = callId, from = localDeviceId))
            end(mediaFailure, notifyPeer = false)
            return@withLock false
        }
        if (!sendFrame(CallWireFrame.Accept(callId = callId, from = localDeviceId))) {
            FlashLog.w("CALL", "accept: Accept frame could not be sent, call=$callId")
            end(FlashCallEndReason.ERROR, notifyPeer = false)
            return@withLock false
        }
        replayDeferredFrames()
        true
    }

    /** INCOMING call: local user declined. */
    public suspend fun decline() {
        if (_state.value.state != FlashCallState.RINGING) return
        try {
            sendTeardownFrame(CallWireFrame.Decline(callId = callId, from = localDeviceId))
        } finally {
            // RVW22 F42: the local teardown is not a consequence of the frame getting out. A signaling
            // send that throws (the socket died under the call) must leave this device hung up, not
            // ringing with no way to answer.
            end(FlashCallEndReason.NORMAL, notifyPeer = false)
        }
    }

    /** Either side: hang up an in-progress call. */
    public suspend fun hangUp() {
        if (_state.value.state == FlashCallState.ENDED) return
        try {
            sendTeardownFrame(CallWireFrame.Hangup(callId = callId, from = localDeviceId))
        } finally {
            // RVW22 F42: same rule as decline() — no timer rescues a hangup, so a thrown send would
            // otherwise strand the user on the call screen for good.
            end(FlashCallEndReason.NORMAL, notifyPeer = false)
        }
    }

    /**
     * Sends a frame whose only job is to tell the peer, without letting a transport failure escape into
     * the caller's teardown path (RVW22 F42). Callers run their local cleanup in a `finally`, so a
     * [CancellationException] is rethrown after that cleanup rather than swallowed.
     */
    private suspend fun sendTeardownFrame(frame: CallWireFrame) {
        try {
            sendFrame(frame)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FlashLog.w(
                "CALL",
                "teardown frame ${frame::class.simpleName} not sent call=$callId: ${t.message}",
            )
        }
    }

    /**
     * Toggle local mic mute. Returns the new muted state; no-op (returns current) without media.
     *
     * The UI state flips synchronously so the button never lies; the native `enabled` flip hops
     * to the media thread (this is called straight from UI callbacks). A teardown racing the hop
     * finds no track and the runCatching drops it — mute-after-hangup is meaningless anyway.
     */
    public fun toggleMute(): Boolean {
        val muted = !_state.value.micMuted
        updateState { it.copy(micMuted = muted) }
        val track = localAudioStreamTrack
        if (track != null) {
            scope.launch(callMediaDispatcher) {
                runCatching { track.enabled = !muted }
            }
        }
        sendStatus()
        return muted
    }

    /**
     * Toggle local camera on/off (video calls). Same optimistic-state + pinned-native shape
     * as [toggleMute].
     */
    public fun toggleCamera(): Boolean {
        val current = _state.value
        // ADR-102: the camera is off for the whole share (the button is disabled); it comes back when the share ends.
        if (shareRun.machine.busy) return current.cameraOff
        // ERROR-105: the camera stopped, so the button opens it again (a new capture) instead of unmuting a dead track.
        if (current.cameraNeedsRestart()) {
            scope.launch { restartCamera() }
            return true
        }
        // Joined without a camera, so there is nothing to switch on; the button must not claim otherwise.
        if (current.cameraOff && _localVideoStreamTrack.value == null) return true
        val off = !current.cameraOff
        updateState { it.copy(cameraOff = off, cameraProblem = null) }
        val track = _localVideoStreamTrack.value
        if (track != null) {
            scope.launch(callMediaDispatcher) {
                try {
                    track.enabled = !off
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    FlashLog.e("CALL", "toggleCamera: could not set camera enabled=${!off} call=$callId", t)
                    reportCameraProblem(FlashCameraProblem.FAILED)
                }
            }
        }
        sendStatus()
        return off
    }

    /**
     * ERROR-105: shows [problem] on the call screen. A stopped camera ([FlashCameraProblem.FAILED]) also turns the
     * camera off and tells the peer, so their tile stops waiting for a picture; a failed switch clears itself.
     */
    internal fun reportCameraProblem(problem: FlashCameraProblem) {
        if (ended) return
        FlashLog.w("CALL", "camera problem=$problem call=$callId")
        updateState { it.withCameraProblem(problem) }
        if (problem == FlashCameraProblem.FAILED) {
            sendStatus()
        } else {
            scope.launch {
                delay(SWITCH_PROBLEM_CLEAR_MS)
                updateState { if (it.cameraProblem == problem) it.copy(cameraProblem = null) else it }
            }
        }
    }

    /**
     * ERROR-105: the local camera track ended while the camera was meant to be on (another app took it, it was
     * unplugged, the driver failed). webrtc-kmp turns the capturer's error into `stop()` and drops the message, so the
     * track's end is the only signal there is. Removed with the other event jobs when the call's media is released.
     */
    private fun watchLocalCamera(track: VideoStreamTrack) {
        eventJobs.add(
            scope.launch(callMediaDispatcher) {
                track.onEnded.first()
                if (_localVideoStreamTrack.value === track) reportCameraProblem(FlashCameraProblem.FAILED)
            },
        )
    }

    /**
     * ERROR-105: opens the camera again after it stopped and hands the new track to the sender (`replaceTrack`: no
     * renegotiation, the peer's video m-line is unchanged). Any failure leaves the problem on screen.
     */
    private suspend fun restartCamera() {
        val opened = mediaLifecycleMutex.withLock {
            onMediaThread {
                if (ended) return@onMediaThread false
                val sender = videoSender ?: return@onMediaThread false
                val profile = videoProfile()
                try {
                    val temporary = MediaDevices.getUserMedia {
                        video {
                            width(profile.captureWidth)
                            height(profile.captureHeight)
                            frameRate(profile.captureFps.toDouble())
                        }
                    }
                    val fresh = temporary.videoTracks.firstOrNull()
                    if (fresh == null) {
                        temporary.release()
                        return@onMediaThread false
                    }
                    // The track moves to the call's own stream; the temporary one is only a container.
                    temporary.removeTrack(fresh)
                    temporary.release()
                    sender.replaceTrack(fresh)
                    val stale = _localVideoStreamTrack.value
                    localStream?.let { stream ->
                        stale?.let { runCatching { stream.removeTrack(it) } }
                        stream.addTrack(fresh)
                    }
                    // Publish the new track before stopping the old one: the old track's watcher only reports
                    // when its track is still the published one.
                    _localVideoStreamTrack.value = fresh
                    runCatching { stale?.stop() }
                    watchLocalCamera(fresh)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    FlashLog.e("CALL", "restartCamera failed call=$callId", t)
                    false
                }
            }
        }
        if (opened) {
            updateState { it.copy(cameraOff = false, cameraProblem = null) }
            sendStatus()
        } else {
            reportCameraProblem(FlashCameraProblem.FAILED)
        }
    }

    // ------------------------------------------------------------------ screen share (ADR-102)

    /** What this device can present, screens first. Empty when the platform cannot or lists nothing. */
    public suspend fun listShareSources(): List<ShareSource> {
        if (!screenCapture.supported) return emptyList()
        return try {
            onMediaThread { screenCapture.listSources() }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FlashLog.w("CALL", "share: could not list sources: ${t.message}")
            emptyList()
        }
    }

    /** True when the system asks which screen to share (Wayland), see [FlashCalling.shareUsesSystemPicker]. */
    public val shareUsesSystemPicker: Boolean get() = screenCapture.usesSystemPicker

    /**
     * Starts presenting [source] to the peer: the screen replaces the camera picture on the existing video connection
     * (`replaceTrack`, no renegotiation), the camera device is released, and the peer is told (`ss=1`). False when it did
     * not start. If the peer is presenting already it is taken over only with [takeOver].
     */
    public suspend fun startScreenShare(source: ShareSource, quality: ShareQuality, takeOver: Boolean): Boolean {
        refreshShareAvailability()
        if (!_state.value.canShareScreen) return false
        if (shareArbiter.remotePresenter != null && !takeOver) {
            updateState { it.copy(shareNotice = FlashShareNotice.SOMEONE_PRESENTING) }
            return false
        }
        return shareMutex.withLock { startShareLocked(source, quality) }
    }

    private suspend fun startShareLocked(source: ShareSource, quality: ShareQuality): Boolean {
        val startedAt = shareArbiter.nextStart(shareNowMs())
        if (!shareRun.machine.begin(source.title, startedAt, quality)) return false
        shareArbiter.setLocal(startedAt)
        FlashLog.i("CALL", "share: starting source=${source.kind} quality=$quality call=$callId")
        updateState {
            it.copy(
                sharing = true,
                shareStarting = true,
                shareSourceTitle = source.title,
                shareQuality = quality,
                shareWatchers = 0,
                shareLowered = false,
                shareNotice = null,
            )
        }
        var cancelled: CancellationException? = null
        val opened = try {
            mediaLifecycleMutex.withLock { onMediaThread { openShareLocked(source) } }
        } catch (e: CancellationException) {
            // The caller's scope ended mid-open (S4): the rollback below still runs, on the media thread, then this rethrows.
            cancelled = e
            false
        } catch (t: Throwable) {
            FlashLog.e("CALL", "share: could not start call=$callId", t)
            false
        }
        if (!opened || ended) {
            // The capture may be half open: close it, put the camera back, tell nobody (nothing was announced yet).
            // Not cancellable: a cancelled caller must not leave the machine in STARTING or the capture running.
            withContext(NonCancellable) {
                shareRun.machine.fail()
                shareArbiter.setLocal(null)
                mediaLifecycleMutex.withLock { onMediaThread { closeShareLocked() } }
                shareRun.machine.finished()
                updateState {
                    it.copy(
                        sharing = false,
                        shareStarting = false,
                        shareSourceTitle = null,
                        shareNotice = if (cancelled == null) FlashShareNotice.FAILED else it.shareNotice,
                    )
                }
                if (cameraWasOnBeforeShare && !ended) restartCameraAfterShare()
                cameraWasOnBeforeShare = false
            }
            cancelled?.let { throw it }
            return false
        }
        shareRun.machine.ready()
        updateState { it.copy(shareStarting = false, shareWatchers = if (statusBook.wantsVideo(peerId)) 1 else 0) }
        sendStatus()
        armShareWatchdog()
        return true
    }

    /** Media thread, lifecycle lock held. Opens the capture, puts it on the sender and releases the camera. */
    private suspend fun openShareLocked(source: ShareSource): Boolean {
        if (ended) return false
        val sender = videoSender ?: return false
        val handle = shareRun.open(source)
        try {
            handle.sendOn(sender)
        } catch (t: Throwable) {
            shareRun.close()
            throw t
        }
        // The camera: published empty first, so its end-watcher (which reports only while its track is published) stays quiet.
        val camera = _localVideoStreamTrack.value
        cameraWasOnBeforeShare = camera != null && !_state.value.cameraOff
        cameraStashedForShare = null
        if (camera != null) {
            _localVideoStreamTrack.value = null
            if (cameraWasOnBeforeShare) {
                runCatching { localStream?.removeTrack(camera) }
                runCatching { camera.stop() }
            } else {
                cameraStashedForShare = camera
            }
        }
        tuneShareSender(sender)
        return true
    }

    /**
     * Stops presenting and puts the camera back. Safe to call twice; a call that is not presenting is a no-op.
     * Order (ERROR-123): the screen comes off the sender, then the capture stops, then the camera returns.
     */
    public suspend fun stopScreenShare() {
        stopShare(ShareStopReason.USER)
    }

    private suspend fun stopShare(reason: ShareStopReason) {
        shareMutex.withLock {
            if (!shareRun.machine.end()) return
            FlashLog.i("CALL", "share: stopping reason=$reason call=$callId")
            shareWatchdogJob?.cancel()
            shareArbiter.setLocal(null)
            val notice = when (reason) {
                ShareStopReason.TAKEN_OVER -> FlashShareNotice.TAKEN_OVER
                ShareStopReason.SOURCE_LOST -> FlashShareNotice.SOURCE_LOST
                ShareStopReason.NO_FRAMES -> FlashShareNotice.NO_FRAMES
                ShareStopReason.FAILED -> FlashShareNotice.FAILED
                ShareStopReason.USER, ShareStopReason.CALL_ENDED -> null
            }
            // The UI comes first: the indicator must not outlive the share by the time the native stop takes.
            updateState {
                it.copy(
                    sharing = false,
                    shareStarting = false,
                    shareSourceTitle = null,
                    shareWatchers = 0,
                    shareLowered = false,
                    shareNotice = notice ?: it.shareNotice,
                )
            }
            // Not cancellable (S1): whoever cancelled the caller, the screen must come off the sender, the capture must
            // stop and the machine must reach IDLE, or the share is stuck in STOPPING for the rest of the call.
            try {
                withContext(NonCancellable) {
                    mediaLifecycleMutex.withLock { onMediaThread { closeShareLocked() } }
                }
            } catch (t: Throwable) {
                FlashLog.e("CALL", "share: stop failed call=$callId", t)
            } finally {
                shareRun.machine.finished()
                shareRun.strain.reset()
            }
        }
        sendStatus()
        if (cameraWasOnBeforeShare && !ended) restartCameraAfterShare()
        cameraWasOnBeforeShare = false
    }

    /** Media thread, lifecycle lock held. The screen leaves the sender, the capture stops, a kept camera returns. */
    private suspend fun closeShareLocked() {
        val sender = videoSender
        // The kept camera, or the one still published when the share never got as far as touching it; nothing when the
        // call is over (the screen still leaves the sender first, ADR-102 D10).
        val replacement = if (ended) null else cameraStashedForShare ?: _localVideoStreamTrack.value
        shareRun.closeAfter { sender?.replaceTrack(replacement) }
        val camera = cameraStashedForShare
        cameraStashedForShare = null
        if (camera != null && !ended) {
            _localVideoStreamTrack.value = camera
        }
        if (!ended) videoSender?.let { tuneVideoSender(it) }
    }

    /** The camera was on before the share: open it again (a new capture, handed to the sender with `replaceTrack`). */
    private suspend fun restartCameraAfterShare() {
        FlashLog.i("CALL", "share: reopening the camera call=$callId")
        restartCamera()
    }

    /** ADR-102: first-frame watchdog, then a re-tune once the captured size is known or changes. */
    private fun armShareWatchdog() {
        shareWatchdogJob?.cancel()
        shareWatchdogJob = scope.launch {
            while (!ended && shareRun.machine.sharing) {
                delay(SHARE_WATCHDOG_MS)
                when (shareRun.check()) {
                    ScreenShareRun.Check.OK -> Unit
                    ScreenShareRun.Check.RETUNE -> onMediaThread { tuneShareSender(videoSender) }
                    ScreenShareRun.Check.SOURCE_LOST -> {
                        // Android ended the capture itself (status-bar chip / locked screen): nothing is being sent any
                        // more, so this is a stop, not a pause. The notice says the share ended.
                        FlashLog.i("CALL", "share: the platform ended the capture, stopping call=$callId")
                        scope.launch { stopShare(ShareStopReason.SOURCE_LOST) }
                        return@launch
                    }
                    ScreenShareRun.Check.NO_FRAMES -> {
                        FlashLog.w("CALL", "share: no frame within ${ShareLadder.FIRST_FRAME_TIMEOUT_MS} ms, stopping call=$callId")
                        // On the session scope, NOT as a child of this job: stopShare cancels this job (S1).
                        scope.launch { stopShare(ShareStopReason.NO_FRAMES) }
                        return@launch
                    }
                }
            }
        }
    }

    /** The stats sampler's word on whether the computer keeps up; a verdict change re-tunes the share one rung. */
    private fun onShareStatsSample(strained: Boolean) {
        if (!shareRun.strain.onSample(strained)) return
        val struggling = shareRun.strain.struggling
        FlashLog.i("CALL", "share: struggling=$struggling call=$callId")
        updateState { it.copy(shareLowered = struggling) }
        tuneShareSender(videoSender)
    }

    /** Applies the share ladder's rung (and the governor's scaling) to [sender]. Best effort, like every tuning. */
    private fun tuneShareSender(sender: RtpSender?) {
        val target = sender ?: return
        try {
            val applied = target.applyVideoTuning(
                shareRun.legTuning(
                    watchers = 1,
                    askedHeight = null,
                    // A peer on data saver wants no video, and the governor can pause it to protect the voice.
                    active = statusBook.wantsVideo(peerId),
                    concession = concession,
                    demoteForVoice = prioritiseVoice(),
                ),
            )
            val rung = shareRun.profile(1)
            FlashLog.i(
                "CALL",
                "share tuned applied=$applied rung=${rung.level} ${rung.maxHeight}p fps=${rung.fps} " +
                    "max=${rung.maxBitrateKbps}kbps source=${shareRun.handle?.width}x${shareRun.handle?.height}",
            )
        } catch (t: Throwable) {
            FlashLog.w("CALL", "share tuning failed: ${t.message}")
        }
    }

    /** Remembers the quality for the share (also while presenting: the rung changes at the next tuning). */
    public fun setShareQuality(quality: ShareQuality) {
        shareRun.machine.setQuality(quality)
        updateState { it.copy(shareQuality = quality) }
        if (shareRun.machine.sharing) scope.launch(callMediaDispatcher) { tuneShareSender(videoSender) }
    }

    public fun dismissShareNotice() {
        updateState { if (it.shareNotice == null) it else it.copy(shareNotice = null) }
    }

    /** ADR-067: raises or lowers this device's hand and tells the peer. */
    public fun setHandRaised(raised: Boolean) {
        if (_state.value.handRaised == raised) return
        updateState { it.copy(handRaised = raised) }
        sendStatus()
    }

    /**
     * ADR-067: shows [kind] on both screens. False when the call is not live or the sender's own gap
     * ([CallStatusBook.MIN_REACTION_GAP_MS]) has not passed.
     */
    public fun sendReaction(kind: FlashCallReactionKind): Boolean {
        if (!statusFlows()) return false
        val seq = statusBook.nextLocalSeq() ?: return false
        statusBook.addLocal(localDeviceId, kind)
        updateState { it.copy(reactions = statusBook.activeReactions()) }
        scheduleReactionExpiry()
        sendStatus(reaction = kind, reactionSeq = seq)
        return true
    }

    /**
     * ADR-067 data saver: this device stops receiving video. The peer is told (`rv=0`) and stops encoding for us,
     * which is what saves the data; the picture is also hidden here at once by the state flag. A voice call has no
     * video to save, so it is a no-op there.
     */
    public fun setDataSaver(on: Boolean) {
        if (!videoActive || _state.value.dataSaver == on) return
        updateState { it.copy(dataSaver = on) }
        sendStatus()
    }

    /** Switch front/back camera (video calls). No-op without a video track. */
    public suspend fun switchCamera() {
        try {
            onMediaThread { _localVideoStreamTrack.value?.switchCamera() }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // ERROR-105: "No other camera available" / "Switch camera failed" used to vanish into the host's launch.
            FlashLog.e("CALL", "switchCamera failed call=$callId", t)
            reportCameraProblem(FlashCameraProblem.SWITCH_FAILED)
        }
    }

    /**
     * ADR-078: sets [FlashCallUiState.canUpgradeToVideo]. A live call, a peer that advertised `cv1`, and no local camera
     * track yet (a voice call, or a video call this device joined without a camera) make the "Turn on camera" button.
     */
    private fun refreshUpgradeOffer() {
        updateState {
            // ADR-102: during a share the local preview is empty on purpose; that is not "no camera".
            val offer = it.state == FlashCallState.ACTIVE && _localVideoStreamTrack.value == null && peerCanUpgrade() &&
                !shareRun.machine.busy && cameraStashedForShare == null
            if (it.canUpgradeToVideo == offer) it else it.copy(canUpgradeToVideo = offer)
        }
        refreshShareAvailability()
    }

    /** ADR-102: sets [FlashCallUiState.canShareScreen]: a capturer, a live call, and a video connection to put it on. */
    private fun refreshShareAvailability() {
        val can = screenCapture.supported && _state.value.state == FlashCallState.ACTIVE && videoActive &&
            videoSender != null && !ended
        updateState { if (it.canShareScreen == can) it else it.copy(canShareScreen = can) }
    }

    /**
     * ADR-078: adds this device's camera to a live call that has none of its own (the host has asked for the CAMERA
     * permission first). The track is added to the existing connection, so the video section is negotiated again: the
     * caller offers at once, the callee asks the caller to (`Status.vu`), and there is still only one offerer.
     *
     * Returns false and leaves the call exactly as it was when the camera cannot be opened ([FlashCameraProblem.UPGRADE_FAILED]).
     */
    public suspend fun upgradeToVideo(): Boolean {
        if (!_state.value.canUpgradeToVideo) return false
        val opened = mediaLifecycleMutex.withLock {
            onMediaThread {
                val pc = peerConnection
                val stream = localStream
                if (ended || pc == null || stream == null || _localVideoStreamTrack.value != null) return@onMediaThread false
                val profile = videoProfile()
                try {
                    val temporary = MediaDevices.getUserMedia {
                        video {
                            width(profile.captureWidth)
                            height(profile.captureHeight)
                            frameRate(profile.captureFps.toDouble())
                        }
                    }
                    val fresh = temporary.videoTracks.firstOrNull()
                    if (fresh == null) {
                        temporary.release()
                        return@onMediaThread false
                    }
                    // The track moves to the call's own stream; the temporary one is only a container.
                    temporary.removeTrack(fresh)
                    temporary.release()
                    stream.addTrack(fresh)
                    val sender = pc.addTrack(fresh, stream)
                    videoSender = sender
                    tuneVideoSender(sender)
                    _localVideoStreamTrack.value = fresh
                    watchLocalCamera(fresh)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    FlashLog.e("CALL", "upgradeToVideo: camera could not be added call=$callId", t)
                    false
                }
            }
        }
        if (!opened) {
            reportCameraProblem(FlashCameraProblem.UPGRADE_FAILED)
            return false
        }
        FlashLog.i("CALL", "camera added to the call call=$callId direction=$direction")
        videoActive = true
        updateState { it.copy(video = true, cameraOff = false, cameraProblem = null, notice = null, canUpgradeToVideo = false) }
        if (direction == FlashCallDirection.OUTGOING) {
            upgradeOfferPending = true
            offerVideoUpgrade()
            sendStatus()
        } else {
            upgradeRequestPending = true
            sendStatus(videoUpgrade = true)
        }
        return true
    }

    /** ADR-078: the connection or signaling is back; a caller that still owes the video offer sends it now. */
    private fun retryUpgradeOffer() {
        if (ended || !upgradeOfferPending || direction != FlashCallDirection.OUTGOING) return
        FlashLog.i("CALL", "retrying the video upgrade offer call=$callId")
        scope.launch { offerVideoUpgrade() }
    }

    /**
     * ADR-078: the caller's offer for a video section added mid-call. Takes [signalMutex] like every other offer. A
     * failure is logged and the call carries on with whatever it had: a lost upgrade must never end a working call.
     */
    private suspend fun offerVideoUpgrade(): Boolean = signalMutex.withLock {
        val pc = peerConnection
        if (ended || pc == null || direction != FlashCallDirection.OUTGOING || _state.value.state != FlashCallState.ACTIVE) {
            return@withLock false
        }
        onMediaThread {
            try {
                val offer = pc.createOffer(OfferAnswerOptions(offerToReceiveAudio = true, offerToReceiveVideo = true))
                val applied = setLocalDescriptionTuned(pc, offer)
                val delivered = sendFrame(CallWireFrame.Offer(callId = callId, from = localDeviceId, sdp = applied.sdp))
                FlashLog.i("CALL", "video upgrade offer delivered=$delivered call=$callId")
                if (delivered) {
                    upgradeOfferPending = false
                    videoOfferAwaitingAnswer = true
                }
                delivered
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                FlashLog.w("CALL", "video upgrade offer failed: ${t.message}")
                false
            }
        }
    }

    /** Speakerphone toggle state (audio routing is host-owned; ADR-025). */
    public fun setSpeaker(on: Boolean) {
        updateState { it.copy(speakerOn = on) }
    }

    // ------------------------------------------------------------------ inbound

    /**
     * Host delivers every decoded [CallWireFrame] whose [CallWireFrame.callId] matches
     * this session. Mismatched frames are the host's problem, not ours.
     *
     * Frames that need a live [PeerConnection] and arrive before there is one are
     * BUFFERED (see [deferredFrames]), never dropped.
     */
    public suspend fun onInboundFrame(frame: CallWireFrame) {
        // Terminal frames bypass the signaling gate: they are idempotent, touch no media
        // state, and must land even while media is still starting up.
        when (frame) {
            is CallWireFrame.Decline -> {
                end(FlashCallEndReason.DECLINED, notifyPeer = false)
                return
            }
            is CallWireFrame.Hangup -> {
                end(FlashCallEndReason.NORMAL, notifyPeer = false)
                return
            }
            else -> Unit
        }
        signalMutex.withLock {
            if (ended) return@withLock
            if (peerConnection == null && needsPeerConnection(frame)) {
                if (deferredFrames.size >= MAX_DEFERRED_FRAMES) {
                    FlashLog.w("CALL", "deferred buffer full, dropping ${frame.javaClass.simpleName}")
                    return@withLock
                }
                deferredFrames.add(frame)
                FlashLog.i(
                    "CALL",
                    "deferred ${frame.javaClass.simpleName} until media is ready " +
                        "(buffered=${deferredFrames.size}, state=${_state.value.state})",
                )
                return@withLock
            }
            handleFrame(frame)
        }
    }

    /** Dispatch for a frame that is cleared to run (caller holds [signalMutex]). */
    private suspend fun handleFrame(frame: CallWireFrame) {
        when (frame) {
            is CallWireFrame.Accept -> onAccept()
            is CallWireFrame.Decline -> end(FlashCallEndReason.DECLINED, notifyPeer = false)
            is CallWireFrame.Hangup -> end(FlashCallEndReason.NORMAL, notifyPeer = false)
            is CallWireFrame.Offer -> onOffer(frame)
            is CallWireFrame.Answer -> onAnswer(frame)
            is CallWireFrame.IceCandidate -> onIce(frame)
            is CallWireFrame.Invite -> Unit // duplicate invite — host keys sessions by callId
            is CallWireFrame.Status -> onStatus(frame)
            is CallWireFrame.GroupInvite,
            is CallWireFrame.GroupAccept,
            is CallWireFrame.GroupDecline,
            is CallWireFrame.GroupFull,
            is CallWireFrame.GroupJoin,
            is CallWireFrame.GroupHangup,
            is CallWireFrame.GroupPresence,
            is CallWireFrame.GroupQuery,
            is CallWireFrame.VideoRequest,
            is CallWireFrame.VideoGrant,
            is CallWireFrame.VideoDeny,
            is CallWireFrame.VideoRelease -> Unit // Group frames are managed by FlashGroupCallSession
        }
    }

    /** True for frames that are meaningless without a [PeerConnection] to apply them to. */
    private fun needsPeerConnection(frame: CallWireFrame): Boolean =
        frame is CallWireFrame.Offer ||
            frame is CallWireFrame.Answer ||
            frame is CallWireFrame.IceCandidate

    /** Applies frames buffered during media startup (caller holds [signalMutex]). */
    private suspend fun replayDeferredFrames() {
        if (deferredFrames.isEmpty()) return
        val replay = deferredFrames.toList()
        deferredFrames.clear()
        FlashLog.i("CALL", "replaying ${replay.size} deferred signaling frame(s)")
        for (frame in replay) {
            if (ended) return
            handleFrame(frame)
        }
    }

    private suspend fun onAccept() {
        if (_state.value.state != FlashCallState.DIALING) return
        dialTimeoutJob?.cancel()
        updateState { it.copy(state = FlashCallState.CONNECTING) }
        armConnectTimeout()
        val mediaFailure = startMedia()
        if (mediaFailure != null) {
            FlashLog.w("CALL", "onAccept: media start failed ($mediaFailure), ending call=$callId")
            end(mediaFailure, notifyPeer = true)
            return
        }
        // Caller is the offerer (glare-free: only the caller offers — ADR-025).
        // Pinned: createOffer + setLocalDescription are native.
        val pc = peerConnection ?: return
        onMediaThread {
        try {
            val offer = pc.createOffer(
                OfferAnswerOptions(offerToReceiveAudio = true, offerToReceiveVideo = videoActive),
            )
            val applied = setLocalDescriptionTuned(pc, offer)
            sendFrame(
                CallWireFrame.Offer(
                    callId = callId,
                    from = localDeviceId,
                    sdp = applied.sdp,
                ),
            )
            replayDeferredFrames()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never crash on an SDP failure — tear the call down cleanly (ERROR-024).
            FlashLog.e("CALL", "onAccept SDP flow failed: ${e.message}", e)
            end(FlashCallEndReason.ERROR, notifyPeer = true)
        }
        }
    }

    private suspend fun onOffer(frame: CallWireFrame.Offer) {
        val pc = peerConnection
        if (pc == null || !canNegotiate()) {
            // Loud on purpose: a silently discarded offer is a call stuck in CONNECTING.
            FlashLog.w(
                "CALL",
                "ignoring offer: media=${pc != null} state=${_state.value.state} call=$callId",
            )
            return
        }
        // ADR-078: an offer with a video section on a voice call is the peer adding its camera. This side starts with
        // its own camera off (nothing is sent until the user turns it on), and learns the video path from the offer.
        val offersVideo = frame.sdp.lineSequence().any { it.startsWith("m=video") }
        if (!videoActive && offersVideo) {
            FlashLog.i("CALL", "peer added video to the call call=$callId")
            videoActive = true
            updateState { it.copy(video = true, cameraOff = _localVideoStreamTrack.value == null || it.cameraOff) }
            sendStatus()
        }
        // Pinned: setRemote/createAnswer/setLocal are native.
        val refreshed = if (_state.value.state == FlashCallState.ACTIVE) refreshIceConfigSafe() else null
        onMediaThread {
        try {
            if (refreshed is CallIceResolution.Ready) {
                val nextConfig = latched(refreshed.rtcConfiguration)
                if (nextConfig != currentIceConfig) {
                    runCatching { pc.setConfiguration(nextConfig) }
                    currentIceConfig = nextConfig
                }
            }
            setRemoteDescriptionTuned(pc, SessionDescriptionType.Offer, frame.sdp)
            flushPendingIce()
            val answer = pc.createAnswer(
                OfferAnswerOptions(offerToReceiveAudio = true, offerToReceiveVideo = videoActive),
            )
            val applied = setLocalDescriptionTuned(pc, answer)
            val delivered = sendFrame(
                CallWireFrame.Answer(
                    callId = callId,
                    from = localDeviceId,
                    sdp = applied.sdp,
                ),
            )
            // The request for a video offer is answered by an answer that carries the video section.
            if (delivered && offersVideo) upgradeRequestPending = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FlashLog.e("CALL", "onOffer SDP flow failed: ${e.message}", e)
            end(FlashCallEndReason.ERROR, notifyPeer = true)
        }
        }
    }

    private suspend fun onAnswer(frame: CallWireFrame.Answer) {
        val pc = peerConnection
        if (pc == null || !canNegotiate()) {
            FlashLog.w(
                "CALL",
                "ignoring answer: media=${pc != null} state=${_state.value.state} call=$callId",
            )
            return
        }
        // Pinned: setRemoteDescription is native.
        onMediaThread {
        try {
            setRemoteDescriptionTuned(pc, SessionDescriptionType.Answer, frame.sdp)
            videoOfferAwaitingAnswer = false
            flushPendingIce()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FlashLog.e("CALL", "onAnswer SDP flow failed: ${e.message}", e)
            end(FlashCallEndReason.ERROR, notifyPeer = true)
        }
        }
    }

    /**
     * Whether a description may legitimately be applied right now.
     *
     * `CONNECTING` is the initial negotiation. `ACTIVE` is a *re*negotiation — the ICE restart in
     * [recoverIce], which by definition arrives on a call that already connected once. Rejecting an
     * offer while ACTIVE (which this used to do) meant the restart offer was logged and dropped by
     * the very peer it was sent to rescue.
     */
    private fun canNegotiate(): Boolean = when (_state.value.state) {
        FlashCallState.CONNECTING, FlashCallState.ACTIVE -> true
        else -> false
    }

    /**
     * Applies [desc] after [CallSdp.tuneLocal], returning the description that was actually
     * installed — that, not the original, is what goes on the wire, so the peer sees the
     * same body the local ICE agent is working from.
     *
     * The local rewrite *forces* this device's tier numbers, and that is also how the peer learns
     * what tier we are: what libwebrtc put in a description it generated is its own default, not a
     * statement anybody made. The peer folds our declaration into its own envelope — see [CallSdp].
     *
     * Falls back to the untuned description if WebRTC rejects the rewrite. SDP munging is
     * the only route to these knobs on this stack, but it is still munging: a fallback is
     * the difference between a call at default bitrate and no call at all.
     */
    private suspend fun setLocalDescriptionTuned(
        pc: PeerConnection,
        desc: SessionDescription,
    ): SessionDescription {
        val tunedSdp = runCatching { CallSdp.tuneLocal(desc.sdp, performanceMode()) }.getOrNull()
        val sdpWithCodecs = CallSdp.applyCodecPolicy(tunedSdp ?: desc.sdp, hardwareVideoCodecs())
        val finalDesc = if (sdpWithCodecs != desc.sdp) SessionDescription(desc.type, sdpWithCodecs) else desc
        try {
            pc.setLocalDescription(finalDesc)
            logSdp("local ${desc.type} (tuned)", finalDesc.sdp)
            return finalDesc
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FlashLog.w("CALL", "tuned local SDP rejected, using original: ${t.message}")
        }
        val fallbackDesc = SessionDescription(desc.type, CallSdp.applyCodecPolicy(desc.sdp, hardwareVideoCodecs()))
        logSdp("local ${desc.type}", fallbackDesc.sdp)
        pc.setLocalDescription(fallbackDesc)
        return fallbackDesc
    }

    /**
     * Installs a remote description, rewritten into the two-endpoint envelope
     * ([CallSdp.tuneRemote]).
     *
     * Load-bearing direction: an encoder takes its bitrate and packetization from the
     * description it RECEIVES, so this — not [setLocalDescriptionTuned] — is what actually
     * throttles this device. Which is exactly why it cannot simply force our own numbers: doing
     * that on a LOW-tier peer's offer would rewrite its `ptime:60` back to `ptime:10` and go on
     * flooding the radio it just asked us not to flood. The envelope takes the more conservative of
     * the two declarations per parameter, so both ends compute the same effective settings no
     * matter which of them offered.
     */
    private suspend fun setRemoteDescriptionTuned(
        pc: PeerConnection,
        type: SessionDescriptionType,
        sdp: String,
    ) {
        val tuned = runCatching { CallSdp.tuneRemote(sdp, performanceMode()) }.getOrNull()
        val sdpWithCodecs = CallSdp.applyCodecPolicy(tuned ?: sdp, hardwareVideoCodecs())
        try {
            pc.setRemoteDescription(SessionDescription(type, sdpWithCodecs))
            logSdp("remote $type (tuned)", sdpWithCodecs)
            return
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FlashLog.w("CALL", "tuned remote SDP rejected, using original: ${t.message}")
        }
        val fallbackSdp = CallSdp.applyCodecPolicy(sdp, hardwareVideoCodecs())
        logSdp("remote $type", fallbackSdp)
        pc.setRemoteDescription(SessionDescription(type, fallbackSdp))
    }

    /**
     * Logs SDP diagnostics (length, first line, empty flag) and video section lines
     * (m=video, a=rtpmap, a=fmtp, a=rtcp-fb, a=ssrc-group) for codec/SSRC negotiation diagnosis.
     */
    private fun logSdp(label: String, sdp: String) {
        val firstLine = sdp.lineSequence().firstOrNull().orEmpty()
        FlashLog.i(
            "CALL",
            "$label sdp len=${sdp.length} empty=${sdp.isEmpty()} first=${firstLine.take(80)}",
        )
        var inVideo = false
        val videoLines = mutableListOf<String>()
        for (rawLine in sdp.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("m=")) {
                inVideo = line.startsWith("m=video")
            }
            if (inVideo) {
                if (line.startsWith("m=video") ||
                    line.startsWith("a=rtpmap:") ||
                    line.startsWith("a=fmtp:") ||
                    line.startsWith("a=rtcp-fb:") ||
                    line.startsWith("a=ssrc-group:")
                ) {
                    videoLines.add(line)
                }
            }
        }
        if (videoLines.isNotEmpty()) {
            FlashLog.i("CALL", "$label video SDP: ${videoLines.joinToString(" | ")}")
        }
    }

    private suspend fun onIce(frame: CallWireFrame.IceCandidate) {
        val pc = peerConnection
        if (pc == null) {
            FlashLog.w("CALL", "ignoring ICE candidate: no media for call=$callId")
            return
        }
        val candidate = IceCandidate(
            sdpMid = frame.sdpMid ?: "",
            sdpMLineIndex = frame.sdpMLineIndex,
            candidate = frame.candidate,
        )
        iceMutex.withLock {
            // Pinned: addIceCandidate is native (candidates may also arrive from the UI
            // thread via onInboundFrame — the pin, not the caller, decides the thread).
            onMediaThread {
            if (pc.remoteDescription != null) {
                pc.addIceCandidate(candidate)
            } else {
                // Remote description not applied yet — buffer (webrtc-kmp sample pattern).
                pendingIce.add(candidate)
            }
            }
        }
    }

    private suspend fun flushPendingIce() {
        val pc = peerConnection ?: return
        iceMutex.withLock {
            onMediaThread {
            while (pendingIce.isNotEmpty()) {
                pc.addIceCandidate(pendingIce.removeAt(0))
            }
            }
        }
    }

    // ------------------------------------------------------------------ media

    /**
     * Starts getUserMedia + PeerConnection. Called on accept (both sides) — permissions
     * are requested at call time (webrtc-kmp throws from getUserMedia if missing).
     *
     * Idempotent: a second call with media already up is a no-op success. Every failure
     * path LOGS — these used to return a bare `false`, which made a denied mic or a busy
     * camera indistinguishable from a signaling bug in a field logcat.
     *
     * ## Capture geometry is a tier decision, and the most expensive one (ERROR-033)
     *
     * The request comes from [FlashVideoProfile], so it is 1080p30 only on HIGH. It used to be
     * 1080p30 unconditionally, which on a 2 GB API-27 handset with a 480x640 screen meant ~62
     * megapixel/s of capture-side scale and colour conversion — paid on the CPU *before* the
     * encoder sees a frame, and paid regardless of what the encoder then decides to send. Neither
     * of the two adaptive mechanisms in this file helps with that: `MAINTAIN_FRAMERATE` and
     * [CallQualityGovernor] both act on the *encoder*, downstream of the cost. The only way not to
     * pay it is not to ask for the pixels.
     *
     * webrtc-kmp's default is 1280x720 (`CameraVideoCapturerController.selectVideoSize` falls back
     * to those two literals when the constraints carry no size). The camera enumerator snaps the
     * request to the closest format it actually supports, so a device without the requested mode
     * degrades instead of failing.
     */
    private suspend fun startMedia(audioOnly: Boolean = false): FlashCallEndReason? {
        if (peerConnection != null) return null
        val videoProfile = videoProfile()
        // Pinned: factory init, ADM device select, PeerConnection(), addTrack and the sender
        // tuning all touch native audio from here. Lifecycle-locked against teardown (see
        // mediaLifecycleMutex): the ended-path unwind uses the Locked variant (no re-lock).
        return mediaLifecycleMutex.withLock {
            onMediaThread {
            try {
            FlashLog.i(
                "CALL",
                "startMedia video=$video tier=${performanceMode().key} " +
                    "capture=${videoProfile.label} call=$callId",
            )
            // ERROR-105: a video call whose camera cannot open (denied, busy, none) is joined with the
            // microphone only; only a microphone failure ends the call, with its own reason.
            val acquired = acquireWithCameraFallback(video && !audioOnly) { withVideo ->
                MediaDevices.getUserMedia {
                    audio {
                        // Voice-call processing, stated explicitly: bare audio(true) leaves all
                        // three null, and the JVM backend maps null to false — the desktop then
                        // runs with no echo cancellation (open speakers howl), no noise
                        // suppression and no gain control. On Android the same trues land as
                        // goog* mandatory+optional constraints.
                        echoCancellation(true)
                        noiseSuppression(true)
                        autoGainControl(true)
                    }
                    if (withVideo) {
                        video {
                            width(videoProfile.captureWidth)
                            height(videoProfile.captureHeight)
                            frameRate(videoProfile.captureFps.toDouble())
                        }
                    }
                }
            }
            val stream = when (acquired) {
                is MediaAcquire.Failed -> {
                    FlashLog.e("CALL", "startMedia: media not available reason=${acquired.reason}")
                    return@onMediaThread acquired.reason
                }
                is MediaAcquire.Ready -> acquired.stream
            }
            // The host asked for audio only after a permission denial; a webcam-less desktop returns a stream
            // with no video track and no exception.
            val joinedWithoutCamera = when {
                audioOnly -> FlashCallNotice.CAMERA_DENIED_AUDIO_ONLY
                else -> (acquired as MediaAcquire.Ready).notice ?: FlashCallNotice.CAMERA_UNAVAILABLE_AUDIO_ONLY
            }
            if (video && stream.videoTracks.isEmpty()) {
                // Joined audio only: say so, and mark the camera off so the peer's tile and our button agree.
                FlashLog.i("CALL", "startMedia: joining without camera notice=$joinedWithoutCamera")
                updateState { it.copy(cameraOff = true, notice = joinedWithoutCamera) }
            }
            localStream = stream
            // Publish before the PeerConnection exists: the preview renderer is already
            // composed and waiting on this flow.
            _localVideoStreamTrack.value = stream.videoTracks.firstOrNull()
            stream.videoTracks.firstOrNull()?.let { watchLocalCamera(it) }
            val pc = PeerConnection(currentIceConfig)
            peerConnection = pc
            val audio = pc.addTrack(
                stream.tracks.first { it.kind == MediaStreamTrackKind.Audio },
                stream,
            )
            audioSender = audio
            tuneAudioSender(audio)
            // No camera track (joined audio only): nothing to send, the peer's video is still received.
            stream.tracks.firstOrNull { it.kind == MediaStreamTrackKind.Video }?.let { videoTrack ->
                val sender = pc.addTrack(videoTrack, stream)
                videoSender = sender
                tuneVideoSender(sender)
            }
            observeEvents(pc)
            if (ended) {
                // A Hangup/Decline bypasses signalMutex on purpose, so the call can die
                // during these ~130 ms of native init. end()'s teardown ran before this
                // connection existed — release it here or the mic stays hot forever.
                FlashLog.i("CALL", "media became ready after the call ended — releasing")
                releaseMediaLocked()
                return@onMediaThread FlashCallEndReason.ERROR
            }
            FlashLog.i(
                "CALL",
                "media ready audio=${stream.audioTracks.size} video=${stream.videoTracks.size}",
            )
            null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Throwable, not Exception: the first PeerConnectionFactory touch loads
                // libjingle_peerconnection_so, so a device with a missing/mismatched ABI
                // fails with UnsatisfiedLinkError/NoClassDefFoundError. A call that cannot
                // start media must end cleanly, not take the process down. (Opening the
                // devices is handled by acquireWithCameraFallback; this is what comes after.)
                FlashLog.e("CALL", "startMedia failed: ${t.message}", t)
                FlashCallEndReason.ERROR
            }
            }
        }
    }

    /**
     * Gives voice priority over video inside the bandwidth allocator (D8).
     *
     * The answer to "is audio prioritised over video in a video call?" used to be **no**: this
     * sender did not exist, because `pc.addTrack(audio, stream)`'s return value was discarded.
     * Video got a degradation preference, a ceiling and a floor; audio got whatever was left
     * over, which on a congested hotspot is nothing.
     *
     * Two knobs, and they are not the same knob:
     * - `networkPriority` = [Priority.HIGH] is the *pacer's* ordering — which queue drains first
     *   when the send window is short.
     * - `bitratePriority` is the *allocator's* weight — how the estimated bandwidth is divided
     *   between the two streams before either of them is paced at all.
     *
     * Setting only one of them is the trap: a high pacing priority on a stream that was never
     * allocated any bandwidth changes nothing, and a large allocation share that queues behind a
     * 2.5 Mbit/s video burst still arrives late.
     *
     * DSCP is deliberately absent. [BundlePolicy.MaxBundle] plus [RtcpMuxPolicy.Require] means
     * audio and video share ONE 5-tuple, so any DiffServ marking would apply to both streams
     * identically and mark nothing apart — the priority has to be expressed where the two
     * streams are still distinguishable, which is the allocator, not the IP header.
     *
     * The audio ceiling is a ceiling, not a target: Opus with in-band FEC (see [CallSdp]) is
     * already transparent for speech well below it, and capping it stops a generous bandwidth
     * estimate from handing voice bitrate it cannot use. It comes from
     * [com.transfer.flash.core.common.perf.FlashVoiceProfile] so it drops with the tier — 16 kbit/s
     * on LOW, where the packet *rate* has been cut too and the two savings compound.
     *
     * Best-effort, like [tuneVideoSender]: a failure here costs priority, not the call.
     */
    private fun tuneAudioSender(sender: RtpSender) {
        if (!prioritiseVoice()) {
            FlashLog.i("CALL", "voice priority off — leaving symmetric sender defaults")
            return
        }
        val maxBitrateBps = performanceMode().voice.maxBitrateBps
        try {
            val applied = sender.applyAudioTuning(AudioSendTuning(maxBitrateBps = maxBitrateBps))
            if (!applied) {
                FlashLog.w("CALL", "audio sender has no encodings to tune")
                return
            }
            FlashLog.i(
                "CALL",
                "audio sender tuned applied=$applied max=${maxBitrateBps / 1000}kbps " +
                    "networkPriority=HIGH bitratePriority=$AUDIO_BITRATE_PRIORITY",
            )
        } catch (t: Throwable) {
            FlashLog.w("CALL", "audio sender tuning failed: ${t.message}")
        }
    }

    /**
     * Raises the video sender's bitrate ceiling and tells it how to shed quality.
     *
     * `MAINTAIN_FRAMERATE` is the whole answer to "1080p that comes down under a bandwidth
     * constraint": when congestion control or the CPU quality-scaler says the current
     * target is unaffordable, WebRTC drops **resolution** (1080p → 720p → 540p → …) and
     * keeps the frame rate, which is what a moving talking head needs. The default,
     * `BALANCED`, throws away frame rate first and makes motion stutter.
     *
     * Without a bitrate ceiling this is academic: libwebrtc caps a VP8 stream around 2.5 Mbit/s
     * from its internal codec table, which starves 1080p no matter what the link can carry. The
     * ceiling, the floor and the frame-rate cap all come from [FlashVideoProfile], so on LOW this
     * asks for 350 kbit/s of 480x360p15 rather than 2.5 Mbit/s of 1080p30.
     *
     * With "Prioritise voice quality" on, video is also explicitly *demoted* — the mirror image
     * of [tuneAudioSender]. Capping video is not the same as ordering the two streams: a cap
     * still lets video take its share first and leave voice to fit in the remainder, which is
     * how a 32 kbit/s stream ends up unintelligible next to a picture that looks fine.
     *
     * Reaches through [RtpSender.android] because webrtc-kmp's own `RtpParameters` wrapper
     * exposes no degradation preference. Best-effort by design: a failure here costs
     * bitrate, not the call.
     */
    private fun tuneVideoSender(sender: RtpSender) {
        val profile = videoProfile()
        try {
            val voiceFirst = prioritiseVoice()
            val applied = sender.applyVideoTuning(
                VideoSendTuning(
                    maxBitrateBps = profile.maxBitrateKbps * BPS_PER_KBPS,
                    minBitrateBps = profile.minBitrateKbps * BPS_PER_KBPS,
                    maxFramerate = profile.captureFps.toDouble(),
                    // Send at capture resolution; adaptation drives this down on its own.
                    scaleResolutionDownBy = 1.0,
                    demoteForVoice = voiceFirst,
                    maintainFramerate = true,
                ),
            )
            if (!applied) {
                FlashLog.w("CALL", "video sender has no encodings to tune")
                return
            }
            FlashLog.i(
                "CALL",
                "video sender tuned applied=$applied max=${profile.maxBitrateKbps}kbps " +
                    "fps=${profile.captureFps} degradation=MAINTAIN_FRAMERATE " +
                    "voiceFirst=$voiceFirst",
            )
            // Review 2026-12-05: this resets the sender to the full profile, so a camera restart or the end
            // of a share silently undid the voice-priority rung and the load step-down until their next
            // change. Re-apply both when either is active.
            if (concession != VideoConcession.FULL || loadStep != LoadStep.NONE) applyVideoConcession(concession)
        } catch (t: Throwable) {
            FlashLog.w("CALL", "video sender tuning failed: ${t.message}")
        }
    }

    /**
     * Bounds the CONNECTING phase so a lost signaling frame can no longer hang the call.
     * Nothing else covers it: [onAccept] cancels the caller's dial timeout the moment the
     * callee answers, and the callee never had a timer of its own.
     */
    private fun armConnectTimeout() {
        connectTimeoutJob?.cancel()
        connectTimeoutJob = scope.launch {
            delay(connectTimeoutMs)
            if (_state.value.state == FlashCallState.CONNECTING) {
                FlashLog.w("CALL", "connect timeout after ${connectTimeoutMs}ms, call=$callId")
                end(FlashCallEndReason.ERROR, notifyPeer = true)
            }
        }
    }

    private fun observeEvents(pc: PeerConnection) {
        // Collectors ride the media thread: the flows only emit, but pinning the
        // collection keeps every continuation touching call state on one thread.
        eventJobs.add(scope.launch(callMediaDispatcher) {
            pc.onTrack.collect { event ->
                // The event's own track, not a snapshot of event.streams — see the
                // [remoteVideoStreamTrack] doc for why the stream wrapper is unreliable here.
                val track = event.track
                if (track is VideoStreamTrack) {
                    FlashLog.i("CALL", "remote video track id=${track.id} call=$callId")
                    _remoteVideoStreamTrack.value = track
                }
                if (track is AudioStreamTrack) {
                    FlashLog.i("CALL", "remote audio track id=${track.id} call=$callId")
                    remoteAudio = track
                }
            }
        })
        eventJobs.add(scope.launch(callMediaDispatcher) {
            pc.onConnectionStateChange.collect { cs ->
                FlashLog.i("CALL", "peer connection state=$cs call=$callId")
                when (cs) {
                    PeerConnectionState.Connected -> {
                        dialTimeoutJob?.cancel()
                        connectTimeoutJob?.cancel()
                        disconnectGraceJob?.cancel()
                        // Media is flowing again, so whatever the signaling watcher thought it saw
                        // is moot — a session that can carry ICE can carry a Hangup.
                        signalingGraceJob?.cancel()
                        updateState {
                            it.copy(
                                state = FlashCallState.ACTIVE,
                                // First connect only. Now that a call can genuinely reconnect, stamping
                                // this again would restart the duration the call log reports and turn a
                                // ten-minute call that survived a roam into a ten-second one.
                                connectedAt = it.connectedAt ?: SystemTimeSource.nowMs(),
                            )
                        }
                        armStatsPolling(pc)
                        armIceRenewal(pc, initialIceTtlSeconds)
                        refreshUpgradeOffer()
                        retryUpgradeOffer()
                        // Tell the peer where our controls stand: a mute pressed while connecting went nowhere.
                        sendStatus()
                    }
                    PeerConnectionState.Disconnected -> {
                        armIceRecovery(pc, FlashCallEndReason.DISCONNECTED)
                    }
                    PeerConnectionState.Failed -> {
                        armIceRecovery(pc, FlashCallEndReason.ERROR)
                    }
                    PeerConnectionState.Closed -> {
                        if (_state.value.state != FlashCallState.ENDED) {
                            end(FlashCallEndReason.DISCONNECTED, notifyPeer = false)
                        }
                    }
                    PeerConnectionState.New,
                    PeerConnectionState.Connecting,
                    -> Unit
                }
            }
        })
        eventJobs.add(scope.launch(callMediaDispatcher) {
            pc.onIceCandidate.collect { candidate ->
                sendFrame(
                    CallWireFrame.IceCandidate(
                        callId = callId,
                        from = localDeviceId,
                        sdpMid = candidate.sdpMid,
                        sdpMLineIndex = candidate.sdpMLineIndex,
                        candidate = candidate.candidate,
                    ),
                )
            }
        })
    }

    // ------------------------------------------------------------------ status (ADR-067)

    /** Test hook: puts the session in [state] without media, so the status rules can run on a JVM unit test. */
    internal fun setStateForTesting(state: FlashCallState) {
        _state.update { it.copy(state = state) }
    }

    /** Test hook (ADR-102): a video connection exists, so a share can start without a native peer connection. */
    internal fun setVideoSenderForTesting(sender: RtpSender?) {
        videoSender = sender
    }

    /** Test hook (ADR-102): the camera track the share has to take off the sender and put back. */
    internal fun setLocalVideoTrackForTesting(track: VideoStreamTrack?) {
        _localVideoStreamTrack.value = track
    }

    /** Test hook: this side added a camera but the peer has not yet answered an offer for it (ADR-078 retry). */
    internal fun setUpgradeRequestPendingForTesting(pending: Boolean) {
        upgradeRequestPending = pending
    }

    /** Test hook: the caller still owes the video offer. */
    internal val upgradeOfferPendingForTesting: Boolean get() = upgradeOfferPending

    /** Test hook: the camera is off (what joining a video call without a camera leaves). */
    internal fun setCameraOffForTesting(off: Boolean) {
        _state.update { it.copy(cameraOff = off) }
    }

    /** Every write to the UI state goes through here: ENDED is terminal and two writers must not lose each other's update. */
    private fun updateState(block: (FlashCallUiState) -> FlashCallUiState) {
        _state.update { if (it.state == FlashCallState.ENDED) it else block(it) }
    }

    /** Status frames mean something only while the call is being set up or live. */
    private fun statusFlows(): Boolean =
        _state.value.state == FlashCallState.CONNECTING || _state.value.state == FlashCallState.ACTIVE

    /**
     * Tells the peer what this device's controls say (ADR-067). Fire and forget: a lost status is repaired by the next
     * change, by the connect, and by [onSignalingRestored]. [reaction] is the one-shot (see [CallStatusBook]).
     */
    private fun sendStatus(
        reaction: FlashCallReactionKind? = null,
        reactionSeq: Long = 0L,
        videoUpgrade: Boolean = false,
    ) {
        if (!statusFlows()) return
        val st = _state.value
        // ADR-102: while presenting, the one video is the screen: `cam=1` so an older client shows it, `ss=1` for a newer one.
        val presenting = shareRun.machine.sharing
        if (presenting) shareAnnounced = true
        val frame = CallWireFrame.Status(
            callId = callId,
            from = localDeviceId,
            micOn = !st.micMuted,
            cameraOn = if (videoActive) (!st.cameraOff || presenting) else null,
            handRaised = st.handRaised,
            receiveVideo = if (videoActive) !st.dataSaver else null,
            reaction = reaction,
            reactionSeq = reactionSeq,
            videoUpgrade = if (videoUpgrade || upgradeRequestPending) true else null,
            sharing = if (videoActive && (presenting || shareAnnounced)) presenting else null,
            shareStartedAt = if (presenting) shareRun.machine.startedAt else null,
        )
        scope.launch { sendFrame(frame) }
    }

    /** Folds the peer's status into the state (caller holds [signalMutex]). */
    private fun onStatus(frame: CallWireFrame.Status) {
        if (!statusFlows()) return
        // ADR-078: the peer added a camera and asks the caller to offer. Only the caller ever offers (no glare); an
        // old client never sends the field, so nothing here changes for one.
        if (frame.videoUpgrade == true && direction == FlashCallDirection.OUTGOING) {
            if (!videoActive) {
                FlashLog.i("CALL", "peer added video to the call (vu) call=$callId")
                videoActive = true
                updateState { it.copy(video = true, cameraOff = _localVideoStreamTrack.value == null || it.cameraOff) }
                sendStatus()
            }
            if (!videoOfferAwaitingAnswer) {
                upgradeOfferPending = true
                scope.launch { offerVideoUpgrade() }
            }
        }
        val wantedVideo = statusBook.wantsVideo(peerId)
        val shown = statusBook.apply(peerId, frame)
        val peer = statusBook.peer(peerId)
        // ADR-102: one presenter at a time, the latest start wins. An older client never states a share.
        shareArbiter.onStatus(peerId, frame.sharing, frame.shareStartedAt)
        val presenterId = shareArbiter.remotePresenter
        updateState {
            it.copy(
                peerMicMuted = !peer.micOn,
                peerCameraOff = videoActive && !peer.cameraOn,
                peerHandRaised = peer.handRaised,
                peerDataSaver = videoActive && !peer.receiveVideo,
                reactions = statusBook.activeReactions(),
                presenterId = presenterId,
                // S9: the one watcher turned its data saver on or off during our share.
                shareWatchers = if (it.sharing && !it.shareStarting) (if (peer.receiveVideo) 1 else 0) else it.shareWatchers,
            )
        }
        if (shareArbiter.localMustYield()) {
            FlashLog.i("CALL", "share: ${presenterId} started presenting after this device, stopping call=$callId")
            scope.launch { stopShare(ShareStopReason.TAKEN_OVER) }
        }
        refreshUpgradeOffer()
        if (shown != null) scheduleReactionExpiry()
        if (wantedVideo != peer.receiveVideo && videoActive) {
            FlashLog.i("CALL", "peer data saver=${!peer.receiveVideo} call=$callId")
            scope.launch(callMediaDispatcher) { applyVideoConcession(concession) }
        }
    }

    /** Removes reactions from the state once they have been on screen long enough. */
    private fun scheduleReactionExpiry() {
        scope.launch {
            delay(CallStatusBook.REACTION_LIFETIME_MS + 100L)
            updateState { it.copy(reactions = statusBook.activeReactions()) }
        }
    }

    // --------------------------------------------------------------- ICE recovery

    /**
     * Opens the recovery window for a call whose transport has just gone away (ERROR-033).
     *
     * The window is [disconnectGraceMs] long and is spent *working* rather than waiting: see
     * [recoverIce]. If it expires with the connection still down the call ends with [reason]. A
     * return to `Connected` cancels this job, which is the success path.
     *
     * Replaces two branches that both gave up too early. `Disconnected` used to be a bare
     * `delay(5_000)`, which was a bet that ICE would repair itself — and ICE cannot repair a path
     * whose local candidates no longer exist, which is precisely what a Wi-Fi roam produces.
     * `Failed` used to end the call on the spot, even though an ICE restart is the documented
     * remedy for exactly that state.
     */
    private fun armIceRecovery(pc: PeerConnection, reason: FlashCallEndReason) {
        disconnectGraceJob?.cancel()
        disconnectGraceJob = scope.launch {
            recoverIce(pc)
            if (_state.value.state != FlashCallState.ENDED) {
                FlashLog.w("CALL", "ICE recovery window expired, ending call=$callId reason=$reason")
                end(reason, notifyPeer = false)
            }
        }
    }

    /**
     * Tries to rebuild the media path for up to [disconnectGraceMs], then returns.
     *
     * ## Why a loop and not one attempt
     *
     * The device that roams loses *signaling* at the same moment it loses media — same radio, same
     * association. So the first restart offer very often cannot be delivered at all: [sendFrame]
     * returns false because the WS session it needs is itself being redialled by
     * `WsFlashNetwork`. One attempt at the moment of failure is therefore an attempt made at the
     * worst possible instant. The loop keeps offering until the transport underneath it comes back,
     * which on a 2.4 GHz-only client with no fast-transition support is seconds away — the reason
     * [FlashTransportProfile.callDisconnectGraceMs] is 25 s at LOW and not 5 s.
     *
     * ## Why only the caller offers
     *
     * The same glare rule as call setup (ADR-025): both endpoints see this transition
     * simultaneously, and two simultaneous offers on one PeerConnection is a rollback mess. The
     * callee simply waits out the window and answers whatever arrives — [onOffer] and [onAnswer]
     * accept a renegotiation while `ACTIVE` for that reason.
     */
    private suspend fun recoverIce(pc: PeerConnection) {
        val minIntervalMs = performanceMode().transport.iceRestartMinIntervalMs
        val deadline = SystemTimeSource.nowMs() + disconnectGraceMs
        if (direction != FlashCallDirection.OUTGOING) {
            // Answerer: nothing to send, just hold the window open.
            delay(disconnectGraceMs)
            return
        }
        while (true) {
            val remaining = deadline - SystemTimeSource.nowMs()
            if (remaining <= 0L) return
            if (SystemTimeSource.nowMs() - lastIceRestartAtMs >= minIntervalMs) {
                lastIceRestartAtMs = SystemTimeSource.nowMs()
                attemptIceRestart(pc)
            }
            delay(minOf(minIntervalMs, remaining))
        }
    }

    /**
     * Sends one ICE restart offer: new ICE credentials, fresh candidate gathering, same media
     * sections. Returns whether the offer reached the peer at all.
     *
     * Goes through [setLocalDescriptionTuned] like every other description this device generates,
     * so a restart is also when a tier change since the call started takes effect.
     *
     * Takes [signalMutex] because it mutates the same signaling state an inbound frame would, and
     * an offer created while a remote description is half-applied is a rollback. Never throws: a
     * failed restart is one wasted attempt, and the window has more.
     */
    private suspend fun refreshIceConfigSafe(): CallIceResolution? {
        val resolver = refreshIceConfig ?: return null
        return try {
            resolver()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FlashLog.w("CALL", "ICE config refresh failed call=$callId: ${t.message}")
            null
        }
    }

    internal fun currentIceConfigForTesting(): RtcConfiguration = currentIceConfig

    internal suspend fun renewIceOnceForTesting(): Boolean {
        val next = refreshIceConfigSafe() ?: return false
        if (next !is CallIceResolution.Ready) return false
        var changed = false
        signalMutex.withLock {
            if (ended) return@withLock
            val nextConfig = latched(next.rtcConfiguration)
            if (nextConfig != currentIceConfig) {
                changed = true
                val pc = peerConnection
                if (pc != null) {
                    onMediaThread { runCatching { pc.setConfiguration(nextConfig) } }
                }
                currentIceConfig = nextConfig
            }
        }
        if (changed && direction == FlashCallDirection.OUTGOING && _state.value.state == FlashCallState.ACTIVE) {
            peerConnection?.let { attemptIceRestart(it) }
        }
        return changed
    }

    private fun armIceRenewal(pc: PeerConnection, initialTtlSeconds: Long?) {
        if (refreshIceConfig == null || initialTtlSeconds == null || initialTtlSeconds <= 0L) return
        if (iceRenewalJob?.isActive == true) return
        iceRenewalJob = scope.launch {
            var ttlSeconds: Long = initialTtlSeconds
            while (!ended && peerConnection === pc) {
                val waitMs = (ttlSeconds * 750L).coerceAtLeast(MIN_ICE_RENEWAL_INTERVAL_MS)
                delay(waitMs)
                if (ended || peerConnection !== pc) break
                val next = refreshIceConfigSafe() ?: continue
                if (next is CallIceResolution.Unavailable) {
                    FlashLog.w("CALL", "Off-LAN ICE renewal unavailable (${next.reason}) call=$callId")
                    continue
                }
                next as CallIceResolution.Ready
                var changed = false
                signalMutex.withLock {
                    if (ended || peerConnection !== pc) return@withLock
                    val nextConfig = latched(next.rtcConfiguration)
                    if (nextConfig != currentIceConfig) {
                        changed = true
                        onMediaThread { runCatching { pc.setConfiguration(nextConfig) } }
                        currentIceConfig = nextConfig
                    }
                }
                if (changed && direction == FlashCallDirection.OUTGOING && _state.value.state == FlashCallState.ACTIVE) {
                    attemptIceRestart(pc)
                }
                ttlSeconds = next.ttlSeconds?.takeIf { it > 0L } ?: ttlSeconds
            }
        }
    }

    private suspend fun attemptIceRestart(pc: PeerConnection): Boolean = signalMutex.withLock {
        if (ended) return@withLock false
        val refreshed = refreshIceConfigSafe()
        if (refreshed is CallIceResolution.Unavailable) {
            FlashLog.w("CALL", "ICE restart aborted: ${refreshed.reason} call=$callId")
            return@withLock false
        }
        // Pinned: createOffer + setLocalDescription are native.
        onMediaThread {
        try {
            if (refreshed is CallIceResolution.Ready) {
                val nextConfig = latched(refreshed.rtcConfiguration)
                if (nextConfig != currentIceConfig) {
                    runCatching { pc.setConfiguration(nextConfig) }
                    currentIceConfig = nextConfig
                }
            }
            val offer = pc.createOffer(
                OfferAnswerOptions(
                    iceRestart = true,
                    offerToReceiveAudio = true,
                    offerToReceiveVideo = videoActive,
                ),
            )
            val applied = setLocalDescriptionTuned(pc, offer)
            val delivered = sendFrame(
                CallWireFrame.Offer(callId = callId, from = localDeviceId, sdp = applied.sdp),
            )
            FlashLog.i("CALL", "ICE restart offer delivered=$delivered call=$callId")
            delivered
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FlashLog.w("CALL", "ICE restart offer failed: ${t.message}")
            false
        }
        }
    }

    // ------------------------------------------------------------------ metrics

    /**
     * Starts the [stats] sampler. Armed on Connected rather than at media start because
     * `getStats()` has nothing to say about a transport that has not selected a candidate pair yet.
     *
     * The period comes from [FlashTransportProfile.callStatsIntervalMs], so it halves to 2 s on LOW:
     * a `getStats()` pass walks every report the native stack holds, which is a measurable cost on
     * the hardware least able to pay it. It is also the governor's tick — [applyVoicePriority]
     * rides this loop — so a slower sample is a proportionally slower governor, which is the
     * trade being made.
     */
    private fun armStatsPolling(pc: PeerConnection) {
        statsJob?.cancel()
        lastStatsAtUs = 0L
        lastBytesReceived = 0L
        lastBytesSent = 0L
        lastAudioEnergy = 0L
        lastAudioDurationS = 0.0
        lastPacketsLost = 0L
        lastPacketsReceived = 0L
        lastIntervalLoss = null
        loggedReportShape = false
        val intervalMs = performanceMode().transport.callStatsIntervalMs
        // S2e: was a dedicated single-thread executor (JVM-only API). The sampler now rides
        // the shared media thread ([callMediaDispatcher] — single on JVM, pool on Android),
        // which also puts getStats() on the pinned thread where WASAPI/COM wants it.
        val sampler = statsDispatcher
            ?: callMediaDispatcher.also { statsDispatcher = it }
        statsJob = scope.launch(sampler) {
            while (!ended) {
                val sample = try {
                    sampleStats(pc)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    // A closed PeerConnection rejects getStats; that is teardown, not news.
                    FlashLog.w("CALL", "getStats failed: ${t.message}")
                    null
                }
                if (sample != null) {
                    _stats.value = sample
                    applyVoicePriority(sample)
                }
                applyLoadGovernor()
                delay(intervalMs)
            }
        }
    }

    /**
     * Audio-protective governor: one rung of video traded away per sustained bad second, and
     * handed back per sustained clean five (D8).
     *
     * Rides the [stats] sampler rather than a timer of its own — the numbers it needs are the
     * numbers already being collected for the UI readout, and a second control loop polling
     * `getStats()` would double the cost of the thing it is trying to protect.
     *
     * The decision itself lives in [CallQualityGovernor], which is pure and unit-tested; this
     * function only applies verdicts. It is a no-op on a voice call (no video to give up) and
     * when the user has turned "Prioritise voice quality" off.
     */
    private fun applyVoicePriority(sample: FlashCallStats) {
        if (!videoActive || !prioritiseVoice()) return
        val next = governor.onSample(
            CallQualitySample(
                rttMs = sample.rttMs,
                audioJitterMs = sample.audioJitterMs,
                lossFraction = lastIntervalLoss,
            ),
        ) ?: return
        applyVideoConcession(next)
    }

    /**
     * The device side of the step-down (audit 2026-12-04 §3 item 2): sustained CPU or heat lowers the
     * camera's resolution and frame rate even on a clean network, where [applyVoicePriority] sees
     * nothing wrong. A screen share keeps its own ladder ([tuneShareSender]).
     */
    private fun applyLoadGovernor() {
        if (!videoActive) return
        val now = SystemTimeSource.nowMs()
        val cpuPercent = processCpuTimeNanos()?.let { cpu ->
            val previous = lastCpuNanos
            val elapsedMs = now - lastCpuAtMs
            lastCpuNanos = cpu
            lastCpuAtMs = now
            if (previous == null || elapsedMs <= 0L) {
                null
            } else {
                (cpu - previous).coerceAtLeast(0L) / 1_000_000.0 * 100.0 / (elapsedMs * availableCores())
            }
        }
        val thermal = ThermalGovernor.get().status
        val next = loadGovernor.onSample(now, cpuPercent, thermal) ?: return
        loadStep = next
        FlashLog.i("CALL", "load governor: video → $next cpu=${cpuPercent?.toInt()}% thermal=$thermal")
        applyVideoConcession(concession)
    }

    /**
     * Pushes one rung of the [VideoConcession] ladder into the live video sender.
     *
     * Pausing is `encoding.active = false`, NOT [toggleCamera]. Toggling the camera would flip
     * `cameraOff` in the UI state, so the camera button would start lying about what the user
     * chose, and recovery would switch a camera back on that the user may have deliberately
     * turned off. `active` stops the encoding without touching the track, and leaves the local
     * preview running so the user can see the call is still theirs.
     */
    private fun applyVideoConcession(level: VideoConcession) {
        concession = level
        // Atomic: this runs on the media thread while the signaling path writes the peer's status (a plain
        // read-copy-write here lost the peer's data-saver flag in a test).
        updateState { it.copy(videoLimitReason = level.reason) }
        val sender = videoSender ?: return
        // ADR-102: a share keeps its own ladder; the governor only scales and pauses it (voice still comes first).
        if (shareRun.machine.sharing) {
            tuneShareSender(sender)
            return
        }
        // Scale the TIER's ceiling, not a constant: a concession is a fraction of what this device
        // was ever going to send, so on LOW the ladder walks down from 350 kbit/s, not 2.5 Mbit/s.
        val profile = videoProfile()
        val load = loadStep
        val ceiling = (profile.maxBitrateKbps * BPS_PER_KBPS * level.bitrateScale).toInt()
        val floor = profile.minBitrateKbps * BPS_PER_KBPS
        try {
            val applied = sender.applyVideoTuning(
                VideoSendTuning(
                    maxBitrateBps = ceiling,
                    // A load step-down lowers the pixel rate; the floor would then force wasted bits.
                    minBitrateBps = if (level.holdsBitrateFloor && load == LoadStep.NONE) floor else null,
                    // Always explicit, so stepping back up restores the tier's rate on both backends.
                    maxFramerate = CallLoadGovernor.combinedFramerate(profile.captureFps, load).toDouble(),
                    scaleResolutionDownBy = CallLoadGovernor.combinedScale(level, load),
                    // A peer on data saver (ADR-067) wants no video from us whatever the governor says.
                    active = level.videoActive && statusBook.wantsVideo(peerId),
                ),
            )
            FlashLog.i(
                "CALL",
                "voice priority: video → $level load=$load applied=$applied max=${ceiling / 1000}kbps " +
                    "scaleDown=${CallLoadGovernor.combinedScale(level, load)} active=${level.videoActive && statusBook.wantsVideo(peerId)}",
            )
        } catch (t: Throwable) {
            FlashLog.w("CALL", "video concession $level failed: ${t.message}")
        }
    }

    /**
     * Stats type-dialect normalizer (measured 2026-09-15, desktop live run).
     *
     * Android's libwebrtc reports W3C-style lowercase-hyphen types (`candidate-pair`,
     * `inbound-rtp`); webrtc-java on the desktop reports the same taxonomy as UPPER_SNAKE
     * (`CANDIDATE_PAIR`, `OUTBOUND_RTP`). Member keys are camelCase on both. Matching on the
     * normalized form keeps one parser for both hosts — without it the desktop never
     * resolves RTT/jitter/kbps and the latency badge stays empty on connected calls.
     */
    private fun normStatType(type: String): String = type.lowercase().replace('_', '-')

    /**
     * One `getStats()` pass reduced to the handful of numbers the call screen shows.
     *
     * Byte counters are cumulative, so bitrate needs two samples — the first pass reports
     * null for it rather than a made-up number. Numeric members arrive as `Long`,
     * `Integer`, `Double` or `BigInteger` depending on the field's IDL type, hence the
     * uniform [Number] handling.
     *
     * Returns null when the connection has no report to give (closed transport).
     */
    private suspend fun sampleStats(pc: PeerConnection): FlashCallStats? {
        // Pinned: getStats() walks native reports.
        val report = onMediaThread { pc.getStats() } ?: return null
        val diagNow = SystemTimeSource.nowMs()
        if (diagnostics.due(diagNow)) {
            FlashLog.i(CallDiagnostics.TAG, diagnostics.legLine(peerId, "1:1", report, diagNow))
            FlashLog.i(
                CallDiagnostics.TAG,
                diagnostics.processLine(diagNow, "call=${callId.take(8)} video=$videoActive tier=${performanceMode().key}"),
            )
        }
        val all = report.stats.values

        // RTT lives on the SELECTED candidate pair. The transport stat names it outright;
        // the nominated-and-succeeded pair is the fallback for older report shapes.
        val selectedId = all.firstOrNull { normStatType(it.type) == "transport" }
            ?.members?.get("selectedCandidatePairId") as? String
        val pairs = all.filter { normStatType(it.type) == "candidate-pair" }
        val pair = pairs.firstOrNull { it.id == selectedId }
            ?: pairs.firstOrNull {
                it.members.bool("nominated") == true && it.members.str("state") == "succeeded"
            }
            ?: pairs.firstOrNull { it.members.num("currentRoundTripTime") != null || it.members.num("roundTripTime") != null }

        val rttSec = pair?.members?.num("currentRoundTripTime")
            ?: pair?.members?.num("roundTripTime")
            ?: run {
                val totalRtt = pair?.members?.num("totalRoundTripTime")
                val resp = pair?.members?.num("responsesReceived")
                if (totalRtt != null && resp != null && resp > 0) totalRtt / resp else null
            }

        val inbound = all.filter { normStatType(it.type) == "inbound-rtp" }
        val outbound = all.filter { normStatType(it.type) == "outbound-rtp" }
        val audioIn = inbound.firstOrNull { it.members.str("kind") == "audio" }
        val videoIn = inbound.firstOrNull { it.members.str("kind") == "video" }
        val videoOut = outbound.firstOrNull { it.members.str("kind") == "video" }
        if (shareRun.machine.sharing) {
            onShareStatsSample(strained = videoOut?.members?.str("qualityLimitationReason") == "cpu")
        }

        val bytesIn = inbound.sumOf { it.members.num("bytesReceived")?.toLong() ?: 0L }
        val bytesOut = outbound.sumOf { it.members.num("bytesSent")?.toLong() ?: 0L }
        // Flow movement, logged on change only: the one-shot shape dump below proves the
        // fields exist, but a single t=0 sample cannot say whether anything ever moves.
        // Compared BEFORE the lasts update — after it they are equal by construction.
        // `audioLevel` is the mic-liveness witness — nonzero means capture delivers frames
        // even when the network carries nothing. W3C reports it as a 0.0–1.0 double, so it
        // must stay a Double: truncating to Int reads 0 for anything below full scale and
        // the witness goes blind on quiet speech.
        val audioSource = all
            .filter { normStatType(it.type) == "media-source" }
            .firstOrNull { it.members.str("kind") == "audio" }
        val audioLevel = audioSource?.members?.num("audioLevel")
        // totalSamplesDuration grows iff the ADM pulls frames at all; totalAudioEnergy grows
        // iff those frames are non-silent. Frozen duration = capture not running (wrong ADM
        // state); growing duration with frozen energy = a dead/muted device delivering zeros
        // (wrong device selected — the native index-0 fallback — or OS-muted).
        val audioEnergy = audioSource?.members?.num("totalAudioEnergy")?.toLong() ?: 0L
        val audioDurationS = audioSource?.members?.num("totalSamplesDuration") ?: 0.0
        val flowing = bytesIn != lastBytesReceived || bytesOut != lastBytesSent ||
            audioEnergy != lastAudioEnergy || audioDurationS != lastAudioDurationS
        val nowUs = report.timestampUs
        // Audit 2026-12-04 §3 item 7: this line was written every tick of every live call. It is
        // now written when the flow starts or stops, and every [STATS_FLOW_LOG_PERIOD_US] while it
        // flows, so the witness still shows a stall without a line per second for the whole call.
        if (flowing != lastStatsFlowing || (flowing && nowUs - lastStatsFlowLogUs >= STATS_FLOW_LOG_PERIOD_US)) {
            FlashLog.i(
                "CALL",
                "stats flow ${if (flowing) "moving" else "stopped"} bytesIn=$bytesIn bytesOut=$bytesOut " +
                    "audioLevel=$audioLevel audioEnergy=$audioEnergy audioDurationS=$audioDurationS",
            )
            lastStatsFlowing = flowing
            lastStatsFlowLogUs = nowUs
        }
        val elapsedUs = if (lastStatsAtUs > 0L) nowUs - lastStatsAtUs else 0L
        val inboundKbps = kbps(bytesIn - lastBytesReceived, elapsedUs)
        val outboundKbps = kbps(bytesOut - lastBytesSent, elapsedUs)
        lastStatsAtUs = nowUs
        lastBytesReceived = bytesIn
        lastBytesSent = bytesOut
        lastAudioEnergy = audioEnergy
        lastAudioDurationS = audioDurationS

        val lost = inbound.sumOf { it.members.num("packetsLost")?.toLong() ?: 0L }
        val received = inbound.sumOf { it.members.num("packetsReceived")?.toLong() ?: 0L }
        if (!loggedReportShape) {
            loggedReportShape = true
            val shape = all.groupBy { it.type }.mapValues { (_, reports) ->
                reports.firstOrNull()?.members?.keys?.sorted()
            }
            FlashLog.i(
                "CALL",
                "stats shape types=$shape bytesIn=$bytesIn bytesOut=$bytesOut " +
                    "packetsReceived=$received packetsLost=$lost",
            )
        }

        val codecs = all.filter { normStatType(it.type) == "codec" }.associateBy { it.id }
        val videoInCodec = videoIn?.members?.str("codecId")?.let { codecs[it]?.members?.str("mimeType") }
        val videoOutCodec = videoOut?.members?.str("codecId")?.let { codecs[it]?.members?.str("mimeType") }
        if (videoInCodec != null || videoOutCodec != null) {
            val currentCodecs = "inbound=$videoInCodec, outbound=$videoOutCodec"
            if (currentCodecs != loggedVideoCodecs) {
                loggedVideoCodecs = currentCodecs
                FlashLog.i("CALL", "active video codecs: remote inbound=$videoInCodec, local outbound=$videoOutCodec")
            }
        }

        // Interval loss for the governor, differenced like the byte counters and gated on the
        // same "is there a previous sample" test. Null on the first pass rather than a figure
        // computed against a zero baseline.
        lastIntervalLoss = if (elapsedUs > 0L) {
            val lostDelta = (lost - lastPacketsLost).coerceAtLeast(0L)
            val receivedDelta = (received - lastPacketsReceived).coerceAtLeast(0L)
            val total = lostDelta + receivedDelta
            if (total > 0L) lostDelta.toDouble() / total.toDouble() else null
        } else {
            null
        }
        lastPacketsLost = lost
        lastPacketsReceived = received

        return FlashCallStats(
            // currentRoundTripTime is seconds (double) — the whole round trip.
            rttMs = rttSec?.let { (it * 1000).roundToInt() },
            audioJitterMs = audioIn?.members?.num("jitter")?.let { (it * 1000).roundToInt() },
            videoJitterMs = videoIn?.members?.num("jitter")?.let { (it * 1000).roundToInt() },
            fps = videoIn?.members?.num("framesPerSecond")?.roundToInt(),
            remoteWidth = videoIn?.members?.num("frameWidth")?.toInt(),
            remoteHeight = videoIn?.members?.num("frameHeight")?.toInt(),
            inboundKbps = inboundKbps,
            outboundKbps = outboundKbps,
            sendWidth = videoOut?.members?.num("frameWidth")?.toInt(),
            sendHeight = videoOut?.members?.num("frameHeight")?.toInt(),
            packetLoss = if (received + lost > 0L) {
                lost.toDouble() / (received + lost).toDouble()
            } else {
                null
            },
            peerAudioLevel = audioIn?.members?.num("audioLevel"),
        )
    }

    /** Bits/s from a byte delta over a microsecond delta, as kbit/s; null on the first pass. */
    private fun kbps(byteDelta: Long, elapsedUs: Long): Int? {
        if (elapsedUs <= 0L) return null
        return (byteDelta.coerceAtLeast(0L) * 8_000.0 / elapsedUs).roundToInt()
    }

    private fun Map<String, Any>.num(key: String): Double? =
        (this[key] as? Number)?.toDouble() ?: (this[key] as? String)?.toDoubleOrNull()

    private fun Map<String, Any>.str(key: String): String? =
        (this[key] as? String) ?: this[key]?.toString()

    private fun Map<String, Any>.bool(key: String): Boolean? =
        (this[key] as? Boolean) ?: (this[key] as? String)?.toBooleanStrictOrNull()

    // ------------------------------------------------------------------ teardown

    /**
     * Terminates the call. Idempotent. [notifyPeer] sends a hangup frame so the remote
     * side does not wait on a dead session (skipped when the peer already told us, or
     * when the session itself is unsendable).
     */
    public fun end(reason: FlashCallEndReason, notifyPeer: Boolean = true) {
        if (ended) return
        ended = true
        FlashLog.i("CALL", "call ended reason=$reason notifyPeer=$notifyPeer call=$callId")
        dialTimeoutJob?.cancel()
        connectTimeoutJob?.cancel()
        disconnectGraceJob?.cancel()
        signalingGraceJob?.cancel()
        deferredFrames.clear()
        _state.update { it.copy(state = FlashCallState.ENDED, endReason = reason) }
        // Native teardown hops to the media thread: end() is routinely called from UI
        // callbacks and pool timer jobs. Async is safe — ended=true already guards every
        // path, and releaseMedia is idempotent (a racing startMedia unwinds itself).
        scope.launch(callMediaDispatcher) {
            try {
                releaseMedia()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // RVW22 F42: a native release that throws is logged rather than left to the scope's
                // uncaught-exception handler — an unhandled launch failure takes the process down, and
                // the user has already been told the call ended.
                FlashLog.e("CALL", "releaseMedia failed call=$callId", t)
            }
        }
        if (notifyPeer) {
            scope.launch {
                sendFrame(CallWireFrame.Hangup(callId = callId, from = localDeviceId))
            }
        }
        onEnded(this)
    }

    /**
     * Closes the PeerConnection, stops the event collectors and releases the microphone
     * and camera. Idempotent. Lifecycle-locked: runs to completion before any concurrent
     * [startMedia] may enter, so the next acquisition never observes mid-teardown native
     * state. Runs on the media thread ([onMediaThread]): `close()` and stream/track release
     * are native calls. Callers: [end] (via a pinned launch) and [startMedia]'s unwind.
     */
    private suspend fun releaseMedia() {
        mediaLifecycleMutex.withLock { releaseMediaLocked() }
    }

    /** [releaseMedia] with the lifecycle lock already held (startMedia's ended-path). */
    private suspend fun releaseMediaLocked(): Unit = onMediaThread {
        iceRenewalJob?.cancel()
        iceRenewalJob = null
        statsJob?.cancel()
        statsJob = null
        // The sampler thread belongs to the call, not the process: a finished call must not
        // hold it. `close()` is idempotent and releaseMedia is too, so a second pass is a no-op.
        statsDispatcher = null
        _stats.value = null
        eventJobs.toList().forEach { it.cancel() }
        eventJobs.clear()
        // Unpublish first: the UI unbinds its renderer sinks off the back of these flows,
        // and every track they hold is about to be stopped.
        _localVideoStreamTrack.value = null
        _remoteVideoStreamTrack.value = null
        remoteAudio = null
        // ADR-102 D10 / ERROR-123: the screen leaves the sender, then the capture stops, then the connection closes (S2).
        shareWatchdogJob?.cancel()
        if (shareRun.handle != null) {
            val shareSender = videoSender
            shareRun.closeAfter { shareSender?.replaceTrack(null) }
        }
        cameraStashedForShare = null
        // The governor's rung and the encoder's parameters have to agree, so the only place the
        // governor is allowed to forget is the place the encoder ceases to exist.
        audioSender = null
        videoSender = null
        governor.reset()
        lastIntervalLoss = null
        runCatching { peerConnection?.close() }
        peerConnection = null
        runCatching { localStream?.release() }
        localStream = null
    }

    /**
     * Host calls this when the WS signaling session to the peer died.
     *
     * Opens a window instead of ending the call (ERROR-033). This used to be an immediate
     * `end(DISCONNECTED)` on the reasoning that "a call cannot survive its signaling session" —
     * true in the long run, false over the two to five seconds a mesh roam actually takes, and it
     * pre-empted every recovery mechanism in this file: the ICE restart in [recoverIce] can only be
     * delivered over signaling, so killing the call the moment signaling drops guaranteed the
     * restart never happened on the one failure it exists for.
     *
     * The window is sized by [disconnectGraceMs], the same budget the media path gets, because the
     * two outages are the same outage. [onSignalingRestored] closes it; expiry ends the call.
     */
    public fun onSignalingLost() {
        if (ended) return
        if (signalingGraceJob?.isActive == true) return // already counting
        // An answer that was on its way is lost with the session; the callee's next vu=1 is a real request again.
        videoOfferAwaitingAnswer = false
        FlashLog.i("CALL", "signaling lost, holding call for ${disconnectGraceMs}ms call=$callId")
        signalingGraceJob = scope.launch {
            delay(disconnectGraceMs)
            if (!ended) {
                FlashLog.w("CALL", "signaling did not return, ending call=$callId")
                end(FlashCallEndReason.DISCONNECTED, notifyPeer = false)
            }
        }
    }

    /**
     * Host calls this when a signaling session to the peer is live again.
     *
     * Cancels the [onSignalingLost] window. It does **not** revive the media path — that is
     * [recoverIce]'s job, and its own window is still running underneath this one. What it does is
     * make the restart offer deliverable, which is the only reason the call was kept alive.
     */
    public fun onSignalingRestored() {
        if (ended) return
        if (signalingGraceJob?.isActive != true) return
        FlashLog.i("CALL", "signaling restored, call held call=$callId")
        signalingGraceJob?.cancel()
        signalingGraceJob = null
        // A status sent while signaling was down went nowhere; say it again.
        sendStatus()
        retryUpgradeOffer()
    }

    private companion object {
        /** How often a flowing call writes its "stats flow" line. */
        private const val STATS_FLOW_LOG_PERIOD_US: Long = 10_000_000L

        /**
         * Cap on [deferredFrames]. A peer trickles a handful of host candidates on a LAN;
         * anything past this is a flood, not a race, and must not grow without bound.
         */
        const val MAX_DEFERRED_FRAMES = 64

        /**
         * Allocator weights, and the reason a video call can be understood on a bad link.
         *
         * `bitratePriority` is relative and defaults to 1.0 for every stream, so the pair below
         * asks the allocator to serve voice roughly eight times more eagerly than video when the
         * estimate is too small for both. Voice needs ~32 kbit/s of a link that must be at least
         * a few hundred; the weighting only ever matters in the region where video was going to
         * be ugly regardless.
         *
         * Not tiered: these are ratios, and the ratio voice needs does not depend on the handset.
         * (AUDIO_BITRATE_PRIORITY / VIDEO_BITRATE_PRIORITY moved to the sender-tuning seam
         * (RtpSenderTuning.kt) with the rest of the native-knob plumbing — S2e.)
         */
        const val BPS_PER_KBPS = 1_000

        /** ADR-102: how often the presenter looks at its capture (first frame, then the captured size). */
        const val SHARE_WATCHDOG_MS = 1_000L

        /** Minimum interval between proactive mid-call TURN credential renewals. */
        const val MIN_ICE_RENEWAL_INTERVAL_MS = 15_000L
    }
}
