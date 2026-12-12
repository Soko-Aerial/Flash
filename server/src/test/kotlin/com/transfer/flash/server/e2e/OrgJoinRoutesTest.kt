package com.transfer.flash.server.e2e

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.certs.HubAuth
import com.transfer.flash.core.hubprotocol.rest.EnrollRequest
import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreatedDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestStatusDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.EnrollmentService
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.sign
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.http.TokenBucketLimiter
import com.transfer.flash.server.orgjoin.OrgJoinCreateOutcome
import com.transfer.flash.server.orgjoin.OrgJoinRequests
import com.transfer.flash.server.tenancy.MasterHooks
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.KeyPair
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The applicant's routes of join requests over HTTP against a real hub (MASTER-MULTITENANT-PLAN §9.2): public only on a hub a
 * master runs, gated by the listing for creation only, never answering a bearer, and rate limited at the documented budgets.
 */
class OrgJoinRoutesTest {
    private val hubs = ArrayList<E2eHub>()
    private val http = HttpClient.newHttpClient()
    private val phone = FlashCrypto.generateEcKeyPair()

    @AfterTest
    fun stop() = hubs.forEach { it.close() }

    private fun hub(
        hooks: ListedHooks? = ListedHooks(),
        limits: () -> HubRateLimits = { HubRateLimits.unlimited() },
    ): E2eHub = E2eHub(limits = limits, masterHooks = hooks ?: MasterHooks.None)
        .provision().start().also { hubs += it }

    private fun dto(hub: E2eHub, deviceId: String, key: KeyPair = phone, createdAtMs: Long = hub.clock.now()): OrgJoinRequestCreateDto {
        val spki = key.toBase64Spki()
        val proof = FlashCrypto.sign(key.private, HubAuth.orgJoinProofBytes(deviceId, spki, hub.serverId, "Ada", "", createdAtMs))
        return OrgJoinRequestCreateDto(deviceId, spki, "Ada", "", createdAtMs, proof)
    }

