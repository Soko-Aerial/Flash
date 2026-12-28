package com.transfer.flash.ui.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.FlashMessageGroupPosition
import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.flashAnimateItem
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Conversation message list (UI-005 bubbles, UI-006 insertion, UI-007 selection).
 */
// BOLT: contentType isMine differentiation + initialMessageIds conversation reset to eliminate recomposition/layout jank in LazyColumn chat on low-end devices
@Composable
fun FlashMessageList(
    messages: List<FlashMessageUi>,
    onOpenMessageActions: (FlashMessageUi) -> Unit,
    modifier: Modifier = Modifier,
    selectedMessageIds: Set<String> = emptySet(),
    inSelectionMode: Boolean = false,
    onSelectToggle: (String) -> Unit = {},
    onToggleReaction: (messageId: String, emoji: String) -> Unit = { _, _ -> },
    onOpenReactionDetails: (FlashMessageUi, com.transfer.flash.core.messaging.model.FlashReaction?) -> Unit = { _, _ -> },
    onReplySwipe: (FlashMessageUi) -> Unit = {},
    onJumpToMessage: (String) -> Unit = {},
    onImageClick: (message: FlashMessageUi, index: Int) -> Unit = { _, _ -> },
    /** Task 7d (part two): a tile inside a folded album row was tapped. */
    onAlbumImageClick: (messages: List<FlashMessageUi>, index: Int) -> Unit = { _, _ -> },
    /** Task 7d (part two): a long press anywhere on an album row; the host opens actions for the newest photo. */
    onAlbumLongPress: (message: FlashMessageUi) -> Unit = {},
    /**
     * Task 7d (part two, F7): select or deselect **all** members of an album at once.
     *
     * The old path called the per-message toggle once per member, which emitted N state updates and
     * left the set half-toggled if a recomposition landed mid-loop. A set-level callback is one
     * update and cannot disagree with itself.
     */
    onSetAlbumSelected: (ids: List<String>, selected: Boolean) -> Unit = { _, _ -> },
    /**
     * T8: a tapped photo tile's window bounds, keyed by message id. The conversation screen stores
     * these so the viewer can open from the thumbnail; a missing entry falls back to a plain fade.
     */
    onImageBounds: (messageId: String, bounds: Rect) -> Unit = { _, _ -> },
    /**
     * T8: a row's window bounds, keyed by its row key (the first member's message id). Used by the
     * send morph and the reaction flight; a missing entry simply skips the animation.
     */
    onRowBounds: (rowKey: String, bounds: Rect) -> Unit = { _, _ -> },
    /** T8: the row currently hidden while its send-morph overlay is in flight. */
    morphTargetId: String? = null,
    /**
     * TGFIX-CHAT-05 / -09: the conversation's measured row and tile geometry. Every row registers
     * its bounds and members, every photo tile its `(message id, index)` and image id, and a row
     * that leaves the screen is forgotten. Null (the default) records nothing.
     */
    geometry: FlashChatGeometry? = null,
    /**
     * TGFIX-CHAT layout: the header and composer heights the list now draws behind. The list adds
     * them to [contentPadding] so the first and last rows still rest clear of the chrome, and the
     * floating pill sits above the composer rather than under it.
     */
    chromePadding: PaddingValues = PaddingValues(0.dp),
    onFileClick: (message: FlashMessageUi, file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = { _, _ -> },
    onAcceptOffer: (message: FlashMessageUi, file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = { _, _ -> },
    onDeclineOffer: (message: FlashMessageUi, file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = { _, _ -> },
    onPauseTransfer: (message: FlashMessageUi, file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = { _, _ -> },
    onResumeTransfer: (message: FlashMessageUi, file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = { _, _ -> },
    onCancelTransfer: (message: FlashMessageUi, file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi) -> Unit = { _, _ -> },
    highlightedMessageId: String? = null,
    peerTypingName: String? = null,
    incomingLook: FlashLookControls? = null,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(
        top = FlashSpacing.space12,
        bottom = FlashSpacing.space16,
    ),
    /** Group chats show sender headers; direct chats keep timestamps in-bubble (UI-005). */
    showSenderHeaders: Boolean = true,
    /** B5: whether double-tap quick reactions are permitted in this conversation. */
    reactionsAllowed: Boolean = true,
    /** Disable the B5 gesture without changing manual reactions. */
    doubleTapReact: Boolean = true,
    /** Size of message content in this conversation. */
    chatTextScale: FlashChatTextScale = FlashChatTextScale.Normal,
    /**
     * Task 7b: the optional per-conversation accent, already resolved for the active theme (see
     * [FlashConversationAccentMath]). It tints the group sender names and the incoming quoted-reply
     * bar/sender; body text, timestamps and the outgoing bubble are never tinted. Null (the
     * default) keeps today's rendering.
     */
    senderAccent: Color? = null,
    quoteBarAccent: Color? = null,
    quoteSenderAccent: Color? = null,
    /** UI-023: active in-chat search query — matching substrings are highlighted in bubbles. */
    searchQuery: String? = null,
    /**
     * UI-051: a tap on a sent message's delivery badge. Null (the default) leaves every badge inert; the list only offers
     * it on messages that pass [FlashMessageInfoMath.isAvailable].
     */
    onOpenMessageInfo: ((FlashMessageUi) -> Unit)? = null,
    /** ERROR-089: retry a failed outgoing message. */
    onRetryMessage: (String) -> Unit = {},
    /** Stop an outgoing radio message that is awaiting acknowledgement. */
    onStopRadioRetry: (String) -> Unit = {},
    /** UI-054 (O-14): join action triggered from an inline group invite card. */
    onJoinInvite: ((String) -> Unit)? = null,
    /** B6 (D7, Q3): callback when an inline message link span is tapped. */
    onLinkClick: ((FlashLinkify.LinkSpan) -> Unit)? = null,
    /** ADR-355: the app-wide chat wallpaper, painted behind the bubbles only. */
    wallpaper: FlashChatWallpaper = FlashChatWallpaper.Default,
    /** ADR-355: the "Yours" ground, only read when [wallpaper] is Custom. */
    wallpaperCustom: String = FlashChatWallpaper.DefaultCustomColour,
    wallpaperImage: androidx.compose.ui.graphics.ImageBitmap? = null,
    /** Scrollable top-of-conversation banners (e.g. group history card, hub notice) rendered inside the LazyColumn. */
    topBanners: (@Composable () -> Unit)? = null,
    /**
     * Stable identity of the conversation being rendered. Keeps initial message IDs, unseen counts,
     * scroll anchors, and paging state isolated per chat across history prepends.
     */
    conversationKey: String? = null,
    /**
     * Triggered when the viewport approaches the older-history edge so the host can request the
     * next page of local messages. Null leaves paging inert.
     */
    onLoadMoreHistory: (() -> Unit)? = null,
    /**
     * Optional host signal indicating whether older history may remain. Defaults to `true` so
     * callers that only provide [onLoadMoreHistory] still paginate and stop automatically once
     * prepends cease.
     */
    hasMoreHistory: Boolean = true,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val coroutineScope = rememberCoroutineScope()

    val stickThresholdPx = with(LocalDensity.current) { FlashDimensions.chatBottomStickThreshold.toPx() }
    val atBottom = remember(stickThresholdPx) {
        derivedStateOf {
            isAtBottom(
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                thresholdPx = stickThresholdPx,
            )
        }
    }

    // Task 7d (part two): one row per message today, except consecutive same-sender photos inside
    // the album window, which fold into one mosaic row. Built once per conversation snapshot.
    // TGFIX-CHAT-06 (ERROR-1091): the keyer keeps an album's key when its head photo is deleted or an
    // older page prepends onto it, so the lazy item (and its state, anchor and entrance) survives.
    val rowKeyer = remember(conversationKey) { FlashAlbumRowKeyer() }
    val rows = remember(messages, rowKeyer) { rowKeyer.assign(FlashAlbumMath.buildRows(messages)) }
    val orderedRows = rows.asReversed()
    val replySenderSeedsByMessageId = remember(messages, showSenderHeaders) {
        if (!showSenderHeaders) {
            emptyMap()
        } else {
            HashMap<String, String>(messages.size).apply {
                for (msg in messages) {
                    val seed = msg.senderId.ifBlank { msg.senderName }
                    if (seed.isNotBlank()) put(msg.id, seed)
                }
            }
        }
    }
    val useReverseLayout = FlashChatScrollMath.shouldUseReverseLayout(orderedRows.size)
    // The service row and typing indicator share a single leading slot, including scroll math.
    val hasTypingBubble = FlashChatScrollMath.hasTypingBubble(peerTypingName) || incomingLook != null
    // Task 7d: the outgoing-bubble gradient asks the list where a row sits in the viewport. One
    // anchor per list, shared by every row: it is a read-only view over `listState.layoutInfo`.
    val viewportAnchor = remember(listState) { FlashViewportAnchor() }
    // The rows before `itemsIndexed` (a banner and the typing bubble) shift every message's lazy
    // index; without this a row's anchor lookup misses and the bubble silently falls back to centre.
    val leadingListItemCount =
        (if (!useReverseLayout && topBanners != null) 1 else 0) +
            (if (hasTypingBubble) 1 else 0)

    // --- DT-05 / UI-021: stabilize initial/known IDs, unseen counter, and scroll anchor across prepends. ---
    val timelineTracker = remember(conversationKey) { FlashTimelineStateTracker() }
    val pagingTracker = remember(conversationKey) { FlashHistoryPagingTracker() }
    val anchorHolder = remember(conversationKey) { FlashScrollAnchorHolder() }

    val darkPhoto = FlashTheme.isDark
    val photoGround = remember(wallpaperCustom, wallpaper, darkPhoto) {
        if (wallpaper == FlashChatWallpaper.Custom && FlashPhoto.parse(wallpaperCustom) != null) {
            chatWallpaperGround(wallpaper, darkPhoto, wallpaperCustom)
        } else null
    }
    val timelineUpdate = remember(timelineTracker, messages) {
        val preMutationAtBottom = if (anchorHolder.settledMessages == null) true else anchorHolder.lastAnchorWasAtBottom
        pagingTracker.onMessagesObserved(messages)
        timelineTracker.onMessagesUpdated(
            messages = messages,
            wasAtBottom = preMutationAtBottom,
        )
    }
    val initialMessageIds = timelineTracker.initialMessageIds
    var unseenCount by remember(conversationKey) { mutableIntStateOf(0) }
    LaunchedEffect(timelineUpdate) {
        unseenCount = timelineUpdate.unseenCount
    }

    // F2 (review 2026-12-17): written when the composition is applied, not while it runs, so an abandoned composition
    // cannot leave `pending` ahead of `settled` and latch isMutating() true.
    SideEffect {
        anchorHolder.pendingMessages = messages
        anchorHolder.pendingHasTyping = hasTypingBubble
    }

    // Capture the live (messageId, pixelOffset) anchor while the list is settled so a subsequent
    // prepend or simultaneous prepend + tail arrival restores the exact reading position.
    LaunchedEffect(conversationKey, listState) {
        snapshotFlow {
            val firstIdx = listState.firstVisibleItemIndex
            val firstOffset = listState.firstVisibleItemScrollOffset
            val visibleKeys = listState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                (info.key as? String)?.takeUnless {
                    it == FLASH_TYPING_BUBBLE_KEY || it == FLASH_TOP_BANNERS_KEY
                }
            }
            Triple(firstIdx, firstOffset, visibleKeys)
        }.collect { (firstIdx, firstOffset, visibleKeys) ->
            if (!anchorHolder.isMutating()) {
                val atBottomNow = isAtBottom(firstIdx, firstOffset, stickThresholdPx)
                anchorHolder.lastAnchorWasAtBottom = atBottomNow
                val primaryKey = visibleKeys.firstOrNull()
                anchorHolder.lastAnchor = if (primaryKey != null) {
                    FlashScrollAnchor(
                        messageId = primaryKey,
                        scrollOffsetPx = firstOffset,
                        fallbackMessageIds = visibleKeys.drop(1),
                    )
                } else {
                    null
                }
            }
        }
    }

    LaunchedEffect(conversationKey, messages, hasTypingBubble) {
        val newTail = timelineUpdate.newTailMessage
        val preMutationAtBottom = anchorHolder.lastAnchorWasAtBottom
        val autoScrollNewTail = newTail != null &&
            shouldAutoScrollToNewMessage(isMine = newTail.isMine, atBottom = preMutationAtBottom)
        val decision = FlashChatScrollMath.settleDecision(
            autoScrollNewTail = autoScrollNewTail,
            autoScrollPending = anchorHolder.autoScrollPending,
            shouldRestoreAnchor = timelineUpdate.shouldRestoreAnchor,
        )
        if (decision == FlashScrollSettle.AutoScroll || decision == FlashScrollSettle.FinishAutoScroll) {
            // F1: a status, receipt or typing emission restarts this effect and cancels the scroll. The flag survives
            // the restart, so the next run finishes the scroll instead of restoring the pre-send anchor.
            anchorHolder.autoScrollPending = true
            val reachedBottom = try {
                if (motion.reduceMotion || decision == FlashScrollSettle.FinishAutoScroll) {
                    listState.scrollToItem(0)
                } else {
                    listState.animateScrollToItem(0)
                }
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Still active: a drag interrupted the animation, and the person's own scroll wins.
                if (!isActive) throw e
                false
            }
            anchorHolder.autoScrollPending = false
            if (reachedBottom) {
                timelineTracker.clearUnseen()
                unseenCount = 0
            }
        } else if (decision == FlashScrollSettle.RestoreAnchor) {
            val anchor = anchorHolder.lastAnchor
            if (anchor != null) {
                // Task 7d (part two): an album row holds several messages, so the saved anchor is
                // resolved through the rows. `resolveAnchorLazyIndex` is kept untouched for the
                // one-message-per-row contract its own tests pin.
                val anchorRowIndex = FlashAlbumMath.rowIndexForAnyMessage(
                    rows = orderedRows,
                    messageIds = listOf(anchor.messageId) + anchor.fallbackMessageIds,
                )
                val expectedIndex = if (anchorRowIndex >= 0) {
                    FlashChatScrollMath.targetScrollIndex(anchorRowIndex, hasTypingBubble)
                } else {
                    -1
                }
                if (expectedIndex >= 0 &&
                    (listState.firstVisibleItemIndex != expectedIndex ||
                        listState.firstVisibleItemScrollOffset != anchor.scrollOffsetPx)
                ) {
                    listState.scrollToItem(expectedIndex, anchor.scrollOffsetPx)
                }
            }
        }
        anchorHolder.settledMessages = messages
        anchorHolder.settledHasTyping = hasTypingBubble
        val settledAtBottom = isAtBottom(
            firstVisibleItemIndex = listState.firstVisibleItemIndex,
            firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
            thresholdPx = stickThresholdPx,
        )
        anchorHolder.lastAnchorWasAtBottom = settledAtBottom
        val settledKeys = listState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
            (info.key as? String)?.takeUnless {
                it == FLASH_TYPING_BUBBLE_KEY || it == FLASH_TOP_BANNERS_KEY
            }
        }
        anchorHolder.lastAnchor = settledKeys.firstOrNull()?.let { primary ->
            FlashScrollAnchor(
                messageId = primary,
                scrollOffsetPx = listState.firstVisibleItemScrollOffset,
                fallbackMessageIds = settledKeys.drop(1),
            )
        }
    }

    LaunchedEffect(atBottom.value) {
        if (atBottom.value) {
            timelineTracker.clearUnseen()
            unseenCount = 0
        }
    }

    // --- OP-01 / CH-10: paginate near the older-history viewport edge with dedupe, exhaustion stop & chat-switch cancel. ---
    val latestOnLoadMoreHistory by rememberUpdatedState(onLoadMoreHistory)
    val currentMessageCount by rememberUpdatedState(orderedRows.size)
    val currentHasTypingBubble by rememberUpdatedState(hasTypingBubble)
    val nearOldestEdge by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            FlashChatScrollMath.shouldRequestMoreHistory(
                lastVisibleItemIndex = lastVisible,
                totalMessageCount = currentMessageCount,
                hasTypingBubble = currentHasTypingBubble,
            )
        }
    }
    val currentHeadId = messages.firstOrNull()?.id
    LaunchedEffect(
        conversationKey,
        nearOldestEdge,
        hasMoreHistory,
        currentHeadId,
        onLoadMoreHistory != null,
    ) {
        val loadMore = latestOnLoadMoreHistory ?: return@LaunchedEffect
        if (!hasMoreHistory || !nearOldestEdge || currentHeadId == null) return@LaunchedEffect
        if (!pagingTracker.tryBeginRequest(currentHeadId)) return@LaunchedEffect
        loadMore()
    }

    // OPT-O24-04: Auto-scroll to tail when keyboard (IME) opens while user is viewing the latest messages.
    // Compile repair: `WindowInsets.isImeVisible` is an Android-only API in Compose Multiplatform 1.9.3
    // (the desktop artifact does not contain it), so the module compiled for Android and not for JVM.
    // The signal now comes from the `flashImeVisible()` seam, which is the platform's own flag on
    // Android and always false on desktop. `atBottom.value` is the guard, unchanged — a user scrolled
    // up in history is not moved.
    val isImeUp = flashImeVisible()
    LaunchedEffect(isImeUp) {
        if (isImeUp && atBottom.value) {
            if (motion.reduceMotion) {
                listState.scrollToItem(0)
            } else {
                listState.animateScrollToItem(0)
            }
        }
    }

    // BOLT: Hoist list-level callback State objects out of LazyColumn itemsIndexed to avoid State allocations per visible item during scroll
    val currentOnOpenMessageActions by rememberUpdatedState(onOpenMessageActions)
    val currentOnSelectToggle by rememberUpdatedState(onSelectToggle)
    val currentOnToggleReaction by rememberUpdatedState(onToggleReaction)
    val currentOnOpenReactionDetails by rememberUpdatedState(onOpenReactionDetails)
    val currentOnReplySwipe by rememberUpdatedState(onReplySwipe)
    val currentOnImageClick by rememberUpdatedState(onImageClick)
    val currentOnAlbumImageClick by rememberUpdatedState(onAlbumImageClick)
    val currentOnAlbumLongPress by rememberUpdatedState(onAlbumLongPress)
    val currentOnSetAlbumSelected by rememberUpdatedState(onSetAlbumSelected)
    val currentOnImageBounds by rememberUpdatedState(onImageBounds)
    val currentOnRowBounds by rememberUpdatedState(onRowBounds)
    val currentOnFileClick by rememberUpdatedState(onFileClick)
    val currentOnAcceptOffer by rememberUpdatedState(onAcceptOffer)
    val currentOnDeclineOffer by rememberUpdatedState(onDeclineOffer)
    val currentOnPauseTransfer by rememberUpdatedState(onPauseTransfer)
    val currentOnResumeTransfer by rememberUpdatedState(onResumeTransfer)
    val currentOnCancelTransfer by rememberUpdatedState(onCancelTransfer)
    val currentOnOpenMessageInfo by rememberUpdatedState(onOpenMessageInfo)
    val currentOnRetryMessage by rememberUpdatedState(onRetryMessage)
    val currentOnStopRadioRetry by rememberUpdatedState(onStopRadioRetry)
    val currentOnJoinInvite by rememberUpdatedState(onJoinInvite)
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)
    val messageInfoOffered = onOpenMessageInfo != null

    CompositionLocalProvider(LocalFlashChatTextScale provides chatTextScale) {
        Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .flashChatWallpaper(wallpaper, wallpaperCustom, wallpaperImage)
                .padding(horizontal = FlashSpacing.space12),
            state = listState,
            contentPadding = flashListContentPadding(
                contentPadding,
                chromePadding,
                androidx.compose.ui.platform.LocalLayoutDirection.current,
            ),
            reverseLayout = useReverseLayout,
        ) {
        if (!useReverseLayout && topBanners != null) {
            item(key = FLASH_TOP_BANNERS_KEY, contentType = "topBanners") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = FlashSpacing.space12),
                ) {
                    topBanners()
                }
            }
        }

        val typingName = peerTypingName
        if (hasTypingBubble) {
            item(key = FLASH_TYPING_BUBBLE_KEY, contentType = "typingBubble") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = FlashSpacing.space8),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    androidx.compose.foundation.layout.Column {
                        incomingLook?.let { FlashLookServiceRow(it) }
                        if (typingName != null && typingName.isNotBlank()) FlashTypingBubble(peerName = typingName)
                    }
                }
            }
        }

        itemsIndexed(
            items = orderedRows,
            key = { _, row -> row.key },
            contentType = { _, row -> flashRowContentType(row) },
        ) { layoutIndex, row ->
            val message = row.representative
            // TGFIX-CHAT-06: "newly arrived", not "new key". A row plays the entrance only when it is
            // the newest row AND neither its key nor any member was on screen before: a photo that
            // folds into a visible album, a head deletion and an older-page prepend never replay it.
            val animateEnter = shouldAnimateMessageEnter(
                messageId = row.key,
                layoutIndex = layoutIndex,
                initialMessageIds = initialMessageIds,
            ) && FlashAlbumMath.isNewArrival(row, initialMessageIds)
            // Only the row actually playing the entrance needs a render node. Every other row's
            // progress is pinned at 1f, so the layer they all used to get was an identity transform:
            // one render node, one offscreen-capable layer and one save/restore per visible row per
            // frame, for nothing. Under reduce-motion or the ultra-low tier no row animates.
            val entering = animateEnter && !motion.reduceMotion && !FlashTheme.ultraLowUi
            val enterProgress by rememberRowEnterProgress(animate = entering)
            val memberIds = remember(row) { row.messages.map { it.id } }
            if (geometry != null) {
                // A row leaving the screen takes its geometry with it, so a reaction flight or a
                // viewer dismiss never aims at a stale rectangle (TGFIX-CHAT-09).
                DisposableEffect(geometry, row.key) {
                    onDispose { geometry.forgetRow(row.key) }
                }
            }

            val spacingBelow = when (row.groupPosition) {
                FlashMessageGroupPosition.TOP,
                FlashMessageGroupPosition.MIDDLE,
                -> FlashSpacing.space2

                FlashMessageGroupPosition.BOTTOM,
                FlashMessageGroupPosition.SINGLE,
                -> FlashSpacing.space8
            }

            val isSelected = row.messages.any { it.id in selectedMessageIds }
            val isHighlighted = row.messages.any { it.id == highlightedMessageId }

            Column(modifier = Modifier.then(flashAnimateItem(motion))) {
                row.daySeparator?.let { label ->
                    FlashDaySeparator(label = label, photoGround = photoGround)
                }

                val rowModifier = Modifier
                    .padding(bottom = spacingBelow)
                    .onGloballyPositioned {
                        val bounds = it.boundsInWindow()
                        geometry?.putRow(row.key, memberIds, bounds)
                        currentOnRowBounds(row.key, bounds)
                    }
                    .then(
                        if (morphTargetId != null && row.key == morphTargetId) {
                            Modifier.alpha(0f)
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        if (entering) {
                            Modifier.graphicsLayer {
                                alpha = enterProgress
                                if (message.isMine) {
                                    // Outgoing spring launch: originates from bottom-right (send button)
                                    translationY = (1f - enterProgress) * (size.height / 2.5f)
                                    translationX = (1f - enterProgress) * 32f
                                    val s = 0.85f + (0.15f * enterProgress)
                                    scaleX = s
                                    scaleY = s
                                } else {
                                    // Incoming entrance: subtle downward drift and scale settle
                                    translationY = (1f - enterProgress) * (size.height / 5f)
                                    val s = 0.95f + (0.05f * enterProgress)
                                    scaleX = s
                                    scaleY = s
                                }
                            }
                        } else {
                            Modifier
                        },
                    )

                if (row.isAlbum) {
                    // Task 7d (part two): one mosaic bubble, one timestamp, one reaction dock. Every
                    // action names the newest photo (see FlashMessageAlbumRow) except a tile tap,
                    // which opens the photo that was actually tapped.
                    FlashMessageAlbumRow(
                        row = row,
                        selectionActive = inSelectionMode,
                        selected = isSelected,
                        onImageClick = { members, index -> currentOnAlbumImageClick(members, index) },
                        onLongPress = { albumMessage -> currentOnAlbumLongPress(albumMessage) },
                        onToggleReaction = { messageId, emoji -> currentOnToggleReaction(messageId, emoji) },
                        onOpenReactionDetails = { albumMessage, reaction ->
                            currentOnOpenReactionDetails(albumMessage, reaction)
                        },
                        onToggleSelectionForAlbum = if (inSelectionMode) {
                            { ids -> currentOnSetAlbumSelected(ids, ids.none { it in selectedMessageIds }) }
                        } else {
                            null
                        },
                        suppressSenderHeader = !showSenderHeaders,
                        senderAccent = senderAccent,
                        onTileBounds = { index, bounds ->
                            row.messages.getOrNull(index)?.let { member ->
                                geometry?.putTile(member.id, 0, member.images.firstOrNull()?.id, bounds)
                                currentOnImageBounds(member.id, bounds)
                            }
                        },
                        onReplySwipe = { albumMessage -> currentOnReplySwipe(albumMessage) },
                        isHighlighted = isHighlighted,
                        viewportAnchor = viewportAnchor,
                        layoutIndex = leadingListItemCount + layoutIndex,
                        modifier = rowModifier,
                    )
                } else {
                    // BOLT: Key callback lambdas on message.id rather than message instance and capture currentMessage via rememberUpdatedState to prevent lambda allocations per visible item on every progress/status update
                    val currentMessage by rememberUpdatedState(message)
                    val onOpenActions = remember(row.key) { { currentOnOpenMessageActions(currentMessage) } }
                    val onSelectToggleLambda = remember(row.key) { { currentOnSelectToggle(message.id) } }
                    val onToggleReactionLambda = remember(row.key) { { emoji: String -> currentOnToggleReaction(message.id, emoji) } }
                    val onQuickReactLambda = remember(row.key) { { currentOnToggleReaction(message.id, FlashQuickReaction.EMOJI) } }
                    val onOpenReactionDetailsLambda = remember(row.key) { { reaction: com.transfer.flash.core.messaging.model.FlashReaction? -> currentOnOpenReactionDetails(currentMessage, reaction) } }
                    val onReplySwipeLambda = remember(row.key) { { currentOnReplySwipe(currentMessage) } }
                    val onImageClickLambda = remember(row.key) { { index: Int, _: Any -> currentOnImageClick(currentMessage, index) } }
                    val onFileClickLambda = remember(row.key) { { file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi -> currentOnFileClick(currentMessage, file) } }
                    val onAcceptOfferLambda = remember(row.key) { { file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi -> currentOnAcceptOffer(currentMessage, file) } }
                    val onDeclineOfferLambda = remember(row.key) { { file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi -> currentOnDeclineOffer(currentMessage, file) } }
                    val onPauseTransferLambda = remember(row.key) { { file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi -> currentOnPauseTransfer(currentMessage, file) } }
                    val onResumeTransferLambda = remember(row.key) { { file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi -> currentOnResumeTransfer(currentMessage, file) } }
                    val onCancelTransferLambda = remember(row.key) { { file: com.transfer.flash.core.messaging.model.FlashFileAttachmentUi -> currentOnCancelTransfer(currentMessage, file) } }
                    val onRetryMessageLambda = remember(row.key) { { _: String -> currentOnRetryMessage(message.id) } }
                    val onStopRadioRetryLambda = remember(row.key) { { currentOnStopRadioRetry(message.id) } }
                    val onOpenMessageInfoLambda = remember(row.key) { { currentOnOpenMessageInfo?.invoke(currentMessage); Unit } }

                    FlashMessageBubble(
                        message = message,
                        onOpenActions = onOpenActions,
                        isSelected = isSelected,
                        inSelectionMode = inSelectionMode,
                        onSelectToggle = onSelectToggleLambda,
                        onToggleReaction = onToggleReactionLambda,
                        onQuickReact = onQuickReactLambda,
                        reactionsAllowed = reactionsAllowed,
                        doubleTapReact = doubleTapReact,
                        onOpenReactionDetails = onOpenReactionDetailsLambda,
                        onReplySwipe = onReplySwipeLambda,
                        onJumpToMessage = onJumpToMessage,
                        onImageClick = onImageClickLambda,
                        onFileClick = onFileClickLambda,
                        onAcceptOffer = onAcceptOfferLambda,
                        onDeclineOffer = onDeclineOfferLambda,
                        onPauseTransfer = onPauseTransferLambda,
                        onResumeTransfer = onResumeTransferLambda,
                        onCancelTransfer = onCancelTransferLambda,
                        onOpenMessageInfo = if (messageInfoOffered && FlashMessageInfoMath.isAvailable(message)) onOpenMessageInfoLambda else null,
                        onRetryMessage = onRetryMessageLambda,
                        onStopRadioRetry = onStopRadioRetryLambda,
                        onJoinInvite = currentOnJoinInvite,
                        onLinkClick = currentOnLinkClick,
                        isHighlighted = isHighlighted,
                        searchQuery = searchQuery,
                        suppressSenderHeader = !showSenderHeaders,
                        senderAccent = senderAccent,
                        quoteBarAccent = quoteBarAccent,
                        quoteSenderAccent = quoteSenderAccent,
                        quoteSenderSeed = message.replyTo?.messageId?.let { replySenderSeedsByMessageId[it] },
                        viewportAnchor = viewportAnchor,
                        layoutIndex = leadingListItemCount + layoutIndex,
                        // TGFIX-CHAT-05: every tile keeps its index. Tile 0 reports under the message
                        // id (the historical key); every tile also reports under its image id, so a
                        // multi-photo message's tiles no longer overwrite each other.
                        onTileBounds = { index, bounds ->
                            val imageId = message.images.getOrNull(index)?.id
                            geometry?.putTile(message.id, index, imageId, bounds)
                            if (index == 0) currentOnImageBounds(message.id, bounds)
                            if (imageId != null && imageId != message.id) currentOnImageBounds(imageId, bounds)
                        },
                        modifier = rowModifier,
                    )
                }
            }
        }

        if (useReverseLayout && topBanners != null) {
            item(key = FLASH_TOP_BANNERS_KEY, contentType = "topBanners") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = FlashSpacing.space12),
                ) {
                    topBanners()
                }
            }
        }
    }

        // UI-021 / UI-022 floating "new messages" jump pill (bottom-center, above composer).
        AnimatedVisibility(
            visible = FlashChatScrollMath.shouldShowNewMessagesPill(unseenCount),
            enter = fadeIn(motion.tweenNormalSpec()) +
                slideInVertically(motion.tweenNormalSpec()) { fullHeight -> fullHeight / 4 },
            exit = fadeOut(motion.tweenFastSpec()),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(chromePadding)
                .padding(bottom = FlashSpacing.space16),
        ) {
            FlashNewMessagesPill(
                count = unseenCount,
                onClick = {
                    coroutineScope.launch {
                        if (motion.reduceMotion) {
                            listState.scrollToItem(0)
                        } else {
                            listState.animateScrollToItem(0)
                        }
                        unseenCount = 0
                    }
                },
            )
        }
        }
    }
}

