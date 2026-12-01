package com.transfer.flash.core.transfer.chunked

import okio.BufferedSource
import okio.IOException
import okio.buffer

// Fully common since Phase 13B-3e. [ChunkSource] went common in 13B-2 with `open(): okio.Source`,
// and the two `.buffer().inputStream()` bridges that used to adapt it back to `java.io.InputStream`
// are gone: [ChunkStream] now reads an `okio.BufferedSource` directly. `Sha256` (13B-3a) and
// `ChunkFrame` (13B-3b) had already gone common, which is what made this file movable at all.
//
// Two okio-3.4.0 constraints shaped the result, both verified against the published artifacts
// rather than assumed:
//  * `okio.Closeable` is an `expect interface` in okio's commonMain (its JVM actual is a typealias
//    to `java.io.Closeable`), and `kotlin.AutoCloseable` is nowhere in okio's common surface — so
//    `use { }` does NOT apply to a `BufferedSource` in common code. [Chunker.hashOnly] therefore
//    closes in an explicit `finally`.
//  * `okio.IOException` IS in that common surface, so the best-effort catch in [ChunkStream.close]
//    stays a narrow catch rather than widening to `Exception`.

/** Identity + declared size of one outgoing file. */
public data class FileMeta(
    val transferId: String,
    val fileId: String,
    val fileName: String,
    val totalBytes: Long,
) {
    init {
        require(transferId.isNotBlank()) { "transferId must not be blank" }
        require(fileId.isNotBlank()) { "fileId must not be blank" }
        require(fileName.isNotEmpty()) { "fileName must not be empty" }
        require(totalBytes > 0) { "totalBytes must be > 0, was $totalBytes" }
    }
}

/** Resolved chunking parameters for one transfer. */
public data class ChunkPlan(
    val totalBytes: Long,
    val chunkSize: Int,
    val totalChunks: Int,
)

/**
 * Pure chunking logic (C5.4). Default 64 KB chunks, hard bounds [MIN_CHUNK_SIZE_BYTES]–
 * [MAX_CHUNK_SIZE_BYTES], adaptive sizing from measured throughput ([adaptiveSize]).
 *
 * ## Whole-file hash strategy
 *
 * `FILE_START` carries `fileSha256Hex`, so the digest must exist before the first frame is sent
 * (LocalSend likewise requires sha256 at `/prepare-upload` time:
 * https://github.com/localsend/protocol §4.1). Callers either supply a known hex digest or let
 * [hashOnly] run a cheap streaming pre-pass; [openChunkStream] then recomputes the digest during
 * the single chunking pass and cross-checks both passes agree (`expectFileSha256Hex`), which also
 * validates source identity between resume attempts (§18).
 *
 * ## Adaptive curve (researched)
 *
 * Signals: measured recent throughput windows — the same signal rclone's shared
 * `chunksize.Calculator()` adapts on (https://github.com/rclone/rclone/pull/6138) and rsync's
 * historical "adaptive block size… minimum of 700 and maximum of 16K"
 * (https://lists.samba.org/archive/rsync/2001-November/000595.html). Small chunks bound the
 * retransmit/resume granularity on slow lossy paths (BitTorrent v2 fixed 16 KiB blocks for
 * exactly this: https://blog.libtorrent.org/2020/09/bittorrent-v2/); large chunks amortize
 * per-frame overhead when bandwidth-delay product is high
 * (https://docs.redhat.com/en/documentation/red_hat_enterprise_linux/10/html/network_troubleshooting_and_performance_tuning/tuning-tcp-connections-for-high-throughput).
 *
 * Curve: geometric (log-scale) interpolation between anchors — throughput ≤ 256 KiB/s maps to
 * [MIN_CHUNK_SIZE_BYTES]; ≥ 64 MiB/s maps to [MAX_CHUNK_SIZE_BYTES]; between them size grows
 * exponentially with throughput, rounded down to a 4 KiB multiple. Bounds sanity: 16 KB ≈ 11×
 * typical 1500 B MTU (far above header-amortization floor) yet well below flash erase-block
 * scales; 256 KB keeps worst-case per-chunk buffering trivial on phone RAM.
 *
 * ## Resume seek semantics
 *
 * A resume never re-reads the confirmed prefix if it does not have to. [openChunkStream] asks a
 * [SeekableChunkSource] for the offset of `startIndex` and opens there when the answer is
 * non-null; a source that answers null (pipe, sub-section provider, generated payload) is opened
 * once at byte 0 and its prefix is read **and hashed** ([ChunkStream.primeHashed]), so the digest
 * guard stays live on the fallback (ERROR-1074) and the refusal costs one linear pass, not one
 * probe per hole. A provider that starts answering and then refuses
 * mid-stream is retried per hole, because the next hole may succeed; each refusal then costs one
 * linear skip for that hole.
 *
 * The whole-file digest guard is only live when the stream opened at chunk 0: that digest covers
 * every byte, and a stream that starts at chunk 90 has not seen the first 90 chunks. So a hole
 * skipped past a non-zero start ([ChunkStream.skipTo]) repositions or discards without hashing —
 * legal, because [ChunkStream.validateEnd] then skips the cross-check too. A hole skipped when
 * the stream DID open at zero is read and hashed, because the cross-check is live in that mode and
 * a missing hash would fail it.
 *
 * Honest limitation: a resumed send with no caller-supplied digest still runs the [hashOnly]
 * pre-pass over the whole file, so the saving is on the chunking pass only.
 */
