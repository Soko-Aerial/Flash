package com.transfer.flash.ui.shims

import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The desktop voice-note player's source resolution, its streaming playback loop and its
 * degrade-to-silence paths.
 *
 * Playing through a real `SourceDataLine` is not testable here: a CI box has no output mixer. What this
 * suite pins instead is everything around it — source resolution, the JDK tier's feed format, the
 * JCodec AAC fallback on a synthetic fixture and corrupt input, and the streaming player driven by
 * a [FakeSink] that records what a mixer would have received.
 */
class FlashAudioPlayerJvmTest {

    private val tempDir: File = Files.createTempDirectory("flash-audio-player").toFile()

    @AfterTest
    fun deleteTempFiles() {
        tempDir.listFiles()?.forEach { it.delete() }
        tempDir.delete()
    }

    @Test
    fun `an android content uri has no desktop file`() {
        // Left to fall through, this would be handed to `File(...)` and read as a relative path.
        assertNull(resolveFile("content://media/external/audio/media/7"))
    }

    @Test
    fun `a file uri and a bare path resolve to the same file`() {
        val note = File(tempDir, "note.wav").apply { writeText("pretend audio") }

        // Both shapes are real inputs: the desktop recorder returns `File.toURI().toString()`, while a
        // path can arrive from the transfer layer's own storage.
        val viaUri = assertNotNull(resolveFile(note.toURI().toString()))
        val viaPath = assertNotNull(resolveFile(note.absolutePath))

        assertEquals(note.canonicalPath, viaUri.canonicalPath)
        assertEquals(note.canonicalPath, viaPath.canonicalPath)
    }

    @Test
    fun `a file uri with spaces resolves correctly`() {
        val note = File(tempDir, "note with spaces.wav").apply { writeText("pretend audio") }
        val viaUri = assertNotNull(resolveFile(note.toURI().toString()))
        val viaRawFileScheme = assertNotNull(resolveFile("file://" + note.absolutePath))
        assertEquals(note.canonicalPath, viaUri.canonicalPath)
        assertEquals(note.canonicalPath, viaRawFileScheme.canonicalPath)
    }

    @Test
    fun `a missing, empty or non-file source resolves to nothing`() {
        val empty = File(tempDir, "empty.wav").apply { createNewFile() }

        assertNull(resolveFile(File(tempDir, "absent.wav").absolutePath))
        // A zero-length file is what a voice note whose transfer has not finished looks like.
        assertNull(resolveFile(empty.absolutePath))
        assertNull(resolveFile(tempDir.absolutePath))
    }

    @Test
    fun `a malformed file uri resolves to nothing rather than throwing`() {
        // `File(URI)` rejects an opaque URI with IllegalArgumentException; the runCatching around it is
        // what keeps a malformed attachment from taking down the composition.
        assertNull(resolveFile("file:"))
    }

    @Test
    fun `a source the jdk cannot decode leaves every method silent`() {
        // Named .m4a because that is the real case: an AAC note recorded on Android. The bytes are not
        // AAC either, and it does not matter — both tiers refuse it.
        val note = File(tempDir, "voice.m4a").apply { writeText("not decodable audio") }
        val player = JvmAudioPlayer(note.absolutePath)

        // Every one of these is called from the voice bubble's controls and progress animation. The
        // bubble renders the same "nothing plays" state it already shows for an unfinished transfer.
        player.play()
        assertFalse(player.isPlaying())
        assertEquals(0L, player.positionMs())
        player.pause()
        player.seekTo(1_500L)
        // A speed change must never be the thing that throws on an undecodable note.
        player.setSpeed(2f)
        player.play()
        assertFalse(player.isPlaying())
        player.release()
        // Released twice, as a recomposition plus a DisposableEffect teardown can do.
        player.release()
    }

    // SH-02 (review 2026-12-17): a seek after the file vanished drains instead of throwing.
    @Test
    fun `a seek after the file vanished leaves the reader drained`() {
        val wav = sineWav("vanishing.wav")
        val reader = JdkPcmReader(wav)
        // Windows refuses to delete a file a stream has open; the case under test is the POSIX one.
        if (!wav.delete()) return reader.close()
        reader.seekToFrame(10L)
        assertEquals(0, reader.read(ShortArray(256), 128))
        reader.close()
    }

    @Test
    fun `a missing source leaves every method silent`() {
        val player = JvmAudioPlayer(File(tempDir, "never-arrived.wav").absolutePath)

        player.play()
        player.pause()
        player.seekTo(0L)
        assertFalse(player.isPlaying())
        assertEquals(0L, player.positionMs())
        player.release()
    }

