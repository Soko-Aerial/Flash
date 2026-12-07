package com.transfer.flash.core.transfer.chunked

import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Deterministic round-trip: SendPipeline -> in-memory wire -> ReceivePipeline -> ACK/COMPLETE
 * back-channel. The send lambdas never truly suspend, so `runTest`'s virtual clock is never
 * advanced here — it is used only because a common test cannot call `runBlocking`.
 *
 * Moved to `commonTest` in Phase 13B-3e; before that the header said "JVM round-trip", which is now
 * the point of the move: the same assertions run on Android and on the desktop JVM. An unused
 * `org.junit.Ignore` import was dropped rather than translated to `kotlin.test.Ignore` — nothing in
 * this file was ever annotated with it.
 */
class PipelineEndToEndTest {

    private val chunkSize = 16_384

    /** 37 chunks: 36 full + 10_176-byte tail; exercises one full 32-ACK batch + completion tail. */
    private val totalBytes = 600_000L

    private val payload = ByteArray(totalBytes.toInt()) { ((it * 31) + (it ushr 5)).toByte() }

    private fun source() = ChunkSource { Buffer().write(payload) }

    private fun meta(transferId: String = "e2e") =
        FileMeta(transferId, "file-1", "holiday photos.zip", totalBytes)

    /** Assembles received chunk parts back into a byte array. */
    private class Assembler(totalChunks: Int) : ChunkSink {
        val parts = arrayOfNulls<ByteArray>(totalChunks)
        var writes = 0

        override fun write(index: Int, data: ByteArray) {
            parts[index] = data.copyOf()
            writes++
        }

        fun assembled(): ByteArray {
            val flat = ByteArray(parts.sumOf { it!!.size })
            var offset = 0
            for (part in parts) {
                part!!.copyInto(flat, offset)
                offset += part.size
            }
            return flat
        }

        fun matches(expected: ByteArray): Boolean =
            assembled().let { it.size == expected.size && Sha256.hexEqualsConstantTime(Sha256.digestHex(it), Sha256.digestHex(expected)) }
    }

    @Test
    fun `happy path - sender to receiver over in-memory wire verifies complete`() = runTest {
        val chunker = Chunker()
        val plan = chunker.plan(meta(), chunkSize)

        val wire = ArrayDeque<ByteArray>()
        val sender = SendPipeline(chunker) { frameBytes ->
            wire.addLast(frameBytes)
            true
        }

        val assembler = Assembler(plan.totalChunks)
        val receiver = ReceivePipeline(assembler)

        val sendResult = sender.send(meta(), source(), requestedChunkSize = chunkSize)
        assertTrue(sendResult is SendResult.Completed)

        // Drain the wire through the receiver; route its feedback frames back to the sender.
        var ackBatches = 0
        var completedFrame: ChunkFrame.Complete? = null
        while (wire.isNotEmpty()) {
            val events = receiver.onFrame(wire.removeFirst())
            for (event in events) {
                when (event) {
                    is ReceiveEvent.SessionStarted -> Unit
                    is ReceiveEvent.AckBatchReady -> {
                        ackBatches++
                        assertTrue(sender.onFrame(ChunkFrame.serialize(event.frame)))
                    }

                    is ReceiveEvent.Completed -> {
                        completedFrame = event.frame
                        assertTrue(sender.onFrame(ChunkFrame.serialize(event.frame)))
                    }

                    is ReceiveEvent.Rejected -> throw AssertionError("unexpected $event")
                }
            }
        }

        assertTrue(assembler.matches(payload))
        assertEquals(plan.totalChunks, assembler.writes)
        assertNotNull(completedFrame)
        assertTrue(completedFrame!!.verified)
        assertEquals(true, sender.receiverVerified)
        assertTrue((sendResult as SendResult.Completed).fileSha256Hex.isNotEmpty())
        assertTrue(sender.pendingConfirmation!!.isEmpty())
        assertTrue(ackBatches >= 1, "expected at least one batched ACK")
    }

