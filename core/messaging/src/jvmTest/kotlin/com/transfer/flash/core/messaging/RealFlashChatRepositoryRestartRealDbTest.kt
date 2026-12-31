@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.enterprise.OrgLease
import com.transfer.flash.core.enterprise.OrgPeer
import com.transfer.flash.core.enterprise.OrgPeerResolver
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.persistence.db.FlashDatabase
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import com.transfer.flash.core.persistence.db.entity.OrgDirectoryMemberEntity
import com.transfer.flash.core.persistence.db.entity.OrgSyncStateEntity
import com.transfer.flash.core.persistence.db.openEncryptedFlashDatabase
import com.transfer.flash.core.persistence.db.runInWriteTransaction
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Verifier Defect 11 / ORGT-U28:
 * Durable outbox persistence across app restart backed by a REAL SQLite database file on disk,
 * not an in-memory fake.
 */
class RealFlashChatRepositoryRestartRealDbTest {

    private val scopes = RepositoryScopes()

    private lateinit var tempDir: File
    private lateinit var dbFile: File
    private val encryptionKey = "test-encryption-key-real-db-u28"
    private val colleagueAlice = "colleague-alice-real-db"

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("flash-chat-real-db-u28").toFile()
        dbFile = File(tempDir, "flash.db")
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private class RealDbTestResolver(
        private val colleagueId: String,
    ) : OrgPeerResolver {
        private val _lease = MutableStateFlow<OrgLease>(OrgLease.Valid(untilMs = SystemTimeSource.nowMs() + 10_000_000L))
        override val lease: StateFlow<OrgLease> = _lease.asStateFlow()

        override fun resolve(deviceId: String): OrgPeer? =
            if (deviceId == colleagueId) OrgPeer(colleagueId, "Alice Colleague", "Engineering", "Developer", "FP_ALICE", true) else null

        override fun isKnownColleague(deviceId: String): Boolean = deviceId == colleagueId

        override fun displayName(deviceId: String): String? =
            if (deviceId == colleagueId) "Alice Colleague" else null

        override fun searchColleagueIds(query: String, limit: Int): Set<String> =
            if ("Alice".contains(query, ignoreCase = true)) setOf(colleagueId) else emptySet()

        override suspend fun refreshFromSnapshot() {}
        override suspend fun clear() {
            _lease.value = OrgLease.None
        }
    }

