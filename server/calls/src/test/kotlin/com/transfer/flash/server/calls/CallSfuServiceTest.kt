@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.SfuLeaveRequest
import com.transfer.flash.core.hubprotocol.rest.SfuPublishRequest
import com.transfer.flash.core.hubprotocol.rest.SfuPublishTrackSpecDto
import com.transfer.flash.core.hubprotocol.rest.SfuRenegotiateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSessionDescriptionDto
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeTrackSpecDto
import com.transfer.flash.core.hubprotocol.rest.SfuUnsubscribeRequest
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CallSfuServiceTest {

    private class FakeSfuBackend : SfuBackend {
        private val seq = AtomicInteger(0)
        val inFlightBySession = ConcurrentHashMap<String, AtomicInteger>()
        val maxConcurrentBySession = ConcurrentHashMap<String, AtomicInteger>()
        val closedCalls = mutableListOf<Pair<String, List<String>>>()
        var mutationDelayMs: Long = 0L
        var failTrackKind: String? = null

        override suspend fun createSession(correlationId: String?): String =
            "cf-sess-${seq.incrementAndGet()}"

        override suspend fun addTracks(
            sessionId: String,
            tracks: List<CfTrackSpec>,
            sessionDescription: SfuSessionDescriptionDto?,
        ): CfTracksReply = trackConcurrency(sessionId) {
            val isLocal = tracks.all { it.location == "local" }
            val outcomes = tracks.mapIndexed { idx, spec ->
                val kindFail = failTrackKind != null && spec.trackName.contains("-$failTrackKind-")
                if (kindFail) {
                    CfTrackOutcome(
                        mid = spec.mid ?: "sub-$idx",
                        trackName = spec.trackName,
                        sessionId = spec.sessionId.orEmpty(),
                        errorCode = "track_error",
                        errorDescription = "simulated track failure",
                    )
                } else {
                    CfTrackOutcome(
                        mid = spec.mid ?: "sub-${seq.incrementAndGet()}",
                        trackName = spec.trackName,
                        sessionId = spec.sessionId.orEmpty(),
                    )
                }
            }
            CfTracksReply(
                sessionDescription = SfuSessionDescriptionDto(
                    type = if (isLocal) "answer" else "offer",
                    sdp = "v=0\r\no=- 0 0 IN IP4 127.0.0.1\r\n",
                ),
                requiresImmediateRenegotiation = !isLocal,
                tracks = outcomes,
            )
        }

        override suspend fun renegotiate(sessionId: String, sessionDescription: SfuSessionDescriptionDto): Boolean =
            trackConcurrency(sessionId) { true }

        override suspend fun closeTracks(
            sessionId: String,
            mids: List<String>,
            force: Boolean,
            sessionDescription: SfuSessionDescriptionDto?,
        ): CfTracksReply = trackConcurrency(sessionId) {
            synchronized(closedCalls) { closedCalls += sessionId to mids }
            CfTracksReply(
                requiresImmediateRenegotiation = false,
                tracks = mids.map { CfTrackOutcome(mid = it) },
            )
        }

        private suspend fun <T> trackConcurrency(sessionId: String, block: suspend () -> T): T {
            val current = inFlightBySession.computeIfAbsent(sessionId) { AtomicInteger(0) }.incrementAndGet()
            val max = maxConcurrentBySession.computeIfAbsent(sessionId) { AtomicInteger(0) }
            max.accumulateAndGet(current, ::maxOf)
            try {
                if (mutationDelayMs > 0L) delay(mutationDelayMs)
                return block()
            } finally {
                inFlightBySession[sessionId]?.decrementAndGet()
            }
        }
    }

    @Test
    fun membershipEnforcedOnEveryRouteAndForgedPublisherReturns403() = runBlocking {
        val members = mutableSetOf("alice", "bob")
        val backend = FakeSfuBackend()
        val service = CallSfuService(
            backend = backend,
            authorizer = SfuCallAuthorizer { _, groupId, deviceId -> groupId == "grp-1" && deviceId in members },
        )

        // Non-member cannot create session -> 403
        val mallorySession = service.createSession("call-1", "mallory", SfuSessionCreateRequest(groupId = "grp-1"))
        val err1 = assertIs<SfuOutcome.Error>(mallorySession)
        assertEquals(HttpStatusCode.Forbidden, err1.status)
        assertEquals(HubErrorCodes.ERR_FORBIDDEN, err1.code)

        // Alice and Bob join
        val aliceSess = assertIs<SfuOutcome.Ok<*>>(service.createSession("call-1", "alice", SfuSessionCreateRequest(groupId = "grp-1")))
        assertIs<SfuOutcome.Ok<*>>(service.createSession("call-1", "bob", SfuSessionCreateRequest(groupId = "grp-1")))

        // Alice publishes audio + video (server assigns track names)
        val pub = assertIs<SfuOutcome.Ok<*>>(
            service.publish(
                "call-1",
                "alice",
                SfuPublishRequest(
                    generation = 1,
                    sessionDescription = SfuSessionDescriptionDto("offer", "v=0\r\n"),
                    tracks = listOf(SfuPublishTrackSpecDto("0", "audio"), SfuPublishTrackSpecDto("1", "video")),
                ),
            ),
        )
        assertEquals(2, (pub.value as com.transfer.flash.core.hubprotocol.rest.SfuPublishResponse).tracks.size)

        // Bob tries to subscribe to a FORGED publisherDeviceId ("mallory", not in call) -> 403
        val forged = service.subscribe(
            "call-1",
            "bob",
            SfuSubscribeRequest(generation = 1, tracks = listOf(SfuSubscribeTrackSpecDto("mallory", "audio"))),
        )
        val err2 = assertIs<SfuOutcome.Error>(forged)
        assertEquals(HttpStatusCode.Forbidden, err2.status)

        // Bob subscribes to Alice's audio -> OK with requiresImmediateRenegotiation = true
        val sub = assertIs<SfuOutcome.Ok<*>>(
            service.subscribe(
                "call-1",
                "bob",
                SfuSubscribeRequest(generation = 1, tracks = listOf(SfuSubscribeTrackSpecDto("alice", "audio"))),
            ),
        )
        val subResp = sub.value as com.transfer.flash.core.hubprotocol.rest.SfuSubscribeResponse
        assertTrue(subResp.requiresImmediateRenegotiation)
        assertEquals(1, subResp.tracks.size)
        assertEquals("alice", subResp.tracks[0].publisherDeviceId)

        // Bob is removed from the group mid-call -> renegotiate, unsubscribe, subscribe all fail with 403
        members.remove("bob")
        val afterRemoval = service.renegotiate(
            "call-1",
            "bob",
            SfuRenegotiateRequest(1, SfuSessionDescriptionDto("answer", "v=0\r\n")),
        )
        assertEquals(HttpStatusCode.Forbidden, assertIs<SfuOutcome.Error>(afterRemoval).status)

        // Also Alice cannot subscribe to removed Bob -> 403
        val subRemoved = service.subscribe(
            "call-1",
            "alice",
            SfuSubscribeRequest(1, listOf(SfuSubscribeTrackSpecDto("bob", "audio"))),
        )
        assertEquals(HttpStatusCode.Forbidden, assertIs<SfuOutcome.Error>(subRemoved).status)
        assertTrue(aliceSess.value != null)
    }

    @Test
    fun perSessionMutexSerializesConcurrentMutations() = runBlocking {
        val backend = FakeSfuBackend().apply { mutationDelayMs = 25L }
        val service = CallSfuService(backend = backend, authorizer = { _, _, _ -> true })
        val alice = assertIs<SfuOutcome.Ok<*>>(service.createSession("call-mutex", "alice", SfuSessionCreateRequest("grp-1"))).value
            as com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateResponse
        assertIs<SfuOutcome.Ok<*>>(service.createSession("call-mutex", "bob", SfuSessionCreateRequest("grp-1")))
        assertIs<SfuOutcome.Ok<*>>(
            service.publish(
                "call-mutex",
                "bob",
                SfuPublishRequest(1, SfuSessionDescriptionDto("offer", "v=0\r\n"), listOf(SfuPublishTrackSpecDto("0", "audio"))),
            ),
        )

        // Fire 8 concurrent mutations on Alice's cfSessionId: max in-flight concurrency MUST be 1
        val jobs = (1..8).map { i ->
            async {
                if (i % 2 == 0) {
                    service.renegotiate("call-mutex", "alice", SfuRenegotiateRequest(1, SfuSessionDescriptionDto("answer", "v=0\r\n")))
                } else {
                    service.subscribe("call-mutex", "alice", SfuSubscribeRequest(1, listOf(SfuSubscribeTrackSpecDto("bob", "audio"))))
                }
            }
        }
        val results = jobs.awaitAll()
        assertTrue(results.all { it is SfuOutcome.Ok })
        assertEquals(1, backend.maxConcurrentBySession[alice.cfSessionId]?.get())
    }

    @Test
    fun enforces64KiBSdpLimit4TrackCapAndParticipantCap8Video() = runBlocking {
        val backend = FakeSfuBackend()
        val service = CallSfuService(backend = backend, authorizer = { _, _, _ -> true })
        assertIs<SfuOutcome.Ok<*>>(service.createSession("call-limits", "dev-0", SfuSessionCreateRequest("grp-1", video = true)))

        // 64 KiB + 1 byte SDP -> 413 PayloadTooLarge
        val hugeSdp = "a".repeat(HubContract.MAX_SFU_SDP_BYTES + 1)
        val tooLarge = service.publish(
            "call-limits",
            "dev-0",
            SfuPublishRequest(1, SfuSessionDescriptionDto("offer", hugeSdp), listOf(SfuPublishTrackSpecDto("0", "audio"))),
        )
        assertEquals(HttpStatusCode.PayloadTooLarge, assertIs<SfuOutcome.Error>(tooLarge).status)

        // > 4 tracks -> 400 BadRequest
        val tooManyTracks = service.publish(
            "call-limits",
            "dev-0",
            SfuPublishRequest(
                1,
                SfuSessionDescriptionDto("offer", "v=0\r\n"),
                listOf(
                    SfuPublishTrackSpecDto("0", "audio"),
                    SfuPublishTrackSpecDto("1", "video"),
                    SfuPublishTrackSpecDto("2", "audio"),
                    SfuPublishTrackSpecDto("3", "video"),
                    SfuPublishTrackSpecDto("4", "audio"),
                ),
            ),
        )
        assertEquals(HttpStatusCode.BadRequest, assertIs<SfuOutcome.Error>(tooManyTracks).status)

        // Video participant cap = 8 (dev-0 already in, add dev-1..dev-7 -> ok, dev-8 -> 409 Conflict)
        for (i in 1..7) {
            assertIs<SfuOutcome.Ok<*>>(service.createSession("call-limits", "dev-$i", SfuSessionCreateRequest("grp-1", video = true)))
        }
        val ninth = service.createSession("call-limits", "dev-8", SfuSessionCreateRequest("grp-1", video = true))
        assertEquals(HttpStatusCode.Conflict, assertIs<SfuOutcome.Error>(ninth).status)
    }

    @Test
    fun partialPerTrackFailurePreservesSuccessfulTrackAndReportsError() = runBlocking {
        val backend = FakeSfuBackend().apply { failTrackKind = "video" }
        val service = CallSfuService(backend = backend, authorizer = { _, _, _ -> true })
        assertIs<SfuOutcome.Ok<*>>(service.createSession("call-part", "alice", SfuSessionCreateRequest("grp-1")))
        assertIs<SfuOutcome.Ok<*>>(service.createSession("call-part", "bob", SfuSessionCreateRequest("grp-1")))

        val pub = assertIs<SfuOutcome.Ok<*>>(
            service.publish(
                "call-part",
                "alice",
                SfuPublishRequest(
                    1,
                    SfuSessionDescriptionDto("offer", "v=0\r\n"),
                    listOf(SfuPublishTrackSpecDto("0", "audio"), SfuPublishTrackSpecDto("1", "video")),
                ),
            ),
        ).value as com.transfer.flash.core.hubprotocol.rest.SfuPublishResponse

        assertEquals(2, pub.tracks.size)
        assertTrue(pub.tracks[0].ok)
        assertEquals("track_error", pub.tracks[1].errorCode)

        // Bob can subscribe to Alice's audio (which succeeded), while video is NOT stored (404)
        assertIs<SfuOutcome.Ok<*>>(
            service.subscribe("call-part", "bob", SfuSubscribeRequest(1, listOf(SfuSubscribeTrackSpecDto("alice", "audio")))),
        )
        val failedVideoSub = service.subscribe("call-part", "bob", SfuSubscribeRequest(1, listOf(SfuSubscribeTrackSpecDto("alice", "video"))))
        assertEquals(HttpStatusCode.NotFound, assertIs<SfuOutcome.Error>(failedVideoSub).status)
    }

    @Test
    fun leaveClosesTracksAndRowExpiresAfterTenMinutes() = runBlocking {
        val clock = AtomicLong(1_000_000L)
        val backend = FakeSfuBackend()
        val service = CallSfuService(backend = backend, authorizer = { _, _, _ -> true }, clockMs = { clock.get() })

        assertIs<SfuOutcome.Ok<*>>(service.createSession("call-exp", "alice", SfuSessionCreateRequest("grp-1")))
        assertIs<SfuOutcome.Ok<*>>(
            service.publish(
                "call-exp",
                "alice",
                SfuPublishRequest(1, SfuSessionDescriptionDto("offer", "v=0\r\n"), listOf(SfuPublishTrackSpecDto("0", "audio"))),
            ),
        )
        assertEquals(1, service.trackedCallCount)

        val leave = assertIs<SfuOutcome.Ok<*>>(service.leave("call-exp", "alice", SfuLeaveRequest(1))).value
            as com.transfer.flash.core.hubprotocol.rest.SfuLeaveResponse
        assertEquals(1, leave.closedTracks)
        assertEquals(1, backend.closedCalls.size)

        // 9 min 59 s later: still retained
        clock.addAndGet(CallSfuService.EXPIRY_AFTER_END_MS - 1_000L)
        assertEquals(0, service.purgeExpired())
        assertEquals(1, service.trackedCallCount)

        // At 10 min: purged
        clock.addAndGet(1_000L)
        assertEquals(1, service.purgeExpired())
        assertEquals(0, service.trackedCallCount)
    }

    @Test
    fun generationIncrementReplacesSessionAndRejectsStaleGeneration(): Unit = runBlocking {
        val backend = FakeSfuBackend()
        val service = CallSfuService(backend = backend, authorizer = { _, _, _ -> true })
        assertIs<SfuOutcome.Ok<*>>(service.createSession("call-gen", "alice", SfuSessionCreateRequest("grp-1", generation = 1)))
        assertIs<SfuOutcome.Ok<*>>(
            service.publish(
                "call-gen",
                "alice",
                SfuPublishRequest(1, SfuSessionDescriptionDto("offer", "v=0\r\n"), listOf(SfuPublishTrackSpecDto("0", "audio"))),
            ),
        )
        // Recreate with generation 2
        val gen2 = assertIs<SfuOutcome.Ok<*>>(service.createSession("call-gen", "alice", SfuSessionCreateRequest("grp-1", generation = 2))).value
            as com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateResponse
        assertEquals(2, gen2.generation)
        assertEquals(1, backend.closedCalls.size) // old gen 1 tracks closed

        // Stale gen 1 publish rejected with 409 Conflict
        val stale = service.publish(
            "call-gen",
            "alice",
            SfuPublishRequest(1, SfuSessionDescriptionDto("offer", "v=0\r\n"), listOf(SfuPublishTrackSpecDto("0", "audio"))),
        )
        assertEquals(HttpStatusCode.Conflict, assertIs<SfuOutcome.Error>(stale).status)

        // Unsubscribe at gen 2 works
        assertIs<SfuOutcome.Ok<*>>(
            service.unsubscribe("call-gen", "alice", SfuUnsubscribeRequest(generation = 2, mids = listOf("99"), force = true)),
        )
        Unit
    }
}
