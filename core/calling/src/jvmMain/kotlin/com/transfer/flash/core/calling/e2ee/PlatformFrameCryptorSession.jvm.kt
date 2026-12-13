@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.calling.e2ee

import com.shepeliev.webrtckmp.MediaStreamTrackKind
import com.shepeliev.webrtckmp.RtpReceiver
import com.shepeliev.webrtckmp.RtpSender
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashProbe
import dev.onvoid.webrtc.RTCEncodedAudioFrame
import dev.onvoid.webrtc.RTCEncodedFrame
import dev.onvoid.webrtc.RTCEncodedFrameTransformer
import dev.onvoid.webrtc.RTCEncodedVideoFrame
import dev.onvoid.webrtc.RTCRtpReceiver
import dev.onvoid.webrtc.RTCRtpSender
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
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
 * Desktop (JVM) WebRTC E2EE binding over `dev.onvoid.webrtc:webrtc-java:0.19.0`
 * (`RTCRtpSender.setTransform` / `RTCRtpReceiver.setTransform` with [RTCEncodedFrameTransformer]).
 *
 * Uses [FrameCryptorWireCodec] so every encrypted audio/video frame matches Android's native
 * `org.webrtc.FrameCryptor` (`m125_release`) byte-for-byte. Fails closed (`frame.drop()`) on
 * any missing key, malformed frame, or authentication failure.
 */