@Composable
private fun FlashDaySeparator(
    label: String,
    photoGround: androidx.compose.ui.graphics.Color?,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val outline = if (photoGround == null) colors.borderSubtle else {
        if (com.transfer.flash.ui.theme.FlashContrast.ratio(photoGround, Color.Black) >= 3f) Color.Black
        else Color.White
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = FlashSpacing.space4, bottom = FlashSpacing.space12)
            .clearAndSetSemantics {
                heading()
                contentDescription = daySeparatorContentDescription(label)
            },
        contentAlignment = Alignment.Center,
    ) {
        FlashText(
            text = label,
            style = FlashTheme.typography.metadataEmphasis,
            color = if (photoGround == null) colors.textTertiary else colors.textPrimary,
            modifier = Modifier
                .clip(FlashShapes.avatar)
                .background(FlashTheme.colors.backgroundSurface)
                .border(
                    FlashDimensions.borderHairline,
                    outline,
                    FlashShapes.avatar,
                )
                .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space4),
        )
    }
}

internal fun flashMessageKey(message: FlashMessageUi): String = message.id

// OPT-O04-06: Distinguish items with day separators in contentType to prevent slot reuse height mismatches and scroll hitching
internal fun flashMessageContentType(message: FlashMessageUi): String {
    val base = when {
        message.callEvent != null -> if (message.isMine) "callEvent_out" else "callEvent_in"
        message.images.isNotEmpty() -> if (message.isMine) "image_out" else "image_in"
        message.voiceAttachments.isNotEmpty() -> if (message.isMine) "voice_out" else "voice_in"
        message.fileAttachments.isNotEmpty() -> if (message.isMine) "file_out" else "file_in"
        else -> if (message.isMine) "text_out" else "text_in"
    }
    return if (message.daySeparator != null) "${base}_sep" else base
}

