package com.transfer.flash.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.FlashPopupMenuTokens
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashHaptics
import kotlin.math.roundToInt

/**
 * Optional anchor [FocusRequester] propagated from anchor buttons so Escape/Back/cancel closes
 * restore focus cleanly without altering public menu composable signatures.
 */
internal val LocalFlashPopupAnchorFocusRequester = compositionLocalOf<FocusRequester?> { null }

private const val REDUCED_FADE_MS: Int = 80
private const val SHADOW_OUTER_ALPHA: Float = 0.04f
private const val SHADOW_INNER_ALPHA: Float = 0.07f

private class MenuAnimationTracking(
    var isOpening: Boolean = false,
    var closeStartProgress: Float = 1f,
    var closeStartClipFraction: Float = 1f,
    var reopenStartProgress: Float = 0f,
    var reopenFromAlpha: Float? = null,
    var dismissedByAction: Boolean = false,
)

internal class MenuSlotEntry(
    val focusRequester: FocusRequester = FocusRequester(),
    var enabled: Boolean = true,
    var onClick: () -> Unit = {},
)

private class FlashPopupPositionProvider(
    private val edgeMarginPx: Int,
    private val anchorGapPx: Int,
    private val rowStartInsetPx: Int?,
    private val shownAboveState: MutableState<Boolean>,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val placement = FlashPopupMenuMath.place(
            anchorBounds = anchorBounds,
            popupSize = popupContentSize,
            windowSize = windowSize,
            edgeMarginPx = edgeMarginPx,
            anchorGapPx = anchorGapPx,
            rowStartInsetPx = rowStartInsetPx,
            layoutDirection = layoutDirection,
        )
        if (shownAboveState.value != placement.shownAbove) {
            shownAboveState.value = placement.shownAbove
        }
        return IntOffset(placement.x, placement.y)
    }
}

/**
 * Scope for rendering items and group separators inside [FlashPopupMenu].
 */
