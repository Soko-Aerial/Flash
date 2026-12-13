package com.transfer.flash.server.master

import com.transfer.flash.server.calls.CloudflareApi
import com.transfer.flash.server.calls.CloudflareJson
import com.transfer.flash.server.calls.CreatedTurnKey
import com.transfer.flash.server.calls.TurnAccount
import com.transfer.flash.server.calls.TurnRole
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.immediate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.security.SecureRandom

/** The answer of a pool change: [Ok], or [Refused] with the sentence to show ([invalid] for a malformed field), or [NotFound]. */
sealed interface CfOutcome<out T> {
    data class Ok<T>(val value: T) : CfOutcome<T>
    data class Refused(val message: String, val invalid: Boolean = false) : CfOutcome<Nothing>
    data object NotFound : CfOutcome<Nothing>
}

/** What an operator typed in "Add account" (§4.5). The token is never logged, stored unsealed or sent back. */
class NewCfAccount(val label: String, val accountId: String, val apiToken: String, val includedGb: Long) {
    override fun toString(): String = "NewCfAccount($label, ${accountId.take(8)}…)"
}

/** "Edit account": null leaves a field as it is; [apiToken] replaces the token after verifying it. */
class CfAccountEdit(
    val label: String? = null,
    val includedGb: Long? = null,
    val warnPercent: Long? = null,
    val active: Boolean? = null,
    val apiToken: String? = null,
) {
    override fun toString(): String = "CfAccountEdit(label=$label, includedGb=$includedGb, warnPercent=$warnPercent, active=$active, token=${apiToken != null})"
}

/**
 * The master's pool of Cloudflare accounts (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5, D-17): adding and editing accounts (each token
 * verified first), assigning an organisation's primary and backup, the TURN keys this needs, the per-organisation account list
 * the tenant's [com.transfer.flash.server.calls.PooledTurnProvider] reads, and the daily reconcile of orphaned keys.
 *
 * Every Cloudflare call goes through [api]; no token reaches a log, an audit line or an answer. Key changes run in the order
 * "create new, store, switch, delete old", so a crash leaves at most one orphaned key, which [reconcile] removes.
 */
