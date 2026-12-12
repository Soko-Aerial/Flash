@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.enterprise.FakeHub
import com.transfer.flash.core.enterprise.TestCrypto
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.OrgListingEntryDto
import com.transfer.flash.core.hubprotocol.rest.OrgListingPageDto
import com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MasterDirectoryClientTest {
    private val master = TestMaster()
    private val fake = FakeHub()
    private var now = TestMaster.NOW
    private val client = MasterDirectoryClient(
        master.endpoint, FlashCryptoEcdsaVerifier(TestCrypto()), fake.client(), { now }, ioDispatcher = Dispatchers.Unconfined,
    )

    private fun serve(entries: List<OrgListingEntryDto>, next: String? = null) =
        fake.respond("GET", HubContract.PATH_ORGS, HttpStatusCode.OK, HubRestCodec.encode(OrgListingPageDto(entries, next)))

    private suspend fun page(query: String = ""): OrgListResult.Page = assertIs(client.search(query))

    @Test
    fun aSignedEntryIsKeptWithTheCursorAndTheQueryIsSent() = runTest {
        serve(listOf(master.entry("acme", now)), next = "c2")
        val result = assertIs<OrgListResult.Page>(client.search("  acme  ", cursor = "c1"))
        assertEquals(listOf(master.listing("acme")), result.entries)
        assertEquals("c2", result.nextCursor)
        assertEquals(0, result.dropped)
        val request = fake.requests.single()
        assertEquals("q=acme&cursor=c1&limit=20", request.query)
        assertNull(request.authorization)
    }

    @Test
    fun noEntriesAndFiftyEntriesAreBothPages() = runTest {
        serve(emptyList())
        assertEquals(OrgListResult.Page(emptyList(), null, 0), page())
        assertEquals("limit=20", fake.requests.last().query, "an empty query is not sent")
        serve((1..50).map { master.entry("org-%02d".format(it), now) })
        val fifty = page()
        assertEquals(50, fifty.entries.size)
        assertEquals("org-01", fifty.entries.first().slug)
        assertEquals("org-50", fifty.entries.last().slug)
    }

    @Test
    fun anEntryNotSignedByTheBuiltInKeyIsDropped() = runTest {
        serve(listOf(master.entry("acme", now, signer = TestCrypto()), master.entry("beta", now)))
        val result = page()
        assertEquals(listOf("beta"), result.entries.map { it.slug })
        assertEquals(1, result.dropped)
    }

    @Test
    fun aFieldChangedAfterSigningIsDropped() = runTest {
        val good = master.entry("acme", now)
        serve(
            listOf(
                good.copy(name = "Acme Bank"),
                good.copy(description = "changed"),
                good.copy(rootFingerprint = "F".repeat(64)),
                good.copy(logoSha256 = "a".repeat(64)),
                good.copy(issuedAtMs = now - 1),
            ),
        )
        assertEquals(OrgListResult.Page(emptyList(), null, 5), page())
    }

    @Test
    fun aValidlySignedEntryForAnotherAddressIsDropped() = runTest {
        serve(
            listOf(
                master.entry("acme", now, hubUrl = "https://evil.example/o/acme"),
                master.entry("beta", now, hubUrl = "https://flash.example:8443/o/beta"),
                master.entry("gamma", now, hubUrl = "https://flash.example/x/o/gamma"),
            ),
        )
        assertEquals(OrgListResult.Page(emptyList(), null, 3), page())
    }

    @Test
    fun anEntryMoreThanADayFromTheClockIsDropped() = runTest {
        val day = MasterDirectoryClient.MAX_ENTRY_AGE_MS
        serve(
            listOf(
                master.entry("edge-old", now - day),
                master.entry("edge-new", now + day),
                master.entry("too-old", now - day - 1),
                master.entry("too-new", now + day + 1),
            ),
        )
        val result = page()
        assertEquals(listOf("edge-old", "edge-new"), result.entries.map { it.slug })
        assertEquals(2, result.dropped)
    }

    @Test
    fun anEntryOutsideItsLimitsIsDroppedBeforeVerifying() = runTest {
        serve(listOf(master.entry("acme", now, rootFingerprint = "not-hex"), master.entry("Bad_Slug", now, hubUrl = "${master.url}/o/Bad_Slug")))
        assertEquals(OrgListResult.Page(emptyList(), null, 2), page())
    }

    @Test
    fun aRateLimitCarriesItsRetryAfterAndFailuresAreOffline() = runTest {
        fake.onSuspendWithHeaders("GET", HubContract.PATH_ORGS) {
            Triple(HttpStatusCode.TooManyRequests, headersOf(HubContract.HEADER_RETRY_AFTER, "42"), FakeHub.error("ERR_RATE_LIMIT"))
        }
        assertEquals(OrgListResult.RateLimited(42), client.search(""))
        fake.respond("GET", HubContract.PATH_ORGS, HttpStatusCode.InternalServerError, "")
        assertEquals(OrgListResult.Offline, client.search(""))
        fake.respond("GET", HubContract.PATH_ORGS, HttpStatusCode.OK, "{not json")
        assertEquals(OrgListResult.Offline, client.search(""))
        fake.online = false
        assertEquals(OrgListResult.Offline, client.search(""))
    }

    @Test
    fun theQueryIsCutToTheMastersLimit() = runTest {
        serve(emptyList())
        client.search("x".repeat(100))
        assertTrue(fake.requests.single().query.startsWith("q=" + "x".repeat(MasterDirectoryClient.MAX_QUERY_CHARS) + "&"))
    }

    @Test
    fun oneEntryIsVerifiedAndMustBeTheSlugAskedFor() = runTest {
        val path = "${HubContract.PATH_ORGS}/acme"
        fake.respond("GET", path, HttpStatusCode.OK, HubRestCodec.encode(master.entry("acme", now)))
        assertEquals(OrgEntryResult.Found(master.listing("acme")), client.get("acme"))
        fake.respond("GET", path, HttpStatusCode.OK, HubRestCodec.encode(master.entry("beta", now)))
        assertEquals(OrgEntryResult.NotListed, client.get("acme"))
        fake.respond("GET", path, HttpStatusCode.OK, HubRestCodec.encode(master.entry("acme", now, signer = TestCrypto())))
        assertEquals(OrgEntryResult.NotListed, client.get("acme"))
        fake.respond("GET", path, HttpStatusCode.NotFound, FakeHub.error("ERR_NOT_FOUND"))
        assertEquals(OrgEntryResult.NotListed, client.get("acme"))
        val before = fake.requests.size
        assertEquals(OrgEntryResult.NotListed, client.get("../admin"))
        assertEquals(before, fake.requests.size, "a slug outside the rule never reaches a path")
    }

    @Test
    fun aLogoIsUsedOnlyWhenItsHashIsTheSignedOne() = runTest {
        val png = byteArrayOf(-119, 80, 78, 71, 1, 2, 3)
        val sha = MasterDirectoryClient.sha256Hex(png)
        fake.onBytes("GET", "${HubContract.PATH_ORGS}/acme/logo") { HttpStatusCode.OK to png }
        assertContentEquals(png, client.logo("acme", sha))
        assertNull(client.logo("acme", "0".repeat(64)), "other bytes than the signed hash")
        fake.onBytes("GET", "${HubContract.PATH_ORGS}/acme/logo") { HttpStatusCode.NotFound to ByteArray(0) }
        assertNull(client.logo("acme", sha))
    }
}
