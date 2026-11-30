package com.transfer.flash.core.transfer.chunked

import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Moved to `commonTest` in Phase 13B-3e with `SendPipeline.kt`, which was the one production file in
 * this batch that needed no editing at all — it had no `java.*` import and no lock; it was pinned
 * only by `Chunker`/`ChunkStream`.
 *
 * `runBlocking` → `runTest`: `kotlinx.coroutines.runBlocking` is JVM/native-only, and `runTest` is
 * the common replacement. It was already available with no build-file change — 13B-1 added
 * `kotlinx-coroutines-test` to this module's `commonTest` dependencies. The expression-body form
 * (`fun x() = runTest { … }`) is required rather than incidental: a common coroutine test must
 * return `TestResult`, which is `Unit` on JVM but not on every target.
 */
class SendPipelineTest {

    private val chunkSize = 16_384
    private val totalBytes = 10L * chunkSize
    private val meta = FileMeta("t-send", "f-send", "archive.zip", totalBytes)
    private val payload = ByteArray(totalBytes.toInt()) { (it % 13).toByte() }
    private val fileHash = Sha256.digestHex(payload)

    private fun source() = ChunkSource { Buffer().write(payload) }

    @Test
    fun `abort before FILE_START surfaces zero progress`() = runTest {
        val pipeline = SendPipeline(Chunker()) { false }
        val result = pipeline.send(meta, source(), requestedChunkSize = chunkSize, fileSha256Hex = fileHash)
        val aborted = result as SendResult.Aborted
        assertEquals(-1, aborted.failedIndex)
        assertEquals(0, aborted.chunksSentBeforeFailure)
    }

    @Test
    fun `abort mid-file records failed index and sent count`() = runTest {
        var chunksSent = 0
        val failingSend: suspend (ByteArray) -> Boolean = { bytes ->
            if (ChunkFrame.parse(bytes) is ChunkFrame.FileStart) {
                true
            } else if (chunksSent >= 4) {
                false
            } else {
                chunksSent++
                true
            }
        }
        val pipeline = SendPipeline(Chunker(), failingSend)
        val result = pipeline.send(meta, source(), requestedChunkSize = chunkSize, fileSha256Hex = fileHash)
        val aborted = result as SendResult.Aborted
        assertEquals(4, chunksSent)
        assertEquals(4, aborted.chunksSentBeforeFailure)
        assertEquals(4, aborted.failedIndex)
        assertEquals(listOf(0, 1, 2, 3), pipeline.sentSnapshot)
    }

    @Test
    fun `resumeFrom skips done chunks - read and hashed but never sent`() = runTest {
        val outbound = ArrayDeque<ByteArray>()
        val pipeline = SendPipeline(Chunker()) { bytes ->
            outbound.addLast(bytes)
            true
        }
        val done = listOf(0, 1, 2, 7) // arbitrary holes pattern, including a high index
        val result = pipeline.send(
            meta,
            source(),
            requestedChunkSize = chunkSize,
            fileSha256Hex = fileHash,
            doneIndexes = done,
        )
        val completed = result as SendResult.Completed
        assertEquals(6, completed.chunksSent)
        assertEquals(4, completed.chunksSkippedResume)
        assertEquals(totalBytes - 4L * chunkSize, completed.bytesSent)

        val chunkSends = outbound.mapNotNull { ChunkFrame.parse(it) as? ChunkFrame.Chunk }
        assertEquals(6, chunkSends.size)
        val sentIndexes = chunkSends.map { it.index }.toSet()
        assertTrue(sentIndexes.intersect(done.toSet()).isEmpty())

        // Skipped chunks still contributed to the identity guard via the stream's own digest.
        assertEquals(fileHash, completed.fileSha256Hex)
        assertTrue(completed.fullyConfirmedByReceiver.not())
    }

    @Test
    fun `fully confirmed partial last chunk completes without opening the source`() = runTest {
        val data = payload.copyOf(2 * chunkSize + 7)
        val shortMeta = meta.copy(totalBytes = data.size.toLong())
        val digest = Sha256.digestHex(data)
        val done = listOf(0, 1, 2)
        val frames = mutableListOf<ChunkFrame>()
        var sourceOpens = 0
        val shortSource = object : SeekableChunkSource {
            override fun open(): Source {
                sourceOpens++
                return Buffer().write(data)
            }

            override fun openAt(byteOffset: Long): Source? {
                sourceOpens++
                return null
            }
        }

        val pipeline = SendPipeline(Chunker()) { frames.add(ChunkFrame.parse(it)!!); true }
        val result = pipeline.resumeFrom(shortMeta, shortSource, done, chunkSize, digest)

        assertEquals(
            SendResult.Completed(3, 0, 3, 0L, data.size.toLong(), digest, fullyConfirmedByReceiver = true),
            result,
        )
        assertTrue(frames.single() is ChunkFrame.FileStart)
        assertEquals(done, pipeline.confirmedSnapshot)
        assertEquals(emptyList(), pipeline.sentSnapshot)
        assertEquals(0, sourceOpens)
    }

