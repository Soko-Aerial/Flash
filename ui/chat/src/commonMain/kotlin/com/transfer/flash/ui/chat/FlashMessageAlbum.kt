package com.transfer.flash.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashReaction
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashHaptics

/**
 * Task 7d (part two): one row of an album — consecutive same-sender photos rendered as a single
 * mosaic bubble with one timestamp and one reaction dock.
 *
 * Deliberately a sibling of `FlashMessageBubble` rather than a branch inside it: the bubble's surface
 * is the hottest composable in the conversation and is pinned by source-scan regression tests, and an
 * album has no body text, no reply quote, no attachments and no delivery badge — every branch the
 * bubble carries would be dead here.
 *
 * Row-level actions (swipe-to-reply, adding a new reaction, the overflow details) target
 * [FlashMessageRow.representative], the newest photo. Tile-level actions target the tile: a tap opens
 * *that* photo, and a long-press or a desktop right-click opens actions for *that* photo
 * (TGFIX-CHAT-03). A tap on a merged reaction chip edits every member carrying your reaction, so the
 * chip ends in the state it shows ([FlashAlbumReactionMath], TGFIX-CHAT-02).
 */
@Composable
public fun FlashMessageAlbumRow(
    row: FlashMessageRow,
    selectionActive: Boolean,
    selected: Boolean,
    onImageClick: (List<FlashMessageUi>, Int) -> Unit,
    onLongPress: (FlashMessageUi) -> Unit,
    onToggleReaction: (messageId: String, emoji: String) -> Unit,
    onOpenReactionDetails: (FlashMessageUi, FlashReaction?) -> Unit,
    modifier: Modifier = Modifier,
    /** Direct chats keep timestamps in-bubble and never show a sender header (UI-005). */
    suppressSenderHeader: Boolean = false,
    /** Task 7b: the optional per-conversation accent, already resolved for the active theme. */
    senderAccent: Color? = null,
    /**
     * Selection mode: a tap anywhere on the mosaic toggles **all** member photos together, so an album
     * is one selectable thing to the reader. Null (the default) leaves the album unselectable.
     */
    onToggleSelectionForAlbum: ((List<String>) -> Unit)? = null,
    /** F7: the search/jump highlight, rendered with the same tint and border as a normal bubble. */
    isHighlighted: Boolean = false,
    /** F7: this row's viewport position, so the outgoing wash matches a normal bubble's. */
    viewportAnchor: FlashViewportAnchor? = null,
    /** F7: this row's lazy-list index for [viewportAnchor]. -1 means "no index". */
    layoutIndex: Int = -1,
    /** T8: reports a tile's window bounds when tapped, so the viewer opens from the thumbnail. */
    onTileBounds: ((Int, Rect) -> Unit)? = null,
    /**
     * TGFIX-CHAT: swipe-to-reply on the whole album, replying to the newest photo exactly as a
     * normal bubble does. Null (the default) leaves the album without the gesture.
     */
    onReplySwipe: ((FlashMessageUi) -> Unit)? = null,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val haptics = rememberFlashHaptics()
    val alignment = if (row.isMine) Alignment.End else Alignment.Start

    // The row is rebuilt when its members change; the tiles keep the CURRENT list, never the one
    // captured when this row's lambdas were first composed.
    val currentMessages by rememberUpdatedState(row.messages)
    val currentRepresentative by rememberUpdatedState(row.representative)
    val memberIds = row.messages.map { it.id }
    // F7: reactions from every member are merged into the one dock. Showing only the newest photo's
    // reactions silently hid an earlier photo's — and reacting to a merged emoji must edit the photo
    // that actually carries it, not the representative.
    //
    // TGFIX-CHAT-02 (ERROR-1089): the count is people, not reactions (the same reactor on two photos
    // is one), and a tap edits every member carrying your reaction, or adds it to the newest photo.
    val mergedReactions: List<FlashReaction> = androidx.compose.runtime.remember(row.messages) {
        FlashAlbumReactionMath.merge(row.messages)
    }
    val toggleMergedReaction: (String) -> Unit = { emoji ->
        for (targetId in FlashAlbumReactionMath.toggleTargets(currentMessages, emoji)) {
            onToggleReaction(targetId, emoji)
        }
    }
    val detailsOwner: (String?) -> FlashMessageUi = { emoji ->
        FlashAlbumReactionMath.detailsOwner(currentMessages, emoji) ?: currentRepresentative
    }
    // Safe-call form so nothing below depends on a smart cast across a lambda boundary.
    val toggleMembers: () -> Unit = { onToggleSelectionForAlbum?.invoke(memberIds) }

    val imageClick: (Int, FlashImageAttachmentUi) -> Unit = { index, _ ->
        if (selectionActive && onToggleSelectionForAlbum != null) {
            toggleMembers()
        } else {
            onImageClick(currentMessages, index)
        }
    }
    val imageLongPress: (Int) -> Unit = { index ->
        haptics(FlashHaptic.Confirm)
        // F7: the photo that was actually pressed, not always the newest member.
        onLongPress(currentMessages.getOrNull(index) ?: currentRepresentative)
    }
    // TGFIX-CHAT-03 (ERROR-1090): a desktop right-click on a tile names that tile's photo. The tile
    // consumes the press, so the surface handler below (newest photo) only runs for a right-click on
    // the bubble chrome around the mosaic.
    val imageSecondaryClick: ((Int) -> Unit)? = if (isDesktopChatPlatform && !selectionActive) {
        { index -> imageLongPress(index) }
    } else {
        null
    }

    val background = if (row.isMine) colors.chatBgOutgoing else colors.chatBgIncoming
    // Same highlight language as FlashMessageBubble: 0.24f for a jump/search highlight, 0.12f for a
    // selection, composited over the base fill so an incoming album keeps its bubble colour.
    val selectionTint = when {
        isHighlighted -> colors.accentPrimary.copy(alpha = 0.24f)
        selected -> colors.accentPrimary.copy(alpha = 0.12f)
        else -> null
    }
    val surfaceBackground = selectionTint?.compositeOver(background) ?: background
    val shape = FlashShapes.bubbleGrouped
    val isDark = FlashTheme.isDark
    val gradientEnabled = FlashBubbleGradientMath.enabled(
        isMine = row.isMine,
        minimalChrome = FlashTheme.minimalChrome,
        ultraLowUi = FlashTheme.ultraLowUi,
    )
    val surfaceModifier = if (gradientEnabled) {
        Modifier
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                onDrawBehind {
                    val fraction = viewportAnchor?.centreFraction(layoutIndex) ?: 0.5f
                    drawOutline(
                        outline = outline,
                        brush = Brush.verticalGradient(
                            FlashBubbleGradientMath.stops(colors, isDark, fraction),
                        ),
                    )
                }
            }
            .then(
                if (selectionTint != null) {
                    Modifier.background(selectionTint, shape)
                } else {
                    Modifier
                },
            )
    } else {
        Modifier.background(surfaceBackground, shape)
    }
    // Same group-delivery shorthand the bubble uses; null for a direct chat or a received message.
    val deliveryLabel = if (row.isMine) {
        groupDeliveryLabel(row.representative.deliveredTo, row.representative.deliveredTotal)
    } else {
        null
    }
    val borderModifier = when {
        isHighlighted || selected -> Modifier.border(1.5.dp, colors.accentPrimary, shape)
        !row.isMine -> Modifier.border(
            FlashDimensions.borderHairline,
            colors.chatBorderIncoming,
            shape,
        )
        else -> Modifier
    }
    val selectionModifier = if (selectionActive && onToggleSelectionForAlbum != null) {
        Modifier.clickable(
            onClickLabel = "Select photos",
            role = Role.Button,
        ) { toggleMembers() }
    } else {
        Modifier
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = alignment,
    ) {
        if (!suppressSenderHeader && row.showsSenderHeader && !row.isMine) {
            // The first member, not the representative: only the first message of a run carries the
            // header. Reusing the bubble's header keeps the avatar and spacing identical.
            FlashMessageSenderHeader(
                message = row.messages.first(),
                accent = senderAccent,
            )
        }

        val replySwipe = onReplySwipe
        FlashSwipeToReplyContainer(
            onReply = { replySwipe?.invoke(currentRepresentative) },
            enabled = replySwipe != null && !selectionActive,
            isMine = row.isMine,
        ) {
        Box(
            modifier = Modifier
                .albumBubbleWidthCap()
                .then(surfaceModifier)
                .then(borderModifier)
                .then(
                    if (isDesktopChatPlatform) {
                        Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    if (event.type == PointerEventType.Press &&
                                        event.buttons.isSecondaryPressed &&
                                        event.changes.none { it.isConsumed }
                                    ) {
                                        event.changes.forEach { it.consume() }
                                        haptics(FlashHaptic.Confirm)
                                        onLongPress(currentRepresentative)
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .then(selectionModifier)
                .semantics {
                    contentDescription = albumRowContentDescription(row)
                    if (selected || isHighlighted) stateDescription = "Selected"
                },
        ) {
            Column(
                modifier = Modifier.padding(
                    start = FlashSpacing.space4,
                    end = FlashSpacing.space4,
                    top = FlashSpacing.space4,
                    bottom = FlashSpacing.space2,
                ),
            ) {
                FlashImageGrid(
                    images = row.images,
                    isMine = row.isMine,
                    onImageClick = imageClick,
                    onLongPress = { imageLongPress(row.images.lastIndex) },
                    onImageLongPress = imageLongPress,
                    onTileBounds = onTileBounds,
                    onImageSecondaryClick = imageSecondaryClick,
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(top = FlashSpacing.space2, end = FlashSpacing.space4),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (deliveryLabel != null) {
                        FlashText(
                            text = deliveryLabel,
                            style = typography.metadataEmphasis,
                            color = if (row.isMine) colors.chatTextTimestampOutgoing else colors.chatTextTimestamp,
                            modifier = Modifier
                                .padding(end = FlashSpacing.space4)
                                .clearAndSetSemantics {
                                    contentDescription = groupDeliveryAccessibilityText(
                                        row.representative.deliveredTo,
                                        row.representative.deliveredTotal,
                                    ).orEmpty()
                                },
                        )
                    }
                    if (row.isMine) {
                        // F7: an outgoing album carries the same delivery state as a normal bubble.
                        // TGFIX-CHAT-07: the least-advanced member, so a pending photo keeps the clock.
                        FlashDeliveryStatusIcon(
                            status = FlashAlbumMath.albumDeliveryStatus(row)
                                ?: com.transfer.flash.core.messaging.model.FlashMessageStatus.Read,
                            onRetry = null,
                        )
                        Spacer(modifier = Modifier.width(FlashSpacing.space4))
                    }
                    FlashText(
                        text = row.representative.timeLabel,
                        style = typography.numericDefault.copy(
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                        ),
                        color = if (row.isMine) colors.chatTextTimestampOutgoing else colors.chatTextTimestamp,
                        maxLines = 1,
                    )
                    if (selected) {
                        Spacer(modifier = Modifier.width(FlashSpacing.space4))
                        Box(
                            modifier = Modifier
                                .size(FlashSpacing.space8)
                                .clip(CircleShape)
                                .background(colors.accentPrimary),
                        )
                    }
                }
            }
        }
        }

        // One reaction dock for the whole album, merged across its members (F7).
        if (mergedReactions.isNotEmpty()) {
            FlashReactionsDock(
                reactions = mergedReactions,
                outgoing = row.isMine,
                onToggleReaction = toggleMergedReaction,
                onLongClickReaction = { reaction -> onOpenReactionDetails(detailsOwner(reaction.emoji), reaction) },
                onOverflowClick = { onOpenReactionDetails(currentRepresentative, null) },
                modifier = Modifier.padding(top = FlashSpacing.space4),
            )
        }
    }
}

/**
 * Task 7d (part two): the same width ceiling `FlashMessageBubble` applies, kept local here so the
 * bubble's surface file stays untouched. A third caller should promote one of them to `internal`
 * and delete the other.
 */
private fun Modifier.albumBubbleWidthCap(): Modifier = layout { measurable, constraints ->
    val maxCapPx = with(density) { FlashDimensions.bubbleMaxWidth.roundToPx() }
    val ceiling = if (constraints.hasBoundedWidth) {
        minOf((constraints.maxWidth * FlashDimensions.bubbleMaxWidthFraction).toInt(), maxCapPx)
    } else {
        maxCapPx
    }
    val placeable = measurable.measure(
        constraints.copy(minWidth = 0, maxWidth = ceiling.coerceAtLeast(0)),
    )
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** "3 photos from Alice at 12:04" — what the merged surface announces instead of three bare images. */
internal fun albumRowContentDescription(row: FlashMessageRow): String {
    val count = row.messages.size
    val noun = if (count == 1) "photo" else "photos"
    return "$count $noun from ${row.representative.senderName} at ${row.representative.timeLabel}"
}
