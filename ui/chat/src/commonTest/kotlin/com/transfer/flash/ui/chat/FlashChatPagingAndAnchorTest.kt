package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashMessageUi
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
}
