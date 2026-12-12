@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise.relay

import kotlin.test.Test
import kotlin.test.assertEquals

/** M2 §6.2: the relay URL keeps the hub's base path and appends `/flash-relay` only when it is not the last segment. */
class RelayUrlNormalizationTest {

    private fun relay(url: String) = KtorRelayTransport.normalizeRelayUrl(url)

    @Test
    fun aHubAtTheRootIsUnchanged() {
        assertEquals("wss://hub.example/flash-relay", relay("https://hub.example"))
        assertEquals("wss://hub.example/flash-relay", relay("https://hub.example/"))
        assertEquals("wss://hub.example:8443/flash-relay", relay("https://hub.example:8443"))
        assertEquals("wss://hub.example/flash-relay", relay("wss://hub.example/flash-relay"))
        assertEquals("ws://127.0.0.1:9443/flash-relay", relay("http://127.0.0.1:9443"))
        assertEquals("ws://10.0.0.5:9443/flash-relay", relay("10.0.0.5:9443"))
        assertEquals("wss://hub.example/flash-relay", relay("https://hub.example?ignored=1"))
    }

    @Test
    fun aHubUnderABasePathKeepsItsPath() {
        assertEquals("wss://m.example/o/acme/flash-relay", relay("https://m.example/o/acme"))
        assertEquals("wss://m.example/o/acme/flash-relay", relay("https://m.example/o/acme/"))
        assertEquals("wss://m.example/o/acme/flash-relay", relay("wss://m.example/o/acme/flash-relay"))
        assertEquals("wss://m.example/o/acme/flash-relay", relay("wss://m.example/o/acme/flash-relay/"))
    }

    @Test
    fun onlyAWholeLastFlashRelaySegmentCountsAsTheRelayPath() {
        assertEquals("wss://m/o/flash-relayco/flash-relay", relay("https://m/o/flash-relayco"))
        assertEquals("wss://m/o/flash-relay-x/flash-relay", relay("https://m/o/flash-relay-x"))
        assertEquals("wss://m/o/flash-relay-x/flash-relay", relay("https://m/o/flash-relay-x/flash-relay"))
        // A host called flash-relay is not a path.
        assertEquals("wss://flash-relay/flash-relay", relay("https://flash-relay"))
    }
}
