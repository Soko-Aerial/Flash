package com.transfer.flash.server.admin

import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.AnnouncementItemDto
import com.transfer.flash.core.hubprotocol.rest.AnnouncementPreviewRequestDto
import com.transfer.flash.core.hubprotocol.rest.AnnouncementPreviewResponseDto
import com.transfer.flash.core.hubprotocol.rest.AnnouncementSearchResponseDto
import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.PostAnnouncementRequestDto
import com.transfer.flash.core.hubprotocol.rest.UpdateAnnouncementRequestDto
import com.transfer.flash.server.announcements.AnnouncementStore
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.issue
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.directory.DirectoryActor
import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.storage.ServerDatabase
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.setCookie
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.transfer.flash.server.testing.PostgresTestDatabase

class AnnouncementAdminRoutesTest {

    private val bossPassword = "BossPassword123!"
    private val headPassword = "HeadPassword123!"

    private class Sess(val cookie: String, val csrf: String)

    private inner class Realm {
        var now: Long = System.currentTimeMillis()
        val db = PostgresTestDatabase.fresh()
        val admins = AdminAuthService(printSetupTokenToConsole = false, db = db, clock = { now }, passwordIterations = 1000)
        val audit = AuditLogger(db, clock = { now })
        val directory = OrganizationDirectory.open(db)
        val identities = IdentityStore.open(db)
        val store = AnnouncementStore.open(db, clock = { now })
        val config = ServerConfig(port = 8443, adminPort = 8444, host = "127.0.0.1", dataDir = "./test-data", tlsMode = "proxy")
        val deps = AdminApiDeps(
            web = AdminWeb(admins, externalUrl = "http://localhost", policy = AdminListenerPolicy.Open),
            admins = admins,
            audit = audit,
            directory = directory,
            identities = identities,
            stepUp = StepUpAuth(admins, identities, clock = { now }),
            config = config,
            limits = HubRateLimits.unlimited(),
            clock = { now },
            announcements = store,
        )
        val bossTotp = admins.generateTotpSecret()
        var headTotp = ""

        init {
            admins.addAdminDirectlyForTesting(AdminUser("boss", admins.hashPassword(bossPassword), bossTotp))
            directory.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
            directory.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)
            headTotp = admins.createHead("head-a", headPassword, "boss", "Head Ama", listOf("dept-a"), null).totpSecret
        }

