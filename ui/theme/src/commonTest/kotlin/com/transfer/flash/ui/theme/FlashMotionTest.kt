package com.transfer.flash.ui.theme

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashMotionTest {

    @Test
    fun controlsUseAFastPressAndUnderdampedReleaseOnlyWhenMotionIsAllowed() {
        val motion = FlashMotion(reduceMotion = false)
        assertEquals(motion.pressSpec<Float>(), motion.controlScaleSpec(pressed = true))
        val spring = motion.controlScaleSpec(pressed = false) as SpringSpec<Float>
        assertEquals(0.50f, spring.dampingRatio)
        assertEquals(800f, spring.stiffness)
        for (pressed in listOf(true, false)) {
            assertTrue(FlashMotion(reduceMotion = true).controlScaleSpec(pressed) is SnapSpec<Float>)
        }
    }

    @Test
    fun slowMillis_isTightenedTo180ms_andPressIsFasterThanRelease() {
        assertEquals(180, FlashMotion.SlowMillis)
        assertTrue(FlashMotion.PressMillis < FlashMotion.ReleaseMillis)
        assertTrue(FlashMotion.PressMillis <= 80)
    }

    @Test
    fun normalMotion_exposesTightTokensAndAsymmetricPressReleaseSpecs() {
        val motion = FlashMotion(reduceMotion = false)
        assertEquals(120, motion.fastMillis)
        assertEquals(200, motion.normalMillis)
        assertEquals(180, motion.slowMillis)
        assertEquals(400, motion.emphasisMillis)
        assertEquals(FlashMotion.PressMillis, motion.pressMillis)
        assertEquals(FlashMotion.ReleaseMillis, motion.releaseMillis)

        val press = motion.pressSpec<Float>() as TweenSpec<Float>
        val release = motion.releaseSpec<Float>() as TweenSpec<Float>
        assertTrue(press.durationMillis < release.durationMillis)
        assertEquals(press, motion.pressReleaseSpec<Float>(pressed = true))
        assertEquals(release, motion.pressReleaseSpec<Float>(pressed = false))
    }

    @Test
    fun reduceMotion_collapsesDurationsToZeroAndSpecsToSnap() {
        val motion = FlashMotion(reduceMotion = true)
        assertEquals(0, motion.fastMillis)
        assertEquals(0, motion.normalMillis)
        assertEquals(0, motion.slowMillis)
        assertEquals(0, motion.emphasisMillis)
        assertEquals(0, motion.pressMillis)
        assertEquals(0, motion.releaseMillis)
        assertTrue(motion.pressSpec<Float>() is SnapSpec<Float>)
        assertTrue(motion.releaseSpec<Float>() is SnapSpec<Float>)
        assertTrue(motion.springSnappySpec<Float>() is SnapSpec<Float>)
    }
}