    @Test
    fun `resume mid-file - kill after k chunks then finish from receiver done-set`() = runTest {
        val chunker = Chunker()
        val meta = meta("resume-case")
        val plan = chunker.plan(meta, chunkSize)
        val killAfterChunks = 12

        val assembler = Assembler(plan.totalChunks)
        var chunkSends = 0
        val firstReceiver = ReceivePipeline(assembler)
        val killingSend: suspend (ByteArray) -> Boolean = { frameBytes ->
            val parsed = ChunkFrame.parse(frameBytes)
            if (chunkSends >= killAfterChunks && parsed !is ChunkFrame.FileStart) {
                false
            } else {
                if (parsed !is ChunkFrame.FileStart) chunkSends++
                firstReceiver.onFrame(frameBytes)
                true
            }
        }
        val killedSender = SendPipeline(chunker, killingSend)

        val aborted = killedSender.send(meta, source(), requestedChunkSize = chunkSize)
        assertTrue(aborted is SendResult.Aborted)
        assertEquals(killAfterChunks, (aborted as SendResult.Aborted).chunksSentBeforeFailure)
        assertEquals(killAfterChunks, assembler.writes)

        val doneIndexes = firstReceiver.doneIndexes(meta.transferId)!!
        assertEquals(killAfterChunks, doneIndexes.size)

        // Fresh pipeline reconciles against the receiver's persisted done-set and finishes.
        val wire2 = ArrayDeque<ByteArray>()
        val resumedSender = SendPipeline(chunker) { frameBytes ->
            wire2.addLast(frameBytes)
            true
        }
        val resumed = resumedSender.send(
            meta,
            source(),
            requestedChunkSize = chunkSize,
            fileSha256Hex = Sha256.digestHex(payload),
            doneIndexes = doneIndexes,
        )
        val resumedCompleted = resumed as SendResult.Completed
        assertEquals(killAfterChunks, resumedCompleted.chunksSkippedResume)
        assertEquals(plan.totalChunks - killAfterChunks, resumedCompleted.chunksSent)

        var completedFrame: ChunkFrame.Complete? = null
        while (wire2.isNotEmpty()) {
            for (event in firstReceiver.onFrame(wire2.removeFirst())) {
                when (event) {
                    is ReceiveEvent.SessionStarted -> Unit
                    is ReceiveEvent.AckBatchReady ->
                        assertTrue(resumedSender.onFrame(ChunkFrame.serialize(event.frame)))

                    is ReceiveEvent.Completed -> {
                        completedFrame = event.frame
                        assertTrue(resumedSender.onFrame(ChunkFrame.serialize(event.frame)))
                    }

                    is ReceiveEvent.Rejected -> throw AssertionError("unexpected $event")
                }
            }
        }

        // Chunks are disjoint across attempts, so the shared sink sees each index exactly once.
        assertEquals(plan.totalChunks, assembler.writes)
        assertTrue(assembler.matches(payload))
        assertNotNull(completedFrame)
        assertTrue(completedFrame!!.verified)
        assertEquals(true, resumedSender.receiverVerified)
        // ACKs drain after send() exits, so full confirmation is not yet visible in the result.
        assertFalse(resumedCompleted.fullyConfirmedByReceiver)
    }

