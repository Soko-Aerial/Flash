package com.transfer.flash.ui.shims

import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@androidx.annotation.OptIn(UnstableApi::class)
class AndroidAudioPlayerTest {
    @Test
    fun `a seek before play is applied when the decoder is created`() {
        val backend = FakeExoPlayer()
        val audio = player(backend)

        audio.seekTo(1_250L)
        assertNull(backend.mediaItem)
        audio.play()

        assertEquals(listOf(1_250L), backend.seeks)
        assertEquals(1_250L, audio.positionMs())
        assertTrue(backend.playWhenReady)
    }

    @Test
    fun `release clears an unused seek and prevents a decoder from being created`() {
        val backend = FakeExoPlayer()
        val audio = player(backend)
        audio.seekTo(1_250L)
        audio.release()
        audio.play()

        assertEquals(0L, audio.positionMs())
        assertEquals(FlashAudioPlaybackState.Idle, audio.playbackState())
        assertNull(backend.mediaItem)
    }

    @Test
    fun `filesystem filenames may contain a colon`() {
        val backend = FakeExoPlayer()
        val androidPath = "/storage/emulated/0/lunch: note.m4a"
        player(backend, androidPath).play()

        val uri = requireNotNull(backend.mediaItem?.localConfiguration?.uri)
        assertEquals(Uri.fromFile(File(androidPath)), uri)
    }

    @Test
    fun `file and content URI schemes are accepted regardless of casing`() {
        val sources = listOf(
            "FILE:///sdcard/note%20one.m4a" to "file:///sdcard/note%20one.m4a",
            "CONTENT://documents/voice%3Anote" to "content://documents/voice%3Anote",
        )
        for ((supplied, normalized) in sources) {
            val backend = FakeExoPlayer()
            player(backend, supplied).play()
            assertEquals(normalized, backend.mediaItem?.localConfiguration?.uri?.toString())
        }
    }

    @Test
    fun `voice notes are speech media with audio focus and noisy-route handling`() {
        val backend = FakeExoPlayer()
        val focus = FakeFocus()
        val audio = player(backend, focus = focus)
        audio.setSpeed(1.5f)
        audio.play()

        assertEquals(C.USAGE_MEDIA, backend.attributes?.usage)
        assertEquals(C.AUDIO_CONTENT_TYPE_SPEECH, backend.attributes?.contentType)
        // ADR-384: Media3 would hold permanent AUDIOFOCUS_GAIN; the transient seam owns focus.
        assertFalse(backend.handlesFocus)
        assertTrue(focus.held)
        assertTrue(backend.handlesBecomingNoisy)
        assertEquals(1.5f, backend.parameters?.speed)
        assertTrue(backend.prepared)
    }

    @Test
    fun `buffering and transient suppression preserve intent but permanent focus loss pauses`() {
        val backend = FakeExoPlayer()
        backend.stateAfterPrepare = Player.STATE_IDLE
        val audio = player(backend)
        assertEquals(FlashAudioPlaybackState.Idle, audio.playbackState())
        audio.play()
        assertEquals(FlashAudioPlaybackState.Buffering, audio.playbackState())

        backend.state = Player.STATE_BUFFERING
        backend.dispatchEvents()
        assertEquals(FlashAudioPlaybackState.Buffering, audio.playbackState())

        backend.state = Player.STATE_READY
        backend.dispatchEvents()
        assertEquals(FlashAudioPlaybackState.Playing, audio.playbackState())

        backend.positionMs = 700L
        backend.suppression = Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
        backend.dispatchEvents()
        assertEquals(FlashAudioPlaybackState.PausedTransient, audio.playbackState())
        assertFalse(audio.isPlaying())
        assertEquals(700L, audio.positionMs())

        backend.suppression = Player.PLAYBACK_SUPPRESSION_REASON_NONE
        backend.dispatchEvents()
        assertEquals(FlashAudioPlaybackState.Playing, audio.playbackState())

        backend.playWhenReady = false
        backend.dispatchEvents()
        assertEquals(FlashAudioPlaybackState.Paused, audio.playbackState())
        assertEquals(700L, audio.positionMs())
    }

    @Test
    fun `Media3 can finish before the recorded metadata duration and replay from zero`() {
        val backend = FakeExoPlayer()
        val audio = player(backend)
        audio.play()
        backend.positionMs = 2_250L
        backend.state = Player.STATE_ENDED
        backend.dispatchEvents()

        assertEquals(FlashAudioPlaybackState.Ended, audio.playbackState())
        assertEquals(2_250L, audio.positionMs())
        audio.play()

        assertEquals(listOf(0L), backend.seeks)
        assertTrue(backend.playWhenReady)
    }

