package com.transfer.flash.server.master

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.transfer.flash.server.mail.MailOutbox
import com.transfer.flash.server.mail.MailTemplates
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.scalarLong
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase C2 (INTERNET-CALLS-CLOUDFLARE-PLAN §5): usage per organisation and "Other keys", the UTC month boundary, one warning per
 * account per month, a failed query that keeps the old numbers, and no token in any log line.
 *
 * Written without a build, not compiled or run.
 */
class CloudflareUsageTest {
    private var now = Instant.parse("2026-12-15T12:00:00Z").toEpochMilli()
    private val db = freshMasterDatabase()
    private val kek = SecretBox.ofKey(ByteArray(32) { 6 })
    private val store = MasterStore(db) { now }.also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db) { now }
    private val cf = CloudflareStore(db)
    private val outbox = MailOutbox(db, kek, MailTemplates.load()) { now }
    private val fake = FakeCloudflareAccounts { now }.apply {
        turnTokens += FakeCloudflareAccounts.TOKEN_1
        analyticsTokens += FakeCloudflareAccounts.TOKEN_1
    }
    private val api = fake.api()
    private val pool = CloudflarePool(cf, store, audit, kek, api, clock = { now })
    private val usage = CloudflareUsage(cf, store, audit, pool, api, outbox, listOf("ops@example.com"), clock = { now })

    @AfterTest
    fun cleanUp() {
        fake.close()
        db.close()
    }

    private fun org(slug: String): Long = db.immediate { conn ->
        val id = store.nextOrgId(conn)
        store.insertProvisioning(conn, id, slug, slug, 50, "/data/orgs/$id")
        store.setStatus(conn, id, OrgStatus.ACTIVE)
        id
    }

    /** An account with [includedGb] and one organisation on it; returns (account, org, the org's key uid). */
    private fun setUp(includedGb: Long = 1000): Triple<CfAccount, Long, String> = runBlocking {
        val account = assertIs<CfOutcome.Ok<*>>(
            pool.addAccount(NewCfAccount("Pool A", FakeCloudflareAccounts.ACCOUNT_1, FakeCloudflareAccounts.TOKEN_1, includedGb), "ops"),
        ).value as CfAccount
        val acme = org("acme")
        assertIs<CfOutcome.Ok<*>>(pool.assign(acme, account.cfId, null, "ops"))
        Triple(account, acme, cf.keys(acme).single().turnKeyUid)
    }

    private fun mails(): Long = db.withConnection { it.scalarLong("SELECT COUNT(*) FROM master_mail_outbox WHERE template = 'cf_usage_warning'") }

    @Test
    fun usageIsSplitByOrganisationAndUnknownKeysAreOther() {
        val (account, acme, key) = setUp()
        fake.usage[FakeCloudflareAccounts.ACCOUNT_1] = 200 to FakeCloudflareAccounts.usageBody(
            Triple(key, 3_000_000_000L, 1_000_000_000L),
            Triple("ffffffffffffffffffffffffffffffff", 500L, 7L),
        )
        assertEquals(1, runBlocking { usage.refresh() })
        val rows = cf.usageForMonth("2026-12").associateBy { it.orgId }
        assertEquals(3_000_000_000L, rows.getValue(acme).egressBytes)
        assertEquals(1_000_000_000L, rows.getValue(acme).ingressBytes)
        assertEquals(500L, rows.getValue(CloudflareSchema.OTHER_KEYS_ORG).egressBytes)

        val view = usage.overview(now).accounts.single()
        assertEquals(account.cfId, view.cfId)
        assertEquals(3_000_000_500L, view.egressBytes)
        assertEquals(0, view.percentUsed, "3 GB of 1000 GB")
        assertEquals(500L, view.otherEgressBytes)
        assertEquals(listOf("acme"), view.orgs.map { it.slug })
        assertNull(cf.account(account.cfId)!!.lastCheckError)
    }

    @Test
    fun anEmptyAnswerIsZeroUsageNotAFailure() {
        setUp()
        fake.usage[FakeCloudflareAccounts.ACCOUNT_1] = 200 to FakeCloudflareAccounts.usageBody()
        assertEquals(1, runBlocking { usage.refresh() })
        assertEquals(0L, usage.overview(now).totalEgressBytes)
    }

    @Test
    fun monthsAreUtcAndTheFirstOfAMonthRereadsThePreviousOne() {
        assertEquals("2026-12", CloudflareUsage.month(Instant.parse("2026-12-31T23:59:59Z").toEpochMilli()))
        assertEquals("2027-01", CloudflareUsage.month(Instant.parse("2027-01-01T00:00:00Z").toEpochMilli()))
        assertEquals("2026-12", CloudflareUsage.previousMonth("2027-01"))
        assertEquals(listOf("2027-01", "2026-12", "2026-11"), CloudflareUsage.lastMonths("2027-01", 3))
        val vars = CloudflareUsage.variables(FakeCloudflareAccounts.ACCOUNT_1, "2026-12").toString()
        assertTrue(vars.contains("\"start\":\"2026-12-01\"") && vars.contains("\"end\":\"2026-12-31\""), vars)

        setUp()
        now = Instant.parse("2027-01-01T00:30:00Z").toEpochMilli()
        fake.calls.clear()
        runBlocking { usage.refresh() }
        val asked = fake.calls.filter { it.path.endsWith("/graphql") }.map { it.body }
        assertEquals(2, asked.size, "January and, once more, December")
        assertTrue(asked.any { it.contains("2027-01-01") } && asked.any { it.contains("2026-12-31") })
    }

    @Test
    fun anAccountPastItsWarnPercentWarnsOncePerMonth() {
        val (account, _, key) = setUp(includedGb = 10)
        fake.usage[FakeCloudflareAccounts.ACCOUNT_1] = 200 to FakeCloudflareAccounts.usageBody(Triple(key, 8_500_000_000L, 0L))
        runBlocking { usage.refresh() }
        runBlocking { usage.refresh() }
        assertEquals(1, audit.page(50, 0).count { it.action == "cf.usage.warn" && it.target == "cf:${account.cfId}" })
        assertEquals(1L, mails())
        assertTrue(usage.overview(now).accounts.single().warn)
        assertEquals(1, usage.overview(now).warnings)

        now = Instant.parse("2027-01-20T12:00:00Z").toEpochMilli() // a new month warns again
        runBlocking { usage.refresh() }
        assertEquals(2L, mails())
    }

    @Test
    fun aFailedQueryKeepsTheLastNumbersAndRecordsTheStatus() {
        val (account, acme, key) = setUp()
        fake.usage[FakeCloudflareAccounts.ACCOUNT_1] = 200 to FakeCloudflareAccounts.usageBody(Triple(key, 42L, 1L))
        runBlocking { usage.refresh() }
        fake.usage[FakeCloudflareAccounts.ACCOUNT_1] = 500 to "{}"
        now += 3_600_000L
        assertEquals(0, runBlocking { usage.refresh() })
        assertEquals(42L, cf.usageForMonth("2026-12").single { it.orgId == acme }.egressBytes)
        assertEquals("500", cf.account(account.cfId)!!.lastCheckError)
        assertEquals(now, cf.account(account.cfId)!!.lastCheckAtMs)
    }

    @Test
    fun noTokenOrKeySecretReachesTheLog() {
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        root.addAppender(appender)
        try {
            val (_, _, key) = setUp()
            fake.usage[FakeCloudflareAccounts.ACCOUNT_1] = 500 to "{\"token\":\"${FakeCloudflareAccounts.TOKEN_1}\"}"
            runBlocking { usage.refresh() }
            val text = appender.list.joinToString("\n") { it.formattedMessage }
            assertFalse(text.contains(FakeCloudflareAccounts.TOKEN_1))
            assertFalse(fake.keys.values.any { text.contains(it.secret) })
            assertFalse(text.contains(key), "a full key id is never logged")
        } finally {
            root.detachAppender(appender)
        }
    }

    @Test
    fun theOrganisationViewHasSixMonthsNewestFirst() {
        val (account, acme, key) = setUp()
        fake.usage[FakeCloudflareAccounts.ACCOUNT_1] = 200 to FakeCloudflareAccounts.usageBody(Triple(key, 9L, 1L))
        runBlocking { usage.refresh() }
        val view = usage.orgView(acme, now)
        assertEquals(account.cfId, view.primaryCfId)
        assertEquals(6, view.months.size)
        assertEquals("2026-12", view.months.first().month)
        assertEquals(9L, view.months.first().egressBytes)
        assertEquals(0L, view.months[1].egressBytes)
    }
}
