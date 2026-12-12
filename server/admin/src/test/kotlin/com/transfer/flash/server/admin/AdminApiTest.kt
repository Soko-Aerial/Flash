package com.transfer.flash.server.admin

import com.transfer.flash.server.tenancy.MasterHooks
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import com.transfer.flash.server.orgjoin.OrgJoinCreateOutcome
import com.transfer.flash.server.orgjoin.OrgJoinRequests
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.tenancy.ListingState
import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.certs.HubAuth
import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.BearerTokenStore
import com.transfer.flash.server.auth.EnrollmentService
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.auth.RevocationSigner
import com.transfer.flash.server.auth.SqliteRevocationService
import com.transfer.flash.server.http.TokenBucketLimiter
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.issue
import com.transfer.flash.server.auth.sign
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.config.ConsoleProfile
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.identity.DeviceStatus
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.tenancy.LogoBlob
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.setCookie
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.transfer.flash.server.testing.PostgresTestDatabase
import javax.imageio.ImageIO

/**
 * The administration JSON API (`/admin/api/v1`): sessions, CSRF, step-up, the audit trail and the real services behind it
 * (SEC-09/10/12/13/17, REL-16). Every test drives the real routes over the Ktor test host.
 */
class AdminApiTest {

    private val adminPassword = "BossPassword123!"

    private class Sess(val cookie: String, val csrf: String)

    private inner class Realm(
        val withAdmin: Boolean = true,
        val policy: AdminListenerPolicy = AdminListenerPolicy.Open,
        val limits: HubRateLimits = HubRateLimits.unlimited(),
        val hooks: MasterHooks = MasterHooks.None,
        /** A SIMPLE hub (§10.1): a master's tenant, signed in by email; "boss" is then `adm_boss` with [SIMPLE_EMAIL]. */
        val simple: Boolean = false,
        /** The master issues `enrol:dept_admin` to its tenants (OrgDelegations.SCOPES); the default realm does not. */
        val headScope: Boolean = false,
    ) {
        var now: Long = System.currentTimeMillis()
        val rootKey = FlashCrypto.generateEcKeyPair()
        val serverKey = FlashCrypto.generateEcKeyPair()
        val adminKey: KeyPair = FlashCrypto.generateEcKeyPair()
        val db = PostgresTestDatabase.fresh()
        val delegation: DelegationCert = DelegationCert.issue(
            rootPrivateKey = rootKey.private,
            rootPublicKey = rootKey.toBase64Spki(),
            delegatePublicKey = serverKey.toBase64Spki(),
            scopes = setOf(DelegationCert.SCOPE_ENROL_MEMBER, DelegationCert.SCOPE_ENROL_ADMIN, DelegationCert.SCOPE_REVOKE_MEMBER) +
                (if (headScope) setOf(DelegationCert.SCOPE_ENROL_DEPT_ADMIN) else emptySet()),
            validFrom = now - 60_000,
            validTo = now + 400L * 24 * 3600 * 1000,
            maxDevices = 50,
            serial = 1L,
        )
        val identities = IdentityStore.open(db)
        val revocations = SqliteRevocationService(
            db, rootKey.toBase64Spki(), RevocationSigner(serverKey.private, serverKey.toBase64Spki()) { delegation }, clock = { now },
        )
        val tokens = BearerTokenStore(revocations = revocations)
        val enrollment = EnrollmentService(rootKey.toBase64Spki(), serverKey.private, delegation, store = identities, revocations = revocations)
        val profile = if (simple) ConsoleProfile.SIMPLE else ConsoleProfile.FULL
        val admins = AdminAuthService(
            printSetupTokenToConsole = false, db = db, clock = { now }, passwordIterations = 1000,
            explicitSetupToken = SETUP_TOKEN, profile = profile,
        )
        val audit = AuditLogger(db, clock = { now })
        val directory = OrganizationDirectory.open(db)
        val stepUp = StepUpAuth(admins, identities, revocations, clock = { now })
        val config = ServerConfig(
            port = 8443, adminPort = 8444, host = "127.0.0.1", dataDir = "./test-data", tlsMode = "proxy",
            masterOrgId = if (simple) 7L else null, consoleProfile = profile,
        )
        val totpSecret = admins.generateTotpSecret()
        val orgJoin = OrgJoinRequests(db, identities, enrollment, SecretBox.ofKey(ByteArray(32) { 7 }), "https://hub.test")
        val deps = AdminApiDeps(
            web = AdminWeb(admins, externalUrl = "http://localhost", policy = policy),
            admins = admins, audit = audit, directory = directory, identities = identities, stepUp = stepUp, config = config,
            enrollment = enrollment, revocations = revocations, bearerTokens = tokens, limits = limits, clock = { now },
            masterHooks = hooks,
            orgJoin = orgJoin,
        )

        init {
            if (withAdmin && simple) {
                admins.addAdminDirectlyForTesting(AdminUser(SIMPLE_ADMIN, admins.hashPassword(adminPassword), null, email = SIMPLE_EMAIL))
                enrolAdminDevice()
            } else if (withAdmin) {
                admins.addAdminDirectlyForTesting(AdminUser("boss", admins.hashPassword(adminPassword), totpSecret))
                enrolAdminDevice()
                admins.bindDevice("boss", ADMIN_DEVICE)
            }
        }

        private fun enrolAdminDevice() {
            val issuer = FlashCrypto.generateEcKeyPair()
            identities.createInvite("tok-admin", null, "admin", emptySet(), emptySet(), now + 100_000_000, 1, now)
            identities.enroll("tok-admin", ADMIN_DEVICE, adminKey.toBase64Spki(), "Boss phone", now, 100, 1L) { serial, _ ->
                DeviceCert.issue(issuer.private, issuer.toBase64Spki(), ADMIN_DEVICE, adminKey.toBase64Spki(), "admin", null, now - 1000, now + 100_000_000, serial)
            }
        }

        fun totp(): String = admins.generateTotp(totpSecret, now / 1000)

        /** Enrols a member device through the REAL invite + enrolment service; returns its id and key. */
        fun enrolMember(id: String, token: String): KeyPair {
            val key = FlashCrypto.generateEcKeyPair()
            val proof = FlashCrypto.sign(key.private, HubAuth.enrollProofBytes(token, id, key.toBase64Spki(), enrollment.serverId))
            enrollment.enrollDevice(token, id, key.toBase64Spki(), proof, currentTimeMs = now).getOrThrow()
            return key
        }
    }

