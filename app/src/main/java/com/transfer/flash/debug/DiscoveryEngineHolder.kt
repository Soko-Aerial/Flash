@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.debug

import com.transfer.flash.core.common.result.runSuspendCatching
import com.transfer.flash.core.persistence.db.runInWriteTransaction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.Manifest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashDeviceKind
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.common.protocol.FlashTextFraming
import com.transfer.flash.core.discovery.core.CompositeDiscovery
import com.transfer.flash.core.discovery.core.FlashAdvertisedIdentity
import com.transfer.flash.core.discovery.core.DiscoveryVisibility
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.messaging.DefaultPeerNameDirectory
import com.transfer.flash.core.messaging.FlashChatRepository
import com.transfer.flash.core.messaging.PeerNameDirectory
import com.transfer.flash.core.messaging.RealFlashChatRepository
import com.transfer.flash.core.messaging.reconcilePeerNameFromDirectory
import com.transfer.flash.core.messaging.refreshPeerNameIfChanged
import com.transfer.flash.core.messaging.protocol.ChatTextFrameCodec
import com.transfer.flash.core.messaging.protocol.DirectChatFamily
import com.transfer.flash.core.messaging.protocol.DirectMessageActionCodec
import com.transfer.flash.core.messaging.protocol.GroupFrameCodec
import com.transfer.flash.core.messaging.protocol.GroupWireFrame
import com.transfer.flash.core.messaging.protocol.dialsOnDemand
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.ptt.protocol.PttFrameCodec
import com.transfer.flash.core.ptt.protocol.PttAudioFrame
import com.transfer.flash.core.ptt.protocol.PttSessionCodec
import com.transfer.flash.core.network.FlashNetwork
import com.transfer.flash.core.network.bridge.DiscoveryRouteBinder
import com.transfer.flash.core.network.mode.ConnectionModeController
import com.transfer.flash.core.network.mode.ConnectionModePolicy
import com.transfer.flash.core.network.mode.ConnectionStrategy
import com.transfer.flash.core.network.mode.LinkView
import com.transfer.flash.core.network.planner.AutoConnector
import com.transfer.flash.core.network.planner.ConnectionPlanner
import com.transfer.flash.core.network.presence.PresenceCodec
import com.transfer.flash.core.network.presence.PresenceExchange
import com.transfer.flash.core.network.presence.PresenceLocalView
import com.transfer.flash.core.network.remembered.RememberedRoutes
import com.transfer.flash.core.network.sweep.SweepController
import com.transfer.flash.core.network.sweep.SweepSituation
import com.transfer.flash.core.network.sweep.SweepState
import com.transfer.flash.core.network.sweep.TcpHostProbe
import com.transfer.flash.core.engine.MagicFrameRouter
import com.transfer.flash.core.network.ws.WsFlashNetwork
import com.transfer.flash.core.network.ws.WsSession
import com.transfer.flash.core.network.tls.TlsOptions
import com.transfer.flash.core.network.tls.TofuPinVerifier
import com.transfer.flash.core.network.tls.requireTransportSecurity
import com.transfer.flash.core.swarm.api.FlashSwarm
import com.transfer.flash.core.swarm.api.FlashSwarmConfig
import com.transfer.flash.core.engine.swarm.SwarmHostBinding
import com.transfer.flash.core.engine.hubfiles.HubFileBinding
import com.transfer.flash.core.enterprise.files.DiskHubFileStorage
import com.transfer.flash.core.enterprise.files.HubFileTransfers
import com.transfer.flash.core.engine.swarm.MessagingSwarmGroupContext
import com.transfer.flash.core.engine.swarm.AndroidPieceStorage
import com.transfer.flash.core.engine.swarm.RoomSwarmStateStore
import com.transfer.flash.core.swarm.model.SwarmManifest
import com.transfer.flash.core.security.crypto.E2eFrameCodec
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.crypto.FlashFingerprint
import com.transfer.flash.core.security.crypto.KeystoreFlashCrypto
import com.transfer.flash.core.security.crypto.SecureBinaryFrameCodec
import com.transfer.flash.core.security.enterprise.EnterpriseTrustStore
import com.transfer.flash.core.security.identity.AndroidPreferencesIdentityStore
import com.transfer.flash.core.engine.FlashPathSanitizer
import com.transfer.flash.core.engine.bindLanSession
import com.transfer.flash.core.engine.openSeekableSource
import com.transfer.flash.core.engine.readAndroidSourceIdentity
import com.transfer.flash.core.security.trust.AndroidPreferencesTrustStore
import com.transfer.flash.core.enterprise.AndroidPreferencesEnterpriseTrustStore
import com.transfer.flash.core.enterprise.EnterpriseHub
import com.transfer.flash.core.enterprise.HubRevocationCache
import com.transfer.flash.core.enterprise.HubRevocationGossip
import com.transfer.flash.core.messaging.hub.FlashRelayHubPort
import java.security.KeyStore
import java.security.SecureRandom
import javax.net.ssl.KeyManagerFactory
import com.transfer.flash.core.calling.CallCoordinator
import com.transfer.flash.core.calling.CallIceResolution
import com.transfer.flash.core.calling.CallIceServerSpec
import com.transfer.flash.core.calling.CallMediaPathPolicy
import com.transfer.flash.core.calling.CallRouteCapabilities
import com.transfer.flash.core.calling.FEATURE_HW_VIDEO
import com.transfer.flash.core.calling.FEATURE_VIDEO_UPGRADE
import com.transfer.flash.core.calling.FlashCalling
import com.transfer.flash.core.calling.FlashWebRtcEngine
import com.transfer.flash.core.calling.HubCallIceSnapshot
import com.transfer.flash.core.calling.resolvePeerCallIce
import com.transfer.flash.core.calling.OffLanCallEligibility
import com.transfer.flash.core.calling.parseCallMediaPathPolicy
import com.transfer.flash.core.calling.model.FlashCallDirection
import com.transfer.flash.core.calling.model.FlashCallState
import com.transfer.flash.core.calling.protocol.CallFrameCodec
import com.transfer.flash.core.calling.protocol.CallWireFrame
import com.transfer.flash.calling.FlashCallRinger
import com.transfer.flash.calling.FlashCallService
import com.transfer.flash.pairing.PairingCoordinator
import com.transfer.flash.core.ptt.FlashPtt
import com.transfer.flash.core.ptt.PttPressOutcome
import com.transfer.flash.core.ptt.PttSessionEngine
import com.transfer.flash.ptt.PttSessionService
import com.transfer.flash.core.ptt.floor.PttFloorState
import com.transfer.flash.core.transfer.FileSourceOpener
import com.transfer.flash.core.transfer.SourceIdentity
import com.transfer.flash.core.transfer.SourceIdentityProvider
import com.transfer.flash.core.transfer.FlashTransferRepository
import com.transfer.flash.core.transfer.RealFlashTransferRepository
import com.transfer.flash.core.transfer.TransferFailureText
import com.transfer.flash.core.engine.store.RoomRememberedEndpointStore
import com.transfer.flash.core.engine.store.RoomTransferStore
import com.transfer.flash.core.transfer.chunked.ChunkFrame
import com.transfer.flash.core.transfer.chunked.ReceiveEvent
import com.transfer.flash.core.transfer.chunked.ReceivePipeline
import com.transfer.flash.core.transfer.chunked.WholeFileCheck
import com.transfer.flash.core.transfer.multistream.StreamChannel
import com.transfer.flash.core.transfer.policy.FileRandomAccessSinkHandle
import com.transfer.flash.core.transfer.policy.RandomAccessChunkSink
import com.transfer.flash.core.transfer.policy.RandomAccessSinkHandle
import com.transfer.flash.core.transfer.policy.TransferReconnectResumePolicy
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.identity.AppIdentity
import com.transfer.flash.MainActivity
import com.transfer.flash.notifications.FlashConversationDescriptor
import com.transfer.flash.notifications.FlashNotificationManager
import com.transfer.flash.notifications.FlashNotificationPrefs
import com.transfer.flash.ui.settings.FlashNotificationSetting
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.Source
import okio.source
import com.transfer.flash.core.common.perf.AndroidNetworkBand

/**
 * Process-wide engine holder for the debug Dev Console and background service.
 *
 * Utilizes [WsFlashNetwork] as the full-duplex WebSocket mesh network layer,
 * wired to [RealFlashChatRepository] for instant messaging and [RealFlashTransferRepository]
 * with [ReceivePipeline] for chunked binary file transfers.
 *
 * Received files land at `<external-files>/FlashReceived/<transferId>/<safeFileName>` written
 * via random-access handles at exact chunk offsets (`index * chunkSize`), which is REQUIRED
 * for correct out-of-order multi-stream assembly (ADR-015).
 */
object DiscoveryEngineHolder {
    /** The single AppEngine DataStore owns look offers, including background receipt. */
    @Volatile
    internal var lookStore: com.transfer.flash.core.persistence.settings.FlashSettingsDataStore? = null


    private const val TAG_DISCOVERY = "DISCOVERY"
    /** Hub settings preferences: content-via-hub, announcement notifications and the debug organisation-list override. */
    private const val HUB_PREFS = "flash_hub_settings"
    private const val PREF_MASTER_OVERRIDE_URL = "master_override_url"
    private const val PREF_MASTER_OVERRIDE_KEY = "master_override_key"
    private const val TAG_TRANSFER = "TRANSFER"
    private const val TAG_CHAT = "CHAT"
    private const val TAG_WS = "WS"
    private const val RECEIVED_FILES_DIRECTORY = "FlashReceived"

    /** Explicit Dev Console test payload URI — intentionally streams generated bytes. */
    private const val TEST_PAYLOAD_URI = "file:///dummy/test_payload.bin"

    /**
     * How long auto-resume waits after a session comes up before re-offering. Long enough for
     * `WsFlashNetwork.registerSession` to have closed the loser of a two-way dial, short next to the
     * seconds the link was already down.
     */
    private const val SETTLE_BEFORE_RESUME_MS = 750L

    private const val XFER_PREFIX = "FLASH_XFER"
    private const val PAIR_PREFIX = "FLASH_PAIR"

    /**
     * Calling-signaling prefix (C7 / ADR-025). Held here as a prefix the holder recognizes itself
     * rather than going through `CallFrameCodec.decode`, so the inbound gate and the module's own
     * `onInboundText` never decode the same frame twice per inbound text frame.
     */
    private const val CALL_PREFIX = "FLASH_CALL"

    /**
     * Zello PTT hook emitted by tydtech-firmware clip mics (see docs/android-platform-notes.md).
     * The same press also emits scanner/lowercase/uppercase variants — this receiver listens
     * to the Zello down action ONLY so one press fans out exactly once. Single-press v1:
     * the up action is intentionally not observed.
     */
    private const val PTT_DOWN_ACTION = "com.zello.ptt.down"
    /**
     * Minimum gap between two accepted PTT presses; the OEM emits one down per click. The inbound
     * ping dedup set that used to live here is gone with the rest of the duplicate ping pipeline —
     * `FlashPtt` owns it (see [com.transfer.flash.core.ptt.PttSessionEngine]).
     */
    private const val PTT_DEBOUNCE_MS = 800L

    @Volatile
    private var composite: CompositeDiscovery? = null

    @Volatile
    private var network: WsFlashNetwork? = null

    @Volatile
    private var transferRepo: FlashTransferRepository? = null
    private val _transfersFlow = MutableStateFlow<FlashTransferRepository?>(null)
    val transfersFlow: StateFlow<FlashTransferRepository?> = _transfersFlow.asStateFlow()

    private val _networkFlow = MutableStateFlow<FlashNetwork?>(null)
    val networkFlow: StateFlow<FlashNetwork?> = _networkFlow.asStateFlow()

    /**
     * The user's "Keep listening in the background" opt-in (ADR-232), mirrored from
     * `FlashSettingsDataStore.backgroundTransfers`.
     *
     * Read-only here: [setBackgroundTransfers] is the only writer, because every write is also
     * copied to [PREFS_FLAGS]. That copy exists for the two host paths that decide whether to stay
     * reachable and do **not** have the settings store open:
     *  - [FlashKeepaliveWorker] runs in a cold process where `AppEngine.start()` never ran (so this
     *    mirror is still `false`), and it cannot open the settings DataStore itself — a second
     *    instance for the same file throws inside a process (see `FlashSettingsDataStore`'s
     *    construction contract), and the UI may start in that very process later.
     *  - [FlashBackgroundService] can be regenerated by `START_STICKY` after the process died, which
     *    also leaves the mirror empty.
     * Both call [keepListeningInBackground] and so honour the opt-in either way. The copy is a cache
     * of one boolean, never the source of truth: only the settings store decides the real value.
     */
    @Volatile
    var backgroundTransfers: Boolean = false
        private set

    /** Records the opt-in and, when a context is available, leaves the cold-process copy behind. */
    fun setBackgroundTransfers(context: Context?, enabled: Boolean) {
        backgroundTransfers = enabled
        context?.let { ctx -> runCatching { writeKeepListeningFlag(ctx, enabled) } }
    }

    /**
     * The opt-in as a process that never booted [AppEngine] can see it: the live mirror when this
     * process has one, otherwise the value the last foreground process wrote to disk.
     */
    fun keepListeningInBackground(context: Context): Boolean =
        backgroundTransfers || runCatching { readKeepListeningFlag(context) }.getOrDefault(true)

    @Volatile
    private var chatRepo: FlashChatRepository? = null
    @Volatile
    var radioPort: com.transfer.flash.core.messaging.radio.RadioOutboxPort? = null

    @Volatile
    private var dataServer: com.transfer.flash.core.network.datachannel.DataChannelServer? = null

    @Volatile
    private var pairing: PairingCoordinator? = null

    @Volatile
    private var trustStoreRef: AndroidPreferencesTrustStore? = null

    @Volatile
    private var enterpriseTrustStoreRef: EnterpriseTrustStore? = null

    @Volatile
    private var orgPeerResolverRef: com.transfer.flash.core.enterprise.OrgPeerResolver? = null
    private var orgSnapshotCoordinatorRef: com.transfer.flash.core.enterprise.OrgSnapshotCoordinator? = null

    /** The one object for everything about the organisation hub (ADR-120); null while the engine is stopped. */
    @Volatile
    private var enterpriseHubRef: EnterpriseHub? = null
    private var orgOnboardingRef: com.transfer.flash.core.enterprise.orgs.OrgOnboarding? = null
    private val orgJoinScreenVisible = MutableStateFlow(false)

    /** Single D8 peer display-name resolver shared across chat, calling, pairing, hub files, and notifications. */
    @Volatile
    private var peerNamesRef: PeerNameDirectory? = null

    /** Hook installed by [com.transfer.flash.di.AppEngine] so an admin-locked Hub rename updates DataStore too. */
    @Volatile
    internal var onLocalNameAdopted: ((String) -> Unit)? = null

    private val offLanCallSignalSeq = java.util.concurrent.atomic.AtomicLong(0L)

    /** User opt-in to let the hub carry readable chat content (ADR-121). Default OFF; stored in SharedPreferences. */
    private val hubContentViaHubFlag = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val announcementNotificationsFlag = kotlinx.coroutines.flow.MutableStateFlow(true)
    private val hubGroupPolicyRef = kotlinx.coroutines.flow.MutableStateFlow(
        com.transfer.flash.core.enterprise.HubGroupPolicyMonitor.SAFE_DEFAULT,
    )
    val hubGroupPolicy: kotlinx.coroutines.flow.StateFlow<com.transfer.flash.core.enterprise.HubGroupPolicy> =
        hubGroupPolicyRef.asStateFlow()

    /**
     * Live WebRTC calling engine (C7 / ADR-025). Constructed in [startEngineLocked], torn down in
     * [stopAll].
     *
     * Held as the module's public contract, not as the concrete `CallCoordinator`: every caller in
     * the app — inbound routing, the signaling-lifecycle collector, [currentCalling], the ringing
     * service and the notification action receiver — uses interface members only, so the concrete
     * type is needed nowhere but the construction site itself.
     */
    @Volatile
    private var calling: FlashCalling? = null

    /**
     * Owned here rather than by [FlashCallService] or the UI: a call has to ring even when the app
     * is closed (no activity) and even if the platform refuses to promote the call service to the
     * foreground. The engine outlives both, so the ring follows the call state machine for as long
     * as signaling exists. Released only in [stopAll].
     */
    @Volatile
    private var callRinger: FlashCallRinger? = null

    private var binderJob: Job? = null
    private var autoConnectJob: Job? = null
    private var callRingJob: Job? = null

    /**
     * The shared auto-connector (PC2), hoisted to a field so the screen-on re-arm ([onScreenOn])
     * wakes the same planner as the periodic loop instead of racing a second, independent one.
     */
    @Volatile
    private var autoConnector: AutoConnector? = null

    /** Presence sharing (PC4, ADR-046); consulted by the text router and the auto-connector. */
    @Volatile
    private var presenceExchange: PresenceExchange? = null
    private var presenceJob: Job? = null

    /**
     * DR1 (ADR-047): the addresses paired peers were last authenticated at. The re-arm resets its
     * backoff, because a rejoined network is exactly when an old route may work again.
     */
    @Volatile
    private var rememberedRoutes: RememberedRoutes? = null
    private var rememberedJob: Job? = null
    private val magicRouter = MagicFrameRouter()

    /**
     * DR3 (ADR-047): the subnet sweep behind Nearby's "Scan network" and the automatic fallback for
     * a network that hides its devices from discovery.
     */
    @Volatile
    private var sweepController: SweepController? = null
    private var sweepJob: Job? = null
    private var sweepStateJob: Job? = null
    private val _sweepState = MutableStateFlow<SweepState>(SweepState.Idle)

    /** The sweep's progress and outcome, for the Nearby screen. Idle until the stack has booted. */
    val sweepState: kotlinx.coroutines.flow.StateFlow<SweepState> = _sweepState

    /**
     * The user's "Scan network". False when nothing started: a scan is already running, the previous
     * one ended a moment ago, or the engine is not up. [sweepState] says which.
     */
    fun scanNetwork(): Boolean = sweepController?.scanNow() ?: false

    /** Connection mode (PC5, ADR-048): re-times sessions on a mode change and runs ECO's rules. */
    @Volatile
    private var modeController: ConnectionModeController? = null
    private var modeJob: Job? = null

    /**
     * The devices the call in progress needs a session with (the peer of a 1:1 call, the
     * participants of a group call; empty when idle); ECO keeps those sessions (PC5, ERROR-086 (k)).
     */
    @Volatile
    private var busyPeerIds: Set<String> = emptySet()

    private val nearbyComposed = MutableStateFlow(false)
    private val uiStarted = MutableStateFlow(false)
    private val _nearbyVisible = MutableStateFlow(false)

    /**
     * The Nearby screen is (not) composed. ECO dials unpaired peers only while it is on screen, so
     * they can be paired (PC5, plan §3.4). The UI calls this from the screen's composition.
     */
    fun setNearbyVisible(visible: Boolean) {
        nearbyComposed.value = visible
        _nearbyVisible.value = visible && uiStarted.value
    }

    /** The activity is started (on screen); a composed Nearby tab behind a stopped activity is not open. */
    fun setUiStarted(started: Boolean) {
        uiStarted.value = started
        _nearbyVisible.value = nearbyComposed.value && started
        // Hub files stopped by the Android 15 service timeout continue once the person is back (ADR-216).
        if (started) hubFileBindingRef?.start()
    }

    /** The connection policy for the current mode and tier; read per use. */
    private fun connectionPolicy(): ConnectionModePolicy =
        ConnectionModePolicy.of(_discoveryMode.value, performanceMode)

    /** Local device id, cached so [onScreenOn] can run a sweep without re-reading identity. */
    @Volatile
    private var localDeviceId: String? = null

    /** Local display name, cached for the PTT ping frame's senderName field. */
    @Volatile
    private var localDeviceName: String? = null
    private val _localFriendlyName = MutableStateFlow<String?>(null)
    val localFriendlyName: StateFlow<String?> = _localFriendlyName.asStateFlow()

    /**
     * Attempt budget for restarting roam-killed sends, hoisted to a field so the budget survives
     * individual session-up edges — a per-edge instance would grant an unbounded number of attempts,
     * which is the thing the policy exists to prevent (ERROR-035).
     */
    private val reconnectResume = TransferReconnectResumePolicy()

    /**
     * Application context, cached for the engine's lifetime so the hooks that fire *outside* a
     * caller-supplied context — [onScreenOn]'s foreground-promotion retry and the Wi-Fi rejoin
     * hook handed to [WsFlashNetwork] — can reach [FlashBackgroundService]. Cleared by [stopAll];
     * an application context is a process-lifetime singleton, so holding it leaks nothing.
     */
    @Volatile
    private var appContextRef: Context? = null

    /**
     * Screen-on / user-present re-arm receiver, registered for the ENGINE's lifetime (ERROR-031).
     *
     * It used to live in [FlashBackgroundService], registered in `onCreate` and unregistered in
     * `onDestroy`. That service destroys its own instance when Android 12+ refuses its foreground
     * promotion while deliberately leaving the engine running — so the refused path tore down the
     * engine's only way to notice the screen coming back, leaving it with no foreground service AND
     * no re-arm. Exactly the same reasoning that moved the power locks here.
     *
     * These broadcasts cannot be declared in the manifest, so runtime registration is the only
     * option. Held from [startEngineLocked] until [stopAll].
     */
    @Volatile
    private var screenReceiver: BroadcastReceiver? = null

    /**
     * Hardware PTT receiver, registered for the ENGINE's lifetime like [screenReceiver].
     * An Activity-registered receiver dies with the UI; PTT must keep working backgrounded.
     * Implicit OEM broadcasts cannot be manifest-declared on Android 8+, so runtime
     * registration here is the only option. Held from [startEngineLocked] until [stopAll].
     */
    @Volatile
    private var pttReceiver: BroadcastReceiver? = null

    /** Last accepted hardware PTT down edge, for [PTT_DEBOUNCE_MS] press debouncing. */
    @Volatile
    private var lastPttDownMs: Long = 0L

    /**
     * Live PTT voice-session driver (ADR-032). Constructed in [startEngineLocked] once pairing
     * exists; torn down in [stopAll]. Null outside the engine lifetime — every call site treats
     * null as "engine not started" and degrades (tap-to-talk surface).
     *
     * The module owns ping decode/dedup and the session floor; this host only owns the mic grant,
     * the hardware receiver, the foreground service and the notification surface.
     */
    @Volatile
    private var pttEngine: FlashPtt? = null

    // Bug 3: auto-download settings, mirrored from FlashSettingsDataStore by AppEngine
    @Volatile
    var autoDownloadVoice: Boolean = true
    @Volatile
    var autoDownloadImage: Boolean = true
    @Volatile
    var autoDownloadVideo: Boolean = false
    @Volatile
    var autoDownloadFile: Boolean = false

    /**
     * ERROR-031 / D8: "Prioritise voice quality", mirrored from FlashSettingsDataStore by AppEngine
     * and read by [CallCoordinator] once a second for the life of a call.
     *
     * A mirrored `var` rather than a Flow handed to `core:calling`, for the same reason the
     * auto-download flags above are: the calling module must not know that DataStore exists
     * (ADR-024), and the coordinator only ever needs the value at the instant it asks.
     */
    @Volatile
    var prioritiseVoiceQuality: Boolean = true

    /** "Send smaller video in groups" (ADR-053), mirrored like [prioritiseVoiceQuality]. */
    @Volatile
    var smallerVideoForMany: Boolean = false

    /** "Help share group files" and "Keep finished files available" (ERROR-1167), mirrored the same way. */
    @Volatile
    var swarmHelpShare: Boolean = true
    @Volatile
    var swarmKeepFinishedFiles: Boolean = true

    /**
     * Settings → Calling → "Calls only through a relay", mirrored from `FlashSettingsDataStore` by
     * `AppEngine` and read by the call ICE resolver for every call.
     *
     * A mirrored `var` for the same ADR-024 reason as the flags above. Unlike them it changes what
     * ICE may be offered at all: when it is on and a TURN relay exists, calls are forced through
     * `IceTransportPolicy.Relay`; when it is on and no relay exists, a call is refused rather than
     * quietly going direct — which is what the user asked to prevent. A change applies to the NEXT
     * call: a live call keeps the policy it started with (ADR-381).
     *
     * TGFIX finding 1: this used to be a `var` defaulting to `false` whose only writer was `AppEngine`,
     * so a process booted by the background service, the keepalive worker or a notification action
     * resolved every call with the switch OFF. It is now [relayOnlyGate]: unknown until the persisted
     * value is read, unknown fails closed, and a cold-process copy is loaded at engine boot.
     */
    val relayOnlyGate: RelayOnlyCallsGate = RelayOnlyCallsGate(
        readCached = { relayOnlyFlagsContext?.let { readRelayOnlyFlag(it) } },
        writeCached = { enabled -> relayOnlyFlagsContext?.let { writeRelayOnlyFlag(it, enabled) } },
    )

    @Volatile
    private var relayOnlyFlagsContext: Context? = null

    /** The relay-only value to enforce right now: unknown counts as ON (fail closed). */
    val relayOnlyCalls: Boolean get() = relayOnlyGate.effective

    /** The single writer, called by `AppEngine` with the settings store's value. */
    fun setRelayOnlyCalls(context: Context, enabled: Boolean) {
        relayOnlyFlagsContext = context.applicationContext
        relayOnlyGate.set(enabled)
    }

