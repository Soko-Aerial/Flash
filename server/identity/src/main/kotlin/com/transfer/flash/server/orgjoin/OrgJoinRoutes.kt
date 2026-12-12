package com.transfer.flash.server.orgjoin

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreatedDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestStatusDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import com.transfer.flash.server.http.AuditSink
import com.transfer.flash.server.http.ClientAddressResolver
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.http.receiveBoundedText
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import com.transfer.flash.server.http.tooManyRequests
import com.transfer.flash.server.http.withinLimit
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The applicant's side of join requests (MASTER-MULTITENANT-PLAN §9.2). Registered only on a hub its master runs, and
 * public: the caller has no device certificate yet. The poll token travels in [OrgJoinStatus.POLL_TOKEN_HEADER]; a call
 * that carries `Authorization` is refused, so a device bearer never reaches these handlers and a poll token is never
 * mistaken for one.
 *
 * [listed] answers whether the organisation is in the list now (both switches, active). It gates creation only: an
 * applicant already waiting can still read and withdraw the request after the organisation leaves the list.
 */
fun Route.orgJoinRoutes(
    requests: OrgJoinRequests,
    listed: suspend () -> Boolean,
    limits: HubRateLimits,
    addresses: ClientAddressResolver,
    audit: AuditSink,
    clock: () -> Long,
) {
    val addressHasher = DailyAddressHasher(clock)

    post(HubContract.PATH_ORG_JOIN_REQUESTS) {
        if (call.refusedForAuthorization()) return@post
        if (!call.withinLimit(limits.orgJoinCreateIp, addresses)) return@post
        if (!listed()) {
            call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, MESSAGE_NOT_FOUND)
            return@post
        }
        val text = call.receiveBoundedText() ?: return@post
        val body = HubRestCodec.decodeOrNull<OrgJoinRequestCreateDto>(text)
        if (body == null) {
            call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_REQUEST)
            return@post
        }
        // Keyed by the id as sent: an unknown or malformed id still spends the caller's budget.
        val deviceKey = body.deviceId.take(MAX_DEVICE_KEY_CHARS)
        if (!limits.orgJoinCreateDevice.tryAcquire(deviceKey)) {
            call.tooManyRequests(limits.orgJoinCreateDevice.retryAfterSeconds(deviceKey))
            return@post
        }
        when (val outcome = requests.create(body, addressHasher.hash(addresses.clientKey(call)), clock())) {
            is OrgJoinCreateOutcome.Created -> {
                audit.record(body.deviceId, "orgjoin.create", "request=${outcome.requestId.take(8)}")
                call.respondJson(
                    OrgJoinRequestCreatedDto(outcome.requestId, outcome.pollToken, OrgJoinStatus.PENDING, outcome.expiresAtMs),
                    HttpStatusCode.Created,
                )
            }
            is OrgJoinCreateOutcome.Invalid ->
                call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "$MESSAGE_INVALID_FIELD ${outcome.field}.")
            OrgJoinCreateOutcome.AlreadyMember ->
                call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, OrgJoinStatus.CONFLICT_ALREADY_MEMBER)
            OrgJoinCreateOutcome.AlreadyWaiting ->
                call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, OrgJoinStatus.CONFLICT_ALREADY_WAITING)
            OrgJoinCreateOutcome.Revoked ->
                call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, MESSAGE_REVOKED)
            OrgJoinCreateOutcome.TooManyWaiting ->
                call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, MESSAGE_TOO_MANY_WAITING)
        }
    }

    get("${HubContract.PATH_ORG_JOIN_REQUESTS}/{id}") {
        if (call.refusedForAuthorization()) return@get
        if (!call.withinLimit(limits.orgJoinPollIp, addresses)) return@get
        val id = call.requestIdWithinPollLimit(limits) ?: return@get
        val view = requests.poll(id, call.pollToken(), clock())
        if (view == null) {
            call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, MESSAGE_NOT_FOUND)
            return@get
        }
        call.response.header("Cache-Control", "no-store")
        call.respondJson(OrgJoinRequestStatusDto(view.status, view.expiresAtMs, view.enrolToken, view.rejectReason))
    }

    delete("${HubContract.PATH_ORG_JOIN_REQUESTS}/{id}") {
        if (call.refusedForAuthorization()) return@delete
        if (!call.withinLimit(limits.orgJoinPollIp, addresses)) return@delete
        val id = call.requestIdWithinLimit(limits.orgJoinCancel) ?: return@delete
        when (val outcome = requests.cancel(id, call.pollToken(), clock())) {
            is OrgJoinDecision.Done -> {
                audit.record(outcome.request.deviceId, "orgjoin.cancel", "request=${id.take(8)}")
                call.respond(HttpStatusCode.NoContent)
            }
            OrgJoinDecision.NotFound -> call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, MESSAGE_NOT_FOUND)
            OrgJoinDecision.NotPending, OrgJoinDecision.DepartmentNotFound ->
                call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, MESSAGE_NOT_WAITING)
        }
    }
}

/** 400 when the call carries `Authorization` (§9.2): these routes take a poll token, never a bearer. */
private suspend fun ApplicationCall.refusedForAuthorization(): Boolean {
    if (request.headers[HubContract.HEADER_AUTHORIZATION] == null) return false
    respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_NO_AUTHORIZATION)
    return true
}

/** The path's request id after the per-request poll budget is spent, or null once a 429 has been sent. */
private suspend fun ApplicationCall.requestIdWithinPollLimit(limits: HubRateLimits): String? =
    requestIdWithinLimit(limits.orgJoinPoll)

private suspend fun ApplicationCall.requestIdWithinLimit(limiter: com.transfer.flash.server.http.TokenBucketLimiter): String? {
    val id = parameters["id"].orEmpty().take(MAX_ID_KEY_CHARS)
    if (limiter.tryAcquire(id)) return id
    tooManyRequests(limiter.retryAfterSeconds(id))
    return null
}

private fun ApplicationCall.pollToken(): String = request.headers[OrgJoinStatus.POLL_TOKEN_HEADER].orEmpty()

/**
 * HMAC-SHA-256 of a client address under a random key that changes every UTC day and lives only in memory (§9.1
 * `client_ip_hash`): a stored request cannot be traced back to an address by hashing the whole IPv4 space.
 */
private class DailyAddressHasher(private val clock: () -> Long) {
    private val random = SecureRandom()
    private var day = Long.MIN_VALUE
    private var key = ByteArray(0)

    @Synchronized
    fun hash(address: String): String {
        val today = Math.floorDiv(clock(), DAY_MS)
        if (today != day) {
            day = today
            key = ByteArray(32).also(random::nextBytes)
        }
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        return mac.doFinal(address.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

private const val DAY_MS = 24L * 60 * 60 * 1000
private const val MAX_DEVICE_KEY_CHARS = 128
private const val MAX_ID_KEY_CHARS = 64
private const val MESSAGE_BAD_REQUEST = "The request could not be processed."
private const val MESSAGE_INVALID_FIELD = "This field is not valid:"
private const val MESSAGE_NOT_FOUND = "There is no such request."
private const val MESSAGE_NO_AUTHORIZATION = "Join requests do not take an Authorization header."
private const val MESSAGE_TOO_MANY_WAITING = "This organisation has too many waiting requests. Try again later."
private const val MESSAGE_REVOKED = "This device was removed from this organisation."
private const val MESSAGE_NOT_WAITING = "This request is no longer waiting."
