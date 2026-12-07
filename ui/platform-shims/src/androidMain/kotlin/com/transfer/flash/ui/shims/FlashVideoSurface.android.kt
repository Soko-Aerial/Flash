package com.transfer.flash.ui.shims

import android.net.Uri
import android.util.Log
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** TextureView keeps the decoded frame in the same compositing hierarchy as the Compose chrome. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
public actual fun FlashVideoSurface(
    uri: String,
    isPlaying: Boolean,
    isMuted: Boolean,
    seekToMs: Long?,
    onPlaybackStateChanged: (durationMs: Long, positionMs: Long, isCompleted: Boolean) -> Unit,
    onError: (String) -> Unit,
    onSeekHandled: () -> Unit,
    modifier: Modifier,
    onFirstFrame: () -> Unit,
    onBuffering: (Boolean) -> Unit,
    onHostPaused: () -> Unit,
    progressiveMedia: FlashProgressiveMedia?,
) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    val mediaUri = remember(uri) { localVideoUri(uri) }
    if (mediaUri == null) {
        LaunchedEffect(uri) { onError("Video isn't available on this device") }
        return
    }

    val playbackChanged by rememberUpdatedState(onPlaybackStateChanged)
    val reportError by rememberUpdatedState(onError)
    val reportSeekHandled by rememberUpdatedState(onSeekHandled)
    val reportFirstFrame by rememberUpdatedState(onFirstFrame)
    val reportBuffering by rememberUpdatedState(onBuffering)
    val reportHostPaused by rememberUpdatedState(onHostPaused)

    // A different media identity must rebuild the player: the DataSource is bound to one partial
    // file, and a player built for another one cannot be repointed after `prepare()`.
    key(mediaUri, progressiveMedia) {
        val player = remember {
            val builder = if (progressiveMedia != null) {
                // Task 4: read the still-growing receive through the chunk-aware DataSource. Three
                // retries with 1/2/3 s back-off is the whole budget for "the bytes have not arrived
                // yet"; after that the viewer shows its error banner and offers the system player,
                // which is the Download-Only fallback.
                val mediaSourceFactory = DefaultMediaSourceFactory(context)
                    .setDataSourceFactory(
                        FlashProgressiveDataSourceFactory(context, progressiveMedia, mediaUri),
                    )
                    .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(3))
                ExoPlayer.Builder(context, mediaSourceFactory)
            } else {
                ExoPlayer.Builder(context)
            }
            builder.build().apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                setHandleAudioBecomingNoisy(true)
            }
        }
        var aspectRatio by remember { mutableFloatStateOf(0f) }
        // Progressive recovery bookkeeping. Deliberately NOT snapshot state: a recovery must not
        // trigger a recomposition, and the counters are read only from the player listener.
        val recovery = remember { intArrayOf(0) }
        val lastFrontier = remember { longArrayOf(0L) }

        DisposableEffect(player) {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    reportBuffering(playbackState == Player.STATE_BUFFERING)
                    playbackChanged(
                        player.duration.coerceAtLeast(0),
                        player.currentPosition.coerceAtLeast(0),
                        playbackState == Player.STATE_ENDED,
                    )
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        aspectRatio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    }
                }

                override fun onRenderedFirstFrame() = reportFirstFrame()

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ||
                            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
                    ) {
                        reportHostPaused()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    val media = progressiveMedia
                    if (media != null) {
                        if (media.isTerminal()) {
                            // A failed/cancelled/dismissed receive will never grow. Retrying or
                            // seeking cannot help, and the bytes past the prefix are zeros.
                            Log.w("FLASH_VIDEO", "Progressive transfer stopped (code=${error.errorCode})")
                            reportError("The transfer stopped before this part arrived")
                            return
                        }
                        val frontier = runCatching { media.contiguousBytes() }.getOrDefault(0L)
                        val stillArriving = frontier < media.totalBytes
                        // A seek past the verified prefix is the common progressive error: the player
                        // asked for bytes that are not on disk yet. Seek back into the readable part
                        // and prepare again instead of tearing the controls down for good. Only
                        // retried while the frontier actually advances, so a real stall still ends.
                        if (stillArriving && frontier > 0L && frontier > lastFrontier[0] &&
                            recovery[0] < MAX_PROGRESSIVE_RECOVERIES
                        ) {
                            recovery[0]++
                            lastFrontier[0] = frontier
                            // ERROR-1070: `frontier` is bytes and `seekTo` takes milliseconds. Convert
                            // through the duration (or go back to the start when it is unknown).
                            val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                            val safeMs = FlashProgressiveSeekMath.safeRecoveryPositionMs(
                                currentMs = player.currentPosition,
                                durationMs = duration,
                                contiguousBytes = frontier,
                                totalBytes = media.totalBytes,
                            )
                            player.seekTo(safeMs)
                            player.prepare()
                            reportBuffering(true)
                            return
                        }
                    }
                    Log.w("FLASH_VIDEO", "Playback failed (code=${error.errorCode})")
                    reportError("Couldn't play this video")
                }
            }
            player.addListener(listener)
            player.setMediaItem(MediaItem.fromUri(mediaUri))
            player.prepare()
            onDispose {
                player.removeListener(listener)
                player.release()
            }
        }

        DisposableEffect(lifecycle, player) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    player.pause()
                    reportHostPaused()
                }
            }
            lifecycle?.addObserver(observer)
            onDispose { lifecycle?.removeObserver(observer) }
        }

        LaunchedEffect(player, isPlaying, isMuted, seekToMs) {
            player.volume = if (isMuted) 0f else 1f
            if (seekToMs != null) {
                player.seekTo(seekToMs)
                // A scrub back after a progressive stall leaves the player in IDLE; seeking alone
                // does not resume it, so prepare again (the DataSource will re-open at the new
                // position and wait for the bytes).
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                reportSeekHandled()
            }
            player.playWhenReady = isPlaying && lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false
        }

        LaunchedEffect(player, isPlaying) {
            while (isPlaying && isActive) {
                if (player.duration != C.TIME_UNSET && player.playbackState != Player.STATE_ENDED) {
                    playbackChanged(player.duration, player.currentPosition.coerceAtLeast(0), false)
                }
                delay(200)
            }
        }

        AndroidView(
            factory = { viewContext -> TextureView(viewContext).also(player::setVideoTextureView) },
            modifier = modifier.layout { measurable, constraints ->
                if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
                    val fallbackWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth.coerceAtLeast(1)
                    val fallbackHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else constraints.minHeight.coerceAtLeast(1)
                    val surface = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = fallbackWidth, maxHeight = fallbackHeight))
                    layout(surface.width, surface.height) {
                        surface.placeRelative(0, 0)
                    }
                } else {
                    val width = constraints.maxWidth
                    val height = constraints.maxHeight
                    val ratio = aspectRatio
                    val fittedWidth = (if (ratio > 0f) minOf(width, (height * ratio).roundToInt()) else width).coerceIn(0, width)
                    val fittedHeight = (if (ratio > 0f) minOf(height, (width / ratio).roundToInt()) else height).coerceIn(0, height)
                    val surface = measurable.measure(Constraints.fixed(fittedWidth, fittedHeight))
                    layout(width, height) {
                        surface.placeRelative((width - fittedWidth) / 2, (height - fittedHeight) / 2)
                    }
                }
            },
            update = { it.keepScreenOn = isPlaying },
        )
    }
}

private fun localVideoUri(source: String): Uri? {
    if (source.isBlank()) return null
    val uri = Uri.parse(source)
    return when (uri.scheme) {
        "content", "file", "android.resource" -> uri
        null -> File(source).takeIf(File::isAbsolute)?.let(Uri::fromFile)
        else -> null
    }
}

/**
 * How many times a progressive player may seek back into the verified prefix after asking for bytes
 * that have not arrived. Each attempt needs the prefix to have advanced, so this only bounds a
 * pathological loop; a genuine stall still surfaces the error banner.
 */
private const val MAX_PROGRESSIVE_RECOVERIES = 8

