package com.transfer.flash.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import com.transfer.flash.ui.adaptive.FlashAdaptiveMath
import com.transfer.flash.ui.icons.FlashIcon
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch

/**
 * Task 7c: the chat-list folder filter bar — All, Unread, Direct, Groups, then the user's folders.
 *
 * Sits as the first row of the chat list, above the archived-chats entry. Chips reuse the search
 * scope chip's visual recipe (accent tint when selected, hairline border otherwise) but are
 * **radio buttons**: exactly one filter is active at a time, so the semantics say so.
 *
 * Each chip appends its unread count when it has one ("Unread · 3") and its spoken label names both
 * the filter and the count. The last chip opens the folder sheet; it is absent when the host has no
 * way to store a change, so it can never be a dead button.
 *
 * TGFIX-CHAT motion (`docs/ui/chat-list.md` "Folder motion"): the selected tint is one indicator
 * that slides between chips and stretches on the way — the leading edge runs on a stiffer spring
 * than the trailing one. Its edges are read only in the draw phase, so a slide never recomposes the
 * chips. Counts roll vertically when they change. Reduced motion and the ultra-low tier keep the
 * static per-chip tint and snap the counts.
 *
 * [items] must be the **whole** chat list, not the filtered one: every chip counts its own subset.
 */
@Composable
public fun FlashChatFolderBar(
    items: List<FlashChatListItemUi>,
    folders: List<FlashChatFolder>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onManage: (() -> Unit)?,
    modifier: Modifier = Modifier,
    selectedFocus: (() -> Boolean)? = null,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val animated = !motion.reduceMotion && !FlashTheme.ultraLowUi
    val tabFolders = remember(folders) {
        folders.filter { it.kind == FlashChatFolderKind.Custom && it.showInTabBar }
    }
    val selectedIndex = FlashChatFolderMath.tabIndex(folders, selectedId)
    // Chip edges in the Row's coordinate space, by tab index. Written on placement, read in draw.
    val chipEdges = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val indicatorLeft = remember { Animatable(Float.NaN) }
    val indicatorRight = remember { Animatable(Float.NaN) }
    if (animated) {
        LaunchedEffect(selectedIndex) {
            val target = snapshotFlow { chipEdges[selectedIndex] }.filterNotNull().first()
            if (indicatorLeft.value.isNaN() || indicatorRight.value.isNaN()) {
                indicatorLeft.snapTo(target.first)
                indicatorRight.snapTo(target.second)
                return@LaunchedEffect
            }
            val towardEnd = target.first > indicatorLeft.value
            val (leftStiffness, rightStiffness) = FlashFolderIndicatorMath.stiffnesses(towardEnd)
            coroutineScope {
                launch {
                    indicatorLeft.animateTo(
                        target.first,
                        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = leftStiffness),
                    )
                }
                launch {
                    indicatorRight.animateTo(
                        target.second,
                        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = rightStiffness),
                    )
                }
            }
        }
        // A chip that moves at rest (a renamed folder, a count that widens a chip) re-seats the
        // indicator without animating.
        LaunchedEffect(selectedIndex) {
            snapshotFlow { chipEdges[selectedIndex] }.filterNotNull().collect { edges ->
                if (!indicatorLeft.isRunning && !indicatorRight.isRunning) {
                    indicatorLeft.snapTo(edges.first)
                    indicatorRight.snapTo(edges.second)
                }
            }
        }
    }
    val indicatorColor = colors.accentPrimary.copy(alpha = 0.18f)
    val indicatorBorder = colors.accentPrimary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = FlashSpacing.space12)
            .then(
                if (animated) {
                    Modifier.drawBehind {
                        val left = indicatorLeft.value
                        val right = indicatorRight.value
                        if (!left.isNaN() && !right.isNaN() && right > left) {
                            // The row is as tall as the 48 dp touch targets; the visible chip is
                            // the 32 dp pill centred in it, so the indicator is drawn the same.
                            val pillHeight = FOLDER_CHIP_HEIGHT.toPx().coerceAtMost(size.height)
                            val radius = CornerRadius(FlashShapes.radius8.toPx())
                            val topLeft = Offset(left, (size.height - pillHeight) / 2f)
                            val pill = Size(right - left, pillHeight)
                            drawRoundRect(color = indicatorColor, topLeft = topLeft, size = pill, cornerRadius = radius)
                            drawRoundRect(
                                color = indicatorBorder,
                                topLeft = topLeft,
                                size = pill,
                                cornerRadius = radius,
                                style = Stroke(width = FlashDimensions.borderHairline.toPx()),
                            )
                        }
                    }
                } else {
                    Modifier
                },
            ),
        horizontalArrangement = Arrangement.spacedBy(FOLDER_CHIP_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlashChatFolderMath.builtInFolders.forEachIndexed { index, folder ->
            FlashChatFolderChip(
                folder = folder,
                unreadCount = FlashChatFolderMath.unreadCount(items, folder),
                selected = when (folder.kind) {
                    FlashChatFolderKind.All -> selectedId == null || selectedId == FlashChatFolderMath.ALL_ID
                    else -> selectedId == folder.id
                },
                onClick = {
                    onSelect(if (folder.kind == FlashChatFolderKind.All) null else folder.id)
                },
                selectedFocus = selectedFocus,
                indicatorDrawn = animated,
                modifier = Modifier.reportChipEdges(index, chipEdges),
            )
        }
        tabFolders.forEachIndexed { offset, folder ->
            FlashChatFolderChip(
                folder = folder,
                unreadCount = FlashChatFolderMath.unreadCount(items, folder),
                selected = selectedId == folder.id,
                onClick = { onSelect(folder.id) },
                selectedFocus = selectedFocus,
                indicatorDrawn = animated,
                modifier = Modifier.reportChipEdges(FlashChatFolderMath.BUILT_IN_COUNT + offset, chipEdges),
            )
        }
        if (onManage != null) {
            FlashChatFolderManageChip(onClick = onManage)
        }
    }
}

