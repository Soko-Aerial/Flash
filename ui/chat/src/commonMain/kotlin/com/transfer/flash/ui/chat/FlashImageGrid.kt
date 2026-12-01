package com.transfer.flash.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.shims.FlashImageDecoder
import com.transfer.flash.ui.shims.rememberFlashImageDecoder
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashMotion
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val FlashTheme.performanceMode: FlashPerformanceMode
    @Composable
    get() = when {
        ultraLowUi -> FlashPerformanceMode.ULTRA_LOW
        minimalChrome -> FlashPerformanceMode.LOW
        else -> FlashPerformanceMode.HIGH
    }

/**
 * Adaptive collage and grid presentation for single and multi-photo messages in chat (UI-017).
 */
@Composable
fun FlashImageGrid(
    images: List<FlashImageAttachmentUi>,
    modifier: Modifier = Modifier,
    isMine: Boolean = false,
    onImageClick: (index: Int, image: FlashImageAttachmentUi) -> Unit = { _, _ -> },
    onLongPress: () -> Unit = {},
    /**
     * F7: the long-pressed tile index, so an album row can open actions for the photo the user
     * actually pressed instead of always the newest one. When null, [onLongPress] is used.
     */
    onImageLongPress: ((index: Int) -> Unit)? = null,
    /**
     * T8 / TGFIX-CHAT-05: reports every tile's window bounds with its index, so the viewer can open
     * from (and dismiss to) the exact thumbnail. Every grid shape reports, not only the single tile.
     */
    onTileBounds: ((index: Int, bounds: Rect) -> Unit)? = null,
    /**
     * TGFIX-CHAT-03 (ERROR-1090): a desktop right-click on a tile, with that tile's index. Null (the
     * default) leaves secondary clicks unconsumed so a bubble's own context menu still receives them;
     * an album passes it so the menu targets the clicked photo instead of the newest one.
     */
    onImageSecondaryClick: ((index: Int) -> Unit)? = null,
) {
    if (images.isEmpty()) return

    val gutter = 2.5.dp
    val tileRadius = RoundedCornerShape(4.dp)
    val longPress: (Int) -> Unit = { index ->
        if (onImageLongPress != null) onImageLongPress.invoke(index) else onLongPress()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp)),
    ) {
        when (images.size) {
            1 -> {
                FlashSingleImageTile(
                    image = images[0],
                    tileRadius = tileRadius,
                    onClick = { onImageClick(0, images[0]) },
                    onLongPress = { longPress(0) },
                    onTileBounds = onTileBounds,
                    onSecondaryClick = onImageSecondaryClick,
                )
            }
            2 -> {
                FlashTwoImageGrid(
                    images = images,
                    gutter = gutter,
                    tileRadius = tileRadius,
                    onImageClick = onImageClick,
                    onLongPress = longPress,
                    onTileBounds = onTileBounds,
                    onSecondaryClick = onImageSecondaryClick,
                )
            }
            3 -> {
                FlashThreeImageGrid(
                    images = images,
                    gutter = gutter,
                    tileRadius = tileRadius,
                    onImageClick = onImageClick,
                    onLongPress = longPress,
                    onTileBounds = onTileBounds,
                    onSecondaryClick = onImageSecondaryClick,
                )
            }
            4 -> {
                FlashFourImageGrid(
                    images = images,
                    gutter = gutter,
                    tileRadius = tileRadius,
                    onImageClick = onImageClick,
                    onLongPress = longPress,
                    onTileBounds = onTileBounds,
                    onSecondaryClick = onImageSecondaryClick,
                )
            }
            else -> {
                FlashMultiImageGrid(
                    images = images,
                    gutter = gutter,
                    tileRadius = tileRadius,
                    onImageClick = onImageClick,
                    onLongPress = longPress,
                    onTileBounds = onTileBounds,
                    onSecondaryClick = onImageSecondaryClick,
                )
            }
        }
    }
}

/**
 * Aspect ratios already decoded, keyed by the image URI, so a tile can reserve the right shape before
 * its bitmap arrives (OPT-O24-07).
 *
 * Entries are **never invalidated**: a ratio is remembered for the life of the process, so the same
 * URI must keep pointing at the same picture. It is bounded at [MAX_ENTRIES] and evicts the oldest
 * entry, and every access is guarded like its sibling `FlashWaveformCache`, so a caller that reports a
 * ratio from a background dispatcher cannot corrupt the map.
 */
internal object FlashImageRatioCache {
    private const val MAX_ENTRIES = 256
    private val entries = LinkedHashMap<String, Float>()
    private val lock = Any()

    operator fun get(key: String): Float? = synchronized(lock) { entries[key] }

