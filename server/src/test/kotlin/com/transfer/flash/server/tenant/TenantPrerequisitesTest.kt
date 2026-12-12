@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.tenant

import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.HubServices
import com.transfer.flash.server.KeyTool
import com.transfer.flash.server.PassphraseSource
import com.transfer.flash.server.auth.DelegationIssuer
import com.transfer.flash.server.auth.HubKeyStore
import com.transfer.flash.server.auth.InviteScope
import com.transfer.flash.server.auth.KeyFiles
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.auth.verifySignature
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.tenancy.ListingState
import com.transfer.flash.server.tenancy.MasterHooks
import com.transfer.flash.server.testing.PostgresTestDatabase
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The hub-side pieces M3's master relies on (MASTER-MULTITENANT-PLAN §7.5, §7.6, §7.8): one delegation issuer for KeyTool and
 * the master, a tenant that still refuses `http://` invites while it runs plain HTTP on loopback, a setup token that never
 * goes to stdout, and the master's hooks reaching the hub.
 */
class TenantPrerequisitesTest {
    private val dir: File = Files.createTempDirectory("flash-tenant-prereq").toFile()
    private val built = ArrayList<HubServices>()
    private val now = 1_765_000_000_000L

    @AfterTest
    fun cleanUp() {
        built.forEach { runCatching { it.database.close() } }
        dir.deleteRecursively()
    }

    /** A hub configured the way the master configures a tenant (§7.6), with an active delegation. */
    private fun tenantConfig(requireHttpsInvites: Boolean = true) = ServerConfig(
        port = 20_002, adminPort = 20_003, host = "127.0.0.1", dataDir = dir.path, tlsMode = "none", allowInsecure = true,
        externalUrl = "https://flash.test/o/acme", publicBasePath = "/o/acme", consoleBasePath = "/o/acme/console",
        trustedProxies = listOf("127.0.0.1/32", "::1/128"), requireHttpsInvites = requireHttpsInvites,
        printSetupTokenToConsole = false, masterOrgId = 1, nettyThreads = ServerConfig.NettyThreads(1, 2, 4),
    )

    private fun delegate(config: ServerConfig) {
        val hubKey = HubKeyStore(File(config.dataDir).toPath()).loadOrCreateDelegateKey()
        val root = FlashCrypto.generateEcKeyPair()
        DelegationIssuer.write(
            config.delegationPath.toPath(),
            DelegationIssuer.issue(root.private, root.toBase64Spki(), hubKey.publicKey, setOf("enrol:member"), 50, 30, 1, System.currentTimeMillis()),
        )
    }

    private fun build(config: ServerConfig, hooks: MasterHooks = MasterHooks.None): HubServices =
        HubServices.build(PostgresTestDatabase.withDatabase(config), masterHooks = hooks).also { built += it }

    @Test
    fun keyToolAndTheMasterSignTheSameDelegationBytes() {
        val rootDir = dir.toPath().resolve("root")
        val tool = KeyTool(PrintStream(ByteArrayOutputStream()), PassphraseSource { _, _ -> null }, clock = { now })
        tool.initRoot(rootDir, encrypt = false)
        val hubKey = HubKeyStore(dir.toPath().resolve("hub")).loadOrCreateDelegateKey()
        val scopes = setOf("enrol:member", "enrol:dept_admin", "revoke:member")
        val fromKeyTool = tool.issueDelegation(
            rootDir.resolve(KeyTool.ROOT_PRIV), hubKey.publicKey, scopes, 1000, 90, serial = 5,
            outFile = dir.toPath().resolve("kt.cert"),
        ).cert
        val root = KeyFiles.loadPair(rootDir.resolve(KeyTool.ROOT_PRIV), rootDir.resolve(KeyTool.ROOT_PUB))!!
        val fromMaster = DelegationIssuer.issue(root.private, fromKeyTool.rootPublicKey, hubKey.publicKey, scopes, 1000, 90, 5, now)

        assertContentEquals(fromKeyTool.canonicalBytes(), fromMaster.canonicalBytes(), "same to-be-signed bytes")
        assertTrue(FlashCrypto.verifySignature(fromKeyTool.rootPublicKey, fromKeyTool.canonicalBytes(), fromKeyTool.signature))
        assertTrue(FlashCrypto.verifySignature(fromMaster.rootPublicKey, fromMaster.canonicalBytes(), fromMaster.signature))
        assertEquals(fromKeyTool, HubRestCodec.decode<DelegationCert>(Files.readString(dir.toPath().resolve("kt.cert"))))
    }

