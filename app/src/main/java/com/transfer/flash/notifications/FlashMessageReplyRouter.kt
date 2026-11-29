package com.transfer.flash.notifications

/** What happened to a reply typed straight into a notification. */
internal sealed interface FlashReplyOutcome {
    /** The text was handed to the chat repository (which persists it through the durable outbox). */
    data class Sent(val conversationId: String, val text: String) : FlashReplyOutcome

    /** The person sent nothing but whitespace, so nothing was sent and nothing is logged as a failure. */
    data object Empty : FlashReplyOutcome

    /** The engine (and therefore the chat repository) was not available. */
    data object NoRepository : FlashReplyOutcome

    /**
     * The repository refused or threw. A group send can also *silently* refuse (it only logs) — that case
     * looks like [Sent] from here and is surfaced by the chat itself, not by the notification.
     */
    data class Failed(val cause: String) : FlashReplyOutcome
}

/**
 * Routes one inline notification reply into the real chat repository.
 *
 * The routing rules live here, with no Android framework type in the decision, so they are unit-testable:
 * a `BroadcastReceiver` that decides what to send is a receiver nobody can test without a device.
 *
 * The `send` lambda is the only engine-facing seam: `null` means no repository exists yet, and the functions
 * never let an exception from the repository escape into a `BroadcastReceiver`, where it would crash the
 * process outside any UI.
 */
internal object FlashMessageReplyRouter {

    /** Normalises what the system handed back from the inline reply box; `null` when there is nothing to send. */
    fun normalizeReplyText(raw: CharSequence?): String? =
        raw?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    fun sendReply(
        conversationId: String,
        rawText: CharSequence?,
        send: ((conversationId: String, text: String) -> Unit)?,
    ): FlashReplyOutcome {
        if (send == null) return FlashReplyOutcome.NoRepository
        val text = normalizeReplyText(rawText) ?: return FlashReplyOutcome.Empty
        return try {
            send(conversationId, text)
            FlashReplyOutcome.Sent(conversationId, text)
        } catch (t: Throwable) {
            FlashReplyOutcome.Failed(t.message?.ifBlank { null } ?: t::class.simpleName ?: "unknown error")
        }
    }
}
