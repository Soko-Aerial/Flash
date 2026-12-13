package com.transfer.flash.server.tenant

import com.transfer.flash.server.HubServices
import com.transfer.flash.server.calls.CloudflareApi
import com.transfer.flash.server.calls.PooledTurnProvider
import com.transfer.flash.server.calls.TurnCredentialProvider
import com.transfer.flash.server.calls.TurnProviders
import com.transfer.flash.server.config.ConsoleProfile
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.auth.DelegationIssuer
import com.transfer.flash.server.master.TenantRuntime
import com.transfer.flash.server.master.TenantRuntimeFactory
import com.transfer.flash.server.master.TenantSpec
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.tenancy.TenantAdminPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/**
 * Runs an organisation as a `HubServices` hub inside the master's JVM (MASTER-MULTITENANT-PLAN §7.6). [base] carries what
 * every tenant shares, read once from the master's environment (STUN/TURN, call policy, App Link fingerprints); the rest
 * comes from [TenantSpec].
 */
class HubTenantRuntimeFactory(
    private val base: ServerConfig = ServerConfig(),
    /** The one Cloudflare client of the master's JVM, shared by every organisation's TURN provider (§4.1 step 3 of the plan). */
    private val cloudflareApi: CloudflareApi = CloudflareApi(),
) : TenantRuntimeFactory {

    override fun start(spec: TenantSpec): TenantRuntime {
        val config = configFor(spec)
        val database = ServerDatabase(
            jdbcUrl = spec.jdbcUrl,
            user = spec.dbUser,
            password = spec.dbPassword,
            maxPoolSize = spec.poolSize,
            minimumIdle = 0,
            poolName = "FlashTenant${spec.orgId}",
        )
        val hub = try {
            HubServices.build(config, database = database, masterHooks = spec.hooks, turnProvider = turnProviderFor(spec))
        } catch (e: Exception) {
            database.close()
            throw e
        }
        try {
            hub.start(wait = false)
        } catch (e: Exception) {
            runCatching { hub.stop() }
            database.close()
            throw e
        }
        return HubTenantRuntime(spec.orgId, hub)
    }

    /**
     * INTERNET-CALLS-CLOUDFLARE-PLAN §4.5: the organisation's keys from the master's pool, failing over to its backup; without a
     * primary, the master's coturn settings as before Stream C. Null (no pool) lets the hub build TURN from [configFor].
     */
    fun turnProviderFor(spec: TenantSpec): TurnCredentialProvider? =
        spec.turnAccounts?.let { accounts -> PooledTurnProvider(spec.slug, accounts, cloudflareApi, TurnProviders.masterFallback(base)) }

    /** The tenant's configuration: everything here is fixed by the master, nothing comes from the tenant's environment. */
    fun configFor(spec: TenantSpec): ServerConfig = ServerConfig(
        port = spec.publicPort,
        adminPort = spec.adminPort,
        host = LOOPBACK,
        adminHost = LOOPBACK,
        dataDir = spec.dataDir.toString(),
        tlsMode = ServerConfig.TLS_NONE,
        allowInsecure = true,
        requireHttpsInvites = true,
        printSetupTokenToConsole = false,
        externalUrl = spec.externalUrl,
        publicBasePath = spec.publicBasePath,
        consoleBasePath = spec.consoleBasePath,
        hubName = spec.displayName,
        rootFingerprint = spec.rootFingerprint,
        requireRootPin = true,
        trustedProxies = LOOPBACK_PROXIES,
        deviceQuota = DelegationIssuer.MAX_DEVICES,
        masterOrgId = spec.orgId,
        consoleProfile = ConsoleProfile.SIMPLE,
        nettyThreads = ServerConfig.NettyThreads(connectionGroup = 1, workerGroup = 2, callGroup = 4),
        stunUrls = base.stunUrls,
        turnUrls = base.turnUrls,
        turnSharedSecret = base.turnSharedSecret,
        // `cloudflare` names files of a standalone hub; on a master the pool decides (turnProviderFor), so it is dropped here.
        turnProvider = base.turnProvider?.takeIf { it != ServerConfig.TURN_CLOUDFLARE },
        callIceTtlSeconds = base.callIceTtlSeconds,
        callMediaPolicy = base.callMediaPolicy,
        inviteSigningFingerprints = base.inviteSigningFingerprints,
        dbPoolSize = spec.poolSize,
    )

    private class HubTenantRuntime(override val orgId: Long, private val hub: HubServices) : TenantRuntime {
        override val admins: TenantAdminPort get() = hub.tenantAdmins

        override suspend fun probe(): Boolean = runInterruptible(Dispatchers.IO) { runCatching { hub.database.probe().ok }.getOrDefault(false) }

        @Volatile
        private var stopped = false

        override fun stop() {
            if (stopped) return
            stopped = true
            try {
                hub.stop()
            } finally {
                hub.database.close()
            }
        }
    }

    companion object {
        private const val LOOPBACK = "127.0.0.1"

        /** The front door is the only client of a tenant; every request reaches it from loopback (§7.6, M0). */
        val LOOPBACK_PROXIES: List<String> = listOf("127.0.0.1/32", "::1/128")
    }
}
