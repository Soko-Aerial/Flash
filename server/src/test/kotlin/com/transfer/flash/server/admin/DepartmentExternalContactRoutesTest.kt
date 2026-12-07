package com.transfer.flash.server.admin

import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.EnrollmentService
import com.transfer.flash.server.auth.HubRateLimits
import com.transfer.flash.server.auth.SqliteRevocationService
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.issue
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.directory.DirectoryActor
import com.transfer.flash.server.directory.MemberRole
import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.storage.Migrator
import com.transfer.flash.server.storage.ServerDatabase
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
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
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.transfer.flash.server.testing.PostgresTestDatabase

/**
 * Phase 4A (A4A.2 + migration + edge cases): permission, auditing, DTO exposure, and schema migration 6 for
 * department `externalContact`.
 */
class DepartmentExternalContactRoutesTest {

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
        val revocations = SqliteRevocationService(db, "root")
        val rootKey = FlashCrypto.generateEcKeyPair()
        val enrollment = EnrollmentService(
            "root",
            rootKey.private,
            DelegationCert.issue(
                rootPrivateKey = rootKey.private,
                rootPublicKey = rootKey.toBase64Spki(),
                delegatePublicKey = FlashCrypto.generateEcKeyPair().toBase64Spki(),
                scopes = setOf(DelegationCert.SCOPE_ENROL_MEMBER, DelegationCert.SCOPE_ENROL_ADMIN, DelegationCert.SCOPE_REVOKE_MEMBER),
                validFrom = now - 60_000,
                validTo = now + 400L * 24 * 3600 * 1000,
                maxDevices = 50,
                serial = 1L,
            ),
            store = identities,
            revocations = revocations,
        )
        val stepUp = StepUpAuth(admins, identities, revocations, clock = { now })
        val config = ServerConfig(port = 8443, adminPort = 8444, host = "127.0.0.1", dataDir = "./test-data", tlsMode = "proxy")
        val deps = AdminApiDeps(
            web = AdminWeb(admins, externalUrl = "http://localhost", policy = AdminListenerPolicy.Open),
            admins = admins,
            audit = audit,
            directory = directory,
            identities = identities,
            stepUp = stepUp,
            config = config,
            enrollment = enrollment,
            revocations = revocations,
            bearerTokens = null,
            limits = HubRateLimits.unlimited(),
            clock = { now },
        )
        val bossTotp = admins.generateTotpSecret()
        val headATotp: String
        val headBTotp: String

        init {
            admins.addAdminDirectlyForTesting(AdminUser("boss", admins.hashPassword(bossPassword), bossTotp))
            directory.createDepartment("dept-a", "Alpha", emptyList(), hidden = true, externalContact = false, DirectoryActor.CONSOLE)
            directory.createDepartment("dept-b", "Beta", emptyList(), hidden = true, externalContact = false, DirectoryActor.CONSOLE)
            headATotp = admins.createHead("head-a", headPassword, "boss", "Head Alpha", listOf("dept-a"), null).totpSecret
            headBTotp = admins.createHead("head-b", headPassword, "boss", "Head Beta", listOf("dept-b"), null).totpSecret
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

    private suspend inline fun <reified T> HttpClient.putA(path: String, s: Sess?, body: T): HttpResponse =
        put("/admin/api/v1$path") {
            withSession(s)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(body))
        }

