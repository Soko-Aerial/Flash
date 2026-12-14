package com.transfer.flash.ui.chat

import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
// Compile repair, not part of OPT-O03-05's intent: the per-card lambda hoist rewrote the file and
// voice attachment types from their fully qualified names to their simple names without adding
// either import. Both names are needed by AttachmentCardItem and VoiceCardItem below.
import com.transfer.flash.core.messaging.model.FlashFileAttachmentUi
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.messaging.model.FlashMessageGroupPosition
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashVoiceAttachmentUi
import com.transfer.flash.core.messaging.util.computeMessageGroupPositions
import com.transfer.flash.core.messaging.util.sampleFlashConversationState
import com.transfer.flash.ui.avatar.FlashAvatar
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.radio.FlashRadioChatMath
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashEmojiTokens
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.ui.tooling.preview.Preview

/** Press scale for bubble tap feedback (UI-005 — see message-bubble.md). */
private const val BubblePressScale = 0.97f

/**
 * H-18: what tapping the badge of a voice note that is not downloaded does. The host's file callbacks only read the transfer id
 * (and the voice note's id is its transfer id), so a voice note is presented to them as a file attachment of the same id.
 */
private fun onVoiceTransferAction(
    voice: com.transfer.flash.core.messaging.model.FlashVoiceAttachmentUi,
    onAcceptOffer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onResumeTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
) {
    val asFile = com.transfer.flash.core.messaging.model.FlashFileAttachmentUi(
        id = voice.id,
        name = "Voice message",
        sizeBytes = 0L,
        mimeType = voice.mimeType,
        transferStatus = voice.transferStatus,
    )
    when (voice.transferStatus) {
        FlashFileTransferStatus.NotDownloaded, FlashFileTransferStatus.AwaitingAcceptance -> onAcceptOffer(asFile)
        FlashFileTransferStatus.Failed, FlashFileTransferStatus.Paused -> onResumeTransfer(asFile)
        else -> Unit
    }
}

/**
 * Caps the bubble at `min(fraction * available, absolute)` (UI-005). The content still decides how
 * wide the bubble actually is; this only tightens the ceiling it may grow to.
 *
 * Replaces a per-bubble `BoxWithConstraints`. That is a `SubcomposeLayout`: it defers composing its
 * children to the measure pass and carries a child slot table of its own, once per visible bubble in
 * the conversation. Everything it was used for here was reading `maxWidth` to feed a single
 * `widthIn(max = ...)`, and a measure-time constraint does that in one pass with no subcomposition.
 * Identical geometry at every performance tier, to within the sub-pixel rounding difference between
 * scaling a `Dp` and scaling the pixel constraint directly.
 */
