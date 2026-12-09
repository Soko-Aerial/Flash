package com.transfer.flash.server.admin

import com.transfer.flash.server.config.ConsoleProfile
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.tenancy.AdminEmailChange
import com.transfer.flash.server.tenancy.AdminLinkPurpose
import com.transfer.flash.server.testing.PostgresTestDatabase
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The master's view of a hub's administrators (M3, M6; MASTER-MULTITENANT-PLAN §7.7, §7.8). */
class AdminTenantPortTest {
    private var now = 1_800_000_000_000L
    private val db = PostgresTestDatabase.fresh()

    private inner class Hub(profile: ConsoleProfile) {
        val admins = AdminAuthService(printSetupTokenToConsole = false, db = db, clock = { now }, passwordIterations = 1000, profile = profile)
        val audit = AuditLogger(db, clock = { now })
        val accounts = ConsoleAccounts(admins, CONSOLE, clock = { now })
        val port = AdminTenantPort(admins, accounts, audit, IdentityStore.open(db))
    }

    private val full by lazy { Hub(ConsoleProfile.FULL) }
    private val simple by lazy { Hub(ConsoleProfile.SIMPLE) }

    private fun firstFullAdmin(name: String) {
        val admins = full.admins
        val token = admins.getActiveSetupTokenForTesting()!!
        val begin = admins.beginSetup(token)
        admins.completeSetup(begin.setupId, token, name, "CorrectPassword123!", admins.generateTotp(begin.totpSecret, now / 1000L))
    }

    private fun token(link: String): String = link.substringAfterLast('/')

    @Test
    fun aHubWithoutAdministratorsListsNone() = runBlocking<Unit> {
        assertEquals(emptyList(), full.port.listAdmins())
        assertFalse(full.port.unlock("nobody"))
        assertEquals(0, full.port.activeDevices())
    }

    @Test
    fun administratorsAreListedOldestFirstWithTheirAuthenticatorAndLockState() = runBlocking<Unit> {
        firstFullAdmin("first.admin")
        now += 1000
        full.admins.createAdmin("second.admin", "AnotherPassword123!", createdBy = "first.admin")
        val listed = full.port.listAdmins()
        assertEquals(listOf("first.admin", "second.admin"), listed.map { it.username })
        assertTrue(listed.all { it.totpEnabled }, "every FULL console administrator has an authenticator")
        assertTrue(listed.none { it.locked })
        assertEquals(listOf(now - 1000, now), listed.map { it.createdAtMs })
        assertTrue(listed.all { it.email == null }, "a FULL hub has no sign-in emails")
    }

    @Test
    fun theMasterUnlocksALockedAdministratorAndTheHubAuditsIt() = runBlocking<Unit> {
        firstFullAdmin("first.admin")
        repeat(AdminAuthService.MAX_FAILED_ATTEMPTS) { full.admins.authenticate("first.admin", "wrong-password", "000000", clientIp = "10.0.0.$it") }
        assertTrue(full.port.listAdmins().single().locked)

        assertTrue(full.port.unlock("FIRST.ADMIN"), "the name is matched like the console matches it, ignoring case")
        assertFalse(full.port.listAdmins().single().locked)
        assertEquals("admin.unlock", full.audit.getRecent(1).single().action)
        assertEquals("master", full.audit.getRecent(1).single().actor)
        assertFalse(full.port.unlock("someone.else"))
    }