/**
 * Task 7d (part two): the lazy-list content type of a row.
 *
 * An album gets its own two types (`album_out`/`album_in`) so the lazy list never reuses a
 * single-message slot for a 3-tile mosaic, and the day-separator suffix still applies — both are
 * height-affecting, exactly like [flashMessageContentType]. A single-message row delegates, so today's
 * types are unchanged.
 */
internal fun flashRowContentType(row: FlashMessageRow): String =
    if (row.isAlbum) {
        val base = if (row.isMine) "album_out" else "album_in"
        if (row.daySeparator != null) "${base}_sep" else base
    } else {
        // Single rows already carry their own `_sep` suffix; appending another here produced
        // `image_in_sep_sep` and re-created the slot-reuse bug OPT-O04-06 guards against.
        flashMessageContentType(row.representative)
    }

internal fun daySeparatorContentDescription(label: String): String = "Messages from $label"

/**
 * UI-022 Floating "N new messages" pill — accent surface with a down-chevron
 * (Flash-owned back glyph rotated −90°; no new icon needed).
 */
@Composable
internal fun FlashNewMessagesPill(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography

    Row(
        modifier = modifier
            .clip(FlashShapes.avatar)
            .background(colors.accentFill)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "Jump to " + FlashChatScrollMath.pillLabel(count)
                // UI-038: unseen counter updates while the pill is visible — announce politely.
                liveRegion = LiveRegionMode.Polite
            }
            .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
    ) {
        FlashIcon(
            icon = FlashIcons.Back,
            contentDescription = null,
            tint = colors.onAccentFill,
            size = FlashDimensions.iconSm,
            modifier = Modifier.graphicsLayer { rotationZ = -90f },
        )
        FlashText(
            text = FlashChatScrollMath.pillLabel(count),
            style = typography.metadataEmphasis,
            color = colors.onAccentFill,
        )
    }
}

