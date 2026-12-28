package com.transfer.flash.core.transfer

import com.transfer.flash.core.transfer.model.FlashTransferState
import com.transfer.flash.core.transfer.multistream.StreamChannel
import com.transfer.flash.core.transfer.multistream.StreamChannelFactory
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Task 4: the receive-side availability the progressive player reads.
 *
 * The destination of a direct receive is pre-allocated at its final size and zero-filled, so "the
 * file is N bytes long" says nothing about progress. Every assertion here is about which *prefix* is
 * real, which is the only thing a demuxer may be given.
 */
class ReceiveAvailabilityTest {

    private val executor = Executors.newFixedThreadPool(2)
    private val dispatcher = executor.asCoroutineDispatcher()

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    private fun newRepo(): RealFlashTransferRepository = RealFlashTransferRepository(
        streamChannelFactory = StreamChannelFactory { channelId, _ ->
            object : StreamChannel {
                override val id: Int = channelId
                override suspend fun sendFrame(frameBytes: ByteArray): Boolean = true
            }
        },
        fileSourceOpener = { Buffer() },
        workerDispatcher = dispatcher,
    )

    /** Registers an inbound transfer the way the receive pipeline does: layout first, then the row. */
    private fun RealFlashTransferRepository.startReceive(
        transferId: String,
        totalBytes: Long,
        chunkSize: Int,
        fileName: String = "clip.mp4",
    ) {
        prepareLanReceiveResume(
            transferId = transferId,
            fileId = "file-$transferId",
            fileName = fileName,
            totalBytes = totalBytes,
            senderDeviceId = "peer-1",
            chunkSize = chunkSize,
        )
        onIncomingStarted(
            transferId = transferId,
            fileId = "file-$transferId",
            fileName = fileName,
            totalBytes = totalBytes,
            peerName = "Peer",
            peerDeviceId = "peer-1",
            localPath = "/device/FlashReceived/$transferId/$fileName",
        )
    }

    @Test
    fun `an unknown transfer has no availability`() {
        val repo = newRepo()

        assertNull(repo.receiveAvailability("does-not-exist"))
        assertNull(repo.receiveTransferState("does-not-exist"))
    }

    @Test
    fun `availability is null until any chunk is verified`() {
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 10L * 4096, chunkSize = 4096)

