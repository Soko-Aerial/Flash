package com.transfer.flash.transfer

import android.content.Context
import android.net.Uri
import com.transfer.flash.core.transfer.FlashTransferRepository
import com.transfer.flash.core.transfer.RealFlashTransferRepository
import com.transfer.flash.core.transfer.ReceiveAvailability
import com.transfer.flash.core.transfer.model.FlashTransfer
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
 * feature a JVM unit test can reach without a file, so it lives here as data-free predicates
 * instead of hiding inside an Android-only function.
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
     * A source may be served while the row is [FlashTransferState.Transferring] **or** paused.
     *
     * Paused is included on purpose: a viewer that is already open must keep reading the verified
     * prefix after the user pauses the transfer (the file is intact and a resume may continue it).
     * A *tap* on a paused card still resumes instead of opening the viewer — that is
     * [shouldStreamOnTap], and the two are deliberately different questions.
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

    /**
     * The narrower question a *card tap* asks: only a transfer that is actually moving may open the
     * progressive viewer. A paused card's affordance is "Tap to resume", and a failed/cancelled row
     * has nothing to play. Kept next to [shouldStream] so the two cannot silently drift apart.
     */
    fun shouldStreamOnTap(
        direction: FlashTransferDirection,
        state: FlashTransferState,
        mime: String?,
        fileName: String,
    ): Boolean = state == FlashTransferState.Transferring &&
        shouldStream(direction, state, mime, fileName)

    /**
     * A receive that finished while a viewer was open has moved its file into the published folder.
     * A viewer restored from saved state (a rotation) still holds the old partial path; the settled
     * row is the only way to find the final file, so it is served as a plain (complete) source.
     */
    fun shouldServeSettled(state: FlashTransferState): Boolean = state == FlashTransferState.Completed

    /**
     * Whether a probed file may be handed to a player (ERROR-1072).
     *
     * Only a **positive** answer streams: `moov` fully readable and ahead of any `mdat`. `NotYet`
     * used to be accepted, but with several streams chunk 0 can still be missing while later chunks
     * land, so `NotYet(8)` says nothing about the layout and a camera (`moov`-last) file slipped
     * through. The caller re-probes as the frontier grows. A settled (Completed) file is whole, so
     * the ordinary demuxer can read any layout and no probe is needed.
     */
    fun acceptsProbe(moov: Moov?, settled: Boolean): Boolean = settled || moov is Moov.Ready
}

/** The two repository questions [AndroidProgressiveMedia] asks, as a seam a unit test can fake. */
internal interface ProgressiveReceiveStatus {
    fun receiveTransferState(transferId: String): FlashTransferState?
    fun receiveAvailability(transferId: String): ReceiveAvailability?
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
 *
 * The instance is **reference counted** because two owners can ask for the same transfer: the card's
 * tap probe and the viewer page. Each `progressiveMediaFor` call hands out one reference and every
 * owner must [close] exactly once; the handle is released when the last one does.
 */
internal class AndroidProgressiveMedia(
    private val status: ProgressiveReceiveStatus,
    private val transferId: String,
    private val file: RandomAccessFile,
    override val totalBytes: Long,
    override val playableUri: String? = null,
) : FlashProgressiveMedia {

    private val ioLock = Any()

    /**
     * One per handed-out owner. Starts at 1 for the creator. Read and written **only** under
     * [ProgressiveMediaRegistry]'s lock (ERROR-1072 follow-up, finding 6): the decrement to zero and
     * the registry removal are one step, so `acquire` can never hand out a handle that is closing.
     */
    internal var references: Int = 1

    @Volatile
    private var closed: Boolean = false

    /**
     * Last answer from the repository. The bitfield only grows, so a momentarily missing availability
     * (a lock-order window, or the row being re-created) must not rewind the player to byte 0.
     */
    @Volatile
    private var lastContiguous: Long = 0L

    /**
     * Once the row is observed as Completed the file is whole and the row may be dismissed from
     * `activeTransfers` moments later (history clearing). Remembering completion stops a reader that
     * is still playing from falling back to a stale frontier and timing out on a complete file.
     *
     * It is latched **only** from the row state, never from `availability.complete`: that bitfield
     * says every chunk arrived, not that the whole-file digest matched. A `MISMATCH` moves the row to
     * Failed after the last chunk, and latching there would keep serving the discarded bytes.
     */
    @Volatile
    private var everComplete: Boolean = false

    /** Adds one owner; the returned instance is the same handle and must be closed by the caller. */
    fun retain(): AndroidProgressiveMedia = ProgressiveMediaRegistry.retain(this)

    override fun contiguousBytes(): Long {
        if (everComplete) return totalBytes
        when (status.receiveTransferState(transferId)) {
            FlashTransferState.Completed -> {
                everComplete = true
                lastContiguous = totalBytes
                return totalBytes
            }
            // The row is gone (dismissed from history). Do not rewind and do not invent progress;
            // isTerminal() turns this into a hard stop once the prefix cannot satisfy a read.
            null -> return lastContiguous.coerceAtMost(totalBytes)
            else -> Unit
        }
        val availability = status.receiveAvailability(transferId)
            ?: return lastContiguous.coerceAtMost(totalBytes)
        if (availability.contiguousBytes > lastContiguous) lastContiguous = availability.contiguousBytes
        return lastContiguous.coerceAtMost(totalBytes)
    }

    override fun isComplete(): Boolean =
        everComplete || status.receiveTransferState(transferId) == FlashTransferState.Completed

    override fun isTerminal(): Boolean {
        if (everComplete) return false
        return when (status.receiveTransferState(transferId)) {
            FlashTransferState.Failed, FlashTransferState.Cancelled -> true
            // No row at all: the transfer was dismissed or never existed here, so no more bytes can
            // be promised. Without this a reader waits its full budget on a file nobody is writing.
            null -> true
            else -> false
        }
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
        // The registry decides, under its lock, whether this was the last reference and removes the
        // handle from the cache in the same step. A double close of the final reference is a no-op.
        if (!ProgressiveMediaRegistry.releaseReference(transferId, this)) return
        synchronized(ioLock) {
            if (closed) return
            closed = true
            runCatching { file.close() }
        }
    }
}

/**
 * Keeps one [AndroidProgressiveMedia] per transfer id (Task 4).
 *
 * `FlashConversationScreen` asks for a source to decide whether the card's tap can play, and the
 * viewer then asks again for the page it opens. Without this cache that second ask would open a
 * second file descriptor; with it, both calls share one handle — each holding its own reference —
 * and the handle closes when the last owner disposes.
 */
internal object ProgressiveMediaRegistry {

