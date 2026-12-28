// FlashLog is @FlashInternalApi — library-internal, opted into here for the same reason
// DiscoveryEngineHolder and the desktop tier do: the pairing narrative is diagnostics, not API.
@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.pairing

import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.messaging.PeerNameDisambiguator
import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.crypto.FlashEcKeyPair
import com.transfer.flash.core.security.pairing.DefaultFlashPairingProtocol
import com.transfer.flash.core.security.pairing.FlashPairingEvent
import com.transfer.flash.core.security.pairing.FlashPairingFrame
import com.transfer.flash.core.security.pairing.PairingAttemptLimiter
import com.transfer.flash.core.security.pairing.PairingPhase
import com.transfer.flash.core.security.pairing.PairingSessionState
import com.transfer.flash.core.security.pairing.PairingWireCodec
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.ui.chat.FlashPairingMath
import com.transfer.flash.ui.chat.FlashPairingPhase
import com.transfer.flash.ui.chat.FlashPairingRequestUi
import com.transfer.flash.ui.nearby.NearbyTrustedPeerUi
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** UI snapshot the Nearby pairing dialog binds to; null when no pairing is in flight. */
data class PairingUiModel(
    val request: FlashPairingRequestUi,
    val phase: FlashPairingPhase,
    val secondsLeft: Int,
    val peerDeviceId: String? = null,
)

/**
 * Android coordinator for the Flash pairing flow (ADR-028, Phase 25/Phase 26-2).
 *
 * Sits between:
 * - the pure multiplatform state machine ([DefaultFlashPairingProtocol], `core/security`),
 * - the Nearby UI ([PairingUiModel], mapped via [PairingUiMapper]), and
 * - the live WebSocket connection ([sendToPeer] lambda).
 *
 * Responsibilities:
 * - Exposes [pairing] as a [StateFlow] so the Nearby tab and consent dialog react to lifecycle
 *   transitions without holding the protocol instance directly.
 * - Handles the "announce hello when session comes up" edge so a peer learns our fingerprint and can
 *   derive the comparison code before the user taps "Pair".
 * - Translates [FlashPairingEvent] into user-visible side effects (e.g. saves trusted peer to
 *   [FlashTrustStore] on [FlashPairingEvent.Confirmed]).
 * - Enforces the single-flight rule: once in a non-Idle state, subsequent requests are dropped or
 *   rejected until the active pairing completes, is declined, or expires.
 *
 * ## Lifecycle and expiry (ADR-028 §4)
 *
 * Resets back to [PairingPhase.Idle] via [resetProtocol]:
 * - [FlashPairingEvent.Confirmed]: after [PAIRED_LINGER_MS] so the user sees the "Paired" checkmark.
 * - [FlashPairingEvent.Expired] / [FlashPairingEvent.PeerDeclined] / [FlashPairingEvent.Failed]: stays
 *   visible until the user dismisses/retries or a new pairing request begins.
 *
 * [resetProtocol] tears down the active protocol and creates a fresh instance. The underlying state
 * machine absorbs all events once terminal and exposes no public reset, so "pair again" (retry after
 * decline/expire, or pair a second device) requires a fresh instance. Recreation swaps the field and
 * relaunches the collectors, the 1 Hz expiry ticker among them: it is a child of the same job, bound
 * to the instance it was launched for, so a stale instance can never keep ticking.
 */