    @Test
    fun theFirstAdministratorGetsASetupLinkThatARetryRenewsUntilAPasswordIsSet() = runBlocking<Unit> {
        val first = assertNotNull(simple.port.createFirstAdmin(" Boss@Example.COM "))
        assertEquals("boss@example.com", first.email)
        assertTrue(first.link.startsWith("$CONSOLE/#/setup/"), first.link)
        assertEquals(now + LinkPurpose.SETUP.ttlMs, first.expiresAtMs)
        assertEquals(AdminUser.ROLE_ORG_ADMIN, simple.port.listAdmins().single().role)
        assertEquals("admin.create", simple.audit.getRecent(1).single().action)

        // A Retry after a crash: the same address gets a fresh link, and the first one stops working.
        val again = assertNotNull(simple.port.createFirstAdmin("boss@example.com"))
        assertEquals(first.username, again.username)
        assertNotEquals(first.link, again.link)
        assertNull(simple.accounts.peek(token(first.link), LinkPurpose.SETUP), "the older link is void")

        assertNull(simple.port.createFirstAdmin("other@example.com"), "an organisation with an administrator gets no second first admin")
        assertNotNull(simple.accounts.setPasswordByLink(token(again.link), LinkPurpose.SETUP, "A-good-password-1"))
        assertNull(simple.port.createFirstAdmin("boss@example.com"), "no new link once the administrator has a password")
        assertEquals(1, simple.port.listAdmins().size)
    }

    @Test
    fun aResetLinkNamesTheAdministratorsAddressAndAnUnknownNameGetsNone() = runBlocking<Unit> {
        val first = assertNotNull(simple.port.createFirstAdmin("boss@example.com"))
        val reset = assertNotNull(simple.port.createLink(first.username, AdminLinkPurpose.RESET))
        assertEquals("boss@example.com", reset.email)
        assertTrue(reset.link.startsWith("$CONSOLE/#/reset/"))
        assertEquals(now + LinkPurpose.RESET.ttlMs, reset.expiresAtMs)
        assertNotNull(simple.accounts.peek(token(reset.link), LinkPurpose.RESET))
        assertNull(simple.port.createLink("adm_nobody", AdminLinkPurpose.RESET))
    }

    @Test
    fun changingAnEmailEndsTheSessionsAndRefusesAnAddressAnotherAdministratorHas() = runBlocking<Unit> {
        val first = assertNotNull(simple.port.createFirstAdmin("boss@example.com"))
        simple.accounts.setPasswordByLink(token(first.link), LinkPurpose.SETUP, "A-good-password-1")
        val second = assertNotNull(simple.accounts.createAdmin("two@example.com", AdminUser.ROLE_ORG_ADMIN, emptyList(), first.username))
        val session = assertIs<AuthResult.Success>(simple.admins.authenticateByEmail("boss@example.com", "A-good-password-1", "", "10.0.0.1")).session

        assertEquals(AdminEmailChange.Taken, simple.port.changeEmail(first.username, "two@example.com"))
        assertEquals("boss@example.com", simple.admins.getAdmin(first.username)?.email)
        assertNotNull(simple.admins.validateSession(session.token), "a refused change keeps the session")

        assertEquals(AdminEmailChange.Changed("boss@example.com"), simple.port.changeEmail(first.username, "New.Boss@example.com"))
        assertEquals("new.boss@example.com", simple.admins.getAdmin(first.username)?.email)
        assertNull(simple.admins.validateSession(session.token), "the change ends every session of that administrator")
        assertEquals(AdminEmailChange.NotFound, simple.port.changeEmail("adm_nobody", "x@example.com"))
        assertEquals("two@example.com", simple.admins.getAdmin(second.admin.username)?.email)
    }

    @Test
    fun removingAnAuthenticatorTurnsCodesOffAndIsAudited() = runBlocking<Unit> {
        simple.admins.addAdminDirectlyForTesting(
            AdminUser("adm_boss", simple.admins.hashPassword("A-good-password-1"), simple.admins.generateTotpSecret(), email = "boss@example.com"),
        )
        assertTrue(simple.port.listAdmins().single().totpEnabled)
        val after = assertNotNull(simple.port.removeTotp("adm_boss"))
        assertFalse(after.totpEnabled)
        assertFalse(simple.port.listAdmins().single().totpEnabled)
        assertEquals("admin.totp.remove", simple.audit.getRecent(1).single().action)
        assertNull(simple.port.removeTotp("adm_nobody"))
    }

    private companion object {
        const val CONSOLE = "https://flash.example/o/acme/console"
    }
}
