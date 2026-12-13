package com.transfer.flash.core.calling.e2ee

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Epoch key material supplied from the group's `GROUP_SEALED_V1` key state for mandatory SFU
 * media end-to-end encryption (Phase C3-E2EE, OD-2, ADR-398).
 *
 * The raw bytes are defensively copied on construction and read, and are never included in [toString].
 */
public class GroupMediaEpochKey(
    public val groupId: String,
    public val epoch: Long,
    public val keyId: String,
    keyBytes: ByteArray,
) {
    private val _keyBytes: ByteArray = keyBytes.copyOf()

    init {
        require(groupId.isNotBlank()) { "groupId must not be blank" }
        require(epoch >= 0L) { "epoch must be non-negative" }
        require(_keyBytes.size >= MIN_KEY_BYTES) { "group epoch key must be at least $MIN_KEY_BYTES bytes" }
    }

    public val keyBytes: ByteArray
        get() = _keyBytes.copyOf()

    public fun wipe() {
        _keyBytes.fill(0)
    }

    override fun toString(): String = "GroupMediaEpochKey(groupId=${groupId.take(8)}, epoch=$epoch, keyId=${keyId.take(8)})"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GroupMediaEpochKey) return false
        return groupId == other.groupId &&
            epoch == other.epoch &&
            keyId == other.keyId &&
            _keyBytes.contentEquals(other._keyBytes)
    }

    override fun hashCode(): Int {
        var result = groupId.hashCode()
        result = 31 * result + epoch.hashCode()
        result = 31 * result + keyId.hashCode()
        result = 31 * result + _keyBytes.contentHashCode()
        return result
    }

    public companion object {
        public const val MIN_KEY_BYTES: Int = 16
    }
}

/**
 * Port supplied by the host (bridged to `HubGroupE2eeCoordinator` / `GroupEpochKeyStore`) so `:core:calling`
 * can obtain `GROUP_SEALED_V1` epoch keys without depending on `:core:messaging` or `:core:security`.
 */
public interface GroupMediaKeyProvider {
    /** Returns the current canonical epoch key for [groupId], or null when none exists (SFU fails closed). */
    public suspend fun currentKey(groupId: String): GroupMediaEpochKey?

    /** Emits updated epoch keys whenever [groupId] rotates epochs mid-call (member join/leave). */
    public fun epochKeys(groupId: String): Flow<GroupMediaEpochKey> = emptyFlow()
}

/**
 * Key derivation for WebRTC FrameCryptor over Cloudflare SFU (Phase C3-E2EE, ADR-398).
 *
 * Matches `webrtc-sdk/webrtc` `m125_release/api/crypto/frame_crypto_transformer.cc` (Android
 * `io.github.webrtc-sdk:android:125.6422.05`) byte-for-byte:
 * 1. Call-scoped raw material: `HMAC-SHA256(groupEpochKey, "flash-sfu-e2ee-v1|<groupId>|<epoch>|<callId>")` (32 bytes).
 * 2. Ring slot: `keyIndex = floorMod(epoch, 16)` in `0..15` (`DEFAULT_KEYRING_SIZE = 16`).
 * 3. Frame encryption key inside libwebrtc `ParticipantKeyHandler::SetKeyFromMaterial` / Desktop key ring:
 *    `PBKDF2-HMAC-SHA256(password = callMediaMaterial, salt = RATCHET_SALT, iterations = 100_000, dkLen = 16)` -> AES-128-GCM key.
 */
public object SfuMediaKeyDerivation {
    public const val KEY_RING_SIZE: Int = 16
    public const val PBKDF2_ITERATIONS: Int = 100_000
    public const val AES_KEY_BYTES: Int = 16
    public const val DOMAIN_PREFIX: String = "flash-sfu-e2ee-v1"
    public const val RATCHET_SALT_ASCII: String = "FlashSfuE2eeSaltV1"

    public fun ratchetSalt(): ByteArray = RATCHET_SALT_ASCII.encodeToByteArray()

    public fun keyIndexForEpoch(epoch: Long): Int {
        val rem = (epoch % KEY_RING_SIZE).toInt()
        return if (rem < 0) rem + KEY_RING_SIZE else rem
    }

    /**
     * Derives the 32-byte call-scoped material passed to `FrameCryptorKeyProvider.setSharedKey(keyIndex, material)`
     * on Android and to [FrameCryptorKeyRing.setSharedKey] on Desktop.
     */
    public fun deriveCallMediaMaterial(
        groupEpochKey: ByteArray,
        groupId: String,
        epoch: Long,
        callId: String,
    ): ByteArray {
        require(groupEpochKey.size >= GroupMediaEpochKey.MIN_KEY_BYTES) {
            "groupEpochKey must be at least ${GroupMediaEpochKey.MIN_KEY_BYTES} bytes"
        }
        require(groupId.isNotBlank()) { "groupId must not be blank" }
        require(callId.isNotBlank()) { "callId must not be blank" }
        val info = "$DOMAIN_PREFIX|$groupId|$epoch|$callId".encodeToByteArray()
        return platformHmacSha256(groupEpochKey, info)
    }

    /**
     * Exact RFC 2898 PBKDF2-HMAC-SHA256 over raw byte arrays (no UTF-8 char[] conversion), matching
     * BoringSSL `PKCS5_PBKDF2_HMAC` in `frame_crypto_transformer.cc:182`.
     */
    public fun pbkdf2HmacSha256(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int = PBKDF2_ITERATIONS,
        lengthBytes: Int = AES_KEY_BYTES,
    ): ByteArray {
        require(iterations > 0) { "iterations must be positive" }
        require(lengthBytes > 0) { "lengthBytes must be positive" }
        val hashLen = 32
        val blocks = (lengthBytes + hashLen - 1) / hashLen
        val out = ByteArray(blocks * hashLen)
        val saltBlock = ByteArray(salt.size + 4)
        salt.copyInto(saltBlock, destinationOffset = 0)
        for (blockIndex in 1..blocks) {
            saltBlock[salt.size] = (blockIndex ushr 24).toByte()
            saltBlock[salt.size + 1] = (blockIndex ushr 16).toByte()
            saltBlock[salt.size + 2] = (blockIndex ushr 8).toByte()
            saltBlock[salt.size + 3] = blockIndex.toByte()
            var u = platformHmacSha256(password, saltBlock)
            val t = u.copyOf()
            for (iter in 2..iterations) {
                u = platformHmacSha256(password, u)
                for (i in 0 until hashLen) {
                    t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
                }
            }
            t.copyInto(out, destinationOffset = (blockIndex - 1) * hashLen)
        }
        return if (out.size == lengthBytes) out else out.copyOf(lengthBytes)
    }

    /** Derives the 16-byte AES-128-GCM frame encryption key from [callMediaMaterial]. */
    public fun deriveFrameAesKey(
        callMediaMaterial: ByteArray,
        salt: ByteArray = ratchetSalt(),
        iterations: Int = PBKDF2_ITERATIONS,
    ): ByteArray = pbkdf2HmacSha256(callMediaMaterial, salt, iterations, AES_KEY_BYTES)
}

internal expect fun platformHmacSha256(key: ByteArray, data: ByteArray): ByteArray

internal expect fun platformAes128GcmEncrypt(
    key: ByteArray,
    iv: ByteArray,
    aad: ByteArray,
    plaintext: ByteArray,
): ByteArray

internal expect fun platformAes128GcmDecrypt(
    key: ByteArray,
    iv: ByteArray,
    aad: ByteArray,
    ciphertextWithTag: ByteArray,
): ByteArray?