    operator fun set(key: String, ratio: Float) {
        synchronized(lock) {
            if (entries.size >= MAX_ENTRIES) {
                val oldest = entries.keys.firstOrNull()
                if (oldest != null) entries.remove(oldest)
            }
            entries[key] = ratio
        }
    }
}

@Composable
private fun FlashSingleImageTile(
    image: FlashImageAttachmentUi,
    tileRadius: RoundedCornerShape,
    onClick: () -> Unit,
    onLongPress: () -> Unit = {},
    onTileBounds: ((Int, Rect) -> Unit)? = null,
    onSecondaryClick: ((Int) -> Unit)? = null,
) {
    // Received attachments carry no pixel dimensions (the repository never opens the file), so every
    // photo used to land in a 4:3 box and ContentScale.Crop shaved the top and bottom off portrait
    // shots — the common case for phone photos. The decoded bitmap knows its own shape, so adopt it
    // as soon as the tile has one and keep 4:3 only as the pre-decode placeholder ratio.
    // OPT-O24-07: Query in-memory FlashImageRatioCache to reserve the known aspect ratio before decode
    // and avoid Cumulative Layout Shift during scroll recycling.
    val cacheKey = image.uri ?: image.thumbUri
    val cachedRatio = cacheKey?.let { FlashImageRatioCache[it] }
    var decodedRatio by remember(image.uri, image.thumbUri) { mutableStateOf(cachedRatio) }
    val ratio = remember(image.width, image.height, decodedRatio) {
        val declared = if (image.width > 0 && image.height > 0) {
            image.width.toFloat() / image.height.toFloat()
        } else {
            decodedRatio
        }
        (declared ?: (4f / 3f)).coerceIn(0.5f, 2.0f)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .heightIn(min = 140.dp, max = 300.dp),
    ) {
        FlashImageTile(
            image = image,
            shape = tileRadius,
            onClick = onClick,
            onLongPress = onLongPress,
            onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(0) } },
            tileIndex = 0,
            onTileBounds = onTileBounds,
            onIntrinsicRatio = { intrinsic ->
                decodedRatio = intrinsic
                cacheKey?.let { FlashImageRatioCache[it] = intrinsic }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun FlashTwoImageGrid(
    images: List<FlashImageAttachmentUi>,
    gutter: Dp,
    tileRadius: RoundedCornerShape,
    onImageClick: (Int, FlashImageAttachmentUi) -> Unit,
    onLongPress: (Int) -> Unit = {},
    onTileBounds: ((Int, Rect) -> Unit)? = null,
    onSecondaryClick: ((Int) -> Unit)? = null,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(gutter),
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp),
    ) {
        FlashImageTile(
            image = images[0],
            tileIndex = 0,
            onTileBounds = onTileBounds,
            shape = tileRadius,
            onClick = { onImageClick(0, images[0]) },
            onLongPress = { onLongPress(0) },
            onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(0) } },
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
        FlashImageTile(
            image = images[1],
            tileIndex = 1,
            onTileBounds = onTileBounds,
            shape = tileRadius,
            onClick = { onImageClick(1, images[1]) },
            onLongPress = { onLongPress(1) },
            onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(1) } },
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun FlashThreeImageGrid(
    images: List<FlashImageAttachmentUi>,
    gutter: Dp,
    tileRadius: RoundedCornerShape,
    onImageClick: (Int, FlashImageAttachmentUi) -> Unit,
    onLongPress: (Int) -> Unit = {},
    onTileBounds: ((Int, Rect) -> Unit)? = null,
    onSecondaryClick: ((Int) -> Unit)? = null,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(gutter),
        modifier = Modifier
            .fillMaxWidth()
            .height(230.dp),
    ) {
        FlashImageTile(
            image = images[0],
            tileIndex = 0,
            onTileBounds = onTileBounds,
            shape = tileRadius,
            onClick = { onImageClick(0, images[0]) },
            onLongPress = { onLongPress(0) },
            onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(0) } },
            modifier = Modifier
                .weight(1.2f)
                .fillMaxHeight(),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(gutter),
            modifier = Modifier
                .weight(0.8f)
                .fillMaxHeight(),
        ) {
            FlashImageTile(
                image = images[1],
                tileIndex = 1,
                onTileBounds = onTileBounds,
                shape = tileRadius,
                onClick = { onImageClick(1, images[1]) },
                onLongPress = { onLongPress(1) },
                onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(1) } },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
            FlashImageTile(
                image = images[2],
                tileIndex = 2,
                onTileBounds = onTileBounds,
                shape = tileRadius,
                onClick = { onImageClick(2, images[2]) },
                onLongPress = { onLongPress(2) },
                onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(2) } },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        }
    }
}

