package com.transfer.flash.server.admin

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.HubAuth
import com.transfer.flash.core.hubprotocol.certs.OrgMemberStatement
import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import com.transfer.flash.core.hubprotocol.rest.DeviceNameRequest
import com.transfer.flash.core.hubprotocol.rest.DeviceNameResponse
import com.transfer.flash.core.hubprotocol.rest.DirectorySyncDto
import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.HubServices
import com.transfer.flash.server.auth.BearerPrincipalResolver
import com.transfer.flash.server.auth.BearerTokenStore
import com.transfer.flash.server.auth.EnrollmentService
import com.transfer.flash.server.auth.HubApiGate
import com.transfer.flash.server.auth.HubRateLimits
import com.transfer.flash.server.auth.InviteScope
import com.transfer.flash.server.auth.SqliteRevocationService
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.installHubApiGate
import com.transfer.flash.server.auth.issue
import com.transfer.flash.server.auth.sign
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.directory.DirectoryActor
import com.transfer.flash.server.directory.OrgMemberStatementSigner
import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.directory.directoryRoutes
import com.transfer.flash.server.identity.DeviceNameService
import com.transfer.flash.server.identity.DeviceStatus
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.identity.deviceNameRoutes
import com.transfer.flash.server.storage.ServerDatabase
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.setCookie
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.transfer.flash.server.testing.PostgresTestDatabase

class AdminDeviceRenameDirectoryTest {

    private val bossPassword = "BossPassword123!"
    private val headPassword = "HeadPassword123!"

    private class Sess(val cookie: String, val csrf: String)

    private inner class Realm {
        var now = System.currentTimeMillis()
        val rootKey = FlashCrypto.generateEcKeyPair()
        val serverKey = FlashCrypto.generateEcKeyPair()
        val db = PostgresTestDatabase.fresh()
        val delegation = DelegationCert.issue(
            rootPrivateKey = rootKey.private,
            rootPublicKey = rootKey.toBase64Spki(),
            delegatePublicKey = serverKey.toBase64Spki(),
            scopes = setOf(DelegationCert.SCOPE_ENROL_MEMBER, DelegationCert.SCOPE_ENROL_ADMIN, DelegationCert.SCOPE_REVOKE_MEMBER),
            validFrom = now - 60_000,
            validTo = now + 400L * 24 * 3600 * 1000,
            maxDevices = 50,
            serial = 1L,
        )
        val identities = IdentityStore.open(db)
        val directory = OrganizationDirectory.open(db, clock = { now })
        val revocations = SqliteRevocationService(db, rootKey.toBase64Spki(), clock = { now })
        val tokens = BearerTokenStore(revocations = revocations)
        val admins = AdminAuthService(printSetupTokenToConsole = false, db = db, clock = { now }, passwordIterations = 1000)
        val audit = AuditLogger(db, clock = { now })
        val deviceNames = DeviceNameService(identities, directory, audit)
        val enrollment = EnrollmentService(
            rootPublicKey = rootKey.toBase64Spki(),
            serverPrivateKey = serverKey.private,
            delegationCert = delegation,
            store = identities,
            revocations = revocations,
            onEnrolled = { event -> HubServices.applyToDirectory(directory, event) },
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
            bearerTokens = tokens,
            limits = HubRateLimits.unlimited(),
            clock = { now },
            deviceNames = deviceNames,
        )
        val bossTotp = admins.generateTotpSecret()
        val headTotp: String

        init {
            directory.statementSigner = OrgMemberStatementSigner { deviceId, subjectPublicKey, departmentId, role, nowMs, serial ->
                val statement = OrgMemberStatement.issue(
                    issuerPrivateKey = serverKey.private,
                    deviceId = deviceId,
                    subjectPublicKey = subjectPublicKey,
                    departmentId = departmentId,
                    role = role,
                    issuedAtMs = nowMs,
                    statementSerial = serial,
                )
                statement to delegation.serial
            }
            admins.addAdminDirectlyForTesting(AdminUser("boss", admins.hashPassword(bossPassword), bossTotp))
            directory.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
            directory.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)
            enrol("dev-a1", "dept-a", "Alpha One")
            enrol("dev-a2", "dept-a", "Alpha Two")
            enrol("dev-b1", "dept-b", "Beta One")
            headTotp = admins.createHead("head-a", headPassword, "boss", "Head Alpha", listOf("dept-a"), null).totpSecret
        }

