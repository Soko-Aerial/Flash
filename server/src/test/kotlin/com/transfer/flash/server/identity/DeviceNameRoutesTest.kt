package com.transfer.flash.server.identity

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.HubAuth
import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import com.transfer.flash.core.hubprotocol.rest.DeviceNameRequest
import com.transfer.flash.core.hubprotocol.rest.DeviceNameResponse
import com.transfer.flash.core.hubprotocol.rest.EnrollResponse
import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.MeDto
import com.transfer.flash.core.hubprotocol.rest.RenewRequest
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.HubServices
import com.transfer.flash.server.admin.AuditFilter
import com.transfer.flash.server.admin.AuditLogger
import com.transfer.flash.server.auth.BearerPrincipalResolver
import com.transfer.flash.server.auth.BearerTokenStore
import com.transfer.flash.server.auth.ChallengeResponseAuth
import com.transfer.flash.server.auth.EnrollmentService
import com.transfer.flash.server.auth.HubApiGate
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.auth.InviteScope
import com.transfer.flash.server.auth.SqliteRevocationService
import com.transfer.flash.server.auth.authRoutes
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.installHubApiGate
import com.transfer.flash.server.auth.issue
import com.transfer.flash.server.auth.sign
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.directory.DirectoryActor
import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.directory.directoryRoutes
import com.transfer.flash.server.storage.ServerDatabase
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
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.security.KeyPair
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import com.transfer.flash.server.testing.PostgresTestDatabase

class DeviceNameRoutesTest {

    private class World(
        val limits: HubRateLimits = HubRateLimits.unlimited(),
    ) {
        var now = System.currentTimeMillis()
        val rootKey = FlashCrypto.generateEcKeyPair()
        val serverKey = FlashCrypto.generateEcKeyPair()
        val delegation = DelegationCert.issue(
            rootPrivateKey = rootKey.private,
            rootPublicKey = rootKey.toBase64Spki(),
            delegatePublicKey = serverKey.toBase64Spki(),
            scopes = setOf(DelegationCert.SCOPE_ENROL_MEMBER, DelegationCert.SCOPE_REVOKE_MEMBER),
            validFrom = now - 60_000,
            validTo = now + 5 * 365L * 24 * 3600 * 1000,
            maxDevices = 50,
            serial = 1L,
        )
        val db = PostgresTestDatabase.fresh()
        val identities = IdentityStore.open(db)
        val directory = OrganizationDirectory.open(db, clock = { now })
        val revocations = SqliteRevocationService(db, rootKey.toBase64Spki(), clock = { now })
        val tokens = BearerTokenStore(revocations = revocations)
        val audit = AuditLogger(db, clock = { now })
        val deviceNames = DeviceNameService(identities, directory, audit)
        val challengeAuth = ChallengeResponseAuth(
            rootPublicKey = rootKey.toBase64Spki(),
            revocationListProvider = { revocations.current() },
            revocations = revocations,
            deviceRegistry = { id -> identities.device(id) },
        )
        val enrollment = EnrollmentService(
            rootPublicKey = rootKey.toBase64Spki(),
            serverPrivateKey = serverKey.private,
            delegationCert = delegation,
            store = identities,
            revocations = revocations,
            onEnrolled = { event -> HubServices.applyToDirectory(directory, event) },
        )

        init {
            directory.createDepartment("eng", "Engineering", emptyList(), DirectoryActor.CONSOLE)
        }

        fun enrol(id: String, name: String = "Initial $id"): KeyPair {
            val key = FlashCrypto.generateEcKeyPair()
            val token = enrollment.createInvite("https://hub.test", InviteScope(department = "eng", expiry = now + 60_000), now).token
            val proof = FlashCrypto.sign(key.private, HubAuth.enrollProofBytes(token, id, key.toBase64Spki(), enrollment.serverId))
            enrollment.enrollDevice(token, id, key.toBase64Spki(), proof, friendlyName = name, currentTimeMs = now).getOrThrow()
            return key
        }

        fun bearerFor(id: String): String {
            val dev = identities.device(id)!!
            return tokens.issue(HubPrincipal(id, dev.role, dev.department, dev.serial), now).first
        }
    }

