package com.transfer.flash.ui.shims

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.util.Locale

@Composable
public actual fun rememberFlashAudioPlayer(uri: String?): FlashAudioPlayer? {
    val context = LocalContext.current
    val player = remember(context, uri) {
        if (uri != null) AndroidAudioPlayer(context, uri) else null
    }
    // The shim owns the native handle, so it also owns the teardown: a bubble that leaves the
    // composition (a new uri, a recycled list row, leaving the screen) must never keep a decoder
    // alive. Both current callers release it themselves as well (`FlashVoiceMessageCard`,
    // `FlashSharedContentSheet`); `release()` clears the handle, so the second call is a no-op rather
    // than a double release. Nothing is decoded until `play()`, so disposing a note that was never
    // played frees only this small wrapper.
    DisposableEffect(player) {
        onDispose { player?.release() }
    }
    return player
}

/**
 * B9: thin Media3 `ExoPlayer` wrapper backing real voice-note playback in `FlashVoiceMessageCard`.
 *
 * Replaced `android.media.MediaPlayer`, which had two defects that could not be fixed in place:
 *
 * 1. **Blocking preparation.** `MediaPlayer.prepare()` decodes synchronously on the calling thread —
 *    the composition's main thread — so a note on slow storage, or a `content://` document that has
 *    to be fetched from a provider, froze the frame the user tapped on. `ExoPlayer.prepare()`
 *    schedules preparation and returns; nothing here blocks, waits or spins.
 * 2. **No audio focus.** A `MediaPlayer` keeps playing over an incoming call or on top of another
 *    app's audio. [VoiceAudioFocus] requests `AUDIOFOCUS_GAIN_TRANSIENT` on play, pauses on a
 *    permanent loss, pauses/resumes on a transient one, and abandons focus on pause, end, failure and
 *    release (ADR-384). Media3's own handling was not used: in 1.6.1 it accepts only
 *    `USAGE_MEDIA`/`USAGE_GAME`, requests the permanent `AUDIOFOCUS_GAIN`, and keeps it while paused
 *    or ended, so other apps' music stayed silenced after a two-second note.
 *    `setHandleAudioBecomingNoisy(true)` pauses when headphones are unplugged instead of moving the
 *    audio to the speaker.
 *
 * All of it is deliberately local: no service, no notification, no media session, because a voice
 * note is short and lives inside the conversation that is already on screen.
 *
 * Lazily builds the player on the first [play] so a conversation of fifty notes allocates no decoder
 * for the forty-nine nobody hears. A [FlashAudioPlaybackState.Failed] player is released, and the next
 * [play] is a retry that rebuilds it at the failure position (or a seek made since).
 *
 * Not thread-safe — drive from the composition's main thread. That is also ExoPlayer's own contract:
 * it is built with the current thread's `Looper` and every method below must be called from it.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class AndroidAudioPlayer(
    context: Context,
    private val uri: String,
    private val focus: VoiceAudioFocus,
    private val createPlayer: () -> ExoPlayer,
) : FlashAudioPlayer {

    constructor(context: Context, uri: String) :
        this(context, uri, AndroidVoiceAudioFocus(context), { ExoPlayer.Builder(context).build() })

    /** Test shape: the real focus seam with a custom player factory. */
    constructor(context: Context, uri: String, createPlayer: () -> ExoPlayer) :
        this(context, uri, AndroidVoiceAudioFocus(context), createPlayer)

    private var player: ExoPlayer? = null
    private var listener: Player.Listener? = null
    private var pendingSpeed = 1.0f
    private var pendingSeekMs: Long? = null
    private var lastPositionMs = 0L
    private var state = FlashAudioPlaybackState.Idle
    private var failure: FlashAudioFailure? = null

    /** True while a transient focus loss paused the note; regaining focus resumes it. */
    private var pausedForTransientLoss = false

    /** Set by [release]; a released instance is dead and must never rebuild a player. */
    private var released = false

    private val focusListener = object : VoiceAudioFocus.Listener {
        override fun onFocusLost(transient: Boolean) {
            val p = player ?: return
            if (!p.playWhenReady) return
            runCatching { p.playWhenReady = false }
            if (transient) {
                pausedForTransientLoss = true
                state = FlashAudioPlaybackState.PausedTransient
            } else {
                pausedForTransientLoss = false
                focus.abandon()
                updateState(p)
            }
        }

        override fun onFocusRegained() {
            val p = player ?: return
            if (!pausedForTransientLoss) return
            pausedForTransientLoss = false
            runCatching { p.playWhenReady = true }
            updateState(p)
        }
    }

    private fun ensurePlayer(): ExoPlayer? {
        if (released) return null
        player?.let { return it }

        val mediaUri = resolveAudioUri(uri)
        if (mediaUri == null) {
            fail(FlashAudioFailure.SourceMissing, "source is neither a content:, file: URI nor an absolute path")
            return null
        }

        // Built on first use only: `ExoPlayer.Builder(...).build()` allocates the renderers and the
        // rendering thread, which an unplayed note has no reason to own.
        val created = try {
            createPlayer()
        } catch (t: Throwable) {
            fail(FlashAudioFailure.OutputUnavailable, "could not create a player", t)
            return null
        }
        player = created
        val callbacks = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                updateState(created)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player === created) fail(failureFor(error), "player error code=${error.errorCodeName}", error)
            }
        }
        listener = callbacks

        return try {
            created.addListener(callbacks)
            created.setAudioAttributes(
                AudioAttributes.Builder()
                    // USAGE_MEDIA, not VOICE_COMMUNICATION: a voice note is recorded media the user
                    // chose to hear, on the media stream and volume. Communication usage routes to the
                    // call stream (often the earpiece) on many devices (ADR-384).
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ false,
            )
            created.setHandleAudioBecomingNoisy(true)
            created.setMediaItem(MediaItem.fromUri(mediaUri))
            pendingSeekMs?.let { created.seekTo(it) }
            pendingSeekMs = null
            // Applied before playback starts so the first audible millisecond is already at the
            // speed the pill shows, and so a speed chosen before the player existed is not lost.
            created.playbackParameters = PlaybackParameters(pendingSpeed)
            // Asynchronous by contract: returns while the source is read off the main thread.
            created.prepare()
            created
        } catch (t: Throwable) {
            fail(FlashAudioFailure.PlaybackError, "failed to prepare", t)
            null
        }
    }

    override fun play() {
        if (released) return
        if (state == FlashAudioPlaybackState.Failed) {
            // A retry: the failed decoder was released, so ensurePlayer() rebuilds it and resumes
            // at the position the failure left (or a seek made since).
            if (pendingSeekMs == null && lastPositionMs > 0L) pendingSeekMs = lastPositionMs
            failure = null
            state = FlashAudioPlaybackState.Idle
        }
        if (!focus.request(focusListener)) {
            fail(FlashAudioFailure.AudioBusy, "audio focus denied", releaseDecoder = false)
            return
        }
        pausedForTransientLoss = false
        val p = ensurePlayer() ?: run {
            focus.abandon()
            return
        }
        runCatching {
            if (p.playbackState == Player.STATE_ENDED) {
                // A finished clip is parked at its end, where `playWhenReady = true` does nothing.
                // `MediaPlayer.start()` wrapped to zero, and a tapping user still expects a replay.
                p.seekTo(FlashAudioPlayback.restartPositionMs(playbackEnded = true, positionMs = p.currentPosition))
            }
            // Only ever set here, never in the initializer: constructing the object must not start
            // audio for a card that merely scrolled into view.
            p.playWhenReady = true
            updateState(p)
        }.onFailure { fail(FlashAudioFailure.PlaybackError, "could not start", it) }
    }

    override fun pause() {
        pausedForTransientLoss = false
        focus.abandon()
        val p = player ?: return
        runCatching {
            p.playWhenReady = false
            updateState(p)
        }.onFailure { fail(FlashAudioFailure.PlaybackError, "could not pause", it) }
    }

    override fun seekTo(ms: Long) {
        if (released) return
        val positionMs = FlashAudioPlayback.restartPositionMs(playbackEnded = false, positionMs = ms)
        val p = player
        if (p == null) {
            // Also the Failed case: the seek is kept for the retry instead of being dropped.
            pendingSeekMs = positionMs
            if (state == FlashAudioPlaybackState.Failed) lastPositionMs = positionMs
            return
        }
        runCatching {
            p.seekTo(positionMs)
            updateState(p)
        }.onFailure { fail(FlashAudioFailure.PlaybackError, "could not seek", it) }
    }

    /** Playback speed (1x/1.5x/2x), pitch-preserved by the codec. Works while paused, too. */
    override fun setSpeed(speed: Float) {
        val clamped = FlashAudioPlayback.clampSpeed(speed)
        pendingSpeed = clamped
        // Remembered above even with no player yet, and applied on creation. Unlike
        // `MediaPlayer.playbackParams`, setting this never starts playback on its own.
        player?.let { p ->
            runCatching { p.playbackParameters = PlaybackParameters(clamped) }
                .onFailure { fail(FlashAudioFailure.PlaybackError, "could not change speed", it) }
        }
    }

    override fun positionMs(): Long {
        pendingSeekMs?.let { return it }
        player?.let { p ->
            lastPositionMs = runCatching { p.currentPosition.coerceAtLeast(0L) }.getOrDefault(lastPositionMs)
        }
        return lastPositionMs
    }

    override fun isPlaying(): Boolean = state == FlashAudioPlaybackState.Playing

    override fun playbackState(): FlashAudioPlaybackState = state

    override fun failure(): FlashAudioFailure? = failure

    private fun updateState(p: ExoPlayer) {
        if (player !== p) return
        val playback = p.playbackState
        if (playback == Player.STATE_ENDED && p.playWhenReady) {
            // Media3 leaves playWhenReady = true at the end. A later seek (a scrub on the finished
            // card) would then start audio by itself while the card shows Paused and holds no
            // coordinator claim (ERROR-1079). The note is over: drop the intent and the focus.
            runCatching { p.playWhenReady = false }
            focus.abandon()
        }
        val suppression = p.playbackSuppressionReason
        state = when {
            playback == Player.STATE_ENDED -> FlashAudioPlaybackState.Ended
            pausedForTransientLoss -> FlashAudioPlaybackState.PausedTransient
            !p.playWhenReady -> FlashAudioPlaybackState.Paused
            // Media3 can resume automatically when a suppression clears while it still intends to play.
            suppression != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> FlashAudioPlaybackState.PausedTransient
            // A start can still be preparing when the first sample is taken. Errors clear the player.
            playback == Player.STATE_BUFFERING || playback == Player.STATE_IDLE -> FlashAudioPlaybackState.Buffering
            p.isPlaying -> FlashAudioPlaybackState.Playing
            else -> FlashAudioPlaybackState.Paused
        }
    }

    private fun fail(
        reason: FlashAudioFailure,
        message: String,
        cause: Throwable? = null,
        releaseDecoder: Boolean = true,
    ) {
        lastPositionMs = positionMs()
        pendingSeekMs = null
        pausedForTransientLoss = false
        state = FlashAudioPlaybackState.Failed
        failure = reason
        focus.abandon()
        Log.w(TAG, "AUDIO: event=voice_playback_failed reason=$reason detail=\"$message\" positionMs=$lastPositionMs", cause)
        if (releaseDecoder) releasePlayer()
    }

    override fun release() {
        released = true
        pendingSeekMs = null
        lastPositionMs = 0L
        state = FlashAudioPlaybackState.Idle
        failure = null
        pausedForTransientLoss = false
        focus.abandon()
        releasePlayer()
    }

    private fun releasePlayer() {
        val p = player.also { player = null } ?: return
        val callbacks = listener.also { listener = null }
        if (callbacks != null) runCatching { p.removeListener(callbacks) }
        runCatching { p.release() }
    }

    private companion object {
        const val TAG = "FlashAudioPlayer"

        fun failureFor(error: PlaybackException): FlashAudioFailure = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            -> FlashAudioFailure.SourceMissing
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            -> FlashAudioFailure.UnsupportedFormat
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            -> FlashAudioFailure.OutputUnavailable
            else -> FlashAudioFailure.PlaybackError
        }
    }
}

