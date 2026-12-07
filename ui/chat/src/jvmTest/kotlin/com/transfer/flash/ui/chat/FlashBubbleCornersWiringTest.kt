package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * B1 wiring guard (A1.2): proves [FlashMessageBubble] routes both standard and ultra-low surfaces
 * through [FlashBubbleCorners.shapeFor] and clips both the outgoing wash and selection border to that shape.
 */
class FlashBubbleCornersWiringTest {

    private fun source(relativePath: String): String {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, relativePath)
            if (candidate.isFile) return candidate.readText()
            if (File(dir, "settings.gradle.kts").isFile) break
            dir = dir.parentFile
        }
        error("Could not locate $relativePath")
    }

    private fun stripComments(text: String): String = text
        .replace(Regex("(?m)^\\s*/\\*[\\s\\S]*?\\*/"), "")
        .lineSequence()
        .map { line -> line.replace(Regex("//.*$"), "") }
        .joinToString("\n")

    @Test
    fun `bubbleShapeFor delegates to FlashBubbleCorners and feeds wash and border`() {
        val bubble = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt"))
        val shapes = stripComments(source("ui/theme/src/commonMain/kotlin/com/transfer/flash/ui/theme/FlashShapes.kt"))

        assertTrue(shapes.contains("val bubbleInnerRadius = 6.dp"))
        assertTrue(shapes.contains("topInnerCornerRadius: Dp = cornerRadius"))
        assertTrue(bubble.contains("FlashBubbleCorners.shapeFor("))
        assertTrue(bubble.contains("bubbleShapeFor(message, FlashTheme.minimalChrome, FlashTheme.ultraLowUi)"))
        assertTrue(bubble.contains("bubbleShapeFor(message, FlashTheme.minimalChrome, ultraLowUi = true)"))
        assertTrue(bubble.contains(".flashBubbleWash(viewportAnchor, shape, colors, isDark)"))
        assertTrue(bubble.contains("Modifier.border(selectionBorder, shape)"))
        assertFalse(bubble.contains("SubcomposeLayout"))
    }
}
