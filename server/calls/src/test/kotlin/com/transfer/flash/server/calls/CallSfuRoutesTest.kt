@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.certs.RevocationList
import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.SfuLeaveRequest
import com.transfer.flash.core.hubprotocol.rest.SfuPublishRequest
import com.transfer.flash.core.hubprotocol.rest.SfuPublishResponse
import com.transfer.flash.core.hubprotocol.rest.SfuPublishTrackSpecDto
import com.transfer.flash.core.hubprotocol.rest.SfuRenegotiateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateResponse
import com.transfer.flash.core.hubprotocol.rest.SfuSessionDescriptionDto
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeResponse
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeTrackSpecDto
import com.transfer.flash.core.hubprotocol.rest.SfuUnsubscribeRequest
import com.transfer.flash.server.auth.BearerPrincipalResolver
import com.transfer.flash.server.auth.BearerTokenStore
import com.transfer.flash.server.auth.RevocationService
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.http.TokenBucketLimiter
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CallSfuRoutesTest {

    private class StubBackend : SfuBackend {
        private var count = 0
        override suspend fun createSession(correlationId: String?): String = "cf-http-${++count}"
        override suspend fun addTracks(
            sessionId: String,
            tracks: List<CfTrackSpec>,
            sessionDescription: SfuSessionDescriptionDto?,
        ): CfTracksReply {
            val isLocal = tracks.all { it.location == "local" }
            return CfTracksReply(
                sessionDescription = SfuSessionDescriptionDto(if (isLocal) "answer" else "offer", "v=0\r\n"),
                requiresImmediateRenegotiation = !isLocal,
                tracks = tracks.mapIndexed { i, t -> CfTrackOutcome(mid = t.mid ?: "r$i", trackName = t.trackName, sessionId = t.sessionId.orEmpty()) },
            )
        }

        override suspend fun renegotiate(sessionId: String, sessionDescription: SfuSessionDescriptionDto): Boolean = true
        override suspend fun closeTracks(
            sessionId: String,
            mids: List<String>,
            force: Boolean,
            sessionDescription: SfuSessionDescriptionDto?,
        ): CfTracksReply = CfTracksReply(tracks = mids.map { CfTrackOutcome(mid = it) })
    }

    @Test
    fun fullSfuHttpLifecycleAndAuthChecks() = testApplication {
        val tokens = BearerTokenStore()
        val aliceToken = tokens.issue(HubPrincipal("alice", DeviceCert.ROLE_MEMBER, "eng", 1L)).first
        val bobToken = tokens.issue(HubPrincipal("bob", DeviceCert.ROLE_MEMBER, "eng", 2L)).first
        val revokedToken = tokens.issue(HubPrincipal("eve", DeviceCert.ROLE_MEMBER, "eng", 3L)).first
        val revocations = object : RevocationService {
            override fun isRevoked(serial: Long?, deviceId: String): Boolean = deviceId == "eve"
            override fun current(): RevocationList? = null
            override fun onRevoked(handler: suspend (String, Long?, String) -> Unit) {}
        }
        val service = CallSfuService(
            backend = StubBackend(),
            authorizer = { _, groupId, deviceId -> groupId == "grp-1" && deviceId in setOf("alice", "bob") },
        )
        routing {
            callSfuRoutes(service, BearerPrincipalResolver(tokens), revocations, HubRateLimits.unlimited())
        }

        // Unauthenticated -> 401
        val noAuth = client.post(HubContract.pathCallSfuSession("call-http")) {
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SfuSessionCreateRequest("grp-1")))
        }
        assertEquals(HttpStatusCode.Unauthorized, noAuth.status)

        // Revoked -> 403
        val revoked = client.post(HubContract.pathCallSfuSession("call-http")) {
            header("Authorization", "Bearer $revokedToken")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SfuSessionCreateRequest("grp-1")))
        }
        assertEquals(HttpStatusCode.Forbidden, revoked.status)

        // Alice creates session & publishes
        val aSess = client.post(HubContract.pathCallSfuSession("call-http")) {
            header("Authorization", "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SfuSessionCreateRequest("grp-1")))
        }
        assertEquals(HttpStatusCode.OK, aSess.status)
        val aSessDto = HubRestCodec.decode<SfuSessionCreateResponse>(aSess.bodyAsText())
        assertEquals("cf-http-1", aSessDto.cfSessionId)

        val aPub = client.post(HubContract.pathCallSfuPublish("call-http")) {
            header("Authorization", "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody(
                HubRestCodec.encode(
                    SfuPublishRequest(
                        generation = 1,
                        sessionDescription = SfuSessionDescriptionDto("offer", "v=0\r\n"),
                        tracks = listOf(SfuPublishTrackSpecDto("0", "audio")),
                    ),
                ),
            )
        }
        assertEquals(HttpStatusCode.OK, aPub.status)
        val aPubDto = HubRestCodec.decode<SfuPublishResponse>(aPub.bodyAsText())
        assertEquals("answer", aPubDto.sessionDescription?.type)

        // SCH-03 (review 2026-12-17): a legal SDP near the 64 KiB cap grows past 64 KiB as JSON (each CRLF is escaped);
        // the route reads an 80 KiB envelope and must decode it with that cap, not reject it as malformed.
        val bigSdp = buildString {
            append("v=0\r\n")
            while (length < com.transfer.flash.core.hubprotocol.HubContract.MAX_SFU_SDP_BYTES - 64) append("a=candidate:1 1 udp 2122260223 192.0.2.1 50000 typ host\r\n")
        }
        val bigPub = client.post(HubContract.pathCallSfuPublish("call-http")) {
            header("Authorization", "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody(
                HubRestCodec.encode(
                    SfuPublishRequest(
                        generation = 1,
                        sessionDescription = SfuSessionDescriptionDto("offer", bigSdp),
                        tracks = listOf(SfuPublishTrackSpecDto("0", "audio")),
                    ),
                ),
            )
        }
        assertTrue(bigPub.status != HttpStatusCode.BadRequest || !bigPub.bodyAsText().contains("Malformed"), "a large legal SDP is not malformed: ${bigPub.status}")

        // Bob creates session, subscribes to Alice, renegotiates, unsubscribes, leaves
        assertEquals(
            HttpStatusCode.OK,
            client.post(HubContract.pathCallSfuSession("call-http")) {
                header("Authorization", "Bearer $bobToken")
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(SfuSessionCreateRequest("grp-1")))
            }.status,
        )

        val bSub = client.post(HubContract.pathCallSfuSubscribe("call-http")) {
            header("Authorization", "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SfuSubscribeRequest(1, listOf(SfuSubscribeTrackSpecDto("alice", "audio")))))
        }
        assertEquals(HttpStatusCode.OK, bSub.status)
        val bSubDto = HubRestCodec.decode<SfuSubscribeResponse>(bSub.bodyAsText())
        assertTrue(bSubDto.requiresImmediateRenegotiation)

        val bReneg = client.put(HubContract.pathCallSfuRenegotiate("call-http")) {
            header("Authorization", "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SfuRenegotiateRequest(1, SfuSessionDescriptionDto("answer", "v=0\r\n"))))
        }
        assertEquals(HttpStatusCode.OK, bReneg.status)

        val bUnsub = client.post(HubContract.pathCallSfuUnsubscribe("call-http")) {
            header("Authorization", "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SfuUnsubscribeRequest(1, listOf(bSubDto.tracks.first().mid), force = true)))
        }
        assertEquals(HttpStatusCode.OK, bUnsub.status)

        val bLeave = client.post(HubContract.pathCallSfuLeave("call-http")) {
            header("Authorization", "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SfuLeaveRequest(1)))
        }
        assertEquals(HttpStatusCode.OK, bLeave.status)
    }

    @Test
    fun unconfiguredSfuReturns503AndRateLimitReturns429() = testApplication {
        val tokens = BearerTokenStore()
        val token = tokens.issue(HubPrincipal("alice", DeviceCert.ROLE_MEMBER, "eng", 1L)).first
        val limits = HubRateLimits(callSfu = TokenBucketLimiter(capacity = 1, refillPerSecond = 0.0001))
        routing {
            callSfuRoutes(CallSfuService(backend = null), BearerPrincipalResolver(tokens), limits = limits)
        }

        val first = client.post(HubContract.pathCallSfuSession("call-off")) {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.ServiceUnavailable, first.status)

        val second = client.post(HubContract.pathCallSfuSession("call-off")) {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.TooManyRequests, second.status)
    }
}
