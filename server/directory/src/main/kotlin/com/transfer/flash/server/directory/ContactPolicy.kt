package com.transfer.flash.server.directory

import java.util.concurrent.atomic.AtomicReference

/**
 * Per-department visibility and cross-department contact flags used by [ContactPolicy] (D7, Phase 4A).
 */
data class DepartmentPolicy(
    val hidden: Boolean,
    val externalContact: Boolean,
) {
    /** True when this hidden department closes off contact with members of other departments. */
    val blocksExternal: Boolean get() = hidden && !externalContact
}

/**
 * Pure, immutable snapshot of device-to-department, department flags, and group memberships used by [ContactPolicy].
 */
data class ContactPolicySnapshot(
    val sequence: Long = 0L,
    val memberDepartments: Map<String, String> = emptyMap(),
    val departments: Map<String, DepartmentPolicy> = emptyMap(),
    val deviceGroups: Map<String, Set<String>> = emptyMap(),
)

/**
 * Shared Hub-side enforcement predicate for cross-department contact with hidden departments (D7, Phase 4A).
 *
 * Evaluates over a cached [ContactPolicySnapshot] that is invalidated on every [OrganizationDirectory] mutation.
 */
class ContactPolicy(
    private val directory: OrganizationDirectory? = null,
) {
    private val cachedSnapshot = AtomicReference<ContactPolicySnapshot?>(null)

    init {
        directory?.onChanged { cachedSnapshot.set(null) }
    }

    /**
     * Returns true when [senderDevice] and [recipientDevice] may establish or carry 1:1 Hub contact
     * (lookup, sealing-key lookup without a shared group, 1:1 relay chat/file-tickets, call signalling,
     * mailbox deposit, and 1:1 hub-file transfers).
     */
    fun mayContact(senderDevice: String, recipientDevice: String): Boolean {
        if (directory == null) return true
        return mayContact(senderDevice, recipientDevice, currentSnapshot())
    }

    /**
     * Returns true when [deviceA] and [deviceB] share at least one hub-linked group (Q2b, ERROR-1096).
     */
    fun shareHubGroup(deviceA: String, deviceB: String): Boolean {
        if (directory == null) return false
        return shareHubGroup(deviceA, deviceB, currentSnapshot())
    }

    /** Drops the cached snapshot so the next evaluation rebuilds it from [directory]. */
    fun invalidate() {
        cachedSnapshot.set(null)
    }

    internal fun cachedSnapshotOrNull(): ContactPolicySnapshot? = cachedSnapshot.get()

    private fun currentSnapshot(): ContactPolicySnapshot {
        val dir = directory ?: return ContactPolicySnapshot()
        val seq = dir.mutationSequence
        val cached = cachedSnapshot.get()
        if (cached != null && cached.sequence == seq) return cached
        val fresh = dir.contactPolicySnapshot()
        cachedSnapshot.set(fresh)
        return fresh
    }

    companion object {
        /** Permissive policy used when no directory is configured (e.g. standalone router unit tests). */
        val AllowAll: ContactPolicy = ContactPolicy(null)

        /**
         * Pure predicate over [snapshot]. Returns false iff:
         * 1. [senderDevice] and [recipientDevice] are in different departments (including one departmentless and one in a department), AND
         * 2. at least one of them is in a hidden department, AND
         * 3. that hidden department has `externalContact == false`.
         *
         * Otherwise returns true. Symmetric in `(senderDevice, recipientDevice)`.
         */
        fun mayContact(
            senderDevice: String,
            recipientDevice: String,
            snapshot: ContactPolicySnapshot,
        ): Boolean {
            if (senderDevice == recipientDevice) return true
            val senderDept = snapshot.memberDepartments[senderDevice]?.takeIf { it.isNotBlank() }
            val recipientDept = snapshot.memberDepartments[recipientDevice]?.takeIf { it.isNotBlank() }
            if (senderDept != null && senderDept == recipientDept) return true
            if (senderDept != null && snapshot.departments[senderDept]?.blocksExternal == true) return false
            if (recipientDept != null && snapshot.departments[recipientDept]?.blocksExternal == true) return false
            return true
        }

        /** Pure check over [snapshot] for whether [deviceA] and [deviceB] share a hub-linked group. */
        fun shareHubGroup(
            deviceA: String,
            deviceB: String,
            snapshot: ContactPolicySnapshot,
        ): Boolean {
            val groupsA = snapshot.deviceGroups[deviceA] ?: return false
            val groupsB = snapshot.deviceGroups[deviceB] ?: return false
            return groupsA.any { it in groupsB }
        }
    }
}
