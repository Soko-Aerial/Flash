package com.transfer.flash.ui.shims

import kotlin.time.TimeSource

/**
 * Thrown by [FlashProgressiveReader] when the bytes it was asked for have not arrived within its
 * bounded wait.
 *
 * The Android `DataSource` maps this to a **plain `IOException`**, because
 * `DefaultLoadErrorHandlingPolicy` backs off and retries an `IOException` but never retries a
 * `DataSourceException.isCausedByPositionOutOfRange` — so "not yet" must never be dressed up as
 * "this file is broken".
 */
public class FlashProgressiveUnavailable(
    /** The file offset the caller asked for. */
    public val position: Long,
    /** How far the verified, hole-free prefix had got when the wait expired. */
    public val contiguous: Long,
) : Exception("media not readable at $position yet (verified prefix $contiguous)")

/**
 * Thrown when the transfer behind the file has stopped for good — failed, cancelled, or its row is
 * gone — and the bytes at [position] will never arrive.
 *
 * This is deliberately **not** [FlashProgressiveUnavailable]: "not yet" is retryable and a player
 * backs off, while a stopped transfer must surface an error instead of polling out its budget and
 * then playing whatever zeros happen to be on disk. The Android `DataSource` maps it to Media3's
 * one non-retryable shape (`DataSourceException.POSITION_OUT_OF_RANGE`).
 */
public class FlashProgressiveTerminal(
    /** The file offset the caller asked for. */
    public val position: Long,
    /** How far the verified, hole-free prefix had got when the transfer stopped. */
    public val contiguous: Long,
) : Exception("media at $position will never become readable (verified prefix $contiguous)")

/**
 * Thrown by [flashSleepMillis] when its thread is interrupted (the player is being released).
 *
 * It exists so an interruption cannot be mistaken for a read error: the reader turns it into a clean
 * end of read, and the Android `DataSource` never wraps it as a retryable `IOException`.
 */
public class FlashProgressiveInterrupted : Exception("progressive read interrupted")

/** Origin for [flashMonotonicNowMs]; a module-level mark is created once, never per call. */
private val flashMonotonicOrigin = TimeSource.Monotonic.markNow()

/** Monotonic milliseconds for [FlashProgressiveReader]'s default clock. */
public fun flashMonotonicNowMs(): Long = flashMonotonicOrigin.elapsedNow().inWholeMilliseconds

/**
 * Turns "a file that is still arriving" into a blocking `read` a player can use (Task 4).
 *
 * Synchronous by design: it is called from Media3's loader thread, never the main thread, so it may
 * block — but only for bounded periods ([readTimeoutMs] at most), and only while the transfer is
 * genuinely still moving. A reader that returned 0 for "nothing here yet" would make the player
 * spin; one that returned -1 would make it believe the file ended. So a hole is a *wait*, and only
 * a timeout, a terminal transfer or a real EOF ends the read.
 *
 * Media3 re-opens the `DataSource` for every load, but the reader lives in the DataSource, so this
 * class holds no per-load state except the scratch buffer used to honour
 * [FlashProgressiveMedia.readAt]'s "always writes at index 0" contract.
 */
public class FlashProgressiveReader(
    private val media: FlashProgressiveMedia,
    private val readTimeoutMs: Long = 2_000L,
    private val pollMs: Long = 40L,
    private val nowMs: () -> Long = ::flashMonotonicNowMs,
    private val sleepMs: (Long) -> Unit = ::flashSleepMillis,
) {

    /** Set by [close] (or by the viewer disposing the surface) to end any wait in progress. */
    @Volatile
    private var closed: Boolean = false

    /** Reused so a per-read allocation does not churn the loader thread. Grown on demand. */
    private var scratch: ByteArray = ByteArray(0)

    public val isClosed: Boolean
        get() = closed

    /**
     * Reads up to [length] bytes at [position] into [into] starting at [offset].
     *
     * @return a positive count, `0` only when [length] is 0 (Media3's own `DataReader` contract: a
     * zero-length request is satisfied by zero bytes, never by end-of-input), or -1 at end of file /
     * after [close] / when the thread is interrupted.
     * **Never 0 for a positive [length]**: a player treats 0 as "no progress" and would spin.
     * @throws FlashProgressiveUnavailable when the bytes are still missing after [readTimeoutMs].
     * @throws FlashProgressiveTerminal when the transfer stopped and the bytes will never arrive.
     */
    public fun read(position: Long, into: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        if (position < 0L) return -1
        val deadline = nowMs() + readTimeoutMs.coerceAtLeast(0L)
        while (true) {
            if (closed) return -1
            val total = media.totalBytes
            if (position >= total) return -1
            val available = media.contiguousBytes().coerceIn(0L, total)
            if (position < available) {
                val want = minOf(length.toLong(), available - position).toInt()
                if (want > 0) {
                    if (scratch.size < want) scratch = ByteArray(want)
                    val read = media.readAt(position, scratch, want)
                    if (read > 0) {
                        scratch.copyInto(into, offset, startIndex = 0, endIndex = read)
                        return read
                    }
                    if (read < 0) return -1
                    // read == 0: the file handle had nothing even though the frontier says it should
                    // — fall through to the wait instead of reporting a zero-length read.
                }
            }
            // A failed, cancelled or dismissed transfer will never grow: end the playback instead of
            // burning the timeout and then reading a hole as if it were media. Checked only once the
            // verified prefix cannot satisfy the request, so already-received bytes still play.
            if (!media.isComplete() && media.isTerminal()) {
                throw FlashProgressiveTerminal(position, available)
            }
            if (nowMs() >= deadline) throw FlashProgressiveUnavailable(position, available)
            try {
                sleepMs(pollMs.coerceAtLeast(1L))
            } catch (interrupted: FlashProgressiveInterrupted) {
                // The player is being released. Mark the reader closed and let the DataSource map
                // this to a non-retryable abort; it is neither "not yet" nor a broken file.
                closed = true
                throw interrupted
            }
        }
    }

    /**
     * Ends any wait in progress. The media itself is **not** closed: the viewer owns its lifetime
     * (it opened the file handle and outlives individual DataSources).
     */
    public fun close() {
        closed = true
    }
}
