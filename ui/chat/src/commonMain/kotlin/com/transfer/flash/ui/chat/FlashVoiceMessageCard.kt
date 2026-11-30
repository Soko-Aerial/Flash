package com.transfer.flash.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.messaging.model.FlashVoiceAttachmentUi
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.shims.FlashAudioPlaybackState
import com.transfer.flash.ui.shims.FlashAudioPlayer
import com.transfer.flash.ui.shims.rememberFlashAudioPlayer
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashHaptics
import kotlinx.coroutines.delay
import org.jetbrains.compose.ui.tooling.preview.Preview

/**
 * Pure math + decision logic for the voice message card (UI-019).
 *
 * Free of Compose runtime types so waveform/seek/speed behavior is unit-testable
 * without instrumentation (see [FlashVoiceLogicTest]).
 */
object FlashVoiceMath {
    const val WAVEFORM_BAR_COUNT = 40
    const val TICK_MS = 100L

    /** `m:ss` duration formatting; negative or unknown input renders `0:00`. */
    fun formatDuration(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L)) / 1000L
        return "${totalSeconds / 60L}:%02d".format(totalSeconds % 60L)
    }

    /**
     * Resample raw amplitudes into exactly [barCount] buckets normalized 0f..1f.
     * Each bucket is the max of the samples it covers (peak-preserving); empty
     * regions produce a minimal visible bar.
     */
    fun bucketAmplitudes(amplitudes: List<Int>, barCount: Int): FloatArray {
        if (barCount <= 0) return FloatArray(0)
        if (amplitudes.isEmpty()) return FloatArray(barCount) { MIN_BAR_HEIGHT }
        val result = FloatArray(barCount)
        for (bar in 0 until barCount) {
            val start = bar * amplitudes.size / barCount
            val end = ((bar + 1) * amplitudes.size / barCount).coerceAtLeast(start + 1)
            var peak = 0
            for (i in start until end.coerceAtMost(amplitudes.size)) {
                if (amplitudes[i] > peak) peak = amplitudes[i]
            }
            result[bar] = (peak / 100f).coerceIn(MIN_BAR_HEIGHT, 1f)
        }
        return result
    }

    /** Seek fraction for a tap at [tapX] within a waveform of [widthPx]. */
    fun fractionForTap(tapX: Float, widthPx: Float): Float =
        if (widthPx <= 0f) 0f else (tapX / widthPx).coerceIn(0f, 1f)

    /** Bar index snapped from a tap position (Telegram-style bar seek). */
    fun barIndexForTap(tapX: Float, widthPx: Float, barCount: Int): Int {
        if (widthPx <= 0f || barCount <= 0) return 0
        return ((tapX / widthPx) * barCount).toInt().coerceIn(0, barCount - 1)
    }

    /** Elapsed milliseconds for a played-fraction of the track. */
    fun elapsedForFraction(fraction: Float, durationMs: Long): Long =
        (fraction.coerceIn(0f, 1f) * durationMs.coerceAtLeast(0L)).toLong()

    /** Playback speed cycle: 1× → 1.5× → 2× → 1×. */
    fun nextPlaybackSpeed(current: Float): Float = when {
        current < 1.25f -> 1.5f
        current < 1.75f -> 2.0f
        else -> 1.0f
    }

    /** Pill label for a playback speed. */
    fun speedLabel(speed: Float): String = when {
        speed < 1.25f -> "1×"
        speed < 1.75f -> "1.5×"
        else -> "2×"
    }

    /** Legacy completion heuristic for callers without an explicit player state. */
    fun playbackEnded(elapsedMs: Long, durationMs: Long, playerReportsPlaying: Boolean): Boolean =
        if (durationMs > 0L) {
            elapsedMs >= durationMs
        } else {
            !playerReportsPlaying && elapsedMs > 0L
        }

    internal fun playbackElapsedMs(
        state: FlashAudioPlaybackState,
        positionMs: Long,
        durationMs: Long,
    ): Long = if (state == FlashAudioPlaybackState.Ended && durationMs > 0L) {
        durationMs
    } else {
        positionMs.coerceIn(0L, if (durationMs > 0L) durationMs else Long.MAX_VALUE)
    }

    /**
     * Telegram-style trailing label: remaining countdown while mid-playback,
     * total duration when untouched or finished.
     */
    fun trailingLabel(elapsedMs: Long, durationMs: Long, hasStarted: Boolean): String =
        formatTrailingKey(trailingDisplaySecondKey(elapsedMs, durationMs, hasStarted))

    /**
     * Whole-second display key for [trailingLabel]. Mid-playback returns non-negative remaining
     * whole seconds so 50–100 ms ticks only recompose the label when the displayed second changes.
     * Untouched or finished states return `-(durationSeconds + 1L)`.
     */
    fun trailingDisplaySecondKey(elapsedMs: Long, durationMs: Long, hasStarted: Boolean): Long {
        val duration = durationMs.coerceAtLeast(0L)
        val finished = elapsedMs >= duration && duration > 0L
        return if (hasStarted && !finished) {
            (duration - elapsedMs.coerceIn(0L, duration)) / 1000L
        } else {
            -(duration / 1000L) - 1L
        }
    }

    /** Formats a key produced by [trailingDisplaySecondKey] into the `m:ss` or `-m:ss` label. */
    fun formatTrailingKey(secondKey: Long): String =
        if (secondKey >= 0L) {
            "-${secondKey / 60L}:%02d".format(secondKey % 60L)
        } else {
            val totalSeconds = -secondKey - 1L
            "${totalSeconds / 60L}:%02d".format(totalSeconds % 60L)
        }

    /** Played-bar count for progress drawing. */
    fun playedBarCount(elapsedMs: Long, durationMs: Long, barCount: Int): Int {
        if (durationMs <= 0L || barCount <= 0) return 0
        val fraction = elapsedMs.toFloat() / durationMs.toFloat()
        return (fraction.coerceIn(0f, 1f) * barCount).toInt().coerceIn(0, barCount)
    }

    /** Advance demo-mode playback elapsed ms using fractional [playbackSpeed] (e.g. 1.5x). */
    fun advanceDemoElapsedMs(
        elapsedMs: Long,
        durationMs: Long,
        tickMs: Long,
        playbackSpeed: Float,
    ): Long {
        val step = (tickMs * playbackSpeed).toLong().coerceAtLeast(1L)
        return (elapsedMs + step).coerceAtMost(durationMs)
    }

    const val MIN_BAR_HEIGHT = 0.12f
}