        // The row exists and the chunk size is known, but no ACK has arrived: there is no bitfield,
        // so "streamable" is false rather than "zero bytes are readable".
        assertNull(repo.receiveAvailability("t1"))
        assertEquals(FlashTransferState.Transferring, repo.receiveTransferState("t1"))
    }

    @Test
    fun `a hole at chunk zero pins the readable prefix to zero`() {
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 10L * 4096, chunkSize = 4096)

        repo.onIncomingChunkConfirmed("t1", listOf(1, 2, 3))

        val availability = repo.receiveAvailability("t1")
        assertNotNull(availability)
        assertEquals(0L, availability!!.contiguousBytes)
        // doneBytes is progress, not a readable range: three verified chunks sit after a hole.
        assertEquals(3L * 4096, availability.doneBytes)
        assertFalse(availability.complete)
    }

    @Test
    fun `the readable prefix grows only over a hole-free run`() {
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 10L * 4096, chunkSize = 4096)

        repo.onIncomingChunkConfirmed("t1", listOf(0, 1, 2))
        assertEquals(3L * 4096, repo.receiveAvailability("t1")!!.contiguousBytes)

        // Chunk 4 verified, chunk 3 missing: the prefix must not jump over the hole.
        repo.onIncomingChunkConfirmed("t1", listOf(4))
        val availability = repo.receiveAvailability("t1")!!
        assertEquals(3L * 4096, availability.contiguousBytes)
        assertEquals(4L * 4096, availability.doneBytes)

        repo.onIncomingChunkConfirmed("t1", listOf(3))
        assertEquals(5L * 4096, repo.receiveAvailability("t1")!!.contiguousBytes)
    }

    @Test
    fun `the chunk size is the negotiated wire size`() {
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 64L * 8192, chunkSize = 8192)

        repo.onIncomingChunkConfirmed("t1", listOf(0))

        assertEquals(8192, repo.receiveAvailability("t1")!!.chunkSize)
    }

    @Test
    fun `a short trailing chunk clamps the prefix to the file size`() {
        val repo = newRepo()
        val chunkSize = 4096
        val total = 5L * chunkSize + 100L
        repo.startReceive("t1", totalBytes = total, chunkSize = chunkSize)

        // Six chunks: the sixth is the 100-byte tail, so `chunks * chunkSize` overshoots.
        repo.onIncomingChunkConfirmed("t1", listOf(0, 1, 2, 3, 4, 5))

        val availability = repo.receiveAvailability("t1")!!
        assertEquals(total, availability.contiguousBytes)
        assertEquals(total, availability.doneBytes)
    }

    @Test
    fun `a completed receive reports the whole file`() {
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 3L * 4096, chunkSize = 4096)

        repo.onIncomingChunkConfirmed("t1", listOf(0, 1, 2))

        val availability = repo.receiveAvailability("t1")!!
        assertTrue(availability.complete)
        assertEquals(3L * 4096, availability.contiguousBytes)
    }

    @Test
    fun `one acked chunk of a much larger file is not complete`() {
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 10L * 4096, chunkSize = 4096)

        // The bitfield is grown to the highest index seen. Before the frontier-based completion
        // test, one ACK made "every bit set" true and the player believed a 10-chunk file was whole.
        repo.onIncomingChunkConfirmed("t1", listOf(0))

        val availability = repo.receiveAvailability("t1")!!
        assertFalse(availability.complete)
        assertEquals(4096L, availability.contiguousBytes)
    }

    @Test
    fun `cancelling the receive throws its availability away`() {
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 4L * 4096, chunkSize = 4096)
        repo.onIncomingChunkConfirmed("t1", listOf(0, 1))
        assertNotNull(repo.receiveAvailability("t1"))

        repo.onRemoteTransferControl("t1", "cancel", "cancelled by sender")

        assertNull(repo.receiveAvailability("t1"))
        assertEquals(FlashTransferState.Cancelled, repo.receiveTransferState("t1"))
    }

    @Test
    fun `a chunk size change between attempts converts the done-set instead of misreading it`() {
        // ERROR-1073: the done-set stores indexes, not bytes. Attempt one recorded 16 KiB chunks;
        // attempt two negotiates 64 KiB. Reading index 3 as 3 * 64 KiB would hand the player zeros.
        // TP-01 (review 2026-12-17): the set is converted to the new unit instead of dropped, so the
        // four 16 KiB chunks become exactly 64 KiB chunk 0, and nothing is read in the wrong unit.
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 64L * 16384, chunkSize = 16384)
        repo.onIncomingChunkConfirmed("t1", listOf(0, 1, 2, 3))
        assertEquals(4L * 16384, repo.receiveAvailability("t1")!!.contiguousBytes)

        repo.prepareLanReceiveResume(
            transferId = "t1",
            fileId = "file-t1",
            fileName = "clip.mp4",
            totalBytes = 64L * 16384,
            senderDeviceId = "peer-1",
            chunkSize = 65536,
        )

        val converted = repo.receiveAvailability("t1")!!
        assertEquals(65536, converted.chunkSize)
        assertEquals(65536L, converted.contiguousBytes)
        // A later chunk is counted in the new unit; the old indexes never come back as 64 KiB chunks 1..3.
        repo.onIncomingChunkConfirmed("t1", listOf(4))
        val after = repo.receiveAvailability("t1")!!
        assertEquals(65536L, after.contiguousBytes)
        assertEquals(2L * 65536, after.doneBytes)
    }

    @Test
    fun `a done-set that does not fill whole new chunks keeps only what it fully covers`() {
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 64L * 16384, chunkSize = 16384)
        repo.onIncomingChunkConfirmed("t1", listOf(0, 1, 2))

        repo.prepareLanReceiveResume(
            transferId = "t1",
            fileId = "file-t1",
            fileName = "clip.mp4",
            totalBytes = 64L * 16384,
            senderDeviceId = "peer-1",
            chunkSize = 65536,
        )

        // Three quarters of chunk 0 is not chunk 0: nothing is claimed, so it is received again.
        assertEquals(0L, repo.receiveAvailability("t1")?.contiguousBytes ?: 0L)
    }

    @Test
    fun `the same chunk size on a later attempt keeps the done-set usable`() {
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 8L * 4096, chunkSize = 4096)
        repo.onIncomingChunkConfirmed("t1", listOf(0, 1))
        repo.prepareLanReceiveResume(
            transferId = "t1",
            fileId = "file-t1",
            fileName = "clip.mp4",
            totalBytes = 8L * 4096,
            senderDeviceId = "peer-1",
            chunkSize = 4096,
        )
        repo.onIncomingChunkConfirmed("t1", listOf(2))

        assertEquals(3L * 4096, repo.receiveAvailability("t1")!!.contiguousBytes)
    }

    @Test
    fun `a checkpoint that replaces the done-set resets the cached frontier`() {
        // ERROR-1071: the frontier is cached; a replacement with fewer chunks must not keep the old one.
        val repo = newRepo()
        repo.startReceive("t1", totalBytes = 10L * 4096, chunkSize = 4096)
        repo.onIncomingChunkConfirmed("t1", listOf(0, 1, 2, 3, 4))
        assertEquals(5L * 4096, repo.receiveAvailability("t1")!!.contiguousBytes)

        repo.prepareLanReceiveResume(
            transferId = "t1",
            fileId = "file-t1",
            fileName = "clip.mp4",
            totalBytes = 10L * 4096,
            senderDeviceId = "peer-1",
            chunkSize = 4096,
            verifiedIndexes = listOf(0, 1),
        )

        assertEquals(2L * 4096, repo.receiveAvailability("t1")!!.contiguousBytes)
    }

    @Test
    fun `the cached frontier advances across many confirmations without rewalking`() {
        val repo = newRepo()
        val chunks = 4096
        repo.startReceive("t1", totalBytes = chunks.toLong() * 1024, chunkSize = 1024)
        // Out of order, in two halves: the frontier stalls at the hole, then jumps over the run.
        repo.onIncomingChunkConfirmed("t1", (1 until chunks).toList())
        assertEquals(0L, repo.receiveAvailability("t1")!!.contiguousBytes)
        repo.onIncomingChunkConfirmed("t1", listOf(0))
        val availability = repo.receiveAvailability("t1")!!
        assertEquals(chunks.toLong() * 1024, availability.contiguousBytes)
        assertTrue(availability.complete)
        repeat(10_000) { repo.receiveAvailability("t1") }
    }
}