@Composable
private fun FlashFourImageGrid(
    images: List<FlashImageAttachmentUi>,
    gutter: Dp,
    tileRadius: RoundedCornerShape,
    onImageClick: (Int, FlashImageAttachmentUi) -> Unit,
    onLongPress: (Int) -> Unit = {},
    onTileBounds: ((Int, Rect) -> Unit)? = null,
    onSecondaryClick: ((Int) -> Unit)? = null,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(gutter),
        modifier = Modifier
            .fillMaxWidth()
            .height(250.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(gutter),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            FlashImageTile(
                image = images[0],
                tileIndex = 0,
                onTileBounds = onTileBounds,
                shape = tileRadius,
                onClick = { onImageClick(0, images[0]) },
                onLongPress = { onLongPress(0) },
                onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(0) } },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
            FlashImageTile(
                image = images[1],
                tileIndex = 1,
                onTileBounds = onTileBounds,
                shape = tileRadius,
                onClick = { onImageClick(1, images[1]) },
                onLongPress = { onLongPress(1) },
                onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(1) } },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(gutter),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            FlashImageTile(
                image = images[2],
                tileIndex = 2,
                onTileBounds = onTileBounds,
                shape = tileRadius,
                onClick = { onImageClick(2, images[2]) },
                onLongPress = { onLongPress(2) },
                onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(2) } },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
            FlashImageTile(
                image = images[3],
                tileIndex = 3,
                onTileBounds = onTileBounds,
                shape = tileRadius,
                onClick = { onImageClick(3, images[3]) },
                onLongPress = { onLongPress(3) },
                onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(3) } },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlashMultiImageGrid(
    images: List<FlashImageAttachmentUi>,
    gutter: Dp,
    tileRadius: RoundedCornerShape,
    onImageClick: (Int, FlashImageAttachmentUi) -> Unit,
    onLongPress: (Int) -> Unit = {},
    onTileBounds: ((Int, Rect) -> Unit)? = null,
    onSecondaryClick: ((Int) -> Unit)? = null,
) {
    val overflowCount = images.size - 3

    Column(
        verticalArrangement = Arrangement.spacedBy(gutter),
        modifier = Modifier
            .fillMaxWidth()
            .height(250.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(gutter),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            FlashImageTile(
                image = images[0],
                tileIndex = 0,
                onTileBounds = onTileBounds,
                shape = tileRadius,
                onClick = { onImageClick(0, images[0]) },
                onLongPress = { onLongPress(0) },
                onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(0) } },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
            FlashImageTile(
                image = images[1],
                tileIndex = 1,
                onTileBounds = onTileBounds,
                shape = tileRadius,
                onClick = { onImageClick(1, images[1]) },
                onLongPress = { onLongPress(1) },
                onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(1) } },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(gutter),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            FlashImageTile(
                image = images[2],
                tileIndex = 2,
                onTileBounds = onTileBounds,
                shape = tileRadius,
                onClick = { onImageClick(2, images[2]) },
                onLongPress = { onLongPress(2) },
                onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(2) } },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                FlashImageTile(
                    image = images[3],
                    tileIndex = 3,
                    onTileBounds = onTileBounds,
                    shape = tileRadius,
                    onClick = { onImageClick(3, images[3]) },
                    onLongPress = { onLongPress(3) },
                    onSecondaryClick = onSecondaryClick?.let { secondary -> { secondary(3) } },
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(tileRadius)
                        .background(Color(0x99000000))
                        .then(
                            // The overlay sits above tile 3, so tile 3 never sees a click here.
                            if (onSecondaryClick != null) {
                                Modifier.pointerInput(Unit) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        if (currentEvent.buttons.isSecondaryPressed) {
                                            currentEvent.changes.forEach { it.consume() }
                                            onSecondaryClick(3)
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            },
                        )
                        .combinedClickable(
                            onClick = { onImageClick(3, images[3]) },
                            onLongClick = { onLongPress(3) },
                        ),
                ) {
                    Text(
                        text = "+$overflowCount",
                        style = FlashTheme.typography.headingMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
            }
        }
    }
}

