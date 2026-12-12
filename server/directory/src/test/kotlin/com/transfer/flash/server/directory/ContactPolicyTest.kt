package com.transfer.flash.server.directory

import com.transfer.flash.server.storage.ServerDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.transfer.flash.server.testing.PostgresTestDatabase

/**
 * Truth-table and cache-invalidation tests for [ContactPolicy] (Phase 4A, A4A.1).
 */
class ContactPolicyTest {

    @Test
    fun pureTruthTableCoversAllCombinationsInBothDirections() {
        data class DeptCfg(val id: String, val hidden: Boolean, val externalContact: Boolean)

        val depts = listOf(
            DeptCfg("vis-off", hidden = false, externalContact = false),
            DeptCfg("vis-on", hidden = false, externalContact = true),
            DeptCfg("hid-off", hidden = true, externalContact = false),
            DeptCfg("hid-on", hidden = true, externalContact = true),
        )
        val policyMap = depts.associate { it.id to DepartmentPolicy(it.hidden, it.externalContact) }

        val memberDepts = mutableMapOf(
            "dev-none-1" to "",
            "dev-none-2" to "",
        )
        for (d in depts) {
            memberDepts["${d.id}-1"] = d.id
            memberDepts["${d.id}-2"] = d.id
        }
        val snapshot = ContactPolicySnapshot(
            sequence = 1L,
            memberDepartments = memberDepts,
            departments = policyMap,
        )

        val allDevices = memberDepts.keys.toList() + "dev-unknown"
        for (a in allDevices) {
            for (b in allDevices) {
                val deptA = memberDepts[a]?.takeIf { it.isNotBlank() }
                val deptB = memberDepts[b]?.takeIf { it.isNotBlank() }
                val sameDept = deptA != null && deptA == deptB
                val closedA = deptA != null && policyMap[deptA]?.blocksExternal == true
                val closedB = deptB != null && policyMap[deptB]?.blocksExternal == true
                val expected = a == b || sameDept || (!closedA && !closedB)
                assertEquals(
                    expected,
                    ContactPolicy.mayContact(a, b, snapshot),
                    "mayContact($a [$deptA], $b [$deptB])",
                )
                assertEquals(
                    ContactPolicy.mayContact(a, b, snapshot),
                    ContactPolicy.mayContact(b, a, snapshot),
                    "symmetry failed for ($a, $b)",
                )
            }
        }
    }

    @Test
    fun cachedSnapshotIsInvalidatedOnEveryDirectoryMutation() {
        val db = PostgresTestDatabase.fresh()
        val dir = OrganizationDirectory.open(db)
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), hidden = true, externalContact = false, DirectoryActor.CONSOLE)
        dir.addDepartmentMember("dept-a", "alice", "Alice")
        dir.addDepartmentMember("dept-b", "bob", "Bob")

        val policy = dir.contactPolicy
        assertFalse(policy.mayContact("alice", "bob"))
        assertFalse(policy.mayContact("bob", "alice"))
        assertNotNull(policy.cachedSnapshotOrNull())

        // Opening externalContact invalidates cache immediately
        dir.setDepartmentExternalContact("dept-b", true, DirectoryActor.CONSOLE)
        assertNull(policy.cachedSnapshotOrNull(), "snapshot must be invalidated on externalContact change")
        assertTrue(policy.mayContact("alice", "bob"))
        assertTrue(policy.mayContact("bob", "alice"))

        // Closing externalContact invalidates cache immediately
        dir.setDepartmentExternalContact("dept-b", false, DirectoryActor.CONSOLE)
        assertNull(policy.cachedSnapshotOrNull(), "snapshot must be invalidated on externalContact close")
        assertFalse(policy.mayContact("alice", "bob"))

        // Making department visible while switch is off opens contact immediately
        dir.setDepartmentHidden("dept-b", false, DirectoryActor.CONSOLE)
        assertNull(policy.cachedSnapshotOrNull(), "snapshot must be invalidated on hidden toggle")
        assertTrue(policy.mayContact("alice", "bob"))

        // Re-hiding applies stored switch (still false)
        dir.setDepartmentHidden("dept-b", true, DirectoryActor.CONSOLE)
        assertFalse(policy.mayContact("alice", "bob"))

        // Moving device out of hidden department opens contact immediately
        dir.registerMember(dir.getDepartmentMember("bob")!!.copy(departmentId = "dept-a"))
        assertNull(policy.cachedSnapshotOrNull(), "snapshot must be invalidated on member move")
        assertTrue(policy.mayContact("alice", "bob"))

        // Moving device into hidden department closes contact immediately
        dir.registerMember(dir.getDepartmentMember("bob")!!.copy(departmentId = "dept-b"))
        assertFalse(policy.mayContact("alice", "bob"))

        // Same hidden department is always allowed
        dir.addDepartmentMember("dept-b", "bob-2", "Bob 2")
        assertTrue(policy.mayContact("bob", "bob-2"))
        assertTrue(policy.mayContact("bob-2", "bob"))
    }
}