    /**
     * ERROR-033: the device's performance tier, mirrored from `FlashSettingsDataStore` by
     * `AppEngine` (which resolves an unset/"auto" preference by classifying the hardware).
     *
     * A mirrored `var` read through a lambda for the same ADR-024 reason as
     * [prioritiseVoiceQuality]: `core:calling` and `core:network` must not know DataStore exists.
     *
     * Defaults to [FlashPerformanceMode.HIGH] — i.e. the stack's pre-tiering behaviour — so that
     * anything reading this before the mirror is installed behaves exactly as it did before this
     * feature existed. A `LOW` default would silently degrade every device during boot.
     *
     * Read per use, never captured: pinning a tier from Settings takes effect on the next call
     * and the next connection without a restart.
     */
    @Volatile
    var performanceMode: FlashPerformanceMode = FlashPerformanceMode.HIGH
        set(value) {
            field = value
            // PC5: the tier feeds the connection policy, whose change re-times live sessions.
            modeController?.refresh()
        }

    /**
     * Group file sharing via swarm transfer (SW-8). Default TRUE since 2026-10-19 (owner decision O-8). Read once from
     * the settings store at start ([com.transfer.flash.di.AppEngine]) and mirrored here; a change needs a restart.
     */
    @Volatile
    var groupSwarmEnabled: Boolean = true

    @Volatile
    private var swarmBinding: SwarmHostBinding? = null

    /** Files through the organisation hub (ADR-216): claims sends to peers out of reach and downloads received tickets. */
    @Volatile
    private var hubFileBindingRef: HubFileBinding? = null

    @Volatile
    private var dbRef: com.transfer.flash.core.persistence.db.FlashDatabase? = null

    @Volatile
    private var receivedDirRef: File? = null

    @Volatile
    private var cryptoRef: KeystoreFlashCrypto? = null

    @Volatile
    private var identityRef: FlashAdvertisedIdentity? = null

    fun currentSwarm(): FlashSwarm? = swarmBinding?.swarm

