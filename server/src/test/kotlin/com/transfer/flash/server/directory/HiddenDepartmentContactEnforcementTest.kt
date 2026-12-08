@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.server.directory

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.relay.AckStatus
import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.core.hubprotocol.relay.RelayFrameCodec
import com.transfer.flash.core.hubprotocol.rest.CreateFileRequestDto
import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.MemberDto
import com.transfer.flash.core.hubprotocol.rest.PersonDto
import com.transfer.flash.server.announcements.AnnouncementBroadcaster
import com.transfer.flash.server.announcements.AnnouncementStore
import com.transfer.flash.server.announcements.announcementRoutes
import com.transfer.flash.server.auth.BearerPrincipalResolver
import com.transfer.flash.server.auth.BearerTokenStore
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.files.FileOutcome
import com.transfer.flash.server.files.FileStore
import com.transfer.flash.server.files.fileRoutes
import com.transfer.flash.server.mailbox.DeviceRegistry
import com.transfer.flash.server.mailbox.EnqueueResult
import com.transfer.flash.server.mailbox.MailboxLimits
import com.transfer.flash.server.mailbox.MailboxMessage
import com.transfer.flash.server.mailbox.MailboxQueue
import com.transfer.flash.server.relay.RelayConnectionPool
import com.transfer.flash.server.relay.RelayFrameRouter
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.testsupport.fakeSession
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.transfer.flash.server.testing.PostgresTestDatabase

/**
 * Phase 4A enforcement tests (A4A.3..A4A.5 and edge cases):
 * - `lookupPerson` (`GET /api/v1/directory/people/{deviceId}`) refusal/allowed + visibility toggles + move out
 * - sealing-key lookup refusal + hub-linked group exception (Q2b / ERROR-1096) without department/profile leak
 * - `RelayFrameRouter` 1:1 chat, call signalling, hub-file ticket refusals (`ERR_UNKNOWN_RECIPIENT` / `ERR_NOT_FOUND`)
 * - cached sealing key blocked by router after toggle off; active call continues
 * - mailbox deposit refusal + pre-existing mailbox items remain deliverable
 * - 1:1 hub-file upload/download refusal vs group file exemption
 * - hub-linked group traffic and announcements unaffected
 */
class HiddenDepartmentContactEnforcementTest {

    private val dbs = mutableListOf<ServerDatabase>()
    private val tempDirs = mutableListOf<File>()

    @After
    fun tearDown() {
        dbs.forEach { runCatching { it.close() } }
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
    }

    private fun newDb(): ServerDatabase = PostgresTestDatabase.fresh(poolSize = 1).also { dbs += it }

    private fun newDir(): File = Files.createTempDirectory("flash-phase4a-files").toFile().also { tempDirs += it }