    private fun send(
        hub: E2eHub,
        method: String,
        path: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create(hub.url + path))
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (body != null) builder.header("Content-Type", "application/json")
        builder.method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body))
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun create(hub: E2eHub, body: OrgJoinRequestCreateDto, headers: Map<String, String> = emptyMap()) =
        send(hub, "POST", HubContract.PATH_ORG_JOIN_REQUESTS, HubRestCodec.encode(body), headers)

    private fun poll(hub: E2eHub, id: String, token: String?, method: String = "GET", headers: Map<String, String> = emptyMap()) =
        send(hub, method, "${HubContract.PATH_ORG_JOIN_REQUESTS}/$id", headers = headers + listOfNotNull(token?.let { OrgJoinStatus.POLL_TOKEN_HEADER to it }))

    private fun created(response: HttpResponse<String>): OrgJoinRequestCreatedDto {
        assertEquals(201, response.statusCode(), response.body())
        return HubRestCodec.decode(response.body())
    }

    private fun status(response: HttpResponse<String>): OrgJoinRequestStatusDto {
        assertEquals(200, response.statusCode(), response.body())
        return HubRestCodec.decode(response.body())
    }

    private fun error(response: HttpResponse<String>): Pair<String, String> =
        HubRestCodec.decode<ErrorBody>(response.body()).let { it.code to it.message }

    private fun enrol(hub: E2eHub, token: String, deviceId: String, key: KeyPair): HttpResponse<String> {
        val spki = key.toBase64Spki()
        val proof = FlashCrypto.sign(key.private, HubAuth.enrollProofBytes(token, deviceId, spki, hub.serverId))
        return send(hub, "POST", HubContract.PATH_ENROLL, HubRestCodec.encode(EnrollRequest(token, deviceId, spki, "Ada", proof)))
    }

    private fun requests(hub: E2eHub): OrgJoinRequests = assertNotNull(hub.services.orgJoin)

    @Test
    fun aDeviceWithoutACertificateAsksIsAcceptedAndEnrolsWithTheAnswer() {
        val hub = hub()
        val made = created(create(hub, dto(hub, "dev-phone")))
        assertEquals(OrgJoinStatus.PENDING, made.status)
        assertEquals(OrgJoinStatus.PENDING, status(poll(hub, made.requestId, made.pollToken)).status)

        requests(hub).accept(made.requestId, "eng", "alice", hub.clock.now())
        val accepted = status(poll(hub, made.requestId, made.pollToken))
        assertEquals(OrgJoinStatus.ACCEPTED, accepted.status)
        val token = assertNotNull(accepted.enrolToken)

        val thief = enrol(hub, token, "dev-thief", FlashCrypto.generateEcKeyPair())
        assertEquals(403, thief.statusCode())
        assertEquals(HubErrorCodes.ERR_FORBIDDEN to EnrollmentService.MESSAGE_INVITE_BOUND, error(thief))

        assertEquals(200, enrol(hub, token, "dev-phone", phone).statusCode())
        val enrolled = status(poll(hub, made.requestId, made.pollToken))
        assertEquals(OrgJoinStatus.ENROLLED, enrolled.status)
        assertNull(enrolled.enrolToken)
    }

    @Test
    fun theAnswersForEachRefusalAreTheDocumentedOnes() {
        val hub = hub()
        val bad = dto(hub, "dev-phone").copy(note = "changed after signing")
        assertEquals(400, create(hub, bad).statusCode())
        assertEquals(HubErrorCodes.ERR_BAD_REQUEST, error(create(hub, bad)).first)
        assertEquals(400, send(hub, "POST", HubContract.PATH_ORG_JOIN_REQUESTS, "{not json").statusCode())

        created(create(hub, dto(hub, "dev-phone")))
        val otherKey = create(hub, dto(hub, "dev-phone", FlashCrypto.generateEcKeyPair(), hub.clock.now() + 1))
        assertEquals(409, otherKey.statusCode())
        assertEquals(HubErrorCodes.ERR_CONFLICT to "A request from this device is already waiting.", error(otherKey))

        val memberKey = FlashCrypto.generateEcKeyPair()
        hub.invite().let { invite ->
            assertEquals(200, enrol(hub, invite.token, "dev-member", memberKey).statusCode())
        }
        val member = create(hub, dto(hub, "dev-member", memberKey))
        assertEquals(409, member.statusCode())
        assertEquals(HubErrorCodes.ERR_CONFLICT to "This device is already a member.", error(member))
        // Finding #9: a different key probing an active member's deviceId must NOT be told 409 already_member.
        val probeOtherKey = create(hub, dto(hub, "dev-member", FlashCrypto.generateEcKeyPair(), hub.clock.now() + 2))
        assertEquals(201, probeOtherKey.statusCode())
    }

    @Test
    fun aFullWaitingListIsA429WithItsSentence() {
        val hub = hub()
        val service = requests(hub)
        repeat(OrgJoinRequests.MAX_PENDING.toInt()) { i ->
            assertIs<OrgJoinCreateOutcome.Created>(service.create(dto(hub, "dev-$i"), "ip", hub.clock.now()))
        }
        val refused = create(hub, dto(hub, "dev-last"))
        assertEquals(429, refused.statusCode())
        assertEquals(HubErrorCodes.ERR_RATE_LIMIT to "This organisation has too many waiting requests. Try again later.", error(refused))
    }

    @Test
    fun anUnknownIdAndAWrongTokenGetTheSameAnswer() {
        val hub = hub()
        val made = created(create(hub, dto(hub, "dev-phone")))
        val wrong = poll(hub, made.requestId, "not-the-token")
        val unknown = poll(hub, "no-such-request", made.pollToken)
        val missing = poll(hub, made.requestId, null)
        for (r in listOf(wrong, unknown, missing)) {
            assertEquals(404, r.statusCode())
            assertEquals(HubErrorCodes.ERR_NOT_FOUND to "There is no such request.", error(r))
        }
        assertEquals(404, poll(hub, made.requestId, "not-the-token", method = "DELETE").statusCode())

        assertEquals(204, poll(hub, made.requestId, made.pollToken, method = "DELETE").statusCode())
        assertEquals(OrgJoinStatus.CANCELLED, status(poll(hub, made.requestId, made.pollToken)).status)
        val again = poll(hub, made.requestId, made.pollToken, method = "DELETE")
        assertEquals(409, again.statusCode())
        assertEquals(HubErrorCodes.ERR_CONFLICT to "This request is no longer waiting.", error(again))
    }

    @Test
    fun aCallThatCarriesAnAuthorizationHeaderIsRefused() {
        val hub = hub()
        val made = created(create(hub, dto(hub, "dev-phone")))
        val bearer = mapOf(HubContract.HEADER_AUTHORIZATION to "Bearer ${made.pollToken}")
        for (r in listOf(
            create(hub, dto(hub, "dev-other"), bearer),
            poll(hub, made.requestId, made.pollToken, headers = bearer),
            poll(hub, made.requestId, made.pollToken, method = "DELETE", headers = bearer),
        )) {
            assertEquals(400, r.statusCode())
            assertEquals(HubErrorCodes.ERR_BAD_REQUEST to "Join requests do not take an Authorization header.", error(r))
        }
        assertEquals(OrgJoinStatus.PENDING, status(poll(hub, made.requestId, made.pollToken)).status, "nothing was cancelled")
    }

    @Test
    fun theListingGatesOnlyNewRequests() {
        val hooks = ListedHooks()
        val hub = hub(hooks)
        val made = created(create(hub, dto(hub, "dev-phone")))
        hooks.visible = false
        val refused = create(hub, dto(hub, "dev-other"))
        assertEquals(404, refused.statusCode())
        assertEquals(HubErrorCodes.ERR_NOT_FOUND, error(refused).first)
        assertEquals(OrgJoinStatus.PENDING, status(poll(hub, made.requestId, made.pollToken)).status)
        assertEquals(204, poll(hub, made.requestId, made.pollToken, method = "DELETE").statusCode())
    }

    @Test
    fun aStandaloneHubHasNoJoinRoutes() {
        val hub = hub(hooks = null)
        assertNull(hub.services.masterHooks.orgId)
        assertFalse(hub.services.engine.routeTable().any { it.contains(" ${HubContract.PATH_ORG_JOIN_REQUESTS}") }, "the console's routes stay; the applicant's do not exist")
        assertEquals(401, create(hub, dto(hub, "dev-phone")).statusCode(), "an unknown /api/v1 path needs a bearer, as before")
        assertEquals(401, poll(hub, "abc", "t").statusCode())
    }

    @Test
    fun theGateOpensOnlyTheJoinRoutesThemselves() {
        val hub = hub()
        assertEquals(404, poll(hub, "abc", "t").statusCode(), "public: reaches the handler")
        for (path in listOf(
            "${HubContract.PATH_ORG_JOIN_REQUESTS}/abc/accept",
            "${HubContract.PATH_ORG_JOIN_REQUESTS}x",
            "${HubContract.PATH_ORG_JOIN_REQUESTS}x/abc",
            HubContract.PATH_DIRECTORY_SYNC,
        )) {
            assertEquals(401, send(hub, "GET", path).statusCode(), path)
        }
    }

    @Test
    fun creationIsLimitedToFivePerAddressPerHour() {
        val hub = hub(limits = { HubRateLimits(orgJoinPoll = TokenBucketLimiter(1_000, 1_000.0)) })
        repeat(5) { i -> created(create(hub, dto(hub, "dev-$i"))) }
        val sixth = create(hub, dto(hub, "dev-5"))
        assertEquals(429, sixth.statusCode())
        assertTrue((sixth.headers().firstValue("Retry-After").orElse("0").toLong()) > 600, "the next one is minutes away")
    }

    @Test
    fun creationIsLimitedToThreePerDevicePerDay() {
        val hub = hub(limits = { HubRateLimits(orgJoinCreateIp = TokenBucketLimiter(1_000, 1_000.0)) })
        val t = hub.clock.now()
        repeat(3) { i -> created(create(hub, dto(hub, "dev-phone", createdAtMs = t + i))) }
        val fourth = create(hub, dto(hub, "dev-phone", createdAtMs = t + 3))
        assertEquals(429, fourth.statusCode())
        created(create(hub, dto(hub, "dev-other", createdAtMs = t + 4)))
    }

    @Test
    fun pollingIsLimitedTo120PerRequestPerHour() {
        val hub = hub(limits = { HubRateLimits(orgJoinCreateIp = TokenBucketLimiter(1_000, 1_000.0)) })
        val made = created(create(hub, dto(hub, "dev-phone")))
        val other = created(create(hub, dto(hub, "dev-other")))
        repeat(120) { assertEquals(200, poll(hub, made.requestId, made.pollToken).statusCode()) }
        assertEquals(429, poll(hub, made.requestId, made.pollToken).statusCode())
        // Finding #19: DELETE has its own budget so polling cannot starve Cancel.
        assertEquals(204, poll(hub, made.requestId, made.pollToken, method = "DELETE").statusCode(), "withdrawing has its own budget")
        assertEquals(200, poll(hub, other.requestId, other.pollToken).statusCode(), "each request has its own budget")
    }

    @Test
    fun pollingAndCancelAreLimitedPerAddressAcrossDistinctIds() {
        val hub = hub(
            limits = {
                HubRateLimits(
                    orgJoinCreateIp = TokenBucketLimiter(1_000, 1_000.0),
                    orgJoinPollIp = TokenBucketLimiter(5, 5.0 / 3_600.0),
                )
            },
        )
        repeat(5) { i ->
            assertEquals(404, poll(hub, "random-id-$i", "bad-token").statusCode(), "request $i spends per-IP poll budget")
        }
        assertEquals(429, poll(hub, "random-id-5", "bad-token").statusCode(), "6th distinct id from same IP is 429")
        assertEquals(429, poll(hub, "random-id-6", "bad-token", method = "DELETE").statusCode(), "DELETE shares per-IP budget")
    }
}
