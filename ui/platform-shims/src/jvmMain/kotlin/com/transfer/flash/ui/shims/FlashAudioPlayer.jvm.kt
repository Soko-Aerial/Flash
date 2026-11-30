package com.transfer.flash.ui.shims

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.locks.ReentrantLock
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.UnsupportedAudioFileException
import kotlin.concurrent.withLock
import kotlin.math.roundToInt
import org.jcodec.codecs.aac.AACDecoder
import org.jcodec.common.Codec
import org.jcodec.common.io.NIOUtils
import org.jcodec.containers.mp4.demuxer.MP4Demuxer

@Composable
public actual fun rememberFlashAudioPlayer(uri: String?): FlashAudioPlayer? {
    val player = remember(uri) { uri?.let(::JvmAudioPlayer) }
    DisposableEffect(player) {
        onDispose { player?.release() }
    }
    return player
}

/**
 * Streaming voice-note playback for desktop: one decode block at a time into a bounded
 * `SourceDataLine`, with incremental WSOLA time-stretching for the speed pill.
 *
 * What changed and why: the previous implementation decoded the whole recording to a `ByteArray`
 * (capped at 32 MB), stretched it into a second full-size array on every speed change, and rebuilt a
 * `javax.sound.sampled.Clip`. Three copies of the note in RAM, and a UI tap that blocked on a full
 * re-decode. Now:
 * - Nothing is decoded until the first [play], and then only [BLOCK_FRAMES] at a time.
 * - A speed change is a field write; [StreamingWsola] picks it up on the next hop, with no seek and no
 *   rebuild, so the position does not jump.
 * - Memory is fixed: one input block, the stretcher's window of history, one output block.
 *
 * Two decode tiers, in order: the JDK's sampled-audio SPI (WAV/AU/AIFF) and JCodec AAC-in-MP4 for
 * `.m4a` voice notes. Anything else (missing file, non-audio container, non-AAC track, corrupt frames,
 * no output line on a headless machine) degrades to "nothing plays" without throwing — the same
 * contract the Android implementation has for a malformed recording.
 *
 * Threading: every public method may be called from the UI thread. State is guarded by [lock]; the
 * playback thread owns the reader, the stretcher and the sink. Sink calls that can wait (`write`,
 * `drain`, `stop`) are deliberately made outside the lock so a paused line can never deadlock the UI.
 */
