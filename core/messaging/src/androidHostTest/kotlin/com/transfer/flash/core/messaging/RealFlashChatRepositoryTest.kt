package com.transfer.flash.core.messaging

import com.transfer.flash.core.messaging.model.FlashAttachmentProgress
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.messaging.GroupTransportSink
import com.transfer.flash.core.messaging.model.FlashMemberRole
import com.transfer.flash.core.messaging.protocol.GroupWireFrame
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.persistence.db.MessageTextMarkers
import com.transfer.flash.core.persistence.db.dao.ConversationDao
import com.transfer.flash.core.persistence.db.dao.ConversationPreview
import com.transfer.flash.core.persistence.db.dao.ConversationUnread
import com.transfer.flash.core.persistence.db.dao.DraftDao
import com.transfer.flash.core.persistence.db.dao.GroupDeliveryCount
import com.transfer.flash.core.persistence.db.dao.GroupDeliveryDao
import com.transfer.flash.core.persistence.db.dao.GroupMemberDao
import com.transfer.flash.core.persistence.db.dao.MessageDao
import com.transfer.flash.core.persistence.db.dao.MessagePinDao
import com.transfer.flash.core.persistence.db.entity.MessagePinEntity
import com.transfer.flash.core.persistence.db.dao.OutboxDao
import com.transfer.flash.core.persistence.db.dao.ReactionDao
import com.transfer.flash.core.persistence.db.dao.ReceiptDao
import com.transfer.flash.core.persistence.db.dao.RecentSearchDao
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.DraftEntity
import com.transfer.flash.core.persistence.db.entity.GroupDeliveryEntity
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import com.transfer.flash.core.persistence.db.entity.OutboxEntity
import com.transfer.flash.core.persistence.db.entity.ReactionEntity
import com.transfer.flash.core.persistence.db.entity.ReceiptEntity
import com.transfer.flash.core.persistence.db.entity.RecentSearchEntity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

class RealFlashChatRepositoryTest {

    private val executor = Executors.newFixedThreadPool(4)
    private val testDispatcher = executor.asCoroutineDispatcher()

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    // In-memory fake DAOs for deterministic JVM testing
    private class FakeMessageDao : MessageDao {
        // SQLite runs one write at a time, so every write here holds one lock: with a read and a write in two steps, a status
        // update could undo a deletion made in between (ERROR-1174).
        val messages = ConcurrentHashMap<String, MessageEntity>()
        val flow = MutableStateFlow<List<MessageEntity>>(emptyList())

        override suspend fun insert(message: MessageEntity): Long {
            synchronized(messages) {
                // Room's `@Insert(onConflict = IGNORE)` is atomic; a check-then-put is not, and this
                // harness runs on a 4-thread pool (see `executor`). Two group-media paths mint the same
                // bubble concurrently (the GMEDIA early-mint branch and the accept path), so a racy fake
                // reported BOTH inserts as wins - i.e. it invented a duplicate callback that production's
                // IGNORE would have rejected. Found while chasing a 1-in-3 flake in
                // `group media callback supplies stored title and attachment metadata`.
                if (messages.putIfAbsent(message.localId, message) != null) return -1L
                flow.value = messages.values.filter { it.deletedAt == null }.sortedByDescending { it.sentAt }
                return 1L
            }
        }

        override fun observeConversation(conversationId: String): Flow<List<MessageEntity>> = flow

        override fun observeConversationPaged(conversationId: String, limit: Int): Flow<List<MessageEntity>> =
            flow.map { it.take(limit) }

        override suspend fun countNewerThan(conversationId: String, targetMessageId: String): Int {
            val target = messages[targetMessageId] ?: return 0
            return messages.values.count {
                it.conversationId == conversationId && it.deletedAt == null &&
                    (it.sentAt > target.sentAt || (it.sentAt == target.sentAt && it.localId >= target.localId))
            }
        }

        override suspend fun historyBefore(
            conversationId: String,
            cursorSentAt: Long,
            cursorLocalId: String,
            limit: Int,
        ): List<MessageEntity> = messages.values.filter { it.conversationId == conversationId }.take(limit)

        override suspend fun historyAfter(
            conversationId: String,
            cursorSentAt: Long,
            cursorLocalId: String,
            limit: Int,
        ): List<MessageEntity> = messages.values
            .filter {
                it.conversationId == conversationId && it.deletedAt == null &&
                    (it.sentAt > cursorSentAt || (it.sentAt == cursorSentAt && it.localId > cursorLocalId))
            }
            .sortedBy { it.sentAt }
            .take(limit)

        override suspend fun getByLocalId(localId: String): MessageEntity? = messages[localId]
        override suspend fun attachHubFileToBare(
            localId: String,
            senderId: String,
            groupId: String,
            transferId: String,
            name: String,
            mime: String,
            size: Long,
        ): Int {
            synchronized(messages) {
                val row = messages[localId] ?: return 0
                if (row.attachmentTransferId != null || row.deletedAt != null || row.senderId != senderId || row.conversationId != groupId) return 0
                messages[localId] = row.copy(attachmentTransferId = transferId, attachmentName = name, attachmentMime = mime, attachmentSize = size)
                return 1
            }
        }

        override suspend fun updateStatus(localId: String, status: String) {
            synchronized(messages) {
                messages[localId]?.let {
                    val updated = it.copy(status = status)
                    messages[localId] = updated
                    flow.value = messages.values.filter { message -> message.deletedAt == null }
                        .sortedByDescending { m -> m.sentAt }
                }
            }
        }

        /** Mirrors the SQL guard `AND status NOT IN ('DELIVERED','READ')` (ERROR-031). */
        override suspend fun updateStatusIfUnacknowledged(localId: String, status: String) {
            synchronized(messages) {
                val current = messages[localId] ?: return
                if (current.status == "DELIVERED" || current.status == "READ") return
                messages[localId] = current.copy(status = status)
                flow.value = messages.values.filter { it.deletedAt == null }.sortedByDescending { m -> m.sentAt }
            }
        }

        override suspend fun newestLocalId(conversationId: String): String? =
            messages.values.filter { it.conversationId == conversationId }
                .maxByOrNull { it.sentAt }?.localId

        override fun observeUnreadCounts(selfId: String): Flow<List<ConversationUnread>> =
            MutableStateFlow(
                messages.values
                    .filter { it.senderId != selfId && it.deletedAt == null }
                    .groupBy { it.conversationId }
                    .map { (conversationId, rows) -> ConversationUnread(conversationId, rows.size) },
            ).asStateFlow()

        override fun observeLatestPreviews(): Flow<List<ConversationPreview>> =
            MutableStateFlow(
                messages.values
                    .filter { it.deletedAt == null }
                    .groupBy { it.conversationId }
                    .map { (conversationId, rows) ->
                        val newest = rows.maxByOrNull { it.sentAt }!!
                        ConversationPreview(
                            conversationId, newest.text, newest.sentAt,
                            newest.senderId, newest.senderName, newest.attachmentName,
                        )
                    },
            ).asStateFlow()

        override suspend fun markEdited(localId: String, editedAt: Long) {
            synchronized(messages) {
                messages[localId]?.let { messages[localId] = it.copy(editedAt = editedAt) }
            }
        }

        override suspend fun markDeleted(localId: String, deletedAt: Long) {
            synchronized(messages) {
                messages[localId]?.takeIf { it.deletedAt == null }
                    ?.let { messages[localId] = it.copy(deletedAt = deletedAt, text = "") }
                flow.value = messages.values.filter { it.deletedAt == null }.sortedByDescending { it.sentAt }
            }
        }

        override suspend fun clearReplyPreviews(localId: String) {
            synchronized(messages) {
                messages.values.filter { it.replyToId == localId }.forEach {
                    messages[it.localId] = it.copy(replyToPreview = "")
                }
            }
        }

        override suspend fun deleteByConversations(ids: List<String>) {
            synchronized(messages) {
                messages.values.filter { it.conversationId in ids }.forEach { messages.remove(it.localId) }
                flow.value = messages.values.filter { it.deletedAt == null }.sortedByDescending { it.sentAt }
            }
        }

        /** Mirrors the SQL text filter: an internal marker row (`vmsg:`/`cmsg:`) never matches by `text` (F36). */
        private fun textMatches(row: MessageEntity, query: String): Boolean =
            !row.text.startsWith(MessageTextMarkers.VOICE) &&
                !row.text.startsWith(MessageTextMarkers.CALL) &&
                row.text.contains(query, ignoreCase = true)

        override suspend fun searchMessages(query: String, limit: Int): List<MessageEntity> =
            messages.values
                .filter {
                    it.deletedAt == null &&
                        (textMatches(it, query) ||
                            it.attachmentName?.contains(query, ignoreCase = true) == true)
                }
                .sortedByDescending { it.sentAt }
                .take(limit)

        override suspend fun searchConversationMessages(
            conversationId: String,
            query: String,
            limit: Int,
        ): List<MessageEntity> =
            messages.values
                .filter {
                    it.conversationId == conversationId && it.deletedAt == null &&
                        (textMatches(it, query) ||
                            it.attachmentName?.contains(query, ignoreCase = true) == true)
                }
                .sortedByDescending { it.sentAt }
                .take(limit)

        override suspend fun attachmentInMutedChat(transferId: String): Boolean = false
        override suspend fun existsAttachment(transferId: String): Boolean =
            messages.values.any { it.attachmentTransferId == transferId }

        override suspend fun updateAttachmentPath(transferId: String, path: String): Int {
            synchronized(messages) {
                // Mirrors the SQL guard: only rows whose stored path actually differs are counted.
                val stale = messages.values.filter {
                    it.attachmentTransferId == transferId && it.attachmentPath != path
                }
                stale.forEach { messages[it.localId] = it.copy(attachmentPath = path) }
                if (stale.isNotEmpty()) {
                    flow.value = messages.values.toList().sortedByDescending { it.sentAt }
                }
                return stale.size
            }
        }

        override suspend fun updateGroupContext(
            transferId: String,
            groupId: String,
            messageId: String,
            senderId: String,
            senderName: String,
        ): Int {
            synchronized(messages) {
                val matching = messages.values.filter { it.attachmentTransferId == transferId }
                matching.forEach {
                    messages.remove(it.localId)
                    messages[messageId] = it.copy(
                        localId = messageId,
                        conversationId = groupId,
                        senderId = senderId,
                        senderName = senderName,
                    )
                }
                if (matching.isNotEmpty()) {
                    flow.value = messages.values.toList().sortedByDescending { it.sentAt }
                }
                return matching.size
            }
        }

        override suspend fun markReadUpTo(conversationId: String, selfId: String, upToMessageId: String) {
            synchronized(messages) {
                val threshold = messages[upToMessageId]?.sentAt ?: return
                messages.values
                    .filter {
                        it.conversationId == conversationId && it.senderId == selfId &&
                            it.status != "READ" && it.sentAt <= threshold
                    }
                    .forEach { messages[it.localId] = it.copy(status = "READ") }
                flow.value = messages.values.toList().sortedByDescending { it.sentAt }
            }
        }
    }

    private class FakeConversationDao : ConversationDao {
        val conversations = ConcurrentHashMap<String, ConversationEntity>()
        val flow = MutableStateFlow<List<ConversationEntity>>(emptyList())

        override suspend fun upsert(conversation: ConversationEntity) {
            conversations[conversation.id] = conversation
            flow.value = conversations.values.toList()
        }

        override fun observeAll(): Flow<List<ConversationEntity>> = flow

        override suspend fun get(id: String): ConversationEntity? = conversations[id]

        override suspend fun getByIds(ids: List<String>): List<ConversationEntity> =
            ids.mapNotNull { conversations[it] }

        override suspend fun setArchived(id: String, archived: Boolean) {
            conversations[id]?.let { conversations[id] = it.copy(archived = archived); flow.value = conversations.values.toList() }
        }

        override suspend fun setPinned(id: String, pinned: Boolean) {
            conversations[id]?.let { conversations[id] = it.copy(pinned = pinned); flow.value = conversations.values.toList() }
        }

        override suspend fun setMuted(id: String, muted: Boolean) {
            conversations[id]?.let { conversations[id] = it.copy(muted = muted); flow.value = conversations.values.toList() }
        }

        override suspend fun setRadioPolicy(id: String, radioPolicy: String) {
            conversations[id]?.let {
                if (!it.isGroup) {
                    conversations[id] = it.copy(radioPolicy = radioPolicy)
                    flow.value = conversations.values.toList()
                }
            }
        }

        override suspend fun updateLastReadCursor(id: String, cursor: String) {
            conversations[id]?.let {
                conversations[id] = it.copy(lastReadCursor = cursor)
                flow.value = conversations.values.toList()
            }
        }

        override suspend fun clearLastReadCursor(id: String) {
            conversations[id]?.let {
                conversations[id] = it.copy(lastReadCursor = null)
                flow.value = conversations.values.toList()
            }
        }

        override suspend fun deleteConversations(ids: List<String>) {
            ids.forEach { conversations.remove(it) }
            flow.value = conversations.values.toList()
        }

        override suspend fun updateDirectTitle(id: String, title: String) {
            conversations[id]?.let {
                if (!it.isGroup) {
                    conversations[id] = it.copy(title = title)
                    flow.value = conversations.values.toList()
                }
            }
        }
    }

    private class FakeOutboxDao : OutboxDao {
        val queue = ConcurrentHashMap<String, OutboxEntity>()
        val countFlow = MutableStateFlow(0)

        override suspend fun enqueue(item: OutboxEntity): Long {
            queue[item.localId] = item
            countFlow.value = queue.size
            return 1L
        }

        override suspend fun dueForDelivery(now: Long, limit: Int): List<OutboxEntity> =
            queue.values
                .filter { it.nextAttemptAt <= now }
                .sortedBy { it.nextAttemptAt }
                .take(limit)

        override suspend fun unacknowledgedToPeer(peerId: String, senderId: String): List<String> = queue.keys.toList()

        override suspend fun incrementAttempts(localId: String) {
            queue[localId]?.let { queue[localId] = it.copy(attempts = it.attempts + 1) }
        }

        override suspend fun rescheduleAttempt(localId: String, nextAttemptAt: Long) {
            queue[localId]?.let {
                queue[localId] = it.copy(attempts = it.attempts + 1, nextAttemptAt = nextAttemptAt)
            }
        }

        override suspend fun makePendingDue(now: Long) {
            queue.keys.forEach { localId ->
                queue[localId]?.let { queue[localId] = it.copy(attempts = 0, nextAttemptAt = now) }
            }
        }

        override suspend fun makePendingDueForPeer(peerId: String, senderId: String, now: Long) =
            error("This outbox fake has no message store")

        override suspend fun delete(localId: String) {
            queue.remove(localId)
            countFlow.value = queue.size
        }

        override fun observeCount(): Flow<Int> = countFlow
    }

    private class FakeReceiptDao : ReceiptDao {
        val receipts = mutableListOf<ReceiptEntity>()
        val flow = MutableStateFlow<List<ReceiptEntity>>(emptyList())

        override suspend fun insert(receipt: ReceiptEntity): Long {
            receipts.add(receipt)
            flow.value = receipts.toList()
            return 1L
        }

        override fun observeForMessage(messageId: String): Flow<List<ReceiptEntity>> = flow

        override suspend fun countForMessage(messageId: String): Int =
            receipts.count { it.messageId == messageId }
    }

    /**
     * Minimal radio port for the receipt path of F34: only [receiptFlow] is driven; the send/inbound sides
     * are inert so a test can hand the repository an ACK without a radio.
     */
    private class FakeRadioOutboxPort : com.transfer.flash.core.messaging.radio.RadioOutboxPort {
        val receiptFlow =
            kotlinx.coroutines.flow.MutableSharedFlow<com.transfer.flash.core.messaging.radio.RadioDeliveryReceipt>(replay = 16)

        override val isGatewayEnabled: Boolean = true

        /** Set false to model a gateway that is on while the serial/Bluetooth link is down. */
        @kotlin.concurrent.Volatile
        var connected: Boolean = true
        override val isConnected: Boolean get() = connected
        override val connectionStatus: MutableStateFlow<com.transfer.flash.core.messaging.radio.RadioGatewayConnectionStatus> =
            MutableStateFlow(com.transfer.flash.core.messaging.radio.RadioGatewayConnectionStatus.CONNECTED)

        /** Whether this device holds the peer's radio key (ADR-227). */
        @kotlin.concurrent.Volatile
        var reachable: Boolean = true

        /** Message ids handed to the transmitter, in order (ADR-229 path-order tests). */
        val textSent: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf<String>())

        override fun isRadioReachable(recipientDeviceId: String): Boolean = reachable

        override suspend fun sendTextMessage(
            recipientDeviceId: String,
            messageId: String,
            text: String,
            sentAt: Long,
            emergency: Boolean,
        ): com.transfer.flash.core.messaging.radio.RadioSendResult {
            textSent += messageId
            return com.transfer.flash.core.messaging.radio.RadioSendResult.SentWaitingAck
        }

        override val inboundMessages: Flow<com.transfer.flash.core.messaging.radio.RadioInboundMessage> =
            kotlinx.coroutines.flow.MutableSharedFlow()