/** Records a chip's horizontal edges; writes only when they actually move. */
private fun Modifier.reportChipEdges(
    index: Int,
    edges: MutableMap<Int, Pair<Float, Float>>,
): Modifier = onPlaced { coordinates ->
    val left = coordinates.positionInParent().x
    val next = left to (left + coordinates.size.width)
    if (edges[index] != next) edges[index] = next
}

/**
 * Compact folder bar (2026-12-06): the visible chip is 32 dp inside a 48 dp touch target, and the
 * bar has no vertical padding of its own, so it is 48 dp tall instead of 64 dp and shorter across.
 */
private val FOLDER_CHIP_HEIGHT = 32.dp
private val FOLDER_CHIP_PADDING = 10.dp
private val FOLDER_CHIP_GAP = 6.dp

/** TGFIX-CHAT: the pure rules behind the sliding folder indicator, so the "stretch" is testable. */
public object FlashFolderIndicatorMath {
    /** Spring stiffness of the edge that leads the move. */
    public const val LEADING_STIFFNESS: Float = Spring.StiffnessMedium

    /** Spring stiffness of the edge that trails; softer, so the pill stretches then settles. */
    public const val TRAILING_STIFFNESS: Float = Spring.StiffnessMediumLow

    /** `(left edge, right edge)` stiffness for a move toward the end (true) or the start (false). */
    public fun stiffnesses(towardEnd: Boolean): Pair<Float, Float> =
        if (towardEnd) TRAILING_STIFFNESS to LEADING_STIFFNESS else LEADING_STIFFNESS to TRAILING_STIFFNESS
}