    @Test
    fun `resume mid-file - interrupt at 90 percent with seekable source skips prefix and verifies whole file`() = runTest {
        val chunker = Chunker()
        // 100 chunks of 16 KB = 1,638,400 bytes
        val testBytes = 100L * chunkSize
        val testPayload = ByteArray(testBytes.toInt()) { ((it * 37) xor (it ushr 3)).toByte() }
        val meta = FileMeta("resume-90pct", "file-90pct", "video-sample.mp4", testBytes)
        val plan = chunker.plan(meta, chunkSize)
        assertEquals(100, plan.totalChunks)

        val killAfterChunks = 90 // 90% interruption

        val assembler = Assembler(plan.totalChunks)
        var chunkSends = 0
        val receiver = ReceivePipeline(assembler)
        val killingSend: suspend (ByteArray) -> Boolean = { frameBytes ->
            val parsed = ChunkFrame.parse(frameBytes)
            if (chunkSends >= killAfterChunks && parsed !is ChunkFrame.FileStart) {
                false
            } else {
                if (parsed !is ChunkFrame.FileStart) chunkSends++
                receiver.onFrame(frameBytes)
                true
            }
        }
        val killedSender = SendPipeline(chunker, killingSend)

        class TestSeekableSource(val data: ByteArray) : SeekableChunkSource {
            var openAtCount = 0
            val openedOffsets = mutableListOf<Long>()
            override fun openAt(byteOffset: Long): Source {
                openAtCount++
                openedOffsets.add(byteOffset)
                val buf = Buffer()
                val off = byteOffset.toInt().coerceIn(0, data.size)
                buf.write(data, off, data.size - off)
                return buf
            }
            override fun open(): Source = openAt(0L)
        }

        val initialSource = TestSeekableSource(testPayload)
        val aborted = killedSender.send(meta, initialSource, requestedChunkSize = chunkSize)
        assertTrue(aborted is SendResult.Aborted)
        assertEquals(90, (aborted as SendResult.Aborted).chunksSentBeforeFailure)
        assertEquals(90, assembler.writes)

        val doneIndexes = receiver.doneIndexes(meta.transferId)!!
        assertEquals(90, doneIndexes.size)

        // Resumed sender with SeekableChunkSource
        val wire2 = ArrayDeque<ByteArray>()
        val resumedSender = SendPipeline(chunker) { frameBytes ->
            wire2.addLast(frameBytes)
            true
        }

        val resumeSource = TestSeekableSource(testPayload)
        val wholeFileHash = Sha256.digestHex(testPayload)
        val resumed = resumedSender.send(
            meta,
            resumeSource,
            requestedChunkSize = chunkSize,
            fileSha256Hex = wholeFileHash,
            doneIndexes = doneIndexes,
        )

        val resumedCompleted = resumed as SendResult.Completed
        assertEquals(90, resumedCompleted.chunksSkippedResume)
        assertEquals(10, resumedCompleted.chunksSent)

        // O23-02 verification: Check that resumeSource opened at startIndex (chunk 90 * 16384)
        val expectedSeekOffset = 90L * chunkSize
        assertTrue(resumeSource.openedOffsets.contains(expectedSeekOffset), "Resume source must seek directly to chunk 90 offset ($expectedSeekOffset), opened: ${resumeSource.openedOffsets}")

        var completedFrame: ChunkFrame.Complete? = null
        while (wire2.isNotEmpty()) {
            for (event in receiver.onFrame(wire2.removeFirst())) {
                when (event) {
                    is ReceiveEvent.SessionStarted -> Unit
                    is ReceiveEvent.AckBatchReady ->
                        assertTrue(resumedSender.onFrame(ChunkFrame.serialize(event.frame)))
                    is ReceiveEvent.Completed -> {
                        completedFrame = event.frame
                        assertTrue(resumedSender.onFrame(ChunkFrame.serialize(event.frame)))
                    }
                    is ReceiveEvent.Rejected -> throw AssertionError("unexpected $event")
                }
            }
        }

        assertEquals(100, assembler.writes)
        assertTrue(assembler.matches(testPayload))
        assertNotNull(completedFrame)
        assertTrue(completedFrame!!.verified)
        assertEquals(true, resumedSender.receiverVerified)
    }

    // ---- ADR-252: the resumed send must not read the prefix it is skipping ---------------------

    @Test
    fun `resume mid-file with a counting seekable source reads zero prefix bytes`() = runTest {
        val chunker = Chunker()
        val meta = meta("seek-count")
        val plan = chunker.plan(meta, chunkSize)
        val donePrefix = (0 until 10).toList()
        val source = CountingSeekableSource(payload)

        val result = SendPipeline(chunker) { true }.send(
            meta = meta,
            source = source,
            requestedChunkSize = chunkSize,
            fileSha256Hex = Sha256.digestHex(payload),
            doneIndexes = donePrefix,
        )

        val completed = result as SendResult.Completed
        assertEquals(plan.totalChunks - donePrefix.size, completed.chunksSent)
        assertEquals(10L * chunkSize, source.openedOffsets.first())
        assertEquals(
            totalBytes - 10L * chunkSize,
            source.bytesServed,
            "a positioned resume must read only the missing range",
        )
    }

