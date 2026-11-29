package com.transfer.flash.transfer

import android.content.Context
import com.transfer.flash.core.transfer.FlashTransferRepository
import com.transfer.flash.core.transfer.RealFlashTransferRepository
import com.transfer.flash.core.transfer.model.FlashTransferDirection
import com.transfer.flash.core.transfer.model.FlashTransferState
import com.transfer.flash.ui.shims.FlashProgressiveMedia
import com.transfer.flash.ui.shims.Moov
import com.transfer.flash.ui.shims.Mp4BoxIndex
import java.io.RandomAccessFile

/**
 * Pure policy for "may this file be played while it is still arriving?" (Task 4).
 *
 * Split out of [progressiveMediaFor] on purpose: the host-side decision is the only part of this
 * feature a JVM unit test can reach (the rest opens a real file and needs a device), so it lives
 * here as data-free predicates instead of hiding inside an Android-only function.
 */
internal object ProgressiveMediaPolicy {

    /**
     * Only these containers can be indexed by [Mp4BoxIndex]; everything else (WebM, MKV, an MP3 with
     * a `.bin` name) falls back to Download-Only rather than half-playing.
     */
    fun isMp4(mime: String?, fileName: String): Boolean {
        val normalized = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        when {
            normalized == "video/mp4" || normalized == "video/quicktime" -> return true
            // Another video or audio family: never guess from the extension, the box walk would be
            // reading a container it does not understand.
            normalized.startsWith("video/") || normalized.startsWith("audio/") -> return false
        }
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return extension == "mp4" || extension == "m4v" || extension == "mov"
    }

    /**
     * A transfer is streamable only while it is an inbound receive that has not finished:
     * [FlashTransferState.Completed] already plays through the normal path (the file is whole and has
     * been moved into place), and Failed/Cancelled/Offered have nothing worth reading.
     */
    fun shouldStream(
        direction: FlashTransferDirection,
        state: FlashTransferState,
        mime: String?,
        fileName: String,
    ): Boolean {
        if (direction != FlashTransferDirection.Receiving) return false
        if (state != FlashTransferState.Transferring && state != FlashTransferState.Paused) return false
        return isMp4(mime, fileName)
    }
}

/**
 * Reads a partial receive through `RandomAccessFile` (Task 4).
 *
 * Two things make this safe against a file that is still being written:
 *
 * - the destination is **pre-allocated at its final length**, so `length()` is already the whole file
 *   and every byte past the verified prefix is a zero; reads are therefore bounded by
 *   [contiguousBytes] (the repository's verified-chunk frontier), never by the handle's length;
 * - the handle is opened once by the viewer and kept open across the completion move, so the fd
 *   survives `placeReceivedFile` renaming the file into its final folder — a reopened path would not.
 */
internal class AndroidProgressiveMedia(
    private val repo: RealFlashTransferRepository,
    private val transferId: String,
    private val file: RandomAccessFile,
    override val totalBytes: Long,
) : FlashProgressiveMedia {

    private val ioLock = Any()

    @Volatile
    private var closed: Boolean = false

    /**
     * Last answer from the repository. The bitfield only grows, so a momentarily missing availability
     * (a lock-order window, or the row being re-created) must not rewind the player to byte 0.
     */
    @Volatile
    private var lastContiguous: Long = 0L

    /**
     * Once the row reaches Completed the file is whole and the row may be dismissed from
     * `activeTransfers` moments later (history clearing). Remembering completion stops a reader that
     * is still playing from falling back to a stale frontier and timing out on a complete file.
     */
    @Volatile
    private var everComplete: Boolean = false

    override fun contiguousBytes(): Long {
        if (everComplete) return totalBytes
        if (repo.receiveTransferState(transferId) == FlashTransferState.Completed) {
            everComplete = true
            lastContiguous = totalBytes
            return totalBytes
        }
        val availability = repo.receiveAvailability(transferId)
        if (availability == null) {
            return if (lastContiguous > totalBytes) totalBytes else lastContiguous
        }
        if (availability.complete) everComplete = true
        lastContiguous = availability.contiguousBytes
        return maxOf(availability.contiguousBytes, if (everComplete) totalBytes else 0L)
    }

    override fun isComplete(): Boolean =
        everComplete ||
            repo.receiveTransferState(transferId) == FlashTransferState.Completed ||
            repo.receiveAvailability(transferId)?.complete == true

    override fun isTerminal(): Boolean = when (repo.receiveTransferState(transferId)) {
        FlashTransferState.Failed, FlashTransferState.Cancelled -> true
        else -> false
    }

    override fun readAt(offset: Long, into: ByteArray, length: Int): Int {
        if (closed || length <= 0) return -1
        if (offset >= totalBytes) return -1
        val want = minOf(length.toLong(), totalBytes - offset).toInt()
        if (want <= 0) return -1
        // Media3 may seek and read from its loader thread only, but `RandomAccessFile` shares one
        // file position, so the seek+read pair is kept atomic rather than trusting that.
        return synchronized(ioLock) {
            if (closed) return@synchronized -1
            file.seek(offset)
            file.read(into, 0, want)
        }
    }

    override fun close() {
        synchronized(ioLock) {
            if (closed) return
            closed = true
            runCatching { file.close() }
        }
        ProgressiveMediaRegistry.release(transferId, this)
    }
}