/**
 * Individual image tile rendering bitmap image or stylized gradient placeholder with tactile press.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FlashImageTile(
    image: FlashImageAttachmentUi,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(4.dp),
    onClick: () -> Unit = {},
    onLongPress: () -> Unit = {},
    /** Reports the decoded bitmap's width/height ratio so a caller can size itself to the media. */
    onIntrinsicRatio: ((Float) -> Unit)? = null,
    /** T8: this tile's index inside its grid, and where it sits in the window (for the hero). */
    tileIndex: Int = -1,
    onTileBounds: ((Int, Rect) -> Unit)? = null,
    /** TGFIX-CHAT-03: a right-click on this tile. Null leaves the click to an enclosing bubble. */
    onSecondaryClick: (() -> Unit)? = null,
) {
    val imageDecoder = rememberFlashImageDecoder()
    val currentOnSecondaryClick by rememberUpdatedState(onSecondaryClick)
    // pointerInput(Unit) never restarts, so it must read the CURRENT callbacks: in selection mode a tap
    // toggles the selection, and a stale one opened the viewer over it (RVW22 F30).
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    var isPressed by remember { mutableStateOf(false) }
    val motion = FlashTheme.motion
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = motion.springSnappySpec(),
        label = "tile_press_scale",
    )

    // Decoding lives behind FlashImageDecoder: this used to be a full-resolution BitmapFactory decode
    // wrapped in runCatching, which turned an OutOfMemoryError on a large photo into a silent
    // gradient placeholder, ignored EXIF rotation, and returned null for every video. isVideo is a
    // key because it selects the decoder (still bytes vs. a retrieved frame), not just the source.
    //
    // ERROR-033: below HIGH the tile is decoded smaller and at half the colour depth. It is a key
    // too, not a value captured behind the decoder's back, so a tier that resolves after first
    // composition re-decodes instead of leaving a stale bitmap on screen.
    val minimalChrome = FlashTheme.minimalChrome
    val ultraLowUi = FlashTheme.ultraLowUi
    val allowVideoThumbnails = FlashTheme.performanceMode.transfer.allowVideoThumbnails
    val skipVideoThumbnail = image.isVideo && !allowVideoThumbnails
    val bitmapState = produceState<ImageBitmap?>(
        null,
        image.uri,
        image.thumbUri,
        image.isVideo,
        minimalChrome,
        ultraLowUi,
        skipVideoThumbnail,
    ) {
        if (skipVideoThumbnail) {
            value = null
            return@produceState
        }
        val source = image.uri ?: image.thumbUri
        val maxLongEdge = when {
            ultraLowUi -> FlashImageDecoder.TILE_LONG_EDGE_ULTRA_LOW_PX
            minimalChrome -> FlashImageDecoder.TILE_LONG_EDGE_MINIMAL_PX
            else -> FlashImageDecoder.TILE_LONG_EDGE_PX
        }
        value = withContext(Dispatchers.IO) {
            imageDecoder.decode(
                source = source,
                isVideo = image.isVideo,
                maxLongEdge = maxLongEdge,
                lowColorDepth = minimalChrome || ultraLowUi,
                computeInSampleSize = FlashMediaViewerMath::computeInSampleSize,
            )
        }
    }

    val seed = image.seedColor
    val gradientColors = remember(seed) {
        val base = Color(seed)
        listOf(
            base,
            base.copy(alpha = 0.75f),
            base.copy(alpha = 0.90f),
        )
    }

    val bitmap = bitmapState.value
    // TGFIX-CHAT polish: a decode that lands after the tile has been on screen cross-fades over the
    // placeholder; a cache hit (the first frame or two) snaps so scrolling never shimmers. Alpha is
    // read in the draw phase only (graphicsLayer lambda), so the fade recomposes nothing per frame.
    val composedAt = remember(image.uri, image.thumbUri) { kotlin.time.TimeSource.Monotonic.markNow() }
    val reveal = remember(image.uri, image.thumbUri) { androidx.compose.animation.core.Animatable(1f) }
    val revealReduceMotion = motion.reduceMotion
    LaunchedEffect(bitmap != null) {
        if (bitmap == null) return@LaunchedEffect
        if (FlashImageRevealMath.shouldCrossFade(
                elapsedMs = composedAt.elapsedNow().inWholeMilliseconds,
                reduceMotion = revealReduceMotion,
                ultraLowUi = ultraLowUi,
            )
        ) {
            reveal.snapTo(0f)
            reveal.animateTo(1f, androidx.compose.animation.core.tween(FlashImageRevealMath.FADE_MS))
        } else {
            reveal.snapTo(1f)
        }
    }
    LaunchedEffect(bitmap) {
        val decoded = bitmap ?: return@LaunchedEffect
        if (decoded.height > 0) {
            onIntrinsicRatio?.invoke(decoded.width.toFloat() / decoded.height.toFloat())
        }
    }

    val tileModifier = if (ultraLowUi) {
        modifier
    } else {
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
    }

    Box(
        modifier = tileModifier
            .then(
                if (tileIndex >= 0 && onTileBounds != null) {
                    Modifier.onGloballyPositioned { coordinates ->
                        onTileBounds.invoke(tileIndex, coordinates.boundsInWindow())
                    }
                } else {
                    Modifier
                },
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    // Leave secondary (right-click) and tertiary clicks unconsumed so Desktop
                    // bubble context menus receive them cleanly.
                    if (currentEvent.buttons.isSecondaryPressed || currentEvent.buttons.isTertiaryPressed) {
                        // TGFIX-CHAT-03: an album asks for the clicked tile; it consumes the press
                        // so the album surface's own handler (which only knows the newest photo)
                        // sees a consumed event and stands down.
                        val secondary = currentOnSecondaryClick
                        if (secondary != null && currentEvent.buttons.isSecondaryPressed) {
                            currentEvent.changes.forEach { it.consume() }
                            secondary()
                        }
                        return@awaitEachGesture
                    }
                    isPressed = true
                    var longPressed = false
                    val upOrCancel = try {
                        withTimeout(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation()
                        }
                    } catch (_: PointerEventTimeoutCancellationException) {
                        longPressed = true
                        isPressed = false
                        currentOnLongPress()
                        waitForUpOrCancellation()
                        null
                    }
                    isPressed = false
                    if (!longPressed && upOrCancel != null) {
                        upOrCancel.consume()
                        currentOnClick()
                    }
                }
            }
            // detectTapGestures is invisible to accessibility services: the tile had a described
            // Image inside but no activatable node, so TalkBack could read a photo and never open
            // it. Merging pulls that description up as this button's label.
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label = if (image.isVideo) "Play video" else "Open image") {
                    onClick()
                    true
                }
                onLongClick(label = "Message actions") {
                    onLongPress()
                    true
                }
            },
    ) {
        if (bitmap != null) {
            if (reveal.isRunning) {
                // Placeholder under the fading photo: a real cross-fade, not a fade from the bubble.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(gradientColors)),
                )
            }
            Image(
                bitmap = bitmap,
                contentDescription = image.caption ?: "Image attachment",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    // No layer on the ultra-low tier, which never fades.
                    .then(if (ultraLowUi) Modifier else Modifier.graphicsLayer { alpha = reveal.value }),
            )
        } else {
            // Stylized generative gradient photo placeholder or direct vector video icon placeholder
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (ultraLowUi) {
                            Modifier.background(Color(0xFF262626))
                        } else {
                            Modifier.background(Brush.linearGradient(gradientColors))
                        }
                    ),
            ) {
                FlashIcon(
                    icon = if (image.isVideo) FlashIcons.Play else FlashIcons.Gallery,
                    tint = Color.White.copy(alpha = if (ultraLowUi) 0.9f else 0.5f),
                    size = FlashDimensions.iconLg,
                )
            }
        }

        // B4: video attachments overlay a centered play affordance on top of the thumbnail so a
        // tap clearly means "play". Images render bare.
        if (image.isVideo && bitmap != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0x99000000)),
                ) {
                    FlashIcon(
                        icon = FlashIcons.Play,
                        tint = Color.White,
                        size = FlashDimensions.iconMd,
                    )
                }
            }
        }
    }
}

