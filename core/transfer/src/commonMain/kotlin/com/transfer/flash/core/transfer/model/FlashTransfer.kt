package com.transfer.flash.core.transfer.model

import com.transfer.flash.core.transfer.TransferFailureText

@JvmInline
public value class FlashTransferId(public val value: String)

public enum class FlashTransferDirection {
    Sending,
    Receiving,
}

public enum class FlashTransferState {
    Offered,
    Queued,
    Transferring,
    Paused,
    Verifying,
    Completed,
    Failed,
    Cancelled,
}

public data class FlashTransfer(
    val id: FlashTransferId,
    val peerName: String,
    val fileName: String,
    val direction: FlashTransferDirection,
    val bytesDone: Long,
    val bytesTotal: Long,
    val state: FlashTransferState,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = 0L,
    val errorMessage: String? = null,
    /**
     * Original content URI / descriptor this transfer reads from (send-side only). Required for
     * resume: `fileName` is a display label, not an openable source.
     */
    val sourceUri: String? = null,
    /**
     * Stable wire-level file id for this transfer. MUST survive pause/resume: the receiver's
     * pipeline keys sessions on (transferId, fileId) — a new fileId under an existing
     * transferId is a SESSION_CONFLICT rejection.
     */
    val wireFileId: String? = null,
    /** Counterpart device id — required to route wire control frames (pause/resume/cancel). */
    val peerDeviceId: String? = null,
    /**
     * Absolute path to the completed file on THIS device: the received file for inbound transfers,
     * or the source file for outbound ones. Openable/shareable via FileProvider. Null until known.
     */
    val localPath: String? = null,
    /** Whether this transfer was transmitted with end-to-end encryption. */
    val isEncrypted: Boolean = false,
    /** High-level wait reason when state is Queued (§5.5). */
    val waitReason: FlashTransferWaitReason? = null,
    /** Whether all missing pieces are distributed to peers, permitting the sender to safely disconnect (SW-11). */
    val canGoOffline: Boolean = false,
    /** Number of peers actively holding pieces of this content online. */
    val holdersOnline: Int = 0,
    /**
     * Real piece map of a group swarm transfer, at most 64 blocks: 0 missing, 1 held by a connected
     * member, 2 being fetched, 3 verified here. Empty for every non-swarm (1:1) transfer, so the UI
     * shows a piece map only when there is real piece state to show.
     */
    val pieceBlocks: List<Int> = emptyList(),
    /**
     * Sender side of a group swarm transfer: how far each member has got, so the sender can see who already has the
     * whole file and may leave. Empty for a receiver and for every 1:1 transfer.
     */
    val recipients: List<FlashTransferRecipient> = emptyList(),
    /** The bytes travel sealed through the organisation hub instead of a direct connection (ADR-215, ADR-216). */
    val viaHub: Boolean = false,
    /**
     * This device is the origin of a group swarm file. Cancelling it sends a signed tombstone that removes the file for
     * every member, so only a confirmed in-app action may do it, never a one-tap notification button (audit B-04).
     */
    val groupOrigin: Boolean = false,
    /**
     * The row was read back from the store after a restart (C-09), not created by something that just happened. Hosts
     * that announce a new Failed/Paused row must not announce this one: the person has seen (or missed) it already.
     */
    val restored: Boolean = false,
) {
    /** The sender's worker is parked on receiver consent; this is not a user pause. */
    public val isAwaitingReceiverAcceptance: Boolean
        get() = direction == FlashTransferDirection.Sending &&
            (state == FlashTransferState.Queued || state == FlashTransferState.Paused) &&
            errorMessage == TransferFailureText.RECEIVER_ACCEPT_WAIT_REASON

    /**
     * Whether a Retry control can do anything for this row. One predicate for every surface (the Transfers screen and
     * the notification), so none of them guesses (audit 2026-10-20 B-06). A cancelled or declined transfer is a
     * decision, not a fault, and a completed one has nothing left to do (owner decision A-1). A hub transfer normally continues by itself — a dropped network leaves it Queued or Paused
     * and it resumes from disk — but when the hub's own limits end it (the 24 h upload window, an expired ticket) the row
     * is Failed and Retry is the only way back, so exactly that one hub state offers it (ADR-220, open item C-07).
     */
    public val canRetry: Boolean
        get() = state != FlashTransferState.Cancelled && state != FlashTransferState.Completed &&
            (!viaHub || state == FlashTransferState.Failed)
}

/** One member's copy of a file being sent to a group (see [FlashTransfer.recipients]). */
public data class FlashTransferRecipient(
    /** The member's device id; the UI resolves the name. */
    val peerId: String,
    val bytesHeld: Long,
    val bytesTotal: Long,
    /** The member has the whole file (it stays true if the member goes offline afterwards). */
    val hasAll: Boolean,
    val online: Boolean,
    /** How fast the member's copy is growing right now, bytes per second; 0 when idle, complete or offline. */
    val rateBytesPerSec: Long = 0L,
)
