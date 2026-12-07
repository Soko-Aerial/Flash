package com.transfer.flash.transfer

import com.transfer.flash.core.transfer.ReceiveAvailability
import com.transfer.flash.core.transfer.model.FlashTransfer
import com.transfer.flash.core.transfer.model.FlashTransferDirection
import com.transfer.flash.core.transfer.model.FlashTransferId
import com.transfer.flash.core.transfer.model.FlashTransferState
import java.io.File
import java.io.RandomAccessFile
import com.transfer.flash.ui.shims.Moov
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Task 4: the host-side source over a pre-allocated receive.
 *
 * These are behavioural tests of the real `AndroidProgressiveMedia`: a real `RandomAccessFile` over a
 * temporary file, with only the repository's two answers faked. They pin the three defects that are
 * invisible on a healthy transfer:
 *
 * - `everComplete` must come from the **row** reaching Completed, never from the chunk bitfield, so a
 *   whole-file hash mismatch (`WholeFileCheck.MISMATCH` → Failed) aborts playback instead of serving
 *   the discarded bytes;
 * - a dismissed row is terminal (no 14 s poll on a file nobody is writing);
 * - two owners share one handle through a reference count, and the file closes only when the last
 *   one releases it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class AndroidProgressiveMediaTest {

    private val temp: File = File.createTempFile("flash-progressive", ".mp4").apply {
        deleteOnExit()
    }

    @After
    fun cleanUp() {
        temp.delete()
    }

    private class FakeStatus(
        var state: FlashTransferState?,
        var availability: ReceiveAvailability?,
    ) : ProgressiveReceiveStatus {
        override fun receiveTransferState(transferId: String): FlashTransferState? = state
        override fun receiveAvailability(transferId: String): ReceiveAvailability? = availability
    }

    private fun availability(contiguous: Long, total: Long, complete: Boolean = false) = ReceiveAvailability(
        totalBytes = total,
        chunkSize = 8,
        contiguousBytes = contiguous,
        doneBytes = contiguous,
        complete = complete,
    )

    private fun media(
        status: ProgressiveReceiveStatus,
        total: Long = 16L,
        file: RandomAccessFile = RandomAccessFile(temp, "rw").apply { setLength(total) },
        playableUri: String? = null,
    ) = AndroidProgressiveMedia(
        status = status,
        transferId = "t1",
        file = file,
        totalBytes = total,
        playableUri = playableUri,
    )

    @Test
    fun `a completed row is complete and never terminal`() {
        val status = FakeStatus(FlashTransferState.Completed, availability(16L, 16L, complete = true))
        val source = media(status)

        assertTrue(source.isComplete())
        assertFalse(source.isTerminal())
        assertEquals(16L, source.contiguousBytes())
        source.close()
    }

    @Test
    fun `a fully received but unverified file is not complete`() {
        // Every chunk arrived (availability.complete) but the whole-file digest has not been checked.
        // Latching completion here is exactly the bug: a MISMATCH moves the row to Failed and the
        // player would keep serving the discarded bytes.
        val status = FakeStatus(FlashTransferState.Verifying, availability(16L, 16L, complete = true))
        val source = media(status)

        assertEquals("the verified prefix is still readable", 16L, source.contiguousBytes())
        assertFalse("the chunk bitfield is not the integrity verdict", source.isComplete())

        status.state = FlashTransferState.Failed
        assertTrue("a hash mismatch must abort playback immediately", source.isTerminal())
        source.close()
    }

    @Test
    fun `a dismissed row is terminal and keeps the last frontier`() {
        val status = FakeStatus(FlashTransferState.Transferring, availability(8L, 16L))
        val source = media(status)
        assertEquals(8L, source.contiguousBytes())

        status.state = null
        status.availability = null

        assertTrue("no row means no more bytes will ever arrive", source.isTerminal())
        assertEquals("a vanished availability must not rewind the player", 8L, source.contiguousBytes())
        source.close()
    }

    @Test
    fun `a completed row that was dismissed after completion stays playable`() {
        val status = FakeStatus(FlashTransferState.Transferring, availability(16L, 16L, complete = true))
        val source = media(status)
        // Observing Completed latches it...
        status.state = FlashTransferState.Completed
        assertTrue(source.isComplete())
        assertEquals(16L, source.contiguousBytes())
        // ...so a later history clear (row gone) does not turn a whole file into a terminal one.
        status.state = null
        assertFalse(source.isTerminal())
        assertTrue(source.isComplete())
        source.close()
    }

    @Test
    fun `reads are bounded by the verified prefix and by the file size`() {
        val status = FakeStatus(FlashTransferState.Transferring, availability(8L, 16L))
        val file = RandomAccessFile(temp, "rw").apply {
            setLength(16)
            seek(0)
            write(ByteArray(16) { (it + 1).toByte() })
        }
        val source = media(status, file = file)
        val buffer = ByteArray(4)

        assertEquals(4, source.readAt(2L, buffer, 4))
        assertEquals(listOf<Byte>(3, 4, 5, 6), buffer.toList())
        // Past the logical end is EOF, not a zero-filled read.
        assertEquals(-1, source.readAt(16L, buffer, 4))
        assertEquals(-1, source.readAt(0L, buffer, 0))
        source.close()
    }

    @Test
    fun `two owners share one handle and it closes with the last reference`() {
        val status = FakeStatus(FlashTransferState.Transferring, availability(8L, 16L))
        val source = media(status)
        val second = source.retain()

        source.close()
        assertEquals("the first owner leaving must not close the fd", 4, second.readAt(0L, ByteArray(4), 4))

        second.close()
        assertEquals("the last owner closes the handle", -1, second.readAt(0L, ByteArray(4), 4))
    }

    @Test
    fun `a double close of the final reference is harmless`() {
        val status = FakeStatus(FlashTransferState.Transferring, availability(8L, 16L))
        val source = media(status)

        source.close()
        source.close()

        assertEquals(-1, source.readAt(0L, ByteArray(4), 4))
    }

    @Test
    fun `the playable uri is the current file, not the uri that was asked for`() {
        val status = FakeStatus(FlashTransferState.Transferring, availability(8L, 16L))
        val source = media(status, playableUri = "/storage/emulated/0/Flash/clip.mp4")

        assertEquals("/storage/emulated/0/Flash/clip.mp4", source.playableUri)
        source.close()
    }

    @Test
    fun `percent-encoded and file-scheme paths resolve to the same local file`() {
        assertEquals("/storage/emulated/0/Flash/a b.mp4", localFilePath("file:///storage/emulated/0/Flash/a%20b.mp4"))
        assertEquals("/storage/emulated/0/Flash/a b.mp4", localFilePath("/storage/emulated/0/Flash/a%20b.mp4"))
        assertEquals("/storage/emulated/0/Flash/a b.mp4", localFilePath("/storage/emulated/0/Flash/a b.mp4"))
        assertNull(localFilePath("content://media/external/video/1"))
        assertNull(localFilePath(""))
    }

    @Test
    fun `a transfer is resolved by id before its stale path`() {
        val row = FlashTransfer(
            id = FlashTransferId("t1"),
            peerName = "Peer",
            fileName = "clip.mp4",
            direction = FlashTransferDirection.Receiving,
            bytesDone = 4,
            bytesTotal = 16,
            state = FlashTransferState.Completed,
            localPath = "/storage/emulated/0/Flash/clip.mp4",
        )

        val match = resolveProgressiveRow(
            rows = listOf(row),
            requestedPath = "/storage/emulated/0/Flash/.incoming/t1.part",
            transferId = "t1",
        )

        assertEquals("/storage/emulated/0/Flash/clip.mp4", match?.localPath)
        assertEquals(FlashTransferState.Completed, match?.state)
    }

    @Test
    fun `a transfer is resolved by a normalised path when no id is given`() {
        val row = FlashTransfer(
            id = FlashTransferId("t1"),
            peerName = "Peer",
            fileName = "clip.mp4",
            direction = FlashTransferDirection.Receiving,
            bytesDone = 4,
            bytesTotal = 16,
            state = FlashTransferState.Transferring,
            localPath = "/storage/emulated/0/Flash/a b.mp4",
        )

        val match = resolveProgressiveRow(
            rows = listOf(row),
            requestedPath = localFilePath("file:///storage/emulated/0/Flash/a%20b.mp4")!!,
            transferId = null,
        )

        assertEquals("t1", match?.transferId)
        assertNull(resolveProgressiveRow(listOf(row), "/storage/emulated/0/Flash/other.mp4", null))
    }

    @Test
    fun `a sending row never resolves as a receive`() {
        val row = FlashTransfer(
            id = FlashTransferId("t1"),
            peerName = "Peer",
            fileName = "clip.mp4",
            direction = FlashTransferDirection.Sending,
            bytesDone = 4,
            bytesTotal = 16,
            state = FlashTransferState.Transferring,
            localPath = "/storage/emulated/0/Flash/clip.mp4",
        )

        assertNull(resolveProgressiveRow(listOf(row), "/storage/emulated/0/Flash/clip.mp4", "t1"))
    }

    @Test
    fun `a paused transfer is streamable but a tap must resume instead`() {
        assertTrue(
            ProgressiveMediaPolicy.shouldStream(
                FlashTransferDirection.Receiving,
                FlashTransferState.Paused,
                mime = null,
                fileName = "clip.mp4",
            ),
        )
        assertFalse(
            ProgressiveMediaPolicy.shouldStreamOnTap(
                FlashTransferDirection.Receiving,
                FlashTransferState.Paused,
                mime = null,
                fileName = "clip.mp4",
            ),
        )
        assertTrue(
            ProgressiveMediaPolicy.shouldStreamOnTap(
                FlashTransferDirection.Receiving,
                FlashTransferState.Transferring,
                mime = null,
                fileName = "clip.mp4",
            ),
        )
        assertTrue(ProgressiveMediaPolicy.shouldServeSettled(FlashTransferState.Completed))
        assertFalse(ProgressiveMediaPolicy.shouldServeSettled(FlashTransferState.Failed))
    }

    // ---- ERROR-1072: only a positive moov answer streams ---------------------------------------

    @Test
    fun `only a readable moov ahead of the media data may stream`() {
        assertTrue(ProgressiveMediaPolicy.acceptsProbe(Moov.Ready(offset = 32L, size = 900L), settled = false))
        // With several streams chunk 0 can still be missing: NotYet says nothing about the layout.
        assertFalse(ProgressiveMediaPolicy.acceptsProbe(Moov.NotYet(nextOffset = 8L), settled = false))
        assertFalse(
            ProgressiveMediaPolicy.acceptsProbe(Moov.Impossible(Moov.Reason.MdatBeforeMoov), settled = false),
        )
        assertFalse(ProgressiveMediaPolicy.acceptsProbe(null, settled = false))
        // A whole (settled) file plays with the ordinary demuxer whatever its layout.
        assertTrue(ProgressiveMediaPolicy.acceptsProbe(null, settled = true))
        assertTrue(
            ProgressiveMediaPolicy.acceptsProbe(Moov.Impossible(Moov.Reason.MdatBeforeMoov), settled = true),
        )
    }

    // ---- Finding 6: reference transitions happen under the registry lock -----------------------

    @Test
    fun `a handle whose last reference was released is never acquired again`() {
        val status = FakeStatus(FlashTransferState.Transferring, availability(8L, 16L))
        val source = ProgressiveMediaRegistry.put("t1", media(status))
        assertEquals(1, ProgressiveMediaRegistry.openCount())

        source.close()

        assertEquals(0, ProgressiveMediaRegistry.openCount())
        assertNull(ProgressiveMediaRegistry.acquire("t1"))
    }

    @Test
    fun `a second put for the same transfer shares the first handle and closes the loser`() {
        val status = FakeStatus(FlashTransferState.Transferring, availability(8L, 16L))
        val first = ProgressiveMediaRegistry.put("t1", media(status))
        val loserFile = RandomAccessFile(temp, "r")
        val second = ProgressiveMediaRegistry.put("t1", media(status, file = loserFile))

        assertTrue("both owners must share one handle", first === second)
        first.close()
        assertEquals("one owner remains", 4, second.readAt(0L, ByteArray(4), 4))
        second.close()
        assertEquals(0, ProgressiveMediaRegistry.openCount())
    }

    @Test
    fun `acquire racing the final close never yields a closed handle`() {
        val status = FakeStatus(FlashTransferState.Transferring, availability(16L, 16L))
        repeat(200) {
            val creator = ProgressiveMediaRegistry.put("t1", media(status))
            val acquired = java.util.concurrent.atomic.AtomicReference<AndroidProgressiveMedia?>(null)
            val start = java.util.concurrent.CountDownLatch(1)
            val acquirer = Thread {
                start.await()
                acquired.set(ProgressiveMediaRegistry.acquire("t1"))
            }
            acquirer.start()
            start.countDown()
            creator.close()
            acquirer.join()
            val got = acquired.get()
            if (got != null) {
                // Whoever won the race holds a live reference: the fd must still read.
                assertEquals(4, got.readAt(0L, ByteArray(4), 4))
                got.close()
            }
            assertEquals(0, ProgressiveMediaRegistry.openCount())
        }
    }
}
