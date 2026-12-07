package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FlashEmojiOnlyTest {

    @Test
    fun `plan required table matches exact counts and rejections`() {
        assertEquals(1, FlashEmojiOnly.count("😀"))
        assertEquals(3, FlashEmojiOnly.count("😀😀😀"))
        assertNull(FlashEmojiOnly.count("😀😀😀😀"))
        assertEquals(1, FlashEmojiOnly.count("👍🏽"))
        assertEquals(1, FlashEmojiOnly.count("👨\u200D👩\u200D👧\u200D👦"))
        assertEquals(1, FlashEmojiOnly.count("🇹🇿"))
        assertEquals(1, FlashEmojiOnly.count("1\uFE0F\u20E3"))
        assertEquals(1, FlashEmojiOnly.count("❤️"))
        assertNull(FlashEmojiOnly.count("1"))
        assertNull(FlashEmojiOnly.count("#"))
        assertNull(FlashEmojiOnly.count("*"))
        assertEquals(1, FlashEmojiOnly.count("😀 "))
        assertNull(FlashEmojiOnly.count("a😀"))
        assertNull(FlashEmojiOnly.count(""))
        assertNull(FlashEmojiOnly.count("\u200D"))
        assertNull(FlashEmojiOnly.count("🇹"))
    }

    @Test
    fun `additional sequences spacing and adversarial non-emoji text are handled cleanly`() {
        assertEquals(2, FlashEmojiOnly.count("😀 👍🏽"))
        assertEquals(3, FlashEmojiOnly.count("🇹🇿 ❤️ 1️⃣"))
        assertEquals(1, FlashEmojiOnly.count("🏴\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F"))
        assertEquals(1, FlashEmojiOnly.count("#️⃣"))
        assertEquals(1, FlashEmojiOnly.count("*️⃣"))

        assertNull(FlashEmojiOnly.count("   "))
        assertNull(FlashEmojiOnly.count("1\uFE0F")) // Missing keycap U+20E3
        assertNull(FlashEmojiOnly.count("\u200D😀")) // Leading ZWJ
        assertNull(FlashEmojiOnly.count("😀\u200D")) // Trailing ZWJ
        assertNull(FlashEmojiOnly.count("👨\u200D\u200D👩")) // Consecutive ZWJs
        assertNull(FlashEmojiOnly.count("🏽")) // Lone Fitzpatrick modifier
        assertNull(FlashEmojiOnly.count("✓")) // Plain symbol without VS16
        assertNull(FlashEmojiOnly.count("→")) // Plain arrow without VS16
        assertNull(FlashEmojiOnly.count("🇹🇿🇹")) // Flag pair + lone regional indicator
        assertNull(FlashEmojiOnly.count("😀!"))
        assertNull(FlashEmojiOnly.count("\uD83D")) // Unpaired high surrogate
        assertNull(FlashEmojiOnly.count("\uDE00")) // Unpaired low surrogate
    }

    @Test
    fun `eligibility gates exclude replies attachments call events search and ultraLowUi`() {
        assertEquals(2, FlashEmojiOnly.eligibleCount(2, hasReply = false, hasAttachments = false, hasCallEvent = false, hasSearchQuery = false, ultraLowUi = false))
        assertNull(FlashEmojiOnly.eligibleCount(2, hasReply = true, hasAttachments = false, hasCallEvent = false, hasSearchQuery = false, ultraLowUi = false))
        assertNull(FlashEmojiOnly.eligibleCount(2, hasReply = false, hasAttachments = true, hasCallEvent = false, hasSearchQuery = false, ultraLowUi = false))
        assertNull(FlashEmojiOnly.eligibleCount(2, hasReply = false, hasAttachments = false, hasCallEvent = true, hasSearchQuery = false, ultraLowUi = false))
        assertNull(FlashEmojiOnly.eligibleCount(2, hasReply = false, hasAttachments = false, hasCallEvent = false, hasSearchQuery = true, ultraLowUi = false))
        assertNull(FlashEmojiOnly.eligibleCount(2, hasReply = false, hasAttachments = false, hasCallEvent = false, hasSearchQuery = false, ultraLowUi = true))
        assertNull(FlashEmojiOnly.eligibleCount(null, hasReply = false, hasAttachments = false, hasCallEvent = false, hasSearchQuery = false, ultraLowUi = false))
    }
}
