@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.enterprise.FakeHub
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreatedDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestStatusDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OrgJoinRequestClientTest {
    private val hubUrl = "https://flash.example/o/acme"
    private val path = "/o/acme${HubContract.PATH_ORG_JOIN_REQUESTS}"
    private val id = "AAAAAAAAAAAAAAAAAAAAAA"
    private val fake = FakeHub()
    private val client = OrgJoinRequestClient(fake.client(), ioDispatcher = Dispatchers.Unconfined)
    private val request = OrgJoinRequestCreateDto("dev-1", "c3BraQ==", "Ada", "hello", TestMaster.NOW, "cHJvb2Y=")

    private fun conflict(message: String) = HubRestCodec.encode(ErrorBody(HubErrorCodes.ERR_CONFLICT, message))

    @Test
    fun aCreatedRequestIsReturnedAndNoBearerIsSent() = runTest {
        val created = OrgJoinRequestCreatedDto(id, "poll-secret", OrgJoinStatus.PENDING, TestMaster.NOW + 1000)
        fake.respond("POST", path, HttpStatusCode.Created, HubRestCodec.encode(created))
        assertEquals(OrgJoinCreateResult.Created(created), client.create(hubUrl, request))
        val sent = fake.requests.single()
        assertNull(sent.authorization)
        assertEquals(request, HubRestCodec.decode<OrgJoinRequestCreateDto>(sent.body))
    }

    @Test
    fun everyRefusalOfACreateHasItsOwnResult() = runTest {
        suspend fun answer(status: HttpStatusCode, body: String): OrgJoinCreateResult {
            fake.respond("POST", path, status, body)
            return client.create(hubUrl, request)
        }
        assertEquals(OrgJoinCreateResult.AlreadyMember, answer(HttpStatusCode.Conflict, conflict(OrgJoinStatus.CONFLICT_ALREADY_MEMBER)))
        assertEquals(OrgJoinCreateResult.AlreadyWaiting, answer(HttpStatusCode.Conflict, conflict(OrgJoinStatus.CONFLICT_ALREADY_WAITING)))
        assertEquals(OrgJoinCreateResult.Refused, answer(HttpStatusCode.Conflict, conflict("something else")))
        assertEquals(OrgJoinCreateResult.NotListed, answer(HttpStatusCode.NotFound, FakeHub.error(HubErrorCodes.ERR_NOT_FOUND)))
        assertEquals(OrgJoinCreateResult.Refused, answer(HttpStatusCode.BadRequest, FakeHub.error(HubErrorCodes.ERR_BAD_REQUEST)))
        assertEquals(OrgJoinCreateResult.Offline, answer(HttpStatusCode.BadGateway, ""))
        assertEquals(OrgJoinCreateResult.Offline, answer(HttpStatusCode.Created, """{"requestId":"x"}"""), "a broken success")
        fake.onSuspendWithHeaders("POST", path) {
            Triple(HttpStatusCode.TooManyRequests, headersOf(HubContract.HEADER_RETRY_AFTER, "90"), FakeHub.error("ERR_RATE_LIMIT"))
        }
        assertEquals(OrgJoinCreateResult.TooMany(90), client.create(hubUrl, request))
        fake.online = false
        assertEquals(OrgJoinCreateResult.Offline, client.create(hubUrl, request))
    }

    @Test
    fun aPollSendsTheTokenInItsOwnHeaderOnly() = runTest {
        val status = OrgJoinRequestStatusDto(OrgJoinStatus.ACCEPTED, TestMaster.NOW, enrolToken = "enrol-1")
        fake.respond("GET", "$path/$id", HttpStatusCode.OK, HubRestCodec.encode(status))
        assertEquals(OrgJoinPollResult.Status(status), client.status(hubUrl, id, "poll-secret"))
        val sent = fake.requests.single()
        assertEquals("poll-secret", sent.headers[OrgJoinStatus.POLL_TOKEN_HEADER])
        assertNull(sent.authorization)
    }

    @Test
    fun pollAnswersMapToResults() = runTest {
        fake.respond("GET", "$path/$id", HttpStatusCode.OK, HubRestCodec.encode(OrgJoinRequestStatusDto("weird", 1L)))
        assertEquals(OrgJoinPollResult.Offline, client.status(hubUrl, id, "t"), "an unknown status is not believed")
        fake.respond("GET", "$path/$id", HttpStatusCode.NotFound, FakeHub.error(HubErrorCodes.ERR_NOT_FOUND))
        assertEquals(OrgJoinPollResult.Gone, client.status(hubUrl, id, "t"))
        fake.onSuspendWithHeaders("GET", "$path/$id") {
            Triple(HttpStatusCode.TooManyRequests, headersOf(HubContract.HEADER_RETRY_AFTER, "999999"), "")
        }
        assertEquals(OrgJoinPollResult.RateLimited(3600), client.status(hubUrl, id, "t"), "Retry-After is capped at an hour")
        val before = fake.requests.size
        assertEquals(OrgJoinPollResult.Gone, client.status(hubUrl, "../../admin", "t"))
        assertEquals(before, fake.requests.size, "an id outside the rule never reaches a path")
    }

    @Test
    fun cancelAnswersMapToResults() = runTest {
        for ((status, expected) in listOf(
            HttpStatusCode.NoContent to OrgJoinCancelResult.CANCELLED,
            HttpStatusCode.Conflict to OrgJoinCancelResult.NOT_PENDING,
            HttpStatusCode.NotFound to OrgJoinCancelResult.GONE,
            HttpStatusCode.TooManyRequests to OrgJoinCancelResult.OFFLINE,
        )) {
            fake.respond("DELETE", "$path/$id", status, "")
            assertEquals(expected, client.cancel(hubUrl, id, "t"), status.toString())
        }
        assertEquals("t", fake.requests.last().headers[OrgJoinStatus.POLL_TOKEN_HEADER])
        fake.online = false
        assertEquals(OrgJoinCancelResult.OFFLINE, client.cancel(hubUrl, id, "t"))
    }

    @Test
    fun aCleartextHubIsRefusedUnlessTheDebugOptInAllowsIt() = runTest {
        val plain = "http://flash.example/o/acme"
        assertEquals(OrgJoinCreateResult.Offline, client.create(plain, request))
        assertTrue(fake.requests.isEmpty(), "nothing was sent over cleartext")
        val debug = OrgJoinRequestClient(fake.client(), allowCleartext = { true }, ioDispatcher = Dispatchers.Unconfined)
        fake.respond("POST", path, HttpStatusCode.NotFound, "")
        assertIs<OrgJoinCreateResult.NotListed>(debug.create(plain, request))
    }
}
