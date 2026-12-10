@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.server.e2e

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.HubContract
import java.lang.management.ManagementFactory
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The M8 load harness (MASTER-MULTITENANT-PLAN §12.4, M8 explain-back decision 3). It is not part of `:server:test`: the
 * build excludes `*LoadTest` unless `-PincludeLoad` is given, and then runs the test JVM with the test server's heap
 * (`-PloadXmx`, default 768m). Run it with
 * `tools\flash-gradle.cmd :server:test -PincludeLoad --tests '*MasterLoadTest*'` (plus `-x` for the module suites).
 *
 * One real master on the test PostgreSQL, N organisations (`-PloadTenants`, default 50) created as the operator creates them,
 * each first administrator signed in through its own console, then:
 * - memory, threads and PostgreSQL connections before and after the organisations start;
 * - `GET /o/<slug>/api/v1/hub` across the organisations at 20 requests a second for 30 seconds from 200 client addresses
 *   (p50, p95, max);
 * - D devices (`-PloadDevices`, default 200) enrolled with invites and connected to their organisation's relay through the
 *   front door, 16 at a time, with the time until the last one is connected.
 *
 * The master trusts the loopback proxy and every simulated client sends its own `X-Forwarded-For`, as devices behind the
 * tunnel do: from one address the hub's per-address limits answer 429 long before any load (found on the first run).
 *
 * The numbers are measurements for an EXP entry, not pass marks. It fails only when a request or a device does not succeed.
 * The devices run in the same JVM, so every number taken after they start includes their clients; those are labelled.
 */
class MasterLoadTest {
    private val tenants = Integer.getInteger("flash.load.tenants", 50)
    private val deviceCount = Integer.getInteger("flash.load.devices", 200)
    // The tunnel in front of a real master is a trusted proxy and every device has its own address; so here.
    private val e2e = MasterE2e(trustedProxies = listOf("127.0.0.1/32"))
    private val lines = ArrayList<String>()

    @AfterTest
    fun cleanUp() = e2e.close()

    private fun report(line: String) {
        lines += line
        println("MASTER-LOAD $line")
    }

    private fun mib(bytes: Long): Long = bytes / (1024 * 1024)

    /** Heap and non-heap after a GC, and the resident size where the OS shows it (Linux `/proc`); never guessed. */
    private fun memory(label: String) {
        System.gc()
        val bean = ManagementFactory.getMemoryMXBean()
        val heap = bean.heapMemoryUsage
        val nonHeap = bean.nonHeapMemoryUsage
        val rss = runCatching {
            Files.readAllLines(Path.of("/proc/self/status")).firstOrNull { it.startsWith("VmRSS:") }?.substringAfter(':')?.trim()
        }.getOrNull() ?: "not available on this OS"
        report("$label memory heapUsedMiB=${mib(heap.used)} heapCommittedMiB=${mib(heap.committed)} heapMaxMiB=${mib(heap.max)} nonHeapCommittedMiB=${mib(nonHeap.committed)} rss=$rss")
    }

    private fun threads(label: String): Int =
        ManagementFactory.getThreadMXBean().threadCount.also { report("$label threads=$it") }

    /** Connections the master and its organisations hold on the test PostgreSQL. */
    private fun connections(label: String) {
        val names = listOf(currentDatabase()) + e2e.master.store.orgs().map { it.dbName }
        val count = e2e.db.withConnection { conn ->
            conn.prepareStatement("SELECT count(*) FROM pg_stat_activity WHERE datname = ANY (?)").use { st ->
                st.setArray(1, conn.createArrayOf("text", names.toTypedArray()))
                st.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
            }
        }
        report("$label postgresConnections=$count databases=${names.size}")
    }

    private fun currentDatabase(): String =
        e2e.db.withConnection { conn -> conn.createStatement().use { st -> st.executeQuery("SELECT current_database()").use { rs -> rs.next(); rs.getString(1) } } }

    /** A distinct client address per simulated client [n] in a /16 per [group]. */
    private fun address(group: Int, n: Int): String = "10.$group.${n / 250}.${n % 250 + 1}"

    private fun percentile(sortedMs: List<Double>, p: Double): Double =
        sortedMs[((sortedMs.size - 1) * p).toInt()]

