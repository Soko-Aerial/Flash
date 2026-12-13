@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.transfer.flash.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.chat.FlashChatTextScale
import com.transfer.flash.ui.settings.FlashMessageTextPreview
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertTrue

class DesktopChatTextScaleTest {
    @Test
    fun realPreviewReflowsAtNarrowWidthAndLargeFonts() {
        val reports = File("build/reports/chat-text-size").apply { mkdirs() }
        for (os in listOf(1f, 2f)) {
            val sizes = FlashChatTextScale.entries
            val heights = IntArray(sizes.size)
            val height = if (os == 1f) 420 else 940
            SwingUtilities.invokeAndWait {
                val scene = ImageComposeScene(320 * sizes.size, height, density = Density(1f, os)) {
                    FlashTheme(darkTheme = os == 2f, motion = rememberFlashMotion(reduceMotion = true)) {
                        Row(Modifier.fillMaxSize().background(FlashTheme.colors.backgroundApp)) {
                            sizes.forEachIndexed { index, scale ->
                                // Match the Settings list inset and card padding at 320 dp.
                                Column(
                                    Modifier.width(320.dp)
                                        .padding(horizontal = FlashSpacing.space16)
                                        .padding(FlashSpacing.space12),
                                ) {
                                    FlashText(
                                        text = scale.token + "%",
                                        style = FlashTheme.typography.captionEmphasis,
                                        modifier = Modifier.padding(bottom = FlashSpacing.space8),
                                    )
                                    val direction = if (os == 1f) LayoutDirection.Ltr else LayoutDirection.Rtl
                                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                                        FlashMessageTextPreview(scale, Modifier.onSizeChanged { heights[index] = it.height })
                                    }
                                }
                            }
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                    scene.render(200_000_000L).use { frame ->
                        frame.encodeToData()!!.use { data ->
                            File(reports, "preview-${(os * 100).toInt()}.png").writeBytes(data.bytes)
                        }
                    }
                } finally {
                    scene.close()
                }
            }
            println("C5 preview heights at OS $os = " + heights.contentToString())
            assertTrue(heights.all { it in 1 until height - 60 }, heights.contentToString())
            assertTrue(heights.first() < heights.last(), heights.contentToString())
            if (os == 2f) assertTrue(heights[3] == heights[4], "130% and 150% should both reach the cap")
        }
    }
}
