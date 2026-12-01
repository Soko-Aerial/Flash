package com.transfer.flash.ui.shims

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Incremental, pitch-preserving WSOLA time-stretching over interleaved 16-bit PCM.
 *
 * Why this exists: the desktop voice-note player used to decode the whole recording into a `ByteArray`
 * (up to `MAX_PCM_BYTES` = 32 MB), stretch it into a second full-size array, and build a fresh `Clip`
 * every time the speed pill changed. That is three copies of the file in RAM and a full re-decode on a
 * UI tap. This class is the streaming replacement: it holds a fixed window of history, carries its
 * overlap state across [process] calls, and a speed change applies on the very next synthesis hop
 * without seeking, rebuilding or remembering anything about the file.
 *
 * Shape of the algorithm (mirrors the offline `timeScalePcm` helper, which stays for the tests):
 * - The output is emitted in synthesis hops of [windowFrames] / 2 frames. The first half of every hop
 *   is an overlap-add crossfade between the previous window's tail and the newly chosen window; the
 *   second half is the natural continuation and becomes the next hop's crossfade partner. Unlike the
 *   offline helper, each frame is emitted exactly once — a sink cannot be rewound — so the tail is
 *   carried in state rather than copied into a pre-allocated output array.
 * - The input position advances by `hop * speed` per hop, accumulated as a `Double` so fractional
 *   speeds (1.5x) do not drift by a fraction per hop and slowly slip out of alignment.
 * - Before each hop the input position is nudged by at most ±search radius to whichever candidate
 *   maximises cross-correlation with the already-written tail. That is what keeps the pitch intact and
 *   the waveform phase-continuous instead of clicking every hop.
 *
 * At exactly 1.0x the class emits the input verbatim, after any pending transition overlap (see
 * [emitDirect]). A hop-based synthesis would
 * have to hold back a full window of lookahead and could never return the same samples it was given —
 * and the identity contract ("1.0x is the file") is what the old `Clip` path guaranteed, so it is kept.
 *
 * Memory: the input ring is bounded by the caller's block size plus one window plus the search radius
 * (see [retainedInputFrames]); the output is whatever array the caller hands in (recommended size
 * [outputCapacityFrames]). Nothing here grows with the length of the recording.
 *
 * Not thread-safe. One instance belongs to one playback thread.
 */