class CloudflarePool(
    private val cf: CloudflareStore,
    private val store: MasterStore,
    private val audit: MasterAudit,
    private val kek: SecretBox,
    private val api: CloudflareApi,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private val log = LoggerFactory.getLogger(CloudflarePool::class.java)

    // ------------------------------------------------------------------------------------------------------------ accounts

    /** Validates, verifies against Cloudflare (§4.5 "On save, verify"), then stores the account. Nothing is stored on a failure. */
    suspend fun addAccount(req: NewCfAccount, actor: String): CfOutcome<CfAccount> {
        val label = cleanLabel(req.label) ?: return CfOutcome.Refused(MasterStrings.CF_LABEL_INVALID, invalid = true)
        val accountId = req.accountId.trim().lowercase()
        if (!CloudflareApi.isAccountId(accountId)) return CfOutcome.Refused(MasterStrings.CF_ACCOUNT_ID_INVALID, invalid = true)
        val token = req.apiToken.trim()
        if (!CloudflareApi.isSafeToken(token)) return CfOutcome.Refused(MasterStrings.CF_TOKEN_INVALID, invalid = true)
        if (req.includedGb !in 0..MAX_INCLUDED_GB) return CfOutcome.Refused(MasterStrings.CF_INCLUDED_INVALID, invalid = true)
        val taken = io {
            cf.db.withConnection { conn ->
                when {
                    cf.labelTaken(conn, label) -> MasterStrings.CF_LABEL_TAKEN
                    cf.accountIdTaken(conn, accountId) -> MasterStrings.CF_ACCOUNT_TAKEN
                    else -> null
                }
            }
        }
        if (taken != null) return CfOutcome.Refused(taken)
        verify(accountId, token)?.let { return CfOutcome.Refused(it) }
        val now = clock()
        val account = io {
            cf.db.immediate { conn ->
                // Checked again under the write lock: two operators adding the same account at once.
                if (cf.labelTaken(conn, label) || cf.accountIdTaken(conn, accountId)) return@immediate null
                val cfId = cf.nextCfId(conn)
                cf.insertAccount(conn, cfId, label, accountId, kek.sealBytes(token.toByteArray(Charsets.UTF_8), MasterSeal.cfToken(cfId)), req.includedGb, now)
                audit.record(conn, actor, "cf.account.add", "cf:$cfId", "label=$label account=${accountId.take(8)}")
                cf.account(conn, cfId)
            }
        } ?: return CfOutcome.Refused(MasterStrings.CF_ACCOUNT_TAKEN)
        return CfOutcome.Ok(account)
    }

    /** "Edit account" (§4.5). Disabling an account that is some organisation's primary is refused. */
    suspend fun editAccount(cfId: Long, edit: CfAccountEdit, actor: String): CfOutcome<CfAccount> {
        val current = io { cf.account(cfId) } ?: return CfOutcome.NotFound
        val label = edit.label?.let { cleanLabel(it) ?: return CfOutcome.Refused(MasterStrings.CF_LABEL_INVALID, invalid = true) } ?: current.label
        val includedGb = edit.includedGb ?: current.includedGb
        if (includedGb !in 0..MAX_INCLUDED_GB) return CfOutcome.Refused(MasterStrings.CF_INCLUDED_INVALID, invalid = true)
        val warnPercent = edit.warnPercent ?: current.warnPercent
        if (warnPercent !in 1L..100L) return CfOutcome.Refused(MasterStrings.CF_WARN_INVALID, invalid = true)
        val active = edit.active ?: current.active
        val token = edit.apiToken?.trim()
        if (token != null && !CloudflareApi.isSafeToken(token)) return CfOutcome.Refused(MasterStrings.CF_TOKEN_INVALID, invalid = true)
        if (current.active && !active) moveFirst(cfId)?.let { return it }
        if (token != null) verify(current.accountId, token)?.let { return CfOutcome.Refused(it) }
        val outcome: CfOutcome<CfAccount> = io {
            cf.db.immediate { conn ->
                if (cf.labelTaken(conn, label, exceptCfId = cfId)) return@immediate CfOutcome.Refused(MasterStrings.CF_LABEL_TAKEN)
                // Checked again under the write lock: an assignment may have landed since.
                if (current.active && !active) {
                    val n = cf.primaryCount(conn, cfId)
                    if (n > 0) return@immediate CfOutcome.Refused(MasterStrings.fill(MasterStrings.CF_MOVE_FIRST, "n" to n))
                }
                cf.updateAccount(conn, cfId, label, includedGb, warnPercent, active)
                if (token != null) cf.setToken(conn, cfId, kek.sealBytes(token.toByteArray(Charsets.UTF_8), MasterSeal.cfToken(cfId)))
                audit.record(
                    conn, actor, "cf.account.edit", "cf:$cfId",
                    "label=$label includedGb=$includedGb warnPercent=$warnPercent active=$active token=${if (token != null) "replaced" else "kept"}",
                )
                CfOutcome.Ok(cf.account(conn, cfId)!!)
            }
        }
        return outcome
    }

    private suspend fun moveFirst(cfId: Long): CfOutcome.Refused? {
        val n = io { cf.db.withConnection { cf.primaryCount(it, cfId) } }
        return if (n > 0) CfOutcome.Refused(MasterStrings.fill(MasterStrings.CF_MOVE_FIRST, "n" to n)) else null
    }

    /**
     * §4.5 "verify": create a throwaway TURN key `flash-verify-<random>`, delete it again, then run one usage query. Null when
     * all three worked, otherwise the sentence to show (with Cloudflare's status, never the token). A delete that fails leaves
     * the throwaway key for [reconcile].
     */
    private suspend fun verify(accountId: String, token: String): String? {
        val name = VERIFY_PREFIX + hex(4)
        val created = api.createTurnKey(accountId, token, name)
        if (!created.ok) {
            return if (created.status == 401 || created.status == 403) {
                MasterStrings.fill(MasterStrings.CF_TOKEN_NO_TURN, "code" to created.code)
            } else {
                MasterStrings.fill(MasterStrings.CF_ACCOUNT_REFUSED, "code" to (CloudflareJson.errorCode(created.body)?.toString() ?: created.code))
            }
        }
        val key = CloudflareJson.parseCreatedKey(created.body)
            ?: return MasterStrings.fill(MasterStrings.CF_ACCOUNT_REFUSED, "code" to "parse")
        val deleted = api.deleteTurnKey(accountId, token, key.uid)
        if (!deleted.ok) log.warn("cf.verify delete=failed status={} key={}", deleted.code, key.uid.take(6))
        val usage = api.graphql(token, CloudflareUsage.QUERY, CloudflareUsage.variables(accountId, CloudflareUsage.month(clock())))
        if (!usage.ok || !CloudflareJson.isGraphqlOk(usage.body)) {
            return MasterStrings.fill(MasterStrings.CF_TOKEN_NO_ANALYTICS, "code" to if (usage.ok) "graphql" else usage.code)
        }
        return null
    }

    // ------------------------------------------------------------------------------------------------------- organisations

    /**
     * Sets [orgId]'s primary and backup (null = none). For each account that changes: create the key `flash-org-<slug>` in the
     * new account, store both changes in one transaction (that is the switch), then delete the replaced keys. When a creation
     * fails, the keys already created in this request are deleted again and nothing is stored.
     */
    suspend fun assign(orgId: Long, primaryCfId: Long?, backupCfId: Long?, actor: String): CfOutcome<List<OrgCfKey>> {
        val org = io { store.org(orgId) }?.takeIf { it.status != OrgStatus.DELETED } ?: return CfOutcome.NotFound
        if (primaryCfId == null && backupCfId != null) return CfOutcome.Refused(MasterStrings.CF_BACKUP_NEEDS_PRIMARY, invalid = true)
        if (backupCfId != null && backupCfId == primaryCfId) return CfOutcome.Refused(MasterStrings.CF_BACKUP_SAME, invalid = true)
        val current = io { cf.keys(orgId) }.associateBy { it.role }
        val wanted = mapOf(CfRole.PRIMARY to primaryCfId, CfRole.BACKUP to backupCfId)
        val accounts = HashMap<Long, CfAccount>()
        for ((role, cfId) in wanted) {
            if (cfId == null || current[role]?.cfId == cfId) continue
            val account = io { cf.account(cfId) } ?: return CfOutcome.NotFound
            if (!account.active) return CfOutcome.Refused(MasterStrings.CF_ACCOUNT_INACTIVE, invalid = true)
            accounts[cfId] = account
        }
        // 1. Create the new keys.
        val created = HashMap<CfRole, Pair<CfAccount, CreatedTurnKey>>()
        for ((role, cfId) in wanted) {
            if (cfId == null || current[role]?.cfId == cfId) continue
            val account = accounts.getValue(cfId)
            val token = token(account)
            val answer = api.createTurnKey(account.accountId, token, ORG_KEY_PREFIX + org.slug)
            val key = if (answer.ok) CloudflareJson.parseCreatedKey(answer.body) else null
            if (key == null) {
                created.values.forEach { (a, k) -> deleteQuietly(a, k.uid) }
                return CfOutcome.Refused(MasterStrings.fill(MasterStrings.CF_KEY_FAILED, "code" to if (answer.ok) "parse" else answer.code))
            }
            created[role] = account to key
        }
        // 2 + 3. Store and switch, in one transaction.
        val now = clock()
        val replaced = ArrayList<OrgCfKey>()
        val result = io {
            cf.db.immediate { conn ->
                for ((role, cfId) in wanted) {
                    val old = current[role]
                    val fresh = created[role]
                    when {
                        fresh != null -> {
                            val (account, key) = fresh
                            cf.putKey(conn, orgId, account.cfId, role, key.uid, kek.sealBytes(key.secret.toByteArray(Charsets.UTF_8), MasterSeal.cfTurnKey(orgId, account.cfId)), now)
                            if (old != null) replaced += old
                        }
                        cfId == null && old != null -> {
                            cf.deleteKey(conn, orgId, role)
                            replaced += old
                        }
                    }
                }
                audit.record(
                    conn, actor, "org.cloudflare.assign", "org:$orgId",
                    "primary=${primaryCfId?.let { "cf:$it" } ?: "none"} backup=${backupCfId?.let { "cf:$it" } ?: "none"}",
                )
                cf.keys(conn, orgId)
            }
        }
        // 4. Delete the replaced keys; a failure is left to the daily reconcile.
        for (old in replaced) {
            val account = io { cf.account(old.cfId) } ?: continue
            deleteQuietly(account, old.turnKeyUid)
        }
        return CfOutcome.Ok(result)
    }

    /**
     * What [orgId]'s hub uses for TURN (the `accounts` of `PooledTurnProvider`): its primary and backup keys in active accounts,
     * opened from the KEK for this call only. Read on every cache miss, so a console change applies without a restart.
     */
    fun turnAccounts(orgId: Long): suspend () -> List<TurnAccount> = {
        io {
            val active = cf.accounts().filter { it.active }.map { it.cfId }.toSet()
            cf.keys(orgId).filter { it.cfId in active }.map { key ->
                val secret = String(kek.openBytes(key.turnKeySealed, MasterSeal.cfTurnKey(orgId, key.cfId)), Charsets.UTF_8)
                TurnAccount(if (key.role == CfRole.PRIMARY) TurnRole.PRIMARY else TurnRole.BACKUP, key.turnKeyUid, secret)
            }
        }
    }

    // ----------------------------------------------------------------------------------------------------------- reconcile

    /**
     * Daily (§4.5): in every active account, deletes `flash-org-*` and `flash-verify-*` keys that no row references and that are
     * older than [ORPHAN_AGE_MS] (so an assignment still between "create" and "store" is never touched). Keys with other names
     * are the operator's and are never deleted. Returns how many were deleted.
     */
    suspend fun reconcile(): Int {
        var deleted = 0
        val now = clock()
        for (account in io { cf.accounts() }.filter { it.active }) {
            val token = runCatching { token(account) }.getOrNull() ?: continue
            val listed = api.listTurnKeys(account.accountId, token)
            val keys = if (listed.ok) CloudflareJson.parseKeyList(listed.body) else null
            if (keys == null) {
                log.warn("cf.reconcile account={} status={}", account.cfId, listed.code)
                continue
            }
            val referenced = io { cf.db.withConnection { cf.keysInAccount(it, account.cfId) } }.map { it.turnKeyUid }.toSet()
            var here = 0
            for (key in keys) {
                val ours = key.name.startsWith(ORG_KEY_PREFIX) || key.name.startsWith(VERIFY_PREFIX)
                val createdAt = key.createdAtMs // a local: no smart cast on another module's property
                val old = createdAt != null && now - createdAt >= ORPHAN_AGE_MS
                if (!ours || !old || key.uid in referenced) continue
                if (api.deleteTurnKey(account.accountId, token, key.uid).ok) here++
            }
            if (here > 0) {
                deleted += here
                io { audit.record(SYSTEM_ACTOR, "cf.key.orphans_deleted", "cf:${account.cfId}", "count=$here") }
                log.info("cf.reconcile account={} deleted={}", account.cfId, here)
            }
        }
        return deleted
    }

    // ------------------------------------------------------------------------------------------------------------- helpers

    /** [account]'s API token, opened for one use. */
    internal fun token(account: CfAccount): String = String(kek.openBytes(account.apiTokenSealed, MasterSeal.cfToken(account.cfId)), Charsets.UTF_8)

    private suspend fun deleteQuietly(account: CfAccount, uid: String) {
        val token = runCatching { token(account) }.getOrNull() ?: return
        val answer = api.deleteTurnKey(account.accountId, token, uid)
        if (!answer.ok) log.warn("cf.key.delete result=failed status={} account={} key={}", answer.code, account.cfId, uid.take(6))
    }

    private fun hex(bytes: Int): String = ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        const val ORG_KEY_PREFIX: String = "flash-org-"
        const val VERIFY_PREFIX: String = "flash-verify-"
        const val ORPHAN_AGE_MS: Long = 60L * 60L * 1000L
        const val MAX_INCLUDED_GB: Long = 1_000_000L
        const val SYSTEM_ACTOR: String = "system"

        /** 1..64 characters after trimming, no control characters; null otherwise. */
        fun cleanLabel(text: String): String? = text.trim().takeIf { it.length in 1..64 && it.none { c -> c.isISOControl() } }
    }
}
