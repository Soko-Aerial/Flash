package com.transfer.flash.server.master

import com.transfer.flash.server.ServerBuildFlags
import com.transfer.flash.server.masterAdminAdd
import com.transfer.flash.server.masterDebugRenew
import com.transfer.flash.server.masterInit
import com.transfer.flash.server.openMasterDatabase
import com.transfer.flash.server.HubStartupException
import com.transfer.flash.server.security.Totp
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.testing.PostgresTestDatabase
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The runtime's `master-init` and `master-admin-add` commands (MASTER-MULTITENANT-PLAN §7.1). */
class MasterCliTest {
    private val root = Files.createTempDirectory("master-cli")
    private val dir = root.resolve("master")
    private val url = PostgresTestDatabase.freshUrl()
    private val env = mapOf(
        "FLASH_DB_URL" to url,
        "FLASH_DB_USER" to PostgresTestDatabase.USER,
        "FLASH_DB_PASSWORD" to PostgresTestDatabase.PASSWORD,
    )

    @AfterTest
    fun cleanUp() {
        root.toFile().deleteRecursively()
    }

    private class Script(vararg answers: String) : MasterPrompt {
        private val buffer = ByteArrayOutputStream()
        override val out = PrintStream(buffer, true)
        private val queue = ArrayDeque(answers.toList())
        override fun secret(prompt: String): CharArray? = queue.removeFirstOrNull()?.toCharArray()
        override fun line(prompt: String): String? = when (val a = queue.removeFirstOrNull()) {
            "<code>" -> Totp.code(Regex("secret: ([A-Z2-7]+)").find(buffer.toString())!!.groupValues[1], System.currentTimeMillis() / 1000)
            else -> a
        }
    }

    @Test
    fun initNeedsADirectoryAndRunsOnce() {
        val out = ByteArrayOutputStream()
        assertEquals(2, masterInit(emptyArray(), emptyMap(), PrintStream(out)))
        assertEquals(0, masterInit(arrayOf("--data", dir.toString()), emptyMap(), PrintStream(out)))
        assertEquals(1, masterInit(emptyArray(), mapOf("FLASH_MASTER_DATA_DIR" to dir.toString()), PrintStream(out)), "never twice")
        assertTrue(out.toString().contains("Listing key"))
    }

    @Test
    fun anAdministratorIsAddedToTheMasterDatabaseOnly() {
        masterInit(arrayOf("--data=$dir"), emptyMap(), PrintStream(ByteArrayOutputStream()))
        val script = Script("correct horse battery", "correct horse battery", "<code>")
        assertEquals(0, masterAdminAdd(arrayOf("--data", dir.toString(), "--username", "ops"), env, script))
        openMasterDatabase(env).use { db ->
            assertTrue(MasterAuth(db, MasterKek.load(dir)).exists("ops"))
            assertEquals("master.admin.add", MasterAudit(db).page(1, 0).single().action)
            assertEquals(false, db.withConnection { it.metaData.getTables(null, it.schema, "device_registry", null).next() }, "no hub tables")
        }
        assertEquals(1, masterAdminAdd(arrayOf("--data", dir.toString(), "--username", "ops"), env, Script()), "the name exists")
    }

    @Test
    fun aMissingNameKeyOrDatabaseStopsTheCommand() {
        assertEquals(2, masterAdminAdd(arrayOf("--username", "ops"), emptyMap(), Script()))
        assertEquals(2, masterAdminAdd(arrayOf("--data", dir.toString()), emptyMap(), Script()))
        var opened = false
        val noDatabase: (Map<String, String>) -> ServerDatabase = { opened = true; error("must not open the database") }
        assertEquals(1, masterAdminAdd(arrayOf("--data", dir.toString(), "--username", "ops"), env, Script(), noDatabase), "no master key")
        assertEquals(false, opened, "the key is checked before the database is touched")
        assertTrue(assertFailsWith<HubStartupException> { openMasterDatabase(emptyMap()) }.message!!.contains("FLASH_DB_URL"))
        assertTrue(assertFailsWith<HubStartupException> { openMasterDatabase(mapOf("FLASH_DB_URL" to url)) }.message!!.contains("FLASH_DB_USER"))
    }

    @Test
    fun theDebugRenewCommandRunsOnlyInADebugBuildAndNeedsADirectoryAndASlug() {
        assertEquals(false, ServerBuildFlags.debugCommands, "a build without -PflashServerDebugCommands is not a debug build")
        var opened = false
        val watch: (Map<String, String>) -> ServerDatabase = { opened = true; error("must not open the database") }
        val out = PrintStream(ByteArrayOutputStream())
        assertEquals(2, masterDebugRenew(arrayOf("--data", dir.toString(), "--org", "acme"), env, out, debugBuild = false, database = watch))
        assertEquals(2, masterDebugRenew(arrayOf("--org", "acme"), emptyMap(), out, debugBuild = true, database = watch))
        assertEquals(2, masterDebugRenew(arrayOf("--data", dir.toString()), emptyMap(), out, debugBuild = true, database = watch))
        assertEquals(1, masterDebugRenew(arrayOf("--data", dir.toString(), "--org", "acme"), env, out, debugBuild = true, database = watch), "no master key")
        assertEquals(false, opened, "refused before the database is touched")
    }

    @Test
    fun theDebugRenewCommandAnswersOneForAnOrganisationTheMasterDoesNotHave() {
        masterInit(arrayOf("--data=$dir"), emptyMap(), PrintStream(ByteArrayOutputStream()))
        val out = ByteArrayOutputStream()
        assertEquals(1, masterDebugRenew(arrayOf("--data", dir.toString(), "--org", "nobody"), env, PrintStream(out, true), debugBuild = true))
        assertTrue(out.toString().contains("There is no organisation 'nobody'."), out.toString())
    }
}