    @Test
    fun `player errors release the decoder and later idle callbacks cannot hide failure`() {
        val backend = FakeExoPlayer()
        val audio = player(backend)
        audio.play()
        backend.positionMs = 430L
        val listener = backend.listener
        listener?.onPlayerError(PlaybackException("Bad audio", null, PlaybackException.ERROR_CODE_DECODING_FAILED))

        assertEquals(FlashAudioPlaybackState.Failed, audio.playbackState())
        assertEquals(1, backend.releaseCount)
        assertEquals(430L, audio.positionMs())
        backend.state = Player.STATE_IDLE
        listener?.onEvents(backend.player, FakeExoPlayer.events)
        assertEquals(FlashAudioPlaybackState.Failed, audio.playbackState())
        audio.release()
        assertEquals(1, backend.releaseCount)
    }

    @Test
    fun `scrubbing a finished note does not start audio by itself`() {
        // ERROR-1079: Media3 keeps playWhenReady = true at STATE_ENDED, so a later seek resumed audio
        // while the card showed Paused and held no coordinator claim.
        val backend = FakeExoPlayer()
        val focus = FakeFocus()
        val audio = player(backend, focus = focus)
        audio.play()
        backend.state = Player.STATE_READY
        backend.dispatchEvents()
        backend.positionMs = 2_000L
        backend.state = Player.STATE_ENDED
        backend.dispatchEvents()

        assertEquals(FlashAudioPlaybackState.Ended, audio.playbackState())
        assertFalse(backend.playWhenReady, "the finished note must drop its play intent")
        assertFalse(focus.held, "the finished note must give focus back")

        audio.seekTo(900L)
        backend.settleAfterSeek()
        assertEquals(FlashAudioPlaybackState.Paused, audio.playbackState())
        assertFalse(backend.isPlayingNow(), "a scrub after the end started audio")

        audio.play()
        backend.settleAfterSeek()
        assertEquals(FlashAudioPlaybackState.Playing, audio.playbackState())
        assertEquals(listOf(900L), backend.seeks, "play after a scrub resumes at the scrub, not zero")
        assertTrue(focus.held)
    }

    @Test
    fun `a failed note reports why and a later play rebuilds the player at the failure position`() {
        val backend = FakeExoPlayer()
        val audio = player(backend)
        audio.play()
        backend.positionMs = 610L
        backend.listener?.onPlayerError(
            PlaybackException("no decoder", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED),
        )
        assertEquals(FlashAudioPlaybackState.Failed, audio.playbackState())
        assertEquals(FlashAudioFailure.UnsupportedFormat, audio.failure())
        assertEquals(1, backend.created)

        audio.seekTo(1_200L)
        assertEquals(1_200L, audio.positionMs(), "a seek on a failed note is kept for the retry")
        audio.play()

        assertEquals(2, backend.created, "retry must build a new decoder")
        assertNull(audio.failure())
        assertEquals(1_200L, backend.seeks.last())
        assertTrue(backend.playWhenReady)
    }

    @Test
    fun `missing sources report SourceMissing and decoder IO errors map to it too`() {
        val audio = player(FakeExoPlayer(), source = "relative/voice.m4a")
        audio.play()
        assertEquals(FlashAudioPlaybackState.Failed, audio.playbackState())
        assertEquals(FlashAudioFailure.SourceMissing, audio.failure())

        val backend = FakeExoPlayer()
        val other = player(backend)
        other.play()
        backend.listener?.onPlayerError(
            PlaybackException("gone", null, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND),
        )
        assertEquals(FlashAudioFailure.SourceMissing, other.failure())
    }

    @Test
    fun `transient focus is requested on play, given back on pause, and a transient loss resumes on regain`() {
        val backend = FakeExoPlayer()
        val focus = FakeFocus()
        val audio = player(backend, focus = focus)
        audio.play()
        backend.state = Player.STATE_READY
        backend.dispatchEvents()
        assertTrue(focus.held)
        assertEquals(FlashAudioPlaybackState.Playing, audio.playbackState())

        focus.listener!!.onFocusLost(transient = true)
        assertEquals(FlashAudioPlaybackState.PausedTransient, audio.playbackState())
        assertFalse(backend.playWhenReady)
        backend.dispatchEvents()
        assertEquals(FlashAudioPlaybackState.PausedTransient, audio.playbackState(), "an event must not demote it to Paused")

        focus.listener!!.onFocusRegained()
        assertEquals(FlashAudioPlaybackState.Playing, audio.playbackState())

        audio.pause()
        assertFalse(focus.held, "a paused note must not hold focus")
        assertEquals(1, focus.abandons)

        audio.play()
        focus.listener!!.onFocusLost(transient = false)
        assertEquals(FlashAudioPlaybackState.Paused, audio.playbackState())
        assertFalse(focus.held)
    }

