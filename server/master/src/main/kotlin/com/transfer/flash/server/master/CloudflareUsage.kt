package com.transfer.flash.server.master

import com.transfer.flash.server.calls.CloudflareApi
import com.transfer.flash.server.calls.CloudflareJson
import com.transfer.flash.server.calls.KeyUsage
import com.transfer.flash.server.mail.MailOutbox
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.update
import com.transfer.flash.server.tenancy.MailTemplateId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

/**
 * Phase C2 (INTERNET-CALLS-CLOUDFLARE-PLAN §5): the monthly TURN usage of every pool account, read from Cloudflare's GraphQL
 * Analytics (there are no client-reported numbers), and the once-a-month warning when an account passes its `warn_percent`.
 *
 * - [refresh] runs hourly and at start: one query per active account and month, grouped by key id; a key no row references is
 *   counted under "Other keys in this account" ([CloudflareSchema.OTHER_KEYS_ORG]). On the 1st of a month the previous month is
 *   read once more, because sampled data settles late. A failed query keeps the last numbers and sets `last_check_error`.
 * - Months are UTC, `YYYY-MM`. A GB is 10^9 bytes (Cloudflare bills egress per GB).
 * - At the limit the system only warns: refusing calls waits for the owner's OD-4.
 *
 * Only egress is billed (Cloudflare "Replacing existing TURN servers", checked 2026-12-10), so the percentage uses egress.
 */
