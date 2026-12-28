@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.di

import android.content.Context
import android.util.Log
import com.transfer.flash.core.common.perf.AndroidDeviceProfile
import com.transfer.flash.core.common.perf.FlashPerformanceClassifier
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.common.perf.FlashPerformanceVerdict
import com.transfer.flash.core.discovery.core.CompositeDiscovery
import com.transfer.flash.core.messaging.FlashChatRepository
import com.transfer.flash.core.network.FlashNetwork
import com.transfer.flash.core.transfer.FlashTransferRepository
import com.transfer.flash.debug.DiscoveryEngineHolder
import com.transfer.flash.identity.AppIdentity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Production composition seam over the WebSocket mesh stack (Phase-4 UI wiring, path A).
 *
 * The full transport stack — [FlashNetwork] + [FlashChatRepository] + [FlashTransferRepository]
 * plus the inbound/outbound framing collectors — is assembled inside [DiscoveryEngineHolder]
 * (historically reachable only from the Dev Console and background service). This facade is the
 * single injectable entry point that boots that holder from the app lifecycle and republishes its
 * subsystems, so the Compose shell can bind to real data instead of the sample/hardcoded state.
 *
 * Booting is idempotent: [DiscoveryEngineHolder.ensureStarted] serializes start/stop under its own
 * mutex and returns the already-running engine on repeat calls, so the Dev Console, the background
 * service, and this facade all share the same singletons — there is never a second WS server or a
 * duplicate NSD engine.
 *
 * The subsystem accessors are null until [ready] flips true; callers observe [ready] and read the
 * accessors only once booted (the holder sets `current*()` before `ensureStarted` returns, so a
 * `ready == true` observation always sees non-null subsystems).
 */
