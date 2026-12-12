package com.transfer.flash.server.tenant

import com.transfer.flash.server.auth.DelegationIssuer
import com.transfer.flash.server.config.ConsoleProfile
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.master.TenantSpec
import com.transfer.flash.server.tenancy.MasterHooks
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the master fixes for each organisation's hub (MASTER-MULTITENANT-PLAN §7.6). */
class HubTenantRuntimeFactoryTest {
    private val spec = TenantSpec(
        orgId = 7, slug = "acme", displayName = "Acme Ltd", dataDir = Path.of("/data/master/orgs/7"), publicPort = 20014, adminPort = 20015,
        rootFingerprint = "AB".repeat(32), jdbcUrl = "jdbc:postgresql://db/flash_org_7", dbUser = "flash_org_7", dbPassword = "secret",
        poolSize = 3, externalUrl = "https://flash.example/o/acme", hooks = MasterHooks.None,
    )

    @Test
    fun aTenantHubListensOnLoopbackOnlyBehindTheFrontDoor() {
        val base = ServerConfig(
            host = "0.0.0.0", adminHost = "0.0.0.0", tlsMode = ServerConfig.TLS_SELF, trustedProxies = listOf("0.0.0.0/0"),
            requireRootPin = false, printSetupTokenToConsole = true, externalUrl = "https://wrong.example", dataDir = "/elsewhere",
        )
        val c = HubTenantRuntimeFactory(base).configFor(spec)
        assertEquals("127.0.0.1" to "127.0.0.1", c.host to c.adminHost)
        assertEquals(20014 to 20015, c.port to c.adminPort)
        assertEquals(ServerConfig.TLS_NONE, c.tlsMode)
        assertEquals(listOf("127.0.0.1/32", "::1/128"), c.trustedProxies, "only the front door is believed")
        assertTrue(c.requireRootPin)
        assertEquals("AB".repeat(32), c.rootFingerprint)
        assertFalse(c.printSetupTokenToConsole, "a tenant's first admin comes from the master's setup link, never a token in a shared log")
        assertEquals(ConsoleProfile.SIMPLE, c.consoleProfile, "every organisation on a master has the SIMPLE console (§10.1)")
        assertTrue(c.requireHttpsInvites)
        assertEquals("https://flash.example/o/acme", c.externalUrl)
        assertEquals("/o/acme" to "/o/acme/console", c.publicBasePath to c.consoleBasePath)
        assertEquals(Path.of("/data/master/orgs/7").toString(), c.dataDir)
        assertEquals("Acme Ltd", c.hubName)
        assertEquals(7L, c.masterOrgId)
        assertEquals(DelegationIssuer.MAX_DEVICES, c.deviceQuota, "the delegation's maxDevices is the limit")
        assertEquals(3, c.dbPoolSize)
        assertEquals(ServerConfig.NettyThreads(1, 2, 4), c.nettyThreads)
    }

    @Test
    fun callAndInviteSettingsAreTheMastersForEveryTenant() {
        val base = ServerConfig(
            stunUrls = listOf("stun:stun.example:3478"), turnUrls = listOf("turn:turn.example:3478"), turnSharedSecret = "t",
            callIceTtlSeconds = 600, callMediaPolicy = "RELAY_ONLY", inviteSigningFingerprints = listOf(FP), externalUrl = "https://flash.example",
        )
        val c = HubTenantRuntimeFactory(base).configFor(spec)
        assertEquals(base.stunUrls, c.stunUrls)
        assertEquals(base.turnUrls, c.turnUrls)
        assertEquals("t", c.turnSharedSecret)
        assertEquals(600L, c.callIceTtlSeconds)
        assertEquals("RELAY_ONLY", c.callMediaPolicy)
        assertEquals(listOf(FP), c.inviteSigningFingerprints)
        assertNull(HubTenantRuntimeFactory().configFor(spec).turnSharedSecret)
    }

    @Test
    fun aHubThatCannotStartLeavesNothingOpen() {
        // No database answers here: the pool is closed again and the error reaches the runtime manager.
        val unreachable = TenantSpec(
            orgId = 8, slug = "beta", displayName = "Beta", dataDir = Path.of("build/tmp/tenant-8"), publicPort = 20016, adminPort = 20017,
            rootFingerprint = "CD".repeat(32), jdbcUrl = "jdbc:postgresql://127.0.0.1:1/flash_org_8?connectTimeout=1", dbUser = "flash_org_8",
            dbPassword = "x", poolSize = 1, externalUrl = "https://flash.example/o/beta", hooks = MasterHooks.None,
        )
        assertFailsWith<Exception> { HubTenantRuntimeFactory().start(unreachable) }
        assertFalse(Thread.getAllStackTraces().keys.any { it.name.startsWith("FlashTenant8") && it.isAlive }, "no pool thread is left")
    }

    private companion object {
        val FP = List(32) { "AB" }.joinToString(":")
    }
}
