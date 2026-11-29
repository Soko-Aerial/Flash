@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.network.ws

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.network.resilience.BoundedSendQueue
import com.transfer.flash.core.network.resilience.EnqueueResult
import com.transfer.flash.core.network.resilience.RejectReason
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * DESKTOP DUPLICATE (Phase 15-3) of the `androidMain` original - byte-identical apart from
 * this note. D1 = Option B forbids a shared JVM tier, so JDK-bound plumbing is duplicated
 * per target (CONVENTIONS.md R5 amendment). Do NOT edit one copy without the other.

 * One live WebSocket connection after the HTTP upgrade handshake completed.
 *
 * Reads run on a Dispatchers.IO coroutine; writes are serialized through a dedicated
 * writer coroutine backed by a [BoundedSendQueue] with priority separation. File chunks
 * and control frames from different threads never interleave, and high-priority signaling,
 * interactive text messages, and keepalive pings leapfrog bulk transfer chunks.
 * Listener callbacks fire on the read thread - implementations must be thread-safe.
 *
 * ## Liveness (ADR-016 keepalive)
 *
 * A periodic WebSocket PING is sent every [pingIntervalMs] and a watchdog closes the connection
 * once no inbound frame of any kind has arrived for [livenessTimeoutMs] - including half-open TCP
 * after NAT/idle drops on mobile hotspots, where a blocked read never faults. Live peers answer
 * PINGs with PONGs, which keeps healthy idle connections fresh.
 *
 * The watchdog is the *only* liveness authority. A read timeout at a frame boundary is not a
 * failure ([WebSocketCodec.IdleTimeout]); the read loop retries and lets the watchdog decide,
 * because a peer frozen by Doze is silent, not dead.
 *
 * ## Suspension tolerance (ERROR-025)
 *
 * Both the ping loop and the silence measurement live in a process Android freezes at will
 * (screen off, app backgrounded, Doze). A `delay()` that should fire in 10 s can return 60 s
 * later, and judging silence on that first resumed tick condemns a perfectly healthy session:
 * `now - lastInboundAtMs` measures how long the *process* was asleep, not how long the *peer* was
 * quiet. Both ends did this simultaneously, so a backgrounded phone showed up as "offline, then
 * online again" on its peer, and every message and call frame sent in that window failed with no
 * session to carry it.
 *
 * The loop therefore times its own ticks with the same clock: a gap far longer than
 * [pingIntervalMs] means the scheduler did not run, so the silence window is unmeasurable. It is
 * forgiven once, a PING goes out, and the verdict waits for a tick that actually ran on time. A
 * genuinely dead link still dies within ~[livenessTimeoutMs] of the process waking up.
 *
 * Forgiveness is per stall *episode*, not per tick (ERROR-031): while a stall probe is outstanding
 * a further late tick cannot rebase the window again, so a device that throttles this coroutine
 * indefinitely can no longer keep a dead session alive indefinitely. Such a verdict is re-checked
 * after a short awake delay before it closes anything.
 *
 * ## Shared clock and one pinger (PC1)
 *
 * With a [ticker], the connection is ticked by its network's single keepalive clock instead of its
 * own loop, and [applyPeerPingInterval] (called once the peer's HELLO arrives) decides whether this
 * side pings at all - see [WsKeepalive]. Without a ticker (tests, older callers) the connection runs
 * its own loop exactly as before.
 */
public class WsConnection(
    private val socket: Socket,
    private val maskOutboundFrames: Boolean,
    public val remoteLabel: String,
    private val listener: Listener,
    private val pingIntervalMs: Long = DEFAULT_PING_INTERVAL_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val livenessTimeoutMs: Long = DEFAULT_LIVENESS_TIMEOUT_MS,
    /** Keepalive clock (SEC-D26-01): monotonic, so a wall-clock jump is not mistaken for silence. */
    private val nowMs: () -> Long = ::monotonicNowMs,
    /**
     * SPKI fingerprint of the peer's TLS leaf, recorded when pin evaluation had to be deferred
     * because the peer's id was not known during the handshake: an outbound manual-IP dial
     * (ADR-040) or ANY inbound connection (audit S1). Non-null means the network still owes
     * `FlashPinVerifier.isPinned` against the id from `FLASH_WS_HELLO` before registering it.
     *
     * Still populated on a RESUMED TLS session (ADR-271): `tls.session.peerCertificates` carries
     * the chain from the handshake the session cache kept, so the fingerprint does not depend on
     * the trust manager being re-invoked.
     */
    public val deferredPeerLeafFingerprintHex: String? = null,
    /**
     * Optional shared keepalive ticker (PC1: one loop for all connections). When non-null, this
     * connection does NOT launch its own keepalive coroutine; the ticker calls [tickTarget] on
     * its single clock.
     */
    private val ticker: WsKeepaliveTicker? = null,
) {

    public interface Listener {
        public suspend fun onTextMessage(connection: WsConnection, text: String)
        public suspend fun onBinaryMessage(connection: WsConnection, data: ByteArray)
        public fun onConnectionClosed(connection: WsConnection, reason: String)
    }

    /**
     * The peer's TLS leaf public key (X.509 SPKI) exactly as presented in this connection's handshake,
     * or null on a plaintext socket (tests only). The leaf is Flash's identity key
     * (`docs/security.md` sections 3.1 and 7), so its SHA-256 is the fingerprint the trust store pins. A v2 group
     * owner needs the key itself to write a member cert (ADR-044 V1, plan D10). Read once at
     * construction: a [WsConnection] is only built after the handshake has completed.
     */
    public val peerPublicKeyEncoded: ByteArray? = (socket as? javax.net.ssl.SSLSocket)?.let { tls ->
        runCatching { tls.session.peerCertificates.firstOrNull()?.publicKey?.encoded }.getOrNull()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean(false)

    /**
     * Audit S5: the read cap starts at the pre-handshake size and is raised only once the peer's
     * HELLO has been accepted ([markPeerHelloAccepted]). An unauthenticated socket can therefore
     * never make us allocate more than 64 KiB per message.
     */
    @Volatile
    private var maxMessageBytes: Long = WebSocketCodec.PRE_HANDSHAKE_MAX_MESSAGE_BYTES

    /** True once the owning network accepted this peer's `FLASH_WS_HELLO`. */
    @Volatile
    internal var peerHelloAccepted: Boolean = false
        private set

    internal fun markPeerHelloAccepted() {
        peerHelloAccepted = true
        maxMessageBytes = WebSocketCodec.MAX_MESSAGE_BYTES
    }

    private class OutboundFrame(
        val opcode: Int,
        val payload: ByteArray,
        val consumePayload: Boolean = false,
        val isPriority: Boolean = false,
    )

    private val sendQueue = BoundedSendQueue<OutboundFrame>()
    private val writeLock = ReentrantLock()
    private val input: InputStream = socket.getInputStream()
    private val output: OutputStream = socket.getOutputStream()

    init {
        scope.launch { writerLoop() }
    }

    /**
     * Liveness bookkeeping. Owns the "last inbound frame" timestamp the watchdog judges on, and
     * the suspension detection that stops it judging across a freeze - see [WsKeepalive].
     */
    private val keepalive = WsKeepalive(
        pingIntervalMs = pingIntervalMs,
        livenessTimeoutMs = livenessTimeoutMs,
        startedAtMs = nowMs(),
    )

    public val isOpen: Boolean
        get() = !closed.get()

    /** Whether `TCP_NODELAY` is enabled on the underlying socket, for transport verification tests. */
    internal val isTcpNoDelayEnabled: Boolean
        get() = socket.tcpNoDelay

    /** Current `SO_SNDBUF` on the underlying socket, for transport verification tests. */
    internal val socketSendBufferSize: Int
        get() = socket.sendBufferSize

    /** Current `SO_RCVBUF` on the underlying socket, for transport verification tests. */
    internal val socketReceiveBufferSize: Int
        get() = socket.receiveBufferSize

    /**
     * Monotonic clock ([nowMs]) of the most recent inbound frame of any kind, including keepalive PONGs.
     *
     * Exposed so callers can ask whether a session is merely *present* or actually carrying traffic.
     * Every recovery path in [WsFlashNetwork] used to gate on map presence alone, which let a socket
     * that had died without the watchdog noticing block its own replacement (ERROR-031).
     */
    public val lastInboundAtMs: Long
        get() = keepalive.lastInboundAtMs

    /**
     * The ping interval in force: the one this connection was created with, announced in our HELLO
     * (PC1), until a mode change re-times it ([retime], PC5).
     */
    internal val keepalivePingIntervalMs: Long
        get() = keepalive.pingIntervalMs

    /**
     * Monotonic clock ([nowMs]) of the last text or binary frame, either way, that was not background
     * traffic (presence, link control). The ECO idle close judges on this (PC5).
     */
    public val lastUserTrafficAtMs: Long
        get() = keepalive.lastUserTrafficAtMs

    /** The liveness window in force (PC5 may re-time it); `hasLiveSession` scales with it. */
    internal val keepaliveLivenessTimeoutMs: Long
        get() = keepalive.livenessTimeoutMs

    /** What [applyPeerPingInterval] was given, so [retime] can settle the role again. */
    @Volatile
    private var peerPing: Triple<Long?, String, String>? = null

    /**
     * Applies new keepalive numbers to this live connection (PC5: the connection mode changed) and
     * settles the ping role again against the interval the peer announced. The peer is not told;
     * see [WsKeepalive] "Re-timing" for why any resulting disagreement is safe.
     */
    public fun retime(timing: WsKeepaliveTiming) {
        keepalive.retime(timing.pingIntervalMs, timing.livenessTimeoutMs, nowMs())
        peerPing?.let { (peerInterval, localId, peerId) ->
            keepalive.role = WsKeepalive.resolveRole(timing.pingIntervalMs, peerInterval, localId, peerId)
        }
    }

    /** Who pings on this connection, for logs and tests. */
    internal val pingRole: WsKeepalive.PingRole
        get() = keepalive.role

    /**
     * Settles which side of the pair pings, from the interval the peer's HELLO announced (null for
     * a peer too old to announce one). Both ends run the same rule on the same inputs, so they agree
     * without another round trip ([WsKeepalive.resolveRole]).
     */
    internal fun applyPeerPingInterval(peerPingIntervalMs: Long?, localDeviceId: String, peerDeviceId: String) {
        peerPing = Triple(peerPingIntervalMs, localDeviceId, peerDeviceId)
        keepalive.role = WsKeepalive.resolveRole(keepalive.pingIntervalMs, peerPingIntervalMs, localDeviceId, peerDeviceId)
    }

    /** Set while one tick's work is running, so a slow tick is skipped rather than overlapped. */
    private val tickInFlight = AtomicBoolean(false)

    private val tickTarget = WsKeepaliveTicker.Target {
        if (closed.get() || !tickInFlight.compareAndSet(false, true)) return@Target
        scope.launch {
            try {
                keepaliveTick()
            } finally {
                tickInFlight.set(false)
            }
        }
    }

    public fun start() {
        runCatching { socket.soTimeout = readTimeoutMs }
        // TCP keepalive gives the kernel a second, independent path to notice a dead peer.
        runCatching { socket.keepAlive = true }
        keepalive.onInbound(nowMs())
        scope.launch { readLoop() }
        if (ticker != null) {
            ticker.register(tickTarget)
            return
        }
        scope.launch {
            while (scope.isActive) {
                kotlinx.coroutines.delay(keepalive.pingIntervalMs)
                if (closed.get() || !keepaliveTick()) break
            }
        }
    }

    /**
     * One keepalive decision: judge the peer, then ping, stay quiet or close. Returns false once the
     * connection is closed. Only ever runs one at a time (private loop, or [tickInFlight]).
     */
    private suspend fun keepaliveTick(): Boolean {
        var verdict = keepalive.onTick(nowMs())
        if (verdict is WsKeepalive.Verdict.Close && verdict.needsConfirmation) {
            // Rendered by a tick that had itself just resumed from a freeze. The read loop
            // resumes on its own dispatcher, so a PONG already in the socket buffer may not
            // be stamped yet - stay awake briefly and ask again before condemning the peer.
            kotlinx.coroutines.delay(STALL_CONFIRM_DELAY_MS)
            if (closed.get()) return false
            verdict = keepalive.confirmClose(nowMs())
        }
        when (verdict) {
            is WsKeepalive.Verdict.Close -> {
                close("${verdict.reason} for ${verdict.silentForMs}ms")
                return false
            }
            WsKeepalive.Verdict.Ping -> send(WebSocketCodec.OPCODE_PING, ByteArray(0), isPriority = true)
            WsKeepalive.Verdict.Quiet -> Unit
        }
        return true
    }

    public fun sendText(text: String): Boolean {
        return send(WebSocketCodec.OPCODE_TEXT, text.toByteArray(Charsets.UTF_8), isPriority = true)
    }

    /** Fire-and-forget text send that is safe to call from any thread (including main). */
    public fun sendTextAsync(text: String) {
        scope.launch { sendText(text) }
    }

    public fun sendBinary(data: ByteArray): Boolean {
        return send(WebSocketCodec.OPCODE_BINARY, data, isPriority = false)
    }

    /**
     * [sendBinary] for callers that transfer ownership of [data]: on a masking (client) connection
     * the array is masked in place and must not be retained or reused afterwards. Intended for the
     * transfer hot loop, whose frames are single-use `ChunkFrame.serialize` output - copying each
     * 64 KB payload again under the write lock was pure churn (EXP-001).
     */
    public fun sendBinaryConsuming(data: ByteArray): Boolean {
        return send(WebSocketCodec.OPCODE_BINARY, data, consumePayload = true, isPriority = false)
    }

    /**
     * Sends one keepalive PING out of band, off the watchdog's own schedule (ERROR-033).
     *
     * Used to *interrogate* a session rather than to keep it alive: after a suspected Wi-Fi roam,
     * a session that is still carried by the new association answers with a PONG within a
     * round-trip, and one that is not answers with nothing. The reply lands on [lastInboundAtMs]
     * like any other inbound frame, so the caller compares that stamp before and after.
     *
     * Deliberately does not touch the watchdog's tick bookkeeping: an out-of-band probe must not
     * be able to rebase the liveness window (that is precisely the stall-forgiveness abuse
     * ERROR-031 closed). Fire-and-forget on the connection scope, so safe from any thread.
     *
     * @return false when the connection is already closed and nothing was sent.
     */
    public fun sendPing(): Boolean {
        if (closed.get()) return false
        return send(WebSocketCodec.OPCODE_PING, ByteArray(0), isPriority = true)
    }

    /**
     * Refreshes the watchdog inbound and user traffic timestamps during backpressure pauses,
     * preventing a slow consumer/storage write from falsely triggering a silence timeout (BUG-03).
     */
    public fun touchLiveness() {
        val now = nowMs()
        keepalive.onInbound(now)
        keepalive.onUserTraffic(now)
    }

    /**
     * Closes the connection. The close frame and socket close run on the connection scope
     * so this is safe to call from any thread (StrictMode forbids network writes on main).
     * The listener callback fires immediately; the peer observes the close frame or EOF.
     */
    public fun close(reason: String) {
        if (!closed.compareAndSet(false, true)) return
        sendQueue.close()
        ticker?.unregister(tickTarget)
        scope.launch {
            runCatching {
                // Try to acquire writeLock with a short timeout so a clean CLOSE frame is sent
                // if the channel is idle or quickly drained. If a write is stuck/stalled under
                // writeLock, do NOT hang here waiting indefinitely: proceed immediately to closing
                // the socket, which aborts the blocked write and unblocks the stuck thread.
                val acquired = writeLock.tryLock(100, TimeUnit.MILLISECONDS)
                if (acquired) {
                    try {
                        WebSocketCodec.writeFrame(output, WebSocketCodec.OPCODE_CLOSE, ByteArray(0), maskOutboundFrames)
                    } finally {
                        writeLock.unlock()
                    }
                }
            }
            runCatching { socket.close() }
            scope.cancel()
        }
        listener.onConnectionClosed(this, reason)
    }

    private fun send(
        opcode: Int,
        payload: ByteArray,
        consumePayload: Boolean = false,
        isPriority: Boolean = false,
    ): Boolean {
        if (closed.get()) return false
        val frame = OutboundFrame(opcode, payload, consumePayload, isPriority)
        val result = if (isPriority) sendQueue.enqueuePriority(frame) else sendQueue.enqueue(frame)
        return when (result) {
            is EnqueueResult.Enqueued -> true
            is EnqueueResult.Rejected -> when (result.reason) {
                RejectReason.Closed -> false
                // A full queue means the WRITER is behind, not that the peer is gone. Reporting
                // that as `false` is what the transfer path reads as *permanent death of this
                // channel* (`StreamChannel.sendFrame`), so it returned every un-ACKed chunk of a
                // perfectly healthy stream to the shared pool whenever the link was slower than
                // the source. Wait for room instead - the pre-queue write path did exactly that by
                // blocking on the write lock, only without a bound.
                RejectReason.QueueFull ->
                    when (sendQueue.enqueueBlocking(frame, QUEUE_OFFER_TIMEOUT_MS, priority = isPriority)) {
                        is EnqueueResult.Enqueued -> true
                        is EnqueueResult.Rejected -> {
                            FlashLog.w(
                                TAG,
                                "WS send queue full for ${QUEUE_OFFER_TIMEOUT_MS}ms remote=$remoteLabel " +
                                    "opcode=$opcode; failing this frame",
                            )
                            false
                        }
                    }
            }
        }
    }

    private suspend fun writerLoop() {
        try {
            while (!closed.get() && scope.isActive) {
                val frame = sendQueue.takeOrNull(500L) ?: continue
                val userTraffic = isUserTraffic(frame.opcode, frame.payload)
                try {
                    writeLock.lock()
                    try {
                        if (closed.get()) break
                        WebSocketCodec.writeFrame(
                            output,
                            frame.opcode,
                            frame.payload,
                            maskOutboundFrames,
                            maskPayloadInPlace = frame.consumePayload,
                        )
                    } finally {
                        writeLock.unlock()
                    }
                    val now = nowMs()
                    keepalive.onOutbound(now)
                    if (userTraffic) keepalive.onUserTraffic(now)
                } catch (error: Exception) {
                    if (!closed.get()) {
                        FlashLog.w(TAG, "WS write failed remote=$remoteLabel", error)
                        close("Write failed: ${error.message ?: error::class.java.simpleName}")
                    }
                    break
                }
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            // normal exit on scope cancel
        }
    }

    /** Whether an outbound frame counts as user traffic for the ECO idle close (PC5). */
    private fun isUserTraffic(opcode: Int, payload: ByteArray): Boolean = when (opcode) {
        WebSocketCodec.OPCODE_BINARY -> true
        WebSocketCodec.OPCODE_TEXT -> !WsKeepalive.isBackgroundText(payload)
        else -> false
    }

    private suspend fun readLoop() {
        // One reader per connection: it keeps a fragmented message across interleaved ping/pong frames (R-11).
        val reader = WebSocketCodec.MessageReader()
        try {
            while (!closed.get() && scope.isActive) {
                val message = try {
                    reader.read(input, maxMessageBytes)
                } catch (idle: WebSocketCodec.IdleTimeout) {
                    // The socket read timeout expired at a frame boundary: no frame arrived, but
                    // the socket is still valid and the stream is still aligned. Silence is the
                    // watchdog's call, not the read loop's - a peer frozen by Doze for longer than
                    // readTimeoutMs is quiet, not dead, and closing here is what used to drop a
                    // healthy session the moment either phone went to sleep (ERROR-025).
                    continue
                }
                // Any inbound frame proves the peer is alive - refresh the watchdog timestamp.
                keepalive.onInbound(nowMs())
                when (message) {
                    is WebSocketCodec.Message.Text -> {
                        if (!WsKeepalive.isBackgroundText(message.text)) keepalive.onUserTraffic(nowMs())
                        listener.onTextMessage(this, message.text)
                    }
                    is WebSocketCodec.Message.Binary -> {
                        keepalive.onUserTraffic(nowMs())
                        listener.onBinaryMessage(this, message.data)
                    }
                    is WebSocketCodec.Message.Ping -> send(WebSocketCodec.OPCODE_PONG, message.payload, consumePayload = true, isPriority = true)
                    is WebSocketCodec.Message.Pong -> Unit
                    is WebSocketCodec.Message.Close -> {
                        close(if (message.reason.isNotBlank()) message.reason else "Peer closed connection (${message.code})")
                        return
                    }
                }
            }
        } catch (error: Exception) {
            if (!closed.get()) {
                FlashLog.i(TAG, "WS read loop ended remote=$remoteLabel (${error.message ?: error::class.java.simpleName})")
                close("Connection error: ${error.message ?: error::class.java.simpleName}")
            }
        } finally {
            if (!closed.get()) {
                close("EOF")
            }
        }
    }

    public companion object {
        private const val TAG = "WS"

        /**
         * Idle connections are refreshed 3x per read-timeout window (ping -> pong traffic).
         *
         * Hoisted to commonMain [WsKeepalive] in Phase 15-2 (the values are wire-behaviour
         * constants the pure [WsKeepaliveTiming] must reference); these aliases keep the
         * declaration site's FQN and visibility unchanged for existing callers.
         */
        public const val DEFAULT_PING_INTERVAL_MS: Long = WsKeepalive.DEFAULT_PING_INTERVAL_MS

        /**
         * Socket read timeout. NOT a liveness rule - its only job is to keep the read loop from
         * blocking forever so it can re-check `closed`/`scope.isActive` and exit promptly. Expiry
         * at a frame boundary surfaces as [WebSocketCodec.IdleTimeout] and the loop reads again.
         */
        public const val DEFAULT_READ_TIMEOUT_MS: Int = 30_000

        /**
         * Watchdog window: if no inbound frame arrives across ticks that ran on schedule, the peer
         * is pruned. Sized to ~2.5 ping intervals so a live peer that misses one PONG is forgiven,
         * but a dead one is dropped in ~25s regardless of where the read loop is parked. Time the
         * process spent frozen does not count against it (see [WsKeepalive]).
         *
         * Hoisted to commonMain [WsKeepalive] in Phase 15-2; alias keeps the FQN unchanged.
         */
        public const val DEFAULT_LIVENESS_TIMEOUT_MS: Long = WsKeepalive.DEFAULT_LIVENESS_TIMEOUT_MS

        /**
         * How long the keepalive loop stays awake before acting on a close verdict that a stalled
         * tick produced. Long enough for the read loop to be dispatched and drain a PONG that was
         * already in the socket buffer; short enough that a genuinely dead session still goes in
         * the same tick (see [WsKeepalive.confirmClose]).
         */
        private const val STALL_CONFIRM_DELAY_MS: Long = 2_000L

        /**
         * How long [send] waits for room in [sendQueue] before failing the frame.
         *
         * Sized for a writer *stall*, not for a peer's lifetime: the queue holds 64 frames
         * (~4 MB at the default 64 KB chunk, ~64 MB if the chunker has adapted to its 1 MB
         * ceiling - and it only adapts upward on a link fast enough to drain that in about a
         * second), so a bound of a few seconds covers every merely-slow link while still failing
         * in bounded time if the socket write is genuinely wedged. Pre-queue code applied no bound
         * at all here.
         */
        private const val QUEUE_OFFER_TIMEOUT_MS: Long = 5_000L
    }
}