    @Test
    fun keyToolKeepsItsOwnWordsForEachRefusal() {
        val rootDir = dir.toPath().resolve("root")
        val tool = KeyTool(PrintStream(ByteArrayOutputStream()), PassphraseSource { _, _ -> null }, clock = { now })
        tool.initRoot(rootDir, encrypt = false)
        val hub = HubKeyStore(dir.toPath().resolve("hub")).loadOrCreateDelegateKey().publicKey
        val key = rootDir.resolve(KeyTool.ROOT_PRIV)
        assertEquals("--scopes must name at least one scope", assertFailsWith<IllegalArgumentException> { tool.issueDelegation(key, hub, emptySet(), 1, 1) }.message)
        assertEquals("--max-devices must be between 1 and 100000", assertFailsWith<Exception> { tool.issueDelegation(key, hub, setOf("enrol:member"), 0, 1) }.message)
        assertEquals("--valid-days must be between 1 and 366", assertFailsWith<Exception> { tool.issueDelegation(key, hub, setOf("enrol:member"), 1, 367) }.message)
        assertTrue(assertFailsWith<Exception> { tool.issueDelegation(key, hub, setOf("enrol:all"), 1, 1) }.message!!.startsWith("Unknown scope(s) [enrol:all]"))
    }

    @Test
    fun aTenantOnPlainLoopbackStillRefusesHttpInvites() {
        val config = tenantConfig()
        delegate(config)
        val hub = build(config)
        val enrollment = hub.enrollment!!
        val scope = InviteScope(department = "eng", expiry = System.currentTimeMillis() + 60_000)
        assertFailsWith<IllegalStateException> { enrollment.createInvite("http://flash.test/o/acme", scope) }
        enrollment.createInvite("https://flash.test/o/acme", scope)
    }

    @Test
    fun aStandaloneInsecureHubKeepsAcceptingHttpInvitesAsBefore() {
        val config = tenantConfig().copy(requireHttpsInvites = false)
        assertFalse(ServerConfig(allowInsecure = true, tlsMode = "none", externalUrl = "http://localhost:8443").requireHttpsInvites)
        assertTrue(ServerConfig(externalUrl = "https://hub.test").requireHttpsInvites)
        delegate(config)
        build(config).enrollment!!.createInvite("http://localhost:8443", InviteScope(department = "eng", expiry = System.currentTimeMillis() + 60_000))
    }

    @Test
    fun aTenantsSetupTokenGoesToItsFileAndNothingIsPrinted() {
        val out = ByteArrayOutputStream()
        val original = System.out
        System.setOut(PrintStream(out))
        try {
            build(tenantConfig())
        } finally {
            System.setOut(original)
        }
        assertTrue(File(dir, ServerConfig.SETUP_TOKEN_FILENAME).isFile)
        assertFalse(out.toString().contains("[FLASH ADMIN]"), "a tenant prints no setup banner: ${out.toString().take(200)}")
    }

    @Test
    fun theMastersHooksReachTheHubAndItsAdministratorsReachTheMaster() = runBlocking<Unit> {
        val hooks = object : MasterHooks by MasterHooks.None {
            override val orgId: Long = 1
            override suspend fun listingState() = ListingState(allowedByMaster = true, listedByOrg = false, active = true)
            override suspend fun setListedByOrg(listed: Boolean) = Unit
            override suspend fun setDescription(text: String) = Unit
        }
        val hub = build(tenantConfig(), hooks)
        assertSame(hooks, hub.masterHooks)
        assertEquals(1L, hub.config.masterOrgId)
        assertEquals(emptyList(), hub.tenantAdmins.listAdmins())
        assertSame(MasterHooks.None, build(tenantConfig().copy(dataDir = File(dir, "standalone").path)).masterHooks)
    }

    @Test
    fun nettyThreadSizesAreBounded() {
        ServerConfig.NettyThreads(1, 1, 1)
        ServerConfig.NettyThreads(64, 64, 64)
        assertFailsWith<IllegalArgumentException> { ServerConfig.NettyThreads(0, 2, 4) }
        assertFailsWith<IllegalArgumentException> { ServerConfig.NettyThreads(1, 65, 4) }
    }
}
