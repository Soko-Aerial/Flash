@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import com.sun.management.OperatingSystemMXBean
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.perf.FlashDeviceProfile
import com.transfer.flash.core.common.perf.FlashPerformanceClassifier
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.common.perf.FlashPerformanceVerdict
import java.lang.management.ManagementFactory

/**
 * What Settings, Appearance, Performance "Automatic" means on a computer (ERROR-1171): the same classifier Android uses,
 * fed with the two facts a JVM can state for certain. It used to mean High on every machine.
 */
internal object DesktopPerformance {

    /** Read once per process, on first use. Not stored: a computer that gains memory is read again at the next start. */
    val detected: FlashPerformanceVerdict by lazy {
        FlashPerformanceClassifier.classify(readProfile()).also {
            FlashLog.i("PERF", "Performance tier detected=${it.mode} reason=${it.reason}")
        }
    }

    /**
     * Installed memory and usable processor threads. Everything else stays unknown, which the classifier ignores: the
     * window is not the screen, the Android fields do not apply, and whether the video encoder is hardware is only known
     * once WebRTC has loaded.
     */
    internal fun readProfile(): FlashDeviceProfile = FlashDeviceProfile(
        totalRamMb = totalRamMb(),
        cpuCores = Runtime.getRuntime().availableProcessors(),
    )

    // totalPhysicalMemorySize: its replacement needs a JDK 14 API level. The packaged app needs the jdk.management
    // module for this class (desktop/build.gradle.kts); without it the read fails and memory counts as unknown.
    @Suppress("DEPRECATION")
    private fun totalRamMb(): Int = runCatching {
        val bytes = (ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean).totalPhysicalMemorySize
        if (bytes > 0L) (bytes / (1024L * 1024L)).toInt() else FlashDeviceProfile.UNKNOWN_INT
    }.getOrDefault(FlashDeviceProfile.UNKNOWN_INT)
}

/** The tier in force: the one the person pinned, otherwise what the hardware says. */
internal fun DesktopSettings.effectivePerformance(
    detected: FlashPerformanceMode = DesktopPerformance.detected.mode,
): FlashPerformanceMode = performanceMode ?: detected
