package com.transfer.flash.core.engine.tls

import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class AliasPinnedKeyManagerTest {
    private val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().private
    private val km = AliasPinnedKeyManager("flash_identity_abc", key, emptyArray())

    @Test
    fun offersOnlyTheIdentityAlias() {
        assertEquals("flash_identity_abc", km.chooseServerAlias("EC", null, null))
        assertEquals("flash_identity_abc", km.chooseClientAlias(arrayOf("RSA", "EC"), null, null))
        assertEquals("flash_identity_abc", km.chooseEngineServerAlias("EC", null, null))
        assertContentEquals(arrayOf("flash_identity_abc"), km.getServerAliases("EC", null))
        assertSame(key, km.getPrivateKey("flash_identity_abc"))
    }

    @Test
    fun neverAnswersForAnotherAliasOrKeyType() {
        assertNull(km.chooseServerAlias("RSA", null, null))
        assertNull(km.chooseClientAlias(arrayOf("RSA"), null, null))
        assertNull(km.getClientAliases("RSA", null))
        assertNull(km.getPrivateKey("flash_identity"))
        assertNull(km.getCertificateChain("host_key"))
    }
}
