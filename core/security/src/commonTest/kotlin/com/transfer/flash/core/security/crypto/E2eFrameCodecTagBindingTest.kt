@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.security.crypto

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.protocol.FlashTextFraming
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * SEC-R-001 / SEC-R-002 (docs/testing/BUSINESS-RULES.md): an E2E frame is bound to its additional authenticated data
 * `flash-e2e-v2`, and its nonce is fresh per frame.
 *
 * The existing [E2eFrameCodecTest] runs only on the android host and never proves the AAD binding: if `aad()` returned an
 * empty array on both sides, every round trip there would still pass. These tests seal frames with the platform primitive
 * directly, under a known AAD literal (not the production formula), so removing or changing the binding fails them.
 *
 * Written 2026-12-10 without a build (TQ Stage 1/4). Status WRITTEN until it has run and been mutation-checked.
 */
class E2eFrameCodecTagBindingTest {

    private val key = ByteArray(FlashCrypto.SESSION_KEY_SIZE_BYTES) { (it * 7 + 3).toByte() }
    private val nonce = ByteArray(E2eFrameCodec.NONCE_BYTES) { (0xA0 + it).toByte() }
    private val payload = """{"t":"chat","body":"hello"}"""

    private fun sealWithAad(aad: ByteArray): ByteArray =
        nonce + aesGcmSeal(key = key, nonce = nonce, aad = aad, plaintext = payload.encodeToByteArray())

    @Test
    fun `a frame sealed under the documented AAD opens`() {
        // Given a frame sealed outside the codec with the wire-documented AAD for protocol version 2
        val frame = sealWithAad("flash-e2e-v2".encodeToByteArray())

        // When the codec opens it
        val opened = E2eFrameCodec.decrypt(frame, key)

        // Then the payload is restored: the codec uses exactly that AAD
        assertEquals(payload, opened)
    }

    @Test
    fun `a frame sealed under another protocol version AAD does not open`() {
        val frame = sealWithAad("flash-e2e-v1".encodeToByteArray())

        assertFails { E2eFrameCodec.decrypt(frame, key) }
    }

    @Test
    fun `a frame sealed with no AAD does not open`() {
        val frame = sealWithAad(ByteArray(0))

        assertFails { E2eFrameCodec.decrypt(frame, key) }
    }

    @Test
    fun `the wire form of a frame with the wrong AAD fails closed with null`() {
        val frame = sealWithAad("flash-e2e-v1".encodeToByteArray())
        val wire = FlashTextFraming.encodeFields(E2eFrameCodec.SEC_PREFIX, E2eFrameCodec.KEY_PAYLOAD to Base64.encode(frame))

        assertNull(E2eFrameCodec.decryptWireFrame(wire, key))
    }

    @Test
    fun `two encryptions of the same payload use different nonces on every target`() {
        val nonces = (1..16).map { E2eFrameCodec.encrypt(payload, key).copyOfRange(0, E2eFrameCodec.NONCE_BYTES).toList() }

        assertEquals(16, nonces.toSet().size, "a nonce repeated within 16 frames")
        assertFalse(nonces.any { n -> n.all { it == 0.toByte() } }, "an all-zero nonce")
    }
}