/**
 * Keeps one [AndroidProgressiveMedia] per transfer id (Task 4).
 *
 * `FlashConversationScreen` asks for a source to decide whether the card's tap can play, and the
 * viewer then asks again for the page it opens. Without this cache that second ask would open a
 * second file descriptor and leak the first; with it, both calls share one handle which the viewer
 * closes (and which then drops out of the map).
 */
internal object ProgressiveMediaRegistry {

    private val lock = Any()
    private val open = mutableMapOf<String, AndroidProgressiveMedia>()

    fun existing(transferId: String): AndroidProgressiveMedia? = synchronized(lock) { open[transferId] }

    /** Returns the instance now owning [transferId]; the loser (if any) is closed here. */
    fun put(transferId: String, media: AndroidProgressiveMedia): AndroidProgressiveMedia {
        val winner = synchronized(lock) { open.getOrPut(transferId) { media } }
        if (winner !== media) media.close()
        return winner
    }

    fun release(transferId: String, media: AndroidProgressiveMedia) {
        synchronized(lock) {
            if (open[transferId] === media) open.remove(transferId)
        }
    }
}

/**
 * Builds the progressive source for [uri] when — and only when — every precondition holds.
 *
 * Returns null (never throws) for: no transfer repository yet, a non-receive row, a non-video or
 * non-MP4 file, a row that already finished or failed, a path that is not a plain file, no verified
 * chunk metadata, or an MP4 whose `moov` is behind its media data. Null means "Download-Only": the
 * card keeps the behaviour it had before this feature existed.
 */
internal fun progressiveMediaFor(
    // The host seam passes the Context so a future content:// receive path can resolve a descriptor;
    // the direct receive writes to a plain file, so nothing here needs it yet.
    @Suppress("UNUSED_PARAMETER") context: Context,
    repo: FlashTransferRepository?,
    uri: String,
): FlashProgressiveMedia? {
    val real = repo as? RealFlashTransferRepository ?: return null
    val path = localFilePath(uri) ?: return null
    val row = real.activeTransfers.value.firstOrNull {
        it.direction == FlashTransferDirection.Receiving && it.localPath == uri
    } ?: return null
    // The transfer row carries no MIME, so the container is decided from its file name; the chat card
    // already resolved the MIME when it built the bubble.
    if (!ProgressiveMediaPolicy.shouldStream(row.direction, row.state, mime = null, fileName = row.fileName)) {
        return null
    }
    ProgressiveMediaRegistry.existing(row.id.value)?.let { return it }

    val file = runCatching { RandomAccessFile(path, "r") }.getOrNull() ?: return null
    val availability = runCatching { real.receiveAvailability(row.id.value) }.getOrNull()
    if (availability == null || availability.totalBytes <= 0L) {
        runCatching { file.close() }
        return null
    }
    val media = AndroidProgressiveMedia(real, row.id.value, file, availability.totalBytes)
    // moov-last (most camera MP4s) can never start progressively, and a container this walk cannot
    // parse must not be handed to a player that would then fail on the first frame. `NotYet` is fine:
    // the reader waits for the frontier to reach the index.
    if (Mp4BoxIndex.probe(media) is Moov.Impossible) {
        media.close()
        return null
    }
    return ProgressiveMediaRegistry.put(row.id.value, media)
}

/**
 * The filesystem path behind [uri], or null when it is not a plain file.
 *
 * A receive's `localPath` is an absolute path today, but a `file:` URI form is accepted so a host
 * that normalises it later does not silently lose the feature. `content://` is refused on purpose:
 * `RandomAccessFile` cannot read through a `ContentResolver`.
 */
private fun localFilePath(uri: String): String? {
    if (uri.isBlank()) return null
    val path = when {
        uri.startsWith("file://") -> uri.removePrefix("file://")
        uri.startsWith("file:") -> uri.removePrefix("file:")
        uri.contains("://") -> return null
        else -> uri
    }
    return path.takeIf { it.isNotBlank() && !it.contains("://") }
}
