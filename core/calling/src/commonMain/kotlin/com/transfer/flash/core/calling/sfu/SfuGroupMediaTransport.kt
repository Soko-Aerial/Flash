@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.calling.sfu

import com.shepeliev.webrtckmp.IceConnectionState
import com.shepeliev.webrtckmp.IceGatheringState
import com.shepeliev.webrtckmp.MediaStream
import com.shepeliev.webrtckmp.MediaStreamTrackKind
import com.shepeliev.webrtckmp.OfferAnswerOptions
import com.shepeliev.webrtckmp.PeerConnection
import com.shepeliev.webrtckmp.PeerConnectionState
import com.shepeliev.webrtckmp.RtcConfiguration
import com.shepeliev.webrtckmp.RtpReceiver
import com.shepeliev.webrtckmp.RtpSender
import com.shepeliev.webrtckmp.SessionDescription
import com.shepeliev.webrtckmp.SessionDescriptionType
import com.shepeliev.webrtckmp.VideoStreamTrack
import com.shepeliev.webrtckmp.audioTracks
import com.shepeliev.webrtckmp.onConnectionStateChange
import com.shepeliev.webrtckmp.onIceConnectionStateChange
import com.shepeliev.webrtckmp.onIceGatheringState
import com.shepeliev.webrtckmp.onTrack
import com.shepeliev.webrtckmp.videoTracks
import com.transfer.flash.core.calling.CallIceResolution
import com.transfer.flash.core.calling.callMediaDispatcher
import com.transfer.flash.core.calling.latchedLegIceConfig
import com.transfer.flash.core.calling.e2ee.GroupMediaEpochKey
import com.transfer.flash.core.calling.e2ee.GroupMediaKeyProvider
import com.transfer.flash.core.calling.e2ee.PlatformFrameCryptorSession
import com.transfer.flash.core.calling.model.FlashCallEndReason
import com.transfer.flash.core.common.concurrent.SyncMap
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.time.SystemTimeSource
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Callback interface emitted by [SfuPeerConnectionHandle] into [SfuGroupMediaTransport], tagged
 * with the generation so stale-generation events are ignored deterministically.
 */
public interface SfuPeerConnectionCallbacks {
    public fun onConnectionState(generation: Int, state: PeerConnectionState)
    public fun onIceConnectionState(generation: Int, state: IceConnectionState)
    public fun onRemoteTrack(generation: Int, mid: String, kind: MediaStreamTrackKind, videoTrack: VideoStreamTrack?)
}

/**
 * Seam over one WebRTC `PeerConnection` + mandatory `PlatformFrameCryptorSession` so
 * [SfuGroupMediaTransport] can be unit-tested deterministically without native WebRTC codecs.
 */
public interface SfuPeerConnectionHandle {
    public val generation: Int
    public suspend fun createPublishOffer(iceRestart: Boolean = false): Pair<SfuSdp, List<SfuLocalTrackSpec>>
    public suspend fun applyRemoteAnswer(answer: SfuSdp)
    public suspend fun acceptRemoteOfferAndCreateAnswer(offer: SfuSdp): SfuSdp
    public suspend fun updateConfiguration(config: RtcConfiguration)
    public fun installEpochKey(epoch: Long, keyBytes: ByteArray)
    public fun close()
}

/** Factory creating one [SfuPeerConnectionHandle] per SFU session generation. */
public fun interface SfuPeerConnectionFactory {
    public suspend fun create(
        generation: Int,
        rtcConfiguration: RtcConfiguration,
        localStream: MediaStream?,
        video: Boolean,
        initialKey: GroupMediaEpochKey,
        callbacks: SfuPeerConnectionCallbacks,
    ): SfuPeerConnectionHandle
}

/**
 * Production [SfuPeerConnectionFactory] using `webrtc-kmp` [PeerConnection] + mandatory
 * [PlatformFrameCryptorSession] (C3-E2EE: every sender and receiver is encrypted with AES-128-GCM
 * before media leaves or reaches the decoder).
 */