/** Pure scroll math for the conversation list (UI-021 / UI-022). Unit-tested. */
object FlashChatScrollMath {
    /**
     * F1: a new tail that qualifies scrolls to it; otherwise a scroll an effect restart cancelled is finished, and
     * only when neither applies is the reading anchor restored. Restoring while a scroll to the newest message was
     * pending pushed the message the person just sent off screen.
     */
    internal fun settleDecision(
        autoScrollNewTail: Boolean,
        autoScrollPending: Boolean,
        shouldRestoreAnchor: Boolean,
    ): FlashScrollSettle = when {
        autoScrollNewTail -> FlashScrollSettle.AutoScroll
        autoScrollPending -> FlashScrollSettle.FinishAutoScroll
        shouldRestoreAnchor -> FlashScrollSettle.RestoreAnchor
        else -> FlashScrollSettle.None
    }

    /** Counter transition for one list update. Own sends auto-scroll → reset; at bottom → reset. */
    fun nextUnseenCount(
        current: Int,
        isNewTailMessage: Boolean,
        wasAtBottom: Boolean,
        isMine: Boolean,
    ): Int = when {
        wasAtBottom || isMine -> 0
        isNewTailMessage -> current + 1
        else -> current
    }

    /** A tail-id change is an arrival; reaction/edit updates keep ids stable. */
    fun isNewTailMessage(previousTailId: String?, currentTailId: String?): Boolean =
        previousTailId != currentTailId && currentTailId != null