public class Chunker {

    public companion object {

        public const val MIN_CHUNK_SIZE_BYTES: Int = 16 * 1024

        public const val MAX_CHUNK_SIZE_BYTES: Int = 1024 * 1024

        public const val DEFAULT_CHUNK_SIZE_BYTES: Int = 64 * 1024

        /** Sizes snap to this multiple so plans stay page-aligned and diffable. */
        public const val SIZE_GRANULARITY_BYTES: Int = 4 * 1024

        private const val LOW_ANCHOR_BYTES_PER_SEC: Double = 256.0 * 1024 // ~2 Mbit/s

        private const val HIGH_ANCHOR_BYTES_PER_SEC: Double = 64.0 * 1024 * 1024

        /** Clamps an arbitrary requested chunk size into the hard bounds. */
        public fun clamp(requestedChunkSize: Int): Int =
            requestedChunkSize.coerceIn(MIN_CHUNK_SIZE_BYTES, MAX_CHUNK_SIZE_BYTES)

        /** ceil(totalBytes / chunkSize); throws if the chunk count would overflow Int. */
        public fun totalChunks(totalBytes: Long, chunkSize: Int): Int {
            require(totalBytes > 0) { "totalBytes must be > 0, was $totalBytes" }
            require(chunkSize > 0) { "chunkSize must be > 0" }
            // Overflow-safe ceil division: (totalBytes + chunkSize - 1) would wrap for
            // near-Long.MAX_VALUE inputs; subtract-first never overflows.
            val countLong = (totalBytes - 1) / chunkSize + 1
            require(countLong <= Int.MAX_VALUE) {
                "chunk count $countLong overflows Int for totalBytes=$totalBytes chunkSize=$chunkSize"
            }
            return countLong.toInt()
        }

        /**
         * Pure adaptive-size function; see class KDoc for the researched curve.
         * Non-positive/NaN inputs fall back to [MIN_CHUNK_SIZE_BYTES].
         */
        public fun adaptiveSize(recentThroughputBytesPerSec: Double): Int {
            if (recentThroughputBytesPerSec.isNaN() || recentThroughputBytesPerSec <= 0.0) {
                return MIN_CHUNK_SIZE_BYTES
            }
            if (recentThroughputBytesPerSec <= LOW_ANCHOR_BYTES_PER_SEC) return MIN_CHUNK_SIZE_BYTES
            if (recentThroughputBytesPerSec >= HIGH_ANCHOR_BYTES_PER_SEC) return MAX_CHUNK_SIZE_BYTES
            val lowLn = kotlin.math.ln(LOW_ANCHOR_BYTES_PER_SEC)
            val highLn = kotlin.math.ln(HIGH_ANCHOR_BYTES_PER_SEC)
            val fraction = (kotlin.math.ln(recentThroughputBytesPerSec) - lowLn) / (highLn - lowLn)
            val span = MAX_CHUNK_SIZE_BYTES - MIN_CHUNK_SIZE_BYTES
            val raw = MIN_CHUNK_SIZE_BYTES + (span * fraction).toInt()
            val snapped = (raw / SIZE_GRANULARITY_BYTES) * SIZE_GRANULARITY_BYTES
            return snapped.coerceIn(MIN_CHUNK_SIZE_BYTES, MAX_CHUNK_SIZE_BYTES)
        }
    }

