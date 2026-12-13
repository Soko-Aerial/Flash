// Modified by the Flash project (Apache-2.0 §4(b)); see third_party/webrtc-kmp/MODIFICATIONS.md.
package com.shepeliev.webrtckmp

import dev.onvoid.webrtc.media.video.codec.DefaultVideoDecoderFactory
import dev.onvoid.webrtc.media.video.codec.DefaultVideoEncoderFactory
import dev.onvoid.webrtc.media.video.codec.HardwareVideoDecoderFactory
import dev.onvoid.webrtc.media.video.codec.HardwareVideoEncoderFactory
import dev.onvoid.webrtc.media.video.codec.VideoCodecInfo
import dev.onvoid.webrtc.media.video.codec.VideoDecoderFactory
import dev.onvoid.webrtc.media.video.codec.VideoEncoderFactory

/**
 * ADR-403. In webrtc-java 1.0.2 HardwareVideoEncoderFactory::Create chains every matching
 * software encoder behind the GPU. Even a successful GPU probe cannot prevent mid-call fallback.
 * Reject H.264 whenever the default factory can supply it. Do this at creation as well as in
 * capabilities: not every connection goes through Flash's mesh SDP rewriter (e.g. the SFU).
 */
internal class DesktopVideoCodecs(
    encoders: VideoEncoderFactory,
    val decoder: VideoDecoderFactory,
    hardware: List<VideoCodecInfo>,
    defaults: List<VideoCodecInfo>,
) {
    // Any H.264 default is a veto, even if its level or fmtp differs. libwebrtc can
    // consider two such formats equivalent. An absent/invalid default list also fails closed.
    private val gpuProfiles = if (defaults.any { it.isVp8() } && defaults.none { it.name.equals("H264", true) }) {
        hardware.mapNotNull { it.modeOneProfile() }
            .intersect(encoders.supportedCodecs.mapNotNull { it.modeOneProfile() }.toSet())
            .intersect(decoder.supportedCodecs.mapNotNull { it.modeOneProfile() }.toSet())
    } else {
        emptySet()
    }
    val hardwareH264 = gpuProfiles.isNotEmpty()

    private fun allowed(info: VideoCodecInfo) = info.isVp8() || info.modeOneProfile() in gpuProfiles

    val encoder: VideoEncoderFactory = object : VideoEncoderFactory {
        override fun getSupportedCodecs() = encoders.supportedCodecs.filter(::allowed)
        override fun createEncoder(info: VideoCodecInfo) =
            if (allowed(info)) encoders.createEncoder(info) else null
    }

    companion object {
        fun probe(): DesktopVideoCodecs? = try {
            val encoders = HardwareVideoEncoderFactory()
            val codecs = DesktopVideoCodecs(
                encoders, HardwareVideoDecoderFactory(), encoders.hardwareCodecs,
                DefaultVideoEncoderFactory().supportedCodecs,
            )
            println("[webrtc-jvm] GPU encoders=${encoders.hardwareCodecs.map { it.name }.distinct()} hwv1=${codecs.hardwareH264}")
            codecs
        } catch (failure: LinkageError) {
            unavailable(failure)
        } catch (failure: RuntimeException) {
            unavailable(failure)
        }

        private fun unavailable(failure: Throwable): DesktopVideoCodecs? {
            println("[webrtc-jvm] GPU probe unavailable: ${failure.javaClass.simpleName}, using VP8")
            return null
        }

        fun vp8() = DesktopVideoCodecs(DefaultVideoEncoderFactory(), DefaultVideoDecoderFactory(), emptyList(), emptyList())
    }
}

private fun VideoCodecInfo.isVp8() = name.equals("VP8", true)
private fun VideoCodecInfo.modeOneProfile(): String? {
    if (!name.equals("H264", true) || parameters["packetization-mode"] != "1") return null
    return parameters["profile-level-id"]?.lowercase()?.takeIf { it == "42001f" || it == "42e01f" }
}