    fun shouldShowNewMessagesPill(unseenCount: Int): Boolean = unseenCount > 0

    fun pillLabel(count: Int): String =
        "$count new message${if (count == 1) "" else "s"}"

    /** Whether the typing indicator bubble is prepended to the reversed messages list. */
    fun hasTypingBubble(peerTypingName: String?): Boolean = peerTypingName != null

    /** Reverse layout anchors newest messages at the bottom, while empty threads align top banners at the top. */
    fun shouldUseReverseLayout(messageCount: Int): Boolean = messageCount > 0

    /** Offset added to message indices in LazyColumn to account for extra prepended items (such as the typing bubble). */
    fun messageListIndexOffset(hasTypingBubble: Boolean): Int = if (hasTypingBubble) 1 else 0

    /** The target index in LazyColumn when scrolling to a message in the reversed list. */
    fun targetScrollIndex(messageIndexInReversedList: Int, hasTypingBubble: Boolean): Int =
        if (messageIndexInReversedList >= 0) {
            messageIndexInReversedList + messageListIndexOffset(hasTypingBubble)
        } else -1

    /** Number of items from the oldest loaded message that triggers next-page preload (CH-10). */
    const val OLDEST_HISTORY_PRELOAD_DISTANCE: Int = 15

    /** True when the viewport is within [preloadDistance] items of the oldest loaded message. */
    fun shouldRequestMoreHistory(
        lastVisibleItemIndex: Int,
        totalMessageCount: Int,
        hasTypingBubble: Boolean,
        preloadDistance: Int = OLDEST_HISTORY_PRELOAD_DISTANCE,
    ): Boolean {
        if (totalMessageCount <= 0 || lastVisibleItemIndex < 0) return false
        val oldestMessageLazyIndex = messageListIndexOffset(hasTypingBubble) + totalMessageCount - 1
        return lastVisibleItemIndex >= (oldestMessageLazyIndex - preloadDistance).coerceAtLeast(0)
    }

