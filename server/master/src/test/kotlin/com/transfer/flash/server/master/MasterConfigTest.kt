package com.transfer.flash.server.master

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The master's environment (MASTER-MULTITENANT-PLAN §7.2). */
class MasterConfigTest {
    private val minimal = mapOf("FLASH_MASTER_DATA_DIR" to "/data/master", "FLASH_MASTER_PUBLIC_URL" to "https://flash.example/")

    private fun refused(env: Map<String, String>): String = assertFailsWith<MasterSetupException> { MasterConfig.fromEnvironment(env) }.message!!

    @Test
    fun theDefaultsAreLoopbackListenersAndThreeConnectionsPerOrganisation() {
        val c = MasterConfig.fromEnvironment(minimal)
        assertEquals(Path.of("/data/master"), c.dataDir)
        assertEquals(Path.of("/data/master").resolve("orgs"), c.orgsDir)
        assertEquals("https://flash.example", c.publicUrl)
        assertEquals("127.0.0.1" to 8443, c.bindHost to c.bindPort)
        assertEquals("127.0.0.1" to 8444, c.adminBindHost to c.adminBindPort)
        assertEquals(3, c.tenantPoolSize)
    }

    @Test
    fun everySettingIsRead() {
        val c = MasterConfig.fromEnvironment(
            minimal + mapOf(
                "FLASH_MASTER_BIND" to "[::1]:9000", "FLASH_MASTER_ADMIN_BIND" to "localhost:9001", "FLASH_TENANT_POOL_SIZE" to "5",
                "FLASH_DB_ADMIN_URL" to "jdbc:postgresql://db/postgres", "FLASH_TENANT_DB_HOST" to "db-replica:5433",
            ),
        )
        assertEquals("::1" to 9000, c.bindHost to c.bindPort)
        assertEquals("localhost" to 9001, c.adminBindHost to c.adminBindPort)
        assertEquals(5, c.tenantPoolSize)
        assertEquals("jdbc:postgresql://db/postgres", c.dbAdminUrl)
        assertEquals("db-replica:5433", c.tenantDbHost)
    }

    @Test
    fun aMissingOrUnsafeSettingIsRefusedByName() {
        assertTrue(refused(emptyMap()).contains("FLASH_MASTER_DATA_DIR"))
        assertTrue(refused(mapOf("FLASH_MASTER_DATA_DIR" to "/d")).contains("FLASH_MASTER_PUBLIC_URL"))
        for (url in listOf("http://flash.example", "https://flash.example/o", "https://u:p@flash.example", "https://flash.example?x=1", "flash.example")) {
            assertTrue(refused(minimal + ("FLASH_MASTER_PUBLIC_URL" to url)).contains("https://"), url)
        }
        for (bind in listOf("0.0.0.0:8443", "10.0.0.1:8443", "example.com:8443")) {
            assertTrue(refused(minimal + ("FLASH_MASTER_BIND" to bind)).contains("loopback"), bind)
            assertTrue(refused(minimal + ("FLASH_MASTER_ADMIN_BIND" to bind)).contains("loopback"), bind)
        }
        assertTrue(refused(minimal + ("FLASH_MASTER_BIND" to "127.0.0.1:0")).contains("port"))
        assertTrue(refused(minimal + ("FLASH_MASTER_ADMIN_BIND" to "127.0.0.1:8443")).contains("must differ"))
        for (n in listOf("0", "21", "x")) assertTrue(refused(minimal + ("FLASH_TENANT_POOL_SIZE" to n)).contains("FLASH_TENANT_POOL_SIZE"))
        assertTrue(refused(minimal + ("FLASH_DB_ADMIN_URL" to "jdbc:sqlite:x")).contains("FLASH_DB_ADMIN_URL"))
        assertTrue(refused(minimal + ("FLASH_TENANT_DB_HOST" to "db/evil")).contains("FLASH_TENANT_DB_HOST"))
    }
}