/**
 * Floating frosted timestamp pill for media-only borderless bubbles.
 */
@Composable
fun FlashFloatingTimestampPill(
    timeLabel: String,
    modifier: Modifier = Modifier,
    deliveryStatus: FlashMessageStatus? = null,
    isMine: Boolean = false,
) {
    SurfacePill(
        modifier = modifier.padding(FlashSpacing.space4),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(
                text = timeLabel,
                style = FlashTheme.typography.metadataDefault.copy(fontSize = 11.sp),
                color = Color.White.copy(alpha = 0.9f),
            )
            if (isMine && deliveryStatus != null) {
                FlashDeliveryStatusIcon(
                    status = deliveryStatus,
                    size = 14.dp,
                )
            }
        }
    }
}

@Composable
private fun SurfacePill(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x73000000)),
    ) {
        content()
    }
}

/**
 * TGFIX-CHAT polish: when a decoded tile cross-fades in. Only a decode that arrives after the tile
 * has visibly sat on its placeholder fades; a cache hit snaps, and reduce-motion or the ultra-low
 * tier never fades.
 */
internal object FlashImageRevealMath {
    const val FADE_MS: Int = 160
    const val CACHE_HIT_WINDOW_MS: Long = 80L

    fun shouldCrossFade(elapsedMs: Long, reduceMotion: Boolean, ultraLowUi: Boolean): Boolean =
        !reduceMotion && !ultraLowUi && elapsedMs >= CACHE_HIT_WINDOW_MS
}