public class StreamingWsola(
    channels: Int,
    sampleRateHz: Int,
) {
    private val ch: Int = channels.coerceAtLeast(1)
    private val rate: Int = sampleRateHz.coerceAtLeast(1_000)

    /** Synthesis window, ~24 ms rounded to an even frame count. */
    public val windowFrames: Int = ((rate * 0.024).roundToInt() and 1.inv()).coerceIn(64, 8_192)

    /** Frames produced per hop; also the crossfade length. */
    private val hop: Int = (windowFrames / 2).coerceAtLeast(16)

    /** Maximum ± offset, in frames, that correlation may move a window; ~6 ms. */
    private val searchRadius: Int = ((rate * 0.006).roundToInt()).coerceIn(1, (hop / 2).coerceAtLeast(1))

    /**
     * Recommended output array size in frames for one [process] call with a [SUGGESTED_INPUT_BLOCK]
     * input block. A smaller array that still holds one hop ([windowFrames] / 2 frames) is safe —
     * [process] stops at a hop boundary and keeps the un-emitted input buffered — but it wastes a
     * round-trip, and anything shorter than one hop can never make progress.
     */
    public val outputCapacityFrames: Int = SUGGESTED_INPUT_BLOCK * 2

    private var speed: Double = 1.0

    /**
     * Interleaved input; frames `[0, bufFrames)` are live and `buffer[0]` is the frame at
     * [bufBaseFrame].
     */
    private var buffer: ShortArray = ShortArray(initialBufferFrames() * ch)
    private var bufFrames: Int = 0
    private var bufBaseFrame: Long = 0L

    /** Analysis position, in stream frames from the last [reset]. */
    private var anaPos: Double = 0.0

    /** Stream frame index of the last [reset]; [mediaPositionFrames] is relative to it. */
    private var baseFrame: Long = 0L

    /** The previous window's second half: the frames the next hop crossfades against. */
    private val overlap: ShortArray = ShortArray(hop * ch)
    private var overlapFill: Int = 0
    private var directOverlapOffset: Int = 0

    /**
     * True after a switch from a stretched speed back to 1x while a stretched overlap is pending: the
     * first direct frame must first be moved (by at most ±[searchRadius]) to the candidate that best
     * correlates with that overlap, exactly as every stretched hop is. Without it the crossfade mixes
     * two arbitrary phases of the same tone and, at half a period apart, cancels them (a comb-filtered
     * hop; TGFIX voice finding 7).
     */
    private var alignPending: Boolean = false

    private val identity: Boolean
        get() = abs(speed - 1.0) < 1e-6

    /**
     * Media frame most recently synthesised (the analysis position), relative to the last [reset].
     *
     * This is what the player reports as its position: unlike the reader's byte/frame count it already
     * excludes the input that has been read but not yet turned into output, so seeking and pausing
     * report where the sound is rather than where the file pointer is. It can still lead the audible
     * sample by at most one sink buffer, which is the usual scrub-bar tolerance.
     */
    internal val mediaPositionFrames: Long
        get() = baseFrame + minOf(anaPos.toLong(), bufBaseFrame + bufFrames)

    /** Frames still held for the next hop. Bounded; exposed so a test can prove it never grows. */
    internal val retainedInputFrames: Int
        get() = bufFrames

    /**
     * Sets the playback speed, clamped to 0.5..3.0 (non-finite values mean 1x).
     *
     * Takes effect on the next hop and never resets alignment state, so a speed change while playing
     * is continuous: the analysis position is already in stream coordinates.
     */
    public fun setSpeed(speed: Float) {
        val requested = if (speed.isNaN() || speed.isInfinite()) 1.0 else speed.toDouble()
        val wasDirect = identity
        this.speed = requested.coerceIn(0.5, 3.0)
        if (wasDirect && !identity) clearOverlap()
        alignPending = !wasDirect && identity && overlapFill > 0 && directOverlapOffset == 0
    }

    /**
     * Clears every hop-alignment and buffer state, optionally declaring the media frame the next
     * [process] output starts at (a seek target, so positions stay in media time).
     *
     * The speed is deliberately kept: a player that seeks during 1.5x playback keeps playing at 1.5x.
     */
    public fun reset(startFrame: Long = 0L) {
        bufFrames = 0
        bufBaseFrame = 0L
        anaPos = 0.0
        baseFrame = startFrame.coerceAtLeast(0L)
        clearOverlap()
    }

    /**
     * Consumes [inputFrames] frames from [input] (interleaved) and writes up to `output.size / channels`
     * frames into [output]; returns the frames written.
     *
     * Invariant: the returned count may be less than `inputFrames / speed`. A hop needs a whole window
     * of buffered input, and the output array may be too small for another hop, so the caller simply
     * feeds more and calls again. All input is taken — never dropped.
     */
    public fun process(inputFrames: Int, input: ShortArray, output: ShortArray): Int {
        val frames = inputFrames.coerceIn(0, input.size / ch)
        if (frames > 0) {
            ensureCapacity(bufFrames + frames)
            System.arraycopy(input, 0, buffer, bufFrames * ch, frames * ch)
            bufFrames += frames
        }
        val capacity = output.size / ch
        if (capacity <= 0) return 0
        return if (identity) emitDirect(output, capacity) else emitHops(output, capacity)
    }

    /**
     * Flushes buffered input after EOF, including clips shorter than a synthesis window. The last
     * partial window copies short sections at the selected rate and retains the previous overlap
     * for the first section, so there is no full-window lookahead requirement at the end.
     */
    internal fun finish(output: ShortArray): Int {
        val capacity = output.size / ch
        if (!identity) {
            val hops = emitHops(output, capacity)
            if (hops > 0) return hops
            return emitEnding(output, capacity)
        }
        return emitDirect(output, capacity, final = true)
    }

    // ---------------------------------------------------------------- internals

    private fun initialBufferFrames(): Int = windowFrames * 2 + searchRadius * 2 + SUGGESTED_INPUT_BLOCK

    private fun ensureCapacity(frames: Int) {
        val needed = frames * ch
        if (needed <= buffer.size) return
        var size = buffer.size
        while (size < needed) size *= 2
        buffer = buffer.copyOf(size)
    }

    /** 1.0x, or the last partial EOF window: resume direct samples through the remaining overlap. */
    private fun emitDirect(output: ShortArray, capacity: Int, final: Boolean = false): Int {
        if (alignPending && !alignDirectStart(final)) return 0
        val start = (anaPos.toLong() - bufBaseFrame).coerceIn(0L, bufFrames.toLong()).toInt()
        val available = bufFrames - start
        val frames = minOf(available, capacity)
        if (frames <= 0) return 0
        writeDirect(start, frames, output)
        anaPos = (bufBaseFrame + start + frames).toDouble()
        discardBefore(anaPos.toLong())
        return frames
    }

    /**
     * Moves [anaPos] to the direct start that best continues the pending overlap. Returns false when
     * the whole search range is not buffered yet (the caller feeds more and calls again); at EOF it
     * searches whatever is buffered instead of waiting for input that will never come.
     */
    private fun alignDirectStart(final: Boolean): Boolean {
        val nominal = (anaPos.toLong() - bufBaseFrame).coerceIn(0L, bufFrames.toLong()).toInt()
        if (!final && nominal + searchRadius + hop > bufFrames) return false
        alignPending = false
        val minDelta = maxOf(-searchRadius, -nominal)
        val maxDelta = minOf(searchRadius, bufFrames - hop - nominal)
        if (maxDelta < minDelta) return true
        val firstValid = hop - overlapFill
        var bestDelta = if (minDelta <= 0 && maxDelta >= 0) 0 else minDelta
        var bestScore = Long.MIN_VALUE
        val step = (hop / 24).coerceAtLeast(1)
        var delta = minDelta
        while (delta <= maxDelta) {
            val candidate = nominal + delta
            var score = 0L
            var i = firstValid
            while (i < hop) {
                score += overlap[i * ch].toLong() * buffer[(candidate + i) * ch].toLong()
                i += step
            }
            if (score > bestScore || (score == bestScore && abs(delta) < abs(bestDelta))) {
                bestScore = score
                bestDelta = delta
            }
            delta++
        }
        anaPos = (bufBaseFrame + nominal + bestDelta).toDouble()
        return true
    }

    private fun emitEnding(output: ShortArray, capacity: Int): Int {
        val end = bufBaseFrame + bufFrames
        val start = (anaPos.toLong() - bufBaseFrame).coerceIn(0L, bufFrames.toLong()).toInt()
        val remaining = ceil((end - anaPos) / speed).toInt().coerceAtLeast(0)
        val frames = minOf(capacity, hop, remaining, bufFrames - start)
        if (frames <= 0) return 0
        val source = if (speed > 1.0 && frames == remaining) bufFrames - frames else start
        writeDirect(source, frames, output)
        anaPos = minOf(end.toDouble(), anaPos + frames * speed)
        discardBefore(anaPos.toLong())
        return frames
    }

    private fun writeDirect(start: Int, frames: Int, output: ShortArray) {
        val blendFrames = if (overlapFill > 0) minOf(frames, hop - directOverlapOffset) else 0
        if (blendFrames > 0) {
            mixOverlap(start, output, 0, blendFrames, directOverlapOffset)
            directOverlapOffset += blendFrames
            if (directOverlapOffset == hop) clearOverlap()
        }
        System.arraycopy(buffer, (start + blendFrames) * ch, output, blendFrames * ch, (frames - blendFrames) * ch)
    }

    private fun emitHops(output: ShortArray, capacity: Int): Int {
        var written = 0
        while (written + hop <= capacity) {
            val nominal = anaPos.toLong()
            val nominalIdx = nominal - bufBaseFrame
            if (nominalIdx < 0L) break
            if (nominalIdx + windowFrames > bufFrames) break // need the whole window before hopping
            val nominalFrame = nominalIdx.toInt()

            val minDelta = maxOf(-searchRadius, -nominalFrame)
            val maxDelta = minOf(searchRadius, bufFrames - windowFrames - nominalFrame)
            var bestDelta = if (minDelta <= 0 && maxDelta >= 0) 0 else minDelta
            if (maxDelta >= minDelta && overlapFill > 0) {
                var bestScore = Long.MIN_VALUE
                val step = (hop / 24).coerceAtLeast(1)
                var delta = minDelta
                while (delta <= maxDelta) {
                    val candidate = nominalFrame + delta
                    var score = 0L
                    var i = 0
                    while (i < hop) {
                        score += overlap[i * ch].toLong() * buffer[(candidate + i) * ch].toLong()
                        i += step
                    }
                    if (score > bestScore || (score == bestScore && abs(delta) < abs(bestDelta))) {
                        bestScore = score
                        bestDelta = delta
                    }
                    delta++
                }
            }

            val src = (nominalFrame + bestDelta).coerceIn(0, bufFrames - windowFrames)
            if (overlapFill > 0) {
                mixOverlap(src, output, written, hop, overlapOffset = 0)
            } else {
                System.arraycopy(buffer, src * ch, output, written * ch, hop * ch)
            }

            // The natural continuation of the window we just used becomes the next crossfade partner.
            captureOverlap(endFrame = src + windowFrames, available = windowFrames)
            written += hop
            anaPos += hop * speed
            discardBefore(anaPos.toLong() - searchRadius)
        }
        return written
    }

    private fun mixOverlap(
        sourceFrame: Int,
        output: ShortArray,
        outputFrame: Int,
        frames: Int,
        overlapOffset: Int,
    ) {
        val firstValid = hop - overlapFill
        for (i in 0 until frames) {
            val fadeFrame = overlapOffset + i
            val sourceWeight = if (fadeFrame < firstValid) 1.0 else (fadeFrame + 1).toDouble() / hop
            val out = (outputFrame + i) * ch
            val src = (sourceFrame + i) * ch
            for (channel in 0 until ch) {
                val value = overlap[fadeFrame * ch + channel] * (1.0 - sourceWeight) +
                    buffer[src + channel] * sourceWeight
                output[out + channel] = value.roundToLong().coerceIn(MIN_SHORT, MAX_SHORT).toShort()
            }
        }
    }

    private fun clearOverlap() {
        overlap.fill(0)
        overlapFill = 0
        directOverlapOffset = 0
        alignPending = false
    }

    /**
     * Stores the last `min(hop, available)` frames ending at [endFrame] right-aligned in [overlap].
     *
     * Right alignment matters: index `k` of [overlap] must line up with index `k` of the next
     * candidate window so correlation compares like with like. A short tail (only possible at the very
     * start of a segment) leaves zeros in front, which contribute nothing to any candidate's score.
     */
    private fun captureOverlap(endFrame: Int, available: Int) {
        val count = minOf(hop, available)
        overlap.fill(0, 0, (hop - count) * ch)
        directOverlapOffset = 0
        if (count <= 0) {
            overlapFill = 0
            return
        }
        System.arraycopy(
            buffer,
            (endFrame - count) * ch,
            overlap,
            (hop - count) * ch,
            count * ch,
        )
        overlapFill = count
    }

    /** Drops every frame before [frame] (stream coordinates); compaction keeps indexing simple. */
    private fun discardBefore(frame: Long) {
        val drop = (frame - bufBaseFrame).coerceIn(0L, bufFrames.toLong()).toInt()
        if (drop <= 0) return
        System.arraycopy(buffer, drop * ch, buffer, 0, (bufFrames - drop) * ch)
        bufFrames -= drop
        bufBaseFrame += drop
    }

    private companion object {
        /**
         * The block size the player feeds. It also sets the recommended output size: two blocks is
         * enough for 3x playback to keep the pipe full without ever holding a second copy of anything.
         */
        const val SUGGESTED_INPUT_BLOCK = 4_096

        const val MIN_SHORT = -32_768L
        const val MAX_SHORT = 32_767L
    }
}
