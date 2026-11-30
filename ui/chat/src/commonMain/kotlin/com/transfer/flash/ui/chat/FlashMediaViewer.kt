package com.transfer.flash.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.shims.FlashBackHandler
import com.transfer.flash.ui.shims.FlashImageDecoder
import com.transfer.flash.ui.shims.FlashProgressiveMedia
import com.transfer.flash.ui.shims.rememberFlashImageDecoder
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashMotion
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import org.jetbrains.compose.ui.tooling.preview.Preview

/**
 * UI-018 media viewer item model — one photo album entry with attribution metadata.
 */
data class FlashMediaViewerItem(
    val image: FlashImageAttachmentUi,
    val senderName: String,
    val timeLabel: String,
)

private data class FlashMediaDecodeState(
    val bitmap: ImageBitmap? = null,
    val failed: Boolean = false,
)

/**
 * Pure math + decision logic for the media viewer (UI-018).
 *
 * Free of Compose runtime types so gesture policy and decode guards are unit-testable
 * without instrumentation (see [FlashMediaViewerLogicTest]).
 */
object FlashMediaViewerMath {
    const val ZOOM_MIN = 1.0f
    const val ZOOM_MAX = 4.0f
    const val ZOOM_OVERSHOOT = 0.35f
    const val DOUBLE_TAP_SCALE = 2.3f
    const val VERTICAL_CLAIM_FACTOR = 2.0f
    const val DISMISS_DISTANCE_DP = 180f
    const val DISMISS_VELOCITY_PX_PER_SEC = 900f
    const val DISMISS_SCALE_DELTA = 0.06f
    const val MAX_DECODE_LONG_EDGE = 4096

    /**
     * Full-screen decode ceiling below the HIGH tier (ERROR-033).
     *
     * [MAX_DECODE_LONG_EDGE] at 4:3 is 4096x3072, which is 48 MB as `ARGB_8888` — more than the whole
     * heap on the handsets this tier classifies, so the decode threw `OutOfMemoryError`, `decode`'s
     * `runCatching` swallowed it, and the viewer showed its failure state instead of the photo. 1536
     * is a ninth of the pixels and still more than three times the long edge of a 480x640 panel.
     */
    const val MAX_DECODE_LONG_EDGE_MINIMAL = 1536

    /** Hard clamp applied when a gesture settles (rubber-band target). */
    fun clampedScale(raw: Float): Float = raw.coerceIn(ZOOM_MIN, ZOOM_MAX)

    /** Pinch may temporarily overshoot [ZOOM_MAX] by [ZOOM_OVERSHOOT] before spring-in. */
    fun pinchCeiling(): Float = ZOOM_MAX * (1f + ZOOM_OVERSHOOT)

    /**
     * Offset correction keeping the image point under [centroidToCenter] fixed while scale
     * changes by [ratio] (new / old). Per axis; origin is the viewport center.
     */
    fun anchoredOffset(oldOffset: Float, centroidToCenter: Float, ratio: Float): Float =
        centroidToCenter - (centroidToCenter - oldOffset) * ratio

    /** Pan bounds per axis for the given viewport extent at [scale] (origin center). */
    fun panLimit(viewportExtentPx: Float, scale: Float): Float =
        max(0f, ((scale - 1f) * viewportExtentPx) / 2f)

    /** Dismiss claim: vertical displacement must exceed factor × touch slop AND dominate X. */
    fun claimsDismiss(totalDx: Float, totalDy: Float, touchSlopPx: Float): Boolean =
        abs(totalDy) > abs(totalDx) * VERTICAL_CLAIM_FACTOR && abs(totalDy) > touchSlopPx

    /** Drag release past distance threshold → dismiss. */
    fun shouldDismissByDistance(dragY: Float, thresholdPx: Float): Boolean =
        dragY >= thresholdPx

    /** Fling release past velocity threshold → dismiss. */
    fun shouldDismissByVelocity(velocityYPxPerSec: Float): Boolean =
        velocityYPxPerSec >= DISMISS_VELOCITY_PX_PER_SEC

    /** Chrome counter label, e.g. `3 / 7` (1-based). */
    fun counterLabel(index: Int, total: Int): String =
        "${(index + 1).coerceAtLeast(1)} / ${total.coerceAtLeast(1)}"

    /** TalkBack page description. */
    fun pageDescription(index: Int, total: Int): String =
        "Photo ${(index + 1).coerceAtLeast(1)} of ${total.coerceAtLeast(1)}"

    /** Clamp requested start index into valid pager range. */
    fun initialPage(requested: Int, total: Int): Int =
        if (total <= 0) 0 else requested.coerceIn(0, total - 1)

    /**
     * Whether Save / Share / Forward (and the system-player fallback) may act on the current page.
     *
     * A page playing a still-arriving file must not: every one of those handlers uses the item's
     * `uri`, which for an in-progress receive is the pre-allocated, zero-filled destination. Copying
     * or forwarding it hands the recipient zeros.
     */
    fun allowFileActions(progressiveActive: Boolean): Boolean = !progressiveActive