    private val lock = Any()
    private val open = mutableMapOf<String, AndroidProgressiveMedia>()

    /**
     * A new reference for [transferId], or null. The caller must close it. A handle whose last
     * reference is being released is never returned: both transitions happen under [lock].
     */
    fun acquire(transferId: String): AndroidProgressiveMedia? = synchronized(lock) {
        open[transferId]?.takeIf { it.references > 0 }?.also { it.references++ }
    }

    /** Adds one owner to [media]; the same instance is returned. */
    fun retain(media: AndroidProgressiveMedia): AndroidProgressiveMedia = synchronized(lock) {
        check(media.references > 0) { "retain() on a released progressive handle" }
        media.references++
        media
    }

    /** Returns a reference owning [transferId]; the loser (if any) is closed here. */
    fun put(transferId: String, media: AndroidProgressiveMedia): AndroidProgressiveMedia {
        val winner = synchronized(lock) {
            val existing = open[transferId]?.takeIf { it.references > 0 }
            if (existing != null) {
                existing.references++
                existing
            } else {
                open[transferId] = media
                media
            }
        }
        if (winner !== media) media.close()
        return winner
    }

    /**
     * Drops one reference of [media]. True exactly once: when this call released the last one, in
     * which case the handle has also left the cache and the caller must close the file.
     */
    fun releaseReference(transferId: String, media: AndroidProgressiveMedia): Boolean = synchronized(lock) {
        if (media.references <= 0) return@synchronized false
        media.references--
        if (media.references > 0) return@synchronized false
        if (open[transferId] === media) open.remove(transferId)
        true
    }