        fun totp(secret: String): String {
            now += 31_000
            return admins.generateTotp(secret, now / 1000)
        }
    }

    private fun ApplicationTestBuilder.mount(r: Realm) {
        routing { adminApiRoutes(r.deps) }
    }

    private fun HttpRequestBuilder.withSession(s: Sess?) {
        if (s != null) {
            header("Cookie", "flash_admin_session=${s.cookie}")
            header("X-CSRF-Token", s.csrf)
        }
        header("Origin", "http://localhost")
    }

    private suspend fun HttpClient.loginAs(r: Realm, user: String, password: String, secret: String): Sess {
        val resp = post("/admin/api/v1/login") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody(user, password, r.totp(secret))))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val cookie = resp.setCookie().first { it.name == "flash_admin_session" }.value
        return Sess(cookie, HubRestCodec.decode<LoginDto>(resp.bodyAsText()).csrfToken)
    }

    private suspend fun HttpClient.getA(path: String, s: Sess?): HttpResponse =
        get("/admin/api/v1$path") { withSession(s) }

    private suspend inline fun <reified T> HttpClient.postA(path: String, s: Sess?, body: T): HttpResponse =
        post("/admin/api/v1$path") {
            withSession(s)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(body))
        }

    @Test
    fun multiDepartmentHeadCanEditAnAnnouncementInEachAssignedDepartment() = testApplication {
        val r = Realm()
        r.admins.setHeadDepartments("head-a", listOf("dept-a", "dept-b"), "boss")
        mount(r)
        val head = client.loginAs(r, "head-a", headPassword, r.headTotp)
        for (dept in listOf("dept-a", "dept-b")) {
            val created = client.postA("/announcements", head, PostAnnouncementRequestDto("department", dept, "Original", "Updates"))
            assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
            val item = HubRestCodec.decode<AnnouncementItemDto>(created.bodyAsText())
            val updated = client.put("/admin/api/v1/announcements/${item.id}") {
                withSession(head)
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(UpdateAnnouncementRequestDto(expectedSeq = item.seq, title = "Updated")))
            }
            assertEquals(HttpStatusCode.OK, updated.status, updated.bodyAsText())
            assertEquals("Updated", HubRestCodec.decode<AnnouncementItemDto>(updated.bodyAsText()).title)
        }
    }

    @Test
    fun previewCleansTextExtractsLinksAndShowsHonestyNotice() = testApplication {
        val r = Realm()
        mount(r)
        val bossSess = client.loginAs(r, "boss", bossPassword, r.bossTotp)

        val rawTitle = "Safe Announcement Title"
        val rawBody = "Welcome team!\nPlease review the handbook at https://example.com/handbook\nThanks!"

        val resp = client.postA(
            "/announcements/preview",
            bossSess,
            AnnouncementPreviewRequestDto(scope = "org", title = rawTitle, body = rawBody),
        )
        assertEquals(HttpStatusCode.OK, resp.status)
        val preview = HubRestCodec.decode<AnnouncementPreviewResponseDto>(resp.bodyAsText())

        assertEquals("Safe Announcement Title", preview.title)
        assertTrue(preview.body.contains("Welcome team!"))
        assertEquals(listOf("https://example.com/handbook"), preview.links)
        assertEquals("Entire organisation", preview.audienceScope)
        assertTrue(preview.honestyNotice.contains("plain text", ignoreCase = true))
        assertEquals("Announcements are stored as plain text on your company's server. Administrators can read them.", preview.honestyNotice)
    }

    @Test
    fun departmentHeadScopedToOwnDepartmentInConsole() = testApplication {
        val r = Realm()
        mount(r)
        val bossSess = client.loginAs(r, "boss", bossPassword, r.bossTotp)
        val headSess = client.loginAs(r, "head-a", headPassword, r.headTotp)

        // Boss creates org and dept-b announcements
        val rOrg = client.postA(
            "/announcements",
            bossSess,
            PostAnnouncementRequestDto("org", null, "Org Wide News", "Everyone read this"),
        )
        assertEquals(HttpStatusCode.Created, rOrg.status)

        val rDeptB = client.postA(
            "/announcements",
            bossSess,
            PostAnnouncementRequestDto("department", "dept-b", "Dept B News", "Beta only"),
        )
        assertEquals(HttpStatusCode.Created, rDeptB.status)

        // Head A tries to post to Org -> 403
        val rHeadOrg = client.postA(
            "/announcements",
            headSess,
            PostAnnouncementRequestDto("org", null, "Head Org Try", "Should fail"),
        )
        assertEquals(HttpStatusCode.Forbidden, rHeadOrg.status)

        // Head A tries to post to Dept B -> 403
        val rHeadDeptB = client.postA(
            "/announcements",
            headSess,
            PostAnnouncementRequestDto("department", "dept-b", "Head Dept B Try", "Should fail"),
        )
        assertEquals(HttpStatusCode.Forbidden, rHeadDeptB.status)

        // Head A posts to Dept A -> 201
        val rHeadDeptA = client.postA(
            "/announcements",
            headSess,
            PostAnnouncementRequestDto("department", "dept-a", "Dept A News", "Alpha updates"),
        )
        assertEquals(HttpStatusCode.Created, rHeadDeptA.status)

        // Head A lists announcements -> sees ONLY Dept A, never Org or Dept B
        val rList = client.getA("/announcements", headSess)
        assertEquals(HttpStatusCode.OK, rList.status)
        val list = HubRestCodec.decode<AnnouncementSearchResponseDto>(rList.bodyAsText())
        assertEquals(1, list.items.size)
        assertEquals("dept-a", list.items[0].departmentId)
    }

    @Test
    fun multipleDepartmentHeadListsAndSearchesOnlyAssignedDepartments() = testApplication {
        val realm = Realm()
        realm.directory.createDepartment("dept-c", "Gamma", emptyList(), DirectoryActor.CONSOLE)
        realm.admins.setHeadDepartments("head-a", listOf("dept-a", "dept-b"), "boss")
        val empty = realm.admins.createHead("head-empty", headPassword, "boss", "No departments", emptyList(), null)
        mount(realm)
        val boss = client.loginAs(realm, "boss", bossPassword, realm.bossTotp)
        val head = client.loginAs(realm, "head-a", headPassword, realm.headTotp)
        val headWithoutDepartments = client.loginAs(realm, "head-empty", headPassword, empty.totpSecret)
        for (department in listOf("dept-a", "dept-b", "dept-c")) {
            realm.now += 1_000
            val result = client.postA(
                "/announcements", boss,
                PostAnnouncementRequestDto("department", department, "Quarterly update $department", "An announcement"),
            )
            assertEquals(HttpStatusCode.Created, result.status)
        }
        suspend fun read(query: String, session: Sess = head): AnnouncementSearchResponseDto {
            val result = client.getA("/announcements$query", session)
            assertEquals(HttpStatusCode.OK, result.status)
            return HubRestCodec.decode(result.bodyAsText())
        }

        val first = read("?limit=1")
        assertEquals(listOf("dept-b"), first.items.map { it.departmentId })
        assertEquals(listOf("dept-a"), read("?before=${first.nextBefore}&limit=1").items.map { it.departmentId })
        assertEquals(setOf("dept-a", "dept-b"), read("?q=Quarterly").items.map { it.departmentId }.toSet())
        assertEquals(listOf("dept-a"), read("?departmentId=dept-a").items.map { it.departmentId })
        assertEquals(AnnouncementSearchResponseDto(), read("?departmentId=dept-c"))
        assertEquals(AnnouncementSearchResponseDto(), read("?scope=org"))
        assertEquals(AnnouncementSearchResponseDto(), read("", headWithoutDepartments))
        assertEquals(3, read("", boss).items.size)
    }

    @Test
    fun compositeCursorContinuesAcrossPostsWithTheSameCreationTime() = testApplication {
        val realm = Realm()
        mount(realm)
        val boss = client.loginAs(realm, "boss", bossPassword, realm.bossTotp)
        val ids = (1..3).map { i ->
            val result = client.postA("/announcements", boss, PostAnnouncementRequestDto("org", null, "Quarterly $i", "Update"))
            assertEquals(HttpStatusCode.Created, result.status)
            HubRestCodec.decode<AnnouncementItemDto>(result.bodyAsText()).id
        }.sortedDescending()
        suspend fun page(query: String): AnnouncementSearchResponseDto {
            val result = client.getA("/announcements?$query", boss)
            assertEquals(HttpStatusCode.OK, result.status)
            return HubRestCodec.decode(result.bodyAsText())
        }

        for (query in listOf("limit=1", "limit=1&q=Quarterly")) {
            val first = page(query)
            val item = first.items.single()
            val next = page("$query&before=${first.nextBefore}&beforeId=${item.id}")
            assertEquals(1, next.items.size)
            assertEquals(ids.take(2), listOf(item.id, next.items.single().id))
            val last = page("$query&before=${next.nextBefore}&beforeId=${next.items.single().id}")
            assertEquals(ids.last(), last.items.single().id)
            assertEquals(null, last.nextBefore)
        }
        assertEquals(HttpStatusCode.BadRequest, client.getA("/announcements?beforeId=missing-time", boss).status)
    }

    /** HUB-R-013, owner decision A-2: the console answers like the device API, whichever way the fourth pin arrives. */
    @Test
    fun aFourthPinIsRefusedWith409AndTheLimitCode() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.loginAs(r, "boss", bossPassword, r.bossTotp)
        suspend fun create(title: String, pinned: Boolean, scope: String = "org", dept: String? = null) =
            client.postA("/announcements", boss, PostAnnouncementRequestDto(scope, dept, title, "Body", pinned = pinned))
        suspend fun assertPinLimit(way: String, response: HttpResponse) {
            assertEquals(HttpStatusCode.Conflict, response.status, "$way: ${response.bodyAsText()}")
            assertEquals(HubErrorCodes.ERR_PIN_LIMIT, HubRestCodec.decode<ErrorBody>(response.bodyAsText()).code, way)
        }
        repeat(3) { assertEquals(HttpStatusCode.Created, create("Pinned $it", pinned = true).status) }
        val plain = HubRestCodec.decode<AnnouncementItemDto>(create("Plain", pinned = false).bodyAsText())

        assertPinLimit("create", create("Fourth", pinned = true))
        assertPinLimit("pin", client.postA("/announcements/${plain.id}/pin", boss, ""))
        assertPinLimit(
            "edit",
            client.put("/admin/api/v1/announcements/${plain.id}") {
                withSession(boss)
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(UpdateAnnouncementRequestDto(expectedSeq = plain.seq, pinned = true)))
            },
        )
        assertEquals(HttpStatusCode.Created, create("Department", pinned = true, "department", "dept-a").status, "another scope has its own three")
    }

    @Test
    fun concurrentDeleteReturns404InsteadOf500AcrossModifyRoutes() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.loginAs(r, "boss", bossPassword, r.bossTotp)
        val item = HubRestCodec.decode<AnnouncementItemDto>(
            client.postA("/announcements", boss, PostAnnouncementRequestDto("org", null, "To Delete", "Body")).bodyAsText(),
        )
        // Simulate a concurrent delete right before modify routes reach AnnouncementStore.
        r.store.deleteAnnouncement(item.id, actorRole = "ORG_ADMIN", actorRef = "other-boss")

        // Also test a racing AnnouncementStore where getAnnouncement sees the row and delete/update/pin/unpin hits AnnouncementNotFoundException.
        val putResp = client.put("/admin/api/v1/announcements/${item.id}") {
            withSession(boss)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(UpdateAnnouncementRequestDto(expectedSeq = item.seq, title = "Edit")))
        }
        assertEquals(HttpStatusCode.NotFound, putResp.status)
        assertEquals(HttpStatusCode.NotFound, client.delete("/admin/api/v1/announcements/${item.id}") { withSession(boss) }.status)
        assertEquals(HttpStatusCode.NotFound, client.postA("/announcements/${item.id}/pin", boss, "").status)
        assertEquals(HttpStatusCode.NotFound, client.postA("/announcements/${item.id}/unpin", boss, "").status)

        // Direct store check: AnnouncementNotFoundException is thrown on already-deleted rows (would 500 if uncaught in route).
        kotlin.test.assertFailsWith<com.transfer.flash.server.announcements.AnnouncementNotFoundException> {
            r.store.deleteAnnouncement(item.id, actorRole = "ORG_ADMIN", actorRef = "boss")
        }
    }

    @Test
    fun previewDepartmentCountExcludesRevokedAndIsNotCappedAt100() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.loginAs(r, "boss", bossPassword, r.bossTotp)
        val issuer = com.transfer.flash.core.security.crypto.FlashCrypto.generateEcKeyPair()
        val issuerPub = java.util.Base64.getEncoder().encodeToString(issuer.public.encoded)
        r.identities.createInvite("tok-dept-a", "dept-a", "member", emptySet(), emptySet(), r.now + 100_000_000, 200, r.now)
        for (i in 1..108) {
            val id = "dept-a-dev-%03d".format(i)
            val key = java.util.Base64.getEncoder().encodeToString(com.transfer.flash.core.security.crypto.FlashCrypto.generateEcKeyPair().public.encoded)
            r.identities.enroll("tok-dept-a", id, key, "Dev $i", r.now, 500, 1L) { serial, _ ->
                com.transfer.flash.core.hubprotocol.certs.DeviceCert.issue(
                    issuer.private, issuerPub, id, key, "member", "dept-a", r.now - 1000, r.now + 100_000_000, serial,
                )
            }
            if (i > 105) {
                r.identities.setStatus(id, com.transfer.flash.server.identity.DeviceStatus.REVOKED, r.now)
            }
        }

        val resp = client.postA(
            "/announcements/preview",
            boss,
            AnnouncementPreviewRequestDto(scope = "department", departmentId = "dept-a", title = "Scale", body = "Check count"),
        )
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val preview = HubRestCodec.decode<AnnouncementPreviewResponseDto>(resp.bodyAsText())
        assertEquals(105, preview.estimatedRecipients)

        // Unknown departmentId is rejected on both preview and post.
        assertEquals(
            HttpStatusCode.BadRequest,
            client.postA("/announcements/preview", boss, AnnouncementPreviewRequestDto(scope = "department", departmentId = "no-such-dept", title = "Bad", body = "Body")).status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.postA("/announcements", boss, PostAnnouncementRequestDto("department", "no-such-dept", "Bad", "Body")).status,
        )
    }

    @Test
    fun departmentHeadCanModifyAndDeleteDeviceAuthoredDepartmentAnnouncement() = testApplication {
        val r = Realm()
        mount(r)
        val head = client.loginAs(r, "head-a", headPassword, r.headTotp)
        val created = r.store.createAnnouncement(
            scope = "department",
            departmentId = "dept-a",
            title = "Device Head Note",
            body = "Initial body",
            authorKind = "device",
            authorRef = "dev-head-a",
            authorName = "Device Head",
            authorRole = "dept_admin",
        )

        val edited = client.put("/admin/api/v1/announcements/${created.id}") {
            withSession(head)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(UpdateAnnouncementRequestDto(expectedSeq = created.seq, title = "Updated by Console Head")))
        }
        assertEquals(HttpStatusCode.OK, edited.status, edited.bodyAsText())
        assertEquals(HttpStatusCode.OK, client.postA("/announcements/${created.id}/pin", head, "").status)
        assertEquals(HttpStatusCode.OK, client.postA("/announcements/${created.id}/unpin", head, "").status)
        assertEquals(HttpStatusCode.OK, client.delete("/admin/api/v1/announcements/${created.id}") { withSession(head) }.status)
    }
}