    @Test
    fun putDeviceNameHappyPathCleansInputUpdatesBothTablesAndIgnoresExtraBodyIds() = testApplication {
        val w = World()
        w.enrol("dev-a", "Old A")
        w.enrol("dev-b", "Old B")
        val bearerA = w.bearerFor("dev-a")
        val resolver = BearerPrincipalResolver(w.tokens)
        application {
            installHubApiGate(HubApiGate(resolver, w.limits))
            routing {
                deviceNameRoutes(w.deviceNames, resolver, w.limits)
                directoryRoutes(w.directory, resolver, limits = w.limits, isNameLocked = w.identities::isNameLocked)
            }
        }

        val v0 = w.directory.currentVersion
        // Even if a hostile client includes another deviceId in raw JSON, only the bearer principal is updated.
        val resp = client.put(HubContract.PATH_DEVICE_NAME) {
            header(HttpHeaders.Authorization, "Bearer $bearerA")
            contentType(ContentType.Application.Json)
            setBody("""{"deviceId":"dev-b","name":"  Aurora\u202E   e\u0301  "}""")
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val dto = HubRestCodec.decode<DeviceNameResponse>(resp.bodyAsText())
        assertEquals("Aurora é", dto.name)
        assertFalse(dto.locked)

        assertEquals("Aurora é", w.identities.device("dev-a")!!.name)
        assertEquals("Aurora é", w.directory.getDepartmentMember("dev-a")!!.displayName)
        assertEquals("Old B", w.identities.device("dev-b")!!.name)
        assertEquals(v0 + 1, w.directory.currentVersion)

        // Unchanged name returns 200 with zero version bump and zero additional audit entries.
        val auditBefore = w.audit.query(AuditFilter()).size
        val same = client.put(HubContract.PATH_DEVICE_NAME) {
            header(HttpHeaders.Authorization, "Bearer $bearerA")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceNameRequest("  Aurora   é ")))
        }
        assertEquals(HttpStatusCode.OK, same.status)
        assertEquals(v0 + 1, w.directory.currentVersion)
        assertEquals(auditBefore, w.audit.query(AuditFilter()).size)

