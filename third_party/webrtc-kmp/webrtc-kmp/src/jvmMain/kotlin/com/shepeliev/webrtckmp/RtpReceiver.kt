// Modified by the Flash project (Apache-2.0 §4(b)); see third_party/webrtc-kmp/MODIFICATIONS.md.
package com.shepeliev.webrtckmp

import dev.onvoid.webrtc.RTCRtpReceiver

actual class RtpReceiver(val native: RTCRtpReceiver, actual val track: MediaStreamTrack?) {
    actual val id: String
        get() = native.id

    actual val parameters: RtpParameters
        get() = RtpParameters(native.parameters)
}