    @Test
    fun `refused focus fails as AudioBusy without building a decoder, and a retry can still play`() {
        val backend = FakeExoPlayer()
        val focus = FakeFocus(grant = false)
        val audio = player(backend, focus = focus)
        audio.play()
        assertEquals(FlashAudioPlaybackState.Failed, audio.playbackState())
        assertEquals(FlashAudioFailure.AudioBusy, audio.failure())
        assertEquals(0, backend.created)

        focus.grant = true
        audio.play()
        assertEquals(1, backend.created)
        assertTrue(backend.playWhenReady)
    }

    private fun player(
        backend: FakeExoPlayer,
        source: String = "/sdcard/voice.m4a",
        focus: FakeFocus = FakeFocus(),
    ): AndroidAudioPlayer =
        AndroidAudioPlayer(RuntimeEnvironment.getApplication(), source, focus) {
            backend.created++
            backend.player
        }

    private class FakeFocus(var grant: Boolean = true) : VoiceAudioFocus {
        var held = false
        var abandons = 0
        var listener: VoiceAudioFocus.Listener? = null

        override fun request(listener: VoiceAudioFocus.Listener): Boolean {
            this.listener = listener
            if (grant) held = true
            return held
        }

        override fun abandon() {
            if (!held) return
            held = false
            abandons++
        }
    }

    /** Records Media3 requests and emits the same listener events as the framework player. */
    private class FakeExoPlayer {
        var mediaItem: MediaItem? = null
        var listener: Player.Listener? = null
        var attributes: AudioAttributes? = null
        var handlesFocus = false
        var handlesBecomingNoisy = false
        var parameters: PlaybackParameters? = null
        var prepared = false
        var playWhenReady = false
        var releaseCount = 0
        var state = Player.STATE_IDLE
        var stateAfterPrepare = Player.STATE_BUFFERING
        var suppression = Player.PLAYBACK_SUPPRESSION_REASON_NONE
        var positionMs = 0L
        var created = 0
        val seeks = mutableListOf<Long>()

        fun isPlayingNow(): Boolean = playWhenReady && state == Player.STATE_READY &&
            suppression == Player.PLAYBACK_SUPPRESSION_REASON_NONE

        /**
         * Media3 after a seek: BUFFERING, then READY. Playback resumes by itself whenever
         * playWhenReady is still true, including after STATE_ENDED (the ERROR-1079 behaviour).
         */
        fun settleAfterSeek() {
            if (state == Player.STATE_BUFFERING) state = Player.STATE_READY
            dispatchEvents()
        }

        val player: ExoPlayer = Proxy.newProxyInstance(
            ExoPlayer::class.java.classLoader,
            arrayOf(ExoPlayer::class.java),
        ) { _, method, args ->
            when (method.name) {
                "addListener" -> {
                    listener = args[0] as Player.Listener
                    null
                }
                "removeListener" -> {
                    listener = null
                    null
                }
                "setAudioAttributes" -> {
                    attributes = args[0] as AudioAttributes
                    handlesFocus = args[1] as Boolean
                    null
                }
                "setHandleAudioBecomingNoisy" -> {
                    handlesBecomingNoisy = args[0] as Boolean
                    null
                }
                "setMediaItem" -> {
                    mediaItem = args[0] as MediaItem
                    null
                }
                "prepare" -> {
                    prepared = true
                    state = stateAfterPrepare
                    null
                }
                "setPlaybackParameters" -> {
                    parameters = args[0] as PlaybackParameters
                    null
                }
                "setPlayWhenReady" -> {
                    playWhenReady = args[0] as Boolean
                    null
                }
                "getPlayWhenReady" -> playWhenReady
                "getPlaybackState" -> state
                "getPlaybackSuppressionReason" -> suppression
                "isPlaying" -> isPlayingNow()
                "getCurrentPosition" -> positionMs
                "seekTo" -> {
                    positionMs = args.last() as Long
                    seeks += positionMs
                    if (state == Player.STATE_ENDED) state = Player.STATE_BUFFERING
                    null
                }
                "release" -> {
                    releaseCount++
                    null
                }
                else -> error("Unexpected ExoPlayer call ${method.name}")
            }
        } as ExoPlayer

        fun dispatchEvents() {
            listener?.onEvents(player, events)
        }

        companion object {
            val events = Player.Events(FlagSet.Builder().build())
        }
    }
}