    private fun ApplicationTestBuilder.mount(r: Realm) {
        routing { adminApiRoutes(r.deps) }
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private fun HttpRequestBuilder.withSession(s: Sess?, csrf: Boolean = true, stepUp: String? = null) {
        if (s != null) header("Cookie", "flash_admin_session=${s.cookie}")
        if (s != null && csrf) header("X-CSRF-Token", s.csrf)
        header("Origin", "http://localhost")
        if (stepUp != null) header("X-Step-Up", stepUp)
    }

    private suspend fun HttpClient.login(r: Realm, code: String? = null, password: String = adminPassword): HttpResponse {
        r.now += 31_000 // a fresh TOTP step: a code is single use
        return post("/admin/api/v1/login") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody("boss", password, code ?: r.totp())))
        }
    }

    private suspend fun HttpClient.emailLogin(email: String = SIMPLE_EMAIL, password: String = adminPassword, code: String = ""): HttpResponse =
        post("/admin/api/v1/login") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(EmailLoginBody(email, password, code)))
        }

    private suspend fun HttpClient.signIn(r: Realm): Sess {
        val resp = if (r.simple) emailLogin() else login(r)
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val cookie = resp.setCookie().first { it.name == "flash_admin_session" }.value
        return Sess(cookie, HubRestCodec.decode<LoginDto>(resp.bodyAsText()).csrfToken)
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, s: Sess?, body: T, csrf: Boolean = true, stepUp: String? = null): HttpResponse =
        post("/admin/api/v1$path") {
            withSession(s, csrf, stepUp)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(body))
        }

    private suspend fun HttpClient.getA(path: String, s: Sess?): HttpResponse = get("/admin/api/v1$path") { withSession(s) }

    private suspend fun HttpClient.deleteA(path: String, s: Sess?, csrf: Boolean = true): HttpResponse =
        delete("/admin/api/v1$path") { withSession(s, csrf) }

    private suspend fun errorOf(r: HttpResponse): ErrorBody = HubRestCodec.decode(r.bodyAsText())

    /** Performs the whole step-up dance with the admin's device key and returns the challenge id to put in `X-Step-Up`. */
    private suspend fun HttpClient.stepUp(r: Realm, s: Sess, action: String, target: String, key: KeyPair = r.adminKey): String {
        val created = postJson("/stepup/challenge", s, StepUpChallengeBody(action, target))
        assertEquals(HttpStatusCode.OK, created.status, created.bodyAsText())
        val ch = HubRestCodec.decode<StepUpChallengeDto>(created.bodyAsText())
        val signature = FlashCrypto.sign(key.private, Base64.getDecoder().decode(ch.proofBytes))
        val verified = postJson("/stepup/verify", s, StepUpVerifyBody(ch.challengeId, signature))
        assertEquals(HttpStatusCode.OK, verified.status, verified.bodyAsText())
        return ch.challengeId
    }

    /** Creates a member invite through the API and enrols [id] with it; returns the device key. */
    private suspend fun HttpClient.enrolThroughApi(r: Realm, s: Sess, id: String): KeyPair {
        val created = postJson("/invites", s, InviteCreateBody())
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val dto = HubRestCodec.decode<InviteCreatedDto>(created.bodyAsText())
        return r.enrolMember(id, dto.token)
    }

    // ------------------------------------------------------------------------------------------------ sessions

    @Test
    fun everyRouteExceptSetupAndLoginRefusesARequestWithoutASession() = testApplication {
        val r = Realm()
        mount(r)
        for (path in listOf("/session", "/overview", "/devices", "/invites", "/revocations", "/delegation", "/settings", "/departments", "/groups", "/join-requests", "/admins", "/sessions", "/audit", "/audit/verify", "/audit/export", "/audit/head")) {
            val resp = client.get("/admin/api/v1$path")
            assertEquals(HttpStatusCode.Unauthorized, resp.status, path)
            assertEquals("ERR_AUTH", errorOf(resp).code, path)
        }
        assertEquals(HttpStatusCode.Unauthorized, client.postJson("/invites", null, InviteCreateBody()).status)
        assertEquals(HttpStatusCode.Unauthorized, client.postJson("/stepup/challenge", null, StepUpChallengeBody("device.revoke", "x")).status)
        // the public ones answer
        assertEquals(HttpStatusCode.OK, client.get("/admin/api/v1/setup/status").status)
    }

    @Test
    fun loginNeedsThePasswordAndAFreshCodeAndSetsAHardenedCookie() = testApplication {
        val r = Realm()
        mount(r)
        val wrongCode = client.login(r, code = "000000")
        assertEquals(HttpStatusCode.Unauthorized, wrongCode.status)
        assertNull(wrongCode.setCookie().firstOrNull { it.name == "flash_admin_session" })
        assertEquals(HttpStatusCode.Unauthorized, client.login(r, password = "not the password").status)

        val ok = client.login(r)
        assertEquals(HttpStatusCode.OK, ok.status)
        val cookie = ok.setCookie().first { it.name == "flash_admin_session" }
        assertTrue(cookie.httpOnly)
        assertEquals("Strict", cookie.extensions["SameSite"])
        assertEquals("/admin", cookie.path)
        val body = ok.bodyAsText()
        assertFalse(body.contains(adminPassword) || body.contains(r.totpSecret) || body.contains("pbkdf2"), "the login answer carries no secret")
    }

    @Test
    fun aTotpCodeCannotBeUsedForASecondLogin() = testApplication {
        val r = Realm()
        mount(r)
        r.now += 31_000
        val code = r.totp()
        suspend fun attempt() = client.post("/admin/api/v1/login") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody("boss", adminPassword, code)))
        }
        assertEquals(HttpStatusCode.OK, attempt().status)
        assertEquals(HttpStatusCode.Unauthorized, attempt().status, "replaying the same code must fail")
    }

    @Test
    fun aLoginPostedFromAnotherSiteIsRefused() = testApplication {
        val r = Realm()
        mount(r)
        r.now += 31_000
        val resp = client.post("/admin/api/v1/login") {
            header("Origin", "https://evil.example")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody("boss", adminPassword, r.totp())))
        }
        assertEquals(HttpStatusCode.Forbidden, resp.status)
        assertEquals("ERR_CSRF", errorOf(resp).code)
        val fetch = client.post("/admin/api/v1/login") {
            header("Sec-Fetch-Site", "cross-site")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody("boss", adminPassword, r.totp())))
        }
        assertEquals(HttpStatusCode.Forbidden, fetch.status)
    }

    @Test
    fun theLoginAttemptIsCountedBeforeThePasswordIsChecked() = testApplication {
        val r = Realm()
        mount(r)
        // 5 failures lock the account: the right credentials are then refused too (HTTP 429), and the attempt is audited.
        repeat(AdminAuthService.MAX_FAILED_ATTEMPTS) { assertEquals(HttpStatusCode.Unauthorized, client.login(r, password = "wrong-$it").status) }
        val locked = client.login(r)
        assertEquals(HttpStatusCode.TooManyRequests, locked.status)
        assertNotNull(locked.headers["Retry-After"])
        assertTrue(r.audit.query(AuditFilter(actionPrefix = "admin.login.")).isNotEmpty())
    }

    @Test
    fun loginIsRateLimitedPerClientAddress() = testApplication {
        val r = Realm(limits = HubRateLimits(adminLogin = TokenBucketLimiter(2, 0.001, clock = { 0L })))
        mount(r)
        assertNotEquals(HttpStatusCode.TooManyRequests, client.login(r, code = "000000").status)
        assertNotEquals(HttpStatusCode.TooManyRequests, client.login(r, code = "000000").status)
        val third = client.login(r, code = "000000")
        assertEquals(HttpStatusCode.TooManyRequests, third.status)
        assertEquals("ERR_RATE_LIMIT", errorOf(third).code)
    }

    @Test
    fun aRequestBodyOverTheCapIsRefusedWith413() = testApplication {
        val r = Realm()
        mount(r)
        val resp = client.post("/admin/api/v1/login") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody("{\"username\":\"boss\",\"password\":\"" + "x".repeat(70_000) + "\",\"code\":\"1\"}")
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, resp.status)
    }

    @Test
    fun logoutEndsTheSessionOnTheServer() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.OK, client.getA("/session", s).status)
        assertEquals(HttpStatusCode.OK, client.postJson("/logout", s, OkDto()).status)
        assertEquals(HttpStatusCode.Unauthorized, client.getA("/session", s).status, "the old cookie is dead server-side, not just cleared")
    }

    // ------------------------------------------------------------------------------------------------ CSRF

    @Test
    fun aStateChangingCallNeedsTheSessionsCsrfTokenAndASameSiteOrigin() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        // no token
        val missing = client.postJson("/invites", s, InviteCreateBody(), csrf = false)
        assertEquals(HttpStatusCode.Forbidden, missing.status)
        assertEquals("ERR_CSRF", errorOf(missing).code)
        // somebody else's token
        val wrong = client.post("/admin/api/v1/invites") {
            header("Cookie", "flash_admin_session=${s.cookie}")
            header("X-CSRF-Token", "0".repeat(s.csrf.length))
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(InviteCreateBody()))
        }
        assertEquals(HttpStatusCode.Forbidden, wrong.status)
        // the right token from the wrong origin
        val foreign = client.post("/admin/api/v1/invites") {
            header("Cookie", "flash_admin_session=${s.cookie}")
            header("X-CSRF-Token", s.csrf)
            header("Origin", "https://evil.example")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(InviteCreateBody()))
        }
        assertEquals(HttpStatusCode.Forbidden, foreign.status)
        val fetchSite = client.post("/admin/api/v1/invites") {
            header("Cookie", "flash_admin_session=${s.cookie}")
            header("X-CSRF-Token", s.csrf)
            header("Sec-Fetch-Site", "cross-site")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(InviteCreateBody()))
        }
        assertEquals(HttpStatusCode.Forbidden, fetchSite.status)
        assertEquals(0, r.identities.listInvites(100).count { it.createdBy == "boss" }, "none of the refused calls created an invite")
        // and the legitimate one works
        assertEquals(HttpStatusCode.Created, client.postJson("/invites", s, InviteCreateBody()).status)
        // a safe method needs no token
        assertEquals(HttpStatusCode.OK, client.get("/admin/api/v1/overview") { header("Cookie", "flash_admin_session=${s.cookie}") }.status)
    }

    @Test
    fun theConsoleDoesNotExistOnTheOtherListener() = testApplication {
        val r = Realm(policy = AdminListenerPolicy(publicPort = 8443, adminPort = 8444, adminOnPublicPort = false))
        mount(r)
        for (path in listOf("/setup/status", "/session", "/overview", "/audit")) {
            assertEquals(HttpStatusCode.NotFound, client.get("/admin/api/v1$path").status, path)
        }
        assertEquals(HttpStatusCode.NotFound, client.login(r).status, "not even a login is answered")
    }

    // ------------------------------------------------------------------------------------------------ SIMPLE profile (M6, §10.1)

    /** One step-up-guarded route of §10.1a that stays in SIMPLE, with a request that reaches its step-up check on FULL. */
    private class Guarded(val name: String, val call: suspend HttpClient.(Realm, Sess, String?) -> HttpResponse)

    private val guardedRoutes: List<Guarded> = listOf(
        Guarded("revoke a device") { r, s, up -> enrolThroughApi(r, s, "dev-revoke"); postJson("/devices/dev-revoke/revoke", s, RevokeBody("lost"), stepUp = up) },
        Guarded("unrevoke a device") { r, s, up ->
            enrolThroughApi(r, s, "dev-unrevoke")
            r.revocations.revokeDevice("dev-unrevoke", "lost", "test")
            postJson("/devices/dev-unrevoke/unrevoke", s, OkDto(), stepUp = up)
        },
        Guarded("move a device") { r, s, up ->
            enrolThroughApi(r, s, "dev-move")
            put("/admin/api/v1/devices/dev-move") {
                withSession(s, stepUp = up)
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(DeviceUpdateBody(department = null, moveToDepartment = true)))
            }
        },
        Guarded("replace a device") { r, s, up -> enrolThroughApi(r, s, "dev-replace"); postJson("/devices/dev-replace/replace", s, DeviceReplaceBody(), stepUp = up) },
        Guarded("invite an administrator device") { _, s, up -> postJson("/invites", s, InviteCreateBody(role = "admin"), stepUp = up) },
        Guarded("change a setting") { _, s, up ->
            put("/admin/api/v1/settings") {
                withSession(s, stepUp = up)
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(SettingChangeBody(SETTING_USES, "3")))
            }
        },
        Guarded("list the organisation") { _, s, up -> putOrg("/listing", s, """{"listed":true}""", up) },
        Guarded("write the organisation's line") { _, s, up -> putOrg("/description", s, HubRestCodec.encode(OrgDescriptionBody("Builders")), up) },
    )

    @Test
    fun everyStepUpRouteThatStaysDemandsAConfirmationOnAFullHub() = testApplication {
        val r = Realm(hooks = RecordingHooks())
        mount(r)
        val s = client.signIn(r)
        for (route in guardedRoutes) {
            val refused = route.call(client, r, s, null)
            assertEquals(HttpStatusCode.Forbidden, refused.status, "FULL ${route.name}: ${refused.bodyAsText()}")
            assertEquals("ERR_STEP_UP", errorOf(refused).code, "FULL ${route.name}")
        }
    }

    @Test
    fun everyStepUpRouteThatStaysNeedsNoConfirmationOnASimpleHubAndIsStillAudited() = testApplication {
        val r = Realm(hooks = RecordingHooks(), simple = true)
        mount(r)
        val s = client.signIn(r)
        for (route in guardedRoutes) {
            val done = route.call(client, r, s, null)
            assertTrue(done.status.value in 200..299, "SIMPLE ${route.name} needs no confirmation: ${done.status} ${done.bodyAsText()}")
        }
        for (action in listOf("device.revoke", "device.unrevoke", "device.replace", "invite.create", "settings.change", "org.listing")) {
            assertTrue(r.audit.query(AuditFilter(actionPrefix = action)).isNotEmpty(), "SIMPLE still audits $action")
        }
        assertTrue(r.audit.query(AuditFilter(actionPrefix = "stepup")).isEmpty(), "and records no confirmation")
    }

    @Test
    fun aSimpleHubAnswers404OnEveryFullOnlyRoute() = testApplication {
        val r = Realm(simple = true)
        mount(r)
        val s = client.signIn(r)
        val code = FreshCodeBody("123456")
        val refused: List<Pair<String, suspend () -> HttpResponse>> = listOf(
            "GET /setup/status" to { client.get("/admin/api/v1/setup/status") },
            "POST /setup/begin" to { client.postJson("/setup/begin", null, SetupBeginBody(SETUP_TOKEN)) },
            "POST /setup/complete" to { client.postJson("/setup/complete", null, SetupCompleteBody("x", SETUP_TOKEN, "boss", adminPassword, "123456")) },
            "POST /stepup/challenge" to { client.postJson("/stepup/challenge", s, StepUpChallengeBody(StepUpActions.REVOKE_DEVICE, "x")) },
            "POST /stepup/verify" to { client.postJson("/stepup/verify", s, StepUpVerifyBody("x", "AA==")) },
            "GET /stepup/{id}" to { client.getA("/stepup/x", s) },
            "POST /delegation" to { client.postJson("/delegation", s, r.delegation) },
            "POST /delegation/reload" to { client.postJson("/delegation/reload", s, OkDto()) },
            "POST /revocations/install" to { client.post("/admin/api/v1/revocations/install") { withSession(s); contentType(ContentType.Application.Json); setBody("{}") } },
            "POST /revocations/serial" to { client.postJson("/revocations/serial", s, RevokeSerialBody(1)) },
            "POST /admins/{u}/password" to { client.postJson("/admins/$SIMPLE_ADMIN/password", s, PasswordResetBody(adminPassword)) },
            "POST /admins/{u}/totp-reset" to { client.postJson("/admins/$SIMPLE_ADMIN/totp-reset", s, OkDto()) },
            "POST /admins/{u}/disable" to { client.postJson("/admins/$SIMPLE_ADMIN/disable", s, OkDto()) },
            "POST /admins/{u}/enable" to { client.postJson("/admins/$SIMPLE_ADMIN/enable", s, OkDto()) },
            "POST /admins/me/password" to { client.postJson("/admins/me/password", s, PasswordChangeBody(adminPassword, "another-password-1")) },
            "POST /admins/me/recovery-codes" to { client.postJson("/admins/me/recovery-codes", s, code) },
            "POST /admins/me/console-key" to { client.post("/admin/api/v1/admins/me/console-key") { withSession(s); contentType(ContentType.Application.Json); setBody("{}") } },
            "POST /admins/me/device" to { client.postJson("/admins/me/device", s, BindDeviceBody(ADMIN_DEVICE, "123456")) },
            "POST /admins/me/approver" to { client.post("/admin/api/v1/admins/me/approver") { withSession(s); contentType(ContentType.Application.Json); setBody("{}") } },
            "POST /admins/me/approver/remove" to { client.post("/admin/api/v1/admins/me/approver/remove") { withSession(s); contentType(ContentType.Application.Json); setBody("{}") } },
        )
        for ((name, request) in refused) {
            val resp = request()
            assertEquals(HttpStatusCode.NotFound, resp.status, "$name on SIMPLE: ${resp.bodyAsText()}")
        }
        assertEquals(SIMPLE_EMAIL, r.admins.getAdmin(SIMPLE_ADMIN)!!.email, "nothing changed the administrator")
        assertTrue(r.admins.verifyPassword(adminPassword, r.admins.getAdmin(SIMPLE_ADMIN)!!.passwordHash))
    }

    @Test
    fun aFullHubAnswers404OnTheSimpleAccountRoutesAndRefusesAnEmailSignIn() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.NotFound, client.postJson("/account/password", s, AccountPasswordBody(adminPassword, "another-password-1")).status)
        for (path in listOf("/account/totp/enable", "/account/totp/confirm", "/account/totp/disable")) {
            assertEquals(HttpStatusCode.NotFound, client.postJson(path, s, FreshCodeBody("123456")).status, path)
        }
        assertEquals(HttpStatusCode.BadRequest, client.emailLogin("boss@example.com").status, "a FULL hub reads only its own sign-in body")
        assertTrue(r.admins.verifyPassword(adminPassword, r.admins.getAdmin("boss")!!.passwordHash))
    }

    @Test
    fun aSimpleAdministratorSignsInByEmailAndTheCodeIsAskedOnlyOnceTurnedOn() = testApplication {
        val r = Realm(simple = true)
        mount(r)
        assertEquals(HttpStatusCode.BadRequest, client.login(r).status, "a SIMPLE hub reads only the email sign-in body")
        val wrong = client.emailLogin(password = "not the password")
        assertEquals(HttpStatusCode.Unauthorized, wrong.status)
        val wrongBody = errorOf(wrong)
        assertEquals(SimpleConsoleText.LOGIN_FAILED, wrongBody.message)
        val unknown = client.emailLogin(email = "nobody@example.com")
        assertEquals(wrong.status, unknown.status)
        assertEquals(wrongBody, errorOf(unknown).copy(correlationId = wrongBody.correlationId), "an unknown address answers the same")

        val s = client.signIn(r)
        val session = HubRestCodec.decode<SessionDto>(client.getA("/session", s).bodyAsText())
        assertEquals(SIMPLE_EMAIL, session.email)
        assertFalse(session.totpEnabled)

        val enrolment = HubRestCodec.decode<TotpEnrolmentDto>(client.postJson("/account/totp/enable", s, OkDto()).bodyAsText())
        assertTrue(enrolment.qrSvg.startsWith("<svg"))
        assertFalse(r.admins.getAdmin(SIMPLE_ADMIN)!!.totpEnabled, "nothing is stored before a code confirms the seed")
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/account/totp/confirm", s, FreshCodeBody("000000")).status)
        r.now += 31_000
        assertEquals(HttpStatusCode.OK, client.postJson("/account/totp/confirm", s, FreshCodeBody(r.admins.generateTotp(enrolment.secret, r.now / 1000))).status)
        assertEquals(HttpStatusCode.Conflict, client.postJson("/account/totp/enable", s, OkDto()).status)

        val asked = client.emailLogin()
        assertEquals(HttpStatusCode.Unauthorized, asked.status)
        val askedBody = errorOf(asked)
        assertEquals(ERR_TOTP_REQUIRED, askedBody.code)
        assertEquals(SimpleConsoleText.CODE_NEEDED, askedBody.message)
        assertEquals(SimpleConsoleText.CODE_WRONG, errorOf(client.emailLogin(code = "000000")).message)
        r.now += 31_000
        val code = r.admins.generateTotp(enrolment.secret, r.now / 1000)
        assertEquals(HttpStatusCode.OK, client.emailLogin(code = code).status)
        assertEquals(HttpStatusCode.Unauthorized, client.emailLogin(code = code).status, "a code is used once")

        r.now += 31_000
        val off = client.postJson("/account/totp/disable", s, FreshCodeBody(r.admins.generateTotp(enrolment.secret, r.now / 1000)))
        assertEquals(HttpStatusCode.OK, off.status, off.bodyAsText())
        assertEquals(HttpStatusCode.OK, client.emailLogin().status)
        assertTrue(r.audit.query(AuditFilter(actionPrefix = "admin.totp")).size >= 2)
        assertNotNull(r.admins.getAdmin(SIMPLE_ADMIN)!!.lastLoginAtMs)
    }

    @Test
    fun aSimpleAdministratorChangesTheirPasswordUnderTheTwelveCharacterRule() = testApplication {
        val r = Realm(simple = true)
        mount(r)
        val s = client.signIn(r)
        val short = client.postJson("/account/password", s, AccountPasswordBody(adminPassword, "eleven-char"))
        assertEquals(HttpStatusCode.BadRequest, short.status)
        assertEquals(SimpleConsoleText.PASSWORD_RULE, errorOf(short).message)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/account/password", s, AccountPasswordBody(adminPassword, "x".repeat(129))).status)
        val wrong = client.postJson("/account/password", s, AccountPasswordBody("not the password", "twelve-chars"))
        assertEquals(HttpStatusCode.Forbidden, wrong.status)
        assertEquals(SimpleConsoleText.CURRENT_PASSWORD_WRONG, errorOf(wrong).message)
        assertEquals(HttpStatusCode.OK, client.postJson("/account/password", s, AccountPasswordBody(adminPassword, "twelve-chars")).status)
        assertEquals(HttpStatusCode.Unauthorized, client.getA("/session", s).status, "every session ended")
        assertEquals(HttpStatusCode.OK, client.emailLogin(password = "twelve-chars").status)
    }

    @Test
    fun theSimpleAdminListShowsEmailAuthenticatorAndLastSignIn() = testApplication {
        val r = Realm(simple = true)
        mount(r)
        val s = client.signIn(r)
        val admin = HubRestCodec.decode<List<AdminDto>>(client.getA("/admins", s).bodyAsText()).single()
        assertEquals(SIMPLE_EMAIL, admin.email)
        assertFalse(admin.totpEnabled)
        assertEquals(r.now, admin.lastLoginMs)
    }

    // ------------------------------------------------------------------------------------------------ step-up

    @Test
    fun revokingADeviceNeedsAConfirmationFromTheAdministratorsDeviceAndIsSingleUse() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        client.enrolThroughApi(r, s, "radio-01")
        val principal = HubPrincipal("radio-01", "member", null, r.identities.device("radio-01")!!.serial)
        val token = r.tokens.issue(principal, r.now).first
        assertNotNull(r.tokens.resolve(token, r.now))

        // 1. no confirmation: refused, nothing changes
        val bare = client.postJson("/devices/radio-01/revoke", s, RevokeBody("lost"))
        assertEquals(HttpStatusCode.Forbidden, bare.status)
        assertEquals("ERR_STEP_UP", errorOf(bare).code)
        assertEquals(DeviceStatus.ACTIVE, r.identities.device("radio-01")!!.status)
        assertNotNull(r.tokens.resolve(token, r.now))

        // 2. a confirmation for ANOTHER target does not open this door
        val other = client.stepUp(r, s, StepUpActions.REVOKE_DEVICE, "radio-99")
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/devices/radio-01/revoke", s, RevokeBody("lost"), stepUp = other).status)

        // 3. a confirmation for the right action but made up
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/devices/radio-01/revoke", s, RevokeBody("lost"), stepUp = "made-up-id").status)

        // 4. the real thing
        val good = client.stepUp(r, s, StepUpActions.REVOKE_DEVICE, "radio-01")
        val done = client.postJson("/devices/radio-01/revoke", s, RevokeBody("lost"), stepUp = good)
        assertEquals(HttpStatusCode.OK, done.status, done.bodyAsText())
        assertEquals(DeviceStatus.REVOKED, r.identities.device("radio-01")!!.status)
        assertTrue(r.revocations.isRevoked(principal.certSerial, "radio-01"))
        assertNull(r.tokens.resolve(token, r.now), "the bearer token of a revoked device stops working at once")
        assertTrue(r.audit.query(AuditFilter(actionPrefix = "device.revoke")).isNotEmpty())

        // 5. single use: the same confirmation does not revoke a second time or anything else
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/devices/radio-01/unrevoke", s, OkDto(), stepUp = good).status)
    }

    @Test
    fun aSignatureFromAnyOtherKeyDoesNotConfirmAnything() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        client.enrolThroughApi(r, s, "radio-01")
        val created = client.postJson("/stepup/challenge", s, StepUpChallengeBody(StepUpActions.REVOKE_DEVICE, "radio-01"))
        val ch = HubRestCodec.decode<StepUpChallengeDto>(created.bodyAsText())
        val attacker = FlashCrypto.generateEcKeyPair()
        val forged = FlashCrypto.sign(attacker.private, Base64.getDecoder().decode(ch.proofBytes))
        val verified = client.postJson("/stepup/verify", s, StepUpVerifyBody(ch.challengeId, forged))
        assertEquals(HttpStatusCode.Forbidden, verified.status)
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/devices/radio-01/revoke", s, RevokeBody("x"), stepUp = ch.challengeId).status)
        assertEquals(DeviceStatus.ACTIVE, r.identities.device("radio-01")!!.status)
    }

    @Test
    fun anAdministratorWithoutAnEnrolledDeviceCannotStartAConfirmation() = testApplication {
        val r = Realm()
        mount(r)
        r.admins.bindDevice("boss", null)
        val s = client.signIn(r)
        val resp = client.postJson("/stepup/challenge", s, StepUpChallengeBody(StepUpActions.REVOKE_DEVICE, "radio-01"))
        assertEquals(HttpStatusCode.BadRequest, resp.status)
        assertFalse(client.getA("/session", s).bodyAsText().contains("\"stepUpAvailable\":true"))
    }

    @Test
    fun unrevokeIsGatedByTheSameConfirmation() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        client.enrolThroughApi(r, s, "radio-01")
        val id = client.stepUp(r, s, StepUpActions.REVOKE_DEVICE, "radio-01")
        assertEquals(HttpStatusCode.OK, client.postJson("/devices/radio-01/revoke", s, RevokeBody("x"), stepUp = id).status)
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/devices/radio-01/unrevoke", s, OkDto()).status)
        val again = client.stepUp(r, s, StepUpActions.UNREVOKE_DEVICE, "radio-01")
        assertEquals(HttpStatusCode.OK, client.postJson("/devices/radio-01/unrevoke", s, OkDto(), stepUp = again).status)
        // Lifting the revocation frees the ID; the old certificate stays dead, so the device must enrol again with a new invite.
        assertEquals(DeviceStatus.UNENROLLED, r.identities.device("radio-01")!!.status)
        assertFalse(r.revocations.isRevoked(null, "radio-01"))
        assertTrue(r.revocations.isRevoked(r.identities.serialsOf("radio-01").first(), "elsewhere"))
    }

    @Test
    fun aRevokedAdministratorDeviceCannotConfirmAnything() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        r.revocations.revokeDevice(ADMIN_DEVICE, "lost", "root")
        val resp = client.postJson("/stepup/challenge", s, StepUpChallengeBody(StepUpActions.REVOKE_DEVICE, "radio-01"))
        assertEquals(HttpStatusCode.BadRequest, resp.status)
    }

    // ------------------------------------------------------------------------------------------------ setup

    @Test
    fun setupBeginNeedsTheSetupTokenAndNeverEvictsAPendingSetup() = testApplication {
        val r = Realm(withAdmin = false)
        mount(r)
        suspend fun beginWith(token: String?) = client.post("/admin/api/v1/setup/begin") {
            header("Origin", "http://localhost")
            if (token != null) {
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(SetupBeginBody(token)))
            }
        }
        assertEquals(HttpStatusCode.BadRequest, beginWith(null).status, "no body, no QR")
        assertEquals(HttpStatusCode.Forbidden, beginWith("not-the-setup-token").status, "a wrong token gets no QR and no slot")

        // 16 slots, then a refusal; the first setup is still completable (it was not evicted by the 17th attempt).
        val first = HubRestCodec.decode<SetupBeginDto>(beginWith(SETUP_TOKEN).bodyAsText())
        repeat(15) { assertEquals(HttpStatusCode.OK, beginWith(SETUP_TOKEN).status) }
        assertEquals(HttpStatusCode.Conflict, beginWith(SETUP_TOKEN).status, "a full table refuses instead of evicting")
        val done = client.post("/admin/api/v1/setup/complete") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SetupCompleteBody(first.setupId, SETUP_TOKEN, "owner", "A-long-owner-password", r.admins.generateTotp(first.totpSecret, r.now / 1000))))
        }
        assertEquals(HttpStatusCode.Created, done.status, done.bodyAsText())
    }

    @Test
    fun theAnonymousSetupStatusRevealsOnlyWhetherSetupIsOpen() = testApplication {
        val r = Realm(withAdmin = true)
        mount(r)
        val text = client.get("/admin/api/v1/setup/status").bodyAsText()
        val status = HubRestCodec.decode<SetupStatusDto>(text)
        assertFalse(status.setupOpen)
        assertFalse(status.hasAdmins, "whether an administrator exists is not for an anonymous caller")
        assertEquals("", status.delegationStatus, "nor is the delegation state")
        assertFalse(text.contains("ACTIVE") || text.contains("AWAITING"), text)
    }

    @Test
    fun firstRunSetupNeedsTheTokenAndNeverReopens() = testApplication {
        val r = Realm(withAdmin = false)
        mount(r)
        val status = HubRestCodec.decode<SetupStatusDto>(client.get("/admin/api/v1/setup/status").bodyAsText())
        assertTrue(status.setupOpen)
        assertFalse(status.hasAdmins)

        suspend fun begin() = client.post("/admin/api/v1/setup/begin") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SetupBeginBody(SETUP_TOKEN)))
        }
        val begun = HubRestCodec.decode<SetupBeginDto>(begin().bodyAsText())
        suspend fun complete(token: String, code: String) = client.post("/admin/api/v1/setup/complete") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SetupCompleteBody(begun.setupId, token, "owner", "A-long-owner-password", code)))
        }
        val wrongToken = complete("not-the-setup-token", r.admins.generateTotp(begun.totpSecret, r.now / 1000))
        assertEquals(HttpStatusCode.Forbidden, wrongToken.status)
        assertFalse(r.admins.hasAdmins(), "a wrong token creates nothing")

        val fresh = HubRestCodec.decode<SetupBeginDto>(begin().bodyAsText())
        val ok = client.post("/admin/api/v1/setup/complete") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SetupCompleteBody(fresh.setupId, SETUP_TOKEN, "owner", "A-long-owner-password", r.admins.generateTotp(fresh.totpSecret, r.now / 1000))))
        }
        assertEquals(HttpStatusCode.Created, ok.status, ok.bodyAsText())
        assertEquals(10, HubRestCodec.decode<SetupCompleteDto>(ok.bodyAsText()).recoveryCodes.size)
        assertTrue(r.admins.hasAdmins())

        // never again, whatever is presented
        assertEquals(HttpStatusCode.Conflict, begin().status)
        assertFalse(HubRestCodec.decode<SetupStatusDto>(client.get("/admin/api/v1/setup/status").bodyAsText()).setupOpen)
        val second = client.post("/admin/api/v1/setup/complete") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SetupCompleteBody(fresh.setupId, SETUP_TOKEN, "intruder", "A-long-intruder-password", "123456")))
        }
        assertTrue(second.status == HttpStatusCode.Forbidden || second.status == HttpStatusCode.Conflict)
        assertNull(r.admins.getAdmin("intruder"))
    }

    // ------------------------------------------------------------------------------------------------ invites

    @Test
    fun anInviteMadeInTheConsoleIsTheRealOneAndItsSecretIsShownOnce() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        val created = client.postJson("/invites", s, InviteCreateBody(role = "member", maxUses = 2, ttlMinutes = 60, note = "Sgt Mensah"))
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val dto = HubRestCodec.decode<InviteCreatedDto>(created.bodyAsText())
        assertEquals(dto.token, com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite.parseOrNull(dto.link)?.token)
        assertTrue(dto.qrSvg.contains("<svg"))
        assertEquals(2, dto.invite.maxUses)

        // the list never shows the secret again
        val listed = client.getA("/invites", s).bodyAsText()
        assertTrue(listed.contains(dto.invite.inviteId))
        assertFalse(listed.contains(dto.token), "the token is not retrievable after creation")

        // it is the registry the enrolment endpoint uses (REL-16: no second invite map)
        r.enrolMember("radio-a", dto.token)
        assertEquals(1, HubRestCodec.decode<List<InviteDto>>(client.getA("/invites", s).bodyAsText()).first { it.inviteId == dto.invite.inviteId }.uses)

        // revoke -> no further enrolment
        val revoked = client.postJson("/invites/${dto.invite.inviteId}/revoke", s, OkDto())
        assertEquals(HttpStatusCode.OK, revoked.status)
        assertEquals("REVOKED", HubRestCodec.decode<InviteDto>(revoked.bodyAsText()).state)
        val key = FlashCrypto.generateEcKeyPair()
        val proof = FlashCrypto.sign(key.private, HubAuth.enrollProofBytes(dto.token, "radio-b", key.toBase64Spki(), r.enrollment.serverId))
        assertTrue(r.enrollment.enrollDevice(dto.token, "radio-b", key.toBase64Spki(), proof, currentTimeMs = r.now).isFailure)
    }

    @Test
    fun anInviteThatMakesAnAdministratorDeviceNeedsAConfirmation() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        val bare = client.postJson("/invites", s, InviteCreateBody(role = "admin"))
        assertEquals(HttpStatusCode.Forbidden, bare.status)
        assertEquals("ERR_STEP_UP", errorOf(bare).code)
        val ok = client.stepUp(r, s, StepUpActions.ADMIN_CREATE, "invite:admin")
        assertEquals(HttpStatusCode.Created, client.postJson("/invites", s, InviteCreateBody(role = "admin"), stepUp = ok).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/invites", s, InviteCreateBody(role = "root")).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/invites", s, InviteCreateBody(maxUses = 0)).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/invites", s, InviteCreateBody(department = "no-such-department")).status)
    }

    @Test
    fun bulkInvitesAreMadeFromACsvAndBounded() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        r.directory.createDepartment("dept-gh", "Ghana", emptyList(), isOrgAdmin = true)
        val resp = client.postJson("/invites/bulk", s, BulkInviteBody("name,department\nSgt Mensah,dept-gh\nCpl Owusu\n,\nBad Dept,nope\n"))
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        val rows = HubRestCodec.decode<BulkInviteDto>(resp.bodyAsText()).rows
        assertEquals(3, rows.size)
        assertNotNull(rows[0].created)
        assertNotNull(rows[1].created)
        assertNotNull(rows[2].error)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/invites/bulk", s, BulkInviteBody((1..201).joinToString("\n") { "n$it" })).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/invites/bulk", s, BulkInviteBody("a", role = "admin")).status)
    }

    // ------------------------------------------------------------------------------------------------ overview, settings

    @Test
    fun theOverviewAndSettingsNeverContainASecret() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        client.enrolThroughApi(r, s, "radio-01")
        val text = client.getA("/overview", s).bodyAsText() + client.getA("/settings", s).bodyAsText() + client.getA("/delegation", s).bodyAsText()
        assertFalse(text.contains(r.totpSecret))
        assertFalse(text.contains("pbkdf2"))
        assertFalse(text.contains("setupToken", ignoreCase = true))
        assertFalse(text.contains(SETUP_TOKEN))
        val overview = HubRestCodec.decode<OverviewDto>(client.getA("/overview", s).bodyAsText())
        assertEquals(2L, overview.devicesByStatus["ACTIVE"], "the admin phone and the new device")
        assertEquals("ACTIVE", overview.delegation.status)
        assertNotNull(overview.delegation.daysLeft)
    }

    // ------------------------------------------------------------------------------------------------ organisation list (M4)

    /** The master's side of one organisation, recorded (the real one is `OrgHooks`, tested in `:server:master`). */
    private class RecordingHooks(allowedByMaster: Boolean = true) : MasterHooks by MasterHooks.None {
        override val orgId: Long = 7
        var state = ListingState(allowedByMaster = allowedByMaster, listedByOrg = false, active = true, description = "")
        override suspend fun listingState() = state
        override suspend fun setListedByOrg(listed: Boolean) {
            state = state.copy(listedByOrg = listed)
        }
        override suspend fun setDescription(text: String) {
            state = state.copy(description = text)
        }
        var logo: LogoBlob? = null
        override suspend fun setLogo(png: ByteArray, sha256: String) {
            logo = LogoBlob(png, sha256)
        }
        override suspend fun removeLogo(): Boolean = (logo != null).also { logo = null }
        override suspend fun logo(): LogoBlob? = logo
    }

    private suspend fun HttpClient.putOrg(path: String, s: Sess, body: String, stepUp: String?): HttpResponse = put("/admin/api/v1/org$path") {
        withSession(s, stepUp = stepUp)
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    @Test
    fun aStandaloneHubHasNoListingRoutes() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.NotFound, client.getA("/org/listing", s).status)
        assertEquals(HttpStatusCode.NotFound, client.putOrg("/listing", s, """{"listed":true}""", null).status)
        assertEquals(HttpStatusCode.NotFound, client.putOrg("/description", s, """{"description":"x"}""", null).status)
        assertEquals(HttpStatusCode.Unauthorized, client.getA("/org/listing", null).status)
    }

    @Test
    fun anOrganisationAdminListsTheOrganisationAndWritesItsLineEachWithAConfirmation() = testApplication {
        val hooks = RecordingHooks()
        val r = Realm(hooks = hooks)
        mount(r)
        val s = client.signIn(r)
        val first = HubRestCodec.decode<OrgListingSettingsDto>(client.getA("/org/listing", s).bodyAsText())
        assertEquals(OrgListingSettingsDto(allowedByMaster = true, listedByOrg = false, active = true, visible = false, description = ""), first)

        assertEquals(HttpStatusCode.Forbidden, client.putOrg("/listing", s, """{"listed":true}""", null).status)
        val forOff = client.stepUp(r, s, StepUpActions.SETTINGS_CHANGE, OrgListingTargets.listed(false))
        assertEquals(HttpStatusCode.Forbidden, client.putOrg("/listing", s, """{"listed":true}""", forOff).status, "a confirmation names its value")
        assertFalse(hooks.state.listedByOrg)
        val on = client.stepUp(r, s, StepUpActions.SETTINGS_CHANGE, OrgListingTargets.listed(true))
        val listed = client.putOrg("/listing", s, """{"listed":true}""", on)
        assertEquals(HttpStatusCode.OK, listed.status, listed.bodyAsText())
        assertTrue(HubRestCodec.decode<OrgListingSettingsDto>(listed.bodyAsText()).visible)
        assertTrue(r.audit.query(AuditFilter(actionPrefix = "org.listing")).isNotEmpty())

        val tooLong = client.putOrg("/description", s, HubRestCodec.encode(OrgDescriptionBody("x".repeat(281))), null)
        assertEquals(HttpStatusCode.BadRequest, tooLong.status)
        assertEquals(MSG_DESCRIPTION_TOO_LONG, errorOf(tooLong).message)
        val text = "  Builders\nof   things  "
        assertEquals(HttpStatusCode.Forbidden, client.putOrg("/description", s, HubRestCodec.encode(OrgDescriptionBody(text)), null).status)
        val id = client.stepUp(r, s, StepUpActions.SETTINGS_CHANGE, OrgListingTargets.description(text))
        val saved = client.putOrg("/description", s, HubRestCodec.encode(OrgDescriptionBody(text)), id)
        assertEquals(HttpStatusCode.OK, saved.status, saved.bodyAsText())
        assertEquals("Builders of things", hooks.state.description, "the hub cleans the text before the master sees it")
        assertEquals("Builders of things", HubRestCodec.decode<OrgListingSettingsDto>(saved.bodyAsText()).description)
    }

    @Test
    fun withTheOperatorsSwitchOffTheOrganisationsOwnSwitchIsKeptButListsNothing() = testApplication {
        val hooks = RecordingHooks(allowedByMaster = false)
        val r = Realm(hooks = hooks)
        mount(r)
        val s = client.signIn(r)
        val id = client.stepUp(r, s, StepUpActions.SETTINGS_CHANGE, OrgListingTargets.listed(true))
        val resp = HubRestCodec.decode<OrgListingSettingsDto>(client.putOrg("/listing", s, """{"listed":true}""", id).bodyAsText())
        assertTrue(resp.listedByOrg)
        assertFalse(resp.allowedByMaster)
        assertFalse(resp.visible)
    }

    // ------------------------------------------------------------------------------------------------ logo (M6, §10.7)

    private fun png(width: Int, height: Int): ByteArray = ByteArrayOutputStream().also { out ->
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until width) for (y in 0 until height) image.setRGB(x, y, 0xFF2E7D6B.toInt())
        assertTrue(ImageIO.write(image, "png", out))
    }.toByteArray()

    private suspend fun HttpClient.putLogo(s: Sess?, bytes: ByteArray, field: String = "logo", csrf: Boolean = true): HttpResponse =
        put("/admin/api/v1/org/logo") {
            withSession(s, csrf)
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            field,
                            bytes,
                            Headers.build {
                                append(HttpHeaders.ContentType, "image/png")
                                append(HttpHeaders.ContentDisposition, "filename=\"logo.png\"")
                            },
                        )
                    },
                ),
            )
        }

    @Test
    fun anOrganisationAdminUploadsReplacesAndRemovesTheLogo() = testApplication {
        val hooks = RecordingHooks()
        val r = Realm(hooks = hooks, simple = true)
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.NotFound, client.getA("/org/logo", s).status, "no logo yet")

        val first = client.putLogo(s, png(600, 300))
        assertEquals(HttpStatusCode.OK, first.status, first.bodyAsText())
        val stored = assertNotNull(hooks.logo)
        assertEquals(HubRestCodec.decode<OrgLogoDto>(first.bodyAsText()).sha256, stored.sha256)
        val image = ImageIO.read(ByteArrayInputStream(stored.png))
        assertEquals(256 to 256, image.width to image.height, "the master receives the normalised picture, not the upload")

        val served = client.getA("/org/logo", s)
        assertEquals(HttpStatusCode.OK, served.status)
        assertEquals("image/png", served.headers["Content-Type"])
        assertContentEquals(stored.png, served.readRawBytes())

        val second = client.putLogo(s, png(40, 40))
        assertEquals(HttpStatusCode.OK, second.status, second.bodyAsText())
        assertEquals(stored.sha256, assertNotNull(hooks.logo).sha256, "the same colour redrawn at 256 is the same logo")

        val removed = client.deleteA("/org/logo", s)
        assertEquals(HttpStatusCode.OK, removed.status)
        assertNull(HubRestCodec.decode<OrgLogoDto>(removed.bodyAsText()).sha256)
        assertNull(hooks.logo)
        assertEquals(HttpStatusCode.OK, client.deleteA("/org/logo", s).status, "removing nothing is fine")
        assertEquals(2, r.audit.query(AuditFilter(actionPrefix = "org.logo.set")).size)
        assertEquals(1, r.audit.query(AuditFilter(actionPrefix = "org.logo.remove")).size)
    }

    @Test
    fun aRefusedLogoNamesItsReasonAndKeepsTheOldOne() = testApplication {
        val hooks = RecordingHooks()
        val r = Realm(hooks = hooks, simple = true)
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.OK, client.putLogo(s, png(32, 32)).status)
        val kept = assertNotNull(hooks.logo).sha256

        val pngMagic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val refusals: List<Triple<String, ByteArray, String>> = listOf(
            Triple("a GIF", "GIF89a".toByteArray() + ByteArray(64), LogoImage.Refusal.BAD_TYPE.message),
            Triple("1 MiB + 1 byte", pngMagic + ByteArray(LogoImage.MAX_BYTES + 1 - pngMagic.size), LogoImage.Refusal.TOO_BIG.message),
            Triple("a body declared far over the limit", ByteArray(LogoImage.MAX_BYTES + 64 * 1024), LogoImage.Refusal.TOO_BIG.message),
            Triple("4097 pixels wide", png(4097, 1), LogoImage.Refusal.TOO_LARGE_PIXELS.message),
            Triple("a cut-off PNG", png(32, 32).copyOf(20), LogoImage.Refusal.UNREADABLE.message),
        )
        for ((name, bytes, expected) in refusals) {
            val resp = client.putLogo(s, bytes)
            assertEquals(HttpStatusCode.BadRequest, resp.status, name)
            assertEquals(expected, errorOf(resp).message, name)
        }

        val noLogoPart = client.putLogo(s, png(32, 32), field = "picture")
        assertEquals(HttpStatusCode.BadRequest, noLogoPart.status)
        assertEquals(MSG_LOGO_FORM, errorOf(noLogoPart).message)
        val json = client.put("/admin/api/v1/org/logo") {
            withSession(s)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.UnsupportedMediaType, json.status)
        assertEquals(kept, assertNotNull(hooks.logo).sha256, "nothing refused reached the master")
        assertEquals(1, r.audit.query(AuditFilter(actionPrefix = "org.logo.set")).size)
    }

    @Test
    fun onlyAnOrganisationAdminChangesTheLogoAndOnlyWithItsCsrfToken() = testApplication {
        val hooks = RecordingHooks()
        val r = Realm(hooks = hooks, simple = true)
        r.admins.addAdminDirectlyForTesting(
            AdminUser("adm_head", r.admins.hashPassword(adminPassword), null, role = AdminUser.ROLE_DEPT_HEAD, email = "head@example.com"),
        )
        mount(r)
        val headLogin = client.emailLogin("head@example.com")
        assertEquals(HttpStatusCode.OK, headLogin.status, headLogin.bodyAsText())
        val head = Sess(headLogin.setCookie().first { it.name == "flash_admin_session" }.value, HubRestCodec.decode<LoginDto>(headLogin.bodyAsText()).csrfToken)
        assertEquals(HttpStatusCode.Forbidden, client.putLogo(head, png(32, 32)).status, "a department head")
        assertEquals(HttpStatusCode.Forbidden, client.deleteA("/org/logo", head).status)
        assertEquals(HttpStatusCode.Forbidden, client.getA("/org/logo", head).status)
        assertEquals(HttpStatusCode.Unauthorized, client.putLogo(null, png(32, 32)).status)
        val boss = client.signIn(r)
        assertEquals(HttpStatusCode.Forbidden, client.putLogo(boss, png(32, 32), csrf = false).status, "no CSRF token")
        assertNull(hooks.logo)
    }

    @Test
    fun aFullHubHasNoLogoRoutesEvenWhenAMasterRunsIt() = testApplication {
        val hooks = RecordingHooks()
        val r = Realm(hooks = hooks)
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.NotFound, client.putLogo(s, png(32, 32)).status)
        assertEquals(HttpStatusCode.NotFound, client.getA("/org/logo", s).status)
        assertEquals(HttpStatusCode.NotFound, client.deleteA("/org/logo", s).status)
        assertNull(hooks.logo)
    }

    @Test
    fun aStandaloneHubHasNoLogoRoutes() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.NotFound, client.putLogo(s, png(32, 32)).status)
        assertEquals(HttpStatusCode.NotFound, client.getA("/org/logo", s).status)
    }

    // ------------------------------------------------------------------------------------------------ join requests (M5)

    private class Asked(val created: OrgJoinCreateOutcome.Created, val deviceId: String, val key: KeyPair)

    /** A device asks to join through the service, as the public route would (`OrgJoinRoutesTest` covers the route). */
    private fun Realm.ask(deviceId: String): Asked {
        val key = FlashCrypto.generateEcKeyPair()
        val spki = key.toBase64Spki()
        val proof = FlashCrypto.sign(key.private, HubAuth.orgJoinProofBytes(deviceId, spki, enrollment.serverId, "Ada", "please", now))
        val created = orgJoin.create(OrgJoinRequestCreateDto(deviceId, spki, "Ada", "please", now, proof), "ip", now)
        return Asked(assertIs<OrgJoinCreateOutcome.Created>(created), deviceId, key)
    }

    @Test
    fun aStandaloneHubHasNoJoinRequestRoutes() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.NotFound, client.getA("/org-join-requests", s).status)
        assertEquals(HttpStatusCode.NotFound, client.postJson("/org-join-requests/x/accept", s, OrgJoinAcceptBody()).status)
        assertEquals(HttpStatusCode.NotFound, client.postJson("/org-join-requests/x/reject", s, OrgJoinRejectBody()).status)
        assertEquals(HttpStatusCode.Unauthorized, client.getA("/org-join-requests", null).status)
    }

    @Test
    fun anOrganisationAdminAcceptsADeviceIntoADepartmentAndItEnrolsThere() = testApplication {
        val r = Realm(hooks = RecordingHooks())
        mount(r)
        r.directory.createDepartment("dept-gh", "Ghana", emptyList(), isOrgAdmin = true)
        val s = client.signIn(r)
        val asked = r.ask("dev-ada")

        val page = HubRestCodec.decode<OrgJoinRequestPageDto>(client.getA("/org-join-requests", s).bodyAsText())
        val row = page.items.single()
        assertEquals(asked.created.requestId, row.id)
        assertEquals("dev-ada", row.deviceId)
        assertEquals("Ada", row.displayName)
        assertEquals("please", row.note)
        assertEquals(OrgJoinStatus.PENDING, row.status)

        val gone = client.postJson("/org-join-requests/${row.id}/accept", s, OrgJoinAcceptBody("dept-nowhere"))
        assertEquals(HttpStatusCode.BadRequest, gone.status)
        assertEquals(MSG_DEPARTMENT_GONE, errorOf(gone).message)

        val accepted = client.postJson("/org-join-requests/${row.id}/accept", s, OrgJoinAcceptBody("dept-gh"))
        assertEquals(HttpStatusCode.OK, accepted.status, accepted.bodyAsText())
        val dto = HubRestCodec.decode<OrgJoinRequestDto>(accepted.bodyAsText())
        assertEquals(OrgJoinStatus.ACCEPTED, dto.status)
        assertEquals("boss", dto.decidedBy)
        assertEquals("dept-gh", dto.departmentId)
        assertTrue(r.audit.query(AuditFilter(actionPrefix = "orgjoin.accept")).isNotEmpty())

        val again = client.postJson("/org-join-requests/${row.id}/accept", s, OrgJoinAcceptBody("dept-gh"))
        assertEquals(HttpStatusCode.Conflict, again.status)
        assertEquals(MSG_JOIN_NOT_WAITING, errorOf(again).message)
        assertEquals(1, r.identities.listInvites().count { it.boundSpkiSha256 != null }, "one invite, not two")

        val token = assertNotNull(r.orgJoin.poll(row.id, asked.created.pollToken, r.now)?.enrolToken)
        val proof = FlashCrypto.sign(asked.key.private, HubAuth.enrollProofBytes(token, "dev-ada", asked.key.toBase64Spki(), r.enrollment.serverId))
        val cert = r.enrollment.enrollDevice(token, "dev-ada", asked.key.toBase64Spki(), proof, currentTimeMs = r.now).getOrThrow().deviceCert
        assertEquals("dept-gh", cert.department)
        assertEquals("member", cert.role)
        val listedEnrolled = HubRestCodec.decode<OrgJoinRequestPageDto>(client.getA("/org-join-requests?status=enrolled", s).bodyAsText())
        assertEquals(listOf(row.id), listedEnrolled.items.map { it.id })
    }

    @Test
    fun anOrganisationAdminRejectsWithAReasonTheDeviceReads() = testApplication {
        val r = Realm(hooks = RecordingHooks())
        mount(r)
        val s = client.signIn(r)
        val asked = r.ask("dev-ada")
        val id = asked.created.requestId

        val tooLong = client.postJson("/org-join-requests/$id/reject", s, OrgJoinRejectBody("x".repeat(OrgJoinStatus.MAX_NOTE_CHARS + 1)))
        assertEquals(HttpStatusCode.BadRequest, tooLong.status)
        assertEquals(MSG_REASON_TOO_LONG, errorOf(tooLong).message)

        val rejected = client.postJson("/org-join-requests/$id/reject", s, OrgJoinRejectBody("  Staff\nonly  "))
        assertEquals(HttpStatusCode.OK, rejected.status, rejected.bodyAsText())
        assertEquals("Staff only", HubRestCodec.decode<OrgJoinRequestDto>(rejected.bodyAsText()).rejectReason)
        assertEquals("Staff only", r.orgJoin.poll(id, asked.created.pollToken, r.now)!!.rejectReason)
        assertTrue(r.audit.query(AuditFilter(actionPrefix = "orgjoin.reject")).isNotEmpty())

        assertEquals(HttpStatusCode.Conflict, client.postJson("/org-join-requests/$id/accept", s, OrgJoinAcceptBody()).status)
        assertEquals(HttpStatusCode.NotFound, client.postJson("/org-join-requests/nope/reject", s, OrgJoinRejectBody()).status)
        assertEquals(HttpStatusCode.OK, client.postJson("/org-join-requests/${r.ask("dev-bob").created.requestId}/reject", s, OrgJoinRejectBody()).status, "the reason is optional")
    }

    @Test
    fun anAcceptedRequestCanEnrolAsTheHeadOfItsDepartmentButNeverAsAnAdministrator() = testApplication {
        val r = Realm(hooks = RecordingHooks(), headScope = true)
        mount(r)
        r.directory.createDepartment("dept-gh", "Ghana", emptyList(), isOrgAdmin = true)
        val s = client.signIn(r)
        val asked = r.ask("dev-kofi")
        val id = asked.created.requestId

        val noDept = client.postJson("/org-join-requests/$id/accept", s, OrgJoinAcceptBody(null, "dept_admin"))
        assertEquals(HttpStatusCode.BadRequest, noDept.status)
        assertEquals(MSG_HEAD_NEEDS_DEPARTMENT, errorOf(noDept).message)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/org-join-requests/$id/accept", s, OrgJoinAcceptBody("dept-gh", "admin")).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/org-join-requests/$id/accept", s, OrgJoinAcceptBody("dept-gh", "owner")).status)
        assertEquals(0, r.identities.listInvites().count { it.boundSpkiSha256 != null }, "a refused accept mints nothing")

        val accepted = client.postJson("/org-join-requests/$id/accept", s, OrgJoinAcceptBody("dept-gh", "dept_admin"))
        assertEquals(HttpStatusCode.OK, accepted.status, accepted.bodyAsText())
        assertTrue(r.audit.query(AuditFilter(actionPrefix = "orgjoin.accept")).single().details.contains("role=dept_admin"))

        val token = assertNotNull(r.orgJoin.poll(id, asked.created.pollToken, r.now)?.enrolToken)
        val proof = FlashCrypto.sign(asked.key.private, HubAuth.enrollProofBytes(token, "dev-kofi", asked.key.toBase64Spki(), r.enrollment.serverId))
        val cert = r.enrollment.enrollDevice(token, "dev-kofi", asked.key.toBase64Spki(), proof, currentTimeMs = r.now).getOrThrow().deviceCert
        assertEquals("dept-gh", cert.department)
        assertEquals("dept_admin", cert.role)
    }

    @Test
    fun homeCountsTheRequestsStillWaitingForAnOrganisationAdminOnly() = testApplication {
        val r = Realm(hooks = RecordingHooks())
        mount(r)
        r.directory.createDepartment("dept-gh", "Ghana", emptyList(), isOrgAdmin = true)
        val s = client.signIn(r)
        suspend fun waiting(session: Sess) = HubRestCodec.decode<OverviewDto>(client.getA("/overview", session).bodyAsText()).waitingToJoin
        assertEquals(0, waiting(s))
        val ids = (1..3).map { i -> r.ask("dev-$i").created.requestId }
        assertEquals(3, waiting(s))
        assertEquals(HttpStatusCode.OK, client.postJson("/org-join-requests/${ids[0]}/reject", s, OrgJoinRejectBody()).status)
        assertEquals(HttpStatusCode.OK, client.postJson("/org-join-requests/${ids[1]}/accept", s, OrgJoinAcceptBody()).status)
        assertEquals(1, waiting(s), "an answered request no longer waits")

        val head = r.admins.createHead("head-gh", "HeadPassword123!", "boss", "Ghana Head", listOf("dept-gh"), null)
        r.now += 31_000
        val login = client.post("/admin/api/v1/login") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody("head-gh", "HeadPassword123!", r.admins.generateTotp(head.totpSecret, r.now / 1000))))
        }
        assertEquals(HttpStatusCode.OK, login.status, login.bodyAsText())
        val headSession = Sess(login.setCookie().first { it.name == "flash_admin_session" }.value, HubRestCodec.decode<LoginDto>(login.bodyAsText()).csrfToken)
        assertEquals(0, waiting(headSession), "join requests are organisation-wide: a department head is not shown them")

        r.now += OrgJoinRequests.PENDING_TTL_MS
        assertEquals(0, waiting(client.signIn(r)), "a request past its expiry no longer waits, before the sweep runs")
    }

    @Test
    fun bulkRejectClearsEveryWaitingRequestForOrgAdminsOnly() = testApplication {
        val r = Realm(hooks = RecordingHooks())
        mount(r)
        val s = client.signIn(r)
        repeat(4) { i -> r.ask("dev-bulk-$i") }
        val res = client.postJson("/org-join-requests/reject-all", s, OrgJoinRejectBody("Closed"))
        assertEquals(HttpStatusCode.OK, res.status, res.bodyAsText())
        assertEquals(4, HubRestCodec.decode<OrgJoinBulkRejectDto>(res.bodyAsText()).rejected)
        val pending = HubRestCodec.decode<OrgJoinRequestPageDto>(client.getA("/org-join-requests", s).bodyAsText())
        assertTrue(pending.items.isEmpty())
    }

    @Test
    fun aStandaloneHubCountsNoOneWaitingToJoin() = testApplication {
        val r = Realm()
        mount(r)
        assertEquals(0, HubRestCodec.decode<OverviewDto>(client.getA("/overview", client.signIn(r)).bodyAsText()).waitingToJoin)
    }

    @Test
    fun theListFiltersByStatusAndPages() = testApplication {
        val r = Realm(hooks = RecordingHooks())
        mount(r)
        val s = client.signIn(r)
        val ids = (1..3).map { i -> r.ask("dev-$i").created.requestId.also { r.now += 1 } }
        val first = HubRestCodec.decode<OrgJoinRequestPageDto>(client.getA("/org-join-requests?limit=2", s).bodyAsText())
        assertEquals(ids.take(2), first.items.map { it.id })
        val cursor = assertNotNull(first.nextCursor)
        val second = HubRestCodec.decode<OrgJoinRequestPageDto>(client.getA("/org-join-requests?limit=2&cursor=$cursor", s).bodyAsText())
        assertEquals(ids.drop(2), second.items.map { it.id })
        assertNull(second.nextCursor)
        assertEquals(HttpStatusCode.BadRequest, client.getA("/org-join-requests?status=waiting", s).status)
        assertEquals(HttpStatusCode.BadRequest, client.getA("/org-join-requests?cursor=garbage!", s).status)
        assertTrue(HubRestCodec.decode<OrgJoinRequestPageDto>(client.getA("/org-join-requests?status=rejected", s).bodyAsText()).items.isEmpty())
    }

    @Test
    fun onlyAllowListedSettingsCanBeChangedAndOnlyWithAConfirmation() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        val unconfirmed = client.put("/admin/api/v1/settings") {
            withSession(s)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SettingChangeBody(SETTING_TTL, "120")))
        }
        assertEquals(HttpStatusCode.Forbidden, unconfirmed.status)
        suspend fun put(key: String, value: String, confirm: String?) = client.put("/admin/api/v1/settings") {
            withSession(s, stepUp = confirm)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SettingChangeBody(key, value)))
        }
        assertEquals(HttpStatusCode.BadRequest, put("tls.mode", "none", null).status, "an unknown key is refused before anything else")
        assertEquals(HttpStatusCode.BadRequest, put(SETTING_TTL, "1", null).status, "out of range")
        assertEquals(HttpStatusCode.BadRequest, put(SETTING_TTL, "abc", null).status)
        // REV-14: the confirmation names the NEW value, so a confirmation given for 120 minutes can not be replayed for 5000.
        val forOtherValue = client.stepUp(r, s, StepUpActions.SETTINGS_CHANGE, "$SETTING_TTL=999")
        assertEquals(HttpStatusCode.Forbidden, put(SETTING_TTL, "120", forOtherValue).status)
        val id = client.stepUp(r, s, StepUpActions.SETTINGS_CHANGE, "$SETTING_TTL=120")
        assertEquals(HttpStatusCode.OK, put(SETTING_TTL, "120", id).status)
        assertEquals(120L, HubRestCodec.decode<SettingsDto>(client.getA("/settings", s).bodyAsText()).inviteDefaultTtlMinutes)
        // the default now applies to a new invite
        val created = HubRestCodec.decode<InviteCreatedDto>(client.postJson("/invites", s, InviteCreateBody()).bodyAsText())
        assertEquals(r.now + 120 * 60_000L, created.invite.expiresAt)
    }

    @Test
    fun theFileLimitIsBoundedAndTheFilesStatsRouteIsOrgOnly() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)

        suspend fun put(key: String, value: String): HttpResponse = client.put("/admin/api/v1/settings") {
            withSession(s, stepUp = client.stepUp(r, s, StepUpActions.SETTINGS_CHANGE, "$key=$value"))
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SettingChangeBody(key, value)))
        }

        // ADR-215: every bound is named in the answer, so an operator knows what to type instead.
        val tooSmall = put("maxFileBytes", "1024")
        assertEquals(HttpStatusCode.BadRequest, tooSmall.status)
        assertTrue(tooSmall.bodyAsText().contains("at least 1 MB"), tooSmall.bodyAsText())
        val tooBig = put("maxFileBytes", (3L * 1024 * 1024 * 1024).toString())
        assertEquals(HttpStatusCode.BadRequest, tooBig.status)
        assertTrue(tooBig.bodyAsText().contains("at most 2048 MB"), tooBig.bodyAsText())
        assertEquals(HttpStatusCode.BadRequest, put("fileRetentionDays", "0").status)
        assertEquals(HttpStatusCode.BadRequest, put("fileRetentionDays", "366").status)
        assertEquals(HttpStatusCode.BadRequest, put("deviceStoredBytes", "abc").status)
        assertEquals(HttpStatusCode.BadRequest, put("globalStoredBytes", "1024").status)

        // 100 MB is accepted and shows up in the settings the console reads.
        assertEquals(HttpStatusCode.OK, put("maxFileBytes", "104857600").status)
        val settings = HubRestCodec.decode<SettingsDto>(client.getA("/settings", s).bodyAsText())
        assertEquals(104_857_600L, settings.maxFileBytes)
        assertEquals(7, settings.fileRetentionDays)

        val stats = client.getA("/files/stats", s)
        assertEquals(HttpStatusCode.OK, stats.status)
        val dto = HubRestCodec.decode<com.transfer.flash.core.hubprotocol.rest.FileStatsDto>(stats.bodyAsText())
        assertEquals(0, dto.ready)
        assertEquals(0L, dto.readyBytes)
    }

    @Test
    fun groupPolicySettingsAreValidatedAndPersisted() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)

        suspend fun put(key: String, value: String): HttpResponse = client.put("/admin/api/v1/settings") {
            withSession(s, stepUp = client.stepUp(r, s, StepUpActions.SETTINGS_CHANGE, "$key=$value"))
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SettingChangeBody(key, value)))
        }

        assertEquals(HttpStatusCode.BadRequest, put("allowPersonalHubLink", "maybe").status)
        assertEquals(HttpStatusCode.BadRequest, put("groupE2eeMode", "PLAINTEXT").status)
        assertEquals(HttpStatusCode.OK, put("allowPersonalHubLink", "false").status)
        assertEquals(HttpStatusCode.OK, put("groupE2eeMode", "HUB_INSPECTABLE").status)
        val updatedPolicy = HubRestCodec.decode<SettingsDto>(client.getA("/settings", s).bodyAsText())
        assertFalse(updatedPolicy.allowPersonalHubLink)
        assertEquals("HUB_INSPECTABLE", updatedPolicy.groupE2eeMode)
    }

    // ------------------------------------------------------------------------------------------------ accounts

    @Test
    fun creatingAnAdministratorNeedsAConfirmationAndShowsItsSecretsOnlyOnce() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        val bare = client.postJson("/admins", s, AdminCreateBody("second", "A-second-admin-password"))
        assertEquals(HttpStatusCode.Forbidden, bare.status)
        assertNull(r.admins.getAdmin("second"))
        val id = client.stepUp(r, s, StepUpActions.ADMIN_CREATE, "second")
        val made = client.postJson("/admins", s, AdminCreateBody("second", "A-second-admin-password"), stepUp = id)
        assertEquals(HttpStatusCode.Created, made.status, made.bodyAsText())
        val creds = HubRestCodec.decode<AdminCredentialsDto>(made.bodyAsText())
        assertNull(creds.password, "the server never echoes a password")
        assertEquals(10, creds.recoveryCodes.size)
        val listed = client.getA("/admins", s).bodyAsText()
        assertTrue(listed.contains("second"))
        assertFalse(listed.contains(creds.totpSecret), "the list never contains a TOTP secret")
        assertFalse(listed.contains("pbkdf2"))
        // a confirmation for one username does not create another
        val id2 = client.stepUp(r, s, StepUpActions.ADMIN_CREATE, "third")
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/admins", s, AdminCreateBody("fourth", "A-fourth-admin-password"), stepUp = id2).status)
        assertNull(r.admins.getAdmin("fourth"))
    }

    @Test
    fun disablingAnAdministratorEndsTheirSessionsAndTheLastOneCannotBeDisabled() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        val make = client.stepUp(r, s, StepUpActions.ADMIN_CREATE, "second")
        client.postJson("/admins", s, AdminCreateBody("second", "A-second-admin-password"), stepUp = make)
        val victimSession = r.admins.createSession("second", "ORG_ADMIN")
        val dis = client.stepUp(r, s, StepUpActions.ADMIN_DISABLE, "second")
        assertEquals(HttpStatusCode.OK, client.postJson("/admins/second/disable", s, OkDto(), stepUp = dis).status)
        assertNull(r.admins.validateSession(victimSession.token), "their session died with the account")
        val self = client.stepUp(r, s, StepUpActions.ADMIN_DISABLE, "boss")
        val resp = client.postJson("/admins/enable-nobody/disable", s, OkDto(), stepUp = self)
        assertEquals(HttpStatusCode.NotFound, resp.status)
        // boss is now the only enabled administrator: disabling boss is refused. Since Plan A1 (2ac45536) the route refuses
        // disabling your own login first (403); the last-administrator rule itself is checked at the service.
        val self2 = client.stepUp(r, s, StepUpActions.ADMIN_DISABLE, "boss")
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/admins/boss/disable", s, OkDto(), stepUp = self2).status)
        assertFailsWith<IllegalStateException>("the last enabled administrator can not be disabled") { r.admins.setDisabled("boss", true) }
        assertEquals(HttpStatusCode.OK, client.getA("/session", s).status)
    }

    @Test
    fun changingOwnPasswordNeedsTheOldOneAndEndsEverySession() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/admins/me/password", s, PasswordChangeBody("wrong-old-password", "Another-new-password-1")).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/admins/me/password", s, PasswordChangeBody(adminPassword, "short")).status)
        assertEquals(HttpStatusCode.OK, client.postJson("/admins/me/password", s, PasswordChangeBody(adminPassword, "Another-new-password-1")).status)
        assertEquals(HttpStatusCode.Unauthorized, client.getA("/session", s).status)
        assertEquals(HttpStatusCode.Unauthorized, client.login(r).status, "the old password no longer works")
        assertEquals(HttpStatusCode.OK, client.login(r, password = "Another-new-password-1").status)
    }

    @Test
    fun recoveryCodesAndDeviceBindingNeedAFreshAuthenticatorCode() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        // The signer's confirmation is needed as well (REV-11), and a wrong authenticator code is still refused.
        assertEquals("ERR_STEP_UP", HubRestCodec.decode<ErrorBody>(client.postJson("/admins/me/recovery-codes", s, FreshCodeBody(r.totp())).bodyAsText()).code)
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/admins/me/recovery-codes", s, FreshCodeBody("000000"), stepUp = client.stepUp(r, s, StepUpActions.RECOVERY_REGENERATE, "codes")).status)
        r.now += 31_000
        val codes = client.postJson("/admins/me/recovery-codes", s, FreshCodeBody(r.totp()), stepUp = client.stepUp(r, s, StepUpActions.RECOVERY_REGENERATE, "codes"))
        assertEquals(HttpStatusCode.OK, codes.status, codes.bodyAsText())
        assertEquals(10, HubRestCodec.decode<RecoveryCodesDto>(codes.bodyAsText()).recoveryCodes.size)

        // binding: only an ACTIVE device with the admin role
        client.enrolThroughApi(r, s, "radio-01")
        r.now += 31_000
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/admins/me/device", s, BindDeviceBody("radio-01", r.totp())).status, "a member device can not confirm dangerous actions")
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/admins/me/device", s, BindDeviceBody("no-such-device", r.totp())).status)
        r.now += 31_000
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/admins/me/device", s, BindDeviceBody(ADMIN_DEVICE, "000000")).status)
        r.now += 31_000
        // The administrator already has a signer: an authenticator code is not enough to replace it, a recovery code is (REV-11).
        assertEquals(HttpStatusCode.Forbidden, client.postJson("/admins/me/device", s, BindDeviceBody(ADMIN_DEVICE, r.totp())).status)
        val recovery = HubRestCodec.decode<RecoveryCodesDto>(codes.bodyAsText()).recoveryCodes.first()
        assertEquals(HttpStatusCode.OK, client.postJson("/admins/me/device", s, BindDeviceBody(ADMIN_DEVICE, recovery)).status)
    }

    @Test
    fun sessionsCanBeListedAndRevoked() = testApplication {
        val r = Realm()
        mount(r)
        val a = client.signIn(r)
        val b = client.signIn(r)
        val rows = HubRestCodec.decode<List<SessionRowDto>>(client.getA("/sessions", a).bodyAsText())
        assertEquals(2, rows.size)
        assertFalse(client.getA("/sessions", a).bodyAsText().contains(b.cookie), "a session list never contains a session token")
        val target = r.admins.listSessions("boss").first().sessionId
        assertEquals(HttpStatusCode.OK, client.postJson("/sessions/$target/revoke", a, OkDto()).status)
        assertEquals(HttpStatusCode.NotFound, client.postJson("/sessions/$target/revoke", a, OkDto()).status)
    }

    // ------------------------------------------------------------------------------------------------ directory

    @Test
    fun theDirectoryCanBeManagedAndEveryChangeIsAudited() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        assertEquals(HttpStatusCode.Created, client.postJson("/departments", s, DepartmentBody("dept-gh", "Ghana")).status)
        assertEquals(HttpStatusCode.Conflict, client.postJson("/departments", s, DepartmentBody("dept-gh", "Ghana again")).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/groups", s, GroupBody("g1", "One", "dept-gh", visibility = "SECRETIVE")).status)
        val group = client.postJson("/groups", s, GroupBody("grp-1", "Signals", "dept-gh", "LISTED", "REQUEST_APPROVAL"))
        assertEquals(HttpStatusCode.Created, group.status, group.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, client.postJson("/groups/nope/members", s, GroupMemberAddBody("x")).status)
        val added = client.postJson("/groups/grp-1/members", s, GroupMemberAddBody("radio-01"))
        assertEquals(HttpStatusCode.OK, added.status)
        assertTrue(HubRestCodec.decode<AdminGroupDto>(added.bodyAsText()).memberDeviceIds.contains("radio-01"))
        assertEquals(HttpStatusCode.OK, client.deleteA("/groups/grp-1/members/radio-01", s).status)
        assertEquals(HttpStatusCode.Forbidden, client.deleteA("/groups/grp-1", s, csrf = false).status, "DELETE is state changing: it needs the token")
        assertEquals(HttpStatusCode.OK, client.deleteA("/groups/grp-1", s).status)
        assertEquals(HttpStatusCode.OK, client.deleteA("/departments/dept-gh", s).status)
        val actions = r.audit.query(AuditFilter(), 100).map { it.action }
        for (expected in listOf("department.create", "group.create", "group.member.add", "group.member.remove", "group.delete", "department.delete")) {
            assertTrue(expected in actions, "$expected is audited: $actions")
        }
    }

    @Test
    fun joinRequestsAreDecidedFromTheConsole() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        r.directory.createDepartment("dept-gh", "Ghana", emptyList(), isOrgAdmin = true)
        r.directory.addDepartmentMember("dept-gh", "radio-01", "Sgt Mensah")
        r.directory.createGroup("grp-1", "Signals", "dept-gh", com.transfer.flash.server.directory.GroupVisibility.LISTED, com.transfer.flash.server.directory.JoinMode.REQUEST_APPROVAL, emptyList(), com.transfer.flash.server.directory.DirectoryActor.CONSOLE)
        r.directory.requestJoinGroup("grp-1", "radio-01", "dept-gh", "please")
        val pending = HubRestCodec.decode<List<AdminJoinRequestDto>>(client.getA("/join-requests", s).bodyAsText())
        assertEquals(1, pending.size)
        assertEquals("Sgt Mensah", pending[0].displayName)
        assertEquals(HttpStatusCode.OK, client.postJson("/join-requests/${pending[0].requestId}/approve", s, OkDto()).status)
        assertEquals(HttpStatusCode.Conflict, client.postJson("/join-requests/${pending[0].requestId}/reject", s, OkDto()).status, "already decided")
        assertTrue(r.directory.getGroup("grp-1")!!.memberDeviceIds.contains("radio-01"))
    }

    // ------------------------------------------------------------------------------------------------ audit

    @Test
    fun theAuditTrailCanBeFilteredVerifiedAndExportedSafely() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        client.postJson("/departments", s, DepartmentBody("dept-gh", "=cmd|' /C calc'!A0"))
        val page = HubRestCodec.decode<AuditPageDto>(client.getA("/audit?action=department.", s).bodyAsText())
        assertEquals(1L, page.total)
        assertEquals("department.create", page.entries.single().action)
        assertEquals(HttpStatusCode.BadRequest, client.getA("/audit?from=yesterday", s).status)
        val verify = HubRestCodec.decode<AuditVerifyDto>(client.getA("/audit/verify", s).bodyAsText())
        assertTrue(verify.ok)
        val export = client.getA("/audit/export", s)
        assertEquals(HttpStatusCode.OK, export.status)
        assertTrue(export.headers["Content-Disposition"]!!.startsWith("attachment"))
        assertEquals("nosniff", export.headers["X-Content-Type-Options"])
        assertTrue(export.bodyAsText().lines().first().contains("actor"))
        // a tampered entry is reported
        r.audit.tamperWithEntryForTesting(0, "rewritten")
        assertFalse(HubRestCodec.decode<AuditVerifyDto>(client.getA("/audit/verify", s).bodyAsText()).ok)
    }

    @Test
    fun errorsAreFixedSentencesNeverExceptionText() = testApplication {
        val r = Realm()
        mount(r)
        val s = client.signIn(r)
        val bad = client.post("/admin/api/v1/invites") {
            withSession(s)
            contentType(ContentType.Application.Json)
            setBody("{ this is not json")
        }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        val body = errorOf(bad)
        assertEquals("ERR_BAD_REQUEST", body.code)
        assertTrue(body.correlationId.isNotBlank())
        assertFalse(bad.bodyAsText().contains("Exception") || bad.bodyAsText().contains("kotlinx"))
        val missing = client.getA("/devices/nobody", s)
        assertEquals(HttpStatusCode.NotFound, missing.status)
    }

    @Test
    fun metricsOnlineDevicesIsNotCappedAt500() = testApplication {
        val onlineSet = HashSet<String>()
        val db = PostgresTestDatabase.fresh()
        val identities = IdentityStore.open(db)
        val admins = AdminAuthService(printSetupTokenToConsole = false, db = db, passwordIterations = 1000, explicitSetupToken = SETUP_TOKEN)
        val totpSecret = admins.generateTotpSecret()
        admins.addAdminDirectlyForTesting(AdminUser("boss", admins.hashPassword(adminPassword), totpSecret))
        val now = System.currentTimeMillis()
        identities.createInvite("tok-bulk", null, "member", emptySet(), emptySet(), now + 100_000_000, 600, now)
        val issuer = FlashCrypto.generateEcKeyPair()
        val issuerPub = issuer.toBase64Spki()
        for (i in 1..520) {
            val id = "bulk-dev-%04d".format(i)
            val key = FlashCrypto.generateEcKeyPair().toBase64Spki()
            identities.enroll("tok-bulk", id, key, "Device $i", now, 1000, 1L) { serial, _ ->
                DeviceCert.issue(issuer.private, issuerPub, id, key, "member", null, now - 1000, now + 100_000_000, serial)
            }
            onlineSet += id
        }
        val directory = OrganizationDirectory.open(
            db,
            presence = object : com.transfer.flash.server.observability.PresenceView {
                override fun isOnline(deviceId: String): Boolean = deviceId in onlineSet
                override fun onlineDeviceIds(): Set<String> = onlineSet
            },
        )
        val deps = AdminApiDeps(
            web = AdminWeb(admins, externalUrl = "http://localhost", policy = AdminListenerPolicy.Open),
            admins = admins,
            audit = AuditLogger(db),
            directory = directory,
            identities = identities,
            stepUp = StepUpAuth(admins, identities),
            config = ServerConfig(port = 8443, adminPort = 8444, host = "127.0.0.1", dataDir = "./test-data", tlsMode = "proxy"),
            limits = HubRateLimits.unlimited(),
        )
        routing { adminApiRoutes(deps) }

        val loginResp = client.post("/admin/api/v1/login") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody("boss", adminPassword, admins.generateTotp(totpSecret, now / 1000))))
        }
        assertEquals(HttpStatusCode.OK, loginResp.status)
        val cookie = loginResp.setCookie().first { it.name == "flash_admin_session" }.value
        val csrf = HubRestCodec.decode<LoginDto>(loginResp.bodyAsText()).csrfToken
        val metricsResp = client.get("/admin/api/v1/metrics") {
            header("Cookie", "flash_admin_session=$cookie")
            header("X-CSRF-Token", csrf)
            header("Origin", "http://localhost")
        }
        assertEquals(HttpStatusCode.OK, metricsResp.status)
        val dto = HubRestCodec.decode<MetricsDto>(metricsResp.bodyAsText())
        assertEquals(520, dto.onlineDevices)
    }

    @Test
    fun switchingGroupE2eeModeToRequiredRetiresOfflineReadableRows() = testApplication {
        val r = Realm()
        val mailbox = com.transfer.flash.server.mailbox.MailboxQueue(r.db)
        r.directory.createDepartment("dept-gh", "Ghana", emptyList(), isOrgAdmin = true)
        r.directory.createGroup(
            "grp-1", "Signals", "dept-gh",
            com.transfer.flash.server.directory.GroupVisibility.LISTED,
            com.transfer.flash.server.directory.JoinMode.OPEN_IN_SCOPE,
            emptyList(),
            com.transfer.flash.server.directory.DirectoryActor.CONSOLE,
        )
        val router = com.transfer.flash.server.relay.RelayFrameRouter(
            connectionPool = com.transfer.flash.server.relay.RelayConnectionPool(),
            mailboxQueue = mailbox,
            directory = r.directory,
            groupE2eeMode = { effectiveGroupE2eeMode(r.admins, r.config) },
        )
        val deps = AdminApiDeps(
            web = r.deps.web,
            admins = r.admins,
            audit = r.audit,
            directory = r.directory,
            identities = r.identities,
            stepUp = r.stepUp,
            config = r.config,
            enrollment = r.enrollment,
            revocations = r.revocations,
            bearerTokens = r.tokens,
            limits = r.limits,
            clock = { r.now },
            router = router,
        )
        routing { adminApiRoutes(deps) }
        val s = client.signIn(r)

        suspend fun putSetting(key: String, value: String): HttpResponse = client.put("/admin/api/v1/settings") {
            withSession(s, stepUp = client.stepUp(r, s, StepUpActions.SETTINGS_CHANGE, "$key=$value"))
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(SettingChangeBody(key, value)))
        }

        assertEquals(HttpStatusCode.OK, putSetting("groupE2eeMode", "HUB_INSPECTABLE").status)
        mailbox.enqueue(
            com.transfer.flash.server.mailbox.MailboxMessage(
                origin = "alice", target = "offline-bob", msgId = "plain-1",
                type = com.transfer.flash.core.hubprotocol.HubContract.GROUP_FRAME_TYPE,
                payload = "plaintext", sentAt = 1L, group = "grp-1",
            ),
        )
        assertEquals(1, mailbox.pendingCount("offline-bob"))

        // Switching to E2EE_REQUIRED retires the offline recipient's readable row immediately.
        assertEquals(HttpStatusCode.OK, putSetting("groupE2eeMode", "E2EE_REQUIRED").status)
        assertEquals(0, mailbox.pendingCount("offline-bob"))

        // Switching back to HUB_INSPECTABLE cannot resurrect the retired row.
        assertEquals(HttpStatusCode.OK, putSetting("groupE2eeMode", "HUB_INSPECTABLE").status)
        assertTrue(mailbox.fetchPage("offline-bob", 0L, 100).isEmpty())
    }

    @Test
    fun groupUpdateCanRevokeJoinLinks() = testApplication {
        val r = Realm()
        val joinLinks = com.transfer.flash.server.directory.HubGroupJoinLinks(
            com.transfer.flash.server.security.SecretBox.ofKey(ByteArray(32) { 9 }),
            clock = { r.now },
            database = r.db,
        )
        r.directory.createDepartment("dept-gh", "Ghana", emptyList(), isOrgAdmin = true)
        val created = r.directory.createGroup(
            "grp-1", "Signals", "dept-gh",
            com.transfer.flash.server.directory.GroupVisibility.LISTED,
            com.transfer.flash.server.directory.JoinMode.OPEN_IN_SCOPE,
            emptyList(),
            com.transfer.flash.server.directory.DirectoryActor.CONSOLE,
        )
        val token = joinLinks.issue(created, issuerDeviceId = ADMIN_DEVICE)
        assertNotNull(joinLinks.resolve(token, r.directory))

        val deps = AdminApiDeps(
            web = r.deps.web,
            admins = r.admins,
            audit = r.audit,
            directory = r.directory,
            identities = r.identities,
            stepUp = r.stepUp,
            config = r.config,
            limits = r.limits,
            clock = { r.now },
            groupJoinLinks = joinLinks,
        )
        routing { adminApiRoutes(deps) }
        val s = client.signIn(r)

        val resp = client.put("/admin/api/v1/groups/grp-1") {
            withSession(s)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(GroupBody(revokeJoinLinks = true)))
        }
        assertEquals(HttpStatusCode.OK, resp.status)
        assertNull(joinLinks.resolve(token, r.directory))
        val newToken = joinLinks.issue(r.directory.getGroup("grp-1")!!, issuerDeviceId = ADMIN_DEVICE)
        assertNotNull(joinLinks.resolve(newToken, r.directory))
    }

    @Test
    fun adminGroupUpdateBindsIndividualJoinLinkRevocationToAuthorisedGroup() = testApplication {
        val r = Realm()
        val joinLinks = com.transfer.flash.server.directory.HubGroupJoinLinks(
            com.transfer.flash.server.security.SecretBox.ofKey(ByteArray(32) { 12 }),
            clock = { r.now },
            database = r.db,
        )
        r.directory.createDepartment("dept-gh", "Ghana", emptyList(), isOrgAdmin = true)
        r.directory.createDepartment("dept-ng", "Nigeria", emptyList(), isOrgAdmin = true)
        val ghGroup = r.directory.createGroup(
            "grp-gh", "Ghana Signals", "dept-gh",
            com.transfer.flash.server.directory.GroupVisibility.LISTED,
            com.transfer.flash.server.directory.JoinMode.OPEN_IN_SCOPE,
            emptyList(),
            com.transfer.flash.server.directory.DirectoryActor.CONSOLE,
        )
        val ngGroup = r.directory.createGroup(
            "grp-ng", "Nigeria Signals", "dept-ng",
            com.transfer.flash.server.directory.GroupVisibility.LISTED,
            com.transfer.flash.server.directory.JoinMode.OPEN_IN_SCOPE,
            emptyList(),
            com.transfer.flash.server.directory.DirectoryActor.CONSOLE,
        )
        val ghToken = joinLinks.issue(ghGroup, issuerDeviceId = ADMIN_DEVICE, maxUses = 1)
        val ngToken = joinLinks.issue(ngGroup, issuerDeviceId = ADMIN_DEVICE, maxUses = 1)
        val ghLinkId = joinLinks.linkIdOf(ghToken)!!
        val ngLinkId = joinLinks.linkIdOf(ngToken)!!

        val headPassword = "HeadPassword123!"
        val headCreated = r.admins.createHead("head-gh", headPassword, "boss", "Ghana Head", listOf("dept-gh"), null)

        val deps = AdminApiDeps(
            web = r.deps.web,
            admins = r.admins,
            audit = r.audit,
            directory = r.directory,
            identities = r.identities,
            stepUp = r.stepUp,
            config = r.config,
            limits = r.limits,
            clock = { r.now },
            groupJoinLinks = joinLinks,
        )
        routing { adminApiRoutes(deps) }

        val bossSession = client.signIn(r)
        r.now += 31_000
        val headLogin = client.post("/admin/api/v1/login") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody("head-gh", headPassword, r.admins.generateTotp(headCreated.totpSecret, r.now / 1000))))
        }
        assertEquals(HttpStatusCode.OK, headLogin.status, headLogin.bodyAsText())
        val headSession = Sess(
            headLogin.setCookie().first { it.name == "flash_admin_session" }.value,
            HubRestCodec.decode<LoginDto>(headLogin.bodyAsText()).csrfToken,
        )

        // Scoped department head cannot revoke Nigeria's link via their authorised Ghana group URL.
        val crossScope = client.put("/admin/api/v1/groups/grp-gh") {
            withSession(headSession)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(GroupBody(name = "ShouldNotChange", revokeLinkId = ngLinkId)))
        }
        assertEquals(HttpStatusCode.NotFound, crossScope.status)
        assertEquals("Ghana Signals", r.directory.getGroup("grp-gh")!!.name)
        assertNull(joinLinks.listLinks("grp-ng").single { it.linkId == ngLinkId }.revokedAt)
        assertEquals(0, joinLinks.listLinks("grp-ng").single { it.linkId == ngLinkId }.useCount)

        // Org admin also gets 404 when revoking a link under the wrong group URL.
        val wrongGroupOrg = client.put("/admin/api/v1/groups/grp-gh") {
            withSession(bossSession)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(GroupBody(revokeLinkId = ngLinkId)))
        }
        assertEquals(HttpStatusCode.NotFound, wrongGroupOrg.status)
        assertNull(joinLinks.listLinks("grp-ng").single { it.linkId == ngLinkId }.revokedAt)
        assertTrue(r.audit.query(AuditFilter(actionPrefix = "group.join_link.revoke")).isEmpty())

        // Scoped department head CAN revoke Ghana's own link, leaving Nigeria's link active and untouched.
        val ownRevoke = client.put("/admin/api/v1/groups/grp-gh") {
            withSession(headSession)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(GroupBody(revokeLinkId = ghLinkId)))
        }
        assertEquals(HttpStatusCode.OK, ownRevoke.status)
        assertNotNull(joinLinks.listLinks("grp-gh").single { it.linkId == ghLinkId }.revokedAt)
        assertNull(joinLinks.resolve(ghToken, r.directory))
        assertEquals(1, r.audit.query(AuditFilter(actionPrefix = "group.join_link.revoke")).size)
        assertNotNull(joinLinks.resolve(ngToken, r.directory))
    }

    private companion object {
        const val SETUP_TOKEN = "test-setup-token-0123456789abcdef"
        const val ADMIN_DEVICE = "dev-boss"
        const val SIMPLE_ADMIN = "adm_boss0000000000"
        const val SIMPLE_EMAIL = "boss@example.com"
    }
}
