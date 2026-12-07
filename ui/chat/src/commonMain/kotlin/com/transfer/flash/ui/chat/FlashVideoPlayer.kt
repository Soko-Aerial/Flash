package com.transfer.flash.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.shims.FlashProgressiveMedia
import com.transfer.flash.ui.shims.FlashVideoSurface
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/** Opens a single local video with the same stage and controls as the conversation viewer. */
@Composable
fun FlashVideoPlayer(
    uri: String,
    modifier: Modifier = Modifier,
    autoPlay: Boolean = true,
    onClose: () -> Unit = {},
    onOpenExternally: (() -> Unit)? = null,
) {
    val items = remember(uri) {
        listOf(FlashMediaViewerItem(FlashImageAttachmentUi(uri, uri, isVideo = true), "", ""))
    }
    FlashMediaViewer(
        items = items,
        initialIndex = 0,
        initialPlayVideo = autoPlay,
        onDismiss = onClose,
        onPlayVideo = onOpenExternally?.let { opener -> { _ -> opener() } },
        showActions = false,
        modifier = modifier,
    )
}

@Stable
internal class FlashVideoPlayback(
    autoPlay: Boolean,
    initialStarted: Boolean = autoPlay,
    initialPositionMs: Long = 0L,
    initialCompleted: Boolean = false,
    initialMuted: Boolean = false,
) {
    var started by mutableStateOf(initialStarted)
        private set
    var playing by mutableStateOf(autoPlay && !initialCompleted)
        private set
    var firstFrame by mutableStateOf(false)
    var buffering by mutableStateOf(initialStarted && autoPlay && !initialCompleted)
    var completed by mutableStateOf(initialCompleted)
        private set
    var isMuted by mutableStateOf(initialMuted)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /**
     * True while this page is playing a file that is still being received. A progressive stall is
     * recoverable (seek back to the verified prefix), so the timeline and play control stay usable
     * even when [error] is set — unlike a broken local file, where they are pointless.
     */
    var progressive by mutableStateOf(false)

    /**
     * Share of the file a progressive page may read right now (the verified, hole-free prefix),
     * 0..1, or negative when there is no progressive source. Drawn as the timeline's verified layer
     * while it is below 1.
     */
    var readableFraction by mutableFloatStateOf(-1f)

    /** Share of the file verified so far, 0..1, or negative without a progressive source. */
    var receivedFraction by mutableFloatStateOf(-1f)
    var durationMs by mutableLongStateOf(0)
        private set
    var positionMs by mutableLongStateOf(initialPositionMs.coerceAtLeast(0L))
        private set
    var dragPositionMs by mutableStateOf<Long?>(null)
    var seekToMs by mutableStateOf<Long?>(
        initialPositionMs.takeIf { initialStarted && it > 0L },
    )

    val loading: Boolean
        get() = started && playing && (!firstFrame || buffering)
    val chromeMayHide: Boolean
        get() = playing && firstFrame && !buffering && dragPositionMs == null

    fun toggle() {
        started = true
        val result = FlashVideoPlayerMath.onPlayClick(completed, playing)
        completed = result.isCompleted
        result.seekToTarget?.let {
            seekToMs = it
            positionMs = it
        }
        playing = result.isPlaying
    }

    fun toggleMute() {
        isMuted = !isMuted
    }

    fun update(duration: Long, position: Long, atEnd: Boolean) {
        durationMs = duration
        if (seekToMs != null) return
        positionMs = position
        if (atEnd) {
            playing = false
            completed = true
        }
    }

    fun finishSeek() {
        val target = dragPositionMs ?: return
        dragPositionMs = null
        // A progressive stall is recoverable: dragging the scrubber back into the received part is
        // the retry, so a stale error must not keep the surface torn down.
        if (error != null) retry()
        seekTo(target)
    }

    /**
     * Clears a playback error so the surface prepares again from the current position. Used by the
     * scrubber on a file that is still arriving, where the error means "you seeked past what has
     * arrived", not "this file is broken".
     */
    fun retry() {
        error = null
        started = true
        playing = true
    }

    fun skipForward(): Long {
        if (!started || durationMs <= 0 || error != null) return 0
        val from = (seekToMs ?: positionMs).coerceIn(0, durationMs)
        val jump = minOf(10_000L, durationMs - from)
        if (jump > 0) seekTo(from + jump)
        return jump
    }

    private fun seekTo(target: Long) {
        val position = target.coerceIn(0, durationMs)
        positionMs = position
        seekToMs = position
        completed = false
    }

    fun pause() {
        playing = false
    }

    fun fail(message: String) {
        error = message
        playing = false
    }
}