        val me = HubRestCodec.decode<MeDto>(
            client.get(HubContract.PATH_DIRECTORY_ME) {
                header(HttpHeaders.Authorization, "Bearer $bearerA")
            }.bodyAsText(),
        )
        assertEquals("Aurora é", me.displayName)
        assertFalse(me.nameLocked)
    }

    @Test
    fun authActiveStatusValidationLockAndBoundsAreEnforced() = testApplication {
        val w = World()
        w.enrol("dev-a", "Alpha")
        w.enrol("dev-revoked", "Revoked")
        w.enrol("dev-left", "Left")
        val bearerA = w.bearerFor("dev-a")
        val bearerRevoked = w.bearerFor("dev-revoked")
        val bearerLeft = w.bearerFor("dev-left")
        w.identities.setStatus("dev-revoked", DeviceStatus.REVOKED, w.now)
        w.identities.setStatus("dev-left", DeviceStatus.UNENROLLED, w.now)
        val resolver = BearerPrincipalResolver(w.tokens)

        application {
            installHubApiGate(HubApiGate(resolver, w.limits))
            routing {
                deviceNameRoutes(w.deviceNames, resolver, w.limits)
                directoryRoutes(w.directory, resolver, limits = w.limits, isNameLocked = w.identities::isNameLocked)
            }
        }

        // Unauthenticated -> 401
        val unauth = client.put(HubContract.PATH_DEVICE_NAME) {
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceNameRequest("X")))
        }
        assertEquals(HttpStatusCode.Unauthorized, unauth.status)

        // Revoked / Unenrolled -> 403
        for (tok in listOf(bearerRevoked, bearerLeft)) {
            val inactive = client.put(HubContract.PATH_DEVICE_NAME) {
                header(HttpHeaders.Authorization, "Bearer $tok")
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(DeviceNameRequest("X")))
            }
            assertEquals(HttpStatusCode.Forbidden, inactive.status, inactive.bodyAsText())
        }

        // Bad JSON and empty / control-only names -> 400
        for (badBody in listOf(
            "{not json",
            HubRestCodec.encode(DeviceNameRequest("")),
            HubRestCodec.encode(DeviceNameRequest("   ")),
            HubRestCodec.encode(DeviceNameRequest("\u0000\u202E\u200B")),
        )) {
            val bad = client.put(HubContract.PATH_DEVICE_NAME) {
                header(HttpHeaders.Authorization, "Bearer $bearerA")
                contentType(ContentType.Application.Json)
                setBody(badBody)
            }
            assertEquals(HttpStatusCode.BadRequest, bad.status, badBody)
            assertEquals(HubErrorCodes.ERR_BAD_REQUEST, HubRestCodec.decode<ErrorBody>(bad.bodyAsText()).code)
        }

        // Oversized body (> 64 KiB) -> 413
        val huge = HubRestCodec.encode(DeviceNameRequest("A".repeat(70_000)))
        val tooLarge = client.put(HubContract.PATH_DEVICE_NAME) {
            header(HttpHeaders.Authorization, "Bearer $bearerA")
            contentType(ContentType.Application.Json)
            setBody(huge)
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, tooLarge.status)

        // Admin lock -> 409 DeviceNameResponse(currentName, locked = true)
        w.deviceNames.setName("dev-a", "Admin Chosen", "boss", NameChangeSource.ADMIN)
        val lockedResp = client.put(HubContract.PATH_DEVICE_NAME) {
            header(HttpHeaders.Authorization, "Bearer $bearerA")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceNameRequest("Self Attempt")))
        }
        assertEquals(HttpStatusCode.Conflict, lockedResp.status, lockedResp.bodyAsText())
        val lockedDto = HubRestCodec.decode<DeviceNameResponse>(lockedResp.bodyAsText())
        assertEquals("Admin Chosen", lockedDto.name)
        assertTrue(lockedDto.locked)

        val me = HubRestCodec.decode<MeDto>(
            client.get(HubContract.PATH_DIRECTORY_ME) {
                header(HttpHeaders.Authorization, "Bearer $bearerA")
            }.bodyAsText(),
        )
        assertEquals("Admin Chosen", me.displayName)
        assertTrue(me.nameLocked)
    }

    @Test
    fun rateLimitsAfterBurstWithRetryAfter() = testApplication {
        val w = World(limits = HubRateLimits(clock = { 0L }))
        w.enrol("dev-a", "Start")
        val bearer = w.bearerFor("dev-a")
        val resolver = BearerPrincipalResolver(w.tokens)
        application {
            installHubApiGate(HubApiGate(resolver, w.limits))
            routing { deviceNameRoutes(w.deviceNames, resolver, w.limits) }
        }

        val statuses = (1..12).map { i ->
            client.put(HubContract.PATH_DEVICE_NAME) {
                header(HttpHeaders.Authorization, "Bearer $bearer")
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(DeviceNameRequest("Name $i")))
            }.status.value
        }
        assertEquals(10, statuses.count { it == 200 }, "burst of 10 allowed: $statuses")
        assertTrue(429 in statuses, "11th+ request must be rate limited: $statuses")
        val limited = client.put(HubContract.PATH_DEVICE_NAME) {
            header(HttpHeaders.Authorization, "Bearer $bearer")
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(DeviceNameRequest("Name 13")))
        }
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertNotNull(limited.headers[HttpHeaders.RetryAfter])
        assertEquals(HubErrorCodes.ERR_RATE_LIMIT, HubRestCodec.decode<ErrorBody>(limited.bodyAsText()).code)
    }

    @Test
    fun renewBestEffortUpdatesUnlockedNameAndNeverFailsCertRenewalWhenLockedOrInvalid() = testApplication {
        val w = World()
        val resolver = BearerPrincipalResolver(w.tokens)
        application {
            installHubApiGate(HubApiGate(resolver, w.limits))
            routing {
                authRoutes(
                    challengeAuth = w.challengeAuth,
                    enrollmentService = w.enrollment,
                    bearerTokens = w.tokens,
                    revocations = w.revocations,
                    directory = w.directory,
                    audit = w.audit,
                    limits = w.limits,
                    clock = { w.now },
                    principalResolver = resolver,
                    deviceNames = w.deviceNames,
                )
            }
        }

        val key2 = FlashCrypto.generateEcKeyPair()
        val tok2 = w.enrollment.createInvite("https://hub.test", InviteScope(department = "eng", expiry = w.now + 60_000), w.now).token
        val proof2 = FlashCrypto.sign(key2.private, HubAuth.enrollProofBytes(tok2, "dev-renew", key2.toBase64Spki(), w.enrollment.serverId))
        val enrolled = w.enrollment.enrollDevice(tok2, "dev-renew", key2.toBase64Spki(), proof2, friendlyName = "Initial", currentTimeMs = w.now).getOrThrow()
        w.now = enrolled.deviceCert.validTo - 24 * 60 * 60 * 1000L

        suspend fun renewWith(cert: com.transfer.flash.core.hubprotocol.certs.DeviceCert, name: String?): EnrollResponse {
            w.now = maxOf(w.now, cert.validTo - 24 * 60 * 60 * 1000L)
            val ch = w.challengeAuth.generateChallenge(w.now)
            val cn = "client-nonce-${w.now++}"
            val sig = FlashCrypto.sign(
                key2.private,
                HubAuth.renewProofBytes(w.enrollment.serverId, ch.serverNonce, cn, "dev-renew", cert.serial, cert.subjectPublicKey),
            )
            val resp = client.post(HubContract.PATH_ENROLL_RENEW) {
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(RenewRequest(ch.serverNonce, cn, "dev-renew", cert, signature = sig, friendlyName = name)))
            }
            assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
            return HubRestCodec.decode(resp.bodyAsText())
        }

        // 1. Unlocked device: renew with friendlyName updates hub_devices and dir_members.
        val r1 = renewWith(enrolled.deviceCert, "  Renewed Name  ")
        assertEquals("Renewed Name", w.identities.device("dev-renew")!!.name)
        assertEquals("Renewed Name", w.directory.getDepartmentMember("dev-renew")!!.displayName)

        // 2. Invalid friendlyName on renew: renewal STILL succeeds (200) and keeps existing name.
        val r2 = renewWith(r1.deviceCert, "\u0000\u202E")
        assertEquals("Renewed Name", w.identities.device("dev-renew")!!.name)

        // 3. Admin-locked device: renew with friendlyName STILL succeeds (200) and keeps admin-locked name.
        w.deviceNames.setName("dev-renew", "Admin Locked", "boss", NameChangeSource.ADMIN)
        renewWith(r2.deviceCert, "Attempted Override")
        assertEquals("Admin Locked", w.identities.device("dev-renew")!!.name)
        assertEquals("Admin Locked", w.directory.getDepartmentMember("dev-renew")!!.displayName)
        assertTrue(w.identities.isNameLocked("dev-renew"))
    }
}