    @Test
    fun orgAdminAndOwnHeadCanUpdateExternalContactWhileOtherHeadGets403AndEveryChangeIsAudited() = testApplication {
        val r = Realm()
        mount(r)
        val boss = client.loginAs(r, "boss", bossPassword, r.bossTotp)
        val headA = client.loginAs(r, "head-a", headPassword, r.headATotp)
        val headB = client.loginAs(r, "head-b", headPassword, r.headBTotp)

        // Default is false in AdminDepartmentDto
        val initialA = HubRestCodec.decodeList<AdminDepartmentDto>(
            client.get("/admin/api/v1/departments") { withSession(headA) }.bodyAsText(),
        ).single()
        assertEquals("dept-a", initialA.id)
        assertTrue(initialA.hidden)
        assertFalse(initialA.externalContact)

        // Own head succeeds on externalContact-only update
        val headOk = client.putA("/departments/dept-a", headA, DepartmentBody(externalContact = true))
        assertEquals(HttpStatusCode.OK, headOk.status, headOk.bodyAsText())
        assertTrue(HubRestCodec.decode<AdminDepartmentDto>(headOk.bodyAsText()).externalContact)
        assertTrue(r.directory.getDepartment("dept-a")!!.externalContact)

        // Head of another department gets 403 and setting is unchanged
        val foreignRefused = client.putA("/departments/dept-b", headA, DepartmentBody(externalContact = true))
        assertEquals(HttpStatusCode.Forbidden, foreignRefused.status)
        assertFalse(r.directory.getDepartment("dept-b")!!.externalContact)

        // Own head cannot piggyback name/hidden changes on the same request
        val forgeHidden = client.putA("/departments/dept-a", headA, DepartmentBody(hidden = false, externalContact = false))
        assertEquals(HttpStatusCode.Forbidden, forgeHidden.status)
        assertTrue(r.directory.getDepartment("dept-a")!!.hidden)
        assertTrue(r.directory.getDepartment("dept-a")!!.externalContact)

        // Org admin succeeds on any department
        val bossOk = client.putA("/departments/dept-b", boss, DepartmentBody(externalContact = true))
        assertEquals(HttpStatusCode.OK, bossOk.status)
        assertTrue(r.directory.getDepartment("dept-b")!!.externalContact)

        // Quick double toggle by head-b: last write wins, two audit lines written
        val toggleOff = client.putA("/departments/dept-b", headB, DepartmentBody(externalContact = false))
        assertEquals(HttpStatusCode.OK, toggleOff.status)
        val toggleOn = client.putA("/departments/dept-b", headB, DepartmentBody(externalContact = true))
        assertEquals(HttpStatusCode.OK, toggleOn.status)
        assertTrue(r.directory.getDepartment("dept-b")!!.externalContact)

        val entries = r.audit.query(AuditFilter(actionPrefix = "directory.department.external_contact"))
        assertEquals(4, entries.size)
        val deptBEntries = entries.filter { it.details.contains("department=dept-b") }
        assertEquals(3, deptBEntries.size)
        assertTrue(entries.any { it.actor == "head-a" && it.details.contains("department=dept-a") && it.details.contains("old=false") && it.details.contains("new=true") && it.details.contains("actor=head-a") })
        assertTrue(deptBEntries.any { it.actor == "boss" && it.details.contains("old=false") && it.details.contains("new=true") })
        assertTrue(deptBEntries.any { it.actor == "head-b" && it.details.contains("old=true") && it.details.contains("new=false") })
        assertTrue(deptBEntries.any { it.actor == "head-b" && it.details.contains("old=false") && it.details.contains("new=true") })
    }

    @Test
    fun directorySetDepartmentExternalContactEnforcesDeptAdminScope() {
        val db = PostgresTestDatabase.fresh()
        val dir = OrganizationDirectory.open(db)
        dir.createDepartment("dept-a", "Alpha", listOf("dev-head-a"), hidden = true, externalContact = false, DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", listOf("dev-head-b"), hidden = true, externalContact = false, DirectoryActor.CONSOLE)

        val headAActor = DirectoryActor("dev-head-a", "dept-a", MemberRole.DEPT_ADMIN)
        val memberActor = DirectoryActor("dev-member-a", "dept-a", MemberRole.MEMBER)

        assertTrue(dir.setDepartmentExternalContact("dept-a", true, headAActor).externalContact)
        assertFailsWith<SecurityException> {
            dir.setDepartmentExternalContact("dept-b", true, headAActor)
        }
        assertFailsWith<SecurityException> {
            dir.setDepartmentExternalContact("dept-a", false, memberActor)
        }
        assertFalse(dir.getDepartment("dept-b")!!.externalContact)
    }

    @Test
    fun baselineDefaultsExternalContactToFalseAndPersistsAcrossReopen() {
        // The SQLite-era step 6 (ADD COLUMN external_contact) is part of the M1 Postgres baseline (ADR-394): a row
        // written without the column (as an imported 2.3.x row that predates it would be) still reads as false.
        val db = PostgresTestDatabase.fresh()
        Migrator(db).apply {
            register(OrganizationDirectory.COMPONENT, OrganizationDirectory.MIGRATIONS)
            migrate()
        }
        assertEquals(1, Migrator(db).currentVersion(OrganizationDirectory.COMPONENT))
        db.withTransaction { conn ->
            conn.createStatement().use { st ->
                st.execute("INSERT INTO dir_departments(id, name, admin_ids, hidden, version) VALUES('dept-old', 'Legacy', '', 1, 1)")
            }
        }

        val reopened = OrganizationDirectory.open(db)
        assertEquals(false, reopened.getDepartment("dept-old")?.externalContact)
        assertEquals(true, reopened.getDepartment("dept-old")?.hidden)

        reopened.setDepartmentExternalContact("dept-old", true, DirectoryActor.CONSOLE)
        // Idempotent migration + reload preserves persisted externalContact = true
        val reopenedAgain = OrganizationDirectory.open(db)
        assertEquals(true, reopenedAgain.getDepartment("dept-old")?.externalContact)
    }
}
