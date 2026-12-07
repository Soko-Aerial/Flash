package com.transfer.flash.notifications

import kotlinx.coroutines.CancellationException

/** What happened to a reply typed straight into a notification. */
internal sealed interface FlashReplyOutcome {
    /** The chat repository committed the message and its durable outbox row. */
    data class Sent(val conversationId: String, val text: String, val clientMessageId: String) : FlashReplyOutcome

    /** The person sent nothing but whitespace, so nothing was sent and nothing is logged as a failure. */
    data object Empty : FlashReplyOutcome

    /** The engine (and therefore the chat repository) was not available. Retrying can succeed. */
    data object NoRepository : FlashReplyOutcome

    /**
     * The repository refused the send ([retryable] `false`: the conversation is gone or this device may no
     * longer write to it) or could not persist it ([retryable] `true`: an exception).
     */
    data class Failed(val cause: String, val retryable: Boolean = true) : FlashReplyOutcome

    /**
     * The receiver's budget ran out before the repository answered. The persist keeps running and reports
     * its final outcome later; this is never a failure, because the row may already be committed.
     */
    data class Pending(val clientMessageId: String) : FlashReplyOutcome
}

/** Sentence used when the repository refuses a notification reply. */
internal const val REPLY_REFUSED_CAUSE = "The conversation cannot accept this reply"

/**
 * Routes one inline notification reply into the real chat repository.
 *
 * The routing rules live here, with no Android framework type in the decision, so they are unit-testable:
 * a `BroadcastReceiver` that decides what to send is a receiver nobody can test without a device.
 *
 * The sender is resolved only for non-blank input. A missing sender means no repository is
 * available, while a rejected send means the repository did not commit the message. [clientMessageId]
 * is handed to the sender so a retry of the same reply cannot commit a second copy.
 */
internal object FlashMessageReplyRouter {

    /** Normalises what the system handed back from the inline reply box; `null` when there is nothing to send. */
    fun normalizeReplyText(raw: CharSequence?): String? =
        raw?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    suspend fun sendReply(
        conversationId: String,
        rawText: CharSequence?,
        clientMessageId: String,
        resolveSender: suspend () -> (suspend (conversationId: String, text: String, clientMessageId: String) -> Boolean)?,
    ): FlashReplyOutcome {
        val text = normalizeReplyText(rawText) ?: return FlashReplyOutcome.Empty
        return try {
            val send = resolveSender() ?: return FlashReplyOutcome.NoRepository
            if (send(conversationId, text, clientMessageId)) {
                FlashReplyOutcome.Sent(conversationId, text, clientMessageId)
            } else {
                FlashReplyOutcome.Failed(REPLY_REFUSED_CAUSE, retryable = false)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Exception) {
            FlashReplyOutcome.Failed(t.message?.ifBlank { null } ?: t::class.simpleName ?: "unknown error")
        }
    }
}
