package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.MediaStreamTrackKind
import com.transfer.flash.core.calling.e2ee.PlatformFrameCryptorSession
import dev.onvoid.webrtc.*
import dev.onvoid.webrtc.media.MediaStream
import dev.onvoid.webrtc.media.MediaType
import dev.onvoid.webrtc.media.audio.AudioDeviceModule
import dev.onvoid.webrtc.media.audio.AudioLayer
import dev.onvoid.webrtc.media.video.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** H3 native codec diagnostic. Isolated from Flash's factory and VP8 policy, with no camera or ICE servers. */
class DesktopH264LoopbackTest {
    @Test
    fun baseline() = loopback("42001f")

    @Test
    fun constrainedBaseline() = loopback("42e01f") // Also used in CallSdpTest.

    /** Exercise the C3 transformer ABI in the upgraded jar, including actual RTP delivery. */
    @Test
    fun encryptedVp8WithCameraTuning() {
        val audio = AudioDeviceModule(AudioLayer.kDummyAudio)
        val factory = PeerConnectionFactory(audio)
        val source = CustomVideoSource()
        val local = factory.createVideoTrack("pattern", source)
        val cryptor = PlatformFrameCryptorSession("test-call", "test-group")
        try {
            cryptor.installEpochKey(1, ByteArray(32) { it.toByte() })
            val encrypt = cryptor.createSenderTransformer("tx", MediaStreamTrackKind.Video)
            val decrypt = cryptor.createReceiverTransformer("tx", MediaStreamTrackKind.Video)
            val encrypted = AtomicInteger()
            val decrypted = AtomicInteger()
            Peer(factory).use { sender ->
                Peer(factory).use { receiver ->
                    val codecs = factory.getRtpSenderCapabilities(MediaType.VIDEO).codecs.filter { it.name == "VP8" }
                    sender.sendOnly(local, codecs)
                    val tx = sender.pc.senders.single()
                    try {
                        tx.setTransform { frame ->
                            val before = frame.size
                            encrypt.transform(frame)
                            if (!frame.isDropped && frame.size > before) encrypted.incrementAndGet()
                        }
                        sender.signalTo(receiver) { sender.pc.createOffer(RTCOfferOptions(), it) }
                        val rx = receiver.remote.await()
                        rx.setTransform { frame ->
                            val before = frame.size
                            decrypt.transform(frame)
                            if (!frame.isDropped && frame.size < before) decrypted.incrementAndGet()
                        }
                        receiver.signalTo(sender) { receiver.pc.createAnswer(RTCAnswerOptions(), it) }
                        tx.setParameters(tx.parameters.apply {
                            applyDesktopVideoTuning(VideoSendTuning(500_000, maintainFramerate = true, demoteForVoice = true))
                        })
                        assertEquals(RTCDegradationPreference.MAINTAIN_FRAMERATE, tx.parameters.degradationPreference)
                        checkPicture(source, rx.track as VideoTrack)
                        assertTrue(encrypted.get() >= 6 && decrypted.get() >= 6)
                    } finally {
                        tx.dispose()
                    }
                }
            }
        } finally {
            cryptor.dispose()
            local.dispose()
            source.dispose()
            factory.dispose()
            audio.dispose()
        }
    }

    private fun loopback(profile: String) {
        val audio = AudioDeviceModule(AudioLayer.kDummyAudio)
        val factory = PeerConnectionFactory(audio)
        val source = CustomVideoSource()
        val local = factory.createVideoTrack("pattern", source)
        try {
            val codecs = factory.getRtpSenderCapabilities(MediaType.VIDEO).codecs.filter {
                it.name.equals("H264", ignoreCase = true) && it.sdpFmtp["packetization-mode"] == "1" &&
                    it.sdpFmtp["profile-level-id"] == profile
            }
            check(codecs.isNotEmpty()) { "No mode 1 H.264 sender for $profile" }
            Peer(factory).use { sender ->
                Peer(factory).use { receiver ->
                    sender.sendOnly(local, codecs)
                    sender.signalTo(receiver) { sender.pc.createOffer(RTCOfferOptions(), it) }
                    receiver.signalTo(sender) { receiver.pc.createAnswer(RTCAnswerOptions(), it) }
                    checkPicture(source, receiver.remote.await().track as VideoTrack)
                    checkCodec(receiver.pc, profile)
                }
            }
        } finally {
            local.dispose()
            source.dispose()
            factory.dispose()
            audio.dispose()
        }
    }