/**
 * Coordinates single active voice playback across [FlashVoiceMessageCard] instances and
 * [FlashSharedContentSheet] audio rows so starting one note pauses any previously playing note.
 */
internal object FlashVoicePlaybackCoordinator {
    var activePlaybackKey by mutableStateOf<String?>(null)
        private set

    fun claim(key: String) {
        activePlaybackKey = key
    }

    fun play(key: String, player: FlashAudioPlayer?, replay: Boolean) {
        claim(key)
        if (replay) player?.seekTo(0L)
        player?.play()
    }

    fun pause(key: String, player: FlashAudioPlayer?) {
        player?.pause()
        release(key)
    }

    fun sample(key: String, player: FlashAudioPlayer): FlashAudioPlaybackState {
        val state = player.playbackState()
        if (!state.keepsVoicePlaybackClaim) release(key)
        return state
    }

    fun release(key: String) {
        if (activePlaybackKey == key) {
            activePlaybackKey = null
        }
    }
}

internal val FlashAudioPlaybackState.keepsVoicePlaybackClaim: Boolean
    get() = when (this) {
        FlashAudioPlaybackState.Buffering,
        FlashAudioPlaybackState.Playing,
        FlashAudioPlaybackState.PausedTransient,
        -> true
        FlashAudioPlaybackState.Idle,
        FlashAudioPlaybackState.Paused,
        FlashAudioPlaybackState.Ended,
        FlashAudioPlaybackState.Failed,
        -> false
    }

/**
 * Bounded LRU cache of bucketed FloatArray waveforms to prevent repeated calculations during scroll
 * (OPT-O05-07).
 *
 * The key holds the amplitude list itself rather than a hash of it, so the map compares lists with
 * `equals` when two hashes collide: an unrelated voice message can never be served another message's
 * waveform. The list is referenced, not copied, so callers must not mutate a list they hand in (the
 * worst case is one unreachable entry, not a wrong waveform).
 */
