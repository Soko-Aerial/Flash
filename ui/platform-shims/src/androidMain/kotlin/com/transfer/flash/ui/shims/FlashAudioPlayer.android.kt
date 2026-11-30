package com.transfer.flash.ui.shims

import android.content.Context
import android.net.Uri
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
 *    app's audio. `setAudioAttributes(…, handleAudioFocus = true)` makes ExoPlayer request
 *    `AUDIOFOCUS_GAIN` for the note, pause on a permanent loss and pause/resume on a
 *    transient one when it was playing — the behaviour a messaging app is expected to have — and
 *    `setHandleAudioBecomingNoisy(true)` pauses when headphones are unplugged instead of moving the
 *    audio to the speaker.
 *
 * All of it is deliberately local: no service, no notification, no media session, because a voice
 * note is short and lives inside the conversation that is already on screen.
 *
 * Lazily builds the player on the first [play] so a conversation of fifty notes allocates no decoder
 * for the forty-nine nobody hears. Playback then comes from a `content://`/`file://` URI — or a bare
 * filesystem path, which is what a *received* note is (the transfer layer reports where it wrote the
 * file, not a URI). Every call is guarded so a malformed/incomplete recording degrades to "nothing
 * plays" rather than crashing the bubble.
 *
 * Not thread-safe — drive from the composition's main thread. That is also ExoPlayer's own contract:
 * it is built with the current thread's `Looper` and every method below must be called from it, so no
 * internal thread or `Handler` is needed (or wanted) here.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class AndroidAudioPlayer(
    context: Context,
    private val uri: String,
    private val createPlayer: () -> ExoPlayer = { ExoPlayer.Builder(context).build() },
) : FlashAudioPlayer {
    private var player: ExoPlayer? = null
    private var listener: Player.Listener? = null
    private var pendingSpeed = 1.0f
    private var pendingSeekMs: Long? = null
    private var lastPositionMs = 0L
    private var state = FlashAudioPlaybackState.Idle

    /** Set by [release]; a released instance is dead and must never rebuild a player. */
    private var released = false

    private fun ensurePlayer(): ExoPlayer? {
        if (released || state == FlashAudioPlaybackState.Failed) return null
        player?.let { return it }

        val mediaUri = resolveAudioUri(uri)
        if (mediaUri == null) {
            fail("Voice note source is neither a content:, file: URI nor an absolute path")
            return null
        }

        // Built on first use only: `ExoPlayer.Builder(...).build()` allocates the renderers and the
        // rendering thread, which an unplayed note has no reason to own.
        val created = try {
            createPlayer()
        } catch (t: Throwable) {
            fail("Voice playback could not create a player", t)
            return null
        }
        player = created
        val callbacks = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                updateState(created)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player === created) fail("Voice playback failed", error)
            }
        }
        listener = callbacks

        return try {
            created.addListener(callbacks)
            created.setAudioAttributes(
                AudioAttributes.Builder()
                    // A voice note is media the user chose to hear, which is what makes Android
                    // duck/pause it for speech and let it coexist with a call being dialled.
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = true */
                true,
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
            player
        } catch (t: Throwable) {
            fail("Voice playback failed to prepare", t)
            null
        }
    }

    override fun play() {
        val p = ensurePlayer() ?: return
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
        }.onFailure { fail("Voice playback could not start", it) }
    }

    override fun pause() {
        val p = player ?: return
        runCatching {
            p.playWhenReady = false
            updateState(p)
        }.onFailure { fail("Voice playback could not pause", it) }
    }

    override fun seekTo(ms: Long) {
        if (released || state == FlashAudioPlaybackState.Failed) return
        val positionMs = FlashAudioPlayback.restartPositionMs(playbackEnded = false, positionMs = ms)
        val p = player
        if (p == null) {
            pendingSeekMs = positionMs
            return
        }
        runCatching {
            p.seekTo(positionMs)
            updateState(p)
        }.onFailure { fail("Voice playback could not seek", it) }
    }

    /** Playback speed (1x/1.5x/2x), pitch-preserved by the codec. Works while paused, too. */
    override fun setSpeed(speed: Float) {
        val clamped = FlashAudioPlayback.clampSpeed(speed)
        pendingSpeed = clamped
        // Remembered above even with no player yet, and applied on creation. Unlike
        // `MediaPlayer.playbackParams`, setting this never starts playback on its own.
        player?.let { p ->
            runCatching { p.playbackParameters = PlaybackParameters(clamped) }
                .onFailure { fail("Voice playback could not change speed", it) }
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

    private fun updateState(p: ExoPlayer) {
        if (player !== p) return
        val playback = p.playbackState
        val suppression = p.playbackSuppressionReason
        state = when {
            playback == Player.STATE_ENDED -> FlashAudioPlaybackState.Ended
            !p.playWhenReady -> FlashAudioPlaybackState.Paused
            // Media3 can resume automatically when a suppression clears while it still intends to play.
            suppression != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> FlashAudioPlaybackState.PausedTransient
            // A start can still be preparing when the first sample is taken. Errors clear the player.
            playback == Player.STATE_BUFFERING || playback == Player.STATE_IDLE -> FlashAudioPlaybackState.Buffering
            p.isPlaying -> FlashAudioPlaybackState.Playing
            else -> FlashAudioPlaybackState.Paused
        }
    }

    private fun fail(message: String, cause: Throwable? = null) {
        lastPositionMs = positionMs()
        pendingSeekMs = null
        state = FlashAudioPlaybackState.Failed
        Log.w(TAG, message, cause)
        releasePlayer()
    }

    override fun release() {
        released = true
        pendingSeekMs = null
        lastPositionMs = 0L
        state = FlashAudioPlaybackState.Idle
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
