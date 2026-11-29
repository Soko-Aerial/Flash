@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.network.ws

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.result.runSuspendCatching
import com.transfer.flash.core.common.logging.FlashLog
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.transfer.flash.core.network.tls.SecureSocketUpgrader
import com.transfer.flash.core.network.tls.TlsOptions

/**
 * DESKTOP DUPLICATE (Phase 15-3) of the `androidMain` original — byte-identical apart from
 * this note. D1 = Option B forbids a shared JVM tier, so JDK-bound plumbing is duplicated
 * per target (CONVENTIONS.md R5 amendment). Do NOT edit one copy without the other.

 * Thin alias around [FlashLog] so WS code keeps a local logging surface. The sink
 * already swallows platform logging failures (never logs secrets, AGENTS.md §24).
 */
internal object WsLog {
    fun i(tag: String, message: String) = FlashLog.i(tag, message)
    fun w(tag: String, message: String, error: Throwable? = null) = FlashLog.w(tag, message, error)
    fun d(tag: String, message: String) = FlashLog.i(tag, message)
}

/**
 * Accepts inbound WebSocket upgrade requests for the experimental transfer track.
 * Prefers the stable port [PREFERRED_PORT] and falls back to a dynamic port when
 * it is busy — same approach as the LAN probe server.
 *
 * Pass a non-null [tls] to require TOFU-pinned TLS on every accepted connection:
 * each socket is wrapped server-side via `SecureSocketUpgrader.wrapAccepted` BEFORE the
 * WebSocket handshake is parsed, so the HTTP upgrade itself travels encrypted. The plain
 * streams of accepted sockets are never touched before the wrap (clean-boundary rule,
 * see `SecureSocketUpgrader` KDoc); pre-wrap access fails closed.
 */