private fun Modifier.bubbleWidthCap(allowTime: Boolean = false): Modifier = layout { measurable, constraints ->
    // AD-5 / Wide-screen reading measure: on standard phones (<600dp), bubbleMaxWidthFraction (0.78f)
    // bounds width comfortably to <= 320dp. On tablets, foldables, and desktop, allows reading
    // widths up to 580dp (matching WhatsApp and Telegram desktop) while preventing text from
    // stretching across ultrawide displays.
    val maxCapPx = with(density) { FlashDimensions.bubbleMaxWidth.roundToPx() }
    val ceiling = if (constraints.hasBoundedWidth) {
        if (allowTime) {
            FlashInlineMetaMath.withTimeLimit(constraints.maxWidth, FlashSpacing.space32.roundToPx(), maxCapPx)
        } else minOf((constraints.maxWidth * FlashDimensions.bubbleMaxWidthFraction).toInt(), maxCapPx)
    } else {
        maxCapPx
    }
    val placeable = measurable.measure(
        constraints.copy(minWidth = 0, maxWidth = ceiling.coerceAtLeast(0)),
    )
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/**
 * Flash message bubble (UI-005 / UI-007).
 *
 * Geometry follows the sender-group position: grouped messages are fully rounded,
 * the last message of a run carries the concave "pulse scoop" tail on the sender
 * side. Width adapts to the parent with a fraction + absolute cap.
 *
 * Supports selection mode and long-press focus overlay invocation.
 */
@Composable
fun FlashMessageBubble(
    message: FlashMessageUi,
    onOpenActions: () -> Unit,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    inSelectionMode: Boolean = false,
    onSelectToggle: () -> Unit = {},
    onToggleReaction: (String) -> Unit = {},
    /** B5 (D6, Q1): double-tap quick reaction callback (`👍`). Null disables double-tap (zero delay). */
    onQuickReact: (() -> Unit)? = null,
    /** B5: whether reactions are allowed in this conversation (e.g. active membership). */
    reactionsAllowed: Boolean = true,
    /** Disable the B5 gesture without changing manual reactions. */
    doubleTapReact: Boolean = true,
    onOpenReactionDetails: ((com.transfer.flash.core.messaging.model.FlashReaction?) -> Unit)? = null,
    onReplySwipe: () -> Unit = {},
    onJumpToMessage: (String) -> Unit = {},
    onImageClick: (index: Int, image: com.transfer.flash.core.messaging.model.FlashImageAttachmentUi) -> Unit = { _, _ -> },
    onFileClick: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = {},
    onAcceptOffer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = {},
    onDeclineOffer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = {},
    onPauseTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = {},
    onResumeTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = {},
    onCancelTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = {},
    isHighlighted: Boolean = false,
    /** UI-023: when non-blank, matching substrings inside the message body are highlighted. */
    searchQuery: String? = null,
    /**
     * Direct chats keep timestamps in-bubble and never show a sender header (UI-005). Passed as a
     * flag rather than having the caller hand down a `message.copy(showSenderHeader = false)`, which
     * cost a whole [FlashMessageUi] allocation per visible row per recomposition.
     */
    suppressSenderHeader: Boolean = false,
    deliveryStatus: (@Composable () -> Unit)? = null,
    /**
     * UI-051: tapping the delivery badge (`2/3` and the tick) opens Message Info. Null leaves the badge inert: a received
     * message, a call row, or a host that cannot supply the recipients.
     */
    onOpenMessageInfo: (() -> Unit)? = null,
    /**
     * ERROR-089: tapping a failed delivery status icon retries delivery via [FlashChatRepository.retryMessage].
     */
    onRetryMessage: ((String) -> Unit)? = null,
    /** Visible control under an outgoing radio note that has not yet been acknowledged. */
    onStopRadioRetry: (() -> Unit)? = null,
    /** UI-054 (O-14): join action triggered from an inline group invite card. */
    onJoinInvite: ((String) -> Unit)? = null,
    /** B6 (D7, Q3): callback when an inline message link span is tapped. Disabled in selection mode. */
    onLinkClick: ((FlashLinkify.LinkSpan) -> Unit)? = null,
    /**
     * Task 7b: the optional per-conversation accent, already resolved for the active theme. The
     * sender name, the quoted-reply bar and the quoted-reply sender take these colours; body text,
     * timestamps and the outgoing bubble are never tinted. Null (the default) keeps today's
     * rendering.
     */
    senderAccent: Color? = null,
    quoteBarAccent: Color? = null,
    quoteSenderAccent: Color? = null,
    /**
     * B4 (D5): optional stable sender seed (e.g. target message `senderId`) for [FlashMessageUi.replyTo]
     * so quoted reply bar and name match the quoted author's avatar even after a display-name change.
     */
    quoteSenderSeed: String? = null,
    /**
     * Task 7d: the list viewport, so an outgoing bubble's subtle gradient can agree with where the
     * row sits on screen. Null (the default) keeps the flat outgoing fill, so every other caller —
     * previews, the desktop workspace test, a future host — is unchanged.
     */
    viewportAnchor: FlashViewportAnchor? = null,
    /**
     * No longer read (2026-12-01): the wash is positioned from the bubble's own window coordinates,
     * not a lazy-list index. Kept so the message list's call sites compile unchanged; remove it
     * together with the list's `layoutIndex = …` argument.
     */
    @Suppress("UNUSED_PARAMETER") layoutIndex: Int = -1,
    /** T8: reports a tapped photo tile's window bounds so the viewer can open from it. */
    onTileBounds: ((Int, Rect) -> Unit)? = null,
) {
    val alignment = if (message.isMine) Alignment.End else Alignment.Start
    val colors = FlashTheme.colors
    val isDark = FlashTheme.isDark
    val ultraLow = FlashTheme.ultraLowUi
    val perSenderReply = !suppressSenderHeader && !ultraLow && !message.isMine
    val replySeed = message.replyTo?.let { reply -> quoteSenderSeed?.ifBlank { null } ?: reply.senderName }
    val effectiveQuoteBarAccent = quoteBarAccent ?: if (perSenderReply && replySeed != null) {
        colors.senderColor(seed = replySeed, isDark = isDark, forBar = true)
    } else {
        null
    }
    val effectiveQuoteSenderAccent = quoteSenderAccent ?: if (perSenderReply && replySeed != null) {
        colors.senderColor(seed = replySeed, isDark = isDark, forBar = false)
    } else {
        null
    }
    val effectiveQuickReact: (() -> Unit)? = if (
        onQuickReact != null &&
        FlashQuickReaction.canQuickReact(
            inSelectionMode = inSelectionMode,
            reactionsAllowed = reactionsAllowed,
            doubleTapEnabled = doubleTapReact,
            deliveryStatus = message.deliveryStatus,
        )
    ) {
        onQuickReact
    } else {
        null
    }
    val effectiveLinkClick = if (inSelectionMode) null else onLinkClick
    val inviteUrl = if (message.text.isNotBlank()) {
        remember(message.text) { FlashGroupInviteJoinMath.extractInviteUrl(message.text) }
    } else {
        null
    }
    val emojiCount = if (message.text.isNotBlank()) {
        remember(message.text) { FlashEmojiOnly.count(message.text) }
    } else {
        null
    }
    val jumboEmojiCount = FlashEmojiOnly.eligibleCount(
        emojiCount = emojiCount,
        hasReply = message.replyTo != null,
        hasAttachments = message.images.isNotEmpty() ||
            message.fileAttachments.isNotEmpty() ||
            message.voiceAttachments.isNotEmpty(),
        hasCallEvent = message.callEvent != null,
        hasSearchQuery = !searchQuery.isNullOrBlank(),
        ultraLowUi = ultraLow,
    )
    val minimalChrome = FlashTheme.minimalChrome
    val fontScale = LocalDensity.current.fontScale
    val reactionsInBubble = FlashInlineMetaMath.isInBubbleReactionsEligible(
        reactionCount = message.reactions.size,
        hasText = message.text.isNotBlank(),
        hasMedia = message.images.isNotEmpty(),
        hasFiles = message.fileAttachments.isNotEmpty(),
        hasVoice = message.voiceAttachments.isNotEmpty(),
        hasCall = message.callEvent != null,
        hasInvite = inviteUrl != null,
        isEmojiOnly = jumboEmojiCount != null,
        minimalChrome = minimalChrome,
        ultraLowUi = ultraLow,
        fontScale = fontScale,
    )

    // H-17: while messages are being selected a tap on an attachment toggles the selection like a tap on text does. Before, a photo
    // opened the viewer and a file card ran its action, so a message with an attachment could not be picked.
    val currentOnSelectToggle by rememberUpdatedState(onSelectToggle)
    val currentOnImageClick by rememberUpdatedState(onImageClick)
    val currentOnFileClick by rememberUpdatedState(onFileClick)
    val currentOnAcceptOffer by rememberUpdatedState(onAcceptOffer)
    val currentOnDeclineOffer by rememberUpdatedState(onDeclineOffer)
    val currentOnPauseTransfer by rememberUpdatedState(onPauseTransfer)
    val currentOnResumeTransfer by rememberUpdatedState(onResumeTransfer)
    val currentOnCancelTransfer by rememberUpdatedState(onCancelTransfer)

    val imageClick: (Int, com.transfer.flash.core.messaging.model.FlashImageAttachmentUi) -> Unit =
        remember(inSelectionMode) {
            if (inSelectionMode) { _, _ -> currentOnSelectToggle() } else { i, img -> currentOnImageClick(i, img) }
        }
    val fileClick: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit =
        remember(inSelectionMode) {
            if (inSelectionMode) { _ -> currentOnSelectToggle() } else { f -> currentOnFileClick(f) }
        }
    val acceptOffer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit =
        remember(inSelectionMode) {
            if (inSelectionMode) { _ -> currentOnSelectToggle() } else { f -> currentOnAcceptOffer(f) }
        }
    val declineOffer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit =
        remember(inSelectionMode) {
            if (inSelectionMode) { _ -> currentOnSelectToggle() } else { f -> currentOnDeclineOffer(f) }
        }
    val pauseTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit =
        remember(inSelectionMode) {
            if (inSelectionMode) { _ -> currentOnSelectToggle() } else { f -> currentOnPauseTransfer(f) }
        }
    val resumeTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit =
        remember(inSelectionMode) {
            if (inSelectionMode) { _ -> currentOnSelectToggle() } else { f -> currentOnResumeTransfer(f) }
        }
    val cancelTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit =
        remember(inSelectionMode) {
            if (inSelectionMode) { _ -> currentOnSelectToggle() } else { f -> currentOnCancelTransfer(f) }
        }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = alignment,
    ) {
        if (message.showSenderHeader && !suppressSenderHeader && !message.isMine) {
            FlashMessageSenderHeader(message = message, accent = senderAccent)
        }

        if (ultraLow) {
            FlashMessageBubbleUltraLow(
                message = message,
                onOpenActions = onOpenActions,
                onQuickReact = effectiveQuickReact,
                isSelected = isSelected,
                inSelectionMode = inSelectionMode,
                onSelectToggle = onSelectToggle,
                onJumpToMessage = onJumpToMessage,
                onImageClick = imageClick,
                onFileClick = fileClick,
                onAcceptOffer = acceptOffer,
                onDeclineOffer = declineOffer,
                onPauseTransfer = pauseTransfer,
                onResumeTransfer = resumeTransfer,
                onCancelTransfer = cancelTransfer,
                isHighlighted = isHighlighted,
                deliveryStatus = deliveryStatus,
                searchQuery = searchQuery,
                onOpenMessageInfo = onOpenMessageInfo,
                onRetryMessage = onRetryMessage,
                onStopRadioRetry = onStopRadioRetry,
                onJoinInvite = onJoinInvite,
                onLinkClick = effectiveLinkClick,
                quoteBarAccent = effectiveQuoteBarAccent,
                quoteSenderAccent = effectiveQuoteSenderAccent,
                onTileBounds = onTileBounds,
            )
        } else {
            FlashSwipeToReplyContainer(
                onReply = onReplySwipe,
                enabled = !inSelectionMode,
                isMine = message.isMine,
            ) {
                FlashBubbleSurface(
                    inviteUrl = inviteUrl,
                    message = message,
                    onOpenActions = onOpenActions,
                    onQuickReact = effectiveQuickReact,
                    reactionsInBubble = reactionsInBubble,
                    onToggleReaction = onToggleReaction,
                    onOpenReactionDetails = onOpenReactionDetails,
                    isSelected = isSelected,
                    inSelectionMode = inSelectionMode,
                    onSelectToggle = onSelectToggle,
                    onJumpToMessage = onJumpToMessage,
                    onImageClick = imageClick,
                    onFileClick = fileClick,
                    onAcceptOffer = acceptOffer,
                    onDeclineOffer = declineOffer,
                    onPauseTransfer = pauseTransfer,
                    onResumeTransfer = resumeTransfer,
                    onCancelTransfer = cancelTransfer,
                    isHighlighted = isHighlighted,
                    deliveryStatus = deliveryStatus,
                    searchQuery = searchQuery,
                    onOpenMessageInfo = onOpenMessageInfo,
                    onRetryMessage = onRetryMessage,
                    onStopRadioRetry = onStopRadioRetry,
                    onJoinInvite = onJoinInvite,
                    onLinkClick = effectiveLinkClick,
                    quoteBarAccent = effectiveQuoteBarAccent,
                    quoteSenderAccent = effectiveQuoteSenderAccent,
                    viewportAnchor = viewportAnchor,
                    onTileBounds = onTileBounds,
                )
            }
        }

        if (message.reactions.isNotEmpty() && !reactionsInBubble) {
            FlashReactionsDock(
                reactions = message.reactions,
                outgoing = message.isMine,
                onToggleReaction = onToggleReaction,
                onLongClickReaction = { reaction -> onOpenReactionDetails?.invoke(reaction) },
                onOverflowClick = { onOpenReactionDetails?.invoke(null) },
                modifier = Modifier.padding(top = FlashSpacing.space4),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlashMessageBubbleUltraLow(
    message: FlashMessageUi,
    onOpenActions: () -> Unit,
    onQuickReact: (() -> Unit)? = null,
    isSelected: Boolean,
    inSelectionMode: Boolean,
    onSelectToggle: () -> Unit,
    onJumpToMessage: (String) -> Unit,
    onImageClick: (index: Int, image: com.transfer.flash.core.messaging.model.FlashImageAttachmentUi) -> Unit,
    onFileClick: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onAcceptOffer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onDeclineOffer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onPauseTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onResumeTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onCancelTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    isHighlighted: Boolean,
    deliveryStatus: (@Composable () -> Unit)?,
    searchQuery: String?,
    onOpenMessageInfo: (() -> Unit)?,
    onRetryMessage: ((String) -> Unit)? = null,
    onStopRadioRetry: (() -> Unit)? = null,
    onJoinInvite: ((String) -> Unit)? = null,
    onLinkClick: ((FlashLinkify.LinkSpan) -> Unit)? = null,
    quoteBarAccent: Color? = null,
    quoteSenderAccent: Color? = null,
    onTileBounds: ((Int, Rect) -> Unit)? = null,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val haptics = rememberFlashHaptics()

    val selectionBorder = if (isHighlighted || isSelected) {
        BorderStroke(1.5.dp, colors.accentPrimary)
    } else if (!message.isMine) {
        BorderStroke(FlashDimensions.borderHairline, colors.chatBorderIncoming)
    } else {
        null
    }

    // Zero clip, zero graphicsLayer, zero offscreen buffers. A rounded `background`/`border` only draws a path (no layer), so the
    // bubble keeps rounded corners instead of the old hard rectangle; the padded content never reaches the corners, and the
    // press ripple (an unclipped overdraw that spilled past the border) is dropped: the long-press haptic is the feedback here.
    val shape = bubbleShapeFor(message, FlashTheme.minimalChrome, ultraLowUi = true)
    Box(
        modifier = Modifier
            .bubbleWidthCap()
            .background(if (message.isMine) colors.chatBgOutgoing else colors.chatBgIncoming, shape)
            .then(
                if (selectionBorder != null) {
                    Modifier.border(selectionBorder, shape)
                } else {
                    Modifier
                }
            )
            .combinedClickable(
                interactionSource = null,
                indication = null,
                onClick = {
                    if (inSelectionMode) {
                        onSelectToggle()
                    }
                },
                onDoubleClick = onQuickReact?.let { quickReact ->
                    {
                        haptics(FlashHaptic.Tick)
                        quickReact()
                    }
                },
                onLongClick = {
                    haptics(FlashHaptic.Confirm)
                    onOpenActions()
                },
            )
            .semantics(mergeDescendants = true) {
                if (isHighlighted || isSelected) {
                    stateDescription = "Selected"
                }
                if (onQuickReact != null) {
                    customActions = listOf(
                        CustomAccessibilityAction(FlashQuickReaction.SEMANTICS_LABEL) {
                            onQuickReact()
                            true
                        },
                    )
                }
            },
    ) {
        Column(
            modifier = Modifier.padding(
                start = FlashSpacing.space12,
                end = FlashSpacing.space12,
                top = FlashSpacing.space8,
                bottom = FlashSpacing.space4,
            ),
        ) {
            message.replyTo?.let { reply ->
                FlashQuotedReplyCard(
                    quotedReply = reply,
                    isParentOutgoing = message.isMine,
                    onJumpToMessage = { onJumpToMessage(reply.messageId) },
                    accentBar = quoteBarAccent,
                    accentSender = quoteSenderAccent,
                )
                Spacer(modifier = Modifier.height(FlashSpacing.space4))
            }
            if (message.images.isNotEmpty()) {
                FlashImageGrid(
                    images = message.images,
                    isMine = message.isMine,
                    onImageClick = onImageClick,
                    onLongPress = {
                        haptics(FlashHaptic.Confirm)
                        onOpenActions()
                    },
                    onTileBounds = onTileBounds,
                )
                Spacer(modifier = Modifier.height(FlashSpacing.space4))
            }
            if (message.fileAttachments.isNotEmpty()) {
                message.fileAttachments.forEach { file ->
                    AttachmentCardItem(
                        file = file,
                        isParentOutgoing = message.isMine,
                        onFileClick = onFileClick,
                        onAcceptOffer = onAcceptOffer,
                        onDeclineOffer = onDeclineOffer,
                        onPauseTransfer = onPauseTransfer,
                        onResumeTransfer = onResumeTransfer,
                        onCancelTransfer = onCancelTransfer,
                        onOpenActions = onOpenActions,
                        haptics = haptics,
                    )
                    Spacer(modifier = Modifier.height(FlashSpacing.space4))
                }
            }
            if (message.voiceAttachments.isNotEmpty()) {
                message.voiceAttachments.forEachIndexed { index, voice ->
                    VoiceCardItem(
                        voice = voice,
                        isParentOutgoing = message.isMine,
                        inSelectionMode = inSelectionMode,
                        onSelectToggle = onSelectToggle,
                        onAcceptOffer = onAcceptOffer,
                        onResumeTransfer = onResumeTransfer,
                        onOpenActions = onOpenActions,
                        haptics = haptics,
                    )
                    if (index != message.voiceAttachments.lastIndex || message.text.isNotBlank() || message.callEvent != null) {
                        Spacer(modifier = Modifier.height(FlashSpacing.space4))
                    }
                }
            }
            message.callEvent?.let { call ->
                FlashCallEventRow(
                    event = call,
                    isParentOutgoing = message.isMine,
                )
                Spacer(modifier = Modifier.height(FlashSpacing.space4))
            }
            if (message.text.isNotBlank()) {
                val bodyColor = if (message.isMine) colors.chatTextOutgoing else colors.chatTextIncoming
                val linkColor = FlashLinkConfirmMath.resolveLinkColor(
                    colors = colors,
                    isMine = message.isMine,
                    isDark = FlashTheme.isDark,
                )
                FlashBubbleBodyText(
                    text = message.text,
                    searchQuery = searchQuery,
                    style = typography.bodyDefault.chatContentStyle(),
                    color = bodyColor,
                    linkColor = linkColor,
                    highlightColor = colors.accentPrimary.copy(alpha = 0.35f),
                    onLinkClick = onLinkClick,
                )
                val inviteUrl = remember(message.text) { FlashGroupInviteJoinMath.extractInviteUrl(message.text) }
                if (inviteUrl != null) {
                    Spacer(modifier = Modifier.height(FlashSpacing.space8))
                    FlashInlineInviteCard(
                        inviteUrl = inviteUrl,
                        onJoinInvite = { onJoinInvite?.invoke(it) },
                    )
                }
            }
            FlashMessageTimestampRowUltraLow(
                message = message,
                modifier = Modifier.align(Alignment.End).padding(top = FlashSpacing.space2),
                deliveryStatus = deliveryStatus,
                onRetryMessage = onRetryMessage,
            )
            FlashMessageFailedRetryRow(
                message = message,
                onRetryMessage = onRetryMessage,
                modifier = Modifier.align(Alignment.End),
            )
            FlashRadioDeliveryLine(
                message = message,
                modifier = Modifier.align(Alignment.End),
                onStopRadioRetry = onStopRadioRetry,
            )
        }
    }
}

@Composable
private fun FlashMessageTimestampRowUltraLow(
    message: FlashMessageUi,
    modifier: Modifier = Modifier,
    deliveryStatus: (@Composable () -> Unit)? = null,
    onRetryMessage: ((String) -> Unit)? = null,
    onStopRadioRetry: (() -> Unit)? = null,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val timestampColor = if (message.isMine) colors.chatTextTimestampOutgoing else colors.chatTextTimestamp

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlashText(
            text = message.timeLabel,
            style = typography.numericDefault.copy(
                fontSize = 11.sp,
                lineHeight = 14.sp,
            ),
            color = timestampColor,
            maxLines = 1,
        )
        if (message.isMine) {
            Spacer(modifier = Modifier.width(FlashSpacing.space4))
            if (deliveryStatus != null) {
                deliveryStatus()
            } else {
                val status = message.deliveryStatus ?: com.transfer.flash.core.messaging.model.FlashMessageStatus.Read
                FlashDeliveryStatusIcon(
                    status = status,
                    // FlashMessageFailedRetryRow immediately below owns the 48dp retry target.
                    onRetry = null,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlashBubbleSurface(
    inviteUrl: String?,
    message: FlashMessageUi,
    onOpenActions: () -> Unit,
    onQuickReact: (() -> Unit)? = null,
    reactionsInBubble: Boolean = false,
    onToggleReaction: (String) -> Unit = {},
    onOpenReactionDetails: ((com.transfer.flash.core.messaging.model.FlashReaction?) -> Unit)? = null,
    isSelected: Boolean,
    inSelectionMode: Boolean,
    onSelectToggle: () -> Unit,
    onJumpToMessage: (String) -> Unit,
    onImageClick: (index: Int, image: com.transfer.flash.core.messaging.model.FlashImageAttachmentUi) -> Unit,
    onFileClick: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onAcceptOffer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onDeclineOffer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onPauseTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onResumeTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    onCancelTransfer: (com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit,
    isHighlighted: Boolean,
    deliveryStatus: (@Composable () -> Unit)?,
    searchQuery: String?,
    onOpenMessageInfo: (() -> Unit)?,
    onRetryMessage: ((String) -> Unit)? = null,
    onStopRadioRetry: (() -> Unit)? = null,
    onJoinInvite: ((String) -> Unit)? = null,
    onLinkClick: ((FlashLinkify.LinkSpan) -> Unit)? = null,
    quoteBarAccent: Color? = null,
    quoteSenderAccent: Color? = null,
    viewportAnchor: FlashViewportAnchor? = null,
    onTileBounds: ((Int, Rect) -> Unit)? = null,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val motion = FlashTheme.motion
    val haptics = rememberFlashHaptics()

    val animatePress = !motion.reduceMotion
    val interactionSource = remember(animatePress) {
        if (animatePress) MutableInteractionSource() else null
    }
    // Idle rows keep scale == 1f without allocating a per-row float state animator or
    // graphicsLayer modifier. Only when a press is active or settling back to 1f do we attach
    // graphicsLayer and read the Animatable value exclusively inside the layer scope.
    val pressScale = remember(animatePress) { if (animatePress) Animatable(1f) else null }
    var isPressAnimating by remember(animatePress) { mutableStateOf(false) }
    val currentPressSpec by rememberUpdatedState(motion.springSnappySpec<Float>())
    if (interactionSource != null && pressScale != null) {
        LaunchedEffect(interactionSource, pressScale) {
            val activePresses = mutableListOf<PressInteraction.Press>()
            var animJob: Job? = null
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> activePresses.add(interaction)
                    is PressInteraction.Release -> activePresses.remove(interaction.press)
                    is PressInteraction.Cancel -> activePresses.remove(interaction.press)
                }
                val target = if (activePresses.isNotEmpty()) BubblePressScale else 1f
                if (pressScale.targetValue != target) {
                    animJob?.cancel()
                    isPressAnimating = true
                    animJob = launch {
                        pressScale.animateTo(target, currentPressSpec)
                        if (target == 1f) {
                            isPressAnimating = false
                        }
                    }
                }
            }
        }
    }

    val emojiCount = remember(message.text) { FlashEmojiOnly.count(message.text) }
    val jumboEmojiCount = FlashEmojiOnly.eligibleCount(
        emojiCount = emojiCount,
        hasReply = message.replyTo != null,
        hasAttachments = message.images.isNotEmpty() ||
            message.fileAttachments.isNotEmpty() ||
            message.voiceAttachments.isNotEmpty(),
        hasCallEvent = message.callEvent != null,
        hasSearchQuery = !searchQuery.isNullOrBlank(),
        ultraLowUi = FlashTheme.ultraLowUi,
    )
    val isJumboEmoji = jumboEmojiCount != null
    val hasInlineBody = message.text.isNotBlank() && inviteUrl == null && !isJumboEmoji
    val allowTime = hasInlineBody && message.images.isEmpty() && message.fileAttachments.isEmpty() &&
        message.voiceAttachments.isEmpty() && message.callEvent == null
    val shape = if (isJumboEmoji) FlashShapes.bubbleGrouped else bubbleShapeFor(message, FlashTheme.minimalChrome, FlashTheme.ultraLowUi)
    // OPT-O03-13: Hoist and memoize BorderStroke instances to avoid allocation on every recomposition.
    val highlightBorder = remember(colors.accentPrimary) {
        BorderStroke(1.5.dp, colors.accentPrimary)
    }
    val incomingBorder = remember(colors.chatBorderIncoming) {
        BorderStroke(FlashDimensions.borderHairline, colors.chatBorderIncoming)
    }
    val selectionBorder = when {
        isHighlighted || isSelected -> highlightBorder
        !message.isMine && !isJumboEmoji -> incomingBorder
        else -> null
    }
    val baseBackground = if (message.isMine) colors.chatBgOutgoing else colors.chatBgIncoming
    // Task 7d: the selection/search wash stays a second layer. The gradient (below) replaces only
    // the base fill; the tint still lands on top of whatever the base is, exactly as the composite
    // below lands on the flat fill today.
    val selectionTint = when {
        isHighlighted -> colors.accentPrimary.copy(alpha = 0.24f)
        isSelected -> colors.accentPrimary.copy(alpha = 0.12f)
        else -> null
    }
    val surfaceBackground = selectionTint?.compositeOver(baseBackground) ?: baseBackground
    val gradientEnabled = !isJumboEmoji && !FlashTheme.powerEffects.disableWash && FlashBubbleGradientMath.enabled(
        isMine = message.isMine,
        minimalChrome = FlashTheme.minimalChrome,
        ultraLowUi = FlashTheme.ultraLowUi,
    )
    val isDark = FlashTheme.isDark
    // Task 7d (2026-12-01): an eligible outgoing bubble paints its base fill as a window of the
    // list's ONE shared wash shader (FlashViewportAnchor); the node tracks the bubble's window top
    // in a plain field and allocates nothing per scroll frame. Every other bubble keeps today's
    // single flat background. The highlighted/selected tint is a second layer on top in both cases.
    val surfaceModifier = when {
        isJumboEmoji -> if (selectionTint != null) Modifier.background(selectionTint, shape) else Modifier
        gradientEnabled && viewportAnchor != null -> Modifier
            .flashBubbleWash(viewportAnchor, shape, colors, isDark)
            .then(
                if (selectionTint != null) {
                    Modifier.background(selectionTint, shape)
                } else {
                    Modifier
                },
            )
        else -> Modifier.background(surfaceBackground, shape)
    }
    val currentOnOpenActions by rememberUpdatedState(onOpenActions)
    val currentOnQuickReact by rememberUpdatedState(onQuickReact)

    // Custom bubble surface — zero clip() / graphicsLayer() on idle rows; shaped background +
    // optional border stroke draw the bubble outline directly without an offscreen layer.
    Box(
        modifier = Modifier
            .bubbleWidthCap(allowTime)
            .then(
                if (isPressAnimating && pressScale != null) {
                    Modifier.graphicsLayer {
                        val scale = pressScale.value
                        scaleX = scale
                        scaleY = scale
                    }
                } else {
                    Modifier
                }
            )
            .then(surfaceModifier)
            .then(
                if (selectionBorder != null) {
                    Modifier.border(selectionBorder, shape)
                } else {
                    Modifier
                }
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    // Bug 1 fix: a single tap must NOT open the actions overlay. It only
                    // toggles selection while selection mode is active; otherwise it is a no-op
                    // (the overlay is opened exclusively by onLongClick below).
                    if (inSelectionMode) {
                        onSelectToggle()
                    }
                },
                onDoubleClick = onQuickReact?.let {
                    {
                        haptics(FlashHaptic.Tick)
                        currentOnQuickReact?.invoke()
                    }
                },
                onLongClick = {
                    haptics(FlashHaptic.Confirm)
                    onOpenActions()
                },
            )
            .then(
                if (isDesktopChatPlatform) {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                if (event.type == PointerEventType.Press) {
                                    if (event.buttons.isSecondaryPressed) {
                                        event.changes.forEach { it.consume() }
                                        haptics(FlashHaptic.Confirm)
                                        currentOnOpenActions()
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
            // UI-038: selection/search highlight is color+border only — expose it as state.
            .semantics(mergeDescendants = true) {
                if (isHighlighted || isSelected) {
                    stateDescription = "Selected"
                }
                if (onQuickReact != null) {
                    customActions = listOf(
                        CustomAccessibilityAction(FlashQuickReaction.SEMANTICS_LABEL) {
                            currentOnQuickReact?.invoke()
                            true
                        },
                    )
                }
            },
    ) {
        if (jumboEmojiCount != null) {
            Column(
                modifier = Modifier.padding(vertical = FlashSpacing.space2),
                horizontalAlignment = if (message.isMine) Alignment.End else Alignment.Start,
            ) {
                FlashText(
                    text = remember(message.text) { message.text.trim() },
                    style = FlashEmojiTokens.styleForCount(jumboEmojiCount).chatContentStyle(),
                    color = colors.textPrimary,
                    modifier = Modifier.padding(
                        horizontal = FlashSpacing.space4,
                        vertical = FlashSpacing.space2,
                    ),
                )
                val pillModifier = if (FlashTheme.minimalChrome) {
                    Modifier.padding(top = FlashSpacing.space2)
                } else {
                    Modifier
                        .padding(top = FlashSpacing.space2)
                        .clip(CircleShape)
                        .background(colors.backgroundSurface.copy(alpha = FlashEmojiTokens.PILL_SURFACE_ALPHA))
                        .border(FlashDimensions.borderHairline, colors.borderSubtle, CircleShape)
                        .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space2)
                }
                Box(modifier = pillModifier) {
                    FlashMessageTimestampRow(
                        message = message,
                        deliveryStatus = deliveryStatus,
                        onOpenActions = onOpenActions,
                        onOpenMessageInfo = onOpenMessageInfo,
                        onRetryMessage = onRetryMessage,
                    )
                }
                FlashMessageFailedRetryRow(
                    message = message,
                    onRetryMessage = onRetryMessage,
                    modifier = Modifier.align(Alignment.End),
                )
                FlashRadioDeliveryLine(
                    message = message,
                    modifier = Modifier.align(Alignment.End),
                    onStopRadioRetry = onStopRadioRetry,
                )
            }
        } else {
            Column(
            modifier = Modifier.padding(
                start = FlashSpacing.space12,
                end = FlashSpacing.space12,
                top = FlashSpacing.space8,
                bottom = FlashSpacing.space4,
            ),
        ) {
            message.replyTo?.let { reply ->
                FlashQuotedReplyCard(
                    quotedReply = reply,
                    isParentOutgoing = message.isMine,
                    onJumpToMessage = { onJumpToMessage(reply.messageId) },
                    accentBar = quoteBarAccent,
                    accentSender = quoteSenderAccent,
                )
                Spacer(modifier = Modifier.height(FlashSpacing.space4))
            }
            if (message.images.isNotEmpty()) {
                FlashImageGrid(
                    images = message.images,
                    isMine = message.isMine,
                    onImageClick = onImageClick,
                    onLongPress = {
                        haptics(FlashHaptic.Confirm)
                        onOpenActions()
                    },
                    onTileBounds = onTileBounds,
                )
                Spacer(modifier = Modifier.height(FlashSpacing.space4))
            }
            // ERROR-034: an `else if (message.hasImageGrid) FlashAttachmentGrid(...)` branch used to
            // sit here. It fabricated coloured rectangles from a count label when a message claimed
            // images it could not supply. Nothing in the app ever set `hasImageGrid`, so the branch
            // was unreachable *and* a placeholder generator; both it and the two dead
            // FlashMessageUi fields it read are gone. A message with images renders them above.
            if (message.fileAttachments.isNotEmpty()) {
                message.fileAttachments.forEach { file ->
                    AttachmentCardItem(
                        file = file,
                        isParentOutgoing = message.isMine,
                        onFileClick = onFileClick,
                        onAcceptOffer = onAcceptOffer,
                        onDeclineOffer = onDeclineOffer,
                        onPauseTransfer = onPauseTransfer,
                        onResumeTransfer = onResumeTransfer,
                        onCancelTransfer = onCancelTransfer,
                        onOpenActions = onOpenActions,
                        haptics = haptics,
                    )
                    Spacer(modifier = Modifier.height(FlashSpacing.space4))
                }
            }
            if (message.voiceAttachments.isNotEmpty()) {
                message.voiceAttachments.forEachIndexed { index, voice ->
                    VoiceCardItem(
                        voice = voice,
                        isParentOutgoing = message.isMine,
                        inSelectionMode = inSelectionMode,
                        onSelectToggle = onSelectToggle,
                        onAcceptOffer = onAcceptOffer,
                        onResumeTransfer = onResumeTransfer,
                        onOpenActions = onOpenActions,
                        haptics = haptics,
                    )
                    if (index != message.voiceAttachments.lastIndex || message.text.isNotBlank() || message.callEvent != null) {
                        Spacer(modifier = Modifier.height(FlashSpacing.space4))
                    }
                }
            }
            message.callEvent?.let { call ->
                FlashCallEventRow(
                    event = call,
                    isParentOutgoing = message.isMine,
                )
                Spacer(modifier = Modifier.height(FlashSpacing.space4))
            }
            if (hasInlineBody) {
                val bodyColor = if (message.isMine) colors.chatTextOutgoing else colors.chatTextIncoming
                val linkColor = FlashLinkConfirmMath.resolveLinkColor(
                    colors = colors,
                    isMine = message.isMine,
                    isDark = FlashTheme.isDark,
                )
                val hasWideSibling = message.replyTo != null ||
                    message.images.isNotEmpty() ||
                    message.fileAttachments.isNotEmpty() ||
                    message.voiceAttachments.isNotEmpty()
                FlashInlineTextAndMeta(
                    allowTime = allowTime,
                    text = message.text,
                    searchQuery = searchQuery,
                    bodyStyle = typography.bodyDefault.chatContentStyle(),
                    bodyColor = bodyColor,
                    linkColor = linkColor,
                    stretchToLimit = hasWideSibling,
                    highlightColor = colors.accentPrimary.copy(alpha = 0.35f),
                    onLinkClick = onLinkClick,
                    reactions = if (reactionsInBubble) message.reactions else emptyList(),
                    isOutgoingBubble = message.isMine,
                    onToggleReaction = onToggleReaction,
                    onOpenReactionDetails = onOpenReactionDetails,
                ) {
                    FlashMessageTimestampRow(
                        compact = true,
                        message = message,
                        deliveryStatus = deliveryStatus,
                        onOpenActions = onOpenActions,
                        onOpenMessageInfo = onOpenMessageInfo,
                        onRetryMessage = onRetryMessage,
                    )
                }
            } else {
                if (message.text.isNotBlank()) {
                    val bodyColor = if (message.isMine) colors.chatTextOutgoing else colors.chatTextIncoming
                    val linkColor = FlashLinkConfirmMath.resolveLinkColor(
                        colors = colors,
                        isMine = message.isMine,
                        isDark = FlashTheme.isDark,
                    )
                    FlashBubbleBodyText(
                        text = message.text,
                        searchQuery = searchQuery,
                        style = typography.bodyDefault.chatContentStyle(),
                        color = bodyColor,
                        linkColor = linkColor,
                        highlightColor = colors.accentPrimary.copy(alpha = 0.35f),
                        onLinkClick = onLinkClick,
                    )
                    if (inviteUrl != null) {
                        Spacer(modifier = Modifier.height(FlashSpacing.space8))
                        FlashInlineInviteCard(
                            inviteUrl = inviteUrl,
                            onJoinInvite = { onJoinInvite?.invoke(it) },
                        )
                    }
                }
                FlashMessageTimestampRow(
                    message = message,
                    modifier = Modifier.align(Alignment.End).padding(top = FlashSpacing.space2),
                    deliveryStatus = deliveryStatus,
                    onOpenActions = onOpenActions,
                    onOpenMessageInfo = onOpenMessageInfo,
                    onRetryMessage = onRetryMessage,
                )
            }
            FlashMessageFailedRetryRow(
                message = message,
                onRetryMessage = onRetryMessage,
                modifier = Modifier.align(Alignment.End),
            )
            FlashRadioDeliveryLine(
                message = message,
                modifier = Modifier.align(Alignment.End),
                onStopRadioRetry = onStopRadioRetry,
            )
            }
        }
    }
}

@Composable
private fun FlashBubbleBodyText(
    text: String,
    searchQuery: String?,
    style: TextStyle,
    color: Color,
    linkColor: Color,
    highlightColor: Color,
    onLinkClick: ((FlashLinkify.LinkSpan) -> Unit)? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val links = remember(text) { FlashLinkify.find(text) }
    if (links.isEmpty() && searchQuery.isNullOrBlank()) {
        FlashText(
            text = text,
            style = style,
            color = color,
            onTextLayout = onTextLayout,
        )
    } else {
        // UI-023 + B6: merge search highlights and tappable link spans in one AnnotatedString.
        val annotatedText = remember(text, links, searchQuery, linkColor, highlightColor, onLinkClick) {
            buildBubbleBodyAnnotatedText(
                text = text,
                links = links,
                searchQuery = searchQuery,
                linkColor = linkColor,
                highlightColor = highlightColor,
                onLinkClick = onLinkClick,
            )
        }
        FlashText(
            text = annotatedText,
            style = style,
            color = color,
            onTextLayout = onTextLayout,
        )
    }
}

private class TextLayoutRef {
    var value: TextLayoutResult? = null
}

/**
 * Measures the message text and its timestamp/status metadata row in one pass and places the
 * metadata row inline on the last text line when trailing space allows (B2, D3, ADR-388).
 */
@Composable
private fun FlashInlineTextAndMeta(
    allowTime: Boolean,
    text: String,
    searchQuery: String?,
    bodyStyle: TextStyle,
    bodyColor: Color,
    linkColor: Color,
    stretchToLimit: Boolean,
    highlightColor: Color,
    onLinkClick: ((FlashLinkify.LinkSpan) -> Unit)? = null,
    reactions: List<com.transfer.flash.core.messaging.model.FlashReaction> = emptyList(),
    isOutgoingBubble: Boolean = false,
    onToggleReaction: (String) -> Unit = {},
    onOpenReactionDetails: ((com.transfer.flash.core.messaging.model.FlashReaction?) -> Unit)? = null,
    metaContent: @Composable () -> Unit,
) {
    val layoutRef = remember { TextLayoutRef() }
    val onTextLayout: (TextLayoutResult) -> Unit = remember {
        { result -> layoutRef.value = result }
    }
    val endsWithNewline = text.endsWith('\n') || text.endsWith('\r')

    Layout(
        content = {
            FlashBubbleBodyText(
                text = text,
                searchQuery = searchQuery,
                style = bodyStyle,
                color = bodyColor,
                linkColor = linkColor,
                highlightColor = highlightColor,
                onLinkClick = onLinkClick,
                onTextLayout = onTextLayout,
            )
            metaContent()
            if (reactions.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    reactions.forEach { reaction ->
                        FlashReactionChip(
                            reaction = reaction,
                            onToggle = { onToggleReaction(reaction.emoji) },
                            onLongClick = { onOpenReactionDetails?.invoke(reaction) },
                            inBubble = true,
                            isOutgoingBubble = isOutgoingBubble,
                            compact = true,
                        )
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val textMeasurable = measurables[0]
        val metaMeasurable = measurables[1]
        val reactionsMeasurable = measurables.getOrNull(2)
        val availableWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val childConstraints = constraints.copy(minWidth = 0, maxWidth = availableWidth)

        // Measure the body once at its original reading width. The clock can borrow a little
        // space from the gutter without changing the line breaks or the user's font size.
        val textConstraints = if (allowTime && constraints.hasBoundedWidth) {
            val padding = 2 * FlashSpacing.space12.roundToPx()
            val readingWidth = FlashInlineMetaMath.readingLimit(
                availableWidth + padding,
                FlashSpacing.space32.roundToPx(),
                FlashDimensions.bubbleMaxWidth.roundToPx(),
            )
            childConstraints.copy(maxWidth = (readingWidth - padding).coerceIn(0, availableWidth))
        } else childConstraints
        val textPlaceable = textMeasurable.measure(textConstraints)
        val metaPlaceable = metaMeasurable.measure(childConstraints)
        val reactionsPlaceable = reactionsMeasurable?.measure(childConstraints)

        val gapPx = if (reactionsPlaceable == null) FlashSpacing.space4.roundToPx() else FlashSpacing.space8.roundToPx()
        val newLineGapPx = with(this) { FlashSpacing.space2.roundToPx() }
        val reactionsGapPx = with(this) { FlashSpacing.space4.roundToPx() }

        val textLayout = layoutRef.value?.takeIf {
            it.lineCount > 0 && it.layoutInput.text.text == text
        }
        val isRtl = if (textLayout != null && !endsWithNewline) {
            val start = textLayout.getLineStart(textLayout.lineCount - 1)
            textLayout.getParagraphDirection(start) == ResolvedTextDirection.Rtl
        } else layoutDirection == LayoutDirection.Rtl
        val limitForMath = if (constraints.hasBoundedWidth) {
            availableWidth
        } else {
            textPlaceable.width + gapPx + metaPlaceable.width + (reactionsPlaceable?.let { gapPx + it.width } ?: 0)
        }

        val placement = if (textLayout != null) {
            val lastLine = textLayout.lineCount - 1
            val lastLineOccupied = if (isRtl) {
                (textPlaceable.width.toFloat() - textLayout.getLineLeft(lastLine)).coerceAtLeast(0f)
            } else {
                textLayout.getLineRight(lastLine).coerceAtLeast(0f)
            }
            FlashInlineMetaMath.placeWithReactions(
                lastLineRight = lastLineOccupied,
                lastLineWidthLimit = limitForMath,
                metaWidth = metaPlaceable.width,
                gap = gapPx,
                rtl = isRtl,
                reactionsWidth = reactionsPlaceable?.width ?: 0,
                reactionsHeight = reactionsPlaceable?.height ?: 0,
                hasReactions = reactionsPlaceable != null,
                inBubbleEligible = reactionsPlaceable != null,
                textWidth = textPlaceable.width,
                textHeight = textPlaceable.height,
                metaHeight = metaPlaceable.height,
                lastLineTop = kotlin.math.floor(textLayout.getLineTop(lastLine)).toInt(),
                lastLineBottom = kotlin.math.ceil(textLayout.getLineBottom(lastLine)).toInt(),
                newLineGap = newLineGapPx,
                reactionsGap = reactionsGapPx,
                forceNewLine = endsWithNewline,
                stretchToLimit = stretchToLimit,
            )
        } else {
            FlashInlineMetaMath.placeWithReactions(
                lastLineRight = textPlaceable.width.toFloat(),
                lastLineWidthLimit = limitForMath,
                metaWidth = metaPlaceable.width,
                gap = gapPx,
                rtl = isRtl,
                reactionsWidth = reactionsPlaceable?.width ?: 0,
                reactionsHeight = reactionsPlaceable?.height ?: 0,
                hasReactions = reactionsPlaceable != null,
                inBubbleEligible = reactionsPlaceable != null,
                textWidth = textPlaceable.width,
                textHeight = textPlaceable.height,
                metaHeight = metaPlaceable.height,
                newLineGap = newLineGapPx,
                reactionsGap = reactionsGapPx,
                forceNewLine = true,
                stretchToLimit = stretchToLimit,
            )
        }

        val resolvedWidth = placement.bubbleContentWidthPx.coerceIn(constraints.minWidth, constraints.maxWidth)
        val fallbackReactionsY = if (reactionsPlaceable != null && placement.reactionsY < 0) {
            textPlaceable.height + reactionsGapPx
        } else {
            placement.reactionsY
        }
        val fallbackMetaY = if (reactionsPlaceable != null && placement.reactionsY < 0) {
            fallbackReactionsY + reactionsPlaceable.height + newLineGapPx
        } else {
            placement.metaY
        }
        val desiredHeight = maxOf(
            placement.totalHeightPx,
            fallbackMetaY + metaPlaceable.height,
        )
        val resolvedHeight = desiredHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        val metaX = if (isRtl) 0 else (resolvedWidth - metaPlaceable.width).coerceAtLeast(0)
        val reactionsX = if (placement.reactionsY >= 0) {
            placement.reactionsX.coerceIn(0, (resolvedWidth - (reactionsPlaceable?.width ?: 0)).coerceAtLeast(0))
        } else if (isRtl) {
            (resolvedWidth - (reactionsPlaceable?.width ?: 0)).coerceAtLeast(0)
        } else {
            0
        }

        layout(resolvedWidth, resolvedHeight) {
            textPlaceable.place(if (isRtl) resolvedWidth - textPlaceable.width else 0, 0)
            reactionsPlaceable?.place(reactionsX, fallbackReactionsY)
            metaPlaceable.place(metaX, fallbackMetaY)
        }
    }
}

/**
 * ADR-227: the radio delivery line under an outgoing message ("waiting for acknowledgement", "delivered", or the
 * engine's refusal sentence). Absent for every message that did not travel by radio, so a LAN/hub chat looks
 * exactly as before.
 */
@Composable
private fun FlashRadioDeliveryLine(
    message: FlashMessageUi,
    modifier: Modifier = Modifier,
    onStopRadioRetry: (() -> Unit)? = null,
) {
    val note = message.radioNote ?: return
    if (!message.isMine) return
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    Row(
        modifier = modifier
            .padding(top = FlashSpacing.space4),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlashText(
            text = FlashRadioChatMath.deliveryLine(note),
            style = typography.metadataDefault,
            color = if (FlashRadioChatMath.isFailure(note)) colors.textError else colors.chatTextTimestampOutgoing,
        )
        if (onStopRadioRetry != null && FlashRadioChatMath.canStopRetry(note)) {
            Spacer(modifier = Modifier.width(FlashSpacing.space8))
            Box(
                modifier = Modifier
                    .clip(FlashShapes.attachment)
                    .clickable(onClick = onStopRadioRetry)
                    .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space4)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Stop sending"
                    },
            ) {
                FlashText(
                    text = "Stop",
                    style = typography.metadataEmphasis,
                    color = colors.textError,
                )
            }
        }
    }
}

@Composable
internal fun FlashMessageSenderHeader(
    message: FlashMessageUi,
    modifier: Modifier = Modifier,
    accent: Color? = null,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val isDark = FlashTheme.isDark
    val ultraLow = FlashTheme.ultraLowUi
    val senderSeed = message.senderId.ifBlank { message.senderName }
    val nameColor = accent ?: if (ultraLow) {
        colors.chatTextUsername
    } else {
        colors.senderColor(seed = senderSeed, isDark = isDark)
    }
    Row(
        modifier = modifier.padding(
            start = FlashSpacing.space8,
            bottom = FlashSpacing.space4,
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashAvatar(
            initials = message.senderInitials,
            seed = senderSeed,
            size = FlashDimensions.avatarXs,
        )
        FlashText(
            text = message.senderName,
            style = typography.captionEmphasis,
            // Task 7b / B4 (D5): per-chat accent takes precedence (Q2); otherwise avatar and sender
            // name share senderSeed so both come from the same palette family.
            color = nameColor,
        )
    }
}

@Composable
private fun FlashMessageTimestampRow(
    compact: Boolean = false,
    message: FlashMessageUi,
    modifier: Modifier = Modifier,
    deliveryStatus: (@Composable () -> Unit)? = null,
    onOpenActions: (() -> Unit)? = null,
    onOpenMessageInfo: (() -> Unit)? = null,
    onRetryMessage: ((String) -> Unit)? = null,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val haptics = rememberFlashHaptics()

    val timestampColor = if (message.isMine) {
        colors.chatTextTimestampOutgoing
    } else {
        colors.chatTextTimestamp
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val clock = if (compact && onOpenActions != null) {
            Modifier.clickable(
                role = Role.Button,
                onClickLabel = "Message options",
                onClick = {
                    haptics(FlashHaptic.Confirm)
                    onOpenActions()
                },
            )
        } else Modifier
        FlashText(
            text = message.timeLabel,
            modifier = clock,
            style = typography.numericDefault.copy(
                fontSize = 11.sp,
                lineHeight = 14.sp,
            ),
            color = timestampColor,
            maxLines = 1,
        )
        if (message.isMine) {
            Spacer(modifier = Modifier.padding(start = FlashSpacing.space4))
            // The badge (count + tick) is one tap target for Message Info; its visual size is unchanged, and the same
            // screen is always reachable from the message menu for anyone who cannot hit a badge this small.
            Row(
                modifier = if (onOpenMessageInfo != null) {
                    Modifier
                        .clip(RoundedCornerShape(FlashSpacing.space4))
                        .clickable(
                            onClickLabel = FlashMessageInfoMath.BADGE_ACTION_LABEL,
                            role = Role.Button,
                            onClick = {
                                haptics(FlashHaptic.Confirm)
                                onOpenMessageInfo()
                            },
                        )
                } else {
                    Modifier
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                groupDeliveryLabel(message.deliveredTo, message.deliveredTotal)?.let { label ->
                    FlashText(
                        text = label,
                        style = typography.metadataEmphasis,
                        color = timestampColor,
                        modifier = Modifier
                            .padding(end = FlashSpacing.space4)
                            .clearAndSetSemantics {
                                contentDescription = groupDeliveryAccessibilityText(
                                    message.deliveredTo,
                                    message.deliveredTotal,
                                ).orEmpty()
                            },
                    )
                }
                if (deliveryStatus != null) {
                    deliveryStatus()
                } else {
                    val status = message.deliveryStatus ?: com.transfer.flash.core.messaging.model.FlashMessageStatus.Read
                    FlashDeliveryStatusIcon(
                        status = status,
                        // FlashMessageFailedRetryRow immediately below owns the 48dp retry target.
                        onRetry = null,
                    )
                }
            }
        }
        if (!compact && onOpenActions != null) {
            Spacer(modifier = Modifier.width(FlashSpacing.space4))
            Box(
                modifier = Modifier
                    .size(width = 24.dp, height = FlashSpacing.space20)
                    .clip(CircleShape)
                    .clickable(
                        onClick = {
                            haptics(FlashHaptic.Confirm)
                            onOpenActions()
                        },
                        role = Role.Button,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                FlashIcon(
                    icon = FlashIcons.More,
                    contentDescription = "Message options",
                    size = 14.dp,
                    tint = timestampColor.copy(alpha = 0.7f),
                )
            }
        }
    }
}

@Composable
private fun FlashMessageFailedRetryRow(
    message: FlashMessageUi,
    onRetryMessage: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (!message.isMine ||
        message.deliveryStatus != com.transfer.flash.core.messaging.model.FlashMessageStatus.Failed ||
        onRetryMessage == null
    ) {
        return
    }
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val haptics = rememberFlashHaptics()
    Row(
        modifier = modifier
            .padding(top = FlashSpacing.space2),
        horizontalArrangement = Arrangement.End,
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = FlashDimensions.minTouchTarget)
                .clip(FlashShapes.chip)
                .clickable {
                    haptics(FlashHaptic.Confirm)
                    onRetryMessage(message.id)
                }
                .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space4)
                .semantics {
                    role = Role.Button
                    contentDescription = "Failed to send. Tap to retry."
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
        ) {
            FlashIcon(
                icon = FlashIcons.Retry,
                contentDescription = null,
                tint = colors.textError,
                size = FlashDimensions.iconSm,
            )
            FlashText(
                text = "Tap to retry",
                style = typography.metadataEmphasis,
                color = colors.textError,
            )
        }
    }
}

@Composable
private fun AttachmentCardItem(
    file: FlashFileAttachmentUi,
    isParentOutgoing: Boolean,
    onFileClick: (FlashFileAttachmentUi) -> Unit,
    onAcceptOffer: (FlashFileAttachmentUi) -> Unit,
    onDeclineOffer: (FlashFileAttachmentUi) -> Unit,
    onPauseTransfer: (FlashFileAttachmentUi) -> Unit,
    onResumeTransfer: (FlashFileAttachmentUi) -> Unit,
    onCancelTransfer: (FlashFileAttachmentUi) -> Unit,
    onOpenActions: () -> Unit,
    haptics: (FlashHaptic) -> Unit,
) {
    // Each closure forwards `file` itself, so the whole attachment is the key: the same transfer id is
    // re-emitted with a new transferStatus / localUri as it progresses, and a closure cached against
    // `file.id` alone kept dispatching the action with the attachment as it was when the card was first
    // composed (onActionClick branches on transferStatus). The data-class key still keeps the closure
    // across recompositions that do not change this attachment.
    val onCardClick = remember(file, onFileClick) { { onFileClick(file) } }
    val onActionClick = remember(file, onPauseTransfer, onResumeTransfer, onFileClick) {
        {
            if (file.transferStatus == FlashFileTransferStatus.Transferring) {
                onPauseTransfer(file)
            } else if (file.transferStatus == FlashFileTransferStatus.Paused || file.transferStatus == FlashFileTransferStatus.Failed) {
                onResumeTransfer(file)
            } else {
                onFileClick(file)
            }
        }
    }
    val onLongPress = remember(onOpenActions, haptics) {
        {
            haptics(FlashHaptic.Confirm)
            onOpenActions()
        }
    }
    val onAccept = remember(file, onAcceptOffer) { { onAcceptOffer(file) } }
    val onDecline = remember(file, onDeclineOffer) { { onDeclineOffer(file) } }
    val onPause = remember(file, onPauseTransfer) { { onPauseTransfer(file) } }
    val onResume = remember(file, onResumeTransfer) { { onResumeTransfer(file) } }
    val onCancel = remember(file, onCancelTransfer) { { onCancelTransfer(file) } }

    FlashFileMessageCard(
        attachment = file,
        isParentOutgoing = isParentOutgoing,
        onCardClick = onCardClick,
        onActionClick = onActionClick,
        onLongPress = onLongPress,
        onAccept = onAccept,
        onDecline = onDecline,
        onPause = onPause,
        onResume = onResume,
        onCancel = onCancel,
    )
}

@Composable
private fun VoiceCardItem(
    voice: FlashVoiceAttachmentUi,
    isParentOutgoing: Boolean,
    inSelectionMode: Boolean,
    // Compile repair, not part of OPT-O03-05's intent: every other bubble-level callable in this file
    // (FlashMessageBubble, FlashMessageBubbleUltraLow, lines 142/299/501) and FlashVoiceMessageCard
    // itself declare this as `() -> Unit` — the message id is already bound by the caller — so the
    // parameter had the wrong type and neither call site could compile.
    onSelectToggle: () -> Unit,
    onAcceptOffer: (FlashFileAttachmentUi) -> Unit,
    onResumeTransfer: (FlashFileAttachmentUi) -> Unit,
    onOpenActions: () -> Unit,
    haptics: (FlashHaptic) -> Unit,
) {
    // Keyed on the whole attachment for the same reason as AttachmentCardItem: onVoiceTransferAction
    // branches on voice.transferStatus, which changes under the same voice id as the message downloads.
    val onActionClick = remember(voice, onAcceptOffer, onResumeTransfer) {
        { onVoiceTransferAction(voice, onAcceptOffer, onResumeTransfer) }
    }
    val onLongPress = remember(onOpenActions, haptics) {
        {
            haptics(FlashHaptic.Confirm)
            onOpenActions()
        }
    }
    FlashVoiceMessageCard(
        attachment = voice,
        isParentOutgoing = isParentOutgoing,
        onCardClick = {},
        onActionClick = onActionClick,
        selectionMode = inSelectionMode,
        onSelectToggle = onSelectToggle,
        onLongPress = onLongPress,
    )
}

/** Concise group-delivery progress; invalid/absent aggregates render nothing. */
internal fun groupDeliveryLabel(deliveredTo: Int?, deliveredTotal: Int?): String? {
    if (deliveredTo == null || deliveredTotal == null || deliveredTotal <= 0) return null
    if (deliveredTo !in 0..deliveredTotal) return null
    return "$deliveredTo/$deliveredTotal"
}

/** Spoken equivalent of [groupDeliveryLabel], kept separate from the visual shorthand. */
internal fun groupDeliveryAccessibilityText(deliveredTo: Int?, deliveredTotal: Int?): String? =
    groupDeliveryLabel(deliveredTo, deliveredTotal)?.let {
        "Delivered to $deliveredTo of $deliveredTotal members"
    }

/**
 * Bubble silhouette for [message]'s position in its sender run (B1, ADR-388).
 *
 * Delegates to [FlashBubbleCorners.shapeFor] so non-tailed bubbles (`TOP`, `MIDDLE`, and all
 * `minimalChrome`/`ultraLowUi` bubbles) reuse pre-allocated `RoundedCornerShape` instances
 * (fast `Outline.Rounded` clip/border path) and only `SINGLE`/`BOTTOM` bubbles outside simple
 * modes use cached [com.transfer.flash.ui.theme.FlashBubbleShape] instances with inner-corner
 * continuity.
 */
private fun bubbleShapeFor(
    message: FlashMessageUi,
    minimalChrome: Boolean,
    ultraLowUi: Boolean = false,
): Shape = FlashBubbleCorners.shapeFor(
    position = message.groupPosition,
    outgoing = message.isMine,
    minimalChrome = minimalChrome,
    ultraLowUi = ultraLowUi,
)

@Preview(name = "Message Bubble - Selected", showBackground = true)
@Composable
private fun FlashMessageBubbleSelectedPreview() {
    FlashTheme {
        Column(
            modifier = Modifier.padding(FlashSpacing.space16),
            verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
        ) {
            FlashMessageBubble(
                message = FlashMessageUi(
                    id = "1",
                    senderName = "Alex Rivera",
                    senderInitials = "AR",
                    timeLabel = "10:30 AM",
                    text = "Selected message with pulse highlight",
                    isMine = true,
                ),
                onOpenActions = {},
                isSelected = true,
                inSelectionMode = true,
            )
        }
    }
}
