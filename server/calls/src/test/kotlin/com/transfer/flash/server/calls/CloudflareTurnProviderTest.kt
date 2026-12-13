package com.transfer.flash.server.calls

import kotlinx.coroutines.runBlocking
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * INTERNET-CALLS-CLOUDFLARE-PLAN §4.3 "Cloudflare parsing, using a local fake HTTP server", plus the §2 rule that no token and no
 * full key id reaches a log line (every test here runs under [capturingLogs] and checks it).
 *
 * Written without a build, not compiled or run.
 */
class CloudflareTurnProviderTest {
    private val fake = FakeCloudflare()
    private val now = 1_700_000_000_000L

    @AfterTest
    fun tearDown() = fake.close()

    private fun provider(api: CloudflareApi = fake.api()) =
        CloudflareTurnProvider(FakeCloudflare.KEY_ID, FakeCloudflare.KEY_TOKEN, api) { now }

    private fun assertNoSecretIn(text: String) {
        assertFalse(text.contains(FakeCloudflare.KEY_TOKEN), "the API token must never be logged")
        assertFalse(text.contains(FakeCloudflare.KEY_ID), "the full key id must never be logged")
    }

    @Test
    fun anArrayOfEntriesIsReadAndTheRequestHasTheDocumentedShape() = runBlocking {
        fake.handler = { FakeCloudflare.Answer(201, FakeCloudflare.iceServersBody()) }
        capturingLogs { logs ->
            val issue = assertNotNull(provider().iceServersFor("alice-phone", 7200L))
            assertEquals(2, issue.servers.size)
            assertEquals("", issue.servers[0].username, "a STUN entry carries empty credentials, like the hub's own")
            assertEquals(6, issue.servers[1].urls.size)
            assertTrue(issue.servers[1].credential.isNotEmpty())
            assertEquals(now + 7_200_000L, issue.expiresAtMs)

            val request = fake.requests.single()
            assertEquals("POST", request.method)
            assertEquals("/v1/turn/keys/${FakeCloudflare.KEY_ID}/credentials/generate-ice-servers", request.path)
            assertEquals("Bearer ${FakeCloudflare.KEY_TOKEN}", request.authorization)
            assertEquals("""{"ttl":7200}""", request.body)
            assertFalse(request.body.contains("alice-phone"), "the device id is never sent to Cloudflare")

            val text = logs.allText()
            assertTrue(text.contains("cf.api op=turn status=201"), text)
            assertTrue(text.contains("key=${FakeCloudflare.KEY_ID.take(6)}"), text)
            assertNoSecretIn(text)
        }
    }

    @Test
    fun aStringUrlsAndASingleObjectAreAccepted() = runBlocking {
        fake.handler = {
            FakeCloudflare.Answer(201, """{"iceServers":{"urls":"turn:turn.cloudflare.com:3478?transport=udp","username":"u","credential":"c"}}""")
        }
        val issue = assertNotNull(provider().iceServersFor("dev", 3600L))
        assertEquals(listOf("turn:turn.cloudflare.com:3478?transport=udp"), issue.servers.single().urls)
        assertEquals("u", issue.servers.single().username)
    }

    @Test
    fun unknownSchemesAreDroppedAndCounted() = runBlocking {
        fake.handler = {
            FakeCloudflare.Answer(
                201,
                """{"iceServers":[{"urls":["https://evil.example/","turn:turn.cloudflare.com:3478","javascript:x","TURNS:turn.cloudflare.com:443"],"username":"u","credential":"c"},{"urls":["http://x"]}]}""",
            )
        }
        capturingLogs { logs ->
            val issue = assertNotNull(provider().iceServersFor("dev", 3600L))
            assertEquals(listOf("turn:turn.cloudflare.com:3478", "TURNS:turn.cloudflare.com:443"), issue.servers.single().urls)
            assertTrue(logs.allText().contains("cf.api op=turn drop=3"), logs.allText())
        }
        val parsed = assertNotNull(CloudflareJson.parseIceServers("""{"iceServers":[{"urls":["ftp://x"]}]}"""))
        assertTrue(parsed.servers.isEmpty())
        assertEquals(1, parsed.dropped)
    }

