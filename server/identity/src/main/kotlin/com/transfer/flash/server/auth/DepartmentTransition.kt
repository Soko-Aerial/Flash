package com.transfer.flash.server.auth

import com.transfer.flash.server.identity.DeviceDirectory

/**
 * Shared department-move and re-enrolment cleanup:
 * - When [previousDepartment] is non-blank and differs from [newDepartment], strips [deviceId] from
 *   [previousDepartment]'s admin list and all groups scoped to [previousDepartment].
 * - When [revokeSession] is true, revokes cached bearer tokens for [deviceId] and kicks any open relay
 *   session with [kickReason] so the device re-authenticates under its updated principal.
 */
suspend fun cleanupDepartmentTransition(
    deviceId: String,
    previousDepartment: String?,
    newDepartment: String?,
    directory: DeviceDirectory?,
    bearerTokens: BearerTokenStore?,
    router: SessionKicker?,
    kickReason: String,
    revokeSession: Boolean = previousDepartment?.trim().orEmpty() != newDepartment?.trim().orEmpty(),
) {
    val prev = previousDepartment?.trim().orEmpty()
    val next = newDepartment?.trim().orEmpty()
    if (prev.isNotEmpty() && prev != next) {
        directory?.removeFromDepartmentScope(prev, deviceId)
    }
    if (revokeSession) {
        bearerTokens?.revokeDevice(deviceId)
        router?.kick(deviceId, kickReason)
    }
}