@Stable
public class FlashPopupMenuScope internal constructor(
    private val progressProvider: () -> Float,
    private val shownAboveProvider: () -> Boolean,
    private val fadeOnlyProvider: () -> Boolean,
    private val enterOffsetYPx: Float,
    private val onWillExecuteAction: () -> Unit,
    private val slotEntries: ArrayList<MenuSlotEntry>,
    private val focusedIndexState: MutableIntState,
) {
    private fun ensureSlot(index: Int): MenuSlotEntry {
        while (slotEntries.size <= index) {
            slotEntries.add(MenuSlotEntry())
        }
        return slotEntries[index]
    }

    /**
     * Renders a single menu action row matching `UI-079` touch target, stagger, hover, and press tokens.
     */
    @Composable
    public fun Item(
        label: String,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        icon: FlashIconSpec? = null,
        isDestructive: Boolean = false,
        enabled: Boolean = true,
        index: Int = 0,
        itemCount: Int = 1,
        supportingText: String? = null,
    ) {
        val colors = FlashTheme.colors
        val itemState = remember { FlashPopupMenuMath.ItemState() }
        val interactionSource = remember { MutableInteractionSource() }
        val isPressed by interactionSource.collectIsPressedAsState()
        val isHovered by interactionSource.collectIsHoveredAsState()
        val isFocused by interactionSource.collectIsFocusedAsState()

        val latestOnClick by rememberUpdatedState(onClick)
        val slot = ensureSlot(index)
        slot.enabled = enabled
        slot.onClick = {
            if (slot.enabled) {
                onWillExecuteAction()
                latestOnClick()
            }
        }

        val selectorInsetPx = with(LocalDensity.current) { 4.dp.toPx() }
        val selectorRadiusPx = with(LocalDensity.current) { FlashPopupMenuTokens.itemSelectorCornerRadius.toPx() }
        val pressedColor = colors.backgroundSurfaceStrong
        val hoverOrFocusColor = colors.backgroundSurfaceSubtle
        val textColor = when {
            !enabled -> colors.textTertiary
            isDestructive -> colors.textError
            else -> colors.textPrimary
        }
        val iconColor = when {
            !enabled -> colors.textTertiary
            isDestructive -> colors.textError
            else -> colors.textSecondary
        }

        Row(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = FlashPopupMenuTokens.itemHeight)
                .focusRequester(slot.focusRequester)
                .onFocusChanged { state ->
                    if (state.isFocused) {
                        focusedIndexState.intValue = index
                    } else if (focusedIndexState.intValue == index) {
                        focusedIndexState.intValue = -1
                    }
                }
                .graphicsLayer {
                    FlashPopupMenuMath.fillItem(
                        progress = progressProvider(),
                        index = index,
                        itemCount = itemCount,
                        shownAbove = shownAboveProvider(),
                        reduceMotion = fadeOnlyProvider(),
                        enterOffsetYPx = enterOffsetYPx,
                        enabled = enabled,
                        out = itemState,
                    )
                    alpha = itemState.alpha
                    translationY = itemState.translationYPx
                    val pressScale = if (isPressed && enabled && !fadeOnlyProvider()) FlashPopupMenuTokens.itemPressedScale else 1f
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .drawBehind {
                    val fillColor = when {
                        !enabled -> Color.Transparent
                        isPressed -> pressedColor
                        isHovered || isFocused -> hoverOrFocusColor
                        else -> Color.Transparent
                    }
                    if (fillColor != Color.Transparent) {
                        drawRoundRect(
                            color = fillColor,
                            topLeft = Offset(selectorInsetPx, 1f),
                            size = Size(
                                width = (size.width - selectorInsetPx * 2f).coerceAtLeast(0f),
                                height = (size.height - 2f).coerceAtLeast(0f),
                            ),
                            cornerRadius = CornerRadius(selectorRadiusPx, selectorRadiusPx),
                        )
                    }
                }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    onClick = slot.onClick,
                )
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                }
                .padding(
                    horizontal = FlashPopupMenuTokens.itemHorizontalPadding,
                    vertical = 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier.size(FlashPopupMenuTokens.iconSize),
                    contentAlignment = Alignment.Center,
                ) {
                    FlashIcon(
                        icon = icon,
                        tint = iconColor,
                        size = FlashDimensions.iconSm,
                    )
                }
                Spacer(modifier = Modifier.width(FlashPopupMenuTokens.iconTextGap))
            }
            Column(Modifier.weight(1f)) {
                FlashText(
                    text = label,
                    style = FlashTheme.typography.bodyDefault,
                    color = textColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (supportingText != null) {
                    FlashText(
                        text = supportingText,
                        style = FlashTheme.typography.metadataDefault,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }

    /**
     * Renders the `6.dp` separator gap + subtle hairline divider matching Telegram `GapView`.
     */
    @Composable
    public fun Separator(modifier: Modifier = Modifier) {
        val dividerColor = FlashTheme.colors.borderSubtle
        val horizontalInsetPx = with(LocalDensity.current) { FlashPopupMenuTokens.itemHorizontalPadding.toPx() }
        val strokePx = with(LocalDensity.current) { FlashDimensions.borderHairline.toPx().coerceAtLeast(1f) }
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(FlashPopupMenuTokens.separatorHeight)
                .drawBehind {
                    val centerY = size.height * 0.5f
                    drawLine(
                        color = dividerColor,
                        start = Offset(horizontalInsetPx, centerY),
                        end = Offset(size.width - horizontalInsetPx, centerY),
                        strokeWidth = strokePx,
                    )
                },
        )
    }
}

/**
 * Flash-owned popup menu (`UI-079` / `M1`, ADR-389) driven by a single [Animatable] progress clock
 * read exclusively inside graphics/draw phases (zero per-frame recompositions, zero Material 3
 * `DropdownMenu` dependency).
 */
@Composable
public fun FlashPopupMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    itemCount: Int = 1,
    paneTitle: String = "Menu",
    anchorFocusRequester: FocusRequester? = null,
    content: @Composable FlashPopupMenuScope.() -> Unit,
) {
    FlashPopupMenuImpl(
        expanded, onDismiss, modifier, itemCount, paneTitle, anchorFocusRequester,
        keep = remember { mutableStateOf(expanded) }, rowStartInset = null, content = content,
    )
}

/** One trigger per menu. Offscreen and unopened rows need no animation or item state. */
@Stable
internal class FlashPopupMenuState {
    val anchor = FocusRequester()
    val keep = mutableStateOf(false)
    var expanded by mutableStateOf(false)
        private set

    fun open() { expanded = true }
    fun dismiss() { expanded = false }
}

