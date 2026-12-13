package com.transfer.flash.server.calls

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * INTERNET-CALLS-CLOUDFLARE-PLAN §4.1 step 2: moving the coturn code behind [TurnCredentialProvider] changes no byte of its output.
 * The two credentials were computed outside the project (Python `hmac` and `openssl dgst -sha1 -hmac`, which agreed) from the
 * formula of HR9, so this test does not merely compare the code with itself.
 *
 * Written without a build, not compiled or run.
 */
class CoturnProviderGoldenTest {
    private val secret = "flash-golden-coturn-secret"
    private val clock = { 1_700_000_000_000L }

    @Test
    fun theUsernameAndCredentialAreByteForByteWhatTheOldCodeProduced() = runBlocking {
        val provider = CoturnProvider(listOf(" turn:turn.example:3478 ", ""), secret, clock)
        val issue = provider.iceServersFor("dev-golden", 3600L)
        val entry = issue.servers.single()
        assertEquals(listOf("turn:turn.example:3478"), entry.urls, "URLs are trimmed and blanks dropped, as before")
        assertEquals("1700003600:dev-golden", entry.username)
        assertEquals("49Ub9Y8Z4EKUFKdcIIW3+SyjRnc=", entry.credential)
        assertEquals(1_700_000_000_000L + 3_600_000L, issue.expiresAtMs)

        val day = provider.iceServersFor("dev-golden", 86_400L).servers.single()
        assertEquals("1700086400:dev-golden", day.username)
        assertEquals("CCSLa9/fzZMVSRM1qv4Y7HA1XwI=", day.credential)
    }

    @Test
    fun theServiceStillReturnsExactlyTheConfiguredTtl() = runBlocking {
        val service = CallIceService.coturn(
            stunUrls = listOf("stun:stun.example:3478"),
            turnUrls = listOf("turn:turn.example:3478"),
            turnSharedSecret = secret,
            ttlSeconds = 3600L,
            clockMs = clock,
        )
        val cfg = service.configFor("dev-golden")
        assertEquals(3600L, cfg.ttlSeconds)
        assertEquals(listOf("stun:stun.example:3478"), cfg.iceServers[0].urls)
        assertEquals("49Ub9Y8Z4EKUFKdcIIW3+SyjRnc=", cfg.iceServers[1].credential)
        assertEquals(CoturnProvider.hmacSha1Base64(secret, "1700003600:dev-golden"), CallIceService.hmacSha1Base64(secret, "1700003600:dev-golden"))
    }

    @Test
    fun noSecretOrNoUrlMeansNoProviderAsBefore() {
        assertNull(CoturnProvider.orNull(listOf("turn:turn.example:3478"), null))
        assertNull(CoturnProvider.orNull(listOf("turn:turn.example:3478"), "   "))
        assertNull(CoturnProvider.orNull(listOf(" ", ""), secret))
    }
}