    private fun checkCodec(pc: RTCPeerConnection, profile: String) {
        val report = CompletableFuture<RTCStatsReport>().also { pc.getStats(it::complete) }.await()
        val inbound = report.stats.values.single { it.type == RTCStatsType.INBOUND_RTP }.attributes
        val codec = report.stats.getValue(inbound.getValue("codecId") as String).attributes
        val fmtp = codec.getValue("sdpFmtpLine").toString()
        val decoded = (inbound.getValue("framesDecoded") as Number).toLong()
        println("H3: ${codec["mimeType"]} $fmtp, decoder=${inbound["decoderImplementation"]}, framesDecoded=$decoded")
        assertEquals("video/h264", codec["mimeType"].toString().lowercase())
        assertTrue("profile-level-id=$profile" in fmtp && "packetization-mode=1" in fmtp, fmtp)
        assertTrue(decoded >= 6)
    }

    // Swap bright/dark halves. Black, frozen, or local-preview-only video cannot pass.
    private fun checkPicture(source: CustomVideoSource, remote: VideoTrack) {
        val samples = LinkedBlockingQueue<Pair<Int, Int>>()
        val sink = VideoTrackSink { frame ->
            try {
                val pixels = frame.buffer as? I420Buffer ?: return@VideoTrackSink
                val row = pixels.height / 2 * pixels.strideY
                val y = pixels.dataY
                fun luma(x: Int) = y[row + x].toInt() and 255
                samples.add(luma(pixels.width / 4) to luma(3 * pixels.width / 4))
            } finally {
                frame.release()
            }
        }
        remote.addSink(sink)
        try {
            for (left in listOf(48, 208)) {
                val right = 256 - left
                val row = ByteArray(320) { if (it < 160) left.toByte() else right.toByte() }
                val chroma = ByteArray(160) { 128.toByte() }
                var matches = 0
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                while (matches < 3 && System.nanoTime() < deadline) {
                    val buffer = NativeI420Buffer.allocate(320, 240)
                    val frame = VideoFrame(buffer, System.nanoTime())
                    try {
                        val y = buffer.dataY
                        val u = buffer.dataU
                        val v = buffer.dataV
                        repeat(240) { y.position(it * buffer.strideY).put(row) }
                        repeat(120) {
                            u.position(it * buffer.strideU).put(chroma)
                            v.position(it * buffer.strideV).put(chroma)
                        }
                        source.pushFrame(frame)
                    } finally {
                        frame.release()
                    }
                    Thread.sleep(50)
                    val (a, b) = samples.poll() ?: continue
                    if (a in left - 12..left + 12 && b in right - 12..right + 12) matches++
                }
                assertEquals(3, matches, "Expected decoded luma $left/$right")
            }
        } finally {
            remote.removeSink(sink) // ERROR-123: while the native track is alive.
        }
    }

    private class Peer(factory: PeerConnectionFactory) : PeerConnectionObserver, AutoCloseable {
        val pc = factory.createPeerConnection(RTCConfiguration(), this)
        val remote = CompletableFuture<RTCRtpReceiver>()
        private val gathered = CompletableFuture<Unit>()
        private var transceiver: RTCRtpTransceiver? = null

        fun sendOnly(track: VideoTrack, codecs: List<RTCRtpCodecCapability>) {
            val options = RTCRtpTransceiverInit().apply { direction = RTCRtpTransceiverDirection.SEND_ONLY }
            val tx = pc.addTransceiver(track, options)
            transceiver = tx
            tx.setCodecPreferences(codecs)
        }

        override fun onTrack(value: RTCRtpTransceiver) { transceiver = value }
        override fun onAddTrack(value: RTCRtpReceiver, streams: Array<out MediaStream>) { remote.complete(value) }
        override fun onIceCandidate(candidate: RTCIceCandidate) = Unit // Send complete SDP below.
        override fun onIceGatheringChange(state: RTCIceGatheringState) {
            if (state == RTCIceGatheringState.COMPLETE) gathered.complete(Unit)
        }

        fun signalTo(other: Peer, create: (CreateSessionDescriptionObserver) -> Unit) {
            val description = CompletableFuture<RTCSessionDescription>()
            create(object : CreateSessionDescriptionObserver {
                override fun onSuccess(sdp: RTCSessionDescription) { description.complete(sdp) }
                override fun onFailure(error: String) { description.completeExceptionally(IllegalStateException(error)) }
            })
            setDescription { pc.setLocalDescription(description.await(), it) }
            gathered.await()
            setDescription { other.pc.setRemoteDescription(pc.localDescription, it) }
        }

        private fun setDescription(set: (SetSessionDescriptionObserver) -> Unit) {
            val done = CompletableFuture<Unit>()
            set(object : SetSessionDescriptionObserver {
                override fun onSuccess() { done.complete(Unit) }
                override fun onFailure(error: String) { done.completeExceptionally(IllegalStateException(error)) }
            })
            done.await()
        }

        override fun close() {
            pc.close()
            remote.getNow(null)?.dispose()
            transceiver?.dispose()
        }
    }
}

private fun <T> CompletableFuture<T>.await(): T = get(10, TimeUnit.SECONDS)