/** Omit unavailable callbacks before assigning keyboard indices and stagger positions. */
internal class FlashPopupActions {
    class Entry(
        val label: String,
        val icon: FlashIconSpec?,
        val destructive: Boolean,
        val supportingText: String?,
        val onClick: () -> Unit,
    )

    val entries = mutableListOf<Entry>()

    fun action(
        label: String,
        icon: FlashIconSpec? = null,
        destructive: Boolean = false,
        supportingText: String? = null,
        onClick: (() -> Unit)?,
    ) {
        if (onClick != null) entries += Entry(label, icon, destructive, supportingText, onClick)
    }
}

@Composable
internal fun FlashPopupMenu(
    state: FlashPopupMenuState,
    paneTitle: String,
    rowStartInset: Dp? = null,
    actions: FlashPopupActions.() -> Unit,
) {
    if (!state.expanded && !state.keep.value) return
    val items = FlashPopupActions().apply(actions).entries
    val haptics = rememberFlashHaptics()
    FlashPopupMenuImpl(
        expanded = state.expanded,
        onDismiss = state::dismiss,
        modifier = Modifier,
        itemCount = items.size,
        paneTitle = paneTitle,
        anchorFocusRequester = state.anchor,
        keep = state.keep,
        rowStartInset = rowStartInset,
    ) {
        items.forEachIndexed { index, item ->
            if (item.destructive && index > 0 && !items[index - 1].destructive) Separator()
            Item(
                label = item.label,
                icon = item.icon,
                supportingText = item.supportingText,
                isDestructive = item.destructive,
                index = index,
                itemCount = items.size,
                onClick = {
                    // Exit frames still have clickable rows. Dispatch only the first activation.
                    if (state.expanded) {
                        haptics(FlashHaptic.Tick)
                        state.dismiss()
                        item.onClick()
                    }
                },
            )
        }
    }
}

