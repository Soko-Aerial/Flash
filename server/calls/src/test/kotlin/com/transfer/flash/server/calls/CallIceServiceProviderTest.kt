@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.rest.HubIceServerDto
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * INTERNET-CALLS-CLOUDFLARE-PLAN §4.1 steps 5–6 and §4.3: fallback when the provider is down, the remaining TTL of a cached issue,
 * `RELAY_ONLY` URL filtering, and empty-string credentials on STUN entries.
 *
 * Written without a build, not compiled or run.
 */
class CallIceServiceProviderTest {
    private val clock = AtomicLong(1_700_000_000_000L)
    private val stun = listOf("stun:stun.cloudflare.com:3478")

    private class Fixed(var issue: TurnIssue?) : TurnCredentialProvider {
        val calls = AtomicInteger()
        override suspend fun iceServersFor(deviceId: String, ttlSeconds: Long): TurnIssue? {
            calls.incrementAndGet()
            return issue
        }
    }

    private fun cloudflareLike(expiresAtMs: Long) = TurnIssue(
        listOf(
            HubIceServerDto(urls = listOf("stun:stun.cloudflare.com:3478", "stun:stun.cloudflare.com:53")),
            HubIceServerDto(
                urls = listOf("turn:turn.cloudflare.com:3478?transport=udp", "turns:turn.cloudflare.com:443?transport=tcp", "stun:odd.example:1"),
                username = "u",
                credential = "c",
            ),
        ),
        expiresAtMs,
    )

    @Test
    fun aProviderDownWithStunGivesStunOnlyAndLogsTheFallback() = runBlocking {
        val service = CallIceService(stunUrls = stun, provider = Fixed(null), clockMs = { clock.get() })
        capturingLogs { logs ->
            val cfg = service.configFor("alice")
            assertTrue(cfg.offLanCallingSupported)
            assertEquals(listOf(HubIceServerDto(urls = stun)), cfg.iceServers)
            assertTrue(logs.allText().contains("cf.api op=turn fallback=stun"), logs.allText())
        }
    }

    @Test
    fun aProviderDownUnderRelayOnlyOrWithoutStunIsUnavailable() = runBlocking {
        val relayOnly = CallIceService(stunUrls = stun, provider = Fixed(null), mediaPolicy = CallIceService.RELAY_ONLY, clockMs = { clock.get() })
        assertTrue(relayOnly.isSupported, "a provider is configured, so the hub still advertises support")
        val cfg = relayOnly.configFor("alice")
        assertFalse(cfg.offLanCallingSupported)
        assertTrue(cfg.iceServers.isEmpty())
        assertEquals(0L, cfg.ttlSeconds)

        val noStun = CallIceService(provider = Fixed(null), clockMs = { clock.get() })
        assertFalse(noStun.configFor("alice").offLanCallingSupported)

        val expired = CallIceService(stunUrls = stun, provider = Fixed(cloudflareLike(clock.get() - 1)), clockMs = { clock.get() })
        assertEquals(listOf(HubIceServerDto(urls = stun)), expired.configFor("alice").iceServers, "an expired issue is never handed out")
    }

    @Test
    fun theTtlIsWhatIsLeftOfACachedIssue() = runBlocking {
        val lifetimeS = 7_200L
        val provider = Fixed(cloudflareLike(clock.get() + lifetimeS * 1000L)) // issued now
        val service = CallIceService(stunUrls = stun, provider = provider, ttlSeconds = lifetimeS, clockMs = { clock.get() })
        assertEquals(lifetimeS, service.configFor("alice").ttlSeconds)
        clock.addAndGet(40L * 60L * 1000L) // the same issue, handed out again 40 min later
        assertEquals(lifetimeS - 2_400L, service.configFor("alice").ttlSeconds)
    }

    @Test
    fun stunComesFirstAndTheProvidersEntriesFollowUnchanged() = runBlocking {
        val issue = cloudflareLike(clock.get() + 3_600_000L)
        val cfg = CallIceService(stunUrls = stun, provider = Fixed(issue), clockMs = { clock.get() }).configFor("alice")
        assertEquals(listOf(HubIceServerDto(urls = stun)) + issue.servers, cfg.iceServers)
    }

    @Test
    fun relayOnlyKeepsOnlyTurnAndTurnsUrls() = runBlocking {
        val issue = cloudflareLike(clock.get() + 3_600_000L)
        val cfg = CallIceService(stunUrls = stun, provider = Fixed(issue), mediaPolicy = CallIceService.RELAY_ONLY, clockMs = { clock.get() })
            .configFor("alice")
        assertEquals(1, cfg.iceServers.size, "the hub's STUN entry and the provider's STUN-only entry are gone")
        assertEquals(
            listOf("turn:turn.cloudflare.com:3478?transport=udp", "turns:turn.cloudflare.com:443?transport=tcp"),
            cfg.iceServers.single().urls,
        )
        assertTrue(cfg.iceServers.all { s -> s.urls.all { it.startsWith("turn:") || it.startsWith("turns:") } })
    }

    @Test
    fun aStunEntryFromCloudflareEncodesExactlyLikeTheHubsOwn() {
        val fromCloudflare = CloudflareJson.parseIceServers("""{"iceServers":[{"urls":["stun:stun.cloudflare.com:3478"]}]}""")!!.servers.single()
        val hubOwn = HubIceServerDto(urls = listOf("stun:stun.cloudflare.com:3478"))
        assertEquals(HubRestCodec.encode(hubOwn), HubRestCodec.encode(fromCloudflare))
        assertTrue(HubRestCodec.encode(fromCloudflare).contains("\"username\":\"\""), "an empty string, never null")
    }

    @Test
    fun aBlankDeviceIdNeverReachesTheProvider() = runBlocking {
        val provider = Fixed(cloudflareLike(clock.get() + 3_600_000L))
        val cfg = CallIceService(stunUrls = stun, provider = provider, clockMs = { clock.get() }).configFor(" ")
        assertFalse(cfg.offLanCallingSupported)
        assertEquals(0, provider.calls.get())
    }
}
