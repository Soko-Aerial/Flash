package com.transfer.flash.server.admin

import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.testing.PostgresTestDatabase
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The master's view of a hub's administrators (M3, MASTER-MULTITENANT-PLAN §7.8). */
class AdminTenantPortTest {
    private var now = 1_800_000_000_000L
    private val db = PostgresTestDatabase.fresh()
    private val admins = AdminAuthService(printSetupTokenToConsole = false, db = db, clock = { now }, passwordIterations = 1000)
    private val audit = AuditLogger(db, clock = { now })
    private val identities = IdentityStore.open(db)
    private val port = AdminTenantPort(admins, audit, identities)

    private fun firstAdmin(name: String) {
        val token = admins.getActiveSetupTokenForTesting()!!
        val begin = admins.beginSetup(token)
        admins.completeSetup(begin.setupId, token, name, "CorrectPassword123!", admins.generateTotp(begin.totpSecret, now / 1000L))
    }

    @Test
    fun aHubWithoutAdministratorsListsNone() = runBlocking<Unit> {
        assertEquals(emptyList(), port.listAdmins())
        assertFalse(port.unlock("nobody"))
        assertEquals(0, port.activeDevices())
    }

    @Test
    fun theSetupCodeIsGivenOnlyUntilTheFirstAdministratorExists() = runBlocking<Unit> {
        val code = port.setupCode()
        assertEquals(admins.getActiveSetupTokenForTesting(), code)
        assertTrue(code!!.length >= 16)
        firstAdmin("first.admin")
        assertNull(port.setupCode())
    }

    @Test
    fun administratorsAreListedOldestFirstWithTheirAuthenticatorAndLockState() = runBlocking<Unit> {
        firstAdmin("first.admin")
        now += 1000
        admins.createAdmin("second.admin", "AnotherPassword123!", createdBy = "first.admin")
        val listed = port.listAdmins()
        assertEquals(listOf("first.admin", "second.admin"), listed.map { it.username })
        assertTrue(listed.all { it.totpEnabled }, "every FULL console administrator has an authenticator")
        assertTrue(listed.none { it.locked })
        assertEquals(listOf(now - 1000, now), listed.map { it.createdAtMs })
    }

    @Test
    fun theMasterUnlocksALockedAdministratorAndTheHubAuditsIt() = runBlocking<Unit> {
        firstAdmin("first.admin")
        repeat(AdminAuthService.MAX_FAILED_ATTEMPTS) { admins.authenticate("first.admin", "wrong-password", "000000", clientIp = "10.0.0.$it") }
        assertTrue(port.listAdmins().single().locked)

        assertTrue(port.unlock("FIRST.ADMIN"), "the name is matched like the console matches it, ignoring case")
        assertFalse(port.listAdmins().single().locked)
        assertEquals("admin.unlock", audit.getRecent(1).single().action)
        assertEquals("master", audit.getRecent(1).single().actor)
        assertFalse(port.unlock("someone.else"))
    }
}
