package com.transfer.flash.core.messaging.group

import com.transfer.flash.core.persistence.db.dao.GroupMemberDao
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * MSG-R-008, INV-3, GINV-6: who may exchange a group's traffic with this device. "me" is this device; "bo" is the other
 * member under test.
 */
class RosterGroupGateTest {

    private val signed = "g2-signed"
    private val older = "older-group"

    private class Roster(vararg rows: GroupMemberEntity) : GroupMemberDao {
        private val rows = rows.associateBy { it.groupId to it.deviceId }
        override suspend fun member(groupId: String, deviceId: String): GroupMemberEntity? = rows[groupId to deviceId]
        override suspend fun upsert(member: GroupMemberEntity) = error("the gate only reads")
        override fun observeMembers(groupId: String): Flow<List<GroupMemberEntity>> = flowOf(emptyList())
        override suspend fun activeMembers(groupId: String): List<GroupMemberEntity> = error("not used")
        override suspend fun allActiveMembers(): List<GroupMemberEntity> = error("not used")
        override suspend fun allMembers(groupId: String): List<GroupMemberEntity> = error("not used")
        override suspend fun activeCount(groupId: String): Int = error("not used")
        override suspend fun activeGroupIdsFor(deviceId: String): List<String> = error("not used")
        override suspend fun updateMemberDisplayName(deviceId: String, newName: String) = error("the gate only reads")
    }

    private fun member(group: String, id: String, active: Boolean = true) = GroupMemberEntity(
        groupId = group, deviceId = id, displayName = id, joinedAt = 1L, membershipVersion = 1L, operationId = "op", isActive = active,
    )

    private fun gate(
        roster: GroupMemberDao?,
        trusted: Set<String> = emptySet(),
        vouched: Set<String> = emptySet(),
        withKey: Set<String> = emptySet(),
        serving: Boolean = true,
    ) = RosterGroupGate(
        localDeviceId = "me",
        members = { roster },
        isTrustedPeer = { it in trusted },
        // Vouched for with the key of the live session, never with the id alone.
        isVouchedMember = { _, id, key -> id in vouched && key.contentEquals("key-$id".encodeToByteArray()) },
        hasMemberKey = { _, id -> id in withKey },
        peerIdentityKey = { "key-$it".encodeToByteArray() },
        swarmServingEnabled = { serving },
    )

    private suspend fun RosterGroupGate.allowed(group: String) = GroupTraffic.entries.filter { allows(group, "bo", it) }

    @Test
    fun `an active member that is paired may exchange everything`() = runTest {
        for (group in listOf(signed, older)) {
            val gate = gate(Roster(member(group, "me"), member(group, "bo")), trusted = setOf("bo"))
            assertEquals(GroupTraffic.entries.toList(), gate.allowed(group), group)
        }
    }

    @Test
    fun `a member this device never paired with is heard only in a signed group that vouches for its session key`() = runTest {
        val vouched = gate(Roster(member(signed, "me"), member(signed, "bo")), vouched = setOf("bo"))
        assertEquals(GroupTraffic.entries.toList(), vouched.allowed(signed))

        val unknown = gate(Roster(member(signed, "me"), member(signed, "bo")))
        assertEquals(emptyList(), unknown.allowed(signed), "in the list, but neither paired nor vouched for")

        val inOlderGroup = gate(Roster(member(older, "me"), member(older, "bo")), vouched = setOf("bo"))
        assertEquals(emptyList(), inOlderGroup.allowed(older), "an older group has nobody to vouch for a member")
    }

    @Test
    fun `a stranger or a former member is refused even when it is a paired device`() = runTest {
        val stranger = gate(Roster(member(signed, "me")), trusted = setOf("bo"))
        assertEquals(emptyList(), stranger.allowed(signed))

        val former = gate(Roster(member(signed, "me"), member(signed, "bo", active = false)), trusted = setOf("bo"))
        assertEquals(emptyList(), former.allowed(signed))
    }

    @Test
    fun `after this device left the group nobody exchanges its traffic here`() = runTest {
        val gate = gate(
            Roster(member(signed, "me", active = false), member(signed, "bo")), trusted = setOf("bo", "me"), withKey = setOf("bo", "me"),
        )
        assertEquals(emptyList(), gate.allowed(signed))
        assertFalse(gate.isMember(signed, "bo"))
        assertFalse(gate.isMember(signed, "me"))
    }

    @Test
    fun `switching sharing off stops only serving files`() = runTest {
        val gate = gate(Roster(member(signed, "me"), member(signed, "bo")), trusted = setOf("bo"), serving = false)
        assertEquals(GroupTraffic.entries - GroupTraffic.FILE_SERVE, gate.allowed(signed))
    }

    /** Shared group files ask this about the device itself: "no" deletes its unfinished downloads. */
    @Test
    fun `this device is a member of a signed group through its own key although nobody pairs with themselves`() = runTest {
        val gate = gate(Roster(member(signed, "me")), withKey = setOf("me"))
        assertTrue(gate.isMember(signed, "me"))
    }

    @Test
    fun `membership without a session needs an active row and a key or a pairing`() = runTest {
        val rows = Roster(member(signed, "me"), member(signed, "bo"), member(signed, "left", active = false), member(older, "bo"))
        assertTrue(gate(rows, withKey = setOf("bo")).isMember(signed, "bo"))
        assertTrue(gate(rows, trusted = setOf("bo")).isMember(signed, "bo"))
        assertFalse(gate(rows).isMember(signed, "bo"), "neither a key nor a pairing")
        assertFalse(gate(rows, withKey = setOf("left"), trusted = setOf("left")).isMember(signed, "left"))
        assertFalse(gate(rows, withKey = setOf("nobody"), trusted = setOf("nobody")).isMember(signed, "nobody"))
        assertFalse(gate(rows, withKey = setOf("bo")).isMember(older, "bo"), "a key counts only in a signed group")
    }

    @Test
    fun `a change is announced with the group it is about`() = runTest {
        val gate = gate(Roster())
        var heard: String? = null
        val listener = launch { heard = gate.changes.first() }
        runCurrent()

        gate.notifyChanged(signed)
        runCurrent()

        assertEquals(signed, heard)
        listener.cancel()
    }
}
