package com.transfer.flash.server.master

import com.transfer.flash.server.storage.queryOne
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path

/**
 * The master console's Monitoring page (MASTER-MULTITENANT-PLAN §7.9): how the master process and its database are doing,
 * and, per organisation, whether its hub runs and answers plus its counts ([com.transfer.flash.server.tenancy.TenantStats]).
 * Read when the page asks, never stored. Each organisation is asked in process with a time limit, so one hub that hangs
 * shows as "not answering" instead of holding up the page.
 */
class MasterMonitor(
    private val store: MasterStore,
    private val runtimes: TenantRuntimeManager,
    private val delegations: OrgDelegations,
    private val mail: MasterMail,
    private val dataDir: Path,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun snapshot(): MasterMonitorDto {
        val orgs = withContext(Dispatchers.IO) { store.orgs() }
        val masterDb = withContext(Dispatchers.IO) { runCatching { store.db.withConnection { c -> c.queryOne("SELECT current_database()") { it.getString(1) } } }.getOrNull() }
        val sizes = withContext(Dispatchers.IO) { databaseSizes(listOfNotNull(masterDb) + orgs.map { it.dbName }) }
        val gate = Semaphore(PARALLEL_PROBES)
        val rows = coroutineScope { orgs.map { org -> async { gate.withPermit { orgRow(org, sizes[org.dbName]) } } }.awaitAll() }
        val recent = runCatching { mail.recent() }.getOrDefault(emptyList())
        return MasterMonitorDto(
            generatedAtMs = clock(),
            host = host(),
            database = withContext(Dispatchers.IO) { database(masterDb?.let { sizes[it] }) },
            mail = MasterMonitorMailDto(
                configured = mail.configured,
                queued = recent.count { it.status == "queued" },
                failed = recent.count { it.status == "failed" },
                sent = recent.count { it.status == "sent" },
            ),
            orgs = rows,
        )
    }

    private suspend fun orgRow(org: OrgRecord, dbBytes: Long?): MasterMonitorOrgDto {
        val state = runtimes.state(org.orgId)
        val runtime = runtimes.running(org.orgId)
        val started = System.nanoTime()
        val answers = runtime?.let { r -> withTimeoutOrNull(PROBE_TIMEOUT_MS) { runCatching { r.probe() }.getOrDefault(false) } ?: false }
        val probeMs = runtime?.let { (System.nanoTime() - started) / 1_000_000 }
        val stats = runtime?.let { r -> withTimeoutOrNull(PROBE_TIMEOUT_MS) { runCatching { r.admins.stats() }.getOrNull() } }
        val delegation = withContext(Dispatchers.IO) { runCatching { delegations.current(org) }.getOrNull() }
        return MasterMonitorOrgDto(
            orgId = org.orgId,
            slug = org.slug,
            displayName = org.displayName,
            status = org.status.db,
            runtime = when (state) {
                TenantState.Running -> "running"
                TenantState.Stopped -> "stopped"
                is TenantState.Degraded -> "degraded"
            },
            runtimeError = (state as? TenantState.Degraded)?.error,
            answers = answers == true,
            probeMs = probeMs,
            maxDevices = org.maxDevices,
            activeDevices = stats?.activeDevices,
            revokedDevices = stats?.revokedDevices,
            onlineDevices = stats?.onlineDevices,
            waitingToJoin = stats?.waitingToJoin,
            pendingInvites = stats?.pendingInvites,
            departments = stats?.departments,
            groups = stats?.groups,
            queuedMessages = stats?.queuedMessages,
            queuedBytes = stats?.queuedBytes,
            consoleAdmins = stats?.consoleAdmins,
            delegationValidToMs = delegation?.validTo,
            databaseBytes = dbBytes,
            listed = org.listingAllowedByMaster && org.listedByOrg,
        )
    }

    private fun host(): MasterMonitorHostDto {
        val rt = Runtime.getRuntime()
        val os = ManagementFactory.getOperatingSystemMXBean()
        val sun = os as? com.sun.management.OperatingSystemMXBean
        val usable = runCatching { Files.getFileStore(dataDir) }.getOrNull()
        return MasterMonitorHostDto(
            uptimeMs = ManagementFactory.getRuntimeMXBean().uptime,
            heapUsedBytes = rt.totalMemory() - rt.freeMemory(),
            heapMaxBytes = rt.maxMemory(),
            threads = ManagementFactory.getThreadMXBean().threadCount,
            processors = rt.availableProcessors(),
            loadAverage = os.systemLoadAverage.takeIf { it >= 0 },
            processCpu = sun?.processCpuLoad?.takeIf { it >= 0 },
            diskFreeBytes = usable?.let { runCatching { it.usableSpace }.getOrNull() },
            diskTotalBytes = usable?.let { runCatching { it.totalSpace }.getOrNull() },
            version = com.transfer.flash.server.config.ServerVersion.value,
        )
    }

    private fun database(masterBytes: Long?): MasterMonitorDatabaseDto = store.db.withConnection { conn ->
        MasterMonitorDatabaseDto(
            connections = runCatching { conn.queryOne("SELECT count(*) FROM pg_stat_activity") { it.getInt(1) } }.getOrNull(),
            maxConnections = runCatching { conn.queryOne("SHOW max_connections") { it.getString(1).toInt() } }.getOrNull(),
            masterBytes = masterBytes,
        )
    }

    /** Each database's size; a database this role may not size is left out (the page shows a dash). */
    private fun databaseSizes(names: List<String>): Map<String, Long> = store.db.withConnection { conn ->
        names.mapNotNull { name ->
            runCatching { conn.queryOne("SELECT pg_database_size(?)", name) { it.getLong(1) } }.getOrNull()?.let { name to it }
        }.toMap()
    }

    private companion object {
        const val PARALLEL_PROBES = 8
        const val PROBE_TIMEOUT_MS = 3_000L
    }
}
