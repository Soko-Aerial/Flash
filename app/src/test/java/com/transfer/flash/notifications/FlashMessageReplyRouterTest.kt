package com.transfer.flash.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for the pure inline-reply routing that sits between the notification and the chat repository. */
class FlashMessageReplyRouterTest {

    @Test
    fun `normalizeReplyText trims and rejects blank input`() {
        assertNull(FlashMessageReplyRouter.normalizeReplyText(null))
        assertNull(FlashMessageReplyRouter.normalizeReplyText(""))
        assertNull(FlashMessageReplyRouter.normalizeReplyText("   "))
        assertNull(FlashMessageReplyRouter.normalizeReplyText("\n\t "))
        assertEquals("hello", FlashMessageReplyRouter.normalizeReplyText("  hello  "))
        assertEquals("two words", FlashMessageReplyRouter.normalizeReplyText("two words\n"))
    }

    @Test
    fun `blank reply sends nothing and is not a failure`() {
        var calls = 0
        val send: (String, String) -> Unit = { _, _ -> calls++ }

        assertEquals(FlashReplyOutcome.Empty, FlashMessageReplyRouter.sendReply("conv", null, send))
        assertEquals(FlashReplyOutcome.Empty, FlashMessageReplyRouter.sendReply("conv", "   ", send))
        assertEquals(0, calls)
    }

    @Test
    fun `a reply is handed to the repository trimmed`() {
        val sent = mutableListOf<Pair<String, String>>()
        val send: (String, String) -> Unit = { conversationId, text -> sent.add(conversationId to text) }

        val outcome = FlashMessageReplyRouter.sendReply("conv-1", "  hello there ", send)

        assertEquals(FlashReplyOutcome.Sent("conv-1", "hello there"), outcome)
        assertEquals(listOf("conv-1" to "hello there"), sent)
    }

    @Test
    fun `no repository is reported instead of dropping the text`() {
        assertEquals(FlashReplyOutcome.NoRepository, FlashMessageReplyRouter.sendReply("conv", "hello", null))
    }

    @Test
    fun `a throwing repository becomes Failed and never escapes`() {
        val send: (String, String) -> Unit = { _, _ -> error("group is read-only") }

        val outcome = FlashMessageReplyRouter.sendReply("conv", "hello", send)

        assertTrue(outcome is FlashReplyOutcome.Failed)
        assertEquals("group is read-only", (outcome as FlashReplyOutcome.Failed).cause)
    }

    @Test
    fun `an exception without a message still reports its type`() {
        val send: (String, String) -> Unit = { _, _ -> throw IllegalStateException() }

        val outcome = FlashMessageReplyRouter.sendReply("conv", "hello", send)

        assertTrue(outcome is FlashReplyOutcome.Failed)
        assertEquals("IllegalStateException", (outcome as FlashReplyOutcome.Failed).cause)
    }
}
