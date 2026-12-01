package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import com.transfer.flash.ui.theme.FlashColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * 2026-12-01 (ERROR-1083): the shared wash is built once and reused by every bubble on every frame.
 *
 * The draw node asks [FlashViewportAnchor.brush] once per bubble per drawn frame. These cases
 * simulate a long scroll (many bubbles x many frames) and count how often the brush is built:
 * only a window-height or palette change may rebuild it.
 */
class FlashViewportAnchorTest {

    private var factoryCalls = 0
    private val anchor = FlashViewportAnchor { _: Float, stops: List<Color> ->
        factoryCalls++
        SolidColor(stops.last()) as Brush
    }

    @Test
    fun `a scroll of thousands of bubble draws builds the brush once`() {
        val colors = FlashColors.light()
        val first = anchor.brush(2400f, colors, dark = false)
        repeat(120) { // frames
            repeat(30) { // visible outgoing bubbles
                assertSame(first, anchor.brush(2400f, colors, dark = false))
            }
        }
        assertEquals(1, factoryCalls)
        assertEquals(1, anchor.brushBuilds)
    }

    @Test
    fun `an equal palette instance does not rebuild, a new height or accent does`() {
        anchor.brush(2400f, FlashColors.dark(), dark = true)
        anchor.brush(2400f, FlashColors.dark(), dark = true) // equal tokens, different instance
        assertEquals(1, factoryCalls)
        anchor.brush(1800f, FlashColors.dark(), dark = true) // rotation / window resize
        assertEquals(2, factoryCalls)
        anchor.brush(1800f, FlashColors.dark().withAccent(Color(0xFFE8950A)), dark = true)
        assertEquals(3, factoryCalls)
        anchor.brush(1800f, FlashColors.dark().withAccent(Color(0xFFE8950A)), dark = true)
        assertEquals(3, factoryCalls)
    }
}
