@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.server.e2e

import com.transfer.flash.server.admin.OrgListingSettingsDto
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.enterprise.relay.RelaySessionState
import com.transfer.flash.core.common.protocol.FlashEnvelope
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
import com.transfer.flash.core.hubprotocol.relay.AckStatus
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.admin.InviteCreateBody
import com.transfer.flash.server.admin.InviteCreatedDto
import com.transfer.flash.server.admin.LinkPasswordBody
import com.transfer.flash.server.admin.SetupLinkDoneDto
import com.transfer.flash.server.admin.EmailLoginBody
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.http.CsrfGuard
import com.transfer.flash.server.master.MasterConfig
import com.transfer.flash.server.master.MasterServer
import com.transfer.flash.server.master.MasterStrings
import com.transfer.flash.server.master.NewOrg
import com.transfer.flash.server.master.OrgRecord
import com.transfer.flash.server.master.ProvisionOutcome
import com.transfer.flash.server.master.TestMasterRole
import com.transfer.flash.server.master.freshMasterDatabase
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.tenant.HubTenantRuntimeFactory
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The M3 exit test (MASTER-MULTITENANT-PLAN Â§15, M3 "Tests first"): two organisations on one master, real hubs behind the
 * real front door, nothing faked between a device and its organisation's hub.
 *
 * Each organisation's first administrator follows the setup link the master shows (M6), which sets a password and signs
 * them in, and creates an invite, all through `/o/<slug>/console`; the front door's `/console` page sends each address to
 * its own organisation; devices enrol and relay through `/o/<slug>`. Neither organisation finds the other's people
 * or reaches the other's devices, even where both have a device with the same id. One is then suspended: its devices lose
 * the hub while the other keeps relaying, and after resume they come back on their own.
 *
 * The master's public address is `https://flash.test`, because a tenant hub refuses to mint an http invite. The test
 * reaches that address on the front door's loopback port, as the TLS terminator in front of a master delivers it.
 */
class MasterTwoOrganisationsE2eTest {
    private val db = freshMasterDatabase()
    private val dataDir = Files.createTempDirectory("flash-master")
    private val frontPort = ServerSocket(0).use { it.localPort }
    private val consolePort = ServerSocket(0).use { it.localPort }
    private val front = "http://127.0.0.1:$frontPort"
    private val master = MasterServer(
        MasterConfig(dataDir, PUBLIC, bindPort = frontPort, adminBindPort = consolePort),
        db,
        SecretBox.ofKey(ByteArray(32) { 5 }),
        TestMasterRole.databases(),
        HubTenantRuntimeFactory(ServerConfig()),
        trustedProxies = emptyList(),
        inviteSigningFingerprints = emptyList(),
        consoleShared = null,
        listingKey = FlashCrypto.generateEcKeyPair().private,
    ).also { TestMasterRole.reserveOrgIdsWithFreePorts(db) } // after MasterStore created the schema
    private val devices = ArrayList<E2eDevice>()
    private val http = HttpClient.newHttpClient()

    @AfterTest
    fun cleanUp() {
        devices.forEach { it.shutdown() }
        master.stop()
        master.store.orgs().forEach { runCatching { master.databases.drop(it.dbName) } }
        db.close()
        dataDir.toFile().deleteRecursively()
    }

