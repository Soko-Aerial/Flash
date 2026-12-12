package com.transfer.flash.server.admin

import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.config.ConsoleProfile
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.directory.DirectoryActor
import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.tenancy.MasterHooks
import com.transfer.flash.server.testing.PostgresTestDatabase
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.setCookie
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * SIMPLE accounts and their one-time links (MASTER-MULTITENANT-PLAN §10.2, §10.4, §10.6.3) over the real routes and a real
 * Postgres: adding and removing admins by email, setup, reset and email-change links, the forgot-password limits, the
 * master's email index, and a FULL hub that knows none of it.
 */
class SimpleConsoleLinksTest {
    private val password = "BossPassword123!"
    private val newPassword = "A-new-password-42"

    private class Sess(val cookie: String, val csrf: String)

    /** The master side: queued mail, and the console-email index shared with another organisation (id 8). */
    private class MailHooks(var mail: Boolean = true) : MasterHooks by MasterHooks.None {
        override val orgId: Long = 7
        override val mailEnabled: Boolean get() = mail
        val sent = ArrayList<Triple<String, MailTemplateId, Map<String, String>>>()
        val index = ConcurrentHashMap<String, Long>()
        override suspend fun queueMail(to: String, template: MailTemplateId, params: Map<String, String>) {
            check(mail)
            sent += Triple(to, template, params)
        }
        override suspend fun reserveConsoleEmail(email: String): Boolean = index.putIfAbsent(email, orgId).let { it == null || it == orgId }
        override suspend fun releaseConsoleEmail(email: String) {
            index.remove(email, orgId)
        }
        fun last(template: MailTemplateId) = sent.last { it.second == template }
    }