internal object FlashWaveformCache {
    private const val MAX_ENTRIES = 64
    private data class Key(val amplitudes: List<Int>, val barCount: Int)

    private val cache = LinkedHashMap<Key, FloatArray>(MAX_ENTRIES, 0.75f, true)

    fun getOrBucket(amplitudes: List<Int>, barCount: Int): FloatArray {
        val key = Key(amplitudes, barCount)
        return synchronized(cache) {
            cache[key] ?: FlashVoiceMath.bucketAmplitudes(amplitudes, barCount).also {
                if (cache.size >= MAX_ENTRIES) {
                    val eldest = cache.entries.iterator().next()
                    cache.remove(eldest.key)
                }
                cache[key] = it
            }
        }
    }
}

/**
 * UI-019 Voice Message Card.
 *
 * In-bubble playback card: circular play/pause badge, discrete bar waveform with
 * tap-to-seek and drag scrubbing, Telegram-style remaining/duration label, and a
 * 1×/1.5×/2× speed pill. See docs/ui/voice-message.md.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FlashVoiceMessageCard(
    attachment: FlashVoiceAttachmentUi,
    isParentOutgoing: Boolean,
    onCardClick: () -> Unit,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Long-press opens the message context menu (UI-007/UI-008) — the card consumes presses. */
    onLongPress: () -> Unit = {},
    /** H-17: while messages are being selected a tap toggles the selection instead of playing. */
    selectionMode: Boolean = false,
    onSelectToggle: () -> Unit = {},
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val motion = FlashTheme.motion
    val haptics = rememberFlashHaptics()

    // --- Playback state ---
    // Real audio via [rememberFlashAudioPlayer] when the note has a downloaded local file; otherwise
    // the demo-mode ticker still drives previews / not-yet-downloaded cards.
    val hasAudio = attachment.uri != null && attachment.transferStatus == FlashFileTransferStatus.Downloaded
    // A null uri yields a null player, which is how the shim expresses "nothing to play" without the
    // caller having to make a @Composable call conditionally. The player's identity now follows the
    // file rather than the attachment row: same file, same player, so a re-keyed row does not restart
    // a note that is already playing.
    val audioPlayer = rememberFlashAudioPlayer(uri = if (hasAudio) attachment.uri else null)
    DisposableEffect(audioPlayer) {
        onDispose { audioPlayer?.release() }
    }

    var isPlaying by remember(attachment.id, audioPlayer) { mutableStateOf(false) }
    val durationMs = attachment.durationMs
    val progressState = remember(attachment.id, durationMs, audioPlayer) { FlashVoiceProgressState(durationMs) }
    var hasStarted by remember(attachment.id, audioPlayer) { mutableStateOf(false) }
    var hasFinished by remember(attachment.id, audioPlayer) { mutableStateOf(false) }
    var playbackSpeed by remember(attachment.id) { mutableStateOf(1.0f) }

    val playbackKey = remember(attachment.id, audioPlayer) {
        "voice_card_${attachment.id}_${kotlin.random.Random.nextLong()}"
    }
    DisposableEffect(playbackKey) {
        onDispose { FlashVoicePlaybackCoordinator.release(playbackKey) }
    }
    // Observe coordinator ownership only while this card is playing so starting/stopping one
    // voice message never recomposes unrelated voice rows in the thread.
    LaunchedEffect(playbackKey, isPlaying) {
        if (isPlaying) {
            snapshotFlow { FlashVoicePlaybackCoordinator.activePlaybackKey }
                .collect { active ->
                    if (isPlaying && active != playbackKey && FlashVoicePlaybackCoordinator.activePlaybackKey != playbackKey) {
                        FlashVoicePlaybackCoordinator.pause(playbackKey, audioPlayer)
                        isPlaying = false
                    }
                }
        }
    }

    val demoSpeed = playbackSpeed.takeIf { audioPlayer == null }
    LaunchedEffect(isPlaying, playbackKey, progressState, demoSpeed) {
        if (!isPlaying) return@LaunchedEffect
        if (audioPlayer != null) {
            while (isPlaying) {
                val state = FlashVoicePlaybackCoordinator.sample(playbackKey, audioPlayer)
                progressState.elapsedMs = FlashVoiceMath.playbackElapsedMs(state, audioPlayer.positionMs(), durationMs)
                if (!state.keepsVoicePlaybackClaim) {
                    hasFinished = state == FlashAudioPlaybackState.Ended
                    isPlaying = false
                    break
                }
                delay(FlashVoiceMath.TICK_MS)
            }
        } else {
            while (isPlaying && progressState.elapsedMs < durationMs) {
                delay(FlashVoiceMath.TICK_MS)
                progressState.elapsedMs = FlashVoiceMath.advanceDemoElapsedMs(
                    elapsedMs = progressState.elapsedMs,
                    durationMs = durationMs,
                    tickMs = FlashVoiceMath.TICK_MS,
                    playbackSpeed = playbackSpeed,
                )
            }
            if (isPlaying) {
                hasFinished = durationMs > 0L
                isPlaying = false
                FlashVoicePlaybackCoordinator.release(playbackKey)
            }
        }
    }

    // --- Surface treatment (matches UI-016 file card language, ADR-355) ---
    val primaryTextColor = if (isParentOutgoing) colors.chatTextOutgoing else colors.chatTextIncoming
    val secondaryTextColor = if (isParentOutgoing) colors.chatTextTimestampOutgoing else colors.chatTextTimestamp
    val playedColor = if (isParentOutgoing) colors.chatTextOutgoing else colors.accentFill
    val unplayedColor = secondaryTextColor.copy(alpha = 0.45f)

    val cardInteraction = remember { MutableInteractionSource() }
    val cardPressed by cardInteraction.collectIsPressedAsState()
    val cardScale = animateFloatAsState(
        targetValue = if (cardPressed && !motion.reduceMotion) 0.97f else 1f,
        animationSpec = motion.springSnappySpec(),
        label = "voiceCardPressScale",
    )

    val a11yDescription = when (attachment.transferStatus) {
        FlashFileTransferStatus.NotDownloaded ->
            "Voice message, ${FlashVoiceMath.formatDuration(durationMs)}. Double-tap to download."
        // An incoming offer waits for THIS device's tap; the badge says so (it used to look like an automatic wait).
        FlashFileTransferStatus.AwaitingAcceptance ->
            if (isParentOutgoing) {
                "Voice message waiting for the recipient to accept."
            } else {
                "Voice message, ${FlashVoiceMath.formatDuration(durationMs)}. Double-tap to download."
            }
        FlashFileTransferStatus.Failed ->
            "Voice message failed to download. Double-tap to retry."
        FlashFileTransferStatus.Cancelled ->
            "Voice message transfer was cancelled."
        else ->
            "Voice message, ${FlashVoiceMath.formatDuration(durationMs)}. Double-tap to ${if (isPlaying) "pause" else "play"}."
    }
    val a11yState = when {
        attachment.transferStatus != FlashFileTransferStatus.Downloaded -> ""
        isPlaying -> "Playing"
        hasStarted -> "Paused"
        else -> ""
    }

    val canSeek = attachment.transferStatus == FlashFileTransferStatus.Downloaded
    val togglePlay = {
        haptics(FlashHaptic.Tick)
        if (selectionMode) {
            onSelectToggle()
        } else if (attachment.transferStatus != FlashFileTransferStatus.Downloaded) {
            // H-18: a note that is not on this device has nothing to play. The badge shows Download / Retry / Resume, so the
            // tap asks the host to do that (it used to start a silent demo ticker and download nothing).
            // Our own note waiting for the recipient has nothing for this device to accept.
            if (!(isParentOutgoing && attachment.transferStatus == FlashFileTransferStatus.AwaitingAcceptance)) onActionClick()
        } else {
            if (isPlaying) {
                FlashVoicePlaybackCoordinator.pause(playbackKey, audioPlayer)
                isPlaying = false
            } else {
                if (hasFinished) progressState.elapsedMs = 0L
                audioPlayer?.setSpeed(playbackSpeed)
                FlashVoicePlaybackCoordinator.play(playbackKey, audioPlayer, replay = hasFinished)
                hasFinished = false
                hasStarted = true
                isPlaying = true
            }
            onActionClick()
        }
    }

    Row(
        modifier = modifier
            .defaultMinSize(minWidth = 180.dp)
            .graphicsLayer {
                val s = cardScale.value
                scaleX = s
                scaleY = s
            }
            .clip(FlashShapes.attachment)
            // Flattened inner card per ADR-355 to match FlashFileMessageCard: the bubble's own
            // surface shows through with no nested border or card-inside-a-card box.
            .background(Color.Transparent)
            .combinedClickable(
                interactionSource = cardInteraction,
                indication = null,
                onClick = {
                    togglePlay()
                    onCardClick()
                },
                onLongClick = {
                    haptics(FlashHaptic.Confirm)
                    onLongPress()
                },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = a11yDescription
                stateDescription = a11yState
            }
            .padding(
                horizontal = FlashSpacing.space4,
                vertical = FlashSpacing.space4,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left side: play/pause badge with speed pill beneath it.
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FlashVoiceBadge(
                transferStatus = attachment.transferStatus,
                isPlaying = isPlaying,
                onTogglePlay = togglePlay,
                outgoing = isParentOutgoing,
            )
            Spacer(modifier = Modifier.height(FlashSpacing.space4))
            FlashVoiceSpeedPill(
                speed = playbackSpeed,
                textColor = secondaryTextColor,
                onClick = {
                    playbackSpeed = FlashVoiceMath.nextPlaybackSpeed(playbackSpeed)
                    audioPlayer?.setSpeed(playbackSpeed)
                },
            )
        }

        Spacer(modifier = Modifier.width(FlashSpacing.space12))

        // Center: full-width waveform.
        FlashVoiceWaveform(
            amplitudes = attachment.amplitudes,
            playedColor = playedColor,
            unplayedColor = unplayedColor,
            playedBarCount = {
                FlashVoiceMath.playedBarCount(
                    progressState.effectiveElapsedMs(),
                    durationMs,
                    FlashVoiceMath.WAVEFORM_BAR_COUNT,
                )
            },
            seekEnabled = canSeek,
            onSeek = { fraction ->
                progressState.scrubFraction = null
                val seekMs = FlashVoiceMath.elapsedForFraction(fraction, durationMs)
                progressState.elapsedMs = seekMs
                audioPlayer?.seekTo(seekMs)
                hasFinished = false
                hasStarted = true
            },
            onScrub = { fraction -> progressState.scrubFraction = fraction },
            onScrubEnd = {
                progressState.scrubFraction?.let { fraction ->
                    val seekMs = FlashVoiceMath.elapsedForFraction(fraction, durationMs)
                    progressState.elapsedMs = seekMs
                    audioPlayer?.seekTo(seekMs)
                    hasFinished = false
                }
                progressState.scrubFraction = null
                hasStarted = true
            },
            modifier = Modifier.weight(1f),
        )

        Spacer(modifier = Modifier.width(FlashSpacing.space8))

        // Right side: remaining/duration label (MD-09: updates only when displayed whole second changes).
        FlashVoiceTrailingLabel(
            progressState = progressState,
            hasStarted = hasStarted,
            color = primaryTextColor,
            style = typography.numericEmphasis.copy(fontSize = typography.metadataDefault.fontSize),
        )
    }
}

