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
import androidx.compose.ui.graphics.Color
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
 * **Every interactive callback targets [FlashMessageRow.representative]** (the newest photo), never an
 * arbitrary member: a reaction and its details sheet must name a message that really carries it, so
 * attribution stays truthful. Tapping a tile still opens *that* photo (the index within the row is
 * passed through to the media viewer).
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
    // Safe-call form so nothing below depends on a smart cast across a lambda boundary.
    val toggleMembers: () -> Unit = { onToggleSelectionForAlbum?.invoke(memberIds) }

    val imageClick: (Int, FlashImageAttachmentUi) -> Unit = { index, _ ->
        if (selectionActive && onToggleSelectionForAlbum != null) {
            toggleMembers()
        } else {
            onImageClick(currentMessages, index)
        }
    }
    val imageLongPress: () -> Unit = {
        haptics(FlashHaptic.Confirm)
        onLongPress(currentRepresentative)
    }

    val background = if (row.isMine) colors.chatBgOutgoing else colors.chatBgIncoming
    // Same group-delivery shorthand the bubble uses; null for a direct chat or a received message.
    val deliveryLabel = if (row.isMine) {
        groupDeliveryLabel(row.representative.deliveredTo, row.representative.deliveredTotal)
    } else {
        null
    }
    val borderModifier = when {
        selected -> Modifier.border(1.5.dp, colors.accentPrimary, FlashShapes.bubbleGrouped)
        !row.isMine -> Modifier.border(
            FlashDimensions.borderHairline,
            colors.chatBorderIncoming,
            FlashShapes.bubbleGrouped,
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

        Box(
            modifier = Modifier
                .albumBubbleWidthCap()
                .background(background, FlashShapes.bubbleGrouped)
                .then(borderModifier)
                .then(selectionModifier)
                .semantics {
                    contentDescription = albumRowContentDescription(row)
                    if (selected) stateDescription = "Selected"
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
                    onLongPress = imageLongPress,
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

        // One reaction dock for the whole album, attributed to the newest photo (see the KDoc above).
        if (row.representative.reactions.isNotEmpty()) {
            FlashReactionsDock(
                reactions = row.representative.reactions,
                outgoing = row.isMine,
                onToggleReaction = { emoji -> onToggleReaction(row.representative.id, emoji) },
                onLongClickReaction = { reaction -> onOpenReactionDetails(row.representative, reaction) },
                onOverflowClick = { onOpenReactionDetails(row.representative, null) },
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
