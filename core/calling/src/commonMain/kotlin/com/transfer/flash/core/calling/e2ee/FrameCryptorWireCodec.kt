package com.transfer.flash.core.calling.e2ee

import com.transfer.flash.core.calling.PlatformMonitor

/**
 * Media codec families handled by WebRTC FrameCryptor (`frame_crypto_transformer.cc:126-173`).
 */
public enum class FrameMediaCodec {
    OPUS,
    VP8,
    H264,
    AV1,
    ;

    public companion object {
        /** Maps a WebRTC MIME type (e.g. `"video/VP8"`, `"video/H264"`, `"audio/opus"`) to [FrameMediaCodec]. */
        public fun fromMimeType(mimeType: String?, isAudio: Boolean): FrameMediaCodec {
            if (isAudio) return OPUS
            val norm = mimeType?.trim()?.uppercase().orEmpty()
            return when {
                "H264" in norm -> H264
                "VP8" in norm -> VP8
                "AV1" in norm -> AV1
                else -> VP8
            }
        }
    }
}

/**
 * Thread-safe key ring for Desktop `RTCEncodedFrameTransformer` matching `ParticipantKeyHandler`
 * in `webrtc-sdk/webrtc` `m125_release/api/crypto/frame_crypto_transformer.h`.
 */
public class FrameCryptorKeyRing(
    public val ringSize: Int = SfuMediaKeyDerivation.KEY_RING_SIZE,
    salt: ByteArray = SfuMediaKeyDerivation.ratchetSalt(),
    private val iterations: Int = SfuMediaKeyDerivation.PBKDF2_ITERATIONS,
) {
    private val monitor = PlatformMonitor()
    private val ratchetSalt = salt.copyOf()
    private val keys: Array<ByteArray?> = arrayOfNulls(ringSize.coerceIn(1, MAX_RING_SIZE))
    private var activeIndex: Int? = null

    init {
        require(ringSize in 1..MAX_RING_SIZE) { "ringSize must be in 1..$MAX_RING_SIZE" }
    }

    /** Installs raw material at `keyIndex % ringSize`, deriving the AES-128-GCM key with PBKDF2-HMAC-SHA256. */
    public fun setSharedKey(keyIndex: Int, rawMaterial: ByteArray): Int {
        val rem = keyIndex % keys.size
        val slot = if (rem < 0) rem + keys.size else rem
        val derived = SfuMediaKeyDerivation.deriveFrameAesKey(rawMaterial, ratchetSalt, iterations)
        return monitor.withLock {
            keys[slot]?.fill(0)
            keys[slot] = derived
            activeIndex = slot
            slot
        }
    }

    /** Installs a `GROUP_SEALED_V1` epoch key for `(groupId, epoch, callId)` and makes it the active send key. */
    public fun installEpochKey(groupId: String, epoch: Long, callId: String, groupEpochKey: ByteArray): Int {
        val material = SfuMediaKeyDerivation.deriveCallMediaMaterial(groupEpochKey, groupId, epoch, callId)
        val slot = SfuMediaKeyDerivation.keyIndexForEpoch(epoch)
        try {
            return setSharedKey(slot, material)
        } finally {
            material.fill(0)
        }
    }

    /** Returns `(activeKeyIndex, copyOfAesKey)` for outgoing encryption, or null if no key is loaded (fail-closed). */
    public fun currentSendKey(): Pair<Int, ByteArray>? = monitor.withLock {
        val idx = activeIndex ?: return@withLock null
        val key = keys[idx] ?: return@withLock null
        idx to key.copyOf()
    }

    /** Returns a copy of the AES-128-GCM key at [keyIndex], or null if absent (fail-closed). */
    public fun keyAt(keyIndex: Int): ByteArray? = monitor.withLock {
        if (keyIndex !in keys.indices) return@withLock null
        keys[keyIndex]?.copyOf()
    }

    public val hasKey: Boolean
        get() = monitor.withLock { activeIndex != null && keys[activeIndex!!] != null }

    public val currentKeyIndex: Int?
        get() = monitor.withLock { activeIndex }

    /** Zeroes all stored AES keys and clears the ring. */
    public fun clear(): Unit = monitor.withLock {
        for (i in keys.indices) {
            keys[i]?.fill(0)
            keys[i] = null
        }
        activeIndex = null
    }

    public companion object {
        public const val MAX_RING_SIZE: Int = 255
    }
}

