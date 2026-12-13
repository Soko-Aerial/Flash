package com.transfer.flash.core.calling.e2ee

import com.shepeliev.webrtckmp.MediaStreamTrackKind
import com.shepeliev.webrtckmp.RtpReceiver
import com.shepeliev.webrtckmp.RtpSender

/**
 * Cryptographic state transitions reported by platform frame cryptors (Phase C3-E2EE, ADR-398).
 */
public enum class FrameE2eeState {
    NEW,
    OK,
    MISSING_KEY,
    ENCRYPTION_FAILED,
    DECRYPTION_FAILED,
    INTERNAL_ERROR,
}

/**
 * Per-call WebRTC media E2EE session binding `GROUP_SEALED_V1` epoch keys to platform RTP
 * sender/receiver frame transforms:
 * - Android: native `org.webrtc.FrameCryptor` / `FrameCryptorFactory` / `FrameCryptorKeyProvider` (AES_GCM).
 * - Desktop (JVM): `dev.onvoid.webrtc.RTCRtpSender.setTransform` / `RTCRtpReceiver.setTransform`
 *   using [FrameCryptorWireCodec] matching Android's wire format byte-for-byte.
 *
 * Fail-closed contract (OD-2): until at least one epoch key is installed, frames are discarded and
 * never transmitted in the clear to the SFU.
 */
public expect class PlatformFrameCryptorSession(
    callId: String,
    groupId: String,
) {
    /** True once at least one epoch key has been installed and [dispose] has not been called. */
    public val hasKey: Boolean

    /** Currently active send key ring index (`0..15`), or null before any key is installed. */
    public val activeKeyIndex: Int?

    /**
     * Derives call-scoped material from a `GROUP_SEALED_V1` epoch key, installs it into ring slot
     * `floorMod(epoch, 16)`, and promotes it as the active send key index on all attached senders.
     */
    public fun installEpochKey(epoch: Long, groupEpochKey: ByteArray): Int

    /** Attaches an encrypting frame cryptor to [sender] before media leaves this device. */
    public fun attachSender(sender: RtpSender, participantId: String, kind: MediaStreamTrackKind)

    /** Attaches a decrypting frame cryptor to [receiver] before media reaches the decoder. */
    public fun attachReceiver(receiver: RtpReceiver, participantId: String, kind: MediaStreamTrackKind)

    /** Detaches and disposes all attached sender/receiver cryptors while keeping the key ring alive (for PC recreate). */
    public fun detachAll()

    /** Detaches all cryptors, wipes key material, and releases native resources. Idempotent. */
    public fun dispose()
}
