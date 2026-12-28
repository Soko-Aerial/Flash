package com.transfer.flash.core.persistence.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * One chunk of a transfer. Composite PK `(transferId, chunkIndex)`; the leading PK column
 * covers all per-transfer lookups, so no extra index is needed. The set of rows with
 * `done = 1` for a transfer is its resume bit-vector.
 *
 * [chunkSize] is the unit the index was recorded in (schema 25, TP-01). Indexes are only bytes when the unit is known:
 * 0 marks a row written before schema 25, and a transfer whose rows disagree on the unit has no usable resume set.
 */
@Entity(tableName = "transfer_chunks", primaryKeys = ["transferId", "chunkIndex"])
public data class TransferChunkEntity(
    val transferId: String,
    val chunkIndex: Int,
    val done: Boolean = false,
    @ColumnInfo(defaultValue = "0") val chunkSize: Int = 0,
)
