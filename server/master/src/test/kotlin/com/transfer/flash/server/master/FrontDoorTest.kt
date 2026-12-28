package com.transfer.flash.server.master

import kotlin.test.assertNotNull
import com.transfer.flash.server.http.routeTable
import io.ktor.server.application.Application
import com.transfer.flash.core.hubprotocol.certs.EcdsaVerifier
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.OrgListingEntryDto
import com.transfer.flash.core.hubprotocol.rest.OrgListingPageDto
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.http.ClientAddressResolver
import com.transfer.flash.server.http.TokenBucketLimiter
import com.transfer.flash.server.http.TrustedProxies
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.immediate
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import java.nio.file.Files
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The master's front door and its proxy rules (MASTER-MULTITENANT-PLAN §7.6; §15 M3 guards 2, 3 and 5). */
class FrontDoorTest {
    private val db = freshMasterDatabase()
    private val kek = SecretBox.ofKey(ByteArray(32) { 1 })
    private val store = MasterStore(db).also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db)
    private val failing = HashSet<String>()
    private val factory = TenantRuntimeFactory { spec ->
        if (spec.slug in failing) error("Address already in use: bind 127.0.0.1:${spec.publicPort}")
        FakeRuntime(spec.orgId, FakeRuntimes())
    }
    private val runtimes = TenantRuntimeManager(store, kek, TestMasterRole.databases(), factory, PUBLIC, 3) { OrgHooks(store, audit, it) }
    private val upstreams = ArrayList<FakeUpstream>()
    private val listingKey = FlashCrypto.generateEcKeyPair()

    @AfterTest
    fun cleanUp() {
        upstreams.forEach { runCatching { it.stop() } }
        db.close()
    }

    /** An organisation in [status] with fake hubs on its two ports, started when [running]. */
    private fun org(slug: String, status: OrgStatus = OrgStatus.ACTIVE, running: Boolean = true): Pair<FakeUpstream, FakeUpstream> {
        val org = db.immediate { conn ->
            val id = store.nextOrgId(conn)
            store.insertProvisioning(conn, id, slug, slug.uppercase(), 10, Files.createTempDirectory("org").toString()).also {
                store.insertSecrets(conn, id, kek.sealBytes("pw".toByteArray(), MasterSeal.dbPassword(id)), 1)
                store.setRootFingerprint(conn, id, "%064X".format(id))
                store.setStatus(conn, id, status)
            }
        }
        val public = FakeUpstream(org.publicPort).start().also { upstreams += it }
        val admin = FakeUpstream(org.adminPort).start().also { upstreams += it }
        if (running) runBlocking { runCatching { runtimes.start(store.org(org.orgId)!!) } }
        return public to admin
    }

    private fun ApplicationTestBuilder.door(
        trusted: List<String> = emptyList(),
        listLimiter: TokenBucketLimiter = TokenBucketLimiter(capacity = 60, refillPerSecond = 1.0),
        appLinkFingerprints: List<String> = emptyList(),
        logoLimiter: TokenBucketLimiter = TokenBucketLimiter(capacity = 120, refillPerSecond = 2.0),
    ) {
        application {
            // The in-memory test host has no TCP peer; the client is 10.0.0.5, a TLS terminator when [trusted] names it.
            val addresses = ClientAddressResolver(TrustedProxies(trusted)) { "10.0.0.5" }
            MasterFrontDoor(store, runtimes, TenantProxy(), addresses, PUBLIC, appLinkFingerprints, OrgListing(db, listingKey.private, PUBLIC), listLimiter, logoLimiter)
                .install(this)
        }
    }

    private fun ApplicationTestBuilder.wsClient(): HttpClient = createClient { install(io.ktor.client.plugins.websocket.WebSockets) }

    @Test
    fun aRequestReachesItsOrganisationsHubWithoutThePrefix() = testApplication {
        val (public, admin) = org("acme")
        door()
        val resp = client.post("/o/acme/api/v1/x?a=1&b=two") { setBody("hello") }
        assertEquals(HttpStatusCode.OK, resp.status)
        assertEquals("size=5", resp.bodyAsText())
        val seen = public.seen.single()
        assertEquals("POST", seen.method)
        assertEquals("/api/v1/x?a=1&b=two", seen.uri)
        assertEquals(listOf("/o/acme"), seen.headers["X-Forwarded-Prefix"])
        assertEquals(listOf("flash.example"), seen.headers["X-Forwarded-Host"])
        assertTrue(admin.seen.isEmpty())
        assertEquals("yes", resp.headers["X-Upstream"])
        assertNull(resp.headers["Keep-Alive"], "hop-by-hop headers are not passed back")
    }

    @Test
    fun theConsoleGoesToTheAdminPortAndManagementPathsNowhere() = testApplication {
        val (public, admin) = org("acme")
        door()
        assertEquals(HttpStatusCode.OK, client.get("/o/acme/console/api/v1/session").status)
        assertEquals("/admin/api/v1/session", admin.seen.single().uri)
        assertEquals(HttpStatusCode.OK, client.get("/o/acme/console").status)
        assertEquals("/admin", admin.seen.last().uri)
        // The canonical path has no trailing slash, but the hub tells `/admin` (a redirect to the page) from `/admin/` (the
        // page): dropping it sent the browser round in a redirect loop (found on the test server, M6-6).
        assertEquals(HttpStatusCode.OK, client.get("/o/acme/console/").status)
        assertEquals("/admin/", admin.seen.last().uri)
        assertEquals(HttpStatusCode.OK, client.get("/o/acme/console//?x=1").status)
        assertEquals("/admin/?x=1", admin.seen.last().uri)
        for (path in listOf("/o/acme/metrics", "/o/acme/health/detail", "/o/acme/health/detail/x", "/o/acme/admin/api/v1/session", "/o/acme/admin")) {
            assertEquals(HttpStatusCode.NotFound, client.get(path).status, path)
        }
        assertEquals(4, admin.seen.size)
        assertTrue(public.seen.isEmpty(), "nothing reached the public port")
        assertEquals(HttpStatusCode.OK, client.get("/o/acme/health").status, "the hub's public liveness is forwarded")
    }

    @Test
    fun aPathWithoutAnHonestReadingIsRefusedBeforeAnyHubSeesIt() = testApplication {
        val (public, admin) = org("acme")
        door()
        for (path in listOf("/o/acme/%2e%2e/metrics", "/o/acme/x/../metrics", "/o/acme/%2fmetrics", "/o/acme/x%00", "/o/acme/%252e")) {
            assertTrue(client.get(path).status.value in setOf(400, 404), path)
        }
        assertEquals(HttpStatusCode.OK, client.get("/o/acme//api/v1/hub").status, "a doubled slash is read once")
        assertEquals("/api/v1/hub", public.seen.single().uri)
        assertTrue(admin.seen.isEmpty())
    }

    @Test
    fun theForwardingHeadersAreTheFrontDoorsOwnAndNeverAppended() = testApplication {
        val (public, _) = org("acme")
        door()
        client.get("/o/acme/x") {
            header("X-Forwarded-For", "6.6.6.6")
            header("X-Forwarded-Proto", "https")
            header("X-Forwarded-Host", "evil.example")
            header("X-Forwarded-Prefix", "/o/other")
            header("Forwarded", "for=6.6.6.6")
            header("X-Real-IP", "6.6.6.6")
            header("Proxy-Authorization", "Basic eA==")
            header("Authorization", "Bearer device-token")
        }
        val h = public.seen.single().headers
        assertFalse(h.values.flatten().any { "6.6.6.6" in it || "evil.example" in it || "/o/other" in it }, h.toString())
        assertEquals(listOf("10.0.0.5"), h["X-Forwarded-For"], "the peer, replacing what the client sent")
        assertEquals(listOf("http"), h["X-Forwarded-Proto"], "the untrusted client's claim of https is not believed")
        assertNull(h["Proxy-Authorization"])
        assertNull(h["Forwarded"])
        assertEquals(listOf("Bearer device-token"), h["Authorization"], "end-to-end headers pass")
    }

    @Test
    fun aTrustedTlsTerminatorsAddressAndSchemeAreBelieved() = testApplication {
        val (public, _) = org("acme")
        door(trusted = listOf("10.0.0.5/32"))
        client.get("/o/acme/x") {
            header("X-Forwarded-For", "203.0.113.9")
            header("X-Forwarded-Proto", "https")
        }
        val h = public.seen.single().headers
        assertEquals(listOf("203.0.113.9"), h["X-Forwarded-For"])
        assertEquals(listOf("https"), h["X-Forwarded-Proto"])
    }

    @Test
    fun aRedirectIsPassedToTheClientNotFollowed() = testApplication {
        org("acme")
        door()
        val c = createClient { followRedirects = false }
        val resp = c.get("/o/acme/redirect")
        assertEquals(HttpStatusCode.Found, resp.status)
        assertEquals("/elsewhere", resp.headers["Location"])
    }

    @Test
    fun aLargeBodyIsStreamedThrough() = testApplication {
        val (public, _) = org("acme")
        door()
        val body = ByteArray(24 * 1024 * 1024) { it.toByte() }
        assertEquals("size=${body.size}", client.post("/o/acme/api/v1/files/x/chunks/0") { setBody(body) }.bodyAsText())
        assertEquals(body.size, public.seen.single().bodySize)
    }

    @Test
    fun aDeclaredLengthReachesTheHubAndTheTrailingSlashIsKept() = testApplication {
        // A hub route may refuse a body without a declared length (the logo upload answers 411): a streamed body must keep
        // the client's Content-Length rather than arrive chunked (found on the test server, M6-6).
        val (public, _) = org("acme")
        door()
        client.put("/o/acme/admin-like/x/") { setBody(ByteArray(1234)) }
        val seen = public.seen.single()
        assertEquals("/admin-like/x/", seen.uri)
        assertEquals(listOf("1234"), seen.headers["Content-Length"])
        assertNull(seen.headers["Transfer-Encoding"], "not chunked")
        assertEquals(1234, seen.bodySize)
        client.post("/o/acme/api/v1/empty") { setBody(ByteArray(0)) }
        assertEquals(0, public.seen.last().bodySize)
    }

    @Test
    fun eachOrganisationStateHasItsOwnAnswer() = testApplication {
        org("acme")
        org("paused", status = OrgStatus.SUSPENDED, running = false)
        org("halted", running = false)
        org("newco", status = OrgStatus.PROVISIONING, running = false)
        door()
        assertEquals(HttpStatusCode.OK, client.get("/o/acme/x").status)
        client.get("/o/paused/x").let {
            assertEquals(HttpStatusCode.Forbidden, it.status)
            assertTrue(it.bodyAsText().contains(MasterStrings.ORG_SUSPENDED))
        }
        client.get("/o/halted/x").let {
            assertEquals(HttpStatusCode.ServiceUnavailable, it.status)
            assertTrue(it.bodyAsText().contains("\"ERR_UNAVAILABLE\""))
            assertTrue(it.bodyAsText().contains(MasterStrings.ORG_UNAVAILABLE))
        }
        assertEquals(HttpStatusCode.NotFound, client.get("/o/newco/x").status, "an organisation still being set up is not reachable")
        assertEquals(HttpStatusCode.NotFound, client.get("/o/nobody/x").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/o/AB/x").status)
        for (path in listOf("/", "/master", "/master/api/v1/orgs", "/admin", "/api/v1/hub", "/flash-relay")) {
            assertEquals(HttpStatusCode.NotFound, client.get(path).status, path)
        }
    }

    @Test
    fun aHubThatDoesNotAnswerIs502AndTheOthersStillWork() = testApplication {
        val (dead, _) = org("acme")
        org("beta")
        door()
        dead.stop()
        client.get("/o/acme/x").let {
            assertEquals(HttpStatusCode.BadGateway, it.status)
            assertTrue(it.bodyAsText().contains(MasterStrings.ORG_UNAVAILABLE))
        }
        assertEquals(HttpStatusCode.OK, client.get("/o/beta/x").status)
    }

    @Test
    fun healthSaysDegradedWithoutNamingAnyone() = testApplication {
        org("acme")
        door()
        assertEquals("{\"status\":\"ok\"}", client.get("/health").bodyAsText())
        failing += "broken"
        org("broken")
        val health = client.get("/health")
        assertEquals(HttpStatusCode.OK, health.status)
        assertEquals("{\"status\":\"degraded\"}", health.bodyAsText())
        assertEquals(TenantState.Degraded("Address already in use: bind 127.0.0.1:${store.orgBySlug("broken")!!.publicPort}"), runtimes.state(store.orgBySlug("broken")!!.orgId))
        assertEquals(HttpStatusCode.ServiceUnavailable, client.get("/o/broken/x").status)
        assertEquals(HttpStatusCode.OK, client.get("/o/acme/x").status, "one broken hub does not affect another")
    }

    // ------------------------------------------------------------------------------------------------ WebSocket

    @Test
    fun relayFramesPassBothWaysInOrder() = testApplication {
        org("acme")
        door()
        wsClient().webSocket("/o/acme/flash-relay") {
            val sender = launch { for (i in 0 until 10_000) outgoing.send(Frame.Text("m$i")) }
            for (i in 0 until 10_000) assertEquals("m$i", (incoming.receive() as Frame.Text).readText())
            sender.join()
            val big = ByteArray(com.transfer.flash.core.hubprotocol.HubContract.MAX_FRAME_BYTES) { (it % 251).toByte() }
            outgoing.send(Frame.Binary(true, big))
            assertContentEquals(big, (incoming.receive() as Frame.Binary).readBytes())
            close(CloseReason(4001, "done"))
        }
        assertEquals(CloseReason(4001, "done"), waitForClose(upstreams.first()))
    }

    @Test
    fun aCloseFromTheHubReachesTheClientWithItsCode() = testApplication {
        org("acme")
        door()
        wsClient().webSocket("/o/acme/flash-relay") {
            outgoing.send(Frame.Text("close:4403"))
            assertEquals(CloseReason(4403, "bye"), closeReason.await())
        }
    }

    @Test
    fun aCrashedHubClosesTheClientWith1011() = testApplication {
        val (public, _) = org("acme")
        door()
        wsClient().webSocket("/o/acme/flash-relay") {
            outgoing.send(Frame.Text("ping"))
            assertEquals("ping", (incoming.receive() as Frame.Text).readText())
            public.stop()
            assertEquals(CloseReason.Codes.INTERNAL_ERROR.code, withTimeout(10_000) { closeReason.await() }?.code)
        }
    }

    @Test
    fun aClientThatGoesAwayClosesTheHubSide() = testApplication {
        org("acme")
        door()
        val c = wsClient()
        c.webSocket("/o/acme/flash-relay") {
            outgoing.send(Frame.Text("x"))
            incoming.receive()
        }
        assertEquals(CloseReason.Codes.NORMAL.code, waitForClose(upstreams.first()).code)
    }

    @Test
    fun noRelayForAnOrganisationThatIsNotRunning() = testApplication {
        org("halted", running = false)
        door()
        wsClient().webSocket("/o/halted/flash-relay") {
            assertEquals(CloseReason.Codes.TRY_AGAIN_LATER.code, closeReason.await()?.code)
        }
    }

    /** An organisation for the list only (no hub): active and keyed, with the two D-6 switches as given. */
    private fun listed(slug: String, allowed: Boolean = true, byOrg: Boolean = true) = db.immediate { conn ->
        val id = store.nextOrgId(conn)
        store.insertProvisioning(conn, id, slug, slug.uppercase(), 10, "/tmp/$slug")
        store.setRootFingerprint(conn, id, "%064X".format(id))
        store.setListingAllowed(conn, id, allowed)
        store.setListedByOrg(conn, id, byOrg)
        store.setStatus(conn, id, OrgStatus.ACTIVE)
        id
    }

    @Test
    fun theListAndOneEntryAreServedSignedAndAnUnlistedSlugLooksUnknown() = testApplication {
        listed("acme")
        listed("hidden", byOrg = false)
        door()
        val page = HubRestCodec.decode<OrgListingPageDto>(client.get("/api/v1/orgs?q=AC&limit=5").also { assertEquals(HttpStatusCode.OK, it.status) }.bodyAsText())
        assertEquals(listOf("acme"), page.entries.map { it.slug })
        assertNull(page.nextCursor)
        assertTrue(page.entries.single().verify(JdkVerifier, listingKey.public.encoded))
        val one = HubRestCodec.decode<OrgListingEntryDto>(client.get("/api/v1/orgs/acme").bodyAsText())
        assertEquals("$PUBLIC/o/acme", one.hubUrl)
        assertTrue(one.verify(JdkVerifier, listingKey.public.encoded))
        val hidden = client.get("/api/v1/orgs/hidden")
        val unknown = client.get("/api/v1/orgs/nobody")
        assertEquals(HttpStatusCode.NotFound, hidden.status)
        assertEquals(unknown.status, hidden.status)
        // Every error carries its own correlation id; apart from it the two answers are identical.
        val noId = Regex(""",?"correlationId":"[^"]*"""")
        assertEquals(noId.replace(unknown.bodyAsText(), ""), noId.replace(hidden.bodyAsText(), ""))
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/orgs/acme/extra").status)
    }

    @Test
    fun aListedLogoIsServedCacheableUnderItsHashAndAnUnlistedOneLooksMissing() = testApplication {
        val logo = TestLogo()
        val acme = listed("acme")
        val hiddenId = listed("hidden", byOrg = false)
        db.immediate { conn -> store.setLogo(conn, acme, logo.png, logo.sha256); store.setLogo(conn, hiddenId, logo.png, logo.sha256) }
        listed("plain")
        door()
        val resp = client.get("/api/v1/orgs/acme/logo")
        assertEquals(HttpStatusCode.OK, resp.status)
        assertContentEquals(logo.png, resp.readRawBytes())
        assertEquals("image/png", resp.headers["Content-Type"])
        assertEquals("\"${logo.sha256}\"", resp.headers["ETag"])
        assertEquals("public, max-age=86400", resp.headers["Cache-Control"])
        assertEquals("nosniff", resp.headers["X-Content-Type-Options"])
        val again = client.get("/api/v1/orgs/acme/logo") { header("If-None-Match", "\"${logo.sha256}\"") }
        assertEquals(HttpStatusCode.NotModified, again.status)
        assertEquals(0, again.readRawBytes().size)

        val hidden = client.get("/api/v1/orgs/hidden/logo")
        val none = client.get("/api/v1/orgs/plain/logo")
        val unknown = client.get("/api/v1/orgs/nobody/logo")
        for (r in listOf(hidden, none, unknown)) assertEquals(HttpStatusCode.NotFound, r.status)
        val noId = Regex(""",?"correlationId":"[^"]*"""")
        assertEquals(noId.replace(unknown.bodyAsText(), ""), noId.replace(hidden.bodyAsText(), ""))
    }

    @Test
    fun logosHaveTheirOwnBudgetPerClientAddress() = testApplication {
        val logo = TestLogo()
        val acme = listed("acme")
        db.immediate { conn -> store.setLogo(conn, acme, logo.png, logo.sha256) }
        door(listLimiter = TokenBucketLimiter(capacity = 1, refillPerSecond = 0.01), logoLimiter = TokenBucketLimiter(capacity = 2, refillPerSecond = 0.01))
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/orgs/acme/logo").status)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/orgs/acme/logo").status)
        val limited = client.get("/api/v1/orgs/acme/logo")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertTrue((limited.headers["Retry-After"]?.toLong() ?: 0) >= 1)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/orgs").status, "the list keeps its own budget")
    }

    @Test
    fun theCheckedInRouteListEqualsTheRoutesTheFrontDoorAnswers() = testApplication {
        var app: Application? = null
        application { app = this }
        // With an App Link fingerprint, so the conditional `/.well-known/assetlinks.json` is part of the table too.
        door(appLinkFingerprints = listOf(List(32) { "AB" }.joinToString(":")))
        startApplication()
        MasterRouteList.assertMatches("front-door", assertNotNull(app).routeTable())
    }

    @Test
    fun badListParametersAreRefusedByName() = testApplication {
        door()
        for ((query, field) in listOf("q=" + "x".repeat(65) to "q", "limit=abc" to "limit", "limit=0" to "limit", "limit=51" to "limit", "cursor=%21%21" to "cursor")) {
            val resp = client.get("/api/v1/orgs?$query")
            assertEquals(HttpStatusCode.BadRequest, resp.status, query)
            assertTrue(resp.bodyAsText().contains("The $field parameter is not valid."), query)
        }
    }

    @Test
    fun theListIsRateLimitedPerClientAddressWithRetryAfter() = testApplication {
        listed("acme")
        door(listLimiter = TokenBucketLimiter(capacity = 2, refillPerSecond = 0.01))
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/orgs").status)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/orgs/acme").status)
        val limited = client.get("/api/v1/orgs")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertTrue((limited.headers["Retry-After"]?.toLong() ?: 0) >= 1)
        assertEquals(HttpStatusCode.TooManyRequests, client.get("/api/v1/orgs/acme").status, "one budget for both routes")
    }

    private object JdkVerifier : EcdsaVerifier {
        override fun verify(publicKeySpki: ByteArray, data: ByteArray, signature: ByteArray): Boolean = runCatching {
            java.security.Signature.getInstance("SHA256withECDSA").run {
                initVerify(java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(publicKeySpki)))
                update(data)
                verify(signature)
            }
        }.getOrDefault(false)
    }

    private fun waitForClose(upstream: FakeUpstream): CloseReason {
        val deadline = System.currentTimeMillis() + 10_000
        while (upstream.closes.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return upstream.closes.single()
    }

    // L4 (review 2026-12-17): the tenant hub gets its own console cookie and never the master session.
    @Test
    fun theMasterCookieIsNeverForwardedToATenantHub() {
        assertEquals(
            "__Secure-flash_admin_acme=abc; theme=dark",
            TenantProxy.withoutMasterCookie("__Host-flash_master=secret; __Secure-flash_admin_acme=abc; theme=dark"),
        )
        assertNull(TenantProxy.withoutMasterCookie("__Host-flash_master=secret"))
    }

    companion object {
        const val PUBLIC = "https://flash.example"
    }
}