    private inner class Realm(
        val simple: Boolean = true,
        val hooks: MailHooks = MailHooks(),
        val limits: HubRateLimits = HubRateLimits.unlimited(),
    ) {
        var now: Long = 1_800_000_000_000
        val db = PostgresTestDatabase.fresh()
        val identities = IdentityStore.open(db)
        val profile = if (simple) ConsoleProfile.SIMPLE else ConsoleProfile.FULL
        val admins = AdminAuthService(printSetupTokenToConsole = false, db = db, clock = { now }, passwordIterations = 1000, explicitSetupToken = "setup", profile = profile)
        val directory = OrganizationDirectory.open(db)
        val config = ServerConfig(
            port = 8443, adminPort = 8444, host = "127.0.0.1", dataDir = "./test-data", tlsMode = "proxy",
            masterOrgId = if (simple) 7L else null, consoleProfile = profile,
            externalUrl = "https://flash.example/o/acme", consoleBasePath = "/o/acme/console",
        )
        val deps = AdminApiDeps(
            web = AdminWeb(admins, externalUrl = "http://localhost"),
            admins = admins, audit = AuditLogger(db, clock = { now }), directory = directory, identities = identities,
            stepUp = StepUpAuth(admins, identities, clock = { now }), config = config, limits = limits, clock = { now }, masterHooks = hooks,
        )

        init {
            if (simple) {
                admins.addAdminDirectlyForTesting(AdminUser("adm_boss", admins.hashPassword(password), null, email = BOSS))
                hooks.index[BOSS] = 7
            } else {
                admins.addAdminDirectlyForTesting(AdminUser("boss", admins.hashPassword(password), admins.generateTotpSecret()))
            }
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

    private suspend inline fun <reified T> HttpClient.postJson(path: String, s: Sess?, body: T): HttpResponse =
        post("/admin/api/v1$path") {
            withSession(s)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(body))
        }

    private suspend fun HttpClient.signIn(email: String, pw: String = password): HttpResponse =
        postJson("/login", null, EmailLoginBody(email, pw))

    private suspend fun HttpClient.session(email: String = BOSS, pw: String = password): Sess {
        val resp = signIn(email, pw)
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return Sess(resp.setCookie().first { it.name == "flash_admin_session" }.value, HubRestCodec.decode<LoginDto>(resp.bodyAsText()).csrfToken)
    }

    private suspend fun error(r: HttpResponse): ErrorBody = HubRestCodec.decode(r.bodyAsText())

    private fun tokenOf(link: String, page: String): String {
        val prefix = "https://flash.example/o/acme/console/#/$page/"
        assertTrue(link.startsWith(prefix), link)
        return link.removePrefix(prefix)
    }

    @Test
    fun anAddedAdminGetsAnInviteWhoseLinkSetsThePasswordOnceAndSignsIn() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.session()
        val added = client.postJson("/admins", boss, SimpleAdminCreateBody(" Ann@Example.com "))
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        val dto = HubRestCodec.decode<AdminInvitedDto>(added.bodyAsText())
        assertEquals("ann@example.com", dto.email)
        assertTrue(dto.mailSent)
        assertEquals("We emailed ann@example.com a link to set up their account.", dto.message)
        assertNull(dto.link, "with mail on the link goes only to the inbox")
        assertTrue(dto.username.matches(Regex("^adm_[a-z2-7]{16}$")), dto.username)
        assertEquals(7L, r.hooks.index["ann@example.com"])
        val (to, _, params) = r.hooks.last(MailTemplateId.ADMIN_INVITE)
        assertEquals("ann@example.com", to)
        assertEquals(BOSS, params["inviter"])
        assertEquals(setOf("inviter", "link"), params.keys, "the master adds org itself")
        val token = tokenOf(params.getValue("link"), "setup")

        assertEquals(HttpStatusCode.Unauthorized, client.signIn("ann@example.com", "").status, "no password yet")
        val short = client.postJson("/setup/complete-link", null, LinkPasswordBody(token, "short"))
        assertEquals(HttpStatusCode.BadRequest, short.status)
        assertEquals(SimpleConsoleText.PASSWORD_RULE, error(short).message)

        val done = client.postJson("/setup/complete-link", null, LinkPasswordBody(token, newPassword))
        assertEquals(HttpStatusCode.OK, done.status, done.bodyAsText())
        val setup = HubRestCodec.decode<SetupLinkDoneDto>(done.bodyAsText())
        assertEquals(dto.username, setup.username)
        assertEquals("ann@example.com", setup.email)
        assertFalse(setup.firstAdmin, "an added admin skips the logo step")
        val cookie = done.setCookie().first { it.name == "flash_admin_session" }.value
        val me = client.get("/admin/api/v1/session") { withSession(Sess(cookie, setup.csrfToken)) }
        assertEquals(HttpStatusCode.OK, me.status, "step 1 opened a session for steps 2-3")

        val again = client.postJson("/setup/complete-link", null, LinkPasswordBody(token, "Another-password-99"))
        assertEquals(HttpStatusCode.Gone, again.status)
        assertEquals(SimpleLinkText.SETUP_LINK_USED, error(again).message)
        assertEquals(HttpStatusCode.OK, client.signIn("ann@example.com", newPassword).status)
        assertEquals(HttpStatusCode.Unauthorized, client.signIn("ann@example.com", "Another-password-99").status)
    }

    @Test
    fun withMailOffTheAddingAdminGetsTheLinkAndTheSentence() = testApplication {
        val r = Realm(hooks = MailHooks(mail = false))
        mount(r)
        val added = client.postJson("/admins", client.session(), SimpleAdminCreateBody("ann@example.com"))
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        val dto = HubRestCodec.decode<AdminInvitedDto>(added.bodyAsText())
        assertFalse(dto.mailSent)
        assertEquals(SimpleLinkText.MAIL_UNAVAILABLE, dto.message)
        val token = tokenOf(assertNotNull(dto.link), "setup")
        assertEquals(HttpStatusCode.OK, client.postJson("/setup/complete-link", null, LinkPasswordBody(token, newPassword)).status)
        assertTrue(r.hooks.sent.isEmpty())
    }

    @Test
    fun anAddressTakenHereOrInAnotherOrganisationIsRefusedAndKeepsItsOwner() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.session()
        r.hooks.index["eve@example.com"] = 8
        val elsewhere = client.postJson("/admins", boss, SimpleAdminCreateBody("eve@example.com"))
        assertEquals(HttpStatusCode.Conflict, elsewhere.status)
        assertEquals(SimpleLinkText.EMAIL_TAKEN, error(elsewhere).message)
        assertEquals(8L, r.hooks.index["eve@example.com"])

