package com.transfer.flash.calling

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** J-07 (review 2026-12-17): before API 29 a codec's name is the only sign of a software implementation. */
class AndroidHardwareVideoTest {
    @Test
    fun softwareCodecNamesAreNotHardware() {
        for (name in listOf("OMX.google.h264.encoder", "c2.android.avc.encoder", "OMX.ffmpeg.h264.decoder", "c2.google.avc.decoder")) {
            assertFalse(name, AndroidHardwareVideo.isHardwareName(name))
        }
    }

    @Test
    fun vendorCodecNamesAreHardware() {
        for (name in listOf("OMX.qcom.video.encoder.avc", "c2.exynos.h264.decoder", "OMX.MTK.VIDEO.ENCODER.AVC")) {
            assertTrue(name, AndroidHardwareVideo.isHardwareName(name))
        }
    }
}