    @Test
    fun manyOrganisationsOnOneMaster() = runBlocking<Unit> {
        report("run at=${Instant.now()} tenants=$tenants devices=$deviceCount java=${System.getProperty("java.version")} os=${System.getProperty("os.name")} cpus=${Runtime.getRuntime().availableProcessors()}")
        memory("before")
        val threadsBefore = threads("before")

        e2e.master.start(wait = false)
        val created = System.nanoTime()
        val admins = (1..tenants).map { i ->
            val (org, link) = e2e.create("load-$i", maxDevices = deviceCount.toLong())
            e2e.OrgAdmin(org, link)
        }
        report("organisations created seconds=${"%.1f".format((System.nanoTime() - created) / 1e9)}")
        memory("organisations")
        val threadsAfter = threads("organisations")
        report("threads perOrganisation=${"%.1f".format((threadsAfter - threadsBefore).toDouble() / tenants)}")
        connections("organisations")

        // 20 requests a second for 30 seconds, round-robin over the organisations, each sent on its schedule.
        val pending = ArrayList<CompletableFuture<Pair<Int, Double>>>()
        val start = System.nanoTime()
        repeat(RATE_PER_SECOND * SECONDS) { i ->
            val due = start + i * (1_000_000_000L / RATE_PER_SECOND)
            val wait = (due - System.nanoTime()) / 1_000_000
            if (wait > 0) delay(wait)
            val slug = admins[i % admins.size].org.slug
            val sent = System.nanoTime()
            val request = HttpRequest.newBuilder(URI.create("${e2e.front}/o/$slug${HubContract.PATH_HUB_INFO}"))
                .header("X-Forwarded-For", address(1, i % POLLING_CLIENTS))
                .build()
            pending += e2e.http.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .thenApply { it.statusCode() to (System.nanoTime() - sent) / 1e6 }
        }
        val results = pending.map { it.await() }
        val sorted = results.map { it.second }.sorted()
        report(
            "hubInfo requests=${results.size} rate=$RATE_PER_SECOND/s p50Ms=${"%.1f".format(percentile(sorted, 0.50))} " +
                "p95Ms=${"%.1f".format(percentile(sorted, 0.95))} maxMs=${"%.1f".format(sorted.last())}",
        )
        assertEquals(List(results.size) { 200 }, results.map { it.first }, "every organisation answered")

        // Devices: an invite per organisation for its share, every device enrolled and connected through the front door.
        val perOrg = (deviceCount + tenants - 1) / tenants
        val invites = admins.map { it.invite(maxUses = perOrg) }
        val connectStart = System.nanoTime()
        val connecting = Semaphore(CONNECTING_AT_ONCE)
        val devices = (0 until deviceCount).map { i ->
            async(Dispatchers.IO) {
                connecting.withPermit { e2e.enrol("load-device-$i", invites[i % tenants], forwardedFor = address(2, i)) }
            }
        }.awaitAll()
        report(
            "devices enrolledAndConnected=${devices.size} atOnce=$CONNECTING_AT_ONCE " +
                "seconds=${"%.1f".format((System.nanoTime() - connectStart) / 1e9)}",
        )
        assertTrue(devices.all { it.client.relay.state.value == com.transfer.flash.core.enterprise.relay.RelaySessionState.CONNECTED })
        memory("devices (includes the device clients in this JVM)")
        threads("devices (includes the device clients in this JVM)")
        connections("devices")

        val out = Path.of("build", "load")
        Files.createDirectories(out)
        Files.write(out.resolve("master-load-${System.currentTimeMillis()}.txt"), lines)
    }

    private companion object {
        const val RATE_PER_SECOND = 20
        const val SECONDS = 30

        /**
         * The hub-info route allows each address a burst of 30, then 1 a second (`HubRateLimits.auth`); 200 clients at 20
         * requests a second ask once every 10 s each, as devices checking their hub do.
         */
        const val POLLING_CLIENTS = 200

        /**
         * Devices enrolling and connecting at the same time. Every simulated device shares this JVM's IO threads (64), and
         * Ktor's client blocks one of them for each WebSocket nonce until its nonce producer, also on IO, hands one over:
         * 200 at once filled all 64 and nothing moved again (the first 50-organisation run, 2026-12-10). Real devices are
         * separate processes, so this bounds the harness, not the master.
         */
        const val CONNECTING_AT_ONCE = 16
    }
}
