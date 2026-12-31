@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.engine

import com.transfer.flash.core.persistence.db.runInWriteTransaction
import android.content.Context
import android.util.Log
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashDeviceKind
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.common.protocol.FlashTextFraming
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.result.runSuspendCatching
import com.transfer.flash.core.discovery.core.CompositeDiscovery
import com.transfer.flash.core.discovery.core.FlashAdvertisedIdentity
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.core.discovery.core.StandardEndpointDirectory
import com.transfer.flash.core.discovery.nsd.BuildNsdApiLevel
import com.transfer.flash.core.discovery.nsd.NsdTransport
import com.transfer.flash.core.engine.store.EncryptedDatabaseRecovery
import com.transfer.flash.core.engine.store.RoomRememberedEndpointStore
import com.transfer.flash.core.engine.store.RoomTransferStore
import com.transfer.flash.core.enterprise.HubGroupRosters
import com.transfer.flash.core.enterprise.HubRevocationCache
import com.transfer.flash.core.enterprise.HubRevocationGossip
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.messaging.DefaultPeerNameDirectory
import com.transfer.flash.core.messaging.RealFlashChatRepository
import com.transfer.flash.core.messaging.refreshPeerNameIfChanged
import com.transfer.flash.core.messaging.protocol.ChatTextFrameCodec
import com.transfer.flash.core.security.crypto.E2eFrameCodec
import com.transfer.flash.core.messaging.protocol.DirectMessageActionCodec
import com.transfer.flash.core.messaging.protocol.GroupFrameCodec
import com.transfer.flash.core.messaging.protocol.GroupWireFrame
import com.transfer.flash.core.messaging.protocol.dialsOnDemand
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.network.bridge.DiscoveryRouteBinder
import com.transfer.flash.core.network.mode.ConnectionModeController
import com.transfer.flash.core.network.mode.ConnectionModePolicy
import com.transfer.flash.core.network.mode.LinkView
import com.transfer.flash.core.network.planner.AutoConnector
import com.transfer.flash.core.network.planner.ConnectionPlanner
import com.transfer.flash.core.network.presence.PresenceCodec
import com.transfer.flash.core.network.presence.PresenceExchange
import com.transfer.flash.core.network.presence.PresenceLocalView
import com.transfer.flash.core.network.remembered.RememberedRoutes
import com.transfer.flash.core.security.crypto.FlashFingerprint
import com.transfer.flash.core.network.datachannel.DataChannelClient
import com.transfer.flash.core.network.datachannel.DataChannelServer
import com.transfer.flash.core.network.ws.WsFlashNetwork
import com.transfer.flash.core.network.ws.WsSession
import com.transfer.flash.core.persistence.settings.FlashSettingsDataStore
import com.transfer.flash.core.ptt.PttSessionEngine
import com.transfer.flash.core.network.tls.TlsOptions
import com.transfer.flash.core.network.tls.TofuPinVerifier
import com.transfer.flash.core.network.tls.TransportSecurityUnavailableException
import com.transfer.flash.core.network.tls.requireTransportSecurity
import com.transfer.flash.core.security.crypto.KeystoreFlashCrypto
import com.transfer.flash.core.security.pairing.FlashPairingCoordinator
import com.transfer.flash.core.security.pairing.FlashPairingFrame
import com.transfer.flash.core.security.pairing.PairingWireCodec
import com.transfer.flash.core.security.crypto.SecureBinaryFrameCodec
import com.transfer.flash.core.security.identity.AndroidPreferencesIdentityStore
import com.transfer.flash.core.security.trust.AndroidPreferencesTrustStore
import com.transfer.flash.core.security.trust.FlashTrustStore
import java.security.KeyStore
import java.security.SecureRandom
import com.transfer.flash.core.transfer.FileSourceOpener
import com.transfer.flash.core.transfer.RealFlashTransferRepository
import com.transfer.flash.core.transfer.SourceIdentity
import com.transfer.flash.core.transfer.SourceIdentityProvider
import com.transfer.flash.core.transfer.chunked.ChunkFrame
import com.transfer.flash.core.transfer.chunked.ReceivePipeline
import com.transfer.flash.core.transfer.chunked.RejectReason
import com.transfer.flash.core.transfer.multistream.StreamChannel
import com.transfer.flash.core.transfer.policy.FileRandomAccessSinkHandle
import com.transfer.flash.core.transfer.policy.RandomAccessChunkSink
import com.transfer.flash.core.transfer.policy.RandomAccessSinkHandle
import com.transfer.flash.core.transfer.policy.TransferReconnectResumePolicy
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.Source
import okio.source

/**
 * Android compatibility overload for [FlashConfig] accepting a [File] destination directory.
 */
public fun FlashConfig(
    displayName: String? = null,
    enableResume: Boolean = true,
    autoAcceptIncoming: Boolean = false,
    receivedFilesDir: File?,
): FlashConfig = FlashConfig(
    displayName = displayName,
    enableResume = enableResume,
    autoAcceptIncoming = autoAcceptIncoming,
    receivedFilesPath = receivedFilesDir?.absolutePath,
)

/**
 * Android compatibility accessor for [FlashConfig.receivedFilesPath] as a [File].
 */
public val FlashConfig.receivedFilesDir: File?
    get() = receivedFilesPath?.let { File(it) }

/**
 * Android compatibility `copy` taking a [File], for callers of the former
 * `FlashConfig.copy(receivedFilesDir = ...)`. [receivedFilesDir] has no default on purpose, so the
 * member `copy` (path-based) still handles every call that does not name it.
 */
public fun FlashConfig.copy(
    receivedFilesDir: File?,
    displayName: String? = this.displayName,
    enableResume: Boolean = this.enableResume,
    autoAcceptIncoming: Boolean = this.autoAcceptIncoming,
): FlashConfig = copy(
    displayName = displayName,
    enableResume = enableResume,
    autoAcceptIncoming = autoAcceptIncoming,
    receivedFilesPath = receivedFilesDir?.absolutePath,
)


/**
 * One-call entry point that assembles a fully-wired [FlashEngine] (ADR-010 / Phase 5 Task 5.1).
 *
 * ```kotlin
 * val engine = Flash.create(context, FlashConfig(autoAcceptIncoming = true))
 * // …observe engine.discovery.discoveredEndpoints, then:
 * engine.transfers.sendFile(peerDevice, uri, "photo.jpg", sizeBytes)
 * engine.close() // in onDestroy / ViewModel.onCleared
 * ```
 *
 * All subsystems share one [CoroutineScope]; [FlashEngine.close] cancels it and releases the
 * NSD/Wi-Fi/data-channel/DB resources. Advanced users may instead hand-assemble the concrete
 * `Default*`/`Real*` impls and [DefaultFlashEngine] directly.
 *
 * Construction opens the encrypted database synchronously, so call this off the main thread. The
 * network server, NSD advertising/browsing, data-channel server, and proactive auto-connect start
 * asynchronously on the shared scope right after this returns.
 */
public object Flash {

