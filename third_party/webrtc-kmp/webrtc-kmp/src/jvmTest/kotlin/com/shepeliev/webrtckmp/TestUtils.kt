// Modified by the Flash project (Apache-2.0 §4(b)); see third_party/webrtc-kmp/MODIFICATIONS.md.
package com.shepeliev.webrtckmp

import dev.onvoid.webrtc.media.audio.AudioDeviceModule
import dev.onvoid.webrtc.media.audio.AudioLayer

actual fun setupMocks() {
    WebRtc.configureBuilder {
        // ERROR-1120: WebRtc.initializePeerConnectionFactory requires a non-null AudioDeviceModule.
        // Use the dummy audio layer so headless JVM tests run without opening physical audio hardware.
        audioModuleBuilder = { AudioDeviceModule(AudioLayer.kDummyAudio) }
    }
}
