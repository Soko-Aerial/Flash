package com.transfer.flash.server.master

import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.http.StaticAssets
import com.transfer.flash.server.http.routeTable
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.security.Totp
import com.transfer.flash.server.mail.MailConfig
import com.transfer.flash.server.mail.MailOutbox
import com.transfer.flash.server.mail.MailTemplates
import com.transfer.flash.server.mail.SmtpSecurity
import com.transfer.flash.server.tenancy.AdminSummary
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.text.ConsoleEmail
import jakarta.mail.internet.InternetAddress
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
    /** Each organisation's administrators, kept across a restart of its hub like the hub's own database keeps them. */
    private val ports = ConcurrentHashMap<Long, FakeAdminPort>()
    private val devices = ConcurrentHashMap<Long, Long>()
    private val failing = ConcurrentHashMap.newKeySet<String>()
    private val factory = TenantRuntimeFactory { spec ->
        if (spec.slug in failing) error("Address already in use")
        object : TenantRuntime {
            override val orgId = spec.orgId
            override val admins = ports.getOrPut(spec.orgId) { FakeAdminPort(spec.orgId) { devices[spec.orgId] ?: 0L } }
            override suspend fun probe() = true
            override fun stop() = Unit
        }
    }
    private val hooks = TestHooks(store, audit)
    private val runtimes = TenantRuntimeManager(store, kek, databases, factory, PUBLIC, 3, hooks::hooksFor)
    private val delegations = OrgDelegations(store, audit, kek) { now }
    private val provisioner = OrgProvisioner(store, audit, kek, databases, runtimes, delegations, root, hooks::hooksFor, clock = { now })
    private val operations = OrgOperations(store, audit, delegations, runtimes) { now }
    private val orgAdmins = OrgAdmins(store, audit, runtimes, hooks::hooksFor) { now }
    private val outbox = MailOutbox(db, kek, MailTemplates.load()) { now }
    private var smtp: MailConfig? = MailConfig("smtp.example", 587, SmtpSecurity.STARTTLS, null, null, InternetAddress("flash@example.com"), null)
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
        MasterConsoleWeb(
            auth, store, audit, provisioner, operations, orgAdmins, MasterMail(smtp, outbox, store, audit) { now }, runtimes, delegations, PUBLIC,
            StaticAssets("master-shared-fixture"),
            monitor = MasterMonitor(store, runtimes, delegations, MasterMail(smtp, outbox, store, audit) { now }, root) { now },
        ).install(this)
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
        val r = post("/orgs", """{"displayName":"$name","slug":"$slug","maxDevices":$max,"adminEmail":"admin@$slug.example"}""")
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

    // L1 (review 2026-12-17): one address cannot keep the JVM busy with password hashes by rotating usernames.
    @Test
    fun oneAddressGetsTheHubConsolesSignInBudget() = testApplication {
        console()
        repeat(8) { i ->
            val r = client.post("/master/api/v1/session") { json("""{"username":"nobody$i","password":"$password","code":"000000"}""") }
            assertEquals(HttpStatusCode.Unauthorized, r.status, "attempt ${i + 1}")
        }
        val throttled = client.post("/master/api/v1/session") { json("""{"username":"ops","password":"$password","code":"${code()}"}""") }
        assertEquals(HttpStatusCode.TooManyRequests, throttled.status)
        assertNotNull(throttled.headers[HttpHeaders.RetryAfter])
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
    fun creatingAnOrganisationShowsTheFirstAdminsLinkOnceAndListsIt() = testApplication {
        console()
        val op = signIn()
        val created = op.create()
        val first = assertNotNull(created.firstAdmin)
        assertEquals("admin@acme.example", first.email)
        assertTrue(first.mailSent)
        assertEquals(first.link, hooks.mailed.single().params["link"])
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
        assertFalse(detail.firstAdminNeeded)
        assertEquals(listOf("admin@acme.example"), detail.admins!!.map { it.email })
        assertFalse(op.get("/orgs/${created.org.orgId}").bodyAsText().contains(first.link), "the link is shown once, at create")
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
            Triple("""{"displayName":"A","slug":"acme","maxDevices":5}""", "adminEmail", MasterStrings.EMAIL_INVALID),
            Triple("""{"displayName":"A","slug":"acme","maxDevices":5,"adminEmail":"a@b"}""", "adminEmail", MasterStrings.EMAIL_INVALID),
        )) {
            val r = op.post("/orgs", body)
            assertEquals(HttpStatusCode.BadRequest, r.status, body)
            val e = HubRestCodec.decode<MasterFieldErrorDto>(r.bodyAsText())
            assertEquals(field to message, e.field to e.message, body)
        }
        op.create()
        val taken = HubRestCodec.decode<MasterFieldErrorDto>(
            op.post("/orgs", """{"displayName":"B","slug":"acme","maxDevices":5,"adminEmail":"b@b.example"}""").bodyAsText(),
        )
        assertEquals("slug" to MasterStrings.SLUG_TAKEN, taken.field to taken.message)
        val email = HubRestCodec.decode<MasterFieldErrorDto>(
            op.post("/orgs", """{"displayName":"B","slug":"beta","maxDevices":5,"adminEmail":"Admin@Acme.example"}""").bodyAsText(),
        )
        assertEquals("adminEmail" to MasterStrings.EMAIL_TAKEN, email.field to email.message)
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
        ports.getValue(id).adminList.apply { clear(); add(AdminSummary("lena", "Lena", "owner", true, false, true, now)) }
        assertTrue(HubRestCodec.decode<MasterOrgDetailDto>(op.get("/orgs/$id").bodyAsText()).admins!!.single().locked)
        assertEquals(HttpStatusCode.NoContent, op.post("/orgs/$id/admins/lena/unlock").status)
        assertFalse(ports.getValue(id).adminList.single().locked)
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
            val r = op.post("/orgs", """{"displayName":"Org $slug","slug":"$slug","maxDevices":5,"adminEmail":"admin@$slug.example"}""")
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
        assertNull(store.consoleLoginOrg("admin@beta.example"), "discard frees the address")
        assertEquals(listOf("admin@acme.example"), hooks.mailed.map { it.to }, "the retried organisation's first admin was welcomed")
    }

    @Test
    fun theCheckedInRouteListEqualsTheRoutesTheConsoleAnswers() = testApplication {
        console()
        startApplication()
        MasterRouteList.assertMatches("console", assertNotNull(app).routeTable())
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

    // ----------------------------------------------------------------------------------------------------- administrators

    @Test
    fun anOrganisationWithoutAnAdministratorGetsItsFirstOneFromItsPage() = testApplication {
        console()
        val op = signIn()
        val id = op.create().org.orgId
        val betaId = op.create(slug = "beta").org.orgId
        ports.getValue(id).adminList.clear()
        hooks.mailed.clear()
        assertTrue(HubRestCodec.decode<MasterOrgDetailDto>(op.get("/orgs/$id").bodyAsText()).firstAdminNeeded)

        val invalid = op.post("/orgs/$id/first-admin", """{"email":"lena"}""")
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        assertTrue(invalid.bodyAsText().contains(MasterStrings.EMAIL_INVALID))
        val taken = op.post("/orgs/$id/first-admin", """{"email":"admin@beta.example"}""")
        assertEquals(HttpStatusCode.Conflict, taken.status)
        assertTrue(taken.bodyAsText().contains(MasterStrings.EMAIL_TAKEN))
        assertEquals(betaId, store.consoleLoginOrg("admin@beta.example"), "another organisation's address stays with it")
        assertEquals(emptyList(), ports.getValue(id).adminList)

        val r = op.post("/orgs/$id/first-admin", """{"email":" Lena@Acme.example "}""")
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val link = assertNotNull(HubRestCodec.decode<MasterAdminActionDto>(r.bodyAsText()).link)
        assertEquals("lena@acme.example" to true, link.email to link.mailSent)
        assertEquals(listOf(Mailed(id, "lena@acme.example", MailTemplateId.ADMIN_WELCOME, mapOf("link" to link.link))), hooks.mailed)
        assertEquals(id, store.consoleLoginOrg("lena@acme.example"))
        assertEquals("org.admin.first", audit.page(1, 0).single().action)
        assertFalse(audit.page(1, 0).single().details.contains("lena@acme.example"), "masked in the audit")
        assertFalse(HubRestCodec.decode<MasterOrgDetailDto>(op.get("/orgs/$id").bodyAsText()).firstAdminNeeded)

        val again = op.post("/orgs/$id/first-admin", """{"email":"other@acme.example"}""")
        assertEquals(HttpStatusCode.Conflict, again.status)
        assertTrue(again.bodyAsText().contains("Acme Works already has an administrator."), again.bodyAsText())
        assertNull(store.consoleLoginOrg("other@acme.example"), "a refused address is released")

        op.post("/orgs/$id/suspend", """{"reason":"x"}""")
        assertEquals(HttpStatusCode.Conflict, op.post("/orgs/$id/first-admin", """{"email":"x@acme.example"}""").status)
    }

    @Test
    fun theOperatorSendsAResetChangesAnEmailAndRemovesAnAuthenticator() = testApplication {
        console()
        val op = signIn()
        val id = op.create().org.orgId
        val betaId = op.create(slug = "beta").org.orgId
        val username = ports.getValue(id).adminList.single().username
        hooks.mailed.clear()

        val reset = op.post("/orgs/$id/admins/$username/reset")
        assertEquals(HttpStatusCode.OK, reset.status, reset.bodyAsText())
        val link = assertNotNull(HubRestCodec.decode<MasterAdminActionDto>(reset.bodyAsText()).link)
        assertTrue(link.link.contains("/#/reset/"), link.link)
        assertEquals(Mailed(id, "admin@acme.example", MailTemplateId.PASSWORD_RESET, mapOf("email" to "admin@acme.example", "link" to link.link)), hooks.mailed.single())
        assertEquals("master.admin.reset", audit.page(1, 0).single().action)
        assertEquals(HttpStatusCode.NotFound, op.post("/orgs/$id/admins/adm_nobody/reset").status)

        hooks.mailed.clear()
        val taken = op.post("/orgs/$id/admins/$username/email", """{"email":"admin@beta.example"}""")
        assertEquals(HttpStatusCode.Conflict, taken.status)
        assertEquals(betaId, store.consoleLoginOrg("admin@beta.example"))
        assertEquals("admin@acme.example", ports.getValue(id).adminList.single().email)
        assertEquals(HttpStatusCode.BadRequest, op.post("/orgs/$id/admins/$username/email", """{"email":"nope"}""").status)
        assertEquals(HttpStatusCode.NotFound, op.post("/orgs/$id/admins/adm_nobody/email", """{"email":"n@acme.example"}""").status)
        assertNull(store.consoleLoginOrg("n@acme.example"), "an unknown admin's reservation is released")

        assertEquals(HttpStatusCode.OK, op.post("/orgs/$id/admins/$username/email", """{"email":"Boss@Acme.example"}""").status)
        assertEquals("boss@acme.example", ports.getValue(id).adminList.single().email)
        assertEquals(id, store.consoleLoginOrg("boss@acme.example"))
        assertNull(store.consoleLoginOrg("admin@acme.example"), "the old address is released")
        assertEquals(
            listOf(MailTemplateId.EMAIL_CHANGED_OLD to "admin@acme.example", MailTemplateId.EMAIL_CHANGED_NEW to "boss@acme.example"),
            hooks.mailed.map { it.template to it.to },
        )
        assertEquals(ConsoleEmail.mask("boss@acme.example"), hooks.mailed.first().params["new_email_masked"])
        val changed = audit.page(1, 0).single()
        assertEquals("master.admin.email", changed.action)
        assertFalse(changed.details.contains("boss@acme.example") || changed.details.contains("admin@acme.example"), changed.details)

        hooks.mailed.clear()
        val port = ports.getValue(id)
        port.adminList[0] = port.adminList[0].copy(totpEnabled = true)
        assertEquals(HttpStatusCode.OK, op.post("/orgs/$id/admins/$username/remove-totp").status)
        assertFalse(port.adminList.single().totpEnabled)
        assertEquals(Mailed(id, "boss@acme.example", MailTemplateId.TOTP_REMOVED, mapOf("email" to "boss@acme.example")), hooks.mailed.single())
        assertEquals(HttpStatusCode.NotFound, op.post("/orgs/$id/admins/adm_nobody/remove-totp").status)

        hooks.mailOn = false
        val shown = HubRestCodec.decode<MasterAdminActionDto>(op.post("/orgs/$id/admins/$username/reset").bodyAsText())
        assertFalse(assertNotNull(shown.link).mailSent, "with mail off the operator passes the link on")

        op.post("/orgs/$id/suspend", """{"reason":"x"}""")
        assertEquals(HttpStatusCode.ServiceUnavailable, op.post("/orgs/$id/admins/$username/reset").status)
    }

    @Test
    fun theMailPageListsMaskedRowsSendsATestAndRetriesAWaitingRow() = testApplication {
        console()
        val op = signIn()
        val empty = HubRestCodec.decode<MasterMailDto>(op.get("/mail").bodyAsText())
        assertEquals(Triple(true, "smtp.example", 587), Triple(empty.configured, empty.host, empty.port))
        assertEquals(emptyList(), empty.rows)

        assertEquals(HttpStatusCode.BadRequest, op.post("/mail/test", """{"email":"nope"}""").status)
        val sent = op.post("/mail/test", """{"email":"Ops@Example.com"}""")
        assertEquals(HttpStatusCode.OK, sent.status, sent.bodyAsText())
        assertEquals("Test email sent to ops@example.com.", HubRestCodec.decode<MasterMessageDto>(sent.bodyAsText()).message)
        val page = op.get("/mail").bodyAsText()
        assertFalse(page.contains("ops@example.com"), "addresses are masked: $page")
        val row = HubRestCodec.decode<MasterMailDto>(page).rows.single()
        assertEquals(Triple("master_test", "queued", ConsoleEmail.mask("ops@example.com")), Triple(row.template, row.status, row.to))
        assertEquals("master.mail.test", audit.page(1, 0).single().action)

        now += 1000
        assertEquals(HttpStatusCode.NoContent, op.post("/mail/${row.id}/retry").status)
        assertEquals(now, HubRestCodec.decode<MasterMailDto>(op.get("/mail").bodyAsText()).rows.single().nextAttemptAtMs)
        outbox.markSent(outbox.due(1).single())
        assertEquals(HttpStatusCode.Conflict, op.post("/mail/${row.id}/retry").status, "a sent mail is not retried")
        assertEquals(HttpStatusCode.NotFound, op.post("/mail/x/retry").status)
    }

    @Test
    fun withoutSmtpTheMailPageSaysSoAndSendsNothing() = testApplication {
        smtp = null
        console()
        val op = signIn()
        val mail = HubRestCodec.decode<MasterMailDto>(op.get("/mail").bodyAsText())
        assertEquals(Triple(false, null, null), Triple(mail.configured, mail.host, mail.port))
        val r = op.post("/mail/test", """{"email":"ops@example.com"}""")
        assertEquals(HttpStatusCode.Conflict, r.status)
        assertTrue(r.bodyAsText().contains(MasterStrings.MAIL_OFF))
        assertEquals(emptyList(), outbox.recent(10))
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

    // ------------------------------------------------------------------------------------------------------------ monitoring

    @Test
    fun monitoringNeedsASignedInOperatorAndShowsEachOrganisationsHealthAndCounts() = testApplication {
        console()
        assertEquals(HttpStatusCode.Unauthorized, client.get("/master/api/v1/monitor").status)
        val op = signIn()
        val acme = op.create("acme", "Acme Works", 40).org
        op.create("beta", "Beta Ltd", 10)
        ports[acme.orgId]!!.statsAnswer = com.transfer.flash.server.tenancy.TenantStats(
            activeDevices = 7, revokedDevices = 1, onlineDevices = 3, pendingInvites = 2, waitingToJoin = 4,
            departments = 2, groups = 5, queuedMessages = 11, queuedBytes = 2048, consoleAdmins = 1,
        )

        val r = op.get("/monitor")
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val m = HubRestCodec.decode<MasterMonitorDto>(r.bodyAsText())
        assertEquals(now, m.generatedAtMs)
        assertTrue(m.host.heapMaxBytes > 0 && m.host.threads > 0 && m.host.processors > 0)
        assertEquals(listOf("acme", "beta"), m.orgs.map { it.slug }.sorted())
        val a = m.orgs.single { it.slug == "acme" }
        assertEquals("running", a.runtime)
        assertTrue(a.answers, "a running hub whose probe answers")
        assertEquals(40, a.maxDevices)
        assertEquals(7L, a.activeDevices)
        assertEquals(3, a.onlineDevices)
        assertEquals(4, a.waitingToJoin)
        assertEquals(11L, a.queuedMessages)
        assertNotNull(a.delegationValidToMs, "the delegation the master installed")
        val b = m.orgs.single { it.slug == "beta" }
        assertNull(b.activeDevices, "a hub that cannot tell shows no counts, never zeros")
        assertTrue(m.mail.configured)

        failing += "beta"
        runtimes.stop(b.orgId)
        val stopped = HubRestCodec.decode<MasterMonitorDto>(op.get("/monitor").bodyAsText()).orgs.single { it.slug == "beta" }
        assertEquals("stopped", stopped.runtime)
        assertFalse(stopped.answers)
    }

    @Test
    fun changingAnAdminsEmailToAnotherAdminInTheSameOrgKeepsTheirReservation() = testApplication {
        console()
        val op = signIn()
        val id = op.create("acme", "Acme Works", 40).org.orgId
        val port = ports.getValue(id)
        val first = port.adminList.single().username
        port.adminList += AdminSummary("adm_second", "Second", "ORG_ADMIN", false, false, false, now, email = "second@acme.example")
        assertTrue(hooks.hooksFor(id).reserveConsoleEmail("second@acme.example"))

        val conflict = op.post("/orgs/$id/admins/$first/email", """{"email":"second@acme.example"}""")
        assertEquals(HttpStatusCode.Conflict, conflict.status)
        assertEquals(id, store.consoleLoginOrg("second@acme.example"), "the other admin's login index row must stay intact")
    }

    @Test
    fun monitoringReturnsWithinTimeoutWhenOneHubStatsBlocks() = testApplication {
        console()
        val op = signIn()
        val hung = op.create("acme", "Acme Works", 40).org
        op.create("beta", "Beta Ltd", 10)
        ports[hung.orgId]!!.statsHook = {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Thread.sleep(10_000) }
            null
        }
        val started = System.nanoTime()
        val r = op.get("/monitor")
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        assertTrue(elapsedMs < 5_000, "monitoring must return near the 3 s limit, not wait 10 s (took ${elapsedMs}ms)")
        val m = HubRestCodec.decode<MasterMonitorDto>(r.bodyAsText())
        val a = m.orgs.single { it.slug == "acme" }
        val b = m.orgs.single { it.slug == "beta" }
        assertFalse(a.answers, "a hung hub shows as not answering")
        assertTrue(b.answers, "healthy hubs still answer alongside a hung one")
    }

    companion object {
        const val PUBLIC = "https://flash.example"
    }
}
