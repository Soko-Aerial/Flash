package com.transfer.flash.core.transfer.store

import com.transfer.flash.core.transfer.SourceIdentity

/**
 * Storage port **owned by the transfer module** (Phase 4 dependency inversion, ADR-024).
 *
 * Captures exactly the persistence operations [com.transfer.flash.core.transfer.RealFlashTransferRepository]
 * performs — no more — so `core:transfer` has **zero** compile dependency on Room / SQLCipher.
 * A concrete adapter (e.g. `core:engine`'s `RoomTransferStore`) implements it against the real DB.
 *
 * Nullable at every call site: a `null` store means "run without persistence" — transfers still
 * work, only *resume-across-restart* is disabled (the pre-existing DB-less behavior). Methods are
 * `suspend`; the repository already calls them from coroutine contexts.
 */
public interface TransferStore {

    /** Insert (or replace) a transfer-level progress row at `bytesDone = 0`. */
    public suspend fun insertTransfer(transferId: String, totalBytes: Long, status: String)

    /** Update the byte counter for an existing transfer row. */
    public suspend fun setBytesDone(transferId: String, bytesDone: Long)

    /** Update the status string for an existing transfer row. */
    public suspend fun setStatus(transferId: String, status: String)

    /** Sorted indexes of chunks already confirmed done for [transferId] (the resume bit-vector). */
    public suspend fun doneChunks(transferId: String): List<Int>

    /** Mark the given chunk [indexes] done for [transferId] (insert-or-ignore semantics). */
    public suspend fun markChunksDone(transferId: String, indexes: List<Int>)

    /**
     * Marks [indexes] done, recorded in [chunkSize]-byte units (TP-01). The default drops the unit, so an adapter
     * written before units existed keeps working and its rows read back as "unit unknown" ([doneChunkSize] null).
     */
    public suspend fun markChunksDone(transferId: String, indexes: List<Int>, chunkSize: Int) {
        markChunksDone(transferId, indexes)
    }

    /**
     * The single chunk size [doneChunks] of [transferId] were recorded in, or null when it is unknown: rows from before
     * the unit was stored, rows that disagree, or an adapter that does not store it. Null indexes are not bytes (TP-01).
     */
    public suspend fun doneChunkSize(transferId: String): Int? = null

    /** Replaces the whole done-set of [transferId] with [indexes] in [chunkSize] units (TP-01). */
    public suspend fun replaceDoneChunks(transferId: String, indexes: List<Int>, chunkSize: Int) {
        clearDoneChunks(transferId)
        if (indexes.isNotEmpty()) markChunksDone(transferId, indexes, chunkSize)
    }

    /**
     * Records confirmed chunks together with the byte counter for [transferId].
     *
     * The default issues the two writes in sequence; a database adapter should override it with one
     * transaction (OPT-O06-07), because the send hot path did one commit per write and every commit
     * appends a WAL frame.
     */
    public suspend fun recordProgress(transferId: String, indexes: List<Int>, bytesDone: Long) {
        if (indexes.isNotEmpty()) markChunksDone(transferId, indexes)
        setBytesDone(transferId, bytesDone)
    }

    /** [recordProgress] with the chunk size the [indexes] are in (TP-01). */
    public suspend fun recordProgress(transferId: String, indexes: List<Int>, bytesDone: Long, chunkSize: Int) {
        if (indexes.isNotEmpty()) markChunksDone(transferId, indexes, chunkSize)
        setBytesDone(transferId, bytesDone)
    }

    /** All confirmed (done) chunk rows across every transfer, for warming the receiver done-set (#20). */
    public suspend fun allDoneChunks(): List<ChunkRef>

    /**
     * Forgets every confirmed chunk of [transferId]. Used when an assembled file failed whole-file verification
     * (ADR-068): a retry must start from zero, not skip chunks that were written wrongly. Defaults to a no-op so an
     * adapter written before this existed still compiles (it simply keeps the old behaviour).
     */
    public suspend fun clearDoneChunks(transferId: String) {}

    /**
     * Deletes the chunk rows of every transfer whose own row is already Completed or Cancelled and returns how many rows
     * went (R-01, sweep 2026-10-09). Runs once at startup, without a schema change: it cleans up rows that earlier builds
     * never deleted and rows a crash left behind. Defaults to a no-op so an older adapter still compiles.
     */
    public suspend fun purgeFinishedChunks(): Int = 0

    /**
     * Writes the identity and current state of a 1:1 transfer row so it can be listed again after a restart (open-items
     * C-09). Inserts the row when [insertTransfer] has not run for it yet. Defaults to a no-op: an adapter without it
     * keeps the old behaviour (a killed process forgets the list).
     */
    public suspend fun saveIdentity(row: StoredTransfer) {}

    /**
     * The source identity recorded when this transfer last started or resumed (ADR-352). Null for a row written before
     * schema 23, or when the adapter does not persist it. Defaults to null so an older adapter still compiles.
     */
    public suspend fun sourceIdentity(transferId: String): SourceIdentity? = null

    /** Records the source identity before a send/resume, so a later attempt can verify the same bytes. */
    public suspend fun saveSourceIdentity(transferId: String, identity: SourceIdentity) {}

    /** Rows to list again after a restart: identity known, not dismissed, touched at or after [sinceMs]. */
    public suspend fun restorableTransfers(sinceMs: Long): List<StoredTransfer> = emptyList()

    /** The person cleared these rows from the Transfers list; they are not restored. */
    public suspend fun dismissStored(transferIds: List<String>) {}

    /** Clears a previously recorded dismissal when a transfer is revived/retried (ERROR-1118). */
    public suspend fun undismissStored(transferIds: List<String>) {}

    /** IDs explicitly dismissed by the user since [sinceMs], so external (swarm/Hub) rows stay hidden across restart (ERROR-1118). */
    public suspend fun dismissedTransferIds(sinceMs: Long): Set<String> = emptySet()

    /** The history limit (C-05): forgets rows nobody touched since [beforeMs]. Returns how many. */
    public suspend fun deleteStoredBefore(beforeMs: Long): Int = 0

    /** A transfer row as stored: everything a FlashTransfer needs except live speed. */
    public data class StoredTransfer(
        public val transferId: String,
        public val peerDeviceId: String?,
        public val peerName: String,
        public val fileName: String,
        /** `Sending` or `Receiving`. */
        public val direction: String,
        public val totalBytes: Long,
        public val bytesDone: Long,
        /** A `FlashTransferState` name. */
        public val state: String,
        public val errorMessage: String?,
        public val sourceUri: String?,
        public val wireFileId: String?,
        public val localPath: String?,
        public val updatedAtMs: Long,
    )

    /** Lightweight `(transferId, chunkIndex, chunkSize)` projection returned by [allDoneChunks]; chunkSize 0 = unknown. */
    public data class ChunkRef(public val transferId: String, public val chunkIndex: Int, public val chunkSize: Int = 0)
}
