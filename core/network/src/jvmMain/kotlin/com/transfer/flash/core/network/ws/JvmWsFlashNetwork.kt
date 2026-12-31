@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.network.ws

import com.transfer.flash.core.network.mode.LinkActivity
import com.transfer.flash.core.common.result.runSuspendCatching
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.model.FlashDevice
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.protocol.FlashProtocol
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashPeerPresence
import com.transfer.flash.core.common.model.FlashTransportType
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.common.perf.FlashTransportProfile
import com.transfer.flash.core.common.protocol.FlashTextFraming
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.network.FlashConnectionHealth
import com.transfer.flash.core.network.FlashConnectionState
import com.transfer.flash.core.network.FlashNetwork
import com.transfer.flash.core.network.FlashNetworkState
import com.transfer.flash.core.network.FlashSession
import com.transfer.flash.core.network.bridge.EndpointMemory
import com.transfer.flash.core.network.remembered.RouteObserver
import com.transfer.flash.core.network.resilience.ConnectionHealthAggregator
import com.transfer.flash.core.common.resilience.ReconnectPolicy
import com.transfer.flash.core.network.resilience.ReconnectStagger
import com.transfer.flash.core.network.resilience.RedialJobs
import com.transfer.flash.core.network.resilience.SessionHardeningPolicy
import com.transfer.flash.core.network.tls.TlsOptions
import java.security.cert.CertificateException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * DESKTOP `FlashNetwork` implementation — the `jvmMain` twin of `androidMain`'s `WsFlashNetwork`
 * (Phase 15-4), speaking the **same** WS wire protocol so desktop and Android peers interoperate
 * on one LAN: same `FLASH_WS_HELLO` handshake, same `PROTOCOL_VERSION = 2`, same preferred port
 * 45822, same TOFU-pinned TLS over the duplicated [SecureSocketUpgrader].
 *
 * D1 = Option B forbids a shared JVM tier, so the orchestrator is duplicated rather than
 * inherited. The Android-specific 10% is simply absent here: no `Context`, no
 * `AndroidNetworkWatcher` (desktop has no `ConnectivityManager`; a desktop JVM's kernel routing
 * table and the reconnect engine's backoff are sufficient), and the client dials with plain
 * default routing. Everything else — session registry, HELLO handshake, connect-glare
 * tiebreaker, reconnect engine with backup loops, early-frame rescue, health aggregation — is
 * the same logic, ported verbatim from the Android original; where a KDoc cites an Android
 * behaviour (Doze, screen-off), the mechanism it documents is the watchdog-and-backoff pair
 * both platforms share.
 *
 * ## What is deliberately NOT here
 *
 * No `probeSessionsAfterLinkChange`/`sweepDisconnectedPeers` watcher hooks: those are driven on
 * Android by `ConnectivityManager` callbacks, which a desktop does not have. The reconnect
 * engine's own backoff (including the accepting-side backup loop, ERROR-026) still recovers
 * sessions after an interruption; only the *instant* rejoin a Wi-Fi-rejoin callback buys is
 * desktop-absent. Phase 16's interop gate exercises exactly this difference.
 */
public class JvmWsFlashNetwork(
    private val localDeviceId: String,
    localFriendlyName: String,
    private val tlsOptions: TlsOptions? = null,
    private val hardeningPolicy: SessionHardeningPolicy = SessionHardeningPolicy(),
    private val healthAggregator: ConnectionHealthAggregator = ConnectionHealthAggregator(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Backoff floor for the accepting side's backup redial loop (ERROR-026); injectable for tests. */
    private val backupRedialBaseMs: Long = BACKUP_REDIAL_BASE_MS,
    /** Clock for session-freshness checks; injectable so tests need not wait. */
    /**
     * The clock every liveness and reconnect judgement on this network reads. Monotonic since SEC-D26-01,
     * and the SAME source [WsConnection] stamps its inbound frames with — a wall-clock jump would otherwise
     * make a fresh session look stale (or a dead one fresh).
     */
    private val nowMs: () -> Long = ::monotonicNowMs,
    /** The device's transport tier (ERROR-033), read per use; defaults to the shipped numbers. */
    private val transportProfile: () -> FlashTransportProfile = { FlashPerformanceMode.HIGH.transport },
    /** Tokens this device advertises in its HELLO `caps` (SW-2). */
    private val localFeatures: () -> Set<String> = { emptySet() },
) : FlashNetwork, EndpointMemory, WsConnection.Listener {

    @Volatile
    public var localFriendlyName: String = localFriendlyName

    /**
     * DR1 (ADR-047): told what each outbound dial proved about an address, so a host can remember
     * the routes of paired peers. Null (the default) remembers nothing. Reports are made from the
     * dial path only; an inbound session carries the peer's ephemeral source port, not the port it
     * listens on, so it proves no dialable route.
     */
    @Volatile
    public var routeObserver: RouteObserver? = null

    private val running = AtomicBoolean(false)
    private var server: WsTransferServer? = null
    public val serverPort: Int get() = server?.listenPort ?: 0
    /**
     * One keepalive clock for all of this network's connections (PC1): every session is pinged on the
     * same tick, so N idle sessions cost one wake-up per interval instead of N at unrelated moments.
     */
    private val keepaliveTicker = WsKeepaliveTicker(intervalMs = { transportProfile().pingIntervalMs })

    private val client = WsTransferClient(this, tlsOptions, keepalive = ::keepaliveTiming, ticker = keepaliveTicker)

    /** The tier's keepalive pair, as [WsConnection] wants it. Read once per new connection. */
    private fun keepaliveTiming(): WsKeepaliveTiming {
        val profile = transportProfile()
        return WsKeepaliveTiming(
            pingIntervalMs = profile.pingIntervalMs,
            livenessTimeoutMs = profile.livenessTimeoutMs,
        )
    }

    private val knownEndpoints = ConcurrentHashMap<String, Endpoint>()
    private val sessionsById = ConcurrentHashMap<FlashDeviceId, WsSession>()
    private val sessionByConnection = ConcurrentHashMap<WsConnection, WsSession>()
    private val pendingHandshakes = ConcurrentHashMap<WsConnection, CompletableDeferred<FlashDevice>>()

    // Reconnect engine (the #18/ERROR-026/ERROR-031 logic of the Android original, verbatim):
    // sessions WE dialed get a primary backoff loop off the route we dialed; inbound-only peers
    // get the slower backup loop off knownEndpoints. Only dialers redial on Android — here every
    // peer can be either.
    private val reconnectTargets = ConcurrentHashMap<String, Endpoint>()
    private val reconnectJobs = RedialJobs(scope)
    private val reconnectPolicies = ConcurrentHashMap<String, ReconnectPolicy>()
    private val localDisconnects = ConcurrentHashMap.newKeySet<String>()

    /** Pre-registration frames, buffered per connection and flushed on registration. */
    private val earlyFrames = ConcurrentHashMap<WsConnection, ConcurrentLinkedQueue<Any>>()

    /** Frames rescued from a connection that died before any session owned its peer. Bounded. */
    private val pendingPeerFrames = ConcurrentHashMap<FlashDeviceId, ConcurrentLinkedQueue<Any>>()

    private data class Endpoint(val host: String, val port: Int)

    private val _networkState = MutableStateFlow(FlashNetworkState())
    override val networkState: StateFlow<FlashNetworkState> = _networkState.asStateFlow()

    private val _activeSessions = MutableStateFlow<Map<FlashDeviceId, FlashSession>>(emptyMap())
    override val activeSessions: StateFlow<Map<FlashDeviceId, FlashSession>> = _activeSessions.asStateFlow()

    override val connectionHealth: StateFlow<FlashConnectionHealth> = healthAggregator.health

    private val connectingAttempts = AtomicInteger(0)

    /** Guards the compound session-registry mutations so connect glare cannot both be admitted. */
    private val registryLock = Any()

    /**
     * PC2 staggered storms: after a mass drop, spreads each reconnect loop's first attempt over 2 s
     * so a whole mesh does not handshake in the same second. Guarded by [registryLock].
     */
    private val reconnectStagger = ReconnectStagger(localDeviceId)

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    override suspend fun start(listenPort: Int): FlashResult<Int> = withContext(Dispatchers.IO) {
        if (running.get()) return@withContext FlashResult.Success(server?.listenPort ?: 0)
        running.set(true)

        val serverImpl = WsTransferServer(
            connectionListener = this@JvmWsFlashNetwork,
            onConnection = { connection -> handleInboundConnection(connection) },
            tls = tlsOptions,
            keepalive = ::keepaliveTiming,
            ticker = keepaliveTicker,
        )
        server = serverImpl
        // 2026-10-22 review F8: honour the requested port. `0` keeps the historical behaviour — the preferred port with
        // an ephemeral fallback — so a caller that does not care is unchanged.
        val port = runSuspendCatching {
            if (listenPort > 0) serverImpl.start(listenPort) else serverImpl.start()
        }.getOrElse {
            running.set(false)
            return@withContext FlashResult.Failure(FlashError.NetworkUnavailable("WS server start failed: ${it.message}"))
        }

        refreshState()
        refreshHealthFromSessions()
        FlashResult.Success(port)
    }

    override suspend fun stop(): FlashResult<Unit> = withContext(Dispatchers.IO) {
        running.set(false)
        server?.stop()
        server = null

        reconnectJobs.cancelAll()
        reconnectTargets.clear()
        reconnectPolicies.clear()
        localDisconnects.clear()

        pendingHandshakes.keys.forEach { it.close("Network stopped") }
        pendingHandshakes.clear()
        earlyFrames.clear()
        pendingPeerFrames.clear()

        // Under the lock: a session registered before this line is closed here, a later one is refused (ERROR-1178).
        val open = synchronized(registryLock) { sessionsById.values.toList() }
        open.forEach { it.disconnect("Network stopped") }
        sessionsById.clear()
        sessionByConnection.clear()

        _activeSessions.value = emptyMap()
        connectingAttempts.set(0)
        scope.coroutineContext.cancelChildren()
        refreshState()
        refreshHealthFromSessions()
        FlashResult.Success(Unit)
    }

    // ------------------------------------------------------------------
    // Endpoint Memory (Discovery binding)
    // ------------------------------------------------------------------

    override fun rememberEndpoint(deviceId: String, host: String, port: Int) {
        val fresh = Endpoint(host, port)
        val previous = knownEndpoints.put(deviceId, fresh)
        if (previous != fresh) retargetStaleRedial(deviceId, fresh)
    }

    /**
     * Same as the Android network (log 2026-10-20): a primary redial loop kept dialing the address of the old network
     * and, while it ran, [isReconnectInFlight] stopped the planner from dialing the address discovery had just found.
     * When discovery reports the peer somewhere new and there is no live session, the redial target follows it and a
     * running loop restarts at once.
     */
    private fun retargetStaleRedial(deviceId: String, fresh: Endpoint) {
        if (!running.get() || deviceId in localDisconnects || hasLiveSession(deviceId)) return
        val old = reconnectTargets[deviceId] ?: return
        if (old == fresh || !reconnectTargets.replace(deviceId, old, fresh)) return
        reconnectPolicies.remove(deviceId)
        if (reconnectJobs.isRunning(deviceId)) scheduleReconnect(deviceId, immediate = true)
    }

    override fun forgetEndpoint(deviceId: String) {
        if (knownEndpoints.remove(deviceId) != null) refreshState()
    }

    public fun endpointOf(deviceId: String?): Pair<String, Int>? =
        deviceId?.let { id -> knownEndpoints[id]?.let { it.host to it.port } }

    /**
     * Whether some session, in either direction, is with a peer whose address is [host].
     *
     * For the planner's host-keyed dials, the gateway probe (rule 6) and the subnet-sweep hit (rule 9), which have
     * no device id to ask about. Matches the session's own remote address (`host:port` of our dial, or the peer's
     * source address for an inbound connection) as well as the endpoint discovery bound to the peer, so a peer that
     * connected to us and was never discovered still counts.
     */
    public fun hasSessionAtHost(host: String): Boolean =
        activeSessions.value.values.any { session ->
            (session as? WsSession)?.connection?.remoteLabel?.substringBeforeLast(':') == host ||
                endpointOf(session.peerDeviceId.value)?.first == host
        }

    // ------------------------------------------------------------------
    // Connect / Disconnect
    // ------------------------------------------------------------------

    override suspend fun connect(device: FlashDevice): FlashResult<FlashSession> {
        val endpoint = knownEndpoints[device.id.value]
            ?: return FlashResult.Failure(FlashError.PeerUnavailable(device.id.value, "No remembered endpoint"))
        return connectManual(endpoint.host, endpoint.port, device.id.value)
    }

    override suspend fun connectManual(host: String, port: Int): FlashResult<FlashSession> =
        connectManual(host, port, null)

    /**
     * [recordFirstUse] is false for a dial the user did not ask for (the gateway probe and the subnet sweep, SEC-D10-01):
     * whoever answers an unnamed address is accepted, but its key is not written as a first-use pin, so a rogue host on
     * the network cannot claim a contact's id before the contact does.
     */
    public suspend fun connectManual(
        host: String,
        port: Int,
        peerDeviceId: String?,
        recordFirstUse: Boolean = true,
    ): FlashResult<FlashSession> = withContext(Dispatchers.IO) {
        if (!running.get()) {
            return@withContext FlashResult.Failure(FlashError.NetworkUnavailable("Network not started"))
        }

        connectingAttempts.incrementAndGet()
        refreshHealthFromSessions()
        try {
            val actualPort = if (port > 0) port else WsTransferServer.PREFERRED_PORT
            val resolvedPeerDeviceId = peerDeviceId ?: knownEndpoints.entries.firstOrNull { it.value.host == host && it.value.port == actualPort }?.key

            val connection = runSuspendCatching {
                client.connect(host, actualPort, resolvedPeerDeviceId)
            }.getOrElse { error ->
                // The dial named a peer and our own TLS check refused the key that answered: the
                // address no longer belongs to that peer (DR1 drops a remembered route on this).
                if (resolvedPeerDeviceId != null && error.isCertificateRejection()) {
                    routeObserver?.onIdentityMismatch(resolvedPeerDeviceId, host, actualPort)
                }
                return@withContext FlashResult.Failure(FlashError.PeerUnavailable(host, error.message ?: "WS connect failed"))
            }

            val handshakeWaiter = CompletableDeferred<FlashDevice>()
            pendingHandshakes[connection] = handshakeWaiter
            connection.start()

            val helloFields = mutableListOf(
                "version" to PROTOCOL_VERSION.toString(),
                "deviceId" to localDeviceId,
                "name" to localFriendlyName,
                "ping" to connection.keepalivePingIntervalMs.toString(),
                "gv" to FlashProtocol.GROUP_PROTOCOL_LEVEL.toString(),
            )
            val caps = formatHelloFeatures(localFeatures())
            if (caps != null) {
                helloFields.add("caps" to caps)
            }
            val helloMsg = FlashTextFraming.encodeFields(HELLO_PREFIX, helloFields)
            connection.sendText(helloMsg)

            val handshakeOutcome = withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS) {
                runSuspendCatching { handshakeWaiter.await() }
            }

            pendingHandshakes.remove(connection)

            val peerDevice = when {
                handshakeOutcome == null -> {
                    connection.close("Handshake timeout")
                    return@withContext FlashResult.Failure(
                        FlashError.ConnectionTimeout(HANDSHAKE_TIMEOUT_MS, "WS handshake timed out"),
                    )
                }
                handshakeOutcome.isFailure -> {
                    val cause = handshakeOutcome.exceptionOrNull()
                    connection.close("Handshake rejected")
                    return@withContext FlashResult.Failure(
                        FlashError.PeerUnavailable(host, cause?.message ?: "Handshake rejected"),
                    )
                }
                else -> handshakeOutcome.getOrThrow()
            }

            // R-02 (sweep 2026-10-09): a dial that NAMED a peer must be answered by that peer. TLS pinned the named id's
            // key, but HELLO is an unauthenticated text field; without this comparison a paired peer X that answers our
            // dial to Y could send deviceId=Y and be registered as Y (its chat, call and transfer frames attributed to Y,
            // Y's session displaced by the glare tiebreak). The inbound side already enforces the same binding
            // (inboundIdentityFailure). The unnamed dial (resolvedPeerDeviceId == null) is the ADR-040 TOFU path and
            // is bound by the deferred-leaf check below, unchanged.
            if (resolvedPeerDeviceId != null && resolvedPeerDeviceId != peerDevice.id.value) {
                FlashLog.w(
                    TAG,
                    "[hello] dial rejected: dialed=${shortId(resolvedPeerDeviceId)} but HELLO named " +
                        "peer=${shortId(peerDevice.id.value)}",
                )
                routeObserver?.onIdentityMismatch(resolvedPeerDeviceId, host, actualPort)
                connection.close("HELLO device id does not match the dialed id")
                return@withContext FlashResult.Failure(
                    FlashError.PeerUnavailable(
                        host,
                        "The device that answered is not the one that was dialed.",
                    ),
                )
            }

            // ADR-040: the dial could not name the peer, so the TLS handshake accepted its leaf
            // without evaluating a pin. HELLO has now named it — run the SAME check here, before
            // the session is registered or carries a single frame. TofuPinVerifier records the pin
            // on genuine first contact and fails closed when a different key answers for a peer we
            // already pinned.
            val deferredLeaf = connection.deferredPeerLeafFingerprintHex
            if (deferredLeaf != null) {
                val verifier = tlsOptions?.pinVerifier
                val bound = verifier != null && if (recordFirstUse) {
                    verifier.isPinned(peerDevice.id.value, deferredLeaf)
                } else {
                    verifier.verifyWithoutRecording(peerDevice.id.value, deferredLeaf)
                }
                if (!bound) {
                    FlashLog.w(
                        TAG,
                        "[tls] manual dial rejected: leaf does not match the pin for " +
                            "peer=${shortId(peerDevice.id.value)}",
                    )
                    routeObserver?.onIdentityMismatch(peerDevice.id.value, host, actualPort)
                    connection.close("TLS pin mismatch after HELLO")
                    return@withContext FlashResult.Failure(
                        FlashError.PeerUnavailable(
                            host,
                            "This device's security key does not match the one Flash trusted before.",
                        ),
                    )
                }
            }

            // DR1 (ADR-047): TLS and HELLO have now proven that the key at host:port is the pinned
            // key of `peerDevice`. Reported before registerSession so a dial that only lost a glare
            // race still shows the address works. Skipped when TLS is off (nothing was proven) and
            // when HELLO named a different device than the dial did.
            if (tlsOptions?.pinVerifier != null &&
                (resolvedPeerDeviceId == null || resolvedPeerDeviceId == peerDevice.id.value)
            ) {
                routeObserver?.onAuthenticated(peerDevice.id.value, host, actualPort)
            }

            val session = WsSession(connection, peerDevice, isOutbound = true) { s, reason ->
                onSessionDisconnected(s, reason)
            }

            if (!registerSession(session)) {
                handOffEarlyFrames(connection, session.peerDeviceId)
                session.disconnect("Session not admitted")
                return@withContext FlashResult.Failure(
                    FlashError.PeerUnavailable(peerDevice.id.value, "Session not admitted"),
                )
            }

            val peerIdVal = peerDevice.id.value
            reconnectTargets[peerIdVal] = Endpoint(host, actualPort)
            scope.launch {
                delay(STABLE_CONNECTION_RESET_MS)
                if (hasLiveSession(peerIdVal)) {
                    reconnectPolicies.remove(peerIdVal)
                }
            }

            FlashResult.Success(session)
        } finally {
            connectingAttempts.decrementAndGet()
            refreshHealthFromSessions()
        }
    }

    override suspend fun disconnect(deviceId: FlashDeviceId): FlashResult<Unit> = withContext(Dispatchers.IO) {
        localDisconnects.add(deviceId.value)
        reconnectTargets.remove(deviceId.value)
        reconnectPolicies.remove(deviceId.value)
        reconnectJobs.cancel(deviceId.value)

        val session = synchronized(registryLock) {
            val s = sessionsById.remove(deviceId)
            if (s != null) sessionByConnection.remove(s.connection)
            s
        } ?: return@withContext FlashResult.Failure(FlashError.PeerUnavailable(deviceId.value, "Session not active"))
        session.disconnect("Local disconnect")
        refreshState()
        refreshHealthFromSessions()
        FlashResult.Success(Unit)
    }

    // ------------------------------------------------------------------
    // Inbound Handshake & Session Registration
    // ------------------------------------------------------------------

    /**
     * Why an inbound connection's certificate does not prove the id its HELLO claims, or null when it
     * does (audit S1). Runs the same [com.transfer.flash.core.network.tls.FlashPinVerifier] check an
     * outbound dial runs inside its handshake, except that a first contact's key is NOT recorded
     * (SEC-D02-02: a stranger must not pre-seed a pin); a different key answering for an already-pinned id is refused.
     */
    private fun inboundIdentityFailure(connection: WsConnection, claimedDeviceId: String): String? {
        // Plaintext exists only in tests: production engines cannot start without TLS (audit S3).
        val tls = tlsOptions ?: return null
        val leaf = connection.deferredPeerLeafFingerprintHex
        if (leaf == null) {
            // Pin already evaluated during the handshake against a configured expected id; the
            // claim must then name that same device.
            val expected = tls.expectedDeviceId
            return if (expected != null && expected == claimedDeviceId) null
            else "no client certificate bound to the claimed id"
        }
        return if (tls.pinVerifier.verifyWithoutRecording(claimedDeviceId, leaf)) null
        else "client certificate does not match the pin for the claimed id"
    }

    private fun handleInboundConnection(connection: WsConnection) {
        val handshakeWaiter = CompletableDeferred<FlashDevice>()
        pendingHandshakes[connection] = handshakeWaiter
        connection.start()

        scope.launch {
            val outcome = withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS) {
                runSuspendCatching { handshakeWaiter.await() }
            }
            pendingHandshakes.remove(connection)

            if (outcome?.isSuccess != true) {
                connection.close(
                    if (outcome == null) "Inbound handshake timeout"
                    else "Inbound handshake rejected: ${outcome.exceptionOrNull()?.message}",
                )
                return@launch
            }

            // Audit S1: bind the client's TLS certificate to the id its HELLO claims BEFORE we reply
            // or register. Without this, any LAN device could claim a paired contact's id (they are
            // broadcast in mDNS) and replace that contact's session.
            val claimedPeer = outcome.getOrThrow()
            inboundIdentityFailure(connection, claimedPeer.id.value)?.let { reason ->
                FlashLog.w(
                    TAG,
                    "[tls] inbound peer rejected: $reason peer=${shortId(claimedPeer.id.value)} " +
                        "remote=${connection.remoteLabel}",
                )
                connection.close("Identity binding failed")
                return@launch
            }


            val helloReplyFields = mutableListOf(
                "version" to PROTOCOL_VERSION.toString(),
                "deviceId" to localDeviceId,
                "name" to localFriendlyName,
                "ping" to connection.keepalivePingIntervalMs.toString(),
                "gv" to FlashProtocol.GROUP_PROTOCOL_LEVEL.toString(),
            )
            val caps = formatHelloFeatures(localFeatures())
            if (caps != null) {
                helloReplyFields.add("caps" to caps)
            }
            val helloReply = FlashTextFraming.encodeFields(HELLO_PREFIX, helloReplyFields)
            connection.sendText(helloReply)

            val session = WsSession(connection, claimedPeer) { s, reason ->
                onSessionDisconnected(s, reason)
            }
            if (!registerSession(session)) {
                handOffEarlyFrames(connection, session.peerDeviceId)
                session.disconnect("Session not admitted")
            }
        }
    }

    /**
     * Admits [session] under [SessionHardeningPolicy] — concurrency cap, duplicate coalescing,
     * the deterministic connect-glare tiebreaker (ERROR-023) and the same-direction supersede
     * rule (ERROR-031), all identical to the Android original; see its KDoc for the reasoning.
     */
    private fun registerSession(session: WsSession): Boolean {
        var superseded: WsSession? = null
        // The REASON a candidate was refused, computed inside the lock and logged outside it: every
        // line below is I/O (stderr + a file sink on desktop), and the registry lock is shared with
        // every other registration. A `null` here means the session was admitted.
        val rejected = synchronized(registryLock) {
            // ERROR-1178: stop() may have run since this connection finished its greeting.
            if (!running.get()) return@synchronized "the network has stopped"
            // ERROR-1188: the other device may have hung up since its greeting. Nobody would take a dead session off the
            // list again, and it must not take the place of a working one.
            if (!session.connection.isOpen) return@synchronized "the connection has already closed"
            val existing = sessionsById[session.peerDeviceId]
            val isReplacement = existing != null
            if (!isReplacement && !hardeningPolicy.canAcceptSession(sessionsById.size)) {
                return@synchronized "session cap reached (${sessionsById.size} live)"
            }
            if (existing != null && existing !== session) {
                val keepExisting = if (existing.transportType == session.transportType) {
                    existing.isOutbound != session.isOutbound && resolveGlareTie(existing, session)
                } else {
                    hardeningPolicy.resolveDuplicate(
                        SessionHardeningPolicy.transportRank(existing.transportType),
                        SessionHardeningPolicy.transportRank(session.transportType),
                    ) == com.transfer.flash.core.network.resilience.DuplicateSessionDecision.KeepExisting
                }
                if (keepExisting) {
                    return@synchronized "connect glare: the tiebreaker kept the incumbent " +
                        "incumbent(${describe(existing)}) candidate(${describe(session)})"
                }
                superseded = existing
                sessionByConnection.remove(existing.connection)
            }

            sessionsById[session.peerDeviceId] = session
            sessionByConnection[session.connection] = session
            localDisconnects.remove(session.peerDeviceId.value)
            drainEarlyFrames(session.connection, session)
            drainPendingPeerFrames(session)
            _activeSessions.value = sessionsById.toMap()
            null
        }
        if (rejected != null) {
            // The loser of a connect glare is rejected SILENTLY by contract — its dialer then waits
            // out the full 6 s `ConnectionTimeout` with nothing to distinguish "lost a race" from
            // "the peer is busy". Two engines in one JVM emit the same `I/WS:` lines into one stream,
            // so without the local id this line cannot be attributed to a side, and a run that failed
            // to converge could not be read at all. That is the whole reason it exists.
            FlashLog.i(
                TAG,
                "[session] local=${shortId(localDeviceId)} REJECTED " +
                    "peer=${shortId(session.peerDeviceId.value)} candidate(${describe(session)}) — $rejected",
            )
            return false
        }
        superseded?.let { old ->
            FlashLog.i(
                TAG,
                "[session] local=${shortId(localDeviceId)} ADOPTED " +
                    "peer=${shortId(session.peerDeviceId.value)} candidate(${describe(session)}) " +
                    "over incumbent(${describe(old)})",
            )
            old.disconnect(
                if (old.isOutbound == session.isOutbound) "Superseded by a newer connection"
                else "Superseded by richer path",
            )
        }
        // PROBE session.up: what the peer advertised (features decide e.g. whether it is offered a swarm).
        FlashProbe.emit(
            "session.up",
            "peer" to FlashProbe.short(session.peerDeviceId.value),
            "dir" to (if (session.isOutbound) "out" else "in"),
            "features" to session.peer.features.sorted().joinToString(",").ifEmpty { null },
            "adopted" to (superseded != null),
        )
        // ERROR-1188: it may also close between the check above and its entry in the list. `onConnectionClosed` then found
        // no session, so the close is reported here. Whoever removes the entry reports it, so it happens once.
        if (!session.connection.isOpen && sessionByConnection.remove(session.connection) != null) {
            session.onClosed("Closed while it was being listed")
        }
        refreshState()
        refreshHealthFromSessions()
        return true
    }

    /**
     * A session's two identifying facts, as the glare tiebreak sees them.
     *
     * The ORIGINATOR is the value [resolveGlareTie] actually compares (mirrored across the pair:
     * A's outbound is B's inbound, and both call its originator A). Printing it beside the direction
     * is what makes a glare decision checkable by eye — "kept outbound/origin-aaa over
     * inbound/origin-aaa" is a same-origin tie, and a tie is a bug, not a preference.
     */
    private fun describe(s: WsSession): String =
        "dir=${if (s.isOutbound) "outbound" else "inbound"} origin=${shortId(originOf(s))}"

    /**
     * The session's ORIGINATOR — the id the tiebreak compares. Our own for a dial we made, the
     * peer's for one we accepted. [resolveGlareTie] uses this same function rather than restating the
     * rule, so a logged decision and the decision itself cannot drift apart.
     */
    private fun originOf(s: WsSession): String =
        if (s.isOutbound) localDeviceId else s.peerDeviceId.value

    private fun shortId(id: String): String = id.take(8)

    private fun resolveGlareTie(existing: WsSession, candidate: WsSession): Boolean {
        val existingOrigin = originOf(existing)
        val candidateOrigin = originOf(candidate)
        return existingOrigin <= candidateOrigin
    }

    private fun drainEarlyFrames(connection: WsConnection, into: WsSession) {
        val queued = earlyFrames.remove(connection) ?: return
        queued.forEach { frame ->
            when (frame) {
                is String -> into.tryEnqueueEarlyText(frame)
                is ByteArray -> into.tryEnqueueEarlyBinary(frame)
            }
        }
    }

    private fun handOffEarlyFrames(connection: WsConnection, peerDeviceId: FlashDeviceId) {
        val survivor = sessionsById[peerDeviceId]
        if (survivor != null && survivor.connection !== connection) {
            drainEarlyFrames(connection, survivor)
            return
        }
        if (survivor != null) {
            earlyFrames.remove(connection)
            return
        }
        // Nobody owns the peer yet — the loser of a glare can finish BEFORE the winner registers.
        // Park the frames per-peer so registerSession can still deliver them (ERROR-031).
        val queued = earlyFrames.remove(connection) ?: return
        if (queued.isEmpty()) return
        val mailbox = pendingPeerFrames.computeIfAbsent(peerDeviceId) { ConcurrentLinkedQueue() }
        queued.forEach { frame ->
            if (mailbox.size >= MAX_PENDING_PEER_FRAMES) {
                mailbox.poll()
            }
            mailbox.add(frame)
        }
    }

    /** Delivers frames parked by [handOffEarlyFrames], once a session finally owns the peer. */
    private fun drainPendingPeerFrames(into: WsSession) {
        val queued = pendingPeerFrames.remove(into.peerDeviceId) ?: return
        while (true) {
            val frame = queued.poll() ?: break
            when (frame) {
                is String -> into.tryEnqueueEarlyText(frame)
                is ByteArray -> into.tryEnqueueEarlyBinary(frame)
            }
        }
    }

    public fun hasLiveSession(deviceId: String): Boolean {
        val session = sessionsById[FlashDeviceId(deviceId)] ?: return false
        if (!session.connection.isOpen) return false
        if (session.connectionState.value != FlashConnectionState.Connected) return false
        // PC5: ECO's 75 s liveness window is longer than the fixed threshold, and its 30 s pings
        // leave gaps a 45 s threshold would call stale. The tiers' windows (25-40 s) all fall
        // under it, so STANDARD keeps exactly 45 s.
        val staleAfterMs = maxOf(STALE_SESSION_AFTER_MS, session.connection.keepaliveLivenessTimeoutMs + STALE_MARGIN_MS)
        return nowMs() - session.connection.lastInboundAtMs <= staleAfterMs
    }

    /**
     * Applies the current [transportProfile] to every live connection (PC5: the connection mode
     * changed). Keepalive numbers are otherwise read once per new connection, so without this a
     * switch to ECO or BOOST would only reach sessions opened afterwards, while the shared ticker
     * already ran at the new cadence. Reconnect backoffs restart from the new floor and cap.
     */
    public fun retimeConnections() {
        val timing = keepaliveTiming()
        sessionsById.values.forEach { runCatching { it.connection.retime(timing) } }
        reconnectPolicies.clear()
        keepaliveTicker.reschedule()
    }

    /**
     * Every registered session as the ECO rules see it (PC5): who dialed it, and how long since a
     * person caused traffic on it.
     */
    public fun linkActivity(): Map<String, LinkActivity> =
        sessionsById.values.associate { session ->
            session.peerDeviceId.value to LinkActivity(
                outbound = session.isOutbound,
                userIdleMs = (nowMs() - session.connection.lastUserTrafficAtMs).coerceAtLeast(0L),
            )
        }

    /**
     * Stops redialing [deviceId] when its session closes, without closing it (PC5: this side agreed
     * that the peer may park the session). The veto lifts when a session with the peer registers
     * again, exactly as after [disconnect].
     */
    public fun releaseSession(deviceId: String) {
        localDisconnects.add(deviceId)
        reconnectTargets.remove(deviceId)
        reconnectPolicies.remove(deviceId)
        reconnectJobs.cancel(deviceId)
    }

    private fun onSessionDisconnected(session: WsSession, reason: String = "") {
        // PROBE session.down: a peer that flapped is visible against the session.up that preceded it.
        FlashProbe.emit(
            "session.down",
            "peer" to FlashProbe.short(session.peerDeviceId.value),
            "dir" to (if (session.isOutbound) "out" else "in"),
            "reason" to reason,
        )
        synchronized(registryLock) {
            sessionsById.remove(session.peerDeviceId, session)
            sessionByConnection.remove(session.connection, session)
            earlyFrames.remove(session.connection)
            _activeSessions.value = sessionsById.toMap()
        }
        refreshState()
        refreshHealthFromSessions()

        val peerId = session.peerDeviceId.value
        if (!running.get() || hasLiveSession(peerId)) return
        val backup = when {
            reconnectTargets.containsKey(peerId) -> false
            peerId !in localDisconnects -> true
            else -> return
        }
        synchronized(registryLock) { reconnectStagger.onUnexpectedDrop(nowMs()) }
        scheduleReconnect(peerId, immediate = false, backup = backup)
    }

    // ------------------------------------------------------------------
    // Reconnect engine
    // ------------------------------------------------------------------

    private fun scheduleReconnect(deviceId: String, immediate: Boolean, backup: Boolean = false) {
        // Read when the loop is scheduled: a storm that has ended must not delay a later loop.
        val staggerMs = synchronized(registryLock) { reconnectStagger.firstAttemptDelayMs(deviceId, nowMs()) }
        reconnectJobs.replace(deviceId) {
            var first = true
            while (isActive &&
                running.get() &&
                redialTargetOf(deviceId, backup) != null &&
                !hasLiveSession(deviceId)
            ) {
                val policy = reconnectPolicies.getOrPut(deviceId) {
                    ReconnectPolicy(
                        // PC5: the connection mode sets the dialer's floor (ECO 2 s, BOOST 250 ms).
                        baseMs = if (backup) backupRedialBaseMs else transportProfile().reconnectBaseMs,
                        capMs = transportProfile().reconnectCapMs,
                        random01 = { ThreadLocalRandom.current().nextDouble() },
                    )
                }
                if (!(first && immediate)) {
                    delay(policy.nextDelay() + if (first) staggerMs else 0L)
                } else if (staggerMs > 0L) {
                    delay(staggerMs)
                }
                first = false

                if (!running.get() || hasLiveSession(deviceId)) break
                val target = redialTargetOf(deviceId, backup) ?: break

                val result = runSuspendCatching { connectManual(target.host, target.port, deviceId) }.getOrNull()
                if (result is FlashResult.Success) {
                    break
                }
            }
        }
    }

    private fun redialTargetOf(deviceId: String, backup: Boolean): Endpoint? = when {
        !backup -> reconnectTargets[deviceId]
        deviceId in localDisconnects -> null
        else -> reconnectTargets[deviceId] ?: knownEndpoints[deviceId]
    }

    public fun isReconnectInFlight(deviceId: String): Boolean = reconnectJobs.isRunning(deviceId)

    private fun refreshHealthFromSessions() {
        val sessions = sessionsById.values
        healthAggregator.apply(
            peerCountDiscovered = knownEndpoints.size,
            connectingAttempts = connectingAttempts.get(),
            onlineSessions = sessions.count { it.connectionState.value == FlashConnectionState.Connected },
            degradedSessions = 0,
        )
    }

    private fun refreshState() {
        val activeCount = sessionsById.size
        _networkState.update {
            it.copy(
                isRunning = server?.isRunning == true,
                localPort = server?.listenPort ?: 0,
                activePeerCount = activeCount,
            )
        }
    }

    // ------------------------------------------------------------------
    // WsConnection.Listener implementation
    // ------------------------------------------------------------------

    override suspend fun onTextMessage(connection: WsConnection, text: String) {
        val session = sessionByConnection[connection]
        if (session != null) {
            session.onTextReceived(text)
            return
        }

        val parsedFields = FlashTextFraming.parseFields(text, HELLO_PREFIX)
        if (parsedFields != null) {
            val peerDeviceId = parsedFields["deviceId"]?.trim().orEmpty()
            if (peerDeviceId.isBlank() || peerDeviceId == "unknown") {
                // A HELLO without an identity cannot be pinned, dialled back or attributed; the old
                // "unknown" fallback let several such peers share one fake id in the session registry.
                pendingHandshakes[connection]?.completeExceptionally(
                    IllegalStateException("HELLO without a deviceId"),
                )
                connection.close("HELLO without a deviceId")
                return
            }
            val peerName = parsedFields["name"] ?: "Peer"
            val peerVersion = parsedFields["version"]?.toIntOrNull() ?: 1

            if (peerVersion != PROTOCOL_VERSION) {
                pendingHandshakes[connection]?.completeExceptionally(
                    IllegalStateException("protocol version mismatch: local=$PROTOCOL_VERSION peer=$peerVersion"),
                )
                connection.close("Unsupported protocol version $peerVersion")
                return
            }

            val peerDevice = FlashDevice(
                id = FlashDeviceId(peerDeviceId),
                friendlyName = peerName,
                transportType = FlashTransportType.LAN,
                presence = FlashPeerPresence.Online,
                protocolVersion = peerVersion,
                groupProtocol = parseGroupProtocol(parsedFields["gv"]),
                identityKey = connection.peerPublicKeyEncoded?.let { Base64.encode(it) },
                features = parseHelloFeatures(parsedFields["caps"]),
            )

            // Raises the read cap from 64 KiB to the post-handshake limit (audit S5).
            // PC1: both ends run the same rule on both HELLOs, so they agree on who pings.
            connection.applyPeerPingInterval(parsedFields["ping"]?.toLongOrNull(), localDeviceId, peerDeviceId)
            connection.markPeerHelloAccepted()
            pendingHandshakes[connection]?.complete(peerDevice)
        } else {
            bufferEarlyFrame(connection, text)
        }
    }

    override suspend fun onBinaryMessage(connection: WsConnection, data: ByteArray) {
        val session = sessionByConnection[connection]
        if (session != null) {
            session.onBinaryReceived(data)
        } else {
            bufferEarlyFrame(connection, data)
        }
    }

    /**
     * Buffers a frame that arrived after the peer's HELLO but before its session registered (the
     * early-frame race), refusing everything else (audit S5).
     *
     * A legitimate peer always sends `FLASH_WS_HELLO` first, so a frame before it is a protocol
     * violation, and buffering it would let an unauthenticated socket grow this queue without limit.
     * After HELLO the window lasts milliseconds, so it is bounded by count and by bytes.
     */
    private fun bufferEarlyFrame(connection: WsConnection, frame: Any) {
        if (!connection.peerHelloAccepted) {
            FlashLog.w(TAG, "[ws] frame before HELLO from ${connection.remoteLabel}; closing")
            connection.close("Protocol violation: frame before HELLO")
            return
        }
        val queue = earlyFrameQueue(connection)
        val queuedBytes = queue.sumOf { earlyFrameBytes(it) }
        if (queue.size >= MAX_EARLY_FRAMES || queuedBytes + earlyFrameBytes(frame) > MAX_EARLY_FRAME_BYTES) {
            FlashLog.w(TAG, "[ws] early-frame budget exceeded from ${connection.remoteLabel}; closing")
            earlyFrames.remove(connection)
            connection.close("Too many frames before registration")
            return
        }
        queue.add(frame)
    }

    private fun earlyFrameBytes(frame: Any): Long = when (frame) {
        is String -> frame.length.toLong() * 2
        is ByteArray -> frame.size.toLong()
        else -> 0L
    }

    private fun earlyFrameQueue(connection: WsConnection): ConcurrentLinkedQueue<Any> =
        earlyFrames.computeIfAbsent(connection) { ConcurrentLinkedQueue() }

    override fun onConnectionClosed(connection: WsConnection, reason: String) {
        pendingHandshakes.remove(connection)?.completeExceptionally(Exception("Closed: $reason"))
        earlyFrames.remove(connection)
        val session = sessionByConnection.remove(connection)
        session?.onClosed(reason)
    }

    public companion object {
        /** Wire-identical to the Android original — the interop contract. */
        public const val PROTOCOL_VERSION: Int = 2
        private const val TAG = "WS"
        private const val HELLO_PREFIX = "FLASH_WS_HELLO"
        private const val HANDSHAKE_TIMEOUT_MS = 6_000L
        private const val STABLE_CONNECTION_RESET_MS = 10_000L
        private const val BACKUP_REDIAL_BASE_MS = 4_000L
        private const val STALE_SESSION_AFTER_MS = 45_000L

        /** Slack over a connection's own liveness window before [hasLiveSession] calls it stale (PC5). */
        private const val STALE_MARGIN_MS = 5_000L

        /** Per-peer cap on frames parked for a session that has not registered yet. */
        private const val MAX_PENDING_PEER_FRAMES = 64

        /** Early-frame budget per connection (see bufferEarlyFrame). */
        private const val MAX_EARLY_FRAMES = 64
        private const val MAX_EARLY_FRAME_BYTES = 8L * 1024L * 1024L
    }
}

/**
 * True when a certificate check on our side refused the peer's key somewhere in the cause chain
 * (JSSE wraps the trust manager's `CertificateException` in an `SSLHandshakeException`). A remote
 * TLS alert, where the peer refused *our* certificate, has no such cause and is not a route problem.
 */
private fun Throwable.isCertificateRejection(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { it is CertificateException }

private const val MAX_CAUSE_DEPTH = 16