    private fun send(path: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap()): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create(front + path))
            .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
            .apply { if (body != null) header("Content-Type", "application/json") }
            .apply { headers.forEach(::header) }
            .build()
        return http.send(request, HttpResponse.BodyHandlers.ofString())
    }

    /** An organisation created by the master's operator, with the first administrator's setup link it shows once. */
    private fun create(slug: String): Pair<OrgRecord, String> {
        val ready = assertIs<ProvisionOutcome.Ready>(
            runBlocking { master.provisioner.create(NewOrg("Org $slug", slug, 10, "admin@$slug.example"), "ops") },
        )
        val first = assertNotNull(ready.firstAdmin, "a new organisation shows its first admin's setup link")
        assertEquals("admin@$slug.example", first.link.email)
        assertTrue(first.link.link.startsWith("$PUBLIC/o/$slug/console/#/setup/"), first.link.link)
        assertFalse(first.mailSent, "this master has no SMTP")
        return ready.org to first.link.link
    }

    /** The organisation's first administrator, signed in to its console through the front door. */
    private inner class OrgAdmin(val org: OrgRecord, setupLink: String) {
        private val api = "/o/${org.slug}/console/api/v1"
        private val cookie: String
        private val csrf: String

        /** What the administrator does with the link: the setup page posts its token with a new password and is signed in. */
        init {
            val body = HubRestCodec.encode(LinkPasswordBody(setupLink.substringAfterLast('/'), PASSWORD))
            val done = send("$api/setup/complete-link", "POST", body)
            assertEquals(200, done.statusCode(), done.body())
            val session = HubRestCodec.decode<SetupLinkDoneDto>(done.body())
            assertTrue(session.firstAdmin, "the master's link makes the organisation's first admin")
            cookie = done.headers().firstValue("Set-Cookie").get().substringBefore(';')
            csrf = session.csrfToken
            assertEquals(410, send("$api/setup/complete-link", "POST", body).statusCode(), "the link is spent")
            val login = send("$api/login", "POST", HubRestCodec.encode(EmailLoginBody("admin@${org.slug}.example", PASSWORD)))
            assertEquals(200, login.statusCode(), login.body())
        }

        /** The console's "Organisation list" card, read through the front door: what the hub's master hooks answer. */
        fun listing(): OrgListingSettingsDto {
            val got = send("$api/org/listing", headers = mapOf("Cookie" to cookie))
            assertEquals(200, got.statusCode(), got.body())
            return HubRestCodec.decode(got.body())
        }

        /** A one-use invite. It names the organisation's public address; the device dials the front door instead. */
        fun invite(): EnrollmentInvite {
            val created = send(
                "$api/invites", "POST", HubRestCodec.encode(InviteCreateBody(maxUses = 1)),
                mapOf("Cookie" to cookie, CsrfGuard.HEADER to csrf),
            )
            assertEquals(201, created.statusCode(), created.body())
            val invite = assertNotNull(EnrollmentInvite.parseOrNull(HubRestCodec.decode<InviteCreatedDto>(created.body()).link))
            assertEquals("$PUBLIC/o/${org.slug}", invite.serverUrl, "the invite names the organisation's public address")
            assertEquals(org.rootFingerprint, invite.rootFingerprint, "and pins the root the master made for it")
            return invite.copy(serverUrl = "$front/o/${org.slug}")
        }
    }

    private suspend fun enrol(id: String, invite: EnrollmentInvite): E2eDevice =
        E2eDevice(id, null).also { devices += it }.enrolWith(invite)

    private fun envelope(id: String, from: String) =
        FlashEnvelope(id = id, type = "MSG_TEXT", payloadJson = "opaque-$id", senderId = from, sentAt = System.currentTimeMillis())

    private suspend fun E2eDevice.finds(slug: String, deviceId: String): Boolean =
        (client.directory.lookupPerson("$front/o/$slug", deviceId) as? FlashResult.Success)?.value != null

    /** The front door's `/console` form, as a browser on the master's page posts it. */
    private fun consoleEntry(email: String): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI.create("$front/console"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Origin", PUBLIC)
            .POST(HttpRequest.BodyPublishers.ofString("email=" + java.net.URLEncoder.encode(email, Charsets.UTF_8)))
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun twoOrganisationsOnOneMasterStayApartAndOneCanBeSuspended() = runBlocking<Unit> {
        master.start(wait = false)
        val acmeAdmin = create("acme").let { (org, link) -> OrgAdmin(org, link) }
        val betaAdmin = create("beta").let { (org, link) -> OrgAdmin(org, link) }
        val acme = acmeAdmin.org

        // The front door's /console sends each administrator to their own organisation's sign-in.
        for (slug in listOf("acme", "beta")) {
            val entry = consoleEntry("Admin@$slug.example")
            assertEquals(303, entry.statusCode(), entry.body())
            assertEquals("$PUBLIC/o/$slug/console/#/login?email=admin%40$slug.example", entry.headers().firstValue("Location").get())
        }
        assertTrue(consoleEntry("nobody@example.com").body().contains("We don&#39;t have a console account for that email."))

        // Each console reaches the master through its own organisation's hooks: the operator's switch for acme shows in
        // acme's console only, and acme is still not listed while its own switch is off.
        assertTrue(master.operations.setListingAllowed(acme.orgId, true, "ops"))
        assertEquals(true to false, acmeAdmin.listing().let { it.allowedByMaster to it.listedByOrg })
        assertEquals(false, betaAdmin.listing().allowedByMaster)
        assertEquals(404, send("${HubContract.PATH_ORGS}/acme").statusCode())

        val a1 = enrol("a1", acmeAdmin.invite())
        val b1 = enrol("b1", betaAdmin.invite())
        // The same device id in both organisations.
        val a2 = enrol("same-id", acmeAdmin.invite())
        val b2 = enrol("same-id", betaAdmin.invite())

        // Each organisation relays inside itself, through the front door.
        assertTrue(a1.client.relay.sendEnvelope("same-id", envelope("m-acme", "a1")))
        assertNotNull(awaitItem(a2.received) { it.id == "m-acme" }, "acme's same-id receives acme's message")
        assertEquals(AckStatus.DELIVERED, awaitItem(a1.acks) { it.id == "m-acme" }?.status)
        assertTrue(b1.client.relay.sendEnvelope("same-id", envelope("m-beta", "b1")))
        assertNotNull(awaitItem(b2.received) { it.id == "m-beta" }, "beta's same-id receives beta's message")
        delay(300)
        assertTrue(b2.received.none { it.id == "m-acme" } && a2.received.none { it.id == "m-beta" }, "nothing crossed between the organisations")

        // Each directory finds its own people and never the other's; a message to the other's device reaches nobody.
        assertTrue(a1.finds("acme", "same-id") && b1.finds("beta", "same-id"), "a directory finds its own people")
        assertTrue(!a1.finds("acme", "b1") && !b1.finds("beta", "a1"), "a directory never finds the other organisation's people")
        a1.client.relay.sendEnvelope("b1", envelope("m-cross", "a1"))
        delay(500)
        assertTrue(b1.received.none { it.id == "m-cross" }, "acme cannot reach beta's b1")

        // Suspended: acme's front door says so and its devices lose the hub; beta carries on.
        assertTrue(master.operations.suspend(acme.orgId, "unpaid", "ops"))
        val refused = send("/o/acme${HubContract.PATH_HUB_INFO}")
        assertEquals(403, refused.statusCode())
        assertTrue(MasterStrings.ORG_SUSPENDED in refused.body(), refused.body())
        assertTrue(eventually(15_000) { a1.client.relay.state.value != RelaySessionState.CONNECTED }, "acme's device loses the hub")
        assertTrue(b1.client.relay.sendEnvelope("same-id", envelope("m-after", "b1")))
        assertNotNull(awaitItem(b2.received) { it.id == "m-after" }, "beta still relays while acme is suspended")
        assertEquals(200, send("/o/beta${HubContract.PATH_HUB_INFO}").statusCode())

        // Resumed: acme's devices come back on their own.
        assertTrue(master.operations.resume(acme.orgId, "ops"))
        a1.awaitConnected(60_000)
        a2.awaitConnected(60_000)
        assertTrue(a1.client.relay.sendEnvelope("same-id", envelope("m-back", "a1")))
        assertNotNull(awaitItem(a2.received, 15_000) { it.id == "m-back" }, "acme relays again after resume")
        assertNull(b2.received.firstOrNull { it.id == "m-back" }, "and still only inside acme")
    }

    @Test
    fun theFrontDoorNeverShowsTheMasterConsoleOrAHubsManagementPaths() = runBlocking<Unit> {
        master.start(wait = false)
        create("acme")
        for (path in listOf("/master/", "/master/api/v1/orgs", "/o/acme/metrics", "/o/acme${HubContract.PATH_HEALTH}/detail", "/o/acme/admin/", "/admin/")) {
            assertEquals(404, send(path).statusCode(), path)
        }
        assertEquals(200, send("/o/acme${HubContract.PATH_HUB_INFO}").statusCode(), "the organisation itself is served")
        val console = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:$consolePort/master/")).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, console.statusCode(), "the master console is on its own loopback bind")
    }

    private companion object {
        const val PUBLIC = "https://flash.test"
        const val PASSWORD = "correct-horse-battery-9"
    }
}
