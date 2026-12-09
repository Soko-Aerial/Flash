package com.transfer.flash.server.master

import com.transfer.flash.server.http.ClientAddressResolver
import com.transfer.flash.server.http.TokenBucketLimiter
import com.transfer.flash.server.http.TrustedProxies
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.text.HtmlText
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The front door's `/console` page (MASTER-MULTITENANT-PLAN §10.3). */
class ConsoleEntryTest {
    private val db = freshMasterDatabase()
    private val store = MasterStore(db).also { TestMasterRole.reserveOrgIds(db) }

    @AfterTest
    fun cleanUp() = db.close()

    private fun org(slug: String, email: String, status: OrgStatus = OrgStatus.ACTIVE): Long = db.immediate { conn ->
        val id = store.nextOrgId(conn)
        store.insertProvisioning(conn, id, slug, slug.uppercase(), 10, Files.createTempDirectory("org").toString())
        check(store.reserveConsoleLogin(conn, email, id))
        store.setStatus(conn, id, status)
        id
    }

    private fun ApplicationTestBuilder.entry(limiter: TokenBucketLimiter = TokenBucketLimiter(capacity = 100, refillPerSecond = 1.0)) {
        application {
            val addresses = ClientAddressResolver(TrustedProxies(emptyList())) { "10.0.0.5" }
            routing { ConsoleEntry(store, addresses, PUBLIC, limiter).install(this) }
        }
    }

    private suspend fun ApplicationTestBuilder.submit(email: String, origin: String? = PUBLIC): HttpResponse =
        createClient { followRedirects = false }.submitForm("/console", parameters { append("email", email) }) {
            origin?.let { header(HttpHeaders.Origin, it) }
        }

    @Test
    fun aKnownAddressGoesToItsOrganisationsSignInWithTheAddressFilledIn() = testApplication {
        org("acme", "lena@acme.example")
        entry()
        val r = submit(" Lena@ACME.example ")
        assertEquals(HttpStatusCode.SeeOther, r.status)
        assertEquals("$PUBLIC/o/acme/console/#/login?email=lena%40acme.example", r.headers[HttpHeaders.Location])
    }

    @Test
    fun anUnknownOrUnfinishedOrganisationsAddressShowsThePageAgainWithTheSentence() = testApplication {
        org("setup", "new@setup.example", OrgStatus.PROVISIONING)
        entry()
        for (email in listOf("nobody@example.com", "new@setup.example")) {
            val r = submit(email)
            assertEquals(HttpStatusCode.OK, r.status, email)
            val page = r.bodyAsText()
            assertTrue(page.contains(HtmlText.escape(MasterStrings.CONSOLE_EMAIL_UNKNOWN)), page)
            assertTrue(page.contains("value=\"$email\""), "the address stays in the field")
            assertFalse(page.contains("SETUP"), "no organisation is named")
        }
        val bad = submit("not an address").bodyAsText()
        assertTrue(bad.contains(HtmlText.escape(MasterStrings.EMAIL_INVALID)), bad)
    }

    @Test
    fun theTypedAddressIsEscapedAndThePageCarriesTheConsolePolicy() = testApplication {
        entry()
        val page = submit("\"><script>alert(1)</script>@x.example").bodyAsText()
        assertFalse(page.contains("<script>"), page)
        assertTrue(page.contains("&quot;&gt;&lt;script&gt;"), page)
        val get = client.get("/console")
        assertEquals(HttpStatusCode.OK, get.status)
        assertTrue(get.bodyAsText().contains(MasterStrings.CONSOLE_ENTRY_TITLE))
        assertTrue(get.headers["Content-Security-Policy"]!!.contains("form-action 'self'"))
        assertEquals("no-store", get.headers[HttpHeaders.CacheControl])
        assertEquals(HttpStatusCode.OK, client.get(ConsoleEntry.STYLE_PATH).status)
    }

    @Test
    fun aFormFromAnotherSiteIsRefused() = testApplication {
        org("acme", "lena@acme.example")
        entry()
        assertEquals(HttpStatusCode.Forbidden, submit("lena@acme.example", origin = "https://evil.example").status)
        assertEquals(HttpStatusCode.SeeOther, submit("lena@acme.example", origin = null).status, "a browser without Origin still has the limit")
    }

    @Test
    fun lookupsAreLimitedPerClientAddress() = testApplication {
        org("acme", "lena@acme.example")
        entry(TokenBucketLimiter(capacity = 10, refillPerSecond = 10.0 / 60.0))
        repeat(10) { assertEquals(HttpStatusCode.OK, submit("guess$it@example.com").status) }
        val refused = submit("lena@acme.example")
        assertEquals(HttpStatusCode.TooManyRequests, refused.status)
        assertTrue(refused.headers[HttpHeaders.RetryAfter] != null)
    }

    private companion object {
        const val PUBLIC = "https://flash.example"
    }
}
