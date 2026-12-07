package com.transfer.flash.core.transfer

/**
 * What a progressive player may read from an **in-progress** direct receive right now (Task 4).
 *
 * An inbound 1:1 transfer writes into a pre-allocated, zero-filled destination file, so the file's
 * length is already [totalBytes] while most of it is still zeros. Nothing may treat length as
 * progress: only [contiguousBytes] is safe to hand to a demuxer, because every byte below it has
 * been written *and* verified, and [doneBytes] is the honest progress figure (verified bytes,
 * anywhere in the file, not a readable prefix).
 *
 * Produced by [RealFlashTransferRepository.receiveAvailability], which is the only place that reads
 * the receiver's verified-chunk bitfield under its lock.
 */
public data class ReceiveAvailability(
    /** The full logical size of the file on the wire. */
    public val totalBytes: Long,
    /** The wire chunk size this transfer was negotiated at, so callers can map bytes to indexes. */
    public val chunkSize: Int,
    /**
     * The verified-and-written prefix: the largest `n` such that every byte in `[0, n)` is on disk.
     * A hole anywhere stops it — a demuxer given a later byte would index zeros.
     */
    public val contiguousBytes: Long,
    /**
     * Total verified bytes, wherever they lie. This is progress, **not** a readable range: it can be
     * far ahead of [contiguousBytes] while an early chunk is still missing.
     */
    public val doneBytes: Long,
    /** Every chunk of the transfer has been verified, so the file is whole. */
    public val complete: Boolean,
)
