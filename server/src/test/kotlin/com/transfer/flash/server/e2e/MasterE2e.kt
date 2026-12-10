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
 * A real master on the test PostgreSQL with real organisation hubs behind its front door, as a device and an organisation
 * administrator reach them (MasterTwoOrganisationsE2eTest, MasterLoadTest).
 *
 * The master's public address is [public] (https, because a tenant hub refuses to mint an http invite); requests reach it on
 * the front door's loopback port, as the TLS terminator in front of a master delivers them.
 */
class MasterE2e(val public: String = "https://flash.test", trustedProxies: List<String> = emptyList()) {
    val db = freshMasterDatabase()
    val dataDir = Files.createTempDirectory("flash-master")
    val frontPort = ServerSocket(0).use { it.localPort }
    val consolePort = ServerSocket(0).use { it.localPort }
    val front = "http://127.0.0.1:$frontPort"
    val master = MasterServer(
        MasterConfig(dataDir, public, bindPort = frontPort, adminBindPort = consolePort),
        db,
        SecretBox.ofKey(ByteArray(32) { 5 }),
        TestMasterRole.databases(),
        HubTenantRuntimeFactory(ServerConfig()),
        trustedProxies = trustedProxies,
        inviteSigningFingerprints = emptyList(),
        consoleShared = null,
        listingKey = FlashCrypto.generateEcKeyPair().private,
    ).also { TestMasterRole.reserveOrgIdsWithFreePorts(db) } // after MasterStore created the schema
    val devices = ArrayList<E2eDevice>()
    val http: HttpClient = HttpClient.newHttpClient()

    /** Stops every device and the master, and drops what it created. */
    fun close() {
        devices.forEach { it.shutdown() }
        master.stop()
        master.store.orgs().forEach { runCatching { master.databases.drop(it.dbName) } }
        db.close()
        dataDir.toFile().deleteRecursively()
    }

    fun send(path: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap()): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create(front + path))
            .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
            .apply { if (body != null) header("Content-Type", "application/json") }
            .apply { headers.forEach(::header) }
            .build()
        return http.send(request, HttpResponse.BodyHandlers.ofString())
    }

    /** An organisation created by the master's operator, with the first administrator's setup link it shows once. */
    fun create(slug: String, maxDevices: Long = 10): Pair<OrgRecord, String> {
        val ready = assertIs<ProvisionOutcome.Ready>(
            runBlocking { master.provisioner.create(NewOrg("Org $slug", slug, maxDevices, "admin@$slug.example"), "ops") },
        )
        val first = assertNotNull(ready.firstAdmin, "a new organisation shows its first admin's setup link")
        assertEquals("admin@$slug.example", first.link.email)
        assertTrue(first.link.link.startsWith("$public/o/$slug/console/#/setup/"), first.link.link)
        assertFalse(first.mailSent, "this master has no SMTP")
        return ready.org to first.link.link
    }

    /** The organisation's first administrator, signed in to its console through the front door. */
    inner class OrgAdmin(val org: OrgRecord, setupLink: String) {
        private val api = "/o/${org.slug}/console/api/v1"
        private val cookie: String
        private val csrf: String

        /** What the administrator does with the link: the setup page posts its token with a new password and is signed in. */
        init {
            val body = HubRestCodec.encode(LinkPasswordBody(setupLink.substringAfterLast('/'), MasterE2e.PASSWORD))
            val done = send("$api/setup/complete-link", "POST", body)
            assertEquals(200, done.statusCode(), done.body())
            val session = HubRestCodec.decode<SetupLinkDoneDto>(done.body())
            assertTrue(session.firstAdmin, "the master's link makes the organisation's first admin")
            cookie = done.headers().firstValue("Set-Cookie").get().substringBefore(';')
            csrf = session.csrfToken
            assertEquals(410, send("$api/setup/complete-link", "POST", body).statusCode(), "the link is spent")
            val login = send("$api/login", "POST", HubRestCodec.encode(EmailLoginBody("admin@${org.slug}.example", MasterE2e.PASSWORD)))
            assertEquals(200, login.statusCode(), login.body())
        }

        /** The console's "Organisation list" card, read through the front door: what the hub's master hooks answer. */
        fun listing(): OrgListingSettingsDto {
            val got = send("$api/org/listing", headers = mapOf("Cookie" to cookie))
            assertEquals(200, got.statusCode(), got.body())
            return HubRestCodec.decode(got.body())
        }

        /** An invite for [maxUses] devices. It names the organisation's public address; the device dials the front door instead. */
        fun invite(maxUses: Int = 1): EnrollmentInvite {
            val created = send(
                "$api/invites", "POST", HubRestCodec.encode(InviteCreateBody(maxUses = maxUses)),
                mapOf("Cookie" to cookie, CsrfGuard.HEADER to csrf),
            )
            assertEquals(201, created.statusCode(), created.body())
            val invite = assertNotNull(EnrollmentInvite.parseOrNull(HubRestCodec.decode<InviteCreatedDto>(created.body()).link))
            assertEquals("$public/o/${org.slug}", invite.serverUrl, "the invite names the organisation's public address")
            assertEquals(org.rootFingerprint, invite.rootFingerprint, "and pins the root the master made for it")
            return invite.copy(serverUrl = "$front/o/${org.slug}")
        }
    }

    suspend fun enrol(id: String, invite: EnrollmentInvite, forwardedFor: String? = null): E2eDevice =
        E2eDevice(id, null, forwardedFor = forwardedFor).also { synchronized(devices) { devices += it } }.enrolWith(invite)


    companion object {
        const val PASSWORD: String = "correct-horse-battery-9"
    }
}
