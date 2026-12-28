package com.transfer.flash.core.transfer.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * XFER-R-012 (docs/testing/BUSINESS-RULES.md): `FlashTransfer.canRetry` is the single Retry predicate the Transfers screen
 * and both hosts' notifications read (audit 2026-10-20 B-06, ADR-219; hub case ADR-220 C-07).
 *
 * The requirement, from the KDoc: a cancelled or declined transfer never offers Retry; a hub transfer offers it only when
 * its row is Failed. What a direct (LAN) transfer in a non-failed state reports is not stated anywhere: the code says
 * true, and every caller also checks `state == Failed` first. That case is pinned as `_characterised` and asked as
 * ambiguity A-1 in BUSINESS-RULES.md.
 *
 * Written 2026-12-10 without a build (TQ Stage 4). Status WRITTEN until it has run and been mutation-checked
 * (mutations: drop `state != Cancelled`; drop `|| state == Failed`).
 */
class FlashTransferCanRetryTest {

    private fun row(state: FlashTransferState, viaHub: Boolean) = FlashTransfer(
        id = FlashTransferId("t-1"),
        peerName = "Peer",
        fileName = "report.pdf",
        direction = FlashTransferDirection.Sending,
        bytesDone = 10L,
        bytesTotal = 100L,
        state = state,
        viaHub = viaHub,
    )

    @Test
    fun `a cancelled transfer never offers Retry`() {
        assertFalse(row(FlashTransferState.Cancelled, viaHub = false).canRetry, "direct")
        assertFalse(row(FlashTransferState.Cancelled, viaHub = true).canRetry, "hub")
    }

    @Test
    fun `a hub transfer offers Retry only when Failed`() {
        val offering = FlashTransferState.entries.filter { row(it, viaHub = true).canRetry }

        assertEquals(listOf(FlashTransferState.Failed), offering)
    }

    @Test
    fun `a direct failed transfer offers Retry`() {
        assertTrue(row(FlashTransferState.Failed, viaHub = false).canRetry)
    }

    @Test
    fun `a direct completed transfer reports canRetry_characterised`() {
        // Characterised, not approved (A-1): today every direct state except Cancelled reports true, Completed included.
        // Callers show Retry only for Failed rows. If the owner decides canRetry itself must be false here, this
        // expectation changes with that decision, not before.
        val offering = FlashTransferState.entries.filter { row(it, viaHub = false).canRetry }

        assertEquals(FlashTransferState.entries - FlashTransferState.Cancelled, offering)
    }
}
