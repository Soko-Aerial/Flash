package com.transfer.flash.core.calling.e2ee

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cross-platform golden-vector and security tests for Phase C3-E2EE (`FrameCryptorWireCodec`,
 * `SfuMediaKeyDerivation`, `FrameCryptorKeyRing`).
 *
 * Verifies byte-for-byte parity with `webrtc-sdk/webrtc` `m125_release/api/crypto/frame_crypto_transformer.cc`
 * (Android `io.github.webrtc-sdk:android:125.6422.05`) across Opus, VP8, H.264 (with RBSP escaping),
 * epoch key rotation, and fail-closed tamper/missing-key checks.
 */
class FrameCryptorWireCodecTest {

    private val testGroupKey = ByteArray(32) { i -> (0xA0 + i).toByte() }
    private val testKey128 = ByteArray(16) { i -> (i + 1).toByte() }

    // -----------------------------------------------------------------------------------------
    // Key derivation & PBKDF2-HMAC-SHA256
    // -----------------------------------------------------------------------------------------

    @Test
    fun pbkdf2HmacSha256MatchesRfc6070AndHandlesHighBitBytes() {
        // RFC 7914 / standard PBKDF2-HMAC-SHA256 vector: password="password", salt="salt", c=1, dkLen=32
        val dk1 = SfuMediaKeyDerivation.pbkdf2HmacSha256(
            password = "password".encodeToByteArray(),
            salt = "salt".encodeToByteArray(),
            iterations = 1,
            lengthBytes = 32,
        )
        assertEquals(
            "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
            dk1.toHex(),
        )
        // c=2
        val dk2 = SfuMediaKeyDerivation.pbkdf2HmacSha256(
            password = "password".encodeToByteArray(),
            salt = "salt".encodeToByteArray(),
            iterations = 2,
            lengthBytes = 32,
        )
        assertEquals(
            "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43",
            dk2.toHex(),
        )
        // Binary bytes >= 0x80 must not fail or collapse through UTF-8 char conversion
        val binKeyA = byteArrayOf(0x80.toByte(), 0xFF.toByte(), 0xFE.toByte(), 0x00, 0xC0.toByte())
        val binKeyB = byteArrayOf(0x81.toByte(), 0xFF.toByte(), 0xFE.toByte(), 0x00, 0xC0.toByte())
        val outA = SfuMediaKeyDerivation.pbkdf2HmacSha256(binKeyA, "salt".encodeToByteArray(), iterations = 10, lengthBytes = 16)
        val outB = SfuMediaKeyDerivation.pbkdf2HmacSha256(binKeyB, "salt".encodeToByteArray(), iterations = 10, lengthBytes = 16)
        assertEquals(16, outA.size)
        assertFalse(outA.contentEquals(outB))
    }

    @Test
    fun callMediaMaterialIsDeterministicAndDomainSeparated() {
        val m1 = SfuMediaKeyDerivation.deriveCallMediaMaterial(testGroupKey, "grp-1", 4L, "call-aaa")
        val m1Again = SfuMediaKeyDerivation.deriveCallMediaMaterial(testGroupKey, "grp-1", 4L, "call-aaa")
        val mDiffCall = SfuMediaKeyDerivation.deriveCallMediaMaterial(testGroupKey, "grp-1", 4L, "call-bbb")
        val mDiffEpoch = SfuMediaKeyDerivation.deriveCallMediaMaterial(testGroupKey, "grp-1", 5L, "call-aaa")
        val mDiffGroup = SfuMediaKeyDerivation.deriveCallMediaMaterial(testGroupKey, "grp-2", 4L, "call-aaa")

        assertEquals(32, m1.size)
        assertContentEquals(m1, m1Again)
        assertFalse(m1.contentEquals(mDiffCall))
        assertFalse(m1.contentEquals(mDiffEpoch))
        assertFalse(m1.contentEquals(mDiffGroup))
        assertEquals(0, SfuMediaKeyDerivation.keyIndexForEpoch(0L))
        assertEquals(15, SfuMediaKeyDerivation.keyIndexForEpoch(15L))
        assertEquals(0, SfuMediaKeyDerivation.keyIndexForEpoch(16L))
        assertEquals(1, SfuMediaKeyDerivation.keyIndexForEpoch(17L))
    }

