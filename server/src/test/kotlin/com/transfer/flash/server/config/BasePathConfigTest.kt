package com.transfer.flash.server.config

import com.transfer.flash.server.admin.CsrfGuard
import com.transfer.flash.server.setupUrlFor
import io.ktor.http.HttpMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** M2 §6.1: a hub published under a base path, and the startup checks that keep a misconfigured one from starting. */
class BasePathConfigTest {

    private fun tenant(
        publicBasePath: String = "/o/acme",
        consoleBasePath: String = "/o/acme/console",
        externalUrl: String = "https://m.example$publicBasePath",
    ) = ServerConfig(publicBasePath = publicBasePath, consoleBasePath = consoleBasePath, externalUrl = externalUrl, adminPort = 8444)

    @Test
    fun aStandaloneHubKeepsTheRootAndTheAdminConsole() {
        val c = ServerConfig()
        assertEquals("", c.publicBasePath)
        assertEquals("/admin", c.consoleBasePath)
        assertFalse(c.consolePrefixed)
    }

    @Test
    fun aTenantIsAcceptedWhenItsExternalUrlEndsWithItsPublicBasePath() {
        val c = tenant()
        assertTrue(c.consolePrefixed)
        assertEquals("acme", c.consoleSlug)
        tenant(externalUrl = "https://m.example/o/acme/") // a trailing slash is the same address
    }

    @Test
    fun startupRefusesAnExternalUrlThatDoesNotEndWithThePublicBasePath() {
        for (url in listOf("https://m.example", "https://m.example/o/beta", "https://m.example/o/acme/x", "https://m.example/xo/acme")) {
            val e = assertFailsWith<IllegalArgumentException>(url) { tenant(externalUrl = url) }
            assertTrue(e.message!!.contains("externalUrl must end with publicBasePath"), e.message)
        }
    }

    @Test
    fun aStandaloneHubWhoseExternalUrlHasItsOwnPathStillStarts() {
        // Ends-with, not equality: a hub that already sat behind its own proxy under a path keeps starting after M2.
        ServerConfig(externalUrl = "https://example.org/flash")
    }

    @Test
    fun malformedBasePathsAreRefused() {
        for (bad in listOf("o/acme", "/o/acme/", "/O/acme", "/o/ac me", "/o/acme?x", "/o/../x", "/o//acme", "/o/acme%2f")) {
            assertFailsWith<IllegalArgumentException>(bad) { tenant(publicBasePath = bad, externalUrl = "https://m.example") }
            assertFailsWith<IllegalArgumentException>(bad) { tenant(consoleBasePath = bad) }
        }
        assertFailsWith<IllegalArgumentException>("an empty console base") { tenant(consoleBasePath = "") }
    }

    @Test
    fun aRelaySegmentInThePublicBasePathIsRefused() {
        // M0 finding A5: clients would read `https://m/o/flash-relay` as a relay URL and never append /flash-relay.
        val e = assertFailsWith<IllegalArgumentException> { tenant(publicBasePath = "/o/flash-relay") }
        assertTrue(e.message!!.contains("flash-relay"), e.message)
        tenant(publicBasePath = "/o/flash-relayco") // only the whole segment is reserved
    }

    @Test
    fun theEnvironmentSetsBothPathsAndTheDefaultExternalUrlCarriesThePublicOne() {
        val env = mapOf("FLASH_PUBLIC_BASE_PATH" to "/o/acme", "FLASH_CONSOLE_BASE_PATH" to "/o/acme/console", "FLASH_HOST" to "10.1.2.3")
        val c = ServerConfig.fromEnvironment(env = env)
        assertEquals("/o/acme", c.publicBasePath)
        assertEquals("/o/acme/console", c.consoleBasePath)
        assertEquals("https://10.1.2.3:8443/o/acme", c.externalUrl)
        val standalone = ServerConfig.fromEnvironment(env = mapOf("FLASH_HOST" to "10.1.2.3"))
        assertEquals("https://10.1.2.3:8443", standalone.externalUrl)
        assertEquals("/admin", standalone.consoleBasePath)
    }

    @Test
    fun theCookieSlugFallsBackToTheConsolePathWhenThereIsNoPublicPath() {
        assertEquals("hub-console", tenant(publicBasePath = "", consoleBasePath = "/hub-console", externalUrl = "https://m.example").consoleSlug)
        assertEquals("x_console", tenant(publicBasePath = "", consoleBasePath = "/x/console", externalUrl = "https://m.example").consoleSlug)
    }

    @Test
    fun theSetupLinkOfATenantOpensItsConsoleAtTheMasterOriginWithTheTokenOutOfTheUrl() {
        assertEquals("https://m.example/o/acme/console/#/setup", setupUrlFor(tenant()))
        assertEquals("https://m.example:9443/o/acme/console/#/setup", setupUrlFor(tenant(externalUrl = "https://m.example:9443/o/acme")))
    }

    @Test
    fun originChecksStillWorkWhenTheExternalUrlCarriesAPath() {
        // The Origin header has no path. A browser on the master's origin is the console's own origin, whatever the tenant path.
        fun verdict(origin: String) = CsrfGuard.check(
            method = HttpMethod.Post, origin = origin, secFetchSite = "same-origin", hostAuthority = "tenant-internal:8444",
            externalUrl = "https://m.example/o/acme", csrfToken = "t", sessionToken = "t", requireToken = true,
        )
        assertEquals(CsrfGuard.Verdict.OK, verdict("https://m.example"))
        assertEquals(CsrfGuard.Verdict.BAD_ORIGIN, verdict("https://evil.example"))
        assertEquals(CsrfGuard.Verdict.BAD_ORIGIN, verdict("https://m.example.evil.example"))
    }
}
