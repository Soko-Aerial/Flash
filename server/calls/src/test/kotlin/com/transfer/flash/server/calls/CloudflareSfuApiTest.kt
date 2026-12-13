@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.sun.net.httpserver.HttpServer
import com.transfer.flash.core.hubprotocol.rest.SfuSessionDescriptionDto
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudflareSfuApiTest {

    @Test
    fun sfuBackendSendsVerifiedOpenApiShapesAndNeverLogsSecretOrSdp() = runBlocking {
        val secret = "super-secret-cf-sfu-app-token-99999"
        val appId = "sfuapp1234567890abcdef"
        val sensitiveSdp = "v=0\r\no=- 12345 2 IN IP4 198.51.100.77\r\na=fingerprint:sha-256 AA:BB\r\n"
        val seen = CopyOnWriteArrayList<Triple<String, String, String>>()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val reqBody = ex.requestBody.readBytes().decodeToString()
            seen += Triple(ex.requestMethod, ex.requestURI.toString(), reqBody)
            assertEquals("Bearer $secret", ex.requestHeaders.getFirst("Authorization"))
            val (status, resp) = when {
                ex.requestURI.path.endsWith("/sessions/new") -> {
                    assertEquals("POST", ex.requestMethod)
                    assertEquals("", reqBody) // OpenAPI 2024-05-21: POST /sessions/new sends NO body
                    201 to """{"sessionId":"e017a2629c754fedc1f7d8587e06d126"}"""
                }
                ex.requestURI.path.endsWith("/tracks/new") -> {
                    assertEquals("POST", ex.requestMethod)
                    200 to """{"requiresImmediateRenegotiation":false,"sessionDescription":{"type":"answer","sdp":"v=0\r\n"},"tracks":[{"location":"local","mid":"0","trackName":"c1-a1-audio-1"}]}"""
                }
                ex.requestURI.path.endsWith("/renegotiate") -> {
                    assertEquals("PUT", ex.requestMethod)
                    200 to """{}"""
                }
                ex.requestURI.path.endsWith("/tracks/close") -> {
                    assertEquals("PUT", ex.requestMethod)
                    200 to """{"requiresImmediateRenegotiation":false,"tracks":[{"mid":"0"}]}"""
                }
                else -> 404 to """{"errorCode":"not_found","errorDescription":"missing"}"""
            }
            val bytes = resp.encodeToByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()

        val logAppender = ListAppender<ILoggingEvent>().also { it.start() }
        val apiLogger = LoggerFactory.getLogger(CloudflareApi::class.java) as Logger
        apiLogger.addAppender(logAppender)
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val api = CloudflareApi(rtcBase = base, apiBase = base)
            val backend = CloudflareSfuBackend(appId, secret, api)

            val sid = assertNotNull(backend.createSession("corr1"))
            assertEquals("e017a2629c754fedc1f7d8587e06d126", sid)

            val pub = assertNotNull(
                backend.addTracks(
                    sid,
                    listOf(CfTrackSpec(location = "local", mid = "0", trackName = "c1-a1-audio-1")),
                    SfuSessionDescriptionDto("offer", sensitiveSdp),
                ),
            )
            assertEquals("answer", pub.sessionDescription?.type)
            assertEquals("0", pub.tracks.single().mid)

            assertTrue(backend.renegotiate(sid, SfuSessionDescriptionDto("answer", sensitiveSdp)))
            val closed = assertNotNull(backend.closeTracks(sid, listOf("0"), force = true))
            assertEquals("0", closed.tracks.single().mid)

            assertEquals(4, seen.size)
            assertTrue(seen[0].second.contains("/v1/apps/$appId/sessions/new?correlationId=corr1"))

            // Secret hygiene: neither appSecret, full appId, nor SDP content may appear in logs
            val logged = logAppender.list.joinToString("\n") { it.formattedMessage }
            assertTrue(logged.contains("cf.api op=sfu.session.new status=201"))
            assertFalse(logged.contains(secret), "SFU app secret leaked into log")
            assertFalse(logged.contains(appId), "Full SFU appId leaked into log")
            assertFalse(logged.contains("198.51.100.77"), "Raw SDP leaked into log")
        } finally {
            apiLogger.detachAppender(logAppender)
            server.stop(0)
        }
    }

    @Test
    fun parseSfuUsageReadsReportedDatasetsAndRejectsGraphqlErrors() {
        val fixture = """
            {
              "data": {
                "viewer": {
                  "accounts": [
                    {
                      "callsUsageAdaptiveGroups": [
                        { "sum": { "egressBytes": 1200000, "ingressBytes": 400000 } },
                        { "sum": { "egressBytes": 800000, "ingressBytes": 200000 } }
                      ]
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val parsed = assertNotNull(CloudflareJson.parseSfuUsage(fixture))
        assertEquals(2_000_000L, parsed.egressBytes)
        assertEquals(600_000L, parsed.ingressBytes)

        val altFixture = """{"data":{"viewer":{"accounts":[{"accountCallsUsageAdaptiveGroups":[{"sum":{"egressBytes":500,"ingressBytes":100}}]}]}}}"""
        val parsedAlt = assertNotNull(CloudflareJson.parseSfuUsage(altFixture))
        assertEquals(500L, parsedAlt.egressBytes)

        val errorResp = """{"data":null,"errors":[{"message":"unknown field"}]}"""
        assertNull(CloudflareJson.parseSfuUsage(errorResp))
    }
}
