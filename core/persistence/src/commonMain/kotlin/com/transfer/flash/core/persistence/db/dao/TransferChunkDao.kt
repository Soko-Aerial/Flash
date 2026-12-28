package com.transfer.flash.core.persistence.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.transfer.flash.core.persistence.db.entity.TransferChunkEntity

/**
 * Chunk done-set = resume bit-vector. [doneChunks] returns the sorted indexes of completed
 * chunks so a resumed transfer can skip them; [resetStuck] clears the set when the source
 * file identity no longer matches (C1 resume rule).
 */
@Dao
public interface TransferChunkDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insertAll(chunks: List<TransferChunkEntity>)

    /** Inserts or overwrites rows, so a re-confirmed index takes the unit it was confirmed in (TP-01). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    public suspend fun upsertAll(chunks: List<TransferChunkEntity>)

    /**
     * The distinct units of [transferId]'s done rows (TP-01). Exactly one non-zero value means the indexes are bytes in
     * that chunk size; anything else (legacy 0, or a mix) means the unit is unknown.
     */
    @Query("SELECT DISTINCT chunkSize FROM transfer_chunks WHERE transferId = :transferId AND done = 1")
    public suspend fun doneChunkSizes(transferId: String): List<Int>

    /** Replaces [transferId]'s whole done-set in one transaction, e.g. after converting it to a new chunk size. */
    @Transaction
    public suspend fun replaceChunks(transferId: String, chunks: List<TransferChunkEntity>) {
        deleteChunks(transferId)
        if (chunks.isNotEmpty()) upsertAll(chunks)
    }

    @Query(
        "UPDATE transfer_chunks SET done = 1 " +
            "WHERE transferId = :transferId AND chunkIndex = :chunkIndex",
    )
    public suspend fun markChunkDone(transferId: String, chunkIndex: Int)

    @Query(
        "SELECT chunkIndex FROM transfer_chunks " +
            "WHERE transferId = :transferId AND done = 1 ORDER BY chunkIndex ASC",
    )
    public suspend fun doneChunks(transferId: String): List<Int>

    /**
     * All completed chunk rows across every transfer, for warming the in-memory receiver
     * done-set at startup so a resumed inbound FILE_START can seed its bit-vector synchronously
     * (#20). Rows are role-scoped by transferId (a device is only ever sender OR receiver for a
     * given id), so send-side rows never mis-seed a receive session.
     */
    @Query("SELECT transferId, chunkIndex, chunkSize FROM transfer_chunks WHERE done = 1")
    public suspend fun allDoneChunks(): List<ChunkIndexRef>

    @Query("UPDATE transfer_chunks SET done = 0 WHERE transferId = :transferId")
    public suspend fun resetStuck(transferId: String)

    /** Removes every chunk row of a transfer (ADR-068: the assembled file failed whole-file verification). */
    @Query("DELETE FROM transfer_chunks WHERE transferId = :transferId")
    public suspend fun deleteChunks(transferId: String)

    /**
     * R-01: removes the chunk rows of every transfer already finished (`transfers.status` Completed or Cancelled). The
     * rows carry no timestamp, so the owning transfer's status is the age signal; no schema change. Returns the row count.
     */
    @Query(
        "DELETE FROM transfer_chunks WHERE transferId IN " +
            "(SELECT transferId FROM transfers WHERE status IN ('Completed', 'Cancelled'))",
    )
    public suspend fun purgeFinishedChunks(): Int
}

/** Lightweight projection for [TransferChunkDao.allDoneChunks]. */
public data class ChunkIndexRef(
    val transferId: String,
    val chunkIndex: Int,
    /** The unit of [chunkIndex]; 0 when unknown (a row from before schema 25). */
    val chunkSize: Int = 0,
)
