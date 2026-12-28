package com.transfer.flash.core.engine.store

import com.transfer.flash.core.persistence.db.dao.TransferChunkDao
import com.transfer.flash.core.persistence.db.dao.TransferDao
import com.transfer.flash.core.persistence.db.entity.TransferChunkEntity
import com.transfer.flash.core.persistence.db.entity.TransferEntity
import com.transfer.flash.core.transfer.SourceIdentity
import com.transfer.flash.core.transfer.store.TransferStore

/**
 * Room adapter for the transfer-owned [TransferStore] port (Phase 4 dependency inversion, ADR-024).
 *
 * Lives in `core:engine` — the only module that already `api`s both `core:transfer` and
 * `core:persistence`, so wiring the port to Room here introduces no dependency cycle. This keeps
 * Room / SQLCipher entirely off `core:transfer`'s classpath: a lightweight consumer that wants
 * transfers without a database simply passes `store = null`.
 *
 * Android and desktop use the same DAO-backed transfer state and retention rules.
 */
public class RoomTransferStore(
    private val transferDao: TransferDao,
    private val transferChunkDao: TransferChunkDao,
) : TransferStore {

    override suspend fun insertTransfer(transferId: String, totalBytes: Long, status: String) {
        // Keep the identity columns of a row that already exists (the write-behind identity save may have got there
        // first); a REPLACE would blank them.
        if (transferDao.resetProgress(transferId, totalBytes, status) > 0) return
        transferDao.insert(
            TransferEntity(
                transferId = transferId,
                totalBytes = totalBytes,
                bytesDone = 0L,
                status = status,
            ),
        )
    }

    override suspend fun saveIdentity(row: TransferStore.StoredTransfer) {
        val updated = transferDao.updateIdentity(
            transferId = row.transferId,
            totalBytes = row.totalBytes,
            bytesDone = row.bytesDone,
            status = row.state,
            peerDeviceId = row.peerDeviceId,
            peerName = row.peerName,
            fileName = row.fileName,
            direction = row.direction,
            sourceUri = row.sourceUri,
            wireFileId = row.wireFileId,
            localPath = row.localPath,
            errorMessage = row.errorMessage,
            updatedAtMs = row.updatedAtMs,
        )
        if (updated == 0) {
            transferDao.insert(
                TransferEntity(
                    transferId = row.transferId,
                    totalBytes = row.totalBytes,
                    bytesDone = row.bytesDone,
                    status = row.state,
                    peerDeviceId = row.peerDeviceId,
                    peerName = row.peerName,
                    fileName = row.fileName,
                    direction = row.direction,
                    sourceUri = row.sourceUri,
                    wireFileId = row.wireFileId,
                    localPath = row.localPath,
                    errorMessage = row.errorMessage,
                    updatedAtMs = row.updatedAtMs,
                ),
            )
        }
    }

    override suspend fun restorableTransfers(sinceMs: Long): List<TransferStore.StoredTransfer> =
        transferDao.restorable(sinceMs).map {
            TransferStore.StoredTransfer(
                transferId = it.transferId,
                peerDeviceId = it.peerDeviceId,
                peerName = it.peerName,
                fileName = it.fileName,
                direction = it.direction,
                totalBytes = it.totalBytes,
                bytesDone = it.bytesDone,
                state = it.status,
                errorMessage = it.errorMessage,
                sourceUri = it.sourceUri,
                wireFileId = it.wireFileId,
                localPath = it.localPath,
                updatedAtMs = it.updatedAtMs,
            )
        }

    override suspend fun dismissStored(transferIds: List<String>) {
        if (transferIds.isEmpty()) return
        // ERROR-1118: external (swarm/Hub) rows have no row in `transfers`, so UPDATE alone affects
        // 0 rows and cleared entries reappear after restart. Insert a lightweight tombstone (with
        // empty direction so `restorable()` never returns it as a 1:1 row) before marking dismissed.
        val now = com.transfer.flash.core.common.time.SystemTimeSource.nowMs()
        transferDao.insertIfAbsent(
            transferIds.map { id ->
                TransferEntity(
                    transferId = id,
                    totalBytes = 0L,
                    bytesDone = 0L,
                    status = "DISMISSED",
                    dismissed = true,
                    updatedAtMs = now,
                )
            },
        )
        transferDao.dismiss(transferIds, now)
    }

    override suspend fun undismissStored(transferIds: List<String>) {
        if (transferIds.isNotEmpty()) transferDao.undismiss(transferIds)
    }

    override suspend fun dismissedTransferIds(sinceMs: Long): Set<String> =
        transferDao.dismissedIds(sinceMs).toSet()

    override suspend fun deleteStoredBefore(beforeMs: Long): Int = transferDao.deleteWithChunksBefore(beforeMs)

    override suspend fun setBytesDone(transferId: String, bytesDone: Long) {
        transferDao.setBytesDone(transferId, bytesDone)
    }

    override suspend fun setStatus(transferId: String, status: String) {
        transferDao.setStatus(transferId, status)
    }

    override suspend fun sourceIdentity(transferId: String): SourceIdentity? =
        transferDao.sourceIdentity(transferId)?.let {
            SourceIdentity(
                sizeBytes = it.sizeBytes,
                lastModifiedMs = it.lastModifiedMs,
                prefixSha256Hex = it.prefixSha256Hex,
            )
        }

    override suspend fun saveSourceIdentity(transferId: String, identity: SourceIdentity) {
        transferDao.setSourceIdentity(
            transferId = transferId,
            sizeBytes = identity.sizeBytes,
            lastModifiedMs = identity.lastModifiedMs,
            prefixSha256Hex = identity.prefixSha256Hex,
        )
    }

    override suspend fun doneChunks(transferId: String): List<Int> =
        transferChunkDao.doneChunks(transferId)

    override suspend fun markChunksDone(transferId: String, indexes: List<Int>) {
        markChunksDone(transferId, indexes, chunkSize = 0)
    }

    override suspend fun markChunksDone(transferId: String, indexes: List<Int>, chunkSize: Int) {
        transferChunkDao.upsertAll(indexes.map { TransferChunkEntity(transferId, it, done = true, chunkSize = chunkSize.coerceAtLeast(0)) })
    }

    override suspend fun doneChunkSize(transferId: String): Int? =
        transferChunkDao.doneChunkSizes(transferId).singleOrNull()?.takeIf { it > 0 }

    override suspend fun replaceDoneChunks(transferId: String, indexes: List<Int>, chunkSize: Int) {
        transferChunkDao.replaceChunks(
            transferId,
            indexes.map { TransferChunkEntity(transferId, it, done = true, chunkSize = chunkSize.coerceAtLeast(0)) },
        )
    }

    /** One transaction for chunks + byte counter (OPT-O06-07) instead of two commits. */
    override suspend fun recordProgress(transferId: String, indexes: List<Int>, bytesDone: Long) {
        recordProgress(transferId, indexes, bytesDone, chunkSize = 0)
    }

    override suspend fun recordProgress(transferId: String, indexes: List<Int>, bytesDone: Long, chunkSize: Int) {
        transferDao.recordProgress(
            transferId = transferId,
            chunks = indexes.map { TransferChunkEntity(transferId, it, done = true, chunkSize = chunkSize.coerceAtLeast(0)) },
            bytesDone = bytesDone,
        )
    }

    override suspend fun clearDoneChunks(transferId: String) {
        transferChunkDao.deleteChunks(transferId)
    }

    override suspend fun purgeFinishedChunks(): Int = transferChunkDao.purgeFinishedChunks()

    override suspend fun allDoneChunks(): List<TransferStore.ChunkRef> =
        transferChunkDao.allDoneChunks().map { TransferStore.ChunkRef(it.transferId, it.chunkIndex, it.chunkSize) }
}
