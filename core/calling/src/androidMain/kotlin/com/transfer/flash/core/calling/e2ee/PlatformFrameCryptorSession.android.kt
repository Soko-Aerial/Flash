@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.calling.e2ee

import com.shepeliev.webrtckmp.MediaStreamTrackKind
import com.shepeliev.webrtckmp.RtpReceiver
import com.shepeliev.webrtckmp.RtpSender
import com.shepeliev.webrtckmp.WebRtc
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashProbe
import org.webrtc.FrameCryptor
import org.webrtc.FrameCryptorAlgorithm
import org.webrtc.FrameCryptorFactory
import org.webrtc.FrameCryptorKeyProvider
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal actual fun platformHmacSha256(key: ByteArray, data: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    return mac.doFinal(data)
}

internal actual fun platformAes128GcmEncrypt(
    key: ByteArray,
    iv: ByteArray,
    aad: ByteArray,
    plaintext: ByteArray,
): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
    if (aad.isNotEmpty()) cipher.updateAAD(aad)
    return cipher.doFinal(plaintext)
}

internal actual fun platformAes128GcmDecrypt(
    key: ByteArray,
    iv: ByteArray,
    aad: ByteArray,
    ciphertextWithTag: ByteArray,
): ByteArray? = try {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
    if (aad.isNotEmpty()) cipher.updateAAD(aad)
    cipher.doFinal(ciphertextWithTag)
} catch (_: Throwable) {
    null
}

/**
 * Android native WebRTC FrameCryptor binding (`io.github.webrtc-sdk:android:125.6422.05`).
 *
 * Uses `sharedKey = true`, `ratchetWindowSize = 0`, empty `uncryptedMagicBytes` (no cleartext bypass),
 * `keyRingSize = 16`, and `discardFrameWhenCryptorNotReady = true` (strict fail-closed per OD-2).
 */