    /**
     * Builds and starts a fully-wired engine. See [Flash] for the lifecycle contract.
     *
     * @throws TransportSecurityUnavailableException when the TLS identity cannot be built after a
     * retry. The engine never starts without TLS; there is no plaintext fallback (audit S3).
     */
    public fun create(context: Context, config: FlashConfig = FlashConfig()): FlashEngine {
        val appContext = context.applicationContext
        val names = AndroidIdentityNames.of(config.identityNamespace)
        val namespaced = config.identityNamespace != null
        if (namespaced) {
            check(openNamespaces.add(names.suffix)) {
                "An engine for this identityNamespace is already open; close it before creating another."
            }
        }
        val release = { if (namespaced) openNamespaces.remove(names.suffix) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        return try {
            Wiring(appContext, config, scope, names, onClosed = { release() }).build()
        } catch (failure: Throwable) {
            release()
            throw failure
        }
    }

    /** Namespaces ([FlashConfig.identityNamespace]) with an open engine. */
    private val openNamespaces: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Permanently deletes one [FlashConfig.identityNamespace]'s Flash storage: its identity and database
     * keys, device id, pins, trust, enterprise enrolment, chat database and settings. Peers will see a
     * new device the next time that namespace is used. Received files are left alone.
     *
     * The default identity (no namespace) cannot be deleted this way.
     *
     * @return true when everything is gone (also when there was nothing to delete).
     * @throws IllegalArgumentException when [namespace] is blank.
     * @throws IllegalStateException while an engine for [namespace] is open.
     */
    public fun deleteIdentity(context: Context, namespace: String): Boolean {
        val names = AndroidIdentityNames.of(namespace)
        check(names.suffix !in openNamespaces) { "Close the engine for this identityNamespace before deleting it." }
        val appContext = context.applicationContext
        var complete = true
        runCatching {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            names.allKeyAliases.forEach { if (keyStore.containsAlias(it)) keyStore.deleteEntry(it) }
        }.onFailure {
            complete = false
            Log.w(TAG, "deleteIdentity: keystore entries not removed", it)
        }
        names.allPrefs.forEach { if (!appContext.deleteSharedPreferences(it)) complete = false }
        val dbFile = appContext.getDatabasePath(names.databaseName)
        appContext.deleteDatabase(names.databaseName)
        // Quarantined copies of an unreadable database (EncryptedDatabaseRecovery) belong to this identity too.
        dbFile.parentFile?.listFiles { f -> f.name.startsWith(names.databaseName + ".unrecoverable-") }?.forEach { it.delete() }
        if (dbFile.exists()) complete = false
        val settings = File(appContext.filesDir, names.settingsFile)
        if (settings.exists() && !settings.delete()) complete = false
        val hub = File(appContext.noBackupFilesDir, names.hubRevocationsDir)
        if (hub.exists() && !hub.deleteRecursively()) complete = false
        return complete
    }
}

private const val TAG = "FlashEngine"
private const val XFER_PREFIX = "FLASH_XFER"

/**
 * Delay between a session coming up and auto-resume re-offering on it: long enough for two-way-dial
 * glare to have been resolved, negligible next to the outage that failed the transfer.
 */
private const val SETTLE_BEFORE_RESUME_MS = 750L

/**
 * True when [text] is a calling-signaling frame (`FLASH_CALL …`, ADR-025) — the recognition half of
 * the facade's call routing, and the reason a call frame can never fall through into the chat,
 * transfer or PTT parsers whether or not an engine is attached.
 *
 * A prefix test rather than `CallFrameCodec.decode` on purpose: the codec lives in `:core:calling`,
 * which this module depends on with `compileOnly`, so a consumer that never attaches calling has no
 * such class at runtime — and this runs on *every* inbound text frame. Same reason the attached
 * engine is reached through [FlashEngine.onInboundCallText] rather than `FlashEngine.calls`.
 */
internal fun isCallFrameText(text: String): Boolean =
    FlashInboundRouter.isCallFrameText(text)

/**
 * Faithful port of the app's `DiscoveryEngineHolder` wiring, minus the app-only pieces (pairing UI
 * glue, foreground service, Dev Console payload). Assembles the six [FlashEngine] subsystems on one
 * shared [scope] and returns a [DefaultFlashEngine] whose `close()` tears everything down.
 */
private class Wiring(
    private val appContext: Context,
    private val config: FlashConfig,
    private val scope: CoroutineScope,
    /** Storage names for [FlashConfig.identityNamespace]; the original names for the default. */
    private val names: AndroidIdentityNames,
    /** Runs once the engine is closed. */
    private val onClosed: () -> Unit,
) {
    // Receive-side shared state (see DiscoveryEngineHolder for the rationale of each map).
    private val openHandles = ConcurrentHashMap<String, RandomAccessSinkHandle>()
    private val incomingMeta = ConcurrentHashMap<String, ChunkFrame.FileStart>()
    private val receivedPaths = ConcurrentHashMap<String, String>()
    private val incomingByPeer = ConcurrentHashMap<String, MutableSet<String>>()

    /** transferId to the peer that offered it; shared with the router so another peer cannot drive that transfer. */
    private val incomingOwners = ConcurrentHashMap<String, String>()
    private val dataPortCache = ConcurrentHashMap<String, Int>()
    private val pausedIntakeIds = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Attempt budget for restarting roam-killed sends (ERROR-035). One per engine, so the cap spans
     * session-up edges — a per-edge instance would never run out, which defeats the point.
     */
    private val reconnectResume = TransferReconnectResumePolicy()
    private val magicRouter = MagicFrameRouter()

    @Volatile private var dataPort: Int = 0
    @Volatile private var transferRef: RealFlashTransferRepository? = null
    @Volatile private var acceptOffer: ((String) -> Unit)? = null
    @Volatile private var sendXfer: ((String, String, String) -> Unit)? = null
    @Volatile private var sendXferRefuse: ((String, String, String) -> Unit)? = null
    private var onPeerConnectionClosed: ((String) -> Unit)? = null

    /**
     * The facade this wiring backs, set as soon as it is constructed. Inbound PTT and calling
     * frames are routed to [FlashEngine.ptt] / [FlashEngine.calls] through it, so an attached engine
     * has exactly one owner; the session collector below drives the call engine's signaling-recovery
     * window through the same reference.
     */
    @Volatile private var facade: FlashEngine? = null
    @Volatile private var trustStoreRef: FlashTrustStore? = null
    @Volatile private var pairingRef: FlashPairingCoordinator? = null
    @Volatile private var appDataRef: DefaultFlashAppData? = null

    /** Presence sharing (PC4, ADR-046); the text router hands it every FLASH_PRES frame. */
    @Volatile private var presenceRef: PresenceExchange? = null

    /** Connection mode (PC5, ADR-048); the text router hands it every FLASH_LINK frame. */
    @Volatile private var modeRef: ConnectionModeController? = null

    /**
     * The connection policy for the discovery mode the consumer set on [FlashEngine.discovery].
     * `Flash.create` has no hardware tier, so the tier is HIGH, as the network's default always was.
     */
    private fun connectionPolicy(engine: CompositeDiscovery): ConnectionModePolicy =
        ConnectionModePolicy.of(engine.discoveryMode.value, FlashPerformanceMode.HIGH)

    private suspend fun dialPeerHint(
        network: WsFlashNetwork,
        peerId: String,
        hint: String,
    ): Boolean {
        if (network.hasLiveSession(peerId)) return true
        // NET-01: hints come from invites other people wrote; dial only what the shared policy accepts, never a default port.
        val endpoint = com.transfer.flash.core.security.group.AddressHint.parse(hint) ?: return false
        val res = network.connectManual(endpoint.host, endpoint.port, peerId)
        return res is FlashResult.Success || network.hasLiveSession(peerId)
    }

    fun build(): FlashEngine {
        val stored = AndroidPreferencesIdentityStore(
            appContext.getSharedPreferences(names.identityPrefs, Context.MODE_PRIVATE),
        ).getIdentity()
        val identity = FlashAdvertisedIdentity(
            deviceId = FlashDeviceId(stored.deviceId.value.ifBlank { UUID.randomUUID().toString() }),
            friendlyName = (config.displayName?.ifBlank { null }
                ?: stored.friendlyName.ifBlank { "Flash Device" }).let { HubNames.clean(it) ?: "Flash Device" },
            deviceModel = android.os.Build.MODEL ?: "unknown",
            protocolVersion = 2,
            // Declares this endpoint's kind so a desktop's Nearby row can say "Phone" rather than
            // guessing from `Build.MODEL`. Rides the existing `caps` field — no wire key is added,
            // and a peer that does not send it shows no badge instead of a wrong one.
            capabilities = setOf(FlashDeviceKind.CAP_MOBILE),
        )
        val localId = identity.deviceId.value

        val engine = CompositeDiscovery(
            transports = listOf(
                NsdTransport(
                    context = appContext,
                    apiLevel = BuildNsdApiLevel,
                    directory = StandardEndpointDirectory(),
                    sweep = { _ -> emptyList() },
                ),
            ),
            sourceLog = { Log.i(TAG, it) },
        )
        val trustStore = AndroidPreferencesTrustStore(appContext.getSharedPreferences(names.trustPrefs, Context.MODE_PRIVATE))
        this.trustStoreRef = trustStore
        val enterpriseTrustStore =
            com.transfer.flash.core.enterprise.AndroidPreferencesEnterpriseTrustStore(appContext, names.enterprisePrefs)
        val crypto = KeystoreFlashCrypto(appContext, names.identityAlias)
        // SEC-D02-02: the key an unsolicited inbound connection presented, kept for the pairing check only.
        val observedPeerPins = com.transfer.flash.core.security.trust.ObservedPeerPins()
        // Audit S3: TLS is mandatory. No plaintext fallback — failure throws out of Flash.create.
        val tlsOptions = requireTransportSecurity(
            onAttemptFailed = { attempt, error -> Log.w(TAG, "TLS setup attempt $attempt failed: ${error.message}") },
        ) {
            val ownCertificate = crypto.selfSignedCertificate()
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            // Offer only this engine's identity key: a key manager over the whole keystore could present
            // a host key or another identity's key instead (it then gets pinned by the peer).
            val identityKey = ks.getKey(names.identityAlias, null) as? java.security.PrivateKey
                ?: error("Flash identity private key missing")
            val identityChain = ks.getCertificateChain(names.identityAlias)
                ?.map { it as java.security.cert.X509Certificate }?.toTypedArray()
                ?: arrayOf(ownCertificate)
            val keyManager = com.transfer.flash.core.engine.tls.AliasPinnedKeyManager(names.identityAlias, identityKey, identityChain)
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
                keyManagers = arrayOf(keyManager),
            )
        }

        var boundServerPort = 0
        var networkRestartJob: Job? = null
        var currentFriendlyName = identity.friendlyName
        var currentIdentity = identity
        var presenceChat: RealFlashChatRepository? = null
        var autoConnectorRef: AutoConnector? = null
        val networkImpl = WsFlashNetwork(
            context = appContext,
            localDeviceId = localId,
            localFriendlyName = currentFriendlyName,
            tlsOptions = tlsOptions,
            // PC5 (ADR-048): keepalive and redial pacing follow the discovery mode (ECO / BOOST).
            transportProfile = { connectionPolicy(engine).transport },
            localFeatures = {
            val base = if (facade?.swarm != null) {
                setOf("sw1", "gs1", "cv1", "hrs1", PairingWireCodec.FEATURE_PAIR_REVOKE, HubRevocationGossip.FEATURE)
            } else {
                setOf("gs1", "cv1", "hrs1", PairingWireCodec.FEATURE_PAIR_REVOKE, HubRevocationGossip.FEATURE)
            }
            // ad1 = host app data (FlashAppData), only when the host turned it on.
            if (config.enableAppData) base + AppDataCodec.FEATURE else base
        }, // cv1 = FEATURE_VIDEO_UPGRADE (ADR-078); pr1 = PAIR_REVOKE (ADR-351)
            onUsableNetwork = {
                presenceChat?.onNetworkChanged()
                networkRestartJob?.cancel()
                networkRestartJob = scope.launch {
                    engine.restartDiscovery()
                    if (boundServerPort > 0) {
                        engine.startAdvertising(boundServerPort)
                    }
                    modeRef?.refresh()
                    autoConnectorRef?.sweepNow()
                }
            },
        )

        // Audit B7: a lost keystore key no longer crash-loops the app on an unopenable DB.
        val db = EncryptedDatabaseRecovery.openRecoveringLostKey(
            appContext,
            provider = com.transfer.flash.core.engine.store.KeystorePassphraseProvider(appContext, names.dbSecurePrefs, names.dbKeyAlias),
            databaseName = names.databaseName,
        )
        val settings = FlashSettingsDataStore(
            produceFile = { File(appContext.filesDir, names.settingsFile) },
            scope = scope,
        )
        val receivedDir = (config.receivedFilesDir
            ?: File(appContext.getExternalFilesDir(null), "FlashReceived")).apply { mkdirs() }

        val receivePipeline = ReceivePipeline(
            sink = { _, _ -> Log.w(TAG, "Legacy shared sink invoked — expected per-transfer sinkFactory") },
            sinkFactory = { start ->
                val safeName = sanitizePathComponent(start.fileName.ifBlank { "received.bin" })
                val safeId = sanitizePathComponent(start.transferId)
                val canonicalRoot = receivedDir.canonicalFile
                val dest = File(File(canonicalRoot, safeId), safeName).canonicalFile
                // SENTINEL: Path traversal guard — canonical containment under FlashReceived
                require(dest.path.startsWith(canonicalRoot.path + File.separator)) {
                    "Path traversal escape detected for transferId=${start.transferId}, fileName=${start.fileName}"
                }
                dest.parentFile?.mkdirs()
                receivedPaths[start.transferId] = dest.absolutePath
                val handle = FileRandomAccessSinkHandle(dest, start.totalBytes)
                openHandles[start.transferId] = handle
                RandomAccessChunkSink(handle, start.chunkSize)
            },
            emitSessionStarted = true,
            // Always defer the sink until an accept resolves it (#5); autoAcceptIncoming just
            // automates that accept immediately (see the SessionStarted handler).
            requireAcceptance = true,
            resumeIndexesProvider = { start ->
                // TP-01: seed in this FILE_START's chunk size, never in whatever unit was persisted.
                transferRef?.resumeIndexesFor(start.transferId, start.chunkSize, start.totalBytes) ?: emptyList()
            },
        )

        val dcServer = DataChannelServer(
            localDeviceId = localId,
            listener = object : DataChannelServer.Listener {
                override fun onFrame(senderDeviceId: String, channelId: Int, payload: ByteArray, reply: (ByteArray) -> Boolean) {
                    transferRef?.let { handleInboundBinary(it, receivePipeline, "dc:$channelId", senderDeviceId, payload, reply) }
                }
                override fun onConnectionClosed(peerDeviceId: String?, channelId: Int) {
                    peerDeviceId?.let { pid -> onPeerConnectionClosed?.invoke(pid) }
                }
            },
        )

        val transferImpl = RealFlashTransferRepository(
            streamChannelFactory = { channelId, peerDeviceId -> openStreamChannel(channelId, peerDeviceId, networkImpl, localId) },
            // Phase 13B-2: FileSourceOpener.open() now returns okio.Source, so the ContentResolver
            // stream is bridged with okio's `InputStream.source()`. openSource() itself is
            // unchanged — it stays an InputStream producer because that is what ContentResolver
            // hands back.
            //
            // ADR-252: `openAt` is the optional positional half. openSource() still answers first
            // for a normal open, so nothing about the existing behaviour moves; a provider that
            // cannot seek returns null here and the resume falls back to a linear skip.
            fileSourceOpener = object : FileSourceOpener {
                override fun open(fileUri: String): Source = openSource(fileUri).source()

                override fun openAt(fileUri: String, byteOffset: Long): Source? =
                    openSeekableSource(fileUri, appContext, byteOffset)
            },
            sourceIdentityProvider = object : SourceIdentityProvider {
                override suspend fun identity(fileUri: String): SourceIdentity? =
                    readAndroidSourceIdentity(fileUri, appContext)
            },
            store = if (config.enableResume) RoomTransferStore(db.transferDao(), db.transferChunkDao()) else null,
            repositoryScope = scope,
            requireReceiverAcceptance = true,
            isPeerEncrypted = { peerId -> trustStore.getSessionKey(FlashDeviceId(peerId)) != null },
            freeSpaceBytes = { receivedDir.takeIf { it.exists() }?.usableSpace },
            placeReceivedFile = { path, name ->
                val root = receivedDir
                val placed = com.transfer.flash.core.engine.ReceivedFilePlacement.publish(path, root.path, name, preserveFolders = true)
                placed
            },
        )
        transferRef = transferImpl
        // PC4 (ADR-046): presence sharing, the same wiring as the app holder. Built before the
        // repository, whose Online set it feeds; the repository is handed back for group rosters.
        val presence = PresenceExchange(
            scope = scope,
            localDeviceId = localId,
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
            config = { connectionPolicy(engine).presence },
            log = { Log.i(TAG, it) },
        )
        presenceRef = presence
        // PC5 (ADR-048): the connection mode, the same wiring as the app holder.
        val modes = ConnectionModeController(
            scope = scope,
            localDeviceId = localId,
            policy = { connectionPolicy(engine) },
            snapshot = {
                val sessions = networkImpl.activeSessions.value.keys.mapTo(HashSet()) { it.value }
                val openGroupPeers = (presenceChat?.conversationState?.value
                    ?.takeIf { it.header.isGroup }
                    ?.members
                    ?.mapTo(HashSet()) { it.id }
                    .orEmpty()) - localId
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
                    busy = (facade as? DefaultFlashEngine)?.busyCallPeerIds().orEmpty(),
                    // No Nearby screen of its own: a consumer pairs through its own UI.
                    nearbyOpen = false,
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
            log = { Log.i(TAG, it) },
        )
        modeRef = modes
        // DR1 (ADR-047): the addresses paired peers were last authenticated at, kept in the
        // encrypted DB. A hint source for the planner only; it never changes Online/Offline.
        var orgPeerResolverRef: com.transfer.flash.core.enterprise.OrgPeerResolver? = null
        val remembered = RememberedRoutes(
            scope = scope,
            store = RoomRememberedEndpointStore(db.rememberedEndpointDao()),
            isPaired = { id ->
                trustStore.isTrusted(id) ||
                    (enterpriseTrustStore.isEnrolled && orgPeerResolverRef?.isKnownColleague(id) == true)
            },
            wallClockMs = System::currentTimeMillis,
            hasLiveSession = networkImpl::hasLiveSession,
            log = { Log.i(TAG, it) },
        )
        networkImpl.routeObserver = remembered
        // Built before the repository so its sink can dial on demand (PC3); started once the
        // server is up, below.
        val autoConnector = AutoConnector(
            scope = scope,
            planner = ConnectionPlanner(localDeviceId = localId),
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
            // A presence tip or a remembered route is dialed with its device named, so TLS checks
            // that device's pin. A tip outranks a route: it is fresher.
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
            allowed = { modes.dialFilter.value },
            log = { Log.i(TAG, it) },
        )
        autoConnectorRef = autoConnector
        val verifier = com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier(crypto)
        val hubRevocations = HubRevocationCache(
            directory = File(appContext.noBackupFilesDir, names.hubRevocationsDir).path,
            credentials = enterpriseTrustStore::getCredentials,
            verifier = verifier,
        )
        val hubGroupRosters = HubGroupRosters(
            dao = db.orgDirectoryDao(),
            credentialsProvider = enterpriseTrustStore::getCredentials,
            verifier = verifier,
            localDeviceId = { localId },
            revocationsProvider = hubRevocations::current,
            permitsOrg = hubRevocations::permitsOrg,
            revocationLoaded = { hubRevocations.scopeId() != null },
        )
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
        val peerNameDirectory = DefaultPeerNameDirectory(
            trustStore = trustStore,
            orgPeerResolver = orgPeerResolver,
            sessionName = { id -> networkImpl.activeSessions.value[FlashDeviceId(id)]?.peer?.friendlyName },
            discoveredName = { id ->
                engine.discoveredEndpoints.value.firstOrNull { it.deviceId.value == id }?.friendlyName
            },
        )

        val chatImpl = RealFlashChatRepository(
            scope = scope,
            localDeviceId = localId,
            localDisplayName = identity.friendlyName,
            isOrgPeer = { peerId -> if (enterpriseTrustStore.isEnrolled) orgPeerResolver.isOrgPeer(peerId) else false },
            orgPeerResolver = orgPeerResolver,
            hubGroupRosters = hubGroupRosters,
            enterpriseTrustStore = enterpriseTrustStore,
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
            isChannelEncrypted = { peerId -> trustStore.getSessionKey(FlashDeviceId(peerId)) != null },
            onlinePeerIds = networkImpl.activeSessions.map { sessions ->
                sessions.keys.mapTo(HashSet()) { it.value }
            },
            // PC3 (UI-030b): seen by discovery without a session → "Online" with a ring dot.
            // PC4: or reported by a mutual peer.
            reachablePeerIds = combine(engine.discoveredEndpoints, presence.reachablePeerIds) { endpoints, reported ->
                endpoints.mapTo(HashSet()) { it.deviceId.value } + reported
            },
            peerNameResolver = peerNameDirectory::nameOf,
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
                    )
                }
            },
            transportSink = { targetDeviceId, wireFrame ->
                // PC3 dial on demand; receipts and typing never wait.
                if (wireFrame is MessageWireFrame.TextMessage) autoConnector.ensureSession(targetDeviceId)
                sendChatFrame(networkImpl, targetDeviceId, wireFrame)
            },
            groupTransportSink = { targetDeviceId, wireFrame ->
                if (wireFrame.dialsOnDemand()) {
                    autoConnector.ensureSession(targetDeviceId)
                }
                val session = networkImpl.activeSessions.value[FlashDeviceId(targetDeviceId)] as? WsSession
                if (session == null) {
                    Log.w(TAG, "Group frame dropped: no active session for $targetDeviceId")
                    return@RealFlashChatRepository false
                }
                session.connection.sendText(GroupFrameCodec.encode(wireFrame))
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
                modes.refresh()
                dialPeerHint(networkImpl, peerId, hint)
            },
            onConnectPeerWithHints = { peerId, hints ->
                modes.refresh()
                for (hint in hints) {
                    if (dialPeerHint(networkImpl, peerId, hint)) break
                }
            },
        )
        presenceChat = chatImpl
        val revocationGossip = HubRevocationGossip(hubRevocations, onApplied = {
            orgPeerResolver.onRevocationsChanged()
            chatImpl.refreshHubGroupRosters()
        })
        scope.launch {
            enterpriseTrustStore.credentials.map { it?.rootFingerprint }.distinctUntilChanged().collect { root ->
                if (root == null) {
                    orgPeerResolver.clear()
                    chatImpl.clearHubGroupRosters()
                } else {
                    hubRevocations.load()
                    orgPeerResolver.refreshFromSnapshot()
                    chatImpl.refreshHubGroupRosters()
                }
            }
        }
        // Pairing (`FlashEngine.pairing`): the same coordinator the desktop runs, so a library consumer (a watch, a
        // headless device) can pair without copying the app's private driver. Its session-up hello and the inbound
        // `FLASH_PAIR` frames are wired below; before this, those frames fell through the router and were dropped.
        val ephemeralKeyPair = crypto.generateEphemeralEcdhKeyPair()
        val pairingCoordinator = FlashPairingCoordinator(
            localFingerprintHex = FlashFingerprint.formatHexGroups(FlashFingerprint.fingerprint(crypto.identityPublicKeyEncoded)),
            localDeviceId = localId,
            localName = identity.friendlyName,
            localModel = identity.deviceModel,
            ephemeralPublicKey = ephemeralKeyPair.publicKeyEncoded,
            trustStore = trustStore,
            scope = scope,
            // Non-blocking by contract: beginPair is called from a UI thread, and a blocking socket write there throws
            // NetworkOnMainThreadException, which closes the session the handshake needs. The boolean is reachability.
            sendToPeer = { peerId, text ->
                val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                if (session != null) {
                    session.connection.sendTextAsync(text)
                    true
                } else {
                    false
                }
            },
            crypto = crypto,
            ephemeralKeyPair = ephemeralKeyPair,
            observedPeerPin = observedPeerPins::get,
            peerFeatures = { peerId ->
                networkImpl.activeSessions.value[FlashDeviceId(peerId)]?.peer?.features.orEmpty()
            },
            onPeerRevoked = { peerId ->
                chatImpl.failPendingToPeer(
                    peerId,
                    "The other device no longer trusts you. Pair again to reconnect.",
                )
                scope.launch { networkImpl.disconnect(FlashDeviceId(peerId)) }
            },
            peerNameResolver = peerNameDirectory::nameOf,
        )
        this.pairingRef = pairingCoordinator
        val appDataImpl = if (config.enableAppData) {
            DefaultFlashAppData(
                isTrusted = { peerId -> trustStore.isTrusted(FlashDeviceId(peerId)) },
                peerFeatures = { peerId -> networkImpl.activeSessions.value[FlashDeviceId(peerId)]?.peer?.features.orEmpty() },
                sessionKey = { peerId -> trustStore.getSessionKey(FlashDeviceId(peerId)) },
                sendText = { peerId, text ->
                    val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                    session != null && session.connection.sendText(text)
                },
            )
        } else {
            null
        }
        this.appDataRef = appDataImpl
        // Host trust policy (opt-in, FlashTrustPolicy): null keeps pairing-only trust exactly as before.
        val trustPolicyGate = config.trustPolicy?.let { policy ->
            com.transfer.flash.core.engine.trust.TrustPolicyGate(
                policy = policy,
                trustStore = trustStore,
                ledger = AndroidPolicyTrustLedger(appContext.getSharedPreferences(names.trustPolicyPrefs, Context.MODE_PRIVATE)),
                grant = { peerId, name -> pairingCoordinator.pairVerifiedColleague(peerId, name) },
                onRemoved = { peerId ->
                    pairingCoordinator.reloadTrusted()
                    scope.launch { networkImpl.disconnect(FlashDeviceId(peerId)) }
                },
            )
        }
        val cleanupInbound: (String, String) -> Unit = { transferId, reason ->
            receivePipeline.cancelSession(transferId)
            openHandles.remove(transferId)?.let { handle -> runCatching { handle.close() } }
            incomingMeta.remove(transferId)
            receivedPaths.remove(transferId)
            incomingOwners.remove(transferId)
            pausedIntakeIds.update { it - transferId }
            incomingByPeer.values.forEach { it.remove(transferId) }
            transferImpl.onIncomingFailed(transferId, reason)
        }
        val failInboundForPeer: (String, String) -> Unit = { peerId, reason ->
            incomingByPeer.remove(peerId)?.toList()?.forEach { transferId -> cleanupInbound(transferId, reason) }
        }
        onPeerConnectionClosed = { peerId -> failInboundForPeer(peerId, "data channel closed") }

        // `reason` carries a refusal token or REASON_SENDER_INTERRUPTED; older peers ignore it.
        // Returns whether the frame left the device (J-01: an undelivered RESUME is replayed on session-up).
        val sendXferWithReason: (String, String, String, String?) -> Boolean = { peerId, action, transferId, reason ->
            val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
            if (session != null) {
                session.connection.sendText(
                    FlashTextFraming.encodeFields(
                        XFER_PREFIX,
                        listOfNotNull(
                            "action" to action,
                            "transferId" to transferId,
                            reason?.let { "reason" to it },
                        ),
                    ),
                )
            } else {
                Log.w(TAG, "Cannot deliver XFER $action: no session for $peerId")
                false
            }
        }
        val sendXfer: (String, String, String) -> Unit = { peerId, action, transferId ->
            sendXferWithReason(peerId, action, transferId, null)
        }
        // C-11: a cancel that carries the reason the receiver refused the file (older peers ignore the extra field).
        val sendXferRefuseFrame: (String, String, String) -> Unit = { peerId, transferId, reason ->
            val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
            if (session != null) {
                session.connection.sendText(
                    FlashTextFraming.encodeFields(
                        XFER_PREFIX,
                        listOf("action" to RealFlashTransferRepository.ACTION_CANCEL, "transferId" to transferId, "reason" to reason),
                    ),
                )
            } else {
                Log.w(TAG, "Cannot deliver XFER refusal ($reason): no session for $peerId")
            }
        }

        // Resolve the deferred sink FIRST, surface Transferring + attachment bubble, THEN RESUME the
        // parked sender. autoAcceptIncoming triggers this automatically on the offer (below).
        val acceptOffer: (String) -> Unit = acceptOffer@{ transferId ->
            if (!transferImpl.admitIncoming(transferId)) return@acceptOffer
            val meta = incomingMeta[transferId]
            val pid = transferImpl.activeTransfers.value.find { it.id.value == transferId }?.peerDeviceId
            val outcome = if (meta == null) null else receivePipeline.acceptSessionOutcome(transferId)
            if (meta != null && outcome == com.transfer.flash.core.transfer.chunked.ReceivePipeline.AcceptOutcome.ACCEPTED) {
                transferImpl.onIncomingStarted(transferId, meta.fileId, meta.fileName, meta.totalBytes, pid ?: "", pid, receivedPaths[transferId])
                pid?.let {
                    chatImpl.onInboundAttachment(it, transferId, meta.fileName, guessMimeType(meta.fileName), meta.totalBytes)
                    sendXfer(it, RealFlashTransferRepository.ACTION_RESUME, transferId)
                }
            } else if (outcome == com.transfer.flash.core.transfer.chunked.ReceivePipeline.AcceptOutcome.SINK_FAILED) {
                // J-04: fail the row and tell the sender instead of leaving both sides waiting.
                incomingMeta.remove(transferId)
                receivedPaths.remove(transferId)
                transferImpl.onIncomingFailed(transferId, "write_failed")
                pid?.let { sendXferRefuseFrame(it, transferId, com.transfer.flash.core.transfer.TransferFailureText.REFUSE_WRITE_FAILED) }
            } else {
                Log.w(TAG, "acceptOffer no-op transferId=$transferId")
            }
        }
        val declineOffer: (String) -> Unit = { transferId ->
            receivePipeline.declineSession(transferId)
            incomingMeta.remove(transferId)
            receivedPaths.remove(transferId)
            incomingOwners.remove(transferId)
            pausedIntakeIds.update { it - transferId }
            incomingByPeer.values.forEach { it.remove(transferId) }
        }
        this.acceptOffer = acceptOffer
        this.sendXfer = sendXfer
        this.sendXferRefuse = sendXferRefuseFrame
        scope.launch {
            transferImpl.incomingControl.collect { control ->
                when (control.action) {
                    RealFlashTransferRepository.ACTION_PAUSE -> pausedIntakeIds.update { it + control.transferId }
                    RealFlashTransferRepository.ACTION_RESUME -> pausedIntakeIds.update { it - control.transferId }
                    RealFlashTransferRepository.ACTION_CANCEL -> cleanupInbound(control.transferId, "cancelled by peer")
                    RealFlashTransferRepository.ACTION_ACCEPT -> acceptOffer(control.transferId)
                    RealFlashTransferRepository.ACTION_DECLINE -> declineOffer(control.transferId)
                    RealFlashTransferRepository.ACTION_RESET_ANNOUNCEMENT ->
                        receivePipeline.resetResumeAnnouncement(control.transferId)
                }
            }
        }
        scope.launch {
            transferImpl.deliverOutgoingControl { peerId, control ->
                sendXferWithReason(peerId, control.action, control.transferId, control.reason)
            }
        }

        val sessionJobs = ConcurrentHashMap<WsSession, kotlinx.coroutines.Job>()
        scope.launch {
            networkImpl.activeSessions.collect { sessions ->
                sessionJobs.keys.filterNot { it in sessions.values }.forEach { stale ->
                    sessionJobs.remove(stale)?.cancel()
                    failInboundForPeer(stale.peerDeviceId.value, "peer disconnected")
                    // A live call cannot carry ICE without its signaling session, but a mesh roam
                    // takes that session down as a matter of course and the dialer redials it in
                    // seconds: open a recovery window rather than ending the call (ERROR-033). The
                    // call engine is the facade's to notify, so the host does not duplicate this.
                    FlashSessionCoordinator.onSessionDown(
                        peerDeviceId = stale.peerDeviceId.value,
                        onSignalingLost = { pid -> facade?.onCallSignalingLost(pid) },
                    )
                    // A talker whose session drops must not leave this device stuck "listening"
                    // (the app and desktop hosts already did this; the library did not). A session
                    // superseded by a newer one to the same peer is not a disconnect.
                    if (stale.peerDeviceId !in sessions) {
                        facade?.ptt?.onPeerDisconnected(stale.peerDeviceId.value)
                    }
                }
                sessions.values.forEach { session ->
                    if (session is WsSession && !sessionJobs.containsKey(session)) {
                        // Off this collector: the host policy must not hold up session bookkeeping.
                        trustPolicyGate?.let { gate ->
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val outcome = gate.onSessionUp(
                                    peerId = session.peerDeviceId.value,
                                    name = session.peer.friendlyName,
                                    identityKey = session.connection.peerPublicKeyEncoded,
                                )
                                Log.i(TAG, "Trust policy peer=${session.peerDeviceId.value} outcome=$outcome")
                            }
                        }
                        FlashSessionCoordinator.onSessionUp(
                            peerDeviceId = session.peerDeviceId.value,
                            chatRepository = chatImpl,
                            onSignalingRestored = { pid -> facade?.onCallSignalingRestored(pid) },
                            onPairingHello = { pid -> pairingRef?.onSessionUp(pid) },
                        )
                        // J-01: a retried receive's RESUME that found no session goes now.
                        transferImpl.onPeerSessionUp(session.peerDeviceId.value)
                        scope.launch {
                            refreshPeerNameIfChanged(
                                peerId = session.peerDeviceId.value,
                                rawNewName = session.peer.friendlyName,
                                trustStore = trustStore,
                                conversationDao = db.conversationDao(),
                                groupMemberDao = db.groupMemberDao(),
                                orgPeerResolver = orgPeerResolver,
                            )
                        }
                        // Restart sends the peer's last disconnect killed. Byte-accurate resume
                        // already existed and nothing called it (ERROR-035).
                        scope.launch {
                            resumeRoamKilledSends(transferImpl, networkImpl, session.peerDeviceId.value)
                        }
                        sessionJobs[session] = scope.launch {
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
                                        session.peerDeviceId.value,
                                        text,
                                    ) { peerId ->
                                        val target =
                                            networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                                        if (target != null &&
                                            PairingWireCodec.FEATURE_PAIR_REVOKE in target.peer.features
                                        ) {
                                            target.connection.sendTextAsync(
                                                PairingWireCodec.encode(FlashPairingFrame.PairRevoke()),
                                            )
                                        }
                                    }
                                }
                            }
                            launch {
                                while (true) {
                                    pausedIntakeIds.first { it.isEmpty() }
                                    val data = runSuspendCatching { session.awaitBinaryFrame() }.getOrElse { break }
                                    handleInboundBinary(
                                        transferImpl, receivePipeline,
                                        peerNameDirectory.nameOrId(session.peerDeviceId.value),
                                        session.peerDeviceId.value, data,
                                        { bytes -> session.connection.sendBinaryConsuming(bytes) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        // Bring the transport up asynchronously: bind the WS server (its port drives NSD advertising
        // and the data-channel port), start discovery, then proactively dial discovered peers.
        scope.launch {
            val netStart = networkImpl.start(0)
            val serverPort = (netStart as? FlashResult.Success)?.value ?: 0
            boundServerPort = serverPort
            if (serverPort <= 0) {
                Log.e(TAG, "Network server failed to start: ${(netStart as? FlashResult.Failure)?.error}")
                return@launch
            }
            DiscoveryRouteBinder.observe(scope, engine.discoveredEndpoints, networkImpl)
            engine.setMode(FlashDiscoveryMode.STANDARD)
            val started = engine.startAll(serverPort, currentIdentity)
            if (!started.isSuccess) Log.e(TAG, "Discovery startAll failed: ${(started as? FlashResult.Failure)?.error}")

            // J-02: the persisted resume set and restored rows are ready before the data channels accept a re-offer.
            runSuspendCatching { transferImpl.preloadReceiverProgress() }
            transferImpl.awaitRestoredTransfers()
            dataPort = runSuspendCatching { dcServer.start(preferredPort = serverPort + 1) }.getOrElse {
                Log.w(TAG, "DataChannelServer failed to bind: ${it.message}"); 0
            }

            // PC2 (ADR-045): the same planner and driver as the app holder and the desktop engine.
            remembered.start()
            autoConnector.start(edges = merge(engine.discoveredEndpoints, presence.tips, modes.dialFilter, remembered.changes))
            presence.start(edges = merge(networkImpl.activeSessions, engine.discoveredEndpoints, engine.discoveryMode))
            modes.start(
                edges = merge(
                    engine.discoveryMode,
                    networkImpl.activeSessions,
                    engine.discoveredEndpoints,
                    chatImpl.conversationState.map { it.header.isGroup to it.members.map { m -> m.id } }.distinctUntilChanged(),
                ),
            )
        }

        val facade = DefaultFlashEngine(
            chats = chatImpl,
            transfers = transferImpl,
            discovery = engine,
            network = networkImpl,
            trustStore = trustStore,
            settings = settings,
            // PTT (ADR-032) is opt-in and app-hosted: the facade owns identity/trust/session
            // plumbing, the host owns the mic grant and the foreground service. Wired lazily so an
            // app that never presses PTT never opens a capture path.
            pttFactory = { hasMicPermission, isCallActive, audioRateHz ->
                PttSessionEngine(
                    localId = { localId },
                    localName = { currentFriendlyName },
                    isTrustedPeer = { peerId -> trustStore.isTrusted(FlashDeviceId(peerId)) },
                    snapshotMembers = {
                        val targets = facade?.pttTargetIds() // a talkgroup, or null for everyone
                        networkImpl.activeSessions.value.keys
                            .map { it.value }
                            .filter { it != localId && trustStore.isTrusted(FlashDeviceId(it)) }
                            .filter { targets == null || it in targets }
                    },
                    // Blocking socket writes by contract, exactly like the app host: the engine
                    // calls these from its own IO-dispatched loops, never from main or capture.
                    sendControl = { peerId, text ->
                        val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                        if (session == null) {
                            Log.w(TAG, "PTT control dropped: no session for $peerId")
                            false
                        } else {
                            runSuspendCatching { session.connection.sendText(text) }
                                .onFailure { Log.w(TAG, "PTT control send failed peer=$peerId", it) }
                                .getOrDefault(false)
                        }
                    },
                    sendAudio = { peerId, bytes ->
                        val session = networkImpl.activeSessions.value[FlashDeviceId(peerId)] as? WsSession
                        if (session == null) {
                            Log.w(TAG, "PTT audio dropped: no session for $peerId")
                        } else {
                            runSuspendCatching { session.connection.sendBinary(bytes) }
                                .onFailure { Log.w(TAG, "PTT audio send failed peer=$peerId", it) }
                        }
                    },
                    hasMicPermission = hasMicPermission,
                    isCallActive = isCallActive,
                    audioRateHz = audioRateHz,
                )
            },
            onUpdateFriendlyName = { newName ->
                val cleaned = HubNames.clean(newName)
                if (cleaned == null) false
                else {
                    currentFriendlyName = cleaned
                    networkImpl.localFriendlyName = cleaned
                    pairingCoordinator.updateLocalName(cleaned)
                    scope.launch {
                        runSuspendCatching { chatImpl.updateLocalDisplayName(cleaned) }
                    }
                    val id = localId
                    val newIdentity = FlashAdvertisedIdentity(
                        deviceId = FlashDeviceId(id),
                        friendlyName = cleaned,
                        deviceModel = android.os.Build.MODEL ?: "unknown",
                        protocolVersion = 2,
                        capabilities = setOf(FlashDeviceKind.CAP_MOBILE),
                    )
                    currentIdentity = newIdentity
                    engine.updateIdentity(newIdentity)
                    if (boundServerPort > 0) {
                        scope.launch {
                            if (engine.state.value.isAdvertising) {
                                engine.stopAdvertising()
                                engine.startAdvertising(boundServerPort)
                            }
                        }
                    }
                    true
                }
            },
            pairing = pairingCoordinator,
            onReevaluateTrust = trustPolicyGate?.let { gate -> { gate.reevaluate() } },
            appData = appDataImpl,
            swarmFactory = { swarmConfig ->
                val groupGate = chatImpl.groupGate
                val groupContext = com.transfer.flash.core.engine.swarm.MessagingSwarmGroupContext(
                    localDeviceId = localId,
                    groupGate = groupGate,
                    groupMemberDao = { db.groupMemberDao() },
                    groupCrypto = com.transfer.flash.core.engine.group.FlashGroupCrypto(crypto),
                    groupTitleLookup = { db.conversationDao().get(it)?.title },
                )
                val storage = com.transfer.flash.core.engine.swarm.AndroidPieceStorage(
                    context = appContext,
                    destinationDir = receivedDir,
                )
                val stateStore = com.transfer.flash.core.engine.swarm.RoomSwarmStateStore(db.swarmDao())
                val binding = com.transfer.flash.core.engine.swarm.SwarmHostBinding(
                    config = swarmConfig,
                    localDeviceId = localId,
                    scope = scope,
                    magicRouter = magicRouter,
                    network = networkImpl,
                    transferRepository = transferImpl,
                    groupContext = groupContext,
                    storage = storage,
                    stateStore = stateStore,
                    chatRepository = chatImpl,
                    isCallActive = { (facade as? DefaultFlashEngine)?.busyCallPeerIds().orEmpty().isNotEmpty() },
                    isServingEnabled = { engine.discoveryMode.value != FlashDiscoveryMode.ECO },
                )
                // Closeable view so DefaultFlashEngine.detachSwarm()/close() can stop the binding's
                // collectors, environment poll and driver (they previously outlived the engine).
                object : com.transfer.flash.core.swarm.api.FlashSwarm by binding.swarm, AutoCloseable {
                    override fun close() = binding.detach()
                }
            },
            onClose = {
                runCatching { (chatImpl as? AutoCloseable)?.close() }
                runCatching { dcServer.stop() }
                kotlinx.coroutines.runBlocking {
                    runCatching { engine.stopAll() }
                    runCatching { networkImpl.stop() }
                }
                runCatching { db.closeWithTrim() }
                scope.cancel()
                onClosed()
            },
        )
        // Inbound session collectors below close over this wiring, so they read the seam through
        // the facade instead of a second copy of the attached-engine reference.
        this.facade = facade
        return facade
    }
    private suspend fun handleInboundText(
        chatImpl: RealFlashChatRepository,
        transferImpl: RealFlashTransferRepository,
        peerDeviceId: String,
        text: String,
        onUnreadableSecuredFrame: (String) -> Unit,
    ) {
        FlashInboundRouter.routeInboundText(
            peerDeviceId = peerDeviceId,
            text = text,
            callHandler = { pid, txt -> facade?.onInboundCallText(pid, txt) == true },
            presenceHandler = { pid, txt -> presenceRef?.onInboundText(pid, txt) == true },
            modeHandler = { pid, txt -> modeRef?.onInboundText(pid, txt) == true },
            pttProvider = { facade?.ptt },
            pairingHandler = { pid, txt -> pairingRef?.onInbound(pid, txt) },
            sessionKeyLookup = { pid -> trustStoreRef?.getSessionKey(FlashDeviceId(pid)) },
            chatRepository = chatImpl,
            transferRepository = transferImpl,
            incomingOwners = incomingOwners,
            onUnreadableSecuredFrame = onUnreadableSecuredFrame,
            appDataHandler = appDataRef?.let { impl -> { pid, txt -> impl.onInboundText(pid, txt) } },
        )
    }

    private fun handleInboundBinary(
        transferImpl: RealFlashTransferRepository,
        receivePipeline: ReceivePipeline,
        peerLabel: String,
        peerDeviceId: String?,
        data: ByteArray,
        reply: (ByteArray) -> Boolean,
    ) {
        FlashInboundRouter.routeInboundBinary(
            peerDeviceId = peerDeviceId,
            data = data,
            reply = reply,
            peerLabel = peerLabel,
            pttProvider = { facade?.ptt },
            sessionKeyLookup = { pid -> trustStoreRef?.getSessionKey(FlashDeviceId(pid)) },
            magicRouter = magicRouter,
            transferRepository = transferImpl,
            receivePipeline = receivePipeline,
            incomingMeta = incomingMeta,
            receivedPaths = receivedPaths,
            openHandles = openHandles,
            fileExistsAndSizeMatches = { path, bytes ->
                val f = java.io.File(path)
                f.exists() && f.length() == bytes
            },
            sendXferResume = { pid, tid ->
                sendXfer?.invoke(pid, RealFlashTransferRepository.ACTION_RESUME, tid)
            },
            sendXferCancel = { pid, tid ->
                sendXfer?.invoke(pid, RealFlashTransferRepository.ACTION_CANCEL, tid)
            },
            sendXferRefuse = { pid, tid, reason -> sendXferRefuse?.invoke(pid, tid, reason) },
            incomingOwners = incomingOwners,
            // First thing for every new session, before the already-completed and retry branches: a
            // resumed or already-completed transfer is as much "incoming from this peer" as a fresh
            // offer, so a peer disconnect can fail it (failInboundForPeer).
            onSessionStarted = { frame, pid ->
                pid?.let {
                    incomingByPeer.getOrPut(it) { java.util.Collections.newSetFromMap(ConcurrentHashMap()) }.add(frame.transferId)
                }
            },
            // The router is finished with the id (already completed, or Completed handled even when
            // assembling threw): drop the per-peer tracking. The real leak this closes: the
            // already-completed branch never sees a Completed event, so its id stayed in
            // incomingByPeer (and incomingMeta) for the life of the session.
            onTransferUntracked = { transferId ->
                incomingByPeer.values.forEach { it.remove(transferId) }
            },
            // A re-offer of a transfer this device already accepted is a RETRY: the previous attempt's
            // session died with the transport, so the sender's relaunch arrives as a fresh FILE_START
            // and would park on the acceptance gate with a deferred sink. Resolve the sink instead of
            // asking again (Cancelled stays excluded by isResumableInboundRetry). Old Android behaviour,
            // plus the ADR-069 / FA-2 storage gate that the normal accept path already applies.
            onResumableRetry = { frame, pid, _ ->
                if (transferImpl.admitIncoming(frame.transferId)) {
                    receivePipeline.acceptSession(frame.transferId)
                    transferImpl.onIncomingStarted(
                        frame.transferId, frame.fileId, frame.fileName, frame.totalBytes,
                        peerLabel, pid, receivedPaths[frame.transferId],
                    )
                    pid?.let { sendXfer?.invoke(it, RealFlashTransferRepository.ACTION_RESUME, frame.transferId) }
                }
            },
            onOfferReceived = { frame, pid, _ ->
                transferImpl.onIncomingOffered(frame.transferId, frame.fileId, frame.fileName, frame.totalBytes, peerLabel, pid)
                // FlashConfig.autoAcceptIncoming promises paired peers only (SEC-D07-03); a stranger's offer waits for the user.
                val peerTrusted = pid?.let { trustStoreRef?.isTrusted(FlashDeviceId(it)) } == true
                if (config.autoAcceptIncoming && peerTrusted) acceptOffer?.invoke(frame.transferId)
            },
            onRejected = { event, pid ->
                val tid = event.transferId
                if (event.reason != RejectReason.UNEXPECTED_DIRECTION && event.reason != RejectReason.AWAITING_ACCEPTANCE) {
                    Log.w(TAG, "Receiver rejected frame: reason=${event.reason} transferId=$tid index=${event.index}")
                }
                if (event.reason == RejectReason.UNKNOWN_TRANSFER && tid != null && pid != null) {
                    sendXfer?.invoke(pid, RealFlashTransferRepository.ACTION_CANCEL, tid)
                }
            },
        )
    }
    private fun openStreamChannel(channelId: Int, peerDeviceId: String?, networkImpl: WsFlashNetwork, localId: String): StreamChannel? {
        val active = networkImpl.activeSessions.value
        // F1: a NAMED peer with no session fails the stream — the old
        // `?: active.values.firstOrNull()` leaked group-addressed transfers (whose id is a
        // groupId, never a session key) to an arbitrary connected peer. The anonymous fallback
        // is only correct when no peer was named at all (legacy path).
        val wsSession = (if (peerDeviceId == null) {
            active.values.firstOrNull()
        } else {
            active[FlashDeviceId(peerDeviceId)]
        }) as? WsSession

        val resolvedPeerId = peerDeviceId ?: wsSession?.peerDeviceId?.value
        val sessionKey = resolvedPeerId?.let { trustStoreRef?.getSessionKey(FlashDeviceId(it)) }

        fun wsFallback(): StreamChannel? {
            if (wsSession == null) return null
            return object : StreamChannel {
                override val id: Int = channelId
                override val isOpen: Boolean get() = wsSession.connection.isOpen
                override suspend fun sendFrame(frameBytes: ByteArray): Boolean {
                    val toSend = if (sessionKey != null) {
                        SecureBinaryFrameCodec.encrypt(frameBytes, sessionKey)
                    } else {
                        frameBytes
                    }
                    return wsSession.connection.sendBinaryConsuming(toSend)
                }
            }
        }

        if (dataPort <= 0 || peerDeviceId == null) return wsFallback()
        val endpoint = networkImpl.endpointOf(peerDeviceId) ?: return wsFallback()
        val probeOffset = dataPortCache[peerDeviceId]
        val offsets = listOfNotNull(probeOffset) + (1..20).filter { it != probeOffset }
        for (offset in offsets) {
            val candidate = DataChannelClient.connect(
                host = endpoint.first,
                port = endpoint.second + offset,
                targetDeviceId = peerDeviceId,
                channelId = channelId,
                onFrame = { bytes ->
                    val key = trustStoreRef?.getSessionKey(FlashDeviceId(peerDeviceId))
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
                localDeviceId = localId,
            )
            if (candidate != null) {
                dataPortCache[peerDeviceId] = offset
                return object : StreamChannel {
                    override val id: Int = channelId
                    override val isOpen: Boolean get() = candidate.isOpen
                    override suspend fun sendFrame(frameBytes: ByteArray): Boolean {
                        val toSend = if (sessionKey != null) {
                            SecureBinaryFrameCodec.encrypt(frameBytes, sessionKey)
                        } else {
                            frameBytes
                        }
                        return candidate.send(toSend)
                    }
                }
            }
        }
        return wsFallback()
    }
    private fun sendChatFrame(networkImpl: WsFlashNetwork, targetDeviceId: String, wireFrame: MessageWireFrame): Boolean {
        val session = networkImpl.activeSessions.value[FlashDeviceId(targetDeviceId)] as? WsSession ?: return false
        // The five direct-chat families encode through the shared codec (slice 3);
        // DeleteForEveryone keeps its own (DirectMessageActionCodec).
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
        val sessionKey = trustStoreRef?.getSessionKey(FlashDeviceId(targetDeviceId))
        val wirePayload = if (sessionKey != null) {
            E2eFrameCodec.encryptToWireFrame(frameText, sessionKey)
        } else {
            frameText
        }
        return session.connection.sendText(wirePayload)
    }
    private fun sanitizePathComponent(raw: String): String =
        FlashPathSanitizer.sanitize(raw)

    private fun openSource(uriString: String): InputStream {
        require(uriString.startsWith("content://") || uriString.startsWith("file://")) { "Unsupported source descriptor: $uriString" }
        return appContext.contentResolver.openInputStream(android.net.Uri.parse(uriString))
            ?: throw IOException("Content resolver returned null stream for $uriString")
    }

    /**
     * Restarts outbound transfers that this peer's previous disconnect failed (ERROR-035).
     *
     * The session-up edge is the only moment a resume can succeed: `relaunchSend` needs a live session
     * for the re-offer, and it reproduces the original `wireFileId`/`sourceUri` so the receiver
     * continues the session it has rather than starting over. [SETTLE_BEFORE_RESUME_MS] waits out the
     * two-way-dial glare that `WsFlashNetwork.registerSession` resolves, so a re-offer is not spent on
     * a session that is about to be closed as the loser.
     */
    private suspend fun resumeRoamKilledSends(
        transfers: RealFlashTransferRepository,
        networkImpl: WsFlashNetwork,
        peerDeviceId: String,
    ) {
        delay(SETTLE_BEFORE_RESUME_MS)
        if (networkImpl.activeSessions.value[FlashDeviceId(peerDeviceId)] == null) return
        val snapshot = transfers.activeTransfers.value.filterNot { transfers.isExternalRow(it.id.value) }
        reconnectResume.retainOnly(snapshot.mapTo(HashSet(snapshot.size)) { it.id })
        val toResume = reconnectResume.onPeerSessionUp(peerDeviceId, snapshot)
        if (toResume.isEmpty()) return
        Log.i(TAG, "Session up for $peerDeviceId: auto-resuming ${toResume.size} failed send(s)")
        toResume.forEach { transferId ->
            runSuspendCatching { transfers.resumeTransfer(transferId) }
                .onFailure { error -> Log.w(TAG, "Auto-resume threw for ${transferId.value}", error) }
        }
    }

    private fun guessMimeType(fileName: String): String {
        // Locale.ROOT, not getDefault(): a file extension is machine data compared against
        // lowercase ASCII literals below. Under a Turkish locale getDefault() folds 'I' to the
        // dotless 'ı', so "TIFF"/"GIF"/"MIDI"/"JPI" would stop matching. Matches the precedent
        // in core/discovery CompositeDiscovery.kt (uppercase(Locale.ROOT)).
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heic", "heif" -> "image/heic"
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/aac"
            "wav" -> "audio/wav"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}

