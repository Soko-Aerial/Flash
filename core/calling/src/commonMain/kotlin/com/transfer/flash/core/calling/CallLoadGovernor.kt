package com.transfer.flash.core.calling

import com.transfer.flash.core.common.perf.FlashThermalStatus

/**
 * How far a 1:1 call's camera sender is stepped down because this device is busy or hot
 * (`docs/audit/2026-12-04-webrtc-video-call-cpu-review.md` §2.2 / §3 item 2).
 *
 * [CallQualityGovernor] only reads the network, so on a clean LAN a phone or a desktop encoding
 * software VP8 stayed at full resolution and frame rate even at 100 % CPU. This ladder is the
 * device side: it is combined with the network concession by taking the larger downscale and the
 * smaller frame-rate cap, so neither governor can undo the other.
 */
internal enum class LoadStep(
    /** Extra downscale for the camera encoding (1.0 = none). */
    val scaleResolutionDownBy: Double,
    /** Frame-rate cap, or null for the tier's own rate. */
    val maxFramerate: Int?,
) {
    NONE(scaleResolutionDownBy = 1.0, maxFramerate = null),

    /** About 30 % of the pixels per second of NONE at 30 fps (1/1.5² of the pixels, at 20 fps). */
    LIGHT(scaleResolutionDownBy = 1.5, maxFramerate = 20),

    /** A quarter of the pixels at 15 fps: a talking head stays readable. */
    HEAVY(scaleResolutionDownBy = 2.0, maxFramerate = 15),
}

/**
 * Pure, single-threaded: the session feeds it once per stats sample, on its media thread.
 *
 * - Heat decides a floor at once: MODERATE → at least [LoadStep.LIGHT], SEVERE or worse →
 *   [LoadStep.HEAVY]. Heat is the platform's own verdict, so it needs no sustain window.
 * - CPU (this process's share of all cores) at or above [highCpuPercent] for [stepDownAfterMs]
 *   steps down one rung; at or below [lowCpuPercent] for [stepUpAfterMs] steps up one rung. The
 *   asymmetric windows and the dead band between the thresholds stop it oscillating; an unknown
 *   CPU reading (null) neither starts nor resets either window.
 */
internal class CallLoadGovernor(
    private val highCpuPercent: Double = DEFAULT_HIGH_CPU_PERCENT,
    private val lowCpuPercent: Double = DEFAULT_LOW_CPU_PERCENT,
    private val stepDownAfterMs: Long = 8_000L,
    private val stepUpAfterMs: Long = 30_000L,
) {
    init {
        require(lowCpuPercent < highCpuPercent) { "lowCpuPercent must be below highCpuPercent" }
    }

    /** The CPU-driven rung (heat is applied on top in [onSample]). */
    private var cpuStep: LoadStep = LoadStep.NONE
    private var highSince: Long? = null
    private var lowSince: Long? = null

    /** The rung last returned. */
    var current: LoadStep = LoadStep.NONE
        private set

    /** One sample. Returns the new rung when it changed, else null. */
    fun onSample(nowMs: Long, cpuPercent: Double?, thermal: FlashThermalStatus): LoadStep? {
        if (cpuPercent != null) {
            when {
                cpuPercent >= highCpuPercent -> {
                    lowSince = null
                    val since = highSince ?: nowMs.also { highSince = it }
                    if (nowMs - since >= stepDownAfterMs && cpuStep != LoadStep.HEAVY) {
                        cpuStep = LoadStep.entries[cpuStep.ordinal + 1]
                        highSince = nowMs // another full window before the next rung
                    }
                }
                cpuPercent <= lowCpuPercent -> {
                    highSince = null
                    val since = lowSince ?: nowMs.also { lowSince = it }
                    if (nowMs - since >= stepUpAfterMs && cpuStep != LoadStep.NONE) {
                        cpuStep = LoadStep.entries[cpuStep.ordinal - 1]
                        lowSince = nowMs
                    }
                }
                else -> {
                    highSince = null
                    lowSince = null
                }
            }
        }
        val heatFloor = when {
            thermal >= FlashThermalStatus.SEVERE -> LoadStep.HEAVY
            thermal >= FlashThermalStatus.MODERATE -> LoadStep.LIGHT
            else -> LoadStep.NONE
        }
        val next = if (heatFloor.ordinal > cpuStep.ordinal) heatFloor else cpuStep
        if (next == current) return null
        current = next
        return next
    }

    companion object {
        /**
         * Provisional, like [CallHealthMonitor.DEFAULT_CPU_THRESHOLD_PERCENT] (owed: `PERF-C01`):
         * a 1:1 call using a third of every core is far above what an idle call costs, on a
         * phone or an 8-core desktop alike.
         */
        const val DEFAULT_HIGH_CPU_PERCENT: Double = 35.0
        const val DEFAULT_LOW_CPU_PERCENT: Double = 18.0

        /** The send settings for [network] (the voice governor's rung) combined with [load]. */
        fun combinedScale(network: VideoConcession, load: LoadStep): Double =
            maxOf(network.scaleResolutionDownBy, load.scaleResolutionDownBy)

        /** The frame-rate cap: the load cap or the tier's rate, whichever is lower. */
        fun combinedFramerate(tierFps: Int, load: LoadStep): Int =
            load.maxFramerate?.let { minOf(it, tierFps) } ?: tierFps
    }
}