    private fun setupDirectory(db: ServerDatabase): OrganizationDirectory {
        val dir = OrganizationDirectory.open(db)
        dir.createDepartment("dept-a", "Alpha", emptyList(), hidden = false, externalContact = false, DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), hidden = true, externalContact = false, DirectoryActor.CONSOLE)
        dir.addDepartmentMember("dept-a", "alice", "Alice", MemberRole.MEMBER, "SPKI-ALICE")
        dir.addDepartmentMember("dept-b", "bob", "Bob", MemberRole.MEMBER, "SPKI-BOB")
        dir.addDepartmentMember("dept-b", "bob-2", "Bob Two", MemberRole.MEMBER, "SPKI-BOB-2")
        return dir
    }

    @Test
    fun lookupPersonMatchesNotFoundWhenClosedAndResolvesWhenOpenOrMovedOrVisible() = testApplication {
        val db = newDb()
        val dir = setupDirectory(db)
        val tokens = BearerTokenStore()
        val aliceTok = tokens.issue(HubPrincipal("alice", DeviceCert.ROLE_MEMBER, "dept-a", 1L)).first
        val bobTok = tokens.issue(HubPrincipal("bob", DeviceCert.ROLE_MEMBER, "dept-b", 2L)).first
        val bob2Tok = tokens.issue(HubPrincipal("bob-2", DeviceCert.ROLE_MEMBER, "dept-b", 3L)).first

        routing {
            directoryRoutes(
                directory = dir,
                principalResolver = BearerPrincipalResolver(tokens),
                isOnline = { it == "bob" },
                limits = HubRateLimits.unlimited(),
            )
        }

        // Closed: identical 404 ERR_NOT_FOUND to missing device in both directions
        val missing = client.get("/api/v1/directory/people/no-such-device") { header("Authorization", "Bearer $aliceTok") }
        val closedToHidden = client.get("/api/v1/directory/people/bob") { header("Authorization", "Bearer $aliceTok") }
        val closedFromHidden = client.get("/api/v1/directory/people/alice") { header("Authorization", "Bearer $bobTok") }
        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertEquals(HttpStatusCode.NotFound, closedToHidden.status)
        assertEquals(HttpStatusCode.NotFound, closedFromHidden.status)
        assertEquals(
            HubRestCodec.decode<ErrorBody>(missing.bodyAsText()).code,
            HubRestCodec.decode<ErrorBody>(closedToHidden.bodyAsText()).code,
        )
        assertEquals(
            HubRestCodec.decode<ErrorBody>(missing.bodyAsText()).message,
            HubRestCodec.decode<ErrorBody>(closedToHidden.bodyAsText()).message,
        )

        // Same hidden department is always allowed
        val sameHidden = client.get("/api/v1/directory/people/bob") { header("Authorization", "Bearer $bob2Tok") }
        assertEquals(HttpStatusCode.OK, sameHidden.status)
        assertEquals("dept-b", HubRestCodec.decode<PersonDto>(sameHidden.bodyAsText()).departmentId)

        // Open switch -> resolves with blanked hidden department & presence for outsiders
        dir.setDepartmentExternalContact("dept-b", true, DirectoryActor.CONSOLE)
        val opened = client.get("/api/v1/directory/people/bob") { header("Authorization", "Bearer $aliceTok") }
        assertEquals(HttpStatusCode.OK, opened.status)
        val dto = HubRestCodec.decode<PersonDto>(opened.bodyAsText())
        assertEquals("bob", dto.deviceId)
        assertEquals("", dto.departmentId)
        assertEquals("", dto.departmentName)
        assertNull(dto.online)

        // Close switch, then make dept visible -> opens; re-hide -> stored switch (false) closes again
        dir.setDepartmentExternalContact("dept-b", false, DirectoryActor.CONSOLE)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/directory/people/bob") { header("Authorization", "Bearer $aliceTok") }.status)
        dir.setDepartmentHidden("dept-b", false, DirectoryActor.CONSOLE)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/directory/people/bob") { header("Authorization", "Bearer $aliceTok") }.status)
        dir.setDepartmentHidden("dept-b", true, DirectoryActor.CONSOLE)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/directory/people/bob") { header("Authorization", "Bearer $aliceTok") }.status)

        // Device moves out of hidden dept -> immediately reachable
        dir.registerMember(dir.getDepartmentMember("bob")!!.copy(departmentId = "dept-a"))
        val moved = client.get("/api/v1/directory/people/bob") { header("Authorization", "Bearer $aliceTok") }
        assertEquals(HttpStatusCode.OK, moved.status)
        assertEquals("dept-a", HubRestCodec.decode<PersonDto>(moved.bodyAsText()).departmentId)
    }

    @Test
    fun sealingKeyLookupRefusesOutsidersExceptSharedHubGroupWithoutLeakingDepartment() = testApplication {
        val db = newDb()
        val dir = setupDirectory(db)
        dir.addDepartmentMember("dept-b", "bob-nogroup", "Bob NoGroup", MemberRole.MEMBER, "SPKI-NOGROUP")
        dir.createGroup("grp-shared", "Shared", "dept-a", GroupVisibility.LISTED, JoinMode.ADMIN_ONLY, emptyList(), DirectoryActor.CONSOLE)
        dir.addMemberToGroup("grp-shared", "alice", DirectoryActor.CONSOLE)
        dir.addMemberToGroup("grp-shared", "bob", DirectoryActor.CONSOLE)

        val tokens = BearerTokenStore()
        val aliceTok = tokens.issue(HubPrincipal("alice", DeviceCert.ROLE_MEMBER, "dept-a", 1L)).first
        val sealing = SealingKeyLookup { ids ->
            ids.associateWith { id -> PublishedSealingKey("SEAL-$id", "SIG-$id") }
        }

        routing {
            directoryRoutes(
                directory = dir,
                principalResolver = BearerPrincipalResolver(tokens),
                isOnline = { true },
                sealingKeys = sealing,
                limits = HubRateLimits.unlimited(),
            )
        }

        // Non-group hidden member: exact 404 Not Found
        val refused = client.get("/api/v1/directory/members?deviceId=bob-nogroup") { header("Authorization", "Bearer $aliceTok") }
        val missing = client.get("/api/v1/directory/members?deviceId=missing-dev") { header("Authorization", "Bearer $aliceTok") }
        assertEquals(HttpStatusCode.NotFound, refused.status)
        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertEquals(refused.bodyAsText().replace(Regex("\"correlationId\":\"[^\"]*\""), ""), missing.bodyAsText().replace(Regex("\"correlationId\":\"[^\"]*\""), ""))

        // Shared hub group member via ?deviceId=bob: returns ONLY key + identity binding, never department or profile fields
        val groupMemberById = client.get("/api/v1/directory/members?deviceId=bob") { header("Authorization", "Bearer $aliceTok") }
        assertEquals(HttpStatusCode.OK, groupMemberById.status)
        val single = HubRestCodec.decodeList<MemberDto>(groupMemberById.bodyAsText()).single()
        assertEquals("bob", single.deviceId)
        assertEquals("SPKI-BOB", single.subjectPublicKey)
        assertEquals("SEAL-bob", single.sealingPublicKey)
        assertEquals("SIG-bob", single.sealingSignature)
        assertEquals("", single.departmentId)
        assertEquals("", single.displayName)
        assertFalse(single.online)

        // Shared hub group via ?groupId=grp-shared: same redaction for bob, full info for alice
        val groupRoster = client.get("/api/v1/directory/members?groupId=grp-shared") { header("Authorization", "Bearer $aliceTok") }
        assertEquals(HttpStatusCode.OK, groupRoster.status)
        val roster = HubRestCodec.decodeList<MemberDto>(groupRoster.bodyAsText()).associateBy { it.deviceId }
        val bobRow = roster.getValue("bob")
        assertEquals("SPKI-BOB", bobRow.subjectPublicKey)
        assertEquals("SEAL-bob", bobRow.sealingPublicKey)
        assertEquals("SIG-bob", bobRow.sealingSignature)
        assertEquals("", bobRow.departmentId)
        assertEquals("", bobRow.displayName)
        assertFalse(bobRow.online)
    }

    @Test
    fun relayRouterRefuses1to1ChatFileTicketsAndCallInvitesWhileLettingActiveCallAndGroupsContinue() = runBlocking {
        val db = newDb()
        val dir = setupDirectory(db)
        dir.createGroup("grp-shared", "Shared", "dept-a", GroupVisibility.LISTED, JoinMode.ADMIN_ONLY, emptyList(), DirectoryActor.CONSOLE)
        dir.addMemberToGroup("grp-shared", "alice", DirectoryActor.CONSOLE)
        dir.addMemberToGroup("grp-shared", "bob", DirectoryActor.CONSOLE)

        var nowMs = 1_700_000_000_000L
        val mailbox = MailboxQueue(
            db,
            MailboxLimits(),
            clock = { nowMs },
            registry = DeviceRegistry.AcceptAll,
            mayContact = dir.contactPolicy::mayContact,
        )
        val router = RelayFrameRouter(
            connectionPool = RelayConnectionPool(),
            mailboxQueue = mailbox,
            directory = dir,
            clock = { nowMs },
        )
        val (alice, aliceWs) = fakeSession("alice", Channel.UNLIMITED, 64).also { it.first.draining = false; router.register(it.first) }
        val (bob, bobWs) = fakeSession("bob", Channel.UNLIMITED, 64).also { it.first.draining = false; router.register(it.first) }

        // 1. 1:1 chat (even with a cached SEALED_V1 payload) -> REJECTED with ERR_UNKNOWN_RECIPIENT
        router.processFrame(
            alice,
            RelayFrameCodec.encode(RelayFrame.Send(to = "bob", id = "m-chat-1", type = "SEALED_V1", sentAt = nowMs, payload = "SEALED_V1.x.y.z.s")),
        )
        val chatAck = aliceWs.nextOf<RelayFrame.Ack>()
        assertEquals(AckStatus.REJECTED, chatAck.status)
        assertEquals(HubErrorCodes.ERR_UNKNOWN_RECIPIENT, chatAck.reason)
        assertTrue(bobWs.drainNow().isEmpty())
        assertEquals(0, mailbox.pendingCount("bob"))

        // 2. 1:1 hub-file ticket -> REJECTED with ERR_UNKNOWN_RECIPIENT
        router.processFrame(
            alice,
            RelayFrameCodec.encode(RelayFrame.Send(to = "bob", id = "m-file-1", type = "HUB_FILE", sentAt = nowMs, payload = "SEALED_V1.fileticket")),
        )
        val fileAck = aliceWs.nextOf<RelayFrame.Ack>()
        assertEquals(AckStatus.REJECTED, fileAck.status)
        assertEquals(HubErrorCodes.ERR_UNKNOWN_RECIPIENT, fileAck.reason)
        assertTrue(bobWs.drainNow().isEmpty())

        // 3. Call signalling invite while closed -> ERR_NOT_FOUND
        router.processFrame(
            alice,
            RelayFrameCodec.encode(
                RelayFrame.CallSignal(
                    to = "bob",
                    callId = "call-blocked",
                    signalId = "sig-blocked",
                    seq = 1L,
                    issuedAt = nowMs,
                    ttlMs = 15_000L,
                    payload = "FLASH_CALL action=invite callId=call-blocked from=alice name=Alice video=false",
                ),
            ),
        )
        val callErr = aliceWs.nextOf<RelayFrame.Error>()
        assertEquals(HubErrorCodes.ERR_NOT_FOUND, callErr.code)
        assertTrue(bobWs.drainNow().isEmpty())

        // 4. Hub-linked group traffic (Q2b) still works even while dept-b is closed!
        val sealedGroupPayload = com.transfer.flash.server.relay.testGroupEnvelope("grp-shared", "alice")
        router.processFrame(
            alice,
            RelayFrameCodec.encode(
                RelayFrame.Send(
                    to = "",
                    id = "m-grp-1",
                    type = HubContract.GROUP_SEALED_ENVELOPE_TYPE,
                    sentAt = nowMs,
                    payload = sealedGroupPayload,
                    group = "grp-shared",
                ),
            ),
        )
        val grpAck = aliceWs.nextOf<RelayFrame.Ack>()
        assertEquals(AckStatus.DELIVERED, grpAck.status)
        val grpDelivered = bobWs.nextOf<RelayFrame.Deliver>()
        assertEquals("grp-shared", grpDelivered.group)

        // 5. Open externalContact -> 1:1 call starts -> switch turns OFF -> active call continues, new invite fails!
        dir.setDepartmentExternalContact("dept-b", true, DirectoryActor.CONSOLE)
        aliceWs.drainNow()
        bobWs.drainNow()

        router.processFrame(
            alice,
            RelayFrameCodec.encode(
                RelayFrame.CallSignal(
                    to = "bob",
                    callId = "call-live",
                    signalId = "sig-inv",
                    seq = 1L,
                    issuedAt = nowMs,
                    ttlMs = 15_000L,
                    payload = "FLASH_CALL action=invite callId=call-live from=alice name=Alice video=false",
                ),
            ),
        )
        assertEquals("call-live", bobWs.nextOf<RelayFrame.CallSignal>().callId)

        // Switch turns OFF mid-call
        dir.setDepartmentExternalContact("dept-b", false, DirectoryActor.CONSOLE)

        // Active call answer/ice/hangup still go through
        router.processFrame(
            bob,
            RelayFrameCodec.encode(
                RelayFrame.CallSignal(
                    to = "alice",
                    callId = "call-live",
                    signalId = "sig-ans",
                    seq = 2L,
                    issuedAt = nowMs,
                    ttlMs = 15_000L,
                    payload = "FLASH_CALL action=answer callId=call-live from=bob",
                ),
            ),
        )
        assertEquals("call-live", aliceWs.nextOf<RelayFrame.CallSignal>().callId)

        router.processFrame(
            alice,
            RelayFrameCodec.encode(
                RelayFrame.CallSignal(
                    to = "bob",
                    callId = "call-live",
                    signalId = "sig-bye",
                    seq = 3L,
                    issuedAt = nowMs,
                    ttlMs = 15_000L,
                    payload = "FLASH_CALL action=hangup callId=call-live from=alice",
                ),
            ),
        )
        assertEquals("call-live", bobWs.nextOf<RelayFrame.CallSignal>().callId)

        // A new call invite after hangup is refused
        router.processFrame(
            alice,
            RelayFrameCodec.encode(
                RelayFrame.CallSignal(
                    to = "bob",
                    callId = "call-after",
                    signalId = "sig-after",
                    seq = 4L,
                    issuedAt = nowMs,
                    ttlMs = 15_000L,
                    payload = "FLASH_CALL action=invite callId=call-after from=alice name=Alice video=false",
                ),
            ),
        )
        assertEquals(HubErrorCodes.ERR_NOT_FOUND, aliceWs.nextOf<RelayFrame.Error>().code)
    }

    @Test
    fun mailboxDepositRefusedWhenClosedButPreviouslyDepositedMessagesRemainDeliverable() = runBlocking {
        val db = newDb()
        val dir = setupDirectory(db)
        dir.createGroup("grp-shared", "Shared", "dept-a", GroupVisibility.LISTED, JoinMode.ADMIN_ONLY, emptyList(), DirectoryActor.CONSOLE)
        dir.addMemberToGroup("grp-shared", "alice", DirectoryActor.CONSOLE)
        dir.addMemberToGroup("grp-shared", "bob", DirectoryActor.CONSOLE)

        val nowMs = 1_700_000_000_000L
        val mailbox = MailboxQueue(
            db,
            MailboxLimits(),
            clock = { nowMs },
            registry = DeviceRegistry.AcceptAll,
            mayContact = dir.contactPolicy::mayContact,
        )

        // Closed -> 1:1 deposit refused with UnknownRecipient; group deposit still allowed
        val refused = mailbox.enqueue(MailboxMessage("alice", "bob", "m-closed", "SEALED_V1", "cipher", nowMs, group = null))
        assertEquals(EnqueueResult.UnknownRecipient, refused)
        val groupQueued = mailbox.enqueue(MailboxMessage("alice", "bob", "m-grp", HubContract.GROUP_SEALED_ENVELOPE_TYPE, "cipher", nowMs, group = "grp-shared"))
        assertIs<EnqueueResult.Queued>(groupQueued)

        // Open -> deposit 1:1 message -> Close again -> previously deposited message remains deliverable
        dir.setDepartmentExternalContact("dept-b", true, DirectoryActor.CONSOLE)
        val queuedWhileOpen = mailbox.enqueue(MailboxMessage("alice", "bob", "m-open", "SEALED_V1", "cipher-open", nowMs, group = null))
        assertIs<EnqueueResult.Queued>(queuedWhileOpen)

        dir.setDepartmentExternalContact("dept-b", false, DirectoryActor.CONSOLE)
        assertEquals(EnqueueResult.UnknownRecipient, mailbox.enqueue(MailboxMessage("alice", "bob", "m-closed-2", "SEALED_V1", "cipher", nowMs, group = null)))

        val drained = mailbox.fetchPageDetailed("bob", afterSeq = 0L, limit = 10).messages
        assertEquals(listOf("m-grp", "m-open"), drained.map { it.msgId })
    }

    @Test
    fun fileStoreAndRoutesRefuse1to1TransfersWhenClosedWhileAllowingGroupFiles() = testApplication {
        val db = newDb()
        val dir = setupDirectory(db)
        dir.createGroup("grp-shared", "Shared", "dept-a", GroupVisibility.LISTED, JoinMode.ADMIN_ONLY, emptyList(), DirectoryActor.CONSOLE)
        dir.addMemberToGroup("grp-shared", "alice", DirectoryActor.CONSOLE)
        dir.addMemberToGroup("grp-shared", "bob", DirectoryActor.CONSOLE)

        val fileStore = FileStore.open(
            db = db,
            rootDir = newDir(),
            groupMembers = { gid -> dir.getGroup(gid)?.memberDeviceIds },
            knownDevice = { id -> dir.getDepartmentMember(id) != null },
            mayContact = dir.contactPolicy::mayContact,
        )
        val tokens = BearerTokenStore()
        val aliceTok = tokens.issue(HubPrincipal("alice", DeviceCert.ROLE_MEMBER, "dept-a", 1L)).first
        val bobTok = tokens.issue(HubPrincipal("bob", DeviceCert.ROLE_MEMBER, "dept-b", 2L)).first

        routing {
            fileRoutes(fileStore, BearerPrincipalResolver(tokens), limits = HubRateLimits.unlimited())
        }

        val chunkBytes = ByteArray(1024) { 3 }
        val hash = FileStore.sha256Hex(chunkBytes)
        val directReq = CreateFileRequestDto(
            fileId = "%032x".format(1),
            totalBytes = 1024L,
            chunkSize = 1024,
            chunkCount = 1,
            sha256 = hash,
            toDeviceId = "bob",
        )
        val unknownReq = directReq.copy(fileId = "%032x".format(2), toDeviceId = "no-such-device")

        // Closed -> POST /api/v1/files returns 404 ERR_UNKNOWN_RECIPIENT identical to unknown device
        val closedResp = client.post("/api/v1/files") {
            header("Authorization", "Bearer $aliceTok")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(directReq))
        }
        val unknownResp = client.post("/api/v1/files") {
            header("Authorization", "Bearer $aliceTok")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(unknownReq))
        }
        assertEquals(HttpStatusCode.NotFound, closedResp.status)
        assertEquals(HttpStatusCode.NotFound, unknownResp.status)
        assertEquals(HubErrorCodes.ERR_UNKNOWN_RECIPIENT, HubRestCodec.decode<ErrorBody>(closedResp.bodyAsText()).code)
        assertEquals(HubRestCodec.decode<ErrorBody>(unknownResp.bodyAsText()).code, HubRestCodec.decode<ErrorBody>(closedResp.bodyAsText()).code)

        // Open -> create & upload 1:1 -> close before download -> download/status refused without revealing hidden member
        dir.setDepartmentExternalContact("dept-b", true, DirectoryActor.CONSOLE)
        assertIs<FileOutcome.Ok<*>>(fileStore.create("alice", directReq))
        assertIs<FileOutcome.Ok<*>>(fileStore.putChunk("alice", directReq.fileId, 0, chunkBytes, hash))
        assertIs<FileOutcome.Ok<*>>(fileStore.complete("alice", directReq.fileId))

        dir.setDepartmentExternalContact("dept-b", false, DirectoryActor.CONSOLE)
        val refusedDownload = client.get("/api/v1/files/${directReq.fileId}/chunks/0") {
            header("Authorization", "Bearer $bobTok")
        }
        assertEquals(HttpStatusCode.NotFound, refusedDownload.status)
        assertEquals(HubErrorCodes.ERR_NOT_FOUND, HubRestCodec.decode<ErrorBody>(refusedDownload.bodyAsText()).code)

        // Group file transfer works even while dept-b is hidden and closed (Q2b)
        val groupReq = CreateFileRequestDto(
            fileId = "%032x".format(3),
            totalBytes = 1024L,
            chunkSize = 1024,
            chunkCount = 1,
            sha256 = hash,
            groupId = "grp-shared",
        )
        assertIs<FileOutcome.Ok<*>>(fileStore.create("alice", groupReq))
        assertIs<FileOutcome.Ok<*>>(fileStore.putChunk("alice", groupReq.fileId, 0, chunkBytes, hash))
        assertIs<FileOutcome.Ok<*>>(fileStore.complete("alice", groupReq.fileId))
        val okGroupDownload = client.get("/api/v1/files/${groupReq.fileId}/chunks/0") {
            header("Authorization", "Bearer $bobTok")
        }
        assertEquals(HttpStatusCode.OK, okGroupDownload.status)
    }

    @Test
    fun announcementsAreUnaffectedByExternalContact() = testApplication {
        val db = newDb()
        val dir = setupDirectory(db)
        val annStore = AnnouncementStore.open(db)
        val tokens = BearerTokenStore()
        val bossTok = tokens.issue(HubPrincipal("admin-dev", DeviceCert.ROLE_ADMIN, null, 1L)).first
        val bobTok = tokens.issue(HubPrincipal("bob", DeviceCert.ROLE_MEMBER, "dept-b", 2L)).first
        val router = RelayFrameRouter(RelayConnectionPool(), directory = dir)

        annStore.createAnnouncement(
            scope = "org",
            departmentId = null,
            title = "Org Notice",
            body = "Hello all",
            authorKind = "console",
            authorRef = "boss",
            authorName = "Boss",
            authorRole = "admin",
        )

        routing {
            announcementRoutes(
                store = annStore,
                principalResolver = BearerPrincipalResolver(tokens),
                router = AnnouncementBroadcaster(router::broadcastAnnouncement),
                limits = HubRateLimits.unlimited(),
                directory = dir,
            )
        }

        val bobFeed = client.get("/api/v1/announcements?since=0") { header("Authorization", "Bearer $bobTok") }
        assertEquals(HttpStatusCode.OK, bobFeed.status)
        assertTrue(bobFeed.bodyAsText().contains("Org Notice"))
        val bossFeed = client.get("/api/v1/announcements?since=0") { header("Authorization", "Bearer $bossTok") }
        assertEquals(HttpStatusCode.OK, bossFeed.status)
    }
}
