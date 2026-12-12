@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.enterprise.TestCrypto
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MasterEndpointTest {
    private val key = Base64.encode(TestCrypto().identityPublicKeyEncoded)
    private val other = Base64.encode(TestCrypto().identityPublicKeyEncoded)

    @Test
    fun anHttpsOriginAndAP256KeyMakeAnEndpoint() {
        val endpoint = assertNotNull(MasterEndpoint.parse(" https://flash.example:8443 ", key))
        assertEquals("https://flash.example:8443", endpoint.url)
        assertEquals("https://flash.example:8443/o/acme", endpoint.hubUrlFor("acme"))
    }

    @Test
    fun anythingButABareHttpsOriginIsRefused() {
        for (url in listOf(
            "", "http://flash.example", "https://flash.example/", "https://flash.example/o", "https://flash.example/flash-relay",
            "https://flash.example?x=1", "https://flash.example#f", "https://user@flash.example", "flash.example", "https://",
        )) {
            assertNull(MasterEndpoint.parse(url, key), url)
        }
    }

    @Test
    fun aKeyThatIsNotAnUncompressedP256SpkiIsRefused() {
        val p384 = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp384r1")) }.generateKeyPair()
        val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        for (bad in listOf("", "!!!", Base64.encode(p384.public.encoded), Base64.encode(rsa.public.encoded), Base64.encode(ByteArray(91)))) {
            assertNull(MasterEndpoint.parse("https://flash.example", bad), bad.take(12))
        }
    }

    @Test
    fun anOverrideIsUsedOnlyWhenAllowedAndValid() {
        val builtIn = "https://flash.example"
        val test = "https://test.example"
        assertEquals(test, MasterEndpoint.resolve(builtIn, key, test, other, allowOverride = true)?.url)
        assertEquals(builtIn, MasterEndpoint.resolve(builtIn, key, test, other, allowOverride = false)?.url, "a release build ignores it")
        assertEquals(builtIn, MasterEndpoint.resolve(builtIn, key, "http://test.example", other, allowOverride = true)?.url)
        assertEquals(builtIn, MasterEndpoint.resolve(builtIn, key, "", other, allowOverride = true)?.url)
        assertNull(MasterEndpoint.resolve("", "", null, null, allowOverride = true), "no master in this build")
        assertEquals(test, MasterEndpoint.resolve("", "", test, other, allowOverride = true)?.url, "a debug build may add one")
    }
}