@Stable
private class FlashVoiceProgressState(val durationMs: Long) {
    var elapsedMs by mutableLongStateOf(0L)
    var scrubFraction by mutableStateOf<Float?>(null)

    fun effectiveElapsedMs(): Long =
        scrubFraction?.let { FlashVoiceMath.elapsedForFraction(it, durationMs) } ?: elapsedMs
}

/**
 * 48dp circular play/pause/download badge (UI-016 badge geometry).
 */
@Composable
private fun FlashVoiceBadge(
    transferStatus: FlashFileTransferStatus,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
    outgoing: Boolean = false,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed && !motion.reduceMotion) 0.90f else 1f,
        animationSpec = motion.springSnappySpec(),
        label = "voiceBadgePressScale",
    )

    val (badgeColor, iconTint) = when (transferStatus) {
        FlashFileTransferStatus.Downloaded -> colors.accentFill to colors.onAccentFill
        FlashFileTransferStatus.Transferring,
        FlashFileTransferStatus.Paused,
        FlashFileTransferStatus.AwaitingAcceptance,
        FlashFileTransferStatus.NotDownloaded,
        FlashFileTransferStatus.Cancelled -> colors.backgroundSurfaceStrong to colors.textPrimary
        FlashFileTransferStatus.Failed -> colors.textError to colors.onAccentFill
    }

    val (icon, description) = when (transferStatus) {
        FlashFileTransferStatus.NotDownloaded -> FlashIcons.Download to "Download voice message"
        FlashFileTransferStatus.Failed -> FlashIcons.Retry to "Retry download"
        FlashFileTransferStatus.Cancelled -> FlashIcons.Close to "Voice message transfer cancelled"
        FlashFileTransferStatus.Transferring -> FlashIcons.Clock to "Downloading voice message"
        FlashFileTransferStatus.Paused -> FlashIcons.Play to "Resume downloading voice message"
        // Incoming: the recipient (this device) has to accept, so the badge is the Download action, as on the file card.
        FlashFileTransferStatus.AwaitingAcceptance ->
            if (outgoing) FlashIcons.Clock to "Voice message waiting to be accepted"
            else FlashIcons.Download to "Download voice message"
        FlashFileTransferStatus.Downloaded ->
            if (isPlaying) FlashIcons.Pause to "Pause voice message" else FlashIcons.Play to "Play voice message"
    }

    Box(
        modifier = modifier
            .size(48.dp)
            .graphicsLayer {
                val s = scale.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(badgeColor)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onTogglePlay,
            )
            .semantics {
                role = Role.Button
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        // Animated play/pause morph: spring scale + fade swap between glyphs.
        AnimatedContent(
            targetState = icon,
            transitionSpec = {
                (scaleIn(
                    animationSpec = motion.springSnappySpec(),
                    initialScale = 0.6f,
                ) + fadeIn(motion.tweenFastSpec())) togetherWith
                    (scaleOut(
                        animationSpec = motion.springSnappySpec(),
                        targetScale = 0.6f,
                    ) + fadeOut(motion.tweenFastSpec()))
            },
            label = "voiceBadgeIconSwap",
        ) { currentIcon ->
            FlashIcon(
                icon = currentIcon,
                contentDescription = null,
                tint = iconTint,
                size = FlashDimensions.iconMd,
            )
        }
    }
}

