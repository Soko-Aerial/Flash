package com.transfer.flash.ui.shims

import java.io.File
import java.nio.ByteBuffer
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.UnsupportedAudioFileException
import kotlin.math.abs
import kotlin.math.roundToLong
import org.jcodec.codecs.aac.AACDecoder
import org.jcodec.common.Codec
import org.jcodec.common.DemuxerTrack
import org.jcodec.common.SeekableDemuxerTrack
import org.jcodec.common.io.NIOUtils
import org.jcodec.common.io.SeekableByteChannel
import org.jcodec.containers.mp4.demuxer.MP4Demuxer

/**
 * A seekable source of interleaved 16-bit little-endian PCM, decoded on demand.
 *
 * The whole point of this seam is that the player never holds a recording in RAM: [read] decodes one
 * bounded block at a time and [seekToFrame] may pay a decode cost but never allocates the file.
 *
 * Fail-closed by contract: construction and read failures propagate (or throw) to the caller, which
 * turns them into `failed` and silence. Nothing here pretends a broken file plays.
 */
internal interface PcmReader : AutoCloseable {

    /** Always `PCM_SIGNED`, 16-bit, interleaved, little-endian — the only shape the sink writes. */
    val format: AudioFormat

    /** Reads up to [frames] interleaved frames into [out]; returns the frames read, 0 at end of stream. */
    fun read(out: ShortArray, frames: Int): Int

    /** Best-effort positional seek in media frames. May decode and discard; clamps to the stream. */
    fun seekToFrame(frame: Long)

    /** Total media frames, or -1 when the container does not say. Advisory only. */
    fun totalFrames(): Long
}

/**
 * JDK sampled-audio tier (WAV/AU/AIFF), converted to 16-bit little-endian PCM.
 *
 * The conversion is delegated to the JDK's own SPI stream when the file is not already the target
 * shape: 8-bit, 24-bit, float and big-endian sources are normalised here so the sink has exactly one
 * format to deal with, and so a seek can be expressed in raw bytes (`frame * rawFrameSize`) before the
 * conversion stream is wrapped — `AudioInputStream.skip` on a converted stream is allowed to lie about
 * what it skipped when the frame sizes differ.
 */
internal class JdkPcmReader(private val file: File) : PcmReader {

    private var stream: AudioInputStream? = null
    private var byteBuffer: ByteArray = ByteArray(0)

    override val format: AudioFormat

    init {
        val opened = open(startFrame = 0L)
        stream = opened
        format = opened.format
    }

    override fun read(out: ShortArray, frames: Int): Int {
        if (frames <= 0) return 0
        val source = stream ?: return 0
        val frameSize = format.frameSize
        if (frameSize <= 0) return 0
        val needed = frames * frameSize
        if (byteBuffer.size < needed) byteBuffer = ByteArray(needed)
        val bytes = byteBuffer
        var total = 0
        while (total < needed) {
            val n = source.read(bytes, total, needed - total)
            if (n <= 0) break
            total += n
        }
        val got = total / frameSize
        if (got <= 0) return 0
        val samples = got * format.channels
        for (i in 0 until samples) {
            val b = i * 2
            out[i] = (((bytes[b + 1].toInt() shl 8) or (bytes[b].toInt() and 0xFF))).toShort()
        }
        return got
    }

    /**
     * Reopens the file and skips to [frame].
     *
     * Reopening rather than seeking in place is deliberate: one `AudioInputStream` cannot be rewound
     * portably, and the conversion wrapper has no random access. A failed reopen leaves the reader
     * drained (reads return 0) instead of throwing on every block.
     */
    override fun seekToFrame(frame: Long) {
        val target = frame.coerceAtLeast(0L)
        runCatching { stream?.close() }
        stream = null
        // SH-02: a file that vanished mid-note (download cleaned up, drive removed) leaves the reader drained, as documented,
        // instead of throwing into the player and ending the note as Failed.
        stream = runCatching { open(startFrame = target) }.getOrNull()
    }

    override fun totalFrames(): Long {
        val length = stream?.frameLength ?: return -1L
        return if (length >= 0L) length else -1L
    }

    override fun close() {
        val current = stream
        stream = null
        runCatching { current?.close() }
    }

