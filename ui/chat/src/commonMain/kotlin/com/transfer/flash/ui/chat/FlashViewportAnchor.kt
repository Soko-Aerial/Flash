package com.transfer.flash.ui.chat

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.LayoutDirection
import com.transfer.flash.ui.theme.FlashColors
import kotlin.math.abs

/**
 * Task 7d (redesigned 2026-12-01): the ONE shared shader behind every outgoing bubble's wash.
 *
 * One instance per message list. [brush] returns a cached window-tall vertical gradient; it is
 * rebuilt only when the window height or one of the palette tokens the wash depends on changes.
 * Each bubble then draws that same brush translated by its own window position
 * ([flashBubbleWash]), so a scroll frame allocates nothing and reads no `LazyListState.layoutInfo`.
 *
 * The anchor is the window, not the list viewport: the message list fills the chat pane (and, with
 * the chrome-behind-content layout, runs under the header and composer), so the two differ only by
 * the system bars, and window coordinates are available to every bubble without the list publishing
 * its own bounds.
 *
 * `public` with an `internal` constructor because [FlashMessageBubble] is a public composable that
 * takes one; nothing outside `:ui:chat` can build it.
 */
public class FlashViewportAnchor internal constructor(
    private val brushFactory: (heightPx: Float, stops: List<Color>) -> Brush,
) {
    internal constructor() : this(::windowWashBrush)

    /** How many times the shared brush was (re)built. Exposed for the allocation test. */
    internal var brushBuilds: Int = 0
        private set

    private var cachedBrush: Brush? = null
    private var cachedHeight = -1f
    private var cachedColors: FlashColors? = null
    private var cachedDark = false
    private var cachedBase = Color.Unspecified
    private var cachedAccent = Color.Unspecified
    private var cachedText = Color.Unspecified
    private var cachedTimestamp = Color.Unspecified
    private var cachedTick = Color.Unspecified

    /**
     * The shared wash for a window [heightPx] tall. Allocation-free on a cache hit: the colour
     * comparison is identity first, then five value-class token compares.
     */
    internal fun brush(heightPx: Float, colors: FlashColors, dark: Boolean): Brush {
        val cached = cachedBrush
        if (cached != null && heightPx == cachedHeight && dark == cachedDark && sameTokens(colors)) {
            return cached
        }
        val built = brushFactory(heightPx, FlashBubbleGradientMath.viewportStops(colors, dark))
        brushBuilds++
        cachedBrush = built
        cachedHeight = heightPx
        cachedDark = dark
        cachedColors = colors
        cachedBase = colors.chatBgOutgoing
        cachedAccent = colors.accentFill
        cachedText = colors.chatTextOutgoing
        cachedTimestamp = colors.chatTextTimestampOutgoing
        cachedTick = colors.accentPrimary
        return built
    }

    private fun sameTokens(colors: FlashColors): Boolean {
        if (colors === cachedColors) return true
        val same = colors.chatBgOutgoing == cachedBase &&
            colors.accentFill == cachedAccent &&
            colors.chatTextOutgoing == cachedText &&
            colors.chatTextTimestampOutgoing == cachedTimestamp &&
            colors.accentPrimary == cachedTick
        if (same) cachedColors = colors
        return same
    }
}

private fun windowWashBrush(heightPx: Float, stops: List<Color>): Brush =
    ShaderBrush(LinearGradientShader(from = Offset.Zero, to = Offset(0f, heightPx), colors = stops))

/**
 * Paints the outgoing bubble's fill as a window of [anchor]'s shared wash, clipped to [shape].
 *
 * The node records its window top in `onGloballyPositioned` (a plain field, not snapshot state) and
 * invalidates only its own draw when that moved by at least a pixel. The draw translates the
 * canvas by `-windowTop` and fills a cached outline path that is shifted in place by the same
 * amount, so the shader is sampled in window space. No `Brush`, `Path` or list is allocated per
 * frame; the path is rebuilt only when the bubble's size, shape or layout direction changes.
 */
internal fun Modifier.flashBubbleWash(
    anchor: FlashViewportAnchor,
    shape: Shape,
    colors: FlashColors,
    dark: Boolean,
): Modifier = this then BubbleWashElement(anchor, shape, colors, dark)

private data class BubbleWashElement(
    val anchor: FlashViewportAnchor,
    val shape: Shape,
    val colors: FlashColors,
    val dark: Boolean,
) : ModifierNodeElement<BubbleWashNode>() {
    override fun create(): BubbleWashNode = BubbleWashNode(anchor, shape, colors, dark)

    override fun update(node: BubbleWashNode) {
        if (node.shape != shape) node.dropPath()
        node.anchor = anchor
        node.shape = shape
        node.colors = colors
        node.dark = dark
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "flashBubbleWash"
    }
}

internal class BubbleWashNode(
    var anchor: FlashViewportAnchor,
    var shape: Shape,
    var colors: FlashColors,
    var dark: Boolean,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {

    private var windowTop = Float.NaN
    private var windowHeight = 0f

    private var path: Path? = null
    private var pathSize = Size.Unspecified
    private var pathDirection = LayoutDirection.Ltr
    private var pathShift = 0f

    fun dropPath() {
        path = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val top = coordinates.positionInWindow().y
        val height = coordinates.findRootCoordinates().size.height.toFloat()
        if (windowTop.isNaN() || abs(top - windowTop) >= 1f || height != windowHeight) {
            windowTop = top
            windowHeight = height
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val height = windowHeight
        val top = windowTop
        if (height <= 0f || top.isNaN()) {
            // Not positioned yet (first frame): the plain fill, so nothing flashes.
            drawOutline(shape.createOutline(size, layoutDirection, this), colors.chatBgOutgoing)
            drawContent()
            return
        }
        var current = path
        if (current == null || pathSize != size || pathDirection != layoutDirection) {
            current = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@draw)) }
            path = current
            pathSize = size
            pathDirection = layoutDirection
            pathShift = 0f
        }
        val delta = top - pathShift
        if (delta != 0f) {
            current.translate(Offset(0f, delta))
            pathShift = top
        }
        val brush = anchor.brush(height, colors, dark)
        translate(top = -top) {
            drawPath(current, brush)
        }
        drawContent()
    }
}
