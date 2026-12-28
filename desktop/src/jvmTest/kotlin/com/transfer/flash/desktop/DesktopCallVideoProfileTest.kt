package com.transfer.flash.desktop

import com.transfer.flash.core.common.perf.FlashPerformanceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Audit 2026-12-04 §3 items 1 and 3 on the desktop host. */
class DesktopCallVideoProfileTest {

    @Test
    fun `an unpinned desktop sends the MEDIUM camera and a pinned tier keeps its own`() {
        for (fast in listOf(FlashPerformanceMode.MEDIUM, FlashPerformanceMode.HIGH)) {
            assertEquals(FlashPerformanceMode.MEDIUM.video, desktopCallVideoProfile(null, detected = fast))
        }
        for (tier in FlashPerformanceMode.entries) {
            assertEquals(tier.video, desktopCallVideoProfile(tier, detected = FlashPerformanceMode.LOW), "tier=$tier")
        }
    }

    @Test
    fun `an unpinned slow computer sends no more than its own tier`() {
        assertEquals(FlashPerformanceMode.LOW.video, desktopCallVideoProfile(null, detected = FlashPerformanceMode.LOW))
    }

    @Test
    fun `HELLO and the coordinator use the same GPU-only decision and MEDIUM default`() {
        val rel = "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopEngine.kt"
        val base = generateSequence(java.io.File(System.getProperty("user.dir"))) { it.parentFile }
            .first { java.io.File(it, rel).isFile }
        val engine = java.io.File(base, rel).readText()
        assertTrue(engine.contains("callVideoProfile = { desktopCallVideoProfile(_settings.value.performanceMode) }"))
        assertTrue(engine.contains("val hardwareVideo = callsImpl == null && WebRtc.supportsHardwareH264"))
        assertTrue(engine.contains("if (hardwareVideo) add(FEATURE_HW_VIDEO)"))
        assertTrue(engine.contains("localHardwareVideo = hardwareVideo,"))
    }
}
