package com.transfer.flash.server.identity

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.DeviceNameRequest
import com.transfer.flash.core.hubprotocol.rest.DeviceNameResponse
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.auth.HubRateLimits
import com.transfer.flash.server.auth.receiveBoundedText
import com.transfer.flash.server.auth.requirePrincipal
import com.transfer.flash.server.auth.respondError
import com.transfer.flash.server.auth.respondJson
import com.transfer.flash.server.auth.tooManyRequests
import com.transfer.flash.server.relay.HubPrincipalResolver
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.routing.Route
import io.ktor.server.routing.put

/**
 * `PUT /api/v1/device/name` (D1, D4, D5): updates the authenticated device's display name on the Hub
 * and its `dir_members.display_name` projection.
 *
 * Security invariants:
 * - Authenticated device bearer only (`requirePrincipal`); the target device id ALWAYS comes from
 *   the principal, never from the request body.
 * - Bounded JSON body (`receiveBoundedText`, 64 KiB cap -> 413).
 * - Per-device rate limit (`limits.deviceName` -> 429 + `Retry-After`).
 * - Revoked / unenrolled / missing devices are refused with 403 (`ERR_FORBIDDEN`).
 * - Admin-locked names are refused with 409 (`DeviceNameResponse(currentName, locked = true)`).
 */
fun Route.deviceNameRoutes(
    deviceNames: DeviceNameService,
    principalResolver: HubPrincipalResolver,
    limits: HubRateLimits = HubRateLimits(),
) {
    put(HubContract.PATH_DEVICE_NAME) {
        val principal = call.requirePrincipal(principalResolver) ?: return@put
        if (!limits.deviceName.tryAcquire(principal.deviceId)) {
            call.tooManyRequests(limits.deviceName.retryAfterSeconds(principal.deviceId))
            return@put
        }
        val text = call.receiveBoundedText() ?: return@put
        val request = HubRestCodec.decodeOrNull<DeviceNameRequest>(text)
        if (request == null) {
            call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_REQUEST)
            return@put
        }
        when (val outcome = deviceNames.setName(principal.deviceId, request.name, principal.deviceId, NameChangeSource.DEVICE)) {
            is NameChangeOutcome.Changed ->
                call.respondJson(DeviceNameResponse(name = outcome.name, locked = outcome.locked))
            is NameChangeOutcome.Unchanged ->
                call.respondJson(DeviceNameResponse(name = outcome.name, locked = outcome.locked))
            is NameChangeOutcome.Locked ->
                call.respondJson(DeviceNameResponse(name = outcome.currentName, locked = true), HttpStatusCode.Conflict)
            NameChangeOutcome.InvalidName ->
                call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_INVALID_NAME)
            NameChangeOutcome.NotActive ->
                call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, MESSAGE_NOT_ACTIVE)
        }
    }
}

private const val MESSAGE_BAD_REQUEST = "The request could not be processed."
private const val MESSAGE_INVALID_NAME = "The device name cannot be empty."
private const val MESSAGE_NOT_ACTIVE = "This device is not enrolled."