@Composable
internal fun FlashMediaVideoSurface(
    uri: String,
    playback: FlashVideoPlayback,
    modifier: Modifier = Modifier,
    progressiveMedia: FlashProgressiveMedia? = null,
) {
    FlashVideoSurface(
        uri = uri,
        isPlaying = playback.playing,
        isMuted = playback.isMuted,
        seekToMs = playback.seekToMs,
        onPlaybackStateChanged = playback::update,
        onError = playback::fail,
        onSeekHandled = { playback.seekToMs = FlashVideoPlayerMath.onSeekHandled() },
        onFirstFrame = { playback.firstFrame = true },
        onBuffering = { playback.buffering = it },
        onHostPaused = playback::pause,
        modifier = modifier,
        progressiveMedia = progressiveMedia,
    )
}

/** One material for the dock and floating controls, with a contrast-preserving graphite tint. */
@Composable
internal fun Modifier.mediaGlass(shape: Shape): Modifier {
    val colors = FlashTheme.colors
    val backdrop = colors.mediaViewerBackdrop
    return clip(shape)
        .background(
            Brush.verticalGradient(
                listOf(colors.mediaViewerChromeText.copy(alpha = 0.16f), backdrop.copy(alpha = 0.06f)),
            ),
        )
        .background(backdrop.copy(alpha = 0.85f))
        .border(0.5.dp, colors.mediaViewerChromeText.copy(alpha = 0.28f), shape)
}