/**
 * Discrete bar waveform with played/unplayed coloring, tap-to-seek and drag scrubbing.
 * Drawn entirely in Canvas — no allocation per frame, no recomposition during ticks.
 */
@Composable
private fun FlashVoiceWaveform(
    amplitudes: List<Int>,
    playedColor: Color,
    unplayedColor: Color,
    playedBarCount: () -> Int,
    seekEnabled: Boolean,
    onSeek: (Float) -> Unit,
    onScrub: (Float) -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isUltraLow = FlashTheme.ultraLowUi
    val barCount = FlashVoiceMath.WAVEFORM_BAR_COUNT
    val buckets = if (isUltraLow) FloatArray(0) else remember(amplitudes, barCount) {
        FlashWaveformCache.getOrBucket(amplitudes, barCount)
    }

    Spacer(
        modifier = modifier
            .height(28.dp)
            .then(
                if (seekEnabled) {
                    Modifier
                        .pointerInput(barCount) {
                            detectTapGestures(
                                onTap = { offset ->
                                    onSeek(FlashVoiceMath.fractionForTap(offset.x, size.width.toFloat()))
                                },
                            )
                        }
                        .pointerInput(barCount) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    onScrub(FlashVoiceMath.fractionForTap(offset.x, size.width.toFloat()))
                                },
                                onDragEnd = { onScrubEnd() },
                                onDragCancel = { onScrubEnd() },
                            ) { change, _ ->
                                onScrub(FlashVoiceMath.fractionForTap(change.position.x, size.width.toFloat()))
                                change.consume()
                            }
                        }
                } else {
                    Modifier
                },
            )
            .drawWithCache {
                if (isUltraLow) {
                    val trackHeight = 4.dp.toPx()
                    val y = (size.height - trackHeight) / 2f
                    val fullWidth = size.width
                    onDrawBehind {
                        val currentPlayed = playedBarCount()
                        drawRect(
                            color = unplayedColor,
                            topLeft = Offset(0f, y),
                            size = Size(fullWidth, trackHeight),
                        )
                        val progress = (currentPlayed.toFloat() / barCount.toFloat()).coerceIn(0f, 1f)
                        if (progress > 0f) {
                            drawRect(
                                color = playedColor,
                                topLeft = Offset(0f, y),
                                size = Size(fullWidth * progress, trackHeight),
                            )
                        }
                    }
                } else {
                    // Cache static bar geometry per layout size + buckets; playback ticks only
                    // read `playedBarCount()` inside `onDrawBehind`.
                    val slot = minOf(5.dp.toPx(), size.width / barCount)
                    val barWidth = slot * 0.6f
                    val cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    val barSizes = Array(barCount) { bar ->
                        val amplitude = buckets.getOrElse(bar) { FlashVoiceMath.MIN_BAR_HEIGHT }
                        Size(barWidth, amplitude * size.height)
                    }
                    val barOffsets = Array(barCount) { bar ->
                        Offset(bar * slot, (size.height - barSizes[bar].height) / 2f)
                    }
                    onDrawBehind {
                        val currentPlayed = playedBarCount()
                        for (bar in 0 until barCount) {
                            drawRoundRect(
                                color = if (bar < currentPlayed) playedColor else unplayedColor,
                                topLeft = barOffsets[bar],
                                size = barSizes[bar],
                                cornerRadius = cornerRadius,
                            )
                        }
                    }
                }
            },
    )
}

