@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HubUrlPolicyTest {

    private fun check(url: String, allowCleartext: Boolean = false) = HubUrlPolicy.check(url, allowCleartext)

    @Test
    fun secureSchemesAreAccepted() {
        assertEquals(HubUrlPolicy.Verdict.OK, check("https://hub.example.test"))
        assertEquals(HubUrlPolicy.Verdict.OK, check("wss://hub.example.test:8443/flash-relay"))
    }

    @Test
    fun cleartextIsRefusedExceptLoopbackOrTheDevelopmentOptIn() {
        assertEquals(HubUrlPolicy.Verdict.CLEARTEXT_REFUSED, check("http://hub.example.test"))
        assertEquals(HubUrlPolicy.Verdict.CLEARTEXT_REFUSED, check("ws://192.168.1.50:8443"))
        assertEquals(HubUrlPolicy.Verdict.OK, check("http://127.0.0.1:8443"))
        assertEquals(HubUrlPolicy.Verdict.OK, check("ws://localhost:8443/flash-relay"))
        assertEquals(HubUrlPolicy.Verdict.OK, check("http://192.168.1.50:8443", allowCleartext = true))
    }

    @Test
    fun garbageAndCredentialsInTheAddressAreInvalid() {
        assertEquals(HubUrlPolicy.Verdict.INVALID, check(""))
        assertEquals(HubUrlPolicy.Verdict.INVALID, check("ftp://hub.example.test"))
        assertEquals(HubUrlPolicy.Verdict.INVALID, check("https://user:pw@hub.example.test"))
        assertEquals(HubUrlPolicy.Verdict.INVALID, check("https://"))
    }

    @Test
    fun onlyThisMachineItselfMayBeReachedInTheClear() {
        for (host in listOf("127.0.0.1", "127.255.0.9", "LOCALHOST", "[::1]", "[::1]:8443")) {
            assertEquals(HubUrlPolicy.Verdict.OK, check("http://$host"), host)
        }
        // Each of these only looks like this machine.
        for (host in listOf("127.0.0.1.example.test", "127.0.0", "127.0.0.256", "128.0.0.1", "localhost.example.test", "[::2]", "0.0.0.0")) {
            assertEquals(HubUrlPolicy.Verdict.CLEARTEXT_REFUSED, check("http://$host"), host)
        }
    }

    @Test
    fun anAddressWithABrokenHostOrPortIsInvalid() {
        for (url in listOf(
            "https://hub.example.test:0", "https://hub.example.test:65536", "https://hub.example.test:", "https://hub.example.test:80a",
            "https://:8443", "https://[::1", "https://[::1]8443", "https://[]", "https://hub example.test", "https://?x", "hub.example.test",
        )) {
            assertEquals(HubUrlPolicy.Verdict.INVALID, check(url), url)
        }
        assertEquals(HubUrlPolicy.Verdict.OK, check("https://hub.example.test:65535"))
        assertEquals(HubUrlPolicy.Parsed("https", "2001:db8::1", 8443, "/o/acme"), HubUrlPolicy.parse("https://[2001:DB8::1]:8443/o/acme"))
    }

    @Test
    fun anInvalidAddressIsNeverTheSameHubAsAnything() {
        assertFalse(HubUrlPolicy.sameHub("", ""))
        assertFalse(HubUrlPolicy.sameHub("https://hub.example.test", "hub.example.test"))
        assertFalse(HubUrlPolicy.sameHub("hub.example.test", "https://hub.example.test"))
    }

    @Test
    fun baseUrlStripsTheRelayPathAndMapsWebSocketSchemes() {
        assertEquals("https://hub.example.test:8443", HubUrlPolicy.baseUrl("wss://hub.example.test:8443/flash-relay"))
        assertEquals("http://127.0.0.1:8443", HubUrlPolicy.baseUrl("ws://127.0.0.1:8443"))
    }

    @Test
    fun sameHubComparesHostAndEffectivePort() {
        assertTrue(HubUrlPolicy.sameHub("https://hub.example.test", "wss://hub.example.test:443/flash-relay"))
        assertFalse(HubUrlPolicy.sameHub("https://hub.example.test", "https://evil.example.test"))
        assertFalse(HubUrlPolicy.sameHub("https://hub.example.test:8443", "https://hub.example.test"))
    }

    // --- M2 §6.2: a hub under a base path (`https://master/o/<slug>`); the path is part of the hub's identity ---

    @Test
    fun parseKeepsTheHubPathWithoutATrailingSlashOrRelaySegment() {
        assertEquals("", HubUrlPolicy.parse("https://m.example")?.path)
        assertEquals("", HubUrlPolicy.parse("https://m.example/")?.path)
        assertEquals("", HubUrlPolicy.parse("wss://m.example/flash-relay")?.path)
        assertEquals("/o/acme", HubUrlPolicy.parse("https://m.example/o/acme")?.path)
        assertEquals("/o/acme", HubUrlPolicy.parse("https://m.example/o/acme/")?.path)
        assertEquals("/o/acme", HubUrlPolicy.parse("wss://m.example/o/acme/flash-relay")?.path)
        assertEquals("/o/acme", HubUrlPolicy.parse("https://m.example/o/acme?x=1#frag")?.path)
        assertEquals("/O/Acme", HubUrlPolicy.parse("https://M.EXAMPLE/O/Acme")?.path, "the path keeps its case")
        assertEquals("/o/flash-relayco", HubUrlPolicy.parse("https://m.example/o/flash-relayco")?.path)
        assertEquals("/o/flash-relay-x", HubUrlPolicy.parse("https://m.example/o/flash-relay-x/flash-relay")?.path)
    }

    @Test
    fun sameHubComparesThePathToo() {
        val acme = "https://m.example/o/acme"
        assertTrue(HubUrlPolicy.sameHub(acme, "https://m.example/o/acme/"), "a trailing slash is the same hub")
        assertTrue(HubUrlPolicy.sameHub(acme, "https://m.example/o/acme/flash-relay"), "the relay URL is the same hub")
        assertTrue(HubUrlPolicy.sameHub(acme, "wss://m.example:443/o/acme/flash-relay"), "scheme spelling and default port")
        assertFalse(HubUrlPolicy.sameHub(acme, "https://m.example/o/beta"), "another organisation on the same master")
        assertFalse(HubUrlPolicy.sameHub("https://m.example", acme), "the master root is not a tenant")
        assertFalse(HubUrlPolicy.sameHub(acme, "https://m.example"), "a tenant is not the master root")
        assertFalse(HubUrlPolicy.sameHub(acme, "https://m.example/o/ACME"), "paths are case-sensitive")
        assertFalse(HubUrlPolicy.sameHub(acme, "https://m.example/o/acme/x"), "a deeper path is another hub")
        assertFalse(HubUrlPolicy.sameHub(acme, "https://m.example/o"), "a parent path is another hub")
        assertTrue(HubUrlPolicy.sameHub("https://m.example", "https://m.example/"), "root hubs keep working")
    }

    @Test
    fun baseUrlKeepsTheHubPathAndStripsOnlyATrailingRelaySegment() {
        assertEquals("https://m.example/o/acme", HubUrlPolicy.baseUrl("https://m.example/o/acme"))
        assertEquals("https://m.example/o/acme", HubUrlPolicy.baseUrl("https://m.example/o/acme/"))
        assertEquals("https://m.example/o/acme", HubUrlPolicy.baseUrl("wss://m.example/o/acme/flash-relay"))
        assertEquals("https://m.example/o/acme", HubUrlPolicy.baseUrl("wss://m.example/o/acme/flash-relay/"))
        // A slug that merely starts with or contains "flash-relay" is not the relay segment (M0 Finding A5).
        assertEquals("https://m/o/flash-relay-x", HubUrlPolicy.baseUrl("https://m/o/flash-relay-x/flash-relay"))
        assertEquals("https://m/o/flash-relayco", HubUrlPolicy.baseUrl("https://m/o/flash-relayco"))
        assertEquals("https://m/o/flash-relay-x", HubUrlPolicy.baseUrl("https://m/o/flash-relay-x"))
        // A host that happens to be called flash-relay is a host, not a path.
        assertEquals("https://flash-relay", HubUrlPolicy.baseUrl("https://flash-relay"))
    }
}