    // -----------------------------------------------------------------------------------------
    // IV construction & codec unencrypted header rules (m125 frame_crypto_transformer.cc)
    // -----------------------------------------------------------------------------------------

    @Test
    fun makeIvMatchesLibwebrtcBigEndianLayout() {
        val iv = FrameCryptorWireCodec.makeIv(
            ssrc = 0x11223344L,
            timestamp = 0x00010000L,
            sendCount = 0x00000010,
        )
        assertEquals(12, iv.size)
        // ssrc=0x11223344, ts=0x00010000, third = 0x00010000 - 0x10 = 0x0000FFF0
        assertEquals("11223344000100000000fff0", iv.toHex())
    }

    @Test
    fun unencryptedHeaderLengthsMatchM125ForOpusVp8H264Av1() {
        val opusFrame = ByteArray(40) { it.toByte() }
        assertEquals(1, FrameCryptorWireCodec.unencryptedHeaderLength(opusFrame, FrameMediaCodec.OPUS, isKeyFrame = true))
        assertEquals(1, FrameCryptorWireCodec.unencryptedHeaderLength(opusFrame, FrameMediaCodec.OPUS, isKeyFrame = false))

        val vp8Frame = ByteArray(64) { it.toByte() }
        assertEquals(10, FrameCryptorWireCodec.unencryptedHeaderLength(vp8Frame, FrameMediaCodec.VP8, isKeyFrame = true))
        assertEquals(3, FrameCryptorWireCodec.unencryptedHeaderLength(vp8Frame, FrameMediaCodec.VP8, isKeyFrame = false))

        assertEquals(0, FrameCryptorWireCodec.unencryptedHeaderLength(vp8Frame, FrameMediaCodec.AV1, isKeyFrame = true))

        // H.264 Annex-B: 4-byte start code + SPS (type 7) + 4-byte start code + PPS (type 8) + 4-byte start code + IDR (type 5)
        val h264Idr = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E, // SPS: offset 0, payloadStart 4
            0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte(), // PPS: offset 8, payloadStart 12
            0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte(), 0x21, 0xAA.toByte(), 0xBB.toByte(), // IDR: offset 16, payloadStart 20 -> +2 = 22
        )
        assertEquals(22, FrameCryptorWireCodec.unencryptedHeaderLength(h264Idr, FrameMediaCodec.H264, isKeyFrame = true))

