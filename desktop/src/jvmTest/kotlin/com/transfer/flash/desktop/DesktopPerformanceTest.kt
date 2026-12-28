package com.transfer.flash.desktop

import com.transfer.flash.core.common.perf.FlashDeviceProfile
import com.transfer.flash.core.common.perf.FlashPerformanceClassifier
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ERROR-1171: "Automatic" meant High on every computer. */
class DesktopPerformanceTest {

    @Test
    fun `the profile holds this computer's real memory and processor`() {
        val profile = DesktopPerformance.readProfile()
        assertTrue(profile.totalRamMb > 256, "memory was not read: ${profile.totalRamMb}")
        assertEquals(Runtime.getRuntime().availableProcessors(), profile.cpuCores)
    }

    @Test
    fun `computers of different strength get different tiers`() {
        fun tier(ramMb: Int, cores: Int) =
            FlashPerformanceClassifier.classify(FlashDeviceProfile(totalRamMb = ramMb, cpuCores = cores)).mode
        assertEquals(FlashPerformanceMode.HIGH, tier(ramMb = 16_000, cores = 8))
        assertEquals(FlashPerformanceMode.HIGH, tier(ramMb = 7_800, cores = 4))
        assertEquals(FlashPerformanceMode.MEDIUM, tier(ramMb = 3_900, cores = 4))
        assertEquals(FlashPerformanceMode.LOW, tier(ramMb = 3_900, cores = 2))
        assertEquals(FlashPerformanceMode.LOW, tier(ramMb = 1_900, cores = 4))
        assertEquals(FlashPerformanceMode.HIGH, tier(FlashDeviceProfile.UNKNOWN_INT, cores = 8))
    }

    @Test
    fun `a pinned tier always wins over the detected one`() {
        assertEquals(FlashPerformanceMode.LOW, DesktopSettings().effectivePerformance(FlashPerformanceMode.LOW))
        for (pinned in FlashPerformanceMode.entries) {
            val settings = DesktopSettings(performanceMode = pinned)
            assertEquals(pinned, settings.effectivePerformance(FlashPerformanceMode.LOW))
        }
    }
}