/**
 * Transient audio focus for one voice note (ADR-384). A seam so the host test can drive focus
 * loss and regain without an `AudioManager`.
 */
internal interface VoiceAudioFocus {
    interface Listener {
        fun onFocusLost(transient: Boolean)
        fun onFocusRegained()
    }

    /** True when focus is held (already held counts). False means: do not play. */
    fun request(listener: Listener): Boolean

    /** Idempotent. */
    fun abandon()
}

/**
 * `AUDIOFOCUS_GAIN_TRANSIENT` with `setWillPauseWhenDucked(true)`: a short spoken clip pauses rather
 * than being ducked under a navigation prompt, and other media resumes as soon as the note stops.
 * Callbacks arrive on the looper that requested focus, the main thread for every caller.
 */
internal class AndroidVoiceAudioFocus(context: Context) : VoiceAudioFocus {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var held = false
    private var request: AudioFocusRequest? = null
    private var listener: VoiceAudioFocus.Listener? = null

    private val change = AudioManager.OnAudioFocusChangeListener { change ->
        val target = listener ?: return@OnAudioFocusChangeListener
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                held = false
                target.onFocusLost(transient = false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
            -> target.onFocusLost(transient = true)
            AudioManager.AUDIOFOCUS_GAIN -> target.onFocusRegained()
        }
    }

