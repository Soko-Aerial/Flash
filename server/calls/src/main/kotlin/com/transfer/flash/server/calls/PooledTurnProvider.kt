package com.transfer.flash.server.calls

import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/** An organisation's account in a master's pool (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5). */
public enum class TurnRole { PRIMARY, BACKUP }

/**
 * One TURN key the master made for an organisation in one Cloudflare account: [keyUid] is Cloudflare's uid of the key (also the
 * `keyId` of `generate-ice-servers`), [keyToken] its secret, opened from `master_org_cloudflare.turn_key_sealed` for this request
 * only. [toString] never shows the token.
 */
public class TurnAccount(public val role: TurnRole, public val keyUid: String, public val keyToken: String) {
    override fun toString(): String = "TurnAccount($role, key=${keyUid.take(6)}…)"
}

/**
 * The TURN provider of one organisation on a master (§4.5 "Credential issuing in master mode"):
 * - [accounts] reads the organisation's primary and backup keys from the master on every cache miss, so a change in the
 *   console takes effect at the next miss without a hub restart;
 * - the cache key is `<key uid>:<device id>` in a cache that belongs to this organisation, so a credential of a replaced (and
 *   deleted) key is never handed out again;
 * - a primary failure (timeout, 5xx, 401/403 or an unreadable answer: every null) makes the same request use the backup and
 *   logs `cf.api op=turn failover=backup org=<slug>`; the first request after [retryPrimaryAfterMs] tries the primary again;
 * - with **no primary assigned** the [fallback] is used: the master's coturn settings when it has them (the behaviour before
 *   C1, kept on purpose), otherwise null and [CallIceService]'s STUN-only / unavailable answer;
 * - with both accounts failing it returns null (the §4.1 fallback), never the coturn [fallback]: an operator who assigned
 *   Cloudflare sees the failure instead of a silent switch.
 */
public class PooledTurnProvider(
    private val orgSlug: String,
    private val accounts: suspend () -> List<TurnAccount>,
    private val api: CloudflareApi,
    private val fallback: TurnCredentialProvider? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val cache: TurnIssueCache = TurnIssueCache(clockMs = clockMs),
    private val retryPrimaryAfterMs: Long = RETRY_PRIMARY_AFTER_MS,
) : TurnCredentialProvider {
    /** Key uid → until when that primary is skipped. */
    private val primaryDownUntil = ConcurrentHashMap<String, Long>()

    override suspend fun iceServersFor(deviceId: String, ttlSeconds: Long): TurnIssue? {
        val list = try {
            accounts()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("cf.api op=turn accounts=failed org={} error={}", orgSlug, e.javaClass.simpleName)
            return null
        }
        val primary = list.firstOrNull { it.role == TurnRole.PRIMARY } ?: return fallback?.iceServersFor(deviceId, ttlSeconds)
        val backup = list.firstOrNull { it.role == TurnRole.BACKUP && it.keyUid != primary.keyUid }
        val now = clockMs()
        val skipUntil = primaryDownUntil[primary.keyUid]
        if (skipUntil == null || now >= skipUntil) {
            val issue = issue(primary, deviceId, ttlSeconds)
            if (issue != null) {
                primaryDownUntil.remove(primary.keyUid)
                return issue
            }
            primaryDownUntil[primary.keyUid] = now + retryPrimaryAfterMs
            if (backup != null) log.warn("cf.api op=turn failover=backup org={}", orgSlug)
        }
        return backup?.let { issue(it, deviceId, ttlSeconds) }
    }

    private suspend fun issue(account: TurnAccount, deviceId: String, ttlSeconds: Long): TurnIssue? =
        cache.getOrFetch("${account.keyUid}:$deviceId") {
            CloudflareTurnProvider(account.keyUid, account.keyToken, api, clockMs).iceServersFor(deviceId, ttlSeconds)
        }

    override fun toString(): String = "PooledTurnProvider(org=$orgSlug)"

    public companion object {
        /** §4.5 "Return to primary: the next request after 5 minutes tries the primary again." */
        public const val RETRY_PRIMARY_AFTER_MS: Long = 5L * 60L * 1000L
        private val log = LoggerFactory.getLogger(PooledTurnProvider::class.java)
    }
}
