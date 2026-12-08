package com.transfer.flash.server.identity

/**
 * What enrolment, unenrolment and device renames need from the organisation directory (M2b-0). The directory module
 * implements it (`OrganizationDirectory`); the identity module sees only this, so it does not depend on the directory.
 */
interface DeviceDirectory {
    /** The department of [deviceId]'s member record, or null when the device has no member record. */
    fun departmentOf(deviceId: String): String?

    /** Gives [deviceId]'s member record the display name [displayName]. Does nothing when there is no member record. */
    fun renameMember(deviceId: String, displayName: String)

    /** Removes every trace of [deviceId] from the directory (it was revoked or left). Idempotent. */
    fun removeDevice(deviceId: String)

    /** Removes [deviceId] from [departmentId]'s admin list and from every group scoped to [departmentId]. Idempotent. */
    fun removeFromDepartmentScope(departmentId: String, deviceId: String)
}
