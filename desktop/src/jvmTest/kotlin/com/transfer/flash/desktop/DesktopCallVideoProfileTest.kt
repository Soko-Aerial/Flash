package com.transfer.flash.desktop

import com.transfer.flash.core.common.perf.FlashPerformanceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Audit 2026-12-04 §3 items 1 and 3 on the desktop host. */
class DesktopCallVideoProfileTest {

    @Test
    fun `an unpinned desktop sends the MEDIUM camera and a pinned tier keeps its own`() {
        assertEquals(FlashPerformanceMode.MEDIUM.video, desktopCallVideoProfile(null))
        for (tier in FlashPerformanceMode.entries) {
            assertEquals(tier.video, desktopCallVideoProfile(tier), "tier=$tier")
        }
    }

    @Test
    fun `the desktop coordinator uses the MEDIUM default and never claims hardware video`() {
        val rel = "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopEngine.kt"
        val base = generateSequence(java.io.File(System.getProperty("user.dir"))) { it.parentFile }
            .first { java.io.File(it, rel).isFile }
        val engine = java.io.File(base, rel).readText()
        assertTrue(engine.contains("callVideoProfile = { desktopCallVideoProfile(_settings.value.performanceMode) }"))
        assertTrue(engine.contains("localHardwareVideo = false,"))
        assertFalse(engine.contains("FEATURE_HW_VIDEO"))
    }
}
