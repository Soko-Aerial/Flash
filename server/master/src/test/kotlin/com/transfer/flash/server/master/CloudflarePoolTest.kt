package com.transfer.flash.server.master

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.transfer.flash.server.calls.PooledTurnProvider
import com.transfer.flash.server.calls.TurnRole
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.queryOne
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The master's Cloudflare pool (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5): verified accounts, one TURN key per organisation per
 * account, "create new, store, switch, delete old", the daily reconcile, and the refusal to disable a primary.
 *
 * Written without a build, not compiled or run.
 */
class CloudflarePoolTest {
    private var now = 1_765_000_000_000L
    private val db = freshMasterDatabase()
    private val kek = SecretBox.ofKey(ByteArray(32) { 5 })
    private val store = MasterStore(db) { now }.also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db) { now }
    private val cf = CloudflareStore(db)
    private val fake = FakeCloudflareAccounts { now }.apply {
        turnTokens += FakeCloudflareAccounts.TOKEN_1
        turnTokens += FakeCloudflareAccounts.TOKEN_2
        analyticsTokens += FakeCloudflareAccounts.TOKEN_1
        analyticsTokens += FakeCloudflareAccounts.TOKEN_2
    }
    private val pool = CloudflarePool(cf, store, audit, kek, fake.api(), clock = { now })

    @AfterTest
    fun cleanUp() {
        fake.close()
        db.close()
    }

    private fun org(slug: String): Long = db.immediate { conn ->
        val id = store.nextOrgId(conn)
        store.insertProvisioning(conn, id, slug, slug.replaceFirstChar { it.uppercase() }, 50, "/data/orgs/$id")
        store.setStatus(conn, id, OrgStatus.ACTIVE)
        id
    }

    private fun add(label: String, account: String, token: String): CfAccount = runBlocking {
        assertIs<CfOutcome.Ok<*>>(pool.addAccount(NewCfAccount(label, account, token, 1000), "ops")).value as CfAccount
    }

    private fun <T> logs(block: () -> T): Pair<T, String> {
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        root.addAppender(appender)
        try {
            val value = block()
            return value to appender.list.joinToString("\n") { it.formattedMessage }
        } finally {
            root.detachAppender(appender)
        }
    }

    @Test
    fun addingAnAccountVerifiesItAndLeavesNoThrowawayKey() {
        val (account, text) = logs { add("Pool A", FakeCloudflareAccounts.ACCOUNT_1.uppercase(), FakeCloudflareAccounts.TOKEN_1) }
        assertEquals(FakeCloudflareAccounts.ACCOUNT_1, account.accountId, "the account id is stored in lower case")
        val created = fake.calls.filter { it.method == "POST" && it.path.endsWith("/turn_keys") }
        assertEquals(1, created.size)
        assertTrue(created.single().body.contains(CloudflarePool.VERIFY_PREFIX))
        assertTrue(fake.calls.any { it.method == "DELETE" }, "the throwaway key was deleted")
        assertTrue(fake.calls.any { it.path.endsWith("/graphql") }, "one usage query")
        assertTrue(fake.keys.isEmpty())

        val sealed = assertNotNull(db.withConnection { c -> c.queryOne("SELECT api_token_sealed FROM master_cf_accounts") { it.getBytes(1) } })
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains(FakeCloudflareAccounts.TOKEN_1), "the token is sealed at rest")
        assertFalse(text.contains(FakeCloudflareAccounts.TOKEN_1), "the token is never logged")
        assertTrue(audit.page(10, 0).any { it.action == "cf.account.add" && !it.details.contains(FakeCloudflareAccounts.TOKEN_1) })
    }

    @Test
    fun aTokenWithoutAnalyticsOrTurnRightsIsRefusedAndNothingIsSaved() = runBlocking {
        fake.analyticsTokens -= FakeCloudflareAccounts.TOKEN_1
        val noAnalytics = assertIs<CfOutcome.Refused>(pool.addAccount(NewCfAccount("Pool A", FakeCloudflareAccounts.ACCOUNT_1, FakeCloudflareAccounts.TOKEN_1, 1000), "ops"))
        assertTrue(noAnalytics.message.startsWith("This token can't read analytics"), noAnalytics.message)
        assertFalse(noAnalytics.message.contains(FakeCloudflareAccounts.TOKEN_1))
        assertTrue(cf.accounts().isEmpty())
        assertTrue(fake.keys.isEmpty(), "the throwaway key was still deleted")

        fake.turnTokens -= FakeCloudflareAccounts.TOKEN_2
        val noTurn = assertIs<CfOutcome.Refused>(pool.addAccount(NewCfAccount("Pool B", FakeCloudflareAccounts.ACCOUNT_2, FakeCloudflareAccounts.TOKEN_2, 1000), "ops"))
        assertEquals(MasterStrings.fill(MasterStrings.CF_TOKEN_NO_TURN, "code" to "403"), noTurn.message)
        assertTrue(cf.accounts().isEmpty())

        val bad = assertIs<CfOutcome.Refused>(pool.addAccount(NewCfAccount("Pool C", "not-an-account", FakeCloudflareAccounts.TOKEN_1, 1000), "ops"))
        assertTrue(bad.invalid)
        assertEquals(MasterStrings.CF_ACCOUNT_ID_INVALID, bad.message)
    }

    @Test
    fun eachOrganisationGetsItsOwnKeyAndMovingItCreatesTheNewOneBeforeDeletingTheOld() = runBlocking {
        val a1 = add("Pool A", FakeCloudflareAccounts.ACCOUNT_1, FakeCloudflareAccounts.TOKEN_1)
        val a2 = add("Pool B", FakeCloudflareAccounts.ACCOUNT_2, FakeCloudflareAccounts.TOKEN_2)
        val acme = org("acme")
        val beta = org("beta")

        assertIs<CfOutcome.Ok<*>>(pool.assign(acme, a1.cfId, null, "ops"))
        assertIs<CfOutcome.Ok<*>>(pool.assign(beta, a1.cfId, null, "ops"))
        val inA1 = fake.keys.values.filter { it.account == FakeCloudflareAccounts.ACCOUNT_1 }
        assertEquals(setOf("flash-org-acme", "flash-org-beta"), inA1.map { it.name }.toSet(), "two organisations, two keys (CFACC-04)")
        val oldAcmeKey = cf.keys(acme).single().turnKeyUid

        fake.calls.clear()
        assertIs<CfOutcome.Ok<*>>(pool.assign(acme, a2.cfId, a1.cfId, "ops"))
        val order = fake.calls.map { "${it.method} ${it.path.substringAfter("/accounts/").take(4)}" }
        val createNew = order.indexOfFirst { it.startsWith("POST ${FakeCloudflareAccounts.ACCOUNT_2.take(4)}") }
        val deleteOld = order.indexOfFirst { it.startsWith("DELETE ${FakeCloudflareAccounts.ACCOUNT_1.take(4)}") }
        assertTrue(createNew in 0 until deleteOld, "create new before delete old: $order")
        assertFalse(fake.keys.containsKey(oldAcmeKey), "the replaced primary key is gone")

        val accounts = pool.turnAccounts(acme)()
        assertEquals(TurnRole.PRIMARY, accounts.first { it.keyUid == cf.keys(acme).first { k -> k.role == CfRole.PRIMARY }.turnKeyUid }.role)
        assertEquals(2, accounts.size)
        assertTrue(audit.page(20, 0).any { it.action == "org.cloudflare.assign" && it.target == "org:$acme" })
    }

    @Test
    fun aFailedCreationUndoesTheKeysAlreadyMadeAndStoresNothing() = runBlocking {
        val a1 = add("Pool A", FakeCloudflareAccounts.ACCOUNT_1, FakeCloudflareAccounts.TOKEN_1)
        val a2 = add("Pool B", FakeCloudflareAccounts.ACCOUNT_2, FakeCloudflareAccounts.TOKEN_2)
        val acme = org("acme")
        fake.failCreateFor += "flash-org-acme"
        val refused = assertIs<CfOutcome.Refused>(pool.assign(acme, a1.cfId, a2.cfId, "ops"))
        assertEquals(MasterStrings.fill(MasterStrings.CF_KEY_FAILED, "code" to "500"), refused.message)
        assertTrue(cf.keys(acme).isEmpty())
        assertTrue(fake.keys.isEmpty())
    }

    @Test
    fun theReconcileRemovesOrphansOlderThanAnHourAndNothingElse() = runBlocking {
        val a1 = add("Pool A", FakeCloudflareAccounts.ACCOUNT_1, FakeCloudflareAccounts.TOKEN_1)
        val acme = org("acme")
        assertIs<CfOutcome.Ok<*>>(pool.assign(acme, a1.cfId, null, "ops"))
        val inUse = cf.keys(acme).single().turnKeyUid
        // A crash after "create" and before "store", and one after "switch" and before "delete old".
        val lostNew = fake.addKey(FakeCloudflareAccounts.ACCOUNT_1, "flash-org-acme", now)
        val lostOld = fake.addKey(FakeCloudflareAccounts.ACCOUNT_1, "flash-org-acme", now - 2 * CloudflarePool.ORPHAN_AGE_MS)
        val operators = fake.addKey(FakeCloudflareAccounts.ACCOUNT_1, "my-own-key", now - 10 * CloudflarePool.ORPHAN_AGE_MS)

        assertEquals(1, pool.reconcile(), "only the old orphan: the new one may still be between create and store")
        assertFalse(fake.keys.containsKey(lostOld.uid))
        assertTrue(fake.keys.containsKey(lostNew.uid))

        now += CloudflarePool.ORPHAN_AGE_MS
        assertEquals(1, pool.reconcile())
        assertFalse(fake.keys.containsKey(lostNew.uid))
        assertTrue(fake.keys.containsKey(inUse), "a referenced key is never deleted")
        assertTrue(fake.keys.containsKey(operators.uid), "a key with another name is the operator's")
    }

    @Test
    fun disablingAnAccountThatIsSomeonesPrimaryIsRefused() = runBlocking {
        val a1 = add("Pool A", FakeCloudflareAccounts.ACCOUNT_1, FakeCloudflareAccounts.TOKEN_1)
        val a2 = add("Pool B", FakeCloudflareAccounts.ACCOUNT_2, FakeCloudflareAccounts.TOKEN_2)
        val acme = org("acme")
        assertIs<CfOutcome.Ok<*>>(pool.assign(acme, a1.cfId, a2.cfId, "ops"))
        assertIs<CfOutcome.Ok<*>>(pool.assign(org("beta"), a1.cfId, null, "ops"))

        val refused = assertIs<CfOutcome.Refused>(pool.editAccount(a1.cfId, CfAccountEdit(active = false), "ops"))
        assertEquals("Move 2 organisations to another account first.", refused.message)
        assertTrue(cf.account(a1.cfId)!!.active)

        assertIs<CfOutcome.Ok<*>>(pool.editAccount(a2.cfId, CfAccountEdit(active = false), "ops"), "a backup-only account may be disabled")
        assertFalse(cf.account(a2.cfId)!!.active)
        assertEquals(listOf(TurnRole.PRIMARY), pool.turnAccounts(acme)().map { it.role }, "a disabled account's key is not used")
    }

    @Test
    fun aTenantsCallsFailOverToItsBackupThroughThePool() = runBlocking {
        val a1 = add("Pool A", FakeCloudflareAccounts.ACCOUNT_1, FakeCloudflareAccounts.TOKEN_1)
        val a2 = add("Pool B", FakeCloudflareAccounts.ACCOUNT_2, FakeCloudflareAccounts.TOKEN_2)
        val acme = org("acme")
        assertIs<CfOutcome.Ok<*>>(pool.assign(acme, a1.cfId, a2.cfId, "ops"))
        val primary = cf.keys(acme).first { it.role == CfRole.PRIMARY }
        val backup = cf.keys(acme).first { it.role == CfRole.BACKUP }
        fake.keys.remove(primary.turnKeyUid) // the primary key no longer works (CFACC-06)

        val provider = PooledTurnProvider("acme", pool.turnAccounts(acme), fake.api(), null, { now })
        val (issue, text) = logs { runBlocking { provider.iceServersFor("alice", 3600L) } }
        assertNotNull(issue)
        assertEquals("u-${backup.turnKeyUid.takeLast(4)}", issue.servers.first { it.username.isNotEmpty() }.username)
        assertTrue(text.contains("failover=backup org=acme"), text)
    }
}