/** Trailing duration / countdown label that recomposes only when the displayed whole second changes. */
@Composable
private fun FlashVoiceTrailingLabel(
    progressState: FlashVoiceProgressState,
    hasStarted: Boolean,
    color: Color,
    style: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
) {
    val secondKey by remember(progressState, hasStarted) {
        derivedStateOf {
            FlashVoiceMath.trailingDisplaySecondKey(
                elapsedMs = progressState.effectiveElapsedMs(),
                durationMs = progressState.durationMs,
                hasStarted = hasStarted,
            )
        }
    }
    val text = remember(secondKey) { FlashVoiceMath.formatTrailingKey(secondKey) }
    FlashText(
        text = text,
        style = style,
        color = color,
        modifier = modifier,
    )
}

/** Compact playback-speed pill cycling 1× → 1.5× → 2×. */
@Composable
private fun FlashVoiceSpeedPill(
    speed: Float,
    textColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val isActive = speed > 1.0f
    Box(
        modifier = modifier
            .clip(FlashShapes.chip)
            .border(
                width = FlashDimensions.borderHairline,
                color = if (isActive) colors.accentFill else colors.borderSubtle.copy(alpha = 0.6f),
                shape = FlashShapes.chip,
            )
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "Playback speed ${FlashVoiceMath.speedLabel(speed)}"
            }
            .padding(horizontal = FlashSpacing.space8, vertical = 1.dp),
    ) {
        FlashText(
            text = FlashVoiceMath.speedLabel(speed),
            style = FlashTheme.typography.metadataEmphasis,
            color = if (isActive) colors.accentFill else textColor,
        )
    }
}

@Preview(name = "Voice Card - Idle", showBackground = true)
@Composable
private fun FlashVoiceMessageCardIdlePreview() {
    FlashTheme {
        Box(modifier = Modifier.padding(FlashSpacing.space16)) {
            FlashVoiceMessageCard(
                attachment = FlashVoiceAttachmentUi(
                    id = "v1",
                    durationMs = 23_000L,
                    amplitudes = List(40) { (20..95).random() },
                ),
                isParentOutgoing = false,
                onCardClick = {},
                onActionClick = {},
            )
        }
    }
}

@Preview(name = "Voice Card - Outgoing", showBackground = true)
@Composable
private fun FlashVoiceMessageCardOutgoingPreview() {
    FlashTheme {
        Box(modifier = Modifier.padding(FlashSpacing.space16)) {
            FlashVoiceMessageCard(
                attachment = FlashVoiceAttachmentUi(
                    id = "v2",
                    durationMs = 41_500L,
                    amplitudes = List(40) { (10..100).random() },
                    transferStatus = FlashFileTransferStatus.NotDownloaded,
                ),
                isParentOutgoing = true,
                onCardClick = {},
                onActionClick = {},
            )
        }
    }
}
