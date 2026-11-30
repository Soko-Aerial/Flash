package com.transfer.flash.ui.shims

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.UnsupportedAudioFileException
import kotlin.concurrent.withLock
import kotlin.math.roundToInt
import org.jcodec.codecs.aac.AACDecoder
import org.jcodec.common.Codec
import org.jcodec.common.io.NIOUtils
import org.jcodec.containers.mp4.demuxer.MP4Demuxer

@Composable
public actual fun rememberFlashAudioPlayer(uri: String?): FlashAudioPlayer? {
    val player = remember(uri) { uri?.let { JvmAudioPlayer(it) } }
    DisposableEffect(player) {
        onDispose { player?.release() }
    }
    return player
}

/**
 * Streams one bounded PCM block at a time. The worker owns the decoder, time stretcher and mixer.
 * The UI only updates the requested state under [lock], including while an open, seek or read stalls.
 */
internal class JvmAudioPlayer(
    private val uri: String,
    private val readerFactory: (File) -> PcmReader? = ::openPcmReader,
    private val sinkFactory: (AudioFormat) -> AudioSink? = ::openSourceDataLine,
) : FlashAudioPlayer {

    private val lock = ReentrantLock()
    private val work = lock.newCondition()

    private var released = false
    private var wantsPlayback = false
    private var state = FlashAudioPlaybackState.Idle
    private var speed = 1.0f
    private var seekRevision = 0L
    private var pendingSeek: Seek? = null
    private var positionFrames = 0L
    private var sampleRate = 0
    private var totalFrames = -1L
    private var thread: Thread? = null

    override fun play() {
        lock.withLock {
            if (released || wantsPlayback) return
            if (state == FlashAudioPlaybackState.Ended) {
                requestSeekLocked(0L)
            } else if (state == FlashAudioPlaybackState.Failed && pendingSeek == null && positionFrames > 0L) {
                requestSeekLocked(positionMsLocked())
            }
            wantsPlayback = true
            state = FlashAudioPlaybackState.Buffering
            ensureThreadLocked()
            work.signalAll()
        }
    }

    override fun pause() {
        lock.withLock {
            if (released || !wantsPlayback) return
            wantsPlayback = false
            state = FlashAudioPlaybackState.Paused
            work.signalAll()
        }
    }

    override fun seekTo(ms: Long) {
        lock.withLock {
            if (released) return
            requestSeekLocked(ms.coerceAtLeast(0L))
            if (wantsPlayback) {
                state = FlashAudioPlaybackState.Buffering
            } else if (state == FlashAudioPlaybackState.Ended) {
                state = FlashAudioPlaybackState.Paused
            }
            work.signalAll()
        }
    }

    private fun requestSeekLocked(ms: Long) {
        pendingSeek = Seek(++seekRevision, ms)
        if (sampleRate > 0) positionFrames = targetFrame(ms, sampleRate, totalFrames)
    }

    override fun setSpeed(speed: Float) {
        lock.withLock {
            if (released) return
            this.speed = FlashAudioPlayback.clampSpeed(speed)
            work.signalAll()
        }
    }

    override fun positionMs(): Long = lock.withLock { positionMsLocked() }

    private fun positionMsLocked(): Long =
        if (sampleRate > 0) (positionFrames.toDouble() * 1000 / sampleRate).toLong() else pendingSeek?.ms ?: 0L

    override fun isPlaying(): Boolean = playbackState() == FlashAudioPlaybackState.Playing

    override fun playbackState(): FlashAudioPlaybackState = lock.withLock { state }

    override fun release() {
        val worker = lock.withLock {
            if (released) return
            released = true
            wantsPlayback = false
            state = FlashAudioPlaybackState.Idle
            pendingSeek = null
            work.signalAll()
            thread
        }
        // No UI-thread join, sink shutdown or reader close. The worker always closes its own I/O.
        worker?.interrupt()
    }

    internal fun playbackThreadAlive(): Boolean = lock.withLock { thread?.isAlive == true }

    private fun ensureThreadLocked() {
        if (thread != null) return
        val worker = Thread({ runPlayback() }, THREAD_NAME).apply { isDaemon = true }
        thread = worker
        try {
            worker.start()
        } catch (_: Exception) {
            thread = null
            wantsPlayback = false
            state = FlashAudioPlaybackState.Failed
        }
    }

    private fun runPlayback() {
        var reader: PcmReader? = null
        var sink: AudioSink? = null
        var failed = false
        try {
            if (lock.withLock { released }) return
            val file = resolveFile(uri) ?: throw UnsupportedAudioFileException("Voice source is missing")
            val opened = readerFactory(file) ?: throw UnsupportedAudioFileException("Voice source is unreadable")
            reader = opened
            if (lock.withLock { released }) return
            val target = sinkFactory(opened.format) ?: throw LineUnavailableException("No voice output line")
            sink = target
            val session = PlaybackSession(opened, target)
            lock.withLock {
                if (released) return
                sampleRate = session.rate
                totalFrames = session.total
                pendingSeek?.let { positionFrames = targetFrame(it.ms, sampleRate, totalFrames) }
            }
            runPlaybackSession(session)
        } catch (error: Exception) {
            failed = true
            if (!lock.withLock { released }) {
                println("[FlashAudioPlayer] Voice playback unavailable (${error.javaClass.simpleName})")
            }
        } finally {
            runCatching { sink?.close() }
            runCatching { reader?.close() }
            lock.withLock {
                thread = null
                if (!released && failed) {
                    wantsPlayback = false
                    state = FlashAudioPlaybackState.Failed
                }
            }
        }
    }

    private fun runPlaybackSession(session: PlaybackSession) {
        while (true) {
            val command = lock.withLock {
                if (released) return
                PlaybackCommand(wantsPlayback, speed, pendingSeek, seekRevision)
            }
            if (!command.playing && session.running) session.stop()
            val seek = command.seek
            if (seek != null) {
                val target = targetFrame(seek.ms, session.rate, session.total)
                session.seekTo(target)
                lock.withLock {
                    if (!released && pendingSeek == seek) {
                        pendingSeek = null
                        positionFrames = target
                    }
                }
                continue
            }
            if (!command.playing) {
                lock.withLock {
                    while (!released && !wantsPlayback && pendingSeek == null) work.await()
                }
                continue
            }
            if (session.hasOutput) {
                writeOutput(session, command.revision)
                continue
            }

            session.stretcher.setSpeed(command.speed)
            if (session.prepareOutput()) continue

            // All decoded frames reached the mixer. Poll its queue so pause/seek never has to wait
            // for drain() on a stopped line. Only a matching request can publish this completion.
            if (session.sink.hasPendingAudio()) {
                startOutput(session, command.revision)
                awaitMixer()
                continue
            }
            session.stop()
            lock.withLock {
                if (canPlayLocked(command.revision)) {
                    positionFrames = maxOf(positionFrames, session.total)
                    wantsPlayback = false
                    state = FlashAudioPlaybackState.Ended
                }
            }
        }
    }

    private fun writeOutput(session: PlaybackSession, revision: Long) {
        if (!startOutput(session, revision)) return
        val accepted = session.write()
        if (accepted == 0) {
            awaitMixer()
        } else {
            lock.withLock {
                if (!released && pendingSeek == null && seekRevision == revision) {
                    positionFrames = maxOf(positionFrames, session.acceptedPosition)
                }
            }
        }
    }

    private fun startOutput(session: PlaybackSession, revision: Long): Boolean {
        if (!lock.withLock { canPlayLocked(revision) }) return false
        if (!session.running) session.start()
        return lock.withLock {
            if (!canPlayLocked(revision)) return@withLock false
            state = FlashAudioPlaybackState.Playing
            true
        }
    }

    private fun canPlayLocked(revision: Long): Boolean =
        !released && wantsPlayback && pendingSeek == null && seekRevision == revision

    private fun awaitMixer() {
        lock.withLock {
            if (!released && wantsPlayback && pendingSeek == null) {
                work.await(MIXER_POLL_MS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private data class Seek(val revision: Long, val ms: Long)

    private data class PlaybackCommand(
        val playing: Boolean,
        val speed: Float,
        val seek: Seek?,
        val revision: Long,
    )

    private class PlaybackSession(val reader: PcmReader, val sink: AudioSink) {
        private val channels = reader.format.channels.coerceAtLeast(1)
        val rate = reader.format.sampleRate.roundToInt().coerceAtLeast(1)
        val total = reader.totalFrames()
        val stretcher = StreamingWsola(channels, rate)
        private val input = ShortArray(BLOCK_FRAMES * channels)
        private val output = ShortArray(stretcher.outputCapacityFrames * channels)

        private var eof = false
        private var outputFrames = 0
        private var outputOffset = 0
        private var outputStart = 0L
        private var outputEnd = 0L

        var running = false
            private set
        val hasOutput: Boolean get() = outputOffset < outputFrames
        val acceptedPosition: Long get() = outputStart + (outputEnd - outputStart) * outputOffset / outputFrames

        fun prepareOutput(): Boolean {
            outputStart = stretcher.mediaPositionFrames
            outputFrames = if (eof) {
                stretcher.finish(output)
            } else {
                // Drain any ready hops before reading. At 0.5x one input block can fill the output
                // array before all available hops fit.
                val ready = stretcher.process(0, EMPTY_BLOCK, output)
                if (ready > 0) {
                    ready
                } else {
                    val frames = reader.read(input, BLOCK_FRAMES)
                    if (frames > 0) {
                        stretcher.process(frames, input, output)
                    } else {
                        eof = true
                        stretcher.finish(output)
                    }
                }
            }
            outputOffset = 0
            outputEnd = stretcher.mediaPositionFrames
            return hasOutput || !eof
        }

        fun write(): Int {
            val remaining = outputFrames - outputOffset
            val accepted = sink.write(output, outputOffset, remaining)
            check(accepted in 0..remaining) { "Invalid frame count from voice output line" }
            outputOffset += accepted
            return accepted
        }

        fun start() {
            sink.start()
            running = true
        }

        fun stop() {
            if (!running) return
            sink.stop()
            running = false
        }

        fun seekTo(frame: Long) {
            sink.flush()
            reader.seekToFrame(frame)
            stretcher.reset(frame)
            outputFrames = 0
            outputOffset = 0
            eof = false
        }
    }

    private companion object {
        const val THREAD_NAME = "FlashAudioPlayer"
        const val BLOCK_FRAMES = 4_096
        const val MIXER_POLL_MS = 5L
        val EMPTY_BLOCK = ShortArray(0)

        fun targetFrame(ms: Long, rate: Int, total: Long): Long {
            val requested = (ms.toDouble() * rate / 1_000).toLong().coerceAtLeast(0L)
            return if (total >= 0L) requested.coerceAtMost(total) else requested
        }
    }
}

/** Falls back to the verified AAC tier only when Java Sound does not recognize the container. */
private fun openPcmReader(file: File): PcmReader = try {
    JdkPcmReader(file)
} catch (_: UnsupportedAudioFileException) {
    AacPcmReader(file)
}


/** `content://` has no desktop meaning; `file:` URIs and bare paths both resolve. */
internal fun resolveFile(uri: String): File? = when {
    uri.startsWith("content://") -> null
    uri.startsWith("file:", ignoreCase = true) -> runCatching {
        try {
            File(URI(uri))
        } catch (_: Exception) {
            try {
                File(URI(uri.replace(" ", "%20")))
            } catch (_: Exception) {
                var clean = uri.replaceFirst(Regex("^file:", RegexOption.IGNORE_CASE), "")
                if (clean.startsWith("///")) {
                    clean = clean.substring(2)
                } else if (clean.startsWith("//")) {
                    clean = clean.substring(1)
                }
                if (clean.matches(Regex("^/[A-Za-z]:.*"))) {
                    clean = clean.substring(1)
                }
                val decoded = runCatching { java.net.URLDecoder.decode(clean, "UTF-8") }.getOrDefault(clean)
                File(decoded)
            }
        }
    }.getOrNull()
    else -> File(uri)
}?.takeIf { it.isFile && it.length() > 0L }

/** Decoded voice-note PCM: 16-bit signed, interleaved, `bigEndian` as flagged. */
internal data class DecodedPcm(
    val bytes: ByteArray,
    val sampleRateHz: Int,
    val channels: Int,
    val bigEndian: Boolean,
)

/** Refuse absurd outputs before they become heap: a voice note never decodes to this. */
private const val MAX_PCM_BYTES = 32 * 1024 * 1024

/**
 * Demuxes the first audio track of an MP4/M4A file and AAC-decodes it to PCM.
 *
 * **Offline helper.** The player no longer calls this — it streams through [AacPcmReader] — but the
 * fail-closed contract it pins (garbage in, null out, never a throw) is what the test suite asserts,
 * and it remains the reference for "this file cannot be decoded".
 *
 * Fail-closed by construction: not-an-MP4, no audio track, non-AAC track, missing decoder
 * config, corrupt frames, non-16-bit output, or an over-large result all yield null (the
 * caller then renders "nothing plays"). Never throws.
 */
internal fun decodeAacM4aToPcm(file: File): DecodedPcm? = runCatching {
    NIOUtils.readableChannel(file).use { channel ->
        val demuxer = MP4Demuxer.createMP4Demuxer(channel)
        val track = demuxer.audioTracks.firstOrNull() ?: return null
        if (track.meta.codec != Codec.AAC) return null
        val esds = track.meta.codecPrivate ?: return null
        val decoder = AACDecoder(esds)
        // One AAC frame is 1024 samples; 64K holds the largest legal frame (8ch S16) 4x over.
        // Reused across frames: decodeFrame writes from the buffer's position, so clear first.
        val out = ByteBuffer.allocate(65536)
        val pcm = ByteArrayOutputStream()
        var sampleRateHz = 0
        var channels = 0
        var bigEndian = false
        var sawAudio = false
        while (true) {
            val packet = track.nextFrame() ?: break
            val data = packet.data ?: continue
            if (!data.hasRemaining()) continue
            out.clear()
            val decoded = decoder.decodeFrame(data, out) ?: continue
            val format = decoded.format ?: continue
            if (format.sampleSizeInBits != 16) return null
            if (sawAudio && (format.sampleRate != sampleRateHz || format.channels != channels)) {
                // Mid-stream format change: refuse rather than splice mismatched PCM.
                return null
            }
            sampleRateHz = format.sampleRate
            channels = format.channels
            bigEndian = format.isBigEndian
            sawAudio = true
            val bytes = ByteArray(decoded.data.remaining())
            decoded.data.get(bytes)
            if (pcm.size() + bytes.size > MAX_PCM_BYTES) return null
            pcm.write(bytes)
        }
        if (!sawAudio || sampleRateHz <= 0 || channels <= 0) return null
        DecodedPcm(pcm.toByteArray(), sampleRateHz, channels, bigEndian)
    }
}.getOrNull()

/**
 * Decodes a JDK-supported sampled audio file (WAV/AU/AIFF) into 16-bit signed PCM up to [MAX_PCM_BYTES].
 * Propagates [UnsupportedAudioFileException] so Tier 2 can fall back to JCodec AAC decode.
 *
 * **Offline helper**, kept because the player's format contract and the speed tests are pinned
 * against it; [JdkPcmReader] is the streaming equivalent the player actually uses.
 */
internal fun decodeJdkStreamToPcm(file: File): DecodedPcm? {
    AudioSystem.getAudioInputStream(file).use { rawStream ->
        val fmt = rawStream.format
        val sampleRate = fmt.sampleRate.takeIf { it > 0f } ?: return null
        val channels = fmt.channels.takeIf { it > 0 } ?: return null
        val pcmFormat = if (
            fmt.encoding == AudioFormat.Encoding.PCM_SIGNED &&
            fmt.sampleSizeInBits == 16
        ) {
            fmt
        } else {
            AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                sampleRate,
                16,
                channels,
                channels * 2,
                sampleRate,
                false,
            )
        }
        val pcmStream = if (pcmFormat == fmt) rawStream else AudioSystem.getAudioInputStream(pcmFormat, rawStream)
        pcmStream.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                if (out.size() + read > MAX_PCM_BYTES) return null
                out.write(buf, 0, read)
            }
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) return null
            return DecodedPcm(
                bytes = bytes,
                sampleRateHz = sampleRate.roundToInt(),
                channels = channels,
                bigEndian = pcmFormat.isBigEndian,
            )
        }
    }
}