    @Test
    fun `resume via a seekable source emits chunk hashes identical to a non-seekable resume`() = runTest {
        val chunker = Chunker()
        val meta = meta("seek-hashes")
        val donePrefix = (0 until 10).toList()
        val digest = Sha256.digestHex(payload)

        val seekFrames = mutableListOf<ChunkFrame>()
        SendPipeline(chunker) { bytes -> seekFrames.add(ChunkFrame.parse(bytes)!!); true }.send(
            meta = meta,
            source = CountingSeekableSource(payload),
            requestedChunkSize = chunkSize,
            fileSha256Hex = digest,
            doneIndexes = donePrefix,
        )

        val linearFrames = mutableListOf<ChunkFrame>()
        SendPipeline(chunker) { bytes -> linearFrames.add(ChunkFrame.parse(bytes)!!); true }.send(
            meta = meta,
            source = source(),
            requestedChunkSize = chunkSize,
            fileSha256Hex = digest,
            doneIndexes = donePrefix,
        )

        assertEquals(chunkHashes(linearFrames), chunkHashes(seekFrames))
    }

    @Test
    fun `resume with a non-contiguous done set through SendPipeline verifies the whole file from chunk zero`() = runTest {
        val chunker = Chunker()
        val meta = meta("non-contiguous")
        val plan = chunker.plan(meta, chunkSize)
        val holes = listOf(1, 3, 7)

        // Chunk 0 is missing, so the stream opens at 0 and the whole-file digest guard is live:
        // the skipped holes must be read and hashed or validateEnd throws.
        val result = SendPipeline(chunker) { true }.send(
            meta = meta,
            source = source(),
            requestedChunkSize = chunkSize,
            fileSha256Hex = Sha256.digestHex(payload),
            doneIndexes = holes,
        )

        val completed = result as SendResult.Completed
        assertEquals(holes.size, completed.chunksSkippedResume)
        assertEquals(plan.totalChunks - holes.size, completed.chunksSent)
    }

    @Test
    fun `openAt returning null never changes the resumed bytes`() = runTest {
        val chunker = Chunker()
        val meta = meta("seek-refused")
        val donePrefix = (0 until 10).toList()
        val digest = Sha256.digestHex(payload)

        val refusedFrames = mutableListOf<ChunkFrame>()
        SendPipeline(chunker) { bytes -> refusedFrames.add(ChunkFrame.parse(bytes)!!); true }.send(
            meta = meta,
            source = CountingSeekableSource(payload, refuseSeek = true),
            requestedChunkSize = chunkSize,
            fileSha256Hex = digest,
            doneIndexes = donePrefix,
        )

        val plainFrames = mutableListOf<ChunkFrame>()
        SendPipeline(chunker) { bytes -> plainFrames.add(ChunkFrame.parse(bytes)!!); true }.send(
            meta = meta,
            source = source(),
            requestedChunkSize = chunkSize,
            fileSha256Hex = digest,
            doneIndexes = donePrefix,
        )

        assertEquals(chunkHashes(plainFrames), chunkHashes(refusedFrames))
    }

    /** index -> hex chunk hash, over the CHUNK frames only (FILE_START carries no chunk hash). */
    private fun chunkHashes(frames: List<ChunkFrame>): Map<Int, String> =
        frames.filterIsInstance<ChunkFrame.Chunk>()
            .associate { it.index to it.chunkSha256.joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') } }

    /**
     * Counts positional opens and bytes served so a test can tell a seek from a read-and-discard.
     * [refuseSeek] models a pipe or sub-section provider, which answers null.
     */
    private class CountingSeekableSource(
        private val data: ByteArray,
        private val refuseSeek: Boolean = false,
    ) : SeekableChunkSource {

        val openedOffsets = mutableListOf<Long>()
        var bytesServed = 0L

        override fun open(): Source = counting(0L)

        override fun openAt(byteOffset: Long): Source? {
            if (refuseSeek) return null
            openedOffsets.add(byteOffset)
            return counting(byteOffset)
        }

        private fun counting(offset: Long): Source =
            object : ForwardingSource(
                Buffer().write(data).also { it.skip(minOf(offset, data.size.toLong())) },
            ) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val n = super.read(sink, byteCount)
                    if (n > 0) bytesServed += n
                    return n
                }
            }
    }
}