/**
 * Pure wire-format implementation of WebRTC FrameCryptor AES-128-GCM, matching Android
 * `io.github.webrtc-sdk:android:125.6422.05` (`webrtc-sdk/webrtc` `m125_release/api/crypto/frame_crypto_transformer.cc`
 * and `common_video/h264/h264_common.cc`) byte-for-byte.
 *
 * Wire layout:
 * - Non-H.264 (Opus, VP8, AV1): `frameHeader[U] || ciphertext || gcmTag[16] || iv[12] || 0x0C || keyIndex`
 * - H.264: `frameHeader[U] || H264::WriteRbsp(ciphertext || gcmTag[16] || iv[12] || 0x0C || keyIndex)`
 * - AAD: `frameHeader[0 until U]`
 * - Unencrypted prefix `U`:
 *   - Opus: `1`
 *   - VP8: `10` (keyframe), `3` (delta)
 *   - H.264: `first(IDR | Slice).payloadStartOffset + 2`, or `0` if no slice NALU is present
 *   - AV1: `0`
 *
 * All error paths fail closed by returning `null` (caller drops the frame; never passes cleartext).
 */
public object FrameCryptorWireCodec {
    public const val IV_SIZE: Int = 12
    public const val GCM_TAG_SIZE: Int = 16
    public const val TRAILER_SIZE: Int = 2
    public const val AES_128_KEY_SIZE: Int = 16
    private const val H264_NALU_TYPE_SLICE: Int = 1
    private const val H264_NALU_TYPE_IDR: Int = 5
    private const val H264_NALU_TYPE_MASK: Int = 0x1F

    /** Annex B NALU index matching `webrtc::H264::NaluIndex`. */
    public data class H264NaluIndex(
        public val startOffset: Int,
        public val payloadStartOffset: Int,
        public val payloadSize: Int,
    )

    /**
     * Exact port of `webrtc::H264::FindNaluIndices` (`common_video/h264/h264_common.cc:20-63`).
     */
    public fun findH264NaluIndices(buffer: ByteArray): List<H264NaluIndex> {
        if (buffer.size < 3) return emptyList()
        val raw = ArrayList<IntArray>(4) // [startOffset, payloadStartOffset, payloadSize]
        val end = buffer.size - 3
        var i = 0
        while (i < end) {
            val b2 = buffer[i + 2].toInt() and 0xFF
            when {
                b2 > 1 -> i += 3
                b2 == 1 -> {
                    if (buffer[i + 1].toInt() == 0 && buffer[i].toInt() == 0) {
                        var startOffset = i
                        if (startOffset > 0 && buffer[startOffset - 1].toInt() == 0) {
                            startOffset--
                        }
                        if (raw.isNotEmpty()) {
                            val prev = raw[raw.lastIndex]
                            prev[2] = startOffset - prev[1]
                        }
                        raw += intArrayOf(startOffset, i + 3, 0)
                    }
                    i += 3
                }
                else -> i++
            }
        }
        if (raw.isNotEmpty()) {
            val last = raw[raw.lastIndex]
            last[2] = buffer.size - last[1]
        }
        return raw.map { H264NaluIndex(it[0], it[1], it[2]) }
    }

    /**
     * Exact port of `get_unencrypted_bytes` (`frame_crypto_transformer.cc:126-173`).
     */
    public fun unencryptedHeaderLength(
        data: ByteArray,
        codec: FrameMediaCodec,
        isKeyFrame: Boolean,
    ): Int {
        val raw = when (codec) {
            FrameMediaCodec.OPUS -> 1
            FrameMediaCodec.AV1 -> 0
            FrameMediaCodec.VP8 -> if (isKeyFrame) 10 else 3
            FrameMediaCodec.H264 -> {
                var headerBytes = 0
                for (nalu in findH264NaluIndices(data)) {
                    if (nalu.payloadStartOffset >= data.size) continue
                    val naluType = data[nalu.payloadStartOffset].toInt() and H264_NALU_TYPE_MASK
                    if (naluType == H264_NALU_TYPE_IDR || naluType == H264_NALU_TYPE_SLICE) {
                        // Upstream stores unencrypted_bytes in uint8_t; clamp safely to data.size.
                        headerBytes = (nalu.payloadStartOffset + 2) and 0xFF
                        break
                    }
                }
                headerBytes
            }
        }
        return raw.coerceIn(0, data.size)
    }

