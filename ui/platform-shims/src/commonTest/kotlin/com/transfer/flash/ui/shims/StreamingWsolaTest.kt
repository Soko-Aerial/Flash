package com.transfer.flash.ui.shims

import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The streaming time-stretcher's contract.
 *
 * These cases are the ones a device cannot prove cheaply and a golden file would hide: identity at 1x,
 * the duration ratios 1.5x/2x are supposed to produce, continuity across a mid-stream speed change,
 * and the bounded-memory invariant the whole rewrite exists for. Pure arithmetic, so it runs on every
 * target with no decoder, no mixer and no phone.
 */
class StreamingWsolaTest {

    private val rate = 16_000

    @Test
    fun `identity speed returns the same samples`() {
        val input = chirp(16_000)
        val output = stretch(1.0f, input)

        // 1.0x is the file, sample for sample — the same guarantee the old `Clip` path gave.
        assertEquals(input.size, output.size)
        assertTrue(input.contentEquals(output))
    }

    @Test
    fun `identity speed keeps interleaved stereo channels aligned`() {
        val input = chirp(8_000, channels = 2)
        val output = stretch(1.0f, input, channels = 2)

        assertEquals(input.size, output.size)
        assertTrue(input.contentEquals(output))
    }

    @Test
    fun `two times speed halves the duration within a small tolerance`() {
        val input = chirp(64_000)
        val output = stretch(2.0f, input)
        val ratio = output.size.toDouble() / input.size.toDouble()

        // A hop needs a full window of lookahead, so the tail is truncated; the ratio stays just above
        // 0.5 rather than exactly at it.
        assertTrue(ratio in 0.45..0.55, "2x duration ratio was $ratio")
        assertTrue(output.any { it != 0.toShort() }, "2x produced no audio")
    }

    @Test
    fun `one and a half speed lands within two percent of two thirds`() {
        val input = chirp(64_000)
        val output = stretch(1.5f, input)
        val ratio = output.size.toDouble() / input.size.toDouble()

        assertTrue(abs(ratio - 2.0 / 3.0) < 0.02, "1.5x duration ratio was $ratio")
    }

    @Test
    fun `leaving direct playback does not replay the previous hop`() {
        val wsola = StreamingWsola(1, rate)
        val direct = ShortArray(wsola.windowFrames * 2) { 12_000 }
        val output = ShortArray(wsola.outputCapacityFrames)
        assertEquals(direct.size, wsola.process(direct.size, direct, output))

        wsola.setSpeed(1.5f)
        val fresh = ShortArray(wsola.windowFrames * 2) { -8_000 }
        assertTrue(wsola.process(fresh.size, fresh, output) > 0)
        assertEquals(-8_000, output[0].toInt(), "The first stretched frame replayed direct audio")
    }

    @Test
    fun `returning to direct playback crossfades the pending stretched overlap`() {
        val wsola = StreamingWsola(1, rate)
        val hop = wsola.windowFrames / 2
        val boundary = hop * 3 / 2
        val input = ShortArray(wsola.windowFrames * 2) { if (it < boundary) 8_000 else -8_000 }
        val oneHop = ShortArray(hop)
        wsola.setSpeed(1.5f)
        assertEquals(hop, wsola.process(input.size, input, oneHop))

        wsola.setSpeed(1f)
        assertEquals(hop, wsola.process(0, EMPTY, oneHop))
        assertTrue(oneHop[0] > 7_000, "The first direct frame ignored the pending overlap")
        assertEquals(-8_000, oneHop.last().toInt())
    }

    @Test
    fun `returning to 1x from 1_5x and 2x aligns the crossfade instead of comb filtering`() {
        // ERROR-1080's sibling (TGFIX finding 7): the switch back to direct playback used to crossfade
        // the stretched overlap against the unaligned analysis position. For a tone whose phase is off
        // by half a period the two cancel and the level collapses mid-crossfade (a comb-filtered hop).
        val amplitude = 9_000.0
        var worst = Double.MAX_VALUE
        var worstCase = ""
        for (speed in listOf(1.5f, 2f)) {
            for (frequency in listOf(110.0, 147.0, 196.0, 262.0, 330.0, 440.0, 523.0)) {
                for (switchBlock in 1..3) {
                    val period = (rate / frequency).toInt()
                    val tone = ShortArray(rate * 2) { (sin(2.0 * Math.PI * frequency * it / rate) * amplitude).toInt().toShort() }
                    val wsola = StreamingWsola(1, rate)
                    val output = ShortArray(wsola.outputCapacityFrames)
                    val collector = Collector()
                    wsola.setSpeed(speed)
                    val block = 1_024
                    feedRange(wsola, tone, 0, block * switchBlock, output, collector)
                    val switchAt = collector.size
                    wsola.setSpeed(1f)
                    feedRange(wsola, tone, block * switchBlock, block * (switchBlock + 4), output, collector)
                    val data = collector.toArray()
                    val hop = wsola.windowFrames / 2
                    // Lowest local peak over any one period from just before the switch to past the crossfade.
                    var lowest = Double.MAX_VALUE
                    for (start in (switchAt - period).coerceAtLeast(0)..(switchAt + hop + period).coerceAtMost(data.size - period)) {
                        var peak = 0
                        for (i in start until start + period) peak = maxOf(peak, abs(data[i].toInt()))
                        lowest = minOf(lowest, peak.toDouble())
                    }
                    if (lowest < worst) {
                        worst = lowest
                        worstCase = "speed=$speed f=$frequency block=$switchBlock"
                    }
                }
            }
        }
        assertTrue(worst >= amplitude * 0.8, "level fell to ${worst.toInt()} of ${amplitude.toInt()} at $worstCase")
    }