    private fun open(startFrame: Long): AudioInputStream {
        val raw = AudioSystem.getAudioInputStream(file)
        try {
            val rawFormat = raw.format
            if (rawFormat.sampleRate <= 0f || rawFormat.channels <= 0 || rawFormat.frameSize <= 0) {
                throw UnsupportedAudioFileException("unsupported sample layout: $rawFormat")
            }
            if (startFrame > 0L) skipBytes(raw, startFrame * rawFormat.frameSize.toLong())
            val target = targetFormat(rawFormat)
            if (target == rawFormat) return raw
            return AudioSystem.getAudioInputStream(target, raw)
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }
    }

    private fun skipBytes(raw: AudioInputStream, count: Long) {
        var remaining = count
        val scratch = ByteArray(SKIP_CHUNK)
        while (remaining > 0L) {
            val n = raw.read(scratch, 0, minOf(remaining, SKIP_CHUNK.toLong()).toInt())
            if (n <= 0) break
            remaining -= n
        }
    }

    private fun targetFormat(source: AudioFormat): AudioFormat {
        val alreadyPcm16Le = source.encoding == AudioFormat.Encoding.PCM_SIGNED &&
            source.sampleSizeInBits == 16 &&
            !source.isBigEndian
        if (alreadyPcm16Le) return source
        return AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            source.sampleRate,
            16,
            source.channels,
            source.channels * 2,
            source.sampleRate,
            false,
        )
    }

    private companion object {
        const val SKIP_CHUNK = 8 * 1024
    }
}

/**
 * JCodec AAC-in-MP4 tier (`.m4a` voice notes), which the JDK rejects.
 *
 * One packet (1024 samples) is decoded at a time into a reused short buffer, so a five-minute note and
 * a five-second note use the same memory.
 *
 * [seekToFrame] jumps to a packet before the target when the MP4 seek table is available. It decodes
 * the preroll to warm the AAC overlap state and discards PCM through the exact target frame.
 */
internal class AacPcmReader(private val file: File) : PcmReader {

    private var channel: SeekableByteChannel? = null
    private var track: DemuxerTrack? = null
    private var decoder: AACDecoder? = null

    private var pending: ShortArray = ShortArray(DEFAULT_SAMPLES)
    private var pendingFrames: Int = 0
    private var pendingIndex: Int = 0
    private var decodedPacketTime = 0.0
    private val firstPacketTime: Double
    private val framesPerPacket: Int

    private val decodeBuffer: ByteBuffer = ByteBuffer.allocate(DECODE_BUFFER_BYTES)
    private var decodedBytes: ByteArray = ByteArray(DECODE_BUFFER_BYTES)

    private var channels: Int = 0
    private var sampleRate: Int = 0
    private var bigEndian: Boolean = false
    private var total: Long = -1L

    override val format: AudioFormat

    init {
        try {
            openStream()
            if (!decodeNextPacket()) throw UnsupportedAudioFileException("no decodable AAC audio in ${file.name}")
        } catch (failure: Throwable) {
            closeStream()
            throw failure
        }
        firstPacketTime = decodedPacketTime
        framesPerPacket = pendingFrames
        format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
    }

    override fun read(out: ShortArray, frames: Int): Int {
        if (frames <= 0 || channels <= 0) return 0
        var written = 0
        while (written < frames) {
            if (pendingIndex >= pendingFrames && !decodeNextPacket()) break
            val take = minOf(frames - written, pendingFrames - pendingIndex)
            if (take <= 0) break
            System.arraycopy(pending, pendingIndex * channels, out, written * channels, take * channels)
            pendingIndex += take
            written += take
        }
        return written
    }

    override fun seekToFrame(frame: Long) {
        val target = frame.coerceAtLeast(0L)
        closeStream()
        openStream()
        if (target == 0L) return

        val positioned = jumpBefore(target)
        var remaining = target - positioned
        while (remaining > 0L) {
            if (pendingIndex >= pendingFrames && !decodeNextPacket()) break
            val skip = minOf(remaining, (pendingFrames - pendingIndex).toLong()).toInt()
            pendingIndex += skip
            remaining -= skip
        }
    }