    /** Resolves a saved [FlashScrollAnchor] (or its first surviving fallback) to a LazyColumn index. */
    internal fun resolveAnchorLazyIndex(
        anchor: FlashScrollAnchor,
        orderedMessages: List<FlashMessageUi>,
        hasTypingBubble: Boolean,
    ): Int {
        val directIdx = orderedMessages.indexOfFirst { it.id == anchor.messageId }
        if (directIdx >= 0) return targetScrollIndex(directIdx, hasTypingBubble)
        for (fallbackId in anchor.fallbackMessageIds) {
            val fallbackIdx = orderedMessages.indexOfFirst { it.id == fallbackId }
            if (fallbackIdx >= 0) return targetScrollIndex(fallbackIdx, hasTypingBubble)
        }
        return -1
    }
}

private const val FLASH_TOP_BANNERS_KEY = "flash_top_banners"
private const val FLASH_TYPING_BUBBLE_KEY = "flash_typing_bubble"

private class FlashScrollAnchorHolder {
    var pendingMessages: List<FlashMessageUi>? = null
    var pendingHasTyping: Boolean = false
    var settledMessages: List<FlashMessageUi>? = null
    var settledHasTyping: Boolean = false
    var lastAnchor: FlashScrollAnchor? = null
    var lastAnchorWasAtBottom: Boolean = true