/**
 * Pitch-preserving WSOLA overlap-add time-scaling for 16-bit signed interleaved PCM.
 * Speed > 1.0 compresses duration by `1 / speed` (e.g., 1.5x, 2.0x) while preserving pitch.
 *
 * **Offline helper.** The player now stretches incrementally with [StreamingWsola]; this whole-buffer
 * version stays as the behavioural reference the tests compare against (1x identity, duration ratio).
 */
internal fun timeScalePcm(pcm: DecodedPcm, speed: Float): DecodedPcm {
    val clampedSpeed = speed.coerceIn(0.5f, 3.0f)
    if (clampedSpeed in 0.99f..1.01f || pcm.bytes.isEmpty() || pcm.channels <= 0 || pcm.sampleRateHz <= 0) {
        return pcm
    }
    val channels = pcm.channels
    val frameBytes = channels * 2
    val totalFrames = pcm.bytes.size / frameBytes
    if (totalFrames < 128) return pcm

    val input = ShortArray(totalFrames * channels)
    val bytes = pcm.bytes
    if (pcm.bigEndian) {
        for (i in input.indices) {
            val b = i * 2
            input[i] = ((bytes[b].toInt() shl 8) or (bytes[b + 1].toInt() and 0xFF)).toShort()
        }
    } else {
        for (i in input.indices) {
            val b = i * 2
            input[i] = ((bytes[b + 1].toInt() shl 8) or (bytes[b].toInt() and 0xFF)).toShort()
        }
    }

    val winFrames = ((pcm.sampleRateHz * 0.024).roundToInt() and 1.inv()).coerceIn(64, (totalFrames / 2).coerceAtLeast(64))
    val synHop = (winFrames / 2).coerceAtLeast(16)
    val searchRadius = (pcm.sampleRateHz * 0.006).roundToInt().coerceIn(0, synHop / 2)
    val targetOutFrames = ((totalFrames / clampedSpeed.toDouble()).roundToInt()).coerceAtLeast(winFrames)
    val maxOutFrames = targetOutFrames + winFrames
    if (maxOutFrames.toLong() * frameBytes > MAX_PCM_BYTES) return pcm

    val output = ShortArray(maxOutFrames * channels)
    val firstCopy = minOf(winFrames, totalFrames)
    System.arraycopy(input, 0, output, 0, firstCopy * channels)

    var outPos = synHop
    var anaPos = synHop * clampedSpeed.toDouble()
    val corrStep = (synHop / 24).coerceAtLeast(1)

    while (anaPos.roundToInt() + winFrames <= totalFrames && outPos + winFrames <= maxOutFrames) {
        val nominal = anaPos.roundToInt()
        val bestOffset = if (searchRadius > 0) {
            var bestDelta = 0
            var bestScore = Long.MIN_VALUE
            val minDelta = maxOf(-searchRadius, -nominal)
            val maxDelta = minOf(searchRadius, totalFrames - winFrames - nominal)
            for (delta in minDelta..maxDelta) {
                val candStart = nominal + delta
                var score = 0L
                var i = 0
                while (i < synHop) {
                    val outIdx = (outPos + i) * channels
                    val inIdx = (candStart + i) * channels
                    score += output[outIdx].toLong() * input[inIdx].toLong()
                    i += corrStep
                }
                if (score > bestScore) {
                    bestScore = score
                    bestDelta = delta
                }
            }
            bestDelta
        } else {
            0
        }

        val srcStart = (nominal + bestOffset).coerceIn(0, totalFrames - winFrames)
        for (i in 0 until synHop) {
            val wIn = i.toFloat() / synHop.toFloat()
            val wOut = 1f - wIn
            val outBase = (outPos + i) * channels
            val inBase = (srcStart + i) * channels
            for (ch in 0 until channels) {
                val blended = (output[outBase + ch] * wOut + input[inBase + ch] * wIn).roundToInt()
                output[outBase + ch] = blended.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
        val tailFrames = winFrames - synHop
        System.arraycopy(input, (srcStart + synHop) * channels, output, (outPos + synHop) * channels, tailFrames * channels)

        outPos += synHop
        anaPos += synHop * clampedSpeed.toDouble()
    }

    val finalFrames = (outPos + synHop).coerceAtMost(maxOutFrames)
    val outBytes = ByteArray(finalFrames * frameBytes)
    if (pcm.bigEndian) {
        for (i in 0 until finalFrames * channels) {
            val v = output[i].toInt()
            val b = i * 2
            outBytes[b] = (v shr 8).toByte()
            outBytes[b + 1] = (v and 0xFF).toByte()
        }
    } else {
        for (i in 0 until finalFrames * channels) {
            val v = output[i].toInt()
            val b = i * 2
            outBytes[b] = (v and 0xFF).toByte()
            outBytes[b + 1] = (v shr 8).toByte()
        }
    }
    return pcm.copy(bytes = outBytes)
}