    @Test
    fun `half speed drains each input block and doubles total duration through EOF`() {
        val wsola = StreamingWsola(1, rate)
        val input = chirp(4_096)
        val output = ShortArray(wsola.outputCapacityFrames)
        var frames = 0L
        wsola.setSpeed(0.5f)

        repeat(100) {
            var written = wsola.process(input.size, input, output)
            while (written > 0) {
                frames += written
                written = wsola.process(0, EMPTY, output)
            }
            assertTrue(wsola.retainedInputFrames < wsola.windowFrames * 2)
        }
        var written = wsola.finish(output)
        while (written > 0) {
            frames += written
            written = wsola.finish(output)
        }
        assertEquals(input.size * 200L, frames)
        assertEquals(input.size * 100L, wsola.mediaPositionFrames)
    }

    @Test
    fun `EOF flush scales a short window and includes the last audible samples`() {
        val wsola = StreamingWsola(1, rate)
        val input = ShortArray(120) { i -> (i + 1).toShort() }
        val output = ShortArray(wsola.outputCapacityFrames)
        wsola.setSpeed(1.5f)

        assertEquals(0, wsola.process(input.size, input, output))
        val frames = wsola.finish(output)
        assertEquals(80, frames)
        assertEquals(input.last(), output[frames - 1])
        assertEquals(120L, wsola.mediaPositionFrames)
        assertEquals(0, wsola.finish(output))
    }

    @Test
    fun `a speed change mid stream keeps output continuous and bounded`() {
        val input = chirp(64_000)
        val wsola = StreamingWsola(1, rate)
        val collector = Collector()
        val output = ShortArray(wsola.outputCapacityFrames)

        wsola.setSpeed(1.0f)
        feedRange(wsola, input, 0, input.size / 2, output, collector)
        wsola.setSpeed(1.5f)
        feedRange(wsola, input, input.size / 2, input.size, output, collector)
        drain(wsola, output, collector)

        val result = collector.toArray()
        val ratio = result.size.toDouble() / input.size.toDouble()
        // Half the note at 1x plus half at 1.5x: 0.5 + 0.333 = 0.833 of the input, ±5 %.
        assertTrue(ratio in 0.79..0.88, "mid-stream speed change ratio was $ratio")
        assertTrue(abs(result.size - (input.size / 2 + input.size / 3)) < input.size / 20)

        // No hop may be emitted twice: a duplicated block is the classic "the tail never advanced" bug
        // and it is invisible in a duration assertion. Compare at the synthesis hop, not the window:
        // a single duplicated hop is invisible across a whole window.
        val hop = wsola.windowFrames / 2
        var duplicates = 0
        var start = hop
        while (start + hop <= result.size) {
            if (sameRange(result, start, start - hop, hop)) duplicates++
            start += hop
        }
        assertEquals(0, duplicates, "a synthesis hop was emitted twice")
    }

    @Test
    fun `hops advance the media position by the speed times what was emitted`() {
        val wsola = StreamingWsola(1, rate)
        wsola.setSpeed(2.0f)
        val output = ShortArray(wsola.outputCapacityFrames)
        val input = chirp(32_000)

        var emitted = 0
        var produced = wsola.process(input.size, input, output)
        while (produced > 0) {
            emitted += produced
            produced = wsola.process(0, EMPTY, output)
        }

        assertTrue(emitted > 0, "the stretcher emitted nothing")
        // Pins the hop geometry: media time advances at `speed` relative to emitted frames, within the
        // one-window lookahead a hop synthesis legitimately holds back.
        val expected = emitted.toLong() * 2L
        val drift = abs(wsola.mediaPositionFrames - expected)
        assertTrue(drift <= wsola.windowFrames.toLong(), "media position $wsola.mediaPositionFrames vs $expected")
        assertEquals(0, wsola.windowFrames % 2, "the synthesis window must split into two equal hops")
    }