public actual class PlatformFrameCryptorSession actual constructor(
    private val callId: String,
    private val groupId: String,
) {
    private val lock = Any()
    private val senderCryptors = ArrayList<FrameCryptor>()
    private val receiverCryptors = ArrayList<FrameCryptor>()
    private val pendingMaterial = LinkedHashMap<Int, ByteArray>()
    private var keyProvider: FrameCryptorKeyProvider? = null
    private var _activeKeyIndex: Int? = null
    private var disposed: Boolean = false

    public actual val hasKey: Boolean
        get() = synchronized(lock) { !disposed && _activeKeyIndex != null }

    public actual val activeKeyIndex: Int?
        get() = synchronized(lock) { if (disposed) null else _activeKeyIndex }

    public actual fun installEpochKey(epoch: Long, groupEpochKey: ByteArray): Int {
        val material = SfuMediaKeyDerivation.deriveCallMediaMaterial(groupEpochKey, groupId, epoch, callId)
        val slot = SfuMediaKeyDerivation.keyIndexForEpoch(epoch)
        synchronized(lock) {
            if (disposed) {
                material.fill(0)
                return slot
            }
            pendingMaterial[slot]?.fill(0)
            pendingMaterial[slot] = material.copyOf()
            keyProvider?.setSharedKey(slot, material)
            _activeKeyIndex = slot
            for (cryptor in senderCryptors) {
                runCatching {
                    cryptor.keyIndex = slot
                    cryptor.isEnabled = true
                }
            }
            for (cryptor in receiverCryptors) {
                runCatching { cryptor.isEnabled = true }
            }
        }
        material.fill(0)
        FlashProbe.emit(
            "call.e2ee",
            "call" to FlashProbe.short(callId),
            "op" to "key_install",
            "epoch" to epoch,
            "slot" to slot,
            "platform" to "android",
        )
        return slot
    }

    public actual fun attachSender(sender: RtpSender, participantId: String, kind: MediaStreamTrackKind) {
        synchronized(lock) {
            if (disposed) return
            val provider = ensureKeyProviderLocked()
            val cryptor = FrameCryptorFactory.createFrameCryptorForRtpSender(
                WebRtc.peerConnectionFactory,
                sender.android,
                participantId,
                FrameCryptorAlgorithm.AES_GCM,
                provider,
            )
            installObserver(cryptor, "send", kind)
            _activeKeyIndex?.let { cryptor.keyIndex = it }
            cryptor.isEnabled = true
            senderCryptors += cryptor
        }
    }

    public actual fun attachReceiver(receiver: RtpReceiver, participantId: String, kind: MediaStreamTrackKind) {
        synchronized(lock) {
            if (disposed) return
            val provider = ensureKeyProviderLocked()
            val cryptor = FrameCryptorFactory.createFrameCryptorForRtpReceiver(
                WebRtc.peerConnectionFactory,
                receiver.native,
                participantId,
                FrameCryptorAlgorithm.AES_GCM,
                provider,
            )
            installObserver(cryptor, "recv", kind)
            cryptor.isEnabled = true
            receiverCryptors += cryptor
        }
    }

    public actual fun detachAll() {
        val toDispose = ArrayList<FrameCryptor>()
        synchronized(lock) {
            toDispose.addAll(senderCryptors)
            toDispose.addAll(receiverCryptors)
            senderCryptors.clear()
            receiverCryptors.clear()
        }
        for (cryptor in toDispose) {
            runCatching {
                cryptor.setObserver(null)
                cryptor.isEnabled = false
                cryptor.dispose()
            }
        }
    }

    public actual fun dispose() {
        val providerToDispose: FrameCryptorKeyProvider?
        synchronized(lock) {
            if (disposed) return
            disposed = true
            _activeKeyIndex = null
            pendingMaterial.values.forEach { it.fill(0) }
            pendingMaterial.clear()
            providerToDispose = keyProvider
            keyProvider = null
        }
        detachAll()
        runCatching { providerToDispose?.dispose() }
    }

    private fun ensureKeyProviderLocked(): FrameCryptorKeyProvider {
        keyProvider?.let { return it }
        val created = FrameCryptorFactory.createFrameCryptorKeyProvider(
            /* sharedKey = */ true,
            /* ratchetSalt = */ SfuMediaKeyDerivation.ratchetSalt(),
            /* ratchetWindowSize = */ 0,
            /* uncryptedMagicBytes = */ ByteArray(0),
            /* failureTolerance = */ -1,
            /* keyRingSize = */ SfuMediaKeyDerivation.KEY_RING_SIZE,
            /* discardFrameWhenCryptorNotReady = */ true,
        )
        for ((slot, mat) in pendingMaterial) {
            created.setSharedKey(slot, mat)
        }
        keyProvider = created
        return created
    }

    private fun installObserver(cryptor: FrameCryptor, dir: String, kind: MediaStreamTrackKind) {
        cryptor.setObserver { participantId, state ->
            val mapped = when (state) {
                FrameCryptor.FrameCryptionState.NEW -> FrameE2eeState.NEW
                FrameCryptor.FrameCryptionState.OK -> FrameE2eeState.OK
                FrameCryptor.FrameCryptionState.MISSINGKEY -> FrameE2eeState.MISSING_KEY
                FrameCryptor.FrameCryptionState.ENCRYPTIONFAILED -> FrameE2eeState.ENCRYPTION_FAILED
                FrameCryptor.FrameCryptionState.DECRYPTIONFAILED -> FrameE2eeState.DECRYPTION_FAILED
                else -> FrameE2eeState.INTERNAL_ERROR
            }
            FlashLog.i("SFU_E2EE", "call=${callId.take(8)} dir=$dir kind=$kind peer=${participantId.take(8)} state=$mapped")
            FlashProbe.emit(
                "call.e2ee",
                "call" to FlashProbe.short(callId),
                "op" to "state",
                "dir" to dir,
                "peer" to FlashProbe.short(participantId),
                "state" to mapped.name,
                "platform" to "android",
            )
        }
    }
}
