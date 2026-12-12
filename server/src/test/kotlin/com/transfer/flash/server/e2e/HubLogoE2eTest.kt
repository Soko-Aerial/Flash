@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.server.e2e

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.EnrollmentOutcome
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.rest.HubInfo
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.directory.DirectoryActor
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.tenancy.LogoBlob
import com.transfer.flash.server.tenancy.MasterHooks
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.HexFormat
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * An enrolled device's view of its organisation's logo (MASTER-MULTITENANT-PLAN §10.7) on a real hub: the hash in the public
 * hub info, the bytes only with a device token, and nothing at all on a standalone hub.
 */
class HubLogoE2eTest {
    private val hubs = ArrayList<E2eHub>()
    private val devices = ArrayList<E2eDevice>()
    private val http = HttpClient(CIO)

    @AfterTest
    fun cleanUp() {
        http.close()
        devices.forEach { it.shutdown() }
        hubs.forEach { it.close() }
    }

    /** Organisation 7 with the logo the master would hold for it. */
    private class LogoHooks : MasterHooks by ListedHooks() {
        @Volatile var stored: LogoBlob? = null
        override suspend fun logo(): LogoBlob? = stored
        // Delegation would answer the default with the delegate's own (empty) logo, so the hash follows this one explicitly.
        override suspend fun logoSha256(): String? = stored?.sha256
    }

    private fun logo(): LogoBlob {
        val png = ByteArrayOutputStream().also { out ->
            val image = BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB)
            for (x in 0 until 256) for (y in 0 until 256) image.setRGB(x, y, 0xFF2E7D6B.toInt())
            ImageIO.write(image, "png", out)
        }.toByteArray()
        return LogoBlob(png, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)))
    }

    private suspend fun info(hub: E2eHub): HubInfo = HubRestCodec.decode(http.get("${hub.url}${HubContract.PATH_HUB_INFO}").bodyAsText())

    @Test
    fun theHubInfoNamesTheLogoAndOnlyAnEnrolledDeviceFetchesIt() = runBlocking<Unit> {
        val hooks = LogoHooks()
        val hub = E2eHub(limits = { HubRateLimits.unlimited() }, masterHooks = hooks).provision().start().also { hubs += it }
        hub.services.directory.createDepartment("eng", "Engineering", emptyList(), DirectoryActor.CONSOLE)
        val phone = E2eDevice("dev-logo", hub).also { devices += it }
        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite()))
        val bearer = assertNotNull(phone.client.session.bearer(forceRefresh = true))
        val url = "${hub.url}${HubContract.PATH_HUB_LOGO}"

        assertNull(info(hub).logoSha256)
        assertEquals(404, http.get(url) { header(HttpHeaders.Authorization, "Bearer $bearer") }.status.value)

        val blob = logo()
        hooks.stored = blob
        assertEquals(blob.sha256, info(hub).logoSha256, "the hash is public, like the rest of the hub info")
        assertEquals(401, http.get(url).status.value, "the picture is not")
        assertEquals(401, http.get(url) { header(HttpHeaders.Authorization, "Bearer not-a-token") }.status.value)

        val served = http.get(url) { header(HttpHeaders.Authorization, "Bearer $bearer") }
        assertEquals(200, served.status.value)
        assertEquals("image/png", served.headers[HttpHeaders.ContentType])
        assertEquals("\"${blob.sha256}\"", served.headers[HttpHeaders.ETag])
        assertEquals("nosniff", served.headers["X-Content-Type-Options"])
        val bytes = served.readRawBytes()
        assertContentEquals(blob.png, bytes)
        assertEquals(blob.sha256, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)), "what the app checks")
    }

    @Test
    fun aStandaloneHubHasNoLogo() = runBlocking<Unit> {
        val hub = E2eHub(limits = { HubRateLimits.unlimited() }).provision().start().also { hubs += it }
        hub.services.directory.createDepartment("eng", "Engineering", emptyList(), DirectoryActor.CONSOLE)
        val phone = E2eDevice("dev-solo", hub).also { devices += it }
        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite()))
        val bearer = assertNotNull(phone.client.session.bearer(forceRefresh = true))
        assertNull(info(hub).logoSha256)
        assertEquals(404, http.get("${hub.url}${HubContract.PATH_HUB_LOGO}") { header(HttpHeaders.Authorization, "Bearer $bearer") }.status.value)
    }
}
