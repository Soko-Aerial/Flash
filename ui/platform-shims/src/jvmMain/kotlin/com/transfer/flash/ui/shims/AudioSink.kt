package com.transfer.flash.ui.shims

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/**
 * The playback end of the voice-note pipe: a bounded, streaming PCM sink.
 *
 * It exists so the player never needs a `Clip` (which requires the whole recording in memory before
 * the first sample plays) and so the tests can drive playback with a fake on a machine with no audio
 * device. One playback thread owns the line for its lifetime.
 */
internal interface AudioSink : AutoCloseable {
    fun start()
    fun stop()
    fun flush()

    /** True while accepted audio is in the mixer queue. The player can interrupt the wait. */
    fun hasPendingAudio(): Boolean

    /**
     * Frames accepted by [write] since the last [flush] that have not been heard yet. The player
     * subtracts these from the accepted media position so the scrub bar shows what is audible, not
     * what is queued (ERROR-1081). A sink that cannot tell reports 0, the old "accepted" behaviour.
     */
    fun queuedFrames(): Long = 0L

    override fun close()

    /** Writes currently available interleaved 16-bit frames and returns the number accepted. */
    fun write(samples: ShortArray, offsetFrames: Int, frames: Int): Int
}

/**
 * Opens a bounded default output line for [format]. An unavailable line is reported to the player,
 * which can close the reader and retry on the next play.
 */
internal fun openSourceDataLine(format: AudioFormat): AudioSink {
    val line = AudioSystem.getSourceDataLine(format)
    try {
        line.open(format, SINK_BUFFER_FRAMES * format.frameSize)
        return SourceDataLineSink(line, format)
    } catch (t: Throwable) {
        runCatching { line.close() }
        throw t
    }
}

/**
 * Requested line buffer: 8 192 frames is ~186 ms at 44.1 kHz and ~171 ms at 48 kHz (a mixer may
 * round it). Enough to absorb scheduling jitter, small enough for a snappy pause. This is also how
 * far "accepted" ran ahead of "heard" before [AudioSink.queuedFrames] existed.
 */
private const val SINK_BUFFER_FRAMES = 8_192

internal class SourceDataLineSink(
    private val line: SourceDataLine,
    private val format: AudioFormat,
) : AudioSink {

    private val frameSize: Int = format.frameSize
    private var byteBuffer: ByteArray = ByteArray(0)

    private var closed = false

    /** Frames written since open or the last flush. */
    private var writtenFrames = 0L

    /** `longFramePosition` at open or the last flush: what had been rendered before [writtenFrames]. */
    private var positionBase = runCatching { line.longFramePosition }.getOrDefault(0L)

    override fun start() {
        if (closed) return
        line.start()
    }

    override fun stop() {
        if (closed) return
        line.stop()
    }

    override fun flush() {
        if (closed) return
        line.flush()
        writtenFrames = 0L
        positionBase = runCatching { line.longFramePosition }.getOrDefault(positionBase)
    }

    /**
     * Two independent signals, and "drained" when either says so (ERROR-1080). Buffer occupancy
     * (`bufferSize - available`) is the classic one, but some Linux mixers never report a fully
     * empty buffer, which hung EOF forever. The rendered-frame count (`longFramePosition`) is the
     * other; some mixers leave it at 0, which is why it is not used alone. The minimum is safe in
     * both failure modes; the player also has a time-based fallback for a mixer that breaks both.
     */
    override fun queuedFrames(): Long {
        if (closed) return 0L
        val byOccupancy = ((line.bufferSize - line.available()) / frameSize).toLong().coerceAtLeast(0L)
        val rendered = runCatching { line.longFramePosition - positionBase }.getOrDefault(0L)
        val byPosition = (writtenFrames - rendered).coerceIn(0L, writtenFrames)
        return minOf(byOccupancy, byPosition)
    }

    override fun hasPendingAudio(): Boolean = queuedFrames() > 0L

    /** Idempotent: the player may persist this through a `DisposableEffect` and a failed open. */
    override fun close() {
        if (closed) return
        closed = true
        runCatching { line.stop() }
        runCatching { line.flush() }
        runCatching { line.close() }
    }

    override fun write(samples: ShortArray, offsetFrames: Int, frames: Int): Int {
        check(!closed && line.isOpen) { "Audio output line is closed" }
        val channels = format.channels
        check(frameSize == channels * 2 && frameSize > 0) { "Audio output is not PCM 16-bit" }
        // Java Sound guarantees this many bytes can be written without blocking. Ask once and
        // return any short count to the caller, which owns the unwritten part of the PCM block.
        val availableFrames = minOf(frames, line.available() / frameSize)
        if (availableFrames <= 0) return 0
        val needed = availableFrames * frameSize
        if (byteBuffer.size < needed) byteBuffer = ByteArray(needed)
        val bytes = byteBuffer
        val sampleCount = availableFrames * channels
        var sample = offsetFrames * channels
        for (index in 0 until sampleCount) {
            val value = samples[sample].toInt()
            sample++
            bytes[index * 2] = (value and 0xFF).toByte()
            bytes[index * 2 + 1] = (value shr 8).toByte()
        }
        val accepted = line.write(bytes, 0, needed) / frameSize
        writtenFrames += accepted
        return accepted
    }
}
