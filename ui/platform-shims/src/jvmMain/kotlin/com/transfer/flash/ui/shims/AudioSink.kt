package com.transfer.flash.ui.shims

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/**
 * The playback end of the voice-note pipe: a bounded, streaming PCM sink.
 *
 * It exists so the player never needs a `Clip` (which requires the whole recording in memory before
 * the first sample plays) and so the tests can drive playback with a fake on a machine with no audio
 * device. The interface deliberately has no position or buffer query: a `SourceDataLine`'s own
 * frame position is measured in frames it has drained, which is advisory at best across mixers, and
 * the player derives its position from the media it has synthesised instead.
 */
internal interface AudioSink : AutoCloseable {
    fun start()
    fun stop()
    fun flush()
    fun drain()

    override fun close()

    /** Writes interleaved 16-bit frames; returns false when the line is closed. */
    fun write(samples: ShortArray, offsetFrames: Int, frames: Int): Boolean
}

/**
 * Opens the platform's default output line for [format], or returns null when there is none.
 *
 * Null is the headless case (CI, a locked-down RDP session, a machine with no mixer) and is a normal
 * answer, not an error: the player turns it into "nothing plays" and stops, exactly as the old
 * `Clip` path degraded. The line is opened with a bounded buffer so [AudioSink.write] naturally paces
 * playback instead of accumulating the whole note in the mixer's queue.
 */
internal fun openSourceDataLine(format: AudioFormat): AudioSink? = runCatching {
    val line = AudioSystem.getSourceDataLine(format)
    try {
        line.open(format, SINK_BUFFER_FRAMES * format.frameSize)
        SourceDataLineSink(line, format)
    } catch (t: Throwable) {
        runCatching { line.close() }
        throw t
    }
}.getOrNull()

/** ~170 ms at 48 kHz: enough to absorb scheduling jitter, small enough for a snappy pause. */
private const val SINK_BUFFER_FRAMES = 8_192

private class SourceDataLineSink(
    private val line: SourceDataLine,
    private val format: AudioFormat,
) : AudioSink {

    private val frameSize: Int = format.frameSize
    private var byteBuffer: ByteArray = ByteArray(0)

    @Volatile
    private var closed = false

    override fun start() {
        if (closed) return
        runCatching { if (!line.isRunning) line.start() }
    }

    override fun stop() {
        if (closed) return
        runCatching { line.stop() }
    }

    override fun flush() {
        if (closed) return
        runCatching { line.flush() }
    }

    override fun drain() {
        if (closed) return
        runCatching { line.drain() }
    }

    /** Idempotent: the player may persist this through a `DisposableEffect` and a failed open. */
    override fun close() {
        if (closed) return
        closed = true
        runCatching { line.stop() }
        runCatching { line.flush() }
        runCatching { line.close() }
    }

    override fun write(samples: ShortArray, offsetFrames: Int, frames: Int): Boolean {
        if (closed) return false
        if (frames <= 0 || frameSize <= 0) return true
        val needed = frames * frameSize
        if (byteBuffer.size < needed) byteBuffer = ByteArray(needed)
        val bytes = byteBuffer
        val channels = format.channels
        if (frameSize != channels * 2) return false
        val sampleCount = frames * channels
        var sample = offsetFrames * channels
        for (index in 0 until sampleCount) {
            val value = samples[sample].toInt()
            sample++
            bytes[index * 2] = (value and 0xFF).toByte()
            bytes[index * 2 + 1] = (value shr 8).toByte()
        }
        return runCatching {
            var offset = 0
            while (offset < needed) {
                // A short write is legal (and normal when the buffer is nearly full); keep going so a
                // block is never silently truncated, which would drop audio mid-note.
                val written = line.write(bytes, offset, needed - offset)
                if (written <= 0) return false
                offset += written
            }
            !closed
        }.getOrDefault(false)
    }
}
