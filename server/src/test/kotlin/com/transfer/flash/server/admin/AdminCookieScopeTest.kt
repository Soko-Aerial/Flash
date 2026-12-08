package com.transfer.flash.server.admin

import com.transfer.flash.server.testing.PostgresTestDatabase
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * M2 §6.1a: the console cookie per console base. A standalone console keeps exactly today's names and paths. A console under a
 * tenant base (all tenants of a master share one browser origin) gets its own name and is scoped to its own path, over TLS too.
 */
class AdminCookieScopeTest {

    private val db = PostgresTestDatabase.fresh()
    private val admins = AdminAuthService(printSetupTokenToConsole = false, db = db)

    @AfterTest
    fun close() {
        db.close()
    }

    @Test
    fun aStandaloneConsoleKeepsTodaysCookie() {
        val web = AdminWeb(admins)
        assertEquals("__Host-flash_admin_session", web.cookieName(https = true))
        assertEquals("/", web.cookiePath(https = true), "__Host- requires Path=/")
        assertEquals("flash_admin_session", web.cookieName(https = false))
        assertEquals("/admin", web.cookiePath(https = false))
    }

    @Test
    fun aTenantConsoleHasItsOwnCookieScopedToItsOwnPath() {
        val acme = AdminWeb(admins, consoleBasePath = "/o/acme/console", consoleSlug = "acme")
        val beta = AdminWeb(admins, consoleBasePath = "/o/beta/console", consoleSlug = "beta")
        assertEquals("__Secure-flash_admin_acme", acme.cookieName(https = true), "never __Host-: that would force Path=/ for every tenant")
        assertEquals("/o/acme/console/", acme.cookiePath(https = true))
        assertEquals("flash_admin_acme", acme.cookieName(https = false))
        assertEquals("/o/acme/console/", acme.cookiePath(https = false), "plain http needs the tenant path too (M0 finding A7)")
        assertEquals("__Secure-flash_admin_beta", beta.cookieName(https = true))
        assertEquals("/o/beta/console/", beta.cookiePath(https = true))
    }

    @Test
    fun aTenantConsoleNeedsACookieSafeSlug() {
        for (bad in listOf("", "Acme", "a b", "a;b", "a=b", "x".repeat(65))) {
            assertFailsWith<IllegalArgumentException>(bad) { AdminWeb(admins, consoleBasePath = "/o/acme/console", consoleSlug = bad) }
        }
    }
}
