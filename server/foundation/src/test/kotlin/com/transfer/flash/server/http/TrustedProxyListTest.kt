package com.transfer.flash.server.http

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** HUB-R-006: the list of trusted proxies itself, and the address a client is counted under. */
class TrustedProxyListTest {

    /** A typo must stop the hub at start: read leniently it would trust nobody, or everybody. */
    @Test
    fun `a wrong entry is refused when the hub starts`() {
        for (entry in listOf("", " ", "proxy.example.test", "10.0.0.0/33", "10.0.0.0/-1", "10.0.0.0/x", "10.0.0.0/", "::1/129", "10.0.0")) {
            assertFailsWith<IllegalArgumentException>("'$entry'") { TrustedProxies(listOf("127.0.0.1", entry)) }
        }
    }

    @Test
    fun `a block covers exactly its own range`() {
        val twelve = TrustedProxies(listOf(" 172.16.0.0/12 "))
        assertTrue(twelve.isTrusted("172.16.0.1") && twelve.isTrusted("172.31.255.255"))
        assertFalse(twelve.isTrusted("172.15.255.255") || twelve.isTrusted("172.32.0.0"))

        val single = TrustedProxies(listOf("10.1.2.3"))
        assertTrue(single.isTrusted("10.1.2.3"))
        assertFalse(single.isTrusted("10.1.2.4"))

        assertFalse(twelve.isTrusted("::1"), "an IPv6 address is in no IPv4 block")
        assertFalse(twelve.isTrusted("not-an-address"))
        assertTrue(TrustedProxies().isEmpty)
        assertFalse(twelve.isEmpty)
    }

    @Test
    fun `a chain of only trusted proxies gives its first entry and an empty one gives the caller`() {
        val proxies = TrustedProxies(listOf("10.0.0.0/8"))
        assertEquals("10.9.9.9", proxies.clientAddress("10.0.0.1", "10.9.9.9, 10.0.0.2"))
        for (nothing in listOf(null, "", "  ", ",", " , ")) {
            assertEquals("10.0.0.1", proxies.clientAddress("10.0.0.1", nothing), "'$nothing'")
        }
    }

    @Test
    fun `only a trusted proxy can say that the browser used https and its own entry is the last`() {
        val proxies = TrustedProxies(listOf("10.0.0.0/8"))
        assertTrue(proxies.forwardedAsHttps("10.0.0.1", "https"))
        assertTrue(proxies.forwardedAsHttps("10.0.0.1", "http, HTTPS"))
        assertFalse(proxies.forwardedAsHttps("10.0.0.1", "https, http"), "the client typed the first one")
        assertFalse(proxies.forwardedAsHttps("10.0.0.1", null))
        assertFalse(proxies.forwardedAsHttps("203.0.113.9", "https"), "anybody can send the header")
    }

    /** One home line owns a whole /64, so its addresses share one counter; a mapped IPv4 address is the IPv4 address. */
    @Test
    fun `limits count an IPv6 network as one client`() {
        assertEquals(RateKeys.normalise("2001:db8:1:2::1"), RateKeys.normalise("[2001:db8:1:2:ffff:ffff:ffff:ffff]"))
        assertEquals(RateKeys.normalise("fe80::1"), RateKeys.normalise("fe80::1%eth0"))
        assertFalse(RateKeys.normalise("2001:db8:1:2::1") == RateKeys.normalise("2001:db8:1:3::1"))
        assertEquals("203.0.113.9", RateKeys.normalise("::ffff:203.0.113.9"))
        assertEquals("203.0.113.9", RateKeys.normalise(" 203.0.113.9 "))
        assertEquals("a:b:not an address", RateKeys.normalise("a:b:not an address"))
        assertEquals("1:2:3:::", RateKeys.normalise("1:2:3:::"), "text that only looks like an address is its own key")
        assertEquals(64, RateKeys.normalise("x".repeat(500)).length)
    }
}
