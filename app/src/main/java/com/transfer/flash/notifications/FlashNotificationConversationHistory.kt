package com.transfer.flash.notifications

/**
 * One message as a conversation notification shows it.
 *
 * This is deliberately *not* a chat message model: it carries only what a `MessagingStyle` line needs.
 * The notification is a view of live chat traffic, never a second store of it — the durable copy is the
 * chat database, which is why nothing here is persisted and why [FlashMessageReplyReceiver] re-reads the
 * real repository instead of trusting this list.
 */
internal data class NotificationMessageEntry(
    val senderName: String,
    val body: String,
    val timestampMs: Long,
    /**
     * Monotonic arrival counter. Inbound chat notifications can carry the *same* timestamp (two frames in
     * one millisecond), and a stable display order still has to exist, so ties are broken by arrival.
     */
    val arrivalSeq: Long,
)

/**
 * Bounded, process-local transcript of the conversations that currently have notifications.
 *
 * ## Why this exists
 * `NotificationCompat.MessagingStyle` needs the previous lines to render a conversation rather than a
 * single line. The chat repository is not the right source for that here: the inbound callback
 * (`onInboundTextMessageWithGroupTitle`) runs before the UI has projected the row, and reading the
 * database from a notification path would be a disk round trip per message. A small in-memory ring per
 * conversation is enough, and losing it (process death) costs nothing beyond a notification that starts
 * a new thread — the chat itself is unaffected.
 *
 * ## Thread safety
 * Callbacks arrive from repository/coroutine threads, so every operation takes one lock. The class is
 * small on purpose: it is a cache, not a model.
 *
 * ## Eviction
 * - Each conversation keeps at most [maxEntriesPerConversation] entries (oldest dropped).
 * - At most [maxConversations] conversations are tracked, least-recently-used dropped first, so a busy
 *   mesh cannot grow the footprint without bound.
 */
internal class FlashNotificationConversationHistory(
    private val maxConversations: Int = 8,
    private val maxEntriesPerConversation: Int = 10,
) {

    private val lock = Any()

    /** Access-ordered so `keys.first()` is the least recently appended/read conversation. */
    private val conversations =
        LinkedHashMap<String, MutableList<NotificationMessageEntry>>(16, 0.75f, true)

    /**
     * Records one message for [conversationId].
     *
     * @return `false` when the entry was dropped because it is identical (same sender, same body) to the
     * current last line. The inbound callback carries no message id, so a collapsed repeat is the only
     * way an immediate duplicate can be recognised without inventing an identity the wire does not have.
     */
    fun append(
        conversationId: String,
        senderName: String,
        body: String,
        timestampMs: Long,
        seq: Long,
    ): Boolean = synchronized(lock) {
        val entries = conversations.getOrPut(conversationId) { mutableListOf() }
        val last = entries.lastOrNull()
        if (last != null && last.senderName == senderName && last.body == body) {
            return@synchronized false
        }
        entries.add(NotificationMessageEntry(senderName, body, timestampMs, seq))
        while (entries.size > maxEntriesPerConversation) {
            entries.removeAt(0)
        }
        while (conversations.size > maxConversations) {
            val leastRecent = conversations.keys.firstOrNull() ?: break
            conversations.remove(leastRecent)
        }
        true
    }

    /** Snapshot of one conversation, oldest first. Reading marks the conversation as recently used. */
    fun entries(conversationId: String): List<NotificationMessageEntry> = synchronized(lock) {
        conversations[conversationId]?.toList().orEmpty()
    }

    /** Forgets one conversation (the person opened it, so its thread is no longer "unread"). */
    fun clear(conversationId: String) {
        synchronized(lock) { conversations.remove(conversationId) }
    }

    /** Forgets every conversation (notification permission revoked, engine reset, ...). */
    fun clearAll() {
        synchronized(lock) { conversations.clear() }
    }

    /** Tracked conversations, most recently appended/read first. */
    fun conversationIds(): List<String> = synchronized(lock) {
        // The map is access-ordered, i.e. iterated least-recent-first; the callers want the opposite.
        conversations.keys.toList().asReversed()
    }
}
