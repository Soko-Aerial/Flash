// Modified by the Flash project (Apache-2.0 §4(b)); see third_party/webrtc-kmp/MODIFICATIONS.md.
package com.shepeliev.webrtckmp

import dev.onvoid.webrtc.media.MediaType
import dev.onvoid.webrtc.media.video.codec.VideoCodecInfo
import dev.onvoid.webrtc.media.video.codec.VideoDecoderFactory
import dev.onvoid.webrtc.media.video.codec.VideoEncoderFactory
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class DesktopVideoCodecsTest {
    private val vp8 = VideoCodecInfo("VP8")
    private val h264 = VideoCodecInfo("H264", mapOf("packetization-mode" to "1", "profile-level-id" to "42e01f"))
    private val created = mutableListOf<VideoCodecInfo>()
    private val encoder = object : VideoEncoderFactory {
        override fun getSupportedCodecs() = listOf(vp8, h264)
        override fun createEncoder(info: VideoCodecInfo): Nothing? {
            created.add(info)
            return null
        }
    }
    private val decoder = object : VideoDecoderFactory {
        override fun getSupportedCodecs() = listOf(vp8, h264)
        override fun createDecoder(info: VideoCodecInfo) = null
    }

    @Test
    fun noGpuOrSoftwareFallbackRejectsH264EvenOnDirectCreation() {
        for (codecs in listOf(
            DesktopVideoCodecs(encoder, decoder, emptyList(), listOf(vp8)),
            DesktopVideoCodecs(encoder, decoder, listOf(VideoCodecInfo("AV1")), listOf(vp8)),
            DesktopVideoCodecs(encoder, decoder, listOf(h264), listOf(vp8, VideoCodecInfo("h264"))),
            DesktopVideoCodecs(encoder, decoder, listOf(h264), emptyList()),
        )) {
            assertFalse(codecs.hardwareH264)
            assertEquals(listOf(vp8), codecs.encoder.supportedCodecs)
            assertNull(codecs.encoder.createEncoder(h264))
        }
        assertTrue(created.isEmpty())
    }

    @Test
    fun onlyAnExclusiveHardwareProfileAndVp8ReachTheEncoder() {
        val codecs = DesktopVideoCodecs(encoder, decoder, listOf(h264), listOf(vp8))
        assertTrue(codecs.hardwareH264)
        assertEquals(listOf(vp8, h264), codecs.encoder.supportedCodecs)
        codecs.encoder.createEncoder(VideoCodecInfo("H264", h264.parameters + ("packetization-mode" to "0")))
        codecs.encoder.createEncoder(VideoCodecInfo("H264", h264.parameters + ("profile-level-id" to "64001f")))
        codecs.encoder.createEncoder(h264)
        codecs.encoder.createEncoder(vp8)
        assertEquals(listOf(h264, vp8), created)
    }

    @Test
    fun nativeFactoryAndHelloAgreeOnThePinnedBuild() {
        setupMocks()
        val formats = WebRtc.peerConnectionFactory.getRtpSenderCapabilities(MediaType.VIDEO).codecs
        assertTrue(formats.any { it.name == "VP8" })
        assertFalse(WebRtc.supportsHardwareH264, "stock 1.0.2 includes software H.264")
        assertFalse(formats.any { it.name.equals("H264", true) })
    }

    @Test
    fun receiveOnlyOfferDoesNotDuplicateMediaOnRestart() = runTest {
        setupMocks()
        val pc = PeerConnection()
        try {
            val options = OfferAnswerOptions(offerToReceiveVideo = true)
            repeat(2) { attempt ->
                val offer = pc.createOffer(options.copy(iceRestart = attempt > 0))
                assertEquals(1, offer.sdp.lines().count { it.startsWith("m=video ") })
                assertFalse(offer.sdp.contains("m=audio "))
                assertTrue(offer.sdp.contains("a=recvonly"))
                assertTrue(pc.getSenders().single().id.isNotBlank())
                assertTrue(pc.getReceivers().single().id.isNotBlank())
            }
        } finally {
            pc.close()
        }
    }
}
