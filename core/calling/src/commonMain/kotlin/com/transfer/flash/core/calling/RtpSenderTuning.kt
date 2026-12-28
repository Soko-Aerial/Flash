package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.RtpSender

// Both native backends now expose pacing and degradation preferences (ADR-404).
// The session computes one policy and each actual updates the sender's current parameters.
internal const val AUDIO_BITRATE_PRIORITY = 4.0
internal const val VIDEO_BITRATE_PRIORITY = 0.5

/** libwebrtc's default bitrate priority, restored when voice-first is switched off mid-call (CALL-11). */
internal const val DEFAULT_BITRATE_PRIORITY = 1.0

/** Audio-sender tuning: activate the encoding, raise its pacer priority, cap its ceiling. */
internal class AudioSendTuning(
    val maxBitrateBps: Int,
)

/**
 * Video-sender tuning. `maintainFramerate` asks the encoder to shed resolution instead of
 * frame rate under congestion. `demoteForVoice`
 * drops the stream below audio in the pacer ordering.
 */
internal class VideoSendTuning(
    val maxBitrateBps: Int,
    val minBitrateBps: Int? = null,
    val maxFramerate: Double? = null,
    val scaleResolutionDownBy: Double? = null,
    val active: Boolean = true,
    /**
     * true: video yields to voice. false: video gets its default share back (CALL-11: the setting can be turned off
     * mid-call). null: leave the sender as it is, for retunes (the concession ladder) that do not decide it.
     */
    val demoteForVoice: Boolean? = null,
    val maintainFramerate: Boolean = false,
    /** ADR-102: a screen share sheds frame rate before resolution (text). */
    val maintainResolution: Boolean = false,
)

/** Applies [tuning] to the sender's encodings. Returns whether the backend accepted it. */
internal expect fun RtpSender.applyAudioTuning(tuning: AudioSendTuning): Boolean

/** Applies [tuning] to the sender's encodings. Returns whether the backend accepted it. */
internal expect fun RtpSender.applyVideoTuning(tuning: VideoSendTuning): Boolean