@Composable
internal fun FlashMediaPlayControl(
    playback: FlashVideoPlayback,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val label = when {
        playback.completed -> "Replay video"
        playback.playing -> "Pause video"
        else -> "Play video"
    }
    Box(
        modifier = modifier
            .size(68.dp)
            .mediaGlass(CircleShape)
            .clickable(role = Role.Button, onClick = playback::toggle)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (playback.loading && !FlashTheme.motion.reduceMotion) {
            CircularProgressIndicator(
                modifier = Modifier.size(52.dp).semantics { contentDescription = "Loading video" },
                color = colors.accentPrimary,
                strokeWidth = 2.dp,
            )
        }
        FlashIcon(
            icon = if (playback.playing) FlashIcons.Pause else FlashIcons.Play,
            size = FlashDimensions.iconLg,
            tint = colors.mediaViewerChromeText,
            contentDescription = null,
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun FlashMediaTimeline(playback: FlashVideoPlayback) {
    val colors = FlashTheme.colors
    val foreground = colors.mediaViewerChromeText
    val position = (playback.dragPositionMs ?: playback.positionMs).coerceIn(0, playback.durationMs)
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    // Smooth playhead (media-viewer.md "Progressive scrubber"): the surface reports the position
    // every ~200 ms; between reports the frame clock advances it. The frame time is a state read
    // only by the track's draw, so playing never recomposes this timeline per frame, and the frame
    // callback is one remembered lambda (no allocation per frame).
    val interpolate = !FlashTheme.motion.reduceMotion && !FlashTheme.ultraLowUi
    val frameNow = remember { mutableLongStateOf(0L) }
    val sample = remember { longArrayOf(-1L, 0L) } // [reported position, frame time it was first seen]
    val onFrame: (Long) -> Unit = remember(playback) {
        { now ->
            val reported = playback.positionMs
            if (reported != sample[0]) {
                sample[0] = reported
                sample[1] = now
            }
            frameNow.longValue = now
        }
    }
    // While interpolating (and not dragging or focused) the track draws the playhead itself.
    val playheadInTrack = interpolate && playback.durationMs > 0 && playback.dragPositionMs == null && !focused
    LaunchedEffect(playback, interpolate, playback.playing, playback.buffering) {
        if (!interpolate || !playback.playing || playback.buffering) return@LaunchedEffect
        while (true) withFrameMillis(onFrame)
    }
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = if (playback.durationMs > 0) position.toFloat() / playback.durationMs else 0f,
            onValueChange = { playback.dragPositionMs = (it * playback.durationMs.toDouble()).toLong() },
            onValueChangeFinished = playback::finishSeek,
            enabled = playback.durationMs > 0,
            interactionSource = interactions,
            modifier = Modifier.fillMaxWidth().height(48.dp)
                .semantics {
                    contentDescription = "Playback position"
                    stateDescription = "${formatVideoDuration(position)} of ${formatVideoDuration(playback.durationMs)}"
                },
            thumb = {
                Box(
                    Modifier.size(4.dp, if (focused || playback.dragPositionMs != null) 18.dp else 12.dp)
                        .background(
                            foreground.copy(
                                alpha = when {
                                    playheadInTrack -> 0f
                                    playback.durationMs > 0 -> 1f
                                    else -> 0.35f
                                },
                            ),
                            CircleShape,
                        ),
                )
            },
            track = { slider ->
                Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                    val radius = CornerRadius(size.height / 2f)
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    drawRoundRect(foreground.copy(alpha = if (focused) 0.40f else 0.22f), cornerRadius = radius)
                    // Verified layer: how far a progressive page can play without waiting.
                    val readable = playback.readableFraction
                    if (readable > 0f && readable < 1f) {
                        val readableWidth = size.width * readable.coerceIn(0f, 1f)
                        drawRoundRect(
                            color = foreground.copy(alpha = 0.42f),
                            topLeft = Offset(if (rtl) size.width - readableWidth else 0f, 0f),
                            size = Size(readableWidth, size.height),
                            cornerRadius = radius,
                        )
                    }
                    val fraction = if (playback.dragPositionMs == null && playback.durationMs > 0) {
                        FlashVideoPlayerMath.interpolatedPositionMs(
                            reportedMs = playback.positionMs,
                            reportedAtFrameMs = sample[1],
                            frameNowMs = frameNow.longValue,
                            sampleMatches = sample[0] == playback.positionMs,
                            advancing = interpolate && playback.playing && !playback.buffering,
                            durationMs = playback.durationMs,
                        ).toFloat() / playback.durationMs
                    } else {
                        slider.value
                    }
                    val playedWidth = size.width * fraction.coerceIn(0f, 1f)
                    val left = if (rtl) size.width - playedWidth else 0f
                    if (playedWidth > 0f) {
                        drawRoundRect(
                            color = colors.accentPrimary,
                            topLeft = Offset(left, 0f),
                            size = Size(playedWidth, size.height),
                            cornerRadius = radius,
                        )
                    }
                    if (playheadInTrack) {
                        // The thumb's own slot is transparent: the playhead is drawn here, at the
                        // interpolated edge, so the bar and the playhead never part.
                        val headWidth = 4.dp.toPx()
                        val headHeight = 12.dp.toPx()
                        val edge = if (rtl) size.width - playedWidth else playedWidth
                        drawRoundRect(
                            color = foreground,
                            topLeft = Offset(edge - headWidth / 2f, (size.height - headHeight) / 2f),
                            size = Size(headWidth, headHeight),
                            cornerRadius = CornerRadius(headWidth / 2f),
                        )
                    }
                }
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            FlashText(formatVideoDuration(position), style = FlashTheme.typography.metadataEmphasis, color = foreground, maxLines = 1)
            FlashText(
                formatVideoDuration(playback.durationMs),
                style = FlashTheme.typography.metadataDefault,
                color = foreground.copy(alpha = 0.78f),
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun FlashMediaPlaybackError(
    message: String,
    onOpenExternally: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val foreground = FlashTheme.colors.mediaViewerChromeText
    Column(
        modifier = modifier.mediaGlass(RoundedCornerShape(16.dp))
            .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space12),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FlashText(text = message, color = foreground, style = FlashTheme.typography.bodyEmphasis)
        if (onOpenExternally != null) {
            Box(
                modifier = Modifier
                    .sizeIn(minHeight = FlashDimensions.minTouchTarget)
                    .clickable(role = Role.Button, onClick = onOpenExternally)
                    .padding(horizontal = FlashSpacing.space8),
                contentAlignment = Alignment.Center,
            ) {
                FlashText("Open in system player", color = foreground, style = FlashTheme.typography.metadataEmphasis)
            }
        }
    }
}

/** Formats a duration in milliseconds to m:ss (or h:mm:ss). */
internal fun formatVideoDuration(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

public object FlashVideoPlayerMath {
    /** Longest stretch the playhead is advanced past the last report before it waits for the next. */
    public const val MAX_INTERPOLATION_MS: Long = 400L

    /**
     * The playhead between two position reports (media-viewer.md "Progressive scrubber"). Advances
     * with the frame clock only while playback is [advancing] and the report it extrapolates from is
     * the one currently shown ([sampleMatches]); it never runs more than [MAX_INTERPOLATION_MS]
     * ahead of a report or past [durationMs], so a stall shows as a stopped playhead, not a lie.
     */
    public fun interpolatedPositionMs(
        reportedMs: Long,
        reportedAtFrameMs: Long,
        frameNowMs: Long,
        sampleMatches: Boolean,
        advancing: Boolean,
        durationMs: Long,
    ): Long {
        val base = reportedMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
        if (!advancing || !sampleMatches || frameNowMs <= reportedAtFrameMs) return base
        val ahead = (frameNowMs - reportedAtFrameMs).coerceAtMost(MAX_INTERPOLATION_MS)
        return (base + ahead).coerceAtMost(durationMs.coerceAtLeast(0L))
    }

    /** The buffering pill's sentence, e.g. "Receiving · 43%"; null without a progressive source. */
    public fun receivingLabel(receivedFraction: Float): String? {
        if (receivedFraction < 0f) return null
        val percent = (receivedFraction * 100f).toInt().coerceIn(0, 99)
        return "Receiving · $percent%"
    }

    /** Delay before the buffering pill fades in, so a short stall never flickers it. */
    public const val BUFFERING_PILL_DELAY_MS: Long = 400L

    public data class PlayClickResult(
        val isCompleted: Boolean,
        val seekToTarget: Long?,
        val isPlaying: Boolean,
    )

    public fun onPlayClick(isCompleted: Boolean, isPlaying: Boolean): PlayClickResult {
        return if (isCompleted) {
            PlayClickResult(isCompleted = false, seekToTarget = 0L, isPlaying = true)
        } else {
            PlayClickResult(isCompleted = false, seekToTarget = null, isPlaying = !isPlaying)
        }
    }

    /**
     * Clears seekToTarget once handled by the platform video surface, so subsequent replay
     * clicks (which also target 0L) trigger a state transition and re-execute LaunchedEffect(seekToMs).
     */
    public fun onSeekHandled(): Long? = null

    /**
     * Playback controls (center Play/Pause and bottom scrubber) are hidden whenever playback errors —
     * except for a file that is still arriving, where the error means "seek past the received part"
     * and seeking back is the recovery. Hiding the scrubber there would leave no way out but closing
     * the viewer.
     */
    public fun showPlaybackControls(errorMessage: String?, progressive: Boolean = false): Boolean =
        errorMessage == null || progressive

    /** Top bar remains visible on error so the user can always dismiss the viewer. */
    public fun showTopBar(
        errorMessage: String?,
        controlsVisible: Boolean,
        isPlaying: Boolean,
    ): Boolean = errorMessage != null || controlsVisible || !isPlaying
}
