package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashFileAttachmentUi
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi

/** What a tap on a file card does. */
internal enum class FlashFileTapAction { Resume, Accept, PlayVideo, Open, Nothing }

/**
 * True when a tap on [file] must ask the host for a progressive source **before** the viewer may
 * open.
 *
 * An inbound transfer writes into a pre-allocated, zero-filled destination, so a `Transferring`
 * video is not a playable local file: opening the ordinary player on it shows zeros. The host is
 * asked off the main thread (it opens a file descriptor and probes the MP4 boxes) and the viewer
 * opens only when the answer is non-null.
 */
internal fun flashFileNeedsProgressiveProbe(file: FlashFileAttachmentUi, isMine: Boolean = false): Boolean =
    !isMine &&
        file.transferStatus == FlashFileTransferStatus.Transferring &&
        file.localUri != null &&
        file.mimeType.startsWith("video/")

/**
 * A failed or paused card says "Tap to retry"/"Tap to resume"; an offer that has not been fetched says "Tap to
 * download" and has nothing to open yet (it used to fall through to an external viewer with a null URI, RVW22 F29).
 * Only a file that exists locally is opened or played.
 *
 * An **in-progress** receive is Download-Only until the host confirms it can stream it: [progressiveReady] is
 * that answer. Passing `false` (or the default `true` for a host with no progressive support at all) never opens
 * the ordinary player on a partial file — a cancelled row and a transferring row with no confirmed source both
 * return [FlashFileTapAction.Nothing]. This is the same state set `ProgressiveMediaPolicy.shouldStreamOnTap`
 * allows on the Android host, so the card and the source cannot disagree about what a tap may play.
 */
internal fun flashFileTapAction(
    file: FlashFileAttachmentUi,
    progressiveReady: Boolean = false,
    isMine: Boolean = false,
): FlashFileTapAction = when {
    // The sender's own outgoing file is whole on disk while it is sent (TGFIX finding 1): a video
    // plays with the ordinary player and anything else opens, exactly as after the send.
    isMine && file.transferStatus == FlashFileTransferStatus.Transferring && file.localUri != null ->
        if (file.mimeType.startsWith("video/")) FlashFileTapAction.PlayVideo else FlashFileTapAction.Open
    file.transferStatus == FlashFileTransferStatus.Failed || file.transferStatus == FlashFileTransferStatus.Paused ->
        FlashFileTapAction.Resume
    file.transferStatus == FlashFileTransferStatus.NotDownloaded -> FlashFileTapAction.Accept
    file.transferStatus == FlashFileTransferStatus.AwaitingAcceptance ||
        file.transferStatus == FlashFileTransferStatus.Cancelled -> FlashFileTapAction.Nothing
    // Still arriving: only the host can say whether the verified prefix is playable. Without that
    // answer the card stays Download-Only instead of handing a zero-filled file to a player.
    file.transferStatus == FlashFileTransferStatus.Transferring ->
        if (flashFileNeedsProgressiveProbe(file) && progressiveReady) FlashFileTapAction.PlayVideo else FlashFileTapAction.Nothing
    file.localUri == null -> FlashFileTapAction.Nothing
    file.mimeType.startsWith("video/") -> FlashFileTapAction.PlayVideo
    else -> FlashFileTapAction.Open
}

/**
 * What to say when a tap on [file] does nothing because it is still arriving (TGFIX finding 9), or
 * null when the tap has its own effect. Before this the tap on an arriving image or document was
 * silent and a video said only "Video is still downloading".
 */
internal fun flashFileArrivingFeedback(file: FlashFileAttachmentUi, isMine: Boolean = false): String? {
    if (isMine || file.transferStatus != FlashFileTransferStatus.Transferring) return null
    val percent = (file.transferProgress * 100f).toInt().coerceIn(0, 99)
    return "Still receiving · $percent%"
}

/**
 * The file in [message] that "Save to Downloads" copies out, or null when there is none.
 *
 * Received files live in Flash's own folder, which the phone's file manager cannot see, so a
 * document or an APK had no way out of the app. Only a whole file on disk qualifies: a received
 * file once it is `Downloaded`, and the sender's own file (it is whole on disk while it is sent).
 * Photos sent as pictures are not file attachments; the media viewer's "Save" covers them.
 */
internal fun flashSavableFile(message: FlashMessageUi): FlashFileAttachmentUi? =
    message.fileAttachments.firstOrNull { file ->
        file.localUri != null &&
            (file.transferStatus == FlashFileTransferStatus.Downloaded ||
                (message.isMine && file.transferStatus == FlashFileTransferStatus.Transferring))
    }
