package com.transfer.flash.server.master

import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.http.StaticAssets
import com.transfer.flash.server.http.routeTable
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.security.Totp
import com.transfer.flash.server.tenancy.AdminSummary
import com.transfer.flash.server.tenancy.TenantAdminPort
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
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The master console's API and pages (MASTER-MULTITENANT-PLAN §7.7). */
class MasterConsoleWebTest {
    private var now = 1_765_000_000_000L
    private val db = freshMasterDatabase()
    private val root = Files.createTempDirectory("orgs")
    private val kek = SecretBox.ofKey(ByteArray(32) { 9 })
    private val store = MasterStore(db) { now }.also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db) { now }
    private val auth = MasterAuth(db, kek, clock = { now }, passwordIterations = 1000)
    private val databases = TestMasterRole.databases()
    private val admins = ConcurrentHashMap<Long, MutableList<AdminSummary>>()
    private val devices = ConcurrentHashMap<Long, Long>()
    private val failing = ConcurrentHashMap.newKeySet<String>()
    private val factory = TenantRuntimeFactory { spec ->
        if (spec.slug in failing) error("Address already in use")
        object : TenantRuntime {
            override val orgId = spec.orgId
            override val admins = object : TenantAdminPort {
                override suspend fun listAdmins() = this@MasterConsoleWebTest.admins[spec.orgId].orEmpty()
                override suspend fun unlock(username: String): Boolean {
                    val list = this@MasterConsoleWebTest.admins[spec.orgId] ?: return false
                    val i = list.indexOfFirst { it.username == username }.takeIf { it >= 0 } ?: return false
                    list[i] = list[i].copy(locked = false)
                    return true
                }
                override suspend fun setupCode() = if (this@MasterConsoleWebTest.admins[spec.orgId].isNullOrEmpty()) "code-${spec.orgId}" else null
                override suspend fun activeDevices() = devices[spec.orgId] ?: 0L
            }
            override suspend fun probe() = true
            override fun stop() = Unit
        }
    }
    private val runtimes = TenantRuntimeManager(store, kek, databases, factory, PUBLIC, 3) { OrgHooks(store, audit, it) }
    private val delegations = OrgDelegations(store, audit, kek) { now }
    private val provisioner = OrgProvisioner(store, audit, kek, databases, runtimes, delegations, root, PUBLIC, clock = { now })
    private val operations = OrgOperations(store, audit, delegations, runtimes) { now }
    private val password = "correct horse battery"
    private val secret = auth.newTotpSecret().also { auth.createAdmin("ops", password.toCharArray(), it) }

    @AfterTest
    fun cleanUp() {
        store.orgs().forEach { databases.drop(it.dbName) }
        db.close()
        root.toFile().deleteRecursively()
    }

    private var app: Application? = null

    private fun ApplicationTestBuilder.console() = application {
        app = this
        MasterConsoleWeb(auth, store, audit, provisioner, operations, runtimes, delegations, PUBLIC, StaticAssets("master-shared-fixture")).install(this)
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return requireNotNull(dir) { "repository root not found" }
    }

    private fun code(): String {
        now += 30_000
        return Totp.code(secret, now / 1000)
    }

    /**
     * A signed-in operator. The test host speaks http, where a client keeps no `Secure` cookie, so the session cookie is
     * sent by hand; [csrf] goes on every state-changing call.
     */
    private class Operator(val client: HttpClient, val cookie: String, val csrf: String)

    private suspend fun ApplicationTestBuilder.signIn(): Operator {
        val r = client.post("/master/api/v1/session") { json("""{"username":"ops","password":"$password","code":"${code()}"}""") }
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val cookie = r.headers[HttpHeaders.SetCookie]!!.substringBefore(';')
        return Operator(client, cookie, HubRestCodec.decode<MasterSessionDto>(r.bodyAsText()).csrf)
    }

    private fun HttpRequestBuilder.json(body: String) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun Operator.post(path: String, body: String = "{}", token: String? = csrf, extra: Map<String, String> = emptyMap()): HttpResponse =
        client.post("/master/api/v1$path") {
            header(HttpHeaders.Cookie, cookie)
            token?.let { header("X-CSRF-Token", it) }
            extra.forEach { (k, v) -> header(k, v) }
            json(body)
        }

    private suspend fun Operator.put(path: String, body: String): HttpResponse =
        client.put("/master/api/v1$path") { header(HttpHeaders.Cookie, cookie); header("X-CSRF-Token", csrf); json(body) }

    private suspend fun Operator.get(path: String): HttpResponse = client.get("/master/api/v1$path") { header(HttpHeaders.Cookie, cookie) }

    private suspend fun Operator.create(slug: String = "acme", name: String = "Acme Works", max: Long = 50): MasterOrgCreatedDto {
        val r = post("/orgs", """{"displayName":"$name","slug":"$slug","maxDevices":$max}""")
        assertEquals(HttpStatusCode.Created, r.status, r.bodyAsText())
        return HubRestCodec.decode(r.bodyAsText())
    }

    // ------------------------------------------------------------------------------------------------------------ sign-in

    @Test
    fun signingInNeedsAllThreeAndSetsAStrictSecureCookie() = testApplication {
        console()
        val r = client.post("/master/api/v1/session") { json("""{"username":"ops","password":"$password","code":"${code()}"}""") }
        assertEquals(HttpStatusCode.OK, r.status)
        val cookie = r.headers.getAll(HttpHeaders.SetCookie)!!.single()
        assertTrue(cookie.startsWith("__Host-flash_master="), cookie)
        for (flag in listOf("HttpOnly", "Secure", "SameSite=Strict", "Path=/")) assertTrue(cookie.contains(flag, ignoreCase = true), "$flag in $cookie")
        assertFalse(cookie.contains("Domain", ignoreCase = true))
        assertEquals(MasterAuth.ABSOLUTE_MS + now, HubRestCodec.decode<MasterSessionDto>(r.bodyAsText()).expiresAtMs)

        for (body in listOf(
            """{"username":"ops","password":"$password","code":""}""",
            """{"username":"ops","password":"wrong password!","code":"${code()}"}""",
            """{"username":"nobody","password":"$password","code":"${code()}"}""",
        )) {
            val refused = client.post("/master/api/v1/session") { json(body) }
            assertEquals(HttpStatusCode.Unauthorized, refused.status)
            assertTrue(refused.bodyAsText().contains(MasterStrings.LOGIN_FAILED))
            assertNull(refused.headers[HttpHeaders.SetCookie])
        }
    }

    @Test
    fun fiveFailuresLockForFifteenMinutesWithTheSentence() = testApplication {
        console()
        repeat(4) { client.post("/master/api/v1/session") { json("""{"username":"ops","password":"nope nope nope","code":"000000"}""") } }
        val locked = client.post("/master/api/v1/session") { json("""{"username":"ops","password":"nope nope nope","code":"000000"}""") }
        assertEquals(HttpStatusCode.TooManyRequests, locked.status)
        assertEquals("900", locked.headers[HttpHeaders.RetryAfter])
        assertTrue(locked.bodyAsText().contains("Too many tries. Try again in 15 minutes."), locked.bodyAsText())
        val evenRight = client.post("/master/api/v1/session") { json("""{"username":"ops","password":"$password","code":"${code()}"}""") }
        assertEquals(HttpStatusCode.TooManyRequests, evenRight.status)
    }

    @Test
    fun aCrossSiteSignInIsRefused() = testApplication {
        console()
        val r = client.post("/master/api/v1/session") {
            header("Sec-Fetch-Site", "cross-site")
            json("""{"username":"ops","password":"$password","code":"${code()}"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, r.status)
        assertTrue(r.bodyAsText().contains("ERR_CSRF"))
    }

    @Test
    fun withoutASessionEveryCallSaysTheSessionEnded() = testApplication {
        console()
        for (r in listOf(client.get("/master/api/v1/orgs"), client.get("/master/api/v1/audit"), client.post("/master/api/v1/orgs") { json("{}") })) {
            assertEquals(HttpStatusCode.Unauthorized, r.status)
            assertTrue(r.bodyAsText().contains(MasterStrings.SESSION_ENDED))
        }
    }

    @Test
    fun aChangeNeedsTheSessionsCsrfTokenAndAReloadGetsANewOne() = testApplication {
        console()
        val op = signIn()
        assertEquals(HttpStatusCode.Forbidden, op.post("/orgs", token = null).status, "no token")
        assertEquals(HttpStatusCode.Forbidden, op.post("/orgs", token = "x").status)
        assertEquals(HttpStatusCode.Forbidden, op.post("/orgs", extra = mapOf("Origin" to "https://evil.example")).status)
        assertEquals(HttpStatusCode.Forbidden, op.post("/orgs", extra = mapOf("Sec-Fetch-Site" to "same-site")).status)
        val reloaded = HubRestCodec.decode<MasterSessionDto>(op.get("/session").bodyAsText())
        assertEquals("ops", reloaded.username)
        assertEquals(HttpStatusCode.Forbidden, op.post("/orgs").status, "the old token stopped working")
        assertEquals(HttpStatusCode.BadRequest, Operator(op.client, op.cookie, reloaded.csrf).post("/orgs").status, "the new one works")
    }

    @Test
    fun signingOutEndsTheSession() = testApplication {
        console()
        val op = signIn()
        val out = op.client.delete("/master/api/v1/session") { header(HttpHeaders.Cookie, op.cookie); header("X-CSRF-Token", op.csrf) }
        assertEquals(HttpStatusCode.NoContent, out.status)
        assertEquals(HttpStatusCode.Unauthorized, op.get("/orgs").status)
        assertEquals(listOf("master.logout", "master.login"), audit.page(2, 0).map { it.action })
    }

    // -------------------------------------------------------------------------------------------------------- organisations

    @Test
    fun creatingAnOrganisationShowsItsSetupCodeOnceAndListsIt() = testApplication {
        console()
        val op = signIn()
        val created = op.create()
        assertEquals(MasterSetupDto("$PUBLIC/o/acme/console/#/setup", "code-${created.org.orgId}"), created.setup)
        assertEquals("active", created.org.status)
        assertEquals("running", created.org.runtime)
        assertEquals("$PUBLIC/o/acme", created.org.address)

        devices[created.org.orgId] = 7
        val list = HubRestCodec.decode<MasterOrgListDto>(op.get("/orgs").bodyAsText())
        assertEquals(PUBLIC, list.publicUrl)
        assertEquals(listOf("acme"), list.orgs.map { it.slug })
        assertEquals(7L, list.orgs.single().devices)

        val detail = HubRestCodec.decode<MasterOrgDetailDto>(op.get("/orgs/${created.org.orgId}").bodyAsText())
        assertEquals(1L, detail.delegationSerial)
        assertEquals(now + OrgDelegations.VALID_DAYS * OrgDelegations.DAY_MS, detail.delegationValidToMs)
        assertNotNull(detail.rootFingerprint)
        assertEquals(created.setup, detail.setup, "shown until the first admin exists")
        assertEquals(emptyList(), detail.admins)

        admins[created.org.orgId] = mutableListOf(AdminSummary("lena", "Lena", "owner", true, false, false, now))
        assertNull(HubRestCodec.decode<MasterOrgDetailDto>(op.get("/orgs/${created.org.orgId}").bodyAsText()).setup)
    }

    @Test
    fun aRefusedFieldIsNamed() = testApplication {
        console()
        val op = signIn()
        for ((body, field, message) in listOf(
            Triple("""{"displayName":"","slug":"acme","maxDevices":5}""", "name", MasterStrings.NAME_REQUIRED),
            Triple("""{"displayName":"A","slug":"AB","maxDevices":5}""", "slug", MasterStrings.SLUG_FORMAT),
            Triple("""{"displayName":"A","slug":"master","maxDevices":5}""", "slug", MasterStrings.SLUG_RESERVED),
            Triple("""{"displayName":"A","slug":"acme","maxDevices":0}""", "maxDevices", MasterStrings.MAX_DEVICES_RANGE),
        )) {
            val r = op.post("/orgs", body)
            assertEquals(HttpStatusCode.BadRequest, r.status, body)
            val e = HubRestCodec.decode<MasterFieldErrorDto>(r.bodyAsText())
            assertEquals(field to message, e.field to e.message, body)
        }
        op.create()
        val taken = HubRestCodec.decode<MasterFieldErrorDto>(op.post("/orgs", """{"displayName":"B","slug":"acme","maxDevices":5}""").bodyAsText())
        assertEquals("slug" to MasterStrings.SLUG_TAKEN, taken.field to taken.message)
        assertEquals(HttpStatusCode.BadRequest, op.post("/orgs", "not json").status)
    }

    @Test
    fun suspendResumeRestartAndTheListingSwitch() = testApplication {
        console()
        val op = signIn()
        val id = op.create().org.orgId
        val suspended = HubRestCodec.decode<MasterOrgDetailDto>(op.post("/orgs/$id/suspend", """{"reason":"unpaid"}""").bodyAsText())
        assertEquals("suspended" to "unpaid", suspended.org.status to suspended.suspendedReason)
        assertEquals("stopped", suspended.org.runtime)
        assertNull(suspended.admins, "read from the hub, which is stopped")
        assertEquals(HttpStatusCode.Conflict, op.post("/orgs/$id/suspend", """{"reason":"again"}""").status)
        assertTrue(op.post("/orgs/$id/restart").bodyAsText().contains(MasterStrings.ORG_SUSPENDED))

        val resumed = HubRestCodec.decode<MasterOrgDetailDto>(op.post("/orgs/$id/resume").bodyAsText())
        assertEquals("active" to "running", resumed.org.status to resumed.org.runtime)
        assertEquals(HttpStatusCode.OK, op.post("/orgs/$id/restart").status)

        assertTrue(HubRestCodec.decode<MasterOrgDetailDto>(op.put("/orgs/$id/listing", """{"allowed":true}""").bodyAsText()).org.listingAllowed)
        assertFalse(HubRestCodec.decode<MasterOrgDetailDto>(op.put("/orgs/$id/listing", """{"allowed":false}""").bodyAsText()).org.listingAllowed)
        assertEquals(
            listOf("org.listing.master", "org.listing.master", "org.restart", "org.resume", "org.suspend"),
            audit.page(5, 0).map { it.action },
        )
        assertTrue(audit.page(10, 0).all { it.actor == "ops" })
    }

    @Test
    fun theDeviceLimitIsReissuedAndNeverSetBelowTheDevicesEnrolled() = testApplication {
        console()
        val op = signIn()
        val id = op.create(max = 50).org.orgId
        devices[id] = 12
        val low = op.put("/orgs/$id/max-devices", """{"maxDevices":11}""")
        assertEquals(HttpStatusCode.Conflict, low.status)
        assertTrue(low.bodyAsText().contains("Acme Works already has 12 devices."), low.bodyAsText())
        val saved = HubRestCodec.decode<MasterOrgDetailDto>(op.put("/orgs/$id/max-devices", """{"maxDevices":12}""").bodyAsText())
        assertEquals(12, saved.org.maxDevices)
        assertEquals(2L, saved.delegationSerial)
        assertEquals(HttpStatusCode.Conflict, op.put("/orgs/$id/max-devices", """{"maxDevices":0}""").status)
    }

    @Test
    fun aLockedAdministratorCanBeUnlocked() = testApplication {
        console()
        val op = signIn()
        val id = op.create().org.orgId
        admins[id] = mutableListOf(AdminSummary("lena", "Lena", "owner", true, false, true, now))
        assertTrue(HubRestCodec.decode<MasterOrgDetailDto>(op.get("/orgs/$id").bodyAsText()).admins!!.single().locked)
        assertEquals(HttpStatusCode.NoContent, op.post("/orgs/$id/admins/lena/unlock").status)
        assertFalse(admins.getValue(id).single().locked)
        assertEquals(HttpStatusCode.NotFound, op.post("/orgs/$id/admins/nobody/unlock").status)
        assertEquals("org.admin.unlock" to "admin=lena", audit.page(1, 0).single().let { it.action to it.details })
        op.post("/orgs/$id/suspend", """{"reason":"x"}""")
        assertEquals(HttpStatusCode.ServiceUnavailable, op.post("/orgs/$id/admins/lena/unlock").status)
    }

    @Test
    fun onlyASetUpThatStoppedCanBeRetriedOrDiscarded() = testApplication {
        console()
        val op = signIn()
        val id = op.create().org.orgId
        assertEquals(HttpStatusCode.Conflict, op.post("/orgs/$id/retry").status)
        assertEquals(HttpStatusCode.Conflict, op.post("/orgs/$id/discard").status)
        for (path in listOf("/orgs/999999", "/orgs/x", "/orgs/0/retry")) assertEquals(HttpStatusCode.NotFound, op.get(path).status, path)
    }

    @Test
    fun aSetUpThatStoppedIsRetriedOrDiscarded() = testApplication {
        console()
        val op = signIn()
        failing += setOf("acme", "beta")
        for (slug in listOf("acme", "beta")) {
            val r = op.post("/orgs", """{"displayName":"Org $slug","slug":"$slug","maxDevices":5}""")
            assertEquals(HttpStatusCode.Conflict, r.status)
            val stopped = HubRestCodec.decode<MasterOrgStoppedDto>(r.bodyAsText())
            assertEquals("runtime", stopped.step)
            assertEquals("Setting up Org $slug stopped at \"runtime\". Retry or discard it.", stopped.message)
            assertEquals("provisioning" to "runtime", stopped.org.status to stopped.org.step)
        }
        val list = HubRestCodec.decode<MasterOrgListDto>(op.get("/orgs").bodyAsText()).orgs.associateBy { it.slug }
        failing.remove("acme")
        val retried = op.post("/orgs/${list.getValue("acme").orgId}/retry")
        assertEquals(HttpStatusCode.OK, retried.status, retried.bodyAsText())
        assertEquals("active", HubRestCodec.decode<MasterOrgCreatedDto>(retried.bodyAsText()).org.status)
        val beta = list.getValue("beta")
        assertEquals(HttpStatusCode.NoContent, op.post("/orgs/${beta.orgId}/discard").status)
        assertEquals(HttpStatusCode.NotFound, op.get("/orgs/${beta.orgId}").status)
        assertFalse(databases.exists("flash_org_${beta.orgId}"))
    }

    @Test
    fun theCheckedInRouteListEqualsTheRoutesTheConsoleAnswers() = testApplication {
        console()
        startApplication()
        val actual = assertNotNull(app).routeTable()
        assertTrue(actual.isNotEmpty(), "the routing tree could not be read")
        val actualText = actual.joinToString("\n", postfix = "\n")
        File(System.getProperty("user.dir"), "build/master-route-table.txt").also { it.parentFile.mkdirs() }.writeText(actualText)
        val file = File(repoRoot(), "docs/master-routes.txt")
        val expected = if (file.exists()) file.readText().replace("\r\n", "\n") else ""
        assertEquals(
            expected.lines().filter { it.isNotBlank() && !it.startsWith("#") },
            actual,
            "docs/master-routes.txt is out of date. Copy server/master/build/master-route-table.txt over it (keep the header comment) " +
                "and document the route in docs/protocol.md.\nCurrent table:\n$actualText",
        )
    }

    @Test
    fun theAuditPageCarriesTheChainState() = testApplication {
        console()
        val op = signIn()
        op.create()
        val page = HubRestCodec.decode<MasterAuditPageDto>(op.get("/audit?limit=2").bodyAsText())
        assertTrue(page.chainOk)
        assertNull(page.firstBrokenId)
        assertEquals(2, page.entries.size)
        assertEquals(audit.count(), page.total)
        assertEquals(audit.page(2, 1).map { it.id }, HubRestCodec.decode<MasterAuditPageDto>(op.get("/audit?limit=2&offset=1").bodyAsText()).entries.map { it.id })
        assertEquals(MasterConsoleWeb.MAX_AUDIT_PAGE.coerceAtMost(audit.count().toInt()), HubRestCodec.decode<MasterAuditPageDto>(op.get("/audit?limit=100000").bodyAsText()).entries.size)
    }

    // ----------------------------------------------------------------------------------------------------------- the page

    @Test
    fun thePageAndItsAssetsCarryTheConsolePolicy() = testApplication {
        console()
        val noRedirects = createClient { followRedirects = false }
        assertEquals("/master/", noRedirects.get("/").headers[HttpHeaders.Location])
        assertEquals("/master/", noRedirects.get("/master").headers[HttpHeaders.Location])
        val page = client.get("/master/")
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue(page.bodyAsText().contains("ui/js/app.js"))
        assertEquals("no-store", page.headers[HttpHeaders.CacheControl])
        assertTrue(page.headers["Content-Security-Policy"]!!.contains("script-src 'self'"))
        assertEquals("DENY", page.headers["X-Frame-Options"])
        val asset = client.get("/master/ui/js/app.js")
        assertEquals(HttpStatusCode.OK, asset.status)
        assertEquals("no-cache", asset.headers[HttpHeaders.CacheControl])
        assertEquals(HttpStatusCode.OK, client.get("/master/ui/shared/js/dom.js").status, "a listed shared file")
        assertEquals(HttpStatusCode.NotFound, client.get("/master/ui/shared/js/views/devices.js").status, "an unlisted one")
        for (path in listOf("/master/ui/../index.html", "/master/ui/js/%2e%2e/x.js", "/master/api/v1/nope", "/admin/", "/o/acme/x", "/master/ui/shared/js")) {
            assertTrue(client.get(path).status.value in setOf(400, 404), path)
        }
        assertEquals("no-store", client.get("/master/api/v1/orgs").headers[HttpHeaders.CacheControl])
    }

    companion object {
        const val PUBLIC = "https://flash.example"
    }
}