    @Test
    fun ORGT_U28_durableOutbox_survivesRestartWithRealDatabase() = runBlocking {
        // Step 1: Open real database on disk
        val db1 = openEncryptedFlashDatabase(dbFile, encryptionKey)
        val orgDao1 = db1.orgDirectoryDao()

        // Seed sync state and active colleague
        orgDao1.setSyncState(
            OrgSyncStateEntity(
                id = 1,
                orgRootFingerprint = "ROOT_FP_REAL_DB",
                directoryEpoch = "epoch-1",
                lastSyncedVersion = 100L,
                offlineGraceDays = 30,
                lastSyncSuccessMs = SystemTimeSource.nowMs(),
                lastSyncAttemptMs = SystemTimeSource.nowMs(),
            ),
        )
        orgDao1.upsertMembers(
            listOf(
                OrgDirectoryMemberEntity(
                    deviceId = colleagueAlice,
                    displayName = "Alice Colleague",
                    displayNameFolded = "alice colleague",
                    departmentId = "Engineering",
                    role = "Developer",
                    subjectPublicKeyFingerprint = "FP_ALICE",
                    statementBytes = byteArrayOf(1, 2, 3),
                    statementSerial = 10L,
                    statementIssuedAtMs = 1000L,
                    statementDelegationSerial = 1L,
                    lastSyncedAtMs = 1500L,
                ),
            ),
        )

        val resolver = RealDbTestResolver(colleagueAlice)

        // Step 2: Spin up repository session 1 while colleague is unreachable
        val repo1 = RealFlashChatRepository(
            localDeviceId = "self-device",
            localDisplayName = "Self",
            messageDao = db1.messageDao(),
            conversationDao = db1.conversationDao(),
            outboxDao = db1.outboxDao(),
            receiptDao = db1.receiptDao(),
            draftDao = db1.draftDao(),
            recentSearchDao = db1.recentSearchDao(),
            reactionDao = db1.reactionDao(),
            isTrustedPeer = { false },
            isOrgPeer = { it == colleagueAlice },
            orgPeerResolver = resolver,
            transportSink = { _, _ -> false }, // Transport sinks return false (unreachable)
            scope = scopes.open(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            runInTransaction = { block -> db1.runInWriteTransaction(block) },
        )

        repo1.openConversation(colleagueAlice)
        repo1.sendText("Persistent message for unreachable colleague")

        // Assert message and outbox row exist in the real database (wait for background launch)
        var outboxInDb1 = db1.outboxDao().dueForDelivery(Long.MAX_VALUE, 100)
        var waitCount = 0
        while (outboxInDb1.isEmpty() && waitCount < 100) {
            kotlinx.coroutines.delay(20)
            outboxInDb1 = db1.outboxDao().dueForDelivery(Long.MAX_VALUE, 100)
            waitCount++
        }
        assertEquals(1, outboxInDb1.size, "Outbox table in real DB must contain 1 queued row")
        val messageLocalId = outboxInDb1.first().localId

        val msgInDb1 = db1.messageDao().getByLocalId(messageLocalId)
        assertNotNull(msgInDb1, "Message must be saved to disk")
        assertTrue(msgInDb1.status == "PENDING" || msgInDb1.status == "SENT", "Message status must be pending or sent attempt: ${msgInDb1.status}")
        assertEquals("Persistent message for unreachable colleague", msgInDb1.text)


        // Step 3: Simulate process kill and restart: close repository and close database connection
        repo1.close()
        scopes.cancelAndJoin()
        db1.close()

        // Step 4: Re-open the database from the same file with the same encryption key
        val db2 = openEncryptedFlashDatabase(dbFile, encryptionKey)

        // Directly query disk: verify tables survived process restart
        val outboxInDb2 = db2.outboxDao().dueForDelivery(Long.MAX_VALUE, 100)
        assertEquals(1, outboxInDb2.size, "Outbox on disk must still contain queued row after restart")
        assertEquals(messageLocalId, outboxInDb2.first().localId)

        val msgInDb2 = db2.messageDao().getByLocalId(messageLocalId)
        assertNotNull(msgInDb2, "Message must persist on disk after restart")
        assertEquals("Persistent message for unreachable colleague", msgInDb2.text)

        // Step 5: Spin up repository session 2 with the re-opened database
        val repo2 = RealFlashChatRepository(
            localDeviceId = "self-device",
            localDisplayName = "Self",
            messageDao = db2.messageDao(),
            conversationDao = db2.conversationDao(),
            outboxDao = db2.outboxDao(),
            receiptDao = db2.receiptDao(),
            draftDao = db2.draftDao(),
            recentSearchDao = db2.recentSearchDao(),
            reactionDao = db2.reactionDao(),
            isTrustedPeer = { false },
            isOrgPeer = { it == colleagueAlice },
            orgPeerResolver = resolver,
            transportSink = { _, _ -> false },
            scope = scopes.open(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            runInTransaction = { block -> db2.runInWriteTransaction(block) },
        )

        repo2.openConversation(colleagueAlice)
        val loadedMessages = db2.messageDao().historyBefore(colleagueAlice, Long.MAX_VALUE, "", 50)
        assertEquals(1, loadedMessages.size, "Loaded messages from reopened DB must have 1 message")
        assertEquals(messageLocalId, loadedMessages.first().localId)

        // Step 6: Inbound delivery receipt arrives: verify outbox row is retired and message becomes DELIVERED
        repo2.onInboundWireFrame(
            MessageWireFrame.DeliveryReceipt(
                messageId = messageLocalId,
                conversationId = colleagueAlice,
                memberId = colleagueAlice,
                deliveredAt = SystemTimeSource.nowMs(),
            ),
            transportPeerId = colleagueAlice,
        )

        val updatedMsg = db2.messageDao().getByLocalId(messageLocalId)
        assertNotNull(updatedMsg)
        assertEquals("DELIVERED", updatedMsg.status, "Message status must be DELIVERED upon receipt")

        val outboxAfterDelivery = db2.outboxDao().dueForDelivery(Long.MAX_VALUE, 100)
        assertTrue(outboxAfterDelivery.isEmpty(), "Outbox on disk must be empty after receipt commits delivery")

        repo2.close()
        scopes.cancelAndJoin()
        db2.close()
    }

    @Test
    fun `direct text from a notification waits for the message and outbox transaction to commit`(): Unit = runBlocking {
        assertNotificationTextWaitsForCommit(isGroup = false)
    }

    @Test
    fun `group text from a notification waits for the message and outbox transaction to commit`(): Unit = runBlocking {
        assertNotificationTextWaitsForCommit(isGroup = true)
    }

    private suspend fun CoroutineScope.assertNotificationTextWaitsForCommit(isGroup: Boolean) {
        val db = openEncryptedFlashDatabase(dbFile, encryptionKey)
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val writesFinished = CompletableDeferred<Unit>()
        val allowCommit = CompletableDeferred<Unit>()
        val repo = notificationTestRepository(db, repoScope) { block ->
            db.runInWriteTransaction {
                block()
                writesFinished.complete(Unit)
                allowCommit.await()
            }
        }
        val conversationId = if (isGroup) "group-notification" else "peer"
        val text = "A reply sent from the notification"
        try {
            db.conversationDao().upsert(ConversationEntity(conversationId, "Conversation", isGroup))
            if (isGroup) seedNotificationGroupMembers(db, conversationId)

            val reply = async(start = CoroutineStart.UNDISPATCHED) {
                repo.sendTextToPersisted(conversationId, text)
            }
            withTimeout(10_000) { writesFinished.await() }
            assertFalse(reply.isCompleted, "The reply completed before the write transaction could commit")

            allowCommit.complete(Unit)
            assertTrue(withTimeout(10_000) { reply.await() })
            val queued = db.outboxDao().dueForDelivery(Long.MAX_VALUE, 10).single()
            val message = assertNotNull(db.messageDao().getByLocalId(queued.localId))
            assertEquals(text, message.text)
            assertEquals(conversationId, message.conversationId)
            if (isGroup) {
                val delivery = db.groupDeliveryDao().pendingForMessage(message.localId).single()
                assertEquals("peer", delivery.memberId)
            }
        } finally {
            allowCommit.complete(Unit)
            repo.close()
            repoScope.coroutineContext[Job]?.join()
            db.close()
        }
    }

    @Test
    fun `deleting conversations notifies the host and prevents a stale notification reply`(): Unit = runBlocking {
        val db = openEncryptedFlashDatabase(dbFile, encryptionKey)
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = notificationTestRepository(db, repoScope)
        val removed = Channel<Set<String>>(Channel.UNLIMITED)
        repo.onConversationsRemoved = { removed.trySend(it) }
        try {
            val ids = setOf("first-peer", "second-peer")
            ids.forEach { db.conversationDao().upsert(ConversationEntity(it, "Peer", isGroup = false)) }
            repo.deleteConversations(ids)

            assertEquals(ids, withTimeout(5_000) { removed.receive() })
            ids.forEach { assertNull(db.conversationDao().get(it)) }
            assertFalse(repo.sendTextToPersisted(ids.first(), "Reply to a deleted conversation"))
            assertNull(db.conversationDao().get(ids.first()))
            assertTrue(db.outboxDao().dueForDelivery(Long.MAX_VALUE, 10).isEmpty())
        } finally {
            repo.close()
            repoScope.coroutineContext[Job]?.join()
            db.close()
        }
    }

    @Test
    fun `leaving a group notifies the host only after a successful leave`(): Unit = runBlocking {
        val db = openEncryptedFlashDatabase(dbFile, encryptionKey)
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = notificationTestRepository(db, repoScope)
        val removed = mutableListOf<Set<String>>()
        repo.onConversationsRemoved = { removed.add(it) }
        try {
            assertTrue(repo.leaveGroup("missing-group").isFailure)
            assertTrue(removed.isEmpty())

            val groupId = "group-notification"
            db.conversationDao().upsert(ConversationEntity(groupId, "Group", isGroup = true))
            seedNotificationGroupMembers(db, groupId)
            assertTrue(repo.leaveGroup(groupId).isSuccess)
            assertEquals(listOf(setOf(groupId)), removed)
            assertFalse(assertNotNull(db.groupMemberDao().member(groupId, "self-device")).isActive)
            assertFalse(repo.sendTextToPersisted(groupId, "Reply after leaving the group"))
            assertTrue(db.outboxDao().dueForDelivery(Long.MAX_VALUE, 10).isEmpty())
        } finally {
            repo.close()
            repoScope.coroutineContext[Job]?.join()
            db.close()
        }
    }

    @Test
    fun `a notification reply retried with the same client id is stored once`(): Unit = runBlocking {
        val db = openEncryptedFlashDatabase(dbFile, encryptionKey)
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = notificationTestRepository(db, repoScope)
        try {
            db.conversationDao().upsert(ConversationEntity("peer", "Peer", isGroup = false))
            val clientId = "9f4c1d1e-0000-4000-8000-000000000001"

            assertTrue(repo.sendTextToPersisted("peer", "Only once", clientId))
            assertTrue(repo.sendTextToPersisted("peer", "Only once", clientId))

            val stored = db.messageDao().historyBefore("peer", Long.MAX_VALUE, "\uFFFF", 10)
            assertEquals(listOf(clientId), stored.map { it.localId })
            assertEquals(listOf(clientId), db.outboxDao().dueForDelivery(Long.MAX_VALUE, 10).map { it.localId })
            // The id of another conversation's message is not "already sent" here.
            db.conversationDao().upsert(ConversationEntity("other", "Other", isGroup = false))
            assertFalse(repo.sendTextToPersisted("other", "Only once", clientId))
        } finally {
            repo.close()
            repoScope.coroutineContext[Job]?.join()
            db.close()
        }
    }

    @Test
    fun `replying from a notification marks the chat read and tells the author`(): Unit = runBlocking {
        val db = openEncryptedFlashDatabase(dbFile, encryptionKey)
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val receipts = Channel<MessageWireFrame.ReadReceipt>(Channel.UNLIMITED)
        val repo = notificationTestRepository(db, repoScope, sink = MessageTransportSink { _, frame ->
            if (frame is MessageWireFrame.ReadReceipt) receipts.trySend(frame)
            true
        })
        try {
            db.conversationDao().upsert(ConversationEntity("peer", "Peer", isGroup = false))
            db.messageDao().insert(
                MessageEntity(
                    localId = "inbound-1",
                    conversationId = "peer",
                    senderId = "peer",
                    senderName = "Peer",
                    text = "Question",
                    sentAt = 1_000L,
                    status = "DELIVERED",
                ),
            )
            assertTrue(repo.sendTextToPersisted("peer", "Answer", "9f4c1d1e-0000-4000-8000-000000000002"))

            repo.markConversationReadFromNotification("peer")

            val receipt = withTimeout(5_000) { receipts.receive() }
            assertEquals("inbound-1", receipt.upToMessageId)
            assertEquals("self-device", receipt.memberId)
            assertEquals(
                "9f4c1d1e-0000-4000-8000-000000000002",
                assertNotNull(db.conversationDao().get("peer")).lastReadCursor,
            )
        } finally {
            repo.close()
            repoScope.coroutineContext[Job]?.join()
            db.close()
        }
    }

    private suspend fun seedNotificationGroupMembers(db: FlashDatabase, groupId: String) {
        for (id in listOf("self-device", "peer")) {
            db.groupMemberDao().upsert(GroupMemberEntity(groupId, id, id, joinedAt = 1, membershipVersion = 1, operationId = id))
        }
    }

    private fun notificationTestRepository(
        db: FlashDatabase,
        scope: CoroutineScope,
        sink: MessageTransportSink? = null,
        transaction: suspend (block: suspend () -> Unit) -> Unit = { db.runInWriteTransaction(it) },
    ): RealFlashChatRepository = RealFlashChatRepository(
        localDeviceId = "self-device",
        localDisplayName = "Self",
        messageDao = db.messageDao(),
        conversationDao = db.conversationDao(),
        outboxDao = db.outboxDao(),
        receiptDao = db.receiptDao(),
        draftDao = db.draftDao(),
        recentSearchDao = db.recentSearchDao(),
        reactionDao = db.reactionDao(),
        groupMemberDao = db.groupMemberDao(),
        groupDeliveryDao = db.groupDeliveryDao(),
        isTrustedPeer = { true },
        scope = scope,
        runInTransaction = transaction,
        transportSink = sink,
    )
}