class PairingCoordinator(
    val localFingerprintHex: String,
    private val localDeviceId: String,
    localName: String,
    private val localModel: String,
    private val ephemeralPublicKey: ByteArray,
    private val trustStore: FlashTrustStore,
    private val scope: CoroutineScope,
    private val sendToPeer: (peerId: String, text: String) -> Boolean,
    private val timeSource: FlashTimeSource = SystemTimeSource,
    private val crypto: FlashCrypto? = null,
    private val ephemeralKeyPair: FlashEcKeyPair? = null,
    /** The key an unpinned inbound connection presented (ObservedPeerPins); consulted when there is no pin. */
    private val observedPeerPin: (peerId: String) -> String? = { null },
    /** Feature tokens advertised by [peerId]'s current session, used to gate `pr1` (ADR-351). */
    private val peerFeatures: (peerId: String) -> Set<String> = { emptySet() },
    /** Host hook after a revoke; close the session and stop queued sends for [peerId]. */
    private val onPeerRevoked: (peerId: String, initiatedLocally: Boolean) -> Unit = { _, _ -> },
    /** Optional display-name resolver (e.g. `PeerNameDirectory::nameOf`); falls back to [trustStore]. */
    private val peerNameResolver: (peerId: String) -> String? = { null },
    /** Names this device can vouch for (`DefaultPeerNameDirectory::verifiedNameOf`); they outrank the name in a request. */
    private val verifiedNameResolver: (peerId: String) -> String? = { null },
) {
    private val lastRevokeNoticeAt = mutableMapOf<String, Long>()

    /** Diagnostic only: suppresses the 1 Hz UI-state line unless the visible snapshot changed. */
    private var lastUiSignature: String? = null

    /** peerId -> identity fingerprint hex, learned from FLASH_PAIR hello frames (initiator needs it). */
    private val fingerprints = HashMap<String, String>()

    /** peerId -> pairing protocol version from its hello (1 when it advertises none). Guarded by [fingerprints]. */
    private val peerVersions = HashMap<String, Int>()

    private val _pairing = MutableStateFlow<PairingUiModel?>(null)
    val pairing: StateFlow<PairingUiModel?> = _pairing.asStateFlow()

    private val _trustedPeers = MutableStateFlow(loadTrusted())
    val trustedPeers: StateFlow<List<NearbyTrustedPeerUi>> = _trustedPeers.asStateFlow()

    /**
     * Transient, user-facing status lines (shown as a toast by the shell). The pairing handshake is
     * otherwise silent when it cannot start — e.g. no session, or the peer's hello hasn't arrived —
     * which reads to the user as "Pair did nothing". Emitting here closes that feedback gap.
     */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = MESSAGE_BUFFER)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /**
     * A pair the user tapped "Pair" on before the peer's fingerprint was known. The hello handler
     * completes it the instant the fingerprint arrives (removes the ≤3s race that made Pair look
     * dead). Guarded by [pendingLock]; whoever nulls it wins the right to call `beginRequest`.
     */
    private val pendingLock = Any()
    private var pendingPair: Pair<String, String>? = null

    /** The name a pairing request carries. Changed only by [updateLocalName]; read when a protocol is built. */
    @Volatile
    private var localName: String = HubNames.clean(localName) ?: localName.trim().ifBlank { "Flash Device" }

    @Volatile
    private var protocol: DefaultFlashPairingProtocol = newProtocol()
    private var collectorJob: Job = launchCollectors()
    @Volatile
    private var lingerJob: Job? = null

    /**
     * This device was renamed: the next pairing request carries [newName].
     *
     * The protocol stamps the name when it is built, and every pairing ending rebuilds it, so a pairing already
     * on screen keeps the name it started with and the next one picks the new name up. An idle protocol is
     * rebuilt before this returns (not from a launched coroutine), so a `beginPair` issued right after a rename
     * is already under the new name.
     */
    fun updateLocalName(newName: String) {
        val cleaned = HubNames.clean(newName) ?: return
        if (cleaned == localName) return
        localName = cleaned
        if (protocol.session.value.phase == PairingPhase.Idle) resetProtocol()
    }

    /** A WebSocket session to [peerId] came up — announce our fingerprint so it can derive the code. */
    fun onSessionUp(peerId: String) {
        sendToPeer(peerId, PairingWireCodec.encodeHello(localFingerprintHex))
    }

    /** Feed a decoded `FLASH_PAIR` line from [peerId]: hello updates the cache, frames drive the protocol. */
    fun onInbound(peerId: String, text: String) {
        when (val inbound = PairingWireCodec.decode(text)) {
            is PairingWireCodec.Inbound.Hello -> {
                synchronized(fingerprints) {
                    fingerprints[peerId] = inbound.fingerprintHex
                    peerVersions[peerId] = inbound.protocolVersion
                }
                // Answer a REQUEST, and answer with a PLAIN hello: the flag is never echoed, so the
                // exchange terminates by construction (a request draws at most one answer; an answer
                // draws none). Before this existed the responder announced itself exactly once, on
                // its session-up edge, so any interleaving that lost that one frame — a session that
                // came up in a different order than the announcement assumed — made pairing
                // permanently impossible on that connection while every other signal looked healthy.
                // The initiator re-asks inside its wait window; this is the half that answers.
                if (inbound.request) sendToPeer(peerId, PairingWireCodec.encodeHello(localFingerprintHex))
                // If the user already tapped Pair for this peer, the fingerprint just arrived — fire
                // the request now instead of leaving them staring at a dead button.
                val pending = synchronized(pendingLock) {
                    pendingPair?.takeIf { it.first == peerId }?.also { pendingPair = null }
                }
                if (pending != null) {
                    scope.launch { beginIfPeerSupportsV2(pending.first, pending.second, inbound.fingerprintHex) }
                }
            }
            is PairingWireCodec.Inbound.Frame -> {
                val frame = inbound.frame
                if (frame is FlashPairingFrame.PairRevoke) {
                    FlashLog.i(TAG, "rx PairRevoke peer=${peerId.take(SHORT_ID)}")
                    handlePeerRevoked(peerId)
                } else {
                    val name = frame::class.simpleName ?: "frame"
                    val requestId = frame.requestId.take(SHORT_ID)
                    scope.launch {
                        if (frame is FlashPairingFrame.PairRequest) {
                            cancelLinger()
                            if (protocol.session.value.phase.isTerminalPhase()) {
                                resetProtocol()
                            }
                        }
                        val before = protocol.session.value.phase
                        protocol.onFrame(frame)
                        FlashLog.i(
                            TAG,
                            "rx $name req=$requestId phase=$before->${protocol.session.value.phase}",
                        )
                    }
                }
            }
            null -> Unit
        }
    }

    /** Initiator: tap Pair. Needs the peer's fingerprint (from its hello) to derive the shared code. */
    suspend fun beginPair(peerId: String, peerName: String) {
        val safePeerName = resolvePeerDisplayName(peerId, peerName)
        cancelLinger()
        if (protocol.session.value.phase.isTerminalPhase()) {
            resetProtocol()
        }
        // Logged on entry as well as on failure: the interesting case is "Pair was tapped and
        // NOTHING was emitted", which is invisible if only the failure path logs.
        FlashLog.i(
            TAG,
            "beginPair peer=${peerId.take(SHORT_ID)} name=$safePeerName " +
                "fingerprintKnown=${synchronized(fingerprints) { fingerprints.containsKey(peerId) }} " +
                "storedPin=${trustStore.getPin(FlashDeviceId(peerId)) != null} " +
                "observedPin=${observedPeerPin(peerId) != null}",
        )
        synchronized(fingerprints) { fingerprints[peerId] }?.let { fingerprint ->
            beginIfPeerSupportsV2(peerId, safePeerName, fingerprint)
            return
        }
        // No fingerprint yet: the session/hello may still be in flight. Record the intent (the hello
        // handler completes it), re-announce our fingerprint to prompt theirs, and tell the user —
        // never fail silently. `sendToPeer` returning false means there is no live session at all.
        synchronized(pendingLock) { pendingPair = peerId to safePeerName }
        val delivered = sendToPeer(peerId, PairingWireCodec.encodeHello(localFingerprintHex, request = true))
        emitMessage(
            if (delivered) "Connecting to $safePeerName…"
            else "Couldn't reach $safePeerName. Make sure both devices are on the same network, then try again.",
        )
        val fingerprint = awaitFingerprint(peerId)
        // Claim the pending intent: if the hello handler already fired it, this is a no-op.
        val claimed = synchronized(pendingLock) {
            (pendingPair?.first == peerId).also { if (it) pendingPair = null }
        }
        if (!claimed) return
        if (fingerprint != null) {
            beginIfPeerSupportsV2(peerId, safePeerName, fingerprint)
        } else {
            emitMessage("Still can't reach $safePeerName. Check that it's nearby and try Pair again.")
        }
    }

    /**
     * Refuses to pair with a peer that only speaks v1 (ADR-042, owner decision 2026-09-23): its code
     * could be forced by a man-in-the-middle, so no new pairing may be made with it.
     */
    private fun beginIfPeerSupportsV2(peerId: String, peerName: String, fingerprint: String) {
        cancelLinger()
        if (protocol.session.value.phase.isTerminalPhase()) {
            resetProtocol()
        }
        val version = synchronized(fingerprints) { peerVersions[peerId] } ?: 1
        if (version < PairingWireCodec.PROTOCOL_VERSION) {
            emitMessage("$peerName is running an older Flash. Update Flash on that device, then pair again.")
            return
        }
        val result = protocol.beginRequest(peerId, peerName, fingerprint)
        FlashLog.i(
            TAG,
            "beginRequest peer=${peerId.take(SHORT_ID)} v=$version " +
                "ok=${result is com.transfer.flash.core.common.result.FlashResult.Success} " +
                "phase=${protocol.session.value.phase}",
        )
    }

    /** Responder accepted the displayed code match. */
    fun acceptLocal() {
        val state = protocol.session.value
        FlashLog.i(
            TAG,
            "acceptLocal initiator=${state.isInitiator} phase=${state.phase} " +
                "req=${state.requestId?.take(SHORT_ID) ?: "-"}",
        )
        scope.launch { protocol.respondAccept() }
    }

    /** Decline an active request, or dismiss a terminal dialog — either way, back to a clean slate. */
    fun declineLocal() {
        FlashLog.i(TAG, "declineLocal phase=${protocol.session.value.phase}")
        cancelLinger()
        val target = protocol
        scope.launch {
            if (protocol !== target) return@launch
            target.respondDecline()
            if (protocol === target) resetProtocol()
        }
    }

    /**
     * One-tap pairing from the company directory (ADR-164): the caller verified that the live TLS key of [peerId] matches
     * its hub-signed statement. Records the same local trust as a code pairing, without a session key.
     */
    fun pairVerifiedColleague(peerId: String, name: String): Boolean {
        // The caller's name comes from the hub directory, which outranks a stored one; only a blank falls back.
        val safeName = HubNames.clean(name) ?: resolvePeerDisplayName(peerId, null)
        val r = trustStore.trustPeer(FlashDeviceId(peerId), safeName)
        if (r !is com.transfer.flash.core.common.result.FlashResult.Success) return false
        trustStore.markVerified(FlashDeviceId(peerId))
        _trustedPeers.value = loadTrusted()
        return true
    }

    /** Refreshes the published trusted-peer list after an external trust or directory name change. */
    fun refreshTrustedPeers() {
        _trustedPeers.value = loadTrusted()
    }

    /** Forget a trusted peer, tell it when it speaks `pr1`, then drop the session (ADR-351). */
    fun revoke(peerId: String) {
        if (PairingWireCodec.FEATURE_PAIR_REVOKE in peerFeatures(peerId)) {
            sendToPeer(peerId, PairingWireCodec.encode(FlashPairingFrame.PairRevoke()))
        }
        trustStore.revokeTrust(FlashDeviceId(peerId))
        _trustedPeers.value = loadTrusted()
        if (protocol.session.value.peerDeviceId == peerId) resetProtocol()
        // Give the notice a moment to leave the writer before the host closes the socket.
        scope.launch {
            delay(PAIR_REVOKE_FLUSH_MS)
            onPeerRevoked(peerId, true)
        }
    }

    /** ADR-351: a revoked peer may have missed our notice while it was offline. */
    fun onUnreadableSecuredFrame(peerId: String) {
        if (!trustStore.isRevoked(FlashDeviceId(peerId)) ||
            PairingWireCodec.FEATURE_PAIR_REVOKE !in peerFeatures(peerId)
        ) return
        val now = timeSource.nowMs()
        val shouldSend = synchronized(lastRevokeNoticeAt) {
            lastRevokeNoticeAt.entries.removeAll { now - it.value >= REVOKE_NOTICE_INTERVAL_MS }
            if (peerId in lastRevokeNoticeAt) false else {
                lastRevokeNoticeAt[peerId] = now
                true
            }
        }
        if (shouldSend) sendToPeer(peerId, PairingWireCodec.encode(FlashPairingFrame.PairRevoke()))
    }

    /** A peer told us it forgot us: remove its trust, close the session and say so (ADR-351). */
    private fun handlePeerRevoked(peerId: String) {
        val deviceId = FlashDeviceId(peerId)
        if (trustStore.isRevoked(deviceId)) return
        val name = peerNameResolver(peerId)?.let(HubNames::clean)
            ?: storedTrustedName(peerId)?.let(HubNames::clean)
        trustStore.revokeTrust(deviceId)
        _trustedPeers.value = loadTrusted()
        if (protocol.session.value.peerDeviceId == peerId) resetProtocol()
        emitMessage("${name ?: "The other device"} no longer trusts you. Pair again to reconnect.")
        onPeerRevoked(peerId, false)
    }

    /** Retrieve the cached peer identity fingerprint (hex) if known. */
    fun getFingerprint(peerId: String): String? = synchronized(fingerprints) { fingerprints[peerId] }

    /**
     * Waits for the peer's hello, **re-asking** as it goes.
     *
     * Re-asking rather than merely re-waiting is the fix: a hello sent once is a single point of
     * failure, and the peer only ever volunteered one on its session-up edge. The re-ask is bounded
     * by the window (<= 8 asks at 400 ms) and each ask draws at most one answer, so the burst is
     * finite by construction rather than by a counter we would have to keep.
     */
    private suspend fun awaitFingerprint(peerId: String): String? {
        val deadline = timeSource.nowMs() + FINGERPRINT_WAIT_MS
        var lastAskMs = timeSource.nowMs()
        while (timeSource.nowMs() < deadline) {
            synchronized(fingerprints) { fingerprints[peerId] }?.let { return it }
            val now = timeSource.nowMs()
            if (now - lastAskMs >= HELLO_RESEND_MS) {
                lastAskMs = now
                sendToPeer(peerId, PairingWireCodec.encodeHello(localFingerprintHex, request = true))
            }
            delay(FINGERPRINT_POLL_MS)
        }
        return synchronized(fingerprints) { fingerprints[peerId] }
    }

    private fun handleEvent(event: FlashPairingEvent) {
        when (event) {
            is FlashPairingEvent.PeerAccepted -> {
                // Initiator half: onFrame(PairAccept) reports acceptance but does NOT send PAIR_CONFIRM —
                // the confirm (proof both sides derived the same code) is ours to send.
                val s = protocol.session.value
                val peerId = s.peerDeviceId
                val hash = s.expectedCodeHashHex
                FlashLog.i(
                    TAG,
                    "event.peerAccepted req=${event.requestId.take(SHORT_ID)} phase=${s.phase}",
                )
                if (peerId != null && hash != null) {
                    sendToPeer(peerId, PairingWireCodec.encode(FlashPairingFrame.PairConfirm(event.requestId, hash)))
                }
            }
            is FlashPairingEvent.Confirmed -> {
                val s = protocol.session.value
                FlashLog.i(TAG, "event.confirmed req=${event.requestId.take(SHORT_ID)}")
                s.peerDeviceId?.let { peerId ->
                    val name = resolvePeerDisplayName(peerId, s.peerName)
                    trustStore.trustPeer(FlashDeviceId(peerId), name)
                    // The code covered this key (peerIdentityPin), so a finished pairing is what turns the key an inbound
                    // connection presented into a pin (SEC-D02-02: inbound first contact is no longer pinned on its own).
                    if (trustStore.getPin(FlashDeviceId(peerId)) == null) {
                        observedPeerPin(peerId)?.let { trustStore.savePin(FlashDeviceId(peerId), it) }
                    }
                    // v2 completion: the code covered the TLS-pinned identities and the ephemeral keys.
                    trustStore.markVerified(FlashDeviceId(peerId))
                    val peerPubKey = event.ephemeralPubKey.takeIf { it.isNotEmpty() }
                        ?: s.peerEphemeralPublicKey
                    val c = crypto
                    val kp = ephemeralKeyPair
                    if (peerPubKey != null && kp != null && c != null) {
                        runCatching {
                            val sessionKey = c.ecdhSessionKey(kp, peerPubKey)
                            trustStore.saveSessionKey(FlashDeviceId(peerId), sessionKey)
                        }
                    }
                    _trustedPeers.value = loadTrusted()
                }
                cancelLinger()
                lingerJob = scope.launch {
                    delay(PAIRED_LINGER_MS) // let "Paired" show, then auto-close.
                    lingerJob = null
                    resetProtocol()
                }
            }
            is FlashPairingEvent.Failed -> {
                FlashLog.w(
                    TAG,
                    "event.failed reason=${event.reason} req=${event.requestId?.take(SHORT_ID) ?: "-"} " +
                        "phase=${protocol.session.value.phase}",
                )
                failureMessage(event.reason)?.let(::emitMessage)
                // Keep terminal state visible until the user dismisses, retries, or a new request starts.
            }
            is FlashPairingEvent.PeerDeclined,
            is FlashPairingEvent.Expired -> {
                FlashLog.i(
                    TAG,
                    "event.terminal=${event::class.simpleName} phase=${protocol.session.value.phase}",
                )
                // Keep terminal state visible until the user dismisses, retries, or a new request starts.
            }
            is FlashPairingEvent.RequestReceived -> Unit // the session collector already raises the dialog.
        }
    }

    private fun recomputeUi(s: PairingSessionState) {
        val uiPhase = PairingUiMapper.corePhaseToUi(s.phase)
        val signature = "$uiPhase|${s.phase}|${s.requestId?.take(SHORT_ID)}|" +
            "${s.code6?.length ?: 0}|${s.peerDeviceId?.take(SHORT_ID)}"
        if (signature != lastUiSignature) {
            lastUiSignature = signature
            FlashLog.i(
                TAG,
                "ui=$signature seconds=${PairingUiMapper.secondsLeft(s.expiresAtMs, timeSource.nowMs())}",
            )
        }
        if (uiPhase == FlashPairingPhase.Idle) {
            _pairing.value = null
            return
        }
        val peerName = s.peerDeviceId?.let { resolvePeerDisplayName(it, s.peerName) }
            ?: s.peerName?.let(HubNames::clean)
            ?: "Device"
        _pairing.value = PairingUiModel(
            request = FlashPairingRequestUi(
                peerName = peerName,
                peerInitials = FlashPairingMath.initialsFor(peerName),
                numericCode = s.code6 ?: "",
                transport = FlashNetworkTransport.Lan,
                expiresInSeconds = REQUEST_WINDOW_SECONDS,
                peerDeviceId = s.peerDeviceId,
            ),
            phase = uiPhase,
            secondsLeft = PairingUiMapper.secondsLeft(s.expiresAtMs, timeSource.nowMs()),
            peerDeviceId = s.peerDeviceId,
        )
    }

    private fun cancelLinger() {
        lingerJob?.cancel()
        lingerJob = null
    }

    private fun PairingPhase.isTerminalPhase(): Boolean =
        this == PairingPhase.Confirmed ||
            this == PairingPhase.DeclinedByPeer ||
            this == PairingPhase.Expired ||
            this == PairingPhase.Failed

    private fun resetProtocol() {
        cancelLinger()
        val old = protocol.session.value
        FlashLog.i(
            TAG,
            "reset phase=${old.phase} req=${old.requestId?.take(SHORT_ID) ?: "-"}",
        )
        lastUiSignature = null
        collectorJob.cancel()
        protocol = newProtocol()
        collectorJob = launchCollectors()
        _pairing.value = null
    }

    private fun launchCollectors(): Job {
        val p = protocol
        return scope.launch {
            launch { p.session.collect { recomputeUi(it) } }
            launch { p.events.collect { handleEvent(it) } }
            launch { tickWhileInFlight(p) }
        }
    }

    /**
     * Drives request/decision expiry and refreshes the countdown at 1 Hz — but only while [p] has a
     * pairing in flight. This was an unconditional `while (isActive) { …; delay(1s) }` launched from
     * `init`, i.e. ~86,400 scheduler wake-ups a day to service a phase that is [PairingPhase.Idle]
     * except during the few seconds a user spends pairing. An idle pass was cheap — a wake-up and a
     * `StateFlow.value` read, not a query — but it was also unnecessary: the phase is already a flow,
     * so the same edge that makes the tick necessary can start it.
     *
     * Bound to the instance passed in rather than to the `protocol` field, and launched as a child of
     * [collectorJob] so [resetProtocol]'s existing `cancel()` is the ticker's teardown too. A ticker
     * that outlived its instance would never stop: terminal phases absorb every event and never return
     * to Idle, so its `!= Idle` gate would stay true forever — the very defect this fixes.
     *
     * The gate stays at `!= Idle` rather than narrowing to the three phases the reducer acts on. The
     * narrower form is provably equivalent (the reducer returns early when terminal, and the dialog
     * renders the countdown only while active) but it would duplicate, in `:app`, a rule owned by the
     * state machine — worth less than the two recompositions it would save during the terminal linger.
     *
     * [distinctUntilChanged] is load-bearing: a pairing emits several session states, and without it
     * every one would restart [collectLatest]'s block and thereby restart the `delay`, so a chatty
     * handshake could starve the countdown and postpone expiry indefinitely. The `delay` comes before
     * the work because the session emission that started the ticker has already run [recomputeUi] and
     * expiry is 30 s out — so the first tick only decrements the displayed second, which now happens a
     * full second after the dialog appears instead of wherever it fell on a process-wide 1 Hz grid.
     */
    private suspend fun tickWhileInFlight(p: DefaultFlashPairingProtocol) {
        p.session
            .map { it.phase != PairingPhase.Idle }
            .distinctUntilChanged()
            .collectLatest { inFlight ->
                if (!inFlight) return@collectLatest
                while (true) {
                    delay(TICK_MS)
                    p.onTick(timeSource.nowMs())
                    recomputeUi(p.session.value)
                }
            }
    }

    private fun newProtocol(): DefaultFlashPairingProtocol = DefaultFlashPairingProtocol(
        localFingerprintHex = localFingerprintHex,
        localDeviceId = localDeviceId,
        localName = localName,
        localModel = localModel,
        ephemeralPublicKeyProvider = { ephemeralPublicKey },
        // ADR-042: the pairing must cover the key TLS pinned for this peer on this connection.
        peerIdentityPin = { peerId ->
            val stored = trustStore.getPin(FlashDeviceId(peerId))
            val observed = observedPeerPin(peerId)
            if (stored == null && observed == null) {
                FlashLog.w(TAG, "pairing.pin none peer=${peerId.take(SHORT_ID)}")
            }
            stored ?: observed
        },
        // The session holds a single peer at a time; route by its current peerDeviceId (set before
        // any frame is sent, since the reducer runs before sendFrame in the protocol).
        sendFrame = { frame ->
            protocol.session.value.peerDeviceId?.let { peerId ->
                sendToPeer(peerId, PairingWireCodec.encode(frame))
            }
            Unit
        },
        timeSource = timeSource,
    )

    private fun storedTrustedName(peerId: String): String? {
        val target = FlashDeviceId(peerId)
        return trustStore.getTrustedPeers().entries.firstOrNull { it.key == target }?.value
    }

    /** SCH-11: verified names first, then the request's own claim, then older live names (see `FlashPairingCoordinator`). */
    private fun resolvePeerDisplayName(peerId: String, rawName: String?): String =
        verifiedNameResolver(peerId)?.let(HubNames::clean)
            ?: storedTrustedName(peerId)?.let(HubNames::clean)
            ?: rawName?.let(HubNames::clean)
            ?: peerNameResolver(peerId)?.let(HubNames::clean)
            ?: peerId.take(SHORT_ID)

    private fun loadTrusted(): List<NearbyTrustedPeerUi> {
        val rows = trustStore.getTrustedPeers()
            .map { (id, name) ->
                val resolved = peerNameResolver(id.value)?.let(HubNames::clean)
                    ?: HubNames.clean(name)
                    ?: id.value.take(SHORT_ID)
                NearbyTrustedPeerUi(id = id.value, name = resolved, verified = trustStore.isVerified(id))
            }
            .sortedBy { it.name.lowercase() }
        return PeerNameDisambiguator.disambiguate(
            items = rows,
            deviceIdOf = { it.id },
            nameOf = { it.name },
            fingerprintOf = {
                trustStore.getPin(FlashDeviceId(it.id)) ?: synchronized(fingerprints) { fingerprints[it.id] }
            },
            applyName = { item, disambiguated -> item.copy(name = disambiguated) },
        )
    }

    /** User-facing line for a failed pairing; null when the reason needs no explanation. */
    private fun failureMessage(reason: String): String? = when (reason) {
        "peer-update-required" -> "The other device is running an older Flash. Update it, then pair again."
        "identity-mismatch", "commit-mismatch", "paired-material-mismatch", "code-hash-mismatch" ->
            "Pairing stopped: the security check failed. If this keeps happening, something may be " +
                "interfering with the connection."
        PairingAttemptLimiter.REASON_TOO_MANY_ATTEMPTS ->
            "Too many pairing attempts. Wait five minutes, then try again."
        else -> null
    }

    private fun emitMessage(text: String) {
        // Also to logcat. These lines are the only narrative explaining why a pairing attempt did
        // or did not proceed, and the in-app surface for them is transient — a message that
        // scrolls away turns a diagnosable failure into a mystery. `adb logcat -s FLASH_PAIRING`
        // now reads the same story the desktop tier prints to its console.
        FlashLog.i(TAG, text)
        _messages.tryEmit(text)
    }

    private companion object {
        const val TAG = "FLASH_PAIRING"
        const val TICK_MS = 1000L
        const val FINGERPRINT_WAIT_MS = 3000L
        const val FINGERPRINT_POLL_MS = 100L
        /** Time for a best-effort `PAIR_REVOKE` to leave the writer before the host closes the socket. */
        const val PAIR_REVOKE_FLUSH_MS = 250L
        const val REVOKE_NOTICE_INTERVAL_MS = 10_000L

        /**
         * Re-ask cadence inside [FINGERPRINT_WAIT_MS]: at most 8 asks, each answered at most once.
         * Same value as `FlashPairingCoordinator`'s in `:core:security` — the two must agree or the
         * two hosts behave differently under the same lost frame.
         */
        const val HELLO_RESEND_MS = 400L
        const val PAIRED_LINGER_MS = 1800L
        const val REQUEST_WINDOW_SECONDS = 30
        const val SHORT_ID = 8
        const val MESSAGE_BUFFER = 8
    }
}
