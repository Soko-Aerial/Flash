package com.transfer.flash.ui.shims

import java.io.File
import java.nio.file.Files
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
 * JCodec AAC fallback's fail-closed shape (garbage in, null out, never a throw), and the streaming
 * player driven by a [FakeSink] that records what a mixer would have received. Positive AAC decode of
 * a real `.m4a` is proven live (owner hardware run); headless CI has no AAC fixture, so there is
 * deliberately no test that plays one.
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
    fun `play streams through the sink and reaches the end`() {
        // 44.1 kHz so a 4096-frame block is ~93 ms of audio: the loop gets several real iterations in
        // the time a test is willing to spend.
        val note = sineWav("stream.wav", durationMs = 100, rateHz = 44_100)
        val sink = FakeSink(rateHz = 44_100)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(5_000) { sink.framesWritten > 0 }, "nothing was written to the sink")
            assertTrue(awaitUntil(5_000) { !player.isPlaying() }, "playback never finished")

            assertTrue(sink.framesWritten > 0)
            // 100 ms of a mono 44.1 kHz note: the reported position is in media frames, so it reaches ~100.
            assertTrue(player.positionMs() >= 90L, "position was ${player.positionMs()} ms")
            assertTrue(sink.drains >= 1, "the sink was never drained")
            assertTrue(sink.maxWriteFrames <= 8_192, "a single write was ${sink.maxWriteFrames} frames")
            assertEquals(0, sink.closes, "the sink was closed before release")
        } finally {
            player.release()
        }
        assertEquals(1, sink.closes, "release must close the line exactly once")
    }

    @Test
    fun `pause stops writing and resume continues from the same position`() {
        val note = sineWav("pause.wav", durationMs = 800, rateHz = 44_100)
        val sink = FakeSink(rateHz = 44_100)
        val player = JvmAudioPlayer(note.absolutePath) { sink }

        try {
            player.play()
            assertTrue(awaitUntil(3_000) { sink.framesWritten > 0 })

            player.pause()
            // Let the block that was already produced reach the sink, then take the baseline.
            Thread.sleep(150)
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

            assertTrue(awaitUntil(5_000) { !player.isPlaying() }, "playback never finished at 1.5x")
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

        assertEquals(1, sink.closes, "the sink was closed ${sink.closes} times")
        assertFalse(player.isPlaying())
        assertTrue(awaitUntil(1_000) { !player.playbackThreadAlive() })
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

    // ---------------------------------------------------------------- helpers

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
    private class FakeSink(private val rateHz: Int) : AudioSink {
        private val lock = Any()

        @Volatile
        private var closed = false

        var starts = 0
            private set
        var stops = 0
            private set
        var flushes = 0
            private set
        var drains = 0
            private set
        var closes = 0
            private set
        var framesWritten = 0L
            private set
        var maxWriteFrames = 0
            private set
        val writes = mutableListOf<Int>()

        override fun start() {
            synchronized(lock) { starts++ }
        }

        override fun stop() {
            synchronized(lock) { stops++ }
        }

        override fun flush() {
            synchronized(lock) { flushes++ }
        }

        override fun drain() {
            synchronized(lock) { drains++ }
        }

        override fun close() {
            synchronized(lock) {
                closes++
                closed = true
            }
        }

        override fun write(samples: ShortArray, offsetFrames: Int, frames: Int): Boolean {
            if (closed) return false
            synchronized(lock) {
                writes += frames
                framesWritten += frames
                if (frames > maxWriteFrames) maxWriteFrames = frames
            }
            if (rateHz > 0 && frames > 0) {
                Thread.sleep((frames * 1_000L / rateHz).coerceAtLeast(1L))
            }
            return !closed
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