public class WsTransferServer(
    private val connectionListener: WsConnection.Listener,
    private val onConnection: (WsConnection) -> Unit,
    private val tls: TlsOptions? = null,
    /**
     * Keepalive cadence for every connection this server accepts (ERROR-033), read per connection
     * so a tier change reaches the next inbound session. Defaults to [WsConnection]'s own
     * constants, so a caller that does not tier is byte-for-byte unchanged.
     *
     * Note the cadence is per *endpoint*, not negotiated: a LOW-tier device pings every 15 s and
     * forgives 40 s of silence while its HIGH-tier peer pings every 10 s and forgives 25 s. That
     * asymmetry is fine and in fact desirable — each end is describing its own tolerance for its
     * own radio, and each end's pings are what keep the *other* end's watchdog fed.
     */
    private val keepalive: () -> WsKeepaliveTiming = { WsKeepaliveTiming.DEFAULT },
    /** The owning network's shared keepalive clock (PC1); null runs one loop per connection as before. */
    private val ticker: WsKeepaliveTicker? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val inFlightSockets = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()
    private val handshakeAdmission = HandshakeAdmission()

    @Volatile
    public var listenPort: Int = 0
        private set

    public val isRunning: Boolean
        get() = serverSocket?.isClosed == false

    /** Current `SO_RCVBUF` on the listening socket (0 when stopped), for transport verification tests. */
    internal val serverReceiveBufferSize: Int
        get() = serverSocket?.let { runCatching { it.receiveBufferSize }.getOrDefault(0) } ?: 0

    @Synchronized
    public fun start(): Int = start(preferredPort = PREFERRED_PORT)

    /**
     * Binds [preferredPort] and falls back to a kernel-chosen port when it is busy, which is the
     * behaviour [start] has always had with [PREFERRED_PORT].
     *
     * The requested port used to be dropped on the floor: `FlashNetwork.start(listenPort)` passes one
     * and this server ignored it, so `start(0)` on the network always came back on [PREFERRED_PORT]
     * (2026-10-22 review F8). A caller that asks for a specific port now gets it, and `0` still
     * means "any free port". Production asks for `0`/the preferred port, so nothing changes for it.
     */
    @Synchronized
    public fun start(preferredPort: Int): Int {
        if (isRunning) return listenPort
        val socket = runCatching { openServerSocket(preferredPort) }
            .getOrElse { openServerSocket(0) }
        serverSocket = socket
        listenPort = socket.localPort
        acceptJob = scope.launch { acceptLoop(socket) }
        WsLog.i(TAG, "WS transfer server listening on port $listenPort tls=${tls != null}")
        return listenPort
    }

    private fun openServerSocket(port: Int): ServerSocket {
        val socket = ServerSocket()
        return try {
            socket.reuseAddress = true
            WsSocketTuning.tuneServerSocketBeforeBind(socket)
            socket.bind(InetSocketAddress(port))
            socket
        } catch (error: Throwable) {
            runCatching { socket.close() }
            throw error
        }
    }

    @Synchronized
    public fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        listenPort = 0
        inFlightSockets.forEach { runCatching { it.close() } }
        inFlightSockets.clear()
    }

    private suspend fun acceptLoop(socket: ServerSocket) = withContext(Dispatchers.IO) {
        while (isActive && !socket.isClosed) {
            val client = runSuspendCatching { socket.accept() }.getOrElse { break }
            // SEC-D24-01: bound the sockets that may sit in the handshake; a refused one is closed at once.
            val remoteHost = client.inetAddress?.hostAddress ?: "?"
            if (!handshakeAdmission.tryAdmit(remoteHost)) {
                WsLog.d(TAG, "WS handshake refused from=$remoteHost: too many sockets are still handshaking")
                runCatching { client.close() }
                continue
            }
            inFlightSockets.add(client)
            // The admission slot must come back even when this coroutine never starts (the accept loop's scope can
            // be cancelled between tryAdmit and launch), so it is released from the job's completion handler rather
            // than a finally inside the body. A socket whose handler never ran is closed here; one that ran leaves
            // its socket to the WsConnection that owns it.
            val started = java.util.concurrent.atomic.AtomicBoolean(false)
            val sessionJob = launch {
                started.set(true)
                var activeSocket: Socket = client
                // Audit S1: the client's TLS leaf, captured when the (lazy) server handshake runs inside
                // handshake() below, then carried on the WsConnection for the post-HELLO binding.
                var clientLeaf: String? = null
                try {
                    runSuspendCatching {
                        WsSocketTuning.tuneAcceptedSocket(client)
                        // TLS mode: track stream access so any pre-wrap touch fails closed, then
                        // wrap BEFORE the WS handshake reads a single byte. Lazy server handshake:
                        // the first read inside handshake() drives it (SecureSocketUpgrader KDoc).
                        val tracked = if (tls != null) SecureSocketUpgrader.withPlainStreamTracking(client) else client
                        activeSocket = tracked
                        val secure = tls?.let { options ->
                            SecureSocketUpgrader.wrapAccepted(
                                tracked,
                                options.pinVerifier,
                                options.keyManagers,
                                options.expectedDeviceId,
                                requireClientCertificate = true,
                                onClientLeafObserved = { fingerprint -> clientLeaf = fingerprint },
                            )
                        }
                        if (secure != null) {
                            activeSocket = secure
                            inFlightSockets.add(secure)
                        }
                        handshake(activeSocket) { clientLeaf }
                    }.onFailure { error ->
                        // Who dialed is the first thing a field report needs. A CERTIFICATE_UNKNOWN alert is the DIALER refusing
                        // OUR certificate: it expected another device at this address (a stale route), not a local fault.
                        val detail = error.message ?: error::class.java.simpleName
                        val refusedOurCertificate = detail.contains("CERTIFICATE_UNKNOWN") || detail.contains("certificate_unknown")
                        WsLog.d(
                            TAG,
                            "WS handshake rejected from=${runCatching { client.inetAddress.hostAddress }.getOrNull()}" +
                                (if (refusedOurCertificate) " (dialer refused our certificate: it expected another device here, a stale route)" else "") +
                                " ($detail)",
                        )
                        runCatching { activeSocket.close() }
                    }
                } finally {
                    inFlightSockets.remove(client)
                    inFlightSockets.remove(activeSocket)
                }
            }
            sessionJob.invokeOnCompletion {
                handshakeAdmission.release(remoteHost)
                if (!started.get()) runCatching { client.close() }
            }
        }
    }

    private fun handshake(socket: Socket, peerLeafFingerprint: () -> String? = { null }) {
        socket.soTimeout = HANDSHAKE_TIMEOUT_MS
        val input = socket.getInputStream()
        val (requestLine, headers) = WebSocketCodec.parseHeaders(WebSocketCodec.readHttpHeaderBlock(input))
        val upgrade = headers["upgrade"]?.contains("websocket", ignoreCase = true) == true
        val key = headers["sec-websocket-key"]
        if (!requestLine.startsWith("GET ") || !upgrade || key.isNullOrBlank()) {
            throw IOException("Not a WebSocket upgrade request")
        }
        val response = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: ").append(WebSocketCodec.acceptKey(key)).append("\r\n")
            append("\r\n")
        }
        socket.getOutputStream().write(response.toByteArray(Charsets.US_ASCII))
        socket.getOutputStream().flush()
        socket.soTimeout = 0
        val label = "${socket.inetAddress?.hostAddress ?: "?"}:${socket.port}"
        val timing = keepalive()
        onConnection(
            WsConnection(
                socket,
                maskOutboundFrames = false,
                remoteLabel = label,
                listener = connectionListener,
                pingIntervalMs = timing.pingIntervalMs,
                livenessTimeoutMs = timing.livenessTimeoutMs,
                deferredPeerLeafFingerprintHex = peerLeafFingerprint(),
                ticker = ticker,
            ),
        )
    }

    public companion object {
        public const val PREFERRED_PORT: Int = 45822
        private const val TAG = "WS"
        private const val HANDSHAKE_TIMEOUT_MS = 8_000
    }
}
