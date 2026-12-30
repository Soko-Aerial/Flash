package com.transfer.flash.core.transfer.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * XFER-R-012 (docs/testing/BUSINESS-RULES.md): `FlashTransfer.canRetry` is the single Retry predicate the Transfers screen
 * and both hosts' notifications read (audit 2026-10-20 B-06, ADR-219; hub case ADR-220 C-07).
 *
 * A cancelled or declined transfer never offers Retry, and neither does a completed one (owner decision A-1, 2026-12-30).
 * A hub transfer offers it only when its row is Failed. A direct transfer that is still queued, running or paused also
 * reports true; every caller asks only about Failed rows, so that is the model's answer and not something a person sees.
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
    fun `a completed transfer never offers Retry`() {
        assertFalse(row(FlashTransferState.Completed, viaHub = false).canRetry, "direct")
        assertFalse(row(FlashTransferState.Completed, viaHub = true).canRetry, "hub")
    }

    @Test
    fun `a direct transfer that has not ended can still be retried`() {
        val offering = FlashTransferState.entries.filter { row(it, viaHub = false).canRetry }

        assertEquals(FlashTransferState.entries - FlashTransferState.Cancelled - FlashTransferState.Completed, offering)
    }
}