/** One filter chip: accent tint when selected, count appended to the label when there is one. */
@Composable
private fun FlashChatFolderChip(
    folder: FlashChatFolder,
    unreadCount: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selectedFocus: (() -> Boolean)? = null,
    /** True when the bar draws the sliding indicator, so the chip must not paint its own tint. */
    indicatorDrawn: Boolean = false,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val spoken = buildString {
        append(folder.name)
        append(" filter")
        if (unreadCount > 0) append(", $unreadCount unread")
        if (selected) append(", selected")
    }
    val selectedTint = selected && !indicatorDrawn
    val source = remember { MutableInteractionSource() }
    // The outer box is the 48 dp touch target; the ripple and the tint belong to the 32 dp pill.
    Box(
        modifier = modifier
            .revealFolder(selected, selectedFocus)
            .defaultMinSize(minWidth = FlashDimensions.minTouchTarget, minHeight = FlashDimensions.minTouchTarget)
            .selectable(
                selected = selected,
                interactionSource = source,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = FlashDimensions.minTouchTarget, minHeight = FOLDER_CHIP_HEIGHT)
                .clip(FlashShapes.chip)
                .indication(source, LocalIndication.current)
                .background(
                    when {
                        selectedTint -> colors.accentPrimary.copy(alpha = 0.18f)
                        selected -> Color.Transparent
                        else -> colors.backgroundSurfaceSubtle
                    },
                )
                .border(
                    width = FlashDimensions.borderHairline,
                    color = when {
                        selectedTint -> colors.accentPrimary
                        selected -> Color.Transparent
                        else -> colors.borderSubtle
                    },
                    shape = FlashShapes.chip,
                )
                .padding(horizontal = FOLDER_CHIP_PADDING),
            contentAlignment = Alignment.Center,
        ) {
            val textColor = if (selected) colors.accentPrimary else colors.textSecondary
            Row(verticalAlignment = Alignment.CenterVertically) {
                folder.icon?.let {
                    FlashIcon(
                        it.glyph, Modifier.padding(end = FlashSpacing.space4),
                        contentDescription = null, tint = textColor, size = FlashDimensions.iconSm,
                    )
                }
                FlashText(
                    text = folder.name,
                    style = FlashTheme.typography.captionDefault,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // The count rolls: up when it grows, down when it shrinks. Snaps under reduced motion.
                AnimatedContent(
                    targetState = unreadCount,
                    transitionSpec = {
                        if (motion.reduceMotion) {
                            fadeIn(snap()) togetherWith fadeOut(snap())
                        } else {
                            val up = targetState > initialState
                            (slideInVertically(motion.springSnappySpec()) { h -> if (up) h else -h } + fadeIn()) togetherWith
                                (slideOutVertically(motion.springSnappySpec()) { h -> if (up) -h else h } + fadeOut())
                        }
                    },
                    label = "folderUnread",
                ) { count ->
                    if (count > 0) {
                        FlashText(
                            text = FlashChatFolderMath.chipLabel(folder, count).removePrefix(folder.name),
                            style = FlashTheme.typography.captionDefault,
                            color = textColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * TGFIX-CHAT: during a search inside a folder the bar is hidden, so this line says where the results
 * come from and widens the search to every chat in one tap (the folder selection itself is kept).
 */
@Composable
internal fun FlashChatFolderSearchScope(
    label: String,
    onSearchAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashText(
            text = label,
            style = FlashTheme.typography.metadataDefault,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = FlashDimensions.minTouchTarget)
                .clip(FlashShapes.chip)
                .clickable(role = Role.Button, onClick = onSearchAll)
                .padding(horizontal = FlashSpacing.space12)
                .semantics { contentDescription = "Search all chats" },
            contentAlignment = Alignment.Center,
        ) {
            FlashText(
                text = "Search all",
                style = FlashTheme.typography.captionDefault,
                color = colors.accentPrimary,
                maxLines = 1,
            )
        }
    }
}

/** The "Edit" chip that opens the folder sheet. A button, not a filter, so it is not selectable. */
@Composable
private fun FlashChatFolderManageChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = FlashDimensions.minTouchTarget, minHeight = FlashDimensions.minTouchTarget)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Edit chat folders" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = FlashDimensions.minTouchTarget, minHeight = FOLDER_CHIP_HEIGHT)
                .clip(FlashShapes.chip)
                .indication(source, LocalIndication.current)
                .background(colors.backgroundSurfaceSubtle)
                .border(FlashDimensions.borderHairline, colors.borderSubtle, FlashShapes.chip)
                .padding(horizontal = FOLDER_CHIP_PADDING),
            contentAlignment = Alignment.Center,
        ) {
            FlashText(
                text = "Edit",
                style = FlashTheme.typography.captionDefault,
                color = colors.textLink,
                maxLines = 1,
            )
        }
    }
}

/**
 * Task 7c: the honest empty state of a filter that has no chats, replacing the first-run panel.
 *
 * A folder that matches nothing is not a new install, so it never offers "Find devices"; a custom
 * folder offers the only useful next step instead — choosing which chats belong in it.
 */
@Composable
internal fun FlashChatFolderEmptyState(
    folder: FlashChatFolder,
    onChooseChats: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = FlashSpacing.space24, vertical = FlashSpacing.space32),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashText(
            text = folderEmptyMessage(folder),
            style = typography.bodyEmphasis,
            color = colors.textPrimary,
        )
        FlashText(
            text = folderEmptyHint(folder),
            style = typography.metadataDefault,
            color = colors.textSecondary,
        )
        if (folder.kind == FlashChatFolderKind.Custom && onChooseChats != null) {
            Box(
                modifier = Modifier
                    .heightIn(min = FlashDimensions.minTouchTarget)
                    .clip(FlashShapes.chip)
                    .background(colors.accentFill)
                    .clickable(role = Role.Button, onClick = onChooseChats)
                    .padding(horizontal = FlashSpacing.space16)
                    .semantics { contentDescription = "Choose chats for ${folder.name}" },
                contentAlignment = Alignment.Center,
            ) {
                FlashText(
                    text = "Choose chats",
                    style = typography.bodyEmphasis,
                    color = colors.onAccentFill,
                )
            }
        }
    }
}

