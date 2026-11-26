package com.transfer.flash.ui.chat

import com.transfer.flash.core.common.result.FlashError
import kotlin.test.Test
import kotlin.test.assertEquals

class FlashPendingAndJoinUiTest {

    @Test
    fun `resolvePendingApprovalItems assigns unique keys for duplicate group names`() {
        val keyed = resolvePendingApprovalItems(
            pendingApprovals = listOf("g-1" to "Engineering", "g-2" to "Engineering"),
            pendingApprovalGroupNames = emptyList(),
        )
        assertEquals(2, keyed.map { it.key }.distinct().size)
        assertEquals(listOf("flash-pending-join-id-g-1", "flash-pending-join-id-g-2"), keyed.map { it.key })

        val legacy = resolvePendingApprovalItems(
            pendingApprovals = emptyList(),
            pendingApprovalGroupNames = listOf("Engineering", "Engineering"),
        )
        assertEquals(2, legacy.map { it.key }.distinct().size)
        assertEquals(listOf("flash-pending-join-0-Engineering", "flash-pending-join-1-Engineering"), legacy.map { it.key })
    }

    @Test
    fun `joinGroupErrorMessage unwraps all FlashError subtypes instead of swallowing offline errors`() {
        assertEquals(
            "The hub could not be reached.",
            joinGroupErrorMessage(FlashError.NetworkUnavailable("The hub could not be reached.")),
        )
        assertEquals(
            "Couldn't reach the Hub. Check your connection and try again.",
            joinGroupErrorMessage(FlashError.NetworkUnavailable(null)),
        )
        assertEquals(
            "Peer unavailable. Try again when a member is online.",
            joinGroupErrorMessage(FlashError.PeerUnavailable("dev-1")),
        )
        assertEquals(
            "Connection timed out. Try again.",
            joinGroupErrorMessage(FlashError.ConnectionTimeout(5000L)),
        )
        assertEquals(
            "Invite expired",
            joinGroupErrorMessage(FlashError.Domain("ERR_EXPIRED", "Invite expired")),
        )
        assertEquals(
            "Custom error",
            joinGroupErrorMessage(FlashError.Unknown("Custom error")),
        )
    }
}
