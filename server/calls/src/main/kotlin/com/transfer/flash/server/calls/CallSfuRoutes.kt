@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.SfuLeaveRequest
import com.transfer.flash.core.hubprotocol.rest.SfuPublishRequest
import com.transfer.flash.core.hubprotocol.rest.SfuRenegotiateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeRequest
import com.transfer.flash.core.hubprotocol.rest.SfuUnsubscribeRequest
import com.transfer.flash.server.auth.RevocationService
import com.transfer.flash.server.http.HubPrincipalResolver
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.http.receiveBoundedText
import com.transfer.flash.server.http.requirePrincipal
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.put

/**
 * Stream C Phase C3 (INTERNET-CALLS-CLOUDFLARE-PLAN §6.2, ADR-398): Cloudflare Realtime SFU control-plane routes.
 *
 * Every route requires a valid non-revoked device bearer, applies the dedicated [HubRateLimits.callSfu] bucket,
 * caps the JSON envelope at [MAX_SFU_ENVELOPE_BYTES] (so a full 64 KiB SDP fits while oversized payloads are refused
 * before buffering), and delegates membership/session/limit enforcement to [CallSfuService].
 */
public fun Route.callSfuRoutes(
    sfuService: CallSfuService,
    principalResolver: HubPrincipalResolver,
    revocations: RevocationService = RevocationService.None,
    limits: HubRateLimits = HubRateLimits(),
) {
    post(HubContract.PATH_CALL_SFU_SESSION) {
        val deviceId = call.authenticateSfu(principalResolver, revocations, limits) ?: return@post
        val callId = call.parameters["callId"].orEmpty()
        val body = call.receiveBoundedText(MAX_SFU_CONTROL_BODY_BYTES) ?: return@post
        val req = if (body.isBlank()) SfuSessionCreateRequest() else HubRestCodec.decodeOrNull<SfuSessionCreateRequest>(body)
            ?: return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Malformed SFU session request")
        call.respondSfuOutcome(sfuService.createSession(callId, deviceId, req))
    }

    post(HubContract.PATH_CALL_SFU_PUBLISH) {
        val deviceId = call.authenticateSfu(principalResolver, revocations, limits) ?: return@post
        val callId = call.parameters["callId"].orEmpty()
        val body = call.receiveBoundedText(MAX_SFU_SDP_ENVELOPE_BYTES) ?: return@post
        val req = HubRestCodec.decodeOrNull<SfuPublishRequest>(body, MAX_SFU_SDP_ENVELOPE_BYTES)
            ?: return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Malformed SFU publish request")
        call.respondSfuOutcome(sfuService.publish(callId, deviceId, req))
    }

    post(HubContract.PATH_CALL_SFU_SUBSCRIBE) {
        val deviceId = call.authenticateSfu(principalResolver, revocations, limits) ?: return@post
        val callId = call.parameters["callId"].orEmpty()
        val body = call.receiveBoundedText(MAX_SFU_CONTROL_BODY_BYTES) ?: return@post
        val req = HubRestCodec.decodeOrNull<SfuSubscribeRequest>(body)
            ?: return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Malformed SFU subscribe request")
        call.respondSfuOutcome(sfuService.subscribe(callId, deviceId, req))
    }

    put(HubContract.PATH_CALL_SFU_RENEGOTIATE) {
        val deviceId = call.authenticateSfu(principalResolver, revocations, limits) ?: return@put
        val callId = call.parameters["callId"].orEmpty()
        val body = call.receiveBoundedText(MAX_SFU_SDP_ENVELOPE_BYTES) ?: return@put
        val req = HubRestCodec.decodeOrNull<SfuRenegotiateRequest>(body, MAX_SFU_SDP_ENVELOPE_BYTES)
            ?: return@put call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Malformed SFU renegotiate request")
        call.respondSfuOutcome(sfuService.renegotiate(callId, deviceId, req))
    }

    post(HubContract.PATH_CALL_SFU_UNSUBSCRIBE) {
        val deviceId = call.authenticateSfu(principalResolver, revocations, limits) ?: return@post
        val callId = call.parameters["callId"].orEmpty()
        val body = call.receiveBoundedText(MAX_SFU_SDP_ENVELOPE_BYTES) ?: return@post
        val req = HubRestCodec.decodeOrNull<SfuUnsubscribeRequest>(body, MAX_SFU_SDP_ENVELOPE_BYTES)
            ?: return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Malformed SFU unsubscribe request")
        call.respondSfuOutcome(sfuService.unsubscribe(callId, deviceId, req))
    }

    post(HubContract.PATH_CALL_SFU_LEAVE) {
        val deviceId = call.authenticateSfu(principalResolver, revocations, limits) ?: return@post
        val callId = call.parameters["callId"].orEmpty()
        val body = call.receiveBoundedText(MAX_SFU_CONTROL_BODY_BYTES) ?: return@post
        val req = if (body.isBlank()) SfuLeaveRequest() else HubRestCodec.decodeOrNull<SfuLeaveRequest>(body)
            ?: return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Malformed SFU leave request")
        call.respondSfuOutcome(sfuService.leave(callId, deviceId, req))
    }
}

private suspend fun ApplicationCall.authenticateSfu(
    principalResolver: HubPrincipalResolver,
    revocations: RevocationService,
    limits: HubRateLimits,
): String? {
    val principal = requirePrincipal(principalResolver) ?: return null
    if (revocations.isRevoked(principal.certSerial, principal.deviceId)) {
        respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_REVOKED, "Device certificate has been revoked")
        return null
    }
    if (!limits.callSfu.tryAcquire(principal.deviceId)) {
        val retryAfter = limits.callSfu.retryAfterSeconds(principal.deviceId)
        response.header(HttpHeaders.RetryAfter, retryAfter.toString())
        respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many SFU requests")
        return null
    }
    return principal.deviceId
}

private suspend inline fun <reified T> ApplicationCall.respondSfuOutcome(outcome: SfuOutcome<T>) {
    when (outcome) {
        is SfuOutcome.Ok -> respondJson(outcome.value)
        is SfuOutcome.Error -> respondError(outcome.status, outcome.code, outcome.message)
    }
}

/** Envelope cap for JSON requests carrying a <= 64 KiB SDP (with JSON escaping headroom). */
private const val MAX_SFU_SDP_ENVELOPE_BYTES: Int = 80 * 1024

/** Envelope cap for JSON requests without an SDP payload. */
private const val MAX_SFU_CONTROL_BODY_BYTES: Int = 16 * 1024