    @Test
    fun `every output frame is finite and the internal history stays within its bound`() {
        val wsola = StreamingWsola(1, rate)
        wsola.setSpeed(2.0f)
        val output = ShortArray(wsola.outputCapacityFrames)
        val input = chirp(4_096)

        // The bound is one caller block plus one synthesis window plus the search radius: the stretcher
        // may never retain whole seconds of audio just because it was handed them.
        val bound = 4_096 + wsola.windowFrames + wsola.windowFrames

        repeat(200) {
            var produced = wsola.process(input.size, input, output)
            assertTrue(produced <= wsola.outputCapacityFrames, "process overran the output capacity")
            while (produced > 0) {
                produced = wsola.process(0, EMPTY, output)
                assertTrue(produced <= wsola.outputCapacityFrames)
            }
            assertTrue(
                wsola.retainedInputFrames <= bound,
                "retained ${wsola.retainedInputFrames} frames, bound $bound",
            )
            assertTrue(wsola.mediaPositionFrames >= 0L)
        }

        // A reset drops everything, so a second run cannot inherit the first run's alignment.
        wsola.reset()
        assertEquals(0, wsola.retainedInputFrames)
    }

    @Test
    fun `reset restores identity for the next run`() {
        val input = chirp(16_000)
        val wsola = StreamingWsola(1, rate)
        wsola.setSpeed(2.0f)
        val output = ShortArray(wsola.outputCapacityFrames)
        val first = Collector()
        feedRange(wsola, input, 0, input.size, output, first)
        drain(wsola, output, first)
        assertTrue(first.size < input.size, "the 2x run did not compress")

        wsola.reset()
        wsola.setSpeed(1.0f)
        val second = Collector()
        feedRange(wsola, input, 0, input.size, output, second)
        drain(wsola, output, second)

        val result = second.toArray()
        assertEquals(input.size, result.size)
        assertTrue(input.contentEquals(result))
    }

    @Test
    fun `a reset seek keeps reporting media frames from the seek target`() {
        val wsola = StreamingWsola(1, rate)
        wsola.reset(startFrame = 5_000L)
        wsola.setSpeed(1.0f)
        val output = ShortArray(wsola.outputCapacityFrames)
        val frames = wsola.process(1_000, chirp(1_000), output)

        assertEquals(1_000, frames)
        assertEquals(6_000L, wsola.mediaPositionFrames)
    }

    // ---------------------------------------------------------------- helpers

    /** Linear chirp: phase-continuous, so a misaligned window is visible as a correlation dip. */
    private fun chirp(frames: Int, channels: Int = 1): ShortArray {
        val out = ShortArray(frames * channels)
        var phase = 0.0
        for (i in 0 until frames) {
            val frequency = 180.0 + 1_400.0 * i.toDouble() / frames.toDouble()
            phase += 2.0 * Math.PI * frequency / rate.toDouble()
            val sample = (sin(phase) * 9_000.0).toInt().toShort()
            for (c in 0 until channels) out[i * channels + c] = sample
        }
        return out
    }

    private fun stretch(speed: Float, input: ShortArray, channels: Int = 1): ShortArray {
        val wsola = StreamingWsola(channels, rate)
        wsola.setSpeed(speed)
        val output = ShortArray(wsola.outputCapacityFrames * channels)
        val collector = Collector()
        feedRange(wsola, input, 0, input.size / channels, output, collector, channels)
        drain(wsola, output, collector, channels)
        return collector.toArray()
    }

    private fun feedRange(
        wsola: StreamingWsola,
        input: ShortArray,
        fromFrame: Int,
        toFrame: Int,
        output: ShortArray,
        collector: Collector,
        channels: Int = 1,
    ) {
        var frame = fromFrame
        val blockFrames = 4_096
        while (frame < toFrame) {
            val count = minOf(blockFrames, toFrame - frame)
            val block = ShortArray(count * channels)
            System.arraycopy(input, frame * channels, block, 0, count * channels)
            frame += count
            var produced = wsola.process(count, block, output)
            while (produced > 0) {
                collector.add(output, produced * channels)
                produced = wsola.process(0, EMPTY, output)
            }
        }
    }

    private fun drain(
        wsola: StreamingWsola,
        output: ShortArray,
        collector: Collector,
        channels: Int = 1,
    ) {
        while (true) {
            val produced = wsola.process(0, EMPTY, output)
            if (produced <= 0) return
            collector.add(output, produced * channels)
        }
    }

    private fun sameRange(data: ShortArray, a: Int, b: Int, length: Int): Boolean {
        for (i in 0 until length) {
            if (data[a + i] != data[b + i]) return false
        }
        return true
    }

    private class Collector {
        private var data = ShortArray(64 * 1024)
        var size: Int = 0
            private set

        fun add(source: ShortArray, count: Int) {
            if (size + count > data.size) {
                data = data.copyOf(maxOf(data.size * 2, size + count))
            }
            System.arraycopy(source, 0, data, size, count)
            size += count
        }

        fun toArray(): ShortArray = data.copyOf(size)
    }

    private companion object {
        val EMPTY = ShortArray(0)
    }
}
