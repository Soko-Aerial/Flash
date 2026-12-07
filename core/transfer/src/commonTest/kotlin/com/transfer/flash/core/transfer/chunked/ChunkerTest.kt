package com.transfer.flash.core.transfer.chunked

import okio.Buffer
import okio.EOFException
import okio.ForwardingSource
import okio.IOException
import okio.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Moved to `commonTest` in Phase 13B-3e together with `Chunker.kt` itself. Three conversions beyond
 * the mechanical import swap:
 *  * JUnit's `assertThrows` with a `::class.java` literal became `assertFailsWith<X> { }`, since
 *    `::class.java` is JVM-only.
 *  * `assertTrue(message, condition)` → `assertTrue(condition, message)` — `kotlin.test` puts the
 *    message LAST where `org.junit.Assert` puts it first.
 *  * the redundant `import java.util.NoSuchElementException` is gone; the name resolves to
 *    `kotlin.NoSuchElementException`, which is what `ChunkStream.next()` now throws in common code.
 *
 * The `.use { }` blocks needed no change and are the reason [ChunkStream]'s supertype had to become
 * `kotlin.AutoCloseable` rather than being dropped: `kotlin.io.use` is `java.io.Closeable`-only.
 */
class ChunkerTest {

    private val chunker = Chunker()

    /** 16 KiB keeps every fixture small while exercising more than one chunk. */
    private val chunkSize = 16_384

    @Test
    fun `plan computes totalChunks and clamps requested size`() {
        val meta = meta(100_000)
        val plan = chunker.plan(meta, 16_384)
        assertEquals(16_384, plan.chunkSize)
        assertEquals(7, plan.totalChunks) // 6 full + 1_696-byte remainder

        val clamped = chunker.plan(meta, 1) // below min -> min
        assertEquals(Chunker.MIN_CHUNK_SIZE_BYTES, clamped.chunkSize)
        val capped = chunker.plan(meta, Int.MAX_VALUE) // above max -> max
        assertEquals(Chunker.MAX_CHUNK_SIZE_BYTES, capped.chunkSize)
    }

    @Test
    fun `exact multiple yields full-size last chunk`() {
        val bytes = ByteArray(3 * 16_384) { (it % 253).toByte() }
        val frames = collectFrames(bytes, 16_384)
        assertEquals(3, frames.size)
        assertTrue(frames.all { it.data.size == 16_384 })
    }

    @Test
    fun `partial last chunk carries only the remainder`() {
        val bytes = ByteArray(2 * 16_384 + 999) { (it % 199).toByte() }
        val frames = collectFrames(bytes, 16_384)
        assertEquals(3, frames.size)
        assertEquals(16_384, frames[0].data.size)
        assertEquals(16_384, frames[1].data.size)
        assertEquals(999, frames[2].data.size)
        assertTrue(frames[2].data.contentEquals(bytes.copyOfRange(2 * 16_384, bytes.size)))
    }

    @Test
    fun `per-chunk hashes match data and indexes ascend from zero`() {
        val bytes = ByteArray(50_000) { (it * 31).toByte() }
        val frames = collectFrames(bytes, 16_384)
        assertEquals(listOf(0, 1, 2, 3), frames.map { it.index })
        frames.forEach { f ->
            assertTrue(
                Sha256.rawEqualsConstantTime(Sha256.digest(f.data), f.chunkSha256),
            )
        }
    }

    @Test
    fun `hashOnly matches one-shot digest and expect-hash guard accepts matching pass`() {
        val bytes = ByteArray(123_457) { (it % 241).toByte() }
        val source = sourceOf(bytes)
        val hex = chunker.hashOnly(source)
        assertEquals(Sha256.digestHex(bytes), hex)

        val meta = meta(bytes.size.toLong())
        val plan = chunker.plan(meta, 16_384)
        chunker.openChunkStream(source, meta, plan, expectFileSha256Hex = hex).use { stream ->
            while (stream.hasNext()) stream.next()
        }
    }

    @Test
    fun `expect-hash guard rejects sources that changed between passes`() {
        val bytes = ByteArray(40_000) { it.toByte() }
        val meta = meta(bytes.size.toLong())
        val plan = chunker.plan(meta, 16_384)
        val stream = chunker.openChunkStream(
            sourceOf(bytes),
            meta,
            plan,
            expectFileSha256Hex = Sha256.digestHex("different".encodeToByteArray()),
        )
        assertFailsWith<IllegalStateException> {
            while (stream.hasNext()) stream.next()
        }
        stream.close()
    }

