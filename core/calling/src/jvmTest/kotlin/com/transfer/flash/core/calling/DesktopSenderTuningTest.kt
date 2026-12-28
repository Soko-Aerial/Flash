package com.transfer.flash.core.calling

import dev.onvoid.webrtc.RTCDegradationPreference
import dev.onvoid.webrtc.RTCPriorityType
import dev.onvoid.webrtc.RTCRtpEncodingParameters
import dev.onvoid.webrtc.RTCRtpSendParameters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopSenderTuningTest {
    @Test
    fun shareCameraAndLoadRetunesUseTheSameSender() {
        val params = RTCRtpSendParameters().apply { encodings = listOf(RTCRtpEncodingParameters()) }
        val camera = VideoSendTuning(900_000, 100_000, 24.0, 1.0, demoteForVoice = true, maintainFramerate = true)
        val load = VideoSendTuning(450_000, scaleResolutionDownBy = 1.5)
        params.applyDesktopVideoTuning(camera)
        assertEquals(RTCDegradationPreference.MAINTAIN_FRAMERATE, params.degradationPreference)
        val encoding = params.encodings.single()
        assertEquals(100_000, encoding.minBitrate)
        assertEquals(RTCPriorityType.LOW, encoding.networkPriority)
        assertEquals(VIDEO_BITRATE_PRIORITY, encoding.bitratePriority)
        params.applyDesktopVideoTuning(load)
        assertEquals(RTCDegradationPreference.MAINTAIN_FRAMERATE, params.degradationPreference)
        assertNull(encoding.minBitrate)
        assertEquals(450_000, encoding.maxBitrate)
        assertEquals(24.0, encoding.maxFramerate)
        assertEquals(1.5, encoding.scaleResolutionDownBy)
        params.applyDesktopVideoTuning(VideoSendTuning(500_000, maintainResolution = true))
        assertEquals(RTCDegradationPreference.MAINTAIN_RESOLUTION, params.degradationPreference)
        params.applyDesktopVideoTuning(load)
        assertEquals(RTCDegradationPreference.BALANCED, params.degradationPreference)
        params.applyDesktopVideoTuning(camera)
        assertEquals(RTCDegradationPreference.MAINTAIN_FRAMERATE, params.degradationPreference)
    }

    // CALL-11 (review 2026-12-17): switching voice-first off mid-call gives video its share back; a ladder retune that
    // does not decide it leaves the demotion alone.
    @Test
    fun voiceFirstOffRestoresVideoAndALadderRetuneKeepsIt() {
        val params = RTCRtpSendParameters().apply { encodings = listOf(RTCRtpEncodingParameters()) }
        val encoding = params.encodings.single()
        params.applyDesktopVideoTuning(VideoSendTuning(900_000, demoteForVoice = true))
        params.applyDesktopVideoTuning(VideoSendTuning(450_000))
        assertEquals(VIDEO_BITRATE_PRIORITY, encoding.bitratePriority, "a ladder step keeps voice first")
        params.applyDesktopVideoTuning(VideoSendTuning(900_000, demoteForVoice = false))
        assertEquals(DEFAULT_BITRATE_PRIORITY, encoding.bitratePriority)
    }
}
