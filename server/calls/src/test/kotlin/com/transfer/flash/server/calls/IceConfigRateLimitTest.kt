@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import com.transfer.flash.server.auth.BearerPrincipalResolver
import com.transfer.flash.server.auth.BearerTokenStore
import com.transfer.flash.server.http.HubRateLimits
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * INTERNET-CALLS-CLOUDFLARE-PLAN §4.3 "Rate limit": the ICE route has its own `callIce` bucket (30 a minute per device), and the
 * 31st request is refused before it can cost a Cloudflare call. The provider here is deliberately **not** cached, so every
 * accepted request is one request on the fake Cloudflare server and the count proves the refusal happened first.
 *
 * Written without a build, not compiled or run.
 */
class IceConfigRateLimitTest {
    private val fake = FakeCloudflare { FakeCloudflare.Answer(201, FakeCloudflare.iceServersBody()) }

    @AfterTest
    fun tearDown() = fake.close()

    @Test
    fun theThirtyFirstRequestInAMinuteIsRefusedAndMakesNoCloudflareCall() = testApplication {
        val tokens = BearerTokenStore()
        val token = tokens.issue(HubPrincipal("alice", DeviceCert.ROLE_MEMBER, "eng", 10L)).first
        val frozen = { 1_700_000_000_000L }
        val limits = HubRateLimits(clock = frozen)
        val service = CallIceService(
            stunUrls = listOf("stun:stun.cloudflare.com:3478"),
            provider = CloudflareTurnProvider(FakeCloudflare.KEY_ID, FakeCloudflare.KEY_TOKEN, fake.api()),
        )
        routing { callConfigRoutes(service, BearerPrincipalResolver(tokens), limits = limits) }

        repeat(30) { i ->
            val ok = client.get(HubContract.PATH_CALL_ICE) { header("Authorization", "Bearer $token") }
            assertEquals(HttpStatusCode.OK, ok.status, "request ${i + 1}")
        }
        assertEquals(30, fake.requests.size)

        val refused = client.get(HubContract.PATH_CALL_ICE) { header("Authorization", "Bearer $token") }
        assertEquals(HttpStatusCode.TooManyRequests, refused.status)
        assertNotNull(refused.headers[HttpHeaders.RetryAfter])
        assertEquals(30, fake.requests.size, "the refused request never reached Cloudflare")
    }

    @Test
    fun theBucketIsNoLongerSharedWithDirectorySync() {
        val frozen = { 1_700_000_000_000L }
        val limits = HubRateLimits(clock = frozen)
        repeat(60) { limits.directorySync.tryAcquire("alice") }
        assertEquals(true, limits.callIce.tryAcquire("alice"), "an exhausted directory bucket does not block calls")
    }
}