    @Test
    fun `positional resume seeks once per contiguous run and skips the EOF seek`() = runTest {
        val data = payload.copyOf(7 * chunkSize + 5)
        val shortMeta = meta.copy(totalBytes = data.size.toLong())
        val requestedOffsets = mutableListOf<Long>()
        val frames = mutableListOf<ChunkFrame>()
        val seekable = object : SeekableChunkSource {
            override fun open(): Source = error("expected positional open")
            override fun openAt(byteOffset: Long): Source {
                requestedOffsets.add(byteOffset)
                return Buffer().write(data).apply { skip(byteOffset) }
            }
        }

        val result = SendPipeline(Chunker()) { frames.add(ChunkFrame.parse(it)!!); true }.resumeFrom(
            shortMeta, seekable, listOf(0, 2, 3, 5, 6, 7), chunkSize, Sha256.digestHex(data),
        ) as SendResult.Completed

        assertEquals(listOf(chunkSize.toLong(), 4L * chunkSize), requestedOffsets)
        assertEquals(listOf(1, 4), frames.filterIsInstance<ChunkFrame.Chunk>().map { it.index })
        assertEquals(6, result.chunksSkippedResume)
        assertEquals(5L * chunkSize + 5L, result.bytesSkippedResume)
        assertEquals(2L * chunkSize, result.bytesSent)
    }

    @Test
    fun `a confirmed tail is still checked against the digest when sending from zero`() = runTest {
        val changed = payload.copyOf()
        changed[changed.lastIndex] = 101
        val error = assertFailsWith<IllegalStateException> {
            SendPipeline(Chunker()) { true }.resumeFrom(
                meta,
                ChunkSource { Buffer().write(changed) },
                (1 until 10).toList(),
                chunkSize,
                fileHash,
            )
        }
        assertTrue(error.message.orEmpty().contains("whole-file digest changed"))
    }

    @Test
    fun `ack batches merge into confirmed mirror driving pendingConfirmation`() = runTest {
        val pipeline = SendPipeline(Chunker()) { true }
        val result = pipeline.send(meta, source(), requestedChunkSize = chunkSize, fileSha256Hex = fileHash)
        assertTrue(result is SendResult.Completed)
        assertTrue(pipeline.sentSnapshot!!.isNotEmpty())
        assertTrue(pipeline.pendingConfirmation!!.isNotEmpty())

        val ack = ChunkFrame.AckBatch(meta.transferId, meta.fileId, listOf(0, 1, 2))
        assertTrue(pipeline.onFrame(ChunkFrame.serialize(ack)))
        assertEquals((3 until 10).toList(), pipeline.pendingConfirmation)

        assertTrue(
            pipeline.onFrame(
                ChunkFrame.serialize(ChunkFrame.Complete(meta.transferId, meta.fileId, verified = true)),
            ),
        )
        assertEquals(true, pipeline.receiverVerified)
    }

    @Test
    fun `stale or foreign frames are ignored without crashing`() = runTest {
        val pipeline = SendPipeline(Chunker()) { true }
        pipeline.send(meta, source(), requestedChunkSize = chunkSize, fileSha256Hex = fileHash)

        assertFalse(pipeline.onFrame(byteArrayOf(9, 9)))
        assertFalse(pipeline.onFrame(ChunkFrame.serialize(ChunkFrame.AckBatch("other", "other", listOf(0)))))
        assertNull(pipeline.receiverVerified)
        pipeline.reset()
        assertNull(pipeline.sentSnapshot)
    }

    @Test
    fun `hash-only prepass produces correct FILE_START digest`() = runTest {
        var opens = 0
        val countingSource = ChunkSource {
            opens++
            Buffer().write(payload)
        }
        val outbound = ArrayDeque<ByteArray>()
        val pipeline = SendPipeline(Chunker()) { outbound.addLast(it); true }
        val result = pipeline.send(meta, countingSource, requestedChunkSize = chunkSize)
        assertTrue(result is SendResult.Completed)
        // One open for hashOnly pre-pass + one for the chunking pass.
        assertEquals(2, opens)
        val start = outbound.firstOrNull { ChunkFrame.parse(it) is ChunkFrame.FileStart }
        val parsedStart = ChunkFrame.parse(start!!) as ChunkFrame.FileStart
        assertEquals(fileHash, parsedStart.fileSha256Hex)
    }
}
