package com.transfer.flash.core.calling

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-390: a leg prefers hardware H.264 only when both ends have it (hwv1 in the peer's HELLO). */
class CallCoordinatorHardwareVideoTest {

    private val features = mapOf(
        "phone-2" to setOf(FEATURE_VIDEO_UPGRADE, FEATURE_HW_VIDEO),
        "desktop" to setOf(FEATURE_VIDEO_UPGRADE),
    )

    @Test
    fun `both ends with hardware video prefer H264, any other pair stays VP8 only`() = runTest {
        val phone = CallCoordinator(
            localDeviceId = "phone-1",
            localName = "Phone",
            scope = backgroundScope,
            sendFrame = { _, _ -> true },
            isTrustedPeer = { true },
            peerFeatures = { features[it].orEmpty() },
            localHardwareVideo = true,
        )
        assertTrue(phone.hardwareVideoFor("phone-2"))
        assertFalse("a desktop without hwv1 stays VP8-only", phone.hardwareVideoFor("desktop"))
        assertFalse("an unknown or older peer advertises nothing", phone.hardwareVideoFor("old-build"))

        val desktop = CallCoordinator(
            localDeviceId = "desktop",
            localName = "PC",
            scope = backgroundScope,
            sendFrame = { _, _ -> true },
            isTrustedPeer = { true },
            peerFeatures = { features[it].orEmpty() },
        )
        assertFalse("a host without hardware video never asks for H.264", desktop.hardwareVideoFor("phone-2"))
    }

    @Test
    fun `the token is short, lowercase and stable`() {
        assertEquals("hwv1", FEATURE_HW_VIDEO)
        assertTrue(Regex("[a-z0-9]{1,16}").matches(FEATURE_HW_VIDEO))
    }
}
