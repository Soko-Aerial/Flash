package com.transfer.flash.server.auth

/**
 * Closes a device's live relay session so it reconnects under its new principal (M2b-0). The relay router implements it;
 * the identity module sees only this, so it does not depend on the relay.
 */
fun interface SessionKicker {
    /** Sends a kick with [reason] and closes [deviceId]'s session. Returns false when the device has no session. */
    suspend fun kick(deviceId: String, reason: String): Boolean
}
