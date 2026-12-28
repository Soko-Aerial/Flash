package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashReaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlashChatPagingAndAnchorTest {

    private fun msg(id: String, isMine: Boolean = false): FlashMessageUi = FlashMessageUi(
        id = id,
        senderName = if (isMine) "You" else "Alice",
        senderInitials = if (isMine) "YO" else "AL",
        timeLabel = "12:00",
        text = "Message $id",
        isMine = isMine,
    )

    /** Task 7d (part two): an album-eligible photo, so album rows can be exercised next to plain messages. */
    private fun photo(id: String, sentAtMs: Long, isMine: Boolean = false): FlashMessageUi = FlashMessageUi(
        id = id,
        senderName = if (isMine) "You" else "Alice",
        senderInitials = if (isMine) "YO" else "AL",
        timeLabel = "12:00",
        text = "",
        isMine = isMine,
        images = listOf(FlashImageAttachmentUi(id = "img-$id", uri = "file:///$id.jpg")),
        sentAtMs = sentAtMs,
    )

    // F2 (review 2026-12-17): a retried composition hands the tracker the same list again; the arrival must survive it.
    @Test
    fun `a retried composition with the same list keeps the arrival`() {
        val tracker = FlashTimelineStateTracker()
        tracker.onMessagesUpdated((1..10).map { msg("m$it") }, wasAtBottom = false)
        val withArrival = (1..11).map { msg("m$it", isMine = false) }

        val first = tracker.onMessagesUpdated(withArrival, wasAtBottom = false)
        val retried = tracker.onMessagesUpdated(withArrival, wasAtBottom = false)

        assertEquals("m11", first.newTailMessage?.id)
        assertEquals(first, retried)
        assertEquals(1, retried.unseenCount, "counted once")
    }

    @Test
    fun `DT-05 simultaneous prepend and live peer arrival preserves classification, unseen count, and anchor`() {
        val tracker = FlashTimelineStateTracker()
        val initialWindow = (101..200).map { msg("m$it") }

        val firstUpdate = tracker.onMessagesUpdated(initialWindow, wasAtBottom = true)
        assertEquals(0, firstUpdate.unseenCount)
        assertNull(firstUpdate.newTailMessage)
        assertEquals("m101", tracker.previousHeadId)
        assertEquals("m200", tracker.previousTailId)

        // Every initial message must stay suppressed from entrance animation.
        assertFalse(shouldAnimateMessageEnter("m101", layoutIndex = 99, initialMessageIds = tracker.initialMessageIds))
        assertFalse(shouldAnimateMessageEnter("m200", layoutIndex = 0, initialMessageIds = tracker.initialMessageIds))

        // User scrolls up to m130 (index 70 in reversed [m200..m101]) at offset 44px.
        val anchor = FlashScrollAnchor(
            messageId = "m130",
            scrollOffsetPx = 44,
            fallbackMessageIds = listOf("m129", "m131"),
        )

        // Atomic emission: older page [m51..m100] prepended AND peer message m201 arrives at tail.
        val prependedPlusArrival = (51..201).map { msg("m$it", isMine = false) }
        val update = tracker.onMessagesUpdated(prependedPlusArrival, wasAtBottom = false)

        // Prepended older rows are classified as historical; only m201 is a tail arrival.
        assertEquals("m201", update.newTailMessage?.id)
        assertEquals(1, update.unseenCount)
        assertTrue(update.shouldRestoreAnchor)
        assertTrue("m51" in tracker.initialMessageIds)
        assertTrue("m100" in tracker.initialMessageIds)
        assertFalse("m201" in tracker.initialMessageIds)
        assertFalse(shouldAnimateMessageEnter("m51", layoutIndex = 150, initialMessageIds = tracker.initialMessageIds))
        assertTrue(shouldAnimateMessageEnter("m201", layoutIndex = 0, initialMessageIds = tracker.initialMessageIds))

        // Anchor resolves m130 cleanly in the new reversed list (+1 for m201; unaffected by the 50 prepended rows).
        val resolvedIndex = FlashChatScrollMath.resolveAnchorLazyIndex(
            anchor = anchor,
            orderedMessages = prependedPlusArrival.asReversed(),
            hasTypingBubble = false,
        )
        assertEquals(71, resolvedIndex)
        assertEquals(44, anchor.scrollOffsetPx)
    }

    @Test
    fun `batch of 30 incoming peer messages while scrolled up keeps anchor and counts all arrivals`() {
        val tracker = FlashTimelineStateTracker()
        val initial = (1..50).map { msg("m$it") }
        tracker.onMessagesUpdated(initial, wasAtBottom = true)

        val anchor = FlashScrollAnchor(messageId = "m20", scrollOffsetPx = 18)
        val with30Arrivals = (1..80).map { msg("m$it", isMine = false) }
        val update = tracker.onMessagesUpdated(with30Arrivals, wasAtBottom = false)

        assertEquals(30, update.unseenCount)
        assertTrue(update.shouldRestoreAnchor)
        assertFalse(shouldAutoScrollToNewMessage(isMine = false, atBottom = false))

        // m20 moved from reversed index 30 to 60 (+30).
        val resolvedIndex = FlashChatScrollMath.resolveAnchorLazyIndex(
            anchor = anchor,
            orderedMessages = with30Arrivals.asReversed(),
            hasTypingBubble = false,
        )
        assertEquals(60, resolvedIndex)
    }

    @Test
    fun `anchor falls back to surviving neighbor when anchored message is tombstoned`() {
        val anchor = FlashScrollAnchor(
            messageId = "m20",
            scrollOffsetPx = 25,
            fallbackMessageIds = listOf("m19", "m21"),
        )
        val afterDelete = (1..30).filter { it != 20 }.map { msg("m$it") }.asReversed()
        val resolved = FlashChatScrollMath.resolveAnchorLazyIndex(
            anchor = anchor,
            orderedMessages = afterDelete,
            hasTypingBubble = true,
        )
        // Reversed afterDelete without m20: m30 (0)..m21 (9), m19 (10) -> +1 typing offset = 11.
        assertEquals(11, resolved)
    }

    @Test
    fun `deleting newest tail message does not falsely increment unseen count`() {
        val tracker = FlashTimelineStateTracker()
        tracker.onMessagesUpdated((1..10).map { msg("m$it") }, wasAtBottom = true)
        val arrival = tracker.onMessagesUpdated((1..11).map { msg("m$it") }, wasAtBottom = false)
        assertEquals(1, arrival.unseenCount)

        // Delete m11 while scrolled up: m10 is already known, so unseenCount stays 1.
        val afterTailDelete = tracker.onMessagesUpdated((1..10).map { msg("m$it") }, wasAtBottom = false)
        assertNull(afterTailDelete.newTailMessage)
        assertEquals(1, afterTailDelete.unseenCount)
    }

    @Test
    fun `older-history viewport threshold, deduplication, exhaustion stop, and reset`() {
        assertFalse(
            FlashChatScrollMath.shouldRequestMoreHistory(
                lastVisibleItemIndex = 12,
                totalMessageCount = 100,
                hasTypingBubble = false,
            ),
        )
        assertTrue(
            FlashChatScrollMath.shouldRequestMoreHistory(
                lastVisibleItemIndex = 84,
                totalMessageCount = 100,
                hasTypingBubble = false,
            ),
        )
        // With typing bubble prepended at index 0, oldest message shifts to index 100.
        assertFalse(
            FlashChatScrollMath.shouldRequestMoreHistory(
                lastVisibleItemIndex = 84,
                totalMessageCount = 100,
                hasTypingBubble = true,
            ),
        )
        assertTrue(
            FlashChatScrollMath.shouldRequestMoreHistory(
                lastVisibleItemIndex = 85,
                totalMessageCount = 100,
                hasTypingBubble = true,
            ),
        )

        val paging = FlashHistoryPagingTracker()
        val page1 = (101..200).map { msg("m$it") }
        paging.onMessagesObserved(page1)

        // Deduplicates duplicate trigger while m101 is still head.
        assertTrue(paging.tryBeginRequest("m101"))
        assertFalse(paging.tryBeginRequest("m101"))

        // Tail arrival alone keeps m101 as head -> still in-flight/exhausted for m101.
        paging.onMessagesObserved((101..201).map { msg("m$it") })
        assertFalse(paging.tryBeginRequest("m101"))

        // Older page prepends -> head becomes m51 -> paging re-arms cleanly.
        val page2 = (51..201).map { msg("m$it") }
        paging.onMessagesObserved(page2)
        assertTrue(paging.tryBeginRequest("m51"))

        // Exhaustion stop: markExhaustedIfStillWaiting keeps m51 stopped.
        paging.markExhaustedIfStillWaiting("m51")
        assertFalse(paging.tryBeginRequest("m51"))

        // Chat switch reset clears state.
        paging.reset()
        assertTrue(paging.tryBeginRequest("m51"))
    }

    @Test
    fun `an anchor inside an album resolves to the album row`() {
        val messages = listOf(
            photo("m1", 1_000L),
            photo("m2", 2_000L),
            photo("m3", 3_000L),
            photo("m4", 500_000L),
        )
        val rows = FlashAlbumMath.buildRows(messages)
        assertEquals(2, rows.size)
        val orderedRows = rows.asReversed()

        // The capture stores lazy-item keys, so an anchor can name any member of a folded row.
        val anchor = FlashScrollAnchor(messageId = "m2", scrollOffsetPx = 12)
        val rowIndex = FlashAlbumMath.rowIndexForAnyMessage(
            rows = orderedRows,
            messageIds = listOf(anchor.messageId) + anchor.fallbackMessageIds,
        )
        assertEquals(1, rowIndex)
        assertEquals(1, FlashChatScrollMath.targetScrollIndex(rowIndex, hasTypingBubble = false))
        assertEquals(2, FlashChatScrollMath.targetScrollIndex(rowIndex, hasTypingBubble = true))
        assertEquals(12, anchor.scrollOffsetPx)
    }

    @Test
    fun `an anchor on a tombstoned album head falls back to the next member`() {
        val messages = listOf(photo("m1", 1_000L), photo("m2", 2_000L), photo("m3", 3_000L))
        val afterDelete = messages.filter { it.id != "m1" }
        val orderedRows = FlashAlbumMath.buildRows(afterDelete).asReversed()

        // m1 was the row key; the row re-forms around m2, and the saved fallback still finds it.
        val anchor = FlashScrollAnchor(
            messageId = "m1",
            scrollOffsetPx = 7,
            fallbackMessageIds = listOf("m2"),
        )
        val rowIndex = FlashAlbumMath.rowIndexForAnyMessage(
            rows = orderedRows,
            messageIds = listOf(anchor.messageId) + anchor.fallbackMessageIds,
        )
        assertEquals(0, rowIndex)
        assertEquals(0, FlashChatScrollMath.targetScrollIndex(rowIndex, hasTypingBubble = false))
    }

    @Test
    fun `the older-history threshold uses the folded row count`() {
        // 120 photos in one window: 30 album rows of four instead of 120 single rows.
        val messages = (1..120).map { index -> photo("m$index", index * 1_000L) }
        val rows = FlashAlbumMath.buildRows(messages)
        assertEquals(30, rows.size)

        // Row count: oldest row index is 29, preload distance 15, so index 14 is the edge.
        assertFalse(
            FlashChatScrollMath.shouldRequestMoreHistory(
                lastVisibleItemIndex = 5,
                totalMessageCount = rows.size,
                hasTypingBubble = false,
            ),
        )
        assertTrue(
            FlashChatScrollMath.shouldRequestMoreHistory(
                lastVisibleItemIndex = 20,
                totalMessageCount = rows.size,
                hasTypingBubble = false,
            ),
        )
        // The message count would have asked much later (oldest message index 119 -> edge at 104).
        assertFalse(
            FlashChatScrollMath.shouldRequestMoreHistory(
                lastVisibleItemIndex = 20,
                totalMessageCount = messages.size,
                hasTypingBubble = false,
            ),
        )
    }

    @Test
    fun `DT-05 adding reaction to last visible bubble preserves anchor without fake unseen count or scroll jump`() {
        val tracker = FlashTimelineStateTracker()
        val initial = (1..20).map { msg("m$it") }
        tracker.onMessagesUpdated(initial, wasAtBottom = true)

        // User adds a reaction to the last bubble while at the bottom.
        val lastReactedAtBottom = initial.dropLast(1) + initial.last().copy(
            reactions = listOf(FlashReaction(emoji = FlashQuickReaction.EMOJI, count = 1, isSelfReacted = true)),
        )
        val bottomUpdate = tracker.onMessagesUpdated(lastReactedAtBottom, wasAtBottom = true)
        assertNull(bottomUpdate.newTailMessage)
        assertEquals(0, bottomUpdate.unseenCount)
        assertFalse(bottomUpdate.shouldRestoreAnchor)

        // Same mutation while user is scrolled up viewing older history (m10): index/anchor stays stable.
        val scrolledUpUpdate = tracker.onMessagesUpdated(
            messages = lastReactedAtBottom.dropLast(1) + lastReactedAtBottom.last().copy(
                reactions = listOf(
                    FlashReaction(emoji = FlashQuickReaction.EMOJI, count = 1, isSelfReacted = true),
                    FlashReaction(emoji = "❤️", count = 1, isSelfReacted = false),
                ),
            ),
            wasAtBottom = false,
        )
        assertNull(scrolledUpUpdate.newTailMessage)
        assertEquals(0, scrolledUpUpdate.unseenCount)
        assertTrue(scrolledUpUpdate.shouldRestoreAnchor)
        val orderedRows = FlashAlbumMath.buildRows(lastReactedAtBottom).asReversed()
        assertEquals(10, FlashAlbumMath.rowIndexForAnyMessage(orderedRows, listOf("m10")))
    }
}