        val here = client.postJson("/admins", boss, SimpleAdminCreateBody(BOSS.uppercase()))
        assertEquals(HttpStatusCode.Conflict, here.status)
        assertEquals(7L, r.hooks.index[BOSS], "a refused duplicate must not release the existing admin's entry")
        assertEquals(1, r.admins.listAdmins().size)
        assertTrue(r.hooks.sent.isEmpty())
    }

    @Test
    fun aBadAddressARoleWithoutDepartmentAndAnUnknownRoleAreRefused() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.session()
        for (bad in listOf("", "no-at-sign", "a@b", "two@@example.com", "sp ace@example.com")) {
            val resp = client.postJson("/admins", boss, SimpleAdminCreateBody(bad))
            assertEquals(HttpStatusCode.BadRequest, resp.status, bad)
            assertEquals(SimpleLinkText.EMAIL_INVALID, error(resp).message, bad)
        }
        val noDept = client.postJson("/admins", boss, SimpleAdminCreateBody("head@example.com", AdminUser.ROLE_DEPT_HEAD))
        assertEquals(SimpleLinkText.DEPARTMENT_NEEDED, error(noDept).message)
        val goneDept = client.postJson("/admins", boss, SimpleAdminCreateBody("head@example.com", AdminUser.ROLE_DEPT_HEAD, "nope"))
        assertEquals(SimpleLinkText.DEPARTMENT_NEEDED, error(goneDept).message)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/admins", boss, SimpleAdminCreateBody("x@example.com", "ROOT")).status)
        assertNull(r.hooks.index["head@example.com"], "nothing was reserved for a refused request")

        r.directory.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        val head = client.postJson("/admins", boss, SimpleAdminCreateBody("head@example.com", AdminUser.ROLE_DEPT_HEAD, "dept-a"))
        assertEquals(HttpStatusCode.Created, head.status, head.bodyAsText())
        val username = HubRestCodec.decode<AdminInvitedDto>(head.bodyAsText()).username
        assertEquals(setOf("dept-a"), r.admins.headDepartments(username))
        assertEquals(AdminUser.ROLE_DEPT_HEAD, r.admins.getAdmin(username)?.role)
    }

    @Test
    fun forgotPasswordAnswersTheSameForEveryAddressAndTheLinkResetsOnceWithoutTouchingTheAuthenticator() = testApplication {
        val r = Realm()
        mount(r)
        val old = client.session()
        val enrolment = assertNotNull(r.admins.beginTotp("adm_boss"))
        assertTrue(r.admins.confirmTotp("adm_boss", r.admins.generateTotp(enrolment.secret, r.now / 1000)))
        val unknown = client.postJson("/password/forgot", null, ForgotPasswordBody("nobody@example.com"))
        val known = client.postJson("/password/forgot", null, ForgotPasswordBody("Boss@Example.com"))
        assertEquals(HttpStatusCode.Accepted, unknown.status)
        assertEquals(unknown.status, known.status)
        assertEquals(unknown.bodyAsText(), known.bodyAsText(), "the answer does not tell the two apart")
        assertEquals(SimpleLinkText.FORGOT_SENT, HubRestCodec.decode<MessageDto>(known.bodyAsText()).message)
        assertEquals(1, r.hooks.sent.size, "only the real account gets mail")
        val (to, _, params) = r.hooks.last(MailTemplateId.PASSWORD_RESET)
        assertEquals(BOSS, to)
        assertEquals(BOSS, params["email"])
        val first = tokenOf(params.getValue("link"), "reset")

        client.postJson("/password/forgot", null, ForgotPasswordBody(BOSS))
        val second = tokenOf(r.hooks.last(MailTemplateId.PASSWORD_RESET).third.getValue("link"), "reset")
        assertNotEquals(first, second)
        val voided = client.postJson("/password/reset", null, LinkPasswordBody(first, newPassword))
        assertEquals(HttpStatusCode.Gone, voided.status, "a newer link voids the older one")
        assertEquals(SimpleLinkText.RESET_LINK_BAD, error(voided).message)

        val totpBefore = r.admins.getAdmin("adm_boss")?.totpSecret
        val done = client.postJson("/password/reset", null, LinkPasswordBody(second, newPassword))
        assertEquals(HttpStatusCode.OK, done.status, done.bodyAsText())
        assertEquals(SimpleLinkText.RESET_DONE, HubRestCodec.decode<MessageDto>(done.bodyAsText()).message)
        assertEquals(totpBefore, r.admins.getAdmin("adm_boss")?.totpSecret, "a reset never removes the authenticator")
        assertEquals(HttpStatusCode.Unauthorized, client.get("/admin/api/v1/session") { withSession(old) }.status, "every session ended")
        val changed = r.hooks.last(MailTemplateId.PASSWORD_CHANGED)
        assertEquals(BOSS, changed.first)
        assertEquals("2027-01-15 08:00", changed.third["time"])
        assertEquals(HttpStatusCode.Gone, client.postJson("/password/reset", null, LinkPasswordBody(second, "Yet-another-pass-1")).status)
        val signIn = client.signIn(BOSS, newPassword)
        assertEquals(ERR_TOTP_REQUIRED, error(signIn).code, "the new password is right and the code is still asked for")
        assertTrue(r.admins.getAdmin("adm_boss")?.totpEnabled == true)
    }

    @Test
    fun aResetLinkExpiresAfterSixtyMinutesAndAShortPasswordDoesNotUseIt() = testApplication {
        val r = Realm()
        mount(r)
        client.postJson("/password/forgot", null, ForgotPasswordBody(BOSS))
        val token = tokenOf(r.hooks.last(MailTemplateId.PASSWORD_RESET).third.getValue("link"), "reset")
        val short = client.postJson("/password/reset", null, LinkPasswordBody(token, "short"))
        assertEquals(SimpleConsoleText.PASSWORD_RULE, error(short).message)
        r.now += 60 * 60 * 1000L
        assertEquals(HttpStatusCode.Gone, client.postJson("/password/reset", null, LinkPasswordBody(token, newPassword)).status)
        assertEquals(HttpStatusCode.OK, client.signIn(BOSS).status, "the old password still works")
    }

    @Test
    fun forgotPasswordIsLimitedPerAddressAndPerAddressOfTheCallerButStillAnswers202() = testApplication {
        val r = Realm(limits = HubRateLimits(clock = { 1_800_000_000_000 }))
        mount(r)
        assertNotNull(r.deps.accounts.createAdmin("two@example.com", AdminUser.ROLE_ORG_ADMIN, emptyList(), "adm_boss"))
        repeat(4) {
            val resp = client.postJson("/password/forgot", null, ForgotPasswordBody(BOSS))
            assertEquals(HttpStatusCode.Accepted, resp.status)
        }
        assertEquals(3, r.hooks.sent.size, "3 per hour per address")
        repeat(6) { client.postJson("/password/forgot", null, ForgotPasswordBody("other$it@example.com")) }
        val limited = client.postJson("/password/forgot", null, ForgotPasswordBody("two@example.com"))
        assertEquals(HttpStatusCode.Accepted, limited.status, "10 per hour per caller; the 11th gets the same answer")
        assertEquals(3, r.hooks.sent.size, "and no mail, although two@ has its own budget left")
    }

    @Test
    fun withMailOffForgotPasswordSaysSoForEveryAddress() = testApplication {
        val r = Realm(hooks = MailHooks(mail = false))
        mount(r)
        for (address in listOf(BOSS, "nobody@example.com")) {
            val resp = client.postJson("/password/forgot", null, ForgotPasswordBody(address))
            assertEquals(HttpStatusCode.ServiceUnavailable, resp.status)
            assertEquals(SimpleLinkText.MAIL_UNAVAILABLE, error(resp).message)
        }
    }

    @Test
    fun anEmailChangeWaitsForTheNewAddressThenEndsEverySessionAndTellsBothAddresses() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.session()
        val asked = client.postJson("/account/email", boss, AccountEmailBody("Chief@Example.com"))
        assertEquals(HttpStatusCode.Accepted, asked.status, asked.bodyAsText())
        assertEquals("We sent a confirmation link to chief@example.com. Your sign-in email changes when you open it.", HubRestCodec.decode<MessageDto>(asked.bodyAsText()).message)
        assertEquals(7L, r.hooks.index["chief@example.com"], "the new address is reserved while it waits")
        val (to, _, params) = r.hooks.last(MailTemplateId.EMAIL_CHANGE_CONFIRM)
        assertEquals("chief@example.com", to)
        assertEquals("chief@example.com", params["new_email"])
        val token = tokenOf(params.getValue("link"), "confirm-email")
        assertEquals(HttpStatusCode.OK, client.signIn(BOSS).status, "the old address works until confirmed")

        val done = client.postJson("/email/confirm", null, LinkTokenBody(token))
        assertEquals(HttpStatusCode.OK, done.status, done.bodyAsText())
        assertEquals("Your sign-in email is now chief@example.com.", HubRestCodec.decode<MessageDto>(done.bodyAsText()).message)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/admin/api/v1/session") { withSession(boss) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.signIn(BOSS).status)
        assertEquals(HttpStatusCode.OK, client.signIn("chief@example.com").status)
        assertNull(r.hooks.index[BOSS], "the old address left the master's index")
        assertEquals(BOSS, r.hooks.last(MailTemplateId.EMAIL_CHANGED_OLD).first)
        assertEquals("c***@example.com", r.hooks.last(MailTemplateId.EMAIL_CHANGED_OLD).third["new_email_masked"])
        assertEquals("chief@example.com", r.hooks.last(MailTemplateId.EMAIL_CHANGED_NEW).first)
        val again = client.postJson("/email/confirm", null, LinkTokenBody(token))
        assertEquals(HttpStatusCode.Gone, again.status)
        assertEquals(SimpleLinkText.EMAIL_LINK_BAD, error(again).message)
    }

    @Test
    fun aConfirmationHoldsTheAddressAgainSoAnotherOrganisationThatTookItMeanwhileKeepsIt() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.session()
        client.postJson("/account/email", boss, AccountEmailBody("chief@example.com"))
        val token = tokenOf(r.hooks.last(MailTemplateId.EMAIL_CHANGE_CONFIRM).third.getValue("link"), "confirm-email")
        // The master's reconcile job dropped the waiting reservation, and organisation 8 took the address.
        r.hooks.index.remove("chief@example.com")
        r.hooks.index["chief@example.com"] = 8

        val refused = client.postJson("/email/confirm", null, LinkTokenBody(token))
        assertEquals(HttpStatusCode.Conflict, refused.status)
        assertEquals(SimpleLinkText.EMAIL_TAKEN, error(refused).message)
        assertEquals(8L, r.hooks.index["chief@example.com"])
        assertEquals(HttpStatusCode.OK, client.signIn(BOSS).status, "the sign-in email did not change")

        // Once the address is free again, the same link still confirms, and holds the address first.
        r.hooks.index.remove("chief@example.com")
        assertEquals(HttpStatusCode.OK, client.postJson("/email/confirm", null, LinkTokenBody(token)).status)
        assertEquals(7L, r.hooks.index["chief@example.com"])
    }

    @Test
    fun anEmailChangeToATakenAddressOrWithMailOffIsRefusedAndReservesNothing() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.session()
        r.hooks.index["eve@example.com"] = 8
        val taken = client.postJson("/account/email", boss, AccountEmailBody("eve@example.com"))
        assertEquals(HttpStatusCode.Conflict, taken.status)
        assertEquals(SimpleLinkText.EMAIL_TAKEN, error(taken).message)
        assertEquals(SimpleLinkText.EMAIL_INVALID, error(client.postJson("/account/email", boss, AccountEmailBody("nope"))).message)
        r.hooks.mail = false
        val off = client.postJson("/account/email", boss, AccountEmailBody("new@example.com"))
        assertEquals(HttpStatusCode.ServiceUnavailable, off.status)
        assertNull(r.hooks.index["new@example.com"])
        assertEquals(HttpStatusCode.Unauthorized, client.postJson("/account/email", null, AccountEmailBody("new@example.com")).status)
    }

    @Test
    fun removingAnAdminEndsItsSessionsAndReleasesItsAddressButNeverYourself() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.session()
        val added = HubRestCodec.decode<AdminInvitedDto>(client.postJson("/admins", boss, SimpleAdminCreateBody("ann@example.com")).bodyAsText())
        val token = tokenOf(r.hooks.last(MailTemplateId.ADMIN_INVITE).third.getValue("link"), "setup")
        client.postJson("/setup/complete-link", null, LinkPasswordBody(token, newPassword))
        val ann = client.session("ann@example.com", newPassword)

        val self = client.delete("/admin/api/v1/admins/adm_boss") { withSession(boss) }
        assertEquals(HttpStatusCode.Forbidden, self.status)
        assertEquals(SimpleLinkText.REMOVE_SELF, error(self).message)
        assertEquals(HttpStatusCode.NotFound, client.delete("/admin/api/v1/admins/adm_nobody") { withSession(boss) }.status)

        val removed = client.delete("/admin/api/v1/admins/${added.username}") { withSession(boss) }
        assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())
        assertNull(r.admins.getAdmin(added.username))
        assertEquals(HttpStatusCode.Unauthorized, client.get("/admin/api/v1/session") { withSession(ann) }.status)
        assertNull(r.hooks.index["ann@example.com"])
        assertEquals(HttpStatusCode.Unauthorized, client.signIn("ann@example.com", newPassword).status)
    }

    @Test
    fun theLastOrganisationAdminCannotBeRemovedButAHeadCan() {
        val r = Realm()
        assertEquals(AdminRemoval.LastOwner, r.deps.accounts.removeAdmin("adm_boss"))
        val head = assertNotNull(r.deps.accounts.createAdmin("head@example.com", AdminUser.ROLE_DEPT_HEAD, emptyList(), "adm_boss"))
        assertEquals(AdminRemoval.Removed("head@example.com"), r.deps.accounts.removeAdmin(head.admin.username))
        val second = assertNotNull(r.deps.accounts.createAdmin("two@example.com", AdminUser.ROLE_ORG_ADMIN, emptyList(), "adm_boss"))
        assertIs<AdminRemoval.Removed>(r.deps.accounts.removeAdmin("adm_boss"))
        assertEquals(AdminRemoval.LastOwner, r.deps.accounts.removeAdmin(second.admin.username))
    }

    @Test
    fun theDatabaseHoldsOnlyTheHashOfALinkAndTwoRacingUsesSucceedOnce() {
        val r = Realm()
        val created = assertNotNull(r.deps.accounts.createAdmin("ann@example.com", AdminUser.ROLE_ORG_ADMIN, emptyList(), "adm_boss"))
        assertEquals(43, created.link.token.length)
        val stored = r.db.withConnection { c -> c.queryOne("SELECT token_hash FROM admin_setup_links WHERE username = ?", created.admin.username) { it.getString(1) } }
        assertEquals(sha256Hex(created.link.token), stored)
        val dump = r.db.withConnection { c -> c.queryOne("SELECT string_agg(t::text, '|') FROM admin_setup_links t") { it.getString(1) } }.orEmpty()
        assertFalse(created.link.token in dump, "the token itself is never stored")
        assertNull(r.deps.accounts.peek(created.link.token.dropLast(1), LinkPurpose.SETUP), "a malformed token matches nothing")
        assertNull(r.deps.accounts.peek(created.link.token, LinkPurpose.RESET), "a setup token is not a reset token")

        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val results = (1..8).map { pool.submit<LinkTarget?> { start.await(); r.deps.accounts.consume(created.link.token, LinkPurpose.SETUP) } }
        start.countDown()
        val won = results.mapNotNull { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(1, won.size, "exactly one use")
    }

    @Test
    fun aFullHubKnowsNoneOfTheSimpleLinkOrAdminRoutes() = testApplication {
        val r = Realm(simple = false)
        mount(r)
        r.now += 31_000
        val login = client.postJson("/login", null, LoginBody("boss", password, r.admins.generateTotp(assertNotNull(r.admins.getAdmin("boss")?.totpSecret), r.now / 1000)))
        assertEquals(HttpStatusCode.OK, login.status, login.bodyAsText())
        val s = Sess(login.setCookie().first { it.name == "flash_admin_session" }.value, HubRestCodec.decode<LoginDto>(login.bodyAsText()).csrfToken)
        val token = "A".repeat(43)
        val answers = mapOf(
            "forgot" to client.postJson("/password/forgot", null, ForgotPasswordBody("boss@example.com")),
            "reset" to client.postJson("/password/reset", null, LinkPasswordBody(token, newPassword)),
            "setup" to client.postJson("/setup/complete-link", null, LinkPasswordBody(token, newPassword)),
            "confirm" to client.postJson("/email/confirm", null, LinkTokenBody(token)),
            "email" to client.postJson("/account/email", s, AccountEmailBody("new@example.com")),
            "remove" to client.delete("/admin/api/v1/admins/boss") { withSession(s) },
        )
        for ((name, resp) in answers) assertEquals(HttpStatusCode.NotFound, resp.status, name)
        assertTrue(r.hooks.sent.isEmpty())
    }

    companion object {
        private const val BOSS = "boss@example.com"
    }
}
