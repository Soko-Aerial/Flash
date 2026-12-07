package com.transfer.flash.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.isActive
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import com.transfer.flash.ui.shims.FlashAudioFailure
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

    /** Display frames may lead the last player sample by at most this much (a stalled sampler cannot run away). */
    const val MAX_INTERPOLATION_LEAD_MS = 250f

    /** A sample this little behind the displayed position does not pull the playhead backwards. */
    const val RECONCILE_TOLERANCE_MS = 150f

    /** Rise-in: delay between neighbouring bars and each bar's own rise. */
    const val ENTRANCE_STAGGER_MS = 12f
    const val ENTRANCE_BAR_MS = 320f
    val ENTRANCE_TOTAL_MS: Float get() = ENTRANCE_STAGGER_MS * (WAVEFORM_BAR_COUNT - 1) + ENTRANCE_BAR_MS

    /**
     * Position for a display frame at [frameNanos], extrapolated from the last player sample
     * ([anchorMs] taken at [anchorNanos]) at [speed]. The lead is capped at [maxLeadMs] and the result
     * clamped to `0..durationMs` (unbounded above when the duration is unknown).
     */
    fun interpolatePositionMs(
        anchorMs: Float,
        anchorNanos: Long,
        frameNanos: Long,
        speed: Float,
        durationMs: Long,
        maxLeadMs: Float = MAX_INTERPOLATION_LEAD_MS,
    ): Float {
        val elapsedMs = (frameNanos - anchorNanos).coerceAtLeast(0L) / 1_000_000f
        val lead = (elapsedMs * speed.coerceAtLeast(0f)).coerceAtMost(maxLeadMs)
        val upper = if (durationMs > 0L) durationMs.toFloat() else Float.MAX_VALUE
        return (anchorMs + lead).coerceIn(0f, upper)
    }

    /**
     * New interpolation anchor when a sample arrives. A sample slightly behind the display (sampling
     * jitter, the desktop's per-write position steps) keeps the display, so the playhead never steps
     * back; a sample ahead, or far behind (a seek, a stall), wins.
     */
    fun reconcilePositionMs(displayedMs: Float, sampledMs: Float, toleranceMs: Float = RECONCILE_TOLERANCE_MS): Float =
        if (sampledMs < displayedMs && displayedMs - sampledMs <= toleranceMs) displayedMs else sampledMs

    /**
     * Height multiplier of [bar] during the staggered rise-in, [elapsedMs] after it started: 0 before
     * the bar's turn, a back-out curve (peak about 1.10) during its [barMs], 1 after.
     */
    fun riseScale(
        elapsedMs: Float,
        bar: Int,
        staggerMs: Float = ENTRANCE_STAGGER_MS,
        barMs: Float = ENTRANCE_BAR_MS,
    ): Float {
        val t = ((elapsedMs - bar * staggerMs) / barMs).coerceIn(0f, 1f)
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val x = t - 1f
        return 1f + c3 * x * x * x + c1 * x * x
    }

    /** Extra height (fraction) of [bar] while the finger scrubs over [scrubBar]: 0.6, 0.33, 0.12, then 0. */
    fun scrubLift(bar: Int, scrubBar: Int): Float {
        if (scrubBar < 0) return 0f
        return when (kotlin.math.abs(bar - scrubBar)) {
            0 -> 0.6f
            1 -> 0.33f
            2 -> 0.12f
            else -> 0f
        }
    }

    /** The one-line reason a voice note could not play. */
    fun failureSentence(failure: FlashAudioFailure?): String = when (failure) {
        FlashAudioFailure.UnsupportedFormat -> "Can't play this format on this device"
        FlashAudioFailure.SourceMissing -> "The recording is missing"
        FlashAudioFailure.OutputUnavailable -> "No audio output available"
        FlashAudioFailure.AudioBusy -> "Audio is in use by another app"
        FlashAudioFailure.PlaybackError, null -> "Couldn't play this voice message"
    }
}

/**
 * Plays the waveform rise-in once per voice note id (UI-019 revision 2026-12-01): bounded, so a long
 * session cannot grow it, and process-wide, so scrolling a note back into view never replays it.
 */
internal object FlashVoiceEntranceRegistry {
    private const val MAX_IDS = 128
    private val seen = LinkedHashSet<String>()