    /**
     * Exact port of `webrtc::H264::WriteRbsp` (`common_video/h264/h264_common.cc:92-113`).
     */
    public fun writeH264Rbsp(bytes: ByteArray): ByteArray {
        val out = ArrayList<Byte>(bytes.size + 8)
        var consecutiveZeros = 0
        for (b in bytes) {
            val ub = b.toInt() and 0xFF
            if (ub <= 0x03 && consecutiveZeros >= 2) {
                out.add(0x03.toByte())
                consecutiveZeros = 0
            }
            out.add(b)
            if (ub == 0) consecutiveZeros++ else consecutiveZeros = 0
        }
        return out.toByteArray()
    }

    /**
     * Exact port of `webrtc::H264::ParseRbsp` (`common_video/h264/h264_common.cc:69-90`).
     */
    public fun parseH264Rbsp(bytes: ByteArray): ByteArray {
        val out = ByteArray(bytes.size)
        var outLen = 0
        var i = 0
        while (i < bytes.size) {
            if (bytes.size - i >= 3 &&
                bytes[i].toInt() == 0 &&
                bytes[i + 1].toInt() == 0 &&
                (bytes[i + 2].toInt() and 0xFF) == 3
            ) {
                out[outLen++] = bytes[i++]
                out[outLen++] = bytes[i++]
                i++ // skip 0x03 emulation prevention byte
            } else {
                out[outLen++] = bytes[i++]
            }
        }
        return if (outLen == out.size) out else out.copyOf(outLen)
    }

    /** Exact port of `NeedsRbspUnescaping` (`frame_crypto_transformer.cc:99-105`). */
    public fun needsH264RbspUnescaping(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        for (i in 0 until bytes.size - 3) {
            if (bytes[i].toInt() == 0 && bytes[i + 1].toInt() == 0 && (bytes[i + 2].toInt() and 0xFF) == 3) {
                return true
            }
        }
        return false
    }

    /**
     * Exact port of `FrameCryptorTransformer::makeIv` (`frame_crypto_transformer.cc:665-682`).
     * Writes three big-endian 32-bit unsigned integers: `ssrc`, `timestamp`, `timestamp - (sendCount % 0xFFFF)`.
     */
    public fun makeIv(ssrc: Long, timestamp: Long, sendCount: Int): ByteArray {
        val ssrc32 = ssrc and 0xFFFFFFFFL
        val ts32 = timestamp and 0xFFFFFFFFL
        val countMod = (sendCount.toLong() and 0xFFFFFFFFL) % 0xFFFFL
        val third32 = (ts32 - countMod) and 0xFFFFFFFFL
        val iv = ByteArray(IV_SIZE)
        writeUInt32Be(iv, 0, ssrc32)
        writeUInt32Be(iv, 4, ts32)
        writeUInt32Be(iv, 8, third32)
        return iv
    }

    /**
     * Encrypts [plainFrame] using AES-128-GCM in exact `FrameCryptor` wire format.
     * Returns `null` on invalid inputs (fail-closed).
     */
    public fun encryptFrame(
        plainFrame: ByteArray,
        codec: FrameMediaCodec,
        isKeyFrame: Boolean,
        keyIndex: Int,
        aesKey: ByteArray,
        iv: ByteArray,
    ): ByteArray? {
        if (plainFrame.isEmpty()) return null
        if (aesKey.size != AES_128_KEY_SIZE || iv.size != IV_SIZE) return null
        if (keyIndex !in 0..255) return null

        val unencryptedBytes = unencryptedHeaderLength(plainFrame, codec, isKeyFrame)
        val frameHeader = plainFrame.copyOfRange(0, unencryptedBytes)
        val payload = plainFrame.copyOfRange(unencryptedBytes, plainFrame.size)

        val encryptedPayload = try {
            platformAes128GcmEncrypt(aesKey, iv, frameHeader, payload)
        } catch (_: Throwable) {
            return null
        }

        val dataWithoutHeader = ByteArray(encryptedPayload.size + IV_SIZE + TRAILER_SIZE)
        encryptedPayload.copyInto(dataWithoutHeader, destinationOffset = 0)
        iv.copyInto(dataWithoutHeader, destinationOffset = encryptedPayload.size)
        dataWithoutHeader[encryptedPayload.size + IV_SIZE] = IV_SIZE.toByte()
        dataWithoutHeader[encryptedPayload.size + IV_SIZE + 1] = keyIndex.toByte()

        val encodedBody = if (codec == FrameMediaCodec.H264) {
            writeH264Rbsp(dataWithoutHeader)
        } else {
            dataWithoutHeader
        }

        val out = ByteArray(frameHeader.size + encodedBody.size)
        frameHeader.copyInto(out, destinationOffset = 0)
        encodedBody.copyInto(out, destinationOffset = frameHeader.size)
        return out
    }

