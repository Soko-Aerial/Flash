@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import com.transfer.flash.core.engine.hubfiles.HubFileBinding
import com.transfer.flash.core.enterprise.files.DiskHubFileStorage
import com.transfer.flash.core.enterprise.files.HubFileTransfers
import com.transfer.flash.core.common.result.runSuspendCatching
import com.transfer.flash.core.persistence.db.runInWriteTransaction
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashDeviceKind
import com.transfer.flash.core.common.protocol.FlashTextFraming
import com.transfer.flash.core.calling.model.FlashCallState
import com.transfer.flash.core.calling.HubCallIceSnapshot
import com.transfer.flash.core.calling.resolvePeerCallIce
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.calling.CallCoordinator
import com.transfer.flash.core.calling.CallIceResolution
import com.transfer.flash.core.calling.CallIceServerSpec
import com.transfer.flash.core.calling.CallRouteCapabilities
import com.shepeliev.webrtckmp.WebRtc
import com.transfer.flash.core.calling.FEATURE_HW_VIDEO
import com.transfer.flash.core.calling.FEATURE_VIDEO_UPGRADE
import com.transfer.flash.core.calling.FlashCalling
import com.transfer.flash.core.calling.OffLanCallEligibility
import com.transfer.flash.core.calling.parseCallMediaPathPolicy
import com.transfer.flash.core.calling.model.FlashCallDirection
import com.transfer.flash.core.calling.protocol.CallFrameCodec
import com.transfer.flash.core.calling.protocol.CallWireFrame
import com.transfer.flash.core.discovery.core.CompositeDiscovery
import com.transfer.flash.core.discovery.core.FlashAdvertisedIdentity
import com.transfer.flash.core.discovery.core.DiscoveryVisibility
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.core.discovery.core.StandardEndpointDirectory
import com.transfer.flash.core.discovery.jmdns.JmdnsTransport
import com.transfer.flash.core.discovery.multicast.JvmMulticastSocketFactory
import com.transfer.flash.core.discovery.multicast.MulticastTransport
import com.transfer.flash.core.security.pairing.FlashPairingCoordinator
import com.transfer.flash.core.security.pairing.FlashPairingFrame
import com.transfer.flash.core.security.pairing.PairingWireCodec
import com.transfer.flash.core.messaging.EmptyFlashChatRepository
import com.transfer.flash.core.messaging.FlashChatRepository
import com.transfer.flash.core.messaging.RealFlashChatRepository
import com.transfer.flash.core.messaging.model.FlashAttachmentProgress
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.messaging.protocol.ChatTextFrameCodec
import com.transfer.flash.core.security.crypto.E2eFrameCodec
import com.transfer.flash.core.messaging.protocol.DirectChatFamily
import com.transfer.flash.core.messaging.protocol.DirectMessageActionCodec
import com.transfer.flash.core.messaging.protocol.GroupFrameCodec
import com.transfer.flash.core.messaging.protocol.GroupWireFrame
import com.transfer.flash.core.messaging.protocol.dialsOnDemand
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.ptt.floor.PttFloorState
import com.transfer.flash.core.ptt.protocol.PttAudioFrame
import com.transfer.flash.core.ptt.protocol.PttFrameCodec
import com.transfer.flash.core.ptt.protocol.PttSessionCodec
import com.transfer.flash.core.messaging.util.FlashMimeTypes
import com.transfer.flash.core.persistence.db.FlashDatabase
import com.transfer.flash.core.persistence.db.JvmDatabaseOpenResult
import com.transfer.flash.core.persistence.db.openEncryptedFlashDatabaseWithRecovery
import com.transfer.flash.core.engine.store.RoomTransferStore
import com.transfer.flash.core.swarm.api.FlashSwarm
import com.transfer.flash.core.swarm.api.FlashSwarmConfig
import com.transfer.flash.core.engine.swarm.SwarmHostBinding
import com.transfer.flash.core.engine.swarm.MessagingSwarmGroupContext
import com.transfer.flash.core.engine.swarm.JvmPieceStorage
import com.transfer.flash.core.engine.swarm.RoomSwarmStateStore
import com.transfer.flash.core.ptt.FlashPtt
import com.transfer.flash.core.ptt.PttAudioPlatform
import com.transfer.flash.core.ptt.PttSessionEngine
import com.transfer.flash.core.ptt.platformPttAudio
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
import com.transfer.flash.core.network.sweep.JvmLocalSubnets
import com.transfer.flash.core.network.sweep.SweepController
import com.transfer.flash.core.network.sweep.SweepSituation
import com.transfer.flash.core.network.sweep.SweepState
import com.transfer.flash.core.network.sweep.TcpHostProbe
import com.transfer.flash.core.engine.MagicFrameRouter
import com.transfer.flash.core.network.ws.JvmWsFlashNetwork
import com.transfer.flash.core.network.ws.WsSession
import com.transfer.flash.core.network.ws.WsTransferServer
import com.transfer.flash.core.transfer.FileSourceOpener
import com.transfer.flash.core.transfer.RealFlashTransferRepository
import com.transfer.flash.core.transfer.FlashTransferRepository
import com.transfer.flash.core.transfer.SourceIdentity
import com.transfer.flash.core.transfer.SourceIdentityProvider
import com.transfer.flash.core.transfer.TransferFailureText
import com.transfer.flash.core.transfer.chunked.ChunkFrame
import com.transfer.flash.core.transfer.chunked.ReceiveEvent
import com.transfer.flash.core.transfer.chunked.ReceivePipeline
import com.transfer.flash.core.transfer.chunked.RejectReason
import com.transfer.flash.core.transfer.chunked.Sha256
import com.transfer.flash.core.transfer.chunked.WholeFileCheck
import com.transfer.flash.core.transfer.chunked.openSourceAt
import com.transfer.flash.core.transfer.model.FlashTransferState
import com.transfer.flash.core.transfer.multistream.StreamChannel
import com.transfer.flash.core.transfer.policy.OkioRandomAccessSinkHandle
import com.transfer.flash.core.transfer.policy.RandomAccessChunkSink
import com.transfer.flash.core.transfer.policy.RandomAccessSinkHandle
import com.transfer.flash.core.discovery.FlashDiscovery
import com.transfer.flash.core.network.FlashNetwork
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.protocol.FlashProtocol
import com.transfer.flash.core.network.tls.FlashCertMaker
import com.transfer.flash.core.network.tls.TlsOptions
import com.transfer.flash.core.network.tls.TofuPinVerifier
import com.transfer.flash.core.network.tls.requireTransportSecurity
import com.transfer.flash.core.security.crypto.FlashFingerprint
import com.transfer.flash.core.security.crypto.PersistedFlashCrypto
import com.transfer.flash.core.security.crypto.SecureBinaryFrameCodec
import com.transfer.flash.core.engine.FlashEngine
import com.transfer.flash.core.engine.FlashDesktop
import com.transfer.flash.core.engine.FlashInboundRouter
import com.transfer.flash.core.engine.FlashPathSanitizer
import com.transfer.flash.core.engine.bindLanSession
import com.transfer.flash.core.engine.FlashSessionCoordinator
import com.transfer.flash.core.engine.FlashConfig
import com.transfer.flash.core.engine.FlashReadiness
import com.transfer.flash.core.security.enterprise.EnterpriseTrustStore
import com.transfer.flash.core.enterprise.DeviceNameSyncState
import com.transfer.flash.core.enterprise.JvmFileEnterpriseTrustStore
import com.transfer.flash.core.enterprise.EnterpriseHub
import com.transfer.flash.core.enterprise.HubRevocationCache
import com.transfer.flash.core.enterprise.HubRevocationGossip
import com.transfer.flash.core.enterprise.OrgLease
import com.transfer.flash.core.enterprise.OrgPeer
import com.transfer.flash.core.enterprise.OrgPeerResolver
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.messaging.DefaultPeerNameDirectory
import com.transfer.flash.core.messaging.reconcilePeerNameFromDirectory
import com.transfer.flash.core.messaging.refreshPeerNameIfChanged
import com.transfer.flash.core.messaging.hub.FlashRelayHubPort
import com.transfer.flash.ui.settings.FlashThemeMode
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.Source

/**
 * Desktop composition root — the no-Hilt, no-`Context` equivalent of `:app`'s `AppEngine`
 * facade (Phase 21, sub-step 21-2).
 *
 * **Why this is not a `FlashEngine`:** `DefaultFlashEngine` and its `FlashSettingsDataStore`
 * member live in `:core:engine`/`:core:persistence` **androidMain** (Room, Android Keystore,
 * `androidx.datastore`), so no jvm() classpath can see them. Until 09B-2 delivers Room-3 KMP
 * persistence (D5 = C) this facade is a desktop-local class exposing exactly the surface the
 * shell reads — the same members `AppEngine` exposes, minus the Android-only ones (pairing
 * coordinator, calls, PTT, settings DataStore, performance verdict).
 *
 * **What it assembles** — the composition the Phase 16 harness (`core/engine/src/jvmTest/
 * .../interop/DesktopEndpointFixture`) proved working end-to-end on the desktop tier, re-homed
 * from test code into shipped desktop code:
 *
 * - Discovery: `JmdnsTransport` (Phase 14) behind `CompositeDiscovery`, same `_flash-transfer._tcp`
 *   service type and TxtCodec wire format as Android's NSD.
 * - Transport: `JvmWsFlashNetwork` (Phase 15-4) — same `FLASH_WS_HELLO`, protocol version 2.
 * - Transfer: `RealFlashTransferRepository` (commonMain since 13B-3e) with a desktop
 *   `FileSourceOpener` (Okio over `java.io.File`) and stream channels riding the WS session's
 *   binary lane.
 * - Receive: `ReceivePipeline` with the **#5 accept gate** (`requireAcceptance = true` +
 *   deferred `sinkFactory` + RESUME-to-start) and the same path-containment discipline the
 *   production Android composition applies (Sentinel).
 * - Identity/trust: file-backed stores under `~/.flash/` (desktop stand-ins for the
 *   SharedPreferences-backed Android ones; contract-identical — see the Phase 16 KDoc).
 *
 * **Chats are durable since slice 4**: `RealFlashChatRepository` over an encrypted
 * file database under `<stateDir>/chat/flash.db` (the slice-1 seam). Before boot
 * completes [chats] is still the honest empty repository below; the shell already
 * renders that state.
 *
 * Direct transfer recovery uses the same encrypted database, with byte ranges in the LAN
 * continuity checkpoint identifying the usable bytes in a partial receive.
 */
