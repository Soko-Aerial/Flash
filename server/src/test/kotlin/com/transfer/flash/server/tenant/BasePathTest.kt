package com.transfer.flash.server.tenant

import com.transfer.flash.core.common.protocol.InviteAppLink
import com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.HubServices
import com.transfer.flash.server.admin.AdminUser
import com.transfer.flash.server.admin.CsrfGuard
import com.transfer.flash.server.admin.LoginBody
import com.transfer.flash.server.admin.LoginDto
import com.transfer.flash.server.auth.InviteScope
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.invites.inviteWebRoutes
import com.transfer.flash.server.testing.PostgresTestDatabase
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.setCookie
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.uri
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.TestApplication
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.toByteArray
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * M2 §6.1/§6.1a: two real hubs published as `/o/acme` and `/o/beta` behind ONE front door that does what the master's proxy will
 * do (§7.6): strip `/o/<slug>` for public routes and map `/o/<slug>/console/...` onto the hub's `/admin/...`. The front door
 * rewrites nothing in the answers (no `Location`, no `Set-Cookie`), so every URL, redirect and cookie the browser sees here is one
 * the hub generated itself. Everything runs in process (Ktor test hosts), with a real database per hub.
 */
class BasePathTest {

    private val dirs = ArrayList<File>()
    private val hubs = ArrayList<HubServices>()
    private val apps = ArrayList<TestApplication>()

    @AfterTest
    fun cleanUp() {
        apps.forEach { runCatching { it.stop() } }
        hubs.forEach { runCatching { it.database.close() } }
        dirs.forEach { it.deleteRecursively() }
    }

    /** One organisation: its hub, what reached it, and a test client that talks to it directly (no redirects followed). */
    private inner class Tenant(val slug: String) {
        val totpSecret: String
        val hub: HubServices
        val seen = CopyOnWriteArrayList<String>()
        val direct: HttpClient

        init {
            val dir = Files.createTempDirectory("flash-tenant-$slug").toFile().also { dirs += it }
            val config = ServerConfig(
                port = 18443, adminPort = 18443, adminOnPublicPort = true, host = "127.0.0.1", dataDir = dir.path,
                tlsMode = "none", allowInsecure = true, devEmbeddedRoot = true,
                externalUrl = "http://localhost/o/$slug", publicBasePath = "/o/$slug", consoleBasePath = "/o/$slug/console",
            )
            hub = HubServices.build(PostgresTestDatabase.withDatabase(config)).also { hubs += it }
            totpSecret = hub.admins.generateTotpSecret()
            hub.admins.addAdminDirectlyForTesting(AdminUser("boss", hub.admins.hashPassword(PASSWORD), totpSecret))
            val app = TestApplication {
                application {
                    recordPaths(seen)
                    hub.engine.configureApplication(this)
                }
            }.also { apps += it }
            direct = app.createClient { followRedirects = false }
        }
    }

    private fun Application.recordPaths(into: MutableList<String>) {
        install(createApplicationPlugin("RecordPaths") { onCall { call -> into += call.request.uri } })
    }

    /** What the master's proxy will do (§7.6), and nothing more. Unknown slugs and every other path are a 404 at the front door. */
    private fun ApplicationTestBuilder.frontDoor(vararg tenants: Tenant) {
        val bySlug = tenants.associateBy { it.slug }
        suspend fun strip(call: ApplicationCall) {
            val raw = call.request.uri
            val match = Regex("^/o/([a-z0-9-]+)(/.*|\\?.*)?$").matchEntire(raw)
            val tenant = match?.let { bySlug[it.groupValues[1]] }
            if (match == null || tenant == null) {
                call.respondText("Not found.", status = HttpStatusCode.NotFound)
                return
            }
            val rest = match.groupValues[2].ifEmpty { "/" }.let { if (it.startsWith("?")) "/$it" else it }
            val target = when {
                rest == "/console" || rest.startsWith("/console/") || rest.startsWith("/console?") -> "/admin" + rest.removePrefix("/console")
                else -> rest
            }
            forward(call, tenant.direct, target)
        }
        application {
            routing {
                inviteWebRoutes(this, emptyList()) // the master serves invites at its root (§6.2)
                route("/o/{slug}") {
                    handle { strip(call) }
                    route("{...}") { handle { strip(call) } }
                }
            }
        }
    }

