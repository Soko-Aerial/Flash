package com.transfer.flash.server.master

import com.transfer.flash.server.testing.PostgresTestDatabase
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An organisation's role and database (MASTER-MULTITENANT-PLAN §7.5 `ROLE_DB` and Discard; MTEN-09). */
class TenantDatabasesTest {
    private val databases = TestMasterRole.databases()
    private val created = ArrayList<String>()

    @AfterTest
    fun cleanUp() = created.forEach(databases::drop)

    private fun name(id: Long) = OrgRules.databaseName(id).also { created += it }

    @Test
    fun aTenantOwnsItsDatabaseAndNoOtherTenantCanConnectToIt() {
        val a = name(9001)
        val b = name(9002)
        databases.ensure(a, "password-of-a-0123456789")
        databases.ensure(b, "password-of-b-0123456789")
        assertTrue(databases.exists(a))
        DriverManager.getConnection(databases.url(a), a, "password-of-a-0123456789").use { c ->
            c.createStatement().use { it.execute("CREATE TABLE t(x INT)") }
            assertEquals(a, c.createStatement().executeQuery("SELECT current_user").let { it.next(); it.getString(1) })
        }
        val refused = assertFailsWith<SQLException> { DriverManager.getConnection(databases.url(a), b, "password-of-b-0123456789") }
        assertEquals("42501", refused.sqlState, "permission denied for database")
        assertTrue(verifier(a).startsWith("SCRAM-SHA-256$"), "a login password is set")
    }

    /**
     * The role's stored password verifier. The embedded test server trusts local connections, so a wrong password cannot
     * be refused here; the verifier shows the password was set and changed. MTEN-09 checks a wrong password on the test
     * server, which uses scram-sha-256.
     */
    private fun verifier(role: String): String =
        DriverManager.getConnection(PostgresTestDatabase.adminUrl(), PostgresTestDatabase.USER, PostgresTestDatabase.PASSWORD).use { c ->
            c.prepareStatement("SELECT rolpassword FROM pg_authid WHERE rolname = ?").use { st ->
                st.setString(1, role)
                st.executeQuery().use { rs -> rs.next(); rs.getString(1) }
            }
        }

    @Test
    fun repeatingEveryStepIsSafeAndTheLatestPasswordWins() {
        val a = name(9003)
        databases.ensure(a, "first-password-0123456789")
        val first = verifier(a)
        databases.ensure(a, "second-password-0123456789")
        assertTrue(first != verifier(a), "the password was replaced")
        DriverManager.getConnection(databases.url(a), a, "second-password-0123456789").close()
        assertTrue(databases.exists(a))
    }

    @Test
    fun aQuoteInThePasswordStaysInsideTheLiteral() {
        val a = name(9004)
        val hostile = "x'; DROP ROLE $a; --\\'"
        databases.ensure(a, hostile)
        assertTrue(databases.exists(a), "the role was not dropped by the text inside the literal")
        assertTrue(verifier(a).startsWith("SCRAM-SHA-256$"))
    }

    @Test
    fun dropRemovesBothAndEndsOpenSessions() {
        val a = name(9005)
        databases.ensure(a, "password-0123456789-abc")
        val open = DriverManager.getConnection(databases.url(a), a, "password-0123456789-abc")
        databases.drop(a)
        assertFalse(databases.exists(a))
        assertTrue(open.isClosed || runCatching { open.createStatement().execute("SELECT 1") }.isFailure, "the session was ended")
        databases.drop(a) // nothing left: no failure
    }

    @Test
    fun onlyOrganisationNamesAreAccepted() {
        for (bad in listOf("postgres", "flash_org_0", "flash_org_1; DROP DATABASE x", "flash_master", "FLASH_ORG_1", "flash_org_1234567890")) {
            assertFailsWith<IllegalArgumentException>(bad) { databases.ensure(bad, "password-0123456789") }
            assertFailsWith<IllegalArgumentException>(bad) { databases.drop(bad) }
        }
    }

    @Test
    fun aFailureNamesTheStatementButNeverThePassword() {
        val noRights = TenantDatabases(TestMasterRole.url, "flash_org_9006", "nothing")
        val e = assertFailsWith<TenantDatabaseException> { noRights.ensure("flash_org_9006", "secret-password-0123456789") }
        assertFalse(e.message!!.contains("secret-password"))
        assertTrue(e.message!!.contains("SQLSTATE"))
        val alreadyThere = name(9007)
        databases.ensure(alreadyThere, "secret-password-0123456789")
        val readOnly = TenantDatabases(TestMasterRole.url, alreadyThere, "secret-password-0123456789")
        val denied = assertFailsWith<TenantDatabaseException> { readOnly.ensure(name(9008), "another-secret-0123456789") }
        assertEquals("CREATE ROLE failed (SQLSTATE 42501).", denied.message)
    }

    @Test
    fun theMastersRoleHasExactlyWhatItNeeds() {
        assertEquals(null, databases.missingPrivileges())
        val a = name(9009)
        databases.ensure(a, "password-0123456789-abc")
        assertEquals("CREATEROLE and CREATEDB", TenantDatabases(TestMasterRole.url, a, "password-0123456789-abc").missingPrivileges())
    }

    @Test
    fun aDatabaseLeftOpenToEveryRoleIsNamedAndATenantsIsNot() {
        // The test server's maintenance database keeps PostgreSQL's default: every role may connect (the deploy revokes it).
        DriverManager.getConnection(TestMasterRole.url, TestMasterRole.NAME, TestMasterRole.PASSWORD).use { c ->
            val name = c.createStatement().executeQuery("SELECT current_database()").let { it.next(); it.getString(1) }
            assertEquals(name, TenantDatabases.openToEveryRole(c))
        }
        val a = name(9010)
        databases.ensure(a, "password-0123456789-xyz")
        DriverManager.getConnection(databases.url(a), a, "password-0123456789-xyz").use { c ->
            assertEquals(null, TenantDatabases.openToEveryRole(c))
        }
    }

    @Test
    fun theGrantFormFollowsTheServerVersion() {
        assertEquals("GRANT flash_org_1 TO \"flash_master\" WITH SET TRUE", TenantDatabases.grantStatement("flash_org_1", "flash_master", 160_000))
        assertEquals("GRANT flash_org_1 TO \"flash_master\" WITH SET TRUE", TenantDatabases.grantStatement("flash_org_1", "flash_master", 180_007))
        assertEquals("GRANT flash_org_1 TO \"flash_master\"", TenantDatabases.grantStatement("flash_org_1", "flash_master", 150_013))
        assertEquals("GRANT flash_org_1 TO \"we\"\"ird\"", TenantDatabases.grantStatement("flash_org_1", "we\"ird", 130_000))
    }

    @Test
    fun aTenantUrlKeepsTheServerAndOptionsButNotTheMastersSchemaOrUser() {
        assertEquals(
            "jdbc:postgresql://db:5432/flash_org_7?sslmode=require",
            TenantDatabases.tenantUrl("jdbc:postgresql://db:5432/flash_master?currentSchema=x&sslmode=require&user=m&password=p", "flash_org_7"),
        )
        assertEquals("jdbc:postgresql://db/flash_org_7", TenantDatabases.tenantUrl("jdbc:postgresql://db/flash_master", "flash_org_7"))
        assertEquals("jdbc:postgresql://replica:5433/flash_org_7", TenantDatabases.tenantUrl("jdbc:postgresql://db/flash_master", "flash_org_7", "replica:5433"))
        assertFailsWith<IllegalArgumentException> { TenantDatabases.tenantUrl("jdbc:sqlite:x.db", "flash_org_7") }
    }
}