    /**
     * Validates metadata against the framing rules and resolves [ChunkPlan]. Throws
     * [IllegalArgumentException] on programmer error (bad size bounds, non-positive totals).
     */
    public fun plan(meta: FileMeta, requestedChunkSize: Int = DEFAULT_CHUNK_SIZE_BYTES): ChunkPlan {
        val chunkSize = clamp(requestedChunkSize)
        val totalChunks = totalChunks(meta.totalBytes, chunkSize)
        return ChunkPlan(
            totalBytes = meta.totalBytes,
            chunkSize = chunkSize,
            totalChunks = totalChunks,
        )
    }

    /** Builds the FILE_START frame once the whole-file digest is known. */
    public fun fileStart(meta: FileMeta, plan: ChunkPlan, fileSha256Hex: String): ChunkFrame.FileStart =
        ChunkFrame.FileStart(
            transferId = meta.transferId,
            fileId = meta.fileId,
            fileName = meta.fileName,
            totalBytes = meta.totalBytes,
            totalChunks = plan.totalChunks,
            chunkSize = plan.chunkSize,
            fileSha256Hex = fileSha256Hex,
        )

    /**
     * Streaming hash-only pre-pass (constant memory). Used when the caller has no pre-computed
     * whole-file digest for `FILE_START`.
     *
     * Closes in an explicit `finally` rather than `use { }` — see the file header: okio 3.4.0's
     * `Closeable` is not a `kotlin.AutoCloseable` in common code. The close is best-effort for the
     * same reason [ChunkStream.close] is: this is a read-only pass, the digest is already computed
     * by then, and a close failure must not mask a read failure.
     */
    public fun hashOnly(source: ChunkSource): String {
        val stream = source.open().buffer()
        val buffer = ChunkBufferPool.acquire(MAX_CHUNK_SIZE_BYTES)
        try {
            val digest = IncrementalSha256()
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                if (n > 0) digest.update(buffer, 0, n)
            }
            return digest.digestHex()
        } finally {
            ChunkBufferPool.release(buffer)
            try {
                stream.close()
            } catch (_: IOException) {
                // Best-effort close.
            }
        }
    }

    /**
     * Opens the lazy chunk-emitting iterator over [source]: one fresh stream, one pass,
     * per-chunk SHA-256 embedded in every frame, running whole-file digest accumulated as
     * chunks are produced.
     *
     * @param expectFileSha256Hex when non-null, exhaustion verifies the streaming digest matches
     * (throws [IllegalStateException] on mismatch — protects against the source changing between
     * the hash pass and the chunk pass, e.g. across a resume).
     * @param startIndex first chunk to emit; [ChunkPlan.totalChunks] opens at EOF.
     * @throws IllegalStateException if the source yields fewer/more bytes than
     * [ChunkPlan.totalBytes], or the cross-check above fails.
     */
    public fun openChunkStream(
        source: ChunkSource,
        meta: FileMeta,
        plan: ChunkPlan,
        expectFileSha256Hex: String? = null,
        startIndex: Int = 0,
    ): ChunkStream {
        // `startIndex` means "the stream is positioned at this chunk". A seekable source opens
        // there; any other source has to be advanced first, or the caller would label frame
        // `startIndex` with chunk 0's bytes (ERROR-893).
        require(startIndex in 0..plan.totalChunks) {
            "startIndex must be in 0..${plan.totalChunks}, was $startIndex"
        }
        val offset = minOf(startIndex.toLong() * plan.chunkSize, plan.totalBytes)
        val seekable = if (startIndex > 0) source as? SeekableChunkSource else null
        // ONE positional attempt per stream, not per hole: a provider that refuses here (null or
        // thrown) is not asked again, so a resume across many holes degrades to the same single
        // linear skip it would have done without the probe.
        val opened = if (seekable != null) {
            runCatching { seekable.openAt(offset) }.getOrNull()
        } else {
            null
        }
        if (opened != null) {
            return ChunkStream(
                stream = opened.buffer(),
                meta = meta,
                plan = plan,
                expectFileSha256Hex = expectFileSha256Hex,
                initialIndex = startIndex,
                initialOffset = offset,
                seekSource = seekable,
            )
        }
        // No positional open (a plain source, a provider that answered null, or one that threw):
        // open at byte 0 and READ AND HASH the confirmed prefix, so the whole-file digest guard
        // stays live (ERROR-1074). The old fallback skipped the prefix unhashed, which turned the
        // guard off on exactly the path where nothing else re-checks the source.
        val chunkStream = ChunkStream(
            stream = source.open().buffer(),
            meta = meta,
            plan = plan,
            expectFileSha256Hex = expectFileSha256Hex,
            initialIndex = 0,
            initialOffset = 0L,
        )
        if (startIndex > 0) {
            try {
                chunkStream.primeHashed(startIndex)
            } catch (failure: Throwable) {
                chunkStream.close()
                throw failure
            }
        }
        return chunkStream
    }
}