    @Test
    fun `short source is rejected instead of silently truncating`() {
        val declared = 100_000L
        val actual = ByteArray(10_000)
        val meta = meta(declared)
        val plan = chunker.plan(meta, 16_384)
        val stream = chunker.openChunkStream(sourceOf(actual), meta, plan)
        assertFailsWith<IllegalStateException> {
            while (stream.hasNext()) stream.next()
        }
        stream.close()
    }

    @Test
    fun `exhausted iterator throws NoSuchElementException on extra next`() {
        val bytes = ByteArray(16_384)
        val meta = meta(bytes.size.toLong())
        val plan = chunker.plan(meta, 16_384)
        chunker.openChunkStream(sourceOf(bytes), meta, plan).use { stream ->
            assertTrue(stream.hasNext())
            stream.next()
            assertTrue(!stream.hasNext())
            assertFailsWith<NoSuchElementException> { stream.next() }
        }
    }

    @Test
    fun `adaptiveSize respects bounds anchors monotonicity and granularity`() {
        assertEquals(Chunker.MIN_CHUNK_SIZE_BYTES, Chunker.adaptiveSize(-5.0))
        assertEquals(Chunker.MIN_CHUNK_SIZE_BYTES, Chunker.adaptiveSize(Double.NaN))
        assertEquals(Chunker.MIN_CHUNK_SIZE_BYTES, Chunker.adaptiveSize(0.0))
        assertEquals(Chunker.MIN_CHUNK_SIZE_BYTES, Chunker.adaptiveSize(256.0 * 1024))
        assertEquals(Chunker.MAX_CHUNK_SIZE_BYTES, Chunker.adaptiveSize(64.0 * 1024 * 1024))
        assertEquals(Chunker.MAX_CHUNK_SIZE_BYTES, Chunker.adaptiveSize(1024.0 * 1024 * 1024))

        var previous = -1
        var throughput = 1.0
        while (throughput <= 512.0 * 1024 * 1024) {
            val size = Chunker.adaptiveSize(throughput)
            assertTrue(size in Chunker.MIN_CHUNK_SIZE_BYTES..Chunker.MAX_CHUNK_SIZE_BYTES)
            assertEquals(0, size % Chunker.SIZE_GRANULARITY_BYTES)
            assertTrue(size >= previous, "non-monotonic at $throughput")
            previous = size
            throughput *= 1.5
        }
    }

    @Test
    fun `totalChunks math and overflow guard`() {
        assertEquals(1, Chunker.totalChunks(1, 16_384))
        assertEquals(1, Chunker.totalChunks(16_384, 16_384))
        assertEquals(2, Chunker.totalChunks(16_385, 16_384))
        assertFailsWith<IllegalArgumentException> { Chunker.totalChunks(0, 16_384) }
        assertFailsWith<IllegalArgumentException> {
            Chunker.totalChunks(Long.MAX_VALUE, Chunker.MIN_CHUNK_SIZE_BYTES)
        }
    }

    // ---- ADR-252: positional resume ------------------------------------------------------------

    @Test
    fun `a chunk stream opened at EOF uses the exact partial tail length`() {
        val data = ByteArray(2 * chunkSize + 7)
        val source = CountingSeekableSource(data)
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)