    override fun request(listener: VoiceAudioFocus.Listener): Boolean {
        this.listener = listener
        if (held) return true
        // No audio service at all (some host tests): there is nobody to share focus with.
        val manager = audioManager ?: return true
        val result = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val built = request ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setWillPauseWhenDucked(true)
                    .setOnAudioFocusChangeListener(change, Handler(Looper.myLooper() ?: Looper.getMainLooper()))
                    .build()
                    .also { request = it }
                manager.requestAudioFocus(built)
            } else {
                @Suppress("DEPRECATION")
                manager.requestAudioFocus(change, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        held = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return held
    }

    override fun abandon() {
        if (!held) return
        held = false
        val manager = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                request?.let { manager.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(change)
            }
        }
    }
}

/**
 * `content:`/`file:` schemes are normalized for Media3; a bare absolute path — what the transfer
 * layer reports for a received note — becomes a `file://` URI. Anything else (a relative path, an
 * `http:` link, an empty string) is not something this player can open, and saying so once is better
 * than letting a data source fail on a background thread where nobody can act on it.
 */
private fun resolveAudioUri(source: String): Uri? {
    if (source.isBlank()) return null
    if (source.startsWith("/")) return Uri.fromFile(File(source))
    val parsed = Uri.parse(source)
    return when (parsed.scheme?.lowercase(Locale.US)) {
        "content", "file" -> parsed.normalizeScheme()
        else -> null
    }
}
