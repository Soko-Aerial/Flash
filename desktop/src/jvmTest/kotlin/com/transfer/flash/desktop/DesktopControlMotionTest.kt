@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package com.transfer.flash.desktop

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import com.transfer.flash.ui.theme.rememberFlashPressScale
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopControlMotionTest {
    @Test
    fun releaseReboundsAndChangingToReducedCancelsAnActiveSpring() {
        SwingUtilities.invokeAndWait {
            var pressed by mutableStateOf(false)
            var reduced by mutableStateOf(false)
            var ultraLow by mutableStateOf(false)
            lateinit var scale: State<Float>
            val scene = ImageComposeScene(80, 80, density = Density(1f)) {
                FlashTheme(ultraLowUi = ultraLow, motion = rememberFlashMotion(reduced)) {
                    val state = rememberFlashPressScale(pressed)
                    SideEffect { scale = state }
                }
            }
            var frame = 0L
            fun sample(): Float {
                scene.render(frame++ * 16_666_667L).close()
                return scale.value
            }
            try {
                sample()
                pressed = true
                repeat(8) { sample() }
                assertEquals(0.98f, scale.value, 0.0001f)
                pressed = false
                val peak = List(30) { sample() }.max()
                assertTrue(peak in 1.002f..1.005f, "peak scale = $peak")
                assertEquals(1f, scale.value)

                pressed = true
                repeat(8) { sample() }
                pressed = false
                repeat(3) { sample() }
                assertTrue(scale.value < 1f)
                reduced = true
                repeat(12) { assertEquals(1f, sample()) }
                pressed = true
                repeat(8) { assertEquals(1f, sample()) }
                reduced = false
                ultraLow = true
                repeat(8) { assertEquals(1f, sample()) }
            } finally {
                scene.close()
            }
        }
    }
}
