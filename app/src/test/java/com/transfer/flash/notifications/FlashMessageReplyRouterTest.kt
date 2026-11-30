package com.transfer.flash.notifications

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
    fun `blank input returns before resolving the sender`() = runBlocking {
        var calls = 0
        val resolve: suspend () -> (suspend (String, String) -> Boolean)? = {
            calls++
            null
        }

        assertEquals(FlashReplyOutcome.Empty, FlashMessageReplyRouter.sendReply("conv", null, resolve))
        assertEquals(FlashReplyOutcome.Empty, FlashMessageReplyRouter.sendReply("conv", "   ", resolve))
        assertEquals(0, calls)
    }

    @Test
    fun `a reply is handed to the repository trimmed`() = runBlocking {
        val sent = mutableListOf<Pair<String, String>>()

        val outcome = FlashMessageReplyRouter.sendReply("conv-1", "  hello there ") {
            { conversationId, text -> sent.add(conversationId to text) }
        }

        assertEquals(FlashReplyOutcome.Sent("conv-1", "hello there"), outcome)
        assertEquals(listOf("conv-1" to "hello there"), sent)
    }

    @Test
    fun `no repository is reported instead of dropping the text`() = runBlocking {
        assertEquals(FlashReplyOutcome.NoRepository, FlashMessageReplyRouter.sendReply("conv", "hello") { null })
    }

    @Test
    fun `a throwing repository becomes Failed and never escapes`() = runBlocking {
        val outcome = FlashMessageReplyRouter.sendReply("conv", "hello") {
            { _, _ -> error("group is read-only") }
        }

        assertTrue(outcome is FlashReplyOutcome.Failed)
        assertEquals("group is read-only", (outcome as FlashReplyOutcome.Failed).cause)
    }

    @Test
    fun `an exception without a message still reports its type`() = runBlocking {
        val outcome = FlashMessageReplyRouter.sendReply("conv", "hello") {
            { _, _ -> throw IllegalStateException() }
        }

        assertTrue(outcome is FlashReplyOutcome.Failed)
        assertEquals("IllegalStateException", (outcome as FlashReplyOutcome.Failed).cause)
    }

    @Test
    fun `caller cancellation remains visible to the broadcast timeout`() = runBlocking {
        val cancelled = CancellationException("Receiver timed out")
        try {
            FlashMessageReplyRouter.sendReply("conv", "hello") { { _, _ -> throw cancelled } }
            fail("A cancelled send returned an outcome")
        } catch (caught: CancellationException) {
            assertSame(cancelled, caught)
        }
    }
}