    private suspend fun forward(call: ApplicationCall, to: HttpClient, target: String) {
        val body = call.receiveChannel().toByteArray()
        val answer = to.request(target) {
            method = call.request.httpMethod
            call.request.headers.forEach { name, values ->
                if (name.lowercase() !in HOP_BY_HOP) values.forEach { header(name, it) }
            }
            if (body.isNotEmpty()) setBody(body)
        }
        answer.headers.forEach { name, values ->
            if (name.lowercase() !in HOP_BY_HOP && !name.equals(HttpHeaders.ContentType, ignoreCase = true)) {
                values.forEach { call.response.headers.append(name, it, safeOnly = false) }
            }
        }
        call.respondBytes(answer.bodyAsBytes(), answer.headers[HttpHeaders.ContentType]?.let(ContentType::parse), answer.status)
    }

    private fun ApplicationTestBuilder.browser(): HttpClient = createClient {
        install(HttpCookies)
        followRedirects = false
    }

    private suspend fun HttpClient.signIn(t: Tenant): LoginDto {
        val resp = post("/o/${t.slug}/console/api/v1/login") {
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody("boss", PASSWORD, t.hub.admins.generateTotp(t.totpSecret))))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val cookie = resp.setCookie().single()
        assertEquals("flash_admin_${t.slug}", cookie.name, "a tenant's own cookie name (plain http: no __Secure- prefix)")
        assertEquals("/o/${t.slug}/console/", cookie.path, "scoped to this tenant's console only")
        assertTrue(cookie.httpOnly)
        assertEquals("Strict", cookie.extensions["SameSite"])
        return HubRestCodec.decode(resp.bodyAsText())
    }

    private fun assertNeverSawThePrefix(vararg tenants: Tenant) {
        for (t in tenants) {
            assertTrue(t.seen.isNotEmpty(), "${t.slug} was reached")
            val leaked = t.seen.filter { it.startsWith("/o/") }
            assertTrue(leaked.isEmpty(), "${t.slug} received unstripped paths: $leaked")
        }
    }

    // ------------------------------------------------------------------------------------------------ public routes

    @Test
    fun theBearerGateCannotBeSkippedThroughTheFrontDoor() = testApplication {
        val acme = Tenant("acme")
        frontDoor(acme)
        val c = browser()
        assertEquals(HttpStatusCode.Unauthorized, c.get("/o/acme/api/v1/directory/members").status, "no bearer, no directory")
        assertEquals(HttpStatusCode.Unauthorized, c.get("/o/acme/api/v1/directory/members?x=1").status)
        assertEquals(HttpStatusCode.OK, c.get("/o/acme/api/v1/hub").status, "the public hub info still answers")
        assertEquals(HttpStatusCode.NotFound, c.get("/o/nobody/api/v1/hub").status, "an unknown organisation is not forwarded")
        assertNeverSawThePrefix(acme)
    }

    @Test
    fun theLandingPageUnderThePrefixLoadsItsAssetsFromThePrefix() = testApplication {
        val acme = Tenant("acme")
        frontDoor(acme)
        val c = browser()
        val token = acme.hub.enrollment!!.createInvite(
            "http://localhost/o/acme", InviteScope(department = "eng", expiry = System.currentTimeMillis() + 60_000),
        ).token
        val page = c.get("/o/acme/enroll?token=$token")
        assertEquals(HttpStatusCode.OK, page.status)
        val html = page.bodyAsText()
        for (asset in Regex("(?:href|src)=\"(enroll-assets/[^\"]+)\"").findAll(html).map { it.groupValues[1] }.toList().also { assertEquals(2, it.size) }) {
            // Relative to /o/acme/enroll, so the browser asks for /o/acme/enroll-assets/...: through the front door, to this hub.
            assertEquals(HttpStatusCode.OK, c.get("/o/acme/$asset").status, asset)
        }
        assertFalse(Regex("(?:href|src)=\"/").containsMatchIn(html), "no root-absolute link on the landing page")
        assertNeverSawThePrefix(acme)
    }

    @Test
    fun anInviteOfATenantOpensAtTheMasterRootAndCarriesTheTenantAddress() = testApplication {
        val acme = Tenant("acme")
        frontDoor(acme)
        val invite = acme.hub.enrollment!!.createInvite(
            "https://m.example/o/acme", InviteScope(expiry = System.currentTimeMillis() + 60_000),
        )
        assertTrue(invite.link.startsWith("https://m.example${InviteAppLink.ENROLL_PATH}#"), invite.link)
        assertEquals(HttpStatusCode.OK, browser().get(InviteAppLink.ENROLL_PATH).status, "the front door serves the landing page at its root")
        val parsed = assertNotNull(EnrollmentInvite.parseOrNull(invite.link))
        assertEquals("https://m.example/o/acme", parsed.serverUrl, "the fragment names the organisation, slug included")
    }

    // ------------------------------------------------------------------------------------------------ the console

    @Test
    fun theConsoleUnderThePrefixNamesItsBaseAndEveryAssetLoadsThroughThePrefix() = testApplication {
        val acme = Tenant("acme")
        frontDoor(acme)
        val c = browser()
        val shell = c.get("/o/acme/console/")
        assertEquals(HttpStatusCode.OK, shell.status)
        val html = shell.bodyAsText()
        assertTrue(html.contains("<html data-base=\"/o/acme/console\" "), "the scripts learn their base from the shell")
        assertFalse(html.contains("/admin/"), "nothing in the shell points at the hub's internal /admin/")
        val assets = Regex("\\s(?:href|src)=\"([^\"]+)\"").findAll(html).map { it.groupValues[1] }.toList()
        assertTrue(assets.size > 30, "the shell's links were read: ${assets.size}")
        for (asset in assets) {
            assertTrue(asset.startsWith("ui/"), "relative: $asset")
            assertEquals(HttpStatusCode.OK, c.get("/o/acme/console/$asset").status, asset)
        }
        // The ETag is computed over the RENDERED shell: the same file rendered for another base is another document.
        val etag = assertNotNull(shell.headers[HttpHeaders.ETag])
        val again = c.get("/o/acme/console/") { header(HttpHeaders.IfNoneMatch, etag) }
        assertEquals(HttpStatusCode.NotModified, again.status, "the rendered shell revalidates against its own tag")
        assertNeverSawThePrefix(acme)
    }

    @Test
    fun everyRedirectUnderThePrefixStaysUnderIt() = testApplication {
        val acme = Tenant("acme")
        frontDoor(acme)
        val c = browser()
        val expected = mapOf(
            "/o/acme/console" to "/o/acme/console/",
            "/o/acme/console/login" to "/o/acme/console/",
            "/o/acme/console/setup" to "/o/acme/console/#/setup",
            "/o/acme/console/dashboard" to "/o/acme/console/#/overview",
            "/o/acme/console/departments" to "/o/acme/console/#/organization",
            "/o/acme/console/groups" to "/o/acme/console/#/organization",
            "/o/acme/console/invites" to "/o/acme/console/#/invites",
            "/o/acme/console/audit" to "/o/acme/console/#/audit",
        )
        for ((from, to) in expected) {
            val r = c.get(from)
            assertEquals(HttpStatusCode.Found, r.status, from)
            assertEquals(to, r.headers[HttpHeaders.Location], from)
        }
        assertNeverSawThePrefix(acme)
    }

    @Test
    fun twoOrganisationsOnOneOriginKeepTheirOwnConsoleSessions() = testApplication {
        val acme = Tenant("acme")
        val beta = Tenant("beta")
        frontDoor(acme, beta)
        val c = browser() // ONE cookie jar, as one browser on the master's origin
        c.signIn(acme)
        c.signIn(beta)
        assertEquals(HttpStatusCode.OK, c.get("/o/acme/console/api/v1/session").status, "signing in to beta did not end acme's session")
        assertEquals(HttpStatusCode.OK, c.get("/o/beta/console/api/v1/session").status)
        assertNeverSawThePrefix(acme, beta)
    }

    @Test
    fun aWriteWithOneOrganisationsCookieAndAnothersCsrfTokenIsRefused() = testApplication {
        val acme = Tenant("acme")
        val beta = Tenant("beta")
        frontDoor(acme, beta)
        val c = browser()
        val acmeLogin = c.signIn(acme)
        val betaLogin = c.signIn(beta)
        assertNotEquals(acmeLogin.csrfToken, betaLogin.csrfToken)

        val crossed = c.post("/o/beta/console/api/v1/logout") { header(CsrfGuard.HEADER, acmeLogin.csrfToken) }
        assertEquals(HttpStatusCode.Forbidden, crossed.status, crossed.bodyAsText())
        assertEquals(HttpStatusCode.OK, c.get("/o/beta/console/api/v1/session").status, "the refused write changed nothing")

        val own = c.post("/o/beta/console/api/v1/logout") { header(CsrfGuard.HEADER, betaLogin.csrfToken) }
        assertEquals(HttpStatusCode.OK, own.status, own.bodyAsText())
        assertEquals(HttpStatusCode.Unauthorized, c.get("/o/beta/console/api/v1/session").status, "beta signed out")
        assertEquals(HttpStatusCode.OK, c.get("/o/acme/console/api/v1/session").status, "acme is untouched")
        assertNeverSawThePrefix(acme, beta)
    }

    private companion object {
        const val PASSWORD = "BossPassword123!"
        val HOP_BY_HOP = setOf("host", "content-length", "transfer-encoding", "connection", "keep-alive", "upgrade")
    }
}