    /** True the first time [id] is claimed (and after it was evicted by [MAX_IDS] newer ids). */
    fun claim(id: String): Boolean = synchronized(seen) {
        if (!seen.add(id)) return@synchronized false
        if (seen.size > MAX_IDS) seen.remove(seen.iterator().next())
        true
    }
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
 * 1×/1.5×/2× speed pill. Playback state lives in [FlashVoicePlaybackController], whose truth is the
 * player's own state. See docs/ui/voice-message.md (revision 2026-12-01).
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
    /** Plays the waveform rise-in once for this note id (a note that has just arrived). */
    animateEntrance: Boolean = false,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val motion = FlashTheme.motion
    val haptics = rememberFlashHaptics()
    val reduced = motion.reduceMotion || FlashTheme.ultraLowUi

    // --- Playback state ---
    // Real audio via [rememberFlashAudioPlayer] when the note has a downloaded local file; otherwise
    // the controller simulates playback for previews / not-yet-downloaded cards. The player's identity
    // follows the file rather than the attachment row: same file, same player, so a re-keyed row does
    // not restart a note that is already playing.
    val hasAudio = attachment.uri != null && attachment.transferStatus == FlashFileTransferStatus.Downloaded
    val audioPlayer = rememberFlashAudioPlayer(uri = if (hasAudio) attachment.uri else null)
    DisposableEffect(audioPlayer) {
        onDispose { audioPlayer?.release() }
    }

    val durationMs = attachment.durationMs
    val controller = remember(attachment.id, audioPlayer, durationMs) {
        FlashVoicePlaybackController(
            key = "voice_card_${attachment.id}_${kotlin.random.Random.nextLong()}",
            player = audioPlayer,
            durationMs = durationMs,
        )
    }
    DisposableEffect(controller) {
        onDispose { FlashVoicePlaybackCoordinator.release(controller.key) }
    }
    // Observe coordinator ownership only while this card holds the claim so starting/stopping one
    // voice message never recomposes unrelated voice rows in the thread.
    val holdsClaim = controller.isPlaying
    LaunchedEffect(controller, holdsClaim) {
        if (holdsClaim) {
            snapshotFlow { FlashVoicePlaybackCoordinator.activePlaybackKey }
                .collect { active -> controller.onActiveKeyChanged(active) }
        }
    }
    FlashVoicePlaybackFrames(controller, holdsClaim, reduced)

    val playEntrance = rememberFlashVoiceEntrance(
        id = attachment.id,
        downloaded = attachment.transferStatus == FlashFileTransferStatus.Downloaded,
        animateEntrance = animateEntrance,
    )

    // --- Surface treatment (matches UI-016 file card language, ADR-355) ---
    val playbackFailed = hasAudio && controller.isFailed
    val primaryTextColor = if (isParentOutgoing) colors.chatTextOutgoing else colors.chatTextIncoming
    val secondaryTextColor = if (isParentOutgoing) colors.chatTextTimestampOutgoing else colors.chatTextTimestamp
    val playedColor = (if (isParentOutgoing) colors.chatTextOutgoing else colors.accentFill)
        .let { if (playbackFailed) it.copy(alpha = it.alpha * 0.4f) else it }
    val unplayedColor = secondaryTextColor.copy(alpha = if (playbackFailed) 0.2f else 0.45f)

    val cardInteraction = remember { MutableInteractionSource() }
    val cardPressed by cardInteraction.collectIsPressedAsState()
    val cardScale = animateFloatAsState(
        targetValue = if (cardPressed && !motion.reduceMotion) 0.97f else 1f,
        animationSpec = motion.springSnappySpec(),
        label = "voiceCardPressScale",
    )