    /**
     * Power-of-two `inSampleSize` so the decoded long edge stays ≤ [MAX_DECODE_LONG_EDGE].
     */
    fun computeInSampleSize(width: Int, height: Int, maxLongEdge: Int = MAX_DECODE_LONG_EDGE): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        var longEdge = maxOf(width, height)
        while (longEdge > maxLongEdge) {
            sample *= 2
            longEdge /= 2
        }
        return sample
    }

    /** Backdrop alpha mapped from dismiss progress 0→1. */
    fun backdropAlpha(dismissProgress: Float): Float = (1f - dismissProgress).coerceIn(0f, 1f)

    /** Page scale during dismiss drag: 1 → (1 − [DISMISS_SCALE_DELTA]) across full drag. */
    fun dismissPageScale(dismissProgress: Float): Float =
        1f - DISMISS_SCALE_DELTA * dismissProgress.coerceIn(0f, 1f)
}

/**
 * Progressive thumb-first decode for [FlashMediaViewer]: if [thumbUri] is present, decodes and emits
 * it first (hitting the tile cache immediately when warm) before decoding full-resolution [uri].
 * Returns `true` if at least one bitmap was emitted, or `false` if both failed/absent.
 */
internal inline fun decodeMediaViewerProgressive(
    imageDecoder: FlashImageDecoder,
    uri: String?,
    thumbUri: String?,
    isVideo: Boolean,
    tileMaxLongEdge: Int,
    viewerMaxLongEdge: Int,
    tileLowColorDepth: Boolean,
    viewerLowColorDepth: Boolean,
    onBitmap: (ImageBitmap) -> Unit,
): Boolean {
    val cleanThumb = thumbUri?.takeIf { it.isNotBlank() }
    val cleanFull = uri?.takeIf { it.isNotBlank() }
    var hasAny = false

    if (cleanThumb != null) {
        val thumbBitmap = imageDecoder.decode(
            source = cleanThumb,
            isVideo = isVideo,
            maxLongEdge = tileMaxLongEdge,
            memoize = true,
            lowColorDepth = tileLowColorDepth,
            computeInSampleSize = FlashMediaViewerMath::computeInSampleSize,
        )
        if (thumbBitmap != null) {
            onBitmap(thumbBitmap)
            hasAny = true
        }
    }

    if (cleanFull != null) {
        val fullBitmap = imageDecoder.decode(
            source = cleanFull,
            isVideo = isVideo,
            maxLongEdge = viewerMaxLongEdge,
            memoize = false,
            lowColorDepth = viewerLowColorDepth,
            computeInSampleSize = FlashMediaViewerMath::computeInSampleSize,
        )
        if (fullBitmap != null) {
            onBitmap(fullBitmap)
            hasAny = true
        }
    }

    return hasAny
}

/**
 * Per-page zoom + pan transform state read exclusively inside [graphicsLayer] scopes
 * (GPU transforms, zero recomposition during gestures).
 */
@Stable
class FlashZoomState internal constructor() {
    val scale = Animatable(FlashMediaViewerMath.ZOOM_MIN)
    val offsetX = Animatable(0f)
    val offsetY = Animatable(0f)

    val isZoomed: Boolean
        get() = scale.value > FlashMediaViewerMath.ZOOM_MIN + 0.01f

    /** Spring-reset all transforms (page change, double-tap collapse, close while zoomed). */
    suspend fun reset(motion: FlashMotion) {
        val spec = motion.springDefaultSpec<Float>()
        coroutineScope {
            launch { scale.animateTo(FlashMediaViewerMath.ZOOM_MIN, spec) }
            launch { offsetX.animateTo(0f, spec) }
            launch { offsetY.animateTo(0f, spec) }
        }
    }

    /** Rubber-band spring back into bounds after pinch/pan release. */
    suspend fun settle(viewport: Size, motion: FlashMotion) {
        val spec = motion.springDefaultSpec<Float>()
        val targetScale = FlashMediaViewerMath.clampedScale(scale.value)
        val limitX = FlashMediaViewerMath.panLimit(viewport.width, targetScale)
        val limitY = FlashMediaViewerMath.panLimit(viewport.height, targetScale)
        coroutineScope {
            launch { scale.animateTo(targetScale, spec) }
            launch { offsetX.animateTo(offsetX.value.coerceIn(-limitX, limitX), spec) }
            launch { offsetY.animateTo(offsetY.value.coerceIn(-limitY, limitY), spec) }
        }
    }
}

@Composable
fun rememberFlashZoomState(): FlashZoomState = remember { FlashZoomState() }

/**
 * UI-018 — Full-screen immersive media viewer.
 *
 * Render inside `AnimatedVisibility(motion.mediaOpenEnter(), motion.mediaOpenExit())`.
 * Always-dark backdrop; chrome auto-hides on single tap; per-page pinch/double-tap zoom;
 * un-zoomed vertical drag-to-dismiss; HorizontalPager album carousel.
 */