    /** F1: a scroll to the newest message started and has not finished yet (an effect restart cancelled it). */
    var autoScrollPending: Boolean = false

    fun isMutating(): Boolean =
        pendingMessages !== settledMessages || pendingHasTyping != settledHasTyping
}

internal data class FlashScrollAnchor(
    val messageId: String,
    val scrollOffsetPx: Int,
    val fallbackMessageIds: List<String> = emptyList(),
)

internal data class FlashTimelineUpdate(
    val unseenCount: Int,
    val newTailMessage: FlashMessageUi?,
    val shouldRestoreAnchor: Boolean,
)

/**
 * Tracks initial/historical vs tail-arrival classification and unseen count for one conversation,
 * keeping [initialMessageIds] and [previousTailId] stable across older-page prepends (DT-05).
 */
internal class FlashTimelineStateTracker {
    val initialMessageIds: MutableSet<String> = HashSet()
    private val knownIds: MutableSet<String> = HashSet()
    var previousHeadId: String? = null
        private set
    var previousTailId: String? = null
        private set
    var unseenCount: Int = 0
        private set
    private var baselineSeeded: Boolean = false

    private var lastInput: List<FlashMessageUi>? = null
    private var lastWasAtBottom: Boolean = false
    private var lastUpdate: FlashTimelineUpdate? = null

    fun reset() {
        initialMessageIds.clear()
        knownIds.clear()
        previousHeadId = null
        previousTailId = null
        unseenCount = 0
        baselineSeeded = false
        lastInput = null
        lastUpdate = null
    }

    fun clearUnseen() {
        unseenCount = 0
    }

    /**
     * F2 (review 2026-12-17): called from a `remember` calculation, which Compose may run again for the same list when a
     * composition is retried. The same list answers the same update instead of finding its arrival already known.
     */
    fun onMessagesUpdated(
        messages: List<FlashMessageUi>,
        wasAtBottom: Boolean,
    ): FlashTimelineUpdate {
        val cached = lastUpdate
        if (cached != null && messages === lastInput && wasAtBottom == lastWasAtBottom) return cached
        return computeUpdate(messages, wasAtBottom).also {
            lastInput = messages
            lastWasAtBottom = wasAtBottom
            lastUpdate = it
        }
    }

