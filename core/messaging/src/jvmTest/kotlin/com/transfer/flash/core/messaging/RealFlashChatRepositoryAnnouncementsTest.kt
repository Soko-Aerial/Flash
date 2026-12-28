@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.enterprise.announcements.FakeHubAnnouncementsApi
import com.transfer.flash.core.enterprise.announcements.HubAnnouncementError
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.core.hubprotocol.rest.AnnouncementItemDto
import com.transfer.flash.core.messaging.model.HubAnnouncementDraft
import com.transfer.flash.core.messaging.model.HubPostingRights
import com.transfer.flash.core.persistence.db.FlashDatabase
import com.transfer.flash.core.persistence.db.openEncryptedFlashDatabase
import com.transfer.flash.core.persistence.db.runInWriteTransaction
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Plan A3 §10: Client repository integration tests for Announcements (ANN-U21..U26).
 * Covers Room persistence, feed synchronization, unread calculation, posting rights,
 * typed error mapping, search offline fallback, live relay WebSocket hint, and unenrol wipe.
 */
class RealFlashChatRepositoryAnnouncementsTest {

    private lateinit var tempDir: File
    private lateinit var dbFile: File
    private val encryptionKey = "test-encryption-key-announcements"
    private val databaseJobs = mutableMapOf<FlashDatabase, Job>()

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("flash-announcements-test").toFile()
        dbFile = File(tempDir, "flash.db")
    }

    @AfterTest
    fun tearDown() {
        runBlocking {
            databaseJobs.keys.toList().forEach { closeDatabase(it) }
        }
        tempDir.deleteRecursively()
    }

    private fun openDatabase(file: File): FlashDatabase =
        openEncryptedFlashDatabase(file, encryptionKey).also { databaseJobs[it] = SupervisorJob() }

    private fun repositoryScope(database: FlashDatabase): CoroutineScope =
        CoroutineScope(Dispatchers.IO + databaseJobs.getValue(database))

    private suspend fun closeDatabase(database: FlashDatabase) {
        // Wait for repository collectors before closing Room and removing its files.
        databaseJobs.getValue(database).cancelAndJoin()
        database.close()
        databaseJobs.remove(database)
    }

    private fun sampleCredentials(
        role: String = "org_admin",
        department: String? = null,
        validTo: Long = Long.MAX_VALUE,
    ): EnrollmentCredentials = EnrollmentCredentials(
        hubUrl = "https://hub.example.com",
        rootFingerprint = "FP_ROOT",
        rootPublicKey = "PK_ROOT",
        deviceCert = DeviceCert(
            deviceId = "dev-self",
            subjectPublicKey = "PK_SELF",
            role = role,
            department = department,
            validFrom = 0L,
            validTo = validTo,
            serial = 1L,
            issuerPublicKey = "PK_ROOT",
            issuerSignature = "sig",
        ),
        hubName = "Acme Corp",
    )

    private fun sampleItem(
        id: String,
        seq: Long,
        title: String = "Announcement $id",
        body: String = "Body of $id",
        scope: String = "org",
        departmentId: String? = null,
        authorRef: String = "dev-admin",
        pinned: Boolean = false,
        expiresAt: Long? = null,
        deleted: Boolean = false,
    ): AnnouncementItemDto = AnnouncementItemDto(
        id = id,
        scope = scope,
        departmentId = departmentId,
        title = title,
        body = body,
        authorRef = authorRef,
        authorName = "Alice Admin",
        authorRole = "org_admin",
        createdAt = 1000L * seq,
        updatedAt = 1000L * seq,
        edited = false,
        pinned = pinned,
        expiresAt = expiresAt,
        deleted = deleted,
        seq = seq,
    )

    @Test
    fun `ANN-U21 and ANN-U26 feed sync via refreshHubAnnouncements populates Room and updates state`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val trustStore = MemoryEnterpriseTrustStore(sampleCredentials())
        val announcementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>()

        api.items["ann-1"] = sampleItem("ann-1", seq = 1L, title = "Welcome")
        api.items["ann-2"] = sampleItem("ann-2", seq = 2L, title = "Quarterly Plan")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trustStore,
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = announcementEvents,
        )

        val result = repo.refreshHubAnnouncements()
        assertTrue(result is FlashResult.Success)

        val items = repo.hubAnnouncements.first()
        assertEquals(2, items.size)
        assertEquals("ann-2", items[0].id) // newer first
        assertEquals("ann-1", items[1].id)
        assertEquals(2, repo.hubUnreadAnnouncementCount.first())

        val state = db.hubAnnouncementDao().getState()
        assertNotNull(state)
        assertEquals(2L, state.seq)
        assertEquals("test-epoch", state.epoch)
    }

    @Test
    fun `ANN-U29 a relay reconnect fetches what was posted while the device was away`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val relay = com.transfer.flash.core.messaging.hub.FakeHubRelay()
        api.items["ann-1"] = sampleItem("ann-1", seq = 1L, title = "Posted while away")
        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(sampleCredentials()),
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubRelay = relay,
        )
        assertEquals(0, repo.hubAnnouncements.first().size, "nothing before the session is up")
        relay.connectedState.value = true
        var shown = 0
        repeat(100) {
            shown = repo.hubAnnouncements.first().size
            if (shown == 0) kotlinx.coroutines.delay(50)
        }
        assertEquals(1, shown, "the reconnect must pull the announcement without any hint or tap")
    }

    @Test
    fun `ANN-U22 markHubAnnouncementRead decrements unread count and marks item read`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val trustStore = MemoryEnterpriseTrustStore(sampleCredentials())

        api.items["ann-1"] = sampleItem("ann-1", seq = 1L, title = "Policy Update")
        api.items["ann-2"] = sampleItem("ann-2", seq = 2L, title = "Health Benefits")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trustStore,
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
        )

        repo.refreshHubAnnouncements()
        assertEquals(2, repo.hubUnreadAnnouncementCount.first())

        repo.markHubAnnouncementRead("ann-1")
        assertEquals(1, repo.hubUnreadAnnouncementCount.first())

        val list = repo.hubAnnouncements.first()
        val ann1 = list.first { it.id == "ann-1" }
        val ann2 = list.first { it.id == "ann-2" }
        assertTrue(ann1.isRead)
        assertFalse(ann2.isRead)
    }

    @Test
    fun `ANN-U21 feed tombstone deletes announcement from Room`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val trustStore = MemoryEnterpriseTrustStore(sampleCredentials())

        api.items["ann-1"] = sampleItem("ann-1", seq = 1L, title = "Temporary Notice")
        api.items["ann-2"] = sampleItem("ann-2", seq = 2L, title = "Permanent Notice")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trustStore,
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
        )

        repo.refreshHubAnnouncements()
        assertEquals(2, repo.hubAnnouncements.first().size)

        // Tombstone ann-1
        api.items["ann-1"] = sampleItem("ann-1", seq = 3L, deleted = true)
        repo.refreshHubAnnouncements()

        val list = repo.hubAnnouncements.first()
        assertEquals(1, list.size)
        assertEquals("ann-2", list.first().id)
    }

    @Test
    fun `ANN-U26 posting rights derivation for admin, head, employee, and unenrolled`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val trustStore = MemoryEnterpriseTrustStore()

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trustStore,
            hubAnnouncementDao = db.hubAnnouncementDao(),
        )

        // 1. Unenrolled
        assertEquals(HubPostingRights.None, repo.canPostHubAnnouncement.first())

        // 2. Org Admin
        trustStore.saveCredentials(sampleCredentials(role = "org_admin"))
        assertEquals(HubPostingRights.OrgWide(emptyList()), repo.canPostHubAnnouncement.first())

        // 3. Department Head
        trustStore.saveCredentials(sampleCredentials(role = "dept_admin", department = "Design"))
        assertEquals(HubPostingRights.Department(listOf("Design")), repo.canPostHubAnnouncement.first())

        // 4. Regular Employee
        trustStore.saveCredentials(sampleCredentials(role = "employee", department = "Design"))
        assertEquals(HubPostingRights.None, repo.canPostHubAnnouncement.first())

        // 5. Expired credentials
        trustStore.saveCredentials(sampleCredentials(role = "org_admin", validTo = 500L))
        assertEquals(HubPostingRights.None, repo.canPostHubAnnouncement.first())
    }

    @Test
    fun `ANN-U26 postHubAnnouncement enforces role gating and persists created item`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val trustStore = MemoryEnterpriseTrustStore(sampleCredentials(role = "dept_admin", department = "Sales"))

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trustStore,
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
        )

        // Head cannot post org-wide
        val postOrg = repo.postHubAnnouncement(
            HubAnnouncementDraft(
                scope = "org",
                title = "All Hands",
                body = "Mandatory meeting",
            ),
        )
        assertTrue(postOrg is FlashResult.Failure)
        val errOrg = HubAnnouncementError.fromFlashError((postOrg as FlashResult.Failure).error)
        assertEquals(HubAnnouncementError.NotAllowed, errOrg)

        // Head cannot post to another department
        val postOther = repo.postHubAnnouncement(
            HubAnnouncementDraft(
                scope = "department",
                departmentId = "Engineering",
                title = "Code Freeze",
                body = "No more commits",
            ),
        )
        assertTrue(postOther is FlashResult.Failure)
        val errOther = HubAnnouncementError.fromFlashError((postOther as FlashResult.Failure).error)
        assertEquals(HubAnnouncementError.NotAllowed, errOther)

        // Head CAN post to own department "Sales"
        val postSales = repo.postHubAnnouncement(
            HubAnnouncementDraft(
                scope = "department",
                departmentId = "Sales",
                title = "Sales Targets",
                body = "Q4 goal reached",
            ),
        )
        assertTrue(postSales is FlashResult.Success)
        val created = (postSales as FlashResult.Success).value
        assertEquals("Sales Targets", created.title)
        assertTrue(created.isRead) // author has already read own post

        // Verified persisted in local Room database
        val inDb = db.hubAnnouncementDao().getById(created.id)
        assertNotNull(inDb)
        assertEquals("Sales Targets", inDb.title)
        assertNotNull(inDb.readAtMs)
    }

    @Test
    fun `ANN-U26 editHubAnnouncement propagates changes and handles conflict error`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val trustStore = MemoryEnterpriseTrustStore(sampleCredentials(role = "org_admin"))

        api.items["ann-1"] = sampleItem("ann-1", seq = 1L, title = "Original Title")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trustStore,
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
        )

        repo.refreshHubAnnouncements()

        // Successful edit
        val editRes = repo.editHubAnnouncement(
            id = "ann-1",
            draft = HubAnnouncementDraft(scope = "org", title = "Revised Title", body = "Updated content"),
            expectedSeq = 1L,
        )
        assertTrue(editRes is FlashResult.Success)
        assertEquals("Revised Title", editRes.value.title)

        // Conflict edit (someone edited concurrently)
        api.simulateConflict = sampleItem("ann-1", seq = 3L, title = "Concurrent Revision")
        val conflictRes = repo.editHubAnnouncement(
            id = "ann-1",
            draft = HubAnnouncementDraft(scope = "org", title = "Stale Edit", body = "Stale content"),
            expectedSeq = 1L,
        )
        assertTrue(conflictRes is FlashResult.Failure)
        val conflictErr = HubAnnouncementError.fromFlashError((conflictRes as FlashResult.Failure).error)
        assertTrue(conflictErr is HubAnnouncementError.Conflict)
    }

    @Test
    fun `ANN-U26 delete and pin operations with pin limit error mapping`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val trustStore = MemoryEnterpriseTrustStore(sampleCredentials(role = "org_admin"))

        api.items["ann-1"] = sampleItem("ann-1", seq = 1L, title = "To Pin")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trustStore,
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
        )

        repo.refreshHubAnnouncements()

        // Successful pin
        val pinRes = repo.setHubAnnouncementPinned("ann-1", true)
        assertTrue(pinRes is FlashResult.Success)
        assertTrue(db.hubAnnouncementDao().getById("ann-1")!!.pinned)

        // Pin limit reached error
        api.simulatePinLimit = true
        val limitRes = repo.setHubAnnouncementPinned("ann-1", true)
        assertTrue(limitRes is FlashResult.Failure)
        val limitErr = HubAnnouncementError.fromFlashError((limitRes as FlashResult.Failure).error)
        assertEquals(HubAnnouncementError.PinLimit, limitErr)

        // Delete
        api.simulatePinLimit = false
        val delRes = repo.deleteHubAnnouncement("ann-1")
        assertTrue(delRes is FlashResult.Success)
        assertEquals(null, db.hubAnnouncementDao().getById("ann-1"))
    }

    @Test
    fun `ANN-U23 and ANN-U26 searchHubAnnouncements falls back to local Room search when offline`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val trustStore = MemoryEnterpriseTrustStore(sampleCredentials())

        api.items["ann-1"] = sampleItem("ann-1", seq = 1L, title = "Revenue Growth", body = "Profit up 15 percent")
        api.items["ann-2"] = sampleItem("ann-2", seq = 2L, title = "Security Update", body = "All passwords reset")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trustStore,
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
        )

        repo.refreshHubAnnouncements()

        // Online search
        val onlineSearch = repo.searchHubAnnouncements("revenue", online = true)
        assertTrue(onlineSearch is FlashResult.Success)
        assertEquals(1, onlineSearch.value.size)
        assertEquals("ann-1", onlineSearch.value.first().id)

        // Offline simulated on server -> falls back to local Room search
        api.simulateOffline = true
        val offlineFallback = repo.searchHubAnnouncements("security", online = true)
        assertTrue(offlineFallback is FlashResult.Success)
        assertEquals(1, offlineFallback.value.size)
        assertEquals("ann-2", offlineFallback.value.first().id)

        // Explicit offline search
        val explicitOffline = repo.searchHubAnnouncements("revenue", online = false)
        assertTrue(explicitOffline is FlashResult.Success)
        assertEquals(1, explicitOffline.value.size)
        assertEquals("ann-1", explicitOffline.value.first().id)
    }

    @Test
    fun `ANN-U25 and ANN-U26 credentials cleared wipes local announcements`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val trustStore = MemoryEnterpriseTrustStore(sampleCredentials())

        api.items["ann-1"] = sampleItem("ann-1", seq = 1L, title = "Corporate News")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = trustStore,
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
        )

        repo.refreshHubAnnouncements()
        assertEquals(1, repo.hubAnnouncements.first().size)

        // Unenrol (wipe credentials)
        trustStore.clearCredentials()

        // Wait for async collector on Dispatchers.IO to wipe Room tables
        val deadline = SystemTimeSource.nowMs() + 3000L
        while (repo.hubAnnouncements.first().isNotEmpty() && SystemTimeSource.nowMs() < deadline) {
            kotlinx.coroutines.delay(20)
        }

        val remaining = repo.hubAnnouncements.first()
        assertTrue(remaining.isEmpty(), "Stored announcements must be wiped when unenrolled")
        assertEquals(null, db.hubAnnouncementDao().getState(), "Sync state must be wiped when unenrolled")
    }

    @Test
    fun `ANN-U27 a feed longer than one page is read to the end and skips nothing`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        for (i in 1..250) api.items["ann-$i"] = sampleItem("ann-$i", seq = i.toLong())
        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(sampleCredentials()),
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>(),
        )
        assertTrue(repo.refreshHubAnnouncements() is FlashResult.Success)
        assertEquals(250, db.hubAnnouncementDao().observeAll().first().size)
        assertEquals(250L, db.hubAnnouncementDao().getState()?.seq)
    }

    @Test
    fun `ANN-U28 a department head issued as dept_admin may post to its own department only`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(
                sampleCredentials(role = com.transfer.flash.core.hubprotocol.certs.HubRoles.DEPT_ADMIN, department = "Design"),
            ),
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>(),
        )
        assertTrue(repo.canPostHubAnnouncement.first() is HubPostingRights.Department)
    }

    /** A directory whose `/directory/me` says what the hub's registry says now (E2/J-03). */
    private class MeDirectory(var me: com.transfer.flash.core.hubprotocol.rest.MeDto) : com.transfer.flash.core.enterprise.HubDirectoryApi {
        override suspend fun fetchVisibleGroups(hubUrl: String, deviceId: String, department: String?) =
            FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseDirectoryGroup>())
        override suspend fun fetchDepartmentMembers(hubUrl: String, departmentId: String) =
            FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseDirectoryMember>())
        override suspend fun fetchDepartments(hubUrl: String) =
            FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseDepartment>())
        override suspend fun requestJoin(hubUrl: String, groupId: String, message: String?) =
            FlashResult.Failure(FlashError.Unknown("unused"))
        override suspend fun fetchJoinRequests(hubUrl: String, groupId: String?) =
            FlashResult.Success(emptyList<com.transfer.flash.core.enterprise.EnterpriseJoinRequest>())
        override suspend fun decideJoinRequest(hubUrl: String, requestId: String, approve: Boolean, reason: String?) =
            FlashResult.Failure(FlashError.Unknown("unused"))
        override suspend fun fetchMe(hubUrl: String) = FlashResult.Success(me)
    }

    // E2/J-03 (review 2026-12-17): the hub authorises from its registry; the certificate lags until renewal.
    @Test
    fun `a department head moved on the hub posts to the new department, not the one in the certificate`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val directory = MeDirectory(
            com.transfer.flash.core.hubprotocol.rest.MeDto(
                deviceId = "dev-self",
                role = com.transfer.flash.core.hubprotocol.rest.HubDirectoryValues.ROLE_DEPT_ADMIN,
                departmentId = "Sales",
                adminOfDepartments = listOf("Sales"),
            ),
        )
        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(sampleCredentials(role = "dept_admin", department = "Design")),
            enterpriseDirectoryClient = directory,
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>(),
        )
        assertEquals(HubPostingRights.Department(listOf("Sales")), repo.canPostHubAnnouncement.first())

        val refused = repo.postHubAnnouncement(
            HubAnnouncementDraft(scope = "department", departmentId = "Design", title = "Old", body = "Old team"),
        )
        assertTrue(refused is FlashResult.Failure, "the old department is refused locally, as the hub would")

        // Demoted on the hub: the composer must not stay open until a 403.
        directory.me = directory.me.copy(role = com.transfer.flash.core.hubprotocol.rest.HubDirectoryValues.ROLE_MEMBER, adminOfDepartments = emptyList())
        repo.onHubSelf(repo.refreshHubSelf())
        assertEquals(HubPostingRights.None, repo.canPostHubAnnouncement.first())
        closeDatabase(db)
    }

    @Test
    fun `HR7 initial sync silently populates feed without firing notifications`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val notifications = mutableListOf<Triple<String, String, String?>>()

        api.items["a-old-1"] = sampleItem("a-old-1", 1L, title = "Old Company News", authorRef = "dev-other")
        api.items["a-old-2"] = sampleItem("a-old-2", 2L, title = "Historical Update", authorRef = "dev-other")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(sampleCredentials(department = "Engineering")),
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>(),
            onNewAnnouncementNotification = { id, title, dept ->
                notifications.add(Triple(id, title, dept))
            },
        )

        // First sync (state was empty)
        val result = repo.refreshHubAnnouncements()
        assertTrue(result is FlashResult.Success)

        // Both items exist in database
        assertEquals(2, db.hubAnnouncementDao().observeAll().first().size)
        // But zero notifications were emitted (no notification storm for historical backfill)
        assertEquals(0, notifications.size)
    }

    @Test
    fun `HR7 delta sync emits notification for eligible new announcements and enforces author and scope suppression`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val notifications = mutableListOf<Triple<String, String, String?>>()

        // Initial historical item
        api.items["a-1"] = sampleItem("a-1", 1L, title = "Initial News", authorRef = "dev-admin")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-self",
            localDisplayName = "Self",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(sampleCredentials(department = "Engineering")),
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>(),
            onNewAnnouncementNotification = { id, title, dept ->
                notifications.add(Triple(id, title, dept))
            },
        )

        try {
            // Initial sync
            repo.refreshHubAnnouncements()
            assertEquals(0, notifications.size)

            // 1. New eligible org-wide announcement from another device
            api.items["a-2"] = sampleItem("a-2", 2L, title = "Company All Hands", authorRef = "dev-admin", scope = "org")

            // 2. Author suppression: announcement authored by this device (dev-self)
            api.items["a-3"] = sampleItem("a-3", 3L, title = "My Own Announcement", authorRef = "dev-self", scope = "org")

            // 3. Scope suppression: department announcement for a foreign department (Finance != Engineering)
            api.items["a-4"] = sampleItem("a-4", 4L, title = "Finance Only", authorRef = "dev-admin", scope = "department", departmentId = "Finance")

            // 4. In-scope department announcement (Engineering)
            api.items["a-5"] = sampleItem("a-5", 5L, title = "Eng Team Meeting", authorRef = "dev-admin", scope = "department", departmentId = "Engineering")

            // Run delta sync
            val deltaResult = repo.refreshHubAnnouncements()
            assertTrue(deltaResult is FlashResult.Success)

            // Exactly 2 notifications: a-2 (org-wide) and a-5 (own department)
            assertEquals(2, notifications.size)
            assertEquals("a-2", notifications[0].first)
            assertEquals("Company All Hands", notifications[0].second)
            assertEquals("a-5", notifications[1].first)
            assertEquals("Eng Team Meeting", notifications[1].second)
            assertEquals("Engineering", notifications[1].third)

            // Duplicate suppression: replaying the delta feed does not duplicate notifications
            repo.refreshHubAnnouncements()
            assertEquals(2, notifications.size)
        } finally {
            closeDatabase(db)
        }
    }

    @Test
    fun `HR7 device without department never receives department-scoped announcement notifications`(): Unit = runBlocking {
        val db = openDatabase(dbFile)
        val api = FakeHubAnnouncementsApi()
        val notifications = mutableListOf<Triple<String, String, String?>>()

        api.items["a-0"] = sampleItem("a-0", 1L, title = "Baseline News", authorRef = "dev-admin")

        val repo = RealFlashChatRepository(
            localDeviceId = "dev-nodept",
            localDisplayName = "NoDept",
            scope = repositoryScope(db),
            messageDao = db.messageDao(),
            conversationDao = db.conversationDao(),
            outboxDao = db.outboxDao(),
            receiptDao = db.receiptDao(),
            draftDao = db.draftDao(),
            recentSearchDao = db.recentSearchDao(),
            reactionDao = db.reactionDao(),
            runInTransaction = { block -> db.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(sampleCredentials(department = null)),
            hubAnnouncementDao = db.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>(),
            onNewAnnouncementNotification = { id, title, dept ->
                notifications.add(Triple(id, title, dept))
            },
        )

        try {
            repo.refreshHubAnnouncements()
            assertEquals(0, notifications.size)

            api.items["a-dept"] = sampleItem("a-dept", 2L, title = "Finance Secret", authorRef = "dev-admin", scope = "department", departmentId = "Finance")
            api.items["a-org"] = sampleItem("a-org", 3L, title = "Org Update", authorRef = "dev-admin", scope = "org")

            repo.refreshHubAnnouncements()
            assertEquals(listOf("a-org"), notifications.map { it.first })
        } finally {
            closeDatabase(db)
        }
    }

    @Test
    fun `HR7 empty initial sync then restart notifies once on first new announcement while brand-new client stays quiet`(): Unit = runBlocking {
        val api = FakeHubAnnouncementsApi()

        // Step 1: First sync on empty hub persists seq=0 and currentEpoch without notifications
        val notificationsRun1 = mutableListOf<Triple<String, String, String?>>()
        val db1 = openDatabase(dbFile)
        val repo1 = RealFlashChatRepository(
            localDeviceId = "dev-reader",
            localDisplayName = "Reader",
            scope = repositoryScope(db1),
            messageDao = db1.messageDao(),
            conversationDao = db1.conversationDao(),
            outboxDao = db1.outboxDao(),
            receiptDao = db1.receiptDao(),
            draftDao = db1.draftDao(),
            recentSearchDao = db1.recentSearchDao(),
            reactionDao = db1.reactionDao(),
            runInTransaction = { block -> db1.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(sampleCredentials(department = "Finance")),
            hubAnnouncementDao = db1.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>(),
            onNewAnnouncementNotification = { id, title, dept -> notificationsRun1.add(Triple(id, title, dept)) },
        )
        try {
            repo1.refreshHubAnnouncements()
            assertTrue(notificationsRun1.isEmpty())
            val savedState = db1.hubAnnouncementDao().getState()
            assertNotNull(savedState)
            assertEquals(0L, savedState.seq)
            assertEquals(api.currentEpoch, savedState.epoch)
        } finally {
            closeDatabase(db1)
        }

        // Step 2: Another user publishes the first announcement; client restarts on same DB
        api.items["a-first"] = sampleItem("a-first", seq = 1L, title = "First Real Announcement", authorRef = "dev-admin", scope = "org")
        val notificationsRun2 = mutableListOf<Triple<String, String, String?>>()
        val db2 = openDatabase(dbFile)
        val repo2 = RealFlashChatRepository(
            localDeviceId = "dev-reader",
            localDisplayName = "Reader",
            scope = repositoryScope(db2),
            messageDao = db2.messageDao(),
            conversationDao = db2.conversationDao(),
            outboxDao = db2.outboxDao(),
            receiptDao = db2.receiptDao(),
            draftDao = db2.draftDao(),
            recentSearchDao = db2.recentSearchDao(),
            reactionDao = db2.reactionDao(),
            runInTransaction = { block -> db2.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(sampleCredentials(department = "Finance")),
            hubAnnouncementDao = db2.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>(),
            onNewAnnouncementNotification = { id, title, dept -> notificationsRun2.add(Triple(id, title, dept)) },
        )
        try {
            repo2.refreshHubAnnouncements()
            assertEquals(1, repo2.hubAnnouncements.first().size)
            assertEquals("First Real Announcement", repo2.hubAnnouncements.first().single().title)
            assertEquals(listOf(Triple("a-first", "First Real Announcement", null as String?)), notificationsRun2)

            // Refreshing again must not duplicate the notification
            repo2.refreshHubAnnouncements()
            assertEquals(1, notificationsRun2.size)
        } finally {
            closeDatabase(db2)
        }

        // Step 3: Newly enrolled client syncing existing posts still bootstraps quietly (0 notifications)
        val freshDbFile = File(tempDir, "fresh.db")
        val freshDb = openDatabase(freshDbFile)
        val freshNotifications = mutableListOf<Triple<String, String, String?>>()
        val freshRepo = RealFlashChatRepository(
            localDeviceId = "dev-new-joiner",
            localDisplayName = "New",
            scope = repositoryScope(freshDb),
            messageDao = freshDb.messageDao(),
            conversationDao = freshDb.conversationDao(),
            outboxDao = freshDb.outboxDao(),
            receiptDao = freshDb.receiptDao(),
            draftDao = freshDb.draftDao(),
            recentSearchDao = freshDb.recentSearchDao(),
            reactionDao = freshDb.reactionDao(),
            runInTransaction = { block -> freshDb.runInWriteTransaction(block) },
            enterpriseTrustStore = MemoryEnterpriseTrustStore(sampleCredentials(department = "Finance")),
            hubAnnouncementDao = freshDb.hubAnnouncementDao(),
            hubAnnouncementsApi = api,
            hubAnnouncementEvents = MutableSharedFlow<RelayFrame.AnnouncementEvent>(),
            onNewAnnouncementNotification = { id, title, dept -> freshNotifications.add(Triple(id, title, dept)) },
        )
        try {
            freshRepo.refreshHubAnnouncements()
            assertEquals(1, freshRepo.hubAnnouncements.first().size)
            assertTrue(freshNotifications.isEmpty(), "Brand-new client must bootstrap quietly")
        } finally {
            closeDatabase(freshDb)
        }
    }
}