public class WebRtcSfuPeerConnectionFactory(
    private val callId: String,
    private val groupId: String,
    private val localDeviceId: String,
    private val scope: CoroutineScope,
) : SfuPeerConnectionFactory {
    private val cryptor = PlatformFrameCryptorSession(callId, groupId)

    override suspend fun create(
        generation: Int,
        rtcConfiguration: RtcConfiguration,
        localStream: MediaStream?,
        video: Boolean,
        initialKey: GroupMediaEpochKey,
        callbacks: SfuPeerConnectionCallbacks,
    ): SfuPeerConnectionHandle = withContext(callMediaDispatcher) {
        cryptor.detachAll()
        cryptor.installEpochKey(initialKey.epoch, initialKey.keyBytes)
        val pc = PeerConnection(rtcConfiguration)
        val senders = ArrayList<Pair<RtpSender, MediaStreamTrackKind>>(2)

        localStream?.audioTracks?.firstOrNull()?.let { audioTrack ->
            val sender = pc.addTrack(audioTrack, localStream)
            cryptor.attachSender(sender, localDeviceId, MediaStreamTrackKind.Audio)
            senders += sender to MediaStreamTrackKind.Audio
        }
        if (video) {
            localStream?.videoTracks?.firstOrNull()?.let { videoTrack ->
                val sender = pc.addTrack(videoTrack, localStream)
                cryptor.attachSender(sender, localDeviceId, MediaStreamTrackKind.Video)
                senders += sender to MediaStreamTrackKind.Video
            }
        }

        val attachedReceivers = HashSet<String>()
        val trackJob = scope.launch(callMediaDispatcher) {
            pc.onTrack.collect { event ->
                val mid = event.transceiver.mid
                val track = event.track
                val kind = track?.kind ?: MediaStreamTrackKind.Video
                if (attachedReceivers.add(mid)) {
                    cryptor.attachReceiver(event.receiver, mid, kind)
                }
                callbacks.onRemoteTrack(generation, mid, kind, track as? VideoStreamTrack)
            }
        }
        val connJob = scope.launch(callMediaDispatcher) {
            pc.onConnectionStateChange.collect { state ->
                callbacks.onConnectionState(generation, state)
            }
        }
        val iceJob = scope.launch(callMediaDispatcher) {
            pc.onIceConnectionStateChange.collect { state ->
                callbacks.onIceConnectionState(generation, state)
            }
        }

        object : SfuPeerConnectionHandle {
            override val generation: Int = generation

            override suspend fun createPublishOffer(iceRestart: Boolean): Pair<SfuSdp, List<SfuLocalTrackSpec>> =
                withContext(callMediaDispatcher) {
                    val offer = pc.createOffer(
                        OfferAnswerOptions(
                            iceRestart = iceRestart,
                            offerToReceiveAudio = false,
                            offerToReceiveVideo = false,
                        ),
                    )
                    pc.setLocalDescription(offer)
                    awaitIceGathering(pc)
                    val gathered = pc.localDescription ?: offer
                    val specs = pc.getTransceivers()
                        .filter { it.sender.track != null && it.mid.isNotBlank() }
                        .map { t ->
                            val kind = if (t.sender.track?.kind == MediaStreamTrackKind.Audio) {
                                SfuSubscriptionPlanner.KIND_AUDIO
                            } else {
                                SfuSubscriptionPlanner.KIND_VIDEO
                            }
                            SfuLocalTrackSpec(mid = t.mid, kind = kind)
                        }
                    SfuSdp(type = "offer", sdp = gathered.sdp) to specs
                }

            override suspend fun applyRemoteAnswer(answer: SfuSdp) = withContext(callMediaDispatcher) {
                pc.setRemoteDescription(SessionDescription(SessionDescriptionType.Answer, answer.sdp))
            }

            override suspend fun acceptRemoteOfferAndCreateAnswer(offer: SfuSdp): SfuSdp =
                withContext(callMediaDispatcher) {
                    pc.setRemoteDescription(SessionDescription(SessionDescriptionType.Offer, offer.sdp))
                    val answer = pc.createAnswer(OfferAnswerOptions())
                    pc.setLocalDescription(answer)
                    awaitIceGathering(pc)
                    val gathered = pc.localDescription ?: answer
                    SfuSdp(type = "answer", sdp = gathered.sdp)
                }

            override suspend fun updateConfiguration(config: RtcConfiguration) = withContext(callMediaDispatcher) {
                // CALL-03: a refused configuration drops renewed TURN credentials; say so instead of swallowing it.
                runCatching { pc.setConfiguration(config) }
                    .onFailure { FlashLog.w("SFU_CALL", "SFU configuration refresh refused: ${it::class.simpleName}") }
                Unit
            }

            override fun installEpochKey(epoch: Long, keyBytes: ByteArray) {
                cryptor.installEpochKey(epoch, keyBytes)
            }

            override fun close() {
                trackJob.cancel()
                connJob.cancel()
                iceJob.cancel()
                cryptor.detachAll()
                runCatching { pc.close() }
            }
        }
    }

    public fun disposeCryptor() {
        cryptor.dispose()
    }

    private suspend fun awaitIceGathering(pc: PeerConnection) {
        if (pc.iceGatheringState == IceGatheringState.Complete) return
        withTimeoutOrNull(ICE_GATHER_TIMEOUT_MS) {
            pc.onIceGatheringState.first { it == IceGatheringState.Complete }
        }
    }

    private companion object {
        const val ICE_GATHER_TIMEOUT_MS: Long = 2_000L
    }
}

