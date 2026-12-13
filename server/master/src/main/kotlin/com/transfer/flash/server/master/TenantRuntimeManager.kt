package com.transfer.flash.server.master

import com.transfer.flash.server.calls.TurnAccount
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.tenancy.MasterHooks
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

/**
 * Everything a hub under the master needs to start (MASTER-MULTITENANT-PLAN §7.6). The runtime turns it into a
 * `ServerConfig`: loopback listeners on the two ports, no TLS (the front door terminates it), the hub's prefix and the
 * pinned root. [toString] never shows the password.
 */
class TenantSpec(
    val orgId: Long,
    val slug: String,
    val displayName: String,
    val dataDir: Path,
    val publicPort: Int,
    val adminPort: Int,
    val rootFingerprint: String,
    val jdbcUrl: String,
    val dbUser: String,
    val dbPassword: String,
    val poolSize: Int,
    /** `<master public URL>/o/<slug>`: the address the hub gives its devices. */
    val externalUrl: String,
    val hooks: MasterHooks,
    /**
     * The organisation's Cloudflare TURN keys from the master's pool (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5), read on every
     * credential cache miss; null when the master has no pool. The runtime builds the hub's `PooledTurnProvider` from it.
     */
    val turnAccounts: (suspend () -> List<TurnAccount>)? = null,
) {
    val publicBasePath: String get() = "/o/$slug"
    val consoleBasePath: String get() = "/o/$slug/console"

    override fun toString(): String = "TenantSpec(org=$orgId, slug=$slug, ports=$publicPort/$adminPort, db=$jdbcUrl)"
}

/** Builds and starts one hub. The runtime implements it over `HubServices` (§15 M3 decision 1). */
fun interface TenantRuntimeFactory {
    /** Starts the hub and returns once it listens. Throws with the reason when it cannot. Blocking. */
    fun start(spec: TenantSpec): TenantRuntime
}

/** What the master knows about an organisation's hub. Degraded lives in memory only (§7.6). */
sealed interface TenantState {
    data object Running : TenantState
    data object Stopped : TenantState
    data class Degraded(val error: String) : TenantState
}

/**
 * Runs the organisations' hubs (MASTER-MULTITENANT-PLAN §7.6). A hub that fails to start is `Degraded` with its reason;
 * the others are not affected, and the front door answers 503 for that one only. At master start every active
 * organisation is started, at most four at a time.
 *
 * @param hooksFor the [MasterHooks] each hub gets.
 */
class TenantRuntimeManager(
    private val store: MasterStore,
    private val kek: SecretBox,
    private val databases: TenantDatabases,
    private val factory: TenantRuntimeFactory,
    private val publicUrl: String,
    private val poolSize: Int,
    private val hooksFor: (Long) -> MasterHooks,
    /** Each organisation's Cloudflare TURN keys (§4.5 of the internet-calls plan); `{ null }` without a pool. */
    private val turnAccountsFor: (Long) -> (suspend () -> List<TurnAccount>)?,
) : TenantRuntimes {
    /**
     * Without a Cloudflare pool: the constructor before Stream C, kept so callers that pass [hooksFor] last (positionally or as a
     * trailing lambda) still mean [hooksFor]. The primary constructor deliberately has no default for `turnAccountsFor`.
     */
    constructor(
        store: MasterStore,
        kek: SecretBox,
        databases: TenantDatabases,
        factory: TenantRuntimeFactory,
        publicUrl: String,
        poolSize: Int,
        hooksFor: (Long) -> MasterHooks,
    ) : this(store, kek, databases, factory, publicUrl, poolSize, hooksFor, { null })

    private val log = LoggerFactory.getLogger(TenantRuntimeManager::class.java)
    private val runtimes = ConcurrentHashMap<Long, TenantRuntime>()
    private val failures = ConcurrentHashMap<Long, String>()
    private val locks = ConcurrentHashMap<Long, Mutex>()

    override fun running(orgId: Long): TenantRuntime? = runtimes[orgId]

    fun state(orgId: Long): TenantState = when {
        runtimes.containsKey(orgId) -> TenantState.Running
        else -> failures[orgId]?.let { TenantState.Degraded(it) } ?: TenantState.Stopped
    }

    /** True when an active organisation's hub is not running (`/health` says `degraded`, without names). */
    fun anyDegraded(): Boolean = failures.isNotEmpty()

    override suspend fun start(org: OrgRecord): TenantRuntime = lock(org.orgId).withLock {
        runtimes[org.orgId]?.let { return@withLock it }
        try {
            val runtime = withContext(Dispatchers.IO) { factory.start(spec(org)) }
            runtimes[org.orgId] = runtime
            failures.remove(org.orgId)
            log.info("master.tenant.start org={} result=running", org.orgId)
            runtime
        } catch (e: Exception) {
            val reason = (e.message ?: e.javaClass.simpleName).replace(Regex("\\s+"), " ").take(200)
            failures[org.orgId] = reason
            log.warn("master.tenant.start org={} result=failed error={}", org.orgId, reason)
            throw IllegalStateException(reason, e)
        }
    }

    override suspend fun stop(orgId: Long) {
        lock(orgId).withLock {
            failures.remove(orgId)
            val runtime = runtimes.remove(orgId) ?: return@withLock
            withContext(Dispatchers.IO) { runtime.stop() }
            log.info("master.tenant.stop org={}", orgId)
        }
    }

    /** Stops and starts [org]'s hub (the console's Restart). Throws when it does not come back. */
    suspend fun restart(org: OrgRecord): TenantRuntime {
        stop(org.orgId)
        return start(org)
    }

    /** Starts every active organisation, four at a time. A failure is recorded and does not stop the others. */
    suspend fun startAll() = coroutineScope {
        val permits = Semaphore(MAX_PARALLEL_STARTS)
        store.orgs().filter { it.status == OrgStatus.ACTIVE }.map { org ->
            async { permits.withPermit { runCatching { start(org) } } }
        }.awaitAll()
        Unit
    }

    /** Stops every hub (master shutdown). */
    suspend fun stopAll() {
        runtimes.keys.toList().forEach { stop(it) }
    }

    private fun spec(org: OrgRecord): TenantSpec {
        val secrets = store.secrets(org.orgId) ?: error("organisation ${org.orgId} has no secrets")
        val fingerprint = org.rootFingerprint ?: error("organisation ${org.orgId} has no root key")
        return TenantSpec(
            orgId = org.orgId,
            slug = org.slug,
            displayName = org.displayName,
            dataDir = Path.of(org.dataDir),
            publicPort = org.publicPort,
            adminPort = org.adminPort,
            rootFingerprint = fingerprint,
            jdbcUrl = databases.url(org.dbName),
            dbUser = org.dbRole,
            dbPassword = String(kek.openBytes(secrets.dbPasswordSealed, MasterSeal.dbPassword(org.orgId)), Charsets.US_ASCII),
            poolSize = poolSize,
            externalUrl = "${publicUrl.trimEnd('/')}/o/${org.slug}",
            hooks = hooksFor(org.orgId),
            turnAccounts = turnAccountsFor(org.orgId),
        )
    }

    private fun lock(orgId: Long): Mutex = locks.computeIfAbsent(orgId) { Mutex() }

    companion object {
        const val MAX_PARALLEL_STARTS: Int = 4
    }
}
