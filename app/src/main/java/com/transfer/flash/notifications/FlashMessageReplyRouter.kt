package com.transfer.flash.notifications

import kotlinx.coroutines.CancellationException

/** What happened to a reply typed straight into a notification. */
internal sealed interface FlashReplyOutcome {
    /** The chat repository committed the message and its durable outbox row. */
    data class Sent(val conversationId: String, val text: String) : FlashReplyOutcome

    /** The person sent nothing but whitespace, so nothing was sent and nothing is logged as a failure. */
    data object Empty : FlashReplyOutcome

    /** The engine (and therefore the chat repository) was not available. */
    data object NoRepository : FlashReplyOutcome

    /** The repository refused the send or could not persist it. */
    data class Failed(val cause: String) : FlashReplyOutcome
}

/**
 * Routes one inline notification reply into the real chat repository.
 *
 * The routing rules live here, with no Android framework type in the decision, so they are unit-testable:
 * a `BroadcastReceiver` that decides what to send is a receiver nobody can test without a device.
 *
 * The sender is resolved only for non-blank input. A missing sender means no repository is
 * available, while a rejected send means the repository did not commit the message.
 */
internal object FlashMessageReplyRouter {

    /** Normalises what the system handed back from the inline reply box; `null` when there is nothing to send. */
    fun normalizeReplyText(raw: CharSequence?): String? =
        raw?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    suspend fun sendReply(
        conversationId: String,
        rawText: CharSequence?,
        resolveSender: suspend () -> (suspend (conversationId: String, text: String) -> Boolean)?,
    ): FlashReplyOutcome {
        val text = normalizeReplyText(rawText) ?: return FlashReplyOutcome.Empty
        return try {
            val send = resolveSender() ?: return FlashReplyOutcome.NoRepository
            if (send(conversationId, text)) {
                FlashReplyOutcome.Sent(conversationId, text)
            } else {
                FlashReplyOutcome.Failed("The conversation cannot accept this reply")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Exception) {
            FlashReplyOutcome.Failed(t.message?.ifBlank { null } ?: t::class.simpleName ?: "unknown error")
        }
    }
}