    private fun jumpBefore(target: Long): Long {
        val seekable = track as? SeekableDemuxerTrack ?: return 0L
        val lastPacket = seekable.meta.totalFrames.toLong() - AAC_PREROLL_PACKETS - 1
        val packet = minOf(target / framesPerPacket - AAC_PREROLL_PACKETS, lastPacket)
        if (packet <= 0L) return 0L

        // gotoFrame uses a compressed packet number. Check its time against the decoded frame
        // estimate before using it. A track without a reliable uniform timebase can still seek
        // by decoding from the start, keeping the original precise behavior.
        val positioned = try {
            seekable.gotoFrame(packet) && decodeNextPacket()
        } catch (failure: Exception) {
            if (failure is InterruptedException || Thread.currentThread().isInterrupted) throw failure
            false
        }
        if (positioned && decodedPacketTime.isFinite()) {
            val position = ((decodedPacketTime - firstPacketTime) * sampleRate).roundToLong()
            val estimated = packet * framesPerPacket
            if (position in 0L..target && abs(position - estimated) <= 1L) return estimated
        }
        closeStream()
        openStream()
        return 0L
    }

    override fun totalFrames(): Long {
        if (total >= 0L) return total
        if (sampleRate <= 0) return -1L
        // The container reports a duration in seconds (RationalLarge num/den); frames follow from it.
        val seconds = runCatching { track?.meta?.totalDuration ?: -1.0 }.getOrDefault(-1.0)
        if (seconds > 0.0) total = (seconds * sampleRate).toLong()
        return total
    }

    override fun close() = closeStream()

    private fun openStream() {
        val opened = NIOUtils.readableChannel(file)
        try {
            val demuxer = MP4Demuxer.createMP4Demuxer(opened)
            val audioTrack = demuxer.audioTracks.firstOrNull()
                ?: throw UnsupportedAudioFileException("no audio track in ${file.name}")
            if (audioTrack.meta.codec != Codec.AAC) {
                throw UnsupportedAudioFileException("audio track is not AAC in ${file.name}")
            }
            val config = audioTrack.meta.codecPrivate
                ?: throw UnsupportedAudioFileException("AAC configuration missing in ${file.name}")
            val aac = AACDecoder(config)
            channel = opened
            track = audioTrack
            decoder = aac
        } catch (t: Throwable) {
            runCatching { opened.close() }
            throw t
        }
    }

    private fun closeStream() {
        val current = channel
        channel = null
        track = null
        decoder = null
        pendingFrames = 0
        pendingIndex = 0
        runCatching { current?.close() }
    }

    /** Decodes packets until one yields samples. EOF returns false, while decode failures propagate. */
    private fun decodeNextPacket(): Boolean {
        val demuxerTrack = track ?: return false
        val aac = decoder ?: return false
        while (true) {
            val packet = demuxerTrack.nextFrame() ?: return false
            val data = packet.data ?: continue
            if (!data.hasRemaining()) continue
            decodeBuffer.clear()
            val decoded = aac.decodeFrame(data, decodeBuffer)
            val decodedFormat = decoded.format ?: continue
            if (decodedFormat.sampleSizeInBits != 16) throw UnsupportedAudioFileException("AAC output is not PCM 16-bit")
            if (decodedFormat.sampleRate <= 0 || decodedFormat.channels <= 0) continue
            if (sampleRate != 0 && (decodedFormat.sampleRate != sampleRate || decodedFormat.channels != channels)) {
                // Mid-stream format change: refusing is honest, splicing mismatched PCM is not.
                throw UnsupportedAudioFileException("AAC output changed sample rate or channel count")
            }
            sampleRate = decodedFormat.sampleRate
            channels = decodedFormat.channels
            bigEndian = decodedFormat.isBigEndian

            val byteCount = decoded.data.remaining()
            val frames = byteCount / (channels * 2)
            if (frames <= 0) continue
            if (decodedBytes.size < byteCount) decodedBytes = ByteArray(byteCount)
            decoded.data.get(decodedBytes, 0, byteCount)

            val samples = frames * channels
            if (pending.size < samples) pending = ShortArray(samples)
            val swap = bigEndian
            for (i in 0 until samples) {
                val b = i * 2
                val first = decodedBytes[b].toInt() and 0xFF
                val second = decodedBytes[b + 1].toInt() and 0xFF
                pending[i] = if (swap) {
                    (((first shl 8) or second)).toShort()
                } else {
                    (((second shl 8) or first)).toShort()
                }
            }
            pendingFrames = frames
            pendingIndex = 0
            decodedPacketTime = packet.ptsD
            return true
        }
    }

    private companion object {
        /** One AAC frame is 1024 samples; this holds the largest legal frame several times over. */
        const val DECODE_BUFFER_BYTES = 64 * 1024
        const val DEFAULT_SAMPLES = 4_096
        /** AAC-LC overlap carries at most one frame, with a second packet for decoder preroll. */
        const val AAC_PREROLL_PACKETS = 2L
    }
}