@Composable
fun FlashMediaViewer(
    items: List<FlashMediaViewerItem>,
    initialIndex: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialPlayVideo: Boolean = false,
    onShare: (Int) -> Unit = {},
    onSave: (Int) -> Unit = {},
    onForward: (Int) -> Unit = {},
    /**
     * Fallback opener for a video page [Int]. Playback itself is in-app (badge starts the
     * embedded player); this fires only from the player's error banner ("open externally"),
     * which is currently the only playback path on platforms without an in-app surface.
     * Null hides the "Open in system player" button when no external opener is provided.
     */
    onPlayVideo: ((Int) -> Unit)? = null,
    showActions: Boolean = true,
    /**
     * Task 4: a chunk-aware source for a video page whose file is still being received, keyed by
     * the page's `uri` (the partial file's path). Null means "play the finished file normally",
     * which is what every host does for a completed download; a null answer from this lambda keeps
     * today's behaviour for that page.
     */
    progressiveFor: (String) -> FlashProgressiveMedia? = { null },
    /**
     * Task 4 (rotation-safe form): the same source keyed by the page's media id (a transfer id for
     * an attachment). A viewer restored from saved state after a rotation still holds the partial
     * path the file had while it was arriving; the host resolves the transfer's current path by id,
     * so playback finds the published final file. Tried before [progressiveFor]; null (the default)
     * keeps every host that only implements the uri-keyed form working.
     */
    progressiveForTransfer: (String) -> FlashProgressiveMedia? = { null },
    /**
     * T8: the tapped thumbnail's window bounds. When present (and motion is not reduced and the tier
     * is not ultra-low) the page opens from and closes back to that rect; otherwise it fades.
     */
    originBounds: Rect? = null,
) {
    if (items.isEmpty()) return

    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val pageCount = items.size
    val pagerState = rememberPagerState(
        initialPage = FlashMediaViewerMath.initialPage(initialIndex, pageCount),
        pageCount = { pageCount },
    )

    val currentIndex = pagerState.currentPage
    val currentItem = items[currentIndex]
    val videoSource = currentItem.image.uri?.takeIf { currentItem.image.isVideo && it.isNotBlank() }
    var initialVideoPending by rememberSaveable { mutableStateOf(initialPlayVideo) }
    var savedVideoPage by rememberSaveable { mutableIntStateOf(-1) }
    var savedVideoId by rememberSaveable { mutableStateOf("") }
    var savedVideoStarted by rememberSaveable { mutableStateOf(false) }
    var savedVideoPlaying by rememberSaveable { mutableStateOf(false) }
    var savedVideoPositionMs by rememberSaveable { mutableLongStateOf(0L) }
    var savedVideoCompleted by rememberSaveable { mutableStateOf(false) }
    var savedVideoMuted by rememberSaveable { mutableStateOf(false) }

    val playback = remember(currentIndex, currentItem.image.id, videoSource) {
        videoSource?.let {
            val restoreSaved = savedVideoPage == currentIndex && savedVideoId == currentItem.image.id
            if (restoreSaved) {
                FlashVideoPlayback(
                    autoPlay = savedVideoPlaying,
                    initialStarted = savedVideoStarted,
                    initialPositionMs = savedVideoPositionMs,
                    initialCompleted = savedVideoCompleted,
                    initialMuted = savedVideoMuted,
                )
            } else {
                val startNow = initialVideoPending && currentIndex == initialIndex
                FlashVideoPlayback(
                    autoPlay = startNow,
                    initialStarted = startNow,
                    initialPositionMs = 0L,
                    initialCompleted = false,
                    initialMuted = savedVideoMuted,
                )
            }
        }
    }
    LaunchedEffect(Unit) { initialVideoPending = false }

    // Task 4: one chunk-aware source for the page that is actually playing, owned here rather than
    // per page so Save/Share/Forward and the external player can be gated on it, and so the
    // RandomAccessFile open + MP4 box probe happen on Dispatchers.IO instead of the composition
    // thread. Keyed on the page identity: a rotation-restored viewer holds the old partial path, so
    // the id-keyed lookup is tried first and resolves the transfer's current file.
    val videoStarted = playback?.started == true
    val progressiveSource by produceState<FlashProgressiveMedia?>(
        null,
        currentIndex,
        currentItem.image.id,
        videoSource,
        videoStarted,
    ) {
        value = if (videoStarted && videoSource != null) {
            withContext(Dispatchers.IO) {
                runCatching { progressiveForTransfer(currentItem.image.id) }.getOrNull()
                    ?: runCatching { progressiveFor(videoSource) }.getOrNull()
            }
        } else {
            null
        }
    }
    DisposableEffect(progressiveSource) {
        onDispose { progressiveSource?.close() }
    }
    val progressiveActive = progressiveSource != null
    LaunchedEffect(playback, progressiveActive) {
        playback?.progressive = progressiveActive
    }

    LaunchedEffect(currentIndex, currentItem.image.id, playback) {
        if (playback == null) return@LaunchedEffect
        snapshotFlow {
            listOf(
                playback.started,
                playback.playing,
                playback.positionMs,
                playback.completed,
                playback.isMuted,
            )
        }.collect {
            savedVideoPage = currentIndex
            savedVideoId = currentItem.image.id
            savedVideoStarted = playback.started
            savedVideoPlaying = playback.playing
            savedVideoPositionMs = playback.positionMs
            savedVideoCompleted = playback.completed
            savedVideoMuted = playback.isMuted
        }
    }
    var chromeVisible by remember(currentIndex) { mutableStateOf(true) }
    val chromeEffective = if (playback?.started == true) {
        FlashVideoPlayerMath.showTopBar(playback.error, chromeVisible, playback.chromeMayHide)
    } else {
        chromeVisible
    }
    val chromeTimeoutMs = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = 3500L,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    ) ?: 3500L
    LaunchedEffect(playback, playback?.chromeMayHide, chromeVisible, chromeTimeoutMs) {
        if (chromeVisible && playback?.chromeMayHide == true) {
            delay(chromeTimeoutMs)
            chromeVisible = false
        }
    }

    // T8: shared-bounds hero. The tapped thumbnail's rect is captured by the grid; the pager starts
    // there and grows to the viewport. Disabled under reduced motion / ultra-low or with no rect, in
    // which case the ordinary fade plays.
    val heroEnabled = FlashHeroTransitionMath.enabled(
        reduceMotion = motion.reduceMotion,
        ultraLowUi = FlashTheme.ultraLowUi,
        origin = originBounds,
    )
    val heroProgress = remember { Animatable(if (heroEnabled) 0f else 1f) }
    LaunchedEffect(heroEnabled) {
        if (heroEnabled) heroProgress.animateTo(1f, motion.tweenNormalSpec())
    }

    // Dismiss drag distance in px; read only inside draw/graphicsLayer scopes so the
    // gesture never recomposes — it only redraws backdrop alpha + page transform.
    val dismissDragPx = remember { mutableStateOf(0f) }
    val dismissThresholdPx = with(density) { FlashMediaViewerMath.DISMISS_DISTANCE_DP.dp.toPx() }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    fun requestDismiss() {
        val origin = originBounds
        if (heroEnabled && origin != null) {
            scope.launch {
                heroProgress.animateTo(0f, motion.tweenFastSpec())
                onDismiss()
            }
        } else {
            scope.launch { onDismiss() }
        }
    }

    fun stepPage(delta: Int) {
        if (pageCount <= 1) return
        val target = (pagerState.currentPage + delta).coerceIn(0, pageCount - 1)
        if (target != pagerState.currentPage) {
            scope.launch { pagerState.animateScrollToPage(target) }
        }
    }

    FlashBackHandler { requestDismiss() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionLeft -> {
                            stepPage(-1)
                            true
                        }
                        Key.DirectionRight -> {
                            stepPage(1)
                            true
                        }
                        Key.Escape -> {
                            requestDismiss()
                            true
                        }
                        Key.Spacebar -> {
                            if (playback == null || playback.error != null) false else {
                                playback.toggle()
                                chromeVisible = true
                                true
                            }
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .drawBehind {
                drawRect(
                    color = colors.mediaViewerBackdrop.copy(
                        alpha = FlashMediaViewerMath.backdropAlpha(dismissDragPx.value / dismissThresholdPx),
                    ),
                )
            },
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items[page]
            val zoomState = rememberFlashZoomState()

            // Clean transform contract: settled page change springs any zoom back to 1×.
            LaunchedEffect(pagerState.settledPage) {
                if (pagerState.settledPage != page && zoomState.isZoomed) {
                    zoomState.reset(motion)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = if (item.image.isVideo) {
                            "Video ${page + 1} of $pageCount"
                        } else {
                            FlashMediaViewerMath.pageDescription(page, pageCount)
                        }
                        if (currentIndex == page && (playback?.started != true || playback.chromeMayHide)) {
                            onClick(if (chromeEffective) "Hide media controls" else "Show media controls") {
                                chromeVisible = !chromeEffective
                                true
                            }
                        }
                    }
                    .graphicsLayer {
                        val progress = dismissDragPx.value / dismissThresholdPx
                        val hero = if (heroEnabled && originBounds != null) {
                            FlashHeroTransitionMath.transform(
                                origin = originBounds,
                                viewport = Size(size.width, size.height),
                                progress = heroProgress.value,
                            )
                        } else {
                            FlashHeroTransform.Identity
                        }
                        scaleX = FlashMediaViewerMath.dismissPageScale(progress) * hero.scale
                        scaleY = FlashMediaViewerMath.dismissPageScale(progress) * hero.scale
                        translationX = hero.translationX
                        translationY = dismissDragPx.value * 0.5f + hero.translationY
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    },
            ) {
                FlashMediaPage(
                    item = item,
                    zoomState = zoomState,
                    playback = playback.takeIf { currentIndex == page },
                    onToggleChrome = { chromeVisible = !chromeVisible },
                    onDismissDrag = { dragY -> dismissDragPx.value = dragY },
                    onDismissSettle = { dismissDragPx.value = 0f },
                    onDismissConfirm = {
                        dismissDragPx.value = 0f
                        requestDismiss()
                    },
                    progressive = progressiveSource.takeIf { currentIndex == page },
                )
            }
        }

        AnimatedVisibility(
            visible = chromeEffective,
            enter = fadeIn(motion.tweenNormalSpec()),
            exit = fadeOut(motion.tweenFastSpec()),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .statusBarsPadding()
                    .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlashIconButtonChrome(
                    icon = FlashIcons.Close,
                    tint = colors.mediaViewerChromeText,
                    contentDescription = FlashIcons.Close.contentDescription,
                    onClick = ::requestDismiss,
                )
                Spacer(modifier = Modifier.weight(1f))
                if (pageCount > 1) {
                    FlashText(
                        text = FlashMediaViewerMath.counterLabel(currentIndex, pageCount),
                        style = FlashTheme.typography.metadataEmphasis,
                        color = colors.mediaViewerChromeText,
                        modifier = Modifier.mediaGlass(CircleShape)
                            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (playback != null && playback.error == null) {
                    FlashIconButtonChrome(
                        icon = FlashIcons.Speaker,
                        tint = if (playback.isMuted) {
                            colors.mediaViewerChromeText.copy(alpha = 0.45f)
                        } else {
                            colors.mediaViewerChromeText
                        },
                        contentDescription = if (playback.isMuted) "Unmute video" else "Mute video",
                        onClick = playback::toggleMute,
                    )
                } else {
                    Spacer(modifier = Modifier.size(FlashDimensions.minTouchTarget))
                }
            }
        }

        // Desktop Prev/Next click navigation buttons when multiple items exist
        if (isDesktopChatPlatform && chromeEffective && pageCount > 1) {
            if (pagerState.currentPage > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = FlashSpacing.space16)
                        .size(FlashDimensions.minTouchTarget)
                        .mediaGlass(CircleShape)
                        .clickable { stepPage(-1) }
                        .semantics {
                            role = Role.Button
                            contentDescription = "Previous media item"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    FlashIcon(
                        icon = FlashIcons.ChevronDown,
                        tint = colors.mediaViewerChromeText,
                        contentDescription = null,
                        modifier = Modifier.rotate(90f),
                    )
                }
            }
            if (pagerState.currentPage < pageCount - 1) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = FlashSpacing.space16)
                        .size(FlashDimensions.minTouchTarget)
                        .mediaGlass(CircleShape)
                        .clickable { stepPage(1) }
                        .semantics {
                            role = Role.Button
                            contentDescription = "Next media item"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    FlashIcon(
                        icon = FlashIcons.ChevronDown,
                        tint = colors.mediaViewerChromeText,
                        contentDescription = null,
                        modifier = Modifier.rotate(-90f),
                    )
                }
            }
        }

        val playbackError = playback?.error
        // A page that is still arriving keeps its dock (the timeline is the recovery path after a
        // stall), but its Save/Share/Forward row is suppressed: those handlers act on the partial
        // path, which is a pre-allocated, zero-filled file.
        val dockVisible = chromeEffective &&
            ((showActions && FlashMediaViewerMath.allowFileActions(progressiveActive)) ||
                (playback?.started == true && (playbackError == null || progressiveActive)))
        val dockGap = with(density) { FlashSpacing.space12.roundToPx() }
        var dockHeight by remember { mutableIntStateOf(0) }
        val playbackAlignment = remember(dockVisible, dockGap) {
            Alignment { control, viewport, direction ->
                val center = Alignment.Center.align(control, viewport, direction)
                if (dockVisible && dockHeight > 0) {
                    val aboveDock = (viewport.height - dockHeight - dockGap - control.height).coerceAtLeast(0)
                    IntOffset(center.x, minOf(center.y, aboveDock))
                } else {
                    center
                }
            }
        }
        if (playbackError != null) {
            FlashMediaPlaybackError(
                message = playbackError,
                // Opening a partial file in the system player shows zeros (or fails); a progressive
                // page's recovery is the scrubber, not an external hand-off.
                onOpenExternally = if (FlashMediaViewerMath.allowFileActions(progressiveActive)) {
                    onPlayVideo?.let { opener -> { opener(currentIndex) } }
                } else {
                    null
                },
                modifier = Modifier.align(playbackAlignment)
                    .padding(horizontal = if (isDesktopChatPlatform && pageCount > 1) 68.dp else FlashSpacing.space16),
            )
        } else if (playback != null) {
            AnimatedVisibility(
                visible = chromeEffective,
                enter = fadeIn(motion.tweenNormalSpec()),
                exit = fadeOut(motion.tweenFastSpec()),
                modifier = Modifier.align(playbackAlignment),
            ) {
                FlashMediaPlayControl(playback)
            }
        }

        AnimatedVisibility(
            visible = dockVisible,
            enter = fadeIn(motion.tweenNormalSpec()),
            exit = fadeOut(motion.tweenFastSpec()),
            modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { dockHeight = it.height },
        ) {
            Column(
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8)
                    .mediaGlass(RoundedCornerShape(16.dp))
                    .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space12),
            ) {
                if (playback?.started == true && FlashVideoPlayerMath.showPlaybackControls(playback.error, progressiveActive)) {
                    FlashMediaTimeline(playback)
                }
                val caption = currentItem.image.caption?.trim()
                if (!caption.isNullOrEmpty()) {
                    val captionHeight = 64.dp * LocalDensity.current.fontScale.coerceIn(1f, 2f)
                    Box(
                        modifier = Modifier
                            .heightIn(max = captionHeight)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        FlashText(
                            text = caption,
                            style = FlashTheme.typography.bodyDefault,
                            color = colors.mediaViewerChromeText,
                        )
                    }
                    Spacer(modifier = Modifier.height(FlashSpacing.space8))
                }
                val attribution = listOf(currentItem.senderName, currentItem.timeLabel)
                    .filter { it.isNotBlank() }.joinToString(" · ")
                if (attribution.isNotEmpty()) {
                    FlashText(
                        text = attribution,
                        style = FlashTheme.typography.metadataDefault,
                        color = colors.mediaViewerChromeText.copy(alpha = ChromeTextAlpha),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (showActions && FlashMediaViewerMath.allowFileActions(progressiveActive)) {
                    val windowWidthPx = LocalWindowInfo.current.containerSize.width
                    var actionsRowWidthPx by remember { mutableIntStateOf(0) }
                    val effectiveRowWidthDp = with(density) {
                        val rawPx = if (actionsRowWidthPx > 0) {
                            actionsRowWidthPx
                        } else {
                            (windowWidthPx - (FlashSpacing.space12 * 2 + FlashSpacing.space16 * 2).roundToPx())
                                .coerceAtLeast(0)
                                .coerceAtMost(560.dp.roundToPx())
                        }
                        rawPx.toDp()
                    }
                    val showLabels = effectiveRowWidthDp / density.fontScale >= 244.dp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = FlashSpacing.space4)
                            .onSizeChanged { size ->
                                if (size.width != actionsRowWidthPx) actionsRowWidthPx = size.width
                            },
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        FlashViewerActionButton(
                            icon = FlashIcons.Download,
                            label = "Save",
                            tint = colors.mediaViewerChromeText,
                            contentDescription = if (currentItem.image.isVideo) "Save video" else "Save image",
                            onClick = { onSave(currentIndex) },
                            showLabel = showLabels,
                        )
                        FlashViewerActionButton(
                            icon = FlashIcons.Share,
                            label = "Share",
                            tint = colors.mediaViewerChromeText,
                            contentDescription = FlashIcons.Share.contentDescription,
                            onClick = { onShare(currentIndex) },
                            showLabel = showLabels,
                        )
                        FlashViewerActionButton(
                            icon = FlashIcons.Forward,
                            label = "Forward",
                            tint = colors.mediaViewerChromeText,
                            contentDescription = FlashIcons.Forward.contentDescription,
                            onClick = { onForward(currentIndex) },
                            showLabel = showLabels,
                        )
                    }
                }
            }
        }
    }
}

