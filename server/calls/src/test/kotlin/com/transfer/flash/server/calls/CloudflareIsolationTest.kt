package com.transfer.flash.server.calls

import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * CFTURN-05, the server half (INTERNET-CALLS-CLOUDFLARE-PLAN §2: "offline and LAN calls never touch Cloudflare, proven by a
 * test"). The client half is `LanCallNeverTouchesTurnTest` in `:core:calling`: a LAN call never asks for an ICE configuration
 * and gathers with no ICE servers. This test proves that the only way into a TURN provider is that request:
 * - in every `src/main` of the server, a provider is asked (`.iceServersFor(`) only by [CallIceService] and the provider
 *   wrappers, Cloudflare's credential endpoint (`.generateIceServers(`) only by [CloudflareTurnProvider], and
 *   [CallIceService.configFor] only by the `GET /api/v1/calls/ice-config` route;
 * - asking whether off-LAN calling is supported (enrolment, `/auth`) never calls the provider.
 * A new call site makes this test fail on purpose: check that it cannot run for a LAN or offline call, then add it here.
 *
 * Written without a build, not compiled or run.
 */
class CloudflareIsolationTest {
    private val serverDir = File("..") // the module directory is server/calls

    private fun callSites(pattern: Regex): Set<String> =
        serverDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.invariantSeparatorsPath.contains("/src/main/") }
            .filter { f -> f.readLines().any { line -> pattern.containsMatchIn(line) && !line.trimStart().startsWith("*") && !line.trimStart().startsWith("//") } }
            .map { it.name }
            .toSet()

    @Test
    fun theOnlyWayToATurnProviderIsTheIceConfigRoute() {
        assertTrue(File(serverDir, "calls/src/main").isDirectory, "run from server/calls: ${serverDir.absolutePath}")
        assertEquals(
            setOf("CallConfigRoutes.kt", "PooledTurnProvider.kt", "TurnIssueCache.kt"),
            callSites(Regex("""\.iceServersFor\(""")),
        )
        assertEquals(setOf("CloudflareTurnProvider.kt"), callSites(Regex("""\.generateIceServers\(""")))
        assertEquals(setOf("CallConfigRoutes.kt"), callSites(Regex("""iceService\.configFor\(|CallIceService\(.*\)\.configFor\(""")))
        val route = File(serverDir, "calls/src/main/kotlin/com/transfer/flash/server/calls/CallConfigRoutes.kt").readText()
        assertTrue(route.substringAfter("get(HubContract.PATH_CALL_ICE)").contains("iceService.configFor(principal.deviceId)"))
    }

    @Test
    fun askingWhetherCallsAreSupportedNeverAsksTheProvider() = runBlocking {
        val calls = AtomicInteger()
        val provider = object : TurnCredentialProvider {
            override suspend fun iceServersFor(deviceId: String, ttlSeconds: Long): TurnIssue? {
                calls.incrementAndGet()
                return null
            }
        }
        val service = CallIceService(stunUrls = listOf("stun:stun.cloudflare.com:3478"), provider = provider)
        repeat(100) { assertTrue(service.isSupported) }
        assertEquals(0, calls.get())
        service.configFor("alice")
        assertEquals(1, calls.get())
    }
}
