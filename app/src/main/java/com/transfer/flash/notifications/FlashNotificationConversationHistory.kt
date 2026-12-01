package com.transfer.flash.notifications

/** Delivery state of a line this device wrote from a notification (inbound lines are always [Shown]). */
internal enum class NotificationLineState {
    /** An inbound message, or an own reply the repository committed. */
    Shown,

    /** An own reply whose persist has not answered yet (the receiver's budget ran out first). */
    Sending,

    /** An own reply that was not committed; the text stays visible and may be retried. */
    NotSent,
}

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
    /**
     * Identity used for de-duplication when one is known: the client message id of an own reply. Inbound
     * lines carry none (the repository already fires the callback once per inserted row).
     */
    val messageId: String? = null,
    /** Written by this device; rendered as the style's user, never as a separate person. */
    val fromSelf: Boolean = false,
    val state: NotificationLineState = NotificationLineState.Shown,
    /** Only for [NotificationLineState.NotSent]: whether resending the same text can succeed. */
    val retryable: Boolean = false,
)

/**
 * Bounded, process-local transcript of the conversations that currently have notifications.
 *
 * ## Why this exists
 * `NotificationCompat.MessagingStyle` needs the previous lines to render a conversation rather than a
 * single line. The chat repository is not the right source for that here: the inbound callback
 * (`onInboundTextMessageWithGroupTitle`) runs before the UI has projected the row, and reading the
 * database from a notification path would be a disk round trip per message. A small in-memory ring per
 * conversation is enough. After process death the manager re-seeds it from the notification the system
 * still shows ([seedIfEmpty]), so the thread is not restarted.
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
     * Two identical messages in a row are two messages ("ok", "ok"): the repository fires the inbound
     * callback only for rows Room actually inserted, so a replayed frame never reaches this method. Only an
     * entry with the same non-null [messageId] is a duplicate.
     *
     * @return `false` when the entry was dropped because an entry with the same [messageId] exists.
     */
    fun append(
        conversationId: String,
        senderName: String,
        body: String,
        timestampMs: Long,
        seq: Long,
        messageId: String? = null,
        fromSelf: Boolean = false,
    ): Boolean = synchronized(lock) {
        val entries = conversations.getOrPut(conversationId) { mutableListOf() }
        if (messageId != null && entries.any { it.messageId == messageId }) return@synchronized false
        entries.add(NotificationMessageEntry(senderName, body, timestampMs, seq, messageId, fromSelf))
        trim(entries)
        true
    }

    /**
     * Adds or updates this device's own reply [messageId]. A retry that succeeds turns its "Not sent" line
     * into an ordinary one instead of adding a second copy; the line keeps its original position.
     */
    fun upsertOwn(
        conversationId: String,
        messageId: String,
        senderName: String,
        body: String,
        timestampMs: Long,
        seq: Long,
        state: NotificationLineState,
        retryable: Boolean = false,
    ): Unit = synchronized(lock) {
        val entries = conversations.getOrPut(conversationId) { mutableListOf() }
        val index = entries.indexOfFirst { it.messageId == messageId }
        if (index >= 0) {
            entries[index] = entries[index].copy(body = body, state = state, retryable = retryable)
        } else {
            entries.add(
                NotificationMessageEntry(
                    senderName, body, timestampMs, seq, messageId,
                    fromSelf = true, state = state, retryable = retryable,
                ),
            )
            trim(entries)
        }
    }

    /** The own reply [messageId] in [conversationId], if this process still tracks it. */
    fun own(conversationId: String, messageId: String): NotificationMessageEntry? = synchronized(lock) {
        conversations[conversationId]?.firstOrNull { it.messageId == messageId }
    }

    /**
     * Restores a transcript lost with the process from the lines a still-posted notification carries.
     * Does nothing when this process already tracks the conversation.
     */
    fun seedIfEmpty(conversationId: String, lines: List<NotificationMessageEntry>): Unit = synchronized(lock) {
        if (lines.isEmpty()) return@synchronized
        if (!conversations[conversationId].isNullOrEmpty()) return@synchronized
        val entries = lines.toMutableList()
        conversations[conversationId] = entries
        trim(entries)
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

    private fun trim(entries: MutableList<NotificationMessageEntry>) {
        while (entries.size > maxEntriesPerConversation) {
            entries.removeAt(0)
        }
        while (conversations.size > maxConversations) {
            val leastRecent = conversations.keys.firstOrNull() ?: break
            conversations.remove(leastRecent)
        }
    }
}