/**
 * Lazy pull-based CHUNK iterator (constant memory). Consume fully for a clean finish; always
 * [close] when aborting early (send failure, cancellation) to release the underlying stream.
 *
 * Phase 13B-3e re-typed the constructor parameter from `java.io.InputStream` to [BufferedSource]
 * and the supertype from `java.io.Closeable` to [AutoCloseable] (`kotlin.AutoCloseable`, stable
 * common API since Kotlin 2.0 and an actual typealias for `java.lang.AutoCloseable` on the JVM).
 * The constructor is `internal`, so the parameter change is not an ABI break; the supertype change
 * is, and it is the same one `policy.RandomAccessSinkHandle` took in 13B-2 — `close()` and `use { }`
 * keep working for every consumer in this repo, but a third party who assigned a `ChunkStream` to a
 * `java.io.Closeable` variable is broken. Recorded for Phase 24's release notes.
 */
public class ChunkStream internal constructor(
    stream: BufferedSource,
    private val meta: FileMeta,
    private val plan: ChunkPlan,
    private val expectFileSha256Hex: String?,
    private val initialIndex: Int,
    initialOffset: Long,
    /**
     * Non-null only when the stream opened positionally at a non-zero [initialIndex] AND the
     * provider actually served that request. A provider that refused is dropped here instead of
     * being asked once per hole.
     */
    private val seekSource: SeekableChunkSource? = null,
) : Iterator<ChunkFrame.Chunk>, AutoCloseable {

    private var stream: BufferedSource = stream

    private val fileDigest = IncrementalSha256()

    private var nextIndex = initialIndex
    private var bytesRead = initialOffset
    private var buffered: ChunkFrame.Chunk? = null
    private var closed = false
    private var endValidated = false

    /**
     * Fast-forwards to [targetIndex] without emitting the skipped chunks.
     *
     * Three modes, and the choice between them is forced by the digest guard in [validateEnd]:
     *
     * * **Stream opened at chunk 0** (`initialIndex == 0`). The whole-file digest covers every
     *   byte, so a hole MUST be read into it. Skip by reading-and-hashing: nothing is sent, and
     *   [validateEnd] still sees an intact digest. Repositioning is never legal here — it would
     *   leave bytes out of the digest and fail the cross-check.
     * * **Stream opened past chunk 0 with a working seek** (`initialIndex > 0`, [seekSource]
     *   non-null). The guard is already off ([validateEnd]), so the cheapest correct move is to
     *   reopen at the absolute offset: no bytes touched at all.
     * * **Stream opened past chunk 0 without a seek** (non-seekable, or the provider refused).
     *   Read-and-discard through the linear stream, no hashing — again legal because the guard
     *   is off. This is the O23-02 fallback.
     */
    public fun skipTo(targetIndex: Int) {
        check(!closed) { "ChunkStream already closed" }
        if (targetIndex <= nextIndex) return
        var toSkipBytes = 0L
        while (nextIndex < targetIndex && nextIndex < plan.totalChunks) {
            toSkipBytes += expectedChunkLength(nextIndex)
            nextIndex++
        }
        if (toSkipBytes <= 0L) return
        if (initialIndex == 0) {
            // Guard live: the skip has to reach the digest.
            readAndHash(toSkipBytes)
            return
        }
        val target = bytesRead + toSkipBytes
        val seek = seekSource
        if (seek != null) {
            val repositioned = runCatching { seek.openAt(target) }.getOrNull()
            if (repositioned != null) {
                val previous = stream
                stream = repositioned.buffer()
                try {
                    previous.close()
                } catch (_: IOException) {
                    // Best-effort: the fresh stream is already in place, and a failed close of a
                    // replaced stream must not abort a transfer that is otherwise progressing.
                }
                bytesRead = target
                return
            }
            // The provider refused mid-stream: fall through to the linear skip for THIS hole. A
            // retry may still reposition later, and a repeated refusal costs one call per hole.
        }
        stream.skip(toSkipBytes)
        bytesRead += toSkipBytes
    }

    override fun hasNext(): Boolean {
        check(!closed) { "ChunkStream already closed" }
        fill()
        return buffered != null
    }

    override fun next(): ChunkFrame.Chunk {
        check(!closed) { "ChunkStream already closed" }
        fill()
        val frame = buffered ?: throw NoSuchElementException("chunk stream exhausted")
        buffered = null
        return frame
    }

    /**
     * True when the stream started hashing at byte 0, so [validateEnd] compares the whole-file
     * digest. A caller that skips a confirmed tail must still drain it in that case.
     */
    public val digestGuardLive: Boolean
        get() = initialIndex == 0

    /**
     * Advances a stream opened at byte 0 to [targetIndex], hashing every byte (ERROR-1074). A
     * source that ends early fails with okio's `EOFException`, exactly like the old linear skip did.
     */
    internal fun primeHashed(targetIndex: Int) {
        check(initialIndex == 0 && nextIndex == 0) { "primeHashed only applies to a fresh stream at chunk 0" }
        var remaining = 0L
        var index = 0
        while (index < targetIndex && index < plan.totalChunks) {
            remaining += expectedChunkLength(index)
            index++
        }
        val buffer = ChunkBufferPool.acquire(Chunker.MAX_CHUNK_SIZE_BYTES)
        try {
            while (remaining > 0L) {
                val want = minOf(remaining, buffer.size.toLong()).toInt()
                // `require` throws okio's EOFException on a short source; after it the bytes are
                // buffered, so the read loop below cannot block or come up short.
                stream.require(want.toLong())
                var filled = 0
                while (filled < want) filled += stream.read(buffer, filled, want - filled)
                fileDigest.update(buffer, 0, want)
                bytesRead += want
                remaining -= want
            }
        } finally {
            ChunkBufferPool.release(buffer)
        }
        nextIndex = index
    }

    /** Valid only after full consumption (or asserted via [expectFileSha256Hex]). */
    public val observedFileSha256Hex: String
        get() = if (initialIndex == 0) fileDigest.digestHex() else (expectFileSha256Hex ?: "")

    public val emittedChunks: Int
        get() = nextIndex

    override fun close() {
        if (!closed) {
            closed = true
            try {
                stream.close()
            } catch (_: IOException) {
                // Best-effort close; abort paths must not mask the original failure.
            }
        }
    }

    private fun fill() {
        if (buffered != null || endValidated) return
        if (nextIndex >= plan.totalChunks) {
            validateEnd()
            return
        }
        val expectedLength = expectedChunkLength(nextIndex)
        val data = ChunkBufferPool.acquire(expectedLength)
        readFully(data, expectedLength)
        bytesRead += expectedLength
        fileDigest.update(data, 0, expectedLength)
        val chunkHash = Sha256.digest(data, 0, expectedLength)
        buffered = ChunkFrame.Chunk(
            transferId = meta.transferId,
            fileId = meta.fileId,
            index = nextIndex,
            data = data,
            chunkSha256 = chunkHash,
        )
        nextIndex++
        if (nextIndex == plan.totalChunks) validateEnd()
    }

    private fun expectedChunkLength(index: Int): Int {
        val lastFull = (index + 1).toLong() * plan.chunkSize
        return if (lastFull <= plan.totalBytes) plan.chunkSize
        else (plan.totalBytes - index.toLong() * plan.chunkSize).toInt()
    }

    private fun readFully(target: ByteArray, length: Int) {
        var filled = 0
        while (filled < length) {
            val n = stream.read(target, filled, length - filled)
            if (n < 0) {
                throw IllegalStateException(
                    "source ended after $bytesRead bytes; expected ${plan.totalBytes} " +
                        "(chunk ${nextIndex}/${plan.totalChunks})",
                )
            }
            filled += n
        }
    }

    /**
     * Consumes [length] bytes purely to keep the whole-file digest in step with the stream
     * position (mode 1 of [skipTo]). Nothing is framed, buffered or sent, and the borrowed buffer
     * comes from [ChunkBufferPool] at [Chunker.MAX_CHUNK_SIZE_BYTES] so even a long resume prefix
     * costs one reused array rather than a per-chunk allocation.
     */
    private fun readAndHash(length: Long) {
        if (length <= 0L) return
        val buffer = ChunkBufferPool.acquire(Chunker.MAX_CHUNK_SIZE_BYTES)
        try {
            var remaining = length
            while (remaining > 0L) {
                val want = minOf(remaining, buffer.size.toLong()).toInt()
                readFully(buffer, want)
                fileDigest.update(buffer, 0, want)
                bytesRead += want
                remaining -= want
            }
        } finally {
            ChunkBufferPool.release(buffer)
        }
    }

    private fun validateEnd() {
        if (endValidated) return
        // `BufferedSource.exhausted()` replaces the old single-byte `InputStream.read()` EOF probe:
        // it reads at most one byte into the buffer and reports whether anything is there, so the
        // check is the same one, without consuming a byte we would then have to describe.
        val extraByte = !stream.exhausted()
        check(bytesRead == plan.totalBytes && !extraByte) {
            "source length mismatch: read=$bytesRead expected=${plan.totalBytes} extraByte=$extraByte"
        }
        val observed = fileDigest.digestHex()
        if (expectFileSha256Hex != null && initialIndex == 0 &&
            !Sha256.hexEqualsConstantTime(observed, Sha256.normalizeHex(expectFileSha256Hex))
        ) {
            throw IllegalStateException(
                "whole-file digest changed between passes (resume/source-identity guard)",
            )
        }
        endValidated = true
    }
}
