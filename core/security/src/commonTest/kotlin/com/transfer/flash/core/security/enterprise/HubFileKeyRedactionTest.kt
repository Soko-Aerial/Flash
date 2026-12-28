@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.security.enterprise

import com.transfer.flash.core.security.crypto.toHexLower
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

/**
 * SEC-R-004 (docs/testing/BUSINESS-RULES.md): a hub file key is a secret. Its text form leaves only through
 * [HubFileKey.encode]; `toString` (and so every log line or exception message that interpolates the key) never shows it.
 *
 * Written 2026-12-10 without a build (TQ Stage 1/4). Status WRITTEN until it has run and been mutation-checked
 * (mutation: return `encode()` from `toString`).
 */
class HubFileKeyRedactionTest {

    @Test
    fun `the key text never appears in toString`() {
        repeat(8) {
            // Given a fresh key and its secret text
            val key = HubFileKey.generate()
            val secret = key.encode().removePrefix("hfk1.")

            // When it is turned into a string the way a log line would
            val shown = "sending $key"

            // Then neither the Base64 secret nor the raw key bytes appear
            assertFalse(shown.contains(secret), "toString leaked the encoded key")
            assertFalse(shown.contains(key.key.toHexLower()), "toString leaked the key bytes as hex")
            assertEquals("sending HubFileKey(redacted)", shown)
        }
    }

    @Test
    fun `a decoded key is redacted the same way`() {
        val decoded = assertNotNull(HubFileKey.decode(HubFileKey.generate().encode()))

        assertEquals("HubFileKey(redacted)", decoded.toString())
    }
}
