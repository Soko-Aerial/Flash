package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashFileAttachmentUi
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** RVW22 F29: "Tap to download" downloads; nothing is opened without a local file. */
class FlashFileTapActionTest {
    private fun file(
        status: FlashFileTransferStatus,
        uri: String? = null,
        mime: String = "application/pdf",
    ) = FlashFileAttachmentUi(id = "t", name = "f", sizeBytes = 1, mimeType = mime, transferStatus = status, localUri = uri)

    @Test
    fun `an offer that is not downloaded is accepted, not opened`() {
        assertEquals(FlashFileTapAction.Accept, flashFileTapAction(file(FlashFileTransferStatus.NotDownloaded)))
        assertEquals(FlashFileTapAction.Accept, flashFileTapAction(file(FlashFileTransferStatus.NotDownloaded, mime = "video/mp4")))
    }

    @Test
    fun `waiting for acceptance has no tap action even when the sender has the file`() {
        assertEquals(FlashFileTapAction.Nothing, flashFileTapAction(file(FlashFileTransferStatus.AwaitingAcceptance, "content://x")))
    }

    @Test
    fun `failed and paused cards resume`() {
        assertEquals(FlashFileTapAction.Resume, flashFileTapAction(file(FlashFileTransferStatus.Failed)))
        assertEquals(FlashFileTapAction.Resume, flashFileTapAction(file(FlashFileTransferStatus.Paused, "content://x")))
    }

    @Test
    fun `a downloaded file opens, a downloaded video plays`() {
        assertEquals(FlashFileTapAction.Open, flashFileTapAction(file(FlashFileTransferStatus.Downloaded, "content://x")))
        assertEquals(
            FlashFileTapAction.PlayVideo,
            flashFileTapAction(file(FlashFileTransferStatus.Downloaded, "content://x", mime = "video/mp4")),
        )
    }

    @Test
    fun `a file with no local copy is never handed to a viewer`() {
        assertEquals(FlashFileTapAction.Nothing, flashFileTapAction(file(FlashFileTransferStatus.Cancelled)))
        assertEquals(FlashFileTapAction.Nothing, flashFileTapAction(file(FlashFileTransferStatus.Transferring)))
    }

    @Test
    fun `an in-progress video opens only when the host confirms a progressive source`() {
        val transferring = file(FlashFileTransferStatus.Transferring, "file:///tmp/a.part", mime = "video/mp4")

        // The destination of a receive is pre-allocated and zero-filled: without a host-confirmed
        // source the tap must not open any player at all (it used to open the ordinary one on zeros).
        assertEquals(FlashFileTapAction.Nothing, flashFileTapAction(transferring))
        assertEquals(FlashFileTapAction.Nothing, flashFileTapAction(transferring, progressiveReady = false))
        assertEquals(FlashFileTapAction.PlayVideo, flashFileTapAction(transferring, progressiveReady = true))
    }

    @Test
    fun `only an in-progress local video needs the progressive probe`() {
        assertTrue(
            flashFileNeedsProgressiveProbe(
                file(FlashFileTransferStatus.Transferring, "file:///tmp/a.part", mime = "video/mp4"),
            ),
        )
        assertFalse(
            flashFileNeedsProgressiveProbe(
                file(FlashFileTransferStatus.Transferring, "file:///tmp/a.part", mime = "application/pdf"),
            ),
            "a non-video has nothing progressive to play",
        )
        assertFalse(
            flashFileNeedsProgressiveProbe(
                file(FlashFileTransferStatus.Transferring, uri = null, mime = "video/mp4"),
            ),
            "no local path means no source to open",
        )
        assertFalse(
            flashFileNeedsProgressiveProbe(
                file(FlashFileTransferStatus.Paused, "file:///tmp/a.part", mime = "video/mp4"),
            ),
            "a paused card resumes instead of opening the viewer",
        )
        assertFalse(
            flashFileNeedsProgressiveProbe(
                file(FlashFileTransferStatus.Downloaded, "file:///tmp/a.mp4", mime = "video/mp4"),
            ),
        )
    }