internal class JvmAudioPlayer(
    private val uri: String,
    private val sinkFactory: (AudioFormat) -> AudioSink? = ::openSourceDataLine,
) : FlashAudioPlayer {

    private val lock = ReentrantLock()
    private val work = lock.newCondition()

    private var released = false
    private var failed = false
    private var ended = false
    private var playing = false
    private var speed = 1.0f
    private var pendingSeekMs: Long? = null
    private var positionFrames = 0L
    private var sampleRate = 0

    private var reader: PcmReader? = null
    private var sink: AudioSink? = null
    private var wsola: StreamingWsola? = null
    private var thread: Thread? = null
    private var sinkRunning = false
    private var inputBlock: ShortArray? = null
    private var outputBlock: ShortArray? = null

    override fun play() {
        var toStart: AudioSink? = null
        lock.withLock {
            if (released || failed) return@withLock
            if (playing && !ended) return@withLock
            if (ended) {
                // A finished note parks at its end; tapping it again must start from the beginning,
                // which is what `MediaPlayer` on Android did and what the bubble's tap implies.
                ended = false
                pendingSeekMs = 0L
                positionFrames = 0L
            }
            playing = true
            ensureThreadLocked()
            sink?.let {
                sinkRunning = true
                toStart = it
            }
            work.signalAll()
        }
        toStart?.let { runCatching { it.start() } }
    }

    override fun pause() {
        var toStop: AudioSink? = null
        lock.withLock {
            if (released) return@withLock
            playing = false
            if (sinkRunning) {
                sinkRunning = false
                toStop = sink
            }
        }
        // Outside the lock: `stop()` on a real line can wait for an in-flight write, and the playback
        // thread must never need this lock to finish that write.
        toStop?.let { runCatching { it.stop() } }
    }

    override fun seekTo(ms: Long) {
        lock.withLock {
            if (released) return@withLock
            val clamped = ms.coerceAtLeast(0L)
            pendingSeekMs = clamped
            ended = false
            val rate = sampleRate
            // Report the target immediately, before the playback thread wakes: the progress bar and a
            // paused scrub both read this, and a seek on a never-opened note has no frame rate yet.
            if (rate > 0) positionFrames = framesForMs(clamped, rate)
            work.signalAll()
        }
    }

    /**
     * Applies pitch-preserving playback speed (1x / 1.5x / 2x).
     *
     * Only a field write: the playback thread hands the new value to the stretcher before its next
     * block, so the position and the overlap state carry across the change. The old implementation
     * closed the clip and re-stretched the whole note here.
     */
    override fun setSpeed(speed: Float) {
        val clamped = FlashAudioPlayback.clampSpeed(speed)
        lock.withLock {
            if (released || failed) return@withLock
            this.speed = clamped
        }
    }

    override fun positionMs(): Long = lock.withLock {
        val rate = sampleRate
        if (rate > 0) positionFrames * 1000L / rate else pendingSeekMs ?: 0L
    }

    override fun isPlaying(): Boolean = lock.withLock {
        // `reader != null` matters: it makes "playing" mean "audio is actually being produced". A tap
        // on an undecodable note therefore reports false immediately instead of flickering true while
        // the playback thread discovers the failure off the UI thread.
        playing && !ended && !failed && !released && reader != null
    }

    override fun release() {
        var toCloseSink: AudioSink? = null
        var toCloseReader: PcmReader? = null
        var toJoin: Thread? = null
        lock.withLock {
            if (released) return@withLock
            released = true
            playing = false
            sinkRunning = false
            pendingSeekMs = null
            toCloseSink = sink.also { sink = null }
            toCloseReader = reader.also { reader = null }
            wsola = null
            toJoin = thread.also { thread = null }
            work.signalAll()
        }
        // The line is stopped/flushed/closed before the thread is interrupted so a `write` blocked on
        // a full buffer unblocks with an error instead of waiting for audio that will never be played
        // (`flush` is the call that usually releases it; `close` alone is JDK-dependent).
        runCatching { toCloseSink?.stop() }
        runCatching { toCloseSink?.flush() }
        runCatching { toCloseSink?.close() }
        runCatching { toCloseReader?.close() }
        toJoin?.interrupt()
        // Short budget: this runs from composition dispose. The thread is a daemon, so a straggler
        // cannot keep the process alive.
        runCatching { toJoin?.join(RELEASE_JOIN_MS) }
    }

    /** Test/observation hook: false when the playback thread has exited (failure or release). */
    internal fun playbackThreadAlive(): Boolean = lock.withLock { thread?.isAlive == true }

    // ---------------------------------------------------------------- playback thread

    private fun ensureThreadLocked() {
        if (thread != null) return
        val created = Thread({ runPlayback() }, THREAD_NAME)
        created.isDaemon = true
        thread = created
        val failure = runCatching { created.start() }.exceptionOrNull()
        if (failure != null) {
            thread = null
            failed = true
            playing = false
        }
    }

    private fun runPlayback() {
        while (true) {
            var produced: Step? = null
            lock.withLock {
                while (!released && (!playing || failed)) {
                    try {
                        work.await()
                    } catch (_: InterruptedException) {
                        // Re-checked by the loop condition; interrupt is how release() wakes us.
                    }
                }
                produced = if (released || failed) Step.EXIT else produceLocked()
            }
            val step = produced ?: Step.EXIT
            if (step.exit) return
            if (step.buffer != null && step.frames > 0) {
                val target = lock.withLock { sink }
                if (target != null) runCatching { target.write(step.buffer, 0, step.frames) }
            }
            if (step.endOfStream) finishStream()
        }
    }

    /**
     * One iteration's worth of work, with the lock held.
     *
     * The file read is inside the lock on purpose: it keeps seek, speed and position atomic with
     * respect to `pause()` (a pause that landed between the read and the stretch would otherwise
     * advance the reported position after the user stopped). A 4096-frame read is a few hundred
     * microseconds, so the UI can never notice.
     */
    private fun produceLocked(): Step {
        val opened = ensureOpenLocked() ?: run {
            // Parity with the old prepare path: one line, no path, so a user's "it never plays" can be
            // diagnosed from a log. Failure is still silent on screen.
            println("[FlashAudioPlayer] Voice playback unavailable: missing, undecodable or no audio device")
            failed = true
            playing = false
            return Step.EXIT
        }
        val activeSink = sink
        val stretcher = wsola
        val inBlock = inputBlock
        val outBlock = outputBlock
        if (activeSink == null || stretcher == null || inBlock == null || outBlock == null) {
            failed = true
            playing = false
            return Step.EXIT
        }

        val seek = pendingSeekMs
        if (seek != null) {
            pendingSeekMs = null
            val knownFrames = runCatching { opened.totalFrames() }.getOrDefault(-1L)
            val requested = framesForMs(seek, sampleRate)
            // A seek past the end would otherwise report a position beyond the duration, leaving the
            // scrub bar past full while the reader clamps internally.
            val target = if (knownFrames > 0L) requested.coerceIn(0L, knownFrames) else requested
            runCatching { opened.seekToFrame(target) }
            stretcher.reset(target)
            // Discard whatever the mixer still holds from before the seek, so resume is not polluted
            // by 170 ms of the old position.
            runCatching { activeSink.flush() }
            positionFrames = target
        }

        stretcher.setSpeed(speed)
        if (!sinkRunning) {
            runCatching { activeSink.start() }
            sinkRunning = true
        }

        val read = runCatching { opened.read(inBlock, BLOCK_FRAMES) }.getOrDefault(0)
        if (read > 0) {
            val frames = stretcher.process(read, inBlock, outBlock)
            // The stretcher's analysis position already excludes the buffered lookahead, so it is the
            // most honest "where am I" available without asking the mixer what it has drained. It can
            // lead the audible sample by at most one sink buffer (~170 ms) — acceptable for a scrub
            // bar, and it never moves while paused.
            positionFrames = stretcher.mediaPositionFrames
            return if (frames > 0) Step(outBlock, frames, endOfStream = false, exit = false) else Step.IDLE
        }

        // End of the file: drain the stretcher's window so the last few milliseconds are not lost, and
        // only report end-of-stream once it has nothing left.
        val tail = stretcher.process(0, EMPTY_BLOCK, outBlock)
        positionFrames = stretcher.mediaPositionFrames
        return if (tail > 0) Step(outBlock, tail, endOfStream = false, exit = false) else Step.EOF
    }

    private fun finishStream() {
        val toFinish = lock.withLock { sink }
        // Outside the lock: `drain()` waits for the mixer to play the last buffer (~170 ms), and
        // `isPlaying()` must not be blocked on that.
        runCatching { toFinish?.drain() }
        runCatching { toFinish?.stop() }
        lock.withLock {
            if (released) return@withLock
            // A seek requested while the mixer was draining must survive: the next `play()` has to
            // resume at the sought position instead of restarting at 0:00.
            if (pendingSeekMs != null) return@withLock
            playing = false
            ended = true
            sinkRunning = false
        }
    }

    /**
     * Opens the reader and the sink on first use, on the playback thread.
     *
     * Lazy by design: a note that is rendered but never played costs no I/O, no decode and no audio
     * device. Null means "nothing can play" (missing file, undecodable container, no output line),
     * which the caller turns into silence — never an exception out of `play()`.
     */
    private fun ensureOpenLocked(): PcmReader? {
        reader?.let { return it }
        val file = resolveFile(uri) ?: return null
        val opened = openPcmReader(file) ?: return null
        val outputFormat = opened.format
        val openedSink = runCatching { sinkFactory(outputFormat) }.getOrNull()
        if (openedSink == null) {
            runCatching { opened.close() }
            return null
        }
        val channels = outputFormat.channels.coerceAtLeast(1)
        val rate = outputFormat.sampleRate.roundToInt().coerceAtLeast(1)
        val stretcher = StreamingWsola(channels, rate)
        reader = opened
        sink = openedSink
        wsola = stretcher
        sampleRate = rate
        inputBlock = ShortArray(BLOCK_FRAMES * channels)
        outputBlock = ShortArray(stretcher.outputCapacityFrames * channels)
        return opened
    }

    /**
     * Tier 1 is the JDK's SPI; JCodec is tried only for its "I don't know this container" signal.
     * Any other tier-1 failure (permissions, IO, an unsupported conversion) would fail the same way
     * downstream, so it is not a codec problem and the AAC decoder is not asked.
     */
    private fun openPcmReader(file: File): PcmReader? = try {
        JdkPcmReader(file)
    } catch (_: UnsupportedAudioFileException) {
        runCatching { AacPcmReader(file) }.getOrNull()
    } catch (_: Throwable) {
        null
    }

    private class Step(
        val buffer: ShortArray?,
        val frames: Int,
        val endOfStream: Boolean,
        val exit: Boolean,
    ) {
        companion object {
            val IDLE = Step(null, 0, endOfStream = false, exit = false)
            val EOF = Step(null, 0, endOfStream = true, exit = false)
            val EXIT = Step(null, 0, endOfStream = false, exit = true)
        }
    }

    private companion object {
        const val THREAD_NAME = "FlashAudioPlayer"
        const val BLOCK_FRAMES = 4_096
        const val RELEASE_JOIN_MS = 250L
        val EMPTY_BLOCK = ShortArray(0)

        fun framesForMs(ms: Long, sampleRate: Int): Long =
            (ms * sampleRate / 1000.0).toLong().coerceAtLeast(0L)
    }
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
