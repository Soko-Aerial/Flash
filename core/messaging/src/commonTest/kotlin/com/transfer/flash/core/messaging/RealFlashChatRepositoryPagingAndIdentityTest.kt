package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.messaging.model.FlashAttachmentProgress
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.radio.RadioChatBridge
import com.transfer.flash.core.messaging.radio.RadioDeliveryReceipt
import com.transfer.flash.core.messaging.radio.RadioGatewayConnectionStatus
import com.transfer.flash.core.messaging.radio.RadioInboundMessage
import com.transfer.flash.core.messaging.radio.RadioOutboxPort
import com.transfer.flash.core.messaging.radio.RadioSendResult
import com.transfer.flash.core.persistence.db.dao.ConversationDao
import com.transfer.flash.core.persistence.db.dao.ConversationPreview
import com.transfer.flash.core.persistence.db.dao.ConversationUnread
import com.transfer.flash.core.persistence.db.dao.DraftDao
import com.transfer.flash.core.persistence.db.dao.MessageDao
import com.transfer.flash.core.persistence.db.dao.OutboxDao
import com.transfer.flash.core.persistence.db.dao.ReactionDao
import com.transfer.flash.core.persistence.db.dao.ReceiptDao
import com.transfer.flash.core.persistence.db.dao.RecentSearchDao
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.DraftEntity
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import com.transfer.flash.core.persistence.db.entity.OutboxEntity
import com.transfer.flash.core.persistence.db.entity.ReactionEntity
import com.transfer.flash.core.persistence.db.entity.ReceiptEntity
import com.transfer.flash.core.persistence.db.entity.RecentSearchEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RealFlashChatRepositoryPagingAndIdentityTest {

    private val reposToClose = mutableListOf<RealFlashChatRepository>()

    @AfterTest
    fun tearDown() {
        reposToClose.forEach { runCatching { it.close() } }
        reposToClose.clear()
    }

    private class PagingFakeMessageDao : MessageDao {
        private val messages = LinkedHashMap<String, MessageEntity>()
        private val flow = MutableStateFlow<List<MessageEntity>>(emptyList())
        var pagedQueryCalls = 0
            private set

        fun seed(vararg items: MessageEntity) {
            items.forEach { messages[it.localId] = it }
            emitSorted()
        }

        private fun emitSorted() {
            flow.value = messages.values
                .filter { it.deletedAt == null }
                .sortedWith(compareByDescending<MessageEntity> { it.sentAt }.thenByDescending { it.localId })
        }

        override suspend fun insert(message: MessageEntity): Long {
            if (messages.containsKey(message.localId)) return -1L
            messages[message.localId] = message
            emitSorted()
            return 1L
        }

        override fun observeConversation(conversationId: String): Flow<List<MessageEntity>> =
            flow.map { list -> list.filter { it.conversationId == conversationId } }

        override fun observeConversationPaged(conversationId: String, limit: Int): Flow<List<MessageEntity>> {
            pagedQueryCalls++
            return flow.map { list ->
                list.filter { it.conversationId == conversationId }.take(limit)
            }
        }

        override suspend fun countNewerThan(conversationId: String, targetMessageId: String): Int = 0

        override suspend fun historyBefore(
            conversationId: String,
            cursorSentAt: Long,
            cursorLocalId: String,
            limit: Int,
        ): List<MessageEntity> = emptyList()

        override suspend fun historyAfter(
            conversationId: String,
            cursorSentAt: Long,
            cursorLocalId: String,
            limit: Int,
        ): List<MessageEntity> = emptyList()

        override suspend fun getByLocalId(localId: String): MessageEntity? = messages[localId]
        override suspend fun attachHubFileToBare(
            localId: String,
            senderId: String,
            groupId: String,
            transferId: String,
            name: String,
            mime: String,
            size: Long,
        ): Int = 0

        override suspend fun attachmentInMutedChat(transferId: String): Boolean = false
        override suspend fun existsAttachment(transferId: String): Boolean = false
        override suspend fun updateAttachmentPath(transferId: String, path: String): Int = 0
        override suspend fun updateGroupContext(
            transferId: String,
            groupId: String,
            messageId: String,
            senderId: String,
            senderName: String,
        ): Int = 0
        override suspend fun updateStatus(localId: String, status: String) {}
        override suspend fun updateStatusIfUnacknowledged(localId: String, status: String) {}
        override suspend fun markReadUpTo(conversationId: String, selfId: String, upToMessageId: String) {}
        override suspend fun newestLocalId(conversationId: String): String? =
            messages.values.filter { it.conversationId == conversationId }.maxByOrNull { it.sentAt }?.localId
        override fun observeUnreadCounts(selfId: String): Flow<List<ConversationUnread>> = flowOf(emptyList())
        override fun observeLatestPreviews(): Flow<List<ConversationPreview>> = flowOf(emptyList())
        override suspend fun markEdited(localId: String, editedAt: Long) {}
        override suspend fun markDeleted(localId: String, deletedAt: Long) {}
        override suspend fun clearReplyPreviews(localId: String) {}
        override suspend fun deleteByConversations(ids: List<String>) {}
        override suspend fun searchMessages(query: String, limit: Int): List<MessageEntity> = emptyList()
        override suspend fun searchConversationMessages(conversationId: String, query: String, limit: Int): List<MessageEntity> = emptyList()
    }

    private class FakeConversationDao : ConversationDao {
        val conversations = mutableMapOf<String, ConversationEntity>()
        private val flow = MutableStateFlow<List<ConversationEntity>>(emptyList())
        override suspend fun upsert(conversation: ConversationEntity) {
            conversations[conversation.id] = conversation
            flow.value = conversations.values.toList()
        }
        override fun observeAll(): Flow<List<ConversationEntity>> = flow
        override suspend fun get(id: String): ConversationEntity? = conversations[id]
        override suspend fun getByIds(ids: List<String>): List<ConversationEntity> = ids.mapNotNull { conversations[it] }
        override suspend fun setArchived(id: String, archived: Boolean) {}
        override suspend fun setPinned(id: String, pinned: Boolean) {}
        override suspend fun setMuted(id: String, muted: Boolean) {}
        override suspend fun setRadioPolicy(id: String, radioPolicy: String) {}
        override suspend fun updateLastReadCursor(id: String, cursor: String) {}
        override suspend fun clearLastReadCursor(id: String) {}
        override suspend fun deleteConversations(ids: List<String>) {}
        override suspend fun updateDirectTitle(id: String, title: String) {}
    }

    private class FakeOutboxDao : OutboxDao {
        override suspend fun enqueue(item: OutboxEntity): Long = 1L
        override suspend fun dueForDelivery(now: Long, limit: Int): List<OutboxEntity> = emptyList()
        override suspend fun unacknowledgedToPeer(peerId: String, senderId: String): List<String> = emptyList()
        override suspend fun makePendingDue(now: Long) {}
        override suspend fun makePendingDueForPeer(peerId: String, senderId: String, now: Long) {}
        override suspend fun incrementAttempts(localId: String) {}
        override suspend fun rescheduleAttempt(localId: String, nextAttemptAt: Long) {}
        override suspend fun delete(localId: String) {}
        override fun observeCount(): Flow<Int> = flowOf(0)
    }

    private class FakeReceiptDao : ReceiptDao {
        override suspend fun insert(receipt: ReceiptEntity): Long = 1L
        override fun observeForMessage(messageId: String): Flow<List<ReceiptEntity>> = flowOf(emptyList())
        override suspend fun countForMessage(messageId: String): Int = 0
    }

    private class FakeDraftDao : DraftDao {
        val draftFlow = MutableStateFlow<DraftEntity?>(null)
        override suspend fun upsert(draft: DraftEntity) {
            draftFlow.value = draft
        }
        override fun observePreviews() = draftFlow.map { listOfNotNull(it) }
        override fun observeDraft(conversationId: String): Flow<DraftEntity?> = draftFlow
        override suspend fun clear(conversationId: String) {
            draftFlow.value = null
        }
    }

    private class FakeRecentSearchDao : RecentSearchDao {
        override suspend fun upsert(search: RecentSearchEntity) {}
        override fun observeRecent(limit: Int): Flow<List<RecentSearchEntity>> = flowOf(emptyList())
        override suspend fun remove(query: String) {}
        override suspend fun clearAll() {}
    }

    private class FakeReactionDao : ReactionDao {
        val flow = MutableStateFlow<List<ReactionEntity>>(emptyList())
        override suspend fun upsert(reaction: ReactionEntity) {
            val updated = flow.value.filterNot {
                it.messageId == reaction.messageId && it.emoji == reaction.emoji
            } + reaction
            flow.value = updated
        }
        override fun observeForMessage(messageId: String): Flow<List<ReactionEntity>> = flowOf(emptyList())
        override fun observeForConversation(conversationId: String): Flow<List<ReactionEntity>> = flow
        override suspend fun get(messageId: String, emoji: String): ReactionEntity? = null
        override suspend fun remove(messageId: String, emoji: String) {}
    }

    private class FakeRadioOutboxPort : RadioOutboxPort {
        override val isGatewayEnabled: Boolean = true
        override val isConnected: Boolean = true
        override val connectionStatus: StateFlow<RadioGatewayConnectionStatus> =
            MutableStateFlow(RadioGatewayConnectionStatus.CONNECTED).asStateFlow()
        override fun isRadioReachable(recipientDeviceId: String): Boolean = true
        private val _inbound = MutableSharedFlow<RadioInboundMessage>(replay = 8)
        private val _receipts = MutableSharedFlow<RadioDeliveryReceipt>(replay = 8)
        override val inboundMessages: SharedFlow<RadioInboundMessage> = _inbound.asSharedFlow()
        override val deliveryReceipts: SharedFlow<RadioDeliveryReceipt> = _receipts.asSharedFlow()
        override suspend fun sendTextMessage(
            recipientDeviceId: String,
            messageId: String,
            text: String,
            sentAt: Long,
            emergency: Boolean,
        ): RadioSendResult = RadioSendResult.SentWaitingAck

        suspend fun emitDelivered(messageId: String, from: String) {
            _receipts.emit(RadioDeliveryReceipt(messageId = messageId, recipientDeviceId = from, deliveredAtMs = 2_000_000L))
        }
    }

    private class FixedTimeSource : FlashTimeSource {
        override fun nowMs(): Long = 10_000_000L
    }

    private suspend fun awaitState(
        repo: RealFlashChatRepository,
        predicate: (Int) -> Boolean,
    ) {
        withTimeout(3_000L) {
            while (!predicate(repo.conversationState.value.messages.size)) {
                delay(20L)
            }
        }
    }

    @Test
    fun `loadMoreHistory paginates beyond 100 rows, deduplicates in-flight, and stops at exhaustion`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val messageDao = PagingFakeMessageDao()
        val conversationDao = FakeConversationDao()
        val draftDao = FakeDraftDao()
        val reactionDao = FakeReactionDao()
        val peerId = "peer-1"
        conversationDao.upsert(
            ConversationEntity(
                id = peerId,
                title = "Alice",
                isGroup = false,
            ),
        )
        val entities = (0 until 230).map { i ->
            MessageEntity(
                localId = "msg-${i.toString().padStart(3, '0')}",
                conversationId = peerId,
                senderId = peerId,
                senderName = "Alice",
                text = "Message $i",
                sentAt = 1_000_000L + i * 1_000L,
                status = "DELIVERED",
            )
        }
        messageDao.seed(*entities.toTypedArray())

        val repo = RealFlashChatRepository(
            localDeviceId = "local-self",
            localDisplayName = "Me",
            messageDao = messageDao,
            conversationDao = conversationDao,
            outboxDao = FakeOutboxDao(),
            receiptDao = FakeReceiptDao(),
            draftDao = draftDao,
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = reactionDao,
            scope = backgroundScope,
            ioDispatcher = testDispatcher,
            timeSource = FixedTimeSource(),
        ).also { reposToClose.add(it) }

        repo.openConversation(peerId)
        awaitState(repo) { it == 100 }
        assertEquals("msg-130", repo.conversationState.value.messages.first().id)
        assertEquals("msg-229", repo.conversationState.value.messages.last().id)
        val queriesAfterInitial = messageDao.pagedQueryCalls

        // Load next 50 -> 150 rows; wrong chat & duplicate in-flight calls are ignored/deduplicated.
        repo.loadMoreHistory("wrong-chat", 50)
        repo.loadMoreHistory(peerId, 50)
        repo.loadMoreHistory(peerId, 50)
        awaitState(repo) { it == 150 }
        assertEquals("msg-080", repo.conversationState.value.messages.first().id)
        assertEquals(queriesAfterInitial + 1, messageDao.pagedQueryCalls)

        // Load next 50 -> 200 rows.
        repo.loadMoreHistory(peerId, 50)
        awaitState(repo) { it == 200 }
        assertEquals("msg-030", repo.conversationState.value.messages.first().id)

        // Load remaining 30 -> 230 rows (requestedLimit=250, observedCount=230 -> exhausted).
        repo.loadMoreHistory(peerId, 50)
        awaitState(repo) { it == 230 }
        assertEquals("msg-000", repo.conversationState.value.messages.first().id)
        val queriesAtExhaustion = messageDao.pagedQueryCalls

        // Further loadMoreHistory calls must be no-ops and never re-query Room.
        repo.loadMoreHistory(peerId, 50)
        repo.loadMoreHistory(peerId, 50)
        runCurrent()
        assertEquals(queriesAtExhaustion, messageDao.pagedQueryCalls)
        assertEquals(230, repo.conversationState.value.messages.size)
    }

    @Test
    fun `fast-moving draft, progress, reaction, and radio note updates preserve unchanged row object identity`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val messageDao = PagingFakeMessageDao()
        val conversationDao = FakeConversationDao()
        val draftDao = FakeDraftDao()
        val reactionDao = FakeReactionDao()
        val radioPort = FakeRadioOutboxPort()
        val radioBridge = RadioChatBridge(
            port = radioPort,
            scope = backgroundScope,
            onInboundMessage = { _, _, _, _, _ -> },
            onDeliveryReceipt = { _, _, _ -> },
            onMessageFailed = {},
        )
        val progressFlow = MutableStateFlow<Map<String, FlashAttachmentProgress>>(emptyMap())
        val peerId = "peer-1"
        conversationDao.upsert(
            ConversationEntity(
                id = peerId,
                title = "Alice",
                isGroup = false,
            ),
        )
        val entities = (0 until 105).map { i ->
            when (i) {
                100 -> MessageEntity(
                    localId = "msg-att-1",
                    conversationId = peerId,
                    senderId = peerId,
                    senderName = "Alice",
                    text = "",
                    sentAt = 1_000_000L + i * 1_000L,
                    status = "DELIVERED",
                    attachmentTransferId = "tx-1",
                    attachmentName = "report.pdf",
                    attachmentMime = "application/pdf",
                    attachmentSize = 1024L,
                )
                101 -> MessageEntity(
                    localId = "msg-att-2",
                    conversationId = peerId,
                    senderId = peerId,
                    senderName = "Alice",
                    text = "",
                    sentAt = 1_000_000L + i * 1_000L,
                    status = "DELIVERED",
                    attachmentTransferId = "tx-2",
                    attachmentName = "archive.zip",
                    attachmentMime = "application/zip",
                    attachmentSize = 2048L,
                )
                else -> MessageEntity(
                    localId = "msg-$i",
                    conversationId = peerId,
                    senderId = if (i == 103) "local-self" else peerId,
                    senderName = if (i == 103) "Me" else "Alice",
                    text = "Body $i",
                    sentAt = 1_000_000L + i * 1_000L,
                    status = "SENT",
                )
            }
        }
        messageDao.seed(*entities.toTypedArray())

        val repo = RealFlashChatRepository(
            localDeviceId = "local-self",
            localDisplayName = "Me",
            messageDao = messageDao,
            conversationDao = conversationDao,
            outboxDao = FakeOutboxDao(),
            receiptDao = FakeReceiptDao(),
            draftDao = draftDao,
            recentSearchDao = FakeRecentSearchDao(),
            reactionDao = reactionDao,
            attachmentProgress = progressFlow,
            radioBridge = radioBridge,
            scope = backgroundScope,
            ioDispatcher = testDispatcher,
            timeSource = FixedTimeSource(),
        ).also { reposToClose.add(it) }

        repo.openConversation(peerId)
        awaitState(repo) { it == 100 }
        val initialList = repo.conversationState.value.messages
        assertEquals(100, initialList.size)

        // 1. Draft update: exact same list and every row instance preserved.
        draftDao.draftFlow.value = DraftEntity(conversationId = peerId, text = "unsent draft", updatedAt = 123L)
        withTimeout(2_000L) {
            while (repo.conversationState.value.draftText != "unsent draft") delay(20L)
        }
        val afterDraft = repo.conversationState.value.messages
        assertSame(initialList, afterDraft)

        // 2. Attachment progress tick on tx-1: only msg-att-1 changes, all other 99 rows keep identity.
        progressFlow.value = mapOf(
            "tx-1" to FlashAttachmentProgress(
                progress = 0.5f,
                status = FlashFileTransferStatus.Transferring,
            ),
        )
        withTimeout(2_000L) {
            while (repo.conversationState.value.messages.first { it.id == "msg-att-1" }
                    .fileAttachments.firstOrNull()?.transferProgress != 0.5f
            ) {
                delay(20L)
            }
        }
        val afterProgress = repo.conversationState.value.messages
        for (i in afterProgress.indices) {
            if (afterProgress[i].id == "msg-att-1") {
                assertNotSame(afterDraft[i], afterProgress[i])
            } else {
                assertSame(afterDraft[i], afterProgress[i], "Row ${afterProgress[i].id} should preserve identity across progress tick")
            }
        }

        // Terminal transfer state preserves intact output while leaving other rows untouched.
        progressFlow.value = mapOf(
            "tx-1" to FlashAttachmentProgress(
                progress = 1f,
                status = FlashFileTransferStatus.Downloaded,
                localPath = "/tmp/report.pdf",
            ),
        )
        withTimeout(2_000L) {
            while (repo.conversationState.value.messages.first { it.id == "msg-att-1" }
                    .fileAttachments.firstOrNull()?.transferStatus != FlashFileTransferStatus.Downloaded
            ) {
                delay(20L)
            }
        }
        val afterTerminal = repo.conversationState.value.messages
        assertEquals("/tmp/report.pdf", afterTerminal.first { it.id == "msg-att-1" }.fileAttachments.single().localUri)
        for (i in afterTerminal.indices) {
            if (afterTerminal[i].id != "msg-att-1") {
                assertSame(afterProgress[i], afterTerminal[i])
            }
        }

        // 3. Reaction update on msg-102: only msg-102 changes, all other 99 rows keep identity.
        reactionDao.upsert(
            ReactionEntity(
                messageId = "msg-102",
                emoji = "👍",
                count = 2,
                selfReacted = true,
                reactorIdsJson = "[\"peer-1\",\"local-self\"]",
            ),
        )
        withTimeout(2_000L) {
            while (repo.conversationState.value.messages.first { it.id == "msg-102" }.reactions.isEmpty()) {
                delay(20L)
            }
        }
        val afterReaction = repo.conversationState.value.messages
        val reacted = afterReaction.first { it.id == "msg-102" }.reactions.single()
        assertEquals("👍", reacted.emoji)
        assertEquals(2, reacted.count)
        assertTrue(reacted.isSelfReacted)
        assertEquals(listOf("peer-1", "local-self"), reacted.reactorIds)
        for (i in afterReaction.indices) {
            if (afterReaction[i].id == "msg-102") {
                assertNotSame(afterTerminal[i], afterReaction[i])
            } else {
                assertSame(afterTerminal[i], afterReaction[i], "Row ${afterReaction[i].id} should preserve identity across reaction update")
            }
        }

        // 4. Radio note update on msg-103: only msg-103 changes, all other 99 rows keep identity.
        radioPort.emitDelivered(messageId = "msg-103", from = peerId)
        withTimeout(2_000L) {
            while (repo.conversationState.value.messages.first { it.id == "msg-103" }.radioNote == null) {
                delay(20L)
            }
        }
        val afterRadio = repo.conversationState.value.messages
        assertTrue(afterRadio.first { it.id == "msg-103" }.radioNote?.isDelivered == true)
        for (i in afterRadio.indices) {
            if (afterRadio[i].id == "msg-103") {
                assertNotSame(afterReaction[i], afterRadio[i])
            } else {
                assertSame(afterReaction[i], afterRadio[i], "Row ${afterRadio[i].id} should preserve identity across radio note update")
            }
        }
    }

    @Test
    fun `IncrementalConversationProjector never re-runs computeInitials or formatTime during overlay ticks`() {
        var initialsCalls = 0
        var timeCalls = 0
        val projector = IncrementalConversationProjector(
            localDeviceId = "self",
            computeInitials = {
                initialsCalls++
                it.take(2).uppercase()
            },
            formatTime = {
                timeCalls++
                "12:00"
            },
            mapStatus = { FlashMessageStatus.Sent },
            applyCallEvent = { msg, _ -> msg },
            resolveAttachmentProgress = { entity, map -> entity.attachmentTransferId?.let { map[it] } },
            applyAttachmentWithLive = { msg, _, live -> msg.copy(text = "progress ${live?.progress}") },
            decodeReactions = { emptyList() },
            memberNameOf = { null },
        )

        val entities = (1..120).reversed().map { i ->
            MessageEntity(
                localId = "m-$i",
                conversationId = "c1",
                senderId = "peer",
                senderName = "Alice",
                text = "msg $i",
                sentAt = 1_000_000L + i * 1_000L,
                status = "SENT",
                attachmentTransferId = if (i == 10) "tx-10" else null,
            )
        }
        val base = projector.projectBase(entitiesNewestFirst = entities, nowMs = 1_500_000L)
        assertEquals(120, initialsCalls)
        assertEquals(120, timeCalls)

        val first = projector.applyOverlays(base, emptyMap(), emptyList(), emptyList(), emptyMap())
        val second = projector.applyOverlays(
            base = base,
            progressByTransfer = mapOf("tx-10" to FlashAttachmentProgress(0.3f, FlashFileTransferStatus.Transferring)),
            reactionRows = emptyList(),
            deliveryCounts = emptyList(),
            radioNotes = emptyMap(),
        )
        // Zero stage-1 recomputations across overlay ticks, and unchanged rows preserve exact identity.
        assertEquals(120, initialsCalls)
        assertEquals(120, timeCalls)
        assertEquals(120, second.messages.size)
        for (i in second.messages.indices) {
            if (second.messages[i].id == "m-10") {
                assertNotSame(first.messages[i], second.messages[i])
            } else {
                assertSame(first.messages[i], second.messages[i])
            }
        }

        // Prepending 20 older rows reuses baseUi for the existing 119 unaffected rows (at most oldest boundary row).
        val expanded = entities + (0 downTo -19).map { i ->
            MessageEntity(
                localId = "m-$i",
                conversationId = "c1",
                senderId = "peer",
                senderName = "Alice",
                text = "old $i",
                sentAt = 1_000_000L + i * 1_000L,
                status = "SENT",
            )
        }
        val baseExpanded = projector.projectBase(entitiesNewestFirst = expanded, nowMs = 1_500_000L)
        // Only the 20 new older rows + 1 boundary row (m-1 groupPosition TOP->MIDDLE) re-run stage 1.
        assertTrue(initialsCalls <= 141, "Expected <=141 initialsCalls, got $initialsCalls")
        assertTrue(timeCalls <= 141, "Expected <=141 timeCalls, got $timeCalls")
        assertFalse(baseExpanded.baseMessages.isEmpty())
    }
}