    @Test
    fun `a cancelled receive is never reopened even with a partial path`() {
        assertEquals(
            FlashFileTapAction.Nothing,
            flashFileTapAction(
                file(FlashFileTransferStatus.Cancelled, "file:///tmp/a.part", mime = "video/mp4"),
                progressiveReady = true,
            ),
        )
    }

    @Test
    fun `the sender plays its own outgoing video while it is still being sent`() {
        val outgoing = file(FlashFileTransferStatus.Transferring, "content://media/clip", mime = "video/mp4")
        assertEquals(FlashFileTapAction.PlayVideo, flashFileTapAction(outgoing, isMine = true))
        assertFalse(flashFileNeedsProgressiveProbe(outgoing, isMine = true), "the sender's file is whole: no probe")
        // The same card on the receiving side still needs the host's confirmation.
        assertTrue(flashFileNeedsProgressiveProbe(outgoing, isMine = false))
        assertEquals(FlashFileTapAction.Nothing, flashFileTapAction(outgoing, isMine = false))
    }

    @Test
    fun `the sender opens its own outgoing document, but nothing without a local copy`() {
        assertEquals(
            FlashFileTapAction.Open,
            flashFileTapAction(file(FlashFileTransferStatus.Transferring, "content://doc"), isMine = true),
        )
        assertEquals(
            FlashFileTapAction.Nothing,
            flashFileTapAction(file(FlashFileTransferStatus.Transferring, null, mime = "video/mp4"), isMine = true),
        )
    }

    @Test
    fun `a tap on a file that is still arriving says how far it is`() {
        val arriving = file(FlashFileTransferStatus.Transferring, "file:///tmp/a.part").copy(transferProgress = 0.437f)
        assertEquals("Still receiving · 43%", flashFileArrivingFeedback(arriving))
        // Never claims 100% while the row is still transferring.
        assertEquals("Still receiving · 99%", flashFileArrivingFeedback(arriving.copy(transferProgress = 1f)))
        assertEquals(null, flashFileArrivingFeedback(arriving, isMine = true), "the sender is not receiving")
        assertEquals(null, flashFileArrivingFeedback(file(FlashFileTransferStatus.Downloaded, "content://x")))
    }

    private fun message(isMine: Boolean, vararg files: FlashFileAttachmentUi) = FlashMessageUi(
        id = "m",
        senderName = "A",
        senderInitials = "A",
        timeLabel = "now",
        text = "",
        isMine = isMine,
        fileAttachments = files.toList(),
    )

    @Test
    fun `a received file of any type can be saved once it is whole on disk`() {
        val apk = file(FlashFileTransferStatus.Downloaded, "/data/FlashReceived/app.apk", mime = "application/vnd.android.package-archive")
        assertEquals(apk, flashSavableFile(message(isMine = false, apk)))
        val unknown = file(FlashFileTransferStatus.Downloaded, "/data/FlashReceived/x.bin", mime = "application/octet-stream")
        assertEquals(unknown, flashSavableFile(message(isMine = false, unknown)))
    }

    @Test
    fun `nothing is offered for a file that is not here yet`() {
        for (status in listOf(
            FlashFileTransferStatus.NotDownloaded,
            FlashFileTransferStatus.Transferring,
            FlashFileTransferStatus.Paused,
            FlashFileTransferStatus.Failed,
            FlashFileTransferStatus.Cancelled,
        )) {
            assertEquals(null, flashSavableFile(message(isMine = false, file(status, "/p"))), "$status")
        }
        assertEquals(null, flashSavableFile(message(isMine = false, file(FlashFileTransferStatus.Downloaded))), "no local path")
        assertEquals(null, flashSavableFile(message(isMine = false)), "no file at all")
    }

    @Test
    fun `the sender can save its own file while it is still being sent`() {
        val sending = file(FlashFileTransferStatus.Transferring, "content://picked")
        assertEquals(sending, flashSavableFile(message(isMine = true, sending)))
    }

    @Test
    fun `the menu lists save to downloads after forward only when offered`() {
        val offered = messageActionLabels(isMine = false, canSaveFile = true)
        assertEquals(offered.indexOf("Forward") + 1, offered.indexOf(SAVE_FILE_LABEL))
        assertFalse(SAVE_FILE_LABEL in messageActionLabels(isMine = false))
    }
}
