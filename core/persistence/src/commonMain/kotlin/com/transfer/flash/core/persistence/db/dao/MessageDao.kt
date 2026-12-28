package com.transfer.flash.core.persistence.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.transfer.flash.core.persistence.db.MessageTextMarkers
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

/**
 * Message history access. Inserts are idempotent (IGNORE on [MessageEntity.localId]).
 * History is keyset-paginated on the composite cursor `(sentAt DESC, localId DESC)` so pages
 * are stable under concurrent inserts and cost an index seek instead of OFFSET.
 */
@Dao
public interface MessageDao {

    /** @return row id of the inserted row, or -1 when a duplicate [localId] was ignored. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insert(message: MessageEntity): Long

    @Query(
        "SELECT * FROM messages WHERE conversationId = :conversationId AND deletedAt IS NULL " +
            "ORDER BY sentAt DESC, localId DESC",
    )
    public fun observeConversation(conversationId: String): Flow<List<MessageEntity>>

    /**
     * Bounded conversation observation for initial history pagination (OPT-O04-01).
     */
    @Query(
        "SELECT * FROM messages WHERE conversationId = :conversationId AND deletedAt IS NULL " +
            "ORDER BY sentAt DESC, localId DESC LIMIT :limit",
    )
    public fun observeConversationPaged(conversationId: String, limit: Int): Flow<List<MessageEntity>>

    /**
     * Resolves how many messages exist in the conversation newer than or equal to [targetMessageId]
     * so search deep-links (FlashBackStackState.targetMessageId) land on the target message.
     */
    @Query(
        "SELECT COUNT(*) FROM messages m " +
            "JOIN messages target ON target.localId = :targetMessageId " +
            "WHERE m.conversationId = :conversationId AND m.deletedAt IS NULL AND " +
            "(m.sentAt > target.sentAt OR (m.sentAt = target.sentAt AND m.localId >= target.localId))",
    )
    public suspend fun countNewerThan(conversationId: String, targetMessageId: String): Int

    /**
     * Keyset page strictly before `(cursorSentAt, cursorLocalId)` in descending
     * `(sentAt, localId)` order. For the first page pass `cursorSentAt = Long.MAX_VALUE` and a
     * sentinel string greater than any real localId (e.g. `"\uFFFF"`).
     */
    @Query(
        "SELECT * FROM messages WHERE conversationId = :conversationId AND deletedAt IS NULL AND " +
            "(sentAt < :cursorSentAt OR (sentAt = :cursorSentAt AND localId < :cursorLocalId)) " +
            "ORDER BY sentAt DESC, localId DESC LIMIT :limit",
    )
    public suspend fun historyBefore(
        conversationId: String,
        cursorSentAt: Long,
        cursorLocalId: String,
        limit: Int,
    ): List<MessageEntity>

    /**
     * F3 (FLASH_GSYNC): the holder's catch-up read — messages strictly AFTER
     * `(cursorSentAt, cursorLocalId)` in ascending order, non-tombstoned only. The mirror of
     * [historyBefore]: the composite cursor means equal-`sentAt` messages can never be skipped.
     */
    @Query(
        "SELECT * FROM messages WHERE conversationId = :conversationId AND deletedAt IS NULL AND " +
            "(sentAt > :cursorSentAt OR (sentAt = :cursorSentAt AND localId > :cursorLocalId)) " +
            "ORDER BY sentAt ASC, localId ASC LIMIT :limit",
    )
    public suspend fun historyAfter(
        conversationId: String,
        cursorSentAt: Long,
        cursorLocalId: String,
        limit: Int,
    ): List<MessageEntity>

    /** Single row by client UUID, or null if absent. Used by the outbox drain to recover the
     *  authoritative conversationId/sentAt/text a message was composed with (the outbox row itself
     *  carries only the payload), so a message is never re-routed to whatever conversation happens
     *  to be active when the drain fires. */
    @Query("SELECT * FROM messages WHERE localId = :localId LIMIT 1")
    public suspend fun getByLocalId(localId: String): MessageEntity?

