package com.transfer.flash.server.identity

import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.server.auth.AuditSink
import com.transfer.flash.server.directory.OrganizationDirectory

/** Who requested a device display-name update. */
enum class NameChangeSource {
    /** Self-rename from the authenticated device itself (`PUT /api/v1/device/name` or renewal). */
    DEVICE,

    /** Administrator rename from the console (`PUT /admin/api/v1/devices/{id}`); locks the name. */
    ADMIN,
}

/** Result of [DeviceNameService.setName]. */
sealed interface NameChangeOutcome {
    /** Name updated in both `hub_devices` and (when present) `dir_members`. */
    data class Changed(val name: String, val locked: Boolean) : NameChangeOutcome

    /** Cleaned name matched the current stored name: no DB write, no directory version bump, no audit. */
    data class Unchanged(val name: String, val locked: Boolean) : NameChangeOutcome

    /** Device attempted self-rename while an admin lock (`name_locked_by_admin`) was active. */
    data class Locked(val currentName: String) : NameChangeOutcome

    /** [HubNames.clean] rejected the raw input as empty/unprintable. */
    data object InvalidName : NameChangeOutcome

    /** Device does not exist or is not `ACTIVE` (`REVOKED` / `UNENROLLED`). */
    data object NotActive : NameChangeOutcome
}

/**
 * Single authoritative writer for device display-name changes on the Hub (D4, D5).
 *
 * `hub_devices.name` is the single source of truth; `dir_members.display_name` is its directory
 * projection. Because [OrganizationDirectory.registerMember] owns its own read/write lock and JDBC
 * transaction (and `IdentityStore` must never call another store inside its own DB transaction to
 * avoid pool deadlock), this service serializes updates per device with a striped lock and writes
 * the directory projection first (`registerMember`, which bumps the directory version and triggers
 * `RelayFrameRouter.broadcastDirectorySync`), then updates `hub_devices` (`name` and, for
 * [NameChangeSource.ADMIN], `name_locked_by_admin = 1`).
 *
 * Trade-off / crash window: if the process crashes between the directory write and the `hub_devices`
 * write, startup `reconcileDirectory` repairs any drift between `dir_members.display_name` and
 * `hub_devices.name` using `hub_devices.name` as the source of truth.
 *
 * When a device has no row in `dir_members` (`directory.getDepartmentMember(deviceId) == null`,
 * e.g., departmentless/unregistered in directory), the directory step is skipped and `hub_devices`
 * still updates cleanly.
 */
class DeviceNameService(
    private val identities: IdentityStore,
    private val directory: OrganizationDirectory,
    private val audit: AuditSink = AuditSink.None,
) {
    private val deviceLocks = Array(64) { Any() }

    private fun lockFor(deviceId: String): Any =
        deviceLocks[(deviceId.hashCode() and 0x7fffffff) % deviceLocks.size]

    /**
     * Cleans [rawName] via [HubNames.clean], enforces active status and [NameChangeSource.ADMIN] lock
     * rules, updates `dir_members.display_name` (if present) and `hub_devices.name`, and audits with
     * field name `"name"` only (never logging the full name).
     */
    fun setName(
        deviceId: String,
        rawName: String,
        actor: String,
        source: NameChangeSource,
    ): NameChangeOutcome {
        val cleaned = HubNames.clean(rawName) ?: return NameChangeOutcome.InvalidName
        return synchronized(lockFor(deviceId)) {
            val device = identities.device(deviceId)
            if (device == null || device.status != DeviceStatus.ACTIVE) {
                return@synchronized NameChangeOutcome.NotActive
            }
            if (source == NameChangeSource.DEVICE && device.nameLockedByAdmin) {
                return@synchronized NameChangeOutcome.Locked(device.name)
            }
            if (cleaned == device.name) {
                return@synchronized NameChangeOutcome.Unchanged(device.name, device.nameLockedByAdmin)
            }

            // Write directory projection first so any failure before registry write does not advance
            // hub_devices alone; startup reconcileDirectory repairs any mid-crash drift.
            val member = directory.getDepartmentMember(deviceId)
            if (member != null) {
                directory.registerMember(member.copy(displayName = cleaned))
            }

            if (source == NameChangeSource.ADMIN) {
                identities.setNameLocked(deviceId, true)
            }
            identities.rename(deviceId, cleaned)

            val locked = source == NameChangeSource.ADMIN || device.nameLockedByAdmin
            audit.record(
                actor,
                "device.name.change",
                "device=${deviceId.take(8)} source=${source.name.lowercase()} field=name",
            )
            NameChangeOutcome.Changed(cleaned, locked)
        }
    }

    /**
     * Clears `name_locked_by_admin` for [deviceId] without changing its name, and records
     * `device.name.unlock` in the audit log.
     */
    fun unlockName(deviceId: String, actor: String): Boolean = synchronized(lockFor(deviceId)) {
        val device = identities.device(deviceId) ?: return@synchronized false
        val wasLocked = device.nameLockedByAdmin
        val updated = identities.setNameLocked(deviceId, false)
        if (updated && wasLocked) {
            audit.record(actor, "device.name.unlock", "device=${deviceId.take(8)} field=name")
        }
        updated
    }
}