    /** Test seam: how many transfer handles are open right now. */
    fun openCount(): Int = synchronized(lock) { open.size }
}

/** One row that may back a progressive source, resolved by id first and then by path. */
internal data class ProgressiveRowMatch(
    val transferId: String,
    val localPath: String,
    val direction: FlashTransferDirection,
    val state: FlashTransferState,
    val fileName: String,
)

/**
 * Finds the receive row behind a viewer request.
 *
 * The id is authoritative when present: a viewer restored from saved state after a rotation holds
 * the path the file had while it was arriving, and the row now points at the published final file.
 * The path comparison is the fallback for hosts that only know the uri.
 */
internal fun resolveProgressiveRow(
    rows: List<FlashTransfer>,
    requestedPath: String,
    transferId: String?,
): ProgressiveRowMatch? {
    val receiving = rows.filter { it.direction == FlashTransferDirection.Receiving }
    val byId = transferId
        ?.takeIf { it.isNotBlank() }
        ?.let { id -> receiving.firstOrNull { it.id.value == id } }
    val match = byId ?: receiving.firstOrNull { row ->
        val path = row.localPath?.let(::localFilePath) ?: return@firstOrNull false
        normalizeLocalPath(path) == requestedPath
    } ?: return null
    val path = match.localPath?.let(::localFilePath) ?: return null
    return ProgressiveRowMatch(
        transferId = match.id.value,
        localPath = path,
        direction = match.direction,
        state = match.state,
        fileName = match.fileName,
    )
}

/**
 * Builds the progressive source for [uri] when — and only when — every precondition holds.
 *
 * **Blocks on file I/O and an MP4 box probe: call it from `Dispatchers.IO`, never from a Compose
 * composition or the main thread.**
 *
 * Returns null (never throws) for: no transfer repository yet, a non-receive row, a non-video or
 * non-MP4 file, a row that already failed or was cancelled, a path that is not a plain file, no
 * verified chunk metadata yet, or an MP4 whose `moov` is behind its media data. Null means
 * "Download-Only": the card keeps the behaviour it had before this feature existed.
 *
 * A settled (Completed) row is served **only** when its current path differs from the requested one:
 * that is the restored-viewer-after-rotation case, where the partial path no longer exists. Normal
 * completed playback keeps the ordinary file player.
 */
internal fun progressiveMediaFor(
    // The host seam passes the Context so a future content:// receive path can resolve a descriptor;
    // the direct receive writes to a plain file, so nothing here needs it yet.
    @Suppress("UNUSED_PARAMETER") context: Context,
    repo: FlashTransferRepository?,
    uri: String,
    transferId: String? = null,
): FlashProgressiveMedia? {
    val real = repo as? RealFlashTransferRepository ?: return null
    val requestedPath = localFilePath(uri)?.let(::normalizeLocalPath)
    // An id-only request (the viewer's rotation-safe lookup) is allowed; a request with neither a
    // usable path nor an id can never resolve a row.
    if (requestedPath == null && transferId.isNullOrBlank()) return null
    val match = resolveProgressiveRow(real.activeTransfers.value, requestedPath.orEmpty(), transferId)
        ?: return null
    val currentPath = match.localPath
    // The transfer row carries no MIME, so the container is decided from its file name; the chat card
    // already resolved the MIME when it built the bubble.
    val streamable = ProgressiveMediaPolicy.shouldStream(
        match.direction,
        match.state,
        mime = null,
        fileName = match.fileName,
    )
    val settledMove = ProgressiveMediaPolicy.shouldServeSettled(match.state) &&
        (requestedPath == null || normalizeLocalPath(currentPath) != requestedPath)
    if (!streamable && !settledMove) return null

    ProgressiveMediaRegistry.acquire(match.transferId)?.let { return it }

    val file = runCatching { RandomAccessFile(currentPath, "r") }.getOrNull() ?: return null
    val availability = if (streamable) {
        runCatching { real.receiveAvailability(match.transferId) }.getOrNull()
    } else {
        null
    }
    val totalBytes = if (streamable) {
        // No verified layout yet (nothing has been ACKed): there is nothing safe to serve.
        availability?.totalBytes?.takeIf { it > 0L } ?: run {
            runCatching { file.close() }
            return null
        }
    } else {
        runCatching { file.length() }.getOrDefault(0L).takeIf { it > 0L } ?: run {
            runCatching { file.close() }
            return null
        }
    }
    val media = AndroidProgressiveMedia(
        status = object : ProgressiveReceiveStatus {
            override fun receiveTransferState(transferId: String): FlashTransferState? =
                real.receiveTransferState(transferId)

            override fun receiveAvailability(transferId: String): ReceiveAvailability? =
                real.receiveAvailability(transferId)
        },
        transferId = match.transferId,
        file = file,
        totalBytes = totalBytes,
        playableUri = currentPath,
    )
    // moov-last (most camera MP4s) can never start progressively, and a container this walk cannot
    // parse must not be handed to a player that would then fail on the first frame. Only a positive
    // `Ready` streams (ERROR-1072): `NotYet` means "probe again once more has arrived", and the
    // viewer does exactly that while it shows its waiting state. A settled move is a whole file:
    // the ordinary demuxer reads any layout, so it is not probed at all.
    val moov = if (settledMove && !streamable) null else runCatching { Mp4BoxIndex.probe(media) }.getOrNull()
    if (!ProgressiveMediaPolicy.acceptsProbe(moov, settled = settledMove && !streamable)) {
        media.close()
        return null
    }
    return ProgressiveMediaRegistry.put(match.transferId, media)
}

/**
 * The filesystem path behind [uri], percent-decoded, or null when it is not a plain file.
 *
 * A receive's `localPath` is an absolute path today, but a `file:` URI form is accepted so a host
 * that normalises it later does not silently lose the feature. The same path can arrive as
 * `/a b.mp4` or `/a%20b.mp4` depending on the layer that built it, so both are decoded before they
 * are compared. `content://` is refused on purpose: `RandomAccessFile` cannot read through a
 * `ContentResolver`.
 */
internal fun localFilePath(uri: String): String? {
    if (uri.isBlank()) return null
    val path = when {
        uri.startsWith("file://") -> uri.removePrefix("file://")
        uri.startsWith("file:") -> uri.removePrefix("file:")
        uri.contains("://") -> return null
        else -> uri
    }
    if (path.isBlank() || path.contains("://")) return null
    return normalizeLocalPath(path)
}

/** Percent-decodes and slash-normalises a local path so two spellings of one file compare equal. */
internal fun normalizeLocalPath(path: String): String {
    val decoded = runCatching { Uri.decode(path) }.getOrNull() ?: path
    return decoded.replace('\\', '/').trimEnd('/')
}
