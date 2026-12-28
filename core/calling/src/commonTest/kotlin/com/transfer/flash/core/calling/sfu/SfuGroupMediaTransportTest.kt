package com.transfer.flash.core.calling.sfu

import com.shepeliev.webrtckmp.IceConnectionState
import com.shepeliev.webrtckmp.IceTransportPolicy
import com.shepeliev.webrtckmp.MediaStream
import com.shepeliev.webrtckmp.PeerConnectionState
import com.shepeliev.webrtckmp.RtcConfiguration
import com.transfer.flash.core.calling.CallIceResolution
import com.transfer.flash.core.calling.CallMediaPathPolicy
import com.transfer.flash.core.calling.e2ee.GroupMediaEpochKey
import com.transfer.flash.core.calling.e2ee.GroupMediaKeyProvider
import com.transfer.flash.core.calling.model.FlashCallEndReason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SfuGroupMediaTransportTest {

    private class FakeKeyProvider(
        private var current: GroupMediaEpochKey?,
    ) : GroupMediaKeyProvider {
        val updates = MutableSharedFlow<GroupMediaEpochKey>(extraBufferCapacity = 8)
        override suspend fun currentKey(groupId: String): GroupMediaEpochKey? = current
        override fun epochKeys(groupId: String): Flow<GroupMediaEpochKey> = updates
        fun rotateTo(next: GroupMediaEpochKey) {
            current = next
            updates.tryEmit(next)
        }
    }

    private class FakePcHandle(
        override val generation: Int,
        val initialKey: GroupMediaEpochKey,
        val callbacks: SfuPeerConnectionCallbacks,
    ) : SfuPeerConnectionHandle {
        var closed: Boolean = false
        var publishOfferCount: Int = 0
        var iceRestartOfferCount: Int = 0
        var remoteAnswersApplied: Int = 0
        var remoteOffersAnswered: Int = 0
        val installedEpochs = mutableListOf(initialKey.epoch)

        override suspend fun createPublishOffer(iceRestart: Boolean): Pair<SfuSdp, List<SfuLocalTrackSpec>> {
            publishOfferCount++
            if (iceRestart) iceRestartOfferCount++
            return SfuSdp("offer", "v=0\r\no=- $generation 1 IN IP4 127.0.0.1\r\n") to listOf(
                SfuLocalTrackSpec("0", SfuSubscriptionPlanner.KIND_AUDIO),
                SfuLocalTrackSpec("1", SfuSubscriptionPlanner.KIND_VIDEO),
            )
        }

        override suspend fun applyRemoteAnswer(answer: SfuSdp) {
            remoteAnswersApplied++
        }

        override suspend fun acceptRemoteOfferAndCreateAnswer(offer: SfuSdp): SfuSdp {
            remoteOffersAnswered++
            return SfuSdp("answer", "v=0\r\ns=ans-$generation\r\n")
        }

        val configurations = mutableListOf<RtcConfiguration>()

        override suspend fun updateConfiguration(config: RtcConfiguration) {
            configurations += config
        }

        override fun installEpochKey(epoch: Long, keyBytes: ByteArray) {
            installedEpochs += epoch
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeSfuClient(private val leaveHangs: Boolean = false) : SfuSignalingClient {
        private var nextMid = 10
        val createdGenerations = mutableListOf<Int>()
        val publishGenerations = mutableListOf<Int>()
        val subscribedBatches = mutableListOf<Pair<Int, List<SfuRemoteTrackSpec>>>()
        val unsubscribedMids = mutableListOf<Pair<Int, List<String>>>()
        val renegotiatedGenerations = mutableListOf<Int>()
        val leftGenerations = mutableListOf<Int>()
        var failCreateSession: Boolean = false
        var failPublish: Boolean = false

        override suspend fun createSession(
            callId: String,
            groupId: String?,
            generation: Int,
            video: Boolean,
        ): SfuSessionInfo? {
            if (failCreateSession) return null
            createdGenerations += generation
            return SfuSessionInfo(
                callId = callId,
                cfSessionId = "cf-sess-gen-$generation",
                generation = generation,
            )
        }

        override suspend fun publish(
            callId: String,
            generation: Int,
            offer: SfuSdp,
            tracks: List<SfuLocalTrackSpec>,
        ): SfuTracksResult? {
            if (failPublish) return null
            publishGenerations += generation
            return SfuTracksResult(
                generation = generation,
                sessionDescription = SfuSdp("answer", "v=0\r\ns=sfu-ans-$generation\r\n"),
                requiresImmediateRenegotiation = false,
                tracks = tracks.map {
                    SfuTrackOutcome(mid = it.mid, kind = it.kind, trackName = "pub-${it.kind}-$generation")
                },
            )
        }

        override suspend fun subscribe(
            callId: String,
            generation: Int,
            tracks: List<SfuRemoteTrackSpec>,
        ): SfuTracksResult? {
            subscribedBatches += generation to tracks
            val outcomes = tracks.map { spec ->
                SfuTrackOutcome(
                    mid = "sub-${nextMid++}",
                    kind = spec.kind,
                    trackName = "${spec.publisherDeviceId}-${spec.kind}",
                    publisherDeviceId = spec.publisherDeviceId,
                )
            }
            return SfuTracksResult(
                generation = generation,
                sessionDescription = SfuSdp("offer", "v=0\r\ns=sfu-sub-offer-$generation\r\n"),
                requiresImmediateRenegotiation = true,
                tracks = outcomes,
            )
        }

        override suspend fun renegotiate(callId: String, generation: Int, answer: SfuSdp): Boolean {
            renegotiatedGenerations += generation
            return true
        }

        override suspend fun unsubscribe(
            callId: String,
            generation: Int,
            mids: List<String>,
            offer: SfuSdp?,
            force: Boolean,
        ): SfuTracksResult? {
            unsubscribedMids += generation to mids
            return SfuTracksResult(
                generation = generation,
                tracks = mids.map { SfuTrackOutcome(mid = it) },
            )
        }

        override suspend fun leave(callId: String, generation: Int): Boolean {
            leftGenerations += generation
            if (leaveHangs) kotlinx.coroutines.awaitCancellation()
            return true
        }
    }

    private fun readyIce(): CallIceResolution.Ready = CallIceResolution.Ready(
        rtcConfiguration = RtcConfiguration(iceTransportPolicy = IceTransportPolicy.All, iceServers = emptyList()),
        isOffLan = true,
        mediaPolicy = CallMediaPathPolicy.DIRECT_PREFERRED_RELAY_FALLBACK,
        ttlSeconds = null,
    )

    private fun epochKey(epoch: Long): GroupMediaEpochKey =
        GroupMediaEpochKey(
            groupId = "grp-1",
            epoch = epoch,
            keyId = "k-$epoch",
            keyBytes = ByteArray(32) { (it + epoch.toInt()).toByte() },
        )

    // CALL-03 (review 2026-12-17): JSEP forbids changing the ICE pool after setLocalDescription; a TURN renewal that
    // recomputes it must still carry the pool the connection was created with, or the renewed credentials are refused.
    @Test
    fun iceRenewalKeepsThePoolTheConnectionWasCreatedWith() = runTest {
        val client = FakeSfuClient()
        val handles = mutableListOf<FakePcHandle>()
        var resolutions = 0
        val transport = SfuGroupMediaTransport(
            callId = "call-pool",
            groupId = "grp-1",
            localDeviceId = "me",
            video = false,
            scope = backgroundScope,
            sfuClient = client,
            keyProvider = FakeKeyProvider(epochKey(1)),
            resolveIceConfig = {
                resolutions++
                readyIce().copy(
                    rtcConfiguration = RtcConfiguration(
                        iceTransportPolicy = IceTransportPolicy.All,
                        iceServers = emptyList(),
                        iceCandidatePoolSize = if (resolutions == 1) 2 else 0,
                    ),
                    ttlSeconds = 60L,
                )
            },
            pcFactory = { gen, _, _, _, key, cb -> FakePcHandle(gen, key, cb).also(handles::add) },
        )
        assertTrue(transport.start(null))
        advanceTimeBy(60_000L)
        runCurrent()
        val refreshed = handles.single().configurations
        assertTrue(refreshed.isNotEmpty(), "the renewal ran")
        assertTrue(refreshed.all { it.iceCandidatePoolSize == 2 }, "pool stayed latched: ${refreshed.map { it.iceCandidatePoolSize }}")
        transport.close()
    }

    // CALL-07 (review 2026-12-17): a hub that never answers `leave` must not hold the media open; it is released first.
    @Test
    fun aHungLeaveDoesNotHoldTheConnectionOpen() = runTest {
        val client = FakeSfuClient(leaveHangs = true)
        val handles = mutableListOf<FakePcHandle>()
        val transport = SfuGroupMediaTransport(
            callId = "call-leave",
            groupId = "grp-1",
            localDeviceId = "me",
            video = false,
            scope = backgroundScope,
            sfuClient = client,
            keyProvider = FakeKeyProvider(epochKey(1)),
            resolveIceConfig = { readyIce() },
            pcFactory = { gen, _, _, _, key, cb -> FakePcHandle(gen, key, cb).also(handles::add) },
        )
        assertTrue(transport.start(null))
        val started = testScheduler.currentTime
        transport.close()
        assertTrue(handles.single().closed, "the connection is closed")
        assertTrue(client.leftGenerations.isNotEmpty(), "leave was still asked for")
        assertTrue(testScheduler.currentTime - started <= 2_000L, "bounded: ${testScheduler.currentTime - started} ms")
    }

    @Test
    fun startFailsClosedWhenGroupMediaKeyIsMissing() = runTest {
        val client = FakeSfuClient()
        val handles = mutableListOf<FakePcHandle>()
        val transport = SfuGroupMediaTransport(
            callId = "call-1",
            groupId = "grp-1",
            localDeviceId = "me",
            video = true,
            scope = backgroundScope,
            sfuClient = client,
            keyProvider = FakeKeyProvider(null),
            resolveIceConfig = { readyIce() },
            pcFactory = { gen, _, _, _, key, cb -> FakePcHandle(gen, key, cb).also(handles::add) },
        )

        assertFalse(transport.start(null))
        assertTrue(client.createdGenerations.isEmpty())
        assertTrue(handles.isEmpty())
    }

    @Test
    fun startPublishSubscribeVisibleTileSwapAndKeyRotationWorkEndToEnd() = runTest {
        val client = FakeSfuClient()
        val keys = FakeKeyProvider(epochKey(1))
        val handles = mutableListOf<FakePcHandle>()
        val publishedGens = mutableListOf<Int>()

        val transport = SfuGroupMediaTransport(
            callId = "call-2",
            groupId = "grp-1",
            localDeviceId = "me",
            video = true,
            scope = backgroundScope,
            sfuClient = client,
            keyProvider = keys,
            resolveIceConfig = { readyIce() },
            pcFactory = { gen, _, _, _, key, cb -> FakePcHandle(gen, key, cb).also(handles::add) },
            onGenerationPublished = { publishedGens += it },
        )

        assertTrue(transport.start(null))
        assertEquals(1, transport.currentGeneration)
        assertEquals(listOf(1), client.createdGenerations)
        assertEquals(listOf(1), client.publishGenerations)
        assertEquals(listOf(1), publishedGens)
        assertEquals(1, handles.single().remoteAnswersApplied)

        val peers = listOf("p1", "p2", "p3", "p4", "p5")
        transport.updateSubscriptions(
            activePublishers = peers,
            publishersWithVideo = peers.toSet(),
            visiblePeerIds = listOf("p1", "p2", "p3", "p4"),
        )
        assertEquals(5, transport.activeSubscriptions.count { it.kind == SfuSubscriptionPlanner.KIND_AUDIO })
        assertEquals(4, transport.activeSubscriptions.count { it.kind == SfuSubscriptionPlanner.KIND_VIDEO })
        assertEquals(listOf(1), client.renegotiatedGenerations)
        assertEquals(1, handles.single().remoteOffersAnswered)

        // Swap visible tile by pinning p5 -> evicts p4 video, keeps all 5 audios.
        transport.updateSubscriptions(
            activePublishers = peers,
            publishersWithVideo = peers.toSet(),
            pinnedPeerId = "p5",
            visiblePeerIds = listOf("p1", "p2", "p3", "p4"),
        )
        assertEquals(1, client.unsubscribedMids.size)
        val videoPeers = transport.activeSubscriptions
            .filter { it.kind == SfuSubscriptionPlanner.KIND_VIDEO }
            .map { it.publisherDeviceId }
            .toSet()
        assertEquals(setOf("p5", "p1", "p2", "p3"), videoPeers)

        // Mid-call epoch rotation installs new key on active handle.
        keys.rotateTo(epochKey(2))
        runCurrent()
        assertEquals(listOf(1L, 2L), handles.single().installedEpochs)

        transport.close()
        assertTrue(handles.single().closed)
        assertEquals(listOf(1), client.leftGenerations)
    }

    @Test
    fun disconnectedFiveSecondsTriggersIceRestartButTransientDisconnectCancelsIt() = runTest {
        val client = FakeSfuClient()
        val handles = mutableListOf<FakePcHandle>()

        val transport = SfuGroupMediaTransport(
            callId = "call-3",
            groupId = "grp-1",
            localDeviceId = "me",
            video = true,
            scope = backgroundScope,
            sfuClient = client,
            keyProvider = FakeKeyProvider(epochKey(1)),
            resolveIceConfig = { readyIce() },
            pcFactory = { gen, _, _, _, key, cb -> FakePcHandle(gen, key, cb).also(handles::add) },
        )

        assertTrue(transport.start(null))
        val h1 = handles.single()

        // Transient disconnect (2s) recovers before 5s -> no ICE restart.
        h1.callbacks.onIceConnectionState(1, IceConnectionState.Disconnected)
        advanceTimeBy(2_000L)
        runCurrent()
        h1.callbacks.onIceConnectionState(1, IceConnectionState.Connected)
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(0, h1.iceRestartOfferCount)

        // Sustained disconnect (>= 5s) -> ICE restart offer + publish + answer.
        h1.callbacks.onIceConnectionState(1, IceConnectionState.Disconnected)
        advanceTimeBy(SfuGroupMediaTransport.DISCONNECTED_RESTART_DELAY_MS)
        runCurrent()
        assertEquals(1, h1.iceRestartOfferCount)
        assertEquals(listOf(1, 1), client.publishGenerations)
        assertEquals(2, h1.remoteAnswersApplied)
        transport.close()
    }

    @Test
    fun failedRecreatesAtGenerationPlusOneIgnoresStaleGenerationAndEndsAfterThreeFailuresInSixtySeconds() = runTest {
        var fakeNow = 10_000L
        val client = FakeSfuClient()
        val handles = mutableListOf<FakePcHandle>()
        val publishedGens = mutableListOf<Int>()
        val fatalReasons = mutableListOf<FlashCallEndReason>()

        val transport = SfuGroupMediaTransport(
            callId = "call-4",
            groupId = "grp-1",
            localDeviceId = "me",
            video = true,
            scope = backgroundScope,
            sfuClient = client,
            keyProvider = FakeKeyProvider(epochKey(1)),
            resolveIceConfig = { readyIce() },
            pcFactory = { gen, _, _, _, key, cb -> FakePcHandle(gen, key, cb).also(handles::add) },
            nowMs = { fakeNow },
            onGenerationPublished = { publishedGens += it },
            onFatalFailure = { fatalReasons += it },
        )

        assertTrue(transport.start(null))
        transport.updateSubscriptions(
            activePublishers = listOf("p1"),
            publishersWithVideo = setOf("p1"),
        )
        assertEquals(1, transport.currentGeneration)

        // Failure #1 at t=10s -> recreates at generation 2 and re-subscribes p1.
        handles[0].callbacks.onConnectionState(1, PeerConnectionState.Failed)
        runCurrent()
        assertTrue(handles[0].closed)
        assertEquals(2, transport.currentGeneration)
        assertEquals(listOf(1, 2), publishedGens)
        assertEquals(2, transport.activeSubscriptions.size)

        // Stale generation-1 failure event MUST be ignored completely!
        fakeNow += 5_000L
        handles[0].callbacks.onConnectionState(1, PeerConnectionState.Failed)
        handles[0].callbacks.onIceConnectionState(1, IceConnectionState.Failed)
        runCurrent()
        assertEquals(2, transport.currentGeneration)
        assertTrue(fatalReasons.isEmpty())

        // Failure #2 at t=20s -> recreates at generation 3.
        fakeNow += 5_000L
        handles[1].callbacks.onConnectionState(2, PeerConnectionState.Failed)
        runCurrent()
        assertEquals(3, transport.currentGeneration)
        assertTrue(fatalReasons.isEmpty())

        // Failure #3 at t=30s (within 60s window) -> fatal INTERNET_CALL_LOST!
        fakeNow += 10_000L
        handles[2].callbacks.onConnectionState(3, PeerConnectionState.Failed)
        runCurrent()
        assertEquals(listOf(FlashCallEndReason.INTERNET_CALL_LOST), fatalReasons)
        assertTrue(handles[2].closed)
        assertEquals(listOf(3), client.leftGenerations)
    }

    // CALL-04 (review 2026-12-17): libwebrtc reports PC and ICE failure together; that is one outage, not two.
    @Test
    fun pcAndIceFailureOfOneGenerationCountOnce() = runTest {
        var fakeNow = 10_000L
        val client = FakeSfuClient()
        val handles = mutableListOf<FakePcHandle>()
        val fatalReasons = mutableListOf<FlashCallEndReason>()
        val transport = SfuGroupMediaTransport(
            callId = "call-dup",
            groupId = "grp-1",
            localDeviceId = "me",
            video = false,
            scope = backgroundScope,
            sfuClient = client,
            keyProvider = FakeKeyProvider(epochKey(1)),
            resolveIceConfig = { readyIce() },
            pcFactory = { gen, _, _, _, key, cb -> FakePcHandle(gen, key, cb).also(handles::add) },
            nowMs = { fakeNow },
            onFatalFailure = { fatalReasons += it },
        )
        assertTrue(transport.start(null))

        handles[0].callbacks.onConnectionState(1, PeerConnectionState.Failed)
        handles[0].callbacks.onIceConnectionState(1, IceConnectionState.Failed)
        runCurrent()
        assertEquals(2, transport.currentGeneration, "one recreate for one outage")

        fakeNow += 5_000L
        handles[1].callbacks.onConnectionState(2, PeerConnectionState.Failed)
        handles[1].callbacks.onIceConnectionState(2, IceConnectionState.Failed)
        runCurrent()
        assertEquals(3, transport.currentGeneration)
        assertTrue(fatalReasons.isEmpty(), "two outages are under the three-in-a-minute budget")
        transport.close()
    }
}