@Singleton
class AppEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:AppScope private val scope: CoroutineScope,
) {
    private val _ready = MutableStateFlow(false)

    /** Flips true once [DiscoveryEngineHolder.ensureStarted] has fully booted the stack. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _startError = MutableStateFlow<Throwable?>(null)

    /**
     * Non-null when the most recent [start] attempt failed (e.g. discovery rejected before
     * permissions are granted). The shell can surface this instead of the app crashing; a later
     * successful [start] clears it. Permission gating / retry is the caller's concern (Phase 4).
     */
    val startError: StateFlow<Throwable?> = _startError.asStateFlow()

    private val startMutex = Mutex()

    /** Real Room-backed chat repository, or null before [start] completes. */
    val chats: FlashChatRepository? get() = DiscoveryEngineHolder.currentChats()

    /** Real chunked-transfer repository, or null before [start] completes. */
    val transfers: FlashTransferRepository? get() = DiscoveryEngineHolder.currentTransfers()

    /** Live WebSocket mesh network, or null before [start] completes. */
    val network: FlashNetwork? get() = DiscoveryEngineHolder.currentNetwork()

    /** Composite discovery engine, or null before [start] completes. */
    val discovery: CompositeDiscovery? get() = DiscoveryEngineHolder.current()

    /**
     * Manual reconnect behind the chat connection banner's Retry button: restarts discovery
     * browsing and forces an immediate auto-connect sweep of every discovered peer without a live
     * session. Returns false when the stack has not booted yet (nothing to retry).
     */
    fun reconnectNow(): Boolean = DiscoveryEngineHolder.reconnectNow()

    /** Device-to-device pairing coordinator (Nearby Pair/Chat + trust store), or null before [start]. */
    val pairing: com.transfer.flash.pairing.PairingCoordinator? get() = DiscoveryEngineHolder.currentPairing()

    /** WebRTC voice/video calling contract (C7 / ADR-025), or null before [start]. */
    val calls: com.transfer.flash.core.calling.FlashCalling? get() = DiscoveryEngineHolder.currentCalling()

    /** Group swarm file transfer facade (SW-8), or null when not attached. */
    val swarm: com.transfer.flash.core.swarm.api.FlashSwarm? get() = DiscoveryEngineHolder.currentSwarm()

    /** Enterprise trust store managing device credentials and pinned root certificates. */
    val enterpriseTrustStore: com.transfer.flash.core.security.enterprise.EnterpriseTrustStore?
        get() = DiscoveryEngineHolder.currentEnterpriseTrustStore()

    /** The organisation hub (enrolment, session, directory, relay, live status), or null while the engine is stopped. */
    val enterpriseHub: com.transfer.flash.core.enterprise.EnterpriseHub?
        get() = DiscoveryEngineHolder.currentEnterpriseHub()

    /** "Find an organisation" (UI-080), or null while the engine is stopped and in a build with no organisation list. */
    val orgOnboarding: com.transfer.flash.core.enterprise.orgs.OrgOnboarding?
        get() = DiscoveryEngineHolder.currentOrgOnboarding()

    /** The user's opt-in to let the hub carry readable chat content (default off). */
    val hubContentViaHub: kotlinx.coroutines.flow.StateFlow<Boolean>
        get() = DiscoveryEngineHolder.hubContentViaHub()

    fun setHubContentViaHub(enabled: Boolean) = DiscoveryEngineHolder.setHubContentViaHub(enabled)

    /** HR7: user toggle for title-only system notifications on new announcements. */
    val announcementNotifications: kotlinx.coroutines.flow.StateFlow<Boolean>
        get() = DiscoveryEngineHolder.announcementNotifications()

    fun setAnnouncementNotifications(enabled: Boolean) = DiscoveryEngineHolder.setAnnouncementNotifications(enabled)

    fun isOrgPeer(deviceId: String): Boolean = DiscoveryEngineHolder.isOrgPeer(deviceId)

    fun isKnownColleague(deviceId: String): Boolean = DiscoveryEngineHolder.isKnownColleague(deviceId)

    fun hasAuthenticatedOrgSession(deviceId: String): Boolean =
        network?.activeSessions?.value?.containsKey(com.transfer.flash.core.common.model.FlashDeviceId(deviceId)) == true && isOrgPeer(deviceId)

    /** Device hardware cryptographic provider. */
    val crypto: com.transfer.flash.core.security.crypto.FlashCrypto?
        get() = DiscoveryEngineHolder.currentCrypto()

    /** Prepares a local file for swarm streaming, or null if swarm is disabled or preparation fails. */
    suspend fun prepareSwarmOrigin(
        groupId: String,
        messageId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        uri: String,
    ): Pair<com.transfer.flash.core.swarm.model.SwarmManifest, String>? =
        DiscoveryEngineHolder.prepareSwarmOrigin(groupId, messageId, fileName, mimeType, sizeBytes, uri)

    /** Sends a group file through the hub for the members the direct pipeline could not reach; the hub transfer id, or null. */
    suspend fun sendGroupFileThroughHub(
        groupId: String,
        messageId: String,
        uri: String,
        fileName: String,
        sizeBytes: Long,
        recipients: List<String>,
    ): String? = DiscoveryEngineHolder.sendGroupFileThroughHub(groupId, messageId, uri, fileName, sizeBytes, recipients)

    /** Peer features (such as "sw1") advertised by a connected session peer. */
    fun peerFeatures(peerId: String): Set<String> =
        network?.activeSessions?.value?.get(com.transfer.flash.core.common.model.FlashDeviceId(peerId))?.peer?.features.orEmpty()

    /** Ensures a live LAN session exists with [deviceId] within the bounded urgent-dial budget. */
    suspend fun ensurePeerSession(deviceId: String): Boolean =
        DiscoveryEngineHolder.ensurePeerSession(deviceId)

    // Local identity is read from the same persisted store the holder advertises with, so the
    // Nearby "this device" card matches what peers actually see.
    //
    // Resolved exactly once. The store mints *and persists* both values on its first read, so this
    // is available and correct long before start() runs — and nothing in the app ever rewrites it
    // (updateFriendlyName has no production caller), so it is process-stable. Caching the pair here
    // keeps the settings and Nearby models off a SharedPreferences lookup plus two allocations on
    // every recomposition; they used to call through on each read.
    private val localIdentity: Pair<String, String> by lazy {
        AppIdentity(context).let { it.deviceId to it.friendlyName }
    }

    /** This device's stable id (matches the discovery-advertised id in the normal, non-blank case). */
    val localDeviceId: String get() = localIdentity.first

    /** This device's advertised friendly name. */
    val localFriendlyName: String get() = DiscoveryEngineHolder.currentFriendlyName() ?: localIdentity.second

    /**
     * #14: persisted user settings (theme / haptics / dynamic accent / background transfers /
     * display name). Backed by Preferences DataStore in the app files dir; a process-wide singleton
     * per file (constructing a second for the same file throws), so it lives on this @Singleton.
     */
    val settingsStore: com.transfer.flash.core.persistence.settings.FlashSettingsDataStore by lazy {
        com.transfer.flash.core.persistence.settings.FlashSettingsDataStore(
            produceFile = { java.io.File(context.filesDir, "flash_settings.preferences_pb") },
            scope = scope,
        )
    }

    /** #14: real app version from the package manifest (replaces the hardcoded "dev" About line). */
    val appVersionName: String
        get() = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "dev"

    /**
     * ERROR-033: what this device's hardware says its tier should be, classified once per process.
     *
     * Lazy rather than eager because the read walks `MediaCodecList`, which is cheap but not free,
     * and nothing needs it until the first UI composition or the first call. Not persisted: a
     * device that gains a capability, or an OEM update that fixes an under-reported `totalMem`,
     * should be re-read on the next launch rather than remembered forever.
     */
    val detectedPerformance: FlashPerformanceVerdict by lazy {
        FlashPerformanceClassifier.classify(AndroidDeviceProfile.read(context)).also {
            Log.i(
                TAG_PERF,
                "Performance tier detected=${it.mode} reason=${it.reason} " +
                    "video=${it.mode.video.label} ptime=${it.mode.voice.ptimeMs}ms",
            )
        }
    }

    /**
     * The tier actually in force: the user's pin if they made one, otherwise [detectedPerformance].
     *
     * Eagerly started so the value is available to the theme on the very first composition — a
     * tier that arrived one frame late would animate once and then stop, which reads as a glitch.
     * The seed is the detected tier, so the only window in which this can be "wrong" is between
     * process start and DataStore's first emission, and in that window it is wrong in the
     * direction of the hardware rather than of a stale pin.
     *
     * `by lazy` so that constructing this @Singleton stays free of the codec-list walk; [start]
     * touches it from a background coroutine, which in practice is what pays for it.
     */
    val performanceMode: StateFlow<FlashPerformanceMode> by lazy {
        settingsStore.performanceMode
            .map { pinned -> pinned ?: detectedPerformance.mode }
            .stateIn(scope, SharingStarted.Eagerly, detectedPerformance.mode)
    }

    /**
     * Idempotently boots the transport stack on [scope]. Safe to call from every composition /
     * lifecycle entry — the first call wins, later calls no-op once [ready] is set. Boot failures
     * are captured into [startError] rather than thrown, so a discovery-permission rejection can
     * never crash the app from this launch path; permission gating is handled by the caller (Phase 4).
     */
    fun start() {
        scope.launch {
            startMutex.withLock {
                if (_ready.value) return@withLock
                // ERROR-034: clear a previous failure *before* retrying, not only on success. The
                // chat tab renders its error state off this flow and offers a retry that calls back
                // in here; leaving the stale Throwable set would keep the error visible for the
                // whole retry, making the button look inert.
                _startError.value = null
                // ERROR-033: resolve the tier BEFORE the engine is built. Everything downstream
                // reads it through a lambda, so a late value would still be picked up, but
                // WsFlashNetwork logs its keepalive cadence at construction and a call placed in
                // the first second should not be the one that gets HIGH-tier defaults by accident.
                // This is also what pays for the codec-list walk on a background thread rather
                // than on the first composition.
                DiscoveryEngineHolder.performanceMode = performanceMode.value
                DiscoveryEngineHolder.lookStore = settingsStore
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val (global, custom, overrides) = settingsStore.wallpaperSettings.first()
                        com.transfer.flash.ui.chat.FlashPhotoFiles.cleanup(
                            java.io.File(context.filesDir, "wallpapers"), global, custom, overrides,
                        )
                    }
                }
                val isSwarmEnabled = runCatching { settingsStore.groupSwarmEnabled.first() }.getOrDefault(true)
                DiscoveryEngineHolder.groupSwarmEnabled = isSwarmEnabled
                val isBackgroundTransfers = runCatching { settingsStore.backgroundTransfers.first() }.getOrDefault(false)
                // ADR-232 / OPT-O13-02: this is the single writer of the opt-in, and it also leaves the
                // cold-process copy the keepalive worker and a regenerated service read.
                DiscoveryEngineHolder.setBackgroundTransfers(context, isBackgroundTransfers)
                // TGFIX finding 1 / ADR-381: the relay-only switch is known BEFORE the engine boots, and
                // a failed read leaves it unknown, which the call resolver treats as ON (fail closed).
                runCatching { settingsStore.callsRelayOnly.first() }
                    .onSuccess { DiscoveryEngineHolder.setRelayOnlyCalls(context, it) }
                val result = runCatching { DiscoveryEngineHolder.ensureStarted(context) }
                result
                    .onSuccess {
                        DiscoveryEngineHolder.onLocalNameAdopted = { cleaned ->
                            scope.launch { settingsStore.setDisplayName(cleaned) }
                        }
                        if (DiscoveryEngineHolder.currentEnterpriseTrustStore()?.isDeviceNameLocked() == true) {
                            DiscoveryEngineHolder.currentFriendlyName()?.let { lockedName ->
                                scope.launch { settingsStore.setDisplayName(lockedName) }
                            }
                        }
                        // Bug 3: mirror auto-download settings into the holder so the
                        // auto-accept policy in handleInboundBinary can read them without
                        // a reference to the DataStore.
                        scope.launch {
                            settingsStore.autoDownloadVoice.collect { DiscoveryEngineHolder.autoDownloadVoice = it }
                        }
                        scope.launch {
                            settingsStore.autoDownloadImage.collect { DiscoveryEngineHolder.autoDownloadImage = it }
                        }
                        scope.launch {
                            settingsStore.autoDownloadVideo.collect { DiscoveryEngineHolder.autoDownloadVideo = it }
                        }
                        scope.launch {
                            settingsStore.autoDownloadFile.collect { DiscoveryEngineHolder.autoDownloadFile = it }
                        }
                        // ERROR-031 / D8: same mirroring for the call-quality preference, read by
                        // CallCoordinator through a lambda so core:calling stays persistence-free.
                        scope.launch {
                            settingsStore.prioritiseVoiceQuality.collect {
                                DiscoveryEngineHolder.prioritiseVoiceQuality = it
                            }
                        }
                        scope.launch {
                            settingsStore.swarmHelpShare.collect { DiscoveryEngineHolder.swarmHelpShare = it }
                        }
                        scope.launch {
                            settingsStore.swarmKeepFinishedFiles.collect { DiscoveryEngineHolder.swarmKeepFinishedFiles = it }
                        }
                        scope.launch {
                            settingsStore.smallerVideoForMany.collect {
                                DiscoveryEngineHolder.smallerVideoForMany = it
                            }
                        }
                        // "Calls only through a relay": read by the call ICE resolver at each call start, so a
                        // change reaches the next call without a restart (a live call keeps its policy,
                        // ADR-381). Each value also refreshes the cold-process copy a background boot reads.
                        scope.launch {
                            settingsStore.callsRelayOnly.collect {
                                DiscoveryEngineHolder.setRelayOnlyCalls(context, it)
                            }
                        }
                        scope.launch {
                            settingsStore.backgroundTransfers.collect {
                                DiscoveryEngineHolder.setBackgroundTransfers(context, it)
                            }
                        }
                        // ERROR-033: same mirroring for the performance tier, read by
                        // CallCoordinator and WsFlashNetwork through lambdas.
                        scope.launch {
                            performanceMode.collect { DiscoveryEngineHolder.performanceMode = it }
                        }
                        _startError.value = null
                        _ready.value = true
                    }
                    .onFailure { _startError.value = it }
            }
        }
    }

    private companion object {
        const val TAG_PERF = "FlashPerf"
    }
}
