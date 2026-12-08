@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.server.e2e

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.EnrollmentOutcome
import com.transfer.flash.core.enterprise.relay.KtorRelayTransport
import com.transfer.flash.core.enterprise.relay.RelayIdentity
import com.transfer.flash.core.enterprise.relay.RelaySigner
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.HubAuth
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.core.hubprotocol.rest.AuthChallengeResponse
import com.transfer.flash.core.hubprotocol.rest.DeviceNameRequest
import com.transfer.flash.core.hubprotocol.rest.DeviceNameResponse
import com.transfer.flash.core.hubprotocol.rest.DirectorySyncDto
import com.transfer.flash.core.hubprotocol.rest.EnrollResponse
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.MeDto
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.enterprise.HubClientAuth
import com.transfer.flash.server.admin.AdminUser
import com.transfer.flash.server.admin.DeviceDto
import com.transfer.flash.server.admin.LoginBody
import com.transfer.flash.server.admin.LoginDto
import com.transfer.flash.server.auth.HubRateLimits
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.sign
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.directory.DirectoryActor
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.setCookie
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class E2eDeviceNameContractTest {

    private val hubs = ArrayList<E2eHub>()
    private val devices = ArrayList<E2eDevice>()
    private val http = HttpClient(CIO) { install(WebSockets) }

    @AfterTest
    fun cleanUp() {
        http.close()
        devices.forEach { it.shutdown() }
        hubs.forEach { it.close() }
    }

    private suspend fun bearer(d: E2eDevice): String = assertNotNull(d.client.session.bearer(forceRefresh = true))

    @Test
    fun deviceRenamePropagatesViaDirectorySyncCursorAndAdminApi() = runBlocking<Unit> {
        val hub = E2eHub(limits = { HubRateLimits.unlimited() }).provision().start().also { hubs += it }
        hub.services.directory.createDepartment("eng", "Engineering", emptyList(), DirectoryActor.CONSOLE)

        val devA = E2eDevice("dev-a", hub).also { devices += it }
        val devB = E2eDevice("dev-b", hub).also { devices += it }
        val devC = E2eDevice("dev-c", hub).also { devices += it }
        assertIs<EnrollmentOutcome.Enrolled>(devA.client.enroll(hub.invite(department = "eng")))
        devB.enrolAndConnect(department = "eng")
        assertIs<EnrollmentOutcome.Enrolled>(devC.client.enroll(hub.invite(department = "eng")))

        val vBeforeRename = hub.services.directory.currentVersion

        val bearerA = bearer(devA)
        val bearerB = bearer(devB)
        val putResp = http.put("${hub.url}${HubContract.PATH_DEVICE_NAME}") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer $bearerA")
            setBody(HubRestCodec.encode(DeviceNameRequest("  Aurora\u202E  ")))
        }
        assertEquals(200, putResp.status.value, putResp.bodyAsText())
        assertEquals(DeviceNameResponse("Aurora", locked = false), HubRestCodec.decode(putResp.bodyAsText()))

        // Connected colleague receives directory sync broadcast over relay.
        val syncMeta = awaitItem(devB.metas) { it.action == RelayFrame.Meta.ACTION_DIR_SYNC }
        assertNotNull(syncMeta, "connected peer must receive ACTION_DIR_SYNC on rename")

        // Colleague reads via /api/v1/directory/sync using cursor pagination (limit=1 across all members).
        val collected = ArrayList<String>()
        var cursor: String? = null
        while (true) {
            val q = buildString {
                append("since=0&limit=1")
                if (cursor != null) append("&cursor=$cursor")
            }
            val syncText = http.get("${hub.url}${HubContract.PATH_DIRECTORY_SYNC}?$q") {
                header(HttpHeaders.Authorization, "Bearer $bearerB")
            }.bodyAsText()
            val page = HubRestCodec.decode<DirectorySyncDto>(syncText)
            page.members.forEach { collected += "${it.deviceId}:${it.displayName}" }
            cursor = page.nextCursor
            if (cursor == null) break
        }
        assertTrue("dev-a:Aurora" in collected, "full paged sync must carry Aurora: $collected")
        assertEquals(1, collected.count { it.startsWith("dev-a:") }, "dev-a must appear exactly once: $collected")

        // Incremental sync since vBeforeRename returns dev-a once, and since currentVersion returns empty.
        val incremental = HubRestCodec.decode<DirectorySyncDto>(
            http.get("${hub.url}${HubContract.PATH_DIRECTORY_SYNC}?since=$vBeforeRename&limit=10") {
                header(HttpHeaders.Authorization, "Bearer $bearerB")
            }.bodyAsText(),
        )
        assertEquals(listOf("dev-a"), incremental.members.map { it.deviceId })
        assertEquals("Aurora", incremental.members.single().displayName)

        // Cursor from an earlier version in incremental sync still yields the newly renamed row once.
        val pageOneBeforeRename = HubRestCodec.decode<DirectorySyncDto>(
            http.get("${hub.url}${HubContract.PATH_DIRECTORY_SYNC}?since=0&limit=1") {
                header(HttpHeaders.Authorization, "Bearer $bearerB")
            }.bodyAsText(),
        )
        val firstCursor = assertNotNull(pageOneBeforeRename.nextCursor)
        val vBeforeSecondRename = hub.services.directory.currentVersion
        val put2 = http.put("${hub.url}${HubContract.PATH_DEVICE_NAME}") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer $bearerA")
            setBody(HubRestCodec.encode(DeviceNameRequest("Borealis")))
        }
        assertEquals(200, put2.status.value)
        val afterSecondWithOldCursor = HubRestCodec.decode<DirectorySyncDto>(
            http.get("${hub.url}${HubContract.PATH_DIRECTORY_SYNC}?since=0&limit=10&cursor=$firstCursor") {
                header(HttpHeaders.Authorization, "Bearer $bearerB")
            }.bodyAsText(),
        )
        assertEquals(1, afterSecondWithOldCursor.members.count { it.deviceId == "dev-a" && it.displayName == "Borealis" })

        val emptyAtHead = HubRestCodec.decode<DirectorySyncDto>(
            http.get("${hub.url}${HubContract.PATH_DIRECTORY_SYNC}?since=${hub.services.directory.currentVersion}&limit=10") {
                header(HttpHeaders.Authorization, "Bearer $bearerB")
            }.bodyAsText(),
        )
        assertTrue(emptyAtHead.members.isEmpty())
        assertNull(emptyAtHead.nextCursor)
        assertFalse(emptyAtHead.fullResync)
        assertTrue(vBeforeSecondRename < hub.services.directory.currentVersion)

        // /api/v1/directory/me reflects new name and unlocked status.
        val me = HubRestCodec.decode<MeDto>(
            http.get("${hub.url}${HubContract.PATH_DIRECTORY_ME}") {
                header(HttpHeaders.Authorization, "Bearer $bearerA")
            }.bodyAsText(),
        )
        assertEquals("Borealis", me.displayName)
        assertFalse(me.nameLocked)

        // Admin API reflects the new name.
        val totpSecret = hub.services.admins.generateTotpSecret()
        hub.services.admins.addAdminDirectlyForTesting(
            AdminUser("boss", hub.services.admins.hashPassword("BossPassword123!"), totpSecret),
        )
        hub.clock.advance(31_000L)
        val login = http.post("${hub.url}/admin/api/v1/login") {
            header("Origin", hub.url)
            contentType(ContentType.Application.Json)
            setBody(
                HubRestCodec.encode(
                    LoginBody(
                        "boss",
                        "BossPassword123!",
                        hub.services.admins.generateTotp(totpSecret, hub.clock.now() / 1000L),
                    ),
                ),
            )
        }
        assertEquals(200, login.status.value, login.bodyAsText())
        val cookie = login.setCookie().first { it.name == "flash_admin_session" }.value
        val csrf = HubRestCodec.decode<LoginDto>(login.bodyAsText()).csrfToken
        val adminDev = HubRestCodec.decode<DeviceDto>(
            http.get("${hub.url}/admin/api/v1/devices/dev-a") {
                header("Cookie", "flash_admin_session=$cookie")
                header("X-CSRF-Token", csrf)
                header("Origin", hub.url)
            }.bodyAsText(),
        )
        assertEquals("Borealis", adminDev.name)
        assertFalse(adminDev.nameLocked)
    }

    @Test
    fun oldClientsEnrollRenewWithoutFriendlyNameAndRelayHelloStaysPresenceOnly() = runBlocking<Unit> {
        val hub = E2eHub(limits = { HubRateLimits.unlimited() }).provision(validDays = 30).start().also { hubs += it }
        hub.services.directory.createDepartment("eng", "Engineering", emptyList(), DirectoryActor.CONSOLE)

        // 1. Legacy EnrollRequest JSON omitting friendlyName still works.
        val key = FlashCrypto.generateEcKeyPair()
        val invite = hub.invite(department = "eng")
        val enrollProof = FlashCrypto.sign(key.private, HubAuth.enrollProofBytes(invite.token, "legacy-dev", key.toBase64Spki(), hub.serverId))
        val legacyEnrollJson = """{"token":"${invite.token}","deviceId":"legacy-dev","subjectPublicKey":"${key.toBase64Spki()}","proof":"$enrollProof"}"""
        val enrollResp = http.post("${hub.url}${HubContract.PATH_ENROLL}") {
            contentType(ContentType.Application.Json)
            setBody(legacyEnrollJson)
        }
        assertEquals(200, enrollResp.status.value, enrollResp.bodyAsText())
        val enrolled = HubRestCodec.decode<EnrollResponse>(enrollResp.bodyAsText())
        assertEquals("", hub.services.identities.device("legacy-dev")!!.name)

        // Rename via admin so hub_devices.name and dir_members.display_name are "Authoritative Name".
        hub.services.deviceNames.setName("legacy-dev", "Authoritative Name", "boss", com.transfer.flash.server.identity.NameChangeSource.ADMIN)

        // 2. Legacy RenewRequest JSON omitting friendlyName still succeeds and keeps the stored name.
        hub.clock.advance(29L * 24 * 60 * 60 * 1000L)
        val ch = HubRestCodec.decode<AuthChallengeResponse>(http.get("${hub.url}${HubContract.PATH_AUTH_CHALLENGE}").bodyAsText())
        val cn = HubClientAuth.newNonce()
        val renewSig = FlashCrypto.sign(
            key.private,
            HubAuth.renewProofBytes(hub.serverId, ch.serverNonce, cn, "legacy-dev", enrolled.deviceCert.serial, enrolled.deviceCert.subjectPublicKey),
        )
        val certJson = HubRestCodec.encode(enrolled.deviceCert)
        val chainJson = HubRestCodec.encode(enrolled.delegationChain)
        val legacyRenewJson = """{"serverNonce":"${ch.serverNonce}","clientNonce":"$cn","deviceId":"legacy-dev","deviceCert":$certJson,"delegationChain":$chainJson,"signature":"$renewSig"}"""
        val renewResp = http.post("${hub.url}${HubContract.PATH_ENROLL_RENEW}") {
            contentType(ContentType.Application.Json)
            setBody(legacyRenewJson)
        }
        assertEquals(200, renewResp.status.value, renewResp.bodyAsText())
        val renewed = HubRestCodec.decode<EnrollResponse>(renewResp.bodyAsText())
        assertEquals("Authoritative Name", hub.services.identities.device("legacy-dev")!!.name)
        assertEquals("Authoritative Name", hub.services.directory.getDepartmentMember("legacy-dev")!!.displayName)

        // 3. Relay Hello with hostile/blank or different name never overwrites hub_devices or dir_members, while presence still works.
        fun legacyIdentity(name: String) = RelayIdentity(
            deviceId = "legacy-dev",
            friendlyName = name,
            deviceCert = renewed.deviceCert,
            delegationChain = renewed.delegationChain,
            expectedServerId = hub.serverId,
            signer = RelaySigner { bytes -> java.util.Base64.getDecoder().decode(FlashCrypto.sign(key.private, bytes)) },
        )

        val transport1 = KtorRelayTransport(client = http, handshakeTimeoutMs = 3_000L, connectTimeoutMs = 5_000L)
        assertTrue(transport1.connect(hub.url, legacyIdentity("\u0000\u202E")), "blank Hello must still connect: ${transport1.lastFailure}")
        // The hub queues WELCOME before it registers the session (RelayFrameRouter: nothing may precede WELCOME), so connect()
        // can return a moment before the pool holds the session. Wait for it instead of racing it (ERROR-1138).
        eventually { hub.services.engine.connectionPool.get("legacy-dev")?.friendlyName == "Authoritative Name" }
        assertTrue(hub.services.engine.connectionPool.isConnected("legacy-dev"))
        assertEquals(
            "Authoritative Name",
            hub.services.engine.connectionPool.get("legacy-dev")!!.friendlyName,
            "clean()==null on Hello must fall back to stored/principal name",
        )
        transport1.disconnect()

        val transport2 = KtorRelayTransport(client = http, handshakeTimeoutMs = 3_000L, connectTimeoutMs = 5_000L)
        assertTrue(transport2.connect(hub.url, legacyIdentity("  Spoofed\u202E  Name  ")), "different Hello must still connect: ${transport2.lastFailure}")
        // Same race, plus the first session may still be in the pool until the hub sees it close (ERROR-1138).
        eventually { hub.services.engine.connectionPool.get("legacy-dev")?.friendlyName == "Spoofed Name" }
        assertTrue(hub.services.engine.connectionPool.isConnected("legacy-dev"))
        assertEquals("Spoofed Name", hub.services.engine.connectionPool.get("legacy-dev")!!.friendlyName)
        assertEquals("Authoritative Name", hub.services.identities.device("legacy-dev")!!.name)
        assertEquals("Authoritative Name", hub.services.directory.getDepartmentMember("legacy-dev")!!.displayName)
        transport2.disconnect()
    }
}