/** Constant white-92 chrome text alpha over the always-dark backdrop (media-viewer.md). */
private const val ChromeTextAlpha = 0.92f

/**
 * One zoomable viewer page: bitmap decode with sample-size guard, seed-gradient loading
 * placeholder, failure state, pinch/double-tap zoom, pan, and un-zoomed dismiss drag. Video pages
 * render a decoded frame plus a play badge that hands off to the platform player.
 */
@Composable
private fun FlashMediaPage(
    item: FlashMediaViewerItem,
    zoomState: FlashZoomState,
    playback: FlashVideoPlayback?,
    onToggleChrome: () -> Unit,
    onDismissDrag: (Float) -> Unit,
    onDismissSettle: () -> Unit,
    onDismissConfirm: () -> Unit,
    /**
     * Task 4: the chunk-aware source for this page, owned by the viewer. Non-null means the page is
     * playing a file that is still arriving: the ordinary poster decode is skipped (a partial file
     * has no usable frame index) and the source's own path is the one the player opens.
     */
    progressive: FlashProgressiveMedia?,
) {
    val imageDecoder = rememberFlashImageDecoder()
    val motion = FlashTheme.motion
    val minimalChrome = FlashTheme.minimalChrome
    val ultraLowUi = FlashTheme.ultraLowUi
    val viewConfiguration = LocalViewConfiguration.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val toggleChrome by rememberUpdatedState(onToggleChrome)
    val activePlayback by rememberUpdatedState(playback)
    val videoUri = item.image.uri
    // A completed receive moves its file; the source knows the path the player must open now.
    val playbackUri = progressive?.playableUri ?: videoUri
    var forwardJump by remember(item.image.id) { mutableStateOf(0L) }
    var feedbackSequence by remember(item.image.id) { mutableStateOf(0) }
    LaunchedEffect(feedbackSequence) {
        if (forwardJump > 0) {
            delay(700)
            forwardJump = 0
        }
    }

    val tileMaxLongEdge = when {
        ultraLowUi -> FlashImageDecoder.TILE_LONG_EDGE_ULTRA_LOW_PX
        minimalChrome -> FlashImageDecoder.TILE_LONG_EDGE_MINIMAL_PX
        else -> FlashImageDecoder.TILE_LONG_EDGE_PX
    }
    val viewerMaxLongEdge = if (minimalChrome) {
        FlashMediaViewerMath.MAX_DECODE_LONG_EDGE_MINIMAL
    } else {
        2048
    }

    val decodeState = produceState(
        FlashMediaDecodeState(),
        item.image.uri,
        item.image.thumbUri,
        item.image.isVideo,
        minimalChrome,
        ultraLowUi,
        progressive != null,
    ) {
        if (progressive != null) {
            // No MediaMetadataRetriever on a zero-filled partial file: it either fails or returns a
            // black frame, and the player's own first frame is the poster from here on.
            return@produceState
        }
        val hasAny = withContext(Dispatchers.IO) {
            decodeMediaViewerProgressive(
                imageDecoder = imageDecoder,
                uri = item.image.uri,
                thumbUri = item.image.thumbUri,
                isVideo = item.image.isVideo,
                tileMaxLongEdge = tileMaxLongEdge,
                viewerMaxLongEdge = viewerMaxLongEdge,
                tileLowColorDepth = minimalChrome || ultraLowUi,
                viewerLowColorDepth = minimalChrome,
                onBitmap = { bitmap -> value = FlashMediaDecodeState(bitmap = bitmap) },
            )
        }
        if (!hasAny) {
            value = FlashMediaDecodeState(failed = true)
        }
    }

    val seed = item.image.seedColor
    val gradientColors = remember(seed) {
        val base = Color(seed)
        listOf(base, base.copy(alpha = 0.75f), base.copy(alpha = 0.9f))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // Tap/double-tap live in their own lightweight scope; taps never consume drags.
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { toggleChrome() },
                    onDoubleTap = { tapPoint ->
                        if (item.image.isVideo) {
                            if (!isDesktopChatPlatform && tapPoint.x >= size.width / 2f) {
                                val jump = activePlayback?.skipForward() ?: 0L
                                if (jump > 0) {
                                    forwardJump = jump
                                    feedbackSequence++
                                }
                            }
                            return@detectTapGestures
                        }
                        scope.launch {
                            if (zoomState.isZoomed) {
                                zoomState.reset(motion)
                            } else {
                                val targetScale = FlashMediaViewerMath.DOUBLE_TAP_SCALE
                                val ratio = targetScale / zoomState.scale.value
                                val centerX = size.width / 2f
                                val centerY = size.height / 2f
                                val targetX = FlashMediaViewerMath.anchoredOffset(zoomState.offsetX.value, tapPoint.x - centerX, ratio)
                                val targetY = FlashMediaViewerMath.anchoredOffset(zoomState.offsetY.value, tapPoint.y - centerY, ratio)
                                val spec = motion.springDefaultSpec<Float>()
                                coroutineScope {
                                    launch { zoomState.scale.animateTo(targetScale, spec) }
                                    launch { zoomState.offsetX.animateTo(targetX, spec) }
                                    launch { zoomState.offsetY.animateTo(targetY, spec) }
                                }
                            }
                        }
                    },
                )
            }
            // Claim-policy gesture scope (see docs/ui/media-viewer.md §Gesture specification).
            .pointerInput(Unit) {
                val viewport = Size(size.width.toFloat(), size.height.toFloat())
                val dismissThreshold = FlashMediaViewerMath.DISMISS_DISTANCE_DP.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var totalDx = 0f
                    var totalDy = 0f
                    var claimedPinch = false
                    var claimedPan = false
                    var claimedDismiss = false
                    val velocityTracker = VelocityTracker()

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount == 0) break

                        if (pressedCount >= 2 && !item.image.isVideo) {
                            // Claim 1: pinch owns until all pointers up (images only; video surfaces do not zoom).
                            claimedPinch = true
                            claimedPan = false
                            claimedDismiss = false
                            val zoomChange = event.calculateZoom()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            if (zoomChange != 1f && centroid.isSpecified) {
                                val oldScale = zoomState.scale.value
                                val newScale = (oldScale * zoomChange).coerceAtMost(FlashMediaViewerMath.pinchCeiling())
                                val ratio = newScale / oldScale
                                val centerX = size.width / 2f
                                val centerY = size.height / 2f
                                val targetX = FlashMediaViewerMath.anchoredOffset(zoomState.offsetX.value, centroid.x - centerX, ratio)
                                val targetY = FlashMediaViewerMath.anchoredOffset(zoomState.offsetY.value, centroid.y - centerY, ratio)
                                // Restricted scope: route suspending snaps through the external scope.
                                scope.launch {
                                    zoomState.scale.snapTo(newScale)
                                    zoomState.offsetX.snapTo(targetX)
                                    zoomState.offsetY.snapTo(targetY)
                                }
                            }
                            event.changes.forEach { it.consume() }
                            continue
                        }

                        val change = event.changes.firstOrNull { it.pressed } ?: continue
                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y
                        velocityTracker.addPosition(change.uptimeMillis, change.position)

                        if (!claimedPinch && !claimedPan && !claimedDismiss &&
                            (abs(totalDx) > viewConfiguration.touchSlop || abs(totalDy) > viewConfiguration.touchSlop)
                        ) {
                            if (zoomState.isZoomed) {
                                // Claim 2: zoomed single finger pans.
                                claimedPan = true
                            } else if (FlashMediaViewerMath.claimsDismiss(totalDx, totalDy, viewConfiguration.touchSlop)) {
                                // Claim 3: un-zoomed dominant-vertical drag dismisses.
                                claimedDismiss = true
                            }
                            // Claim 4: horizontal dominance stays unconsumed → pager pages.
                        }

                        when {
                            claimedPan -> {
                                val targetX = zoomState.offsetX.value + delta.x
                                val targetY = zoomState.offsetY.value + delta.y
                                scope.launch {
                                    zoomState.offsetX.snapTo(targetX)
                                    zoomState.offsetY.snapTo(targetY)
                                }
                                change.consume()
                            }
                            claimedDismiss -> {
                                onDismissDrag(max(0f, totalDy))
                                change.consume()
                            }
                        }
                    }

                    // Release: rubber-band zoom/pan back into bounds, or resolve dismissal.
                    when {
                        claimedPan || claimedPinch -> scope.launch { zoomState.settle(viewport, motion) }
                        claimedDismiss -> {
                            val velocity = velocityTracker.calculateVelocity().y
                            if (FlashMediaViewerMath.shouldDismissByDistance(totalDy, dismissThreshold) ||
                                FlashMediaViewerMath.shouldDismissByVelocity(velocity)
                            ) {
                                onDismissConfirm()
                            } else {
                                onDismissSettle()
                            }
                        }
                    }
                }
            },
    ) {
        val result = decodeState.value

        val poster = result.bitmap
        if (poster != null && item.image.isVideo && !minimalChrome) {
            Image(
                bitmap = poster,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(28.dp),
            )
            Box(Modifier.fillMaxSize().background(FlashTheme.colors.mediaViewerBackdrop.copy(alpha = 0.8f)))
        }

        if (playback?.started == true && playbackUri != null && (playback.error == null || progressive != null)) {
            FlashMediaVideoSurface(playbackUri, playback, Modifier.fillMaxSize(), progressiveMedia = progressive)
        }

        when {
            playback?.firstFrame == true && playback.error == null -> Unit
            result.bitmap != null -> {
                Image(
                    bitmap = result.bitmap,
                    contentDescription = item.image.caption
                        ?: if (item.image.isVideo) "Video" else "Photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = zoomState.scale.value
                            scaleY = zoomState.scale.value
                            translationX = zoomState.offsetX.value
                            translationY = zoomState.offsetY.value
                        },
                )
            }
            result.failed && playback == null -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(FlashSpacing.space16),
                ) {
                    FlashIcon(
                        icon = FlashIcons.Failed,
                        tint = FlashTheme.colors.mediaViewerChromeText.copy(alpha = ChromeTextAlpha),
                        size = FlashDimensions.iconLg,
                    )
                    FlashText(
                        text = if (item.image.isVideo) "Video isn't available on this device" else "Couldn't load image",
                        style = FlashTheme.typography.metadataDefault,
                        color = FlashTheme.colors.mediaViewerChromeText.copy(alpha = ChromeTextAlpha),
                    )
                }
            }
            !item.image.isVideo -> {
                // Seed-gradient loading placeholder matching the grid tile fallback (UI-017).
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(gradientColors)),
                )
            }
        }

        if (forwardJump > 0) {
            FlashText(
                text = "+${(forwardJump + 999) / 1000}s",
                style = FlashTheme.typography.bodyEmphasis,
                color = FlashTheme.colors.mediaViewerChromeText,
                modifier = Modifier.align(Alignment.CenterEnd)
                    .padding(end = FlashSpacing.space24)
                    .mediaGlass(CircleShape)
                    .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space12)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** Viewer chrome icon button — white-92 tint, 48dp touch target. */
@Composable
private fun FlashIconButtonChrome(
    icon: FlashIconSpec,
    tint: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(FlashDimensions.minTouchTarget)
            .mediaGlass(CircleShape)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        FlashIcon(
            icon = icon,
            tint = tint,
            contentDescription = contentDescription,
        )
    }
}

