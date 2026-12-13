package com.transfer.flash.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.core.messaging.util.sampleFlashConversationState
import com.transfer.flash.ui.chat.FlashBackdrop
import com.transfer.flash.ui.chat.FlashBackdropRect
import com.transfer.flash.ui.chat.FlashConversationScreen
import com.transfer.flash.ui.chat.flashBackdropBlur
import com.transfer.flash.ui.chat.flashBackdropSource
import com.transfer.flash.ui.chat.rememberFlashBackdrop
import com.transfer.flash.ui.theme.FlashBlurCapability
import com.transfer.flash.ui.theme.FlashChromeBlur
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/**
 * Phase 2 render & lifecycle verification for [FlashBackdrop], [flashBackdropSource], and
 * [flashBackdropBlur] using real Skia rendering (`ImageComposeScene`).
 *
 * Covers A2.2 (zero idle records / zero idle blur passes over 120 frames of cursor + typing dot),
 * A2.3 (layer release on dispose), visual blur & edge preservation, D8 non-capturable fallback,
 * IME movement, and runtime toggle.
 */
class FlashBackdropRenderTest {

    @Test
    fun `settled chat adds zero records and zero blur passes over 120 idle frames and releases on dispose`() {
        var scrollOffset by mutableFloatStateOf(0f)
        var cursorTick by mutableIntStateOf(0)
        var showScreen by mutableStateOf(true)
        var backdropRef: FlashBackdrop? = null

        var idleRecords = -1
        var idleBlurs = -1
        var scrollRecords = 0
        var scrollBlurs = 0
        var headerUniqueLums = 0
        var topEdgeLum = 0.0
        var bottomEdgeLum = 0.0

        val width = 412
        val height = 720
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
                if (showScreen) {
                    val backdrop = rememberFlashBackdrop(enabled = true)
                    backdropRef = backdrop
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .flashBackdropSource(backdrop),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .drawBehind {
                                        val yShift = scrollOffset
                                        drawRect(Color(0xFFEBEDF2))
                                        val rowH = 48f
                                        var y = -(yShift % (rowH * 2f)) - rowH
                                        var idx = 0
                                        while (y < size.height + rowH) {
                                            drawRect(
                                                color = if (idx % 2 == 0) Color(0xFF0A7A70) else Color(0xFF171A22),
                                                topLeft = Offset(16f, y + 6f),
                                                size = Size(size.width - 32f, rowH - 12f),
                                            )
                                            drawRect(
                                                color = Color.White,
                                                topLeft = Offset(32f, y + 16f),
                                                size = Size(size.width - 64f, 12f),
                                            )
                                            y += rowH
                                            idx++
                                        }
                                    },
                            )
                        }
                        // Header bar
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(64.dp)
                                .flashBackdropBlur(
                                    backdrop = backdrop,
                                    radius = FlashChromeBlur.RADIUS_DP.dp,
                                    downsample = FlashChromeBlur.DOWNSAMPLE,
                                    blurTint = Color.White.copy(alpha = 0.84f),
                                    fallbackTint = Color.White.copy(alpha = 0.88f),
                                ),
                        ) {
                            // Animated presence / typing dot on the header
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 16.dp)
                                    .height(10.dp)
                                    .fillMaxWidth(0.05f)
                                    .drawBehind {
                                        val t = cursorTick
                                        drawRect(if (t % 2 == 0) Color(0xFF0A7A70) else Color(0xFF929BAE))
                                    },
                            )
                        }
                        // Composer bar
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(68.dp)
                                .flashBackdropBlur(
                                    backdrop = backdrop,
                                    radius = FlashChromeBlur.RADIUS_DP.dp,
                                    downsample = FlashChromeBlur.DOWNSAMPLE,
                                    blurTint = Color.White.copy(alpha = 0.88f),
                                    fallbackTint = Color.White.copy(alpha = 0.92f),
                                ),
                        ) {
                            // Blinking cursor in composer
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .padding(start = 16.dp)
                                    .height(18.dp)
                                    .fillMaxWidth(0.01f)
                                    .drawBehind {
                                        val t = cursorTick
                                        if (t % 2 == 0) drawRect(Color(0xFF171A22))
                                    },
                            )
                        }
                    }
                }
            }
        }

        try {
            SwingUtilities.invokeAndWait {
                // Scroll 10 frames and inspect pixel smoothing + edge clamping
                repeat(10) { i ->
                    scrollOffset = i * 9f
                    val img = scene.render((i + 1) * 16_000_000L)
                    if (i == 9 && img != null) {
                        val bmp = Bitmap()
                        bmp.allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
                        img.readPixels(bmp)
                        val lums = HashSet<Int>()
                        for (y in 4 until 60) {
                            val px = bmp.getColor(width / 2, y)
                            lums.add((((px shr 16) and 0xFF) * 3 + ((px shr 8) and 0xFF) * 6 + (px and 0xFF)) / 10)
                        }
                        headerUniqueLums = lums.size
                        val topPx = bmp.getColor(width / 2, 1)
                        topEdgeLum = ((topPx shr 16) and 0xFF) * 0.3 + ((topPx shr 8) and 0xFF) * 0.6 + (topPx and 0xFF) * 0.1
                        val botPx = bmp.getColor(width / 2, height - 2)
                        bottomEdgeLum = ((botPx shr 16) and 0xFF) * 0.3 + ((botPx shr 8) and 0xFF) * 0.6 + (botPx and 0xFF) * 0.1
                        bmp.close()
                    }
                    img?.close()
                }
                val b = assertNotNull(backdropRef)
                scrollRecords = b.recordCount
                scrollBlurs = b.blurPassCount
                assertFalse(b.isDisposed)
                assertFalse(b.isSourceLayerReleased)

                // Settle, then run 120 idle frames while cursor + header dot blink
                scene.render(20 * 16_000_000L)?.close()
                scene.render(21 * 16_000_000L)?.close()
                val recBefore = b.recordCount
                val blurBefore = b.blurPassCount
                repeat(120) { i ->
                    cursorTick = i + 1
                    scene.render((22 + i) * 16_000_000L)?.close()
                }
                idleRecords = b.recordCount - recBefore
                idleBlurs = b.blurPassCount - blurBefore

                // Dispose the screen and verify the GraphicsLayer is released (A2.3)
                showScreen = false
                scene.render(200 * 16_000_000L)?.close()
                assertTrue(b.isDisposed, "Backdrop must mark disposed on composition exit")
                assertTrue(b.isSourceLayerReleased, "Underlying GraphicsLayer must be released on dispose")
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }

        assertTrue(scrollRecords >= 10, "Scrolling must record source frames (got $scrollRecords)")
        assertTrue(scrollBlurs >= 20, "Scrolling must update header and composer blur layers (got $scrollBlurs)")
        assertEquals(0, idleRecords, "A2.2: settled idle frames must add zero source records")
        assertEquals(0, idleBlurs, "A2.2: settled idle frames must add zero blur passes")
        assertTrue(headerUniqueLums >= 5, "Blurred header must smooth high-contrast stripes (got $headerUniqueLums)")
        assertTrue(topEdgeLum > 180.0, "Top edge must not darken (got $topEdgeLum)")
        assertTrue(bottomEdgeLum > 180.0, "Bottom edge must not darken (got $bottomEdgeLum)")
    }

    @Test
    fun `D8 non-capturable surface falls back to Tint on intersecting bar only and IME movement updates cleanly`() {
        var scrollOffset by mutableFloatStateOf(0f)
        var composerBottomPadDp by mutableIntStateOf(0)
        var enabled by mutableStateOf(true)
        var backdropRef: FlashBackdrop? = null

        val width = 412
        val height = 720
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
                val backdrop = rememberFlashBackdrop(enabled = enabled)
                backdropRef = backdrop
                Box(Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .flashBackdropSource(backdrop),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .drawBehind {
                                    val yShift = scrollOffset
                                    drawRect(Color(0xFF0A7A70), topLeft = Offset(0f, yShift % 20f))
                                },
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(64.dp)
                            .flashBackdropBlur(
                                backdrop = backdrop,
                                radius = 16.dp,
                                downsample = 4,
                                blurTint = Color.White.copy(alpha = 0.84f),
                                fallbackTint = Color.White.copy(alpha = 0.88f),
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = composerBottomPadDp.dp)
                            .fillMaxWidth()
                            .height(68.dp)
                            .flashBackdropBlur(
                                backdrop = backdrop,
                                radius = 16.dp,
                                downsample = 4,
                                blurTint = Color.White.copy(alpha = 0.88f),
                                fallbackTint = Color.White.copy(alpha = 0.92f),
                            ),
                    )
                }
            }
        }

        try {
            SwingUtilities.invokeAndWait {
                scene.render(16_000_000L)?.close()
                val b = assertNotNull(backdropRef)

                // Register a non-capturable video rect overlapping the header only (y = 20..220)
                b.setNonCapturableBounds(listOf(FlashBackdropRect(16f, 20f, 396f, 220f)))
                val blursBefore = b.blurPassCount
                scrollOffset = 10f
                scene.render(32_000_000L)?.close()
                val blursDelta = b.blurPassCount - blursBefore
                // Only composer should blur (1 pass); header fell back to Tint (0 blur passes).
                assertEquals(1, blursDelta, "D8: only non-occluded composer should run a blur pass")

                // Clear video bounds and simulate IME opening (composer shifts up by 240 dp)
                b.setNonCapturableBounds(emptyList())
                val blursBeforeIme = b.blurPassCount
                composerBottomPadDp = 240
                scene.render(48_000_000L)?.close()
                assertTrue(b.blurPassCount > blursBeforeIme, "IME shift must re-sample composer blur region")

                // Toggle blur off while chat is open: recording stops immediately
                enabled = false
                scene.render(64_000_000L)?.close()
                val recOff = b.recordCount
                scrollOffset = 25f
                scene.render(80_000_000L)?.close()
                assertEquals(recOff, b.recordCount, "Disabling backdrop must stop recording immediately")

                // Toggle blur back on while chat is open: immediately re-records even without scrolling
                enabled = true
                scene.render(96_000_000L)?.close()
                assertTrue(b.recordCount > recOff, "Re-enabling backdrop must immediately capture a fresh frame")
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    @Test
    fun `FlashConversationScreen renders cleanly with live blur across light, dark, wallpapers, and policy toggles`() {
        var darkTheme by mutableStateOf(false)
        var wallpaper by mutableStateOf(FlashChatWallpaper.Aurora)
        var chromeGlass by mutableStateOf(true)
        var systemTransparency by mutableStateOf(true)
        var ultraLowUi by mutableStateOf(false)
        var reduceMotion by mutableStateOf(false)
        val sampleState = sampleFlashConversationState()

        val width = 412
        val height = 840
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
                FlashTheme(
                    darkTheme = darkTheme,
                    ultraLowUi = ultraLowUi,
                    motion = rememberFlashMotion(reduceMotion = reduceMotion),
                    chromeGlass = chromeGlass,
                    systemTransparency = systemTransparency,
                    blurCapability = FlashBlurCapability.Supported,
                    animatePalette = true,
                ) {
                    FlashConversationScreen(
                        state = sampleState,
                        onBack = {},
                        onSendText = {},
                        onAttachmentClick = {},
                        chatWallpaper = wallpaper,
                        chatWallpaperCustom = "#DFF1EC",
                    )
                }
            }
        }

        try {
            SwingUtilities.invokeAndWait {
                var frame = 1L
                fun pump(count: Int = 3) {
                    repeat(count) {
                        val img = scene.render(frame++ * 16_000_000L)
                        assertNotNull(img)
                        img.close()
                    }
                }
                // Light + Aurora + Blur on
                pump(3)
                // Ember wallpaper
                wallpaper = FlashChatWallpaper.Ember
                pump(2)
                // Custom wallpaper
                wallpaper = FlashChatWallpaper.Custom
                pump(2)
                // Switch to Dark during palette crossfade
                darkTheme = true
                pump(4)
                // Toggle chromeGlass off, then systemTransparency off, then ultraLowUi & reduceMotion
                chromeGlass = false
                pump(2)
                chromeGlass = true
                systemTransparency = false
                pump(2)
                systemTransparency = true
                ultraLowUi = true
                pump(2)
                ultraLowUi = false
                reduceMotion = true
                pump(2)
                reduceMotion = false
                pump(3)
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    @Test
    fun `non-multiple-of-4 dimensions keep bright top, bottom, and right edges with zero transparent fringe`() {
        // 413 x 721 with 63 dp header and 67 dp composer -> none of width, header+16, or composer+16
        // are divisible by 4. Edge-to-edge scaling in BackdropBlurNode must leave zero dark border.
        val width = 413
        val height = 721
        var topLum = 0.0
        var bottomLum = 0.0
        var rightHeaderLum = 0.0
        var rightComposerLum = 0.0
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
                val backdrop = rememberFlashBackdrop(enabled = true)
                Box(Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .flashBackdropSource(backdrop)
                            .drawBehind { drawRect(Color.White) },
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(63.dp)
                            .flashBackdropBlur(
                                backdrop = backdrop,
                                radius = 16.dp,
                                downsample = 4,
                                blurTint = Color.White.copy(alpha = 0.84f),
                                fallbackTint = Color.White.copy(alpha = 0.88f),
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(67.dp)
                            .flashBackdropBlur(
                                backdrop = backdrop,
                                radius = 16.dp,
                                downsample = 4,
                                blurTint = Color.White.copy(alpha = 0.88f),
                                fallbackTint = Color.White.copy(alpha = 0.92f),
                            ),
                    )
                }
            }
        }
        try {
            SwingUtilities.invokeAndWait {
                scene.render(16_000_000L)?.close()
                val img = assertNotNull(scene.render(32_000_000L))
                val bmp = Bitmap()
                bmp.allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
                img.readPixels(bmp)
                fun lumAt(x: Int, y: Int): Double {
                    val px = bmp.getColor(x, y)
                    return ((px shr 16) and 0xFF) * 0.3 + ((px shr 8) and 0xFF) * 0.6 + (px and 0xFF) * 0.1
                }
                topLum = lumAt(width / 2, 0)
                bottomLum = lumAt(width / 2, height - 1)
                rightHeaderLum = lumAt(width - 1, 30)
                rightComposerLum = lumAt(width - 1, height - 2)
                bmp.close()
                img.close()
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
        assertTrue(topLum >= 250.0, "Top edge must stay pure white over white backdrop (got $topLum)")
        assertTrue(bottomLum >= 250.0, "Bottom edge must not show transparent fringe (got $bottomLum)")
        assertTrue(rightHeaderLum >= 250.0, "Right header edge must not show transparent fringe (got $rightHeaderLum)")
        assertTrue(rightComposerLum >= 250.0, "Right composer edge must not show transparent fringe (got $rightComposerLum)")
    }
}
