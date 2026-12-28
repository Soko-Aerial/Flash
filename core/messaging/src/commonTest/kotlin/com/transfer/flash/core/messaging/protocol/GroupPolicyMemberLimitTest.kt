package com.transfer.flash.core.messaging.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * GRP-R-013 (docs/testing/BUSINESS-RULES.md): a v2 group holds at most 20 devices (ADR-044 V2) and a legacy group at most 6.
 * The legacy boundary is pinned in [GroupFrameCodecTest.policyRequiresLocalMemberAndSixDeviceMaximum]; this pins the v2
 * boundary the create and add paths pass as `maxMembers`, plus the identity rules every roster obeys.
 *
 * Expected values are literals from the ADR (20, 6), not the constants, so a silent change of a constant fails here.
 *
 * Written 2026-12-10 without a build (TQ Stage 4). Status WRITTEN until it has run and been mutation-checked
 * (mutation: `members.size in minMembers..maxMembers` -> `minMembers..maxMembers + 1`).
 */
class GroupPolicyMemberLimitTest {

    private fun roster(size: Int): List<String> = listOf("self") + (1 until size).map { "dev-$it" }

    @Test
    fun `a v2 roster of exactly 20 is valid and 21 is not`() {
        assertTrue(GroupPolicy.validMemberIds(roster(20), "self", maxMembers = GroupPolicy.MAX_MEMBERS_V2))
        assertFalse(GroupPolicy.validMemberIds(roster(21), "self", maxMembers = GroupPolicy.MAX_MEMBERS_V2))
    }

    @Test
    fun `the documented limits are 20 for v2 and 6 for legacy`() {
        assertTrue(GroupPolicy.MAX_MEMBERS_V2 == 20 && GroupPolicy.MAX_MEMBERS == 6)
    }

    @Test
    fun `a roster with a duplicate, a blank id, or without this device is invalid at any size`() {
        assertFalse(GroupPolicy.validMemberIds(listOf("self", "a", "a"), "self", maxMembers = 20), "duplicate")
        assertFalse(GroupPolicy.validMemberIds(listOf("self", " "), "self", maxMembers = 20), "blank")
        assertFalse(GroupPolicy.validMemberIds(listOf("a", "b", "c"), "self", maxMembers = 20), "without self")
        assertFalse(GroupPolicy.validMemberIds(listOf("self"), "self", maxMembers = 20), "alone")
    }
}