    @Test
    fun `aac fallback refuses garbage without throwing`() {
        // Straight into the JCodec tier, past source resolution: container parsing, demux and
        // decode must all fail closed. A throw here would surface from the player's prepare path
        // on a truncated/corrupt download.
        val garbage = File(tempDir, "corrupt.m4a").apply { writeText("not an mp4 container") }
        assertNull(decodeAacM4aToPcm(garbage))
        // A valid non-MP4 container must also refuse (codec guard), not mis-decode.
        assertNull(decodeAacM4aToPcm(sineWav("tone.wav")))
    }

    @Test
    fun `aac seek matches the linearly decoded media frames then closes with no pending frames`() {
        val note = aacChirp()
        AacPcmReader(note).use { reader ->
            val channels = reader.format.channels
            val target = 24_605
            val frames = 128
            val linear = ShortArray((target + frames) * channels)
            assertEquals(target + frames, reader.read(linear, target + frames))
            val sought = ShortArray(frames * channels)
            reader.seekToFrame(target.toLong())
            assertEquals(frames, reader.read(sought, frames))

            var signal = 0L
            var error = 0L
            for (i in sought.indices) {
                val expected = linear[target * channels + i].toInt()
                signal += abs(expected)
                error += abs(sought[i].toInt() - expected)
            }
            assertTrue(signal > 0L, "Synthetic chirp was silent after seek")
            assertTrue(error < signal / 10, "Sought PCM diverged from linear PCM: $error / $signal")

            reader.seekToFrame(0)
            assertEquals(1, reader.read(sought, 1))
            reader.close()
            assertEquals(0, reader.read(sought, frames), "A closed reader replayed buffered PCM")
        }
    }

    @Test
    fun `jdk tier opens synthesized wav with the feed format the clip path uses`() {
        // Headless-safe: `getAudioInputStream` only parses (no mixer needed), which pins the
        // sample-rate/channel contract the sink is opened with.
        val wav = sineWav("tone.wav")
        javax.sound.sampled.AudioSystem.getAudioInputStream(wav).use { stream ->
            assertEquals(8000f, stream.format.sampleRate)
            assertEquals(1, stream.format.channels)
            assertEquals(16, stream.format.sampleSizeInBits)
        }
    }

    @Test
    fun `timeScalePcm preserves 1x identity and scales duration for 1_5x and 2x`() {
        val wav = sineWav("tone-long.wav", durationMs = 1_000)
        val pcm = assertNotNull(decodeJdkStreamToPcm(wav))
        assertEquals(8_000, pcm.sampleRateHz)
        assertEquals(1, pcm.channels)

        val oneX = timeScalePcm(pcm, 1.0f)
        assertEquals(pcm.bytes.size, oneX.bytes.size)

        val oneHalfX = timeScalePcm(pcm, 1.5f)
        val twoX = timeScalePcm(pcm, 2.0f)
        assertTrue(oneHalfX.bytes.size in (pcm.bytes.size * 55 / 100)..(pcm.bytes.size * 78 / 100))
        assertTrue(twoX.bytes.size in (pcm.bytes.size * 42 / 100)..(pcm.bytes.size * 58 / 100))
        assertTrue(twoX.bytes.any { it != 0.toByte() })
    }

    @Test
    fun `seekTo before prepare records logical position and pause cancels pending play`() {
        val missing = File(tempDir, "absent.wav")
        val player = JvmAudioPlayer(missing.absolutePath)
        player.seekTo(1_250L)
        assertEquals(1_250L, player.positionMs())
        player.play()
        player.pause()
        assertFalse(player.isPlaying())
        player.release()
    }

    @Test
    fun `the shared audio seam declares each method once so both actuals stay in step`() {
        // `FlashShimContractTest` (commonTest) pins the seam's names from platform-free code. What
        // common code cannot see is the count: an overload added for one host — a `play(fromMs)` for
        // the new ExoPlayer wrapper, say — would leave the other actual silently incomplete and only
        // fail at the call site. Reflection is available on this tier, so the seam is pinned here.
        val methods = FlashAudioPlayer::class.java.declaredMethods
        val expectedArity = mapOf(
            "play" to 0,
            "pause" to 0,
            "seekTo" to 1,
            "setSpeed" to 1,
            "positionMs" to 0,
            "isPlaying" to 0,
            "playbackState" to 0,
            "failure" to 0,
            "release" to 0,
        )

        for ((name, arity) in expectedArity) {
            val matches = methods.filter { it.name == name }
            assertEquals(1, matches.size, "FlashAudioPlayer.$name must be declared exactly once")
            assertEquals(arity, matches.single().parameterCount, "FlashAudioPlayer.$name arity changed")
        }
    }

    // ------------------------------------------------------- streaming playback (fake sink)