    val isPlaying = controller.isPlaying
    val failureSentence = FlashVoiceMath.failureSentence(controller.failure)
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
        else -> when {
            playbackFailed -> "Voice message, ${FlashVoiceMath.formatDuration(durationMs)}. Double-tap to retry."
            else -> "Voice message, ${FlashVoiceMath.formatDuration(durationMs)}. Double-tap to ${if (isPlaying) "pause" else "play"}."
        }
    }
    val a11yState = when {
        attachment.transferStatus != FlashFileTransferStatus.Downloaded -> ""
        playbackFailed -> "Couldn't play. $failureSentence"
        isPlaying -> "Playing"
        controller.hasStarted -> "Paused"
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
            // Play, pause, replay a finished note or retry a failed one: the controller re-reads the player.
            controller.toggle()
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
                // Announce a failure once; a polite region on every play/pause would chatter.
                if (playbackFailed) liveRegion = LiveRegionMode.Polite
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
                playbackFailed = playbackFailed,
                failureSerial = controller.failureSerial,
            )
            Spacer(modifier = Modifier.height(FlashSpacing.space4))
            FlashVoiceSpeedPill(
                speed = controller.speed,
                textColor = secondaryTextColor,
                onClick = { controller.cycleSpeed() },
            )
        }

        Spacer(modifier = Modifier.width(FlashSpacing.space12))

        // Center: full-width waveform, with the failure reason under it while failed.
        Column(modifier = Modifier.weight(1f)) {
            FlashVoiceWaveform(
                amplitudes = attachment.amplitudes,
                playedColor = playedColor,
                unplayedColor = unplayedColor,
                progress = controller::progressFraction,
                showPlayhead = { controller.isPlaying || controller.scrubFraction != null },
                seekEnabled = canSeek,
                onSeek = controller::seek,
                onScrub = controller::scrub,
                onScrubEnd = controller::endScrub,
                playEntrance = playEntrance,
            )
            if (playbackFailed) {
                FlashText(
                    text = failureSentence,
                    style = typography.metadataDefault,
                    color = colors.textError,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(modifier = Modifier.width(FlashSpacing.space8))

        // Right side: remaining/duration label (MD-09: updates only when displayed whole second changes).
        FlashVoiceTrailingLabel(
            controller = controller,
            color = primaryTextColor,
            style = typography.numericEmphasis.copy(fontSize = typography.metadataDefault.fontSize),
        )
    }
}

/**
 * Drives [FlashVoicePlaybackController.frame] while [active]: every display frame normally, every
 * [FlashVoiceMath.TICK_MS] under reduce motion or ultra-low (the playhead then steps, as before).
 */
@Composable
internal fun FlashVoicePlaybackFrames(
    controller: FlashVoicePlaybackController,
    active: Boolean,
    reduced: Boolean,
) {
    LaunchedEffect(controller, active, reduced) {
        if (!active) return@LaunchedEffect
        while (isActive && controller.isPlaying) {
            if (reduced) {
                delay(FlashVoiceMath.TICK_MS)
            } else {
                withFrameNanos { }
            }
            controller.frame()
        }
    }
}

/**
 * True while this note should play its rise-in: when [animateEntrance] asks for it, or when the note
 * becomes [downloaded] while on screen. Each id plays it at most once ([FlashVoiceEntranceRegistry]).
 */
@Composable
internal fun rememberFlashVoiceEntrance(id: String, downloaded: Boolean, animateEntrance: Boolean): Boolean {
    val watch = remember(id) { FlashVoiceEntranceWatch(lastDownloaded = downloaded) }
    var play by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id, downloaded, animateEntrance) {
        val arrived = downloaded && !watch.lastDownloaded
        watch.lastDownloaded = downloaded
        if ((arrived || animateEntrance) && FlashVoiceEntranceRegistry.claim(id)) play = true
    }
    return play
}

private class FlashVoiceEntranceWatch(var lastDownloaded: Boolean)

/**
 * 48dp circular play/pause/download badge (UI-016 badge geometry). While playback has failed it is a
 * Retry badge in the error colour and shakes once per new failure (not under reduce motion/ultra-low).
 */
