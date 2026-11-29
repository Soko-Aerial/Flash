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
     * @return a positive count, or -1 at end of file / after [close] / for a terminal transfer.
     * **Never 0**: a player treats 0 as "no progress" and would spin.
     * @throws FlashProgressiveUnavailable when the bytes are still missing after [readTimeoutMs].
     */
    public fun read(position: Long, into: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0) return -1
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
            // A failed or cancelled transfer will never grow: stop now rather than burn the timeout.
            if (media.isTerminal()) return -1
            if (nowMs() >= deadline) throw FlashProgressiveUnavailable(position, available)
            sleepMs(pollMs.coerceAtLeast(1L))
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