        override val deliveryReceipts: Flow<com.transfer.flash.core.messaging.radio.RadioDeliveryReceipt> =
            receiptFlow
    }

    private class FakeDraftDao : DraftDao {
        val drafts = ConcurrentHashMap<String, DraftEntity>()
        val flow = MutableStateFlow<DraftEntity?>(null)

        override suspend fun upsert(draft: DraftEntity) {
            drafts[draft.conversationId] = draft
            flow.value = draft
        }

        override fun observePreviews() = flow.map { drafts.values.toList() }
        override fun observeDraft(conversationId: String): Flow<DraftEntity?> = flow

        override suspend fun clear(conversationId: String) {
            drafts.remove(conversationId)
            flow.value = null
        }
    }

    private class FakeMessagePinDao : MessagePinDao {
        val rows = ConcurrentHashMap<Pair<String, String>, MessagePinEntity>()
        private val flows = ConcurrentHashMap<String, MutableStateFlow<List<String>>>()

        private fun stateFor(conversationId: String) = flows.getOrPut(conversationId) { MutableStateFlow(emptyList()) }

        private fun publish(conversationId: String) {
            stateFor(conversationId).value = rows.values
                .filter { it.conversationId == conversationId }
                .sortedWith(compareByDescending<MessagePinEntity> { it.pinnedAt }.thenBy { it.messageId })
                .map { it.messageId }
        }

        override suspend fun upsert(pin: MessagePinEntity) {
            rows[pin.conversationId to pin.messageId] = pin
            publish(pin.conversationId)
        }

        override fun observePinnedIds(conversationId: String): Flow<List<String>> = stateFor(conversationId)

        override suspend fun unpin(conversationId: String, messageId: String) {
            rows.remove(conversationId to messageId)
            publish(conversationId)
        }

        override suspend fun clearConversation(conversationId: String) {
            rows.keys.removeAll { it.first == conversationId }
            publish(conversationId)
        }
    }

    private class FakeReactionDao : ReactionDao {
        val rows = ConcurrentHashMap<Pair<String, String>, ReactionEntity>()
        val flow = MutableStateFlow<List<ReactionEntity>>(emptyList())

        override suspend fun upsert(reaction: ReactionEntity) {
            rows[reaction.messageId to reaction.emoji] = reaction
            flow.value = rows.values.toList()
        }

        override fun observeForMessage(messageId: String): Flow<List<ReactionEntity>> = flow

        override fun observeForConversation(conversationId: String): Flow<List<ReactionEntity>> = flow

        override suspend fun get(messageId: String, emoji: String): ReactionEntity? =
            rows[messageId to emoji]

        override suspend fun remove(messageId: String, emoji: String) {
            rows.remove(messageId to emoji)
            flow.value = rows.values.toList()
        }
    }

    private class FakeRecentSearchDao : RecentSearchDao {
        val recents = mutableListOf<RecentSearchEntity>()
        val flow = MutableStateFlow<List<RecentSearchEntity>>(emptyList())

        override suspend fun upsert(search: RecentSearchEntity) {
            recents.removeAll { it.query == search.query }
            recents.add(0, search)
            flow.value = recents.toList()
        }

        override fun observeRecent(limit: Int): Flow<List<RecentSearchEntity>> = flow

        override suspend fun remove(query: String) {
            recents.removeAll { it.query == query }
            flow.value = recents.toList()
        }

        override suspend fun clearAll() {
            recents.clear()
            flow.value = emptyList()
        }
    }

    @Test
    fun `pins are stored per conversation, newest first, and survive closing and reopening the chat`() = runBlocking {
        val pinDao = FakeMessagePinDao()
        val repository = newRepository(messagePinDao = pinDao)

        repository.openConversation("conv-a")
        repository.setMessagePinned("m1", true)
        kotlinx.coroutines.withTimeout(5_000) {
            while (repository.conversationState.value.pinnedMessageIds != listOf("m1")) {
                kotlinx.coroutines.delay(10)
            }
        }
        val m1Time = pinDao.rows["conv-a" to "m1"]?.pinnedAt ?: 0L
        while (System.currentTimeMillis() <= m1Time) {
            kotlinx.coroutines.delay(5)
        }
        repository.setMessagePinned("m2", true)
        kotlinx.coroutines.withTimeout(5_000) {
            while (repository.conversationState.value.pinnedMessageIds != listOf("m2", "m1")) {
                kotlinx.coroutines.delay(10)
            }
        }
        assertEquals(listOf("m2", "m1"), repository.conversationState.value.pinnedMessageIds)

        repository.closeConversation()
        repository.openConversation("conv-b")
        kotlinx.coroutines.withTimeout(5_000) {
            while (repository.conversationState.value.pinnedMessageIds.isNotEmpty()) {
                kotlinx.coroutines.delay(10)
            }
        }
        assertTrue("another chat must not see conv-a's pins", repository.conversationState.value.pinnedMessageIds.isEmpty())

        repository.openConversation("conv-a")
        kotlinx.coroutines.withTimeout(5_000) {
            while (repository.conversationState.value.pinnedMessageIds != listOf("m2", "m1")) {
                kotlinx.coroutines.delay(10)
            }
        }
        assertEquals(listOf("m2", "m1"), repository.conversationState.value.pinnedMessageIds)

        repository.setMessagePinned("m2", false)
        kotlinx.coroutines.withTimeout(5_000) {
            while (repository.conversationState.value.pinnedMessageIds != listOf("m1")) {
                kotlinx.coroutines.delay(10)
            }
        }
        assertEquals(listOf("m1"), repository.conversationState.value.pinnedMessageIds)
    }

    @Test
    fun `deleting a conversation drops its pins`() = runBlocking {
        val pinDao = FakeMessagePinDao()
        val repository = newRepository(messagePinDao = pinDao)
        repository.openConversation("conv-a")
        repository.setMessagePinned("m1", true)
        kotlinx.coroutines.delay(100)
        assertEquals(1, pinDao.rows.size)

        repository.deleteConversations(setOf("conv-a"))
        kotlinx.coroutines.delay(100)
        assertTrue(pinDao.rows.isEmpty())
    }

    @Test
    fun `radio fallback policy is persisted per direct conversation only`() = runBlocking {
        val conversations = FakeConversationDao()
        conversations.upsert(ConversationEntity(id = "peer", title = "Peer", isGroup = false))
        conversations.upsert(ConversationEntity(id = "group", title = "Group", isGroup = true))
        val repository = newRepository(conversationDao = conversations)

        repository.setRadioPolicy("peer", com.transfer.flash.core.common.model.FlashRadioPolicy.NEVER)
        repository.setRadioPolicy("group", com.transfer.flash.core.common.model.FlashRadioPolicy.NEVER)
        kotlinx.coroutines.delay(100)

        assertEquals("NEVER", conversations.get("peer")!!.radioPolicy)
        assertEquals("AUTO", conversations.get("group")!!.radioPolicy)
        repository.close()
    }

    @Test
    fun `without a pin store a pin request is ignored and the state carries none`() = runBlocking {
        val repository = newRepository()
        repository.openConversation("conv-a")
        repository.setMessagePinned("m1", true)
        kotlinx.coroutines.delay(100)
        assertTrue(repository.conversationState.value.pinnedMessageIds.isEmpty())
    }

    @Test
    fun `sendTextTo addresses the target chat and leaves the open conversation alone`() = runBlocking {
        val messageDao = FakeMessageDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = FakeOutboxDao(),
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = MessageTransportSink { _, _ -> true },
            ioDispatcher = testDispatcher,
        )

        // Forwarding to several chats must not depend on, or move, the open conversation.
        repository.openConversation("conv-alex")
        repository.sendTextTo("conv-bob", "forwarded")
        repository.sendTextTo("conv-cara", "forwarded")
        kotlinx.coroutines.delay(100)

        assertEquals(
            setOf("conv-bob", "conv-cara"),
            messageDao.messages.values.map { it.conversationId }.toSet(),
        )
        assertTrue(messageDao.messages.values.none { it.conversationId == "conv-alex" })
    }

    @Test
    fun `a draft saved by conversation id survives the close that Back performs first`() = runBlocking {
        val draftDao = FakeDraftDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = FakeMessageDao(),
            conversationDao = FakeConversationDao(),
            outboxDao = FakeOutboxDao(),
            receiptDao = FakeReceiptDao(),
            draftDao = draftDao,
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = MessageTransportSink { _, _ -> true },
            ioDispatcher = testDispatcher,
        )

        repository.openConversation("conv-alex")
        // Back: the host closes the conversation, THEN the screen leaves composition and persists its text.
        repository.closeConversation()
        repository.saveDraft("conv-alex", "unsent note to Alex")
        kotlinx.coroutines.delay(100)
        assertEquals("unsent note to Alex", draftDao.drafts["conv-alex"]?.text)

        // The id-less form still has nothing to attach to once the conversation is closed.
        repository.saveDraft("lost")
        kotlinx.coroutines.delay(100)
        assertEquals(1, draftDao.drafts.size)

        // Two-pane switch: the next chat is already active when the previous screen persists, and it must not take its text.
        repository.openConversation("conv-bob")
        repository.saveDraft("conv-alex", "alex v2")
        kotlinx.coroutines.delay(100)
        assertEquals("alex v2", draftDao.drafts["conv-alex"]?.text)
        assertTrue(draftDao.drafts["conv-bob"] == null)
    }

    @Test
    fun `sendText writes message to Room and enqueues in outbox`() = runBlocking {
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        val outboxDao = FakeOutboxDao()
        val receiptDao = FakeReceiptDao()
        val draftDao = FakeDraftDao()
        val recentSearchDao = FakeRecentSearchDao()
        val reactionDao = FakeReactionDao()

        val sentFrames = java.util.concurrent.CopyOnWriteArrayList<MessageWireFrame>()
        val transportSink = MessageTransportSink { _, frame ->
            sentFrames.add(frame)
            true
        }

        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = conversationDao,
            outboxDao = outboxDao,
            receiptDao = receiptDao,
            draftDao = draftDao,
            recentSearchDao = recentSearchDao,
            reactionDao = reactionDao,
            transportSink = transportSink,
            ioDispatcher = testDispatcher,
        )

        repository.openConversation("conv-alex")
        repository.sendText("Hello over LAN!")

        // Allow IO execution
        kotlinx.coroutines.delay(100)

        // Verify message was stored in DB
        assertEquals(1, messageDao.messages.size)
        val stored = messageDao.messages.values.first()
        assertEquals("Hello over LAN!", stored.text)
        assertEquals("my-device-id", stored.senderId)

        // Verify wire frame was dispatched
        assertEquals(1, sentFrames.size)
        val frame = sentFrames.first() as MessageWireFrame.TextMessage
        assertEquals("Hello over LAN!", frame.text)

        // ERROR-031: a successful socket write does NOT retire the row. It stays claimed — single
        // tick on screen, resend armed — until the peer's DeliveryReceipt proves the message really
        // landed. A write into a half-open socket succeeds, so deleting the row here is what made
        // that loss permanent (ticked once, never arrived, force-stop the only cure).
        assertEquals(1, outboxDao.queue.size)
        assertEquals("SENT", stored.status)

        // The receipt is the commit point: it retires the row and double-ticks the bubble.
        repository.onInboundWireFrame(
            MessageWireFrame.DeliveryReceipt(
                messageId = frame.localId,
                conversationId = "conv-alex",
                memberId = "conv-alex",
                deliveredAt = System.currentTimeMillis(),
            ),
        )
        assertEquals(0, outboxDao.queue.size)
        assertEquals("DELIVERED", messageDao.messages[frame.localId]!!.status)
    }

    @Test
    fun `onInboundWireFrame TextMessage stores message and replies with DeliveryReceipt`() = runBlocking {
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        val outboxDao = FakeOutboxDao()
        val receiptDao = FakeReceiptDao()
        val draftDao = FakeDraftDao()
        val recentSearchDao = FakeRecentSearchDao()
        val reactionDao = FakeReactionDao()

        val replyFrames = java.util.concurrent.CopyOnWriteArrayList<MessageWireFrame>()
        val replyTargets = java.util.concurrent.CopyOnWriteArrayList<String>()
        val transportSink = MessageTransportSink { target, frame ->
            replyTargets.add(target)
            replyFrames.add(frame)
            true
        }

        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = conversationDao,
            outboxDao = outboxDao,
            receiptDao = receiptDao,
            draftDao = draftDao,
            recentSearchDao = recentSearchDao,
            reactionDao = reactionDao,
            transportSink = transportSink,
            ioDispatcher = testDispatcher,
            isTrustedPeer = { true },
        )

        val inbound = MessageWireFrame.TextMessage(
            localId = "inbound-123",
            conversationId = "conv-peer",
            senderId = "peer-device-id",
            senderName = "Alex Chen",
            text = "Received fine!",
            sentAt = System.currentTimeMillis(),
        )

        repository.onInboundWireFrame(inbound)

        // Verify message stored
        assertEquals(1, messageDao.messages.size)
        val stored = messageDao.messages["inbound-123"]
        assertNotNull(stored)
        assertEquals("Received fine!", stored!!.text)

        // Regression: inbound messages must be threaded under the AUTHOR's device id
        // (frame.senderId), NOT frame.conversationId — which is our OWN id (the sender addressed us
        // by it). Threading under our own id keyed the reply's transport routing to ourselves, so
        // the responder could receive but never send back. The conversation row must key the same.
        assertEquals("peer-device-id", stored.conversationId)
        assertEquals("peer-device-id", conversationDao.conversations.values.first().id)

        // Verify delivery receipt reply was sent
        assertEquals(1, replyFrames.size)
        val receipt = replyFrames.first() as MessageWireFrame.DeliveryReceipt
        assertEquals("inbound-123", receipt.messageId)
        assertEquals("my-device-id", receipt.memberId)

        // Regression: the receipt must route to the message AUTHOR (senderId), not to
        // frame.conversationId — which on this side resolves to our own device id, so the
        // sender would never receive its DELIVERED tick.
        assertEquals("peer-device-id", replyTargets.first())
    }

    private fun inboundTextRepo(
        messageDao: FakeMessageDao,
        paired: Boolean,
        org: Boolean,
    ) = RealFlashChatRepository(
        localDeviceId = "my-device-id",
        localDisplayName = "Kali",
        messageDao = messageDao,
        conversationDao = FakeConversationDao(),
        outboxDao = FakeOutboxDao(),
        receiptDao = FakeReceiptDao(),
        draftDao = FakeDraftDao(),
        recentSearchDao = FakeRecentSearchDao(),
        reactionDao = FakeReactionDao(),
        transportSink = null,
        ioDispatcher = testDispatcher,
        isTrustedPeer = { paired },
        isOrgPeer = { org },
    )

    private fun strangerText() = MessageWireFrame.TextMessage(
        localId = "gate-1",
        conversationId = "my-device-id",
        senderId = "peer-device-id",
        senderName = "Someone",
        text = "hello",
        sentAt = System.currentTimeMillis(),
    )

    /** ERROR-1190: the first pass runs from the constructor. Unconfined runs it right there, the earliest a device can. */
    @Test
    fun `a message left from before a restart goes out on the first pass`() {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val now = System.currentTimeMillis()
        runBlocking {
            messageDao.insert(
                MessageEntity(
                    localId = "m-left", conversationId = "peer", senderId = "my-device-id", senderName = "Kali",
                    text = "still here", sentAt = now, status = "PENDING",
                ),
            )
            outboxDao.enqueue(OutboxEntity(localId = "m-left", attempts = 0, nextAttemptAt = 0L, payloadJson = "still here", createdAt = now))
        }
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = MessageTransportSink { _, frame -> sent += (frame as MessageWireFrame.TextMessage).localId; true },
            scope = scope,
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
        )

        assertEquals(listOf("m-left"), sent.toList())
        repository.close()
    }

    // SEC-D28-01 / SEC-D05-01: the capability predicate was tested in isolation, but nothing proved the inbound path used it.
    @Test
    fun `an unpaired non-colleague LAN text message is dropped and stores nothing`() = runBlocking {
        val messageDao = FakeMessageDao()
        inboundTextRepo(messageDao, paired = false, org = false).onInboundWireFrame(strangerText())
        assertEquals(0, messageDao.messages.size)
    }

    @Test
    fun `a paired sender and a verified colleague are both accepted over LAN`() = runBlocking {
        val pairedDao = FakeMessageDao()
        inboundTextRepo(pairedDao, paired = true, org = false).onInboundWireFrame(strangerText())
        assertEquals(1, pairedDao.messages.size)

        val orgDao = FakeMessageDao()
        inboundTextRepo(orgDao, paired = false, org = true).onInboundWireFrame(strangerText())
        assertEquals(1, orgDao.messages.size)
    }

    @Test
    fun `onInboundWireFrame drops frames when transportPeerId does not match claim author`() = runBlocking {
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        val outboxDao = FakeOutboxDao()
        val receiptDao = FakeReceiptDao()
        val draftDao = FakeDraftDao()
        val recentSearchDao = FakeRecentSearchDao()
        val reactionDao = FakeReactionDao()

        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = conversationDao,
            outboxDao = outboxDao,
            receiptDao = receiptDao,
            draftDao = draftDao,
            recentSearchDao = recentSearchDao,
            reactionDao = reactionDao,
            transportSink = null,
            ioDispatcher = testDispatcher,
            isTrustedPeer = { true },
        )

        val spoofedText = MessageWireFrame.TextMessage(
            localId = "spoof-1",
            conversationId = "my-device-id",
            senderId = "victim-device-id",
            senderName = "Victim",
            text = "Spoofed text",
            sentAt = System.currentTimeMillis(),
        )

        // Transport peer is "attacker-device-id", but claimed senderId is "victim-device-id"
        repository.onInboundWireFrame(spoofedText, transportPeerId = "attacker-device-id")
        assertNull(messageDao.messages["spoof-1"])

        // Valid transport peer matching senderId
        repository.onInboundWireFrame(spoofedText, transportPeerId = "victim-device-id")
        assertNotNull(messageDao.messages["spoof-1"])

        // Spoofed DeliveryReceipt
        val spoofedReceipt = MessageWireFrame.DeliveryReceipt(
            messageId = "msg-1",
            conversationId = "my-device-id",
            memberId = "victim-device-id",
            deliveredAt = System.currentTimeMillis(),
        )
        repository.onInboundWireFrame(spoofedReceipt, transportPeerId = "attacker-device-id")
        assertEquals(0, receiptDao.receipts.size)

        // Spoofed ReactionFrame
        val spoofedReaction = MessageWireFrame.ReactionFrame(
            messageId = "msg-1",
            conversationId = "my-device-id",
            memberId = "victim-device-id",
            emoji = "👍",
            isAdded = true,
        )
        repository.onInboundWireFrame(spoofedReaction, transportPeerId = "attacker-device-id")
        assertNull(reactionDao.get("msg-1", "👍"))
    }

    @Test
    fun `onInboundTextMessage fires once per new row and stays silent for replayed frames`() =
        runBlocking {
            val messageDao = FakeMessageDao()
            val conversationDao = FakeConversationDao()
            val outboxDao = FakeOutboxDao()
            val receiptDao = FakeReceiptDao()
            val draftDao = FakeDraftDao()
            val recentSearchDao = FakeRecentSearchDao()
            val reactionDao = FakeReactionDao()

            val notified = java.util.Collections.synchronizedList(mutableListOf<Triple<String, String?, String>>())

            val repository = RealFlashChatRepository(
                localDeviceId = "my-device-id",
                localDisplayName = "Kali",
                messageDao = messageDao,
                conversationDao = conversationDao,
                outboxDao = outboxDao,
                receiptDao = receiptDao,
                draftDao = draftDao,
                recentSearchDao = recentSearchDao,
                reactionDao = reactionDao,
                transportSink = null,
                ioDispatcher = testDispatcher,
                isTrustedPeer = { true },
                onInboundTextMessage = { conversationId, senderName, text ->
                    notified.add(Triple(conversationId, senderName, text))
                },
            )

            val frame = MessageWireFrame.TextMessage(
                localId = "notify-1",
                conversationId = "my-device-id",
                senderId = "peer-device-id",
                senderName = "Alex Chen",
                text = "Ping while backgrounded",
                sentAt = System.currentTimeMillis(),
            )

            // First sighting: row inserted → host notified (Bug 7 wiring).
            repository.onInboundWireFrame(frame)
            kotlinx.coroutines.delay(50)
            assertEquals(1, notified.size)
            assertEquals(Triple("peer-device-id", "Alex Chen", "Ping while backgrounded"), notified.first())

            // Replay (peer reconnect redelivers the same localId): Room IGNORE-conflicts,
            // so the notification callback must NOT fire again.
            repository.onInboundWireFrame(frame)
            repository.onInboundWireFrame(frame)
            kotlinx.coroutines.delay(50)
            assertEquals(1, notified.size)
        }

    @Test
    fun `onInboundAttachment fires only when the attachment row is newly inserted`() =
        runBlocking {
            val messageDao = FakeMessageDao()
            val conversationDao = FakeConversationDao()
            val outboxDao = FakeOutboxDao()
            val receiptDao = FakeReceiptDao()
            val draftDao = FakeDraftDao()
            val recentSearchDao = FakeRecentSearchDao()
            val reactionDao = FakeReactionDao()

            val notified = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())

            val repository = RealFlashChatRepository(
                localDeviceId = "my-device-id",
                localDisplayName = "Kali",
                messageDao = messageDao,
                conversationDao = conversationDao,
                outboxDao = outboxDao,
                receiptDao = receiptDao,
                draftDao = draftDao,
                recentSearchDao = recentSearchDao,
                reactionDao = reactionDao,
                transportSink = null,
                ioDispatcher = testDispatcher,
                onInboundAttachment = { conversationId, _, fileName, _ ->
                    notified.add(conversationId to fileName)
                },
            )

            // First accept: row minted → notified.
            repository.onInboundAttachment(
                peerDeviceId = "peer-device-id",
                transferId = "transfer-1",
                fileName = "photo.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 1024,
            )
            kotlinx.coroutines.delay(100)
            assertEquals(listOf("peer-device-id" to "photo.jpg"), notified)

            // Replay of the same transferId (existsAttachment guard): silent.
            repository.onInboundAttachment(
                peerDeviceId = "peer-device-id",
                transferId = "transfer-1",
                fileName = "photo.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 1024,
            )
            kotlinx.coroutines.delay(100)
            assertEquals(1, notified.size)
        }

    /** ERROR-1172: "Mute" was stored and shown, and every message still raised a notification. */
    @Test
    fun `a muted chat takes its messages and files in without alerting`() = runBlocking {
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        val alerts = java.util.Collections.synchronizedList(mutableListOf<String>())
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = conversationDao,
            outboxDao = FakeOutboxDao(),
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = null,
            // Everything runs in the caller, so when a call returns its alert was given or withheld.
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            isTrustedPeer = { true },
            onInboundTextMessage = { _, _, text -> alerts += text },
            onInboundAttachment = { _, _, fileName, _ -> alerts += fileName },
        )
        suspend fun receive(n: Int) {
            repository.onInboundWireFrame(
                MessageWireFrame.TextMessage(
                    localId = "text-$n", conversationId = "my-device-id", senderId = "peer-1", senderName = "Alex",
                    text = "text $n", sentAt = System.currentTimeMillis(),
                ),
            )
            repository.onInboundAttachment("peer-1", "transfer-$n", "photo-$n.jpg", "image/jpeg", 1024)
            assertTrue(messageDao.getByLocalId("text-$n") != null && messageDao.existsAttachment("transfer-$n"))
        }

        receive(1)
        assertEquals(setOf("text 1", "photo-1.jpg"), alerts.toSet())

        conversationDao.setMuted("peer-1", true)
        assertTrue("a file whose message has not arrived yet", repository.isTransferInMutedChat("transfer-next", "peer-1"))
        assertFalse("someone else's file", repository.isTransferInMutedChat("transfer-next", "peer-2"))
        receive(2)
        assertEquals("muted: stored, not announced", 2, alerts.size)
        assertTrue("a new message must not unmute the chat", conversationDao.get("peer-1")!!.muted)

        conversationDao.setMuted("peer-1", false)
        receive(3)
        assertEquals(setOf("text 1", "photo-1.jpg", "text 3", "photo-3.jpg"), alerts.toSet())
    }

    @Test
    fun `racing receive callbacks insert one bubble per attachment transfer`() = runBlocking {
        for ((fileName, mimeType) in listOf("photo.jpg" to "image/jpeg", "voice.m4a" to "audio/mp4")) {
            val storedMessages = FakeMessageDao()
            val reads = AtomicInteger()
            val writes = AtomicInteger()
            val bothMissed = CompletableDeferred<Unit>()
            val bothInserted = CompletableDeferred<Unit>()
            val notified = CompletableDeferred<Unit>()
            val messageDao = object : MessageDao by storedMessages {
                override suspend fun existsAttachment(transferId: String): Boolean {
                    val exists = storedMessages.existsAttachment(transferId)
                    if (reads.incrementAndGet() == 2) bothMissed.complete(Unit)
                    bothMissed.await()
                    return exists
                }

                override suspend fun insert(message: MessageEntity): Long {
                    val result = storedMessages.insert(message)
                    if (writes.incrementAndGet() == 2) bothInserted.complete(Unit)
                    return result
                }
            }
            val repository = RealFlashChatRepository(
                localDeviceId = "my-device-id",
                localDisplayName = "Kali",
                messageDao = messageDao,
                conversationDao = FakeConversationDao(),
                outboxDao = FakeOutboxDao(),
                receiptDao = FakeReceiptDao(),
                draftDao = FakeDraftDao(),
                recentSearchDao = FakeRecentSearchDao(),
                reactionDao = FakeReactionDao(),
                transportSink = null,
                ioDispatcher = testDispatcher,
                onInboundAttachment = { _, _, _, _ -> notified.complete(Unit) },
            )

            repeat(2) {
                repository.onInboundAttachment("peer-device-id", "transfer-1", fileName, mimeType, 1024)
            }

            withTimeout(5_000) {
                bothInserted.await()
                notified.await()
            }
            assertEquals(1, storedMessages.messages.size)
            assertEquals(mimeType, storedMessages.messages.values.single().attachmentMime)
        }
    }

    /**
     * The image branch of `applyAttachment` used to render a tile for any status, so a received photo
     * arrived as a gradient placeholder with nothing to decode and — because a tile has no
     * Accept/Decline row — no way to fetch the bytes either. It must behave like the video branch:
     * file card until the file is local, tile afterwards, with the path stamped onto the row so the
     * preview survives process death (live progress is in-memory only).
     */
    @Test
    fun `an inbound image offer stays a file card until its bytes land, then becomes a thumbnail`() =
        runBlocking {
            val messageDao = FakeMessageDao()
            val progress = MutableStateFlow<Map<String, FlashAttachmentProgress>>(emptyMap())

            val repository = RealFlashChatRepository(
                localDeviceId = "my-device-id",
                localDisplayName = "Kali",
                messageDao = messageDao,
                conversationDao = FakeConversationDao(),
                outboxDao = FakeOutboxDao(),
                receiptDao = FakeReceiptDao(),
                draftDao = FakeDraftDao(),
                recentSearchDao = FakeRecentSearchDao(),
                reactionDao = FakeReactionDao(),
                transportSink = null,
                ioDispatcher = testDispatcher,
                attachmentProgress = progress,
            )

            repository.onInboundAttachment(
                peerDeviceId = "peer-device-id",
                transferId = "transfer-1",
                fileName = "photo.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 1024,
            )
            repository.openConversation("peer-device-id")
            progress.value = mapOf(
                "transfer-1" to FlashAttachmentProgress(
                    progress = 0f,
                    status = FlashFileTransferStatus.AwaitingAcceptance,
                ),
            )
            kotlinx.coroutines.delay(200)

            val offered = repository.conversationState.value.messages
                .single { it.fileAttachments.isNotEmpty() || it.images.isNotEmpty() }
            assertTrue("an un-accepted offer must not render as a tile", offered.images.isEmpty())
            assertEquals(
                FlashFileTransferStatus.AwaitingAcceptance,
                offered.fileAttachments.single().transferStatus,
            )

            val received = "/storage/FlashReceived/transfer-1/photo.jpg"
            progress.value = mapOf(
                "transfer-1" to FlashAttachmentProgress(
                    progress = 1f,
                    status = FlashFileTransferStatus.Downloaded,
                    localPath = received,
                ),
            )
            kotlinx.coroutines.delay(200)

            val downloaded = repository.conversationState.value.messages
                .single { it.fileAttachments.isNotEmpty() || it.images.isNotEmpty() }
            assertTrue("a received image must render as a tile", downloaded.fileAttachments.isEmpty())
            assertEquals(received, downloaded.images.single().uri)
            // Stamped on the row: without this the tile reverts to an undecodable placeholder as
            // soon as the in-memory transfer list is gone.
            assertEquals(
                received,
                messageDao.messages.values.single { it.attachmentTransferId == "transfer-1" }.attachmentPath,
            )
        }

    /**
     * HUBFILE-U45 (ADR-216): a file through the hub says so in its bubble, and while it waits it shows the hub's own
     * reason, never "Waiting for Wi-Fi." (false on mobile data). A LAN file keeps its old line.
     */
    @Test
    fun `HUBFILE-U45 a hub file's bubble line names the hub and its reason, a LAN file keeps Wi-Fi`() =
        runBlocking {
            val progress = MutableStateFlow<Map<String, FlashAttachmentProgress>>(emptyMap())
            val repository = RealFlashChatRepository(
                localDeviceId = "my-device-id",
                localDisplayName = "Kali",
                messageDao = FakeMessageDao(),
                conversationDao = FakeConversationDao(),
                outboxDao = FakeOutboxDao(),
                receiptDao = FakeReceiptDao(),
                draftDao = FakeDraftDao(),
                recentSearchDao = FakeRecentSearchDao(),
                reactionDao = FakeReactionDao(),
                transportSink = null,
                ioDispatcher = testDispatcher,
                attachmentProgress = progress,
            )
            repository.onInboundAttachment("peer-device-id", "hub-i-1", "report.pdf", "application/pdf", 3_000_000)
            repository.onInboundAttachment("peer-device-id", "lan-1", "notes.pdf", "application/pdf", 3_000)
            repository.openConversation("peer-device-id")
            val offline = "The hub cannot be reached. It will continue when the connection is back."

            suspend fun lines(hub: FlashAttachmentProgress, lan: FlashAttachmentProgress): Pair<String?, String?> {
                progress.value = mapOf("hub-i-1" to hub, "lan-1" to lan)
                kotlinx.coroutines.delay(200)
                val cards = repository.conversationState.value.messages.flatMap { it.fileAttachments }
                return cards.single { it.id == "hub-i-1" }.detailLine to cards.single { it.id == "lan-1" }.detailLine
            }

            val waitingLan = FlashAttachmentProgress(0.2f, FlashFileTransferStatus.Transferring, waitReason = "WaitingForNetwork")
            val (running, _) = lines(FlashAttachmentProgress(0.4f, FlashFileTransferStatus.Transferring, viaHub = true), waitingLan)
            assertEquals("Receiving through the hub…", running)

            val (waiting, lan) = lines(
                FlashAttachmentProgress(0.4f, FlashFileTransferStatus.Transferring, waitReason = "WaitingForNetwork", errorMessage = offline, viaHub = true),
                waitingLan,
            )
            assertEquals(offline, waiting)
            assertEquals("Waiting for Wi-Fi.", lan)

            val (paused, _) = lines(
                FlashAttachmentProgress(0.4f, FlashFileTransferStatus.Paused, errorMessage = offline, viaHub = true),
                waitingLan,
            )
            assertEquals("a paused hub file shows Paused, not a stale network reason", null, paused)
        }

    /**
     * The transfer layer publishes progress on a 10 ms watcher tick for the whole duration of a
     * transfer, and progress is an input to the conversation `combine` — so each of those hundred
     * emissions a second used to re-derive every row in the open thread. `pacedAttachmentProgress`
     * throttles that to one value per window.
     *
     * The failure mode a throttle can introduce is losing the LAST value, and here the last value is
     * the one that matters most: it carries the received file's path, both to the bubble and to the
     * row (live progress is in-memory only, so an unstamped row loses the file on restart). This
     * drives a burst at the transfer layer's own cadence and then asserts the terminal value survived
     * it on both surfaces.
     */
    @Test
    fun `a burst of progress ticks still lands its terminal value on the row and on screen`() =
        runBlocking {
            val messageDao = FakeMessageDao()
            val progress = MutableStateFlow<Map<String, FlashAttachmentProgress>>(emptyMap())

            val repository = RealFlashChatRepository(
                localDeviceId = "my-device-id",
                localDisplayName = "Kali",
                messageDao = messageDao,
                conversationDao = FakeConversationDao(),
                outboxDao = FakeOutboxDao(),
                receiptDao = FakeReceiptDao(),
                draftDao = FakeDraftDao(),
                recentSearchDao = FakeRecentSearchDao(),
                reactionDao = FakeReactionDao(),
                transportSink = null,
                ioDispatcher = testDispatcher,
                attachmentProgress = progress,
            )

            repository.onInboundAttachment(
                peerDeviceId = "peer-device-id",
                transferId = "transfer-1",
                fileName = "clip.bin",
                mimeType = "application/octet-stream",
                sizeBytes = 8_000_000,
            )
            repository.openConversation("peer-device-id")

            // Speed changes on every tick even between ACK batches, which is exactly why the raw flow
            // never went quiet: each of these would have re-mapped the whole conversation.
            repeat(300) { i ->
                progress.value = mapOf(
                    "transfer-1" to FlashAttachmentProgress(
                        progress = i / 300f,
                        status = FlashFileTransferStatus.Transferring,
                        speedMbps = 1f + i * 0.01f,
                    ),
                )
                kotlinx.coroutines.delay(1)
            }

            val received = "/storage/FlashReceived/transfer-1/clip.bin"
            progress.value = mapOf(
                "transfer-1" to FlashAttachmentProgress(
                    progress = 1f,
                    status = FlashFileTransferStatus.Downloaded,
                    localPath = received,
                ),
            )
            kotlinx.coroutines.delay(600)

            val file = repository.conversationState.value.messages
                .single { it.fileAttachments.isNotEmpty() }
                .fileAttachments
                .single()
            assertEquals(FlashFileTransferStatus.Downloaded, file.transferStatus)
            assertEquals(received, file.localUri)
            assertEquals(
                received,
                messageDao.messages.values.single { it.attachmentTransferId == "transfer-1" }.attachmentPath,
            )
        }

    @Test
    fun `outbox drain preserves the composing conversationId after the active conversation changes`() =
        runBlocking {
            val messageDao = FakeMessageDao()
            val conversationDao = FakeConversationDao()
            val outboxDao = FakeOutboxDao()
            val receiptDao = FakeReceiptDao()
            val draftDao = FakeDraftDao()
            val recentSearchDao = FakeRecentSearchDao()
            val reactionDao = FakeReactionDao()

            // The transport refuses until `deliver` flips true, so the message composed in conv-A
            // stays queued and is only actually dispatched by a later background drain — by which
            // point the active conversation has moved to conv-B. The recovered conversationId must
            // still be conv-A (from the durable message row), never conv-B or "general".
            val deliver = java.util.concurrent.atomic.AtomicBoolean(false)
            val dispatched = java.util.Collections.synchronizedList(mutableListOf<MessageWireFrame.TextMessage>())
            val transportSink = MessageTransportSink { _, frame ->
                if (frame is MessageWireFrame.TextMessage && deliver.get()) {
                    dispatched.add(frame)
                    true
                } else {
                    false
                }
            }

            val repository = RealFlashChatRepository(
                localDeviceId = "my-device-id",
                localDisplayName = "Kali",
                messageDao = messageDao,
                conversationDao = conversationDao,
                outboxDao = outboxDao,
                receiptDao = receiptDao,
                draftDao = draftDao,
                recentSearchDao = recentSearchDao,
                reactionDao = reactionDao,
                transportSink = transportSink,
                ioDispatcher = testDispatcher,
            )

            repository.openConversation("conv-A")
            repository.sendText("message for A")
            kotlinx.coroutines.delay(100)
            // Immediate drain refused delivery, so the row is still queued.
            assertEquals(1, outboxDao.queue.size)

            // User navigates away; a deferred drain will now run with a different active conversation.
            repository.openConversation("conv-B")
            deliver.set(true)

            val deadline = System.currentTimeMillis() + 6_000
            while (dispatched.isEmpty() && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(50)
            }

            assertEquals(1, dispatched.size)
            assertEquals("conv-A", dispatched.first().conversationId)
            assertEquals("message for A", dispatched.first().text)
            // ERROR-031: the row outlives the successful write and waits for the peer's receipt.
            assertTrue("row should await acknowledgement", outboxDao.queue.containsKey(dispatched.first().localId))
        }

    @Test
    fun `searchMessageBodies returns distinct conversation ids for body matches`() = runBlocking {
        val messageDao = FakeMessageDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = FakeOutboxDao(),
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = null,
            ioDispatcher = testDispatcher,
        )

        // Two messages in conv-A (only one matches), one match in conv-B, one non-match in conv-C,
        // and a tombstoned match that must be excluded.
        messageDao.insert(msg("m1", "conv-A", "let's ship the release build tonight"))
        messageDao.insert(msg("m2", "conv-A", "unrelated chatter"))
        messageDao.insert(msg("m3", "conv-B", "the BUILD is green"))
        messageDao.insert(msg("m4", "conv-C", "lunch?"))
        messageDao.insert(msg("m5", "conv-D", "old build note").copy(deletedAt = 1L))

        val matches = repository.searchMessageBodies("build")

        // conv-A and conv-B match (case-insensitively); conv-C never matched; conv-D is tombstoned.
        // conv-A appears once despite two rows.
        assertEquals(setOf("conv-A", "conv-B"), matches)

        // Blank query short-circuits to empty without touching the DAO.
        assertTrue(repository.searchMessageBodies("   ").isEmpty())
    }

    @Test
    fun `searchChats separates message hits from attachment-name hits with chat context`() = runBlocking {
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        conversationDao.upsert(ConversationEntity(id = "conv-A", title = "Design Team", isGroup = true))
        val repository = newRepository(messageDao = messageDao, conversationDao = conversationDao)

        messageDao.insert(
            msg("m1", "conv-A", "ship the release build").copy(
                attachmentName = "Budget_Q4.pdf",
                attachmentMime = "application/pdf",
                attachmentSize = 12_345L,
            ),
        )
        messageDao.insert(
            msg("m2", "conv-A", "nothing here").copy(attachmentName = "notes.txt"),
        )
        messageDao.insert(msg("m3", "conv-A", "the budget is approved"))
        messageDao.insert(msg("m4", "conv-A", "old budget note").copy(deletedAt = 1L))

        val results = repository.searchChats("budget")

        // Only the text row is a message hit; the attachment row is a file hit; the tombstoned row
        // is invisible to both.
        assertEquals(listOf("m3"), results.messageHits.map { it.messageId })
        assertEquals(listOf("m1"), results.fileHits.map { it.messageId })

        val file = results.fileHits.single()
        assertEquals("Budget_Q4.pdf", file.fileName)
        assertEquals("Design Team", file.conversationTitle)
        assertEquals("Peer", file.senderName)
        assertEquals(12_345L, file.fileSizeBytes)
        assertEquals("application/pdf", file.mimeType)
        assertEquals("conv-A", file.conversationId)

        // The conversation-id view used by the list filter is derived from both hit kinds.
        assertEquals(setOf("conv-A"), results.conversationIds)
        assertTrue(repository.searchMessageBodies("   ").isEmpty())
        assertTrue(repository.searchChats("   ").isEmpty)
    }

    @Test
    fun `searchChats gives a text match with a non-matching attachment one message hit and no file hit`() = runBlocking {
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        conversationDao.upsert(ConversationEntity(id = "conv-A", title = "Design Team", isGroup = true))
        val repository = newRepository(messageDao = messageDao, conversationDao = conversationDao)

        messageDao.insert(
            msg("m1", "conv-A", "ship the release build").copy(
                attachmentName = "Budget_Q4.pdf",
                attachmentMime = "application/pdf",
                attachmentSize = 12_345L,
            ),
        )

        val results = repository.searchChats("release")

        assertEquals(listOf("m1"), results.messageHits.map { it.messageId })
        assertTrue("the attachment name did not match, so it is not a file hit", results.fileHits.isEmpty())
    }

    @Test
    fun `recent searches are recorded trimmed, deduplicated and cleared`() = runBlocking {
        val recentSearchDao = FakeRecentSearchDao()
        val repository = newRepository(recentSearchDao = recentSearchDao)

        repository.recordRecentSearch("  budget ")
        repository.recordRecentSearch("invoice")
        repository.recordRecentSearch("budget")
        repository.recordRecentSearch("   ")

        assertEquals(listOf("budget", "invoice"), repository.observeRecentSearches(8).first())

        repository.clearRecentSearches()

        assertTrue(repository.observeRecentSearches(8).first().isEmpty())
    }

    @Test
    fun `failed outbox delivery backs off instead of retrying every tick`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            // Transport always refuses, so every drain attempt fails.
            transportSink = MessageTransportSink { _, _ -> false },
            ioDispatcher = testDispatcher,
        )
        val now = System.currentTimeMillis()
        messageDao.insert(msg("m-bo", "conv-A", "later").copy(status = "PENDING"))
        outboxDao.enqueue(
            OutboxEntity(localId = "m-bo", attempts = 0, nextAttemptAt = now, payloadJson = "later", createdAt = now),
        )

        // Wait for the ~1 Hz drain loop to make its first failed attempt.
        val deadline = System.currentTimeMillis() + 3_000
        while ((outboxDao.queue["m-bo"]?.attempts ?: 0) == 0 && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        val row = outboxDao.queue["m-bo"]!!
        assertTrue("attempt should have been recorded", row.attempts >= 1)
        // Backoff pushed the next retry into the future rather than leaving it due every tick.
        assertTrue("next attempt should be scheduled ahead", row.nextAttemptAt > now)
        // Not yet at the cap, so the message is still pending (not Failed).
        assertEquals("PENDING", messageDao.messages["m-bo"]!!.status)
    }

    @Test
    fun `notifyPeerSessionUp flushes a queued outbox message stuck in backoff`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val sentFrames = java.util.concurrent.CopyOnWriteArrayList<MessageWireFrame>()

        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            // Sink is live again (peer reconnected): delivery now succeeds.
            transportSink = MessageTransportSink { _, frame ->
                sentFrames.add(frame)
                true
            },
            ioDispatcher = testDispatcher,
        )
        val now = System.currentTimeMillis()
        messageDao.insert(msg("m-retry", "conv-A", "queued while offline").copy(status = "PENDING"))
        // Mid-backoff state: attempts accumulated, next attempt far in the future — the 1 Hz drain
        // would skip this row (not due) and the FAILED cap was in reach.
        outboxDao.enqueue(
            OutboxEntity(
                localId = "m-retry",
                attempts = 3,
                nextAttemptAt = now + 60_000L,
                payloadJson = "queued while offline",
                createdAt = now,
            ),
        )

        // A peer session comes up: kick the outbox.
        repository.notifyPeerSessionUp()
        kotlinx.coroutines.delay(150)

        // The row was reset to due + immediately drained and delivered. ERROR-031: it stays claimed
        // until the peer acknowledges, so the proof of the flush is the frame on the wire and the
        // single tick — not an empty queue.
        assertTrue("row should await acknowledgement", outboxDao.queue.containsKey("m-retry"))
        assertEquals("SENT", messageDao.messages["m-retry"]!!.status)
        assertEquals(1, sentFrames.size)
    }

    @Test
    fun `outbox delivery gives up once the wall-clock budget expires and marks the message failed`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = MessageTransportSink { _, _ -> false },
            ioDispatcher = testDispatcher,
        )
        val now = System.currentTimeMillis()
        messageDao.insert(msg("m-cap", "conv-A", "never delivers").copy(status = "PENDING"))
        // ERROR-026: give-up is a wall-clock budget, not an attempt count. Seed a row whose
        // createdAt is already past the budget and due immediately, so the very next failed drain
        // trips the give-up path. `attempts` is deliberately low — it must NOT be what decides.
        outboxDao.enqueue(
            OutboxEntity(
                localId = "m-cap",
                attempts = 1,
                nextAttemptAt = now,
                payloadJson = "never delivers",
                createdAt = now - OUTBOX_GIVE_UP_BUDGET_MS - 1,
            ),
        )

        val deadline = System.currentTimeMillis() + 4_000
        while (outboxDao.queue.isNotEmpty() && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        // Row dropped so the drain stops re-claiming it; message surfaced as Failed.
        assertEquals(0, outboxDao.queue.size)
        assertEquals("FAILED", messageDao.messages["m-cap"]!!.status)
    }

    @Test
    fun `outbox keeps retrying a young message that has failed many times`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = MessageTransportSink { _, _ -> false },
            ioDispatcher = testDispatcher,
        )
        val now = System.currentTimeMillis()
        messageDao.insert(msg("m-young", "conv-A", "peer is dozing").copy(status = "PENDING"))
        // The exact state the old 8-attempt cap turned into a permanent FAILED: a long screen-off
        // window burns attempts fast, but the message is seconds old and the peer is coming back.
        outboxDao.enqueue(
            OutboxEntity(
                localId = "m-young",
                attempts = 20,
                nextAttemptAt = now,
                payloadJson = "peer is dozing",
                createdAt = now,
            ),
        )

        val deadline = System.currentTimeMillis() + 3_000
        while ((outboxDao.queue["m-young"]?.attempts ?: 0) <= 20 && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        // Still queued and still PENDING: attempts alone can no longer fail a message.
        assertTrue("row should still be queued", outboxDao.queue.containsKey("m-young"))
        assertEquals("PENDING", messageDao.messages["m-young"]!!.status)
    }

    @Test
    fun `a written but unacknowledged message is resent until the peer acknowledges it`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        // The sink reports success on every call — exactly what a half-open socket does: the kernel
        // accepts the bytes and nothing ever surfaces an error, while the peer receives nothing.
        val writes = java.util.concurrent.atomic.AtomicInteger(0)
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = MessageTransportSink { _, _ -> writes.incrementAndGet(); true },
            ioDispatcher = testDispatcher,
        )
        val now = System.currentTimeMillis()
        messageDao.insert(msg("m-zombie", "conv-A", "into the void").copy(senderId = "my-device-id", status = "PENDING"))
        outboxDao.enqueue(
            OutboxEntity(
                localId = "m-zombie",
                attempts = 0,
                nextAttemptAt = now,
                payloadJson = "into the void",
                createdAt = now,
            ),
        )

        // ERROR-031: the write "succeeds" and the bubble single-ticks, but with no receipt the row
        // must stay claimed and go out again on the backoff ladder. Two writes prove the resend.
        val deadline = System.currentTimeMillis() + 6_000
        while (writes.get() < 2 && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        assertTrue("frame should have been resent, got ${writes.get()} write(s)", writes.get() >= 2)
        assertEquals("SENT", messageDao.messages["m-zombie"]!!.status)
        assertTrue("row must survive an unacknowledged write", outboxDao.queue.containsKey("m-zombie"))

        // The peer finally answers: the row retires and the bubble double-ticks.
        repository.onInboundWireFrame(
            MessageWireFrame.DeliveryReceipt(
                messageId = "m-zombie",
                conversationId = "conv-A",
                memberId = "conv-A",
                deliveredAt = System.currentTimeMillis(),
            ),
        )
        assertFalse("receipt must retire the row", outboxDao.queue.containsKey("m-zombie"))
        assertEquals("DELIVERED", messageDao.messages["m-zombie"]!!.status)

        // And the resend stops: no further write once the row is gone.
        val settled = writes.get()
        kotlinx.coroutines.delay(1_500)
        assertEquals(settled, writes.get())
    }

    // ===================== Delivery status is monotonic (F34 of the 2026-10-22 review) =====================

    /**
     * A `DeliveryReceipt` is not the last word: the peer reads the message and sends `ReadReceipt`, and a
     * late, duplicated or hub-side copy of the delivery receipt can still arrive afterwards (the same
     * message can be acknowledged on two paths). The row must not walk back from READ to DELIVERED, which
     * would flip the bubble's ticks from blue to grey on an already-read message.
     */
    @Test
    fun `a delivery receipt arriving after a read receipt leaves the row READ`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            ioDispatcher = testDispatcher,
        )
        messageDao.insert(
            msg("m-read", "peer-device-id", "already read").copy(senderId = "my-device-id", status = "READ"),
        )
        outboxDao.enqueue(
            OutboxEntity(
                localId = "m-read",
                attempts = 0,
                nextAttemptAt = System.currentTimeMillis(),
                payloadJson = "already read",
                createdAt = System.currentTimeMillis(),
            ),
        )

        repository.onInboundWireFrame(
            MessageWireFrame.DeliveryReceipt(
                messageId = "m-read",
                conversationId = "peer-device-id",
                memberId = "peer-device-id",
                deliveredAt = System.currentTimeMillis(),
            ),
        )

        assertEquals("READ", messageDao.messages["m-read"]!!.status)
        // The receipt is still the outbox row's commit point: the row retires whatever the tick shows.
        assertFalse(outboxDao.queue.containsKey("m-read"))
    }

    /**
     * The guard excludes only the two acknowledged states, so a message the drain had given up on still
     * becomes DELIVERED when the peer's receipt finally arrives (ERROR-031's own rule).
     */
    @Test
    fun `a delivery receipt still turns a failed row into delivered`() = runBlocking {
        val messageDao = FakeMessageDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = FakeOutboxDao(),
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            ioDispatcher = testDispatcher,
        )
        messageDao.insert(
            msg("m-failed", "peer-device-id", "late answer").copy(senderId = "my-device-id", status = "FAILED"),
        )

        repository.onInboundWireFrame(
            MessageWireFrame.DeliveryReceipt(
                messageId = "m-failed",
                conversationId = "peer-device-id",
                memberId = "peer-device-id",
                deliveredAt = System.currentTimeMillis(),
            ),
        )

        assertEquals("DELIVERED", messageDao.messages["m-failed"]!!.status)
    }

    /**
     * The radio path has its own receipt callback (the gateway's ACK, [RadioOutboxPort.deliveryReceipts]);
     * it must use the same guarded write, or a later ACK rewrites an acknowledged row.
     */
    @Test
    fun `a radio acknowledgement arriving after a read receipt leaves the row READ`() = runBlocking {
        val messageDao = FakeMessageDao()
        val receiptDao = FakeReceiptDao()
        val port = FakeRadioOutboxPort()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = FakeOutboxDao(),
            receiptDao = receiptDao,
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            radioPort = port,
            scope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + testDispatcher,
            ),
            ioDispatcher = testDispatcher,
        )
        messageDao.insert(
            msg("m-radio", "peer-device-id", "over the air").copy(senderId = "my-device-id", status = "READ"),
        )

        port.receiptFlow.emit(
            com.transfer.flash.core.messaging.radio.RadioDeliveryReceipt(
                messageId = "m-radio",
                recipientDeviceId = "peer-device-id",
                deliveredAtMs = System.currentTimeMillis(),
            ),
        )
        // The bridge's collector runs on the repository scope; wait for the callback rather than guessing.
        val deadline = System.currentTimeMillis() + 5_000
        while (receiptDao.receipts.isEmpty() && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(20)
        }
        assertEquals(1, receiptDao.receipts.size)
        assertEquals("READ", messageDao.messages["m-radio"]!!.status)
        repository.close()
    }

    @Test
    fun `an unacknowledged message fails once the budget expires even though every write succeeded`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val writes = java.util.concurrent.atomic.AtomicInteger(0)
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = MessageTransportSink { _, _ -> writes.incrementAndGet(); true },
            ioDispatcher = testDispatcher,
        )
        val now = System.currentTimeMillis()
        messageDao.insert(msg("m-stale", "conv-A", "written, never acked").copy(status = "SENT"))
        // ERROR-031: keeping the row past a successful write must not make it immortal. The
        // wall-clock budget is therefore tested BEFORE the send, so a row whose writes keep
        // succeeding into a socket nobody reads still surfaces the 1-tap Retry after 30 minutes.
        outboxDao.enqueue(
            OutboxEntity(
                localId = "m-stale",
                attempts = 4,
                nextAttemptAt = now,
                payloadJson = "written, never acked",
                createdAt = now - OUTBOX_GIVE_UP_BUDGET_MS - 1,
            ),
        )

        val deadline = System.currentTimeMillis() + 4_000
        while (outboxDao.queue.isNotEmpty() && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        assertEquals(0, outboxDao.queue.size)
        assertEquals("FAILED", messageDao.messages["m-stale"]!!.status)
        // Give-up short-circuits ahead of the send, so the doomed frame is not re-transmitted.
        assertEquals(0, writes.get())
    }

    @Test
    fun `a resend can never walk an already delivered message back to SENT or FAILED`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = MessageTransportSink { _, _ -> true },
            ioDispatcher = testDispatcher,
        )
        val now = System.currentTimeMillis()
        // ERROR-031: rows now outlive the socket write, so a resend can race a receipt that already
        // landed. An unconditional status write would turn a double-ticked bubble back into a single
        // tick — and an expired budget would mark a delivered message Failed. Both are excluded.
        messageDao.insert(msg("m-acked", "conv-A", "already delivered").copy(status = "DELIVERED"))
        outboxDao.enqueue(
            OutboxEntity(
                localId = "m-acked",
                attempts = 1,
                nextAttemptAt = now,
                payloadJson = "already delivered",
                createdAt = now - OUTBOX_GIVE_UP_BUDGET_MS - 1,
            ),
        )

        val deadline = System.currentTimeMillis() + 4_000
        while (outboxDao.queue.isNotEmpty() && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        assertEquals(0, outboxDao.queue.size)
        assertEquals("DELIVERED", messageDao.messages["m-acked"]!!.status)
    }

    // -----------------------------------------------------------------------------------------
    // ERROR-034: no window in which the UI is shown content that isn't this thread's.
    // -----------------------------------------------------------------------------------------

    /**
     * The constructor used to seed a `"Messages"` / `"FL"` header. Nothing in the app owns that
     * name, so any frame it reached put an invented identity on screen.
     */
    @Test
    fun `initial conversation state invents no identity`() {
        val repository = newRepository()
        val header = repository.conversationState.value.header
        assertEquals("", header.title)
        assertEquals("", header.avatarInitials)
        assertFalse("no thread is open, so there is nobody to call", header.showCallActions)
        assertTrue(repository.conversationState.value.messages.isEmpty())
    }

    /**
     * The reset in [RealFlashChatRepository.openConversation] must land before the method returns.
     * The Room combine that fills the new thread is asynchronous, so anything left behind is
     * rendered under the *new* route: open B straight after A and you read A's name and messages.
     * Asserted with no `delay` on purpose — the point is that the window does not exist.
     */
    @Test
    fun `opening a second conversation never shows the first one's content`() = runBlocking {
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        conversationDao.upsert(ConversationEntity(id = "conv-a", title = "Chat A", isGroup = false, sortOrder = 1))
        conversationDao.upsert(ConversationEntity(id = "conv-b", title = "Chat B", isGroup = false, sortOrder = 2))
        val repository = newRepository(messageDao = messageDao, conversationDao = conversationDao)

        messageDao.insert(msg("m-a", "conv-a", "message in thread A"))
        repository.openConversation("conv-a")
        kotlinx.coroutines.delay(150)
        assertEquals("Chat A", repository.conversationState.value.header.title)
        assertTrue(
            "thread A must have loaded, or this test proves nothing",
            repository.conversationState.value.messages.isNotEmpty(),
        )

        repository.openConversation("conv-b")
        // Synchronously, in the same turn: no leftover rows, and A's identity is not reused. The seed may be the
        // neutral placeholder until the Room combine runs, but it must never show "Chat A" under B.
        val afterOpen = repository.conversationState.value
        assertFalse("A's title must not appear under B", afterOpen.header.title == "Chat A")
        assertTrue("A's messages must not appear under B", afterOpen.messages.isEmpty())
        assertEquals("", afterOpen.draftText)
        kotlinx.coroutines.delay(150)
        assertEquals("Chat B", repository.conversationState.value.header.title)
    }

    @Test
    fun `a direct peer with no name keeps its stored title and never shows the raw id`() = runBlocking {
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        conversationDao.upsert(
            ConversationEntity(id = "peer-device-id", title = "Flash Olive", isGroup = false, sortOrder = 1),
        )
        val repository = newRepository(
            messageDao = messageDao,
            conversationDao = conversationDao,
            peerNameResolver = { null },
        )
        messageDao.insert(msg("m-title", "peer-device-id", "hello"))

        repository.openConversation("peer-device-id")
        kotlinx.coroutines.delay(150)
        assertEquals("Flash Olive", repository.conversationState.value.header.title)

        val list = kotlinx.coroutines.withTimeout(5_000) {
            repository.chatListState.first { state ->
                state.items.any { it.id == "peer-device-id" }
            }
        }
        assertEquals("Flash Olive", list.items.first { it.id == "peer-device-id" }.title)

        // The neutral fallback, not the UUID, when no name was ever stored.
        val anonymous = newRepository(
            messageDao = FakeMessageDao().also { it.insert(msg("m-anon", "peer-anon", "hi")) },
            peerNameResolver = { null },
        )
        anonymous.openConversation("peer-anon")
        kotlinx.coroutines.delay(150)
        assertEquals("Unknown device", anonymous.conversationState.value.header.title)
    }

    /**
     * `hasLoaded` is what lets an empty chat list be read as an answer rather than as a gap. The
     * shell shows the skeleton until it flips, so it MUST flip even when Room has nothing — a
     * genuinely fresh install has to be able to reach the first-run panel.
     */
    @Test
    fun groupPreviewsUseTheActualSenderAndDraftPrecedence() = runBlocking {
        val conversations = FakeConversationDao()
        val messages = FakeMessageDao()
        for ((id, text) in listOf("voice" to "vmsg:2000:10,20", "attachment" to "")) {
            conversations.upsert(ConversationEntity(id, "Team", true))
            messages.insert(
                MessageEntity(
                    localId = id, conversationId = id, senderId = "peer-a", senderName = "Ana",
                    text = text, sentAt = 1000L, status = "SENT", attachmentName = "file.pdf",
                ),
            )
        }
        val repo = newRepository(conversationDao = conversations, messageDao = messages)
        kotlinx.coroutines.withTimeout(5000) {
            val initial = repo.chatListState.first { it.items.size == 2 }.items.associateBy { it.id }
            assertEquals("Ana: Voice message", initial.getValue("voice").comfortablePreview)
            assertEquals("Voice message", initial.getValue("voice").previewText)
            assertEquals("Ana: file.pdf", initial.getValue("attachment").comfortablePreview)
            repo.saveDraft("voice", "hello")
            val changed = repo.chatListState.first { state ->
                state.items.any { it.id == "voice" && it.previewText == "Draft: hello" }
            }
            val item = changed.items.single { it.id == "voice" }
            assertEquals("Draft: hello", item.comfortablePreview)
            assertFalse(item.previewIsMedia)
        }
    }

    @Test
    fun `chat list reports hasLoaded once Room answers, even when empty`() = runBlocking {
        // Room answers only when told to: on a busy machine it could answer before the first check below.
        val roomAnswers = CompletableDeferred<Unit>()
        val conversationDao = FakeConversationDao()
        val repository = newRepository(
            conversationDao = object : ConversationDao by conversationDao {
                override fun observeAll(): Flow<List<ConversationEntity>> = conversationDao.observeAll().onStart { roomAnswers.await() }
            },
        )
        assertFalse(
            "before the first emission an empty list means 'not known yet'",
            repository.chatListState.value.hasLoaded,
        )
        roomAnswers.complete(Unit)

        val state = kotlinx.coroutines.withTimeout(5_000) {
            repository.chatListState.first { it.hasLoaded }
        }
        assertTrue("an empty Room is a real answer and must end the skeleton", state.hasLoaded)
        assertTrue(state.items.isEmpty())
    }

    @Test
    fun `hasLoaded stays true once a row arrives`() = runBlocking {
        val conversationDao = FakeConversationDao()
        val repository = newRepository(conversationDao = conversationDao)
        kotlinx.coroutines.withTimeout(5_000) { repository.chatListState.first { it.hasLoaded } }

        conversationDao.upsert(
            ConversationEntity(
                id = "conv-alex",
                title = "Alex",
                isGroup = false,
                sortOrder = System.currentTimeMillis(),
            ),
        )

        val state = kotlinx.coroutines.withTimeout(5_000) {
            repository.chatListState.first { it.items.isNotEmpty() }
        }
        assertEquals(1, state.items.size)
        assertTrue(state.hasLoaded)
    }

    @Test
    fun `markConversationUnread clears the cursor on the repository IO dispatcher`() = runBlocking {
        val ioThread = Executors.newSingleThreadExecutor { task -> Thread(task, "mark-unread-io") }
            .asCoroutineDispatcher()
        try {
            val conversationDao = object : ConversationDao {
                val delegate = FakeConversationDao()
                val clearThreadNames = java.util.Collections.synchronizedList(mutableListOf<String>())

                override suspend fun upsert(conversation: ConversationEntity) = delegate.upsert(conversation)
                override fun observeAll(): Flow<List<ConversationEntity>> = delegate.observeAll()
                override suspend fun get(id: String): ConversationEntity? = delegate.get(id)
                override suspend fun getByIds(ids: List<String>): List<ConversationEntity> = delegate.getByIds(ids)
                override suspend fun setArchived(id: String, archived: Boolean) = delegate.setArchived(id, archived)
                override suspend fun setPinned(id: String, pinned: Boolean) = delegate.setPinned(id, pinned)
                override suspend fun setMuted(id: String, muted: Boolean) = delegate.setMuted(id, muted)
                override suspend fun setRadioPolicy(id: String, radioPolicy: String) =
                    delegate.setRadioPolicy(id, radioPolicy)
                override suspend fun updateLastReadCursor(id: String, cursor: String) =
                    delegate.updateLastReadCursor(id, cursor)
                override suspend fun clearLastReadCursor(id: String) {
                    clearThreadNames += Thread.currentThread().name
                    delegate.clearLastReadCursor(id)
                }
                override suspend fun deleteConversations(ids: List<String>) = delegate.deleteConversations(ids)
                override suspend fun updateDirectTitle(id: String, title: String) =
                    delegate.updateDirectTitle(id, title)
            }
            conversationDao.upsert(
                ConversationEntity(
                    id = "conv-unread",
                    title = "Alex",
                    isGroup = false,
                    lastReadCursor = "message-2",
                ),
            )
            val repository = RealFlashChatRepository(
                localDeviceId = "my-device-id",
                localDisplayName = "Kali",
                messageDao = FakeMessageDao(),
                conversationDao = conversationDao,
                outboxDao = FakeOutboxDao(),
                receiptDao = FakeReceiptDao(),
                draftDao = FakeDraftDao(),
                recentSearchDao = FakeRecentSearchDao(),
                reactionDao = FakeReactionDao(),
                ioDispatcher = ioThread,
            )

            repository.markConversationUnread("conv-unread")
            kotlinx.coroutines.withTimeout(5_000) {
                conversationDao.observeAll().first { rows -> rows.single().lastReadCursor == null }
            }

            assertEquals(null, conversationDao.get("conv-unread")!!.lastReadCursor)
            assertTrue(conversationDao.clearThreadNames.single().contains("mark-unread-io"))
        } finally {
            ioThread.close()
        }
    }

    // ------------------------------------------------------------------ groups (Phase 1A)

    @Test
    fun `sending an attachment to a group never clobbers the group conversation row`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val conversationDao = FakeConversationDao()
        val messageDao = FakeMessageDao()
        val repository = newRepository(
            messageDao = messageDao,
            conversationDao = conversationDao,
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a"),
        )
        val groupId = (repository.createGroup("Design Team", setOf("peer-a")) as FlashResult.Success).value

        // F1: the attachment path used to upsert ConversationEntity(isGroup=false, title=groupId),
        // a full-row replace that demoted the group to a direct chat titled with its own id.
        repository.sendAttachment(
            conversationId = groupId,
            transferId = "transfer-1",
            fileName = "Voice message.m4a",
            mimeType = "audio/mp4",
            sizeBytes = 1024,
            localPath = "/tmp/v.m4a",
        )
        kotlinx.coroutines.delay(100)

        val row = conversationDao.get(groupId)!!
        assertTrue("group row demoted to direct chat", row.isGroup)
        assertEquals("Design Team", row.title)
        assertEquals("my-device-id", row.groupCreatedBy)
        // Interim honest gate: the attachment row itself must NOT exist for a group (F4 pending).
        assertTrue(messageDao.messages.isEmpty())
    }

    /** Fakes for the two group tables, mirroring the SQL semantics of the Room DAOs. */
    private class FakeGroupMemberDao : GroupMemberDao {
        val members = ConcurrentHashMap<Pair<String, String>, GroupMemberEntity>()
        override suspend fun upsert(member: GroupMemberEntity) {
            members[member.groupId to member.deviceId] = member
        }
        override fun observeMembers(groupId: String): Flow<List<GroupMemberEntity>> =
            MutableStateFlow(members.values.filter { it.groupId == groupId }.sortedBy { it.joinedAt })
        override suspend fun activeMembers(groupId: String): List<GroupMemberEntity> =
            members.values.filter { it.groupId == groupId && it.isActive }.sortedBy { it.joinedAt }

        override suspend fun allActiveMembers(): List<GroupMemberEntity> =
            members.values.filter { it.isActive }.sortedBy { it.joinedAt }
        override suspend fun allMembers(groupId: String): List<GroupMemberEntity> =
            members.values.filter { it.groupId == groupId }.sortedBy { it.joinedAt }
        override suspend fun member(groupId: String, deviceId: String): GroupMemberEntity? =
            members[groupId to deviceId]
        override suspend fun activeCount(groupId: String): Int =
            members.values.count { it.groupId == groupId && it.isActive }
        override suspend fun activeGroupIdsFor(deviceId: String): List<String> =
            members.values.filter { it.deviceId == deviceId && it.isActive }.map { it.groupId }.distinct()
        override suspend fun updateMemberDisplayName(deviceId: String, newName: String) {
            members.replaceAll { key, entity ->
                if (key.second == deviceId) entity.copy(displayName = newName) else entity
            }
        }
    }

    private class FakeGroupDeliveryDao : GroupDeliveryDao {
        val rows = ConcurrentHashMap<Pair<String, String>, GroupDeliveryEntity>()
        private val counts = MutableStateFlow<List<GroupDeliveryCount>>(emptyList())
        private val version = MutableStateFlow(0L)

        private fun publishCounts() {
            version.update { it + 1 }
            counts.update {
                rows.values.groupBy { it.messageId }.map { (messageId, deliveries) ->
                    GroupDeliveryCount(
                        messageId = messageId,
                        deliveredTo = deliveries.count { it.state == "DELIVERED" },
                        deliveredTotal = deliveries.size,
                    )
                }
            }
        }

        override suspend fun insertAll(deliveries: List<GroupDeliveryEntity>) {
            deliveries.forEach { rows.putIfAbsent(it.messageId to it.memberId, it) }
            publishCounts()
        }
        override suspend fun pendingForMessage(messageId: String): List<GroupDeliveryEntity> =
            rows.values.filter { it.messageId == messageId && it.state != "DELIVERED" }
                .sortedBy { it.nextAttemptAt }
        override fun observeForMessage(messageId: String): Flow<List<GroupDeliveryEntity>> =
            version.map { rows.values.filter { it.messageId == messageId }.sortedBy { it.memberId } }
        override suspend fun memberCount(messageId: String): Int =
            rows.values.count { it.messageId == messageId }
        override suspend fun deliveredCount(messageId: String): Int =
            rows.values.count { it.messageId == messageId && it.state == "DELIVERED" }
        override fun observeDeliveryCounts(
            conversationId: String,
            selfId: String,
        ): Flow<List<GroupDeliveryCount>> = counts
        // The next three follow the SQL: one step per row, and a row that is already delivered is never touched again.
        override suspend fun markDelivered(messageId: String, memberId: String, deliveredAt: Long): Int {
            var changed = 0
            rows.computeIfPresent(messageId to memberId) { _, row ->
                if (row.state == "DELIVERED") row else row.copy(state = "DELIVERED", deliveredAt = deliveredAt).also { changed = 1 }
            }
            if (changed > 0) publishCounts()
            return changed
        }

        override suspend fun reschedule(messageId: String, memberId: String, state: String, nextAttemptAt: Long) {
            rows.computeIfPresent(messageId to memberId) { _, row ->
                if (row.state == "DELIVERED") row else row.copy(state = state, attempts = row.attempts + 1, nextAttemptAt = nextAttemptAt)
            }
            publishCounts()
        }

        override suspend fun makePendingDueForMember(memberId: String, now: Long) {
            rows.keys.filter { it.second == memberId }.forEach { key ->
                rows.computeIfPresent(key) { _, row -> if (row.state == "DELIVERED") row else row.copy(attempts = 0, nextAttemptAt = now) }
            }
        }

        override suspend fun deleteForMessage(messageId: String) {
            rows.keys.removeAll { it.first == messageId }
            publishCounts()
        }
    }

    @Test
    fun `group mutations never send from the caller's thread`() = runBlocking {
        // ERROR-036: createGroup used to run its blocking socket writes on the CALLER's
        // dispatcher; the UI calls it from the main thread, and the send threw
        // NetworkOnMainThreadException (and killed the live sessions). The fix hops to the
        // repository's ioDispatcher. The JVM cannot reproduce Android's main-thread detector,
        // but it CAN observe which thread the sink ran on — and it must not be the caller's.
        val ioThread = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "repo-io-test")
        }.asCoroutineDispatcher()
        try {
            val memberDao = FakeGroupMemberDao()
            val callerThread = Thread.currentThread()
            val sinkThreads = java.util.Collections.synchronizedList(mutableListOf<Thread>())
            val repository = newRepository(
                groupMemberDao = memberDao,
                trustedPeers = setOf("peer-a"),
                groupSink = { _, _ -> sinkThreads.add(Thread.currentThread()); true },
            )
            val field = RealFlashChatRepository::class.java.getDeclaredField("ioDispatcher")
            field.isAccessible = true
            field.set(repository, ioThread)

            repository.createGroup("Team", setOf("peer-a"))
            kotlinx.coroutines.delay(100)
            assertTrue(sinkThreads.isNotEmpty())
            assertTrue(
                "group send ran on the caller's thread ${callerThread.name}",
                sinkThreads.none { it === callerThread },
            )
        } finally {
            ioThread.close()
        }
    }

    @Test
    fun `state frame bootstraps the group on a device with no local record`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val conversationDao = FakeConversationDao()
        val repository = newRepository(
            conversationDao = conversationDao,
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a"),
        )

        val now = System.currentTimeMillis()
        val state = GroupWireFrame.State(
            groupId = "g-new",
            from = "peer-a",
            operationId = "op-state",
            membershipVersion = now,
            name = "Late Joiners",
            creatorId = "peer-a",
            members = listOf(
                GroupWireFrame.RosterEntry(
                    deviceId = "peer-a", displayName = "Peer A", role = "owner",
                    joinedAt = now, membershipVersion = now, operationId = "op-create", isActive = true,
                ),
                GroupWireFrame.RosterEntry(
                    deviceId = "my-device-id", displayName = "Me", role = "member",
                    joinedAt = now, membershipVersion = now, operationId = "op-create", isActive = true,
                ),
                GroupWireFrame.RosterEntry(
                    deviceId = "peer-b", displayName = "Peer B", role = "member",
                    joinedAt = now, membershipVersion = now, operationId = "op-create", isActive = true,
                ),
            ),
        )
        repository.onInboundGroupWireFrame("peer-a", state)

        val row = conversationDao.get("g-new")!!
        assertTrue(row.isGroup)
        assertEquals("Late Joiners", row.title)
        assertEquals("peer-a", row.groupCreatedBy)
        assertEquals(3, memberDao.activeCount("g-new"))
        assertEquals("owner", memberDao.member("g-new", "peer-a")!!.role)
        assertEquals("member", memberDao.member("g-new", "my-device-id")!!.role)
    }

    @Test
    fun `state frame from an untrusted transport peer is dropped`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val conversationDao = FakeConversationDao()
        val repository = newRepository(
            conversationDao = conversationDao,
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a"),
        )
        val now = System.currentTimeMillis()
        // An untrusted transport peer cannot bootstrap a group even with a self-consistent
        // roster — trust is the outer boundary for every group frame.
        repository.onInboundGroupWireFrame(
            "stranger",
            GroupWireFrame.State(
                "g-fake", "stranger", "op", now, "Fabricated", "stranger",
                listOf(
                    GroupWireFrame.RosterEntry(
                        deviceId = "stranger", displayName = "S", role = "owner",
                        joinedAt = now, membershipVersion = now, operationId = "op", isActive = true,
                    ),
                    GroupWireFrame.RosterEntry(
                        deviceId = "my-device-id", displayName = "Me", role = "member",
                        joinedAt = now, membershipVersion = now, operationId = "op", isActive = true,
                    ),
                ),
            ),
        )
        assertNull(conversationDao.get("g-fake"))
    }

    @Test
    fun `state frame cannot resurrect a newer leave tombstone`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val repository = newRepository(
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a", "peer-b"),
        )
        val groupId =
            (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value
        val leaveVersion = System.currentTimeMillis() + 1_000_000L
        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.Leave(groupId, "peer-a", "leave-op", leaveVersion, "peer-a"),
        )
        assertEquals(false, memberDao.member(groupId, "peer-a")!!.isActive)

        // A replayed state carrying an OLDER version for peer-a must not reactivate them.
        val now = System.currentTimeMillis()
        repository.onInboundGroupWireFrame(
            "peer-b",
            GroupWireFrame.State(
                groupId, "peer-b", "op-replay", now, "Team", "my-device-id",
                listOf(
                    GroupWireFrame.RosterEntry(
                        deviceId = "my-device-id", displayName = "Kali", role = "owner",
                        joinedAt = now, membershipVersion = now, operationId = "op", isActive = true,
                    ),
                    GroupWireFrame.RosterEntry(
                        deviceId = "peer-a", displayName = "Peer A", role = "member",
                        joinedAt = now, membershipVersion = leaveVersion - 1, operationId = "op-old", isActive = true,
                    ),
                    GroupWireFrame.RosterEntry(
                        deviceId = "peer-b", displayName = "Peer B", role = "member",
                        joinedAt = now, membershipVersion = now, operationId = "op", isActive = true,
                    ),
                ),
            ),
        )
        assertEquals(false, memberDao.member(groupId, "peer-a")!!.isActive)
    }

    @Test
    fun `createGroup rejects untrusted members and persists a six-member bound`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val conversationDao = FakeConversationDao()
        val repository = newRepository(
            conversationDao = conversationDao,
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a", "peer-b"),
        )

        val bad = repository.createGroup("Team", setOf("peer-a", "stranger"))
        assertTrue(bad is FlashResult.Failure)

        val ok = repository.createGroup("Team", setOf("peer-a", "peer-b"))
        assertTrue(ok is FlashResult.Success)
        val groupId = (ok as FlashResult.Success).value
        assertEquals(3, memberDao.activeCount(groupId))
        assertEquals("Team", conversationDao.get(groupId)!!.title)
        assertTrue(conversationDao.get(groupId)!!.isGroup)
    }

    @Test
    fun `leave tombstone beats a replayed stale add until a newer re-add`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val repository = newRepository(
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a", "peer-b"),
        )
        val groupId =
            (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value

        // peer-a leaves (inbound frame, version strictly above the create's ms timestamp).
        val leaveVersion = System.currentTimeMillis() + 1_000_000L
        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.Leave(groupId, "peer-a", "leave-op", leaveVersion, "peer-a"),
        )
        assertEquals(false, memberDao.member(groupId, "peer-a")!!.isActive)

        // A replayed STALE add (older than the leave) must NOT resurrect the member. It arrives
        // from peer-b, an active member, so it clears the sender gate and still loses on version.
        repository.onInboundGroupWireFrame(
            "peer-b",
            GroupWireFrame.Add(groupId, "peer-b", "stale-add", 1L, listOf("peer-a")),
        )
        assertEquals(false, memberDao.member(groupId, "peer-a")!!.isActive)

        // A strictly newer add from an active member reactivates the tombstoned peer.
        repository.onInboundGroupWireFrame(
            "peer-b",
            GroupWireFrame.Add(groupId, "peer-b", "re-add", Long.MAX_VALUE, listOf("peer-a")),
        )
        assertEquals(true, memberDao.member(groupId, "peer-a")!!.isActive)
    }

    @Test
    fun `untrusted or non-member group message is dropped without notification`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val notified = java.util.Collections.synchronizedList(mutableListOf<String>())
        val repository = newRepository(
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a", "peer-c"),
            onInboundTextMessage = { _, _, text -> notified.add(text) },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a")) as FlashResult.Success).value

        // An untrusted transport peer cannot address a group even with valid membership data.
        repository.onInboundGroupWireFrame(
            "stranger",
            GroupWireFrame.Message(groupId, "m1", "stranger", "Stranger", 1L, "hello"),
        )
        assertEquals(0, notified.size)

        // A trusted peer who is not an active member is also dropped (peer-c never joined).
        repository.onInboundGroupWireFrame(
            "peer-c",
            GroupWireFrame.Message(groupId, "m2", "peer-c", "Peer C", 1L, "hello"),
        )
        assertEquals(0, notified.size)
    }

    @Test
    fun `group text callback supplies stored title while direct callback supplies null`() = runBlocking {
        data class Inbound(val conversationId: String, val sender: String?, val text: String, val groupTitle: String?)

        val memberDao = FakeGroupMemberDao()
        val callbacks = java.util.Collections.synchronizedList(mutableListOf<Inbound>())
        val repository = newRepository(
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a"),
            onInboundTextMessageWithGroupTitle = { conversationId, sender, text, groupTitle ->
                callbacks += Inbound(conversationId, sender, text, groupTitle)
            },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a")) as FlashResult.Success).value

        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.Message(groupId, "group-message", "peer-a", "Alex", 1L, "hello team"),
        )
        repository.onInboundWireFrame(
            MessageWireFrame.TextMessage(
                localId = "direct-message",
                conversationId = "my-device-id",
                senderId = "peer-a",
                senderName = "Alex",
                text = "hello direct",
                sentAt = 2L,
            ),
        )
        kotlinx.coroutines.delay(50)

        assertEquals(
            setOf(
                Inbound(groupId, "Alex", "hello team", "Team"),
                Inbound("peer-a", "Alex", "hello direct", null),
            ),
            callbacks.toSet(),
        )
    }

    @Test
    fun `group media callback supplies stored title and attachment metadata`() = runBlocking {
        data class Inbound(
            val conversationId: String,
            val sender: String?,
            val fileName: String,
            val mimeType: String,
            val groupTitle: String?,
        )

        val memberDao = FakeGroupMemberDao()
        val callbacks = java.util.Collections.synchronizedList(mutableListOf<Inbound>())
        val repository = newRepository(
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a"),
            onInboundAttachmentWithGroupTitle = { conversationId, sender, fileName, mimeType, groupTitle ->
                callbacks += Inbound(conversationId, sender, fileName, mimeType, groupTitle)
            },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a")) as FlashResult.Success).value
        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.GroupMedia(
                groupId = groupId,
                messageId = "media-message",
                transferId = "media-transfer",
                wireFileId = "media-wire",
                from = "peer-a",
                senderName = "Alex",
                sentAt = 1L,
                fileName = "voice.m4a",
                mimeType = "audio/mp4",
                sizeBytes = 42L,
            ),
        )
        repository.onInboundAttachment(
            peerDeviceId = "peer-a",
            transferId = "media-transfer",
            fileName = "fallback.bin",
            mimeType = "application/octet-stream",
            sizeBytes = 42L,
        )
        kotlinx.coroutines.withTimeoutOrNull(2000L) {
            while (callbacks.isEmpty()) kotlinx.coroutines.delay(20)
        }

        assertEquals(
            listOf(Inbound(groupId, "Alex", "voice.m4a", "audio/mp4", "Team")),
            callbacks,
        )
    }

    @Test
    fun `group media intro uses explicit identity and rejects inactive member`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val messageDao = FakeMessageDao()
        val frames = java.util.concurrent.CopyOnWriteArrayList<Pair<String, GroupWireFrame.GroupMedia>>()
        val repository = newRepository(
            messageDao = messageDao,
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a", "peer-b"),
            groupSink = { target, frame ->
                if (frame is GroupWireFrame.GroupMedia) frames += target to frame
                true
            },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value

        val sent = repository.beginGroupAttachment(
            groupId = groupId,
            recipientDeviceId = "peer-a",
            messageId = "shared-message",
            transferId = "recipient-transfer-a",
            wireFileId = "shared-wire-file",
            fileName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 42L,
        )
        assertTrue(sent)
        assertEquals(1, frames.size)
        assertEquals("peer-a", frames.single().first)
        assertEquals("shared-message", frames.single().second.messageId)
        assertEquals("recipient-transfer-a", frames.single().second.transferId)
        assertEquals("shared-wire-file", frames.single().second.wireFileId)

        val sentToB = repository.beginGroupAttachment(
            groupId = groupId,
            recipientDeviceId = "peer-b",
            messageId = "shared-message",
            transferId = "recipient-transfer-b",
            wireFileId = "shared-wire-file",
            fileName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 42L,
        )
        assertTrue(sentToB)
        assertEquals(2, frames.size)
        assertEquals(setOf("peer-a", "peer-b"), frames.map { it.first }.toSet())
        assertEquals(setOf("shared-message"), frames.map { it.second.messageId }.toSet())
        assertEquals(setOf("shared-wire-file"), frames.map { it.second.wireFileId }.toSet())
        assertEquals(setOf("recipient-transfer-a", "recipient-transfer-b"), frames.map { it.second.transferId }.toSet())

        repository.sendGroupAttachment(
            conversationId = groupId,
            messageId = "shared-message",
            transferId = "recipient-transfer-a",
            fileName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 42L,
            localPath = "content://photo",
        )
        kotlinx.coroutines.delay(50)
        assertNotNull(messageDao.messages["shared-message"])
        assertEquals("recipient-transfer-a", messageDao.messages["shared-message"]!!.attachmentTransferId)

        memberDao.upsert(memberDao.member(groupId, "peer-b")!!.copy(isActive = false))
        val rejected = repository.beginGroupAttachment(
            groupId = groupId,
            recipientDeviceId = "peer-b",
            messageId = "shared-message",
            transferId = "rejected-transfer-b",
            wireFileId = "shared-wire-file",
            fileName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 42L,
        )
        assertFalse(rejected)
        assertEquals(2, frames.size)
    }

    @Test
    fun `partial SyncAck retains remaining batch and final ack retires round`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val messageDao = FakeMessageDao()
        val repository = newRepository(
            messageDao = messageDao,
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a"),
            groupSink = { _, _ -> true },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a")) as FlashResult.Success).value
        messageDao.insert(msg("m-1", groupId, "one").copy(senderId = "my-device-id"))
        messageDao.insert(msg("m-2", groupId, "two").copy(senderId = "my-device-id", sentAt = System.currentTimeMillis() + 1))
        val request = GroupWireFrame.SyncRequest(
            groupId = groupId,
            syncId = "sync-batch",
            from = "peer-a",
            sinceSentAt = 0L,
            sinceMessageId = "",
            tier = com.transfer.flash.core.messaging.protocol.GroupSyncTier.MEDIUM,
            maxPerSecond = 20,
            maxTotal = 10,
        )
        repository.onInboundGroupWireFrame("peer-a", request)
        assertEquals(setOf("m-1", "m-2"), repository.pendingSyncMessageIds("sync-batch"))

        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.SyncAck(groupId, "sync-batch", "peer-a", listOf("m-1"), hasMore = true),
        )
        assertEquals(setOf("m-2"), repository.pendingSyncMessageIds("sync-batch"))

        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.SyncAck(groupId, "sync-batch", "peer-a", listOf("m-2"), hasMore = false),
        )
        assertTrue(repository.pendingSyncMessageIds("sync-batch").isEmpty())
    }

    @Test
    fun `SyncPush stores message and acks the frame sender`() = runBlocking {
        // ADR-044 V1a (F-4): a push is only ingested against a request THIS device sent, so the
        // test asks first and answers with the syncId the request carried.
        val memberDao = FakeGroupMemberDao()
        val sent = java.util.Collections.synchronizedList(mutableListOf<Pair<String, GroupWireFrame>>())
        val messageDao = FakeMessageDao()
        val repository = newRepository(
            messageDao = messageDao,
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a"),
            groupSink = { target, frame -> sent += target to frame; true },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a")) as FlashResult.Success).value
        repository.sendGroupSyncRequests("peer-a")
        val request = awaitSent<GroupWireFrame.SyncRequest>(sent, "peer-a") { it.groupId == groupId }
        sent.clear()

        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.SyncPush(
                groupId = groupId,
                syncId = request.syncId,
                from = "peer-a",
                message = GroupWireFrame.Message(
                    groupId, "message-1", "peer-a", "Peer A", 123L, "catch up",
                ),
            ),
        )

        assertNotNull(messageDao.messages["message-1"])
        val (target, ackFrame) = sent.single()
        assertEquals("peer-a", target)
        val ack = ackFrame as GroupWireFrame.SyncAck
        assertEquals(request.syncId, ack.syncId)
        assertEquals(listOf("message-1"), ack.messageIds)
        assertEquals("my-device-id", ack.from)

        // One round delivers a batch: a second push under the same syncId is accepted too.
        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.SyncPush(
                groupId, request.syncId, "peer-a",
                GroupWireFrame.Message(groupId, "message-2", "peer-a", "Peer A", 124L, "second"),
            ),
        )
        assertNotNull(messageDao.messages["message-2"])
    }

    // ---------------------------------------------------------------- ADR-044 V1a: legacy-group hardening
    // Each attack below was read in the code by the V0 threat review
    // (docs/group/v0-threat-review.md, findings F-1, F-2, F-4, F-5). "Attacker" is a device this
    // one has paired with and that knows a group id, which every member and ex-member does.

    private class HardeningRig(
        val repository: RealFlashChatRepository,
        val memberDao: FakeGroupMemberDao,
        val conversationDao: FakeConversationDao,
        val messageDao: FakeMessageDao,
        val sent: MutableList<Pair<String, GroupWireFrame>>,
    )

    /** This device owns "Team" with peer-a and peer-b; peer-c is paired but was never a member. */
    private fun hardeningRig(): HardeningRig {
        val memberDao = FakeGroupMemberDao()
        val conversationDao = FakeConversationDao()
        val messageDao = FakeMessageDao()
        val sent = java.util.Collections.synchronizedList(mutableListOf<Pair<String, GroupWireFrame>>())
        val repository = newRepository(
            messageDao = messageDao,
            conversationDao = conversationDao,
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a", "peer-b", "peer-c", "peer-d", "peer-e", "peer-f"),
            groupSink = { target, frame -> sent += target to frame; true },
        )
        return HardeningRig(repository, memberDao, conversationDao, messageDao, sent)
    }

    private suspend fun HardeningRig.teamGroup(peers: Set<String> = setOf("peer-a", "peer-b")): String {
        val id = (repository.createGroup("Team", peers) as FlashResult.Success).value
        sent.clear()
        return id
    }

    private fun rosterEntry(
        id: String,
        active: Boolean = true,
        version: Long = System.currentTimeMillis(),
        role: String = "member",
    ) = GroupWireFrame.RosterEntry(
        deviceId = id, displayName = id, role = role, joinedAt = 1L,
        membershipVersion = version, operationId = "op-$id-$version", isActive = active,
    )

    private fun stateFrame(
        groupId: String,
        from: String,
        vararg roster: GroupWireFrame.RosterEntry,
        name: String = "Team",
        creatorId: String = "my-device-id",
    ) = GroupWireFrame.State(
        groupId = groupId, from = from, operationId = "op-state", membershipVersion = System.currentTimeMillis(),
        name = name, creatorId = creatorId, members = roster.toList(),
    )

    private suspend inline fun <reified F : GroupWireFrame> awaitSent(
        sent: MutableList<Pair<String, GroupWireFrame>>,
        target: String,
        crossinline matches: (F) -> Boolean = { true },
    ): F {
        var found: F? = null
        kotlinx.coroutines.withTimeoutOrNull(3_000L) {
            while (found == null) {
                found = synchronized(sent) {
                    sent.firstOrNull { it.first == target && it.second is F && matches(it.second as F) }?.second as F?
                }
                if (found == null) kotlinx.coroutines.delay(20)
            }
        }
        return found ?: error("no ${F::class.simpleName} was sent to $target")
    }

    @Test
    fun `inbound Create for an unknown group id creates the group`() = runBlocking {
        val rig = hardeningRig()
        rig.repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.Create("g-created", "peer-a", "op-create", 1_000L, "Fresh", listOf("my-device-id", "peer-a")),
        )
        val row = rig.conversationDao.get("g-created")!!
        assertEquals("Fresh", row.title)
        assertEquals("peer-a", row.groupCreatedBy)
        assertEquals("owner", rig.memberDao.member("g-created", "peer-a")!!.role)
        assertEquals("member", rig.memberDao.member("g-created", "my-device-id")!!.role)
    }

    @Test
    fun `F-1 Create for a known group id cannot overwrite the group`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup()
        val before = rig.memberDao.member(groupId, "peer-a")!!

        // peer-b is an honest-looking member who knows the id; the largest possible version would
        // win every per-row comparison if the Create were applied at all.
        rig.repository.onInboundGroupWireFrame(
            "peer-b",
            GroupWireFrame.Create(
                groupId, "peer-b", "op-hijack", Long.MAX_VALUE, "Hijacked",
                listOf("peer-b", "my-device-id", "peer-a"),
            ),
        )

        val row = rig.conversationDao.get(groupId)!!
        assertEquals("Team", row.title)
        assertEquals("my-device-id", row.groupCreatedBy)
        assertEquals("owner", rig.memberDao.member(groupId, "my-device-id")!!.role)
        assertEquals("member", rig.memberDao.member(groupId, "peer-b")!!.role)
        assertEquals(before, rig.memberDao.member(groupId, "peer-a"))
    }

    @Test
    fun `F-2 State from a paired peer that is not a member cannot rewrite a known group`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup()

        // peer-c never joined. Its self-consistent roster evicts both members and renames the group.
        rig.repository.onInboundGroupWireFrame(
            "peer-c",
            stateFrame(
                groupId, "peer-c",
                rosterEntry("my-device-id", role = "owner"),
                rosterEntry("peer-c"),
                rosterEntry("peer-a", active = false, version = Long.MAX_VALUE),
                rosterEntry("peer-b", active = false, version = Long.MAX_VALUE),
                name = "Hijack",
                creatorId = "peer-c",
            ),
        )

        assertEquals("Team", rig.conversationDao.get(groupId)!!.title)
        assertEquals(true, rig.memberDao.member(groupId, "peer-a")!!.isActive)
        assertEquals(true, rig.memberDao.member(groupId, "peer-b")!!.isActive)
        assertNull(rig.memberDao.member(groupId, "peer-c"))
    }

    @Test
    fun `F-2 State from an active member cannot make someone else the owner`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup()
        val newer = System.currentTimeMillis() + 60_000L

        rig.repository.onInboundGroupWireFrame(
            "peer-a",
            stateFrame(
                groupId, "peer-a",
                rosterEntry("my-device-id", role = "owner", version = 1L),
                rosterEntry("peer-a", role = "owner", version = newer),
                rosterEntry("peer-b", version = 1L),
                creatorId = "peer-a",
            ),
        )

        assertEquals("my-device-id", rig.conversationDao.get(groupId)!!.groupCreatedBy)
        assertEquals("member", rig.memberDao.member(groupId, "peer-a")!!.role)
        assertEquals("owner", rig.memberDao.member(groupId, "my-device-id")!!.role)
    }

    @Test
    fun `F-2 State with a repeated roster id is dropped`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup()

        // The second peer-b entry would tombstone peer-b with a version nothing can beat.
        rig.repository.onInboundGroupWireFrame(
            "peer-a",
            stateFrame(
                groupId, "peer-a",
                rosterEntry("my-device-id", role = "owner", version = 1L),
                rosterEntry("peer-a", version = 1L),
                rosterEntry("peer-b", version = 1L),
                rosterEntry("peer-b", active = false, version = Long.MAX_VALUE),
            ),
        )

        assertEquals(true, rig.memberDao.member(groupId, "peer-b")!!.isActive)
    }

    @Test
    fun `State from an active member still teaches this device a member it did not know`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup()

        rig.repository.onInboundGroupWireFrame(
            "peer-a",
            stateFrame(
                groupId, "peer-a",
                rosterEntry("my-device-id", role = "owner", version = 1L),
                rosterEntry("peer-a", version = 1L),
                rosterEntry("peer-b", version = 1L),
                rosterEntry("peer-c", version = System.currentTimeMillis() + 1L),
            ),
        )

        assertEquals(true, rig.memberDao.member(groupId, "peer-c")!!.isActive)
    }

    @Test
    fun `State tombstone from an active member deactivates that member here`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup()

        rig.repository.onInboundGroupWireFrame(
            "peer-a",
            stateFrame(
                groupId, "peer-a",
                rosterEntry("my-device-id", role = "owner", version = 1L),
                rosterEntry("peer-a", version = 1L),
                rosterEntry("peer-b", active = false, version = System.currentTimeMillis() + 1_000_000L),
            ),
        )

        assertEquals(false, rig.memberDao.member(groupId, "peer-b")!!.isActive)
    }

    @Test
    fun `F-5 reconciled State carries leave tombstones`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup()
        val leaveVersion = System.currentTimeMillis() + 1_000_000L
        rig.repository.onInboundGroupWireFrame(
            "peer-b",
            GroupWireFrame.Leave(groupId, "peer-b", "leave-op", leaveVersion, "peer-b"),
        )
        rig.sent.clear()

        rig.repository.reconcileGroupMembership("peer-a")
        val state = awaitSent<GroupWireFrame.State>(rig.sent, "peer-a")

        val tombstone = state.members.single { it.deviceId == "peer-b" }
        assertEquals(false, tombstone.isActive)
        assertEquals(leaveVersion, tombstone.membershipVersion)
        assertEquals(setOf("my-device-id", "peer-a"), state.members.filter { it.isActive }.map { it.deviceId }.toSet())
    }

    @Test
    fun `reconciled State never exceeds the roster size the wire codec accepts`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup(setOf("peer-a", "peer-b", "peer-c", "peer-d", "peer-e"))
        rig.repository.onInboundGroupWireFrame(
            "peer-e",
            GroupWireFrame.Leave(groupId, "peer-e", "leave-op", System.currentTimeMillis() + 1_000_000L, "peer-e"),
        )
        rig.repository.addGroupMembers(groupId, setOf("peer-f"))
        assertEquals(7, rig.memberDao.allMembers(groupId).size) // six active plus one tombstone
        rig.sent.clear()

        rig.repository.reconcileGroupMembership("peer-a")
        val state = awaitSent<GroupWireFrame.State>(rig.sent, "peer-a")

        assertEquals(com.transfer.flash.core.messaging.protocol.GroupPolicy.MAX_MEMBERS, state.members.size)
        assertTrue(state.members.all { it.isActive })
    }

    @Test
    fun `F-4 SyncPush for a syncId this device never requested is dropped`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup()

        rig.repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.SyncPush(
                groupId, "never-asked", "peer-a",
                GroupWireFrame.Message(groupId, "planted", "peer-a", "Someone Else", 1L, "planted history"),
            ),
        )

        assertNull(rig.messageDao.messages["planted"])
        assertTrue(rig.sent.none { it.second is GroupWireFrame.SyncAck })
    }

    @Test
    fun `F-4 SyncPush from a peer other than the one asked is dropped`() = runBlocking {
        val rig = hardeningRig()
        val groupId = rig.teamGroup()
        rig.repository.sendGroupSyncRequests("peer-a")
        val request = awaitSent<GroupWireFrame.SyncRequest>(rig.sent, "peer-a") { it.groupId == groupId }
        rig.sent.clear()

        // peer-b is an active member but was never asked; it cannot use peer-a's round.
        rig.repository.onInboundGroupWireFrame(
            "peer-b",
            GroupWireFrame.SyncPush(
                groupId, request.syncId, "peer-b",
                GroupWireFrame.Message(groupId, "planted", "peer-b", "Peer B", 1L, "planted history"),
            ),
        )

        assertNull(rig.messageDao.messages["planted"])
        assertTrue(rig.sent.none { it.second is GroupWireFrame.SyncAck })
    }

    @Test
    fun `F-4 SyncPush cannot carry a round into a different group`() = runBlocking {
        val rig = hardeningRig()
        val first = rig.teamGroup()
        val second = (rig.repository.createGroup("Other", setOf("peer-a")) as FlashResult.Success).value
        rig.repository.sendGroupSyncRequests("peer-a")
        val request = awaitSent<GroupWireFrame.SyncRequest>(rig.sent, "peer-a") { it.groupId == first }
        rig.sent.clear()

        rig.repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.SyncPush(
                second, request.syncId, "peer-a",
                GroupWireFrame.Message(second, "planted", "peer-a", "Peer A", 1L, "wrong group"),
            ),
        )

        assertNull(rig.messageDao.messages["planted"])
    }

    @Test
    fun `opening a group conversation renders a group header with the real name and roster`() =
        runBlocking {
            val memberDao = FakeGroupMemberDao()
            val conversationDao = FakeConversationDao()
            val repository = newRepository(
                conversationDao = conversationDao,
                groupMemberDao = memberDao,
                trustedPeers = setOf("peer-a", "peer-b"),
            )
            val groupId =
                (repository.createGroup("Design Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value

            repository.openConversation(groupId)
            // The seed (groupTitleCache) is isGroup=true with no roster — the combine stamps
            // DB truth on its first emission. Await the POPULATED header, not just isGroup.
            val header = kotlinx.coroutines.withTimeout(5_000) {
                repository.conversationState.first { it.header.isGroup && it.header.memberCount > 0 }
            }.header

            // The UUID must never win: the stored group name is the title.
            assertEquals("Design Team", header.title)
            assertTrue(header.isGroup)
            assertEquals(3, header.memberCount)
            assertEquals(true, header.showCallActions)

            // Phase B: the real roster rides the state — names, owner role, and the local device.
            val members = repository.conversationState.value.members
            assertEquals(3, members.size)
            assertEquals(setOf("my-device-id", "peer-a", "peer-b"), members.map { it.id }.toSet())
            assertEquals(FlashMemberRole.Owner, members.single { it.id == "my-device-id" }.role)
            assertEquals(FlashMemberRole.Member, members.single { it.id == "peer-a" }.role)
        }

    @Test
    fun `conversation mapping exposes delivery counts only for outbound group messages with rows`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val deliveryDao = FakeGroupDeliveryDao()
        val conversationDao = FakeConversationDao()
        val messageDao = FakeMessageDao()
        val repository = newRepository(
            messageDao = messageDao,
            conversationDao = conversationDao,
            groupMemberDao = memberDao,
            groupDeliveryDao = deliveryDao,
            trustedPeers = setOf("peer-a", "peer-b"),
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value
        messageDao.insert(msg("outbound", groupId, "mine").copy(senderId = "my-device-id"))
        messageDao.insert(msg("inbound", groupId, "theirs").copy(senderId = "peer-a"))
        messageDao.insert(
            msg("media-without-deliveries", groupId, "").copy(
                senderId = "my-device-id",
                attachmentTransferId = "transfer-1",
                attachmentName = "photo.jpg",
                attachmentMime = "image/jpeg",
            ),
        )
        deliveryDao.insertAll(
            listOf(
                GroupDeliveryEntity("outbound", "peer-a", state = "DELIVERED", nextAttemptAt = 0L),
                GroupDeliveryEntity("outbound", "peer-b", nextAttemptAt = 0L),
                GroupDeliveryEntity("inbound", "peer-b", state = "DELIVERED", nextAttemptAt = 0L),
            ),
        )

        repository.openConversation(groupId)
        val messages = kotlinx.coroutines.withTimeout(5_000) {
            repository.conversationState.first { state -> state.messages.size == 3 && state.header.isGroup }
        }.messages.associateBy { it.id }

        assertEquals(1, messages.getValue("outbound").deliveredTo)
        assertEquals(2, messages.getValue("outbound").deliveredTotal)
        assertNull(messages.getValue("inbound").deliveredTo)
        assertNull(messages.getValue("inbound").deliveredTotal)
        assertNull(messages.getValue("media-without-deliveries").deliveredTo)
        assertNull(messages.getValue("media-without-deliveries").deliveredTotal)

        deliveryDao.markDelivered("outbound", "peer-b", deliveredAt = 5L)
        val completed = kotlinx.coroutines.withTimeout(5_000) {
            repository.conversationState.first { state ->
                state.messages.firstOrNull { it.id == "outbound" }?.deliveredTo == 2
            }
        }.messages.single { it.id == "outbound" }
        assertEquals(2, completed.deliveredTotal)
    }

    @Test
    fun `direct conversation mapping remains without group delivery counts`() = runBlocking {
        val messageDao = FakeMessageDao()
        val deliveryDao = FakeGroupDeliveryDao()
        val repository = newRepository(messageDao = messageDao, groupDeliveryDao = deliveryDao)
        messageDao.insert(msg("direct-out", "peer-a", "hello").copy(senderId = "my-device-id"))
        deliveryDao.insertAll(
            listOf(GroupDeliveryEntity("direct-out", "peer-a", state = "DELIVERED", nextAttemptAt = 0L)),
        )

        repository.openConversation("peer-a")
        val direct = kotlinx.coroutines.withTimeout(5_000) {
            repository.conversationState.first { it.messages.any { message -> message.id == "direct-out" } }
        }.messages.single { it.id == "direct-out" }

        assertNull(direct.deliveredTo)
        assertNull(direct.deliveredTotal)
    }

    @Test
    fun `group send fans out per member and full quorum retires the outbox`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val deliveryDao = FakeGroupDeliveryDao()
        val outboxDao = FakeOutboxDao()
        val messageDao = FakeMessageDao()
        val groupFrames = java.util.Collections.synchronizedList(mutableListOf<Pair<String, GroupWireFrame>>())
        val repository = newRepository(
            messageDao = messageDao,
            outboxDao = outboxDao,
            groupMemberDao = memberDao,
            groupDeliveryDao = deliveryDao,
            trustedPeers = setOf("peer-a", "peer-b"),
            groupSink = { target, frame -> groupFrames.add(target to frame); true },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value

        repository.openConversation(groupId)
        repository.sendText("hello team")
        kotlinx.coroutines.delay(100)

        // One wire frame per recipient, not one shared frame.
        assertEquals(setOf("peer-a", "peer-b"), groupFrames.map { it.first }.toSet())
        assertEquals(1, outboxDao.queue.size)

        // First receipt: quorum not reached — outbox row stays (ERROR-031 commit rule).
        val messageId = outboxDao.queue.keys.first()
        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.Receipt(groupId, messageId, "peer-a", System.currentTimeMillis()),
        )
        kotlinx.coroutines.delay(50)
        assertEquals(1, outboxDao.queue.size)

        // Second receipt completes the quorum: row retires, message reads DELIVERED.
        repository.onInboundGroupWireFrame(
            "peer-b",
            GroupWireFrame.Receipt(groupId, messageId, "peer-b", System.currentTimeMillis()),
        )
        kotlinx.coroutines.delay(50)
        assertEquals(0, outboxDao.queue.size)
        assertEquals("DELIVERED", messageDao.messages[messageId]!!.status)
        val mapped = kotlinx.coroutines.withTimeout(5_000) {
            repository.conversationState.first { state ->
                state.messages.firstOrNull { it.id == messageId }?.deliveredTo == 2
            }
        }.messages.single { it.id == messageId }
        assertEquals(2, mapped.deliveredTotal)
    }

    @Test
    fun `an unacknowledged group delivery is resent on the backoff ladder, not after the idle minute`() = runBlocking {
        // Chat/group sync audit, step 1. The direct-chat branch of the drain registered its retry deadline with the
        // drain loop; the group branch did not, so a group frame the receiver dropped (it had not yet learned the
        // group, which is the ordinary race on a reconnect) waited for the loop's 60 s idle net instead of the
        // 1 s / 2 s / 4 s ladder. Every write "succeeds" here, like a receiver that drops the frame silently.
        val memberDao = FakeGroupMemberDao()
        val deliveryDao = FakeGroupDeliveryDao()
        val outboxDao = FakeOutboxDao()
        val messageDao = FakeMessageDao()
        val writes = java.util.concurrent.atomic.AtomicInteger(0)
        val repository = newRepository(
            messageDao = messageDao,
            outboxDao = outboxDao,
            groupMemberDao = memberDao,
            groupDeliveryDao = deliveryDao,
            trustedPeers = setOf("peer-a"),
            groupSink = { _, frame ->
                if (frame is GroupWireFrame.Message) writes.incrementAndGet()
                true
            },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a")) as FlashResult.Success).value
        repository.openConversation(groupId)
        repository.sendText("hello team")

        val deadline = System.currentTimeMillis() + 6_000
        while (writes.get() < 2 && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        assertTrue("the frame should have been resent on the ladder, got ${writes.get()} write(s)", writes.get() >= 2)
        assertEquals("the row survives until the member acknowledges", 1, outboxDao.queue.size)
    }

    @Test
    fun `a member removed after the send is not written to again and does not hold the row open`() = runBlocking {
        // RVW22 F12: the group drain sent to every PENDING delivery, including a member that had since been removed
        // or had left, and the row then waited for that member's acknowledgement until the give-up budget ran out.
        val memberDao = FakeGroupMemberDao()
        val deliveryDao = FakeGroupDeliveryDao()
        val outboxDao = FakeOutboxDao()
        val messageDao = FakeMessageDao()
        val framesTo = java.util.Collections.synchronizedList(mutableListOf<String>())
        val repository = newRepository(
            messageDao = messageDao,
            outboxDao = outboxDao,
            groupMemberDao = memberDao,
            groupDeliveryDao = deliveryDao,
            trustedPeers = setOf("peer-a", "peer-b"),
            groupSink = { target, frame ->
                if (frame is GroupWireFrame.Message) {
                    framesTo.add(target)
                    // The acknowledgement below arrives before this send has returned, as it can on a fast network.
                    kotlinx.coroutines.delay(100)
                }
                true
            },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value
        repository.openConversation(groupId)
        repository.sendText("hello team")
        kotlinx.coroutines.withTimeout(5_000) { while (framesTo.size < 2) kotlinx.coroutines.delay(10) }
        val messageId = outboxDao.queue.keys.single()

        // peer-b is removed while its delivery is still pending; peer-a acknowledges.
        memberDao.upsert(memberDao.members.getValue(groupId to "peer-b").copy(isActive = false))
        framesTo.clear()
        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.Receipt(groupId, messageId, "peer-a", System.currentTimeMillis()),
        )
        kotlinx.coroutines.withTimeout(5_000) { while (outboxDao.queue.isNotEmpty()) kotlinx.coroutines.delay(10) }
        repository.notifyPeerSessionUp("peer-b")
        kotlinx.coroutines.delay(200)

        assertTrue("nothing is written to the removed member again, got $framesTo", framesTo.none { it == "peer-b" })
        assertEquals("the row retires without the removed member's acknowledgement", 0, outboxDao.queue.size)
        assertEquals("DELIVERED", messageDao.messages.getValue(messageId).status)
    }

    @Test
    fun `a session-up pass that pushes a row's deadline out does not lose the retry`() = runBlocking {
        // Chat/group sync audit, step 5 (found by a flaking desktop test). The drain loop kept ONE deadline, the
        // earliest. A session-up pass that resent the row moved its deadline later, the older one fired with
        // nothing due, was dropped, and the newer one had never been stored: the loop then slept its 60 s idle net
        // while a receiver that had dropped the frame (it did not know the group yet) waited for a retry.
        val memberDao = FakeGroupMemberDao()
        val deliveryDao = FakeGroupDeliveryDao()
        val outboxDao = FakeOutboxDao()
        val writes = java.util.concurrent.atomic.AtomicInteger(0)
        val repository = newRepository(
            outboxDao = outboxDao,
            groupMemberDao = memberDao,
            groupDeliveryDao = deliveryDao,
            trustedPeers = setOf("peer-a"),
            groupSink = { _, frame ->
                if (frame is GroupWireFrame.Message) writes.incrementAndGet()
                true
            },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a")) as FlashResult.Success).value
        repository.openConversation(groupId)
        repository.sendText("hello team")
        val first = System.currentTimeMillis() + 3_000
        while (writes.get() < 1 && System.currentTimeMillis() < first) kotlinx.coroutines.delay(10)
        assertEquals("the first send happened", 1, writes.get())

        // Inside the first 1 s backoff window the member's session comes up: one more send, and this row's deadline
        // moves to about 1.4 s while the old 1 s one is still pending.
        kotlinx.coroutines.delay(400)
        repository.notifyPeerSessionUp("peer-a")

        val deadline = System.currentTimeMillis() + 6_000
        while (writes.get() < 3 && System.currentTimeMillis() < deadline) kotlinx.coroutines.delay(25)
        assertTrue(
            "the row must still be retried on the ladder after the session-up pass; got ${writes.get()} write(s)",
            writes.get() >= 3,
        )
    }

    @Test
    fun `a group receipt that names a message with no delivery rows changes nothing`() = runBlocking {
        // Chat/group sync audit, step 2: only a message this device wrote to a group has delivery rows. A member
        // that names some other id (here a direct message still waiting for its own acknowledgement) must not be able
        // to mark it delivered and drop its outbox row.
        val memberDao = FakeGroupMemberDao()
        val deliveryDao = FakeGroupDeliveryDao()
        val outboxDao = FakeOutboxDao()
        val messageDao = FakeMessageDao()
        val repository = newRepository(
            messageDao = messageDao,
            outboxDao = outboxDao,
            groupMemberDao = memberDao,
            groupDeliveryDao = deliveryDao,
            trustedPeers = setOf("peer-a", "peer-b"),
            groupSink = { _, _ -> true },
            messageSink = { _, _ -> false },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a")) as FlashResult.Success).value
        repository.openConversation("peer-b")
        repository.sendText("a direct message")
        kotlinx.coroutines.delay(100)
        val directId = outboxDao.queue.keys.single()

        repository.onInboundGroupWireFrame(
            "peer-a",
            GroupWireFrame.Receipt(groupId, directId, "peer-a", System.currentTimeMillis()),
        )
        kotlinx.coroutines.delay(100)

        assertTrue("the direct message is still waiting for its own acknowledgement", outboxDao.queue.containsKey(directId))
        assertEquals("PENDING", messageDao.messages.getValue(directId).status)
    }

    @Test
    fun `group text writes its rows in one transaction`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val deliveryDao = FakeGroupDeliveryDao()
        val outboxDao = FakeOutboxDao()
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()

        // A DAO write counts as "inside a transaction" only while runInTransaction's block is running.
        val depth = java.util.concurrent.atomic.AtomicInteger(0)
        val transactions = java.util.concurrent.atomic.AtomicInteger(0)
        val writes = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Boolean>>())
        fun record(name: String) { writes.add(name to (depth.get() > 0)) }

        val repository = newRepository(
            messageDao = object : MessageDao by messageDao {
                override suspend fun insert(message: MessageEntity): Long {
                    record("message"); return messageDao.insert(message)
                }
            },
            conversationDao = object : ConversationDao by conversationDao {
                override suspend fun upsert(conversation: ConversationEntity) {
                    record("conversation"); conversationDao.upsert(conversation)
                }
            },
            outboxDao = object : OutboxDao by outboxDao {
                override suspend fun enqueue(item: OutboxEntity): Long {
                    record("outbox"); return outboxDao.enqueue(item)
                }
            },
            groupMemberDao = memberDao,
            groupDeliveryDao = object : GroupDeliveryDao by deliveryDao {
                override suspend fun insertAll(deliveries: List<GroupDeliveryEntity>) {
                    record("deliveries"); deliveryDao.insertAll(deliveries)
                }
            },
            trustedPeers = setOf("peer-a", "peer-b"),
            groupSink = { _, _ -> true },
            runInTransaction = { block ->
                transactions.incrementAndGet()
                depth.incrementAndGet()
                try { block() } finally { depth.decrementAndGet() }
            },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value
        repository.openConversation(groupId)
        writes.clear()
        transactions.set(0)

        repository.sendText("hello team")
        kotlinx.coroutines.withTimeout(5_000) { while (outboxDao.queue.isEmpty()) kotlinx.coroutines.delay(10) }
        kotlinx.coroutines.delay(100)

        assertEquals(
            setOf("message", "deliveries", "conversation", "outbox"),
            synchronized(writes) { writes.filter { it.second }.map { it.first }.toSet() },
        )
        assertEquals(
            "every row of a group send belongs to the transaction",
            emptyList<String>(),
            synchronized(writes) { writes.filter { !it.second }.map { it.first } },
        )
        assertEquals("one transaction for the whole send", 1, transactions.get())
    }

    @Test
    fun `group text moves its conversation to the top without rewriting its identity`() = runBlocking {
        val conversationDao = FakeConversationDao()
        val outboxDao = FakeOutboxDao()
        val repository = newRepository(
            conversationDao = conversationDao,
            outboxDao = outboxDao,
            groupMemberDao = FakeGroupMemberDao(),
            groupDeliveryDao = FakeGroupDeliveryDao(),
            trustedPeers = setOf("peer-a", "peer-b"),
            groupSink = { _, _ -> true },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value
        repository.openConversation(groupId)
        // The thread sits at the bottom of the list, archived, before the send.
        conversationDao.upsert(conversationDao.get(groupId)!!.copy(sortOrder = 1L, archived = true))

        repository.sendText("hello team")
        kotlinx.coroutines.withTimeout(5_000) { while (outboxDao.queue.isEmpty()) kotlinx.coroutines.delay(10) }
        kotlinx.coroutines.delay(100)

        val after = conversationDao.get(groupId)!!
        assertTrue("sortOrder was bumped, was ${after.sortOrder}", after.sortOrder > 1L)
        assertFalse("sending brings an archived thread back", after.archived)
        assertTrue("still a group", after.isGroup)
        assertEquals("the title is not replaced by the id", "Team", after.title)
    }

    @Test
    fun `direct typing keeps its single addressed frame behavior`() = runBlocking {
        val sent = java.util.Collections.synchronizedList(mutableListOf<Pair<String, MessageWireFrame>>())
        val repository = newRepository(
            messageSink = { target, frame -> sent += target to frame; true },
        )

        repository.openConversation("peer-a")
        repository.setTyping(true)
        kotlinx.coroutines.delay(50)

        assertEquals(1, sent.size)
        val (target, frame) = sent.single()
        assertEquals("peer-a", target)
        val typing = frame as MessageWireFrame.TypingFrame
        assertEquals("peer-a", typing.conversationId)
        assertEquals("my-device-id", typing.memberId)
        assertEquals("Kali", typing.memberName)
        assertTrue(typing.isTyping)
    }

    @Test
    fun `group typing fans out to active members except self using message transport`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val sent = java.util.Collections.synchronizedList(mutableListOf<Pair<String, MessageWireFrame>>())
        val groupFrames = java.util.Collections.synchronizedList(mutableListOf<Pair<String, GroupWireFrame>>())
        val repository = newRepository(
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a", "peer-b"),
            groupSink = { target, frame -> groupFrames += target to frame; true },
            messageSink = { target, frame -> sent += target to frame; true },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value
        memberDao.upsert(memberDao.member(groupId, "peer-b")!!.copy(isActive = false))
        groupFrames.clear()

        repository.openConversation(groupId)
        repository.setTyping(true)
        kotlinx.coroutines.delay(50)

        assertEquals(listOf("peer-a"), sent.map { it.first })
        val typing = sent.single().second as MessageWireFrame.TypingFrame
        assertEquals(groupId, typing.conversationId)
        assertEquals("my-device-id", typing.memberId)
        assertTrue(typing.isTyping)
        assertTrue("TypingFrame must not be forced through GroupTransportSink", groupFrames.isEmpty())
    }

    @Test
    fun `group typing accepts trusted active member and drops inactive untrusted and spoofed senders`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val conversationDao = FakeConversationDao()
        val repository = newRepository(
            conversationDao = conversationDao,
            groupMemberDao = memberDao,
            trustedPeers = setOf("peer-a", "peer-b"),
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value
        repository.openConversation(groupId)
        kotlinx.coroutines.withTimeout(5_000) {
            repository.conversationState.first { it.header.isGroup && it.header.memberCount > 0 }
        }

        suspend fun inbound(memberId: String, memberName: String, peerId: String) {
            repository.onInboundWireFrame(
                MessageWireFrame.TypingFrame(groupId, memberId, memberName, true, 1L),
                transportPeerId = peerId,
            )
        }

        inbound("peer-a", "Alex", "peer-a")
        kotlinx.coroutines.withTimeout(5_000) {
            repository.conversationState.first { it.header.typingMemberNames == listOf("Alex") }
        }

        memberDao.upsert(memberDao.member(groupId, "peer-b")!!.copy(isActive = false))
        inbound("peer-b", "Inactive", "peer-b")
        inbound("stranger", "Untrusted", "stranger")
        inbound("peer-b", "Spoofed", "peer-a")
        kotlinx.coroutines.delay(50)

        assertEquals(listOf("Alex"), repository.conversationState.value.header.typingMemberNames)
    }

    @Test
    fun `direct inbound typing remains keyed to transport peer`() = runBlocking {
        val repository = newRepository(trustedPeers = setOf("peer-a"))
        repository.openConversation("peer-a")

        repository.onInboundWireFrame(
            MessageWireFrame.TypingFrame("my-device-id", "peer-a", "Alex", true, 1L),
            transportPeerId = "peer-a",
        )
        kotlinx.coroutines.withTimeout(5_000) {
            repository.conversationState.first { it.header.typingMemberNames == listOf("Alex") }
        }

        assertEquals(listOf("Alex"), repository.conversationState.value.header.typingMemberNames)
    }

    @Test
    fun `conversation mapping assigns separators after tombstones are filtered`() = runBlocking {
        val messageDao = FakeMessageDao()
        val repository = newRepository(messageDao = messageDao)
        val now = System.currentTimeMillis()
        messageDao.insert(msg("today-1", "conv-days", "one").copy(sentAt = now - 1_000L))
        messageDao.insert(msg("today-2", "conv-days", "two").copy(sentAt = now - 2_000L))
        messageDao.insert(
            msg("deleted", "conv-days", "deleted").copy(
                sentAt = now - 86_400_000L,
                deletedAt = now,
            ),
        )
        messageDao.insert(msg("older", "conv-days", "old").copy(sentAt = now - 172_800_000L))

        repository.openConversation("conv-days")
        val messages = kotlinx.coroutines.withTimeout(5_000) {
            repository.conversationState.first { it.messages.isNotEmpty() }.messages
        }
        assertEquals(listOf("older", "today-2", "today-1"), messages.map { it.id })
        assertNotNull(messages[0].daySeparator)
        assertNotNull(messages[1].daySeparator)
        assertNull(messages[2].daySeparator)
        assertFalse(messages.any { it.id == "deleted" })
    }

    @Test
    fun `delete for everyone sends direct action only for the local author`() = runBlocking {
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        val outboxDao = FakeOutboxDao()
        conversationDao.upsert(ConversationEntity(id = "peer-a", title = "Peer A", isGroup = false, sortOrder = 1L))
        messageDao.insert(msg("own", "peer-a", "mine").copy(senderId = "my-device-id"))
        messageDao.insert(msg("theirs", "peer-a", "theirs").copy(senderId = "peer-a"))
        outboxDao.enqueue(OutboxEntity("own", attempts = 0, nextAttemptAt = 0L, payloadJson = "mine", createdAt = System.currentTimeMillis()))
        val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, MessageWireFrame>>()
        val repository = newRepository(
            messageDao = messageDao,
            conversationDao = conversationDao,
            outboxDao = outboxDao,
            messageSink = { target, frame -> sent += target to frame; true },
        )

        repository.deleteMessageForEveryone("theirs")
        repository.deleteMessageForEveryone("own")
        kotlinx.coroutines.withTimeout(5_000) {
            while (messageDao.messages["own"]?.deletedAt == null ||
                sent.none { it.second is MessageWireFrame.DeleteForEveryone }
            ) {
                kotlinx.coroutines.delay(10)
            }
        }

        assertNull(messageDao.messages["theirs"]!!.deletedAt)
        assertNotNull(messageDao.messages["own"]!!.deletedAt)
        assertFalse(outboxDao.queue.containsKey("own"))
        val deleteFrames = sent.filter { it.second is MessageWireFrame.DeleteForEveryone }
        assertEquals("peer-a", deleteFrames.single().first)
        assertEquals(
            MessageWireFrame.DeleteForEveryone("own", "peer-a", "my-device-id"),
            deleteFrames.single().second,
        )
    }

    @Test
    fun `direct delete receiver rejects spoof and non-author then tombstones idempotently`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        messageDao.insert(msg("m-direct", "peer-a", "hello").copy(senderId = "peer-a"))
        outboxDao.enqueue(OutboxEntity("m-direct", attempts = 0, nextAttemptAt = 0L, payloadJson = "hello", createdAt = System.currentTimeMillis()))
        val repository = newRepository(messageDao = messageDao, outboxDao = outboxDao)
        val valid = MessageWireFrame.DeleteForEveryone("m-direct", "peer-a", "peer-a")

        repository.onInboundWireFrame(valid, transportPeerId = "spoof")
        repository.onInboundWireFrame(valid.copy(from = "peer-b"), transportPeerId = "peer-b")
        assertNull(messageDao.messages["m-direct"]!!.deletedAt)

        repository.onInboundWireFrame(valid, transportPeerId = "peer-a")
        val firstDeletedAt = messageDao.messages["m-direct"]!!.deletedAt
        repository.onInboundWireFrame(valid, transportPeerId = "peer-a")

        assertNotNull(firstDeletedAt)
        assertEquals(firstDeletedAt, messageDao.messages["m-direct"]!!.deletedAt)
        assertFalse(outboxDao.queue.containsKey("m-direct"))
    }

    @Test
    fun `group delete fans out trusted active members and receiver drops spoof untrusted nonmember`() = runBlocking {
        val members = FakeGroupMemberDao()
        val messageDao = FakeMessageDao()
        val conversationDao = FakeConversationDao()
        val outboxDao = FakeOutboxDao()
        val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, GroupWireFrame>>()
        val repository = newRepository(
            messageDao = messageDao,
            conversationDao = conversationDao,
            outboxDao = outboxDao,
            groupMemberDao = members,
            trustedPeers = setOf("peer-a", "peer-b", "peer-inactive", "trusted-nonmember"),
            groupSink = { target, frame -> sent += target to frame; true },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b", "peer-inactive")) as FlashResult.Success).value
        members.upsert(members.member(groupId, "peer-inactive")!!.copy(isActive = false))
        messageDao.insert(msg("own-group", groupId, "mine").copy(senderId = "my-device-id"))

        repository.deleteMessageForEveryone("own-group")
        kotlinx.coroutines.delay(100)

        val deleteTargets = sent.filter { it.second is GroupWireFrame.DeleteForEveryone }.map { it.first }.toSet()
        assertEquals(setOf("peer-a", "peer-b"), deleteTargets)
        assertNotNull(messageDao.messages["own-group"]!!.deletedAt)

        messageDao.insert(msg("remote-group", groupId, "remote").copy(senderId = "peer-a"))
        val valid = GroupWireFrame.DeleteForEveryone(groupId, "remote-group", "peer-a")
        repository.onInboundGroupWireFrame("peer-b", valid)
        repository.onInboundGroupWireFrame("stranger", valid.copy(from = "stranger"))
        repository.onInboundGroupWireFrame(
            "trusted-nonmember",
            valid.copy(from = "trusted-nonmember"),
        )
        repository.onInboundGroupWireFrame("peer-inactive", valid.copy(from = "peer-inactive"))
        assertNull(messageDao.messages["remote-group"]!!.deletedAt)

        repository.onInboundGroupWireFrame("peer-a", valid)
        val firstGroupDeletedAt = messageDao.messages["remote-group"]!!.deletedAt
        repository.onInboundGroupWireFrame("peer-a", valid)
        assertNotNull(firstGroupDeletedAt)
        assertEquals(firstGroupDeletedAt, messageDao.messages["remote-group"]!!.deletedAt)
    }

    // ------------------------------------------------ late-joiner diagnosis (DIAG, no prod change)

    /**
     * DIAGNOSTIC HARNESS — models three devices as three repositories wired by one fake transport.
     *
     * Every `groupTransportSink` send is recorded as a [Hop] and delivered to the target repository
     * (`onInboundGroupWireFrame(peerDeviceId = from)`), but ONLY while the two devices are linked.
     * That mirrors a real `WsSession`: a frame written while the session is down is gone unless
     * something durable re-sends it, and nothing in the harness retries on its own.
     */
    private class FakeMesh {
        data class Hop(
            val from: String,
            val target: String,
            val frame: GroupWireFrame,
            val delivered: Boolean,
        )

        private val repositories = ConcurrentHashMap<String, RealFlashChatRepository>()
        private val links = ConcurrentHashMap.newKeySet<String>()
        private val recorded = java.util.Collections.synchronizedList(mutableListOf<Hop>())

        fun register(deviceId: String, repository: RealFlashChatRepository) {
            repositories[deviceId] = repository
        }

        fun link(a: String, b: String) {
            links.add(linkKey(a, b))
        }

        fun unlink(a: String, b: String) {
            links.remove(linkKey(a, b))
        }

        private fun linkKey(a: String, b: String): String = listOf(a, b).sorted().joinToString("|")

        suspend fun send(from: String, target: String, frame: GroupWireFrame): Boolean {
            val receiver = repositories[target]
            val delivered = receiver != null && linkKey(from, target) in links
            recorded.add(Hop(from, target, frame, delivered))
            if (delivered) receiver!!.onInboundGroupWireFrame(from, frame)
            return delivered
        }

        fun snapshot(): List<Hop> = synchronized(recorded) { recorded.toList() }
    }

    /** One device under test: its repository plus the fakes its state can be read back from. */
    private class Peer(
        val deviceId: String,
        val messageDao: FakeMessageDao,
        val memberDao: FakeGroupMemberDao,
        val deliveryDao: FakeGroupDeliveryDao,
        val repository: RealFlashChatRepository,
    ) {
        fun activeRoster(groupId: String): List<String> = memberDao.members.values
            .filter { it.groupId == groupId && it.isActive }
            .map { it.deviceId }
            .sorted()

        fun history(groupId: String): List<String> = messageDao.messages.values
            .filter { it.conversationId == groupId && it.deletedAt == null }
            .sortedBy { it.sentAt }
            .map { "${it.senderId}:'${it.text}'" }

        fun hasText(groupId: String, text: String): Boolean = messageDao.messages.values
            .any { it.conversationId == groupId && it.text == text && it.deletedAt == null }

        fun deliveryRowsFor(memberId: String): List<GroupDeliveryEntity> =
            deliveryDao.rows.values.filter { it.memberId == memberId }
    }

    private fun newPeer(deviceId: String, mesh: FakeMesh): Peer {
        val messageDao = FakeMessageDao()
        val memberDao = FakeGroupMemberDao()
        val deliveryDao = FakeGroupDeliveryDao()
        val repository = newRepository(
            localDeviceId = deviceId,
            messageDao = messageDao,
            groupMemberDao = memberDao,
            groupDeliveryDao = deliveryDao,
            trustedPeers = setOf("dev-a", "dev-b", "dev-c"),
            groupSink = { target, frame -> mesh.send(deviceId, target, frame) },
        )
        mesh.register(deviceId, repository)
        return Peer(deviceId, messageDao, memberDao, deliveryDao, repository)
    }

    /** Fire-and-forget group sends hop through `scope.launch(ioDispatcher)`, so give them a window. */
    private suspend fun settle(ms: Long = 300L) {
        kotlinx.coroutines.delay(ms)
    }

    private suspend fun awaitText(peer: Peer, groupId: String, text: String) {
        kotlinx.coroutines.withTimeoutOrNull(3_000L) {
            while (!peer.hasText(groupId, text)) kotlinx.coroutines.delay(20L)
        }
    }

    private fun describeHop(hop: FakeMesh.Hop): String {
        val detail = when (val frame = hop.frame) {
            is GroupWireFrame.Create -> "members=${frame.memberIds}"
            is GroupWireFrame.Add -> "added=${frame.memberIds}"
            is GroupWireFrame.State -> "roster=${frame.members.map { it.deviceId }}"
            is GroupWireFrame.Message -> "text='${frame.text}'"
            is GroupWireFrame.SyncRequest -> "sinceSentAt=${frame.sinceSentAt}"
            else -> ""
        }
        return "${hop.frame::class.simpleName}(from=${hop.from}, delivered=${hop.delivered}, $detail)"
    }

    /** The observed-facts dump the diagnosis report is built from. Never asserts anything itself. */
    private fun lateJoinDiagnosis(
        title: String,
        mesh: FakeMesh,
        peers: List<Peer>,
        groupId: String,
    ): String {
        val hops = mesh.snapshot()
        val lines = mutableListOf<String>()
        lines += "----- $title (groupId=$groupId) -----"
        peers.forEach { peer ->
            val inbound = hops.filter { it.target == peer.deviceId && it.frame !is GroupWireFrame.Receipt }
            lines += "[${peer.deviceId}] roster(active)=${peer.activeRoster(groupId)}"
            lines += "[${peer.deviceId}] history=${peer.history(groupId)}"
            lines += "[${peer.deviceId}] frames addressed to it: " + inbound
                .groupBy { describeHop(it) }
                .map { (desc, group) -> if (group.size == 1) desc else "$desc x${group.size}" }
                .joinToString("; ")
            lines += "[${peer.deviceId}] delivery rows it owns for dev-c: " + peer
                .deliveryRowsFor("dev-c")
                .map { row -> "('${peer.messageDao.messages[row.messageId]?.text ?: row.messageId}', state=${row.state})" }
                .joinToString("; ")
        }
        val membership = hops.filter {
            it.frame is GroupWireFrame.Create || it.frame is GroupWireFrame.Add ||
                it.frame is GroupWireFrame.State
        }
        lines += "membership frames: " + membership
            .groupBy { describeHop(it) }
            .map { (desc, group) -> if (group.size == 1) desc else "$desc x${group.size}" }
            .joinToString("; ")
        val syncRequests = hops.filter { it.frame is GroupWireFrame.SyncRequest }
        lines += "SyncRequest frames: " + if (syncRequests.isEmpty()) {
            "NONE issued for any group"
        } else {
            syncRequests.joinToString("; ") { describeHop(it) }
        }
        return lines.joinToString("\n")
    }

    /**
     * VARIANT 1 — A (owner) creates a group with B, then adds C while everyone is connected.
     *
     * Intended: C ends up with the pre-join history and receives the later messages. Observed on
     * this test failing means the F5 join-time catch-up regressed.
     */
    @Test
    // F7 (2026-09-11): intended-behaviour test - live again now that the join-time catch-up lands.
    fun `DIAG variant 1 - late joiner with every device connected`() = runBlocking {
        val mesh = FakeMesh()
        val a = newPeer("dev-a", mesh)
        val b = newPeer("dev-b", mesh)
        val c = newPeer("dev-c", mesh)
        mesh.link("dev-a", "dev-b")
        mesh.link("dev-a", "dev-c")
        mesh.link("dev-b", "dev-c")

        val groupId = (a.repository.createGroup("Team", setOf("dev-b")) as FlashResult.Success).value
        settle()
        // Pre-join history: the messages C is supposed to catch up on.
        a.repository.openConversation(groupId)
        a.repository.sendText("A before join")
        awaitText(a, groupId, "A before join")
        b.repository.openConversation(groupId)
        b.repository.sendText("B before join")
        awaitText(b, groupId, "B before join")
        settle()

        // A adds C: existing member B gets the Add, newcomer C gets the full State bootstrap.
        // F7: the join-time catch-up round pushes after BACKUP_DELAY_MS (2 s).
        a.repository.addGroupMembers(groupId, setOf("dev-c"))
        settle(1500L)

        a.repository.sendText("A after join")
        settle()
        b.repository.sendText("B after join")
        settle()

        val report = lateJoinDiagnosis("VARIANT 1 all connected", mesh, listOf(a, b, c), groupId)
        val failed = mutableListOf<String>()
        val expect: (String, Boolean) -> Unit = { what, ok -> if (!ok) failed += what }
        expect("C's history lacks A's pre-join message", c.hasText(groupId, "A before join"))
        expect("C's history lacks B's pre-join message", c.hasText(groupId, "B before join"))
        expect("C's history lacks A's post-join message", c.hasText(groupId, "A after join"))
        expect("C's history lacks B's post-join message", c.hasText(groupId, "B after join"))
        expect("C's roster is not the full group", c.activeRoster(groupId) == listOf("dev-a", "dev-b", "dev-c"))
        expect("B's roster does not contain C", "dev-c" in b.activeRoster(groupId))
        expect("no delivery row for C from A", a.deliveryRowsFor("dev-c").isNotEmpty())
        expect("no delivery row for C from B", b.deliveryRowsFor("dev-c").isNotEmpty())
        assertTrue(
            "VARIANT 1 intended behaviour violated: ${failed.joinToString("; ")}\n$report",
            failed.isEmpty(),
        )
    }

    /**
     * VARIANT 2 — same, but B's link is down while A adds C; B reconnects afterwards and both hosts
     * run their session-up hooks (Flash.kt:425-427 / DiscoveryEngineHolder.kt:1158-1161).
     *
     * Intended: C still gets the history, and the reconnected B still reaches C with new messages.
     */
    @Test
    // F7 (2026-09-11): intended-behaviour test - live again now that the join-time catch-up lands.
    fun `DIAG variant 2 - late joiner while an existing member is offline`() = runBlocking {
        val mesh = FakeMesh()
        val a = newPeer("dev-a", mesh)
        val b = newPeer("dev-b", mesh)
        val c = newPeer("dev-c", mesh)
        mesh.link("dev-a", "dev-b")
        mesh.link("dev-a", "dev-c")
        mesh.link("dev-b", "dev-c")

        val groupId = (a.repository.createGroup("Team", setOf("dev-b")) as FlashResult.Success).value
        settle()
        a.repository.openConversation(groupId)
        a.repository.sendText("A before join")
        awaitText(a, groupId, "A before join")
        b.repository.openConversation(groupId)
        b.repository.sendText("B before join")
        awaitText(b, groupId, "B before join")
        settle()

        // B drops off the mesh, then A adds C: the Add frame for B has no durable backing.
        mesh.unlink("dev-a", "dev-b")
        a.repository.addGroupMembers(groupId, setOf("dev-c"))
        settle(1500L)

        // B comes back; both hosts fire their session-up hooks exactly as the engine does.
        mesh.link("dev-a", "dev-b")
        b.repository.notifyPeerSessionUp("dev-a")
        b.repository.sendGroupSyncRequests("dev-a")
        b.repository.reconcileGroupMembership("dev-a")
        a.repository.notifyPeerSessionUp("dev-b")
        a.repository.sendGroupSyncRequests("dev-b")
        a.repository.reconcileGroupMembership("dev-b")
        settle(600L) // one sync round's claim window is GroupPolicy.CLAIM_WINDOW_MS = 300ms

        a.repository.sendText("A after join")
        settle()
        b.repository.sendText("B after join")
        settle()

        val report = lateJoinDiagnosis("VARIANT 2 B offline during add", mesh, listOf(a, b, c), groupId)
        val failed = mutableListOf<String>()
        val expect: (String, Boolean) -> Unit = { what, ok -> if (!ok) failed += what }
        expect("C's history lacks A's pre-join message", c.hasText(groupId, "A before join"))
        expect("C's history lacks B's pre-join message", c.hasText(groupId, "B before join"))
        expect("C's history lacks A's post-join message", c.hasText(groupId, "A after join"))
        expect("C's history lacks B's post-join message", c.hasText(groupId, "B after join"))
        expect("B's roster does not contain C after reconnecting", "dev-c" in b.activeRoster(groupId))
        expect("C's roster is not the full group", c.activeRoster(groupId) == listOf("dev-a", "dev-b", "dev-c"))
        expect("no delivery row for C from A", a.deliveryRowsFor("dev-c").isNotEmpty())
        expect("no delivery row for C from B", b.deliveryRowsFor("dev-c").isNotEmpty())
        assertTrue(
            "VARIANT 2 intended behaviour violated: ${failed.joinToString("; ")}\n$report",
            failed.isEmpty(),
        )
    }

    @Test
    fun `toggleReaction fans out to all active group members`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val conversationDao = FakeConversationDao()
        val reactionDao = FakeReactionDao()
        val sentFrames = java.util.concurrent.CopyOnWriteArrayList<Pair<String, MessageWireFrame>>()
        val repository = newRepository(
            conversationDao = conversationDao,
            groupMemberDao = memberDao,
            reactionDao = reactionDao,
            trustedPeers = setOf("peer-a", "peer-b"),
            messageSink = { target, frame ->
                sentFrames += target to frame
                true
            },
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a", "peer-b")) as FlashResult.Success).value
        repository.openConversation(groupId)

        repository.toggleReaction("msg-1", "👍")
        kotlinx.coroutines.delay(50)

        assertEquals(2, sentFrames.size)
        assertEquals(setOf("peer-a", "peer-b"), sentFrames.map { it.first }.toSet())
        val frameA = sentFrames.first { it.first == "peer-a" }.second as MessageWireFrame.ReactionFrame
        assertEquals("msg-1", frameA.messageId)
        assertEquals(groupId, frameA.conversationId)
        assertEquals("my-device-id", frameA.memberId)
        assertEquals("👍", frameA.emoji)
        assertTrue(frameA.isAdded)
    }

    @Test
    fun `inbound reaction from inactive member in group conversation is ignored`() = runBlocking {
        val memberDao = FakeGroupMemberDao()
        val reactionDao = FakeReactionDao()
        val repository = newRepository(
            groupMemberDao = memberDao,
            reactionDao = reactionDao,
            trustedPeers = setOf("peer-a"),
        )
        val groupId = (repository.createGroup("Team", setOf("peer-a")) as FlashResult.Success).value
        // Deactivate peer-a
        memberDao.upsert(memberDao.member(groupId, "peer-a")!!.copy(isActive = false))

        val frame = MessageWireFrame.ReactionFrame(
            messageId = "msg-1",
            conversationId = groupId,
            memberId = "peer-a",
            emoji = "❤️",
            isAdded = true,
        )
        repository.onInboundWireFrame(frame, transportPeerId = "peer-a")

        assertNull(reactionDao.get("msg-1", "❤️"))
    }

    @Test
    fun `retryMessage resets outbox attempts and enqueues failed message`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val repository = newRepository(
            messageDao = messageDao,
            outboxDao = outboxDao,
            trustedPeers = setOf("peer-a"),
        )
        // Store a failed message
        messageDao.insert(
            MessageEntity(
                localId = "msg-fail",
                conversationId = "peer-a",
                senderId = "my-device-id",
                senderName = "Kali",
                text = "Hello retry",
                sentAt = 1000L,
                status = "FAILED",
            )
        )
        repository.retryMessage("msg-fail")
        kotlinx.coroutines.delay(100)

        // Since newRepository default messageSink returns true, drainOutboxOnce successfully sends and updates status to SENT
        assertEquals("SENT", messageDao.getByLocalId("msg-fail")?.status)
        val outboxItem = outboxDao.queue["msg-fail"]
        assertNotNull(outboxItem)
        // The drain pass claimed the item and sent it, so attempts was incremented from 0 to 1
        assertEquals(1, outboxItem?.attempts)
        assertEquals("Hello retry", outboxItem?.payloadJson)
    }

    @Test
    fun `inbound message timestamp ahead of clock is clamped`() = runBlocking {
        val messageDao = FakeMessageDao()
        val repository = newRepository(
            messageDao = messageDao,
            trustedPeers = setOf("peer-a"),
        )
        val futureTime = System.currentTimeMillis() + 100_000_000L
        val frame = MessageWireFrame.TextMessage(
            localId = "msg-future",
            conversationId = "my-device-id",
            senderId = "peer-a",
            senderName = "Alice",
            text = "From the future",
            sentAt = futureTime,
        )
        repository.onInboundWireFrame(frame, transportPeerId = "peer-a")
        kotlinx.coroutines.delay(100)

        val saved = messageDao.getByLocalId("msg-future")
        assertNotNull(saved)
        assertTrue(saved!!.sentAt < futureTime)
    }

    @Test
    fun `delete for everyone clears reply previews and inserts tombstone`() = runBlocking {
        val messageDao = FakeMessageDao()
        val repository = newRepository(
            messageDao = messageDao,
            trustedPeers = setOf("peer-a"),
        )
        // Insert message that will be quoted
        messageDao.insert(
            MessageEntity(
                localId = "msg-quoted",
                conversationId = "peer-a",
                senderId = "peer-a",
                senderName = "Alice",
                text = "Secret text",
                sentAt = 1000L,
                status = "DELIVERED",
            )
        )
        // Insert reply quoting it
        messageDao.insert(
            MessageEntity(
                localId = "msg-reply",
                conversationId = "peer-a",
                senderId = "my-device-id",
                senderName = "Kali",
                text = "I saw it",
                sentAt = 2000L,
                status = "DELIVERED",
                replyToId = "msg-quoted",
                replyToPreview = "Secret text",
            )
        )
        // Inbound delete for everyone from Alice
        val deleteFrame = MessageWireFrame.DeleteForEveryone(
            messageId = "msg-quoted",
            conversationId = "peer-a",
            from = "peer-a",
        )
        repository.onInboundWireFrame(deleteFrame, transportPeerId = "peer-a")
        kotlinx.coroutines.delay(100)

        // The quoted message is marked deleted and blanked
        val quoted = messageDao.getByLocalId("msg-quoted")
        assertNotNull(quoted)
        assertNotNull(quoted?.deletedAt)
        assertEquals("", quoted?.text)

        // The reply quoting it has its preview cleared
        val reply = messageDao.getByLocalId("msg-reply")
        assertNotNull(reply)
        assertEquals("", reply?.replyToPreview)
    }

    /** Shared construction for the ERROR-034 tests; every DAO is an in-memory fake. */
    private fun newRepository(
        localDeviceId: String = "my-device-id",
        messageDao: MessageDao = FakeMessageDao(),
        conversationDao: ConversationDao = FakeConversationDao(),
        outboxDao: OutboxDao = FakeOutboxDao(),
        reactionDao: FakeReactionDao = FakeReactionDao(),
        recentSearchDao: RecentSearchDao = FakeRecentSearchDao(),
        groupMemberDao: GroupMemberDao? = null,
        groupDeliveryDao: GroupDeliveryDao? = null,
        messagePinDao: MessagePinDao? = null,
        trustedPeers: Set<String> = emptySet(),
        peerNameResolver: (String) -> String? = { null },
        onlinePeerIds: Flow<Set<String>> = MutableStateFlow(trustedPeers + setOf("peer-a", "peer-b", "peer-c", "dev-a", "dev-b", "dev-c")),
        groupSink: (suspend (String, GroupWireFrame) -> Boolean)? = null,
        runInTransaction: suspend (block: suspend () -> Unit) -> Unit = { it() },
        messageSink: suspend (String, MessageWireFrame) -> Boolean = { _, _ -> true },
        onInboundTextMessage: (String, String?, String) -> Unit = { _, _, _ -> },
        onInboundTextMessageWithGroupTitle: (String, String?, String, String?) -> Unit =
            { conversationId, senderName, text, _ ->
                onInboundTextMessage(conversationId, senderName, text)
            },
        onInboundAttachmentWithGroupTitle: (String, String?, String, String, String?) -> Unit =
            { _, _, _, _, _ -> },
    ) = RealFlashChatRepository(
        localDeviceId = localDeviceId,
        localDisplayName = "Kali",
        messageDao = messageDao,
        conversationDao = conversationDao,
        outboxDao = outboxDao,
        receiptDao = FakeReceiptDao(),
        draftDao = FakeDraftDao(),
        recentSearchDao = recentSearchDao,
        reactionDao = reactionDao,
        groupMemberDao = groupMemberDao,
        groupDeliveryDao = groupDeliveryDao,
        messagePinDao = messagePinDao,
        peerNameResolver = peerNameResolver,
        isTrustedPeer = { it in trustedPeers || it == localDeviceId },
        groupTransportSink = groupSink?.let { sink -> GroupTransportSink { target, frame -> sink(target, frame) } },
        transportSink = MessageTransportSink { target, frame -> messageSink(target, frame) },
        onlinePeerIds = onlinePeerIds,
        ioDispatcher = testDispatcher,
        runInTransaction = runInTransaction,
        onInboundTextMessage = onInboundTextMessage,
        onInboundTextMessageWithGroupTitle = onInboundTextMessageWithGroupTitle,
        onInboundAttachmentWithGroupTitle = onInboundAttachmentWithGroupTitle,
    )

    @Test
    fun `a negative ack fails the queued message without changing a completed LAN attachment`() = runBlocking {
        val messageDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = messageDao,
            conversationDao = FakeConversationDao(),
            outboxDao = outboxDao,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            transportSink = null,
            ioDispatcher = testDispatcher,
        )
        val peer = "peer-nack"
        messageDao.insert(
            msg("m-nack", peer, "hello").copy(senderId = "my-device-id", status = "PENDING"),
        )
        messageDao.insert(
            msg("lan-file", peer, "").copy(
                senderId = "my-device-id", status = "SENT", attachmentTransferId = "completed-transfer",
            ),
        )
        outboxDao.enqueue(
            OutboxEntity(
                localId = "m-nack",
                nextAttemptAt = Long.MAX_VALUE,
                payloadJson = "{}",
                createdAt = 0L,
            ),
        )

        repository.failPendingToPeer(peer, "no longer trusts you")

        withTimeout(5_000) {
            while (messageDao.messages["m-nack"]?.status != "FAILED" ||
                outboxDao.queue.containsKey("m-nack")
            ) {
                delay(20)
            }
        }
        assertEquals("FAILED", messageDao.messages["m-nack"]?.status)
        assertFalse(outboxDao.queue.containsKey("m-nack"))
        assertEquals("SENT", messageDao.messages["lan-file"]?.status)
    }

    private fun msg(localId: String, conversationId: String, text: String) = MessageEntity(
        localId = localId,
        conversationId = conversationId,
        senderId = "peer",
        senderName = "Peer",
        text = text,
        sentAt = System.currentTimeMillis(),
        status = "DELIVERED",
    )

    // ===================== Organisation hub (ADR-120..123, HUBC) =====================

    private class FakeDirectoryApi(
        var members: List<com.transfer.flash.core.enterprise.EnterpriseDirectoryMember> = emptyList(),
        var joinAnswer: com.transfer.flash.core.enterprise.EnterpriseJoinResult? = null,
    ) : com.transfer.flash.core.enterprise.HubDirectoryApi {
        var joinCalls = 0

        override suspend fun fetchVisibleGroups(hubUrl: String, deviceId: String, department: String?) =
            FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseDirectoryGroup>())

        override suspend fun fetchDepartmentMembers(hubUrl: String, departmentId: String) = FlashResult.Success(members)

        override suspend fun fetchDepartments(hubUrl: String) =
            FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseDepartment>())

        override suspend fun requestJoin(hubUrl: String, groupId: String, message: String?): FlashResult<com.transfer.flash.core.enterprise.EnterpriseJoinResult> {
            joinCalls++
            return FlashResult.Success(joinAnswer ?: error("no scripted answer"))
        }

        override suspend fun fetchJoinRequests(hubUrl: String, groupId: String?) =
            FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseJoinRequest>())

        override suspend fun decideJoinRequest(hubUrl: String, requestId: String, approve: Boolean, reason: String?) =
            FlashResult.Success(com.transfer.flash.core.enterprise.EnterpriseJoinResult(com.transfer.flash.core.enterprise.EnterpriseJoinStatus.JOINED, "g"))
    }

    private fun member(id: String) =
        com.transfer.flash.core.enterprise.EnterpriseDirectoryMember(deviceId = id, friendlyName = id, department = "Ops")

    private fun enrolledStore(): com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore =
        com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore(
            com.transfer.flash.core.security.enterprise.EnrollmentCredentials(
                hubUrl = "https://hub.example.test",
                rootFingerprint = "fp",
                rootPublicKey = "root",
                deviceCert = com.transfer.flash.core.hubprotocol.certs.DeviceCert(
                    deviceId = "my-device-id", subjectPublicKey = "pk", role = "member", department = "Ops",
                    validFrom = 1L, validTo = Long.MAX_VALUE / 2, serial = 1L, issuerPublicKey = "hub", issuerSignature = "sig",
                ),
            ),
        )

    private class HubRig(
        val relay: com.transfer.flash.core.messaging.hub.FakeHubRelay,
        val repository: RealFlashChatRepository,
        val messages: FakeMessageDao,
        val outbox: FakeOutboxDao,
        val directory: FakeDirectoryApi,
        val trust: com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore,
        val log: MutableList<String>,
    )

    private fun hubRig(
        members: Set<String> = setOf("colleague"),
        lanUp: Boolean = false,
        content: Boolean = true,
        graceMs: Long = 250L,
        paired: Set<String> = emptySet(),
        radio: FakeRadioOutboxPort? = null,
        hubOnline: Set<String> = emptySet(),
    ): HubRig {
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val relay = com.transfer.flash.core.messaging.hub.FakeHubRelay(log)
        val inner = FakeMessageDao()
        val recording = object : MessageDao by inner {
            override suspend fun insert(message: MessageEntity): Long {
                val rowId = inner.insert(message)
                log += "insert:${message.localId}"
                return rowId
            }
        }
        val outbox = FakeOutboxDao()
        val directory = FakeDirectoryApi(members = members.map { member(it) })
        val trust = enrolledStore()
        val peers = com.transfer.flash.core.enterprise.HubPeerDirectory(directory, hubUrl = { "https://hub.example.test" }, minRefreshMs = 0L)
        val repository = RealFlashChatRepository(
            localDeviceId = "my-device-id",
            localDisplayName = "Kali",
            messageDao = recording,
            conversationDao = FakeConversationDao(),
            outboxDao = outbox,
            receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(),
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = FakeReactionDao(),
            isTrustedPeer = { it in paired },
            transportSink = MessageTransportSink { _, _ -> lanUp },
            ioDispatcher = testDispatcher,
            enterpriseTrustStore = trust,
            hubRelay = relay,
            enterpriseDirectoryClient = directory,
            hubPeers = peers,
            hubContentViaHub = { content },
            hubFallbackGraceMs = graceMs,
            hubOnlinePeerIds = MutableStateFlow(hubOnline),
            radioPort = radio,
        )
        return HubRig(relay, repository, inner, outbox, directory, trust, log)
    }

    private suspend fun awaitUntil(timeoutMs: Long = 4_000, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!check() && System.currentTimeMillis() < deadline) kotlinx.coroutines.delay(20)
    }

    private fun hubText(id: String, from: String = "colleague", body: String = "hello from the hub") =
        com.transfer.flash.core.messaging.hub.HubInbound(
            from = from,
            id = id,
            type = com.transfer.flash.core.messaging.hub.HubChatBridge.CHAT_FRAME,
            sentAt = System.currentTimeMillis() - 1_000,
            payload = com.transfer.flash.core.messaging.protocol.ChatTextFrameCodec.encode(
                MessageWireFrame.TextMessage(id, "my-device-id", from, "Colleague", body, System.currentTimeMillis() - 1_000),
            )!!,
        )

    @Test
    fun `HUBC a hub message is stored first and only then acknowledged to the hub`() = runBlocking {
        val rig = hubRig()
        rig.relay.deliver(hubText("hub-m1"))
        awaitUntil { rig.relay.recvAcks.contains("hub-m1") }

        assertNotNull(rig.messages.messages["hub-m1"])
        assertEquals(listOf("insert:hub-m1", "recvAck:hub-m1"), rig.log.filter { it.endsWith("hub-m1") })
    }

    @Test
    fun `HUBC a hub message from someone who is not in the directory is dropped but still acknowledged`() = runBlocking {
        val rig = hubRig()
        rig.relay.deliver(hubText("hub-m2", from = "stranger"))
        awaitUntil { rig.relay.recvAcks.contains("hub-m2") }

        assertNull(rig.messages.messages["hub-m2"])
        assertTrue(rig.relay.recvAcks.contains("hub-m2"))
    }

    @Test
    fun `HUBC the same hub delivery twice stores one message`() = runBlocking {
        val rig = hubRig()
        rig.relay.deliver(hubText("hub-m3"))
        rig.relay.deliver(hubText("hub-m3"))
        awaitUntil { rig.relay.recvAcks.count { it == "hub-m3" } >= 2 }

        assertEquals(1, rig.log.count { it == "insert:hub-m3" })
        assertEquals(2, rig.relay.recvAcks.count { it == "hub-m3" })
    }

    @Test
    fun `HUBC a plain-text group message from the hub is not turned into a group message`() = runBlocking {
        val rig = hubRig()
        rig.trust.linkGroupToHub("hub-g1")
        rig.relay.deliver(
            // Stamped now: an old stamp is refused on age before its type is even looked at (SEC-D15-02).
            com.transfer.flash.core.messaging.hub.HubInbound("colleague", "hub-g1", "GROUP_MSG", System.currentTimeMillis(), "free text"),
        )
        awaitUntil { rig.relay.recvAcks.contains("hub-g1") }

        assertNull("the old fallback stored it with groupId = envelope id", rig.messages.messages["hub-g1"])
        assertTrue(rig.relay.recvAcks.contains("hub-g1"))
    }

    @Test
    fun `HUBC without a LAN session the message goes through the hub at once and stays sent while the hub holds it`() = runBlocking {
        val rig = hubRig(lanUp = false)
        rig.repository.openConversation("colleague")
        rig.repository.sendText("see you at nine")
        awaitUntil { rig.relay.sent.isNotEmpty() }

        val sent = rig.relay.sent.single()
        assertEquals("colleague", sent.to)
        assertEquals(com.transfer.flash.core.messaging.hub.HubChatBridge.CHAT_FRAME, sent.type)
        awaitUntil { rig.messages.messages[sent.id]?.status == "SENT" }
        assertEquals("SENT", rig.messages.messages[sent.id]!!.status)

        // The hub keeps it for the offline colleague: not a failure, and the outbox row stays.
        rig.relay.ackEvents.emit(com.transfer.flash.core.messaging.hub.HubAckEvent(sent.id, "colleague", com.transfer.flash.core.messaging.hub.HubAckKind.HELD))
        awaitUntil { rig.repository.hubDeliveryNotes.value.containsKey(sent.id) }
        assertEquals(false, rig.repository.hubDeliveryNotes.value[sent.id]?.failed)
        assertEquals("SENT", rig.messages.messages[sent.id]!!.status)
        assertTrue(rig.outbox.queue.containsKey(sent.id))
    }

    @Test
    fun `HUBC a refusal from the hub fails the message with a sentence and ends its retries`() = runBlocking {
        val rig = hubRig(lanUp = false)
        rig.repository.openConversation("colleague")
        rig.repository.sendText("will not arrive")
        awaitUntil { rig.relay.sent.isNotEmpty() }
        val id = rig.relay.sent.single().id

        rig.relay.ackEvents.emit(com.transfer.flash.core.messaging.hub.HubAckEvent(id, "colleague", com.transfer.flash.core.messaging.hub.HubAckKind.QUOTA))
        awaitUntil { rig.messages.messages[id]?.status == "FAILED" }

        assertEquals("FAILED", rig.messages.messages[id]!!.status)
        assertFalse(rig.outbox.queue.containsKey(id))
        assertEquals(true, rig.repository.hubDeliveryNotes.value[id]?.failed)
    }

    @Test
    fun `HUBC when the LAN delivers and the receipt comes the hub is never used`() = runBlocking {
        val rig = hubRig(lanUp = true, graceMs = 300L)
        rig.repository.openConversation("colleague")
        rig.repository.sendText("over the LAN")
        awaitUntil { rig.outbox.queue.isNotEmpty() }
        val id = rig.outbox.queue.keys.single()

        rig.repository.onInboundWireFrame(MessageWireFrame.DeliveryReceipt(id, "colleague", "colleague", System.currentTimeMillis()), "colleague")
        kotlinx.coroutines.delay(700)

        assertTrue("the hub must stay silent when the LAN already delivered", rig.relay.sent.isEmpty())
    }

    @Test
    fun `HUBC when the LAN write gets no receipt within the grace the hub also gets the message`() = runBlocking {
        val rig = hubRig(lanUp = true, graceMs = 300L)
        rig.repository.openConversation("colleague")
        rig.repository.sendText("lost on the LAN")
        awaitUntil(timeoutMs = 3_000) { rig.relay.sent.isNotEmpty() }

        assertEquals(1, rig.relay.sent.size)
        assertEquals("colleague", rig.relay.sent.single().to)
    }

    // ----- ADR-229: a mailbox deposit is not a delivery, so the radio is tried before it (ERROR-869 round 3) -----

    @Test
    fun `ADR229 without a LAN session the radio carries the text when the hub cannot deliver now`() = runBlocking {
        val radio = FakeRadioOutboxPort()
        val rig = hubRig(lanUp = false, radio = radio)

        rig.repository.openConversation("colleague")
        rig.repository.sendText("over the air")
        awaitUntil { radio.textSent.isNotEmpty() }
        kotlinx.coroutines.delay(300)

        assertEquals(1, radio.textSent.size)
        assertTrue(
            "a mailbox deposit is not a delivery: the hub must not take a message it cannot deliver now",
            rig.relay.sent.isEmpty(),
        )
        assertNotNull(rig.messages.messages[radio.textSent.single()])
    }

    @Test
    fun `ADR229 the hub still carries the text when it reports the colleague online`() = runBlocking {
        val radio = FakeRadioOutboxPort()
        val rig = hubRig(lanUp = false, radio = radio, hubOnline = setOf("colleague"))

        rig.repository.openConversation("colleague")
        rig.repository.sendText("through the server")
        awaitUntil { rig.relay.sent.isNotEmpty() }
        kotlinx.coroutines.delay(300)

        assertEquals(1, rig.relay.sent.size)
        assertTrue("the radio must stay idle when the hub can deliver now", radio.textSent.isEmpty())
    }

    @Test
    fun `ADR229 a colleague the radio cannot reach still gets the mailbox`() = runBlocking {
        val radio = FakeRadioOutboxPort().apply { reachable = false }
        val rig = hubRig(lanUp = false, radio = radio)

        rig.repository.openConversation("colleague")
        rig.repository.sendText("held until they connect")
        awaitUntil { rig.relay.sent.isNotEmpty() }

        assertEquals(1, rig.relay.sent.size)
        assertTrue(radio.textSent.isEmpty())
    }

    @Test
    fun `RADIO-PATH-01 a paired radio with the link down is not treated as a live path`() = runBlocking {
        // 2026-11-03 phone log: gateway=true, connected=false, but isRadioReachable() only checked
        // the key. The host skipped the LAN dial and the radio refused, leaving chat.path=none.
        val radio = FakeRadioOutboxPort().apply {
            reachable = true
            connected = false
        }
        val rig = hubRig(lanUp = false, radio = radio)

        rig.repository.openConversation("colleague")
        rig.repository.sendText("link is down")
        awaitUntil { rig.relay.sent.isNotEmpty() }

        assertEquals("the hub mailbox, not the dead radio", 1, rig.relay.sent.size)
        assertTrue(radio.textSent.isEmpty())
    }

    @Test
    fun `RADIO-PATH-01 a chat set to Never never transmits even when the radio is ready`() = runBlocking {
        val radio = FakeRadioOutboxPort()
        val rig = hubRig(lanUp = false, radio = radio)
        rig.repository.setRadioPolicy(
            "colleague",
            com.transfer.flash.core.common.model.FlashRadioPolicy.NEVER,
        )

        rig.repository.openConversation("colleague")
        rig.repository.sendText("keep this off the air")
        awaitUntil { rig.relay.sent.isNotEmpty() }
        kotlinx.coroutines.delay(300)

        assertEquals(1, rig.relay.sent.size)
        assertTrue("NEVER is outbound-only", radio.textSent.isEmpty())
    }

    @Test
    fun `HUBC with the content setting off nothing readable reaches the hub and the message waits`() = runBlocking {
        val rig = hubRig(lanUp = false, content = false)
        rig.repository.openConversation("colleague")
        rig.repository.sendText("private")
        kotlinx.coroutines.delay(600)

        assertTrue(rig.relay.sent.isEmpty())
        assertEquals("it stays queued for the LAN", 1, rig.outbox.queue.size)
    }

    @Test
    fun `HUBC a delivery receipt for a hub message goes back through the hub when there is no LAN session`() = runBlocking {
        val rig = hubRig(lanUp = false)
        rig.relay.deliver(hubText("hub-m9"))
        awaitUntil { rig.relay.sent.isNotEmpty() }

        val receipt = rig.relay.sent.single()
        assertEquals("colleague", receipt.to)
        assertTrue(receipt.payload.startsWith(com.transfer.flash.core.messaging.protocol.ChatTextFrameCodec.RECEIPT_PREFIX))
    }

    @Test
    fun `HUBC a message the hub holds is not failed after the thirty minute LAN budget`() = runBlocking {
        val rig = hubRig(lanUp = false)
        val now = System.currentTimeMillis()
        rig.messages.insert(msg("held-old", "colleague", "old but held").copy(status = "PENDING", senderId = "my-device-id"))
        rig.outbox.enqueue(OutboxEntity("held-old", attempts = 3, nextAttemptAt = now, payloadJson = "x", createdAt = now - OUTBOX_GIVE_UP_BUDGET_MS - 60_000))
        rig.repository.notifyPeerSessionUp("colleague")
        awaitUntil { rig.relay.sent.isNotEmpty() }

        assertNotEquals("FAILED", rig.messages.messages["held-old"]!!.status)
        assertTrue(rig.outbox.queue.containsKey("held-old"))
    }

    @Test
    fun `HUBC joining a group with approval records a pending row and a later answer decides it`() = runBlocking {
        val rig = hubRig()
        val pending = com.transfer.flash.core.enterprise.EnterpriseJoinStatus.PENDING
        rig.directory.joinAnswer = com.transfer.flash.core.enterprise.EnterpriseJoinResult(pending, "g-ops", name = "Ops")
        val first = rig.repository.joinEnterpriseGroup("g-ops", "Ops") as FlashResult.Success
        assertEquals(pending, first.value.status)
        assertEquals(mapOf("g-ops" to "Ops"), rig.repository.pendingEnterpriseJoins.value)
        assertFalse("pending must not link or create the group", rig.trust.isGroupLinkedToHub("g-ops"))

        rig.directory.joinAnswer = com.transfer.flash.core.enterprise.EnterpriseJoinResult(
            com.transfer.flash.core.enterprise.EnterpriseJoinStatus.JOINED, "g-ops", name = "Ops",
        )
        val decided = rig.repository.refreshPendingEnterpriseJoins()
        assertEquals(1, decided.size)
        assertTrue(rig.repository.pendingEnterpriseJoins.value.isEmpty())
        assertTrue(rig.trust.isGroupLinkedToHub("g-ops"))
    }

    @Test
    fun `HUBC a refused join creates nothing and clears the pending row`() = runBlocking {
        val rig = hubRig()
        rig.directory.joinAnswer = com.transfer.flash.core.enterprise.EnterpriseJoinResult(
            com.transfer.flash.core.enterprise.EnterpriseJoinStatus.PENDING, "g-x", name = "X",
        )
        rig.repository.joinEnterpriseGroup("g-x", "X")
        rig.directory.joinAnswer = com.transfer.flash.core.enterprise.EnterpriseJoinResult(
            com.transfer.flash.core.enterprise.EnterpriseJoinStatus.REJECTED, "g-x", reason = "Not for your team",
        )
        val decided = rig.repository.refreshPendingEnterpriseJoins()

        assertEquals(com.transfer.flash.core.enterprise.EnterpriseJoinStatus.REJECTED, decided.single().status)
        assertTrue(rig.repository.pendingEnterpriseJoins.value.isEmpty())
        assertFalse(rig.trust.isGroupLinkedToHub("g-x"))
    }

    @Test
    fun `HUBC joining an open group creates the conversation and links it only after the hub says joined`() = runBlocking {
        val rig = hubRig()
        rig.directory.joinAnswer = com.transfer.flash.core.enterprise.EnterpriseJoinResult(
            com.transfer.flash.core.enterprise.EnterpriseJoinStatus.JOINED, "g-open", name = "Open team",
        )
        val answer = rig.repository.joinEnterpriseGroup("g-open", "Open team") as FlashResult.Success

        assertEquals(com.transfer.flash.core.enterprise.EnterpriseJoinStatus.JOINED, answer.value.status)
        assertEquals(1, rig.directory.joinCalls)
        assertTrue(rig.trust.isGroupLinkedToHub("g-open"))
    }

    private companion object {
        /** Mirrors `RealFlashChatRepository.OUTBOX_GIVE_UP_AFTER_MS` (private to the repository). */
        const val OUTBOX_GIVE_UP_BUDGET_MS = 30 * 60 * 1000L
    }

    // ENG-03 (review 2026-12-17): a host that cannot receive looks does not advertise lk1, so receivers would drop what it sent.
    @Test
    fun aHostWithoutLookSupportDoesNotOfferToSuggestOne() = runBlocking<Unit> {
        val threads = FakeConversationDao()
        threads.upsert(ConversationEntity("peer", "Peer", false))
        val repo = RealFlashChatRepository(
            localDeviceId = "me", localDisplayName = "Me", messageDao = FakeMessageDao(),
            conversationDao = threads, outboxDao = FakeOutboxDao(), receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(), recentSearchDao = FakeRecentSearchDao(), reactionDao = FakeReactionDao(),
            ioDispatcher = testDispatcher, isTrustedPeer = { true }, peerFeatures = { setOf("lk1") },
            transportSink = MessageTransportSink { _, _ -> true },
        )
        try {
            repo.notifyPeerSessionUp("peer")
            assertFalse(repo.canSuggestLook("peer"))
        } finally {
            repo.close()
        }
    }

    @Test
    fun lookRequiresTrustedDirectSessionAndDurableOutbox() = runBlocking<Unit> {
        val threads = FakeConversationDao()
        threads.upsert(ConversationEntity("peer", "Peer", false))
        val outbox = FakeOutboxDao()
        val accepted = java.util.concurrent.CopyOnWriteArrayList<String>()
        val sent = CompletableDeferred<MessageWireFrame.Look>()
        val receiptsTo = java.util.concurrent.CopyOnWriteArrayList<String>()
        var trusted = false
        val features = MutableStateFlow(emptySet<String>())
        val repo = RealFlashChatRepository(
            localDeviceId = "me", localDisplayName = "Me", messageDao = FakeMessageDao(),
            conversationDao = threads, outboxDao = outbox, receiptDao = FakeReceiptDao(),
            draftDao = FakeDraftDao(), recentSearchDao = FakeRecentSearchDao(), reactionDao = FakeReactionDao(),
            ioDispatcher = testDispatcher, isTrustedPeer = { trusted }, peerFeatures = { features.value },
            receiveLook = { peer, offer -> accepted += peer + offer.preset },
            transportSink = MessageTransportSink { target, msg ->
                if (msg is MessageWireFrame.Look) sent.complete(msg)
                if (msg is MessageWireFrame.DeliveryReceipt) receiptsTo += target
                true
            },
        )
        try {
            val frame = MessageWireFrame.Look("lk1-" + "1".repeat(48), "aurora", null, null)
            trusted = true
            assertFalse(repo.canSuggestLook("peer"))
            repo.onInboundWireFrame(frame, "peer")
            features.value = setOf("lk1")
            trusted = false
            assertFalse(repo.canSuggestLook("peer"))
            repo.onInboundWireFrame(frame, "peer")
            trusted = true
            repo.onInboundWireFrame(frame, null)
            repo.onInboundWireFrame(frame, "deleted")
            threads.upsert(ConversationEntity("group", "Group", true))
            repo.onInboundWireFrame(frame, "group")
            assertTrue(accepted.isEmpty())
            // MSG-02 (review 2026-12-17): a look that can never apply is acknowledged so the sender stops resending it.
            assertEquals(listOf("deleted", "group"), receiptsTo)
            repo.onInboundWireFrame(frame, "peer")
            assertEquals(listOf("peeraurora"), accepted)
            assertTrue(repo.canSuggestLook("peer"))
            repo.suggestLook("peer", "aurora", null, null)
            val wire = withTimeout(5000) { sent.await() }
            assertEquals("aurora", wire.preset)
            assertTrue(outbox.queue.containsKey(wire.id))
            repo.onInboundWireFrame(MessageWireFrame.DeliveryReceipt(wire.id, "me", "peer", 1L), "peer")
            assertFalse(outbox.queue.containsKey(wire.id))
        } finally {
            repo.close()
        }
    }

    @Test
    fun offlineLookRechecksNegotiationRevocationAndDeletionAtDrain() = runBlocking<Unit> {
        for (outcome in listOf("deliver", "revoked", "deleted")) {
            val threads = FakeConversationDao()
            threads.upsert(ConversationEntity("peer", "Peer", false))
            val outbox = FakeOutboxDao()
            val trusted = MutableStateFlow(true)
            val features = MutableStateFlow(setOf("lk1"))
            val negotiated = CompletableDeferred<Unit>()
            val delivered = CompletableDeferred<Unit>()
            val repo = RealFlashChatRepository(
                localDeviceId = "me", localDisplayName = "Me", messageDao = FakeMessageDao(),
                conversationDao = threads, outboxDao = outbox, receiptDao = FakeReceiptDao(),
                draftDao = FakeDraftDao(), recentSearchDao = FakeRecentSearchDao(), reactionDao = FakeReactionDao(),
                ioDispatcher = testDispatcher, isTrustedPeer = { trusted.value },
                peerFeatures = { features.value.also { negotiated.complete(Unit) } },
                transportSink = MessageTransportSink { _, msg ->
                    if (msg is MessageWireFrame.Look) delivered.complete(Unit)
                    true
                },
                // ENG-03: a host offers looks only when it handles them itself, as both app hosts do.
                receiveLook = { _, _ -> },
            )
            try {
                repo.notifyPeerSessionUp("peer")
                withTimeout(5000) { negotiated.await() }
                repo.notifyPeerSessionDown("peer")
                features.value = emptySet()
                withTimeout(5000) { while (!repo.canSuggestLook("peer")) delay(10) }
                repo.suggestLook("peer", "signal", null, null)
                withTimeout(5000) { while (outbox.queue.values.none { it.attempts > 0 }) delay(10) }
                assertFalse(delivered.isCompleted)
                features.value = setOf("gs1")
                repo.notifyPeerSessionUp("peer")
                withTimeout(5000) { while (repo.canSuggestLook("peer")) delay(10) }
                assertFalse(delivered.isCompleted)
                if (outcome == "revoked") trusted.value = false
                if (outcome == "deleted") threads.conversations.clear()
                features.value = setOf("lk1")
                repo.notifyPeerSessionUp("peer")
                withTimeout(5000) {
                    if (outcome == "deliver") delivered.await()
                    else while (outbox.queue.isNotEmpty()) delay(10)
                }
                assertEquals(outcome == "deliver", delivered.isCompleted)
            } finally {
                repo.close()
            }
        }
    }
}