private fun folderEmptyMessage(folder: FlashChatFolder): String = when (folder.kind) {
    FlashChatFolderKind.All -> "No chats yet"
    FlashChatFolderKind.Unread -> "No unread chats"
    FlashChatFolderKind.Direct -> "No direct chats"
    FlashChatFolderKind.Groups -> "No group chats"
    FlashChatFolderKind.Custom -> "No chats in this folder"
}

private fun folderEmptyHint(folder: FlashChatFolder): String = when (folder.kind) {
    FlashChatFolderKind.All -> "New conversations appear here."
    FlashChatFolderKind.Unread -> "Everything here has been read."
    FlashChatFolderKind.Direct -> "Group conversations are in Groups."
    FlashChatFolderKind.Groups -> "Group conversations appear here."
    FlashChatFolderKind.Custom -> "Add the conversations you want to see here."
}

/** Same folder identities and counts as the top bar. Native selectable handles Enter and Space. */
@Composable
internal fun FlashFolderRail(
    items: List<FlashChatListItemUi>,
    folders: List<FlashChatFolder>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onManage: (() -> Unit)?,
    modifier: Modifier,
    selectedFocus: () -> Boolean,
) {
    val focus = LocalFocusManager.current
    val colors = FlashTheme.colors
    val tabs = remember(folders) {
        FlashChatFolderMath.builtInFolders + folders.filter { it.kind == FlashChatFolderKind.Custom && it.showInTabBar }
    }
    Column(
        modifier.width(FlashAdaptiveMath.NavigationRailWidthDp.dp)
            .verticalScroll(rememberScrollState())
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) false
                else when (it.key) {
                    Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                    Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
                    else -> false
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        tabs.forEach { folder ->
            val selected = folder.id == (selectedId ?: FlashChatFolderMath.ALL_ID)
            val count = remember(items, folder) { FlashChatFolderMath.unreadCount(items, folder) }
            val tint = if (selected) colors.onAccentFill else colors.textPrimary
            Column(
                Modifier.fillMaxWidth().heightIn(min = FlashDimensions.minTouchTarget)
                    .clip(FlashShapes.chip)
                    .background(if (selected) colors.accentFill else Color.Transparent)
                    .revealFolder(selected, selectedFocus)
                    .revealOnFocus()
                    .selectable(selected, role = Role.RadioButton) {
                        onSelect(folder.id.takeUnless { folder.kind == FlashChatFolderKind.All })
                    }
                    .semantics { contentDescription = "${folder.name}, $count unread" }
                    .padding(FlashSpacing.space4),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                folder.icon?.let { FlashIcon(it.glyph, contentDescription = null, tint = tint) }
                FlashText(folder.name, style = FlashTheme.typography.captionDefault, color = tint,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (count > 0) FlashText(count.toString(), style = FlashTheme.typography.captionDefault, color = tint)
            }
        }
        if (onManage != null) FlashChatFolderManageChip(onClick = onManage)
    }
}

/**
 * D5 (review 2026-12-17): the rail moves focus with the arrow keys, and a scrolling parent does not follow focus by
 * itself, so with many folders the focus ring could leave the visible part of the rail. Scroll the focused chip in.
 */
@Composable
private fun Modifier.revealOnFocus(): Modifier {
    val reveal = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    return bringIntoViewRequester(reveal).onFocusChanged { state ->
        if (state.isFocused) scope.launch { reveal.bringIntoView() }
    }
}

/** Reveal the same tab after the layout changes, even if it was the last custom folder. */
@Composable
private fun Modifier.revealFolder(selected: Boolean, restore: (() -> Boolean)?): Modifier {
    if (!selected) return this
    val reveal = remember { BringIntoViewRequester() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(reveal) {
        if (restore?.invoke() == true) focus.requestFocus()
        reveal.bringIntoView()
    }
    return bringIntoViewRequester(reveal).focusRequester(focus)
}