public actual class PlatformFrameCryptorSession actual constructor(
    private val callId: String,
    private val groupId: String,
) {
    private val lock = Any()
    private val keyRing = FrameCryptorKeyRing()
    private val sendCounts = ConcurrentHashMap<Long, AtomicInteger>()
    private val random = SecureRandom()
    private val attachedSenders = ArrayList<RTCRtpSender>()
    private val attachedReceivers = ArrayList<RTCRtpReceiver>()
    private var disposed: Boolean = false

    public actual val hasKey: Boolean
        get() = synchronized(lock) { !disposed && keyRing.hasKey }

    public actual val activeKeyIndex: Int?
        get() = synchronized(lock) { if (disposed) null else keyRing.currentKeyIndex }

    public actual fun installEpochKey(epoch: Long, groupEpochKey: ByteArray): Int {
        val slot = synchronized(lock) {
            if (disposed) return SfuMediaKeyDerivation.keyIndexForEpoch(epoch)
            keyRing.installEpochKey(groupId, epoch, callId, groupEpochKey)
        }
        FlashProbe.emit(
            "call.e2ee",
            "call" to FlashProbe.short(callId),
            "op" to "key_install",
            "epoch" to epoch,
            "slot" to slot,
            "platform" to "desktop",
        )
        return slot
    }

    public actual fun attachSender(sender: RtpSender, participantId: String, kind: MediaStreamTrackKind) {
        val transformer = createSenderTransformer(participantId, kind)
        synchronized(lock) {
            if (disposed) return
            sender.native.setTransform(transformer)
            attachedSenders += sender.native
        }
    }

    public actual fun attachReceiver(receiver: RtpReceiver, participantId: String, kind: MediaStreamTrackKind) {
        val transformer = createReceiverTransformer(participantId, kind)
        synchronized(lock) {
            if (disposed) return
            receiver.native.setTransform(transformer)
            attachedReceivers += receiver.native
        }
    }

    public actual fun detachAll() {
        val senders: List<RTCRtpSender>
        val receivers: List<RTCRtpReceiver>
        synchronized(lock) {
            senders = attachedSenders.toList()
            receivers = attachedReceivers.toList()
            attachedSenders.clear()
            attachedReceivers.clear()
        }
        for (s in senders) runCatching { s.setTransform(null) }
        for (r in receivers) runCatching { r.setTransform(null) }
    }

    public actual fun dispose() {
        synchronized(lock) {
            if (disposed) return
            disposed = true
        }
        detachAll()
        keyRing.clear()
        sendCounts.clear()
    }

    internal fun createSenderTransformer(participantId: String, kind: MediaStreamTrackKind): RTCEncodedFrameTransformer {
        val lastState = AtomicReference(FrameE2eeState.NEW)
        return RTCEncodedFrameTransformer { frame ->
            val current = keyRing.currentSendKey()
            if (current == null) {
                reportState(lastState, FrameE2eeState.MISSING_KEY, "send", participantId, kind)
                frame.drop()
                return@RTCEncodedFrameTransformer
            }
            val (keyIndex, aesKey) = current
            try {
                val plain = readFrameBytes(frame)
                if (plain.isEmpty()) {
                    frame.drop()
                    return@RTCEncodedFrameTransformer
                }
                val isAudio = frame is RTCEncodedAudioFrame || kind == MediaStreamTrackKind.Audio
                val isKeyFrame = (frame as? RTCEncodedVideoFrame)?.isKeyFrame == true
                val codec = FrameMediaCodec.fromMimeType(frame.mimeType, isAudio)
                val ssrc = frame.ssrc
                val counter = sendCounts.computeIfAbsent(ssrc) { AtomicInteger(random.nextInt(0xFFFF)) }
                val sendCount = counter.getAndIncrement()
                val iv = FrameCryptorWireCodec.makeIv(ssrc, frame.timestamp, sendCount)
                val encrypted = FrameCryptorWireCodec.encryptFrame(
                    plainFrame = plain,
                    codec = codec,
                    isKeyFrame = isKeyFrame,
                    keyIndex = keyIndex,
                    aesKey = aesKey,
                    iv = iv,
                )
                if (encrypted == null) {
                    reportState(lastState, FrameE2eeState.ENCRYPTION_FAILED, "send", participantId, kind)
                    frame.drop()
                } else {
                    frame.setData(encrypted)
                    reportState(lastState, FrameE2eeState.OK, "send", participantId, kind)
                }
            } catch (_: Throwable) {
                reportState(lastState, FrameE2eeState.ENCRYPTION_FAILED, "send", participantId, kind)
                frame.drop()
            } finally {
                aesKey.fill(0)
            }
        }
    }

    internal fun createReceiverTransformer(participantId: String, kind: MediaStreamTrackKind): RTCEncodedFrameTransformer {
        val lastState = AtomicReference(FrameE2eeState.NEW)
        return RTCEncodedFrameTransformer { frame ->
            if (!keyRing.hasKey) {
                reportState(lastState, FrameE2eeState.MISSING_KEY, "recv", participantId, kind)
                frame.drop()
                return@RTCEncodedFrameTransformer
            }
            try {
                val encrypted = readFrameBytes(frame)
                if (encrypted.isEmpty()) {
                    frame.drop()
                    return@RTCEncodedFrameTransformer
                }
                val isAudio = frame is RTCEncodedAudioFrame || kind == MediaStreamTrackKind.Audio
                val isKeyFrame = (frame as? RTCEncodedVideoFrame)?.isKeyFrame == true
                val codec = FrameMediaCodec.fromMimeType(frame.mimeType, isAudio)
                val decrypted = FrameCryptorWireCodec.decryptFrame(
                    encryptedFrame = encrypted,
                    codec = codec,
                    isKeyFrame = isKeyFrame,
                    keyLookup = { idx -> keyRing.keyAt(idx) },
                )
                if (decrypted == null) {
                    reportState(lastState, FrameE2eeState.DECRYPTION_FAILED, "recv", participantId, kind)
                    frame.drop()
                } else {
                    frame.setData(decrypted)
                    reportState(lastState, FrameE2eeState.OK, "recv", participantId, kind)
                }
            } catch (_: Throwable) {
                reportState(lastState, FrameE2eeState.DECRYPTION_FAILED, "recv", participantId, kind)
                frame.drop()
            }
        }
    }

    private fun readFrameBytes(frame: RTCEncodedFrame): ByteArray {
        val buf = frame.data ?: return ByteArray(0)
        val duplicate = buf.duplicate()
        val bytes = ByteArray(duplicate.remaining())
        duplicate.get(bytes)
        return bytes
    }

    private fun reportState(
        last: AtomicReference<FrameE2eeState>,
        next: FrameE2eeState,
        dir: String,
        participantId: String,
        kind: MediaStreamTrackKind,
    ) {
        if (last.getAndSet(next) == next) return
        FlashLog.i("SFU_E2EE", "call=${callId.take(8)} dir=$dir kind=$kind peer=${participantId.take(8)} state=$next")
        FlashProbe.emit(
            "call.e2ee",
            "call" to FlashProbe.short(callId),
            "op" to "state",
            "dir" to dir,
            "peer" to FlashProbe.short(participantId),
            "state" to next.name,
            "platform" to "desktop",
        )
    }
}
