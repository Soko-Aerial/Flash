package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.RtpSender
import dev.onvoid.webrtc.RTCDegradationPreference
import dev.onvoid.webrtc.RTCPriorityType
import dev.onvoid.webrtc.RTCRtpSendParameters

internal actual fun RtpSender.applyAudioTuning(tuning: AudioSendTuning): Boolean {
    val native = native
    val params = native.parameters
    if (params.encodings.isEmpty()) return false
    params.encodings.forEach { encoding ->
        encoding.active = true
        encoding.networkPriority = RTCPriorityType.HIGH
        encoding.bitratePriority = AUDIO_BITRATE_PRIORITY
        encoding.maxBitrate = tuning.maxBitrateBps
    }
    native.setParameters(params)
    return true
}

internal actual fun RtpSender.applyVideoTuning(tuning: VideoSendTuning): Boolean {
    val native = native
    val params = native.parameters
    if (params.encodings.isEmpty()) return false
    params.applyDesktopVideoTuning(tuning)
    native.setParameters(params)
    return true
}

// The sender survives camera/share swaps. Concession updates omit the preference and
// must preserve a camera's frame-rate priority, but never inherit a previous share's policy.
internal fun RTCRtpSendParameters.applyDesktopVideoTuning(tuning: VideoSendTuning) {
    degradationPreference = when {
        tuning.maintainResolution -> RTCDegradationPreference.MAINTAIN_RESOLUTION
        tuning.maintainFramerate -> RTCDegradationPreference.MAINTAIN_FRAMERATE
        degradationPreference == RTCDegradationPreference.MAINTAIN_FRAMERATE -> degradationPreference
        else -> RTCDegradationPreference.BALANCED
    }
    encodings.forEach { encoding ->
        encoding.active = tuning.active
        encoding.maxBitrate = tuning.maxBitrateBps
        // Direct assignment, matching the Android actual: null clears the floor.
        encoding.minBitrate = tuning.minBitrateBps
        tuning.maxFramerate?.let { encoding.maxFramerate = it }
        tuning.scaleResolutionDownBy?.let { encoding.scaleResolutionDownBy = it }
        if (tuning.demoteForVoice == true) {
            encoding.networkPriority = RTCPriorityType.LOW
            encoding.bitratePriority = VIDEO_BITRATE_PRIORITY
        } else if (tuning.demoteForVoice == false) {
            // CALL-11 (review 2026-12-17): "prioritise voice" is read per sample; turning it off mid-call gives video its
            // share back instead of leaving it at half for the rest of the call.
            encoding.bitratePriority = DEFAULT_BITRATE_PRIORITY
        }
    }
}