        fun enrol(id: String, dept: String, friendlyName: String) {
            val key = FlashCrypto.generateEcKeyPair()
            val tok = enrollment.createInvite("https://hub.test", InviteScope(department = dept, expiry = now + 60_000), now).token
            val proof = FlashCrypto.sign(key.private, HubAuth.enrollProofBytes(tok, id, key.toBase64Spki(), enrollment.serverId))
            enrollment.enrollDevice(tok, id, key.toBase64Spki(), proof, friendlyName = friendlyName, currentTimeMs = now).getOrThrow()
        }

        fun bearerFor(id: String): String {
            val dev = identities.device(id)!!
            return tokens.issue(HubPrincipal(id, dev.role, dev.department, dev.serial), now).first
        }

        fun totp(secret: String): String {
            now += 31_000
            return admins.generateTotp(secret, now / 1000)
        }
    }

    private fun HttpRequestBuilder.withSession(s: Sess) {
        header("Cookie", "flash_admin_session=${s.cookie}")
        header("X-CSRF-Token", s.csrf)
        header("Origin", "http://localhost")
    }

    private suspend fun HttpClient.loginAs(r: Realm, user: String, pass: String, secret: String): Sess {
        val resp = post("/admin/api/v1/login") {
            header("Origin", "http://localhost")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(LoginBody(user, pass, r.totp(secret))))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val cookie = resp.setCookie().first { it.name == "flash_admin_session" }.value
        return Sess(cookie, HubRestCodec.decode<LoginDto>(resp.bodyAsText()).csrfToken)
    }

    @Test
    fun adminRenameUpdatesDirectorySyncSetsLockAndUnlockAllowsDeviceRename() = testApplication {
        val r = Realm()
        val resolver = BearerPrincipalResolver(r.tokens)
        application {
            installHubApiGate(HubApiGate(resolver, HubRateLimits.unlimited()))
            routing {
                adminApiRoutes(r.deps)
                directoryRoutes(
                    r.directory,
                    resolver,
                    delegationChain = { listOf(r.delegation) },
                    isNameLocked = r.identities::isNameLocked,
                )
                deviceNameRoutes(r.deviceNames, resolver, HubRateLimits.unlimited())
            }
        }
        val boss = client.loginAs(r, "boss", bossPassword, r.bossTotp)
        val colBearer = r.bearerFor("dev-a2")
        val targetBearer = r.bearerFor("dev-a1")
        val v0 = r.directory.currentVersion

        // 1. Admin rename cleans input, updates both tables, bumps directory version by 1, and locks name.
        val renameResp = client.put("/admin/api/v1/devices/dev-a1") {
            withSession(boss)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceUpdateBody(name = "  HQ  Radio\u202E  ")))
        }
        assertEquals(HttpStatusCode.OK, renameResp.status, renameResp.bodyAsText())
        val dto = HubRestCodec.decode<DeviceDto>(renameResp.bodyAsText())
        assertEquals("HQ Radio", dto.name)
        assertTrue(dto.nameLocked)
        assertEquals("HQ Radio", r.identities.device("dev-a1")!!.name)
        assertEquals("HQ Radio", r.directory.getDepartmentMember("dev-a1")!!.displayName)
        assertEquals(v0 + 1, r.directory.currentVersion)

        // GET /devices and GET /devices/{id} reflect nameLocked.
        val listed = HubRestCodec.decodeList<DeviceDto>(client.get("/admin/api/v1/devices") { withSession(boss) }.bodyAsText())
        assertTrue(listed.first { it.deviceId == "dev-a1" }.nameLocked)
        assertFalse(listed.first { it.deviceId == "dev-a2" }.nameLocked)

        // 2. Directory sync returns the updated displayName to colleagues.
        val sync = HubRestCodec.decode<DirectorySyncDto>(
            client.get("${HubContract.PATH_DIRECTORY_SYNC}?since=$v0") {
                header(HttpHeaders.Authorization, "Bearer $colBearer")
            }.bodyAsText(),
        )
        assertEquals("HQ Radio", sync.members.single { it.deviceId == "dev-a1" }.displayName)

        // 3. Device self-rename is blocked with 409 locked=true.
        val blocked = client.put(HubContract.PATH_DEVICE_NAME) {
            header(HttpHeaders.Authorization, "Bearer $targetBearer")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceNameRequest("My Own Name")))
        }
        assertEquals(HttpStatusCode.Conflict, blocked.status)
        assertEquals(DeviceNameResponse("HQ Radio", locked = true), HubRestCodec.decode(blocked.bodyAsText()))

        // 4. Unchanged admin rename is 200 with zero version bump and zero audit entries.
        val auditCountBefore = r.audit.query(AuditFilter()).size
        val same = client.put("/admin/api/v1/devices/dev-a1") {
            withSession(boss)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceUpdateBody(name = "  HQ Radio ")))
        }
        assertEquals(HttpStatusCode.OK, same.status)
        assertEquals(v0 + 1, r.directory.currentVersion)
        assertEquals(auditCountBefore, r.audit.query(AuditFilter()).size)

        // 5. Unlock clears lock and audits device.name.unlock; device can rename again.
        val unlocked = client.post("/admin/api/v1/devices/dev-a1/unlock-name") {
            withSession(boss)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.OK, unlocked.status, unlocked.bodyAsText())
        val unlockedDto = HubRestCodec.decode<DeviceDto>(unlocked.bodyAsText())
        assertFalse(unlockedDto.nameLocked)
        assertEquals("HQ Radio", unlockedDto.name)
        assertEquals(1, r.audit.query(AuditFilter(actionPrefix = "device.name.unlock")).size)

        val selfAfter = client.put(HubContract.PATH_DEVICE_NAME) {
            header(HttpHeaders.Authorization, "Bearer $targetBearer")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceNameRequest("Field Radio")))
        }
        assertEquals(HttpStatusCode.OK, selfAfter.status)
        assertEquals("Field Radio", r.identities.device("dev-a1")!!.name)
        assertEquals("Field Radio", r.directory.getDepartmentMember("dev-a1")!!.displayName)
    }

    @Test
    fun adminRenameValidationScopeAndRevokedGuardAreEnforced() = testApplication {
        val r = Realm()
        application { routing { adminApiRoutes(r.deps) } }
        val boss = client.loginAs(r, "boss", bossPassword, r.bossTotp)
        val head = client.loginAs(r, "head-a", headPassword, r.headTotp)

        // Blank/control-only name -> 400
        val bad = client.put("/admin/api/v1/devices/dev-a1") {
            withSession(boss)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceUpdateBody(name = "  \u0000\u202E  ")))
        }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        assertEquals("ERR_BAD_REQUEST", HubRestCodec.decode<ErrorBody>(bad.bodyAsText()).code)

        // Head can rename and unlock in own department, gets 404 outside own scope (byte-equivalent to missing).
        val headRenameOwn = client.put("/admin/api/v1/devices/dev-a1") {
            withSession(head)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceUpdateBody(name = "Dept Head Named")))
        }
        assertEquals(HttpStatusCode.OK, headRenameOwn.status)
        assertTrue(HubRestCodec.decode<DeviceDto>(headRenameOwn.bodyAsText()).nameLocked)

        val headUnlockOwn = client.post("/admin/api/v1/devices/dev-a1/unlock-name") {
            withSession(head)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.OK, headUnlockOwn.status)
        assertFalse(HubRestCodec.decode<DeviceDto>(headUnlockOwn.bodyAsText()).nameLocked)

        val crossRename = client.put("/admin/api/v1/devices/dev-b1") {
            withSession(head)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceUpdateBody(name = "Nope")))
        }
        val missingRename = client.put("/admin/api/v1/devices/missing") {
            withSession(head)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceUpdateBody(name = "Nope")))
        }
        assertEquals(HttpStatusCode.NotFound, crossRename.status)
        assertEquals(HttpStatusCode.NotFound, missingRename.status)
        assertEquals(
            HubRestCodec.decode<ErrorBody>(crossRename.bodyAsText()).code,
            HubRestCodec.decode<ErrorBody>(missingRename.bodyAsText()).code,
        )

        val crossUnlock = client.post("/admin/api/v1/devices/dev-b1/unlock-name") {
            withSession(head)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.NotFound, crossUnlock.status)

        // Revoked device rename -> 403
        r.identities.setStatus("dev-a2", DeviceStatus.REVOKED, r.now)
        val revokedRename = client.put("/admin/api/v1/devices/dev-a2") {
            withSession(boss)
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceUpdateBody(name = "Ghost")))
        }
        assertEquals(HttpStatusCode.Forbidden, revokedRename.status)
    }
}