@Composable
internal fun FlashVoiceBadge(
    transferStatus: FlashFileTransferStatus,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
    outgoing: Boolean = false,
    playbackFailed: Boolean = false,
    failureSerial: Int = 0,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val reduced = motion.reduceMotion || FlashTheme.ultraLowUi
    val haptics = rememberFlashHaptics()

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed && !motion.reduceMotion) 0.90f else 1f,
        animationSpec = motion.springSnappySpec(),
        label = "voiceBadgePressScale",
    )
    val shake = remember { Animatable(0f) }
    LaunchedEffect(failureSerial) {
        if (failureSerial <= 0) return@LaunchedEffect
        haptics(FlashHaptic.Reject)
        if (reduced) return@LaunchedEffect
        shake.snapTo(0f)
        shake.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = 280
                -4f at 56
                4f at 126
                -2f at 196
            },
        )
    }

    val (badgeColor, iconTint) = when (transferStatus) {
        FlashFileTransferStatus.Downloaded ->
            if (playbackFailed) colors.textError to colors.onAccentFill else colors.accentFill to colors.onAccentFill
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
        FlashFileTransferStatus.Downloaded -> when {
            playbackFailed -> FlashIcons.Retry to "Retry voice message"
            isPlaying -> FlashIcons.Pause to "Pause voice message"
            else -> FlashIcons.Play to "Play voice message"
        }
    }

    Box(
        modifier = modifier
            .size(48.dp)
            .graphicsLayer {
                val s = scale.value
                scaleX = s
                scaleY = s
                translationX = shake.value.dp.toPx()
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
        // Animated play/pause/retry morph: spring scale + fade swap between glyphs; a plain swap when reduced.
        AnimatedContent(
            targetState = icon,
            transitionSpec = {
                if (reduced) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    (scaleIn(
                        animationSpec = motion.springSnappySpec(),
                        initialScale = 0.6f,
                    ) + fadeIn(motion.tweenFastSpec())) togetherWith
                        (scaleOut(
                            animationSpec = motion.springSnappySpec(),
                            targetScale = 0.6f,
                        ) + fadeOut(motion.tweenFastSpec()))
                }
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
 * Discrete bar waveform with a partial played fill, a playhead, tap-to-seek and drag scrubbing.
 *
 * Everything that moves is read in the draw phase ([progress], the scrub lift, the rise-in), and the
 * bar geometry is cached per size, so a playing note redraws per frame without recomposing or
 * allocating. Scrubbing gives a haptic tick, magnifies and raises the bars under the finger, and
 * springs them back on release; reduce motion / ultra-low snap instead.
 */
@Composable
internal fun FlashVoiceWaveform(
    amplitudes: List<Int>,
    playedColor: Color,
    unplayedColor: Color,
    progress: () -> Float,
    showPlayhead: () -> Boolean,
    seekEnabled: Boolean,
    onSeek: (Float) -> Unit,
    onScrub: (Float) -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
    playEntrance: Boolean = false,
) {
    val isUltraLow = FlashTheme.ultraLowUi
    val motion = FlashTheme.motion
    val reduced = motion.reduceMotion || isUltraLow
    val haptics = rememberFlashHaptics()
    val barCount = FlashVoiceMath.WAVEFORM_BAR_COUNT
    val buckets = if (isUltraLow) FloatArray(0) else remember(amplitudes, barCount) {
        FlashWaveformCache.getOrBucket(amplitudes, barCount)
    }

    val lift = remember { Animatable(0f) }
    var scrubBar by remember { mutableIntStateOf(-1) }
    var scrubbing by remember { mutableStateOf(false) }
    LaunchedEffect(scrubbing, reduced) {
        val target = if (scrubbing) 1f else 0f
        if (reduced) {
            lift.snapTo(target)
        } else {
            lift.animateTo(target, if (scrubbing) motion.springSnappySpec() else motion.springGentleSpec())
        }
        if (!scrubbing) scrubBar = -1
    }

    val entranceTotal = FlashVoiceMath.ENTRANCE_TOTAL_MS
    val entrance = remember { Animatable(entranceTotal) }
    LaunchedEffect(playEntrance, reduced) {
        if (!playEntrance || reduced) {
            entrance.snapTo(entranceTotal)
            return@LaunchedEffect
        }
        entrance.snapTo(0f)
        entrance.animateTo(entranceTotal, tween(entranceTotal.toInt(), easing = LinearEasing))
    }

    Spacer(
        modifier = modifier
            .fillMaxWidth()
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
                                    haptics(FlashHaptic.Tick)
                                    scrubbing = true
                                    scrubBar = FlashVoiceMath.barIndexForTap(offset.x, size.width.toFloat(), barCount)
                                    onScrub(FlashVoiceMath.fractionForTap(offset.x, size.width.toFloat()))
                                },
                                onDragEnd = {
                                    scrubbing = false
                                    onScrubEnd()
                                },
                                onDragCancel = {
                                    scrubbing = false
                                    onScrubEnd()
                                },
                            ) { change, _ ->
                                scrubBar = FlashVoiceMath.barIndexForTap(change.position.x, size.width.toFloat(), barCount)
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
                        drawRect(
                            color = unplayedColor,
                            topLeft = Offset(0f, y),
                            size = Size(fullWidth, trackHeight),
                        )
                        val fraction = progress().coerceIn(0f, 1f)
                        if (fraction > 0f) {
                            drawRect(
                                color = playedColor,
                                topLeft = Offset(0f, y),
                                size = Size(fullWidth * fraction, trackHeight),
                            )
                        }
                    }
                } else {
                    // Static bar geometry is cached per layout size + buckets; everything that moves
                    // (progress, lift, rise-in) is read inside `onDrawBehind`.
                    val slot = minOf(5.dp.toPx(), size.width / barCount)
                    val barWidth = slot * 0.6f
                    val cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    val baseHeights = FloatArray(barCount) { bar ->
                        buckets.getOrElse(bar) { FlashVoiceMath.MIN_BAR_HEIGHT } * size.height
                    }
                    val minHeight = barWidth
                    val raisePx = 2.dp.toPx()
                    val playheadWidth = 2.dp.toPx()
                    val trackWidth = slot * barCount
                    val centerY = size.height / 2f
                    onDrawBehind {
                        val playX = progress().coerceIn(0f, 1f) * trackWidth
                        val liftNow = lift.value
                        val activeBar = scrubBar
                        val rise = entrance.value
                        for (bar in 0 until barCount) {
                            val magnify = 1f + FlashVoiceMath.scrubLift(bar, activeBar) * liftNow
                            val riseFactor = if (rise >= entranceTotal) 1f else FlashVoiceMath.riseScale(rise, bar)
                            val height = (baseHeights[bar] * magnify * riseFactor)
                                .coerceIn(if (riseFactor > 0f) minHeight else 0f, size.height)
                            if (height <= 0f) continue
                            val left = bar * slot
                            val raise = if (bar == activeBar) raisePx * liftNow else 0f
                            val top = centerY - height / 2f - raise
                            when {
                                left + barWidth <= playX -> drawRoundRect(
                                    color = playedColor,
                                    topLeft = Offset(left, top),
                                    size = Size(barWidth, height),
                                    cornerRadius = cornerRadius,
                                )
                                left >= playX -> drawRoundRect(
                                    color = unplayedColor,
                                    topLeft = Offset(left, top),
                                    size = Size(barWidth, height),
                                    cornerRadius = cornerRadius,
                                )
                                else -> {
                                    // The bar under the playhead fills partially.
                                    drawRoundRect(
                                        color = unplayedColor,
                                        topLeft = Offset(left, top),
                                        size = Size(barWidth, height),
                                        cornerRadius = cornerRadius,
                                    )
                                    clipRect(right = playX) {
                                        drawRoundRect(
                                            color = playedColor,
                                            topLeft = Offset(left, top),
                                            size = Size(barWidth, height),
                                            cornerRadius = cornerRadius,
                                        )
                                    }
                                }
                            }
                        }
                        if (showPlayhead() && playX > 0f) {
                            drawRoundRect(
                                color = playedColor,
                                topLeft = Offset((playX - playheadWidth / 2f).coerceIn(0f, trackWidth - playheadWidth), 0f),
                                size = Size(playheadWidth, size.height),
                                cornerRadius = CornerRadius(playheadWidth / 2f, playheadWidth / 2f),
                            )
                        }
                    }
                }
            },
    )
}

/** Trailing duration / countdown label that recomposes only when the displayed whole second changes. */
@Composable
internal fun FlashVoiceTrailingLabel(
    controller: FlashVoicePlaybackController,
    color: Color,
    style: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
) {
    val secondKey by remember(controller) {
        derivedStateOf {
            FlashVoiceMath.trailingDisplaySecondKey(
                elapsedMs = controller.effectiveMs(),
                durationMs = controller.durationMs,
                hasStarted = controller.hasStarted,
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

/** Compact playback-speed pill cycling 1× → 1.5× → 2×; its width morphs with the label. */
@Composable
internal fun FlashVoiceSpeedPill(
    speed: Float,
    textColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val reduced = motion.reduceMotion || FlashTheme.ultraLowUi
    val isActive = speed > 1.0f
    Box(
        modifier = modifier
            .animateContentSize(animationSpec = if (reduced) snap() else motion.springSnappySpec())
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