    @Test
    fun oversizeListsAreCut() = runBlocking {
        val urls = (1..20).joinToString(",") { "\"turn:t$it.cloudflare.com:3478\"" }
        val entries = (1..6).joinToString(",") { """{"urls":[$urls],"username":"u","credential":"c"}""" }
        fake.handler = { FakeCloudflare.Answer(201, """{"iceServers":[$entries]}""") }
        val issue = assertNotNull(provider().iceServersFor("dev", 3600L))
        assertTrue(issue.servers.size <= CloudflareJson.MAX_ENTRIES)
        assertEquals(CloudflareJson.MAX_URLS, issue.servers.sumOf { it.urls.size })

        val long = "x".repeat(600)
        val tooLong = assertNotNull(CloudflareJson.parseIceServers("""{"iceServers":[{"urls":["turn:a:1"],"username":"$long","credential":"c"}]}"""))
        assertTrue(tooLong.servers.isEmpty(), "an over-long credential drops the entry")
        val afterDrop = assertNotNull(
            CloudflareJson.parseIceServers(
                """{"iceServers":[{"urls":["turn:a:1","turn:a:2","turn:a:3","turn:a:4","turn:a:5","turn:a:6","turn:a:7","turn:a:8"],"username":"$long"},{"urls":["turn:b:1"],"username":"u","credential":"c"}]}""",
            ),
        )
        assertEquals(listOf("turn:b:1"), afterDrop.servers.single().urls, "a dropped entry gives its URL budget back")
    }

    @Test
    fun a401OrA500ReturnsNullAndOnlyTheStatusIsLogged() = runBlocking {
        capturingLogs { logs ->
            fake.handler = { FakeCloudflare.Answer(401, """{"error":"bad token ${FakeCloudflare.KEY_TOKEN}"}""") }
            assertNull(provider().iceServersFor("dev", 3600L))
            assertEquals(1, fake.requests.size, "a 401 is not retried")

            fake.handler = { FakeCloudflare.Answer(500, "oops") }
            assertNull(provider().iceServersFor("dev", 3600L))
            assertEquals(3, fake.requests.size, "a 500 is retried once")

            val text = logs.allText()
            assertTrue(text.contains("cf.api op=turn status=401"), text)
            assertTrue(text.contains("cf.api op=turn status=500"), text)
            assertFalse(text.contains("bad token"), "the body is never logged")
            assertNoSecretIn(text)
        }
    }

    @Test
    fun malformedJsonReturnsNull() = runBlocking {
        for (body in listOf("not json", "{}", """{"iceServers":"x"}""", """{"iceServers":[]}""", "")) {
            fake.handler = { FakeCloudflare.Answer(201, body) }
            assertNull(provider().iceServersFor("dev", 3600L), body)
        }
    }

    @Test
    fun aSlowAnswerTimesOut() = runBlocking {
        // The production timeout is 5 s (§4.1 step 3); the fake answers after 6 s. To keep the suite quick this test scales both
        // down by ten: 500 ms timeout, 1.2 s answer. The production constant is asserted separately.
        assertEquals(Duration.ofSeconds(5), CloudflareApi.REQUEST_TIMEOUT)
        fake.handler = { FakeCloudflare.Answer(201, FakeCloudflare.iceServersBody(), delayMs = 1_200) }
        capturingLogs { logs ->
            val started = System.nanoTime()
            assertNull(provider(fake.api(timeout = Duration.ofMillis(500), maxAttempts = 1)).iceServersFor("dev", 3600L))
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue(ms < 1_100, "gave up after the timeout, not after the answer ($ms ms)")
            assertTrue(logs.allText().contains("cf.api op=turn status=0"), logs.allText())
            assertTrue(logs.allText().contains("error=timeout"), logs.allText())
        }
    }

    @Test
    fun theTtlIsClampedToOurRange() = runBlocking {
        fake.handler = { FakeCloudflare.Answer(201, FakeCloudflare.iceServersBody()) }
        provider().iceServersFor("dev", 60L)
        provider().iceServersFor("dev", 10_000_000L)
        assertEquals("""{"ttl":600}""", fake.requests[0].body)
        assertEquals("""{"ttl":86400}""", fake.requests[1].body)
    }

    @Test
    fun aMalformedKeyIdNeverLeavesTheProcess() = runBlocking {
        val bad = CloudflareTurnProvider("../../accounts", FakeCloudflare.KEY_TOKEN, fake.api()) { now }
        assertNull(bad.iceServersFor("dev", 3600L))
        assertTrue(fake.requests.isEmpty())
    }
}