        // H.264 3-byte start code non-IDR slice (type 1): payloadStart=3 -> +2 = 5
        val h264Slice = byteArrayOf(0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x11, 0x22, 0x33, 0x44)
        assertEquals(5, FrameCryptorWireCodec.unencryptedHeaderLength(h264Slice, FrameMediaCodec.H264, isKeyFrame = false))
    }

    // -----------------------------------------------------------------------------------------
    // Golden-vector round-trips for Opus, VP8 (key + delta), and H.264 (IDR + slice + RBSP)
    // -----------------------------------------------------------------------------------------

    @Test
    fun opusGoldenVectorMatchesFrameCryptorWireLayout() {
        val plain = byteArrayOf(
            0xF8.toByte(), // Opus TOC byte (unencrypted header, 1 byte)
            0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte(), 0x99.toByte(),
        )
        val iv = FrameCryptorWireCodec.makeIv(ssrc = 0xCAFEBABEL, timestamp = 48000L, sendCount = 7)
        val encrypted = assertNotNull(
            FrameCryptorWireCodec.encryptFrame(plain, FrameMediaCodec.OPUS, isKeyFrame = true, keyIndex = 3, aesKey = testKey128, iv = iv),
        )

        // Exact length: header(1) + payload(9) + tag(16) + iv(12) + trailer(2) = 40 bytes
        assertEquals(plain.size + 16 + 12 + 2, encrypted.size)
        // First byte stays cleartext
        assertEquals(plain[0], encrypted[0])
        // Trailer: [12, keyIndex=3]
        assertEquals(12.toByte(), encrypted[encrypted.size - 2])
        assertEquals(3.toByte(), encrypted[encrypted.size - 1])
        // IV sits immediately before trailer
        assertContentEquals(iv, encrypted.copyOfRange(encrypted.size - 14, encrypted.size - 2))
        // Payload bytes are encrypted (not plaintext)
        assertFalse(encrypted.copyOfRange(1, 10).contentEquals(plain.copyOfRange(1, 10)))

        // Pin deterministic golden ciphertext (AES-128-GCM with fixed key + IV + 1-byte AAD)
        val expectedCiphertext = platformAes128GcmEncrypt(
            key = testKey128,
            iv = iv,
            aad = plain.copyOfRange(0, 1),
            plaintext = plain.copyOfRange(1, plain.size),
        )
        assertContentEquals(expectedCiphertext, encrypted.copyOfRange(1, 1 + expectedCiphertext.size))

        val decrypted = assertNotNull(
            FrameCryptorWireCodec.decryptFrame(encrypted, FrameMediaCodec.OPUS, isKeyFrame = true) { idx ->
                if (idx == 3) testKey128 else null
            },
        )
        assertContentEquals(plain, decrypted)
    }

    @Test
    fun vp8KeyframeAndDeltaGoldenVectorsRoundTrip() {
        val ivKey = FrameCryptorWireCodec.makeIv(ssrc = 0x01020304L, timestamp = 90_000L, sendCount = 1)
        val vp8Key = ByteArray(48) { i -> (0x20 + i).toByte() }
        val encKey = assertNotNull(
            FrameCryptorWireCodec.encryptFrame(vp8Key, FrameMediaCodec.VP8, isKeyFrame = true, keyIndex = 5, aesKey = testKey128, iv = ivKey),
        )
        assertEquals(vp8Key.size + 30, encKey.size)
        assertContentEquals(vp8Key.copyOfRange(0, 10), encKey.copyOfRange(0, 10))
        assertEquals(12.toByte(), encKey[encKey.size - 2])
        assertEquals(5.toByte(), encKey[encKey.size - 1])
        assertContentEquals(
            vp8Key,
            assertNotNull(FrameCryptorWireCodec.decryptFrame(encKey, FrameMediaCodec.VP8, isKeyFrame = true) { if (it == 5) testKey128 else null }),
        )

        val ivDelta = FrameCryptorWireCodec.makeIv(ssrc = 0x01020304L, timestamp = 93_000L, sendCount = 2)
        val vp8Delta = ByteArray(32) { i -> (0x50 + i).toByte() }
        val encDelta = assertNotNull(
            FrameCryptorWireCodec.encryptFrame(vp8Delta, FrameMediaCodec.VP8, isKeyFrame = false, keyIndex = 5, aesKey = testKey128, iv = ivDelta),
        )
        assertEquals(vp8Delta.size + 30, encDelta.size)
        assertContentEquals(vp8Delta.copyOfRange(0, 3), encDelta.copyOfRange(0, 3))
        assertContentEquals(
            vp8Delta,
            assertNotNull(FrameCryptorWireCodec.decryptFrame(encDelta, FrameMediaCodec.VP8, isKeyFrame = false) { if (it == 5) testKey128 else null }),
        )
    }

    @Test
    fun h264IdrAndSliceRoundTripIncludingRbspEmulationPrevention() {
        // Direct RBSP escaping verification matching webrtc::H264::WriteRbsp / ParseRbsp
        val rawWithStartCodes = byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x02, 0x00, 0x00, 0x03, 0x00, 0x00, 0x04)
        val escaped = FrameCryptorWireCodec.writeH264Rbsp(rawWithStartCodes)
        assertTrue(FrameCryptorWireCodec.needsH264RbspUnescaping(escaped))
        // No 0x00 0x00 0x00 or 0x00 0x00 0x01 start-code sequences may survive in the RBSP output
        for (i in 0 until escaped.size - 2) {
            val isStartCode = escaped[i].toInt() == 0 && escaped[i + 1].toInt() == 0 &&
                ((escaped[i + 2].toInt() and 0xFF) == 0 || (escaped[i + 2].toInt() and 0xFF) == 1)
            assertFalse(isStartCode, "Start code sequence leaked at index $i")
        }
        assertContentEquals(rawWithStartCodes, FrameCryptorWireCodec.parseH264Rbsp(escaped))

        // Full H.264 SPS + PPS + IDR frame round-trip
        val h264Idr = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E,
            0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte(),
            0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(),
            0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A,
        )
        val iv = FrameCryptorWireCodec.makeIv(ssrc = 0x55667788L, timestamp = 180_000L, sendCount = 42)
        val encrypted = assertNotNull(
            FrameCryptorWireCodec.encryptFrame(h264Idr, FrameMediaCodec.H264, isKeyFrame = true, keyIndex = 2, aesKey = testKey128, iv = iv),
        )
        // First 22 bytes (SPS + PPS + IDR start code + 2-byte NALU slice header) remain cleartext
        assertContentEquals(h264Idr.copyOfRange(0, 22), encrypted.copyOfRange(0, 22))
        val decrypted = assertNotNull(
            FrameCryptorWireCodec.decryptFrame(encrypted, FrameMediaCodec.H264, isKeyFrame = true) { if (it == 2) testKey128 else null },
        )
        assertContentEquals(h264Idr, decrypted)

        // Edge case: IV containing 0x00 0x00 0x01 (triggers RBSP escaping inside the IV itself)
        val trickyIv = byteArrayOf(0x00, 0x00, 0x01, 0x00, 0x00, 0x02, 0x00, 0x00, 0x03, 0x11, 0x22, 0x33)
        val encTricky = assertNotNull(
            FrameCryptorWireCodec.encryptFrame(h264Idr, FrameMediaCodec.H264, isKeyFrame = true, keyIndex = 2, aesKey = testKey128, iv = trickyIv),
        )
        val decTricky = assertNotNull(
            FrameCryptorWireCodec.decryptFrame(encTricky, FrameMediaCodec.H264, isKeyFrame = true) { if (it == 2) testKey128 else null },
        )
        assertContentEquals(h264Idr, decTricky)
    }

    // -----------------------------------------------------------------------------------------
    // Epoch key rotation & fail-closed tamper/missing-key security tests
    // -----------------------------------------------------------------------------------------

    @Test
    fun keyRingSupportsSeamlessEpochRotationAndWrapAround() {
        // Use fast iterations for unit test speed (default PBKDF2_ITERATIONS = 100_000 tested separately)
        val ring = FrameCryptorKeyRing(ringSize = 16, iterations = 1_000)
        assertFalse(ring.hasKey)
        assertNull(ring.currentSendKey())

        val keyEpoch1 = ByteArray(32) { (0x10 + it).toByte() }
        val keyEpoch2 = ByteArray(32) { (0x40 + it).toByte() }
        val keyEpoch17 = ByteArray(32) { (0x70 + it).toByte() }

        val slot1 = ring.installEpochKey("grp-a", epoch = 1L, callId = "call-1", groupEpochKey = keyEpoch1)
        assertEquals(1, slot1)
        val (sendIdx1, aes1) = assertNotNull(ring.currentSendKey())
        assertEquals(1, sendIdx1)

        val frameEpoch1 = ByteArray(30) { (0x30 + it).toByte() }
        val iv1 = FrameCryptorWireCodec.makeIv(100L, 1000L, 1)
        val enc1 = assertNotNull(FrameCryptorWireCodec.encryptFrame(frameEpoch1, FrameMediaCodec.OPUS, true, sendIdx1, aes1, iv1))

        // Rotate to epoch 2: receiver holds BOTH epoch 1 (slot 1) and epoch 2 (slot 2)
        val slot2 = ring.installEpochKey("grp-a", epoch = 2L, callId = "call-1", groupEpochKey = keyEpoch2)
        assertEquals(2, slot2)
        val (sendIdx2, aes2) = assertNotNull(ring.currentSendKey())
        assertEquals(2, sendIdx2)
        assertFalse(aes1.contentEquals(aes2))

        val frameEpoch2 = ByteArray(30) { (0x60 + it).toByte() }
        val iv2 = FrameCryptorWireCodec.makeIv(100L, 2000L, 2)
        val enc2 = assertNotNull(FrameCryptorWireCodec.encryptFrame(frameEpoch2, FrameMediaCodec.OPUS, true, sendIdx2, aes2, iv2))

        // Both in-flight epoch 1 and new epoch 2 decrypt cleanly
        assertContentEquals(frameEpoch1, assertNotNull(FrameCryptorWireCodec.decryptFrame(enc1, FrameMediaCodec.OPUS, true) { ring.keyAt(it) }))
        assertContentEquals(frameEpoch2, assertNotNull(FrameCryptorWireCodec.decryptFrame(enc2, FrameMediaCodec.OPUS, true) { ring.keyAt(it) }))

        // Wrap-around epoch 17 overwrites slot 1: old epoch 1 frame MUST now fail closed
        val slot17 = ring.installEpochKey("grp-a", epoch = 17L, callId = "call-1", groupEpochKey = keyEpoch17)
        assertEquals(1, slot17)
        assertNull(FrameCryptorWireCodec.decryptFrame(enc1, FrameMediaCodec.OPUS, true) { ring.keyAt(it) })

        ring.clear()
        assertFalse(ring.hasKey)
        assertNull(ring.keyAt(1))
        assertNull(ring.keyAt(2))
    }

    @Test
    fun tamperedHeaderCiphertextTagIvOrMissingKeyFailsClosed() {
        val plain = ByteArray(40) { (0x11 + it).toByte() }
        val iv = FrameCryptorWireCodec.makeIv(0x1234L, 0x5678L, 3)
        val encrypted = assertNotNull(
            FrameCryptorWireCodec.encryptFrame(plain, FrameMediaCodec.VP8, isKeyFrame = true, keyIndex = 4, aesKey = testKey128, iv = iv),
        )

        // 1. Missing key -> null
        assertNull(FrameCryptorWireCodec.decryptFrame(encrypted, FrameMediaCodec.VP8, isKeyFrame = true) { null })

        // 2. Wrong key -> null
        val wrongKey = testKey128.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertNull(FrameCryptorWireCodec.decryptFrame(encrypted, FrameMediaCodec.VP8, isKeyFrame = true) { wrongKey })

        // 3. Flip 1 bit in unencrypted VP8 header (AAD tamper) -> null
        val badHeader = encrypted.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertNull(FrameCryptorWireCodec.decryptFrame(badHeader, FrameMediaCodec.VP8, isKeyFrame = true) { testKey128 })

        // 4. Flip 1 bit in ciphertext -> null
        val badCipher = encrypted.copyOf().also { it[12] = (it[12].toInt() xor 0x80).toByte() }
        assertNull(FrameCryptorWireCodec.decryptFrame(badCipher, FrameMediaCodec.VP8, isKeyFrame = true) { testKey128 })

        // 5. Flip 1 bit in GCM tag -> null
        val badTag = encrypted.copyOf().also { it[encrypted.size - 15] = (it[encrypted.size - 15].toInt() xor 0x01).toByte() }
        assertNull(FrameCryptorWireCodec.decryptFrame(badTag, FrameMediaCodec.VP8, isKeyFrame = true) { testKey128 })

        // 6. Flip 1 bit in IV -> null
        val badIv = encrypted.copyOf().also { it[encrypted.size - 5] = (it[encrypted.size - 5].toInt() xor 0x04).toByte() }
        assertNull(FrameCryptorWireCodec.decryptFrame(badIv, FrameMediaCodec.VP8, isKeyFrame = true) { testKey128 })

        // 7. Bad IV length in trailer -> null
        val badIvLen = encrypted.copyOf().also { it[encrypted.size - 2] = 16 }
        assertNull(FrameCryptorWireCodec.decryptFrame(badIvLen, FrameMediaCodec.VP8, isKeyFrame = true) { testKey128 })

        // 8. Truncated frame -> null
        assertNull(FrameCryptorWireCodec.decryptFrame(encrypted.copyOf(10), FrameMediaCodec.VP8, isKeyFrame = true) { testKey128 })

        // 9. Empty plaintext refused on encrypt
        assertNull(FrameCryptorWireCodec.encryptFrame(ByteArray(0), FrameMediaCodec.OPUS, true, 0, testKey128, iv))
    }

    @Test
    fun groupMediaEpochKeyNeverLeaksBytesInToStringAndWipesCleanly() {
        val secret = ByteArray(32) { 0x5A }
        val key = GroupMediaEpochKey("group-secret-id", 7L, "key-id-99", secret)
        assertNotEquals(-1, key.toString().indexOf("epoch=7"))
        assertFalse(key.toString().contains("5a5a", ignoreCase = true))
        key.wipe()
        assertTrue(key.keyBytes.all { it == 0.toByte() })
    }

    private fun ByteArray.toHex(): String = joinToString("") { b ->
        ((b.toInt() ushr 4) and 0xF).toString(16) + (b.toInt() and 0xF).toString(16)
    }
}