/**
 * Single-PeerConnection Cloudflare Realtime SFU media transport (INTERNET-CALLS-CLOUDFLARE-PLAN §6.3, ADR-398).
 *
 * Replaces N per-peer mesh legs with one E2EE PeerConnection to Cloudflare SFU:
 * - Publishes local audio and video once (single encode on Android and desktop).
 * - Subscribes to all active remote audio tracks and at most 4 visible video tracks via [SfuSubscriptionPlanner].
 * - Serializes all SFU mutations under [mutationMutex] to prevent SDP glare.
 * - Restarts ICE if `Disconnected` lasts 5 s; recreates the session at `generation + 1` on `Failed`
 *   (re-publishing & re-subscribing); ignores all events from stale generations.
 * - Ends the call with [FlashCallEndReason.INTERNET_CALL_LOST] ("Internet call lost") after 3 failures within 60 s.
 */
public class SfuGroupMediaTransport(
    public val callId: String,
    public val groupId: String,
    private val localDeviceId: String,
    private val video: Boolean,
    private val scope: CoroutineScope,
    private val sfuClient: SfuSignalingClient,
    private val keyProvider: GroupMediaKeyProvider,
    private val resolveIceConfig: suspend () -> CallIceResolution,
    private val pcFactory: SfuPeerConnectionFactory = WebRtcSfuPeerConnectionFactory(callId, groupId, localDeviceId, scope),
    private val nowMs: () -> Long = { SystemTimeSource.nowMs() },
    private val disconnectedRestartDelayMs: Long = DISCONNECTED_RESTART_DELAY_MS,
    private val failureWindowMs: Long = FAILURE_WINDOW_MS,
    private val maxFailuresInWindow: Int = MAX_FAILURES_IN_WINDOW,
    /** CALL-04: wait before retrying after a recreate that itself failed, so one hub hiccup is not three failures. */
    private val failedRecreateBackoffMs: Long = FAILED_RECREATE_BACKOFF_MS,
    /** CALL-07: the most a hangup waits for the hub to hear `leave`; media is released before it. */
    private val leaveTimeoutMs: Long = LEAVE_TIMEOUT_MS,
    private val onConnected: suspend (generation: Int) -> Unit = {},
    private val onGenerationPublished: suspend (generation: Int) -> Unit = {},
    private val onRemoteVideoTrack: (publisherDeviceId: String, track: VideoStreamTrack?) -> Unit = { _, _ -> },
    private val onFatalFailure: suspend (FlashCallEndReason) -> Unit = {},
) : SfuPeerConnectionCallbacks {

    private val mutationMutex = Mutex()
    private val subscriptionsByMid = SyncMap<String, SfuSubscribedSlot>()
    private val pendingVideoTracksByMid = SyncMap<String, VideoStreamTrack>()
    private val activeVideoByPeer = SyncMap<String, VideoStreamTrack>()
    private val publisherGenerations = HashMap<String, Int>()
    private val failureTimestamps = ArrayDeque<Long>()

    /** CALL-04: libwebrtc reports PC and ICE `Failed` together; one generation is one failure. */
    private var lastFailedGeneration: Int = 0

    private var localStream: MediaStream? = null
    private var currentKey: GroupMediaEpochKey? = null
    private var pcHandle: SfuPeerConnectionHandle? = null

    /** CALL-03: the configuration the current connection was created with; its ICE pool is latched (JSEP). */
    private var pcConfig: RtcConfiguration? = null
    private var cfSessionId: String? = null
    private var disconnectedJob: Job? = null
    private var keyRotationJob: Job? = null
    private var iceRenewalJob: Job? = null

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var _generation: Int = 0
    public val currentGeneration: Int get() = _generation

    /** Snapshot of currently subscribed receiver slots (for tests and UI state). */
    public val activeSubscriptions: List<SfuSubscribedSlot>
        get() = subscriptionsByMid.valuesSnapshot()

    /** Latest subscription plan inputs retained so a generation+1 recreate re-subscribes automatically. */
    private data class SubscriptionView(
        val activePublishers: List<String> = emptyList(),
        val publishersWithVideo: Set<String> = emptySet(),
        val dataSaver: Boolean = false,
        val videoReceiveLimit: Int = SfuSubscriptionPlanner.MAX_VIDEO_SUBSCRIPTIONS,
        val presenterPeerId: String? = null,
        val pinnedPeerId: String? = null,
        val followedSpeakerPeerId: String? = null,
        val visiblePeerIds: List<String> = emptyList(),
    )

    @Volatile
    private var lastView = SubscriptionView()

    /**
     * Starts the SFU transport at generation 1. Fails closed (returns false) if no `GROUP_SEALED_V1`
     * epoch key is available or ICE/SFU setup fails.
     */
    public suspend fun start(stream: MediaStream?): Boolean {
        if (closed) return false
        val key = keyProvider.currentKey(groupId)
        if (key == null) {
            FlashLog.w("SFU_CALL", "Refusing to start SFU call=${callId.take(8)}: no GROUP_SEALED_V1 epoch key (fail-closed)")
            return false
        }
        localStream = stream
        currentKey = key
        startKeyRotationWatcher()
        return establishGeneration(nextGeneration = 1, reason = "start")
    }

    /** Updates remote publisher metadata and reconciles visible-tile subscriptions. */
    public suspend fun updateSubscriptions(
        activePublishers: List<String>,
        publishersWithVideo: Set<String>,
        publisherGenUpdates: Map<String, Int> = emptyMap(),
        dataSaver: Boolean = lastView.dataSaver,
        videoReceiveLimit: Int = lastView.videoReceiveLimit,
        presenterPeerId: String? = lastView.presenterPeerId,
        pinnedPeerId: String? = lastView.pinnedPeerId,
        followedSpeakerPeerId: String? = lastView.followedSpeakerPeerId,
        visiblePeerIds: List<String> = lastView.visiblePeerIds,
    ) {
        if (closed) return
        lastView = SubscriptionView(
            activePublishers = activePublishers,
            publishersWithVideo = publishersWithVideo,
            dataSaver = dataSaver,
            videoReceiveLimit = videoReceiveLimit,
            presenterPeerId = presenterPeerId,
            pinnedPeerId = pinnedPeerId,
            followedSpeakerPeerId = followedSpeakerPeerId,
            visiblePeerIds = visiblePeerIds,
        )
        mutationMutex.withLock {
            if (closed || _generation <= 0 || pcHandle == null) return@withLock
            for ((peer, gen) in publisherGenUpdates) {
                if (gen > 0) publisherGenerations[peer] = gen
            }
            reconcileSubscriptionsLocked()
        }
    }

    /** Removes a departed peer's subscriptions and clears its remote video track. */
    public suspend fun onPublisherLeft(peerId: String) {
        if (closed) return
        val nextPublishers = lastView.activePublishers.filter { it != peerId }
        val nextVideo = lastView.publishersWithVideo - peerId
        val nextVisible = lastView.visiblePeerIds.filter { it != peerId }
        updateSubscriptions(
            activePublishers = nextPublishers,
            publishersWithVideo = nextVideo,
            visiblePeerIds = nextVisible,
            pinnedPeerId = lastView.pinnedPeerId?.takeIf { it != peerId },
            presenterPeerId = lastView.presenterPeerId?.takeIf { it != peerId },
            followedSpeakerPeerId = lastView.followedSpeakerPeerId?.takeIf { it != peerId },
        )
    }

    override fun onConnectionState(generation: Int, state: PeerConnectionState) {
        if (closed || generation != _generation) return
        FlashLog.i("SFU_CALL", "call=${callId.take(8)} gen=$generation pcState=$state")
        when (state) {
            PeerConnectionState.Connected -> {
                disconnectedJob?.cancel()
                disconnectedJob = null
                scope.launch { onConnected(generation) }
            }
            PeerConnectionState.Disconnected -> scheduleDisconnectedRestart(generation)
            PeerConnectionState.Failed -> {
                disconnectedJob?.cancel()
                disconnectedJob = null
                scope.launch { handleTransportFailure(generation, "pc_failed") }
            }
            else -> Unit
        }
    }

    override fun onIceConnectionState(generation: Int, state: IceConnectionState) {
        if (closed || generation != _generation) return
        FlashLog.i("SFU_CALL", "call=${callId.take(8)} gen=$generation iceState=$state")
        when (state) {
            IceConnectionState.Connected, IceConnectionState.Completed -> {
                disconnectedJob?.cancel()
                disconnectedJob = null
            }
            IceConnectionState.Disconnected -> scheduleDisconnectedRestart(generation)
            IceConnectionState.Failed -> {
                disconnectedJob?.cancel()
                disconnectedJob = null
                scope.launch { handleTransportFailure(generation, "ice_failed") }
            }
            else -> Unit
        }
    }

    override fun onRemoteTrack(
        generation: Int,
        mid: String,
        kind: MediaStreamTrackKind,
        videoTrack: VideoStreamTrack?,
    ) {
        if (closed || generation != _generation || kind != MediaStreamTrackKind.Video || videoTrack == null) return
        val slot = subscriptionsByMid[mid]
        if (slot != null && slot.kind == SfuSubscriptionPlanner.KIND_VIDEO) {
            activeVideoByPeer[slot.publisherDeviceId] = videoTrack
            onRemoteVideoTrack(slot.publisherDeviceId, videoTrack)
        } else {
            pendingVideoTracksByMid[mid] = videoTrack
        }
    }

    /** Cleanly leaves the SFU call, closes tracks, and wipes E2EE keys. Idempotent. */
    public suspend fun close() {
        if (closed) return
        closed = true
        disconnectedJob?.cancel()
        disconnectedJob = null
        keyRotationJob?.cancel()
        keyRotationJob = null
        iceRenewalJob?.cancel()
        iceRenewalJob = null

        val genToLeave = _generation
        val leave = mutationMutex.withLock {
            runCatching { pcHandle?.close() }
            pcHandle = null
            val peers = activeVideoByPeer.keysSnapshot()
            activeVideoByPeer.clear()
            subscriptionsByMid.clear()
            pendingVideoTracksByMid.clear()
            peers.forEach { onRemoteVideoTrack(it, null) }
            val hadSession = genToLeave > 0 && cfSessionId != null
            cfSessionId = null
            hadSession
        }
        currentKey?.wipe()
        currentKey = null
        (pcFactory as? WebRtcSfuPeerConnectionFactory)?.disposeCryptor()
        // CALL-07: everything local is released first, and the hub `leave` is bounded. Teardown runs NonCancellable, so an
        // unbounded call to a dead hub held the camera and microphone for the client's whole timeout (20 s or more).
        if (leave) {
            withTimeoutOrNull(leaveTimeoutMs) { runCatching { sfuClient.leave(callId, genToLeave) } }
                ?: FlashLog.w("SFU_CALL", "SFU leave timed out after ${leaveTimeoutMs}ms; the hub ends the session on its own")
        }
    }

    private fun startKeyRotationWatcher() {
        keyRotationJob?.cancel()
        keyRotationJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            keyProvider.epochKeys(groupId).collect { rotated ->
                if (closed) return@collect
                currentKey?.wipe()
                currentKey = rotated
                pcHandle?.installEpochKey(rotated.epoch, rotated.keyBytes)
            }
        }
    }

    private fun scheduleDisconnectedRestart(generation: Int) {
        if (disconnectedJob?.isActive == true) return
        disconnectedJob = scope.launch {
            delay(disconnectedRestartDelayMs)
            if (closed || generation != _generation) return@launch
            val restarted = attemptIceRestart(generation)
            if (!restarted) {
                handleTransportFailure(generation, "ice_restart_failed")
            }
        }
    }

    private suspend fun attemptIceRestart(generation: Int): Boolean = mutationMutex.withLock {
        if (closed || generation != _generation) return@withLock false
        val handle = pcHandle ?: return@withLock false
        FlashProbe.emit("cf.sfu", "call" to FlashProbe.short(callId), "op" to "ice_restart", "gen" to generation)
        return@withLock try {
            val ice = resolveIceConfig()
            if (ice is CallIceResolution.Ready) {
                handle.updateConfiguration(latchedLegIceConfig(pcConfig, ice.rtcConfiguration))
            }
            val (offer, tracks) = handle.createPublishOffer(iceRestart = true)
            if (tracks.isEmpty()) return@withLock false
            val reply = sfuClient.publish(callId, generation, offer, tracks) ?: return@withLock false
            val answer = reply.sessionDescription ?: return@withLock false
            handle.applyRemoteAnswer(answer)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FlashLog.w("SFU_CALL", "ICE restart failed call=${callId.take(8)} gen=$generation: ${t.message}")
            false
        }
    }

    private suspend fun handleTransportFailure(failedGeneration: Int, reason: String) {
        var generation = failedGeneration
        var why = reason
        while (true) {
            if (closed || generation != _generation) return
            val now = nowMs()
            val count = mutationMutex.withLock {
                if (closed || generation != _generation || generation <= lastFailedGeneration) return
                lastFailedGeneration = generation
                while (failureTimestamps.isNotEmpty() && now - failureTimestamps.first() > failureWindowMs) {
                    failureTimestamps.removeFirst()
                }
                failureTimestamps.addLast(now)
                failureTimestamps.size
            }
            FlashProbe.emit(
                "cf.sfu",
                "call" to FlashProbe.short(callId),
                "op" to "failure",
                "gen" to generation,
                "reason" to why,
                "count" to count,
            )
            if (count >= maxFailuresInWindow) {
                FlashLog.w("SFU_CALL", "SFU call=${callId.take(8)} reached $maxFailuresInWindow failures in ${failureWindowMs / 1000}s; ending")
                close()
                onFatalFailure(FlashCallEndReason.INTERNET_CALL_LOST)
                return
            }
            if (why == RECREATE_FAILED) delay(failedRecreateBackoffMs)
            if (closed || generation != _generation) return
            val nextGen = generation + 1
            if (establishGeneration(nextGen, reason = why) || closed) return
            // A recreate that failed before it took the generation (ICE or key unavailable) still consumed it: adopt it,
            // so the failure is counted against the budget instead of leaving the call on a dead connection.
            mutationMutex.withLock { if (!closed && _generation < nextGen) _generation = nextGen }
            generation = nextGen
            why = RECREATE_FAILED
        }
    }

    private suspend fun establishGeneration(nextGeneration: Int, reason: String): Boolean {
        val ice = resolveIceConfig()
        if (ice !is CallIceResolution.Ready) {
            FlashLog.w("SFU_CALL", "SFU call=${callId.take(8)} gen=$nextGeneration ICE unavailable")
            return false
        }
        val key = currentKey ?: keyProvider.currentKey(groupId) ?: return false
        currentKey = key

        var publishedGen: Int? = null
        val ok = mutationMutex.withLock {
            if (closed) return@withLock false
            val previousHandle = pcHandle
            pcHandle = null
            runCatching { previousHandle?.close() }
            val clearedPeers = activeVideoByPeer.keysSnapshot()
            activeVideoByPeer.clear()
            subscriptionsByMid.clear()
            pendingVideoTracksByMid.clear()
            clearedPeers.forEach { onRemoteVideoTrack(it, null) }

            _generation = nextGeneration
            val session = sfuClient.createSession(callId, groupId, nextGeneration, video)
                ?: return@withLock false
            cfSessionId = session.cfSessionId
            for (pub in session.publishedTracks) {
                publisherGenerations[pub.publisherDeviceId] = pub.generation
            }

            val handle = pcFactory.create(
                generation = nextGeneration,
                rtcConfiguration = ice.rtcConfiguration,
                localStream = localStream,
                video = video,
                initialKey = key,
                callbacks = this@SfuGroupMediaTransport,
            )
            pcHandle = handle
            pcConfig = ice.rtcConfiguration

            val (offer, localTracks) = handle.createPublishOffer(iceRestart = false)
            if (localTracks.isNotEmpty()) {
                val pubReply = sfuClient.publish(callId, nextGeneration, offer, localTracks)
                    ?: return@withLock false
                val answer = pubReply.sessionDescription ?: return@withLock false
                handle.applyRemoteAnswer(answer)
            }
            publishedGen = nextGeneration
            reconcileSubscriptionsLocked()
            armIceRenewal(nextGeneration, ice.ttlSeconds)
            FlashProbe.emit(
                "cf.sfu",
                "call" to FlashProbe.short(callId),
                "op" to "gen_ready",
                "gen" to nextGeneration,
                "reason" to reason,
            )
            true
        }
        if (ok && publishedGen != null) {
            onGenerationPublished(publishedGen!!)
        }
        return ok
    }

    private suspend fun reconcileSubscriptionsLocked() {
        val handle = pcHandle ?: return
        val gen = _generation
        val view = lastView
        val current = subscriptionsByMid.valuesSnapshot()
        val diff = SfuSubscriptionPlanner.plan(
            localDeviceId = localDeviceId,
            activePublishers = view.activePublishers,
            publishersWithVideo = view.publishersWithVideo,
            publisherGenerations = publisherGenerations,
            currentSubscriptions = current,
            callIsVideo = video,
            dataSaver = view.dataSaver,
            videoReceiveLimit = view.videoReceiveLimit,
            presenterPeerId = view.presenterPeerId,
            pinnedPeerId = view.pinnedPeerId,
            followedSpeakerPeerId = view.followedSpeakerPeerId,
            visiblePeerIds = view.visiblePeerIds,
        )
        if (diff.isEmpty) return

        if (diff.toUnsubscribeMids.isNotEmpty()) {
            val unsubReply = sfuClient.unsubscribe(callId, gen, diff.toUnsubscribeMids, offer = null, force = true)
            if (unsubReply != null) {
                val droppedVideoPeers = ArrayList<String>()
                for (mid in diff.toUnsubscribeMids) {
                    val removed = subscriptionsByMid.remove(mid)
                    pendingVideoTracksByMid.remove(mid)
                    if (removed != null && removed.kind == SfuSubscriptionPlanner.KIND_VIDEO) {
                        activeVideoByPeer.remove(removed.publisherDeviceId)
                        droppedVideoPeers += removed.publisherDeviceId
                    }
                }
                droppedVideoPeers.forEach { onRemoteVideoTrack(it, null) }
            }
        }

        if (diff.toSubscribe.isNotEmpty()) {
            val subReply = sfuClient.subscribe(callId, gen, diff.toSubscribe) ?: return
            val delivered = ArrayList<Pair<String, VideoStreamTrack>>()
            for (outcome in subReply.tracks) {
                if (!outcome.ok || outcome.mid.isBlank() || outcome.publisherDeviceId.isBlank()) continue
                val pubGen = publisherGenerations[outcome.publisherDeviceId] ?: 1
                subscriptionsByMid[outcome.mid] = SfuSubscribedSlot(
                    mid = outcome.mid,
                    publisherDeviceId = outcome.publisherDeviceId,
                    kind = outcome.kind,
                    publisherGeneration = pubGen,
                )
                if (outcome.kind == SfuSubscriptionPlanner.KIND_VIDEO) {
                    val pending = pendingVideoTracksByMid.remove(outcome.mid)
                    if (pending != null) {
                        activeVideoByPeer[outcome.publisherDeviceId] = pending
                        delivered += outcome.publisherDeviceId to pending
                    }
                }
            }
            delivered.forEach { (peer, track) -> onRemoteVideoTrack(peer, track) }

            if (subReply.requiresImmediateRenegotiation) {
                val remoteOffer = subReply.sessionDescription ?: return
                val answer = handle.acceptRemoteOfferAndCreateAnswer(remoteOffer)
                sfuClient.renegotiate(callId, gen, answer)
            }
        }
    }

    private fun armIceRenewal(generation: Int, initialTtlSeconds: Long?) {
        iceRenewalJob?.cancel()
        val startTtl = initialTtlSeconds ?: return
        if (startTtl <= 0L) return
        iceRenewalJob = scope.launch {
            var ttl: Long = startTtl
            while (!closed && generation == _generation) {
                val waitMs = (ttl * 750L).coerceAtLeast(MIN_ICE_RENEWAL_MS)
                delay(waitMs)
                if (closed || generation != _generation) break
                val refreshed = resolveIceConfig()
                if (refreshed is CallIceResolution.Ready) {
                    mutationMutex.withLock {
                        if (!closed && generation == _generation) {
                            pcHandle?.updateConfiguration(latchedLegIceConfig(pcConfig, refreshed.rtcConfiguration))
                        }
                    }
                    ttl = refreshed.ttlSeconds?.takeIf { it > 0L } ?: ttl
                }
            }
        }
    }

    public companion object {
        /** §6.3: if ICE stays `disconnected` for 5 s, restart ICE. */
        public const val DISCONNECTED_RESTART_DELAY_MS: Long = 5_000L

        /** §6.3: after 3 failures within 60 s, end the call with "Internet call lost". */
        public const val FAILURE_WINDOW_MS: Long = 60_000L
        public const val MAX_FAILURES_IN_WINDOW: Int = 3
        private const val MIN_ICE_RENEWAL_MS: Long = 30_000L
        private const val FAILED_RECREATE_BACKOFF_MS: Long = 2_000L
        private const val LEAVE_TIMEOUT_MS: Long = 2_000L
        private const val RECREATE_FAILED: String = "recreate_failed"
    }
}
