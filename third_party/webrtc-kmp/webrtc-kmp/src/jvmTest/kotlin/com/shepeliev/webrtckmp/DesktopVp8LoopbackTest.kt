// Modified by the Flash project (Apache-2.0 §4(b)); see third_party/webrtc-kmp/MODIFICATIONS.md.
package com.shepeliev.webrtckmp

import dev.onvoid.webrtc.media.video.CustomVideoSource
import dev.onvoid.webrtc.media.video.I420Buffer
import dev.onvoid.webrtc.media.video.NativeI420Buffer
import dev.onvoid.webrtc.media.video.VideoContentHint
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.VideoTrack
import dev.onvoid.webrtc.media.video.VideoTrackSink
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Exercise the production Java factory wrapper through JNI, with no webcam or audio devices. */
class DesktopVp8LoopbackTest {
    @Test
    fun fallbackCarriesChangingPictures() = runBlocking {
        setupMocks()
        val factory = WebRtc.peerConnectionFactory
        val source = CustomVideoSource()
        val local = factory.createVideoTrack("test", source)
        val tx = PeerConnection()
        val rx = PeerConnection()
        try {
            local.contentHint = VideoContentHint.MOTION
            assertEquals(VideoContentHint.MOTION, local.contentHint)
            tx.own(tx.native.addTrack(local, listOf("pattern")))
            val options = OfferAnswerOptions(offerToReceiveVideo = true)
            val offer = tx.createOffer(options)
            assertEquals(1, offer.sdp.lines().count { it.startsWith("m=video ") })
            tx.signal(offer, rx)
            rx.signal(rx.createAnswer(options), tx)

            val track = rx.getReceivers().single().native.track as VideoTrack
            val luma = AtomicInteger(-1)
            val sink = VideoTrackSink { frame ->
                try {
                    val pixels = frame.buffer as? I420Buffer ?: return@VideoTrackSink
                    luma.set(pixels.dataY[0].toInt() and 255)
                } finally {
                    frame.release()
                }
            }
            track.addSink(sink)
            try {
                for (level in listOf(48, 208)) {
                    withTimeout(10_000) {
                        while (luma.get() !in level - 12..level + 12) {
                            source.pushSolidFrame(level)
                            delay(50)
                        }
                    }
                    local.contentHint = VideoContentHint.DETAIL
                    assertEquals(VideoContentHint.DETAIL, local.contentHint)
                }
                val stats = checkNotNull(rx.getStats()).stats
                val inbound = stats.values.single { it.type == "inbound-rtp" }.members
                val codec = stats.getValue(inbound.getValue("codecId") as String)
                assertEquals("video/vp8", codec.members["mimeType"].toString().lowercase())
                assertTrue((inbound.getValue("framesDecoded") as Number).toLong() >= 2)
            } finally {
                track.removeSink(sink)
            }
        } finally {
            rx.close()
            tx.close()
            local.dispose()
            source.dispose()
        }
    }

    private suspend fun PeerConnection.signal(description: SessionDescription, other: PeerConnection) {
        setLocalDescription(description)
        withTimeout(10_000) {
            while (iceGatheringState != IceGatheringState.Complete) delay(10)
        }
        other.setRemoteDescription(checkNotNull(localDescription))
    }

    private fun CustomVideoSource.pushSolidFrame(level: Int) {
        val buffer = NativeI420Buffer.allocate(160, 120)
        val frame = VideoFrame(buffer, System.nanoTime())
        try {
            buffer.dataY.apply { put(ByteArray(remaining()) { level.toByte() }) }
            buffer.dataU.apply { put(ByteArray(remaining()) { 128.toByte() }) }
            buffer.dataV.apply { put(ByteArray(remaining()) { 128.toByte() }) }
            pushFrame(frame)
        } finally {
            frame.release()
        }
    }
}
