package com.transfer.flash.core.persistence.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.transfer.flash.core.persistence.db.entity.TransferChunkEntity
import com.transfer.flash.core.persistence.db.entity.TransferEntity
import kotlinx.coroutines.flow.Flow

@Dao
public interface TransferDao {

    /** Last-write-wins: progress rows are re-inserted with updated byte counters. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    public suspend fun insert(transfer: TransferEntity)

    @Query("SELECT * FROM transfers WHERE transferId = :transferId")
    public fun observe(transferId: String): Flow<TransferEntity?>

    @Query("UPDATE transfers SET bytesDone = :bytesDone WHERE transferId = :transferId")
    public suspend fun setBytesDone(transferId: String, bytesDone: Long)

    /** REPLACE, not IGNORE: a re-confirmed index takes the unit it was confirmed in (TP-01). */
    @Insert(entity = TransferChunkEntity::class, onConflict = OnConflictStrategy.REPLACE)
    public suspend fun insertChunks(chunks: List<TransferChunkEntity>)

    /**
     * Records chunk completions and byte progress within a single atomic SQLite transaction (OPT-O06-07).
     * Halves transaction commits and WAL headers on active file transfer hot paths.
     */
    @Transaction
    public suspend fun recordProgress(
        transferId: String,
        chunks: List<TransferChunkEntity>,
        bytesDone: Long,
    ) {
        if (chunks.isNotEmpty()) {
            insertChunks(chunks)
        }
        setBytesDone(transferId, bytesDone)
    }

    @Query("UPDATE transfers SET status = :status WHERE transferId = :transferId")
    public suspend fun setStatus(transferId: String, status: String)

    /** The source identity stored for a resume check (ADR-352), or null for a row written before schema 23. */
    @Query(
        "SELECT sourceSizeBytes AS sizeBytes, sourceLastModifiedMs AS lastModifiedMs, " +
            "sourcePrefixSha256 AS prefixSha256Hex FROM transfers WHERE transferId = :transferId",
    )
    public suspend fun sourceIdentity(transferId: String): TransferSourceIdentity?

    @Query(
        "UPDATE transfers SET sourceSizeBytes = :sizeBytes, sourceLastModifiedMs = :lastModifiedMs, " +
            "sourcePrefixSha256 = :prefixSha256Hex WHERE transferId = :transferId",
    )
    public suspend fun setSourceIdentity(
        transferId: String,
        sizeBytes: Long?,
        lastModifiedMs: Long?,
        prefixSha256Hex: String?,
    ): Int

    /** Writes the identity of an existing row (C-09). Returns 0 when the row does not exist yet. */
    @Query(
        "UPDATE transfers SET totalBytes = :totalBytes, bytesDone = :bytesDone, status = :status, peerDeviceId = :peerDeviceId, " +
            "peerName = :peerName, fileName = :fileName, direction = :direction, sourceUri = :sourceUri, " +
            "wireFileId = :wireFileId, localPath = :localPath, errorMessage = :errorMessage, updatedAtMs = :updatedAtMs " +
            "WHERE transferId = :transferId",
    )
    public suspend fun updateIdentity(
        transferId: String,
        totalBytes: Long,
        bytesDone: Long,
        status: String,
        peerDeviceId: String?,
        peerName: String,
        fileName: String,
        direction: String,
        sourceUri: String?,
        wireFileId: String?,
        localPath: String?,
        errorMessage: String?,
        updatedAtMs: Long,
    ): Int

    /** Rows to list again after a restart: identity known, not dismissed, touched since [sinceMs]. */
    @Query("SELECT * FROM transfers WHERE direction != '' AND dismissed = 0 AND updatedAtMs >= :sinceMs ORDER BY updatedAtMs DESC")
    public suspend fun restorable(sinceMs: Long): List<TransferEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insertIfAbsent(transfers: List<TransferEntity>)

    /** IDs explicitly dismissed by the user since [sinceMs], including external (swarm/Hub) tombstones (ERROR-1118). */
    @Query("SELECT transferId FROM transfers WHERE dismissed = 1 AND updatedAtMs >= :sinceMs")
    public suspend fun dismissedIds(sinceMs: Long): List<String>

    /**
     * TP-03 (review 2026-12-17): a dismissal also stamps [nowMs], so the tombstone lives for the history window from the
     * latest dismissal. Before, re-dismissing a row a swarm/Hub binding republished did not extend it, and the row came
     * back once the first dismissal aged out.
     */
    @Query("UPDATE transfers SET dismissed = 1, updatedAtMs = :nowMs WHERE transferId IN (:ids)")
    public suspend fun dismiss(ids: List<String>, nowMs: Long)

    @Query("UPDATE transfers SET dismissed = 0 WHERE transferId IN (:ids)")
    public suspend fun undismiss(ids: List<String>)

    /** The history limit (C-05): rows nobody touched since [beforeMs] go. Returns how many. */
    @Query("DELETE FROM transfers WHERE updatedAtMs > 0 AND updatedAtMs < :beforeMs")
    public suspend fun deleteBefore(beforeMs: Long): Int

    /** TP-02: the chunk rows of exactly the transfers [deleteBefore] would remove. */
    @Query(
        "DELETE FROM transfer_chunks WHERE transferId IN " +
            "(SELECT transferId FROM transfers WHERE updatedAtMs > 0 AND updatedAtMs < :beforeMs)",
    )
    public suspend fun deleteChunksOfTransfersBefore(beforeMs: Long): Int

    /**
     * The history limit with its chunk rows (TP-02): a Failed or interrupted transfer's done-set used to outlive its row
     * forever, and the startup preload read every one of them. Returns how many transfers went.
     */
    @Transaction
    public suspend fun deleteWithChunksBefore(beforeMs: Long): Int {
        deleteChunksOfTransfersBefore(beforeMs)
        return deleteBefore(beforeMs)
    }

    /** A fresh insert of an existing id restarts its progress without touching its identity columns. */
    @Query("UPDATE transfers SET totalBytes = :totalBytes, bytesDone = 0, status = :status WHERE transferId = :transferId")
    public suspend fun resetProgress(transferId: String, totalBytes: Long, status: String): Int
}

/** Projection for [TransferDao.sourceIdentity]; the aliases match the adapter's [com.transfer.flash.core.transfer.SourceIdentity]. */
public data class TransferSourceIdentity(
    public val sizeBytes: Long?,
    public val lastModifiedMs: Long?,
    public val prefixSha256Hex: String?,
)