public class DesktopEngine(
    /** Root for received files. Default: null (resolves to settings store or ~/FlashReceived). */
    receivedRoot: File? = null,
    /** Root for identity/trust/settings-free state. Default: `DesktopPaths.stateDir()` (`~/.flash`; XDG data folder on Linux). */
    private val stateDir: File = DesktopPaths.stateDir(),
    /**
     * At-rest protection for the identity key (ADR-035). Production leaves the default: Windows DPAPI on Windows, the
     * Secret Service keyring then an owner-only key file on Linux (Linux plan L0/L1, `DesktopVaults`). Tests pass `IdentityKeyVault.PassThrough`; nothing else should.
     */
    identityVault: com.transfer.flash.core.security.identity.IdentityKeyVault =
        DesktopVaults.forCurrentOs(stateDir),
    /**
     * Microphone and speaker for push-to-talk (ADR-058). Production leaves the default, `javax.sound`. Tests pass a
     * fake, because the default opens the real microphone.
     */
    private val pttAudio: PttAudioPlatform = platformPttAudio(),
    /**
     * Display name override (from FlashConfig). **In memory only**: it is what this run advertises, and it is never
     * written to the persisted identity, so a config default cannot overwrite the name the owner chose in Settings.
     * When null/blank the persisted name is used. A rename through [renameLocalDevice] / [updateFriendlyName]
     * persists the new name and ends the override.
     */
    displayName: String? = null,
    /**
     * Inbound offer auto-accept override (from FlashConfig). Applies to **paired peers only** (AGENTS.md section 19):
     * an offer from a peer that is not trusted always waits for the user, whatever this says.
     */
    private val autoAcceptIncoming: Boolean = false,
    private val enableResume: Boolean = true,
    /** Host trust policy (from FlashConfig); null keeps pairing-only trust. See [FlashTrustPolicy]. */
    private val trustPolicy: com.transfer.flash.core.engine.FlashTrustPolicy? = null,
    /** Host app data (from FlashConfig): [appData] and the `ad1` capability; off by default. */
    private val enableAppData: Boolean = false,
) : FlashEngine, FlashReadiness {
    // OPT-O14-06: Bound engine background scope concurrency via Dispatchers.IO.limitedParallelism(8).
    // Prevents idle thread fragmentation across independent engine subsystems and coroutines.
    public val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(8))

    private val _ready = MutableStateFlow(false)

    /** True once the stack is assembled and the transport is bound; false before that and again after [close]. */
    override val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _startError = MutableStateFlow<Throwable?>(null)

    /** Why the boot failed, or that the engine was closed before it finished; null while booting or healthy. */
    override val startError: StateFlow<Throwable?> = _startError.asStateFlow()

    private val _chatsUnavailable = MutableStateFlow<String?>(null)

    /**
     * E1: why chats could not be opened this run (the encrypted database or its key was unavailable), or null when
     * they are open. Messages are not deleted: the database files are preserved, and the hub keeps unacknowledged
     * messages for the next run.
     */
    public val chatsUnavailable: StateFlow<String?> = _chatsUnavailable.asStateFlow()

    /** Set once by [close] / [stop]; a closed engine never becomes ready and cannot be started again. */
    @Volatile
    private var closed = false

    /** Serialises [releaseSubsystems], which both [shutdown] and the boot coroutine's tail may run. */
    private val teardownLock = Any()

    /** The in-memory display-name override (see the constructor's `displayName`); null once the owner renames. */
    @Volatile
    private var nameOverride: String? = displayName?.let(HubNames::clean)

    // --- Identity (file-backed; see DesktopIdentityStores.kt) ---
    private val identityStore = DesktopIdentityStore(stateDir)

    /** The same at-rest protection as the identity key (ADR-035) wraps the hub sealing key (ADR-126). */
    private val hubSealingVault: com.transfer.flash.core.security.identity.IdentityKeyVault = identityVault

    /** The name this run presents to peers: the override when there is one, else the persisted name. */
    private fun effectiveFriendlyName(): String = nameOverride ?: identityStore.getIdentity().friendlyName
    internal val wallpaperDirectory = File(stateDir, "wallpapers")
    private val settingsStore = DesktopSettingsStore(stateDir)
    private val _settings = MutableStateFlow(settingsStore.loadSettings())
    public val settings: StateFlow<DesktopSettings> = _settings.asStateFlow()
    private val _discoveryMode = MutableStateFlow(_settings.value.discoveryMode)
    public val discoveryMode: StateFlow<FlashDiscoveryMode> = _discoveryMode.asStateFlow()

    @Volatile
    private var isWindowActive: Boolean = true

    public fun isWindowActive(): Boolean = isWindowActive

    /**
     * Updates active window state (OPT-O19-07).
     * An idle, hidden window asks CompositeDiscovery for its ECO preset, except in GHOST:
     * hiding the window must never turn a browse-only desktop into an advertised device.
     * On the desktop ECO reads announcements in batches, stops the automatic network scan and keeps
     * fewer, slower connections (ERROR-1170); the power this saves has not been measured.
     */
    public fun setWindowActive(active: Boolean) {
        if (isWindowActive == active) return
        isWindowActive = active
        evaluateDiscoveryActiveState()
    }

    /**
     * Re-evaluates discovery active mode based on window state and active workloads (OPT-O19-07).
     * Guarded: does not downscale to ECO if an active transfer, call, or PTT session is in flight.
     */
    public fun evaluateDiscoveryActiveState() {
        val hasActiveTransfer = transfers.activeTransfers.value.any {
            it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Transferring ||
                it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Verifying
        }
        val hasActiveCall = calls?.activeCall?.value?.let { it.state != FlashCallState.ENDED } == true
        val hasActivePtt = ptt?.state?.value?.let { it !is PttFloorState.Idle } == true

        val screenActive = desktopDiscoveryScreenActive(
            windowActive = isWindowActive,
            preferredMode = _discoveryMode.value,
            hasActiveTransfer = hasActiveTransfer,
            hasActiveCall = hasActiveCall,
            hasActivePtt = hasActivePtt,
        )
        discovery.setScreenActive(screenActive)
    }

    /**
     * D9/D10 (review 2026-12-17): the file is written on one background thread, newest value only. Settings rows call this
     * from the UI thread and inbound look frames from wherever they arrive; a whole-file rewrite (fsync and atomic move,
     * D8) there stalled the window on a slow home directory, and a burst of frames wrote once per frame.
     */
    private val settingsWriter = java.util.concurrent.Executors.newSingleThreadExecutor { work ->
        Thread(work, "flash-settings-writer").apply { isDaemon = true }
    }
    private val pendingSettingsWrite = java.util.concurrent.atomic.AtomicReference<DesktopSettings?>(null)

    private fun writePendingSettings() {
        pendingSettingsWrite.getAndSet(null)?.let(settingsStore::saveSettings)
    }

    @Synchronized
    public fun updateSettings(transform: (DesktopSettings) -> DesktopSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        if (pendingSettingsWrite.getAndSet(updated) == null) {
            runCatching { settingsWriter.execute(::writePendingSettings) }
                .onFailure { writePendingSettings() } // after shutdown: write here rather than lose it
        }
        val newDir = File(updated.saveLocation).canonicalFile
        if (newDir.path != _canonicalRoot.path) {
            _canonicalRoot = newDir.apply { mkdirs() }
        }
    }

    private val trustStoreImpl = DesktopTrustStore(stateDir)

    /** SEC-D02-02: the key an unsolicited inbound connection presented, kept for the pairing check only. */
    private val observedPeerPins = com.transfer.flash.core.security.trust.ObservedPeerPins()
    public val enterpriseTrustStore: EnterpriseTrustStore =
        JvmFileEnterpriseTrustStore(stateDir)

    /** The one object for everything about the organisation hub (ADR-120); null until the chat stack is up. */
    @Volatile
    private var enterpriseHubRef: EnterpriseHub? = null
    private var orgOnboardingRef: com.transfer.flash.core.enterprise.orgs.OrgOnboarding? = null
    private val orgJoinScreenVisible = MutableStateFlow(false)
    private val orgJoinScreens = HashSet<String>()

    /** Files through the organisation hub (ADR-216); built with the chat repository, released with the hub. */
    @Volatile
    private var hubFileBindingRef: HubFileBinding? = null
    public val enterpriseHub: EnterpriseHub?
        get() = enterpriseHubRef

    /** "Find an organisation" (UI-080): null before start, and in a build with no organisation list. */
    public val orgOnboarding: com.transfer.flash.core.enterprise.orgs.OrgOnboarding?
        get() = orgOnboardingRef

    /**
     * [screen] shows the waiting join request or stops showing it: polling tightens to every 20 s while any screen does. Each
     * retained tab reports under its own name, so one tab hiding the card cannot slow the poll another tab still shows.
     */
    public fun setOrgJoinScreenVisible(screen: String, visible: Boolean) {
        synchronized(orgJoinScreens) {
            if (visible) orgJoinScreens += screen else orgJoinScreens -= screen
            orgJoinScreenVisible.value = orgJoinScreens.isNotEmpty()
        }
    }

    private val _deviceNameSyncState = MutableStateFlow(DeviceNameSyncState.IDLE)

    /** Live sync state for this device's display name with the enrolled Hub, for Settings UI. */
    public val deviceNameSyncState: StateFlow<DeviceNameSyncState> = _deviceNameSyncState.asStateFlow()

    @Volatile
    private var orgPeerResolverRef: com.transfer.flash.core.enterprise.OrgPeerResolver? = null
    public val orgPeerResolver: com.transfer.flash.core.enterprise.OrgPeerResolver?
        get() = orgPeerResolverRef

    @Volatile
    private var orgSnapshotCoordinatorRef: com.transfer.flash.core.enterprise.OrgSnapshotCoordinator? = null
    private val offLanCallSignalSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val hubGroupPolicyRef = MutableStateFlow(com.transfer.flash.core.enterprise.HubGroupPolicyMonitor.SAFE_DEFAULT)
    public val hubGroupPolicy: StateFlow<com.transfer.flash.core.enterprise.HubGroupPolicy> = hubGroupPolicyRef.asStateFlow()

    /** Pull-to-refresh and Hub tab opening: ask for a directory sync (honours the 60 s minimum unless [force]). */
    public fun requestOrgSync(reason: String, force: Boolean = false) {
        val c = orgSnapshotCoordinatorRef ?: return
        scope.launch { c.requestSync(reason, force) }
    }

    public fun isOrgPeer(deviceId: String): Boolean =
        if (enterpriseTrustStore.isEnrolled) orgPeerResolverRef?.isOrgPeer(deviceId) == true else false

    public fun isKnownColleague(deviceId: String): Boolean =
        if (enterpriseTrustStore.isEnrolled) orgPeerResolverRef?.isKnownColleague(deviceId) == true else false

    public fun hasAuthenticatedOrgSession(deviceId: String): Boolean =
        network.activeSessions.value.containsKey(com.transfer.flash.core.common.model.FlashDeviceId(deviceId)) && isOrgPeer(deviceId)

    public val identity: com.transfer.flash.core.security.identity.FlashIdentity
        get() = identityStore.getIdentity()

    private val _localFriendlyName = MutableStateFlow(effectiveFriendlyName())

    /**
     * This device's display name as something the UI can observe. [localFriendlyName] was a plain read of the
     * store, so nothing in Compose ever learned of a rename: Settings, the sidebar avatar and the Nearby header
     * kept the old name until something unrelated recomposed them.
     */
    public val localFriendlyNameState: StateFlow<String> = _localFriendlyName.asStateFlow()

    /** Live [OrgPeerResolver] delegate so [peerNames] sees the resolver as soon as [assemble] installs it. */
    private val orgPeerResolverLive: OrgPeerResolver = object : OrgPeerResolver {
        private val emptyLease = MutableStateFlow<OrgLease>(OrgLease.None)
        private val emptyMismatch = MutableStateFlow(false)
        override val lease: StateFlow<OrgLease>
            get() = orgPeerResolverRef?.lease ?: emptyLease
        override val identityMismatch: StateFlow<Boolean>
            get() = orgPeerResolverRef?.identityMismatch ?: emptyMismatch
        override fun resolve(deviceId: String): OrgPeer? = orgPeerResolverRef?.resolve(deviceId)
        override fun isOrgPeer(deviceId: String): Boolean = orgPeerResolverRef?.isOrgPeer(deviceId) == true
        override fun isKnownColleague(deviceId: String): Boolean = orgPeerResolverRef?.isKnownColleague(deviceId) == true
        override fun displayName(deviceId: String): String? = orgPeerResolverRef?.displayName(deviceId)
        override fun isRevokedColleague(deviceId: String): Boolean = orgPeerResolverRef?.isRevokedColleague(deviceId) == true
        override fun searchColleagueIds(query: String, limit: Int): Set<String> =
            orgPeerResolverRef?.searchColleagueIds(query, limit).orEmpty()
        override suspend fun refreshFromSnapshot() { orgPeerResolverRef?.refreshFromSnapshot() }
        override suspend fun clear() { orgPeerResolverRef?.clear() }
    }

    /** Single D8 source of truth for remote peer display names across chat, calling, hub files, pairing, and Nearby. */
    internal val peerNames: DefaultPeerNameDirectory = DefaultPeerNameDirectory(
        trustStore = trustStoreImpl,
        orgPeerResolver = orgPeerResolverLive,
        sessionName = { id -> networkImpl?.activeSessions?.value?.get(FlashDeviceId(id))?.peer?.friendlyName },
        discoveredName = { id -> discoveryImpl?.discoveredEndpoints?.value?.firstOrNull { it.deviceId.value == id }?.friendlyName },
    )

    /**
     * The desktop identity crypto — Phase 26 (P2, ADR-035): a P-256 identity keypair generated
     * once, DPAPI-protected at rest under `<stateDir>/identity/id-key.bin`, surviving restarts.
     * This is what will make TOFU trust durable and pairing (G2/G6) possible on desktop; the
     * pairing-session coordinator + numeric-comparison dialog that CONSUME it are the remaining
     * 26-3 work. Falls back LOUDLY to an in-memory identity if the vault is unreadable — see
     * [PersistedFlashCrypto]'s degradation contract.
     */
    // OPT-O19-06 / OPT-O01-05: Make crypto, ephemeralKeyPair, and pairing lazy so DesktopEngine
    // constructor on the main/EDT thread does not perform synchronous DPAPI unwraps, EC key generation,
    // or SHA-256 fingerprinting before the first Compose window frame renders.
    public val crypto: com.transfer.flash.core.security.crypto.FlashCrypto by lazy {
        com.transfer.flash.core.security.crypto.PersistedFlashCrypto(stateDir, identityVault)
    }

    private val ephemeralKeyPair by lazy {
        crypto.generateEphemeralEcdhKeyPair()
    }

    /**
     * Desktop pairing (Phase 26-3, ADR-035): the SAME `DefaultFlashPairingProtocol` and
     * `FLASH_PAIR` wire framing the phone runs, over [trustStore] and the identity above. What
     * makes this durable — and what P2 existed for — is that [crypto]'s keypair survives a
     * restart, so the fingerprint both devices compared stays the same fingerprint.
     *
     * `sendToPeer` mirrors the app host's contract: non-blocking, returns false when there is no
     * live session (the coordinator uses that for its "couldn't reach" feedback).
     */
    override val pairing: FlashPairingCoordinator by lazy {
        FlashPairingCoordinator(
            localFingerprintHex = com.transfer.flash.core.security.crypto.FlashFingerprint.formatHexGroups(
                com.transfer.flash.core.security.crypto.FlashFingerprint.fingerprint(crypto.identityPublicKeyEncoded),
            ),
            localDeviceId = identity.deviceId.value,
            localName = effectiveFriendlyName(),
            localModel = "desktop",
            // One ephemeral ECDH key for the engine's lifetime, used to derive AES-256 session keys.
            ephemeralPublicKey = ephemeralKeyPair.publicKeyEncoded,
            trustStore = trustStoreImpl,
            observedPeerPin = observedPeerPins::get,
            scope = scope,
            peerFeatures = { peerId ->
                networkImpl?.activeSessions?.value?.get(FlashDeviceId(peerId))?.peer?.features.orEmpty()
            },
            onPeerRevoked = { peerId ->
                chatImpl?.failPendingToPeer(
                    peerId,
                    "The other device no longer trusts you. Pair again to reconnect.",
                )
                scope.launch { networkImpl?.disconnect(FlashDeviceId(peerId)) }
            },
            sendToPeer = { peerId, text ->
                val session = networkImpl?.activeSessions?.value?.get(FlashDeviceId(peerId)) as? WsSession
                if (session != null) {
                    session.connection.sendTextAsync(text)
                    true
                } else {
                    // Logged on BOTH branches, like the app host, because this boolean IS the
                    // user-visible "Couldn't reach …" — and the interesting half is the set of ids we do
                    // hold sessions for. A session registered under the peer's WS-hello id cannot be
                    // found by an endpoint id that differs, and a miss that prints only the id it looked
                    // for is indistinguishable from "we never connected at all" (2026-09-14: the
                    // desktop's discovery found the phone and Pair still said it could not reach it).
                    FlashLog.w(
                        TAG_WS,
                        "Pairing sendToPeer id=$peerId has NO session; " +
                            "active sessions=${networkImpl?.activeSessions?.value?.keys?.map { it.value } ?: "none"}",
                        null,
                    )
                    false
                }
            },
            crypto = crypto,
            ephemeralKeyPair = ephemeralKeyPair,
            peerNameResolver = peerNames::nameOf,
            verifiedNameResolver = peerNames::verifiedNameOf,
        )
    }

    // Before readiness this view neither initializes the lazy nor waits for its monitor.
    // assemble() warms pairing before publishing ready; UI consumers use this view.
    internal val readyPairing: FlashPairingCoordinator?
        get() = if (_ready.value) pairing else null

    // --- Subsystems; non-null once [ready] flips true ---
    //
    // Forwarding proxies handed out by [network] / [discovery] / [transfers] while the real object does not exist
    // yet (or no longer does), so a reference captured before boot starts working after it. Assigning the matching
    // `*Impl` below installs the real object into its proxy (and null puts the Empty stand-in back).
    private val networkProxy = SwitchingNetwork()
    private val discoveryProxy = SwitchingDiscovery()
    private val transferProxy = SwitchingTransferRepository()

    // The newest transport/discovery the boot built, kept after a release nulls the `*Impl` fields: `assemble()` holds
    // them in locals and may still bind them after a close, so the boot's tail must be able to stop them again.
    @Volatile
    private var builtNetwork: JvmWsFlashNetwork? = null

    @Volatile
    private var builtDiscovery: CompositeDiscovery? = null

    @Volatile
    private var networkImpl: JvmWsFlashNetwork? = null
        set(value) {
            field = value
            if (value != null) builtNetwork = value
            networkProxy.install(value)
        }

    @Volatile
    private var discoveryImpl: CompositeDiscovery? = null
        set(value) {
            field = value
            if (value != null) builtDiscovery = value
            discoveryProxy.install(value)
        }

    @Volatile
    private var transferImpl: RealFlashTransferRepository? = null
        set(value) {
            field = value
            transferProxy.install(value)
        }

    @Volatile
    private var chatImpl: RealFlashChatRepository? = null
    public var radioPort: com.transfer.flash.core.messaging.radio.RadioOutboxPort? = null

    @Volatile
    private var chatDb: FlashDatabase? = null
    @Volatile
    private var callsImpl: FlashCalling? = null

    /** Push-to-talk voice sessions (ADR-032, ADR-058); built in [assemble], routed from the inbound text/binary paths. */
    @Volatile
    private var pttImpl: FlashPtt? = null
    private val magicRouter = MagicFrameRouter()

    @Volatile
    private var swarmBinding: SwarmHostBinding? = null

    @Volatile
    private var hostSwarm: FlashSwarm? = null

    /** Attached group swarm file transfer facade (SW-8), or null when not attached. */
    override val swarm: FlashSwarm? get() = swarmBinding?.swarm ?: hostSwarm

    /**
     * Builds and attaches the engine's own swarm: a [SwarmHostBinding] wired to the magic-frame router, the group
     * gate, the piece storage and the Room state store, so it receives the `sw1` frames. Idempotent: a second call
     * returns the swarm already built.
     *
     * Returns null when the engine cannot build one yet (the transport, transfer repository or chat database does
     * not exist before the boot has got far enough) or has been closed.
     *
     * @throws IllegalStateException when a swarm was attached with [attachSwarm] (host-provided): the two are mutually
     * exclusive, because a second binding would answer the same frames as the first. Call [detachSwarm] first.
     */
    override fun attachSwarm(config: FlashSwarmConfig): FlashSwarm? {
        synchronized(this) {
            if (closed) return null
            swarmBinding?.let { return it.swarm }
            check(hostSwarm == null) {
                "A host-provided swarm is already attached; detachSwarm() before asking the engine to build its own."
            }
            val net = networkImpl ?: return null
            val xfer = transferImpl ?: return null
            val chat = chatImpl ?: return null
            val db = chatDb ?: return null
            val gate = chat.groupGate
            val groupContext = MessagingSwarmGroupContext(
                localDeviceId = identity.deviceId.value,
                groupGate = gate,
                groupMemberDao = { db.groupMemberDao() },
                groupCrypto = com.transfer.flash.core.engine.group.FlashGroupCrypto(crypto),
                groupTitleLookup = { db.conversationDao().get(it)?.title },
            )
            val storage = JvmPieceStorage(
                partialDir = File(stateDir, "swarm/partial"),
                destinationDir = canonicalRoot,
                onPlaced = { placed -> receivedManifest.recordFile(canonicalRoot, placed) },
            )
            val stateStore = RoomSwarmStateStore(db.swarmDao())
            val binding = SwarmHostBinding(
                config = config,
                localDeviceId = identity.deviceId.value,
                scope = scope,
                magicRouter = magicRouter,
                network = net,
                transferRepository = xfer,
                groupContext = groupContext,
                storage = storage,
                stateStore = stateStore,
                chatRepository = chat,
                isCallActive = { callsImpl?.activeCall?.value?.let { it.state != FlashCallState.ENDED } == true },
                isServingEnabled = { _discoveryMode.value != FlashDiscoveryMode.ECO },
                isHelpingOthers = { _settings.value.swarmHelpShare },
                isKeepingFinished = { _settings.value.swarmKeepFinishedFiles },
            )
            swarmBinding = binding
            scope.launch {
                while (isActive) {
                    delay(15 * 60 * 1000L)
                    swarmBinding?.swarm?.runRetentionCleanup()
                    swarmBinding?.swarm?.reevaluate()
                }
            }
            return binding.swarm
        }
    }

    /**
     * Registers a host-constructed [FlashSwarm] on this facade **only**. It is *not* wired to the magic-frame router,
     * the group gate or the drivers (the engine cannot reach into a swarm it did not build), so it receives no
     * inbound `sw1` frames from this engine; the host that built it is responsible for feeding it. Use
     * [attachSwarm] with a [FlashSwarmConfig] for a fully wired swarm.
     *
     * Attaching the same instance again is a no-op.
     *
     * @throws IllegalStateException when a different swarm (host-provided or engine-built) is already attached, or the
     * engine is closed. Call [detachSwarm] first.
     */
    override fun attachSwarm(swarm: FlashSwarm) {
        synchronized(this) {
            check(!closed) { "DesktopEngine is closed; cannot attach a swarm." }
            val current = swarmBinding?.swarm ?: hostSwarm
            if (current === swarm) return
            check(current == null) {
                "A swarm is already attached; detachSwarm() before attaching another."
            }
            hostSwarm = swarm
        }
    }

    /**
     * Detaches the swarm. An engine-built binding is detached from the router and stopped; a host-provided swarm is
     * only forgotten (the host built it, the host shuts it down). Idempotent.
     */
    override fun detachSwarm() {
        synchronized(this) {
            swarmBinding?.detach()
            swarmBinding = null
            hostSwarm = null
        }
    }

    public fun peerFeatures(peerId: String): Set<String> =
        networkImpl?.activeSessions?.value?.get(FlashDeviceId(peerId))?.peer?.features.orEmpty()

    public suspend fun ensurePeerSession(deviceId: String): Boolean =
        autoConnector?.ensureSession(deviceId) ?: false

    /**
     * Sends group file [messageId] through the hub for [recipients], the members the direct pipeline could not reach
     * (ADR-217). Returns the hub transfer id, or null when the hub cannot carry it now.
     */
    public suspend fun sendGroupFileThroughHub(
        groupId: String,
        messageId: String,
        uri: String,
        fileName: String,
        sizeBytes: Long,
        recipients: List<String>,
    ): String? = hubFileBindingRef?.claimGroup(groupId, messageId, uri, fileName, sizeBytes, recipients)?.value

    public suspend fun prepareSwarmOrigin(
        groupId: String,
        messageId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        uri: String,
    ): Pair<com.transfer.flash.core.swarm.model.SwarmManifest, String>? {
        return swarmBinding?.prepareOrigin(groupId, messageId, fileName, mimeType, sizeBytes, uri)
    }

    private val networkWatcher = com.transfer.flash.core.network.resilience.JvmNetworkWatcher(
        scope = scope,
        onAvailable = {
            FlashLog.i(TAG_DISCOVERY, "Network became available; triggering instant rediscovery and reconnect")
            reconnectNow()
        },
        onLinkChanged = {
            FlashLog.i(TAG_DISCOVERY, "Network link changed; triggering rediscovery and reconnect")
            reconnectNow()
        },
    )

    // --- Persisted desktop preferences (today: the Appearance selection) ---
    //
    // Narrow accessors rather than exposing the store, matching how identity/trust are handled:
    // `DesktopSettingsStore` stays internal so its file format is not part of the engine's surface.
    // Built from the engine's OWN `stateDir`, which is the same reason `receivedDirectory` exists —
    // re-deriving `~/.flash` at the call site is how `clearReceivedFiles` came to write to a folder
    // the engine was not using.

    /** The persisted Appearance selection; [FlashThemeMode.System] when unset. */
    public fun storedThemeMode(): FlashThemeMode = _settings.value.themeMode

    /** Records the Appearance selection so it survives a restart. */
    public fun storeThemeMode(mode: FlashThemeMode) {
        updateSettings { it.copy(themeMode = mode) }
    }

    /** Records the Close-to-Tray preference so it survives a restart. */
    public fun storeCloseToTray(enabled: Boolean) {
        updateSettings { it.copy(closeToTray = enabled) }
    }

    /** Records whether desktop notifications are enabled so it survives a restart. */
    public fun storeShowNotifications(enabled: Boolean) {
        updateSettings { it.copy(showNotifications = enabled) }
    }

    /** Records the desktop UI-scale so it survives a restart (AD-D1). */
    public fun storeUiScale(scale: Float) {
        updateSettings { it.copy(uiScale = com.transfer.flash.ui.settings.FlashInterfaceScale.sanitize(scale)) }
    }

    /** Updates the discovery mode in memory, applies it to the active discovery transport, and persists it. */
    public fun setDiscoveryMode(mode: FlashDiscoveryMode) {
        _discoveryMode.value = mode
        updateSettings {
            it.copy(discoveryMode = mode, lastVisibleMode = DiscoveryVisibility.remember(mode, it.lastVisibleMode))
        }
        scope.launch {
            discoveryImpl?.setMode(mode)
            evaluateDiscoveryActiveState()
        }
    }

    /** Shows or hides this device and leaves how hard it searches as the person set it (ERROR-1169). */
    public fun setVisibleToOthers(visible: Boolean) {
        setDiscoveryMode(DiscoveryVisibility.modeFor(visible, _settings.value.lastVisibleMode))
    }

    /** Inbound chat text notification hook (for DesktopNotificationManager). */
    public var onInboundMessageNotification: ((conversationId: String, senderName: String?, text: String, groupTitle: String?) -> Unit)? = null

    /** Inbound attachment notification hook (for DesktopNotificationManager). */
    public var onInboundAttachmentNotification: ((conversationId: String, senderName: String?, fileName: String, mimeType: String, groupTitle: String?) -> Unit)? = null

    /** Inbound group join request notification hook (for DesktopNotificationManager / shell). */
    public var onJoinRequestNotification: ((groupId: String, groupTitle: String, requesterName: String) -> Unit)? = null

    /** Inbound announcement notification hook (Plan A3 §4.4 / HR7, for DesktopNotificationManager). */
    public var onAnnouncementNotification: ((announcementId: String, title: String, departmentName: String?) -> Unit)? = null

    /** A member added this device to a group it cannot accept (not paired with the owner): the sentence to show (M-23). */
    public var onGroupOfferRefused: ((groupId: String, groupName: String, message: String) -> Unit)? = null

    /**
     * Chat history. The real repository once [assemble] has built it; the honest empty
     * repository before that (and if the database ever fails to open) — the shell renders
     * both, per ERROR-034.
     *
     * KNOWN LIMIT: unlike [transfers], [network] and [discovery] this is not a forwarding proxy (the chat
     * repository's surface is far larger), so a reference captured before [ready] stays the empty repository.
     * Read it after [ready] (or `FlashEngine.awaitReady()`).
     */
    override val chats: FlashChatRepository get() = chatImpl ?: EmptyFlashChatRepository

    /**
     * Voice/video calling. The shared coordinator once [assemble] has built it; null before
     * that (and the shell renders no call UI until it exists).
     */
    override val calls: FlashCalling? get() = callsImpl

    /**
     * Push-to-talk. The shared [PttSessionEngine] once [assemble] has built it; null before that.
     */
    override val ptt: FlashPtt? get() = pttImpl

    /**
     * Transfers. The real repository once it exists; before that (and after [close]) a forwarding proxy over the
     * [EmptyFlashTransferRepository] stand-in, so a reference captured early starts working at boot (its flows
     * re-emit from the real source) instead of staying empty for ever. Operations that cannot run yet return
     * `Failure`.
     */
    override val transfers: FlashTransferRepository get() = transferImpl ?: transferProxy

    /** Network transport. The real transport once it exists, else a forwarding proxy (see [transfers]). */
    override val network: FlashNetwork get() = networkImpl ?: networkProxy

    /** Discovery. The real discovery once it exists, else a forwarding proxy (see [transfers]). */
    override val discovery: FlashDiscovery get() = discoveryImpl ?: discoveryProxy
    override val trustStore: com.transfer.flash.core.security.trust.FlashTrustStore get() = trustStoreImpl
    public val trust: com.transfer.flash.core.security.trust.FlashTrustStore get() = trustStoreImpl

    override fun attachPtt(
        hasMicPermission: () -> Boolean,
        isCallActive: () -> Boolean,
        audioRateHz: () -> Int,
    ): FlashPtt? {
        synchronized(this) {
            pttImpl?.let { return it }
            val net = networkImpl ?: return null
            val localId = identity.deviceId.value
            val ptt = PttSessionEngine(
                localId = { localId },
                localName = { effectiveFriendlyName() },
                isTrustedPeer = { peerId -> trustStoreImpl.isTrusted(FlashDeviceId(peerId)) },
                snapshotMembers = {
                    val targets = pttTargetIds() // a talkgroup, or null for everyone
                    net.activeSessions.value.keys.mapNotNull { deviceId ->
                        deviceId.value.takeIf {
                            it != localId && trustStoreImpl.isTrusted(deviceId) && (targets == null || it in targets)
                        }
                    }
                },
                sendControl = { peerId, text ->
                    val session = net.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                    if (session != null) {
                        runCatching { session.connection.sendText(text) }
                            .onFailure { FlashLog.w(TAG_WS, "PTT control send failed peer=$peerId", it) }
                            .getOrDefault(false)
                    } else {
                        FlashLog.w(TAG_WS, "PTT control dropped: no session for $peerId", null)
                        false
                    }
                },
                sendAudio = { peerId, bytes ->
                    val session = net.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                    if (session == null) {
                        FlashLog.w(TAG_WS, "PTT audio dropped: no session for $peerId", null)
                    } else {
                        runCatching { session.connection.sendBinary(bytes) }
                            .onFailure { FlashLog.w(TAG_WS, "PTT audio send failed peer=$peerId", it) }
                    }
                },
                hasMicPermission = hasMicPermission,
                isCallActive = isCallActive,
                audioRateHz = audioRateHz,
                audio = pttAudio,
            )
            pttImpl = ptt
            scope.launch { ptt.notices.collect { FlashLog.i(TAG_WS, "PTT notice: $it") } }
            return ptt
        }
    }

    @Volatile
    private var pttTargets: (() -> Set<String>?)? = null

    override fun setPttTargets(targets: (() -> Set<String>?)?) {
        pttTargets = targets
    }

    override fun pttTargetIds(): Set<String>? = pttTargets?.invoke()

    /** Applies [trustPolicy] to sessions; null when no policy is configured. */
    private val trustPolicyGate: com.transfer.flash.core.engine.trust.TrustPolicyGate? by lazy {
        trustPolicy?.let { policy ->
            com.transfer.flash.core.engine.trust.TrustPolicyGate(
                policy = policy,
                trustStore = trustStoreImpl,
                ledger = DesktopPolicyTrustLedger(File(stateDir, "trust-policy.properties")),
                grant = { peerId, name -> pairing.pairVerifiedColleague(peerId, name) },
                onRemoved = { peerId ->
                    pairing.reloadTrusted()
                    scope.launch { networkImpl?.disconnect(FlashDeviceId(peerId)) }
                },
            )
        }
    }

    override fun reevaluateTrust(): Set<String> = trustPolicyGate?.reevaluate().orEmpty()

    private val appDataImpl: com.transfer.flash.core.engine.DefaultFlashAppData? =
        if (!enableAppData) null else com.transfer.flash.core.engine.DefaultFlashAppData(
            isTrusted = { peerId -> trustStoreImpl.isTrusted(FlashDeviceId(peerId)) },
            peerFeatures = { peerId -> networkImpl?.activeSessions?.value?.get(FlashDeviceId(peerId))?.peer?.features.orEmpty() },
            sessionKey = { peerId -> trustStoreImpl.getSessionKey(FlashDeviceId(peerId)) },
            sendText = { peerId, text ->
                val session = networkImpl?.activeSessions?.value?.get(FlashDeviceId(peerId)) as? WsSession
                session != null && session.connection.sendText(text)
            },
        )

    override val appData: com.transfer.flash.core.engine.FlashAppData? get() = appDataImpl

    override fun attachPtt(engine: FlashPtt) {
        synchronized(this) {
            if (pttImpl == null) {
                pttImpl = engine
            }
        }
    }

    override fun detachPtt() {
        synchronized(this) {
            runCatching { pttImpl?.shutdown() }
            pttImpl = null
        }
    }

    /**
     * Registers a host-constructed [FlashCalling] as this engine's calling engine, **instead of** the
     * `CallCoordinator` the boot would build: [assemble] keeps an engine attached before it ran. The host owns what it
     * attached (its sender, trust gate and scope); the engine only routes inbound call text and signaling edges to it.
     *
     * Attaching the same instance again is a no-op.
     *
     * @throws IllegalStateException when a different calling engine is already attached (including the one the boot
     * built), or the engine is closed. Call [detachCalling] first.
     */
    override fun attachCalling(engine: FlashCalling) {
        synchronized(this) {
            check(!closed) { "DesktopEngine is closed; cannot attach a calling engine." }
            val current = callsImpl
            if (current === engine) return
            check(current == null) { "A calling engine is already attached; detachCalling() before attaching another." }
            callsImpl = engine
        }
    }

    /**
     * Detaches the calling engine and **ends its active call** (hang up, bounded to a few seconds), the same
     * teardown [stop] performs; it is then forgotten. Idempotent. A built-in `CallCoordinator` also keeps helper
     * jobs on [scope] that only [stop] / [close] cancel.
     */
    override fun detachCalling() {
        val detached = synchronized(this) {
            val held = callsImpl
            callsImpl = null
            held
        }
        endActiveCall(detached)
    }

    /** Hangs up a call in progress on [calls] so detaching or closing never leaves a live call or an open microphone. */
    private fun endActiveCall(calls: FlashCalling?) {
        if (calls == null) return
        runCatching {
            runBlocking {
                withTimeoutOrNull(CALL_END_TIMEOUT_MS) {
                    if (calls.activeCall.value?.let { it.state != FlashCallState.ENDED } == true) calls.hangUp()
                }
            }
        }.onFailure { FlashLog.w(TAG_WS, "Ending the active call on detach failed: ${it.message}") }
    }

    override suspend fun onInboundCallText(peerDeviceId: String, text: String): Boolean =
        callsImpl?.onInboundText(peerDeviceId, text) ?: false

    override fun onCallSignalingLost(peerDeviceId: String) {
        callsImpl?.onSignalingLost(peerDeviceId)
    }

    override fun onCallSignalingRestored(peerDeviceId: String) {
        callsImpl?.onSignalingRestored(peerDeviceId)
    }

    override fun busyCallPeerIds(): Set<String> =
        callsImpl?.activeCall?.value?.busyPeerIds.orEmpty()

    /**
     * Renames the device without blocking the caller (this is a non-suspend `FlashEngine` member, usually called on
     * the UI thread). The store write (a tiny properties file), the observable name, the transport hello and the
     * pairing name are applied before it returns; the chat repository's copy and the re-advertisement run on [scope]
     * afterwards. Use the suspend [renameLocalDevice] to await all of it.
     */
    override fun updateFriendlyName(name: String): Boolean {
        val cleaned = HubNames.clean(name) ?: return false
        if (closed || !applyLocalName(cleaned, fromHub = false)) return false
        scope.launch { propagateLocalName(cleaned) }
        return true
    }

    /** Closes the engine: same as [stop], and idempotent. A closed engine cannot be started again. */
    override fun close() {
        shutdown()
    }

    public val localDeviceId: String get() = identity.deviceId.value
    public val localFriendlyName: String get() = _localFriendlyName.value

    /**
     * Forces an immediate rediscovery and reconnect sweep across discovered endpoints, matching
     * the Android host's `AppEngine.reconnectNow()`.
     *
     * @return false when the engine has not booted yet.
     */
    public fun reconnectNow(): Boolean {
        networkImpl ?: return false
        val disc = discoveryImpl ?: return false
        scope.launch {
            FlashLog.i(TAG_DISCOVERY, "Manual retry: restarting discovery and triggering redials")
            runCatching { disc.restartDiscovery() }
                .onFailure { FlashLog.w(TAG_DISCOVERY, "Discovery restart failed", it) }
            rememberedRoutes?.resetBackoff()
            autoConnector?.sweepNow()
            presenceExchange?.refresh()
            modeController?.refresh()
            (chats as? RealFlashChatRepository)?.onNetworkChanged()
        }
        return true
    }

    private suspend fun dialPeerHint(
        network: JvmWsFlashNetwork,
        peerId: String,
        hint: String,
    ): Boolean {
        if (network.hasLiveSession(peerId)) return true
        // NET-01: hints come from invites other people wrote; dial only what the shared policy accepts, never a default port.
        val endpoint = com.transfer.flash.core.security.group.AddressHint.parse(hint) ?: return false
        val res = network.connectManual(endpoint.host, endpoint.port, peerId)
        return res is FlashResult.Success || network.hasLiveSession(peerId)
    }

    /**
     * This device's advertisement, rebuilt from the CURRENT identity.
     *
     * Was built inline at boot from a captured `friendlyName`, so a rename could update the store and
     * still advertise the old name. Rebuilding on demand is what makes
     * [renameLocalDevice] reach peers at all.
     *
     * `protocolVersion` was also a literal `2` here while `FlashProtocol.VERSION` is the constant the
     * handshake actually enforces — the same drift the Settings About card had.
     */
    private fun buildAdvertisedIdentity(): FlashAdvertisedIdentity = FlashAdvertisedIdentity(
        deviceId = identity.deviceId,
        friendlyName = effectiveFriendlyName(),
        deviceModel = "Desktop",
        protocolVersion = FlashProtocol.VERSION,
        // Declares this endpoint's kind so the other side's Nearby row can say "PC" rather than
        // guessing from the model string. Rides the existing `caps` field the cross-radio TXT
        // contract already defines, so no wire key is added and an older peer simply shows no
        // badge. See FlashDeviceKind.
        capabilities = setOf(FlashDeviceKind.CAP_DESKTOP),
    )

    /**
     * Renames this device for every peer that discovers it.
     *
     * `DesktopIdentityStore.updateFriendlyName` has always existed, persisted correctly, and had no
     * caller — the engine's `identityStore` is private and the Settings Identity row was wired to
     * nothing, so a desktop install could never be called anything but "Flash Desktop".
     *
     * The caller must nudge discovery to re-advertise: the name rides the mDNS/multicast TXT record,
     * so peers keep the old one until this device announces again.
     */
    public suspend fun renameLocalDevice(name: String): Boolean {
        val cleaned = HubNames.clean(name) ?: return false
        if (closed || !applyLocalName(cleaned, fromHub = false)) return false
        propagateLocalName(cleaned)
        return true
    }

    /**
     * Adopts an admin-locked name reported by the Hub without echoing it back via
     * [EnterpriseHub.onLocalNameChanged] (`fromHub = true` prevents ping-pong).
     */
    internal fun applyHubLockedName(hubName: String): Boolean {
        val cleaned = HubNames.clean(hubName) ?: return false
        if (closed || !applyLocalName(cleaned, fromHub = true)) return false
        scope.launch { propagateLocalName(cleaned) }
        return true
    }

    /**
     * The synchronous half of a rename: persists [cleaned], ends the config override, and updates every in-memory
     * copy that does not need a suspend call (the observable name, the WebSocket hello, pairing requests).
     * When [fromHub] is false, also notifies [enterpriseHubRef] so the Hub is updated.
     */
    private fun applyLocalName(cleaned: String, fromHub: Boolean = false): Boolean {
        val renamed = runCatching { identityStore.updateFriendlyName(cleaned) }.getOrNull()
        if (renamed !is FlashResult.Success) return false

        // The owner's explicit choice wins over a config-supplied display name from now on.
        nameOverride = null

        // Every place that holds a copy of the name. Before, only the store changed and discovery was nudged,
        // so the UI, the WebSocket hello, pairing requests and group messages all kept the old name.
        _localFriendlyName.value = cleaned
        networkImpl?.localFriendlyName = cleaned
        pairing.updateLocalName(cleaned)
        if (!fromHub) {
            enterpriseHubRef?.onLocalNameChanged(cleaned)
        }
        return true
    }

    /** The asynchronous half of a rename: the chat repository's copy, then the discovery re-advertisement. */
    private suspend fun propagateLocalName(trimmed: String) {
        runCatching { chatImpl?.updateLocalDisplayName(trimmed) }
            .onFailure { FlashLog.w(TAG_DISCOVERY, "Chat display name update failed after rename", it) }

        // Re-advertise, or peers keep the old name: the name rides the discovery TXT record, which
        // was published at boot. `updateIdentity` swaps what `startAdvertising` will publish, and
        // `advertisedPort` is the port bound at boot, so no session is disturbed.
        //
        // KNOWN LIMIT: a peer that stays connected keeps the previous name in its live session until it
        // reconnects (the hello name is sent once per connection). The Nearby/chat rows read discovery, so
        // they update immediately.
        runCatching {
            discoveryImpl?.let { discovery ->
                discovery.updateIdentity(buildAdvertisedIdentity())
                if (advertisedPort > 0) discovery.startAdvertising(advertisedPort)
            }
        }
    }

    public val appVersionName: String = DesktopAppVersion.current()

    /**
     * The wire protocol label shown in Settings → About.
     *
     * Derived from [FlashProtocol.VERSION] rather than written out, because the hand-written
     * alternative was wrong: `FlashSettingsModel`'s default reads "FLASH_XFER/1" while the engine
     * actually advertises version 2 (`FlashProtocol.VERSION`, used by the handshake both sides
     * enforce with an exact match). "FLASH_XFER/1" appears nowhere else in the repo and is not a wire
     * token — "FLASH_XFER" is the frame prefix and carries no number.
     *
     * (The same wrong default is what Android's About card shows. That is a shared-model issue and is
     * left alone here rather than changed under an Android build nobody has run.)
     */
    public val protocolVersionLabel: String get() = "FLASH_XFER/${FlashProtocol.VERSION}"

    // --- Receive-side state, mirroring Flash.kt's Wiring ---
    private var _canonicalRoot: File = (receivedRoot ?: File(settingsStore.loadSettings().saveLocation)).canonicalFile.apply { mkdirs() }
    public val canonicalRoot: File get() = _canonicalRoot

    /**
     * The canonical directory received files land in — the one the receive pipeline's containment
     * check writes against.
     *
     * Exposed because the Settings tab's storage card needs it, and because the alternative was
     * already wrong: `DesktopHelpers.clearReceivedFiles` re-derived `~/FlashReceived` from the user
     * home instead of asking the engine, so a `DesktopEngine(receivedRoot = …)` — which is exactly
     * what `DesktopEngineBootTest` and `DesktopEngineAutoDialTest` construct — reported and cleared
     * the WRONG directory. Canonical, so it matches what the pipeline compares against rather than
     * a symlink-resolved twin of it.
     */
    public val receivedDirectory: File get() = _canonicalRoot

    /** Moves a submitted voice clip out of the recording cache before it is referenced by chat history. */
    internal fun persistVoiceRecording(uri: String, fileName: String): File {
        val source = if (uri.startsWith("file:", ignoreCase = true)) File(java.net.URI(uri)) else File(uri)
        return File(com.transfer.flash.core.engine.ReceivedFilePlacement.publish(
            source = source.path,
            root = File(stateDir, "sent").path,
            fileName = fileName,
            mime = "audio/wav",
        ))
    }

    /** What this engine wrote under the received folder; "Clear received files" deletes only this (brutal-review F8). */
    internal val receivedManifest = ReceivedFilesManifest(File(stateDir, "received-files.txt"))

    /**
     * True when the received folder is Flash's own default one (`~/FlashReceived`, never picked by the user). Only there is
     * everything in the folder Flash's, so only there may a clear also remove files received before the manifest existed.
     */
    internal val receivedRootIsFlashsOwn: Boolean
        get() = runCatching { _canonicalRoot == DesktopPaths.receivedRoot().canonicalFile }.getOrDefault(false)

    /**
     * Passphrase for the chat database: random hex generated once, kept in `<stateDir>/chat/db-key.bin` and, since ADR-132,
     * protected by the identity vault (Windows DPAPI, the Linux keyring or key file) instead of sitting there as plain text.
     * A legacy plain-text file is read once and rewritten protected. See [ChatDbKeyStore] for the failure rules.
     *
     * Per-device by design (D5 = C: no SQLCipher parity): losing this file means the next
     * boot mints a fresh key and the old history fails loudly (wrong-key reads are an
     * error, never an empty chat list — proven by `JdbcCipherSQLiteDriverTest`), rather
     * than silently decrypting. A file that exists but cannot be unprotected is NOT replaced.
     */
    private fun loadOrMintChatDbKey(): ChatDbKeyStore.DeferredKey =
        ChatDbKeyStore(File(stateDir, "chat"), hubSealingVault, log = { FlashLog.i(TAG_WS, it) }).loadOrMintDeferred()

    private val openHandles = ConcurrentHashMap<String, RandomAccessSinkHandle>()
    private val incomingMeta = ConcurrentHashMap<String, ChunkFrame.FileStart>()

    /** transferId to the peer that offered it (FlashInboundRouter binds transfer control and chunks to it). */
    private val incomingOwners = ConcurrentHashMap<String, String>()
    private val receivedPaths = ConcurrentHashMap<String, String>()
    private val rejectedLogCache = ConcurrentHashMap.newKeySet<String>()
    private val rejectedCancelSent = ConcurrentHashMap.newKeySet<String>()
    private val acceptingOffers = ConcurrentHashMap.newKeySet<String>()
    private val hubAdoptedTransfers = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var receiveDestinationResolver: ((ChunkFrame.FileStart) -> File)? = null

    private var sessionJobs = ConcurrentHashMap<WsSession, Job>()

    /**
     * The shared auto-connector (PC2, ADR-045), non-null once [assemble] has armed it. It replaced
     * `dialIfNeeded` and its `dialing` set, and with them two desktop-only gaps: no suppression
     * window (an unreachable peer was redialed every 5 s) and a registry-presence session check
     * where the phones had used the freshness check since ERROR-031.
     */
    @Volatile
    private var autoConnector: AutoConnector? = null

    /** Presence sharing (PC4, ADR-046); the text router hands it every FLASH_PRES frame. */
    @Volatile
    private var presenceExchange: PresenceExchange? = null

    /** DR1 (ADR-047): the addresses paired peers were last authenticated at; null before boot. */
    private var rememberedRoutes: RememberedRoutes? = null

    /** Connection mode (PC5, ADR-048); the text router hands it every FLASH_LINK frame. */
    @Volatile
    private var modeController: ConnectionModeController? = null

    /** DR3 (ADR-047): the subnet sweep behind Nearby's "Scan network" and the automatic fallback. */
    @Volatile
    private var sweepController: SweepController? = null

    private val _sweepState = MutableStateFlow<SweepState>(SweepState.Idle)

    /** The sweep's progress and outcome, for the Nearby screen. Idle until the stack has booted. */
    public val sweepState: StateFlow<SweepState> = _sweepState.asStateFlow()

    /**
     * The user's "Scan network". False when nothing started: a scan is already running, the previous
     * one ended a moment ago, or the engine is not up. [sweepState] says which.
     */
    public fun scanNetwork(): Boolean = sweepController?.scanNow() ?: false

    private val _nearbyVisible = MutableStateFlow(false)

    /**
     * The Nearby screen is (not) on screen. ECO dials unpaired peers only while it is, so they can
     * be paired (PC5, plan §3.4). The shell calls this from the screen's composition.
     */
    public fun setNearbyVisible(visible: Boolean) {
        _nearbyVisible.value = visible
    }

    /** The connection policy for the current mode and performance tier; read per use. */
    private fun connectionPolicy(): ConnectionModePolicy =
        ConnectionModePolicy.of(_discoveryMode.value, _settings.value.effectivePerformance())

    private var started = false
    private val startMutex = Any()

    /** A no-arg view for the shell when nothing is booted. */
    private val fallbackTransfers = MutableStateFlow(emptyList<com.transfer.flash.core.transfer.model.FlashTransfer>())

    /** The boot coroutine, for tests that must wait for the boot's tail (including its teardown after a close). */
    @Volatile
    internal var bootJob: Job? = null
        private set

    /** Test seam: called with each bring-up stage's name on the boot thread. Production never sets it. */
    @Volatile
    internal var bootStageHook: ((stage: String) -> Unit)? = null

    /** Throws a CancellationException once the engine is closed, to abort [assemble]. */
    private fun ensureOpen() {
        if (closed) throw kotlin.coroutines.cancellation.CancellationException("DesktopEngine closed during bring-up")
    }

    /**
     * Assembles and boots the desktop stack. Idempotent while the engine is running; failures land in [startError].
     *
     * @throws IllegalStateException after [close] / [stop]: a closed engine cannot be restarted (its scope is
     * cancelled and its database closed), so starting it again is a programming error. [startError] carries the same
     * exception. Build a new engine (on the same state directory if you like) instead.
     */
    public fun start() {
        synchronized(startMutex) {
            if (closed) {
                val failure = IllegalStateException(
                    "DesktopEngine was closed and cannot be started again; create a new engine.",
                )
                _startError.value = failure
                FlashLog.e(TAG_WS, "start() called on a closed engine", failure)
                throw failure
            }
            if (started) return
            started = true
        }
        // PROBE session.header: what a log reader needs to know about this process (docs/testing/PROBES.md).
        com.transfer.flash.core.common.logging.FlashProbe.emit(
            "session.header",
            "app" to "desktop",
            "os" to System.getProperty("os.name"),
            "java" to System.getProperty("java.version"),
            "local" to com.transfer.flash.core.common.logging.FlashProbe.short(localDeviceId),
            "tzOffsetMin" to (java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000),
        )
        bootJob = scope.launch {
            val result = runCatching { assemble() }
            // `assemble()` is blocking code (`runBlocking { network.start(0) }` ...), so `scope.cancel()` in [shutdown]
            // cannot interrupt it. `closed` is therefore the authority: a boot that finishes on a closed engine never
            // flips [ready], and releases what it built after the shutdown's own release had already run.
            val live = synchronized(startMutex) {
                if (closed) {
                    false
                } else {
                    result.onSuccess {
                        _startError.value = null
                        _ready.value = true
                        networkWatcher.start()

                        // Re-check on workload START and FINISH: a start must restore an already-idle window.
                        scope.launch {
                            transfers.activeTransfers.map { list ->
                                list.any {
                                    it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Transferring ||
                                        it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Verifying
                                }
                            }.distinctUntilChanged().collect {
                                if (!isWindowActive) {
                                    evaluateDiscoveryActiveState()
                                }
                            }
                        }
                        callsImpl?.let { calling ->
                            scope.launch {
                                calling.activeCall.map { it != null && it.state != FlashCallState.ENDED }
                                    .distinctUntilChanged().collect {
                                        if (!isWindowActive) {
                                            evaluateDiscoveryActiveState()
                                        }
                                    }
                            }
                        }
                        pttImpl?.let { pttEngine ->
                            scope.launch {
                                pttEngine.state.map { it !is PttFloorState.Idle }
                                    .distinctUntilChanged().collect {
                                        if (!isWindowActive) {
                                            evaluateDiscoveryActiveState()
                                        }
                                    }
                            }
                        }
                    }
                    true
                }
            }
            if (!live) {
                FlashLog.i(TAG_WS, "bring-up ended on a closed engine; releasing what it started")
                releaseSubsystems()
                return@launch
            }
            result.onFailure { failure ->
                // Logged, not just parked in a StateFlow. The shell renders `startError` in the
                // transfers list's error surface, but a bring-up failure that aborts `assemble()`
                // is exactly the case where the console is what a human reads — and the run that
                // motivated this line showed a working roster with no sessions and NO trace of
                // why, because the throwable only ever reached the UI.
                FlashLog.e(TAG_WS, "desktop stack bring-up FAILED", failure)
                _startError.value = failure
            }
        }
    }

    /**
     * Stops the engine for good: identical to [close]. The engine cannot be started again afterwards (its scope is
     * cancelled), but a new [DesktopEngine] can be built on the same state directory straight away.
     */
    public fun stop() {
        shutdown()
    }

    /**
     * The one teardown behind [stop] and [close]. Idempotent, safe to call before [start], during the boot and from
     * any thread.
     */
    private fun shutdown() {
        val first = synchronized(startMutex) {
            if (closed) {
                false
            } else {
                closed = true
                started = false
                true
            }
        }
        if (!first) return
        // Logged first, and unconditionally: `stop()` cancels the scope, so anything still in
        // flight — including a bring-up that has not finished — dies here silently. A premature
        // call is indistinguishable from a stalled engine in every other observable (the transports
        // keep running, the roster still fills), and that ambiguity cost a session: the desktop's
        // `application { }` body called this straight after composing the window. `ready` is the
        // tell — it is set true by a completed assembly and false here.
        val wasReady = _ready.value
        FlashLog.i(TAG_WS, "engine stop() — cancelling scope (ready=$wasReady)")
        _ready.value = false
        // An engine closed before it finished booting never becomes ready; say why for anyone awaiting it.
        if (!wasReady && _startError.value == null) {
            _startError.value = IllegalStateException("DesktopEngine was closed before it finished starting.")
        }
        releaseSubsystems()
        // D9: a settings change still queued for the writer is saved before the process can exit.
        settingsWriter.shutdown()
        runCatching { settingsWriter.awaitTermination(SETTINGS_FLUSH_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }
        writePendingSettings()
        liveStateDirs.entries.removeIf { it.value === this }
    }

    /**
     * Stops and releases everything the engine owns, in dependency order, and puts the facade back to its empty
     * stand-ins. Idempotent and serialised: [shutdown] runs it, and a boot that was still in flight runs it again once
     * it notices the engine is closed, so whatever it installed after the first pass is not leaked (a bound port, the
     * discovery sockets, the open encrypted database).
     */
    private fun releaseSubsystems() {
        synchronized(teardownLock) {
            runCatching { networkWatcher.stop() }
            hubFileBindingRef?.detach()
            hubFileBindingRef = null
            // Stops the relay and closes the shared HTTP client (CLI-12).
            enterpriseHubRef?.shutdown()
            enterpriseHubRef = null
            orgOnboardingRef?.close()
            orgOnboardingRef = null
            _deviceNameSyncState.value = DeviceNameSyncState.IDLE
            orgPeerResolverRef = null
            orgSnapshotCoordinatorRef?.stop()
            orgSnapshotCoordinatorRef = null
            // A live PTT session holds the microphone; shutdown() releases it (and resets the flows).
            detachPtt()
            detachSwarm()
            // An active call is hung up (it holds the camera/microphone); the coordinator is then forgotten.
            detachCalling()
            val discovery = discoveryImpl ?: builtDiscovery
            val network = networkImpl ?: builtNetwork
            runCatching {
                runBlocking {
                    // Separate bounds: a discovery transport that hangs in close must not keep the port bound.
                    withTimeoutOrNull(SUBSYSTEM_STOP_TIMEOUT_MS) { discovery?.stopAll() }
                    withTimeoutOrNull(SUBSYSTEM_STOP_TIMEOUT_MS) { network?.stop() }
                }
            }.onFailure { FlashLog.w(TAG_WS, "Stopping discovery/network on shutdown failed: ${it.message}") }
            scope.cancel()
            // Receive sinks still open for a parked or half-received file.
            openHandles.values.forEach { handle -> runCatching { handle.close() } }
            openHandles.clear()
            incomingMeta.clear()
            receivedPaths.clear()
            acceptingOffers.clear()
            hubAdoptedTransfers.clear()
            receiveDestinationResolver = null
            // The database closes after the scope is cancelled, so no coroutine of this engine writes to it any more.
            val db = chatDb
            val currentChat = chatImpl
            val currentTransfer = transferImpl
            chatImpl = null
            transferImpl = null
            chatDb = null
            runCatching { (currentChat as? AutoCloseable)?.close() }
            runCatching { (currentTransfer as? AutoCloseable)?.close() }
            runCatching { db?.closeWithTrim() }
                .onFailure { FlashLog.w(TAG_WS, "Closing the chat database failed: ${it.message}") }
            discoveryImpl = null
            networkImpl = null
            receivePipeline = null
            autoConnector = null
            presenceExchange = null
            modeController = null
            sweepController = null
            rememberedRoutes = null
        }
    }

    // -------------------------------------------------------------------------
    // Composition — the Phase 16 harness wiring, verbatim in shape.
    // -------------------------------------------------------------------------
    private fun assemble() {
        val saved = _settings.value
        runCatching {
            com.transfer.flash.ui.chat.FlashPhotoFiles.cleanup(
                wallpaperDirectory, saved.chatWallpaper, saved.chatWallpaperCustom, saved.chatWallpapers,
            )
        }
        val localId = identity.deviceId.value

        // Bring-up breadcrumbs, with elapsed time.
        //
        // There is a stretch of this method that can be doing anything — from the WS bind through
        // `discovery.startAll` to the collectors — during which the ONLY output is whatever the
        // transports print themselves. That gap is why a run can show `Found Flash V760` (a
        // transport's socket thread, alive) next to a roster that never prints, a dial that never
        // fires, and a phone that cannot see this desktop: those three together are a STALL, and
        // the log could not say where. Each stage below prints as it completes, so the last line
        // before the silence names the step that never returned.
        val bootStartedAt = System.currentTimeMillis()
        // Every stage is also a close checkpoint: a stop()/close() that lands mid-boot cannot interrupt this blocking
        // method, so it aborts here (the boot coroutine's tail then releases whatever was already built).
        fun boot(stage: String) {
            FlashLog.i(TAG_WS, "[bring-up] $stage (+${System.currentTimeMillis() - bootStartedAt}ms)")
            bootStageHook?.invoke(stage)
            ensureOpen()
        }
        boot("assemble entered")

        // OPT-O19-06 / OPT-O01-05: Warm crypto, ephemeral keypair, and pairing on background thread (Dispatchers.IO)
        // so DPAPI unwrap, EC key generation, and SHA-256 fingerprinting do not block main UI thread.
        val warmedCrypto = crypto
        val warmedEphemeralKey = ephemeralKeyPair
        val warmedPairing = pairing
        boot("crypto and pairing warmed")

        // Audit S3: TLS is mandatory. A failure lands in [startError] (the shell shows it with a
        // retry); there is no plaintext fallback.
        val tlsOptions = requireTransportSecurity(
            onAttemptFailed = { attempt, error -> FlashLog.w(TAG_WS, "TLS setup attempt $attempt failed: ${error.message}") },
        ) {
            val keyPair = (crypto as? PersistedFlashCrypto)?.javaKeyPair() ?: FlashCertMaker.newEcKeyPair()
            val km = FlashCertMaker.createKeyManagers(keyPair, cn = "CN=$localId")
            val pinVerifier = TofuPinVerifier(
                lookupPin = { peerId -> trustStore.getPin(FlashDeviceId(peerId)) },
                recordPin = { peerId, pin -> trustStore.savePin(FlashDeviceId(peerId), pin) },
                // ERROR-077: never accept or pin this PC's own key under a peer's id.
                ownFingerprintHex = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(keyPair.public.encoded).joinToString("") { "%02X".format(it) },
                observeInbound = observedPeerPins::observe,
            )
            TlsOptions(
                pinVerifier = pinVerifier,
                keyManagers = km,
            )
        }

        var bindRevocationSession: ((WsSession) -> HubRevocationGossip.Session)? = null
        // ADR-404: share one immutable decision between HELLO and every mesh leg.
        val hardwareVideo = callsImpl == null && WebRtc.supportsHardwareH264
        val network = JvmWsFlashNetwork(
            localDeviceId = localId,
            localFriendlyName = effectiveFriendlyName(),
            tlsOptions = tlsOptions,
            // PC5 (ADR-048): the tier's pacing, adjusted by the connection mode (ECO / BOOST).
            transportProfile = { connectionPolicy().transport },
            localFeatures = {
                buildSet {
                    addAll(setOf("gs1", "hrs1", "lk1", FEATURE_VIDEO_UPGRADE, "pr1"))
                    if (hardwareVideo) add(FEATURE_HW_VIDEO)
                    if (swarmBinding != null) add("sw1")
                    if (enableAppData) add(com.transfer.flash.core.engine.AppDataCodec.FEATURE)
                    if (bindRevocationSession != null) add(HubRevocationGossip.FEATURE)
                }
            },
        )
        networkImpl = network

        val discovery = CompositeDiscovery(
            transports = listOf(
                JmdnsTransport(
                    directory = StandardEndpointDirectory(),
                    sweep = { _ -> emptyList() },
                    // DR5: a Hyper-V, VPN or VM adapter would advertise an address peers cannot reach.
                    includeVirtual = { _settings.value.includeVirtualAdapters },
                ),
                // ADDITIVE second LAN transport (UDP multicast with self-announcement); JmDNS is
                // kept, not replaced. It is the transport that fixes the desktop's side of the
                // measured failure — the hollow-TXT resolve that reported the phone's address with
                // no device id, so the desktop could never build an endpoint for it and never
                // dialed — and it is the one that expires a peer which was killed without a goodbye
                // instead of leaving it visible for up to a resolver-cache TTL.
                MulticastTransport(
                    socketFactory = JvmMulticastSocketFactory(includeVirtual = { _settings.value.includeVirtualAdapters }),
                    directory = StandardEndpointDirectory(),
                    batchReadsInEco = true,
                ),
            ),
            // DR5: one line saying which source sees which peer, so a field report names the path that failed.
            sourceLog = { FlashLog.i(TAG_WS, it) },
        )
        discoveryImpl = discovery

        // One opener for the direct transfers and the hub file engine (ADR-216).
        //
        // ADR-252: `openAt` resolves the same URI and opens at the offset instead of reading the
        // prefix, so a desktop resume costs the missing range only. A URI that cannot be resolved
        // or read answers null, which is the documented "use the linear skip" signal.
        val fileOpener = object : FileSourceOpener {
            override fun open(fileUri: String): Source = DesktopTransferSources.open(fileUri)

            override fun openAt(fileUri: String, byteOffset: Long): Source? =
                DesktopTransferSources.openAt(fileUri, byteOffset)
        }
        val databaseFile = File(File(stateDir, "chat"), FlashDatabase.DATABASE_NAME)
        val db = try {
            val deferredKey = loadOrMintChatDbKey()
            when (
                val result = openEncryptedFlashDatabaseWithRecovery(
                    file = databaseFile,
                    key = deferredKey.passphrase,
                    mintedNewKey = deferredKey.minted,
                )
            ) {
                is JvmDatabaseOpenResult.Opened -> {
                    deferredKey.commit()
                    result.recoveredAction?.let { action ->
                        FlashLog.w(TAG_WS, "Encrypted database recovery: $action")
                    }
                    result.database
                }
                is JvmDatabaseOpenResult.UnavailablePreserved -> {
                    FlashLog.w(
                        TAG_WS,
                        "Encrypted database unavailable (existing files preserved); chat and restart recovery are unavailable this run",
                        result.reason,
                    )
                    null
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            FlashLog.w(
                TAG_WS,
                "Encrypted database key unavailable (existing files preserved); chat and restart recovery are unavailable this run",
                t,
            )
            null
        }
        chatDb = db
        // HR8: Single disk-backed cross-route continuity coordinator shared by LAN transfer and HubFileBinding.
        val transferRouteCoordinator = com.transfer.flash.core.engine.hubfiles.TransferRouteCoordinator(
            com.transfer.flash.core.engine.hubfiles.FileContinuityCheckpointStore(
                File(stateDir, "transfer-continuity").path,
            ),
        )
        var hubFileTransfersRef: com.transfer.flash.core.enterprise.files.HubFileTransfers? = null
        val routeContinuityPort = com.transfer.flash.core.engine.hubfiles.EngineTransferRouteContinuityPort(
            localDeviceId = { localId },
            coordinator = transferRouteCoordinator,
            transfersProvider = { hubFileTransfersRef },
        )
        val transfer = RealFlashTransferRepository(
            streamChannelFactory = { channelId, peerDeviceId -> sessionChannel(channelId, peerDeviceId) },
            fileSourceOpener = fileOpener,
            sourceIdentityProvider = object : SourceIdentityProvider {
                override suspend fun identity(fileUri: String): SourceIdentity? = readSourceIdentity(fileUri)
            },
            store = db?.takeIf { enableResume }?.let { RoomTransferStore(it.transferDao(), it.transferChunkDao()) },
            repositoryScope = scope,
            requireReceiverAcceptance = true,
            isPeerEncrypted = { peerId -> trustStore.getSessionKey(FlashDeviceId(peerId)) != null },
            performanceMode = { _settings.value.effectivePerformance() },
            freeSpaceBytes = { canonicalRoot.takeIf { it.exists() }?.usableSpace },
            placeReceivedFile = { path, name ->
                val root = canonicalRoot
                val placed = com.transfer.flash.core.engine.ReceivedFilePlacement.publish(path, root.path, name, preserveFolders = true)
                receivedManifest.recordFile(root, File(placed))
                placed
            },
            routeContinuity = routeContinuityPort,
            confirmResumeWithReceiver = true,
        )
        transferImpl = transfer
        runBlocking { transfer.awaitRestoredTransfers() }

        // ---- presence sharing (PC4, ADR-046): the same wiring as both Android hosts ----
        // Built before the chat repository, whose Online set it feeds. Group rosters come from
        // that repository once it exists (none before, or if the database failed to open).
        val presence = PresenceExchange(
            scope = scope,
            localDeviceId = localId,
            snapshot = {
                PresenceLocalView.of(
                    ghost = discovery.discoveryMode.value == FlashDiscoveryMode.GHOST,
                    sessions = network.activeSessions.value.entries.associate { (id, s) -> id.value to s },
                    isLive = network::hasLiveSession,
                    sightings = discovery.discoveredEndpoints.value.map {
                        PresenceLocalView.Sighting(it.deviceId.value, it.hostAddress, it.port)
                    },
                    trusted = trustStore.getTrustedPeers().keys.mapTo(HashSet()) { it.value },
                    hasPin = { id -> trustStore.getPin(FlashDeviceId(id)) != null },
                    rosters = chatImpl?.activeGroupRosters().orEmpty(),
                )
            },
            send = { peerId, text ->
                val session = network.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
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
            log = { FlashLog.i(TAG_WS, it) },
        )
        presenceExchange = presence

        // ---- connection mode (PC5, ADR-048): the same wiring as both Android hosts ----
        val modes = ConnectionModeController(
            scope = scope,
            localDeviceId = localId,
            policy = ::connectionPolicy,
            snapshot = {
                val sessions = network.activeSessions.value.keys.mapTo(HashSet()) { it.value }
                val openGroupPeers = (chatImpl?.conversationState?.value
                    ?.takeIf { it.header.isGroup }
                    ?.members
                    ?.mapTo(HashSet()) { it.id }
                    .orEmpty()) - localId
                val pendingInvites = runCatching { db?.groupInviteDao()?.getAll().orEmpty() }
                    .getOrDefault(emptyList())
                    .filter { it.state == "PENDING_CONTACT" || it.state == "PENDING_APPROVAL" || it.state == "INVALID" }
                val pendingInviterIds = pendingInvites.mapTo(HashSet()) { it.inviterId }
                LinkView(
                    available = discovery.discoveredEndpoints.value.mapTo(HashSet()) { it.deviceId.value } +
                        presence.reachablePeerIds.value + sessions,
                    contacts = trustStore.getTrustedPeers().keys.mapTo(HashSet()) { it.value } +
                        chatImpl?.activeGroupRosters().orEmpty().flatten() +
                        chatImpl?.orgDialCandidates().orEmpty() +
                        pendingInviterIds,
                    activity = network.linkActivity(),
                    busy = callsImpl?.activeCall?.value?.busyPeerIds.orEmpty(),
                    nearbyOpen = _nearbyVisible.value,
                    priorityPeers = openGroupPeers + pendingInviterIds,
                    discoverForPendingInvite = pendingInvites.any { it.state == "PENDING_CONTACT" || it.state == "INVALID" },
                )
            },
            send = { peerId, text ->
                val session = network.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                session?.connection?.sendTextAsync(text)
                session != null
            },
            release = network::releaseSession,
            close = { peerId -> network.disconnect(FlashDeviceId(peerId)) },
            onPolicyChanged = {
                network.retimeConnections()
                presence.refresh()
            },
            log = { FlashLog.i(TAG_WS, it) },
        )
        modeController = modes

        // ---- durable chat (slice 4): the same repository the phone runs ----
        // The attachment-progress join needs the transfer repository, and inbound frames can
        // arrive as soon as the WS server binds. LAN remains available if database open failed.
        if (db != null) runCatching {
            val hubRevocations = HubRevocationCache(
                directory = File(stateDir, "hub/revocations").path,
                credentials = enterpriseTrustStore::getCredentials,
                verifier = com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier(crypto),
            )
            runBlocking { hubRevocations.load() }

            val hub = EnterpriseHub(
                deviceId = localId,
                friendlyNameProvider = { effectiveFriendlyName() },
                crypto = crypto,
                trustStore = enterpriseTrustStore,
                scope = scope,
                // Plain http is for a development hub only; a release desktop never allows it.
                allowCleartext = { System.getProperty("flash.allowCleartextHub") == "true" },
                // ADR-126: this device's own sealing key, protected like the identity key, published to the hub after enrolment.
                sealingKeyStore = com.transfer.flash.core.security.enterprise.FileHubSealingKeyStore(
                    File(File(stateDir, "hub"), "sealing.key"), hubSealingVault,
                ),
                onAdminLockedName = { hubName -> applyHubLockedName(hubName) },
            )
            enterpriseHubRef = hub
            _deviceNameSyncState.value = hub.deviceNameSyncState.value
            scope.launch {
                hub.deviceNameSyncState.collect { _deviceNameSyncState.value = it }
            }
            hub.start()

            // UI-080 / MASTER-MULTITENANT-PLAN M7: find an organisation in the master's signed list and ask to join it.
            val orgOnboarding = DesktopMasterConfig.endpoint()?.let { endpoint ->
                com.transfer.flash.core.enterprise.orgs.OrgOnboarding(
                    endpoint = endpoint,
                    deviceId = localId,
                    crypto = crypto,
                    verifier = com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier(crypto),
                    store = com.transfer.flash.core.enterprise.orgs.FilePendingOrgJoinStore(
                        File(File(stateDir, "hub"), "org_join.bin"), hubSealingVault,
                    ),
                    logoDirectory = File(stateDir, "org-logos").path,
                    currentOrgName = { enterpriseTrustStore.credentials.value?.let { it.hubName.ifBlank { it.hubUrl } } },
                    enroll = { invite -> hub.enroll(invite) },
                    clock = System::currentTimeMillis,
                    allowCleartext = { System.getProperty("flash.allowCleartextHub") == "true" },
                )
            }
            orgOnboardingRef = orgOnboarding
            if (orgOnboarding != null) scope.launch { orgOnboarding.flow.runPolling(orgJoinScreenVisible) }

            val orgPeerResolver = com.transfer.flash.core.enterprise.RealOrgPeerResolver(
                dao = db.orgDirectoryDao(),
                trustStore = trustStore,
                isEnrolled = { enterpriseTrustStore.isEnrolled },
                permitsOrg = hubRevocations::permitsOrg,
                revocations = hubRevocations::current,
                enrolledRoot = { enterpriseTrustStore.credentials.value?.rootFingerprint },
                localDeviceId = localId,
                ownFingerprintProvider = {
                    crypto.identityPublicKeyEncoded.let {
                        com.transfer.flash.core.security.crypto.FlashFingerprint.fingerprint(it).joinToString("") { b ->
                            (b.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
                        }
                    }
                },
            )
            orgPeerResolverRef = orgPeerResolver

            // ADR-126: end-to-end sealing of hub chat content, with the colleague key pins that notice a changed key.
            val hubSealingPins = com.transfer.flash.core.security.enterprise.HubSealingPins(
                com.transfer.flash.core.security.enterprise.FileHubSealingPinStore(File(File(stateDir, "hub"), "sealing-pins.txt")),
            )
            scope.launch { hubSealingPins.load() }
            val hubSealingPort = com.transfer.flash.core.messaging.hub.DirectoryHubSealing(
                crypto = crypto,
                localDeviceId = localId,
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
                localDeviceId = localId,
                crypto = crypto,
                keyStore = com.transfer.flash.core.security.enterprise.FileHubGroupEpochKeyStore(
                    File(File(stateDir, "hub"), "group-keys.dat"),
                    hubSealingVault,
                ),
            )
            scope.launch {
                try {
                    hubGroupE2ee.load()
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    FlashLog.e("SECURITY", "Failed to load persisted Hub group epoch keys: ${t.message}", t)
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
                val activePeerId = callsImpl?.activeCall?.value?.peerId
                val activePeerRevoked = activePeerId != null &&
                    (currentList?.revokesDevice(activePeerId) == true || !hubRevocations.permitsOrg())
                if (revokedIds.isNotEmpty() || activePeerRevoked) {
                    scope.launch {
                        val c = callsImpl as? CallCoordinator ?: return@launch
                        revokedIds.forEach { c.terminateCallsForRevokedPeer(it) }
                        if (activePeerId != null && activePeerRevoked) {
                            c.terminateCallsForRevokedPeer(activePeerId)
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
                localDeviceId = { localId },
            )
            // Plan B B1: the one caller of the directory sync, and the unenrol / other-organisation wipe (ORGT-U50..U55).
            val orgDirectorySync = com.transfer.flash.core.enterprise.OrgDirectorySync(
                directoryClient = hub.directory,
                orgDirectoryDao = db.orgDirectoryDao(),
                credentialsProvider = { enterpriseTrustStore.credentials.value },
                verifier = com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier(crypto),
                revocationsProvider = { hubRevocations.current() },
                scope = scope,
                onMemberChanged = { hub.onDirectoryMemberChanged(it) },
                onDisplayNameChanged = { deviceId, newDisplayName ->
                    refreshPeerNameIfChanged(
                        peerId = deviceId,
                        rawNewName = newDisplayName,
                        trustStore = trustStore,
                        conversationDao = db.conversationDao(),
                        groupMemberDao = db.groupMemberDao(),
                        orgPeerResolver = orgPeerResolver,
                        fromHubDirectory = true,
                    )
                },
            )
            val groupPolicyMonitor = com.transfer.flash.core.enterprise.HubGroupPolicyMonitor(
                credentials = enterpriseTrustStore.credentials,
                connected = { hub.relay.state.value.canSend },
                fetchPolicy = hub.directory::fetchHubGroupPolicy,
            )
            scope.launch {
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
                    for (trustedId in trustStore.getTrustedPeers().keys) {
                        if (peerNames.conflictingDirectoryName(trustedId.value) != null) {
                            reconcilePeerNameFromDirectory(
                                peerId = trustedId.value,
                                trustStore = trustStore,
                                conversationDao = db.conversationDao(),
                                groupMemberDao = db.groupMemberDao(),
                                orgPeerResolver = orgPeerResolver,
                            )
                        }
                    }
                    val chat = hubRosterChat
                    if (chat == null) hubGroupRosters.refresh() else chat.refreshHubGroupRosters()
                },
                clearResolver = {
                    orgPeerResolver.clear()
                    hubRosterChat?.clearHubGroupRosters()
                    hubGroupRosters.clear()
                },
                scope = scope,
                onOutcome = { reason, outcome ->
                    FlashLog.i("ORG_SYNC", "reason=$reason outcome=${outcome::class.simpleName}")
                },
                getStoredRootFingerprint = { db.orgDirectoryDao().getSyncState()?.orgRootFingerprint },
            )
            orgSnapshotCoordinatorRef = orgSnapshotCoordinator
            orgSnapshotCoordinator.start()
            scope.launch {
                hub.relay.metaEvents.collect { meta ->
                    if (meta.from != null || meta.to != null) return@collect
                    if (meta.action == "GROUP_POLICY_CHANGED") {
                        groupPolicyMonitor.invalidate()
                    } else if (meta.action == "DIR_SYNC" && meta.conversationId == "__dir__") {
                        orgSnapshotCoordinator.requestSync("ws_dir_bump", force = true)
                        // E2/E3: a move, promotion, rename or name lock bumps the directory: re-read this device's record.
                        scope.launch { chatImpl?.onHubSelf(hub.syncDeviceNameFromHub()) }
                    }
                }
            }

            // ERROR-703: the radio chat engine follows the gateway the Radio screen controls. Built once per engine.
            if (radioPort == null) {
                val radioHost = com.transfer.flash.core.messaging.radio.RadioChatWiring.createHost(
                    scope = scope,
                    managers = com.transfer.flash.desktop.radio.DesktopRadioManagers.current,
                    localDeviceId = localId,
                    trustStore = trustStore,
                    identity = crypto,
                    radioCrypto = com.transfer.flash.core.radio.wire.JdkRadioCrypto(),
                    verifier = com.transfer.flash.core.radio.wire.JdkRadioSignatureScheme(),
                    persistence = com.transfer.flash.core.radio.driver.DesktopFileRadioStatePersistence(),
                    authorisationStore = com.transfer.flash.core.radio.connect.DesktopPropertiesRadioStore().authorisationStore,
                )
                radioPort = com.transfer.flash.core.messaging.radio.HostedRadioOutboxPort(radioHost, scope)
            }

            chatImpl = RealFlashChatRepository(
                forgetLooks = { ids ->
                    updateSettings { current ->
                        current.copy(lookInbox = com.transfer.flash.ui.chat.FlashLookInbox.without(current.lookInbox, ids))
                    }
                },
                receiveLook = { peer, frame ->
                    updateSettings { current ->
                        current.copy(lookInbox = com.transfer.flash.ui.chat.FlashLookInbox.receive(current.lookInbox, peer, frame))
                    }
                },
                localDeviceId = localId,
                localDisplayName = effectiveFriendlyName(),
                isOrgPeer = { peerId -> if (enterpriseTrustStore.isEnrolled) orgPeerResolver.isOrgPeer(peerId) else false },
                orgPeerResolver = orgPeerResolver,
                hubGroupRosters = hubGroupRosters,
                pairVerifiedColleague = { id, name -> pairing.pairVerifiedColleague(id, name) },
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
                // ADR-044 V2: an owner-signed certificate becomes a pin here, so a member never paired with this
                // device still connects and is trusted inside that group (and only there).
                groupVouching = com.transfer.flash.core.engine.group.TrustStoreGroupVouching(trustStore),
                pinnedFingerprint = { peerId -> trustStore.getPin(FlashDeviceId(peerId)) },
                peerGroupProtocol = { peerId -> network.activeSessions.value[FlashDeviceId(peerId)]?.peer?.groupProtocol ?: 1 },
                peerIdentityKey = { peerId ->
                    network.activeSessions.value[FlashDeviceId(peerId)]?.peer?.identityKey
                        ?.let { com.transfer.flash.core.common.protocol.Base64.decode(it) }
                },
                isTrustedPeer = { peerId -> trustStore.isTrusted(FlashDeviceId(peerId)) },
                isChannelEncrypted = { peerId -> trustStore.getSessionKey(FlashDeviceId(peerId)) != null },
                onlinePeerIds = network.activeSessions.map { sessions ->
                    sessions.keys.mapTo(HashSet()) { it.value }
                },
                // PC3 (UI-030b): seen by discovery without a session → "Online" with a ring dot.
                // PC4: or reported by a mutual peer.
                reachablePeerIds = combine(discovery.discoveredEndpoints, presence.reachablePeerIds) { endpoints, reported ->
                    endpoints.mapTo(HashSet()) { it.deviceId.value } + reported
                },
                // Hub presence: a colleague with a live session on the organisation hub. It is the only
                // presence source when the two devices are on different networks, so a hub-only chat used
                // to show Offline even while its messages were relaying normally.
                hubOnlinePeerIds = hub.hubOnlinePeerIds,
                // ADR-228: a peer with a radio key and a connected gateway reads "Radio only" instead
                // of Offline. Presentation only; the outbox still decides the path.
                radioOnlyPeerIds = radioPort?.radioPeerIds ?: kotlinx.coroutines.flow.emptyFlow(),
                peerNameResolver = peerNames::nameOf,
                attachmentProgress = transfer.activeTransfers.map { transfers ->
                    transfers.associate { t ->
                        t.id.value to FlashAttachmentProgress(
                            progress = if (t.bytesTotal > 0L) {
                                (t.bytesDone.toFloat() / t.bytesTotal.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            },
                            status = if (t.isAwaitingReceiverAcceptance) {
                                FlashFileTransferStatus.AwaitingAcceptance
                            } else when (t.state) {
                                FlashTransferState.Completed,
                                FlashTransferState.Verifying ->
                                    FlashFileTransferStatus.Downloaded
                                FlashTransferState.Failed ->
                                    FlashFileTransferStatus.Failed
                                FlashTransferState.Cancelled ->
                                    FlashFileTransferStatus.Cancelled
                                FlashTransferState.Offered ->
                                    FlashFileTransferStatus.AwaitingAcceptance
                                FlashTransferState.Paused ->
                                    FlashFileTransferStatus.Paused
                                else ->
                                    FlashFileTransferStatus.Transferring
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
                transportSink = { targetDeviceId, wireFrame ->
                    // PC3 dial on demand: a message to a peer that is seen but not connected dials
                    // first (≤ 1 s). Receipts and typing never wait.
                    if (wireFrame is MessageWireFrame.TextMessage) {
                        // RADIO-PATH-01: do NOT skip this dial just because a radio key exists. A
                        // chat may be set to NEVER (the radio step then refuses), and the key can be
                        // present while the link is down; the old skip stranded exactly those
                        // messages. The radio is still tried only after this LAN attempt and the hub.
                        autoConnector?.ensureSession(targetDeviceId)
                    }
                    sendChatFrame(network, targetDeviceId, wireFrame)
                },
                groupTransportSink = { targetDeviceId, wireFrame ->
                    if (wireFrame.dialsOnDemand()) {
                        autoConnector?.ensureSession(targetDeviceId)
                    }
                    val session = network.activeSessions.value[FlashDeviceId(targetDeviceId)] as? WsSession
                    if (session == null) {
                        FlashLog.w(TAG_WS, "Group frame dropped: no active session for $targetDeviceId")
                        false
                    } else {
                        session.connection.sendTextAsync(GroupFrameCodec.encode(wireFrame))
                        true
                    }
                },
                peerFeatures = { peerId -> network.activeSessions.value[FlashDeviceId(peerId)]?.peer?.features.orEmpty() },
                groupInviteDao = db.groupInviteDao(),
                groupJoinRequestDao = db.groupJoinRequestDao(),
                groupSecretStore = com.transfer.flash.core.engine.group.RoomGroupSecretStore(db.groupSecretDao()),
                groupRotationDao = db.groupRotationDao(),
                groupSettingsDao = db.groupSettingsDao(),
                groupHistoryDao = db.groupHistoryDao(),
                groupPreferencesDao = db.groupPreferencesDao(),
                localAddressHints = {
                    val port = network.serverPort
                    if (port > 0) {
                        com.transfer.flash.core.network.sweep.JvmLocalSubnets.lanSubnets()
                            .map { "${it.address}:$port" }
                    } else {
                        emptyList()
                    }
                },
                onConnectPeerHint = { peerId, hint ->
                    modeController?.refresh()
                    dialPeerHint(network, peerId, hint)
                },
                onConnectPeerWithHints = { peerId, hints ->
                    modeController?.refresh()
                    for (hint in hints) {
                        if (dialPeerHint(network, peerId, hint)) break
                    }
                },
                onInboundTextMessage = { conversationId, senderName, text ->
                    FlashLog.i(TAG_WS, "Inbound chat in $conversationId from ${senderName ?: "?"}: ${text.length} chars") // never the text (SEC-D13-01)
                    onInboundMessageNotification?.invoke(conversationId, senderName, text, null)
                },
                onInboundTextMessageWithGroupTitle = { conversationId, senderName, text, groupTitle ->
                    FlashLog.i(TAG_WS, "Inbound chat in $conversationId from ${senderName ?: "?"} (group $groupTitle): ${text.length} chars")
                    onInboundMessageNotification?.invoke(conversationId, senderName, text, groupTitle)
                },
                onInboundAttachment = { conversationId, senderName, fileName, mimeType ->
                    FlashLog.i(TAG_WS, "Inbound attachment in $conversationId from ${senderName ?: "?"}: $fileName ($mimeType)")
                    onInboundAttachmentNotification?.invoke(conversationId, senderName, fileName, mimeType, null)
                },
                onInboundAttachmentWithGroupTitle = { conversationId, senderName, fileName, mimeType, groupTitle ->
                    FlashLog.i(TAG_WS, "Inbound attachment in $conversationId from ${senderName ?: "?"} (group $groupTitle): $fileName ($mimeType)")
                    onInboundAttachmentNotification?.invoke(conversationId, senderName, fileName, mimeType, groupTitle)
                },
                onNewAnnouncementNotification = { announcementId, title, deptName ->
                    FlashLog.i(TAG_WS, "Inbound announcement notification: $announcementId")
                    onAnnouncementNotification?.invoke(announcementId, title, deptName)
                },
                scope = scope,
                enterpriseTrustStore = enterpriseTrustStore,
                hubRelay = FlashRelayHubPort(hub.relay) { enterpriseTrustStore.isEnrolled },
                enterpriseDirectoryClient = hub.directory,
                hubPeers = hub.peers,
                hubContentViaHub = { _settings.value.hubContentViaHub },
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
                        userRelayOnly = _settings.value.callsRelayOnly,
                    )
                    if (_settings.value.callsRelayOnly) {
                        caps.resolveCallIce() is CallIceResolution.Ready
                    } else {
                        caps.evaluateOffLanEligibility() is OffLanCallEligibility.Supported
                    }
                },
                callsForbiddenByRelayOnly = {
                    // Relay-only with no TURN refuses every path, LAN included (resolveCallIce).
                    _settings.value.callsRelayOnly && !hubHasTurnRelay(hub.validCallIceConfig())
                },
                // TGFIX finding 7: re-run the header when the switch, the TURN config or the relay changes.
                callRouteInputs = combine(
                    _settings.map { it.callsRelayOnly }.distinctUntilChanged(),
                    hub.callIceConfig,
                    hub.relay.state,
                ) { a, b, c -> Triple(a, b, c.canSend) },
                allowPersonalHubLink = { groupPolicyMonitor.currentPolicy().allowPersonalHubLink },
                groupE2eeMode = { groupPolicyMonitor.currentPolicy().groupE2eeMode },
                onRequestOrgSync = { reason, force -> orgSnapshotCoordinator.requestSync(reason, force) },
            )
            hubRosterChat = chatImpl
            // Fix 5 (2026-12-01): drop per-chat accents of chats deleted since the last start. One read
            // of every conversation row (archived included); a no-op leaves the settings file alone.
            scope.launch {
                val walls = _settings.value.chatWallpapers
                val ids = runCatching {
                    db.conversationDao().observeAll().first().mapTo(HashSet()) { it.id }
                }.getOrNull() ?: return@launch
                if (com.transfer.flash.ui.chat.FlashChatWallpaperCodec.retainOnly(walls, ids) != walls) {
                    updateSettings {
                        if (it.chatWallpapers != walls) it else it.copy(
                            chatWallpapers = com.transfer.flash.ui.chat.FlashChatWallpaperCodec.retainOnly(walls, ids),
                        )
                    }
                }
                val current = _settings.value.chatAccents
                val pruned = com.transfer.flash.ui.chat.FlashChatAccentCodec.retainOnly(current, ids)
                if (pruned !== current) updateSettings { it.copy(chatAccents = com.transfer.flash.ui.chat.FlashChatAccentCodec.retainOnly(it.chatAccents, ids)) }
            }
            // ADR-216: a 1:1 file for a peer with no direct path goes sealed through the hub; the engine keeps its
            // state under the state directory, and finished files land in the receive folder like any other.
            chatImpl?.let { c ->
                val hubFileTransfers = HubFileTransfers(hub.files, DiskHubFileStorage(File(stateDir, "hub-files").path))
                hubFileTransfersRef = hubFileTransfers
                hubFileBindingRef = HubFileBinding(
                    scope = scope,
                    dao = db.hubFileDao(),
                    transfers = hubFileTransfers,
                    api = hub.files,
                    transferRepository = transfer,
                    hubUrl = { enterpriseTrustStore.credentials.value?.hubUrl },
                    fileRoute = c::hubFileRoute,
                    groupFileRoute = c::hubGroupFileRoute,
                    registerGroupFile = c::registerHubGroupFile,
                    queueTicket = c::queueHubFile,
                    outgoingEnded = c::hubFileEnded,
                    outgoingRetried = c::hubFileRetried,
                    openSource = fileOpener,
                    receivedDirectory = { canonicalRoot.path },
                    onPlaced = { placed -> receivedManifest.recordFile(canonicalRoot, File(placed)) },
                    isDirectlyReachable = { peerId ->
                        network.activeSessions.value.containsKey(FlashDeviceId(peerId)) ||
                            discovery.discoveredEndpoints.value.any { it.deviceId.value == peerId }
                    },
                    peerName = peerNames::nameOf,
                    autoDownload = { peerId, mime ->
                        val s = _settings.value
                        val perKind = when {
                            mime.startsWith("audio/") -> s.autoDownloadVoice
                            mime.startsWith("image/") -> s.autoDownloadImage
                            mime.startsWith("video/") -> s.autoDownloadVideo
                            else -> s.autoDownloadFile
                        }
                        // Voice notes follow their own setting for a verified hub colleague too (they are small and a tap per note
                        // is not a chat); every other kind still needs a paired sender.
                        val voiceFromColleague = mime.startsWith("audio/") && s.autoDownloadVoice && orgPeerResolver.isOrgPeer(peerId)
                        voiceFromColleague || shouldAutoAcceptOffer(trustStoreImpl.isTrusted(FlashDeviceId(peerId)), perKind, autoAcceptIncoming)
                    },
                    continuityCoordinator = transferRouteCoordinator,
                    continuityPort = routeContinuityPort,
                    localDeviceId = { localId },
                ).also { it.start() }
                // ADR-217: deleting a file's message for everyone (or while it still uploads) stops the hub upload too.
                c.onHubFileMessageDeleted = { transferId -> scope.launch { hubFileBindingRef?.cancelOutgoing(transferId) } }
            }
            // The coordinator above may have finished its first sync while hubRosterChat was still null: project the
            // stored rosters now so a group an administrator put this device in appears without waiting for the next sync.
            chatImpl?.let { c -> scope.launch { runCatching { c.refreshHubGroupRosters() } } }
            chatImpl?.onJoinRequestNotification = { groupId, groupTitle, requesterName ->
                FlashLog.i(TAG_WS, "Inbound join request in $groupId ($groupTitle) from $requesterName")
                onJoinRequestNotification?.invoke(groupId, groupTitle, requesterName)
            }
            chatImpl?.onGroupOfferRefused = { groupId, groupName, message ->
                FlashLog.i(TAG_WS, "Group offer refused: $groupId ($groupName)")
                onGroupOfferRefused?.invoke(groupId, groupName, message)
            }
            bindRevocationSession = { session ->
                revocationGossip.bindLanSession(session, orgPeerResolver) {
                    network.activeSessions.value[session.peerDeviceId] === session
                }
            }
            boot("chat repository opened (${File(File(stateDir, "chat"), FlashDatabase.DATABASE_NAME).absolutePath})")
        }.onFailure { e ->
            FlashLog.w(TAG_WS, "Chat database unavailable; chats will be empty this run: ${e.message}")
            chatImpl = null
        }
        // E1: a database that did not open is not "no conversations". The shell shows this instead of an empty list.
        _chatsUnavailable.value = if (chatImpl == null) CHATS_UNAVAILABLE_MESSAGE else null

        // ---- voice/video calling, 33a: audio-only, outgoing only ----
        //
        // 33-2 verdict (recorded, not deferred): there is NO desktop counterpart to
        // `FlashWebRtcEngine`. That object exists for two Android-only reasons — installing a
        // low-latency ADM before libwebrtc's lazy factory init, and probing OEM-HAL capture
        // breakage. webrtc-java has no JavaAudioDeviceModule class (its own ADM instead) and
        // the HAL failure mode is an Android audio-stack bug. `DesktopMediaStackSmokeTest`
        // already constructs a working PeerConnection with zero configuration, so the honest
        // outcome is no engine object. If desktop capture misbehaves live, suspect the
        // `preferIPv4Stack` flag's effect on ICE first (phase doc Do-NOT), not a missing shim.
        // A calling engine the host attached before the boot is kept (never overwritten, never orphaned): the host owns it.
        if (callsImpl != null) {
            FlashLog.i(TAG_WS, "Keeping the host-attached calling engine; not building a CallCoordinator")
        } else callsImpl = CallCoordinator(
            localDeviceId = localId,
            localName = effectiveFriendlyName(),
            scope = scope,
            // Group Phase 0 trust closure, like the app host: only paired peers and verified ORG colleagues may ring.
            isTrustedPeer = { peerId ->
                val paired = trustStore.isTrusted(FlashDeviceId(peerId))
                val isOrg = if (enterpriseTrustStore.isEnrolled) orgPeerResolverRef?.isOrgPeer(peerId) == true else false
                com.transfer.flash.core.messaging.PeerTrustPolicy.mayRing(isPaired = paired, isOrg = isOrg)
            },
            // ADR-044 V2: a vouched member of a v2 group may join that group's calls without being paired.
            isGroupTrustedPeer = { peerId, groupId ->
                chatImpl?.isGroupCallPeer(groupId, peerId) ?: trustStore.isTrusted(FlashDeviceId(peerId))
            },
            // ERROR-088: who is in the call is the roster (paired or vouched); the live-key check above is applied when
            // an announcement is sent or received. A member that is not connected yet is dialed on demand.
            isGroupMember = { peerId, groupId ->
                chatImpl?.isGroupCallMember(groupId, peerId) ?: trustStore.isTrusted(FlashDeviceId(peerId))
            },
            // A member this device is not paired with is labelled with the name its group roster stores.
            groupRosterNames = { groupId -> chatImpl?.groupRosterNames(groupId).orEmpty() },
            reachPeer = { peerId -> autoConnector?.ensureSession(peerId, AutoConnector.CALL_DIAL_BUDGET_MS) ?: false },
            // ADR-078: "Turn on camera" is offered only to a peer whose HELLO advertised cv1.
            peerFeatures = { peerId -> network.activeSessions.value[FlashDeviceId(peerId)]?.peer?.features.orEmpty() },
            // Honest desktop settings: voice priority and performance mode read per call via
            // lambdas so settings changes take immediate effect.
            prioritiseVoice = { _settings.value.prioritiseVoiceQuality },
            smallerVideoForMany = { _settings.value.smallerVideoForMany },
            performanceMode = { _settings.value.effectivePerformance() },
            // ADR-390: keep 540p24 unless the user pinned a tier.
            callVideoProfile = { desktopCallVideoProfile(_settings.value.performanceMode) },
            localHardwareVideo = hardwareVideo,
            peerNameResolver = peerNames::nameOf,
            // G2: Ethernet or the Wi-Fi band, cached (netsh is a process spawn) and never blocking.
            networkBand = DesktopNetworkBand(scope).also { it.start() }::current,
            sendFrame = { frame, peerId -> sendCallFrame(network, peerId, frame) },
            // ADR-381: the desktop loads its settings synchronously, so the value is always known; the
            // coordinator freezes it at call start.
            userRelayOnly = { _settings.value.callsRelayOnly },
            callRouteResolver = { peerId, relayOnly ->
                resolveCallIceForPeer(
                    peerId = peerId,
                    relayOnly = relayOnly,
                    hasLanSession = network.activeSessions.value.containsKey(FlashDeviceId(peerId)),
                    discoveredOnLan = discovery.discoveredEndpoints.value.any { it.deviceId.value == peerId },
                )
            },
            // Every terminated call becomes a row in the peer's thread (UI-050), mirroring the
            // app host. Each side writes its own row — no wire frame involved. Fires on
            // whichever thread ended the call, so this only logs + launches into the repo.
            onCallLog = { entry ->
                FlashLog.i(
                    TAG_WS,
                    "Call log peer=${entry.peerId} video=${entry.video} " +
                        "reason=${entry.endReason} durationMs=${entry.durationMs}",
                )
                chatImpl?.recordCallEvent(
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
        boot("call coordinator built")
        enterpriseHubRef?.let { activeHub ->
            scope.launch {
                activeHub.relay.callSignals.collect { signal ->
                    val coordinator = callsImpl as? CallCoordinator ?: return@collect
                    coordinator.onInboundOffLanSignal(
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
        }

        // PTT (ADR-032, ADR-058): built via attachPtt over this host's transport. Every
        // transport access is a lazy lambda, so it does not matter that sessions come and go after this point.
        val ptt = attachPtt(
            hasMicPermission = { true },
            isCallActive = { callsImpl?.activeCall?.value?.let { it.state != FlashCallState.ENDED } == true },
            audioRateHz = {
                if (_settings.value.effectivePerformance() == FlashPerformanceMode.LOW) 8_000 else 16_000
            },
        )
        // Mic exclusivity (ADR-032): a call becoming active tears any PTT session down; the press path refuses
        // while a call is active, so the floor can never fight the call for the microphone.
        scope.launch {
            callsImpl?.activeCall
                ?.map { call -> call != null && call.state != FlashCallState.ENDED }
                ?.distinctUntilChanged()
                ?.collect { active -> if (active) ptt?.onCallStarted() }
        }
        boot("ptt engine built")

        fun receiveDestination(start: ChunkFrame.FileStart): File {
            val safeRelativePath = sanitizeRelativePath(start.fileName.ifBlank { "received.bin" })
            val safeId = sanitize(start.transferId)
            val destDir = File(canonicalRoot, safeId).canonicalFile
            val dest = File(destDir, safeRelativePath).canonicalFile
            require(isContainedInReceivedRoot(canonicalRoot, destDir, dest)) {
                "path traversal escape: ${start.fileName}"
            }
            return dest
        }
        receiveDestinationResolver = ::receiveDestination

        val pipeline = ReceivePipeline(
            sink = { _, _ -> error("legacy shared sink must not be invoked with sinkFactory set") },
            sinkFactory = { start ->
                val dest = receiveDestination(start)
                val destDir = File(canonicalRoot, sanitize(start.transferId)).canonicalFile
                dest.parentFile?.mkdirs()
                if (!hubAdoptedTransfers.remove(start.transferId)) {
                    runBlocking {
                        transferImpl?.adoptHubPartialForLan(
                            transferId = start.transferId,
                            fileId = start.fileId,
                            fileName = start.fileName,
                            totalBytes = start.totalBytes,
                            senderDeviceId = null,
                            chunkSize = start.chunkSize,
                            destPath = dest.absolutePath,
                        )
                    }
                }
                receivedManifest.record(canonicalRoot, destDir)
                receivedPaths[start.transferId] = dest.absolutePath
                val handle = OkioRandomAccessSinkHandle(dest.absolutePath.toPath(), start.totalBytes)
                openHandles[start.transferId] = handle
                RandomAccessChunkSink(handle, start.chunkSize)
            },
            emitSessionStarted = true,
            requireAcceptance = true,
            resumeIndexesProvider = { start ->
                val checkpoint = transferRouteCoordinator.snapshot(start.fileId)
                val lanPath = checkpoint?.lanPartialPath
                val validatedIndexes = if (lanPath == null) {
                    null // Keep HR8's Hub-to-LAN seeding when there is no LAN partial.
                } else {
                    val dest = receiveDestination(start)
                    if (dest.path == lanPath && dest.isFile && dest.length() == start.totalBytes) {
                        transferRouteCoordinator.planResume(
                            checkpoint.identity.copy(
                                fileName = start.fileName,
                                plainBytes = start.totalBytes,
                                fileSha256Hex = start.fileSha256Hex,
                            ),
                            start.chunkSize,
                        ).coveredTargetChunks.sorted()
                    } else {
                        val tracked = transfer.activeTransfers.value.any {
                            it.id.value == start.transferId && it.wireFileId == start.fileId && it.localPath == lanPath
                        }
                        if (dest.path == lanPath || tracked) {
                            transferRouteCoordinator.discardMissingLanPartial(start.fileId, lanPath)
                        }
                        emptyList()
                    }
                }
                transferImpl?.prepareLanReceiveResume(
                    transferId = start.transferId,
                    fileId = start.fileId,
                    fileName = start.fileName,
                    totalBytes = start.totalBytes,
                    senderDeviceId = null,
                    chunkSize = start.chunkSize,
                    verifiedIndexes = validatedIndexes,
                ).orEmpty()
            },
        )

        // ---- swarm integration (SW-8) ----
        if (_settings.value.groupSwarmEnabled && swarm == null) {
            attachSwarm()
        }

        // ---- bring-up: bind WS server, start discovery, route endpoints, auto-dial ----
        // No checkpoint between this hook and the bind on purpose: it is the window a close can slip into, and the
        // next boot() stage aborts the assembly (the boot tail then releases the late bind).
        bootStageHook?.invoke("before ws bind")
        val netStart = runBlocking { network.start(0) }
        val serverPort = (netStart as? FlashResult.Success)?.value
            ?: error("network server failed to start: ${(netStart as FlashResult.Failure).error}")
        check(serverPort > 0) { "network server bound no port" }

        advertisedPort = serverPort
        val identityFrame = buildAdvertisedIdentity()
        DiscoveryRouteBinder.observe(scope, discovery.discoveredEndpoints, network)
        boot("ws server bound port=$serverPort; entering discovery startAll")
        val startedAll = runBlocking {
            discovery.setMode(_discoveryMode.value)
            discovery.startAll(serverPort, identityFrame)
        }
        boot("discovery startAll returned (${if (startedAll is FlashResult.Success) "ok" else "partial"})")
        // A PARTIAL discovery failure must NOT abort the boot.
        //
        // `startAll` returns Failure if ANY transport failed at advertising OR browsing — while
        // the transports that DID start keep running (CompositeDiscovery.startAll's documented
        // contract). So a `require` here coupled every peer-facing mechanism BELOW this line to
        // the health of one radio the user never sees: the auto-dial sweep, the roster collector
        // and the whole session machinery. The measured signature was exact and cost an evening:
        // a peer visible in the roster (because multicast, the transport that actually reaches a
        // phone, was up) with `active sessions=[]`, no "Auto-connect dialing" line, no
        // "Discovered endpoints:" line, and "Couldn't reach …" on tap — because `assemble()`
        // threw here and nothing after line 307 ever ran.
        //
        // The Phase 16 harness never had this bug: `DesktopInteropHarness.start` DISCARDS the
        // startAll result and proceeds. Pairing works there and not here for exactly that reason.
        // This is the product catching up to the harness — with the failure reported instead of
        // swallowed, since which transport failed is the diagnostic, not a reason to stop.
        (startedAll as? FlashResult.Failure)?.let { failure ->
            FlashLog.w(
                TAG_WS,
                "discovery startAll reported a partial failure; continuing with the transports " +
                    "that started — ${failure.error}",
            )
        }

        // Auto-dial every discovered peer so inbound offers and chat frames have a session to
        // ride. Two triggers, one AutoConnector (PC2, shared with both Android hosts):
        //
        //  1. **The discovery edge** — dial the moment a peer shows up. This is the fix for the
        //     measured user-visible failure, and it is worth stating exactly: Pair only works once a
        //     session exists, and with a POLL-only loop a peer that appears just after a tick had no
        //     session for up to one sweep interval (5 s) — while `beginPair` gives up waiting
        //     for the peer's hello after 3 s. So a user who taps Pair as soon as the row appears
        //     loses a race that starts before they can see it, and reads `Couldn't reach …`, which
        //     looks like a pairing bug. (2026-09-14: exactly this — the run showed the peer found,
        //     `active sessions=[]`, and no dial line at all, because the tap beat the first tick.)
        //  2. **The periodic sweep** — unchanged, and still needed: it is the retry path after a
        //     refused or timed-out dial, and the safety net if an edge is ever missed.
        //
        // Logged on both the attempt and the outcome, like the app host's sweep. It was silent
        // before, and that silence is why a live run could show "Couldn't reach …" with no way to
        // tell "we never dialed" from "we dialed and the peer refused": the dial's failure is
        // swallowed by `runCatching` and the endpoint is never reprinted.
        // DR1 (ADR-047): the addresses paired peers were last authenticated at, kept in the
        // encrypted DB so a network that filters multicast does not strand a peer after a restart.
        // A hint source for the planner only, like a presence tip; it never changes Online/Offline.
        // With no database this run they live in memory only.
        val remembered = RememberedRoutes(
            scope = scope,
            store = chatDb?.let { DesktopRememberedEndpointStore(it.rememberedEndpointDao()) },
            isPaired = { id -> trustStore.isTrusted(FlashDeviceId(id)) || (enterpriseTrustStore.isEnrolled && orgPeerResolverRef?.isKnownColleague(id) == true) },
            wallClockMs = System::currentTimeMillis,
            hasLiveSession = network::hasLiveSession,
            log = { FlashLog.i(TAG_WS, it) },
        )
        rememberedRoutes = remembered
        network.routeObserver = remembered
        remembered.start()

        // DR3 (ADR-047): when discovery finds nothing on a network with paired peers, probe the local
        // /24 for the peer port and hand the answers to the planner as dial hints, exactly like a
        // gateway probe. Manual from Nearby, automatic only in STANDARD/BOOST outside a call.
        val sweep = SweepController(
            scope = scope,
            subnets = { JvmLocalSubnets.lanSubnets(includeVirtual = _settings.value.includeVirtualAdapters) },
            probe = TcpHostProbe(),
            port = WsTransferServer.PREFERRED_PORT,
            situation = {
                SweepSituation(
                    pairedPeers = trustStore.getTrustedPeers().size,
                    liveSessions = network.activeSessions.value.size,
                    discoveredPeers = discovery.discoveredEndpoints.value.size,
                    connectionAllowsAuto = connectionPolicy().strategy != ConnectionStrategy.ECO &&
                        callsImpl?.activeCall?.value?.let { it.state != FlashCallState.ENDED } != true,
                )
            },
            log = { FlashLog.i(TAG_WS, it) },
        )

        val connector = AutoConnector(
            scope = scope,
            planner = ConnectionPlanner(localDeviceId = identity.deviceId.value),
            links = object : ConnectionPlanner.Links {
                override fun hasLiveSession(deviceId: String) = network.hasLiveSession(deviceId)
                override fun isReconnectInFlight(deviceId: String) = network.isReconnectInFlight(deviceId)
                override fun hasSessionAtHost(host: String) = network.hasSessionAtHost(host)
            },
            sightings = {
                val all = discovery.discoveredEndpoints.value.map { ep ->
                    ConnectionPlanner.Sighting(ep.deviceId.value, ep.hostAddress, ep.port, ep.friendlyName)
                } + presence.tipSightings() + remembered.sightings()
                all.filterNot { trustStore.isRevoked(FlashDeviceId(it.deviceId)) }
            },
            // A presence tip or a remembered route is dialed with its device named, so TLS checks
            // that device's pin during the handshake. A tip outranks a route: it is fresher.
            dial = { d ->
                val tip = presence.tipFor(d.peerDeviceId, d.host, d.port)
                val route = if (tip == null) remembered.routeFor(d.peerDeviceId, d.host, d.port) else null
                when {
                    tip != null -> network.connectManual(d.host, d.port, tip.deviceId)
                        .also { presence.onTipResult(tip, it is FlashResult.Success) }
                    route != null -> network.connectManual(d.host, d.port, route.deviceId)
                        .also { if (it !is FlashResult.Success) remembered.onDialFailed(route) }
                    // SEC-D10-01: an unnamed automatic dial (gateway probe, subnet sweep) never writes a first-use pin.
                    else -> network.connectManual(d.host, d.port, null, recordFirstUse = false)
                }
            },
            // DR3: hosts that answered the subnet sweep; each is dialed once (no device named, like a
            // gateway probe, so the pin is bound after HELLO) and then forgotten.
            sweepHosts = sweep::hostsToDial,
            sweepHitDialed = sweep::hitDialed,
            // PC5: ECO dials only the peers it wants; null (STANDARD, BOOST) dials everyone.
            allowed = { modes.dialFilter.value },
            log = { FlashLog.i(TAG_WS, it) },
        )
        autoConnector = connector
        connector.start(
            edges = merge(discovery.discoveredEndpoints, presence.tips, modes.dialFilter, remembered.changes, sweep.hitsChanged),
        )
        sweepController = sweep
        sweep.start()
        scope.launch { sweep.state.collect { _sweepState.value = it } }
        presence.start(edges = merge(network.activeSessions, discovery.discoveredEndpoints, discovery.discoveryMode, _discoveryMode))
        // `_settings` wakes it on a performance-tier change too; the controller acts only when the
        // resulting policy actually differs.
        val modeBaseEdges = merge(_discoveryMode, _settings, network.activeSessions, discovery.discoveredEndpoints, _nearbyVisible)
        val modeEdges = chatImpl?.let { chat ->
            merge(
                modeBaseEdges,
                chat.conversationState.map { it.header.isGroup to it.members.map { m -> m.id } }.distinctUntilChanged(),
            )
        } ?: modeBaseEdges
        modes.start(edges = modeEdges)
        boot("dial triggers armed (discovery edge + ${AutoConnector.DEFAULT_SWEEP_INTERVAL_MS}ms sweep)")

        // The endpoint roster itself: which device id each discovered row carries, and at which
        // address. This is the other half of an id mismatch — a session registered under the peer's
        // WS-hello id can only be matched against what discovery advertised if both are visible.
        scope.launch {
            discovery.discoveredEndpoints.collect { endpoints ->
                FlashLog.i(
                    TAG_WS,
                    "Discovered endpoints: " + endpoints.joinToString { ep ->
                        "'${ep.friendlyName}' id=${ep.deviceId.value} at ${ep.hostAddress}:${ep.port}"
                    },
                )
            }
        }

        // ---- session collectors: binary → receive pipeline, text → transfer control ----
        receivePipeline = pipeline
        scope.launch {
            network.activeSessions.collect { sessions ->
                sessionJobs.keys.filterNot { it in sessions.values }.forEach { stale ->
                    // `?.cancel()` is LOAD-BEARING, not tidiness.
                    //
                    // Removing the map entry alone drops our reference to the Job but does not stop
                    // it: the two children below keep collecting `incomingBinary`/`incomingText` on a
                    // session that is already gone, and each one pins the whole session graph — the
                    // WsSession, its connection and its buffers — for the life of the process. The
                    // comment here has always claimed this was "symmetric with the app host's
                    // 'Cancelled collectors for stale session' line"; the app host cancels, and this
                    // did not. Measured 2026-09-14: the desktop app reached 2.93 GB of live heap and
                    // 5.19 GB committed while merely discovering peers, because every superseded
                    // session leaked two coroutines. Supersede events are ROUTINE — a connect-glare
                    // tiebreak, or a re-dial after a peer's address changes — so this accumulated
                    // steadily rather than only in a rare path.
                    sessionJobs.remove(stale)?.cancel()
                    // Same guarantee the Android hosts get: a peer that disappears must not leave an
                    // inbound row "Downloading" at its last byte count for ever. Durable chunks stay
                    // on disk, so a later retry resumes instead of starting over.
                    failInboundForPeer(stale.peerDeviceId.value, "peer disconnected")
                    FlashSessionCoordinator.onSessionDown(
                        peerDeviceId = stale.peerDeviceId.value,
                        onSignalingLost = { callsImpl?.onSignalingLost(it) },
                    )
                    pttImpl?.onPeerDisconnected(stale.peerDeviceId.value)
                    FlashLog.i(
                        TAG_WS,
                        "Session gone peer='${stale.peer.friendlyName}' id=${stale.peerDeviceId.value}",
                    )
                }
                sessions.values.forEach { session ->
                    if (session is WsSession && !sessionJobs.containsKey(session)) {
                        FlashLog.i(
                            TAG_WS,
                            "Session up peer='${session.peer.friendlyName}' " +
                                "id=${session.peerDeviceId.value} outbound=${session.isOutbound} " +
                                "— sending pairing hello",
                        )
                        trustPolicyGate?.let { gate ->
                            scope.launch {
                                val outcome = gate.onSessionUp(
                                    peerId = session.peerDeviceId.value,
                                    name = session.peer.friendlyName,
                                    identityKey = session.connection.peerPublicKeyEncoded,
                                )
                                FlashLog.i(TAG_WS, "Trust policy peer=${session.peerDeviceId.value} outcome=$outcome")
                            }
                        }
                        FlashSessionCoordinator.onSessionUp(
                            peerDeviceId = session.peerDeviceId.value,
                            chatRepository = chatImpl,
                            onSignalingRestored = { callsImpl?.onSignalingRestored(it) },
                            onPairingHello = { pairing.onSessionUp(it) },
                        )
                        // J-01: a retried receive's RESUME that found no session goes now.
                        transferImpl?.onPeerSessionUp(session.peerDeviceId.value)
                        scope.launch {
                            runCatching {
                                refreshPeerNameOnSession(
                                    peerDeviceId = session.peerDeviceId.value,
                                    rawPeerName = session.peer.friendlyName,
                                )
                            }.onFailure { t ->
                                FlashLog.w(TAG_WS, "Peer name refresh on session up failed for ${session.peerDeviceId.value}: ${t.message}")
                            }
                        }
                        sessionJobs[session] = scope.launch {
                            val gossip = bindRevocationSession?.invoke(session)
                            if (gossip != null) launch { gossip.announceWhileConnected() }
                            launch {
                                session.incomingBinary.collect { data ->
                                    handleInboundBinary(session.peerDeviceId.value, data) { bytes ->
                                        session.connection.sendBinaryConsuming(bytes)
                                    }
                                }
                            }
                            launch {
                                session.incomingText.collect { text ->
                                    if (gossip?.receive(text) != true) handleInboundText(session.peerDeviceId.value, text)
                                }
                            }
                        }
                    }
                }
            }
        }
        // ---- transfer control frames, both directions (the desktop port of Flash.kt's pair) ----
        //
        // These two collectors are what the consent gate above depends on, and their ABSENCE is why
        // the gate could not exist: `RealFlashTransferRepository` communicates accept/decline by
        // emitting a control frame rather than calling back, so without `incomingControl` a tap on
        // Accept would never resolve the sink, and without `outgoingControl` the desktop would never
        // tell the sender anything at all — not an accept, not a decline, not a cancel.
        scope.launch {
            transfer.incomingControl.collect { control ->
                when (control.action) {
                    // `IncomingControl` carries no peer id, unlike `OutgoingControl`, so it is
                    // resolved from the offer row the repository already holds.
                    RealFlashTransferRepository.ACTION_ACCEPT ->
                        acceptOffer(control.transferId, peerIdFor(control.transferId))
                    RealFlashTransferRepository.ACTION_DECLINE -> declineOffer(control.transferId)
                    RealFlashTransferRepository.ACTION_CANCEL -> {
                        receivePipeline?.cancelSession(control.transferId)
                        incomingMeta.remove(control.transferId)
                        receivedPaths.remove(control.transferId)
                        hubAdoptedTransfers.remove(control.transferId)
                        openHandles.remove(control.transferId)?.let { runCatching { it.close() } }
                        rejectedLogCache.remove(control.transferId)
                        rejectedCancelSent.add(control.transferId)
                    }
                    RealFlashTransferRepository.ACTION_RESET_ANNOUNCEMENT -> {
                        receivePipeline?.resetResumeAnnouncement(control.transferId)
                    }
                    RealFlashTransferRepository.ACTION_RESUME -> {
                        val tid = control.transferId
                        if (transfer.isResumableInboundRetry(tid)) {
                            val peerId = peerIdFor(tid)
                            if (peerId.isNotEmpty()) {
                                acceptOffer(tid, peerId)
                            }
                        }
                    }
                    // Pause is the sender asking us to stop reading; the
                    // pipeline already stops delivering when a session is gone, and the local row is
                    // driven by the repository's own state.
                    else -> Unit
                }
            }
        }
        scope.launch {
            transfer.deliverOutgoingControl { peerId, control ->
                sendXfer(peerId, control.action, control.transferId, control.reason)
            }
        }

        boot("session collectors armed — assemble complete")
    }

    /**
     * Refreshes a peer's stored trust-store name, direct conversation title, and legacy group
     * member rows when a live session reports a changed display name (Phase 4 A4.3).
     *
     * Compares before writing via [refreshPeerNameIfChanged], so repeated emissions with the same
     * name trigger zero DB or trust-store writes.
     */
    internal suspend fun refreshPeerNameOnSession(
        peerDeviceId: String,
        rawPeerName: String,
    ): Boolean {
        val currentDb = chatDb ?: return false
        return refreshPeerNameIfChanged(
            peerId = peerDeviceId,
            rawNewName = rawPeerName,
            trustStore = trustStoreImpl,
            conversationDao = currentDb.conversationDao(),
            groupMemberDao = currentDb.groupMemberDao(),
            orgPeerResolver = orgPeerResolverRef,
            fromHubDirectory = false,
        )
    }

    /** One stream channel per channel id, riding the live session with the peer. */
    private suspend fun sessionChannel(channelId: Int, peerDeviceId: String?): StreamChannel? {
        val network = networkImpl ?: return null
        val session = selectStreamSession(network.activeSessions.value, peerDeviceId) ?: return null
        val resolvedPeerId = peerDeviceId ?: session.peerDeviceId.value
        val sessionKey = trustStore.getSessionKey(FlashDeviceId(resolvedPeerId))

        return object : StreamChannel {
            override val id: Int = channelId
            override val isOpen: Boolean get() = (session as? WsSession)?.connection?.isOpen != false
            override suspend fun sendFrame(frameBytes: ByteArray): Boolean {
                val toSend = if (sessionKey != null) {
                    SecureBinaryFrameCodec.encrypt(frameBytes, sessionKey)
                } else {
                    frameBytes
                }
                return runCatching { session.send(toSend) is FlashResult.Success }.getOrDefault(false)
            }
        }
    }

    /** Returns whether the frame left the device (J-01: an undelivered RESUME is replayed on session-up). */
    private fun sendXfer(peerId: String, action: String, transferId: String, reason: String? = null): Boolean {
        val network = networkImpl ?: return false
        val session = network.activeSessions.value[FlashDeviceId(peerId)] as? WsSession ?: return false
        return session.connection.sendText(
            FlashTextFraming.encodeFields(
                "FLASH_XFER",
                listOfNotNull("action" to action, "transferId" to transferId, reason?.let { "reason" to it }),
            ),
        )
    }

    /**
     * Inbound binary routing — the desktop port of `Flash.kt`'s `handleInboundBinary` and of the
     * Phase 16 harness's version: sender-side ACK/COMPLETE first, then the receive pipeline's
     * events, including the already-completed short-circuit and the resumable-retry auto-accept.
     */
    /**
     * Inbound binary routing — delegated to [FlashInboundRouter] for sender-side ACK/COMPLETE,
     * receive pipeline events, PTT audio, and E2E decryption.
     */
    private fun handleInboundBinary(peerDeviceId: String, data: ByteArray, reply: (ByteArray) -> Boolean) {
        FlashInboundRouter.routeInboundBinary(
            peerDeviceId = peerDeviceId,
            data = data,
            reply = reply,
            peerLabel = "peer",
            pttProvider = { pttImpl },
            sessionKeyLookup = { pid -> trustStoreImpl.getSessionKey(FlashDeviceId(pid)) },
            magicRouter = magicRouter,
            transferRepository = transferImpl,
            receivePipeline = receivePipeline,
            incomingMeta = incomingMeta,
            receivedPaths = receivedPaths,
            openHandles = openHandles,
            fileExistsAndSizeMatches = { path, expectedBytes ->
                File(path).let { it.isFile && it.length() == expectedBytes }
            },
            sendXferResume = { pid, tid ->
                sendXfer(pid, RealFlashTransferRepository.ACTION_RESUME, tid)
            },
            sendXferCancel = { pid, tid ->
                sendXfer(pid, RealFlashTransferRepository.ACTION_CANCEL, tid)
            },
            // C-11: the reason the receiver refused the file rides on the cancel frame.
            sendXferRefuse = { pid, tid, reason ->
                sendXfer(pid, RealFlashTransferRepository.ACTION_CANCEL, tid, reason)
            },
            incomingOwners = incomingOwners,
            flushBeforeAcknowledging = enableResume && chatDb != null,
            // A re-offer of an already-accepted transfer takes the full accept path (ADR-069 / FA-2
            // storage gate, sink, progress seed, then RESUME), as it did before the shared router.
            onResumableRetry = { frame, pid, _ ->
                pid?.let { acceptOffer(frame.transferId, it) }
            },
            onOfferReceived = { frame, pid, secureReply ->
                val sessionKey = pid?.let { trustStoreImpl.getSessionKey(FlashDeviceId(it)) }
                FlashLog.i(
                    TAG_WS,
                    "Inbound file offer tid=${frame.transferId} name='${frame.fileName}' " +
                        "bytes=${frame.totalBytes} from peer=$pid (encrypted=${sessionKey != null})",
                )
                transferImpl?.onIncomingOffered(frame.transferId, frame.fileId, frame.fileName, frame.totalBytes, "peer", pid)
                val offerMime = guessOfferMime(frame.fileName)
                pid?.let { pId ->
                    chatImpl?.onInboundAttachment(
                        peerDeviceId = pId,
                        transferId = frame.transferId,
                        fileName = frame.fileName,
                        mimeType = offerMime,
                        sizeBytes = frame.totalBytes,
                    )
                    val offerTrusted = trustStoreImpl.isTrusted(FlashDeviceId(pId))
                    val currentSettings = _settings.value
                    val offerAuto = when {
                        offerMime.startsWith("audio/") -> currentSettings.autoDownloadVoice
                        offerMime.startsWith("image/") -> currentSettings.autoDownloadImage
                        offerMime.startsWith("video/") -> currentSettings.autoDownloadVideo
                        else -> currentSettings.autoDownloadFile
                    }
                    if (shouldAutoAcceptOffer(offerTrusted, offerAuto, autoAcceptIncoming)) {
                        FlashLog.i(
                            TAG_WS,
                            "Auto-accepting '${frame.fileName}' (mime=$offerMime) tid=${frame.transferId}",
                        )
                        acceptOffer(frame.transferId, pId)
                    }
                }
            },
            onRejected = { event, pid ->
                if (event.reason != RejectReason.AWAITING_ACCEPTANCE) {
                    val tid = event.transferId
                    val key = "$tid:${event.reason}"
                    if (rejectedLogCache.size > 256) rejectedLogCache.clear()
                    if (rejectedLogCache.add(key)) {
                        println("[flash-desktop] receiver rejected: ${event.reason} tid=$tid")
                    }
                    if (event.reason == RejectReason.UNKNOWN_TRANSFER && tid != null && pid != null) {
                        if (rejectedCancelSent.size > 256) rejectedCancelSent.clear()
                        if (rejectedCancelSent.add(tid)) {
                            sendXfer(pid, RealFlashTransferRepository.ACTION_CANCEL, tid)
                        }
                    }
                }
            },
        )
    }

    /**
     * Fails every inbound transfer owned by a peer whose transport just dropped. Mirrors the
     * Android hosts' `cleanupInbound`/`failInboundForPeer`: the pipeline session, sink handle and
     * per-transfer maps go, the row becomes Failed with a sentence, and the durable chunk rows are
     * deliberately kept so Retry resumes instead of restarting at zero.
     */
    private fun failInboundForPeer(peerDeviceId: String, reason: String) {
        failInboundTransfersForPeer(
            peerDeviceId = peerDeviceId,
            incomingOwners = incomingOwners,
            receivePipeline = receivePipeline,
            openHandles = openHandles,
            incomingMeta = incomingMeta,
            receivedPaths = receivedPaths,
            onTransferFailed = { transferId ->
                rejectedLogCache.remove(transferId)
                rejectedCancelSent.add(transferId)
                transferImpl?.onIncomingFailed(transferId, reason)
            },
        )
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

    /** FLASH_XFER control frames — route into the repository (both directions). */
    /** ADR-352: size, mtime and a first-64-KiB digest for a desktop file source. */
    private fun readSourceIdentity(uriString: String): SourceIdentity? = runCatching {
        val file = runCatching {
            if (uriString.startsWith("file:", ignoreCase = true)) {
                java.io.File(java.net.URI(uriString))
            } else {
                java.io.File(uriString)
            }
        }.getOrElse {
            java.io.File(uriString)
        }
        if (!file.isFile) return@runCatching null
        val prefix = runCatching {
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
                Sha256.digestHex(buffer.copyOf(total))
            }
        }.getOrNull()
        SourceIdentity(
            sizeBytes = file.length(),
            lastModifiedMs = file.lastModified().takeIf { it > 0L },
            prefixSha256Hex = prefix,
        )
    }.getOrNull()

    private suspend fun handleInboundText(peerDeviceId: String, text: String) {
        FlashInboundRouter.routeInboundText(
            peerDeviceId = peerDeviceId,
            text = text,
            callHandler = { pid, t -> callsImpl?.onInboundText(pid, t) == true },
            presenceHandler = { pid, t -> presenceExchange?.onInboundText(pid, t) == true },
            modeHandler = { pid, t -> modeController?.onInboundText(pid, t) == true },
            pttProvider = { pttImpl },
            pairingHandler = { pid, t -> pairing.onInbound(pid, t) },
            sessionKeyLookup = { pid -> trustStoreImpl.getSessionKey(FlashDeviceId(pid)) },
            chatRepository = chatImpl,
            transferRepository = transferImpl,
            incomingOwners = incomingOwners,
            appDataHandler = appDataImpl?.let { impl -> { pid, t -> impl.onInboundText(pid, t) } },
            onUnreadableSecuredFrame = { peerId ->
                val session = networkImpl?.activeSessions?.value?.get(FlashDeviceId(peerId)) as? WsSession
                if (session != null && PairingWireCodec.FEATURE_PAIR_REVOKE in session.peer.features) {
                    session.connection.sendTextAsync(
                        PairingWireCodec.encode(FlashPairingFrame.PairRevoke()),
                    )
                }
            },
        )
    }

    /**
     * Shared extension→MIME table (also the auto-download classifier). Unknown extensions fall
     * back to the generic octet-stream so the offer still renders as a file card.
     */
    private fun guessOfferMime(fileName: String): String =
        FlashMimeTypes.fromExtension(fileName.substringAfterLast('.', ""))
            ?: "application/octet-stream"

    /**
     * The accept path, faithful to production's ordering: resolve the deferred sink FIRST,
     * surface Transferring + the started transfer, THEN RESUME the parked sender (missing the
     * RESUME is the exact bug that would deadlock a compliant sender).
     */
    private fun acceptOffer(transferId: String, peerDeviceId: String) {
        val transfer = transferImpl ?: return
        // ADR-069 / FA-2: refuse before the sink is resolved and the sender is released.
        if (!transfer.admitIncoming(transferId)) return
        val meta = incomingMeta[transferId] ?: return
        if (!acceptingOffers.add(transferId)) return
        scope.launch(Dispatchers.IO) {
            try {
                // Perform Hub-to-LAN partial adoption outside ReceivePipeline.lock so a large handoff
                // cannot stall concurrent transfers or inbound frame processing.
                val dest = runCatching { receiveDestinationResolver?.invoke(meta) }.getOrNull()
                if (dest != null) {
                    dest.parentFile?.mkdirs()
                    transfer.adoptHubPartialForLan(
                        transferId = meta.transferId,
                        fileId = meta.fileId,
                        fileName = meta.fileName,
                        totalBytes = meta.totalBytes,
                        senderDeviceId = null,
                        chunkSize = meta.chunkSize,
                        destPath = dest.absolutePath,
                    )
                    hubAdoptedTransfers.add(transferId)
                }
                if (receivePipeline?.acceptSession(transferId) == true) {
                    transfer.onIncomingStarted(
                        transferId, meta.fileId, meta.fileName, meta.totalBytes,
                        "peer", peerDeviceId, receivedPaths[transferId],
                    )
                    receivePipeline?.let { updateIncomingProgress(transfer, it, incomingMeta, transferId) }
                    sendXfer(peerDeviceId, RealFlashTransferRepository.ACTION_RESUME, transferId)
                } else if (incomingMeta.containsKey(transferId)) {
                    // Session is still present in incomingMeta (not cancelled/declined), meaning sinkFactory failed.
                    incomingMeta.remove(transferId)
                    receivedPaths.remove(transferId)
                    incomingOwners.remove(transferId)
                    openHandles.remove(transferId)?.let { runCatching { it.close() } }
                    transfer.onIncomingFailed(transferId, "write_failed")
                    if (peerDeviceId.isNotEmpty()) {
                        sendXfer(peerDeviceId, RealFlashTransferRepository.ACTION_CANCEL, transferId, TransferFailureText.REFUSE_WRITE_FAILED)
                    }
                }
            } finally {
                hubAdoptedTransfers.remove(transferId)
                acceptingOffers.remove(transferId)
            }
        }
    }

    /**
     * The decline path: drop the parked session and forget the offer.
     *
     * Nothing is on disk to clean up — the sink is only resolved by [acceptOffer], which is the whole
     * point of the gate — so this is bookkeeping. Mirrors `Flash.kt`'s `declineOffer` minus the
     * `pausedIntakeIds`/`incomingByPeer` maps, which this engine does not keep.
     */
    private fun declineOffer(transferId: String) {
        receivePipeline?.declineSession(transferId)
        incomingMeta.remove(transferId)
        receivedPaths.remove(transferId)
        hubAdoptedTransfers.remove(transferId)
        openHandles.remove(transferId)?.let { runCatching { it.close() } }
    }

    /** The peer a parked offer came from, for routing the RESUME when the offer is accepted. */
    private fun peerIdFor(transferId: String): String =
        transferImpl?.activeTransfers?.value?.firstOrNull { it.id.value == transferId }?.peerDeviceId.orEmpty()

    /** Whether the cached hub ICE configuration offers a TURN relay (`turn:`/`turns:`). */
    private fun hubHasTurnRelay(cfg: com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto?): Boolean =
        cfg?.iceServers.orEmpty().any { server ->
            server.urls.any { url ->
                url.startsWith("turn:", ignoreCase = true) || url.startsWith("turns:", ignoreCase = true)
            }
        }

    private suspend fun resolveCallIceForPeer(
        peerId: String,
        relayOnly: Boolean?,
        hasLanSession: Boolean,
        discoveredOnLan: Boolean,
    ): CallIceResolution {
        val hub = enterpriseHubRef
        // The rule is shared with Android (core:calling resolvePeerCallIce, ADR-381).
        return resolvePeerCallIce(
            userRelayOnly = relayOnly,
            isRevoked = trustStore.isRevoked(FlashDeviceId(peerId)) ||
                (enterpriseTrustStore.isEnrolled && orgPeerResolverRef?.isRevokedColleague(peerId) == true),
            isEnrolled = enterpriseTrustStore.isEnrolled,
            hasLanSession = hasLanSession,
            discoveredOnLan = discoveredOnLan,
            isHubConnected = hub?.relay?.state?.value?.canSend == true,
            peerSupportsOffLanCalling = orgPeerResolverRef?.isOrgPeer(peerId) == true ||
                hub?.hubOnlinePeerIds?.value?.contains(peerId) == true,
            cachedConfig = { hub?.validCallIceConfig().toCallIceSnapshot() },
            freshConfig = { hub?.ensureFreshCallIceConfig().toCallIceSnapshot() },
        )
    }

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

    /**
     * Outbound call signaling frame → text, mirroring the app host. An invite races session
     * establishment (the user taps Call on a discovered peer whose session is still coming
     * up), so invites wait up to 2 s for the session the way the holder does; anything else
     * sends on a live LAN session first and falls back to authenticated Hub off-LAN signaling when configured.
     */
    private suspend fun sendCallFrame(
        network: JvmWsFlashNetwork,
        peerId: String,
        frame: CallWireFrame,
    ): Boolean {
        val encoded = CallFrameCodec.encode(frame)
        var session = network.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
        if (session == null && (frame is CallWireFrame.Invite || frame is CallWireFrame.GroupInvite)) {
            // Audit B2: already suspend — suspend for the session, never block the caller's thread.
            withTimeoutOrNull(2000L) {
                network.activeSessions.first { sessions ->
                    sessions.containsKey(FlashDeviceId(peerId))
                }
            }
            session = network.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
        }
        if (session != null) {
            session.connection.sendTextAsync(encoded)
            FlashLog.i(TAG_WS, "Call sendFrame action=${frame.javaClass.simpleName} peer=$peerId (hasSession=true)")
            return true
        }
        val hub = enterpriseHubRef
        val iceCfg = if (hub != null && hub.relay.state.value.canSend) hub.ensureFreshCallIceConfig() else null
        val offLanCaps = CallRouteCapabilities(
            isDirectLanReachable = false,
            isHubConnected = hub?.relay?.state?.value?.canSend == true,
            hubSupportsOffLanCalling = iceCfg?.offLanCallingSupported == true,
            peerSupportsOffLanCalling = (enterpriseTrustStore.isEnrolled && orgPeerResolverRef?.isOrgPeer(peerId) == true) ||
                hub?.hubOnlinePeerIds?.value?.contains(peerId) == true,
            isPeerRevoked = trustStore.isRevoked(FlashDeviceId(peerId)) ||
                (enterpriseTrustStore.isEnrolled && orgPeerResolverRef?.isRevokedColleague(peerId) == true),
            mediaPolicy = parseCallMediaPathPolicy(iceCfg?.mediaPolicy),
            iceServers = iceCfg?.iceServers.orEmpty()
                .filter { it.urls.isNotEmpty() }
                .map { CallIceServerSpec(it.urls, it.username, it.credential) },
            userRelayOnly = _settings.value.callsRelayOnly,
        )
        if (hub != null && offLanCaps.evaluateOffLanEligibility() is OffLanCallEligibility.Supported) {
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
            FlashLog.i(TAG_WS, "Call sendFrame via Hub off-LAN action=${frame.javaClass.simpleName} peer=$peerId sent=$sent")
            return sent
        }
        FlashLog.i(TAG_WS, "Call sendFrame action=${frame.javaClass.simpleName} peer=$peerId no session")
        return false
    }

    /**
     * Outbound chat frame → text, mirroring `Flash.kt`'s `sendChatFrame`: the five
     * direct-chat families through the shared codec, delete through its own. Blocking
     * `sendText`, like the app host — the caller is the repository's IO-scoped send.
     */
    private fun sendChatFrame(
        network: JvmWsFlashNetwork,
        targetDeviceId: String,
        wireFrame: MessageWireFrame,
    ): Boolean {
        val session = network.activeSessions.value[FlashDeviceId(targetDeviceId)] as? WsSession
            ?: return false
        if (wireFrame is MessageWireFrame.Look && "lk1" !in session.peer.features) return false
        val frameText = when (wireFrame) {
            is MessageWireFrame.DeleteForEveryone -> DirectMessageActionCodec.encode(wireFrame)
            is MessageWireFrame.Look,
            is MessageWireFrame.TextMessage,
            is MessageWireFrame.DeliveryReceipt,
            is MessageWireFrame.ReadReceipt,
            is MessageWireFrame.ReactionFrame,
            is MessageWireFrame.TypingFrame -> ChatTextFrameCodec.encode(wireFrame) ?: return false
        }
        val sessionKey = trustStore.getSessionKey(FlashDeviceId(targetDeviceId))
        val wirePayload = if (sessionKey != null) {
            E2eFrameCodec.encryptToWireFrame(frameText, sessionKey)
        } else {
            frameText
        }
        return session.connection.sendText(wirePayload)
    }

    internal companion object {
        init {
            registerFactory()
        }

        /** How long a shutdown waits for discovery, and separately for the network, to stop. */
        const val SUBSYSTEM_STOP_TIMEOUT_MS: Long = 10_000L

        /** How long detaching the calling engine waits for the hang-up of a call in progress. */
        const val CALL_END_TIMEOUT_MS: Long = 3_000L

        /** D9: how long a shutdown waits for the settings writer before writing what is left itself. */
        const val SETTINGS_FLUSH_TIMEOUT_MS: Long = 2_000L

        /** State directories owned by an engine built through [FlashDesktop.create], released by close(). */
        private val liveStateDirs = ConcurrentHashMap<String, DesktopEngine>()

        /**
         * Test-only overrides for the engine [FlashDesktop.create] builds, so a test can use a temporary state
         * directory, the pass-through identity vault and a fake microphone instead of the developer's real
         * `~/.flash`, DPAPI and sound card. Production never sets it.
         */
        internal class FactoryOptions(
            val stateDir: File? = null,
            val identityVault: com.transfer.flash.core.security.identity.IdentityKeyVault? = null,
            val pttAudio: PttAudioPlatform? = null,
        )

        @Volatile
        internal var factoryOptions: FactoryOptions? = null

        /**
         * Registers [FlashDesktop]'s engine factory. Runs when this class loads (that is how `FlashDesktop.create`
         * finds it by reflection) and can be called again after `FlashDesktop.resetForTesting()`, since a class
         * initialiser runs only once per class loader.
         */
        internal fun registerFactory() {
            FlashDesktop.registerFactory { config -> createFromConfig(config) }
            FlashDesktop.registerIdentityDeleter { namespace -> deleteIdentityDir(namespace) }
        }

        /** The state directory for [namespace] under [base]: `identities/<hash>`; [base] itself for the default. */
        internal fun stateDirFor(base: File, namespace: String?): File =
            if (namespace == null) base else File(File(base, "identities"), com.transfer.flash.core.engine.FlashIdentityNamespace.hash(namespace))

        private fun deleteIdentityDir(namespace: String): Boolean {
            val dir = stateDirFor(factoryOptions?.stateDir ?: DesktopPaths.stateDir(), namespace)
            val key = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }
            return synchronized(liveStateDirs) {
                val owner = liveStateDirs[key]
                check(owner == null || owner.closed) { "Close the engine for this identityNamespace before deleting it." }
                !dir.exists() || dir.deleteRecursively()
            }
        }

        /**
         * Builds and starts the engine for [FlashDesktop.create]. Refuses a second live engine on the same state
         * directory (shared identity, encrypted chat database and port) with an [IllegalStateException]; the
         * directory is released when that engine is closed.
         */
        private fun createFromConfig(config: FlashConfig): DesktopEngine {
            val options = factoryOptions
            val stateDir = stateDirFor(options?.stateDir ?: DesktopPaths.stateDir(), config.identityNamespace)
            val key = runCatching { stateDir.canonicalPath }.getOrElse { stateDir.absolutePath }
            val engine = synchronized(liveStateDirs) {
                val owner = liveStateDirs[key]
                check(owner == null || owner.closed) {
                    "Another DesktopEngine already owns the state directory $key; close it (FlashEngine.close()) " +
                        "before FlashDesktop.create() builds a second one on the same identity, database and port."
                }
                DesktopEngine(
                    receivedRoot = config.receivedFilesPath?.let { File(it) },
                    stateDir = stateDir,
                    identityVault = options?.identityVault ?: DesktopVaults.forCurrentOs(stateDir),
                    pttAudio = options?.pttAudio ?: platformPttAudio(),
                    displayName = config.displayName,
                    autoAcceptIncoming = config.autoAcceptIncoming,
                    enableResume = config.enableResume,
                    trustPolicy = config.trustPolicy,
                    enableAppData = config.enableAppData,
                ).also { liveStateDirs[key] = it }
            }
            try {
                engine.start()
            } catch (failure: Throwable) {
                engine.close()
                throw failure
            }
            return engine
        }

        /**
         * Strips anything that could escape the intended directory (AGENTS.md §19) or cause NTFS/filesystem errors.
         * Preserves Unicode (ERROR-093 / TXT-09), spaces, file extensions on truncation (TXT-10), and guards Windows
         * reserved device names (TXT-11).
         */
        internal fun sanitize(component: String): String =
            FlashPathSanitizer.sanitize(component)

        /**
         * Sanitizes a relative file path (potentially with subdirectories from a folder transfer)
         * while strictly guarding against path traversal (AGENTS.md §19).
         */
        internal fun sanitizeRelativePath(raw: String): String =
            FlashPathSanitizer.sanitizeRelativePath(raw, File.separator)

        /** AGENTS.md §24 tag for the WS mesh; matches the app host's `TAG_WS`. */
        const val TAG_WS = "WS"

        /** E1: shown in place of the chat list when the chat database could not be opened. */
        const val CHATS_UNAVAILABLE_MESSAGE: String =
            "Your chats are still saved on this computer, but Flash couldn't open them this time. " +
                "Nothing has been deleted. Quit Flash and open it again."

        /** AGENTS.md §24 tag for Discovery; matches the app host's `TAG_DISCOVERY`. */
        const val TAG_DISCOVERY = "DISCOVERY"
    }

    // The receive pipeline is assembled inside [assemble] but stored here so the private
    // routing helpers above can reach it without threading it through every call.
    @Volatile
    private var receivePipeline: ReceivePipeline? = null

    /** The bound WS port, kept so a rename can re-advertise without a restart. */
    @Volatile
    private var advertisedPort: Int = 0

    /** The WebSocket port the boot bound (0 until it has), for tests that check a close released it. */
    internal val boundPort: Int get() = advertisedPort
}

/**
 * The live session a stream channel rides. A NAMED peer without a session gets nothing (RVW22 F17): falling back to any
 * connected peer sent data sealed for one device over another device's socket. Only an unnamed channel may take the first.
 */
internal fun <S> selectStreamSession(active: Map<FlashDeviceId, S>, peerDeviceId: String?): S? =
    if (peerDeviceId == null) {
        active.values.firstOrNull()
    } else {
        active[FlashDeviceId(peerDeviceId)]
    }

/**
 * Teardown shared by the desktop peer-disconnect path: drops every inbound transfer the peer owns.
 *
 * Kept as a top-level function so the map/handle cleanup is covered by a focused JVM test without
 * booting the whole desktop engine. `onTransferFailed` publishes the row state; the chunk rows are
 * not touched here, because they are the resume state a later retry uses.
 *
 * @return the transfer ids that were failed, in map iteration order.
 */
internal fun failInboundTransfersForPeer(
    peerDeviceId: String,
    incomingOwners: MutableMap<String, String>,
    receivePipeline: ReceivePipeline?,
    openHandles: MutableMap<String, RandomAccessSinkHandle>,
    incomingMeta: MutableMap<String, ChunkFrame.FileStart>,
    receivedPaths: MutableMap<String, String>,
    onTransferFailed: (String) -> Unit,
): List<String> {
    val ids = incomingOwners.filterValues { it == peerDeviceId }.keys.toList()
    for (transferId in ids) {
        receivePipeline?.cancelSession(transferId)
        openHandles.remove(transferId)?.let { handle -> runCatching { handle.close() } }
        incomingMeta.remove(transferId)
        receivedPaths.remove(transferId)
        incomingOwners.remove(transferId)
        onTransferFailed(transferId)
    }
    return ids
}

/**
 * Desktop implementation of the positional half of [FileSourceOpener] (ADR-252).
 *
 * The desktop app produces a `file:` URI for anything it hands to a transfer and a raw absolute
 * path for the direct-IP / CLI paths. Both resolve to the same [java.io.File], and the fallback to
 * `java.io.File(uriString)` is deliberate: a path that merely looks like a URI keeps working
 * exactly as it did before this seam existed.
 *
 * Internal and top-level so the resolution and the offset read can be tested without booting the
 * engine (`DesktopOutboundTransferTest`).
 */
internal object DesktopTransferSources {

    /** Resolves [uriString] the way the desktop app always has: `file:` URI first, raw path otherwise. */
    fun resolve(uriString: String): java.io.File = runCatching {
        if (uriString.startsWith("file:", ignoreCase = true)) {
            java.io.File(java.net.URI(uriString))
        } else {
            java.io.File(uriString)
        }
    }.getOrElse {
        java.io.File(uriString)
    }

    /** Sequential open — unchanged behaviour for every existing caller. */
    fun open(uriString: String): Source =
        FileSystem.SYSTEM.source(resolve(uriString).absolutePath.toPath())

    /**
     * Positional open. Null on any failure (missing file, unreadable path, offset past EOF), which
     * callers read as "cannot seek" and answer with the linear skip rather than a failed transfer.
     */
    fun openAt(uriString: String, byteOffset: Long): Source? = runCatching {
        FileSystem.SYSTEM.openSourceAt(resolve(uriString).absolutePath.toPath(), byteOffset)
    }.getOrNull()
}

/**
 * The camera profile for a desktop 1:1 call (audit 2026-12-04 §3 item 1): the pinned tier's, or
 * MEDIUM when no tier is pinned, including on the VP8 fallback path. A computer detected below MEDIUM sends what its
 * own tier allows (ERROR-1171); a fast one still needs the person to pick High for more than MEDIUM.
 */
internal fun desktopCallVideoProfile(
    pinned: FlashPerformanceMode?,
    detected: FlashPerformanceMode = DesktopPerformance.detected.mode,
): com.transfer.flash.core.common.perf.FlashVideoProfile =
    (pinned ?: minOf(detected, FlashPerformanceMode.MEDIUM)).video
