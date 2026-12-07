package com.transfer.flash.core.calling

import com.transfer.flash.core.common.perf.FlashThermalStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Audit 2026-12-04 §3 item 2: the 1:1 call's device-load step-down. */
class CallLoadGovernorTest {
    private val cool = FlashThermalStatus.NONE

    /** Feeds one sample a second from [fromMs] for [seconds] at [cpu]; returns every change. */
    private fun CallLoadGovernor.run(fromMs: Long, seconds: Int, cpu: Double?, thermal: FlashThermalStatus = cool): List<LoadStep> =
        (0..seconds).mapNotNull { onSample(fromMs + it * 1_000L, cpu, thermal) }

    @Test
    fun sustainedHighCpuStepsDownOneRungPerWindow() {
        val g = CallLoadGovernor()
        assertEquals(emptyList(), g.run(0, 7, cpu = 60.0), "not before 8 s")
        assertEquals(listOf(LoadStep.LIGHT), g.run(8_000, 0, cpu = 60.0))
        assertEquals(listOf(LoadStep.HEAVY), g.run(9_000, 8, cpu = 60.0))
        assertEquals(emptyList(), g.run(18_000, 30, cpu = 90.0), "HEAVY is the floor")
    }

    @Test
    fun aShortSpikeDoesNothing() {
        val g = CallLoadGovernor()
        assertEquals(emptyList(), g.run(0, 5, cpu = 80.0))
        assertEquals(emptyList(), g.run(6_000, 0, cpu = 25.0)) // dead band resets the window
        assertEquals(emptyList(), g.run(7_000, 6, cpu = 80.0))
        assertEquals(LoadStep.NONE, g.current)
    }

    @Test
    fun recoveryNeedsThirtyQuietSeconds() {
        val g = CallLoadGovernor()
        g.run(0, 8, cpu = 60.0)
        assertEquals(LoadStep.LIGHT, g.current)
        assertEquals(emptyList(), g.run(9_000, 29, cpu = 10.0))
        assertEquals(listOf(LoadStep.NONE), g.run(39_000, 0, cpu = 10.0))
    }

    @Test
    fun anUnknownCpuReadingNeitherStartsNorResetsAWindow() {
        val g = CallLoadGovernor()
        g.run(0, 4, cpu = 60.0)
        assertEquals(emptyList(), g.run(5_000, 2, cpu = null))
        assertEquals(listOf(LoadStep.LIGHT), g.run(8_000, 0, cpu = 60.0))
    }

    @Test
    fun heatIsAnImmediateFloorAndReleasesWithIt() {
        val g = CallLoadGovernor()
        assertEquals(LoadStep.LIGHT, g.onSample(0, 5.0, FlashThermalStatus.MODERATE))
        assertEquals(LoadStep.HEAVY, g.onSample(1_000, 5.0, FlashThermalStatus.SEVERE))
        assertNull(g.onSample(2_000, 5.0, FlashThermalStatus.CRITICAL))
        assertEquals(LoadStep.NONE, g.onSample(3_000, 5.0, cool))
    }

    @Test
    fun theNetworkAndLoadLaddersCombineByTheStricterValue() {
        for (network in VideoConcession.entries) {
            for (load in LoadStep.entries) {
                val scale = CallLoadGovernor.combinedScale(network, load)
                assertEquals(maxOf(network.scaleResolutionDownBy, load.scaleResolutionDownBy), scale)
            }
        }
        assertEquals(30, CallLoadGovernor.combinedFramerate(30, LoadStep.NONE))
        assertEquals(20, CallLoadGovernor.combinedFramerate(30, LoadStep.LIGHT))
        assertEquals(15, CallLoadGovernor.combinedFramerate(30, LoadStep.HEAVY))
        assertEquals(15, CallLoadGovernor.combinedFramerate(15, LoadStep.LIGHT), "never raises a lower tier rate")
    }

    @Test
    fun thresholdsMustLeaveADeadBand() {
        assertFailsWith<IllegalArgumentException> { CallLoadGovernor(highCpuPercent = 20.0, lowCpuPercent = 20.0) }
    }
}
