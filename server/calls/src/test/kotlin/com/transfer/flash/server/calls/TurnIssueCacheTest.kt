@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.rest.HubIceServerDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * INTERNET-CALLS-CLOUDFLARE-PLAN §4.3 "Caching": reuse within half the lifetime, refetch after it, one request for 20 concurrent
 * misses, eviction at the cap. The first two run against the fake Cloudflare server, so "no HTTP request" is counted on the wire.
 *
 * Written without a build, not compiled or run.
 */
class TurnIssueCacheTest {
    private val fake = FakeCloudflare { FakeCloudflare.Answer(201, FakeCloudflare.iceServersBody()) }
    private val clock = AtomicLong(1_700_000_000_000L)

    @AfterTest
    fun tearDown() = fake.close()

    private fun cachedCloudflare(): CachedTurnProvider =
        CachedTurnProvider(
            CloudflareTurnProvider(FakeCloudflare.KEY_ID, FakeCloudflare.KEY_TOKEN, fake.api()) { clock.get() },
            TurnIssueCache(clockMs = { clock.get() }),
        )

    @Test
    fun aSecondCallWithinHalfTheTtlMakesNoRequestAndOneAfterHalfMakesOne() = runBlocking {
        val provider = cachedCloudflare()
        val first = assertNotNull(provider.iceServersFor("alice", 3600L))
        clock.addAndGet(1_799_000L) // 29 min 59 s of 60 min: still more than half left
        assertSame(first, provider.iceServersFor("alice", 3600L))
        assertEquals(1, fake.requests.size)

        clock.addAndGet(2_000L) // now past half
        val second = assertNotNull(provider.iceServersFor("alice", 3600L))
        assertEquals(2, fake.requests.size)
        assertEquals(clock.get() + 3_600_000L, second.expiresAtMs)

        provider.iceServersFor("bob", 3600L)
        assertEquals(3, fake.requests.size, "another device is another entry")
    }

    @Test
    fun twentyConcurrentCallsForOneDeviceMakeOneRequest() = runBlocking {
        fake.handler = { FakeCloudflare.Answer(201, FakeCloudflare.iceServersBody(), delayMs = 300) }
        val provider = cachedCloudflare()
        val results = (1..20).map { async(Dispatchers.IO) { provider.iceServersFor("alice", 3600L) } }.awaitAll()
        assertEquals(1, fake.requests.size)
        assertEquals(1, results.map { it }.distinct().size, "all twenty share one issue")
        assertNotNull(results.first())
        Unit
    }

    @Test
    fun theLeastRecentlyUsedEntryIsEvictedAtTheCap() = runBlocking {
        val fetches = AtomicInteger()
        val cache = TurnIssueCache(maxEntries = 2, clockMs = { clock.get() })
        suspend fun get(key: String) = cache.getOrFetch(key) {
            fetches.incrementAndGet()
            TurnIssue(listOf(HubIceServerDto(urls = listOf("turn:t:1"))), clock.get() + 3_600_000L)
        }
        get("a"); get("b"); get("a") // a is now the most recent
        assertEquals(2, fetches.get())
        get("c") // evicts b
        assertEquals(2, cache.size)
        get("a")
        assertEquals(3, fetches.get(), "a was kept")
        get("b")
        assertEquals(4, fetches.get(), "b was evicted")
    }

    @Test
    fun aFailureIsNotCachedAndGoesToTheFetchingCallerOnly() = runBlocking {
        val cache = TurnIssueCache(clockMs = { clock.get() })
        assertNull(cache.getOrFetch("a") { null })
        assertEquals(0, cache.size, "null is not stored")

        assertFailsWith<IllegalStateException> { cache.getOrFetch("b") { error("boom") } }
        assertEquals(0, cache.size)
        val issue = TurnIssue(listOf(HubIceServerDto(urls = listOf("turn:t:1"))), clock.get() + 3_600_000L)
        assertSame(issue, cache.getOrFetch("b") { issue }, "the next caller fetches again")
    }
}