@Composable
private fun FlashPopupMenuImpl(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
    itemCount: Int,
    paneTitle: String,
    anchorFocusRequester: FocusRequester?,
    keep: MutableState<Boolean>,
    rowStartInset: Dp?,
    content: @Composable FlashPopupMenuScope.() -> Unit,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val reduceSnap = motion.reduceMotion
    val fadeOnlyMode = reduceSnap || FlashTheme.ultraLowUi || FlashTheme.minimalChrome
    val localAnchorFocus = LocalFlashPopupAnchorFocusRequester.current
    val resolvedAnchorFocus = anchorFocusRequester ?: localAnchorFocus

    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestItemCount by rememberUpdatedState(itemCount.coerceAtLeast(1))
    val latestResolvedAnchorFocus by rememberUpdatedState(resolvedAnchorFocus)

    var keepPopup by keep
    if (expanded && !keepPopup) {
        keepPopup = true
    }

    val progress = remember { Animatable(if (expanded && reduceSnap) 1f else 0f) }
    val tracking = remember { MenuAnimationTracking() }
    val shownAboveState = remember { mutableStateOf(false) }
    val containerState = remember { FlashPopupMenuMath.ContainerState() }

    val density = LocalDensity.current
    val edgeMarginPx = with(density) { FlashPopupMenuTokens.windowEdgeMargin.roundToPx() }
    val rowStartInsetPx = with(density) { rowStartInset?.roundToPx() }
    val anchorGapPx = with(density) { FlashPopupMenuTokens.anchorOffsetY.roundToPx() }
    val enterOffsetYPx = with(density) { FlashPopupMenuTokens.itemEnterOffsetY.toPx() }
    val exitOffsetYPx = with(density) { FlashPopupMenuTokens.closeExitOffsetY.toPx() }
    val cornerRadiusPx = with(density) { FlashPopupMenuTokens.cornerRadius.toPx() }
    val borderStrokePx = with(density) { FlashDimensions.borderHairline.toPx().coerceAtLeast(1f) }
    val shadowBlurSpreadPx = with(density) { 4.dp.toPx() }
    val borderStroke = remember(borderStrokePx) { Stroke(borderStrokePx) }

    val clipPath = remember { Path() }
    val fullBoundsPath = remember { Path() }
    var cachedSize by remember { mutableStateOf(IntSize.Zero) }

    val menuFocusRequester = remember { FocusRequester() }
    val slotEntries = remember { ArrayList<MenuSlotEntry>(12) }
    val focusedIndexState = remember { mutableIntStateOf(-1) }
    val scrollState: ScrollState = rememberScrollState()

    val outerShadowColor = remember(colors.scrim) { colors.scrim.copy(alpha = SHADOW_OUTER_ALPHA) }
    val innerShadowColor = remember(colors.scrim) { colors.scrim.copy(alpha = SHADOW_INNER_ALPHA) }

    LaunchedEffect(expanded, reduceSnap, fadeOnlyMode) {
        if (expanded) {
            tracking.dismissedByAction = false
            val current = progress.value
            if (current > 0.001f && !tracking.isOpening) {
                FlashPopupMenuMath.fillContainer(
                    progress = current,
                    opening = false,
                    shownAbove = shownAboveState.value,
                    reduceMotion = fadeOnlyMode,
                    exitOffsetYPx = exitOffsetYPx,
                    out = containerState,
                    closeStartProgress = tracking.closeStartProgress,
                    closeStartClipFraction = tracking.closeStartClipFraction,
                )
                tracking.reopenStartProgress = current
                tracking.reopenFromAlpha = containerState.alpha
            } else {
                tracking.reopenStartProgress = 0f
                tracking.reopenFromAlpha = null
            }
            tracking.isOpening = true
            if (reduceSnap) {
                progress.snapTo(1f)
            } else {
                val fullDuration = if (fadeOnlyMode) {
                    REDUCED_FADE_MS
                } else {
                    FlashPopupMenuMath.openDurationMs(latestItemCount)
                }
                val remainingMs = (fullDuration * (1f - current)).roundToInt().coerceAtLeast(1)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = remainingMs,
                        easing = FlashPopupMenuTokens.decelerateEasing,
                    ),
                )
            }
        } else if (keepPopup) {
            val current = progress.value
            if (tracking.isOpening) {
                FlashPopupMenuMath.fillContainer(
                    progress = current,
                    opening = true,
                    shownAbove = shownAboveState.value,
                    reduceMotion = fadeOnlyMode,
                    exitOffsetYPx = exitOffsetYPx,
                    out = containerState,
                    closeStartProgress = tracking.closeStartProgress,
                    closeStartClipFraction = tracking.closeStartClipFraction,
                    reopenFromAlpha = tracking.reopenFromAlpha,
                    reopenStartProgress = tracking.reopenStartProgress,
                )
                tracking.closeStartProgress = current.coerceAtLeast(0.001f)
                tracking.closeStartClipFraction = containerState.clipFraction
            }
            tracking.isOpening = false
            tracking.reopenFromAlpha = null
            if (reduceSnap || current <= 0.001f) {
                progress.snapTo(0f)
            } else {
                val closeFullMs = if (fadeOnlyMode) REDUCED_FADE_MS else FlashPopupMenuTokens.closeDurationMs
                val remainingMs = (closeFullMs * current).roundToInt().coerceAtLeast(1)
                progress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = remainingMs,
                        easing = FlashPopupMenuTokens.decelerateEasing,
                    ),
                )
            }
            if (!expanded) {
                focusedIndexState.intValue = -1
                keepPopup = false
            }
        }
    }

    if (!keepPopup) return

    val positionProvider = remember(edgeMarginPx, anchorGapPx, rowStartInsetPx) {
        FlashPopupPositionProvider(
            edgeMarginPx = edgeMarginPx,
            anchorGapPx = anchorGapPx,
            rowStartInsetPx = rowStartInsetPx,
            shownAboveState = shownAboveState,
        )
    }

    val containerSize = LocalWindowInfo.current.containerSize
    val windowWidthPx = containerSize.width
    val windowHeightPx = containerSize.height
    val horizontalMarginTotalPx = with(density) { FlashPopupMenuTokens.windowHorizontalMarginTotal.roundToPx() }
    val minWidthPx = with(density) { FlashPopupMenuTokens.minWidth.roundToPx() }
    val maxWidthPx = with(density) { FlashPopupMenuTokens.maxWidth.roundToPx() }
    val maxAllowedWidthDp = with(density) {
        val resolvedWindowW = if (windowWidthPx > 0) windowWidthPx else (maxWidthPx + horizontalMarginTotalPx)
        FlashPopupMenuMath.widthPx(
            desiredContentWidthPx = maxWidthPx,
            windowWidthPx = resolvedWindowW,
            minWidthPx = minWidthPx,
            maxWidthPx = maxWidthPx,
            horizontalMarginTotalPx = horizontalMarginTotalPx,
        ).toDp()
    }
    val minAllowedWidthDp = minWidthPx.let { raw ->
        with(density) {
            val resolvedWindowW = if (windowWidthPx > 0) windowWidthPx else (maxWidthPx + horizontalMarginTotalPx)
            FlashPopupMenuMath.widthPx(
                desiredContentWidthPx = raw,
                windowWidthPx = resolvedWindowW,
                minWidthPx = raw,
                maxWidthPx = maxWidthPx,
                horizontalMarginTotalPx = horizontalMarginTotalPx,
            ).toDp()
        }
    }
    val maxPopupHeightDp = with(density) {
        if (windowHeightPx > 0) {
            (windowHeightPx - edgeMarginPx * 2).coerceAtLeast(1).toDp()
        } else {
            520.dp
        }
    }

    val scope = remember(enterOffsetYPx, density, fadeOnlyMode) {
        FlashPopupMenuScope(
            progressProvider = { progress.value },
            shownAboveProvider = { shownAboveState.value },
            fadeOnlyProvider = { fadeOnlyMode },
            enterOffsetYPx = enterOffsetYPx,
            onWillExecuteAction = { tracking.dismissedByAction = true },
            slotEntries = slotEntries,
            focusedIndexState = focusedIndexState,
        )
    }

    val cancelDismiss = {
        tracking.dismissedByAction = false
        latestResolvedAnchorFocus?.let { requester -> runCatching { requester.requestFocus() } }
        latestOnDismiss()
    }

    val drawShadow = !fadeOnlyMode

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = {
            if (!tracking.dismissedByAction) {
                latestResolvedAnchorFocus?.let { requester -> runCatching { requester.requestFocus() } }
            }
            latestOnDismiss()
        },
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        LaunchedEffect(Unit) {
            focusedIndexState.intValue = -1
            runCatching { menuFocusRequester.requestFocus() }
        }
        Box(
            modifier = modifier
                .width(IntrinsicSize.Max)
                .widthIn(min = minAllowedWidthDp, max = maxAllowedWidthDp)
                .heightIn(max = maxPopupHeightDp)
                .focusRequester(menuFocusRequester)
                .focusable()
                .semantics { this.paneTitle = paneTitle }
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val activeCount = latestItemCount.coerceAtMost(slotEntries.size)
                    when (keyEvent.key) {
                        Key.Escape, Key.Back -> {
                            cancelDismiss()
                            true
                        }
                        Key.DirectionDown -> {
                            moveMenuFocus(activeCount, focusedIndexState, slotEntries, delta = 1)
                        }
                        Key.DirectionUp -> {
                            moveMenuFocus(activeCount, focusedIndexState, slotEntries, delta = -1)
                        }
                        Key.MoveHome -> {
                            jumpMenuFocus(activeCount, focusedIndexState, slotEntries, toStart = true)
                        }
                        Key.MoveEnd -> {
                            jumpMenuFocus(activeCount, focusedIndexState, slotEntries, toStart = false)
                        }
                        Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                            val currentIdx = focusedIndexState.intValue
                            val slot = if (currentIdx in 0 until activeCount) slotEntries[currentIdx] else null
                            if (slot != null && slot.enabled) {
                                slot.onClick()
                                true
                            } else {
                                false
                            }
                        }
                        else -> false
                    }
                }
                .onSizeChanged { newSize ->
                    if (newSize != cachedSize) {
                        cachedSize = newSize
                        fullBoundsPath.rewind()
                        if (newSize.width > 0 && newSize.height > 0) {
                            fullBoundsPath.addRoundRect(
                                RoundRect(
                                    left = 0f,
                                    top = 0f,
                                    right = newSize.width.toFloat(),
                                    bottom = newSize.height.toFloat(),
                                    radiusX = cornerRadiusPx,
                                    radiusY = cornerRadiusPx,
                                ),
                            )
                        }
                    }
                }
                .graphicsLayer {
                    FlashPopupMenuMath.fillContainer(
                        progress = progress.value,
                        opening = tracking.isOpening,
                        shownAbove = shownAboveState.value,
                        reduceMotion = fadeOnlyMode,
                        exitOffsetYPx = exitOffsetYPx,
                        out = containerState,
                        closeStartProgress = tracking.closeStartProgress,
                        closeStartClipFraction = tracking.closeStartClipFraction,
                        reopenFromAlpha = tracking.reopenFromAlpha,
                        reopenStartProgress = tracking.reopenStartProgress,
                    )
                    alpha = containerState.alpha
                    translationY = containerState.translationYPx
                }
                .drawWithContent {
                    FlashPopupMenuMath.fillContainer(
                        progress = progress.value,
                        opening = tracking.isOpening,
                        shownAbove = shownAboveState.value,
                        reduceMotion = fadeOnlyMode,
                        exitOffsetYPx = exitOffsetYPx,
                        out = containerState,
                        closeStartProgress = tracking.closeStartProgress,
                        closeStartClipFraction = tracking.closeStartClipFraction,
                        reopenFromAlpha = tracking.reopenFromAlpha,
                        reopenStartProgress = tracking.reopenStartProgress,
                    )
                    val fraction = containerState.clipFraction.coerceIn(0f, 1f)
                    if (fraction <= 0.001f || size.width <= 0f || size.height <= 0f) {
                        return@drawWithContent
                    }
                    val revealHeight = size.height * fraction
                    val topY = if (shownAboveState.value) size.height - revealHeight else 0f
                    val revealCorner = CornerRadius(cornerRadiusPx, cornerRadiusPx)

                    if (drawShadow) {
                        drawRoundRect(
                            color = outerShadowColor,
                            topLeft = Offset(-shadowBlurSpreadPx * 0.5f, topY + shadowBlurSpreadPx * 0.5f),
                            size = Size(size.width + shadowBlurSpreadPx, revealHeight + shadowBlurSpreadPx),
                            cornerRadius = revealCorner,
                        )
                        drawRoundRect(
                            color = innerShadowColor,
                            topLeft = Offset(0f, topY + shadowBlurSpreadPx * 0.35f),
                            size = Size(size.width, revealHeight + shadowBlurSpreadPx * 0.5f),
                            cornerRadius = revealCorner,
                        )
                    }

                    drawRoundRect(
                        color = colors.backgroundSurface,
                        topLeft = Offset(0f, topY),
                        size = Size(size.width, revealHeight),
                        cornerRadius = revealCorner,
                    )

                    val activeClipPath = if (fraction >= 0.999f && !fullBoundsPath.isEmpty) {
                        fullBoundsPath
                    } else {
                        clipPath.rewind()
                        clipPath.addRoundRect(
                            RoundRect(
                                left = 0f,
                                top = topY,
                                right = size.width,
                                bottom = topY + revealHeight,
                                radiusX = cornerRadiusPx,
                                radiusY = cornerRadiusPx,
                            ),
                        )
                        clipPath
                    }
                    clipPath(activeClipPath) {
                        this@drawWithContent.drawContent()
                    }

                    val halfStroke = borderStrokePx * 0.5f
                    drawRoundRect(
                        color = colors.borderSubtle,
                        topLeft = Offset(halfStroke, topY + halfStroke),
                        size = Size(
                            width = (size.width - borderStrokePx).coerceAtLeast(0f),
                            height = (revealHeight - borderStrokePx).coerceAtLeast(0f),
                        ),
                        cornerRadius = revealCorner,
                        style = borderStroke,
                    )
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(vertical = FlashPopupMenuTokens.verticalPadding),
            ) {
                scope.content()
            }
        }
    }
}

private fun moveMenuFocus(
    count: Int,
    focusedIndexState: MutableIntState,
    slotEntries: List<MenuSlotEntry>,
    delta: Int,
): Boolean {
    if (count <= 0) return false
    val current = focusedIndexState.intValue
    for (step in 1..count) {
        val candidate = if (current !in 0 until count) {
            if (delta > 0) step - 1 else count - step
        } else {
            ((current + delta * step) % count + count) % count
        }
        if (slotEntries[candidate].enabled) {
            focusedIndexState.intValue = candidate
            runCatching { slotEntries[candidate].focusRequester.requestFocus() }
            return true
        }
    }
    return false
}

private fun jumpMenuFocus(
    count: Int,
    focusedIndexState: MutableIntState,
    slotEntries: List<MenuSlotEntry>,
    toStart: Boolean,
): Boolean {
    if (count <= 0) return false
    val range = if (toStart) (0 until count) else (count - 1 downTo 0)
    for (index in range) {
        if (slotEntries[index].enabled) {
            focusedIndexState.intValue = index
            runCatching { slotEntries[index].focusRequester.requestFocus() }
            return true
        }
    }
    return false
}