/** Labeled viewer action pill — 48dp touch target, clear icon + label for Save / Share / Forward. */
@Composable
private fun FlashViewerActionButton(
    icon: FlashIconSpec,
    label: String,
    tint: Color,
    contentDescription: String,
    onClick: () -> Unit,
    showLabel: Boolean,
) {
    Row(
        modifier = Modifier
            .defaultMinSize(minWidth = FlashDimensions.minTouchTarget, minHeight = FlashDimensions.minTouchTarget)
            .clip(RoundedCornerShape(FlashSpacing.space12))
            .clickable(onClick = onClick)
            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
    ) {
        FlashIcon(
            icon = icon,
            tint = tint,
            contentDescription = null,
            size = FlashDimensions.iconSm,
        )
        if (showLabel) {
            FlashText(
                text = label,
                style = FlashTheme.typography.metadataEmphasis,
                color = tint,
                maxLines = 1,
            )
        }
    }
}

@Preview(name = "Media Viewer", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FlashMediaViewerPreview() {
    FlashTheme {
        FlashMediaViewer(
            items = listOf(
                FlashMediaViewerItem(
                    image = FlashImageAttachmentUi(id = "i1", width = 1920, height = 1080, caption = "Sunset"),
                    senderName = "Alex Rivera",
                    timeLabel = "10:30 AM",
                ),
                FlashMediaViewerItem(
                    image = FlashImageAttachmentUi(id = "i2", width = 800, height = 1200),
                    senderName = "Alex Rivera",
                    timeLabel = "10:31 AM",
                ),
            ),
            initialIndex = 0,
            onDismiss = {},
        )
    }
}

internal val FlashMediaViewerItemsSaver = listSaver<List<FlashMediaViewerItem>, Any?>(
    save = { items ->
        buildList(items.size * 11) {
            for (item in items) {
                val img = item.image
                add(img.id)
                add(img.uri)
                add(img.thumbUri)
                add(img.width)
                add(img.height)
                add(img.mimeType)
                add(img.caption)
                add(img.seedColor)
                add(img.isVideo)
                add(item.senderName)
                add(item.timeLabel)
            }
        }
    },
    restore = { raw ->
        val stride = 11
        val count = raw.size / stride
        List(count) { i ->
            val offset = i * stride
            FlashMediaViewerItem(
                image = FlashImageAttachmentUi(
                    id = raw[offset] as? String ?: "",
                    uri = raw[offset + 1] as? String,
                    thumbUri = raw[offset + 2] as? String,
                    width = (raw[offset + 3] as? Number)?.toInt() ?: 0,
                    height = (raw[offset + 4] as? Number)?.toInt() ?: 0,
                    mimeType = raw[offset + 5] as? String ?: "image/jpeg",
                    caption = raw[offset + 6] as? String,
                    seedColor = (raw[offset + 7] as? Number)?.toLong() ?: 0xFF2A2D36L,
                    isVideo = raw[offset + 8] as? Boolean ?: false,
                ),
                senderName = raw[offset + 9] as? String ?: "",
                timeLabel = raw[offset + 10] as? String ?: "",
            )
        }
    },
)