    fun attachSwarm(config: FlashSwarmConfig = FlashSwarmConfig()): FlashSwarm? {
        synchronized(this) {
            swarmBinding?.let { return it.swarm }
            val net = network as? WsFlashNetwork ?: return null
            val xfer = transferRepo as? RealFlashTransferRepository ?: return null
            val chat = chatRepo as? RealFlashChatRepository ?: return null
            val db = dbRef ?: return null
            val ctx = appContextRef ?: return null
            val gate = chat.groupGate
            val localId = identityRef?.deviceId?.value ?: return null
            val cryptoInstance = cryptoRef ?: return null
            val groupContext = MessagingSwarmGroupContext(
                localDeviceId = localId,
                groupGate = gate,
                groupMemberDao = { db.groupMemberDao() },
                groupCrypto = com.transfer.flash.core.engine.group.FlashGroupCrypto(cryptoInstance),
                groupTitleLookup = { db.conversationDao().get(it)?.title },
            )
            val storage = AndroidPieceStorage(
                context = ctx,
                destinationDir = receivedDirRef ?: File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "FlashReceived"),
            )
            val stateStore = RoomSwarmStateStore(db.swarmDao())
            val binding = SwarmHostBinding(
                config = config,
                localDeviceId = localId,
                scope = appScope,
                magicRouter = magicRouter,
                network = net,
                transferRepository = xfer,
                groupContext = groupContext,
                storage = storage,
                stateStore = stateStore,
                chatRepository = chat,
                isCallActive = { calling?.activeCall?.value?.let { it.state != FlashCallState.ENDED } == true },
                isServingEnabled = { userDiscoveryMode != FlashDiscoveryMode.ECO },
                isHelpingOthers = { swarmHelpShare },
                isKeepingFinished = { swarmKeepFinishedFiles },
            )
            swarmBinding = binding
            return binding.swarm
        }
    }

    fun detachSwarm() {
        synchronized(this) {
            swarmBinding?.detach()
            swarmBinding = null
        }
    }

    /**
     * Sends group file [messageId] through the hub for [recipients], the members the direct pipeline could not reach
     * (ADR-217). Returns the hub transfer id, or null when the hub cannot carry it now.
     */
    suspend fun sendGroupFileThroughHub(
        groupId: String,
        messageId: String,
        uri: String,
        fileName: String,
        sizeBytes: Long,
        recipients: List<String>,
    ): String? = hubFileBindingRef?.claimGroup(groupId, messageId, uri, fileName, sizeBytes, recipients)?.value

    suspend fun prepareSwarmOrigin(
        groupId: String,
        messageId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        uri: String,
    ): Pair<SwarmManifest, String>? {
        return swarmBinding?.prepareOrigin(groupId, messageId, fileName, mimeType, sizeBytes, uri)
    }

    suspend fun ensurePeerSession(deviceId: String): Boolean =
        autoConnector?.ensureSession(deviceId) ?: false

    /**
     * Voice-call quiet flag: true while a call is ACTIVE, driven by the [CallCoordinator.activeCall]
     * collector next to the ringer wiring. While set, the auto-connect sweep is skipped and
     * discovery drops to ECO (see [setCallActive]): both exist to keep mDNS chatter and TCP dial
     * bursts off the half-duplex radio carrying Opus/RTP on low-end devices. Read per sweep tick,
     * never captured, so a mid-call state change takes effect on the next tick at the latest.
     */
    @Volatile
    private var callActive = false

    /**
     * Bug 3: invoked by [handleInboundBinary] after [RealFlashTransferRepository.onIncomingOffered]
     * so the auto-download policy can auto-accept known MIME types without user interaction.
     * Set inside [ensureStarted] to capture the local [acceptOffer] lambda.
     */
    @Volatile
    var onIncomingOffer: ((transferId: String, peerDeviceId: String?) -> Unit)? = null

    @Volatile
    private var sendXferControl: ((peerDeviceId: String, action: String, transferId: String) -> Unit)? = null

    /** C-11: a `cancel` frame that names why the receiver refused the file (see `TransferFailureText.refusalSentence`). */
    private var sendXferRefuseControl: ((peerDeviceId: String, transferId: String, reason: String) -> Unit)? = null

    // #16: recreatable so stopAll can cancel every collector/session job launched on it. A cancelled
    // CoroutineScope stays cancelled, so ensureStarted swaps in a fresh one when restarting.
    private var appScope = newAppScope()

    private fun newAppScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Engine startup can outlive the broadcast waiting on it. The listener's timeout detaches
    // from the startup job while ensureStarted retains its atomic start/stop contract.
    private val notificationReplyStartupScope = newAppScope()
    private val notificationReplyStartupLock = Any()
    private var notificationReplyStartup: Deferred<FlashChatRepository?>? = null

    @Volatile
    private var networkRestartJob: Job? = null

    /**
     * CPU wake lock keeping the mesh alive across screen-off / Doze. Without it the CPU is throttled,
     * so the WebSocket keepalive pings stall and inbound frames are processed far too late.
     *
     * ERROR-026: these locks belong to the ENGINE's lifetime, not to a
     * [FlashBackgroundService] instance. The service used to own them, which meant its
     * foreground-refused path (`startForeground` rejected on a sticky restart while backgrounded,
     * then `stopSelf`) released them in `onDestroy` while deliberately leaving the engine running
     * in-process — disarming both power locks in precisely the situation they exist for. Held from
     * [ensureStarted] until [stopAll].
     */
    @Volatile
    private var wakeLock: PowerManager.WakeLock? = null

    /**
     * Keeps the Wi-Fi radio fully powered while backgrounded. In power-save the radio parks between
     * beacons and physically drops packets our sockets and mDNS multicast reception depend on — a
     * loss no software watchdog can forgive, unlike a late keepalive tick.
     * `WIFI_MODE_FULL_LOW_LATENCY` (API 29+) additionally biases the radio toward low latency.
     * See [wakeLock] for why the engine owns this rather than the service.
     */
    @Volatile
    private var wifiLock: WifiManager.WifiLock? = null

    /** Serializes start/stop so racing callers cannot leak duplicate NSD engines/servers. */
    private val lifecycleMutex = Mutex()

    fun current(): CompositeDiscovery? = composite

    fun currentNetwork(): FlashNetwork? = network

    fun currentTransfers(): FlashTransferRepository? = transferRepo

    fun currentChats(): FlashChatRepository? = chatRepo

    suspend fun chatsForNotificationReply(context: Context): FlashChatRepository? {
        currentChats()?.let { return it }
        val appContext = context.applicationContext
        val startup = synchronized(notificationReplyStartupLock) {
            notificationReplyStartup ?: notificationReplyStartupScope.async {
                ensureStarted(appContext)
                currentChats()
            }.also { attempt ->
                notificationReplyStartup = attempt
                attempt.invokeOnCompletion {
                    synchronized(notificationReplyStartupLock) { notificationReplyStartup = null }
                }
            }
        }
        return startup.await()
    }

    fun currentEnterpriseTrustStore(): EnterpriseTrustStore? = enterpriseTrustStoreRef

    fun currentOrgPeerResolver(): com.transfer.flash.core.enterprise.OrgPeerResolver? = orgPeerResolverRef

    /** Pull-to-refresh and Hub tab opening: ask for a directory sync (honours the 60 s minimum unless [force]). */
    fun requestOrgSync(reason: String, force: Boolean = false) {
        val c = orgSnapshotCoordinatorRef ?: return
        appScope.launch { c.requestSync(reason, force) }
    }

    fun isOrgPeer(deviceId: String): Boolean =
        if (enterpriseTrustStoreRef?.isEnrolled == true) orgPeerResolverRef?.isOrgPeer(deviceId) == true else false

    /** Whether a file of type [mime] from [peerId] is accepted without asking: the person's settings, for trusted senders only. */
    private fun mayAutoDownload(peerId: String, mime: String): Boolean = shouldAutoDownload(
        peerTrusted = trustStoreRef?.isTrusted(FlashDeviceId(peerId)) == true,
        verifiedColleague = isOrgPeer(peerId),
        mime = mime,
        voice = autoDownloadVoice,
        image = autoDownloadImage,
        video = autoDownloadVideo,
        file = autoDownloadFile,
    )

    fun isKnownColleague(deviceId: String): Boolean =
        if (enterpriseTrustStoreRef?.isEnrolled == true) orgPeerResolverRef?.isKnownColleague(deviceId) == true else false

    fun currentEnterpriseHub(): EnterpriseHub? = enterpriseHubRef

    /** "Find an organisation" (UI-080): null while the engine is stopped, and in a build with no organisation list. */
    fun currentOrgOnboarding(): com.transfer.flash.core.enterprise.orgs.OrgOnboarding? = orgOnboardingRef

    /** A screen shows the waiting join request: polling tightens to every 20 s while it does. */
    fun setOrgJoinScreenVisible(visible: Boolean) {
        orgJoinScreenVisible.value = visible
    }

    /** The debug-only organisation-list override (M7 decision 2): address and listing key, empty when unset. */
    fun masterOverride(context: Context): Pair<String, String> {
        val prefs = context.applicationContext.getSharedPreferences(HUB_PREFS, Context.MODE_PRIVATE)
        return prefs.getString(PREF_MASTER_OVERRIDE_URL, null).orEmpty() to prefs.getString(PREF_MASTER_OVERRIDE_KEY, null).orEmpty()
    }

    /** Stores the override for the next start; empty values return to the built-in server. Release builds never read it. */
    fun setMasterOverride(context: Context, url: String, key: String) {
        context.applicationContext.getSharedPreferences(HUB_PREFS, Context.MODE_PRIVATE).edit()
            .putString(PREF_MASTER_OVERRIDE_URL, url)
            .putString(PREF_MASTER_OVERRIDE_KEY, key)
            .apply()
    }

    fun currentPeerNames(): PeerNameDirectory? = peerNamesRef

    internal fun installEnterpriseHubForTesting(
        hub: EnterpriseHub?,
        initialLocalName: String? = null,
    ) {
        enterpriseHubRef = hub
        localDeviceName = initialLocalName
        _localFriendlyName.value = initialLocalName
    }

    fun hubContentViaHub(): kotlinx.coroutines.flow.StateFlow<Boolean> = hubContentViaHubFlag

    /** Persists the opt-in for readable hub content and applies it at once. */
    fun setHubContentViaHub(enabled: Boolean) {
        hubContentViaHubFlag.value = enabled
        appContextRef?.getSharedPreferences(HUB_PREFS, android.content.Context.MODE_PRIVATE)
            ?.edit()?.putBoolean("content_via_hub", enabled)?.apply()
    }

    fun announcementNotifications(): kotlinx.coroutines.flow.StateFlow<Boolean> = announcementNotificationsFlag

    /** HR7: persists user mute preference for system announcement notifications. */
    fun setAnnouncementNotifications(enabled: Boolean) {
        announcementNotificationsFlag.value = enabled
        appContextRef?.getSharedPreferences(HUB_PREFS, android.content.Context.MODE_PRIVATE)
            ?.edit()?.putBoolean("announcement_notifications", enabled)?.apply()
    }

    fun currentCrypto(): FlashCrypto? = cryptoRef

    fun currentPairing(): PairingCoordinator? = pairing

    fun currentCalling(): FlashCalling? = calling

    fun currentPttSession(): FlashPtt? = pttEngine

    fun beginVoiceNote(): String? = pttEngine?.acquireVoiceNoteLease() ?: UUID.randomUUID().toString()

    fun endVoiceNote(leaseId: String) {
        pttEngine?.releaseVoiceNoteLease(leaseId)
    }

    fun currentFriendlyName(): String? = localDeviceName

    /** True if the background mesh network has booted and is currently running. */
    fun isRunning(): Boolean = network != null

    private const val PREFS_DISCOVERY_MODE = "flash_discovery_mode"
    private const val KEY_MODE = "mode"
    private const val KEY_LAST_VISIBLE_MODE = "last_visible_mode"

    /** Cold-process copy of the "Keep listening in the background" opt-in; see [backgroundTransfers]. */
    private const val PREFS_FLAGS = "flash_flags"
    private const val KEY_KEEP_LISTENING = "keep_listening_in_background"

    /** Cold-process copy of "Calls only through a relay"; see [relayOnlyGate]. */
    private const val KEY_CALLS_RELAY_ONLY = "calls_relay_only"

    private val _discoveryMode = MutableStateFlow(FlashDiscoveryMode.STANDARD)
    val discoveryMode: kotlinx.coroutines.flow.StateFlow<FlashDiscoveryMode> = _discoveryMode

    @Volatile
    var userDiscoveryMode: FlashDiscoveryMode = FlashDiscoveryMode.STANDARD
        private set

    fun currentDiscoveryMode(): FlashDiscoveryMode = userDiscoveryMode

    private val _lastVisibleMode = MutableStateFlow(FlashDiscoveryMode.STANDARD)

    /** How hard this device searched when it was last visible (ERROR-1169); see [DiscoveryVisibility]. */
    val lastVisibleMode: kotlinx.coroutines.flow.StateFlow<FlashDiscoveryMode> = _lastVisibleMode

    /**
     * Shows or hides this device and leaves how hard it searches as the person set it. Reads the stored choice rather
     * than [lastVisibleMode], because the Quick Settings tile can call this before the engine has loaded anything.
     */
    suspend fun setVisibleToOthers(visible: Boolean, context: Context) {
        setDiscoveryMode(DiscoveryVisibility.modeFor(visible, loadLastVisibleMode(context)), context)
    }

    suspend fun setDiscoveryMode(mode: FlashDiscoveryMode, context: Context? = appContextRef) {
        userDiscoveryMode = mode
        _discoveryMode.value = mode
        val ctx = context ?: appContextRef
        val remembered = DiscoveryVisibility.remember(mode, ctx?.let(::loadLastVisibleMode) ?: _lastVisibleMode.value)
        _lastVisibleMode.value = remembered
        ctx?.let { saveDiscoveryMode(it, mode, remembered) }
        val engine = composite ?: return
        if (!callActive) {
            engine.setMode(mode)
        }
    }

    private fun loadSavedDiscoveryMode(context: Context): FlashDiscoveryMode {
        val prefs = context.getSharedPreferences(PREFS_DISCOVERY_MODE, Context.MODE_PRIVATE)
        val name = prefs.getString(KEY_MODE, FlashDiscoveryMode.STANDARD.name) ?: FlashDiscoveryMode.STANDARD.name
        return runCatching { FlashDiscoveryMode.valueOf(name) }.getOrDefault(FlashDiscoveryMode.STANDARD)
    }

    private fun loadLastVisibleMode(context: Context): FlashDiscoveryMode {
        val stored = context.getSharedPreferences(PREFS_DISCOVERY_MODE, Context.MODE_PRIVATE)
            .getString(KEY_LAST_VISIBLE_MODE, null)
            ?.let { name -> runCatching { FlashDiscoveryMode.valueOf(name) }.getOrNull() }
        return DiscoveryVisibility.restore(stored = stored, current = loadSavedDiscoveryMode(context))
    }

    private fun saveDiscoveryMode(context: Context, mode: FlashDiscoveryMode, lastVisible: FlashDiscoveryMode) {
        val prefs = context.getSharedPreferences(PREFS_DISCOVERY_MODE, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_MODE, mode.name).putString(KEY_LAST_VISIBLE_MODE, lastVisible.name).apply()
    }

    private fun writeKeepListeningFlag(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_FLAGS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_KEEP_LISTENING, enabled)
            .apply()
    }

    /**
     * `false` when the flag has never been written, which is the honest answer for a user who has
     * not opted in (and for a build that predates this file). A **read failure** answers `true` in
     * [keepListeningInBackground] instead: a broken read must never silently switch off an opt-in
     * the user chose, and the cost of being wrong that way is one engine boot per 15 minutes.
     */
    private fun writeRelayOnlyFlag(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_FLAGS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CALLS_RELAY_ONLY, enabled)
            .apply()
    }

    /** `null` when the copy was never written (the relay gate then stays unknown, i.e. fails closed). */
    private fun readRelayOnlyFlag(context: Context): Boolean? {
        val prefs = context.getSharedPreferences(PREFS_FLAGS, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_CALLS_RELAY_ONLY)) prefs.getBoolean(KEY_CALLS_RELAY_ONLY, true) else null
    }

    private fun readKeepListeningFlag(context: Context): Boolean =
        context.getSharedPreferences(PREFS_FLAGS, Context.MODE_PRIVATE)
            .getBoolean(KEY_KEEP_LISTENING, false)

    /**
     * Updates this device's local display name after sanitising through [HubNames.clean].
     *
     * Returns `false` if [newName] cleans to `null` (blank, control-only, or zero-width-only).
     * When [fromHub] is `false`, notifies [EnterpriseHub.onLocalNameChanged] so the rename reaches
     * the organisation Hub; when [fromHub] is `true` (admin-locked adoption from the Hub), the Hub
     * notification is skipped to prevent ping-pong.
     */
    fun updateFriendlyName(newName: String, fromHub: Boolean = false): Boolean {
        val cleaned = HubNames.clean(newName) ?: return false
        val changed = localDeviceName != cleaned
        localDeviceName = cleaned
        _localFriendlyName.value = cleaned
        appContextRef?.let { ctx ->
            runCatching { AndroidPreferencesIdentityStore(ctx).updateFriendlyName(cleaned) }
                .onFailure { Log.w(TAG_DISCOVERY, "Failed to persist updated friendly name", it) }
        }
        if (fromHub) {
            onLocalNameAdopted?.invoke(cleaned)
        }
        (network as? WsFlashNetwork)?.localFriendlyName = cleaned
        pairing?.updateLocalName(cleaned)
        chatRepo?.let { chat ->
            appScope.launch {
                runCatching { chat.updateLocalDisplayName(cleaned) }
            }
        }
        val engine = composite
        val port = (network as? WsFlashNetwork)?.serverPort ?: 0
        val id = localDeviceId
        if (engine != null && id != null) {
            val newIdentity = FlashAdvertisedIdentity(
                deviceId = FlashDeviceId(id),
                friendlyName = cleaned,
                deviceModel = android.os.Build.MODEL ?: "unknown",
                protocolVersion = 2,
                capabilities = setOf(FlashDeviceKind.CAP_MOBILE),
            )
            identityRef = newIdentity
            engine.updateIdentity(newIdentity)
            if (changed && port > 0) {
                appScope.launch {
                    if (engine.state.value.isAdvertising) {
                        engine.stopAdvertising()
                        engine.startAdvertising(port)
                    }
                }
            }
        }
        if (!fromHub) {
            enterpriseHubRef?.onLocalNameChanged(cleaned)
        }
        return true
    }

    /**
     * Boots the whole stack once and returns the live discovery engine; later calls no-op.
     *
     * Runs [NonCancellable] on purpose (ERROR-026). Startup binds the WebSocket server socket,
     * registers the NSD advertisement and opens the encrypted database BEFORE it publishes
     * [composite], and every one of those side effects outlives the caller's coroutine scope. A
     * caller whose scope died mid-startup — [FlashBackgroundService] calling `stopSelf` when Android
     * 12+ refuses its foreground promotion, or an activity being destroyed — used to abort setup
     * partway, leaving a bound socket, a live NSD registration and an open database behind while the
     * holder still reported "not started". The next call then built a SECOND stack beside the
     * orphan. Cancellation cannot help here: only finishing setup keeps the holder's state and the
     * process's real resources in agreement. [stopAll] is the way to tear the engine down.
     */
    suspend fun ensureStarted(context: Context): CompositeDiscovery =
        withContext(NonCancellable) { startEngineLocked(context) }

    private suspend fun startEngineLocked(context: Context): CompositeDiscovery = lifecycleMutex.withLock {
        composite?.let { return it }
        // #16: a prior stopAll cancels appScope; a cancelled scope never runs new coroutines, so
        // start fresh before launching this session's collectors.
        if (!appScope.isActive) appScope = newAppScope()
        val appContext = context.applicationContext
        appContextRef = appContext
        // TGFIX finding 1: a background boot never reaches AppEngine, so read the relay-only copy now.
        if (relayOnlyFlagsContext == null) relayOnlyFlagsContext = appContext
        relayOnlyGate.loadCachedIfUnknown()
        Log.i(TAG_WS, "CALL_ICE relayOnly boot known=${relayOnlyGate.value != null} effective=$relayOnlyCalls")
        // Power locks first: everything below (socket bind, NSD registration, first sessions) needs
        // an awake CPU and a fully-powered radio, and they now outlive any single service instance.
        // Audit S3: TLS is mandatory and is built BEFORE any side effect (power locks, receivers,
        // sockets), so a failure throws out of ensureStarted leaving nothing half-started; AppEngine
        // renders it as the start error with a retry. There is no plaintext fallback.
        val trustStore = AndroidPreferencesTrustStore(appContext)
        val crypto = KeystoreFlashCrypto(appContext)
        cryptoRef = crypto
        // SEC-D02-02: the key an unsolicited inbound connection presented, kept for the pairing check only.
        val observedPeerPins = com.transfer.flash.core.security.trust.ObservedPeerPins()
        val tlsOptions = requireTransportSecurity(
            onAttemptFailed = { attempt, error -> Log.w(TAG_WS, "TLS setup attempt $attempt failed: ${error.message}") },
        ) {
            val ownCertificate = crypto.selfSignedCertificate()
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(ks, null)
            val pinVerifier = TofuPinVerifier(
                lookupPin = { peerId -> trustStore.getPin(FlashDeviceId(peerId)) },
                recordPin = { peerId, pin -> trustStore.savePin(FlashDeviceId(peerId), pin) },
                // ERROR-077: never accept or pin this phone's own key under a peer's id.
                ownFingerprintHex = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(ownCertificate.publicKey.encoded).joinToString("") { "%02X".format(it) },
                observeInbound = observedPeerPins::observe,
            )
            TlsOptions(
                pinVerifier = pinVerifier,
                keyManagers = kmf.keyManagers,
            )
        }
        acquirePowerLocks(appContext)
        registerScreenReceiver(appContext)
        registerPttReceiver(appContext)
        val identity0 = AppIdentity(appContext)
        val cleanedBootName = HubNames.clean(identity0.friendlyName) ?: "Flash Device"
        val identity = FlashAdvertisedIdentity(
            deviceId = FlashDeviceId(
                value = identity0.deviceId.ifBlank { UUID.randomUUID().toString() },
            ),
            friendlyName = cleanedBootName,
            deviceModel = android.os.Build.MODEL ?: "unknown",
            protocolVersion = 2,
            capabilities = setOf(FlashDeviceKind.CAP_MOBILE),
        )

        Log.i(TAG_DISCOVERY, "Starting Flash discovery with deviceId=${identity.deviceId.value} friendlyName=${identity.friendlyName}")
        localDeviceId = identity.deviceId.value
        localDeviceName = identity.friendlyName
        _localFriendlyName.value = identity.friendlyName
        identityRef = identity

        val transport = com.transfer.flash.core.discovery.nsd.NsdTransport(
            context = appContext,
            apiLevel = com.transfer.flash.core.discovery.nsd.BuildNsdApiLevel,
            directory = com.transfer.flash.core.discovery.core.StandardEndpointDirectory(),
            sweep = { _ -> emptyList() },
        )

        // ADDITIVE second LAN transport (UDP multicast with self-announcement).
        //
        // NSD is NOT replaced, and this is not a fallback: Android↔Android discovery over NSD works
        // and keeps working exactly as it did. What the multicast transport adds is the two things
        // DNS-SD structurally cannot provide, both of which cost this project a debugging session:
        //
        //  - **Identity and address arrive in the same datagram.** There is no resolve step whose
        //    failure leaves a peer with a correct address and no device id — the `txtKeys=[] txtBytes=1`
        //    hollow-ServiceInfo state that made the desktop log "Dropping mDNS endpoint without
        //    device_id" every 30 s and never dial the phone.
        //  - **A lease bounds liveness.** Every peer re-announces on a cadence, so a peer that stops
        //    (app killed, radio off) is gone from the list in ~60 s. mDNS has no periodic positive
        //    signal, so it can only wait for a cache TTL nobody controls — an hour by JmDNS default —
        //    which is why the phone kept showing a desktop that had been closed.
        //
        // CompositeDiscovery dedups the two by device id, so a peer both transports see appears once,
        // and it fails soft: if this transport cannot bind (Wi-Fi off, cellular only) it degrades and
        // repairs itself rather than failing the composite's startAll.
        val multicastTransport = com.transfer.flash.core.discovery.multicast.MulticastTransport(
            socketFactory =
                com.transfer.flash.core.discovery.multicast.AndroidMulticastSocketFactory(appContext),
            directory = com.transfer.flash.core.discovery.core.StandardEndpointDirectory(),
        )
        // DR5: one line saying which source sees which peer, so a field report names the path that failed.
        val engine = CompositeDiscovery(
            transports = listOf(transport, multicastTransport),
            sourceLog = { Log.i(TAG_WS, it) },
        )

        // Trust store is shared by chat (peer-name resolution), pairing (persisted trust), and TLS TOFU pinning.
        trustStoreRef = trustStore

        var boundServerPort = 0
        val networkImpl = WsFlashNetwork(
            context = appContext,
            localDeviceId = identity.deviceId.value,
            localFriendlyName = identity.friendlyName,
            tlsOptions = tlsOptions,
            // ERROR-031 / D7: a Wi-Fi rejoin is one of the few moments a foreground-service
            // promotion that was refused while backgrounded can succeed, and core:network is
            // already watching for it (its own watcher is `internal`, so :app cannot observe the
            // same edge without a second, duplicate ConnectivityManager callback). No-op unless a
            // promotion actually was refused.
            onUsableNetwork = {
                FlashBackgroundService.retryPromotionIfRefused(appContext)
                (chatRepo as? RealFlashChatRepository)?.onNetworkChanged()
                networkRestartJob?.cancel()
                networkRestartJob = appScope.launch {
                    Log.i(TAG_DISCOVERY, "Wi-Fi network connected/reconnected: restarting discovery instantly")
                    engine.restartDiscovery()
                    if (boundServerPort > 0) {
                        engine.startAdvertising(boundServerPort)
                    }
                    modeController?.refresh()
                    autoConnector?.sweepNow()
                }
            },
            // ERROR-033: keepalive cadence and the reconnect ceiling come from the device's tier,
            // and since PC5 from the connection mode too (ECO / BOOST). A lambda, not a value:
            // pinning a tier or switching the mode must reach the next connection and the next
            // redial without restarting the engine; live sessions are re-timed by modeController.
            transportProfile = { connectionPolicy().transport },
            localFeatures = {
            // J-07: hwv1 only when this phone really has hardware H.264 (probed once), as the desktop does (ADR-404).
            val hardwareVideo = com.transfer.flash.calling.AndroidHardwareVideo.supportsHardwareH264
            val base = if (swarmBinding != null) {
                setOf("sw1", "gs1", "hrs1", "lk1", FEATURE_VIDEO_UPGRADE, "pr1", HubRevocationGossip.FEATURE)
            } else {
                setOf("gs1", "hrs1", "lk1", FEATURE_VIDEO_UPGRADE, "pr1", HubRevocationGossip.FEATURE)
            }
            if (hardwareVideo) base + FEATURE_HW_VIDEO else base
        },
        )
        binderJob = DiscoveryRouteBinder.observe(appScope, engine.discoveredEndpoints, networkImpl)

        // Start WebSocket network server
        val netStartResult = networkImpl.start(0)
        val serverPort = (netStartResult as? FlashResult.Success)?.value ?: 0
        boundServerPort = serverPort
        check(serverPort > 0) { "Network server failed to start: ${(netStartResult as? FlashResult.Failure)?.error}" }

        val initialMode = loadSavedDiscoveryMode(appContext)
        userDiscoveryMode = initialMode
        _discoveryMode.value = initialMode
        _lastVisibleMode.value = loadLastVisibleMode(appContext)
        engine.setMode(initialMode)
        val result = engine.startAll(serverPort, identity)
        // A partial transport failure must NOT abort the bring-up — see the sibling comment in
        // DesktopEngine.assemble(). `startAll` aggregates advertising+browsing across EVERY
        // transport and returns Failure if ANY one failed, while the transports that started keep
        // running. Throwing here (this was a `check`) killed everything after it — the database
        // open, the receive infrastructure, the session collectors and the auto-connect sweep —
        // because of a single radio. It is the same coupling that made the desktop show a peer in
        // its roster with `active sessions=[]` and "Couldn't reach …" on tap.
        (result as? FlashResult.Failure)?.let { failure ->
            Log.w(
                TAG_DISCOVERY,
                "Discovery startAll reported a partial failure; continuing with the transports " +
                    "that started — ${failure.error}",
            )
        }

        // Full-database encryption via SQLCipher with a keystore-wrapped passphrase; explicit
        // migrations, NO destructive fallback (C1.7 / D2) — a schema bump migrates data instead of
        // wiping it, and the on-disk DB is unreadable without this device's keystore.
        // Audit B7: shares the facade's recovery path (and its single passphrase provider), so a lost
        // keystore key quarantines the unopenable DB instead of crash-looping every launch.
        val db = com.transfer.flash.core.engine.store.EncryptedDatabaseRecovery.openRecoveringLostKey(appContext)
        dbRef = db

        // ---- receive-side infrastructure (must precede the send factory wiring) ----
        val receivedDir = receivedFilesRoot(appContext).apply { mkdirs() }
        receivedDirRef = receivedDir
        val openHandles = ConcurrentHashMap<String, RandomAccessSinkHandle>()
        val incomingMeta = ConcurrentHashMap<String, ChunkFrame.FileStart>()
        // transferId -> absolute path of the received file on disk, so completed inbound transfers
        // (and the chat attachment rows they back) can be opened/shared via FileProvider.
        val receivedPaths = ConcurrentHashMap<String, String>()
        // peerDeviceId -> in-flight inbound transferIds, so a session/data-channel drop can fail and
        // clean up every stranded receive for that peer (#4). Sets are concurrent-safe.
        val incomingByPeer = ConcurrentHashMap<String, MutableSet<String>>()
        // Late-bound so the data-channel server listener (built below, before the cleanup closure
        // exists) can forward connection-closed events to the same inbound-cleanup path (#4).
        var onPeerConnectionClosed: ((String) -> Unit)? = null

        /** Per-peer resolved data-port offset from its advertised WS port (probed once). */
        val dataPortCache = ConcurrentHashMap<String, Int>()

        /**
         * Per-peer "no data server" expiry (epoch ms). A full 1..20 probe sweep that finds
         * nothing means the peer runs no `DataChannelServer` — desktops never do (JVM has no
         * counterpart), and re-probing on every channel open / retry turned each desktop send
         * into minutes of 4s timeouts before WS fallback (ERROR-062). Entries expire so a peer
         * that gains a server (rebuild/upgrade) is re-probed; a success clears the entry.
         */
        val noDataServerUntil = ConcurrentHashMap<String, Long>()
        val NO_DATA_SERVER_TTL_MS = 10 * 60 * 1000L

        // Late-bound so the receive pipeline's resume seam (built before the repo) can read the
        // repo's in-memory receiver done-set synchronously (#20).
        var transferForResume: RealFlashTransferRepository? = null

        val receivePipeline = ReceivePipeline(
            sink = { _, _ -> Log.w(TAG_TRANSFER, "Legacy shared sink invoked — expected per-transfer sinkFactory") },
            sinkFactory = { start ->
                val safeRelativePath = sanitizeRelativePath(start.fileName.ifBlank { "received.bin" })
                val safeId = sanitizePathComponent(start.transferId)
                val canonicalRoot = receivedDir.canonicalFile
                val destDir = File(canonicalRoot, safeId).canonicalFile
                val dest = File(destDir, safeRelativePath).canonicalFile
                // SENTINEL: Path traversal guard — canonical containment under the root, then under destDir (SEC-D07-01)
                require(destDir.path.startsWith(canonicalRoot.path + File.separator) &&
                    dest.path.startsWith(destDir.path + File.separator)) {
                    "Path traversal escape detected for transferId=${start.transferId}, fileName=${start.fileName}"
                }
                dest.parentFile?.mkdirs()
                kotlinx.coroutines.runBlocking {
                    transferForResume?.adoptHubPartialForLan(
                        transferId = start.transferId,
                        fileId = start.fileId,
                        fileName = start.fileName,
                        totalBytes = start.totalBytes,
                        senderDeviceId = null,
                        chunkSize = start.chunkSize,
                        destPath = dest.absolutePath,
                    )
                }
                receivedPaths[start.transferId] = dest.absolutePath
                val handle = FileRandomAccessSinkHandle(dest, start.totalBytes)
                openHandles[start.transferId] = handle
                Log.i(TAG_TRANSFER, "Receiver destination opened file=${dest.absolutePath} totalBytes=${start.totalBytes} chunkSize=${start.chunkSize}")
                RandomAccessChunkSink(handle, start.chunkSize)
            },
            emitSessionStarted = true,
            // #5: hold every fresh inbound transfer as an OFFER — no destination file is created
            // and no chunk is written until the user accepts (acceptSession resolves the sink).
            requireAcceptance = true,
            // #20 + HR8: seed a resumed FILE_START's bit-vector from persisted LAN chunks or verified Hub partial bytes.
            resumeIndexesProvider = { start ->
                transferForResume?.prepareLanReceiveResume(
                    transferId = start.transferId,
                    fileId = start.fileId,
                    fileName = start.fileName,
                    totalBytes = start.totalBytes,
                    senderDeviceId = null,
                    chunkSize = start.chunkSize,
                ) ?: emptyList()
            },
        )

        // Real N-socket multistream: dedicated plain-TCP data channels next to the WS port.
        val router = DataChannelRouter(receivePipeline, openHandles, incomingMeta, receivedPaths, incomingByPeer)
        val dcServer = com.transfer.flash.core.network.datachannel.DataChannelServer(
            localDeviceId = identity.deviceId.value,
            listener = object : com.transfer.flash.core.network.datachannel.DataChannelServer.Listener {
                override fun onFrame(
                    senderDeviceId: String,
                    channelId: Int,
                    payload: ByteArray,
                    reply: (ByteArray) -> Boolean,
                ) {
                    router.onBytes("dc:$channelId", senderDeviceId, payload, reply)
                }

                override fun onConnectionClosed(peerDeviceId: String?, channelId: Int) {
                    // A dropped data channel strands any inbound transfer mid-flight (#4); route the
                    // peer through the same cleanup the WS-session teardown uses.
                    peerDeviceId?.let { pid -> onPeerConnectionClosed?.invoke(pid) }
                }
            },
        )
        val dataPort = runCatching {
            dcServer.start(preferredPort = serverPort + 1)
        }.getOrElse {
            Log.w(TAG_WS, "DataChannelServer failed to bind: ${it.message}")
            0
        }
        if (dataPort > 0) Log.i(TAG_WS, "Real multistream data channels listening on port=$dataPort")

        // HR8: Single disk-backed cross-route continuity coordinator shared by LAN transferImpl and HubFileBinding.
        val transferRouteCoordinator = com.transfer.flash.core.engine.hubfiles.TransferRouteCoordinator(
            com.transfer.flash.core.engine.hubfiles.FileContinuityCheckpointStore(
                File(appContext.noBackupFilesDir, "transfer-continuity").path,
            ),
        )
        var hubFileTransfersRef: com.transfer.flash.core.enterprise.files.HubFileTransfers? = null
        val routeContinuityPort = com.transfer.flash.core.engine.hubfiles.EngineTransferRouteContinuityPort(
            localDeviceId = { identity.deviceId.value },
            coordinator = transferRouteCoordinator,
            transfersProvider = { hubFileTransfersRef },
        )

        var transferRef: RealFlashTransferRepository? = null

        val transferImpl = RealFlashTransferRepository(
            streamChannelFactory = { channelId, peerDeviceId ->
                // Real multistream: dedicated TCP data channel to the intended peer.
                // Falls back to the main WebSocket (multiplexed) when the peer's data server
                // is unreachable/old build — dispatcher semantics are identical either way.
                // F1: a NAMED peer with no session fails the stream; the old
                // `?: active.values.firstOrNull()` leaked group-addressed transfers (whose id
                // is a groupId, never a session key) to an arbitrary connected peer.
                val active = networkImpl.activeSessions.value
                val targeted = peerDeviceId?.let { id -> active[FlashDeviceId(id)] }
                val wsSession = (if (peerDeviceId == null) {
                    targeted ?: active.values.firstOrNull()
                } else {
                    targeted
                }) as? WsSession

                val resolvedPeerId = peerDeviceId ?: wsSession?.peerDeviceId?.value
                val sessionKey = resolvedPeerId?.let { trustStore.getSessionKey(FlashDeviceId(it)) }

                fun wsFallback(): StreamChannel? {
                    if (wsSession == null) {
                        Log.w(TAG_TRANSFER, "StreamChannel[$channelId] no session for peer=$peerDeviceId")
                        return null
                    }
                    return object : StreamChannel {
                        override val id: Int = channelId
                        override val isOpen: Boolean get() = wsSession.connection.isOpen
                        override suspend fun sendFrame(frameBytes: ByteArray): Boolean {
                            val toSend = if (sessionKey != null) {
                                SecureBinaryFrameCodec.encrypt(frameBytes, sessionKey)
                            } else {
                                frameBytes
                            }
                            return wsSession.connection.sendBinary(toSend)
                        }
                    }
                }

                if (dataPort <= 0 || peerDeviceId == null) return@RealFlashTransferRepository wsFallback()
                val endpoint = networkImpl.endpointOf(peerDeviceId) ?: return@RealFlashTransferRepository wsFallback()

                // Probe peer's data port: convention is wsPort+1..+20 (server binds its own).
                // Two short-circuits straight to WS fallback (ERROR-062 — a full sweep is up to
                // 20 × 4s per channel open, all of it pure timeout against a peer with no server):
                // 1. DESKTOP peers (discovery caps) run no DataChannelServer — the JVM has no
                //    counterpart — so probing is doomed by construction. PHONE/UNKNOWN still probe.
                // 2. A peer whose last full sweep found nothing, until the negative-cache TTL.
                // A later success clears the negative entry (see below).
                val nowMs = System.currentTimeMillis()
                val peerKind = engine.discoveredEndpoints.value
                    .firstOrNull { it.deviceId.value == peerDeviceId }?.deviceKind
                val negativeUntil = noDataServerUntil[peerDeviceId] ?: 0L
                if (peerKind == com.transfer.flash.core.common.model.FlashDeviceKind.DESKTOP) {
                    Log.i(TAG_TRANSFER, "StreamChannel[$channelId] peer is DESKTOP (caps) — no data server by construction; WS fallback")
                    return@RealFlashTransferRepository wsFallback()
                }
                if (negativeUntil > nowMs) {
                    Log.i(TAG_TRANSFER, "StreamChannel[$channelId] peer had no data server recently — skipping probe; WS fallback")
                    return@RealFlashTransferRepository wsFallback()
                }
                var probeOffset = dataPortCache[peerDeviceId]
                var channel: com.transfer.flash.core.network.datachannel.DataChannelClient.DataSendChannel? = null
                val offsets = listOfNotNull(probeOffset) + (1..20).filter { it != probeOffset }
                for (offset in offsets) {
                    val candidate = com.transfer.flash.core.network.datachannel.DataChannelClient.connect(
                        host = endpoint.first,
                        port = endpoint.second + offset,
                        targetDeviceId = peerDeviceId,
                        channelId = channelId,
                        onFrame = { bytes ->
                            // Inbound on OUR outbound channel = receiver ACKs/COMPLETE.
                            val key = trustStore.getSessionKey(FlashDeviceId(peerDeviceId))
                            val decrypted = if (SecureBinaryFrameCodec.isSecureFrame(bytes)) {
                                if (key != null) SecureBinaryFrameCodec.decryptOrNull(bytes, key) else null
                            } else {
                                bytes
                            }
                            if (decrypted != null) {
                                transferRef?.onInboundFrame(decrypted)
                            }
                        },
                        onClosed = { },
                        localDeviceId = identity.deviceId.value,
                    )
                    if (candidate != null) {
                        dataPortCache[peerDeviceId] = offset
                        noDataServerUntil.remove(peerDeviceId)
                        channel = candidate
                        Log.i(TAG_TRANSFER, "StreamChannel[$channelId] real socket → ${endpoint.first}:${endpoint.second + offset}")
                        break
                    }
                }
                if (channel == null) {
                    // Full sweep failed: remember so retries/re-offers (and the other channels
                    // of this transfer) skip straight to WS fallback until the TTL expires.
                    noDataServerUntil[peerDeviceId] = System.currentTimeMillis() + NO_DATA_SERVER_TTL_MS
                }

                channel?.let { dc ->
                    object : StreamChannel {
                        override val id: Int = channelId
                        override val isOpen: Boolean get() = dc.isOpen
                        override suspend fun sendFrame(frameBytes: ByteArray): Boolean {
                            val toSend = if (sessionKey != null) {
                                SecureBinaryFrameCodec.encrypt(frameBytes, sessionKey)
                            } else {
                                frameBytes
                            }
                            return dc.send(toSend)
                        }
                    }
                } ?: run {
                    Log.w(TAG_TRANSFER, "StreamChannel[$channelId] data-channel connect failed; WS fallback")
                    wsFallback()
                }
            },
            fileSourceOpener = object : FileSourceOpener {
                // Phase 13B-2: FileSourceOpener.open() returns okio.Source; openSource() still
                // yields the ContentResolver's InputStream, bridged here with `.source()`.
                override fun open(fileUri: String): Source = openSource(fileUri, appContext).source()

                // ADR-252: the Dev Console payload is generated on the fly, so there is no offset
                // to open at; null keeps the resume on the linear skip. Everything else asks the
                // provider, which answers null for pipes and sub-section documents.
                override fun openAt(fileUri: String, byteOffset: Long): Source? {
                    if (fileUri == TEST_PAYLOAD_URI) return null
                    return openSeekableSource(fileUri, appContext, byteOffset)
                }
            },
            // ERROR-1110 / ADR-352: verify the sending source identity before resuming confirmed chunks.
            sourceIdentityProvider = object : SourceIdentityProvider {
                override suspend fun identity(fileUri: String): SourceIdentity? {
                    if (fileUri == TEST_PAYLOAD_URI) return null
                    return readAndroidSourceIdentity(fileUri, appContext)
                }
            },
            store = RoomTransferStore(db.transferDao(), db.transferChunkDao()),
            // #5: park every outbound send after FILE_START until the receiver accepts (a RESUME).
            // A compliant sender streams nothing pre-accept, so no chunk is ever lost to the gate.
            requireReceiverAcceptance = true,
            isPeerEncrypted = { peerId -> trustStore.getSessionKey(FlashDeviceId(peerId)) != null },
            performanceMode = { performanceMode },
            // ADR-069 / FA-2: an accepted offer that cannot fit is refused by name instead of failing mid-write.
            freeSpaceBytes = { receivedDir.takeIf { it.exists() }?.usableSpace },
            placeReceivedFile = { path, name ->
                val root = receivedDir
                val placed = com.transfer.flash.core.engine.ReceivedFilePlacement.publish(path, root.path, name, preserveFolders = true)
                placed
            },
            routeContinuity = routeContinuityPort,
        )
        // J-02: like the desktop host, load the persisted resume set and the restored rows before anything can seed
        // or admit an inbound re-offer. Fire-and-forget left a window in which a resumed FILE_START started from zero
        // and an unrestored row skipped the free-space gate.
        try {
            transferImpl.preloadReceiverProgress()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG_TRANSFER, "Resume set preload failed: ${e::class.simpleName}")
        }
        transferImpl.awaitRestoredTransfers()
        transferForResume = transferImpl

        // PC4 (ADR-046): presence sharing. Built before the chat repository, whose Online set it
        // feeds; the repository is handed back for group rosters once it exists.
        var presenceChat: RealFlashChatRepository? = null
        val presence = PresenceExchange(
            scope = appScope,
            localDeviceId = identity.deviceId.value,
            snapshot = {
                PresenceLocalView.of(
                    ghost = engine.discoveryMode.value == FlashDiscoveryMode.GHOST,
                    sessions = networkImpl.activeSessions.value.entries.associate { (id, s) -> id.value to s },
                    isLive = networkImpl::hasLiveSession,
                    sightings = engine.discoveredEndpoints.value.map {
                        PresenceLocalView.Sighting(it.deviceId.value, it.hostAddress, it.port)
                    },
                    trusted = trustStore.getTrustedPeers().keys.mapTo(HashSet()) { it.value },
                    hasPin = { id -> trustStore.getPin(FlashDeviceId(id)) != null },
                    rosters = presenceChat?.activeGroupRosters().orEmpty(),
                )
            },
            send = { peerId, text ->
                val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                if (session == null) {
                    false
                } else {
                    session.connection.sendTextAsync(text)
                    true
                }
            },
            sha256 = FlashFingerprint::fingerprint,
            randomSalt = SecureRandom().let { random -> { ByteArray(PresenceCodec.SALT_BYTES).also(random::nextBytes) } },
            config = { connectionPolicy().presence },
            log = { Log.i(TAG_WS, it) },
        )
        presenceExchange = presence

        // PC5 (ADR-048): the connection mode. Re-times live sessions when the mode or tier changes,
        // and in ECO limits who is dialed and parks idle sessions this side dialed.
        val modes = ConnectionModeController(
            scope = appScope,
            localDeviceId = identity.deviceId.value,
            policy = ::connectionPolicy,
            snapshot = {
                val sessions = networkImpl.activeSessions.value.keys.mapTo(HashSet()) { it.value }
                val openGroupPeers = (chatRepo?.conversationState?.value
                    ?.takeIf { it.header.isGroup }
                    ?.members
                    ?.mapTo(HashSet()) { it.id }
                    .orEmpty()) - identity.deviceId.value
                val pendingInvites = runCatching { db.groupInviteDao().getAll() }
                    .getOrDefault(emptyList())
                    .filter { it.state == "PENDING_CONTACT" || it.state == "PENDING_APPROVAL" || it.state == "INVALID" }
                val pendingInviterIds = pendingInvites.mapTo(HashSet()) { it.inviterId }
                LinkView(
                    available = engine.discoveredEndpoints.value.mapTo(HashSet()) { it.deviceId.value } +
                        presence.reachablePeerIds.value + sessions,
                    contacts = trustStore.getTrustedPeers().keys.mapTo(HashSet()) { it.value } +
                        presenceChat?.activeGroupRosters().orEmpty().flatten() +
                        presenceChat?.orgDialCandidates().orEmpty() +
                        pendingInviterIds,
                    activity = networkImpl.linkActivity(),
                    busy = busyPeerIds,
                    nearbyOpen = _nearbyVisible.value,
                    priorityPeers = openGroupPeers + pendingInviterIds,
                    discoverForPendingInvite = pendingInvites.any { it.state == "PENDING_CONTACT" || it.state == "INVALID" },
                )
            },
            send = { peerId, text ->
                val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                session?.connection?.sendTextAsync(text)
                session != null
            },
            release = networkImpl::releaseSession,
            close = { peerId -> networkImpl.disconnect(FlashDeviceId(peerId)) },
            onPolicyChanged = {
                networkImpl.retimeConnections()
                presence.refresh()
            },
            log = { Log.i(TAG_WS, it) },
        )
        modeController = modes

        val savedEnterpriseTrustStore = AndroidPreferencesEnterpriseTrustStore(appContext)
        val enterpriseTrustStore = object : EnterpriseTrustStore by savedEnterpriseTrustStore {
            override suspend fun clearCredentials() {
                val wasEnrolled = savedEnterpriseTrustStore.isEnrolled
                // TGFIX-NOTIF (ERROR-1078): only conversations that exist because of the hub go with the
                // enrolment — hub groups, and colleagues this device never paired with. Decided BEFORE the
                // credentials are cleared, because the colleague check needs the enrolment. A paired LAN
                // chat keeps its notification and shortcut.
                val hubScoped = if (wasEnrolled) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val chats = chatRepo
                            FlashNotificationManager.trackedConversationIds(appContext).filter { id ->
                                chats?.isHubGroup(id) == true || (isOrgPeer(id) && !trustStore.isTrusted(id))
                            }
                        }.getOrElse {
                            Log.w(TAG_DISCOVERY, "Could not classify conversations before unenrolment", it)
                            emptyList()
                        }
                    }
                } else {
                    emptyList()
                }
                savedEnterpriseTrustStore.clearCredentials()
                if (wasEnrolled) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        runCatching { FlashNotificationManager.removeConversations(appContext, hubScoped) }
                            .onFailure { Log.w(TAG_DISCOVERY, "Failed to remove conversation shortcuts after unenrolment", it) }
                    }
                }
            }
        }
        enterpriseTrustStoreRef = enterpriseTrustStore
        val hubRevocations = HubRevocationCache(
            directory = File(appContext.noBackupFilesDir, "hub-revocations").path,
            credentials = enterpriseTrustStore::getCredentials,
            verifier = com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier(crypto),
        )
        hubRevocations.load()

        val debuggable = (appContext.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val hubPrefs = appContext.getSharedPreferences(HUB_PREFS, android.content.Context.MODE_PRIVATE)
        hubContentViaHubFlag.value = hubPrefs.getBoolean("content_via_hub", false)
        announcementNotificationsFlag.value = hubPrefs.getBoolean("announcement_notifications", true)
        appContextRef = appContext
        val hub = EnterpriseHub(
            deviceId = identity.deviceId.value,
            friendlyNameProvider = { currentFriendlyName() ?: identity.friendlyName },
            crypto = crypto,
            trustStore = enterpriseTrustStore,
            scope = appScope,
            // Plain http is for a development hub on a trusted network only; release builds never allow it.
            allowCleartext = { debuggable },
            // ADR-126: this device's own sealing key, wrapped by the Android Keystore, published to the hub after enrolment.
            sealingKeyStore = com.transfer.flash.core.security.enterprise.AndroidHubSealingKeyStore(appContext),
            onAdminLockedName = { hubName -> updateFriendlyName(hubName, fromHub = true) },
        )
        enterpriseHubRef = hub
        hub.start()

        // UI-080 / MASTER-MULTITENANT-PLAN M7: find an organisation in the master's signed list and ask to join it.
        // Null when this build has no list (and no debug override): every list entry point is then hidden.
        val masterEndpoint = com.transfer.flash.core.enterprise.orgs.MasterEndpoint.resolve(
            builtInUrl = com.transfer.flash.BuildConfig.MASTER_URL,
            builtInKey = com.transfer.flash.BuildConfig.MASTER_LISTING_SPKI,
            overrideUrl = hubPrefs.getString(PREF_MASTER_OVERRIDE_URL, null),
            overrideKey = hubPrefs.getString(PREF_MASTER_OVERRIDE_KEY, null),
            allowOverride = debuggable,
        )
        val orgOnboarding = masterEndpoint?.let { endpoint ->
            com.transfer.flash.core.enterprise.orgs.OrgOnboarding(
                endpoint = endpoint,
                deviceId = identity.deviceId.value,
                crypto = crypto,
                verifier = com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier(crypto),
                store = com.transfer.flash.core.enterprise.orgs.AndroidPendingOrgJoinStore(appContext),
                logoDirectory = File(appContext.cacheDir, "org-logos").path,
                currentOrgName = { enterpriseTrustStore.credentials.value?.let { it.hubName.ifBlank { it.hubUrl } } },
                enroll = { invite -> hub.enroll(invite) },
                clock = System::currentTimeMillis,
                allowCleartext = { debuggable },
            )
        }
        orgOnboardingRef = orgOnboarding
        if (orgOnboarding != null) {
            appScope.launch { orgOnboarding.flow.runPolling(orgJoinScreenVisible) }
            appScope.launch {
                orgOnboarding.flow.events.collect { event ->
                    val (title, body) = com.transfer.flash.ui.orgs.FlashOrgJoinMath.notification(event)
                    FlashNotificationManager.showOrgJoinOutcome(appContext, title, body)
                }
            }
            appScope.launch {
                // After the stored request is loaded, so a start never cancels the background poll of a waiting request.
                orgOnboarding.flow.restore()
                orgOnboarding.flow.pending.map { it != null }.distinctUntilChanged().collect { waiting ->
                    if (waiting) OrgJoinPollWorker.schedule(appContext) else OrgJoinPollWorker.cancel(appContext)
                }
            }
        }

        val orgPeerResolver = com.transfer.flash.core.enterprise.RealOrgPeerResolver(
            dao = db.orgDirectoryDao(),
            trustStore = trustStore,
            isEnrolled = { enterpriseTrustStore.isEnrolled },
            permitsOrg = hubRevocations::permitsOrg,
            revocations = hubRevocations::current,
            enrolledRoot = { enterpriseTrustStore.credentials.value?.rootFingerprint },
            localDeviceId = identity.deviceId.value,
            ownFingerprintProvider = {
                crypto.identityPublicKeyEncoded.let {
                    com.transfer.flash.core.security.crypto.FlashFingerprint.fingerprint(it).joinToString("") { b ->
                        (b.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
                    }
                }
            },
        )
        orgPeerResolverRef = orgPeerResolver
        val peerNames = DefaultPeerNameDirectory(
            trustStore = trustStore,
            orgPeerResolver = orgPeerResolver,
            sessionName = { peerId -> networkImpl.activeSessions.value[FlashDeviceId(peerId)]?.peer?.friendlyName },
            discoveredName = { peerId -> engine.discoveredEndpoints.value.firstOrNull { it.deviceId.value == peerId }?.friendlyName },
        )
        peerNamesRef = peerNames

        // ADR-126: end-to-end sealing of hub chat content, with the colleague key pins that notice a changed key.
        val hubSealingPins = com.transfer.flash.core.security.enterprise.HubSealingPins(
            com.transfer.flash.core.security.enterprise.AndroidHubSealingPinStore(appContext),
        )
        appScope.launch { hubSealingPins.load() }
        val hubSealingPort = com.transfer.flash.core.messaging.hub.DirectoryHubSealing(
            crypto = crypto,
            localDeviceId = identity.deviceId.value,
            ownKey = { hub.sealingKeys?.key() },
            pins = hubSealingPins,
            pairedIdentityFingerprint = { id ->
                if (trustStore.isTrusted(id) && trustStore.isVerified(com.transfer.flash.core.common.model.FlashDeviceId(id))) trustStore.getPin(id) else null
            },
            orgStatementIdentityFingerprint = { id -> orgPeerResolver.resolve(id)?.keyFingerprint },
            refresh = { hub.peers.refresh(it) },
            groupMemberLookup = { groupId, deviceId -> hub.peers.lookupGroupMember(groupId, deviceId) },
            groupMemberRefresh = { groupId, deviceId -> hub.peers.refreshGroupMember(groupId, deviceId) },
            lookup = { hub.peers.lookup(it) },
        )
        val hubGroupE2ee = com.transfer.flash.core.messaging.hub.HubGroupE2eeCoordinator(
            localDeviceId = identity.deviceId.value,
            crypto = crypto,
            keyStore = com.transfer.flash.core.security.enterprise.AndroidHubGroupEpochKeyStore(appContext),
        )
        appScope.launch {
            try {
                hubGroupE2ee.load()
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                com.transfer.flash.core.common.logging.FlashLog.e(
                    "SECURITY",
                    "Failed to load persisted Hub group epoch keys: ${t.message}",
                    t,
                )
            }
        }
        // Plan B B4: the hub-signed group rosters (hub groups keep working on the LAN). The chat is built below; the holder
        // lets the directory sync's refresh reach it once it exists.
        var hubRosterChat: RealFlashChatRepository? = null
        val revocationGossip = HubRevocationGossip(hubRevocations, onApplied = {
            orgPeerResolver.onRevocationsChanged()
            hubRosterChat?.refreshHubGroupRosters()
            val currentList = hubRevocations.current()
            val revokedIds = currentList?.revokedDeviceIds.orEmpty()
            val activePeerId = calling?.activeCall?.value?.peerId
            val activePeerRevoked = activePeerId != null &&
                (currentList?.revokesDevice(activePeerId) == true || !hubRevocations.permitsOrg())
            if (revokedIds.isNotEmpty() || activePeerRevoked) {
                appScope.launch {
                    val coordinator = calling as? CallCoordinator ?: return@launch
                    revokedIds.forEach { coordinator.terminateCallsForRevokedPeer(it) }
                    if (activePeerId != null && activePeerRevoked) {
                        coordinator.terminateCallsForRevokedPeer(activePeerId)
                    }
                }
            }
        })
        val hubGroupRosters = com.transfer.flash.core.enterprise.HubGroupRosters(
            dao = db.orgDirectoryDao(),
            credentialsProvider = { enterpriseTrustStore.credentials.value },
            verifier = com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier(crypto),
            revocationsProvider = { hubRevocations.current() },
            permitsOrg = hubRevocations::permitsOrg,
            revocationLoaded = { hubRevocations.scopeId() != null },
            localDeviceId = { identity.deviceId.value },
        )
        // Plan B B1: the one caller of the directory sync. It also deletes the snapshot when the enrolment ends or
        // changes organisation (verifier defect 4, ORGT-U50..U55).
        val orgDirectorySync = com.transfer.flash.core.enterprise.OrgDirectorySync(
            directoryClient = hub.directory,
            orgDirectoryDao = db.orgDirectoryDao(),
            credentialsProvider = { enterpriseTrustStore.credentials.value },
            verifier = com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier(crypto),
            revocationsProvider = { hubRevocations.current() },
            scope = appScope,
            onMemberChanged = { hub.onDirectoryMemberChanged(it) },
            onDisplayNameChanged = { deviceId, newDisplayName ->
                val changed = refreshPeerNameIfChanged(
                    peerId = deviceId,
                    rawNewName = newDisplayName,
                    trustStore = trustStore,
                    conversationDao = db.conversationDao(),
                    groupMemberDao = db.groupMemberDao(),
                    orgPeerResolver = orgPeerResolver,
                    fromHubDirectory = true,
                    onTitleChanged = { peerId, cleanedName ->
                        FlashNotificationManager.onConversationTitleChanged(appContext, peerId, cleanedName)
                    },
                )
                if (changed) {
                    pairing?.refreshTrustedPeers()
                }
            },
        )
        val groupPolicyMonitor = com.transfer.flash.core.enterprise.HubGroupPolicyMonitor(
            credentials = enterpriseTrustStore.credentials,
            connected = { hub.relay.state.value.canSend },
            fetchPolicy = hub.directory::fetchHubGroupPolicy,
        )
        appScope.launch {
            groupPolicyMonitor.watch(hub.relay.state.map { it.canSend }.distinctUntilChanged()) { policy ->
                hubGroupPolicyRef.value = policy
            }
        }
        val orgSnapshotCoordinator = com.transfer.flash.core.enterprise.OrgSnapshotCoordinator(
            credentialRoot = enterpriseTrustStore.credentials.map { it?.rootFingerprint },
            relayConnected = hub.relay.state.map { it.canSend },
            syncOnce = { force ->
                hubRevocations.refresh(hub.session::fetchRevocations)
                orgPeerResolver.onRevocationsChanged()
            orgDirectorySync.syncOnce(force)
        },
            clearSnapshot = { orgDirectorySync.clearSnapshot() },
            refreshResolver = {
                hubRevocations.load()
                orgPeerResolver.refreshFromSnapshot()
                val chat = hubRosterChat
                if (chat == null) hubGroupRosters.refresh() else chat.refreshHubGroupRosters()
                appScope.launch {
                    var anyReconciled = false
                    trustStore.getTrustedPeers().forEach { (deviceId, _) ->
                        if (peerNames.conflictingDirectoryName(deviceId.value) != null) {
                            val reconciled = reconcilePeerNameFromDirectory(
                                peerId = deviceId.value,
                                trustStore = trustStore,
                                conversationDao = db.conversationDao(),
                                groupMemberDao = db.groupMemberDao(),
                                orgPeerResolver = orgPeerResolver,
                                onTitleChanged = { peerId, cleanedName ->
                                    FlashNotificationManager.onConversationTitleChanged(appContext, peerId, cleanedName)
                                },
                            )
                            if (reconciled) anyReconciled = true
                        }
                    }
                    if (anyReconciled) {
                        pairing?.refreshTrustedPeers()
                    }
                }
            },
            clearResolver = {
                orgPeerResolver.clear()
                hubRosterChat?.clearHubGroupRosters()
                hubGroupRosters.clear()
            },
            scope = appScope,
            onOutcome = { reason, outcome ->
                Log.i("ORG_SYNC", "reason=$reason outcome=${outcome::class.simpleName}")
            },
            getStoredRootFingerprint = { db.orgDirectoryDao().getSyncState()?.orgRootFingerprint },
        )
        orgSnapshotCoordinatorRef = orgSnapshotCoordinator
        orgSnapshotCoordinator.start()
        // E2: the chat repository is built below; DIR_SYNC hands it this device's refreshed hub record once it exists.
        var hubSelfSink: RealFlashChatRepository? = null
        appScope.launch {
            hub.relay.metaEvents.collect { meta ->
                if (meta.from != null || meta.to != null) return@collect
                if (meta.action == "GROUP_POLICY_CHANGED") {
                    groupPolicyMonitor.invalidate()
                } else if (meta.action == "DIR_SYNC" && meta.conversationId == "__dir__") {
                    orgSnapshotCoordinator.requestSync("ws_dir_bump", force = true)
                    // E2/E3: a move, promotion, rename or name lock bumps the directory: re-read this device's record.
                    appScope.launch {
                        val me = hub.syncDeviceNameFromHub()
                        hubSelfSink?.onHubSelf(me)
                    }
                }
            }
        }

        // ERROR-703: the radio chat engine follows the gateway the Radio screen controls. Built once per process.
        if (radioPort == null) {
            val radioHost = com.transfer.flash.core.messaging.radio.RadioChatWiring.createHost(
                scope = appScope,
                managers = com.transfer.flash.radio.RadioGatewayHolder.managers,
                localDeviceId = identity.deviceId.value,
                trustStore = trustStore,
                identity = crypto,
                radioCrypto = com.transfer.flash.core.radio.wire.JdkRadioCrypto(),
                verifier = com.transfer.flash.core.radio.wire.JdkRadioSignatureScheme(),
                persistence = com.transfer.flash.core.radio.driver.AndroidPrefsRadioStatePersistence(appContext),
                authorisationStore = com.transfer.flash.core.radio.connect.AndroidSharedPreferencesRadioStore(appContext).authorisationStore,
            )
            radioPort = com.transfer.flash.core.messaging.radio.HostedRadioOutboxPort(radioHost, appScope)
        }

        val chatImpl = RealFlashChatRepository(
            forgetLooks = { ids ->
                lookStore?.answerLook { raw, walls, accents ->
                    Triple(com.transfer.flash.ui.chat.FlashLookInbox.without(raw, ids), walls, accents)
                }
            },
            receiveLook = { peer, frame ->
                checkNotNull(lookStore).answerLook { raw, walls, accents ->
                    Triple(com.transfer.flash.ui.chat.FlashLookInbox.receive(raw, peer, frame), walls, accents)
                }
            },
            scope = appScope,
            localDeviceId = identity.deviceId.value,
            localDisplayName = currentFriendlyName() ?: identity.friendlyName,
            isOrgPeer = { peerId -> if (enterpriseTrustStore.isEnrolled) orgPeerResolver.isOrgPeer(peerId) else false },
            orgPeerResolver = orgPeerResolver,
            hubGroupRosters = hubGroupRosters,
            pairVerifiedColleague = { id, name -> pairing?.pairVerifiedColleague(id, name) ?: false },
            conversationDao = db.conversationDao(),
            messageDao = db.messageDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            groupMemberDao = db.groupMemberDao(),
            groupDeliveryDao = db.groupDeliveryDao(),
            messagePinDao = db.messagePinDao(),
            readCursorDao = db.readCursorDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            // ADR-044 V1: signed groups. The port signs with the identity key the TLS certificate presents; the
            // pin and the session's level and key are what an owner checks before certifying an invitee.
            groupCrypto = com.transfer.flash.core.engine.group.FlashGroupCrypto(crypto),
            // ADR-044 V2: an owner-signed certificate becomes a pin here, so a member never paired with this device
            // still connects and is trusted inside that group (and only there).
            groupVouching = com.transfer.flash.core.engine.group.TrustStoreGroupVouching(trustStore),
            pinnedFingerprint = { peerId -> trustStore.getPin(FlashDeviceId(peerId)) },
            peerGroupProtocol = { peerId -> networkImpl.activeSessions.value[FlashDeviceId(peerId)]?.peer?.groupProtocol ?: 1 },
            peerIdentityKey = { peerId ->
                networkImpl.activeSessions.value[FlashDeviceId(peerId)]?.peer?.identityKey
                    ?.let { com.transfer.flash.core.common.protocol.Base64.decode(it) }
            },
            isTrustedPeer = { peerId -> trustStore.isTrusted(peerId) },
            isChannelEncrypted = { peerId -> trustStore.getSessionKey(peerId) != null },
            // Online indicator: a peer is online iff it has a live session. activeSessions is keyed
            // by the peer's FlashDeviceId, and a conversationId IS that peer id, so the repo can key
            // presence directly off this id set.
            onlinePeerIds = networkImpl.activeSessions.map { sessions ->
                sessions.keys.mapTo(HashSet()) { it.value }
            },
            // PC3 (UI-030b): seen by discovery without a session → "Online" with a ring dot.
            // PC4: or reported by a mutual peer.
            reachablePeerIds = combine(engine.discoveredEndpoints, presence.reachablePeerIds) { endpoints, reported ->
                endpoints.mapTo(HashSet()) { it.deviceId.value } + reported
            },
            // Hub presence: a colleague with a live session on the organisation hub. It is the only
            // presence source when the two devices are on different networks, so a hub-only chat used
            // to show Offline even while its messages were relaying normally.
            hubOnlinePeerIds = hub.hubOnlinePeerIds,
            // ADR-228: a peer with a radio key and a connected gateway reads "Radio only" instead of
            // Offline. Presentation only; the outbox still decides the path.
            radioOnlyPeerIds = radioPort?.radioPeerIds ?: kotlinx.coroutines.flow.emptyFlow(),
            // A conversationId is the peer's device UUID; resolve it to the paired friendly name so
            // the chat list / header show the real name instead of the raw id. Falls back to org snapshot display name.
            peerNameResolver = peerNames::nameOf,
            // B4: join live transfer progress onto chat attachment rows so a chat bubble mirrors the
            // Transfers tab (image thumbnail / file card with progress). Completed transfers drop out
            // of activeTransfers; applyAttachment then falls back to the row's stored path so the
            // attachment stays visible and openable.
            attachmentProgress = transferImpl.activeTransfers.map { transfers ->
                transfers.associate { t ->
                    t.id.value to com.transfer.flash.core.messaging.model.FlashAttachmentProgress(
                        progress = if (t.bytesTotal > 0L) {
                            (t.bytesDone.toFloat() / t.bytesTotal.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        },
                        status = if (t.isAwaitingReceiverAcceptance) {
                            com.transfer.flash.core.messaging.model.FlashFileTransferStatus.AwaitingAcceptance
                        } else when (t.state) {
                            com.transfer.flash.core.transfer.model.FlashTransferState.Completed,
                            com.transfer.flash.core.transfer.model.FlashTransferState.Verifying ->
                                com.transfer.flash.core.messaging.model.FlashFileTransferStatus.Downloaded
                            com.transfer.flash.core.transfer.model.FlashTransferState.Failed ->
                                com.transfer.flash.core.messaging.model.FlashFileTransferStatus.Failed
                            com.transfer.flash.core.transfer.model.FlashTransferState.Cancelled ->
                                com.transfer.flash.core.messaging.model.FlashFileTransferStatus.Cancelled
                            com.transfer.flash.core.transfer.model.FlashTransferState.Offered ->
                                com.transfer.flash.core.messaging.model.FlashFileTransferStatus.AwaitingAcceptance
                            com.transfer.flash.core.transfer.model.FlashTransferState.Paused ->
                                com.transfer.flash.core.messaging.model.FlashFileTransferStatus.Paused
                            else ->
                                com.transfer.flash.core.messaging.model.FlashFileTransferStatus.Transferring
                        },
                        localPath = t.localPath ?: t.sourceUri,
                        speedMbps = t.speedBytesPerSec / 1_000_000f,
                        etaSeconds = t.etaSeconds.toInt(),
                        waitReason = t.waitReason?.name,
                        canGoOffline = t.canGoOffline,
                        holdersOnline = t.holdersOnline,
                        errorMessage = t.errorMessage,
                        viaHub = t.viaHub,
                        bytesDone = t.bytesDone,
                        bytesTotal = t.bytesTotal,
                        pieceBlocks = t.pieceBlocks,
                        recipients = t.recipients.map {
                            com.transfer.flash.core.messaging.model.FlashRecipientProgress(
                                peerId = it.peerId,
                                progress = if (it.bytesTotal > 0L) (it.bytesHeld.toFloat() / it.bytesTotal.toFloat()).coerceIn(0f, 1f) else 0f,
                                hasAll = it.hasAll,
                                online = it.online,
                                bytesPerSec = it.rateBytesPerSec,
                            )
                        },
                    )
                }
            },
            // Bug 7: inbound-event callbacks → system notifications. The repo fires these
            // only for rows Room actually inserted, so replayed frames can't double-notify;
            // FlashNotificationManager additionally suppresses the conversation the user
            // is reading right now (foreground + open thread).
            onInboundTextMessageWithGroupTitle = { conversationId, senderName, text, groupTitle ->
                FlashNotificationManager.showMessage(
                    appContext,
                    conversationId,
                    senderName,
                    text,
                    groupTitle,
                )
            },
            onInboundAttachmentWithGroupTitle = { conversationId, senderName, fileName, mimeType, groupTitle ->
                FlashNotificationManager.showAttachment(
                    appContext,
                    conversationId,
                    senderName,
                    fileName,
                    mimeType,
                    groupTitle,
                )
            },
            onNewAnnouncementNotification = { announcementId, title, deptName ->
                val prefs = appContext.getSharedPreferences(HUB_PREFS, android.content.Context.MODE_PRIVATE)
                val enabled = prefs.getBoolean("announcement_notifications", true)
                if (enabled) {
                    FlashNotificationManager.showAnnouncement(
                        appContext,
                        announcementId,
                        title,
                        deptName,
                    )
                }
            },
            transportSink = { targetDeviceId, wireFrame ->
                // PC3 dial on demand: a message to a peer that is seen but not connected dials first
                // (≤ 1 s) instead of waiting for the next sweep. Receipts and typing never wait.
                if (wireFrame is MessageWireFrame.TextMessage) {
                    // RADIO-PATH-01: do NOT skip this dial just because a radio key exists. A chat
                    // may be set to NEVER (the radio step then refuses), and the key can be present
                    // while the link is down; the old skip left exactly those messages with no path
                    // at all. The radio is still tried only after this LAN attempt and the hub.
                    autoConnector?.ensureSession(targetDeviceId)
                }
                val session = networkImpl.activeSessions.value[FlashDeviceId(targetDeviceId)] as? WsSession
                if (session == null) {
                    Log.w(TAG_CHAT, "Failed to dispatch chat wireFrame: no active session for $targetDeviceId")
                    return@RealFlashChatRepository false
                }
                // Field-encoded text framing (colon-safe; message text may contain any characters).
                // The five direct-chat families encode through the shared codec (slice 3);
                // DeleteForEveryone keeps its own (DirectMessageActionCodec).
                if (wireFrame is MessageWireFrame.Look && "lk1" !in session.peer.features) return@RealFlashChatRepository false
                val frameText = when (wireFrame) {
                    is MessageWireFrame.DeleteForEveryone -> DirectMessageActionCodec.encode(wireFrame)
                    is MessageWireFrame.Look,
                    is MessageWireFrame.TextMessage,
                    is MessageWireFrame.DeliveryReceipt,
                    is MessageWireFrame.ReadReceipt,
                    is MessageWireFrame.ReactionFrame,
                    is MessageWireFrame.TypingFrame -> ChatTextFrameCodec.encode(wireFrame)
                        ?: return@RealFlashChatRepository false
                }
                // Audit B1: this sink is `suspend`, so the keystore unseal, the encryption and the
                // blocking socket write SUSPEND onto IO instead of blocking the caller. It used to
                // runBlocking on the main thread, which froze the UI into an ANR whenever a peer's
                // TCP window was full.
                val sessionKey = withContext(Dispatchers.IO) { trustStore.getSessionKey(targetDeviceId) }
                val wirePayload = if (sessionKey != null) {
                    E2eFrameCodec.encryptToWireFrame(frameText, sessionKey)
                } else {
                    frameText
                }
                val sent = withContext(Dispatchers.IO) {
                    runCatching { session.connection.sendText(wirePayload) }.getOrDefault(false)
                }
                Log.i(TAG_CHAT, "Dispatched chat frame to $targetDeviceId (encrypted=${sessionKey != null}, success=$sent)")
                sent
            },
            groupTransportSink = { targetDeviceId, wireFrame ->
                if (wireFrame.dialsOnDemand()) {
                    autoConnector?.ensureSession(targetDeviceId)
                }
                val session = networkImpl.activeSessions.value[FlashDeviceId(targetDeviceId)] as? WsSession
                    ?: return@RealFlashChatRepository false
                val encoded = GroupFrameCodec.encode(wireFrame)
                session.connection.sendTextAsync(encoded)
                true
            },
            peerFeatures = { peerId -> networkImpl.activeSessions.value[FlashDeviceId(peerId)]?.peer?.features.orEmpty() },
            groupInviteDao = db.groupInviteDao(),
            groupJoinRequestDao = db.groupJoinRequestDao(),
            groupSecretStore = com.transfer.flash.core.engine.group.RoomGroupSecretStore(db.groupSecretDao()),
            groupRotationDao = db.groupRotationDao(),
            groupSettingsDao = db.groupSettingsDao(),
            groupHistoryDao = db.groupHistoryDao(),
            groupPreferencesDao = db.groupPreferencesDao(),
            localAddressHints = {
                val port = networkImpl.serverPort
                if (port > 0) {
                    com.transfer.flash.core.network.util.LocalNetworkAddresses(appContext)
                        .ipv4Addresses()
                        .map { "$it:$port" }
                } else {
                    emptyList()
                }
            },
            onConnectPeerHint = { peerId, hint ->
                modeController?.refresh()
                dialPeerHint(networkImpl, peerId, hint)
            },
            onConnectPeerWithHints = { peerId, hints ->
                modeController?.refresh()
                for (hint in hints) {
                    if (dialPeerHint(networkImpl, peerId, hint)) break
                }
            },
            enterpriseTrustStore = enterpriseTrustStore,
            hubRelay = FlashRelayHubPort(hub.relay) { enterpriseTrustStore.isEnrolled },
            enterpriseDirectoryClient = hub.directory,
            hubPeers = hub.peers,
            hubContentViaHub = { hubContentViaHubFlag.value },
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = hub.announcements,
            hubTabSources = com.transfer.flash.core.messaging.hub.HubTabSources(
                directoryDao = db.orgDirectoryDao(),
                requestSync = { force -> orgSnapshotCoordinator.requestSync("hub_refresh", force); orgDirectorySync.lastOutcome.value },
                clockWrong = orgDirectorySync.clockSkewDetected,
                fetchGroups = { creds -> hub.directory.fetchVisibleGroups(creds.hubUrl, creds.deviceId, null) },
                // The hub tab's reachability may claim HUB only from presence the hub really reported.
                hubPresence = hub.hubOnlinePeerIds,
            ),
            hubSealing = hubSealingPort,
            hubGroupE2ee = hubGroupE2ee,
            radioPort = radioPort,
            hubFileDao = db.hubFileDao(),
            offLanCallSupported = {
                val cfg = hub.validCallIceConfig()
                val caps = CallRouteCapabilities(
                    isDirectLanReachable = false,
                    isHubConnected = hub.relay.state.value.canSend,
                    hubSupportsOffLanCalling = cfg?.offLanCallingSupported == true,
                    peerSupportsOffLanCalling = true,
                    isPeerRevoked = false,
                    mediaPolicy = parseCallMediaPathPolicy(cfg?.mediaPolicy),
                    iceServers = cfg?.iceServers.orEmpty()
                        .filter { it.urls.isNotEmpty() }
                        .map { CallIceServerSpec(it.urls, it.username, it.credential) },
                    userRelayOnly = relayOnlyCalls,
                )
                // Under force-relay the only question is "is there a TURN relay to carry it":
                // a hub that "supports off-LAN calling" with STUN-only servers cannot hide this
                // device's address, so the call must not be offered.
                if (relayOnlyCalls) {
                    caps.resolveCallIce() is CallIceResolution.Ready
                } else {
                    caps.evaluateOffLanEligibility() is OffLanCallEligibility.Supported
                }
            },
            callsForbiddenByRelayOnly = {
                // The same "no TURN" answer as above, but asked about *every* path: with the switch
                // on and no relay, resolveCallIce refuses a LAN peer too, so the call buttons must
                // not be offered for any chat kind.
                relayOnlyCalls && !hasTurnRelay(hub.validCallIceConfig())
            },
            // TGFIX finding 7: the two lambdas above are read when the header recomputes; re-run it when
            // any of their inputs changes so the call buttons follow the switch, the TURN config and the relay.
            callRouteInputs = combine(relayOnlyGate.flow, hub.callIceConfig, hub.relay.state) { a, b, c ->
                Triple(a, b, c.canSend)
            },
            allowPersonalHubLink = { groupPolicyMonitor.currentPolicy().allowPersonalHubLink },
            groupE2eeMode = { groupPolicyMonitor.currentPolicy().groupE2eeMode },
            onRequestOrgSync = { reason, force -> orgSnapshotCoordinator.requestSync(reason, force) },
        )
        hubSelfSink = chatImpl
        chatImpl.onJoinRequestNotification = { groupId, groupTitle, requesterName ->
            FlashNotificationManager.showJoinRequest(
                appContext,
                groupId,
                groupTitle,
                requesterName,
            )
        }
        chatImpl.onGroupOfferRefused = { groupId, groupName, message ->
            FlashNotificationManager.showGroupOfferRefused(appContext, groupId, groupName, message)
        }
        // Conversation notifications: the manager holds no engine reference (it must stay usable without a
        // context), so the host supplies the two facts only the engine knows. The resolver reads the live
        // chat-list snapshot, so a conversation renamed since its last message still notifies under its
        // current title, and a group frame whose title the caller did not pass is still recognised as a
        // group. Archived rows count too: an archived chat still arrives in the shade.
        FlashNotificationManager.peerNameResolver = peerNames::nameOf
        FlashNotificationManager.conversationDescriptorResolver = { conversationId ->
            val list = chatImpl.chatListState.value
            val item = list.items.firstOrNull { it.id == conversationId }
                ?: list.archivedItems.firstOrNull { it.id == conversationId }
            val resolvedPeerName = peerNames.nameOf(conversationId)
            when {
                item != null && !item.isGroup ->
                    FlashConversationDescriptor(title = resolvedPeerName ?: item.title, isGroup = false)
                item != null ->
                    FlashConversationDescriptor(title = item.title, isGroup = true)
                resolvedPeerName != null ->
                    FlashConversationDescriptor(title = resolvedPeerName, isGroup = false)
                else -> null
            }
        }
        FlashNotificationManager.localUserNameResolver = { currentFriendlyName() }
        chatImpl.onConversationsRemoved = { conversationIds ->
            conversationIds.forEach { FlashNotificationManager.removeConversation(appContext, it) }
        }
        hubRosterChat = chatImpl
        // The coordinator above may have finished its first sync while hubRosterChat was still null: project the stored
        // rosters now so a group an administrator put this device in appears without waiting for the next sync.
        appScope.launch { runCatching { chatImpl.refreshHubGroupRosters() } }
        presenceChat = chatImpl

        // Sync peer friendly name across paired devices / org colleagues when session reports a changed name.
        appScope.launch {
            networkImpl.activeSessions.collect { sessions ->
                var anyTrustedRenamed = false
                sessions.values.forEach { session ->
                    val peerId = session.peerDeviceId.value
                    val changed = refreshPeerNameIfChanged(
                        peerId = peerId,
                        rawNewName = session.peer.friendlyName,
                        trustStore = trustStore,
                        conversationDao = db.conversationDao(),
                        groupMemberDao = db.groupMemberDao(),
                        orgPeerResolver = orgPeerResolver,
                        onTitleChanged = { id, cleanedName ->
                            FlashNotificationManager.onConversationTitleChanged(appContext, id, cleanedName)
                        },
                    )
                    val reconciled = if (peerNames.conflictingDirectoryName(peerId) != null) {
                        reconcilePeerNameFromDirectory(
                            peerId = peerId,
                            trustStore = trustStore,
                            conversationDao = db.conversationDao(),
                            groupMemberDao = db.groupMemberDao(),
                            orgPeerResolver = orgPeerResolver,
                            onTitleChanged = { id, cleanedName ->
                                FlashNotificationManager.onConversationTitleChanged(appContext, id, cleanedName)
                            },
                        )
                    } else {
                        false
                    }
                    if (changed || reconciled) {
                        anyTrustedRenamed = true
                    }
                }
                if (anyTrustedRenamed) {
                    pairing?.refreshTrustedPeers()
                }
            }
        }

        // ---- pairing (C2/C4): persistent identity fingerprint + trust store, glued to the
        // pure DefaultFlashPairingProtocol by PairingCoordinator. Frames ride the same WS text
        // framing as chat/receipts/transfer control, under the FLASH_PAIR prefix. Trust persists
        // to SharedPreferences (AndroidPreferencesTrustStore), so paired peers survive restarts.
        val localFingerprintHex =
            FlashFingerprint.formatHexGroups(FlashFingerprint.fingerprint(crypto.identityPublicKeyEncoded))
        // (trustStore constructed above, shared with the chat repo.)
        // One ephemeral ECDH key reused for the lifetime of this engine, used to derive AES-256 session keys.
        val ephemeralKeyPair = crypto.generateEphemeralEcdhKeyPair()
        val ephemeralPublicKey = ephemeralKeyPair.publicKeyEncoded
        val pairingCoordinator = PairingCoordinator(
            localFingerprintHex = localFingerprintHex,
            localDeviceId = identity.deviceId.value,
            localName = currentFriendlyName() ?: identity.friendlyName,
            localModel = identity.deviceModel,
            ephemeralPublicKey = ephemeralPublicKey,
            trustStore = trustStore,
            observedPeerPin = observedPeerPins::get,
            scope = appScope,
            sendToPeer = { peerId, text ->
                // MUST be non-blocking: beginPair is invoked from the UI (main) dispatcher, and a
                // blocking socket write there throws NetworkOnMainThreadException — which WsConnection
                // catches as a write failure and CLOSES the session, tearing down the link the
                // handshake needs. sendTextAsync queues the write on the connection's own IO scope.
                // The boolean reports reachability (is there a live session?), which is exactly the
                // signal beginPair uses for its "Couldn't reach…" feedback.
                val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                if (session != null) {
                    session.connection.sendTextAsync(text)
                    Log.i(TAG_WS, "Pairing sendToPeer id=$peerId queued (hasSession=true)")
                    true
                } else {
                    Log.w(
                        TAG_WS,
                        "Pairing sendToPeer id=$peerId has NO session; " +
                            "active sessions=${networkImpl.activeSessions.value.keys.map { it.value }}",
                    )
                    false
                }
            },
            crypto = crypto,
            ephemeralKeyPair = ephemeralKeyPair,
            peerFeatures = { peerId ->
                networkImpl.activeSessions.value[FlashDeviceId(peerId)]?.peer?.features.orEmpty()
            },
            onPeerRevoked = { peerId, initiatedLocally ->
                chatImpl.failPendingToPeer(
                    peerId,
                    if (initiatedLocally) "You removed this device. Pair again to reconnect."
                    else "The other device no longer trusts you. Pair again to reconnect.",
                )
                appScope.launch { networkImpl.disconnect(FlashDeviceId(peerId)) }
                appScope.launch(Dispatchers.IO) {
                    runCatching { FlashNotificationManager.removeConversation(appContext, peerId) }
                        .onFailure { Log.w(TAG_DISCOVERY, "Failed to remove a revoked peer shortcut", it) }
                }
            },
            peerNameResolver = peerNames::nameOf,
            verifiedNameResolver = peerNames::verifiedNameOf,
        )

        // ---- calling (C7 / ADR-025 / UI-050): WebRTC voice/video, signaling over the same WS
        // mesh text frames under the FLASH_CALL prefix. sendFrame is non-blocking (sendTextAsync),
        // exactly like the pairing path: call control runs on the UI dispatcher when the user taps
        // call/accept/decline and must never block on a socket write from the main thread.
        //
        // The destination peer is EXPLICIT (second lambda arg): call frames carry only callId +
        // our own `from` on the wire, so routing by frame.from would send every frame to ourselves.
        // The coordinator resolves the peer (live session peer, or a busy-decline's new inviter).
        //
        // Installs the audio device module first. WebRtc.configure() throws once a
        // PeerConnectionFactory exists, so this is the last safe moment: after it, the ADM
        // is permanent for the process. Best-effort — a device that refuses still gets a call
        // on libwebrtc's defaults.
        //
        // LOW-tier devices skip the low-latency ADM: the small playout buffer underruns on a
        // weak HAL and each underrun NetEQ-stretches into a latency spike, which jitters more
        // than the default ADM's stable buffering costs. Read once here because the ADM is
        // process-wide — a later tier change takes effect on the next process start.
        FlashWebRtcEngine.configureOnce(
            appContext,
            lowLatencyPlayout = performanceMode != FlashPerformanceMode.LOW,
        )
        val callCoordinator = CallCoordinator(
            localDeviceId = identity.deviceId.value,
            localName = currentFriendlyName() ?: identity.friendlyName,
            scope = appScope,
            // Group Phase 0 trust closure: paired peers and verified ORG colleagues may ring (mayRing).
            isTrustedPeer = { peerId ->
                val paired = trustStore.isTrusted(peerId)
                val isOrg = if (enterpriseTrustStore.isEnrolled) orgPeerResolver.isOrgPeer(peerId) else false
                com.transfer.flash.core.messaging.PeerTrustPolicy.mayRing(isPaired = paired, isOrg = isOrg)
            },
            // ADR-044 V2: inside a v2 group a member the owner vouched for (verified certificate key equals the
            // key of its live session) may take part in the group's calls without being paired.
            isGroupTrustedPeer = { peerId, groupId -> chatImpl.isGroupCallPeer(groupId, peerId) },
            // ERROR-088: who is in the call is the roster (paired or vouched), not who has a live session right now;
            // the live-key check above is applied when an announcement is sent or received.
            isGroupMember = { peerId, groupId -> chatImpl.isGroupCallMember(groupId, peerId) },
            // A member this device is not paired with is labelled with the name its group roster stores.
            groupRosterNames = { groupId -> chatImpl.groupRosterNames(groupId) },
            // ERROR-088: a member that is not connected yet is dialed on demand (also in ECO), so it can be invited
            // and can join. Cheap when a session is live; bounded by the planner's urgent-dial floor otherwise.
            reachPeer = { peerId -> autoConnector?.ensureSession(peerId, AutoConnector.CALL_DIAL_BUDGET_MS) ?: false },
            // ADR-078: "Turn on camera" is offered only to a peer whose HELLO advertised cv1.
            peerFeatures = { peerId -> networkImpl.activeSessions.value[FlashDeviceId(peerId)]?.peer?.features.orEmpty() },
            // ADR-390: MediaCodec H.264 (DefaultVideoEncoderFactory) is preferred on a leg whose peer
            // advertised hwv1 too (desktop eligibility is gated by ADR-404).
            localHardwareVideo = com.transfer.flash.calling.AndroidHardwareVideo.supportsHardwareH264,
            // Read per sample, not captured once: flipping the switch mid-call has to take effect
            // on that call, not the next one.
            prioritiseVoice = { prioritiseVoiceQuality },
            smallerVideoForMany = { smallerVideoForMany },
            // ERROR-033: capture size, Opus packetization and the call-recovery windows all come
            // from the device's tier. Read per call for the same reason as above.
            performanceMode = { performanceMode },
            peerNameResolver = peerNames::nameOf,
            // G2: Ethernet or the connected Wi-Fi band, cached by AndroidNetworkBand.
            networkBand = { AndroidNetworkBand.read(appContext) },
            // ADR-381: the coordinator passes the relay-only value it froze at call start; the rule itself
            // lives in core:calling (resolvePeerCallIce) so Android and Desktop cannot drift.
            userRelayOnly = { relayOnlyGate.value },
            callRouteResolver = { peerId, relayOnly ->
                resolvePeerCallIce(
                    userRelayOnly = relayOnly,
                    isRevoked = trustStore.isRevoked(FlashDeviceId(peerId)) ||
                        (enterpriseTrustStore.isEnrolled && orgPeerResolver.isRevokedColleague(peerId)),
                    isEnrolled = enterpriseTrustStore.isEnrolled,
                    hasLanSession = networkImpl.activeSessions.value.containsKey(FlashDeviceId(peerId)),
                    discoveredOnLan = engine.discoveredEndpoints.value.any { it.deviceId.value == peerId },
                    isHubConnected = hub.relay.state.value.canSend,
                    peerSupportsOffLanCalling = orgPeerResolver.isOrgPeer(peerId) ||
                        peerId in hub.hubOnlinePeerIds.value,
                    cachedConfig = { hub.validCallIceConfig().toCallIceSnapshot() },
                    freshConfig = { hub.ensureFreshCallIceConfig().toCallIceSnapshot() },
                )
            },
            sendFrame = { frame, peerId ->
                val encoded = CallFrameCodec.encode(frame)
                var session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                if (session == null && (frame is CallWireFrame.Invite || frame is CallWireFrame.GroupInvite)) {
                    // Audit B2: `sendFrame` is suspend; suspend for the session instead of blocking
                    // the caller (a Call tap) for up to 2 s.
                    withTimeoutOrNull(2000L) {
                        networkImpl.activeSessions.first { sessions ->
                            sessions.containsKey(FlashDeviceId(peerId))
                        }
                    }
                    session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                }
                if (session != null) {
                    session.connection.sendTextAsync(encoded)
                    Log.i(TAG_WS, "Call sendFrame action=${frame.javaClass.simpleName} peer=$peerId (hasSession=true)")
                    true
                } else {
                    val iceCfg = if (hub.relay.state.value.canSend) hub.ensureFreshCallIceConfig() else null
                    val offLanCaps = CallRouteCapabilities(
                        isDirectLanReachable = false,
                        isHubConnected = hub.relay.state.value.canSend,
                        hubSupportsOffLanCalling = iceCfg?.offLanCallingSupported == true,
                        peerSupportsOffLanCalling = (enterpriseTrustStore.isEnrolled && orgPeerResolver.isOrgPeer(peerId)) ||
                            peerId in hub.hubOnlinePeerIds.value,
                        isPeerRevoked = trustStore.isRevoked(FlashDeviceId(peerId)) ||
                            (enterpriseTrustStore.isEnrolled && orgPeerResolver.isRevokedColleague(peerId)),
                        mediaPolicy = parseCallMediaPathPolicy(iceCfg?.mediaPolicy),
                        iceServers = iceCfg?.iceServers.orEmpty()
                            .filter { it.urls.isNotEmpty() }
                            .map { CallIceServerSpec(it.urls, it.username, it.credential) },
                        userRelayOnly = relayOnlyCalls,
                    )
                    if (offLanCaps.evaluateOffLanEligibility() is OffLanCallEligibility.Supported) {
                        val sent = hub.relay.sendCallSignal(
                            com.transfer.flash.core.hubprotocol.relay.RelayFrame.CallSignal(
                                to = peerId,
                                from = identity.deviceId.value,
                                callId = frame.callId,
                                signalId = com.transfer.flash.core.common.id.UuidIdGenerator.newId(),
                                seq = offLanCallSignalSeq.incrementAndGet(),
                                issuedAt = com.transfer.flash.core.common.time.SystemTimeSource.nowMs(),
                                ttlMs = com.transfer.flash.core.hubprotocol.HubContract.CALL_SIGNAL_DEFAULT_TTL_MS,
                                payload = encoded,
                                capabilities = listOf(com.transfer.flash.core.hubprotocol.HubContract.FEATURE_HUB_CALLING),
                            ),
                        )
                        Log.i(TAG_WS, "Call sendFrame via Hub off-LAN action=${frame.javaClass.simpleName} peer=$peerId sent=$sent")
                        sent
                    } else {
                        Log.i(TAG_WS, "Call sendFrame action=${frame.javaClass.simpleName} peer=$peerId no session")
                        false
                    }
                }
            },
            // Every terminated call becomes a row in the peer's thread (UI-050). No wire frame is
            // involved: both devices already hold direction, duration and end reason locally, so
            // each writes its own row — which is also why a declined or missed call still appears.
            // Fires on whichever thread ended the call (possibly a WebRTC callback thread), and
            // recordCallEvent only launches on the repository's IO scope, so it never blocks.
            onCallLog = { entry ->
                Log.i(
                    TAG_WS,
                    "Call log peer=${entry.peerId} video=${entry.video} " +
                        "reason=${entry.endReason} durationMs=${entry.durationMs}",
                )
                chatImpl.recordCallEvent(
                    peerDeviceId = entry.peerId,
                    callId = entry.callId,
                    peerName = entry.peerName,
                    outgoing = entry.direction == FlashCallDirection.OUTGOING,
                    video = entry.video,
                    durationMs = entry.durationMs,
                    endedAt = entry.endedAt,
                    groupId = entry.groupId,
                )
            },
        )

        // Observe active WebSocket sessions for incoming chat messages and binary file chunks.
        // Collector jobs are tracked per session and cancelled when the session leaves the map
        // (prevents zombie collectors double-handling frames after reconnect/glare).
        val sessionJobs = ConcurrentHashMap<WsSession, Job>()

        // Receive-pause/cancel gate: while an inbound transfer is paused, binary collection
        // suspends BEFORE pulling the next frame; the bounded channel fills and TCP backpressure
        // throttles legacy peers. Same-build peers also receive the FLASH_XFER wire control
        // frame (below), which pauses their dispatcher at the application level — required for
        // dedicated data channels where WS backpressure doesn't apply.
        //
        // Tracked as a SET of paused transfer ids, not a boolean: with two inbound transfers
        // paused, resuming one used to ungate the socket for both.
        val pausedIntakeIds = MutableStateFlow<Set<String>>(emptySet())

        // Single idempotent teardown for one inbound transfer: close+drop the sink handle, forget
        // its metadata, drop the pipeline session, un-gate intake, unregister it from its peer, and
        // mark the transfer row failed (#4). Safe to call for an unknown/already-cleaned id.
        val cleanupInbound: (String, String) -> Unit = { transferId, reason ->
            receivePipeline.cancelSession(transferId)
            openHandles.remove(transferId)?.let { handle -> runCatching { handle.close() } }
            incomingMeta.remove(transferId)
            receivedPaths.remove(transferId)
            pausedIntakeIds.update { it - transferId }
            incomingByPeer.values.forEach { it.remove(transferId) }
            transferImpl.onIncomingFailed(transferId, reason)
        }

        // Fail every stranded inbound transfer for a peer whose transport just dropped (#4).
        val failInboundForPeer: (String, String) -> Unit = { peerId, reason ->
            incomingByPeer.remove(peerId)?.toList()?.forEach { transferId ->
                Log.i(TAG_TRANSFER, "Peer $peerId dropped — failing inbound transferId=$transferId ($reason)")
                cleanupInbound(transferId, reason)
            }
        }
        onPeerConnectionClosed = { peerId -> failInboundForPeer(peerId, "data channel closed") }

        // Sends one FLASH_XFER control frame to a peer's WebSocket session (ADR-018). Shared by the
        // outgoingControl collector and the offer-accept path (which must RESUME the sender only
        // AFTER the local sink is resolved, so it cannot go through the fire-and-forget flow).
        // `reason` carries a refusal token or REASON_SENDER_INTERRUPTED; older peers ignore it.
        // Returns whether the frame left the device (J-01: an undelivered RESUME is replayed on session-up).
        val sendXferWithReason: (String, String, String, String?) -> Boolean = { peerId, action, transferId, reason ->
            val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
            if (session == null) {
                Log.w(TAG_TRANSFER, "Cannot deliver XFER $action: no session for $peerId")
                false
            } else {
                val frame = FlashTextFraming.encodeFields(
                    XFER_PREFIX,
                    listOfNotNull(
                        "action" to action,
                        "transferId" to transferId,
                        reason?.let { "reason" to it },
                    ),
                )
                val ok = session.connection.sendText(frame)
                Log.i(TAG_TRANSFER, "XFER $action → $peerId (sent=$ok) transferId=$transferId")
                ok
            }
        }
        val sendXfer: (String, String, String) -> Unit = { peerId, action, transferId ->
            sendXferWithReason(peerId, action, transferId, null)
        }
        sendXferControl = sendXfer
        sendXferRefuseControl = { peerId, transferId, reason ->
            val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
            if (session != null) {
                val ok = session.connection.sendText(
                    FlashTextFraming.encodeFields(
                        XFER_PREFIX,
                        listOf("action" to RealFlashTransferRepository.ACTION_CANCEL, "transferId" to transferId, "reason" to reason),
                    ),
                )
                Log.i(TAG_TRANSFER, "XFER refusal ($reason) → $peerId (sent=$ok) transferId=$transferId")
            }
        }

        // Accepts a pending inbound OFFER (#5): resolve the deferred sink FIRST (so no early chunk
        // is dropped), surface it as Transferring + a chat bubble, then RESUME the parked sender.
        val acceptOffer: (String) -> Unit = acceptOffer@{ transferId ->
            // ADR-069 / FA-2: refuse here, before the sink is resolved and the sender is released.
            if (!transferImpl.admitIncoming(transferId)) return@acceptOffer
            val meta = incomingMeta[transferId]
            val pid = transferImpl.activeTransfers.value.find { it.id.value == transferId }?.peerDeviceId
            val outcome = if (meta == null) null else receivePipeline.acceptSessionOutcome(transferId)
            if (meta == null) {
                Log.w(TAG_TRANSFER, "Accept for unknown offer transferId=$transferId")
            } else if (outcome == com.transfer.flash.core.transfer.chunked.ReceivePipeline.AcceptOutcome.SINK_FAILED) {
                // J-04: the file could not be created. Fail the row and tell the sender, instead of a silent no-op
                // that leaves both sides waiting (the desktop host already does this).
                incomingMeta.remove(transferId)
                receivedPaths.remove(transferId)
                openHandles.remove(transferId)?.let { runCatching { it.close() } }
                transferImpl.onIncomingFailed(transferId, "write_failed")
                pid?.let { sendXferRefuseControl?.invoke(it, transferId, com.transfer.flash.core.transfer.TransferFailureText.REFUSE_WRITE_FAILED) }
                Log.w(TAG_TRANSFER, "Accept failed: destination not created transferId=$transferId")
            } else if (outcome == com.transfer.flash.core.transfer.chunked.ReceivePipeline.AcceptOutcome.ACCEPTED) {
                transferImpl.onIncomingStarted(
                    transferId = transferId,
                    fileId = meta.fileId,
                    fileName = meta.fileName,
                    totalBytes = meta.totalBytes,
                    peerName = pid ?: "",
                    peerDeviceId = pid,
                    localPath = receivedPaths[transferId],
                )
                // #1: mint the inbound attachment bubble now that the user has accepted.
                pid?.let {
                    chatImpl.onInboundAttachment(
                        peerDeviceId = it,
                        transferId = transferId,
                        fileName = meta.fileName,
                        mimeType = guessMimeType(meta.fileName),
                        sizeBytes = meta.totalBytes,
                    )
                }
                // Release the parked sender AFTER the sink exists.
                pid?.let { sendXfer(it, RealFlashTransferRepository.ACTION_RESUME, transferId) }
                Log.i(TAG_TRANSFER, "Accepted offer transferId=$transferId → streaming")
            } else {
                Log.w(TAG_TRANSFER, "acceptSession no-op transferId=$transferId (already open?)")
            }
        }

        // Bug 3: auto-download policy. AppEngine mirrors the per-MIME toggles into
        // autoDownloadVoice/Image/Video/File; when an offer arrives whose MIME category is enabled,
        // accept it immediately (same path as a manual Accept). Otherwise the offer stays pending
        // for the user to accept/decline in the chat bubble. ERROR-1166: the sender must be trusted
        // first, exactly as on desktop and for files that arrive through the hub.
        onIncomingOffer = { transferId, peerDeviceId ->
            val meta = incomingMeta[transferId]
            if (meta != null) {
                val mime = guessMimeType(meta.fileName)
                if (peerDeviceId != null && mayAutoDownload(peerDeviceId, mime)) {
                    Log.i(TAG_TRANSFER, "Auto-accepting '${meta.fileName}' (mime=$mime) transferId=$transferId")
                    acceptOffer(transferId)
                }
            }
        }

        // Declines a pending inbound OFFER (#5): drop the never-materialized session and local
        // bookkeeping. The repo already marked the row Cancelled and emitted a CANCEL to the sender.
        val declineOffer: (String) -> Unit = { transferId ->
            receivePipeline.declineSession(transferId)
            incomingMeta.remove(transferId)
            receivedPaths.remove(transferId)
            pausedIntakeIds.update { it - transferId }
            incomingByPeer.values.forEach { it.remove(transferId) }
            Log.i(TAG_TRANSFER, "Declined offer transferId=$transferId")
        }

        appScope.launch {
            transferImpl.incomingControl.collect { control ->
                when (control.action) {
                    RealFlashTransferRepository.ACTION_PAUSE -> {
                        pausedIntakeIds.update { it + control.transferId }
                        Log.i(TAG_TRANSFER, "Incoming intake PAUSED transferId=${control.transferId} paused=${pausedIntakeIds.value.size}")
                    }
                    RealFlashTransferRepository.ACTION_RESUME -> {
                        pausedIntakeIds.update { it - control.transferId }
                        Log.i(TAG_TRANSFER, "Incoming intake RESUMED transferId=${control.transferId} paused=${pausedIntakeIds.value.size}")
                    }
                    RealFlashTransferRepository.ACTION_CANCEL -> {
                        // Remote cancel: tear down sink + pipeline session, un-gate intake, and mark
                        // the row failed via the shared inbound-cleanup path.
                        cleanupInbound(control.transferId, "cancelled by peer")
                        Log.i(TAG_TRANSFER, "Incoming transfer CANCELLED transferId=${control.transferId}")
                    }
                    RealFlashTransferRepository.ACTION_ACCEPT -> acceptOffer(control.transferId)
                    RealFlashTransferRepository.ACTION_DECLINE -> declineOffer(control.transferId)
                    RealFlashTransferRepository.ACTION_RESET_ANNOUNCEMENT -> {
                        receivePipeline.resetResumeAnnouncement(control.transferId)
                        Log.i(TAG_TRANSFER, "Resume bitmap reset transferId=${control.transferId}")
                    }
                }
            }
        }

        // Wire-level control plane: deliver repo control intents to the counterpart peer as
        // FLASH_XFER text frames over its WebSocket session (ADR-018).
        appScope.launch {
            transferImpl.deliverOutgoingControl { peerId, control ->
                sendXferWithReason(peerId, control.action, control.transferId, control.reason)
            }
        }

        appScope.launch {
            networkImpl.activeSessions.collect { sessions ->
                sessionJobs.keys.filterNot { it in sessions.values }.forEach { stale ->
                    sessionJobs.remove(stale)?.cancel()
                    // The WS session is the authoritative "peer gone" signal: fail every inbound
                    // transfer still in flight for it so no handle/row is stranded (#4).
                    failInboundForPeer(stale.peerDeviceId.value, "peer disconnected")
                    // A live call cannot carry ICE without its signaling session, but a mesh roam
                    // takes that session down as a matter of course and the dialer redials it in
                    // seconds. Open a recovery window rather than ending the call (ERROR-033).
                    callCoordinator.onSignalingLost(stale.peerDeviceId.value)
                    pttEngine?.onPeerDisconnected(stale.peerDeviceId.value)
                    Log.d(TAG_WS, "Cancelled collectors for stale session peer=${stale.peer.friendlyName}")
                }
                sessions.values.forEach { session ->
                    if (session is WsSession && !sessionJobs.containsKey(session)) {
                        // Announce our identity fingerprint so the peer can derive the shared
                        // pairing code the moment it taps Pair (see PairingWireCodec.Inbound.Hello).
                        Log.i(TAG_WS, "Session up peer=${session.peer.friendlyName} id=${session.peerDeviceId.value} — sending pairing hello")
                        pairingCoordinator.onSessionUp(session.peerDeviceId.value)
                        // Bug 5: a peer session is up (connect/reconnect) — flush the durable
                        // outbox now so messages queued while this peer was offline send. The peer
                        // id additionally makes that member's group deliveries retryable.
                        chatImpl.notifyPeerSessionUp(session.peerDeviceId.value)
                        // J-01: a retried receive's RESUME that found no session goes now.
                        transferImpl.onPeerSessionUp(session.peerDeviceId.value)
                        // F3: ask the returning peer to push any group messages it holds that we
                        // lack (holder-coordinated catch-up, FLASH_GSYNC).
                        chatImpl.sendGroupSyncRequests(session.peerDeviceId.value)
                        // F7: heal a membership frame this peer may have missed while it was offline -
                        // membership frames have no delivery table, so a dropped Add/State is never retried.
                        chatImpl.reconcileGroupMembership(session.peerDeviceId.value)
                        // Closes any recovery window the matching onSignalingLost opened, so a roam
                        // that resolved in two seconds does not cost the full grace period, and the
                        // ICE restart offer has a channel to travel on (ERROR-033).
                        callCoordinator.onSignalingRestored(session.peerDeviceId.value)
                        // Restart sends this peer's last disconnect killed. Byte-accurate resume
                        // already existed and nothing called it, so a roam mid-transfer meant a
                        // Failed row until a human tapped retry (ERROR-035).
                        appScope.launch {
                            resumeRoamKilledSends(transferImpl, networkImpl, session.peerDeviceId.value)
                        }
                        sessionJobs[session] = appScope.launch {
                            val gossip = revocationGossip.bindLanSession(session, orgPeerResolver) {
                                networkImpl.activeSessions.value[session.peerDeviceId] === session
                            }
                            launch { gossip.announceWhileConnected() }
                            launch {
                                session.incomingText.collect textFrames@{ text ->
                                    if (gossip.receive(text)) return@textFrames
                                    handleInboundText(
                                        chatImpl,
                                        transferImpl,
                                        pairingCoordinator,
                                        callCoordinator,
                                        session.peerDeviceId.value,
                                        text,
                                    ) { peerId ->
                                        if (networkImpl.activeSessions.value[session.peerDeviceId] === session) {
                                            pairingCoordinator.onUnreadableSecuredFrame(peerId)
                                        }
                                    }
                                }
                            }
                            launch {
                                while (true) {
                                    // Block BEFORE pulling the next frame while paused
                                    // (channel fills → WS read loop blocks → TCP backpressure).
                                    pausedIntakeIds.first { it.isEmpty() }
                                    val data = runCatching { session.awaitBinaryFrame() }
                                        .getOrElse { break } // channel closed: session gone
                                    handleInboundBinary(
                                        transferImpl = transferImpl,
                                        receivePipeline = receivePipeline,
                                        openHandles = openHandles,
                                        incomingMeta = incomingMeta,
                                        receivedPaths = receivedPaths,
                                        incomingByPeer = incomingByPeer,
                                        peerLabel = session.peer.friendlyName,
                                        peerDeviceId = session.peerDeviceId.value,
                                        data = data,
                                        reply = { bytes -> session.connection.sendBinary(bytes) },
                                        onAttachmentStarted = { pid, transferId, fileName, totalBytes ->
                                            chatImpl.onInboundAttachment(
                                                peerDeviceId = pid,
                                                transferId = transferId,
                                                fileName = fileName,
                                                mimeType = guessMimeType(fileName),
                                                sizeBytes = totalBytes,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        composite = engine
        network = networkImpl
        _networkFlow.value = networkImpl
        transferRepo = transferImpl
        _transfersFlow.value = transferImpl
        appScope.launch {
            transferImpl.activeTransfers.collect {
                updatePowerLocksState()
            }
        }
        // OPT-O13-01: a session edge is a wake-lock edge too. The mesh keepalive is a timer, and a
        // suspended CPU cannot run one, so without the lock the peer would see this device drop off
        // within one keepalive window (the reason the lock existed at all). Collected separately from
        // transfers because a peer can arrive or leave with no transfer change at all.
        appScope.launch {
            networkImpl.activeSessions.collect {
                updatePowerLocksState()
            }
        }
        chatRepo = chatImpl
        if (groupSwarmEnabled) {
            attachSwarm()
        }
        // ADR-216: a 1:1 file for a peer with no direct path goes sealed through the hub. The engine's state lives in
        // no-backup app storage (excluded from Auto Backup); finished files land beside every other received file.
        val hubFileTransfers = HubFileTransfers(hub.files, DiskHubFileStorage(File(appContext.noBackupFilesDir, "hub-files").path))
        hubFileTransfersRef = hubFileTransfers
        hubFileBindingRef = HubFileBinding(
            scope = appScope,
            dao = db.hubFileDao(),
            transfers = hubFileTransfers,
            api = hub.files,
            transferRepository = transferImpl,
            hubUrl = { enterpriseTrustStore.credentials.value?.hubUrl },
            fileRoute = chatImpl::hubFileRoute,
            groupFileRoute = chatImpl::hubGroupFileRoute,
            registerGroupFile = chatImpl::registerHubGroupFile,
            queueTicket = chatImpl::queueHubFile,
            outgoingEnded = chatImpl::hubFileEnded,
            outgoingRetried = chatImpl::hubFileRetried,
            // ADR-252: same opener as the direct path, with the positional half where the host can
            // provide it (the hub engine only ever calls `open`, so behaviour is unchanged there).
            openSource = object : FileSourceOpener {
                override fun open(fileUri: String): Source = openSource(fileUri, appContext).source()

                override fun openAt(fileUri: String, byteOffset: Long): Source? {
                    if (fileUri == TEST_PAYLOAD_URI) return null
                    return openSeekableSource(fileUri, appContext, byteOffset)
                }
            },
            receivedDirectory = { receivedDir.path },
            isDirectlyReachable = { peerId ->
                networkImpl.activeSessions.value.containsKey(FlashDeviceId(peerId)) ||
                    engine.discoveredEndpoints.value.any { it.deviceId.value == peerId }
            },
            peerName = peerNames::nameOf,
            autoDownload = ::mayAutoDownload,
            continuityCoordinator = transferRouteCoordinator,
            continuityPort = routeContinuityPort,
            localDeviceId = { identity.deviceId.value },
        ).also { it.start() }
        // ADR-217: deleting a file's message for everyone (or while it still uploads) stops the hub upload too.
        chatImpl.onHubFileMessageDeleted = { transferId -> appScope.launch { hubFileBindingRef?.cancelOutgoing(transferId) } }
        pairing = pairingCoordinator
        appScope.launch {
            pairingCoordinator.pairing.collect { model ->
                val ctx = appContextRef ?: return@collect
                if (model != null && model.phase == com.transfer.flash.ui.chat.FlashPairingPhase.RequestReceived && !FlashNotificationManager.appForeground) {
                    FlashNotificationManager.showPairingRequest(ctx, model.request.peerName, model.peerDeviceId)
                } else if (model == null || model.phase != com.transfer.flash.ui.chat.FlashPairingPhase.RequestReceived) {
                    FlashNotificationManager.clearPairingRequest(ctx)
                }
            }
        }
        this.calling = callCoordinator
        appScope.launch {
            hub.relay.callSignals.collect { signal ->
                callCoordinator.onInboundOffLanSignal(
                    com.transfer.flash.core.calling.InboundOffLanCallSignal(
                        signalId = signal.signalId,
                        callId = signal.callId,
                        fromPeerId = signal.from,
                        seq = signal.seq,
                        issuedAtMs = signal.issuedAt,
                        ttlMs = signal.ttlMs,
                        payloadText = signal.payload,
                        senderCapabilities = signal.capabilities.toSet(),
                    ),
                )
            }
        }
        // PTT voice session (ADR-032 Phase 1): all transport access is lazy lambdas over
        // holder fields, so construction order within this function does not matter.
        val ptt = PttSessionEngine(
            localId = { localDeviceId },
            localName = { localDeviceName },
            isTrustedPeer = { peerId -> trustStore.isTrusted(peerId) },
            snapshotMembers = {
                val selfId = localDeviceId
                val trusted = pairing?.trustedPeers?.value?.mapTo(HashSet()) { it.id }
                    ?: emptySet()
                network?.activeSessions?.value?.keys?.mapNotNull { deviceId ->
                    deviceId.value.takeIf { it != selfId && it in trusted }
                } ?: emptyList()
            },
            sendControl = { peerId, text ->
                val session = network?.activeSessions?.value?.get(FlashDeviceId(peerId)) as? WsSession
                if (session != null) {
                    runCatching { session.connection.sendText(text) }
                        .onFailure { Log.w(TAG_WS, "PTT control send failed peer=$peerId", it) }
                        .getOrDefault(false)
                } else {
                    Log.w(TAG_WS, "PTT control dropped: no session for $peerId")
                    false
                }
            },
            // Blocking socket write by contract: the engine calls this only from its
            // sender loop on Dispatchers.IO, never from the capture thread or main.
            sendAudio = { peerId, bytes ->
                val session = network?.activeSessions?.value?.get(FlashDeviceId(peerId)) as? WsSession
                if (session == null) {
                    Log.w(TAG_WS, "PTT audio dropped: no session for $peerId")
                } else {
                    runCatching { session.connection.sendBinary(bytes) }
                        .onFailure { Log.w(TAG_WS, "PTT audio send failed peer=$peerId", it) }
                }
            },
            hasMicPermission = ::hasMicPermission,
            isCallActive = { callActive },
            audioRateHz = { if (performanceMode == FlashPerformanceMode.LOW) 8000 else 16000 },
        )
        pttEngine = ptt
        // Surface session notices in logs as well as the Phase 3 overlay toast collector.
        appScope.launch { ptt.notices.collect { Log.i(TAG_WS, "PTT notice: $it") } }
        // Inbound ping decode/dedup/fan-out lives in the module now; this host only decides how an
        // accepted ping surfaces. Foreground stays log-only (the Phase 3 overlay owns the screen
        // then), backgrounded posts the tap-to-talk notification, exactly as before.
        appScope.launch {
            ptt.pings.collect { ping ->
                val ctx = appContextRef
                if (ctx != null && !FlashNotificationManager.appForeground) {
                    FlashNotificationManager.showPttPing(ctx, ping.senderName)
                }
                Log.i(TAG_WS, "PTT ping from '${ping.senderName}' id=${ping.fromDeviceId} eventId=${ping.eventId}")
            }
        }
        // Phase 2: session lifetime drives the foreground service (live notification +
        // process priority). START_NOT_STICKY there: session truth lives in the engine.
        appScope.launch {
            ptt.state.collect { sessionState ->
                val ctx = appContextRef ?: return@collect
                if (sessionState is PttFloorState.Idle) {
                    PttSessionService.stop(ctx)
                } else {
                    FlashNotificationManager.clearPttPing(ctx)
                    FlashNotificationManager.clearPttTapToTalk(ctx)
                    PttSessionService.start(ctx)
                }
                updatePowerLocksState()
            }
        }
        transferRef = transferImpl
        router.transfer = transferImpl
        router.onAttachmentStarted = { pid, transferId, fileName, totalBytes ->
            chatImpl.onInboundAttachment(
                peerDeviceId = pid,
                transferId = transferId,
                fileName = fileName,
                mimeType = guessMimeType(fileName),
                sizeBytes = totalBytes,
            )
        }
        // #20 / J-02: the receiver done-set was warmed (and awaited) right after the repository was built.
        dataServer = dcServer

        // Proactively hold a full-duplex session with every discovered peer, dialing from both ends so
        // whichever side's discovery resolves first gets the session up; all traffic then rides that
        // one session and the loser's dial costs nothing. Glare is resolved by
        // WsFlashNetwork.registerSession. Which peers to dial, and when, is ConnectionPlanner's
        // decision (PC2, ADR-045): the same planner the engine and the desktop use.
        //
        // This used to be justified by "the SoftAP/gateway device cannot open a TCP connection to a
        // client station". That is not an Android or Linux rule — the host is the gateway and has a
        // directly connected route. Host-to-client dials failed because WsTransferClient bound them to
        // the first Wi-Fi network CM listed, which a tethered client is never on-link for
        // (ERROR-035, fixed in Ipv4Routing). Dialing both ways is still correct; the reason changed.
        //
        // Sweeps run on discovery edges as well as every 5 s. Pairing needs a live session, and
        // `beginPair` waits only 3 s for the peer's hello (`FINGERPRINT_WAIT_MS`). A poll-only loop
        // lost that race to a user who tapped Pair as soon as the row appeared (measured on the
        // desktop on 2026-09-14; the phone is the other half of the same two-sided failure).
        //
        // Voice-call quiet: while a call owns the audio the radio belongs to Opus/RTP, so no dial
        // bursts. The loop keeps running, so dialing resumes on its normal cadence when the call ends.
        localDeviceId = identity.deviceId.value
        // DR1 (ADR-047): the addresses paired peers were last authenticated at, kept in the
        // encrypted DB so a network that filters multicast does not strand a peer after a restart.
        // A hint source for the planner only, like a presence tip; it never changes Online/Offline.
        val remembered = RememberedRoutes(
            scope = appScope,
            store = RoomRememberedEndpointStore(db.rememberedEndpointDao()),
            isPaired = { id -> trustStore.isTrusted(FlashDeviceId(id)) || (enterpriseTrustStore.isEnrolled && orgPeerResolverRef?.isKnownColleague(id) == true) },
            wallClockMs = System::currentTimeMillis,
            hasLiveSession = networkImpl::hasLiveSession,
            log = { Log.i(TAG_WS, it) },
        )
        rememberedRoutes = remembered
        networkImpl.routeObserver = remembered
        rememberedJob = remembered.start()

        // DR3 (ADR-047): when discovery finds nothing on a network with paired peers, probe the local
        // /24 for the peer port and hand the answers to the planner as dial hints, exactly like a
        // gateway probe. Manual from Nearby, automatic only in STANDARD/BOOST outside a call.
        val sweep = SweepController(
            scope = appScope,
            subnets = {
                appContextRef?.let { context ->
                    com.transfer.flash.core.network.util.LocalNetworkAddresses(context).ipv4Subnets()
                }.orEmpty()
            },
            probe = TcpHostProbe(appContext),
            port = com.transfer.flash.core.network.ws.WsTransferServer.PREFERRED_PORT,
            situation = {
                SweepSituation(
                    pairedPeers = trustStore.getTrustedPeers().size,
                    liveSessions = networkImpl.activeSessions.value.size,
                    discoveredPeers = engine.discoveredEndpoints.value.size,
                    connectionAllowsAuto = connectionPolicy().strategy != ConnectionStrategy.ECO && !callActive,
                )
            },
            log = { Log.i(TAG_WS, it) },
            isUltraLow = { performanceMode == FlashPerformanceMode.ULTRA_LOW },
        )

        val connector = AutoConnector(
            scope = appScope,
            planner = ConnectionPlanner(localDeviceId = identity.deviceId.value),
            links = object : ConnectionPlanner.Links {
                override fun hasLiveSession(deviceId: String) = networkImpl.hasLiveSession(deviceId)
                override fun isReconnectInFlight(deviceId: String) = networkImpl.isReconnectInFlight(deviceId)
                override fun hasSessionAtHost(host: String) = networkImpl.hasSessionAtHost(host)
            },
            sightings = {
                val all = engine.discoveredEndpoints.value.map { ep ->
                    ConnectionPlanner.Sighting(ep.deviceId.value, ep.hostAddress, ep.port, ep.friendlyName)
                } + presence.tipSightings() + remembered.sightings()
                all.filterNot { trustStore.isRevoked(FlashDeviceId(it.deviceId)) }
            },
            // A presence tip (PC4) or a remembered route (DR1) is dialed with its device named, so
            // the TLS handshake checks that device's pin and a forged or stale address fails before
            // any frame. Both exist only for pinned peers, so trust-on-first-use is never reached
            // from them. A tip outranks a route: it is fresher.
            dial = { d ->
                val tip = presence.tipFor(d.peerDeviceId, d.host, d.port)
                val route = if (tip == null) remembered.routeFor(d.peerDeviceId, d.host, d.port) else null
                when {
                    tip != null -> networkImpl.connectManual(d.host, d.port, tip.deviceId)
                        .also { presence.onTipResult(tip, it is FlashResult.Success) }
                    route != null -> networkImpl.connectManual(d.host, d.port, route.deviceId)
                        .also { if (it !is FlashResult.Success) remembered.onDialFailed(route) }
                    // SEC-D10-01: an unnamed automatic dial (gateway probe, subnet sweep) never writes a first-use pin.
                    else -> networkImpl.connectManual(d.host, d.port, null, recordFirstUse = false)
                }
            },
            // Hotspot host auto-probe: tethered clients cannot discover the host via NSD because
            // Android SoftAP drops multicast mDNS packets. Probe default IPv4 gateways on active LAN
            // networks.
            gatewayHosts = {
                appContextRef?.let { context ->
                    com.transfer.flash.core.network.util.LocalNetworkAddresses(context).ipv4Gateways()
                }.orEmpty()
            },
            // DR3: hosts that answered the subnet sweep; each is dialed once (no device named, like a
            // gateway probe, so the pin is bound after HELLO) and then forgotten.
            sweepHosts = sweep::hostsToDial,
            sweepHitDialed = sweep::hitDialed,
            quiet = { callActive },
            // PC5: ECO dials only the peers it wants; null (STANDARD, BOOST) dials everyone.
            allowed = { modes.dialFilter.value },
            log = { Log.i(TAG_WS, it) },
        )
        autoConnector = connector
        autoConnectJob = connector.start(
            edges = merge(engine.discoveredEndpoints, presence.tips, modes.dialFilter, remembered.changes, sweep.hitsChanged),
        )
        sweepController = sweep
        // OPT-O01-04: defer automatic subnet sweep fallback during cold start (30s) so probe flood
        // does not contend with initial rendering, UI thread queries, and local mDNS discovery.
        sweepJob = appScope.launch {
            delay(INITIAL_SWEEP_START_DELAY_MS)
            if (isActive) {
                sweep.start()
            }
        }
        sweepStateJob = appScope.launch { sweep.state.collect { _sweepState.value = it } }
        presenceJob = presence.start(
            edges = merge(networkImpl.activeSessions, engine.discoveredEndpoints, engine.discoveryMode, _discoveryMode),
        )
        modeJob = modes.start(
            edges = merge(
                _discoveryMode,
                networkImpl.activeSessions,
                engine.discoveredEndpoints,
                _nearbyVisible,
                chatImpl.conversationState.map { it.header.isGroup to it.members.map { m -> m.id } }.distinctUntilChanged(),
            ),
        )

        // C7 ringing: the engine — not the UI, not FlashCallService — drives the ringer and the
        // call notification, because an invite that arrives with the app closed still has to ring.
        // Ownership here also means the ring survives a refused foreground-service promotion: the
        // ringtone is a plain MediaPlayer on the ring stream and needs no FGS at all.
        //
        // `collect`, not `collectLatest`: onCallState is a cheap synchronized state machine and
        // dropping an intermediate emission could drop the very edge that stops the ring.
        // FlashCallService.start is called on the ringing edges only; the service stops itself when
        // activeCall goes null, and it de-duplicates repeated starts internally.
        callRinger = FlashCallRinger(appContext)
        callRingJob = appScope.launch {
            var callServiceAsked = false
            callCoordinator.activeCall.collect { state ->
                // "Incoming calls" off (Settings, Notifications): the invite stays silent unless Flash is on screen.
                val alerts = state != null && callMayAlert(
                    state = state.state,
                    callsOn = FlashNotificationPrefs.isOn(appContext, FlashNotificationSetting.CALLS),
                    appOpen = FlashNotificationManager.appForeground,
                )
                callRinger?.onCallState(state.takeIf { alerts })
                val callOwnsAudio = state != null && state.state != FlashCallState.ENDED
                val starting = state?.state == FlashCallState.DIALING || state?.state == FlashCallState.RINGING
                // A call answered after a silent invite has no service yet, and needs one to keep the microphone.
                if (alerts && callOwnsAudio && (starting || !callServiceAsked)) FlashCallService.start(appContext)
                callServiceAsked = callOwnsAudio && (alerts || callServiceAsked)
                busyPeerIds = state?.busyPeerIds.orEmpty()
                setCallActive(callOwnsAudio, engine)
                updatePowerLocksState()
            }
        }

        // MainActivity.onStart owns foreground-service launch while the app is user-visible.
        // Starting it here after asynchronous engine setup can violate Android 12+ background-start rules.
        return composite!!
    }

    /**
     * Call/PTT audio-exclusion transitions, driven by the [CallCoordinator.activeCall] collector. On
     * the first non-ended call edge, live PTT is torn down and new capture is refused. Discovery
     * and transfer telemetry also enter call-quiet mode; on the null/ENDED edge all are restored.
     * Starting the quiet policy before ACTIVE is deliberate: outbound media setup and accepted
     * calls can acquire the mic during DIALING/CONNECTING, so waiting for ACTIVE admits a capture
     * race. The ECO→STANDARD switch wakes an in-flight idle gap immediately.
     *
     * `runCatching` guards the mode switch, never the flag: this runs inside the `collect` loop
     * that also drives the ringer, and a throwing transport must not kill that loop. The flag is
     * set first so the sweep gate holds even if the mode switch fails.
     */
    private suspend fun setCallActive(active: Boolean, engine: CompositeDiscovery) {
        if (active == callActive) return
        callActive = active
        updatePowerLocksState()
        // Mic exclusivity (ADR-032): a starting call tears any PTT session down; the press
        // path refuses while a call is active, so the floor can never fight the call for
        // the mic. Voice-message capture uses the same engine-owned gate in MainActivity.
        if (active) pttEngine?.onCallStarted()
        (transferRepo as? RealFlashTransferRepository)?.voiceCallActive = active
        val mode = callQuietMode(active, userDiscoveryMode)
        runCatching { engine.setMode(mode) }.onFailure { t ->
            Log.w(TAG_WS, "Call-quiet setMode(${mode.name}) failed: ${t.message}")
        }
    }

    /**
     * Screen-on / user-present re-arm, driven by the engine-scoped [screenReceiver].
     *
     * Screen-off + Doze can silently drop WebSocket sessions and stall mDNS reception even with
     * the engine's wake/Wi-Fi locks held. When the screen returns we (1) restart discovery
     * browsing so returning peers are re-found, and (2) force an immediate auto-connect sweep so
     * discovered/known peers are re-dialed at once rather than after the next periodic tick.
     *
     * It also retries a foreground-service promotion that was previously refused (ERROR-031 / D7).
     * That retry is best-effort by nature: a runtime-registered `ACTION_SCREEN_ON` is **not** one of
     * Android 12+'s foreground-service-start exemptions, so the attempt only succeeds when the app
     * holds another one — in practice the battery-optimisation exemption, which is why Settings now
     * surfaces it. `startAsForeground()` already swallows a refusal, so a failed retry costs nothing
     * and the flag stays armed for the next opportunity.
     *
     * Safe to call when the engine has not started (no-op).
     */
    fun onScreenOn() {
        composite?.setScreenActive(true)
        appContextRef?.let { FlashBackgroundService.retryPromotionIfRefused(it) }
        reArm("Screen-on")
    }

    /**
     * Called when the screen turns off (OPT-O13-05, OPT-O10-01).
     * If no transfer, call, or PTT session is active, downscales discovery to ECO.
     */
    fun onScreenOff() {
        val hasActiveTransfer = transferRepo?.activeTransfers?.value?.any {
            it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Transferring ||
                it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Verifying
        } == true
        val hasActiveCall = calling?.activeCall?.value?.let { it.state != FlashCallState.ENDED } == true
        val hasActivePtt = pttEngine?.state?.value?.let { it !is com.transfer.flash.core.ptt.floor.PttFloorState.Idle } == true

        if (!hasActiveTransfer && !hasActiveCall && !hasActivePtt) {
            Log.i(TAG_WS, "Screen-off and mesh idle: downscaling discovery to ECO (OPT-O10-01, OPT-O13-05)")
            composite?.setScreenActive(false)
        } else {
            Log.i(TAG_WS, "Screen-off with active workload (transfer=$hasActiveTransfer, call=$hasActiveCall, ptt=$hasActivePtt): retaining active discovery mode")
        }
    }

    /**
     * Manual re-arm behind the conversation's connection-banner Retry button.
     *
     * Same work as [onScreenOn]: the reasons a peer looks offline are identical whether the screen
     * just came back or the user got tired of waiting — a stalled browse, or a dropped session that
     * the backoff engine has not re-dialed yet. `FlashNetwork.retryConnection()` is not the entry
     * point here: the WS mesh implementation inherits its `false` default (only the legacy LAN stack
     * overrides it), so it would report "nothing to retry" for every peer.
     *
     * @return false when the engine has not booted yet, so the caller can tell the user that
     *   tapping again is pointless rather than silently doing nothing.
     */
    fun reconnectNow(): Boolean = reArm("Manual retry")

    /**
     * Shared body of [onScreenOn] / [reconnectNow]; [reason] only tags the log line.
     *
     * Uses restartDiscovery(), not startDiscovery(): the latter delegates to the transport's
     * idempotent startBrowsing(), which returns immediately while the transport still *believes*
     * it is browsing — precisely the state a Doze-stalled radio is in. That made this re-arm a
     * silent no-op exactly when it was needed. restartDiscovery() tears the browse down and
     * re-arms it, so the platform re-delivers every service still present.
     */
    private fun reArm(reason: String): Boolean {
        val engine = composite ?: return false
        val connector = autoConnector ?: return false
        appScope.launch {
            Log.i(TAG_DISCOVERY, "$reason: restarting discovery browsing and forcing auto-connect sweep")
            runCatching { engine.restartDiscovery() }
                .onFailure { Log.w(TAG_DISCOVERY, "$reason discovery restart failed", it) }
            rememberedRoutes?.resetBackoff()
            connector.sweepNow()
            presenceExchange?.refresh()
            modeController?.refresh()
            (chatRepo as? RealFlashChatRepository)?.onNetworkChanged()
        }
        return true
    }

    private suspend fun dialPeerHint(
        network: WsFlashNetwork,
        peerId: String,
        hint: String,
    ): Boolean {
        if (network.hasLiveSession(peerId)) return true
        // NET-01: hints come from invites other people wrote; dial only what the shared policy accepts, never a default port.
        val endpoint = com.transfer.flash.core.security.group.AddressHint.parse(hint) ?: return false
        val res = network.connectManual(endpoint.host, endpoint.port, peerId)
        return res is com.transfer.flash.core.common.result.FlashResult.Success || network.hasLiveSession(peerId)
    }

    /**
     * Restarts outbound transfers that this peer's previous disconnect failed (ERROR-035).
     *
     * Called on the session-up edge, which is the only moment a resume can succeed: `relaunchSend`
     * needs a live session to carry the re-offer, and the re-offer reproduces the original
     * `wireFileId`/`sourceUri` so the receiver treats it as a continuation and keeps the chunks it has
     * already verified. Nothing else in the app ever triggers that automatically.
     *
     * [SETTLE_BEFORE_RESUME_MS] exists because both ends dial and `WsFlashNetwork.registerSession`
     * closes the loser; a re-offer issued into the losing session fails and spends an attempt from a
     * budget meant for real network failures. Waiting past glare resolution and re-checking the
     * session costs a fraction of a second on a path that has already been down for seconds.
     */
    private suspend fun resumeRoamKilledSends(
        transfers: RealFlashTransferRepository,
        networkImpl: WsFlashNetwork,
        peerDeviceId: String,
    ) {
        delay(SETTLE_BEFORE_RESUME_MS)
        if (networkImpl.activeSessions.value[FlashDeviceId(peerDeviceId)] == null) {
            Log.d(TAG_TRANSFER, "Skipping auto-resume for $peerDeviceId: session did not survive glare")
            return
        }
        val snapshot = transfers.activeTransfers.value.filterNot { transfers.isExternalRow(it.id.value) }
        reconnectResume.retainOnly(snapshot.mapTo(HashSet(snapshot.size)) { it.id })
        val toResume = reconnectResume.onPeerSessionUp(peerDeviceId, snapshot)
        if (toResume.isEmpty()) return
        Log.i(TAG_TRANSFER, "Session up for $peerDeviceId: auto-resuming ${toResume.size} failed send(s)")
        toResume.forEach { transferId ->
            val result = runCatching { transfers.resumeTransfer(transferId) }
            val attempt = reconnectResume.attemptsFor(transferId)
            result
                .onSuccess { outcome ->
                    Log.i(
                        TAG_TRANSFER,
                        "Auto-resume attempt $attempt transferId=${transferId.value} " +
                            "ok=${outcome is FlashResult.Success}",
                    )
                }
                .onFailure { error ->
                    Log.w(TAG_TRANSFER, "Auto-resume attempt $attempt threw transferId=${transferId.value}", error)
                }
        }
    }

    /**
     * Resolves a send-side source stream. The dummy test URI intentionally streams generated
     * deterministic bytes (Dev Console 10MB benchmark); real content URIs must open cleanly —
     * failures THROW so a broken source can never silently transfer garbage.
     */
    private fun openSource(uriString: String, appContext: Context): InputStream {
        if (uriString == TEST_PAYLOAD_URI) {
            return DeterministicPayloadInputStream(TOTAL_TEST_BYTES)
        }
        require(uriString.startsWith("content://") || uriString.startsWith("file://")) {
            "Unsupported source descriptor: $uriString"
        }
        return appContext.contentResolver.openInputStream(android.net.Uri.parse(uriString))
            ?: throw IOException("Content resolver returned null stream for $uriString")
    }

    /**
     * True when [text] is a `FLASH_CALL …` calling-signaling frame. The recognition half of the
     * calling branch in [handleInboundText]; see [CALL_PREFIX] for why it is a prefix test.
     */
    private fun isCallFrameText(text: String): Boolean =
        FlashTextFraming.parseFields(text, CALL_PREFIX) != null

    private suspend fun handleInboundText(
        chatImpl: RealFlashChatRepository,
        transferImpl: RealFlashTransferRepository,
        pairing: PairingCoordinator,
        calling: FlashCalling,
        peerDeviceId: String,
        text: String,
        onUnreadableSecuredFrame: (String) -> Unit,
    ) {
        // Calling signaling first — the most latency-sensitive frame class, and the module owns its
        // decode: `onInboundText` returns true for every FLASH_CALL frame it consumed, false when
        // the text is not a call frame at all. The `CallFrameCodec.decode(text) != null` pre-check
        // that used to sit here decoded the same frame twice for nothing.
        //
        // Fail-closed like the other families below: a *recognized* call frame is never handed to
        // the chat, pairing or PTT handlers even when the module had nothing to do with it (a stale
        // call id, a group query with no live call).
        if (isCallFrameText(text)) {
            if (!calling.onInboundText(peerDeviceId, text)) {
                Log.w(TAG_WS, "Call frame dropped (nothing to route it to) peer=$peerDeviceId")
            }
            return
        }
        // Presence sharing (PC4): consumes every FLASH_PRES frame, valid or not.
        if (presenceExchange?.onInboundText(peerDeviceId, text) == true) return
        // Link control (PC5): consumes every FLASH_LINK frame, valid or not.
        if (modeController?.onInboundText(peerDeviceId, text) == true) return
        // PTT next (ADR-032): ping and session control share one entry point, and the module owns
        // decode, dedup, the fail-closed transport binding/trust check and the floor reduction. It
        // answers true for recognized-but-rejected frames too, so a PTT frame can never fall
        // through into the group/chat families below. The drop branch is `else` on purpose: an
        // engine that is running already parsed both prefixes, and this is the path every inbound
        // chat frame takes.
        val ptt = pttEngine
        if (ptt != null) {
            if (ptt.onInboundText(peerDeviceId, text)) return
        } else if (PttFrameCodec.decode(text) != null || PttSessionCodec.decode(text) != null) {
            Log.w(TAG_WS, "PTT frame dropped (engine not started)")
            return
        }
        // Group frames next: their prefixes (FLASH_GROUP/GMSG/GRCPT/GREAD/GSYNC/GMEDIA) are
        // disjoint from the direct chat families below, and the repository enforces trust +
        // membership itself.
        GroupFrameCodec.decode(text)?.let { frame ->
            Log.i(TAG_WS, "Inbound group frame ${frame.javaClass.simpleName} from id=$peerDeviceId")
            chatImpl.onInboundGroupWireFrame(peerDeviceId, frame)
            return
        }
        if (FlashTextFraming.parseFields(text, PAIR_PREFIX) != null) {
            Log.i(TAG_WS, "Inbound pairing frame from id=$peerDeviceId")
            pairing.onInbound(peerDeviceId, text)
            return
        }
        val plainText = if (E2eFrameCodec.isSecuredFrame(text)) {
            val sessionKey = trustStoreRef?.getSessionKey(peerDeviceId)
            if (sessionKey != null) {
                E2eFrameCodec.decryptWireFrame(text, sessionKey) ?: run {
                    Log.w(TAG_CHAT, "Failed to decrypt FLASH_SEC frame from $peerDeviceId")
                    return
                }
            } else {
                Log.w(TAG_CHAT, "Received FLASH_SEC frame from $peerDeviceId with no stored session key; dropping")
                onUnreadableSecuredFrame(peerDeviceId)
                return
            }
        } else {
            // Audit S1b: the direct-chat family is ALWAYS encrypted by the sender once a session key
            // exists, so a plaintext one from a keyed peer is a downgrade — drop it.
            if (DirectChatFamily.matches(text) && trustStoreRef?.getSessionKey(peerDeviceId) != null) {
                Log.w(TAG_CHAT, "Dropped plaintext direct-chat frame from keyed peer $peerDeviceId (downgrade)")
                return
            }
            text
        }

        DirectMessageActionCodec.decode(plainText)?.let { frame ->
            chatImpl.onInboundWireFrame(frame, transportPeerId = peerDeviceId)
            return
        }
        // Direct-chat text family through the shared codec (slice 3). Invalid-but-recognized
        // frames drop, exactly as before — they must not fall through into the transfer family
        // below. transportPeerId is passed for ALL five families: the codec decodes the direct-chat
        // family only (group frames travel a separate path), so for legit traffic the frame author
        // IS the transport peer — and PR #11's fail-closed spoof guards (`transportPeerId != null`
        // checks) only fire when it is non-null. Passing null here would silently neutralize them.
        when (val decoded = ChatTextFrameCodec.decode(plainText, System.currentTimeMillis(), peerDeviceId)) {
            is ChatTextFrameCodec.DecodeResult.Frame -> {
                val frame = decoded.frame
                chatImpl.onInboundWireFrame(
                    frame,
                    transportPeerId = peerDeviceId,
                )
                return
            }
            ChatTextFrameCodec.DecodeResult.RecognizedButInvalid -> return
            null -> Unit
        }
        val xferFields = FlashTextFraming.parseFields(text, XFER_PREFIX)
        if (xferFields != null) {
            val action = xferFields["action"] ?: return
            val transferId = xferFields["transferId"] ?: return
            transferImpl.onRemoteTransferControl(transferId, action, xferFields["reason"])
            return
        }
        Log.w(TAG_CHAT, "Received unrecognized text frame (${text.length} chars)")
    }

    private fun handleInboundBinary(
        transferImpl: RealFlashTransferRepository,
        receivePipeline: ReceivePipeline,
        openHandles: ConcurrentHashMap<String, RandomAccessSinkHandle>,
        incomingMeta: ConcurrentHashMap<String, ChunkFrame.FileStart>,
        receivedPaths: ConcurrentHashMap<String, String>,
        incomingByPeer: ConcurrentHashMap<String, MutableSet<String>>,
        peerLabel: String,
        peerDeviceId: String?,
        data: ByteArray,
        reply: (ByteArray) -> Boolean,
        /**
         * Invoked once per inbound transfer when its file header arrives, so the chat layer can
         * mint an inbound attachment bubble (#1). Null for the data-channel router path, which has
         * no chat repo reference; the WS session collector supplies it.
         */
        onAttachmentStarted: ((peerDeviceId: String, transferId: String, fileName: String, totalBytes: Long) -> Unit)? = null,
    ) {
        Log.d(TAG_TRANSFER, "Received binary frame: ${data.size} bytes from $peerLabel")
        // PTT voice audio first (ADR-032): PTT1 magic is disjoint from the transfer pipeline's
        // FLSH, so this pre-check costs one 4-byte compare — and it returns unconditionally, so
        // PTT audio can never reach the transfer parser even with no engine started.
        if (PttAudioFrame.isPttAudio(data)) {
            pttEngine?.onInboundBinary(peerDeviceId, data)
            return
        }

        val sessionKey = peerDeviceId?.let { trustStoreRef?.getSessionKey(FlashDeviceId(it)) }
        val frameData = if (SecureBinaryFrameCodec.isSecureFrame(data)) {
            if (sessionKey == null) {
                Log.w(TAG_TRANSFER, "Received encrypted binary frame from $peerDeviceId but no session key exists")
                return
            }
            val decrypted = SecureBinaryFrameCodec.decryptOrNull(data, sessionKey)
            if (decrypted == null) {
                Log.w(TAG_TRANSFER, "Failed to decrypt binary frame from $peerDeviceId (tampered or wrong key)")
                return
            }
            decrypted
        } else {
            data
        }

        val secureReply: (ByteArray) -> Boolean = { replyBytes ->
            val toSend = if (sessionKey != null) {
                SecureBinaryFrameCodec.encrypt(replyBytes, sessionKey)
            } else {
                replyBytes
            }
            reply(toSend)
        }

        if (magicRouter.dispatch(peerDeviceId, frameData, secureReply)) {
            return
        }

        // 1. First route to active senders (ACKs or COMPLETE from receiver)
        val consumedBySender = try {
            transferImpl.onInboundFrame(frameData)
        } catch (t: Throwable) {
            Log.w(TAG_TRANSFER, "Failed to route inbound frame to sender: ${t.message}")
            false
        }
        if (consumedBySender) {
            Log.d(TAG_TRANSFER, "Inbound binary frame consumed by sender dispatcher")
            return
        }

        // 2. If not consumed by a sender, route to receiver pipeline
        val events = try {
            receivePipeline.onFrame(frameData)
        } catch (e: Throwable) {
            Log.w(TAG_TRANSFER, "Failed to process inbound binary frame: ${e.message}")
            return
        }
        for (event in events) {
            when (event) {
                is ReceiveEvent.SessionStarted -> {
                    val frame = event.frame
                    // Offer-arrival line: without it an inbound offer is invisible in logcat until
                    // the user accepts/declines, which reads as "nothing arrives". (Desktop got the
                    // same line; 2026-09-16 phone→desktop image/video failure investigation.)
                    Log.i(TAG_TRANSFER, "Inbound file offer tid=${frame.transferId} name='${frame.fileName}' bytes=${frame.totalBytes} from peer=$peerDeviceId")
                    incomingMeta[frame.transferId] = frame
                    // Register under the peer so a transport drop can fail this transfer (#4).
                    peerDeviceId?.let { pid ->
                        incomingByPeer.getOrPut(pid) {
                            java.util.Collections.newSetFromMap(ConcurrentHashMap())
                        }.add(frame.transferId)
                    }
                    // If this transfer was already completed locally, reply COMPLETE immediately so the sender
                    // stops re-offering, and do not redownload or overwrite the local file.
                    val existing = transferImpl.activeTransfers.value.firstOrNull { it.id.value == frame.transferId }
                    val existingPath = receivedPaths[frame.transferId] ?: existing?.localPath
                    val alreadyCompleted = (existing != null && existing.state == com.transfer.flash.core.transfer.model.FlashTransferState.Completed) ||
                        (existingPath != null && File(existingPath).exists() && File(existingPath).length() == frame.totalBytes)

                    if (alreadyCompleted) {
                        Log.i(TAG_TRANSFER, "Transfer '${frame.fileName}' transferId=${frame.transferId} already completed locally — replying COMPLETE")
                        secureReply(ChunkFrame.serialize(ChunkFrame.Complete(frame.transferId, frame.fileId, verified = true)))
                        peerDeviceId?.let { pid ->
                            sendXferControl?.invoke(pid, RealFlashTransferRepository.ACTION_RESUME, frame.transferId)
                        }
                        continue
                    }

                    // A re-offer of a transfer this device already accepted is a RETRY, not a new
                    // offer: the previous attempt's session was torn down with the transport (see
                    // cleanupInbound), so the sender's relaunch arrives as a fresh FILE_START and
                    // parks on the #5 acceptance gate with a deferred sink — every chunk dropped,
                    // no ACKs, the row frozen. The user already said yes, so resolve the sink
                    // immediately instead of prompting a second time. (Cancelled is excluded by
                    // isResumableInboundRetry: a declined offer is never auto-accepted.)
                    if (transferImpl.isResumableInboundRetry(frame.transferId)) {
                        val opened = receivePipeline.acceptSession(frame.transferId)
                        transferImpl.onIncomingStarted(
                            transferId = frame.transferId,
                            fileId = frame.fileId,
                            fileName = frame.fileName,
                            totalBytes = frame.totalBytes,
                            peerName = peerLabel,
                            peerDeviceId = peerDeviceId,
                            localPath = receivedPaths[frame.transferId],
                        )
                        // Release the sender if it parked on requireReceiverAcceptance during relaunch
                        peerDeviceId?.let { pid ->
                            sendXferControl?.invoke(pid, RealFlashTransferRepository.ACTION_RESUME, frame.transferId)
                        }
                        Log.i(TAG_TRANSFER, "Re-offer of accepted transfer '${frame.fileName}' from $peerLabel — resuming (sinkResolved=$opened)")
                        continue
                    }
                    // #5: surface as a pending OFFER (Offered state, no sink/file, no chat bubble
                    // yet). Acceptance (incomingControl ACTION_ACCEPT) resolves the sink, flips it
                    // Transferring, mints the attachment bubble, and RESUMEs the parked sender.
                    transferImpl.onIncomingOffered(
                        transferId = frame.transferId,
                        fileId = frame.fileId,
                        fileName = frame.fileName,
                        totalBytes = frame.totalBytes,
                        peerName = peerLabel,
                        peerDeviceId = peerDeviceId,
                    )
                    // Mint the inbound attachment bubble in chat immediately so the receiver sees
                    // the offer card with Accept/Decline options right away.
                    peerDeviceId?.let { pid ->
                        onAttachmentStarted?.invoke(pid, frame.transferId, frame.fileName, frame.totalBytes)
                    }
                    // Bug 3: auto-download hook. AppEngine sets onIncomingOffer to accept the offer
                    // only when the file's MIME category is enabled in settings (voice/image default
                    // on; video/file default off). When null or policy says no, it stays Offered.
                    onIncomingOffer?.invoke(frame.transferId, peerDeviceId)
                    Log.i(TAG_TRANSFER, "Offered '${frame.fileName}' (${frame.totalBytes} bytes, ${frame.totalChunks} chunks) from $peerLabel — awaiting accept")
                }
                is ReceiveEvent.AckBatchReady -> {
                    Log.d(TAG_TRANSFER, "Receiver emitting ACK batch with ${event.frame.indexes.size} indexes")
                    // #20: persist the confirmed indexes so a post-restart resume skips them.
                    transferImpl.onIncomingChunkConfirmed(event.frame.transferId, event.frame.indexes)
                    updateIncomingProgress(transferImpl, receivePipeline, incomingMeta, event.frame.transferId)
                    secureReply(ChunkFrame.serialize(event.frame))
                }
                is ReceiveEvent.Completed -> {
                    val transferId = event.frame.transferId
                    val handle = openHandles.remove(transferId)
                    // A sink that throws on flush/close (revoked folder, full disk, card removed) used to escape this
                    // function and end the session's binary intake: the file was complete, the row stayed "Downloading"
                    // at 100% for ever and the sender never got its COMPLETE. Both calls are attempted, the failure is
                    // remembered, and only a whole-file digest match of what is on disk may keep the transfer alive
                    // (the same rule the shared router applies on desktop).
                    var sinkFailure: Throwable? = null
                    try {
                        handle?.flush()
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        sinkFailure = t
                        Log.w(TAG_TRANSFER, "Sink flush failed transferId=$transferId: ${t.message}")
                    }
                    try {
                        handle?.close()
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        if (sinkFailure == null) sinkFailure = t
                        Log.w(TAG_TRANSFER, "Sink close failed transferId=$transferId: ${t.message}")
                    }
                    incomingByPeer.values.forEach { it.remove(transferId) }
                    val path = receivedPaths.remove(transferId)
                    val expectedHex = incomingMeta.remove(transferId)?.fileSha256Hex
                    val chunksVerified = if (sinkFailure != null) {
                        com.transfer.flash.core.transfer.chunked.WholeFileVerifier.check(path, expectedHex) == WholeFileCheck.MATCH &&
                            event.frame.verified
                    } else {
                        event.frame.verified
                    }
                    // #19: whole-file digest recheck against the manifest hash, layered on the
                    // pipeline's per-chunk verify-before-write. Chunk hashes already guarantee each
                    // piece's integrity; this catches assembly/offset faults or manifest/content
                    // divergence before the file is surfaced as trusted.
                    // ADR-068: the shared completion path hashes the file; a mismatch fails the transfer, deletes
                    // the file and forgets the confirmed chunks, so the session goes too and the sender is told.
                    val wholeFile = transferImpl.onIncomingFileAssembled(transferId, path, expectedHex, chunksVerified)
                    if (wholeFile == WholeFileCheck.ABANDONED) return
                    val completeReply = if (wholeFile == WholeFileCheck.MISMATCH || wholeFile == WholeFileCheck.PLACEMENT_FAILED) {
                        receivePipeline.cancelSession(transferId)
                        ChunkFrame.Complete(transferId, event.frame.fileId, verified = false)
                    } else {
                        event.frame
                    }
                    Log.i(TAG_TRANSFER, "Receiver completed transferId=$transferId chunkVerified=${event.frame.verified} wholeFile=$wholeFile")
                    secureReply(ChunkFrame.serialize(completeReply))
                }
                is ReceiveEvent.Rejected -> {
                    // Late ACK/COMPLETE arriving after our own dispatcher resolved is benign
                    // noise on a symmetric mesh — debug level; everything else warns.
                    if (event.reason == com.transfer.flash.core.transfer.chunked.RejectReason.UNEXPECTED_DIRECTION) {
                        Log.d(TAG_TRANSFER, "Late/unmatched frame ignored: reason=UNEXPECTED_DIRECTION transferId=${event.transferId}")
                    } else {
                        Log.w(TAG_TRANSFER, "Receiver rejected chunk frame: reason=${event.reason} transferId=${event.transferId} index=${event.index}")
                    }
                    // C-11: an offer this device cannot take is told to the sender, not left to time out.
                    val refusal = when (event.reason) {
                        com.transfer.flash.core.transfer.chunked.RejectReason.SESSION_FULL -> TransferFailureText.REFUSE_SESSION_FULL
                        com.transfer.flash.core.transfer.chunked.RejectReason.INVALID_FILE_START -> TransferFailureText.REFUSE_INVALID_FILE_START
                        else -> null
                    }
                    val refusedId = event.transferId
                    if (refusal != null && refusedId != null && peerDeviceId != null) {
                        sendXferRefuseControl?.invoke(peerDeviceId, refusedId, refusal)
                    }
                }
            }
        }
    }

    /**
     * Transport-agnostic inbound ChunkFrame routing used by BOTH the WebSocket session collector
     * and the dedicated data-channel server (real multistream).
     */
    class DataChannelRouter internal constructor(
        private val receivePipeline: ReceivePipeline,
        private val openHandles: ConcurrentHashMap<String, RandomAccessSinkHandle>,
        private val incomingMeta: ConcurrentHashMap<String, ChunkFrame.FileStart>,
        private val receivedPaths: ConcurrentHashMap<String, String>,
        private val incomingByPeer: ConcurrentHashMap<String, MutableSet<String>>,
    ) {
        /** Late-bound because the repo is constructed after this router in ensureStarted. */
        @Volatile
        var transfer: RealFlashTransferRepository? = null

        @Volatile
        var onAttachmentStarted: ((peerDeviceId: String, transferId: String, fileName: String, totalBytes: Long) -> Unit)? = null

        fun onBytes(peerLabel: String, peerDeviceId: String?, bytes: ByteArray, reply: (ByteArray) -> Boolean) {
            val impl = transfer ?: return
            handleInboundBinary(
                transferImpl = impl,
                receivePipeline = receivePipeline,
                openHandles = openHandles,
                incomingMeta = incomingMeta,
                receivedPaths = receivedPaths,
                incomingByPeer = incomingByPeer,
                peerLabel = peerLabel,
                peerDeviceId = peerDeviceId,
                data = bytes,
                reply = reply,
                onAttachmentStarted = onAttachmentStarted,
            )
        }
    }

    /** Recomputes verified bytes for an inbound transfer from the pipeline's done-set. */
    private fun updateIncomingProgress(
        transferImpl: RealFlashTransferRepository,
        receivePipeline: ReceivePipeline,
        incomingMeta: ConcurrentHashMap<String, ChunkFrame.FileStart>,
        transferId: String,
    ) {
        val start = incomingMeta[transferId] ?: return
        val done = receivePipeline.doneIndexes(transferId) ?: return
        var bytes = 0L
        for (index in done) {
            bytes += minOf(start.chunkSize.toLong(), start.totalBytes - index.toLong() * start.chunkSize)
        }
        transferImpl.onIncomingProgress(transferId, bytes)
    }

    /**
     * The single app-owned root used by the receive pipeline and the Settings storage surface.
     * Keeping path construction here prevents the host scanner/deleter from drifting to a guessed
     * directory. Callers may inspect or clear only descendants of this returned root.
     */
    /**
     * J-05 (review 2026-12-17): app-specific external storage, or the internal files directory when it is unavailable
     * (unmounted or removed shared storage). Both are FileProvider roots (`file_paths.xml`); before, a null external dir gave
     * a relative path, the sink could not be created and every receive failed.
     */
    fun receivedFilesRoot(context: Context): File {
        val app = context.applicationContext
        return app.getExternalFilesDir(null)?.let { File(it, RECEIVED_FILES_DIRECTORY) }
            ?: File(app.filesDir, RECEIVED_FILES_DIRECTORY)
    }

    // The shared sanitizer (SEC-D04-01): this file used to carry an older private copy without the bidi/zero-width,
    // Unicode-aware length and reserved-name rules, so Android accepted names the desktop refused.
    /** Strips anything that could escape the intended directory (path-traversal guard, AGENTS.md §19). */
    private fun sanitizePathComponent(raw: String): String = FlashPathSanitizer.sanitize(raw)

    /** A relative path from a folder transfer, sanitised per component, joined with this platform's separator. */
    private fun sanitizeRelativePath(raw: String): String = FlashPathSanitizer.sanitizeRelativePath(raw, File.separator)

    /**
     * Best-effort MIME from a file name extension, used to render an inbound attachment bubble as
     * an image/video/audio card vs. a generic file card (#1). Falls back to octet-stream.
     */
    private fun guessMimeType(fileName: String): String {
        // Locale.ROOT, not getDefault(): the extension is machine data matched against the
        // lowercase ASCII literals below. Turkish getDefault() folds 'I' to dotless 'ı', which
        // would silently break "TIFF"/"GIF"/"MIDI". Same fix as core/engine Flash.kt.
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heic", "heif" -> "image/heic"
            "bmp" -> "image/bmp"
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "3gp" -> "video/3gpp"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/aac"
            "ogg", "oga" -> "audio/ogg"
            "wav" -> "audio/wav"
            "opus" -> "audio/opus"
            "flac" -> "audio/flac"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    /**
     * Bounded lease representing an active claim on the CPU partial wake lock (OPT-O13-01).
     * The wake lock is released when all active claims and transfers/calls complete, or when [expiryMs] elapses.
     */
    public interface WakeLockLease : AutoCloseable {
        public val tag: String
        public val expiryMs: Long
        public fun release()
        override fun close() { release() }
    }

    private val activeWakeLockLeases = ConcurrentHashMap<String, Long>()
    @Volatile
    private var wakeLockRefreshJob: Job? = null

    val isWakeLockHeld: Boolean
        get() = wakeLock?.isHeld == true

    val activeWakeLockLeaseCount: Int
        get() = activeWakeLockLeases.size

    /**
     * Acquires a bounded, ref-counted CPU wake lock lease (OPT-O13-01).
     * The lease automatically expires after [timeoutMs] (capped at [WAKE_LOCK_TIMEOUT_MS]) if not closed earlier.
     */
    public fun acquireWakeLockLease(tag: String, timeoutMs: Long = 60_000L): WakeLockLease {
        val safeTimeout = timeoutMs.coerceIn(1_000L, WAKE_LOCK_TIMEOUT_MS)
        val expiry = System.currentTimeMillis() + safeTimeout
        activeWakeLockLeases[tag] = expiry
        updateCpuWakeLockState()
        return object : WakeLockLease {
            private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
            override val tag: String = tag
            override val expiryMs: Long = expiry
            override fun release() {
                if (closed.compareAndSet(false, true)) {
                    activeWakeLockLeases.remove(tag, expiry)
                    updateCpuWakeLockState()
                }
            }
        }
    }

    /**
     * Initializes the CPU power lock and the Wi-Fi power lock for the engine's lifetime.
     * Both locks are managed dynamically (OPT-O13-01):
     * - CPU wake lock is held with a bounded timeout only while active transfers, active calls,
     *   active PTT sessions, or explicit leases exist; idle standby allows AP suspend.
     * - Wi-Fi high-performance lock is held dynamically: released during idle mesh states
     *   to save battery and reduce radio contention, and acquired only during active file
     *   transfers or active calls (see [updateWifiLockState]).
     */
    private fun acquirePowerLocks(context: Context) {
        if (wakeLock == null) {
            wakeLock = runCatching {
                context.getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
                    .apply {
                        setReferenceCounted(false)
                    }
            }.onFailure { Log.w(TAG_WS, "Wake lock unavailable", it) }.getOrNull()
        }
        if (wifiLock == null) {
            val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = runCatching {
                context.getSystemService(WifiManager::class.java)
                    .createWifiLock(wifiMode, WIFI_LOCK_TAG)
                    .apply {
                        setReferenceCounted(false)
                    }
            }.onFailure { Log.w(TAG_WS, "Wi-Fi lock unavailable", it) }.getOrNull()
        }
        updatePowerLocksState()
        Log.i(TAG_WS, "Power locks initialized: wakeHeld=${wakeLock?.isHeld == true} wifiHeld=${wifiLock?.isHeld == true}")
    }

    /**
     * Evaluates active transfers, calls, PTT, and leases to dynamically acquire or release
     * both Wi-Fi high-perf lock and CPU wake lock (OPT-O13-01).
     */
    fun updatePowerLocksState() {
        updateWifiLockState()
        updateCpuWakeLockState()
        checkScreenOffDownscale()
    }

    private fun checkScreenOffDownscale() {
        val context = appContextRef ?: return
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (!pm.isInteractive) {
            onScreenOff()
        }
    }

    /**
     * Dynamically acquires or releases the CPU partial wake lock based on active work (OPT-O13-01).
     * Always acquires with a safety timeout ([WAKE_LOCK_TIMEOUT_MS]), never indefinitely.
     *
     * A **live session counts as work.** The old code held this lock for the engine's whole lifetime
     * "to ensure keepalive pings are scheduled", and dropping that for connected peers would have been
     * a silent regression rather than a battery win: a suspended CPU runs no timer, so the peer would
     * time this device out while it still believed it was online. The lock therefore follows the
     * session instead of the process — it is taken when the first peer connects, released when the
     * last one leaves, and (with OPT-O13-06) the service itself stops once nothing is left.
     */
    private fun updateCpuWakeLockState() {
        val now = System.currentTimeMillis()
        activeWakeLockLeases.entries.removeIf { it.value <= now }
        val hasActiveLease = activeWakeLockLeases.isNotEmpty()
        val hasActiveTransfer = transferRepo?.activeTransfers?.value?.any {
            it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Transferring ||
                it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Verifying
        } == true
        val hasActiveCall = calling?.activeCall?.value?.let { it.state != FlashCallState.ENDED } == true
        val hasActivePtt = pttEngine?.state?.value?.let { it !is com.transfer.flash.core.ptt.floor.PttFloorState.Idle } == true
        val hasConnectedPeers = network?.activeSessions?.value.isNullOrEmpty().not()
        val needsWakeLock = hasActiveTransfer || hasActiveCall || hasActivePtt || hasActiveLease || hasConnectedPeers

        synchronized(this) {
            val lock = wakeLock ?: return
            if (needsWakeLock) {
                if (!lock.isHeld) {
                    runCatching { lock.acquire(WAKE_LOCK_TIMEOUT_MS) }
                    Log.i(TAG_WS, "Acquired CPU wake lock (activeTransfer=$hasActiveTransfer, activeCall=$hasActiveCall, activePtt=$hasActivePtt, peers=$hasConnectedPeers, leases=${activeWakeLockLeases.size}, timeoutMs=$WAKE_LOCK_TIMEOUT_MS)")
                }
                if (wakeLockRefreshJob == null && appScope.isActive) {
                    wakeLockRefreshJob = appScope.launch {
                        while (isActive) {
                            delay(WAKE_LOCK_REFRESH_INTERVAL_MS)
                            updateCpuWakeLockState()
                        }
                    }
                }
            } else {
                wakeLockRefreshJob?.cancel()
                wakeLockRefreshJob = null
                if (lock.isHeld) {
                    runCatching { lock.release() }
                    Log.i(TAG_WS, "Released CPU wake lock (mesh idle — AP suspend allowed)")
                }
            }
        }
    }

    /**
     * Evaluates active transfers and active call states to dynamically acquire or release
     * the Wi-Fi high-perf lock. During idle mesh periods, releasing the lock allows the
     * 2.4 GHz radio (BelFone SCP810) to enter low-power beacon sleep and prevents battery drain.
     */
    private fun updateWifiLockState() {
        val hasActiveTransfer = transferRepo?.activeTransfers?.value?.any {
            it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Transferring ||
                it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Verifying
        } == true
        val hasActiveCall = calling?.activeCall?.value?.let { it.state != FlashCallState.ENDED } == true
        val needsHighPerf = hasActiveTransfer || hasActiveCall

        synchronized(this) {
            val lock = wifiLock ?: return
            if (needsHighPerf) {
                if (!lock.isHeld) {
                    runCatching { lock.acquire() }
                    Log.i(TAG_WS, "Acquired Wi-Fi high-perf lock (activeTransfer=$hasActiveTransfer, activeCall=$hasActiveCall)")
                }
            } else {
                if (lock.isHeld) {
                    runCatching { lock.release() }
                    Log.i(TAG_WS, "Released Wi-Fi high-perf lock (mesh idle)")
                }
            }
        }
    }

    /** Releases both power locks. Only [stopAll] calls this — a stopping service must not. */
    private fun releasePowerLocks() {
        wakeLockRefreshJob?.cancel()
        wakeLockRefreshJob = null
        activeWakeLockLeases.clear()
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
        wifiLock = null
    }

    /**
     * Registers the screen-on / user-present re-arm for the engine's lifetime. Idempotent: an
     * already-registered receiver is left alone, so a second [ensureStarted] (or a service restart)
     * cannot stack registrations. See [screenReceiver] for why this is not the service's job.
     */
    private fun registerScreenReceiver(context: Context) {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                        Log.i(TAG_WS, "Screen-on (${intent.action}) — re-arming discovery + auto-connect (OPT-O10-01)")
                        onScreenOn()
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        Log.i(TAG_WS, "Screen-off (${intent.action}) — checking active workloads before ECO downscale (OPT-O13-05, OPT-O10-01)")
                        onScreenOff()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        // NOT_EXPORTED: both actions are protected system broadcasts, and API 34+ requires an
        // explicit export flag for every runtime registration.
        runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }
            .onSuccess { screenReceiver = receiver }
            .onFailure { Log.w(TAG_WS, "Screen-on receiver registration failed", it) }
    }

    /** Counterpart of [registerScreenReceiver]; only [stopAll] calls it. */
    private fun unregisterScreenReceiver() {
        val receiver = screenReceiver ?: return
        screenReceiver = null
        runCatching { appContextRef?.unregisterReceiver(receiver) }
    }

    /**
     * Registers the hardware PTT receiver for the engine's lifetime. Idempotent, mirroring
     * [registerScreenReceiver]: a second [ensureStarted] cannot stack registrations.
     */
    private fun registerPttReceiver(context: Context) {
        if (pttReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == PTT_DOWN_ACTION) {
                    val now = System.currentTimeMillis()
                    if (now - lastPttDownMs < PTT_DEBOUNCE_MS) {
                        Log.d(TAG_WS, "PTT down debounced")
                        return
                    }
                    lastPttDownMs = now
                    val eng = pttEngine
                    val sessionState = eng?.state?.value
                    if (eng != null && sessionState != null && sessionState !is PttFloorState.Idle) {
                        // Toggle-off / busy-deny need no mic and no visibility: always direct,
                        // so stopping works from any state (background included).
                        eng.onPttButton()
                        Log.i(TAG_WS, "Hardware PTT down in session — toggle routed")
                        return
                    }
                    if (eng != null && FlashNotificationManager.appForeground && hasMicPermission()) {
                        // Foreground + permitted: direct start, capture is legal right now.
                        // The legacy ping stays the no-peers fallback (and the adb-test path).
                        when (eng.onPttButton()) {
                            PttPressOutcome.ACCEPTED ->
                                Log.i(TAG_WS, "Hardware PTT down — session press accepted")
                            PttPressOutcome.NO_PEERS -> {
                                Log.i(TAG_WS, "Hardware PTT down — no session peers, ping fallback")
                                eng.postNotice("No paired devices online")
                                broadcastPttPing(skipDebounce = true)
                            }
                            PttPressOutcome.NO_MIC ->
                                Log.w(TAG_WS, "Hardware PTT down — refused (mic permission); wire silent")
                            PttPressOutcome.CALL_ACTIVE ->
                                Log.w(TAG_WS, "Hardware PTT down — refused (call active); wire silent")
                            PttPressOutcome.VOICE_NOTE_ACTIVE ->
                                Log.w(TAG_WS, "Hardware PTT down — refused (voice note active); wire silent")
                        }
                        return
                    }
                    // Backgrounded, unpermitted, or pre-boot: surface the app — the shell
                    // completes the press (permission prompt included). Capture from here is
                    // illegal on API 34+ and silent on API 28+, so the session must never
                    // start on this path.
                    Log.i(TAG_WS, "Hardware PTT down — surfacing app for press completion")
                    context?.let { surfaceAppForPttPress(it) }
                        ?: Log.w(TAG_WS, "PTT press dropped: no context to surface app")
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(PTT_DOWN_ACTION)
        }
        // NOT_EXPORTED: the Zello hook is an implicit OEM broadcast; API 34+ requires an
        // explicit export flag for every runtime registration.
        runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }
            .onSuccess { pttReceiver = receiver }
            .onFailure { Log.w(TAG_WS, "PTT receiver registration failed", it) }
    }

    /** Counterpart of [registerPttReceiver]; only [stopAll] calls it. */
    private fun unregisterPttReceiver() {
        val receiver = pttReceiver ?: return
        pttReceiver = null
        runCatching { appContextRef?.unregisterReceiver(receiver) }
    }

    private fun hasMicPermission(): Boolean =
        appContextRef?.let {
            ContextCompat.checkSelfPermission(it, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        } == true

    /**
     * Surfaces the app after a press that could not start directly (Phase 3). The
     * activity launch is best-effort — a background start may be silently blocked
     * (API 29+) — so the tap-to-talk notification below is the guaranteed path: a
     * notification tap always foregrounds.
     */
    private fun surfaceAppForPttPress(context: Context) {
        val launch = Intent(context.applicationContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PttSessionEngine.EXTRA_PTT_PRESS, true)
        }
        runCatching { context.startActivity(launch) }
            .onFailure { Log.w(TAG_WS, "PTT surface-app launch failed", it) }
        FlashNotificationManager.showPttTapToTalk(context)
    }

    /**
     * Sends one PTT ping to every paired + online peer (v1: single press event) — the adb-test
     * path and the no-peers fallback of [registerPttReceiver].
     *
     * Safe to call from [BroadcastReceiver.onReceive] (main thread): debouncing is a volatile
     * timestamp check and the fan-out is dispatched to [appScope]. The frame itself is built by
     * `FlashPtt.sendPing()`, which is blocking by contract like the transport sink behind it — so
     * this wrapper exists to keep the encode/fan-out (and its trust filter) in one place, in the
     * module, while the press stays main-safe. Fire-and-forget: no outbox row, no retry.
     */
    fun broadcastPttPing(skipDebounce: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!skipDebounce && now - lastPttDownMs < PTT_DEBOUNCE_MS) {
            Log.d(TAG_WS, "PTT down debounced")
            return
        }
        lastPttDownMs = now
        appScope.launch {
            val sent = pttEngine?.sendPing() ?: false
            if (!sent) Log.i(TAG_WS, "PTT ping: no paired+online peers")
        }
    }

    /** Stops advertising/browsing, sessions, and releases the ephemeral port. Idempotent. */
    suspend fun stopAll() = lifecycleMutex.withLock {
        val currentEngine: CompositeDiscovery?
        val currentNetwork: WsFlashNetwork?
        val currentChat: FlashChatRepository?
        val currentTransfer: FlashTransferRepository?
        synchronized(this) {
            currentEngine = composite
            currentNetwork = network
            composite = null
            network = null
            _networkFlow.value = null
            currentTransfer = transferRepo
            transferRepo = null
            _transfersFlow.value = null
            currentChat = chatRepo
            chatRepo = null
            pairing = null
            trustStoreRef = null
            calling = null
        }
        runCatching { (currentChat as? AutoCloseable)?.close() }
        runCatching { (currentTransfer as? AutoCloseable)?.close() }
        binderJob?.cancel()
        binderJob = null
        autoConnectJob?.cancel()
        autoConnectJob = null
        presenceJob?.cancel()
        presenceJob = null
        presenceExchange = null
        rememberedJob?.cancel()
        rememberedJob = null
        rememberedRoutes = null
        sweepJob?.cancel()
        sweepJob = null
        sweepStateJob?.cancel()
        sweepStateJob = null
        sweepController = null
        _sweepState.value = SweepState.Idle
        modeJob?.cancel()
        modeJob = null
        modeController = null
        busyPeerIds = emptySet()
        // Silence the ring before the scope dies: appScope.cancel() below kills the collector, so
        // nothing would ever deliver the stopping edge, and a MediaPlayer nobody holds keeps looping.
        callRingJob?.cancel()
        callRingJob = null
        callRinger?.stop()
        callRinger = null
        autoConnector = null
        localDeviceId = null
        localDeviceName = null
        _localFriendlyName.value = null
        peerNamesRef = null
        FlashNotificationManager.peerNameResolver = null
        FlashNotificationManager.conversationDescriptorResolver = null
        FlashNotificationManager.localUserNameResolver = null
        sendXferControl = null
        sendXferRefuseControl = null
        onIncomingOffer = null
        dataServer?.stop()
        dataServer = null
        hubFileBindingRef?.detach()
        hubFileBindingRef = null
        // Closes the shared HTTP client and stops the relay (CLI-12).
        enterpriseHubRef?.shutdown()
        enterpriseHubRef = null
        orgOnboardingRef?.close()
        orgOnboardingRef = null
        enterpriseTrustStoreRef = null
        orgPeerResolverRef = null
        orgSnapshotCoordinatorRef?.stop()
        orgSnapshotCoordinatorRef = null
        currentEngine?.stopAll()
        currentNetwork?.stop()
        // #16: cancel every collector/session job launched on appScope (incoming/outgoing control,
        // activeSessions, per-session readers, auto-connect). ensureStarted recreates the scope.
        appScope.cancel()
        // Nothing left to keep awake, and nothing left to re-arm: this is the only place the
        // engine's power locks are dropped and its screen-on receiver is torn down.
        pttEngine?.shutdown()
        pttEngine = null
        detachSwarm()
        dbRef = null
        receivedDirRef = null
        cryptoRef = null
        identityRef = null
        appContextRef?.let { PttSessionService.stop(it) }
        unregisterScreenReceiver()
        unregisterPttReceiver()
        releasePowerLocks()
        appContextRef = null
    }

    const val TOTAL_TEST_BYTES: Long = 10L * 1024 * 1024


    /** Whether the cached hub ICE configuration offers a TURN relay (`turn:`/`turns:`). */
    private fun com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto?.toCallIceSnapshot(): HubCallIceSnapshot? =
        this?.let { cfg ->
            HubCallIceSnapshot(
                offLanCallingSupported = cfg.offLanCallingSupported,
                mediaPolicy = cfg.mediaPolicy,
                iceServers = cfg.iceServers
                    .filter { it.urls.isNotEmpty() }
                    .map { CallIceServerSpec(it.urls, it.username, it.credential) },
                ttlSeconds = cfg.ttlSeconds,
            )
        }

    private fun hasTurnRelay(cfg: com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto?): Boolean =
        cfg?.iceServers.orEmpty().any { server ->
            server.urls.any { url ->
                url.startsWith("turn:", ignoreCase = true) || url.startsWith("turns:", ignoreCase = true)
            }
        }

    private const val WAKE_LOCK_TAG = "flash:ws-mesh"
    private const val WIFI_LOCK_TAG = "flash:ws-mesh-wifi"
    private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1000L
    private const val WAKE_LOCK_REFRESH_INTERVAL_MS = 5 * 60 * 1000L
    private const val INITIAL_SWEEP_START_DELAY_MS = 30_000L
}

/**
 * Deterministic pseudo-random byte stream for transfer testing. Same seed => same bytes, so a
 * future end-to-end check can compare digests across devices without shipping a test file.
 */
class DeterministicPayloadInputStream(
    private val totalBytes: Long,
    private val seed: Long = 0x464C615348L,
) : InputStream() {

    private val rng = java.util.Random(seed)
    private val buffer = ByteArray(BUFFER_SIZE).also(rng::nextBytes)
    private var remaining: Long = totalBytes
    private var bufferPos: Int = BUFFER_SIZE

    override fun read(): Int {
        if (remaining <= 0) return -1
        if (bufferPos >= BUFFER_SIZE) {
            bufferPos = 0
        }
        remaining--
        return buffer[bufferPos++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0) return -1
        if (bufferPos >= BUFFER_SIZE) bufferPos = 0
        val count = minOf(len.toLong(), remaining, (BUFFER_SIZE - bufferPos).toLong()).toInt()
        System.arraycopy(buffer, bufferPos, b, off, count)
        bufferPos += count
        remaining -= count
        return count
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024
    }
}