    /** True when any message row already references [transferId] as an attachment. Used to keep
     *  inbound-attachment ingestion idempotent (a replayed transfer start must not double-insert). */
    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE attachmentTransferId = :transferId)")
    public suspend fun existsAttachment(transferId: String): Boolean

    /** True when the attachment [transferId] sits in a muted chat. Starts from the muted chats, so it costs nothing without one. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM conversations AS c INNER JOIN messages AS m ON m.conversationId = c.id " +
            "WHERE c.muted = 1 AND m.attachmentTransferId = :transferId)",
    )
    public suspend fun attachmentInMutedChat(transferId: String): Boolean

    /**
     * Stamps the on-disk location of a finished attachment onto its row.
     *
     * Live transfer progress is in-memory only, so without this the received path is forgotten on
     * process death: every photo, video and voice note in history reverts to a placeholder that has
     * nothing to decode. The `IS NULL OR != :path` guard makes a repeat write a genuine no-op —
     * SQLite's UPDATE trigger only fires for rows it actually changed, so Room does not re-emit
     * `observeConversation` on every progress tick.
     *
     * @return rows changed: 0 means the row already holds [path] **or** does not exist yet, so a
     *   caller that caches "already stamped" must tell those apart (see [existsAttachment]).
     */
    @Query(
        "UPDATE messages SET attachmentPath = :path WHERE attachmentTransferId = :transferId " +
            "AND (attachmentPath IS NULL OR attachmentPath != :path)",
    )
    public suspend fun updateAttachmentPath(transferId: String, path: String): Int

    /**
     * Moves the provisional 1-to-1 row of a group attachment into its group (FILE_START beat the group intro).
     *
     * R-08 (sweep 2026-10-09): it used to match on `attachmentTransferId` alone, so a group intro that named a transfer
     * id belonging to ANOTHER peer's file re-attributed that peer's message to the intro's sender and group, and an
     * intro whose `messageId` was already another row's primary key made the UPDATE throw a UNIQUE violation in a
     * fire-and-forget coroutine. Now the row must already be the sender's own (`senderId = :senderId`: the provisional
     * row is threaded under the peer that sent the file), and `localId` is only rewritten when no other row holds it.
     * @return rows changed (0 when the guards refuse).
     */
    @Query(
        "UPDATE messages SET conversationId = :groupId, localId = :messageId, " +
            "senderId = :senderId, senderName = :senderName WHERE attachmentTransferId = :transferId " +
            "AND senderId = :senderId " +
            "AND (localId = :messageId OR NOT EXISTS (SELECT 1 FROM messages AS other WHERE other.localId = :messageId))",
    )
    public suspend fun updateGroupContext(
        transferId: String,
        groupId: String,
        messageId: String,
        senderId: String,
        senderName: String,
    ): Int

    /**
     * A hub-file ticket for a group message that already arrived bare (HUB-FILES P4): the group `Message` frame, a swarm
     * offer and the sealed ticket may reach one member in any order, so the ticket fills in the attachment of the
     * attachment-less row of the same author in the same group. Anything else (another author, another group, a row that
     * already has an attachment, a deleted row) is left alone.
     * @return rows changed (1 when the bare row was upgraded).
     */
    @Query(
        "UPDATE messages SET attachmentTransferId = :transferId, attachmentName = :name, attachmentMime = :mime, " +
            "attachmentSize = :size WHERE localId = :localId AND senderId = :senderId AND conversationId = :groupId " +
            "AND attachmentTransferId IS NULL AND deletedAt IS NULL",
    )
    public suspend fun attachHubFileToBare(
        localId: String,
        senderId: String,
        groupId: String,
        transferId: String,
        name: String,
        mime: String,
        size: Long,
    ): Int

    /**
     * Unconditional status write. **Not for delivery transitions**: a receipt handler that uses this can walk
     * a `READ` row back to `DELIVERED` (F34 of the 2026-10-22 review), so delivery paths must use
     * [updateStatusIfUnacknowledged] (or [markReadUpTo] for reads). Kept for tests and for seeding a row.
     */
    @Query("UPDATE messages SET status = :status WHERE localId = :localId")
    public suspend fun updateStatus(localId: String, status: String)

    /**
     * Status write that cannot walk a delivery backwards.
     *
     * The outbox now keeps its row until the peer's `DeliveryReceipt` arrives rather than deleting it
     * on a successful socket write (ERROR-031), so a resend can race a receipt that already landed.
     * An unconditional `status = 'SENT'` would then turn a double-ticked bubble back into a single
     * tick, and a give-up would mark an already-delivered message Failed. Excluding the two
     * acknowledged states makes both writes safe under that race.
     */
    @Query(
        "UPDATE messages SET status = :status WHERE localId = :localId " +
            "AND status NOT IN ('DELIVERED', 'READ')",
    )
    public suspend fun updateStatusIfUnacknowledged(localId: String, status: String)

    /**
     * Read-receipt absorption (C6.3): when a peer reports it has read up to [upToMessageId], mark
     * OUR own outbound messages in that thread (`senderId = :selfId`) as READ up to that message's
     * timestamp. Keyed by `sentAt <= (the read message's sentAt)` so it is monotonic and idempotent;
     * already-READ rows are skipped. Inbound rows (the peer's messages) are never touched.
     */
    @Query(
        "UPDATE messages SET status = 'READ' WHERE conversationId = :conversationId " +
            "AND senderId = :selfId AND status != 'READ' AND sentAt <= " +
            "(SELECT sentAt FROM messages WHERE localId = :upToMessageId)",
    )
    public suspend fun markReadUpTo(conversationId: String, selfId: String, upToMessageId: String)

    /** Newest message localId in a conversation (composite cursor head), or null if empty. Used by
     *  the chat-list bulk "mark read" to advance `lastReadCursor` to the latest message. */
    @Query(
        "SELECT localId FROM messages WHERE conversationId = :conversationId " +
            "ORDER BY sentAt DESC, localId DESC LIMIT 1",
    )
    public suspend fun newestLocalId(conversationId: String): String?

    /**
     * Per-conversation unread counts (C6.x badge). A message counts as unread when it is inbound
     * (`senderId != :selfId`), not tombstoned, and newer than the conversation's `lastReadCursor`
     * (a message localId). The cursor is resolved to its `sentAt` via the correlated subquery;
     * a null cursor means nothing has been read yet, so every inbound message counts. Grouped so
     * one observation feeds the whole chat list instead of one flow per row.
     */
    @Query(
        "SELECT m.conversationId AS conversationId, COUNT(*) AS unread " +
            "FROM conversations c " +
            "LEFT JOIN messages cur ON cur.localId = c.lastReadCursor " +
            "JOIN messages m ON m.conversationId = c.id " +
            "WHERE m.senderId != :selfId AND m.deletedAt IS NULL " +
            "AND (c.lastReadCursor IS NULL OR m.sentAt > cur.sentAt) " +
            "GROUP BY m.conversationId",
    )
    public fun observeUnreadCounts(selfId: String): Flow<List<ConversationUnread>>

    /**
     * Per-conversation latest-message preview (chat-list preview line + content search). For each
     * conversation this yields the `text` of its newest non-tombstoned message: SQLite's
     * bare-column rule means the `text`/`sentAt` selected alongside `MAX(sentAt)` come from that
     * same newest row. Drafts are observed separately so a keystroke cannot invalidate this scan.
     */
    @Query(
        "SELECT conversationId, text AS previewText, MAX(sentAt) AS sentAt, senderId, senderName, attachmentName " +
            "FROM messages WHERE deletedAt IS NULL GROUP BY conversationId",
    )
    public fun observeLatestPreviews(): Flow<List<ConversationPreview>>

    @Query("UPDATE messages SET editedAt = :editedAt WHERE localId = :localId")
    public suspend fun markEdited(localId: String, editedAt: Long)

    /** Tombstone only — never deletes the row (history pagination must stay stable). Blanks text for privacy (ERROR-094). */
    @Query("UPDATE messages SET deletedAt = :deletedAt, text = '' WHERE localId = :localId AND deletedAt IS NULL")
    public suspend fun markDeleted(localId: String, deletedAt: Long)

    /** Blanks the quote preview of any reply pointing to a deleted message (ERROR-094). */
    @Query("UPDATE messages SET replyToPreview = '' WHERE replyToId = :localId")
    public suspend fun clearReplyPreviews(localId: String)

    /** Hard-delete every message of the given conversations. Used only by the chat-list bulk
     *  delete (the whole thread is going away), not by per-message tombstoning. */
    @Query("DELETE FROM messages WHERE conversationId IN (:ids)")
    public suspend fun deleteByConversations(ids: List<String>)

    /**
     * Full-history content search (UI-search): case-insensitive substring match over message
     * `text` **or the attachment file name** across ALL conversations, newest first. Attachment
     * names are part of the searchable content (SEARCH-01): a file is often the only thing a
     * person remembers, and a query such as "Budget" must find `Budget_Q4.pdf` even when the
     * message body says nothing about it. Tombstoned rows are excluded. Rows whose `text` is an
     * internal marker ([MessageTextMarkers]) are excluded from the text match: their content is a
     * waveform or a call record, so ordinary digits in a query matched them and the raw blob leaked
     * into the snippet (F36 of the 2026-10-22 review). Such a row is still found by its file name
     * (a voice note is a real attachment), and nothing else about the row changes.
     * Uses ESCAPE '\' so % and _ can be searched literally (EDGE-14). A NULL attachmentName is
     * simply not a match (SQL three-valued logic), so plain text-only rows behave as before.
     */
    @Query(
        "SELECT * FROM messages WHERE deletedAt IS NULL AND (" +
            "(text NOT LIKE '" + MessageTextMarkers.VOICE + "%' AND text NOT LIKE '" + MessageTextMarkers.CALL + "%' " +
            "AND text LIKE '%' || :query || '%' ESCAPE '\\') OR " +
            "attachmentName LIKE '%' || :query || '%' ESCAPE '\\'" +
            ") ORDER BY sentAt DESC, localId DESC LIMIT :limit",
    )
    public suspend fun searchMessages(query: String, limit: Int): List<MessageEntity>

    /**
     * In-conversation content search: case-insensitive substring match over message
     * `text` or the attachment file name within a specific conversation, newest first.
     * Tombstoned rows are excluded, and internal marker rows never match by their `text`
     * ([MessageTextMarkers]); see [searchMessages]. Uses ESCAPE '\' so % and _ can be searched
     * literally (EDGE-14).
     */
    @Query(
        "SELECT * FROM messages WHERE conversationId = :conversationId AND deletedAt IS NULL " +
            "AND ((text NOT LIKE '" + MessageTextMarkers.VOICE + "%' AND text NOT LIKE '" + MessageTextMarkers.CALL + "%' " +
            "AND text LIKE '%' || :query || '%' ESCAPE '\\') OR " +
            "attachmentName LIKE '%' || :query || '%' ESCAPE '\\') " +
            "ORDER BY sentAt DESC, localId DESC LIMIT :limit",
    )
    public suspend fun searchConversationMessages(
        conversationId: String,
        query: String,
        limit: Int = 100,
    ): List<MessageEntity>
}