    @Test
    fun `a stretched note shorter than one window still plays its tail`() {
        val note = sineWav("short-tail.wav", durationMs = 12)
        val sink = FakeSink(rateHz = 0)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.setSpeed(1.5f)
            player.play()
            assertTrue(awaitUntil(2_000) { player.playbackState() == FlashAudioPlaybackState.Ended })
            assertTrue(sink.framesWritten in 52L..76L, "played ${sink.framesWritten} frames")
            assertEquals(12L, player.positionMs())
        } finally {
            player.release()
        }
    }

    @Test
    fun `a temporarily unavailable mixer can be retried`() {
        val note = sineWav("mixer-retry.wav")
        val sink = FakeSink(rateHz = 0)
        val attempts = AtomicInteger()
        val player = JvmAudioPlayer(note.absolutePath) {
            if (attempts.incrementAndGet() == 1) throw LineUnavailableException("temporarily busy")
            sink
        }

        try {
            player.play()
            assertTrue(awaitUntil(2_000) { attempts.get() == 1 && !player.playbackThreadAlive() })
            player.play()
            assertTrue(awaitUntil(1_000) { sink.framesWritten > 0 }, "retry never wrote to the reopened mixer")
            assertEquals(2, attempts.get())
        } finally {
            player.release()
        }
    }

    @Test
    fun `pause does not wait for a mixer that is still opening`() {
        val note = sineWav("slow-open.wav")
        val sink = FakeSink(rateHz = 0)
        val opening = CountDownLatch(1)
        val allowOpen = CountDownLatch(1)
        val player = JvmAudioPlayer(note.absolutePath) {
            opening.countDown()
            allowOpen.await(3, TimeUnit.SECONDS)
            sink
        }
        val pause = FutureTask { player.pause() }
        try {
            player.play()
            assertTrue(opening.await(2, TimeUnit.SECONDS))
            Thread(pause).apply { isDaemon = true }.start()
            val responsive = try {
                pause.get(750, TimeUnit.MILLISECONDS)
                true
            } catch (_: TimeoutException) {
                false
            }
            assertTrue(responsive, "pause waited for the mixer factory")
            assertFalse(player.isPlaying())
        } finally {
            allowOpen.countDown()
            player.release()
        }
    }

    @Test
    fun `rapid pause and play leave line operations owned by one thread`() {
        val note = sineWav("rapid-pause.wav", durationMs = 800, rateHz = 44_100)
        val sink = FakeSink(rateHz = 44_100)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(2_000) { sink.framesWritten > 0 })
            repeat(16) {
                player.pause()
                player.play()
            }
            assertTrue(awaitUntil(3_000) { player.playbackState() == FlashAudioPlaybackState.Ended })
        } finally {
            player.release()
        }
        assertTrue(awaitUntil(1_000) { sink.closes == 1 })
        assertEquals(1, sink.controlThreads.toSet().size, "line controls escaped the playback thread")
    }

    @Test
    fun `paused output retries a partially accepted block without dropping samples`() {
        val note = sineWav("short-write.wav", durationMs = 64)
        val pcm = assertNotNull(decodeJdkStreamToPcm(note))
        val view = java.nio.ByteBuffer.wrap(pcm.bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val expected = ShortArray(view.remaining()).also { view.get(it) }
        val allowWrite = AtomicBoolean(false)
        val calls = AtomicInteger()
        val sink = FakeSink(0, accept = { frames ->
            when {
                calls.incrementAndGet() == 1 -> 3
                allowWrite.get() -> frames
                else -> 0
            }
        }, keepSamples = true)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(2_000) { calls.get() >= 2 && sink.framesWritten == 3L })
            player.pause()
            assertTrue(awaitUntil(2_000) { sink.stops == 1 })
            assertEquals(FlashAudioPlaybackState.Paused, player.playbackState())
            assertEquals(0, sink.flushes)

            allowWrite.set(true)
            player.play()
            assertTrue(awaitUntil(2_000) { player.playbackState() == FlashAudioPlaybackState.Ended })
            assertEquals(expected.toList(), sink.samples())
        } finally {
            player.release()
        }
    }

    @Test
    fun `play after pausing at EOF restarts the still queued mixer`() {
        val note = sineWav("queued-tail.wav", durationMs = 64)
        val busy = AtomicBoolean(true)
        val sink = FakeSink(0, mixerPending = busy::get)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(2_000) { sink.pendingPolls > 0 })
            player.pause()
            assertTrue(awaitUntil(2_000) { sink.stops == 1 })
            assertEquals(FlashAudioPlaybackState.Paused, player.playbackState())
            assertEquals(0, sink.flushes)

            player.play()
            assertTrue(awaitUntil(2_000) { sink.starts == 2 && player.isPlaying() })
            busy.set(false)
            assertTrue(awaitUntil(2_000) { player.playbackState() == FlashAudioPlaybackState.Ended })
            assertEquals(64L, player.positionMs())
        } finally {
            player.release()
        }
    }

    @Test
    fun `seeking during the EOF mixer wait flushes stale audio and plays from the new position`() {
        val note = sineWav("seek-eof.wav", durationMs = 80)
        val busy = AtomicBoolean(true)
        val sink = FakeSink(0, mixerPending = busy::get)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(2_000) { sink.pendingPolls > 0 })
            val originalFrames = sink.framesWritten
            player.seekTo(40L)
            assertTrue(awaitUntil(2_000) { sink.flushes == 1 && sink.framesWritten > originalFrames })
            assertEquals(FlashAudioPlaybackState.Playing, player.playbackState())
            busy.set(false)
            assertTrue(awaitUntil(2_000) { player.playbackState() == FlashAudioPlaybackState.Ended })
            assertEquals(80L, player.positionMs())
        } finally {
            player.release()
        }
    }

    @Test
    fun `a seek during decoder read applies promptly and discards the old decoded block`() {
        val note = sineWav("slow-reader.wav", durationMs = 1)
        val reading = CountDownLatch(1)
        val allowRead = CountDownLatch(1)
        val reader = object : PcmReader {
            override val format = AudioFormat(8_000f, 16, 1, true, false)
            private var position = 0L

            override fun read(out: ShortArray, frames: Int): Int {
                if (position == 0L) {
                    reading.countDown()
                    check(allowRead.await(5, TimeUnit.SECONDS))
                }
                val count = minOf(frames.toLong(), totalFrames() - position).toInt()
                out.fill(if (position == 0L) 123 else 456, 0, count)
                position += count
                return count
            }

            override fun seekToFrame(frame: Long) { position = frame }
            override fun totalFrames(): Long = 1_600
            override fun close() = Unit
        }
        val sink = FakeSink(0, keepSamples = true)
        val player = JvmAudioPlayer(note.absolutePath, readerFactory = { reader }) { sink }
        val seek = FutureTask { player.seekTo(50L) }

        try {
            player.play()
            assertTrue(reading.await(2, TimeUnit.SECONDS))
            Thread(seek).apply { isDaemon = true }.start()
            seek.get(1, TimeUnit.SECONDS)
            assertEquals(50L, player.positionMs())
            assertEquals(FlashAudioPlaybackState.Buffering, player.playbackState())
            allowRead.countDown()
            assertTrue(awaitUntil(2_000) { player.playbackState() == FlashAudioPlaybackState.Ended })
            assertEquals(List(1_200) { 456.toShort() }, sink.samples())
        } finally {
            allowRead.countDown()
            player.release()
        }
    }

    @Test
    fun `slow playback drains ready hops before each decoder block`() {
        val note = sineWav("slow-rate.wav", durationMs = 1)
        val sink = FakeSink(0)
        val total = 4_096L * 72
        var maxBuffered = 0L
        val reader = object : PcmReader {
            override val format = AudioFormat(8_000f, 16, 1, true, false)
            private var position = 0L

            override fun read(out: ShortArray, frames: Int): Int {
                maxBuffered = maxOf(maxBuffered, position - sink.framesWritten / 2)
                val count = minOf(frames.toLong(), total - position).toInt()
                out.fill(123, 0, count)
                position += count
                return count
            }

            override fun seekToFrame(frame: Long) { position = frame }
            override fun totalFrames(): Long = total
            override fun close() = Unit
        }
        val player = JvmAudioPlayer(note.absolutePath, readerFactory = { reader }) { sink }

        try {
            player.setSpeed(0.5f)
            player.play()
            assertTrue(awaitUntil(8_000) { player.playbackState() == FlashAudioPlaybackState.Ended })
            assertEquals(total * 2, sink.framesWritten)
            assertTrue(maxBuffered <= 384, "retained $maxBuffered frames before a decoder read")
        } finally {
            player.release()
        }
    }

    @Test
    fun `decoder failures report Failed rather than Ended`() {
        val note = sineWav("read-error.wav", durationMs = 1)
        val reader = object : PcmReader {
            override val format = AudioFormat(8_000f, 16, 1, true, false)
            override fun read(out: ShortArray, frames: Int): Int = throw IOException("truncated recording")
            override fun seekToFrame(frame: Long) = Unit
            override fun totalFrames(): Long = 0
            override fun close() = Unit
        }
        val sink = FakeSink(0)
        val player = JvmAudioPlayer(note.absolutePath, readerFactory = { reader }) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(2_000) { player.playbackState() == FlashAudioPlaybackState.Failed })
            assertEquals(FlashAudioFailure.PlaybackError, player.failure())
            assertEquals(0L, sink.framesWritten)
            assertEquals(1, sink.closes)
        } finally {
            player.release()
        }
    }

    @Test
    fun `source line writes no more than its frame-aligned availability and reports a short count`() {
        val format = AudioFormat(8_000f, 16, 2, true, false)
        var available = 9
        val writes = mutableListOf<List<Byte>>()
        val line = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SourceDataLine::class.java)) { _, method, args ->
            when (method.name) {
                "isOpen" -> true
                "available" -> available
                "getBufferSize" -> 20
                // A mixer that never advances its rendered-frame count: occupancy alone decides.
                "getLongFramePosition" -> 0L
                "write" -> {
                    val (bytes, offset, length) = checkNotNull(args)
                    val start = offset as Int
                    writes.add((bytes as ByteArray).copyOfRange(start, start + (length as Int)).toList())
                    4 // One stereo frame, even though the line was asked to accept two.
                }
                else -> error("unexpected line call: ${method.name}")
            }
        } as SourceDataLine
        val target = SourceDataLineSink(line, format)
        val samples = shortArrayOf(0, 0, 0x0123, 0x4567, -2, 0x7FFF, 0x09AB, 0x1555)

        // Nothing written by this sink yet: whatever the occupancy says, none of it is ours to wait for.
        assertFalse(target.hasPendingAudio())
        assertEquals(1, target.write(samples, offsetFrames = 1, frames = 3))
        assertTrue(target.hasPendingAudio())
        assertEquals(1L, target.queuedFrames())
        assertEquals(listOf<Byte>(0x23, 0x01, 0x67, 0x45, -2, -1, 0xFF.toByte(), 0x7F), writes.single())
        available = 3
        assertEquals(0, target.write(samples, offsetFrames = 2, frames = 2))
        assertEquals(1, writes.size)
        available = 20
        assertFalse(target.hasPendingAudio())
    }

    @Test
    fun `play streams through the sink and reaches the end`() {
        // 44.1 kHz so a 4096-frame block is ~93 ms of audio: the loop gets several real iterations in
        // the time a test is willing to spend.
        val note = sineWav("stream.wav", durationMs = 100, rateHz = 44_100)
        val sink = FakeSink(rateHz = 44_100)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(5_000) { sink.framesWritten > 0 }, "nothing was written to the sink")
            assertTrue(awaitUntil(5_000) { player.playbackState() == FlashAudioPlaybackState.Ended }, "playback never finished")

            assertTrue(sink.framesWritten > 0)
            // 100 ms of a mono 44.1 kHz note: the reported position is in media frames, so it reaches ~100.
            assertEquals(100L, player.positionMs())
            assertTrue(sink.pendingPolls >= 1, "the mixer queue was not checked at EOF")
            assertTrue(sink.maxWriteFrames <= 8_192, "a single write was ${sink.maxWriteFrames} frames")
            // ERROR-1082: an ended note gives its line back instead of holding it until release.
            assertTrue(awaitUntil(1_000) { sink.closes == 1 }, "the ended note kept its line open")
        } finally {
            player.release()
        }
        assertTrue(awaitUntil(1_000) { !player.playbackThreadAlive() })
        assertEquals(1, sink.closes, "the line must be closed exactly once")
    }

    @Test
    fun `pause stops writing and resume continues from the same position`() {
        val note = sineWav("pause.wav", durationMs = 800, rateHz = 44_100)
        val sink = FakeSink(rateHz = 44_100)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(3_000) { sink.framesWritten > 0 })
            assertTrue(awaitUntil(3_000) { player.positionMs() > 0L }, "accepted audio was not published")

            player.pause()
            // Let the block that was already accepted reach the sink and be published, then take the
            // baseline once the position has stopped moving. A fixed sleep is not enough on a loaded
            // machine: one in-flight block (about 93 ms) can land after it.
            var settled = player.positionMs()
            var stableSince = System.nanoTime()
            val settleDeadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() - stableSince < 200_000_000L && System.nanoTime() < settleDeadline) {
                Thread.sleep(20)
                val now = player.positionMs()
                if (now != settled) {
                    settled = now
                    stableSince = System.nanoTime()
                }
            }
            val pausedPosition = player.positionMs()
            val pausedFrames = sink.framesWritten
            assertTrue(pausedPosition > 0L, "pause was taken before any audio played")

            Thread.sleep(250)
            assertEquals(pausedPosition, player.positionMs(), "the position moved while paused")
            assertEquals(pausedFrames, sink.framesWritten, "the sink kept receiving audio while paused")

            player.play()
            assertTrue(
                awaitUntil(3_000) { player.positionMs() > pausedPosition },
                "playback did not resume from where it paused",
            )
            assertTrue(sink.framesWritten > pausedFrames)
        } finally {
            player.release()
        }
    }

    @Test
    fun `a speed change keeps playing from the same position`() {
        val totalFrames = 44_100L * 600 / 1_000
        val note = sineWav("speed.wav", durationMs = 600, rateHz = 44_100)
        val sink = FakeSink(rateHz = 44_100)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(3_000) { sink.framesWritten > 0 })

            val before = player.positionMs()
            player.setSpeed(1.5f)
            assertTrue(player.positionMs() >= before, "the position jumped backwards on a speed change")
            assertTrue(
                awaitUntil(500) { player.positionMs() >= before },
                "the position regressed after the speed change",
            )

            assertTrue(awaitUntil(5_000) { player.playbackState() == FlashAudioPlaybackState.Ended }, "playback never finished at 1.5x")
            // Compressed playback must have written visibly fewer output frames than the media it covers.
            assertTrue(
                sink.framesWritten < totalFrames,
                "1.5x wrote ${sink.framesWritten} of $totalFrames frames",
            )
            assertTrue(player.positionMs() >= 500L, "position was ${player.positionMs()} ms at the end")
        } finally {
            player.release()
        }
    }

    @Test
    fun `seek moves the reported position without rebuilding`() {
        val note = sineWav("seek.wav", durationMs = 400, rateHz = 44_100)
        val sink = FakeSink(rateHz = 44_100)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(3_000) { sink.framesWritten > 0 })

            player.seekTo(200L)
            assertTrue(
                awaitUntil(2_000) { player.positionMs() in 160L..240L },
                "position after seek was ${player.positionMs()} ms",
            )
            // It must keep playing: a seek is not a stop, and the sink keeps receiving frames.
            val afterSeek = sink.framesWritten
            assertTrue(
                awaitUntil(2_000) { sink.framesWritten > afterSeek },
                "playback stopped after the seek",
            )
        } finally {
            player.release()
        }
    }

    @Test
    fun `release closes the sink exactly once and silences later calls`() {
        val note = sineWav("release.wav", durationMs = 300, rateHz = 44_100)
        val sink = FakeSink(rateHz = 44_100)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        player.play()
        assertTrue(awaitUntil(3_000) { sink.framesWritten > 0 })
        player.release()

        player.play()
        player.pause()
        player.seekTo(50L)
        player.setSpeed(2f)
        player.release()

        assertFalse(player.isPlaying())
        assertTrue(awaitUntil(1_000) { !player.playbackThreadAlive() })
        assertEquals(1, sink.closes, "the sink was closed ${sink.closes} times")
    }

    @Test
    fun `a null sink degrades to silence without a thread`() {
        // The headless case: `AudioSystem.getSourceDataLine` has nothing to give and the factory says so.
        val note = sineWav("headless.wav", durationMs = 100, rateHz = 44_100)
        val player = JvmAudioPlayer(note.absolutePath) { null }

        try {
            player.play()
            assertFalse(player.isPlaying())
            assertEquals(0L, player.positionMs())
            // The playback thread must exit rather than spin on a machine that cannot play anything.
            assertTrue(awaitUntil(2_000) { !player.playbackThreadAlive() }, "the playback thread kept running")
            player.pause()
            player.seekTo(10L)
            assertFalse(player.isPlaying())
        } finally {
            player.release()
        }
    }

    // ------------------------------------------------ telegram-fix voice (ERROR-1079..1082)

    @Test
    fun `an ended note closes its line and reader, and replay reopens them from zero`() {
        val note = sineWav("ended-close.wav", durationMs = 60)
        val sinks = mutableListOf<FakeSink>()
        val readerCloses = AtomicInteger()
        val player = JvmAudioPlayer(
            note.absolutePath,
            readerFactory = { file -> ClosingReader(JdkPcmReader(file), readerCloses) },
        ) { FakeSink(0).also { synchronized(sinks) { sinks += it } } }

        try {
            player.play()
            assertTrue(awaitUntil(2_000) { player.playbackState() == FlashAudioPlaybackState.Ended })
            assertTrue(awaitUntil(1_000) { !player.playbackThreadAlive() }, "the worker outlived the note")
            assertEquals(1, synchronized(sinks) { sinks.single().closes })
            assertEquals(1, readerCloses.get(), "the ended note kept its file open")

            player.play()
            assertTrue(awaitUntil(2_000) { synchronized(sinks) { sinks.size } == 2 })
            assertTrue(awaitUntil(2_000) { player.playbackState() == FlashAudioPlaybackState.Ended })
            assertEquals(60L, player.positionMs())
            assertTrue(synchronized(sinks) { sinks[1].framesWritten } >= 400L, "the replay did not start at zero")
        } finally {
            player.release()
        }
    }

    @Test
    fun `a pause longer than the idle limit closes I O and play resumes at the paused position`() {
        val note = sineWav("idle-close.wav", durationMs = 800, rateHz = 44_100)
        val sinks = mutableListOf<FakeSink>()
        val seeks = ConcurrentLinkedQueue<Long>()
        val player = JvmAudioPlayer(
            note.absolutePath,
            readerFactory = { file -> SeekRecordingReader(JdkPcmReader(file), seeks) },
            pausedIdleCloseMs = 80L,
        ) { FakeSink(44_100).also { synchronized(sinks) { sinks += it } } }

        try {
            player.play()
            assertTrue(awaitUntil(3_000) { player.positionMs() > 50L })
            player.pause()
            assertTrue(awaitUntil(2_000) { !player.playbackThreadAlive() }, "an idle pause kept the worker and line")
            assertEquals(1, synchronized(sinks) { sinks.single().closes })
            val paused = player.positionMs()
            assertEquals(FlashAudioPlaybackState.Paused, player.playbackState())

            player.play()
            assertTrue(awaitUntil(2_000) { synchronized(sinks) { sinks.size } == 2 && player.isPlaying() })
            val resumedAtFrame = seeks.last()
            assertTrue(abs(resumedAtFrame - paused * 44_100L / 1_000L) <= 44L, "reopened at frame $resumedAtFrame, paused at $paused ms")
            assertTrue(player.positionMs() >= paused, "the position went back after the reopen")
        } finally {
            player.release()
        }
    }

    @Test
    fun `release waits for the worker so the line and file are closed when it returns`() {
        val note = sineWav("release-join.wav", durationMs = 2_000, rateHz = 44_100)
        val sink = FakeSink(44_100)
        val player = JvmAudioPlayer(note.absolutePath) { sink }
        player.play()
        assertTrue(awaitUntil(3_000) { sink.framesWritten > 0 })

        player.release()

        assertFalse(player.playbackThreadAlive(), "release returned while the worker was still running")
        assertEquals(1, sink.closes)
    }

    @Test
    fun `the reported position is what was heard, not what the mixer has queued`() {
        // ERROR-1081: 4 410 frames (100 ms at 44.1 kHz) stay queued in this mixer at all times.
        val queued = 4_410L
        val note = sineWav("heard.wav", durationMs = 1_000, rateHz = 44_100)
        val sink = FakeSink(44_100, queued = { written -> minOf(written, queued) })
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(3_000) { sink.framesWritten > queued * 3 })
            val heardMs = player.positionMs()
            val acceptedMs = sink.framesWritten * 1_000L / 44_100L
            assertTrue(heardMs > 0L)
            assertTrue(heardMs + 90L <= acceptedMs, "position $heardMs ms is not behind accepted $acceptedMs ms")
        } finally {
            player.release()
        }
    }

    @Test
    fun `a mixer that never reports an empty queue still ends the note`() {
        // ERROR-1080: some Linux mixers never report `available() == bufferSize`.
        val note = sineWav("stuck-mixer.wav", durationMs = 50)
        val sink = FakeSink(0, mixerPending = { true }, queued = { 400L })
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(
                awaitUntil(4_000) { player.playbackState() == FlashAudioPlaybackState.Ended },
                "the note never ended on a mixer that never drains",
            )
            assertEquals(50L, player.positionMs())
        } finally {
            player.release()
        }
    }

    @Test
    fun `an Ogg Opus note fails as an unsupported format and every failure has a reason`() {
        val ogg = File(tempDir, "note.ogg").apply { writeBytes("OggS".toByteArray() + ByteArray(256)) }
        val opus = JvmAudioPlayer(ogg.absolutePath) { FakeSink(0) }
        val missing = JvmAudioPlayer(File(tempDir, "gone.m4a").absolutePath) { FakeSink(0) }
        val headless = JvmAudioPlayer(sineWav("headless-reason.wav").absolutePath) { null }

        try {
            for ((player, reason) in listOf(
                opus to FlashAudioFailure.UnsupportedFormat,
                missing to FlashAudioFailure.SourceMissing,
                headless to FlashAudioFailure.OutputUnavailable,
            )) {
                player.play()
                assertTrue(awaitUntil(2_000) { player.playbackState() == FlashAudioPlaybackState.Failed }, "$reason never failed")
                assertEquals(reason, player.failure())
            }
            // A retry clears the reason until the attempt fails again.
            opus.play()
            assertNull(opus.failure())
            assertTrue(awaitUntil(2_000) { opus.failure() == FlashAudioFailure.UnsupportedFormat })
        } finally {
            opus.release()
            missing.release()
            headless.release()
        }
    }

    private class ClosingReader(private val delegate: PcmReader, private val closes: AtomicInteger) : PcmReader by delegate {
        override fun close() {
            closes.incrementAndGet()
            delegate.close()
        }
    }

    private class SeekRecordingReader(
        private val delegate: PcmReader,
        private val seeks: ConcurrentLinkedQueue<Long>,
    ) : PcmReader by delegate {
        override fun seekToFrame(frame: Long) {
            seeks.add(frame)
            delegate.seekToFrame(frame)
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Original chirp synthesized at 44.1 kHz, encoded once with Windows Media Foundation AAC-LC. */
    private fun aacChirp(): File = File(tempDir, "seek-chirp.m4a").also { note ->
        assertNotNull(javaClass.getResourceAsStream("/seek-chirp.m4a")).use { input ->
            note.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun awaitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(5)
        }
        return condition()
    }

    /**
     * A mixer stand-in: records what it was asked to play and paces writes at real time so the player's
     * position and pause behaviour can be observed instead of racing to the end of the note.
     */
    private class FakeSink(
        private val rateHz: Int,
        private val accept: (Int) -> Int = { it },
        private val mixerPending: () -> Boolean = { false },
        private val keepSamples: Boolean = false,
        /** Frames still unheard, given the frames written since the last flush. Default: none. */
        private val queued: (Long) -> Long = { 0L },
    ) : AudioSink {
        @Volatile private var writtenSinceFlush = 0L
        private val lock = Any()

        @Volatile
        private var closed = false

        @Volatile var starts = 0
            private set
        @Volatile var stops = 0
            private set
        @Volatile var flushes = 0
            private set
        @Volatile var pendingPolls = 0
            private set
        @Volatile var closes = 0
            private set
        @Volatile var framesWritten = 0L
            private set
        @Volatile var maxWriteFrames = 0
            private set
        val writes = mutableListOf<Int>()
        val controlThreads = ConcurrentLinkedQueue<Thread>()
        private val writtenSamples = mutableListOf<Short>()

        fun samples(): List<Short> = synchronized(lock) { writtenSamples.toList() }

        override fun start() {
            controlThreads.add(Thread.currentThread())
            synchronized(lock) { starts++ }
        }

        override fun stop() {
            controlThreads.add(Thread.currentThread())
            synchronized(lock) { stops++ }
        }

        override fun flush() {
            controlThreads.add(Thread.currentThread())
            synchronized(lock) {
                flushes++
                writtenSinceFlush = 0L
            }
        }

        override fun queuedFrames(): Long = queued(writtenSinceFlush)

        override fun hasPendingAudio(): Boolean {
            controlThreads.add(Thread.currentThread())
            synchronized(lock) { pendingPolls++ }
            return mixerPending()
        }

        override fun close() {
            controlThreads.add(Thread.currentThread())
            synchronized(lock) {
                closes++
                closed = true
            }
        }

        override fun write(samples: ShortArray, offsetFrames: Int, frames: Int): Int {
            if (closed) return 0
            val count = accept(frames)
            synchronized(lock) {
                writes += count
                if (keepSamples) repeat(count) { writtenSamples.add(samples[offsetFrames + it]) }
                framesWritten += count
                writtenSinceFlush += count
                if (count > maxWriteFrames) maxWriteFrames = count
            }
            if (rateHz > 0 && count > 0) {
                Thread.sleep((count * 1_000L / rateHz).coerceAtLeast(1L))
            }
            return count
        }
    }

    /** A real WAV the JDK tier accepts, with a controllable duration and sample rate. */
    private fun sineWav(name: String, durationMs: Int = 100, rateHz: Int = 8_000): File {
        val rate = rateHz
        val count = (rate * durationMs) / 1000
        val samples = (0 until count).map { i ->
            (Math.sin(2.0 * Math.PI * 440.0 * i / rate) * 10000).toInt().toShort()
        }
        val data = java.nio.ByteBuffer.allocate(samples.size * 2)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        samples.forEach { data.putShort(it) }
        val pcm = data.array()
        val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + pcm.size)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1) // PCM
        header.putShort(1) // mono
        header.putInt(rate)
        header.putInt(rate * 2)
        header.putShort(2) // block align
        header.putShort(16) // bits
        header.put("data".toByteArray())
        header.putInt(pcm.size)
        return File(tempDir, name).apply {
            outputStream().use { out ->
                out.write(header.array())
                out.write(pcm)
            }
        }
    }
}