        chunker.openChunkStream(source, meta, plan, startIndex = plan.totalChunks).use { stream ->
            assertTrue(!stream.hasNext())
        }
        assertEquals(listOf(data.size.toLong()), source.openedOffsets)
    }

    @Test
    fun `out of range start indexes are rejected before opening a chunk stream`() {
        val meta = meta(chunkSize.toLong())
        val plan = chunker.plan(meta, chunkSize)
        val source = ChunkSource { error("an invalid start index must not open the source") }

        for (index in listOf(-1, plan.totalChunks + 1)) {
            assertFailsWith<IllegalArgumentException> {
                chunker.openChunkStream(source, meta, plan, startIndex = index)
            }
        }
    }

    @Test
    fun `a failed initial linear skip closes the source and preserves the EOF failure`() {
        val meta = meta(2L * chunkSize)
        val plan = chunker.plan(meta, chunkSize)
        var closeCount = 0
        val shortSource = object : SeekableChunkSource {
            override fun openAt(byteOffset: Long): Source? = null

            override fun open(): Source = object : ForwardingSource(Buffer().writeByte(0)) {
                override fun close() {
                    closeCount++
                    throw IOException("failed to close")
                }
            }
        }

        assertFailsWith<EOFException> {
            chunker.openChunkStream(shortSource, meta, plan, startIndex = 1)
        }
        assertEquals(1, closeCount)
    }

    @Test
    fun `skipTo repositions a seekable stream and reads no prefix bytes`() {
        val data = ByteArray(6 * chunkSize) { (it % 251).toByte() }
        val source = CountingSeekableSource(data)
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)

        // Opened at chunk 1 (one chunk already confirmed), then jump over chunk 2.
        chunker.openChunkStream(source, meta, plan, startIndex = 1).use { stream ->
            stream.skipTo(3)
            assertEquals(listOf(chunkSize.toLong(), 3L * chunkSize), source.openedOffsets)
            assertEquals(0L, source.bytesServed, "a repositioned resume must not read the skipped range")
            assertEquals(3, stream.next().index)
        }
    }

    @Test
    fun `skipTo reads and hashes when the stream opened at chunk zero`() {
        // A non-contiguous done set (first missing chunk is 0) leaves the digest guard live, so the
        // hole has to reach the digest even though it is never sent.
        val data = ByteArray(5 * chunkSize) { (it % 233).toByte() }
        val source = CountingSeekableSource(data)
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)
        val wholeFile = Sha256.digestHex(data)

        chunker.openChunkStream(
            source,
            meta,
            plan,
            expectFileSha256Hex = wholeFile,
            startIndex = 0,
        ).use { stream ->
            assertEquals(0, stream.next().index)
            stream.skipTo(2)
            assertEquals(2, stream.next().index)
            while (stream.hasNext()) {
                val frame = stream.next()
                expectChunkMatches(frame, data)
            }
            // validateEnd has run by now: without the read-and-hash above it throws
            // "whole-file digest changed between passes", so reaching this line is the proof.
            // The observed digest itself cannot be re-read here: IncrementalSha256 keeps
            // MessageDigest's finish-and-reset semantics, and validateEnd already consumed it.
        }
        assertTrue(source.openedOffsets.isEmpty(), "chunk 0 never repositions")
    }

    @Test
    fun `skipTo falls back to a linear skip when openAt returns null`() {
        val data = ByteArray(6 * chunkSize) { (it % 199).toByte() }
        val source = CountingSeekableSource(data, refuseSeek = true)
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)

        chunker.openChunkStream(source, meta, plan, startIndex = 1).use { stream ->
            stream.skipTo(4)
            val frame = stream.next()
            assertEquals(4, frame.index)
            expectChunkMatches(frame, data)
        }
        // One refusal at open time is enough: the stream does not ask again for the hole.
        assertEquals(1, source.openAtCalls)
    }

    @Test
    fun `a refused seek keeps the whole-file digest guard live over the prefix`() {
        // ERROR-1074: the fallback used to skip the confirmed prefix unhashed, so a source whose
        // prefix changed after the hash pass was sent as if nothing had happened.
        val original = ByteArray(4 * chunkSize) { (it % 211).toByte() }
        val digestOfOriginal = Sha256.digestHex(original)
        val changedPrefix = original.copyOf().also { it[3] = (it[3] + 1).toByte() }
        val source = CountingSeekableSource(changedPrefix, refuseSeek = true)
        val meta = meta(original.size.toLong())
        val plan = chunker.plan(meta, chunkSize)

        val stream = chunker.openChunkStream(source, meta, plan, expectFileSha256Hex = digestOfOriginal, startIndex = 2)
        assertTrue(stream.digestGuardLive, "the fallback must hash from byte 0")
        val failure = assertFailsWith<IllegalStateException> {
            stream.use { while (it.hasNext()) ChunkBufferPool.release(it.next().data) }
        }
        assertTrue(failure.message.orEmpty().contains("whole-file digest changed"))
        assertEquals(1, source.openAtCalls)
    }

    @Test
    fun `a refused seek with an unchanged source still labels and completes correctly`() {
        val data = ByteArray(4 * chunkSize + 9) { (it % 223).toByte() }
        val source = CountingSeekableSource(data, refuseSeek = true)
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)

        chunker.openChunkStream(source, meta, plan, expectFileSha256Hex = Sha256.digestHex(data), startIndex = 2).use { stream ->
            val indexes = mutableListOf<Int>()
            while (stream.hasNext()) {
                val frame = stream.next()
                expectChunkMatches(frame, data)
                indexes += frame.index
            }
            assertEquals(listOf(2, 3, 4), indexes)
        }
    }

    @Test
    fun `a positional open turns the digest guard off`() {
        val data = ByteArray(3 * chunkSize) { (it % 227).toByte() }
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)
        chunker.openChunkStream(CountingSeekableSource(data), meta, plan, startIndex = 1).use { stream ->
            assertFalse(stream.digestGuardLive)
        }
    }

    @Test
    fun `skipTo falls back when openAt throws`() {
        val data = ByteArray(5 * chunkSize) { (it % 197).toByte() }
        val source = CountingSeekableSource(data, failSeek = true)
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)

        chunker.openChunkStream(source, meta, plan, startIndex = 2).use { stream ->
            stream.skipTo(3)
            val frame = stream.next()
            assertEquals(3, frame.index)
            expectChunkMatches(frame, data)
        }
    }

    @Test
    fun `skipTo is a no-op at or behind the current chunk`() {
        val data = ByteArray(3 * chunkSize) { (it % 191).toByte() }
        val source = CountingSeekableSource(data)
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)

        chunker.openChunkStream(source, meta, plan).use { stream ->
            stream.skipTo(0)
            stream.skipTo(-1)
            assertEquals(0L, source.bytesServed, "a no-op skip must not read anything")
            val frame = stream.next()
            assertEquals(0, frame.index)
            expectChunkMatches(frame, data)
        }
    }

    @Test
    fun `openChunkStream labels the first emitted chunk with startIndex and its own payload`() {
        val data = ByteArray(6 * chunkSize) { (it % 181).toByte() }
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)

        chunker.openChunkStream(CountingSeekableSource(data), meta, plan, startIndex = 2).use { stream ->
            val frame = stream.next()
            assertEquals(2, frame.index)
            expectChunkMatches(frame, data)
        }
    }

    private fun expectChunkMatches(frame: ChunkFrame.Chunk, data: ByteArray) {
        val start = frame.index * chunkSize
        val end = minOf(start + chunkSize, data.size)
        assertTrue(
            data.copyOfRange(start, end).contentEquals(frame.data),
            "chunk ${frame.index} carries the wrong payload range",
        )
        assertTrue(
            Sha256.rawEqualsConstantTime(Sha256.digest(frame.data), frame.chunkSha256),
            "chunk ${frame.index} hash does not match its data",
        )
    }

    /**
     * Counts positional opens and bytes served so a test can tell a seek from a read-and-discard.
     * [refuseSeek] models a pipe/sub-section provider (null), [failSeek] a provider that throws.
     */
    private class CountingSeekableSource(
        private val data: ByteArray,
        private val refuseSeek: Boolean = false,
        private val failSeek: Boolean = false,
    ) : SeekableChunkSource {

        val openedOffsets = mutableListOf<Long>()
        var bytesServed = 0L
        var openAtCalls = 0
            private set

        override fun open(): Source = counting(Buffer().write(data))

        override fun openAt(byteOffset: Long): Source? {
            openAtCalls++
            if (failSeek) throw IOException("provider cannot seek")
            if (refuseSeek) return null
            openedOffsets.add(byteOffset)
            // A nested class cannot see the outer class's member extension, so the buffer is built
            // explicitly here instead of through `ByteArray.toBuffer()`.
            return counting(Buffer().write(data).also { it.skip(minOf(byteOffset, data.size.toLong())) })
        }

        private fun counting(delegate: Source): Source =
            object : ForwardingSource(delegate) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val n = super.read(sink, byteCount)
                    if (n > 0) bytesServed += n
                    return n
                }
            }
    }

    private fun meta(totalBytes: Long) = FileMeta("t", "f", "file.bin", totalBytes)

    private fun sourceOf(bytes: ByteArray) = ChunkSource { Buffer().write(bytes) }

    private fun collectFrames(data: ByteArray, chunkSize: Int): List<ChunkFrame.Chunk> {
        val meta = meta(data.size.toLong())
        val plan = chunker.plan(meta, chunkSize)
        chunker.openChunkStream(sourceOf(data), meta, plan).use { stream ->
            return generateSequence { if (stream.hasNext()) stream.next() else null }.toList()
        }
    }
}
