package com.transfer.flash.server.contract

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import com.transfer.flash.core.hubprotocol.rest.CreateFileRequestDto
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.e2e.E2eDevice
import com.transfer.flash.server.e2e.E2eHub
import com.transfer.flash.server.http.HubRateLimits
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The one shape of every error a running hub answers (docs/protocol.md, "Hub REST contract"): `code`, `message` and
 * `correlationId`, the id repeated in `X-Correlation-Id`. The app chooses what it tells a person by `code`, and an installed app
 * cannot be changed, so a code or a field that moves breaks it.
 */
class ErrorShapeContractTest {

    private val hubs = ArrayList<E2eHub>()
    private val devices = ArrayList<E2eDevice>()
    private val client = HttpClient.newHttpClient()

    @AfterTest
    fun stop() {
        devices.forEach { it.shutdown() }
        hubs.forEach { it.close() }
    }

    private fun hub(limits: () -> HubRateLimits) = E2eHub(limits = limits).provision().start().also { hubs += it }

    private fun enrol(hub: E2eHub, id: String): String {
        val device = E2eDevice(id, hub).also { devices += it }
        runBlocking { device.enrolAndConnect() }
        val row = checkNotNull(hub.services.identities.device(id))
        return hub.services.bearerTokens.issue(HubPrincipal(id, row.role, row.department, row.serial), hub.clock.now()).first
    }

    private fun send(hub: E2eHub, method: String, path: String, token: String? = null, body: String = "", correlation: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI(hub.url + path)).method(method, HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json")
        if (token != null) request.header(HubContract.HEADER_AUTHORIZATION, HubContract.BEARER_PREFIX + token)
        if (correlation != null) request.header(HubContract.HEADER_CORRELATION_ID, correlation)
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun assertError(status: Int, code: String, answer: HttpResponse<String>, correlation: String? = null) {
        val what = "${answer.request().method()} ${answer.request().uri().path}: ${answer.statusCode()} ${answer.body()}"
        assertEquals(status, answer.statusCode(), what)
        assertEquals("application/json", answer.headers().firstValue("Content-Type").orElse("").substringBefore(';'), what)
        val fields = Json.parseToJsonElement(answer.body()).jsonObject
        assertEquals(setOf("code", "message", "correlationId"), fields.keys, what)
        assertEquals(code, fields.getValue("code").jsonPrimitive.content, what)
        assertTrue(fields.getValue("message").jsonPrimitive.content.isNotBlank(), what)
        val id = fields.getValue("correlationId").jsonPrimitive.content
        assertTrue(id.isNotBlank(), what)
        assertEquals(id, answer.headers().firstValue(HubContract.HEADER_CORRELATION_ID).orElse(null), what)
        if (correlation != null) assertEquals(correlation, id, what)
    }

    @Test
    fun `every kind of refusal has the same three fields and its own code`() {
        val hub = hub { HubRateLimits.unlimited() }
        val token = enrol(hub, "dev-a")
        enrol(hub, "dev-b")
        fun file(bytes: Long) = HubRestCodec.encode(
            CreateFileRequestDto(fileId = "%032x".format(1), totalBytes = bytes, chunkSize = 1024, chunkCount = 3, sha256 = "a".repeat(64), toDeviceId = "dev-b"),
        )

        assertError(400, "ERR_BAD_REQUEST", send(hub, "POST", "/api/v1/groups/join-request", token, "{"))
        assertError(400, "ERR_BAD_REQUEST", send(hub, "GET", "/api/v1/directory%2Fmembers", token))
        assertError(401, "ERR_AUTH", send(hub, "GET", "/api/v1/directory/members"))
        assertError(403, "ERR_FORBIDDEN", send(hub, "POST", "/api/v1/departments", token, """{"id":"new","name":"New"}"""))
        assertError(404, "ERR_NOT_FOUND", send(hub, "GET", "/api/v1/directory/people/nobody", token))
        assertEquals(201, send(hub, "POST", "/api/v1/files", token, file(2548)).statusCode())
        assertError(409, "ERR_CONFLICT", send(hub, "POST", "/api/v1/files", token, file(2549)))
        assertError(413, "ERR_TOO_LARGE", send(hub, "POST", "/api/v1/groups/join-request", token, "x".repeat(HubContract.MAX_REST_BODY_BYTES + 1)))
    }

    @Test
    fun `a caller that asks too often is told when to come back`() {
        val hub = hub { HubRateLimits() }
        val answers = List(40) { send(hub, "GET", "/api/v1/hub") }
        val refused = answers.first { it.statusCode() != 200 }
        assertError(429, "ERR_RATE_LIMIT", refused)
        assertTrue(refused.headers().firstValue("Retry-After").orElse("").toLong() >= 1)
    }

    @Test
    fun `the caller's own correlation id comes back and an unsafe one does not`() {
        val hub = hub { HubRateLimits.unlimited() }
        assertError(401, "ERR_AUTH", send(hub, "GET", "/api/v1/directory/members", correlation = "call-42_a"), correlation = "call-42_a")
        assertError(400, "ERR_BAD_REQUEST", send(hub, "GET", "/api/v1/a%2Fb", correlation = "call-43"), correlation = "call-43")
        for (unsafe in listOf("a b", "x".repeat(65), "<b>")) {
            val answer = send(hub, "GET", "/api/v1/directory/members", correlation = unsafe)
            assertError(401, "ERR_AUTH", answer)
            assertNotEquals(unsafe, answer.headers().firstValue(HubContract.HEADER_CORRELATION_ID).orElse(null))
        }
    }

    /** The app tells an older hub by the status of an address the hub does not have, so that answer needs no body. */
    @Test
    fun `an address the hub does not have answers 404`() {
        val hub = hub { HubRateLimits.unlimited() }
        assertEquals(404, send(hub, "GET", "/api/v1/not-there-yet", enrol(hub, "dev-a")).statusCode())
    }
}
