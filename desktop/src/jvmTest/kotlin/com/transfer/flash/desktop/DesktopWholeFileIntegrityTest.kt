package com.transfer.flash.desktop

import com.transfer.flash.core.engine.FlashInboundRouter
import com.transfer.flash.core.transfer.RealFlashTransferRepository
import com.transfer.flash.core.transfer.chunked.ChunkFrame
import com.transfer.flash.core.transfer.chunked.ChunkSink
import com.transfer.flash.core.transfer.chunked.ReceivePipeline
import com.transfer.flash.core.transfer.chunked.Sha256
import com.transfer.flash.core.transfer.model.FlashTransferState
import com.transfer.flash.core.transfer.multistream.StreamChannelFactory
import com.transfer.flash.core.transfer.policy.OkioRandomAccessSinkHandle
import com.transfer.flash.core.transfer.policy.RandomAccessChunkSink
import com.transfer.flash.core.transfer.policy.RandomAccessSinkHandle
import com.transfer.flash.core.transfer.store.TransferStore
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okio.Buffer
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * XFER-R-004 (docs/testing/BUSINESS-RULES.md; FA-1 / ADR-068): desktop receive path whole-file digest verification.
 * Exercises the exact desktop pipeline assembly (`ReceivePipeline` + `OkioRandomAccessSinkHandle` +
 * `FlashInboundRouter.routeInboundBinary` + `RealFlashTransferRepository.onIncomingFileAssembled`) on JVM so
 * desktop has its own whole-file integrity coverage independent of Android host tests.
 *
 * Mutation check: invert `wholeFile == WholeFileCheck.MISMATCH` in `FlashInboundRouter.kt:741` or skip
 * `WholeFileVerifier.check` in `RealFlashTransferRepository.onIncomingFileAssembled`.
 */
class DesktopWholeFileIntegrityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingStore : TransferStore {
        val cleared = CopyOnWriteArrayList<String>()
        val statuses = CopyOnWriteArrayList<Pair<String, String>>()
        override suspend fun insertTransfer(transferId: String, totalBytes: Long, status: String) = Unit
        override suspend fun setBytesDone(transferId: String, bytesDone: Long) = Unit
        override suspend fun setStatus(transferId: String, status: String) {
            statuses.add(transferId to status)
        }
        override suspend fun doneChunks(transferId: String): List<Int> = emptyList()
        override suspend fun markChunksDone(transferId: String, indexes: List<Int>) = Unit
        override suspend fun allDoneChunks(): List<TransferStore.ChunkRef> = emptyList()
        override suspend fun clearDoneChunks(transferId: String) {
            cleared.add(transferId)
        }
    }

    private fun runDesktopReceive(
        transferId: String,
        chunks: List<ByteArray>,
        offeredFileSha256Hex: String,
    ): Triple<RealFlashTransferRepository, File, List<ChunkFrame>> {
        val destDir = tempFolder.newFolder(transferId)
        val destFile = File(destDir, "payload.bin")
        val chunkSize = chunks.first().size
        val totalBytes = chunks.sumOf { it.size.toLong() }
        val store = RecordingStore()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val repo = RealFlashTransferRepository(
            streamChannelFactory = StreamChannelFactory { _, _ -> null },
            fileSourceOpener = { Buffer() },
            store = store,
            repositoryScope = scope,
            defaultStreams = 1,
        )
        val openHandles = mutableMapOf<String, RandomAccessSinkHandle>()
        val receivedPaths = mutableMapOf<String, String>()
        val incomingMeta = mutableMapOf<String, ChunkFrame.FileStart>()
        val incomingOwners = mutableMapOf<String, String>()
        val replies = mutableListOf<ChunkFrame>()

        val pipeline = ReceivePipeline(
            sink = ChunkSink { _, _ -> error("sinkFactory must be used") },
            sinkFactory = { start ->
                receivedPaths[start.transferId] = destFile.absolutePath
                val handle = OkioRandomAccessSinkHandle(destFile.absolutePath.toPath(), start.totalBytes)
                openHandles[start.transferId] = handle
                RandomAccessChunkSink(handle, start.chunkSize)
            },
            emitSessionStarted = true,
            requireAcceptance = false,
            ackEvery = 1,
        )

        fun feed(frame: ChunkFrame) {
            FlashInboundRouter.routeInboundBinary(
                peerDeviceId = "peer-sender",
                data = ChunkFrame.serialize(frame),
                reply = { bytes ->
                    ChunkFrame.parse(bytes)?.let { replies += it }
                    true
                },
                peerLabel = "Sender",
                transferRepository = repo,
                receivePipeline = pipeline,
                incomingMeta = incomingMeta,
                receivedPaths = receivedPaths,
                openHandles = openHandles,
                incomingOwners = incomingOwners,
            )
        }

        val start = ChunkFrame.FileStart(
            transferId = transferId,
            fileId = "file-$transferId",
            fileName = "payload.bin",
            totalBytes = totalBytes,
            totalChunks = chunks.size,
            chunkSize = chunkSize,
            fileSha256Hex = offeredFileSha256Hex,
        )
        feed(start)
        chunks.forEachIndexed { idx, bytes ->
            feed(
                ChunkFrame.Chunk(
                    transferId = transferId,
                    fileId = "file-$transferId",
                    index = idx,
                    data = bytes,
                    chunkSha256 = Sha256.digest(bytes),
                ),
            )
        }

        // Wait briefly for store async updates if any, then cancel scope cleanly.
        val deadline = System.currentTimeMillis() + 5_000L
        while (repo.activeTransfers.value.firstOrNull { it.id.value == transferId }?.state == FlashTransferState.Failed &&
            !store.cleared.contains(transferId) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(5)
        }
        scope.cancel()
        return Triple(repo, destFile, replies)
    }

    @Test
    fun `desktop receive fails deletes damaged file forgets chunks and sends verified false on whole-file mismatch`() {
        val chunk0 = ByteArray(65_536) { (it % 251).toByte() }
        val chunk1Good = ByteArray(1024) { ((it + 37) % 251).toByte() }
        val expectedWholeHash = Sha256.digestHex(chunk0 + chunk1Good)
        // Corrupt the final chunk payload while keeping a valid per-chunk SHA so only whole-file verification catches it.
        val chunk1Corrupt = chunk1Good.copyOf().also { it[100] = (it[100].toInt() xor 0xFF).toByte() }

        val (repo, destFile, replies) = runDesktopReceive(
            transferId = "tx-desktop-bad",
            chunks = listOf(chunk0, chunk1Corrupt),
            offeredFileSha256Hex = expectedWholeHash,
        )

        val row = assertNotNull(repo.activeTransfers.value.firstOrNull { it.id.value == "tx-desktop-bad" })
        assertEquals(FlashTransferState.Failed, row.state)
        assertEquals(RealFlashTransferRepository.INTEGRITY_FAILED_MESSAGE, row.errorMessage)
        assertEquals(0L, row.bytesDone)
        assertNull(row.localPath)
        assertFalse(destFile.exists(), "damaged file must be deleted from desktop disk")
        assertTrue(repo.receiverDoneIndexes("tx-desktop-bad").isEmpty(), "confirmed chunks must be forgotten")
        val complete = assertNotNull(replies.filterIsInstance<ChunkFrame.Complete>().singleOrNull())
        assertFalse(complete.verified, "sender must receive Complete(verified = false)")
    }

    @Test
    fun `desktop receive completes verified and keeps file when whole-file digest matches`() {
        val chunk0 = ByteArray(65_536) { (it % 251).toByte() }
        val chunk1 = ByteArray(1024) { ((it + 37) % 251).toByte() }
        val full = chunk0 + chunk1
        val expectedWholeHash = Sha256.digestHex(full)

        val (repo, destFile, replies) = runDesktopReceive(
            transferId = "tx-desktop-ok",
            chunks = listOf(chunk0, chunk1),
            offeredFileSha256Hex = expectedWholeHash,
        )

        val row = assertNotNull(repo.activeTransfers.value.firstOrNull { it.id.value == "tx-desktop-ok" })
        assertEquals(FlashTransferState.Completed, row.state)
        assertNull(row.errorMessage)
        assertEquals(destFile.absolutePath, row.localPath)
        assertTrue(destFile.isFile && destFile.readBytes().contentEquals(full))
        val complete = assertNotNull(replies.filterIsInstance<ChunkFrame.Complete>().singleOrNull())
        assertTrue(complete.verified, "sender must receive Complete(verified = true)")
    }
}
