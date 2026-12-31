package com.transfer.flash.server.auth

import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** When a sign-in token stops working. The limit per device is in [BearerTokenStoreCapTest]. */
class BearerTokenStoreTest {

    private fun principal(id: String) = HubPrincipal(deviceId = id, role = "member")

    @Test
    fun aTokenWorksUpToItsExpiryAndNotAfter() {
        val store = BearerTokenStore()
        val (token, expiresAt) = store.issue(principal("phone"), nowMs = 1_000L)
        store.purgeExpired(expiresAt)
        assertEquals("phone", store.resolve(token, nowMs = expiresAt)?.deviceId)
        assertNull(store.resolve(token, nowMs = expiresAt + 1))
        assertEquals(0, store.size, "an expired token is forgotten when it is used")
    }

    @Test
    fun aDeviceKeepsItsEightNewestTokens() {
        val store = BearerTokenStore()
        // An odd number: with a limit that is one too high the count swings between 8 and 9.
        val tokens = (1..21).map { store.issue(principal("phone"), nowMs = 1_000L * it).first }
        assertEquals(8, store.size)
        assertEquals(List(13) { false } + List(8) { true }, tokens.map { store.resolve(it, nowMs = 21_000L) != null })
    }

    @Test
    fun revokingADeviceEndsAllItsTokensAndNoOneElses() {
        val store = BearerTokenStore()
        val lost = List(2) { store.issue(principal("lost"), nowMs = 1_000L).first }
        val other = store.issue(principal("other"), nowMs = 1_000L).first
        store.revokeDevice("lost")
        assertEquals(listOf(null, null), lost.map { store.resolve(it, nowMs = 2_000L) })
        assertNotNull(store.resolve(other, nowMs = 2_000L))
    }

    @Test
    fun aFullStoreForgetsEveryExpiredTokenBeforeALiveOne() {
        val store = BearerTokenStore(maxTokens = 3)
        val ends = List(2) { store.issue(principal("old-$it"), nowMs = 1_000L).second }.max()
        val live = store.issue(principal("live"), nowMs = ends).first
        val now = ends + 1
        val fresh = store.issue(principal("fresh"), nowMs = now).first
        assertEquals(2, store.size, "both expired tokens are gone")
        assertNotNull(store.resolve(live, now))
        assertNotNull(store.resolve(fresh, now))
    }

    @Test
    fun aFullStoreOfLiveTokensDropsTheOnesClosestToTheirEnd() {
        val store = BearerTokenStore(maxTokens = 8)
        val tokens = (1..20).map { store.issue(principal("phone-$it"), nowMs = 1_000L * it).first }
        assertEquals(List(12) { false } + List(8) { true }, tokens.map { store.resolve(it, nowMs = 20_000L) != null })
    }

    @Test
    fun aTokenIs32RandomBytesAndTheStoreHoldsOnlyItsHash() {
        val store = BearerTokenStore()
        val tokens = List(50) { store.issue(principal("phone-$it"), nowMs = 1_000L).first }
        assertEquals(50, tokens.toSet().size)
        assertEquals(setOf(32), tokens.map { Base64.getUrlDecoder().decode(it).size }.toSet())
        val held = BearerTokenStore::class.java.getDeclaredField("entries").apply { isAccessible = true }.get(store) as Map<*, *>
        val hashes = tokens.map { Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(it.encodeToByteArray())) }
        assertEquals(hashes.toSet(), held.keys)
        assertEquals(emptyList(), tokens.filter { it in held.toString() })
    }
}
