package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Task 7d: the structural half of the gradient work — the part a pure unit test cannot see.
 *
 * These cases pin the wiring the behaviour depends on: the list actually hands a viewport anchor and
 * a layout index to each bubble, the bubble reads its fraction from the draw phase (not composition)
 * and draws through a shaped outline rather than a clip, and the wallpaper's flat fallback is keyed
 * on `ultraLowUi` alone.
 */
class FlashChatGradientWiringTest {

    private fun uiChatFile(relativePath: String): File {
        val candidates = listOf(
            File("src/commonMain/kotlin/com/transfer/flash/ui/$relativePath"),
            File("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    private fun stripComments(source: String): String =
        source
            .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            .lineSequence()
            .map { line -> line.replace(Regex("//.*$"), "") }
            .joinToString("\n")

    @Test
    fun `the message list hands every row the viewport anchor and its layout index`() {
        val list = stripComments(uiChatFile("chat/FlashMessageList.kt").readText())
        assertTrue(
            list.contains("FlashViewportAnchor(listState)"),
            "FlashMessageList must create the anchor from its own LazyListState",
        )
        assertTrue(
            list.contains("remember(listState) { FlashViewportAnchor(listState) }"),
            "one anchor per list, not one per row",
        )
        assertTrue(list.contains("viewportAnchor = viewportAnchor"), "the bubble must receive the anchor")
        assertTrue(
            list.contains("layoutIndex = leadingListItemCount + layoutIndex"),
            "the bubble must receive the lazy-list index, offset past the banner/typing rows",
        )
    }

    @Test
    fun `the bubble draws the gradient from the draw phase through its outline`() {
        val content = stripComments(uiChatFile("chat/FlashMessageBubble.kt").readText())
        val surfaceStart = content.indexOf("private fun FlashBubbleSurface(")
        assertTrue(surfaceStart >= 0, "FlashBubbleSurface must exist")
        val surfaceEnd = content.indexOf("private fun FlashRadioDeliveryLine(")
        assertTrue(surfaceEnd > surfaceStart, "FlashRadioDeliveryLine must still follow the surface")
        val surfaceBody = content.substring(surfaceStart, surfaceEnd)

        assertTrue(surfaceBody.contains("drawWithCache"), "the gradient must be built in a draw cache")
        assertTrue(
            surfaceBody.contains("centreFraction("),
            "the viewport fraction must be read inside the draw cache, never in composition",
        )
        assertTrue(
            surfaceBody.indexOf("centreFraction(") > surfaceBody.indexOf("drawWithCache"),
            "the viewport read must follow the draw-cache entry, not sit in composition above it",
        )
        assertTrue(
            surfaceBody.contains("drawOutline("),
            "the wash must follow the bubble shape instead of a rectangular fill",
        )
        assertTrue(
            surfaceBody.contains("FlashBubbleGradientMath.enabled("),
            "the gradient must be gated by FlashBubbleGradientMath",
        )
        assertFalse(
            surfaceBody.contains(".clip(shape)"),
            "FlashBubbleSurface must not clip an idle bubble (the hot-screen regression guard)",
        )
        assertFalse(
            surfaceBody.contains("animateFloatAsState("),
            "FlashBubbleSurface must not allocate an animator per idle bubble",
        )
        assertTrue(
            surfaceBody.contains("if (isDesktopChatPlatform)"),
            "the right-click handler must stay gated behind isDesktopChatPlatform",
        )
        // The flat path must survive verbatim for every ineligible bubble.
        assertTrue(
            surfaceBody.contains("Modifier.background(surfaceBackground, shape)"),
            "the non-gradient path must keep today's flat background",
        )
    }

    @Test
    fun `the wallpaper gradients are drawn from stops and flatten only under ultraLowUi`() {
        val wallpaper = stripComments(uiChatFile("chat/FlashChatWallpaper.kt").readText())
        assertTrue(
            wallpaper.contains("Brush.linearGradient("),
            "a multi-stop wallpaper must be drawn as a gradient",
        )
        assertTrue(
            wallpaper.contains("stops.size >= 2"),
            "the gradient branch must be chosen by the stop count",
        )
        assertTrue(
            wallpaper.contains("val flat = FlashTheme.ultraLowUi"),
            "the flat fallback is gated on ultraLowUi only",
        )
        assertFalse(
            wallpaper.contains("FlashTheme.minimalChrome"),
            "minimalChrome must not flatten the wallpaper (the old header comment claimed it did)",
        )
        // The gradient is painted on the list, so it is viewport-anchored and does not scroll.
        val drawBody = wallpaper.substring(wallpaper.indexOf("internal fun DrawScope.drawChatWallpaper("))
        assertTrue(drawBody.contains("if (flat)"), "the flat gate must return before any pattern is drawn")
    }
}
