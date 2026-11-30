package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashFileAttachmentUi
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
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
}