class CloudflareUsage(
    private val cf: CloudflareStore,
    private val store: MasterStore,
    private val audit: MasterAudit,
    private val pool: CloudflarePool,
    private val api: CloudflareApi,
    /** The outbox when mail is configured; null sends no warning email (the banner and the audit line still happen). */
    private val outbox: MailOutbox?,
    /** `FLASH_MASTER_ALERT_EMAILS`: where `cf_usage_warning` goes. Master admins have no email address of their own. */
    private val alertEmails: List<String>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val log = LoggerFactory.getLogger(CloudflareUsage::class.java)

    /** Reads usage for every active account. Returns how many accounts answered every query. */
    suspend fun refresh(): Int {
        val now = clock()
        val month = month(now)
        val months = if (Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).dayOfMonth == 1) listOf(month, previousMonth(month)) else listOf(month)
        var good = 0
        for (account in io { cf.accounts() }.filter { it.active }) {
            val token = runCatching { pool.token(account) }.getOrNull()
            if (token == null) {
                io { cf.db.immediate { cf.setCheck(it, account.cfId, now, "token") } }
                continue
            }
            var failure: String? = null
            for (m in months) {
                val answer = api.graphql(token, QUERY, variables(account.accountId, m))
                val rows = if (answer.ok) CloudflareJson.parseUsage(answer.body) else null
                if (rows == null) {
                    failure = if (answer.ok) "graphql" else answer.code
                    log.warn("cf.usage account={} month={} result=failed code={}", account.cfId, m, failure)
                    continue
                }
                io { write(account, m, rows, now) }
            }
            io { cf.db.immediate { cf.setCheck(it, account.cfId, now, failure) } }
            if (failure == null) good++
            io { maybeWarn(account, month, now) }
        }
        return good
    }

    /** Stores one account's answer for [month]: per organisation, "other" for unknown keys, zero for rows no longer present. */
    private fun write(account: CfAccount, month: String, rows: List<KeyUsage>, now: Long) {
        cf.db.immediate { conn ->
            val owner = cf.keysInAccount(conn, account.cfId).associate { it.turnKeyUid to it.orgId }
            val sums = HashMap<Long, LongArray>()
            for (row in rows) {
                val orgId = owner[row.keyId] ?: CloudflareSchema.OTHER_KEYS_ORG
                val sum = sums.getOrPut(orgId) { LongArray(2) }
                sum[0] = saturatingAdd(sum[0], row.egressBytes)
                sum[1] = saturatingAdd(sum[1], row.ingressBytes)
            }
            for ((orgId, sum) in sums) cf.putUsage(conn, CfUsageRow(account.cfId, orgId, month, sum[0], sum[1], now))
            cf.zeroUsageExcept(conn, account.cfId, month, sums.keys, now)
        }
    }

    /** §5.3: once per account per month, when egress passes `warn_percent` of `included_gb`. */
    private fun maybeWarn(account: CfAccount, month: String, now: Long) {
        val fresh = cf.account(account.cfId) ?: return
        val egress = cf.usageForMonth(month).filter { it.cfId == fresh.cfId }.sumOf { it.egressBytes }
        val percent = percentUsed(egress, fresh.includedGb) ?: return
        if (percent < fresh.warnPercent) return
        cf.db.immediate { conn ->
            val first = conn.update(
                "INSERT INTO master_meta(k, v) VALUES(?, ?) ON CONFLICT (k) DO NOTHING",
                warnedKey(fresh.cfId, month), now.toString(),
            ) == 1
            if (!first) return@immediate
            audit.record(conn, CloudflarePool.SYSTEM_ACTOR, "cf.usage.warn", "cf:${fresh.cfId}", "month=$month percent=$percent")
            if (outbox != null) {
                val params = mapOf(
                    "label" to fresh.label,
                    "percent" to percent.toString(),
                    "included" to fresh.includedGb.toString(),
                    "used" to gb(egress),
                )
                for (to in alertEmails) outbox.queue(conn, null, to, MailTemplateId.CF_USAGE_WARNING, params)
            }
            log.warn("cf.usage.warn account={} month={} percent={}", fresh.cfId, month, percent)
        }
    }

    // ------------------------------------------------------------------------------------------------------- console view

    /** The Cloudflare page (§4.5 "Accounts list") for [nowMs]'s month. */
    fun overview(nowMs: Long = clock()): MasterCfOverviewDto {
        val month = month(nowMs)
        val usage = cf.usageForMonth(month)
        val keys = cf.allKeys()
        val orgs = store.orgs().associateBy { it.orgId }
        val accounts = cf.accounts().map { a ->
            val rows = usage.filter { it.cfId == a.cfId }
            val egress = rows.sumOf { it.egressBytes }
            val percent = percentUsed(egress, a.includedGb)
            MasterCfAccountDto(
                cfId = a.cfId,
                label = a.label,
                accountIdShort = a.accountId.take(8),
                active = a.active,
                includedGb = a.includedGb,
                warnPercent = a.warnPercent,
                lastCheckAtMs = a.lastCheckAtMs,
                lastCheckError = a.lastCheckError,
                egressBytes = egress,
                ingressBytes = rows.sumOf { it.ingressBytes },
                percentUsed = percent,
                warn = percent != null && percent >= a.warnPercent,
                otherEgressBytes = rows.filter { it.orgId == CloudflareSchema.OTHER_KEYS_ORG }.sumOf { it.egressBytes },
                orgs = keys.filter { it.cfId == a.cfId }.mapNotNull { k ->
                    val org = orgs[k.orgId] ?: return@mapNotNull null
                    val mine = rows.filter { it.orgId == k.orgId }
                    MasterCfAssignedDto(org.orgId, org.slug, org.displayName, k.role.db, mine.sumOf { it.egressBytes }, mine.sumOf { it.ingressBytes })
                },
            )
        }
        return MasterCfOverviewDto(
            month = month,
            accounts = accounts,
            totalEgressBytes = accounts.sumOf { it.egressBytes },
            totalIngressBytes = accounts.sumOf { it.ingressBytes },
            warnings = accounts.count { it.warn },
        )
    }

    /** "Organisation detail → Cloudflare" (§4.5): the choices, the current assignment and the last 6 months. */
    fun orgView(orgId: Long, nowMs: Long = clock()): MasterOrgCfDto {
        val keys = cf.keys(orgId)
        val months = lastMonths(month(nowMs), 6)
        val rows = cf.usageForOrg(orgId, months)
        return MasterOrgCfDto(
            primaryCfId = keys.firstOrNull { it.role == CfRole.PRIMARY }?.cfId,
            backupCfId = keys.firstOrNull { it.role == CfRole.BACKUP }?.cfId,
            accounts = cf.accounts().map { MasterCfChoiceDto(it.cfId, it.label, it.active) },
            months = months.map { m ->
                val mine = rows.filter { it.month == m }
                MasterCfMonthDto(m, mine.sumOf { it.egressBytes }, mine.sumOf { it.ingressBytes })
            },
        )
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        /**
         * The usage query, written from the field names on Cloudflare's "TURN analytics" page (checked 2026-12-10, ADR-398):
         * dataset `callsTurnUsageAdaptiveGroups` under `viewer.accounts(filter: {accountTag})`, filter `date_geq`/`date_leq`,
         * metrics `sum { egressBytes ingressBytes }`, dimension `keyId`. The variable types `string` and `Date` follow the
         * GraphQL "Querying basics" page (*verified* for `string` and `Date`; that `date_geq` takes a `Date` is *reported*,
         * inferred from the dataset's `date` dimension: confirm with the first live query, CFTURN-07).
         */
        const val QUERY: String =
            "query FlashTurnUsage(\$accountTag: string, \$start: Date, \$end: Date) {\n" +
                "  viewer {\n" +
                "    accounts(filter: { accountTag: \$accountTag }) {\n" +
                "      callsTurnUsageAdaptiveGroups(\n" +
                "        filter: { date_geq: \$start, date_leq: \$end }\n" +
                "        limit: 1000\n" +
                "      ) {\n" +
                "        dimensions { keyId }\n" +
                "        sum { egressBytes ingressBytes }\n" +
                "      }\n" +
                "    }\n" +
                "  }\n" +
                "}"

        const val BYTES_PER_GB: Long = 1_000_000_000L

        fun variables(accountId: String, month: String): JsonObject {
            val ym = YearMonth.parse(month)
            return buildJsonObject {
                put("accountTag", accountId)
                put("start", ym.atDay(1).toString())
                put("end", ym.atEndOfMonth().toString())
            }
        }

        /** `YYYY-MM` of [ms] in UTC. */
        fun month(ms: Long): String = YearMonth.from(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC)).toString()

        fun previousMonth(month: String): String = YearMonth.parse(month).minusMonths(1).toString()

        /** [month] and the [n] − 1 before it, newest first. */
        fun lastMonths(month: String, n: Int): List<String> = (0 until n).map { YearMonth.parse(month).minusMonths(it.toLong()).toString() }

        /** Whole percent of the allowance used; null when the account includes nothing (no percentage to warn on). */
        fun percentUsed(egressBytes: Long, includedGb: Long): Int? {
            if (includedGb <= 0) return null
            val percent = egressBytes.toDouble() * 100.0 / (includedGb.toDouble() * BYTES_PER_GB)
            return percent.toInt().coerceAtMost(9_999)
        }

        fun gb(bytes: Long): String = String.format(Locale.ROOT, "%.1f", bytes.toDouble() / BYTES_PER_GB)

        fun warnedKey(cfId: Long, month: String): String = "cf.usage.warned.$cfId.$month"

        private fun saturatingAdd(a: Long, b: Long): Long = if (Long.MAX_VALUE - a < b) Long.MAX_VALUE else a + b
    }
}