    /**
     * Decrypts [encryptedFrame] in exact `FrameCryptor` wire format.
     * Returns `null` on missing key, bad IV length, truncated frame, or GCM authentication failure (fail-closed).
     */
    public fun decryptFrame(
        encryptedFrame: ByteArray,
        codec: FrameMediaCodec,
        isKeyFrame: Boolean,
        keyLookup: (keyIndex: Int) -> ByteArray?,
    ): ByteArray? {
        val minOverhead = GCM_TAG_SIZE + IV_SIZE + TRAILER_SIZE
        if (encryptedFrame.size < minOverhead) return null

        val unencryptedBytes = unencryptedHeaderLength(encryptedFrame, codec, isKeyFrame)
        if (encryptedFrame.size < unencryptedBytes + minOverhead) return null

        val frameHeader = encryptedFrame.copyOfRange(0, unencryptedBytes)
        val rawBody = encryptedFrame.copyOfRange(unencryptedBytes, encryptedFrame.size)

        // Primary path: exact m125 decryptFrame order (read trailer + IV from tail, then RBSP-unescape body for H.264).
        val unescapedBody = if (codec == FrameMediaCodec.H264 && needsH264RbspUnescaping(rawBody)) {
            parseH264Rbsp(rawBody)
        } else {
            rawBody
        }
        if (unescapedBody.size < minOverhead) return null

        val rawIvLen = encryptedFrame[encryptedFrame.size - 2].toInt() and 0xFF
        val rawKeyIndex = encryptedFrame[encryptedFrame.size - 1].toInt() and 0xFF
        if (rawIvLen == IV_SIZE) {
            val rawIv = encryptedFrame.copyOfRange(
                encryptedFrame.size - TRAILER_SIZE - IV_SIZE,
                encryptedFrame.size - TRAILER_SIZE,
            )
            val encryptedPayload = unescapedBody.copyOfRange(0, unescapedBody.size - IV_SIZE - TRAILER_SIZE)
            val key = keyLookup(rawKeyIndex)
            if (key != null && key.size == AES_128_KEY_SIZE) {
                val plainPayload = platformAes128GcmDecrypt(key, rawIv, frameHeader, encryptedPayload)
                if (plainPayload != null) {
                    return concat(frameHeader, plainPayload)
                }
            }
        }

        // H.264 edge-case fallback: if WriteRbsp inserted 0x03 inside the IV/trailer tail itself,
        // read trailer & IV from the unescaped body so decryption succeeds cleanly.
        if (codec == FrameMediaCodec.H264 && unescapedBody !== rawBody) {
            val unescIvLen = unescapedBody[unescapedBody.size - 2].toInt() and 0xFF
            val unescKeyIndex = unescapedBody[unescapedBody.size - 1].toInt() and 0xFF
            if (unescIvLen == IV_SIZE) {
                val unescIv = unescapedBody.copyOfRange(
                    unescapedBody.size - TRAILER_SIZE - IV_SIZE,
                    unescapedBody.size - TRAILER_SIZE,
                )
                val encryptedPayload = unescapedBody.copyOfRange(0, unescapedBody.size - IV_SIZE - TRAILER_SIZE)
                val key = keyLookup(unescKeyIndex)
                if (key != null && key.size == AES_128_KEY_SIZE) {
                    val plainPayload = platformAes128GcmDecrypt(key, unescIv, frameHeader, encryptedPayload)
                    if (plainPayload != null) {
                        return concat(frameHeader, plainPayload)
                    }
                }
            }
        }

        return null
    }

    private fun concat(a: ByteArray, b: ByteArray): ByteArray {
        val out = ByteArray(a.size + b.size)
        a.copyInto(out, destinationOffset = 0)
        b.copyInto(out, destinationOffset = a.size)
        return out
    }

    private fun writeUInt32Be(dst: ByteArray, offset: Int, value: Long) {
        dst[offset] = ((value ushr 24) and 0xFFL).toByte()
        dst[offset + 1] = ((value ushr 16) and 0xFFL).toByte()
        dst[offset + 2] = ((value ushr 8) and 0xFFL).toByte()
        dst[offset + 3] = (value and 0xFFL).toByte()
    }
}