    private fun computeUpdate(
        messages: List<FlashMessageUi>,
        wasAtBottom: Boolean,
    ): FlashTimelineUpdate {
        if (messages.isEmpty()) {
            if (baselineSeeded) {
                unseenCount = 0
            }
            return FlashTimelineUpdate(
                unseenCount = unseenCount,
                newTailMessage = null,
                shouldRestoreAnchor = false,
            )
        }

        if (!baselineSeeded) {
            seedBaseline(messages)
            return FlashTimelineUpdate(
                unseenCount = 0,
                newTailMessage = null,
                shouldRestoreAnchor = false,
            )
        }

        val hasAnyKnown = messages.any { it.id in knownIds }
        if (!hasAnyKnown) {
            reset()
            seedBaseline(messages)
            return FlashTimelineUpdate(
                unseenCount = 0,
                newTailMessage = null,
                shouldRestoreAnchor = false,
            )
        }

        val firstKnownIndex = messages.indexOfFirst { it.id in knownIds }
        if (firstKnownIndex > 0) {
            for (i in 0 until firstKnownIndex) {
                val id = messages[i].id
                initialMessageIds.add(id)
                knownIds.add(id)
            }
        }

        val lastKnownIndex = messages.indexOfLast { it.id in knownIds }
        var newTailMessage: FlashMessageUi? = null
        if (lastKnownIndex >= 0 && lastKnownIndex < messages.lastIndex) {
            for (i in (lastKnownIndex + 1)..messages.lastIndex) {
                val arrival = messages[i]
                if (knownIds.add(arrival.id)) {
                    newTailMessage = arrival
                    unseenCount = FlashChatScrollMath.nextUnseenCount(
                        current = unseenCount,
                        isNewTailMessage = true,
                        wasAtBottom = wasAtBottom,
                        isMine = arrival.isMine,
                    )
                }
            }
        }

        if (wasAtBottom) {
            unseenCount = 0
        }

        previousHeadId = messages.first().id
        previousTailId = messages.last().id

        val willAutoScrollToBottom = newTailMessage != null &&
            shouldAutoScrollToNewMessage(isMine = newTailMessage.isMine, atBottom = wasAtBottom)

        return FlashTimelineUpdate(
            unseenCount = unseenCount,
            newTailMessage = newTailMessage,
            shouldRestoreAnchor = !wasAtBottom && !willAutoScrollToBottom,
        )
    }

    private fun seedBaseline(messages: List<FlashMessageUi>) {
        baselineSeeded = true
        for (message in messages) {
            initialMessageIds.add(message.id)
            knownIds.add(message.id)
        }
        previousHeadId = messages.first().id
        previousTailId = messages.last().id
        unseenCount = 0
    }
}

/**
 * Deduplicates history-paging requests per oldest [headId] and stops requesting once a page
 * request finishes without advancing the oldest message (history exhausted).
 */
internal class FlashHistoryPagingTracker {
    private var inFlightForHeadId: String? = null
    private var exhaustedForHeadId: String? = null

    fun reset() {
        inFlightForHeadId = null
        exhaustedForHeadId = null
    }

    fun onMessagesObserved(messages: List<FlashMessageUi>) {
        if (messages.isEmpty()) {
            reset()
            return
        }
        val currentHeadId = messages.first().id
        val inFlight = inFlightForHeadId
        if (inFlight != null && currentHeadId != inFlight) {
            inFlightForHeadId = null
            exhaustedForHeadId = null
        } else if (exhaustedForHeadId != null && currentHeadId != exhaustedForHeadId) {
            exhaustedForHeadId = null
        }
    }

    fun tryBeginRequest(headId: String?): Boolean {
        if (headId == null) return false
        if (inFlightForHeadId == headId || exhaustedForHeadId == headId) return false
        inFlightForHeadId = headId
        return true
    }

    fun markExhaustedIfStillWaiting(headId: String?) {
        if (headId != null && inFlightForHeadId == headId) {
            inFlightForHeadId = null
            exhaustedForHeadId = headId
        }
    }
}

internal fun shouldAnimateMessageEnter(
    messageId: String,
    layoutIndex: Int,
    initialMessageIds: Set<String>,
): Boolean {
    if (messageId in initialMessageIds) return false
    return layoutIndex == 0
}

/** F1: what the settle effect does after the thread changed. */
internal enum class FlashScrollSettle { AutoScroll, FinishAutoScroll, RestoreAnchor, None }

internal fun shouldAutoScrollToNewMessage(
    isMine: Boolean,
    atBottom: Boolean,
): Boolean {
    return isMine || atBottom
}

internal fun isAtBottom(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    thresholdPx: Float,
): Boolean {
    if (firstVisibleItemIndex != 0) return false
    return firstVisibleItemScrollOffset <= thresholdPx
}

/**
 * TGFIX-CHAT layout: the list's own breathing room plus the chrome it draws behind. Only the vertical
 * chrome is added; horizontal chrome padding (none today) is ignored on purpose because the list
 * already pads itself horizontally.
 */
internal fun flashListContentPadding(
    base: PaddingValues,
    chrome: PaddingValues,
    layoutDirection: androidx.compose.ui.unit.LayoutDirection = androidx.compose.ui.unit.LayoutDirection.Ltr,
): PaddingValues =
    // F7 (review 2026-12-17): start and end read in the screen's direction, so an asymmetric base pads the right side
    // in a right-to-left locale.
    PaddingValues(
        start = base.calculateStartPadding(layoutDirection),
        end = base.calculateEndPadding(layoutDirection),
        top = base.calculateTopPadding() + chrome.calculateTopPadding(),
        bottom = base.calculateBottomPadding() + chrome.calculateBottomPadding(),
    )

/**
 * TGFIX-CHAT polish: the new-row entrance on a spring (slide + fade + a slight settle) instead of a
 * fixed tween, so a burst of arrivals reads as physical rather than scheduled. Pinned at 1f when
 * [animate] is false, which is every row but a genuinely new newest one.
 */
@Composable
private fun rememberRowEnterProgress(animate: Boolean): androidx.compose.runtime.State<Float> {
    val progress = remember { androidx.compose.animation.core.Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (progress.value != 1f) {
            progress.animateTo(
                1f,
                androidx.compose.animation.core.spring(
                    dampingRatio = FlashRowEnterMath.DAMPING_RATIO,
                    stiffness = FlashRowEnterMath.STIFFNESS,
                ),
            )
        }
    }
    return progress.asState()
}

/** TGFIX-CHAT polish: the entrance spring, slightly under-damped so a new bubble settles. */
internal object FlashRowEnterMath {
    const val DAMPING_RATIO: Float = 0.78f
    const val STIFFNESS: Float = androidx.compose.animation.core.Spring.StiffnessMediumLow
}
