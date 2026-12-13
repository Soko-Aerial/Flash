package com.transfer.flash.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.theme.FlashChromeBlur
import kotlin.math.abs

/**
 * Per-conversation backdrop capture holder (ADR-403, Approach A).
 *
 * Owns one [GraphicsLayer] recorded inside the conversation content's own draw pass
 * ([flashBackdropSource]) and coordinates at most two downsampled chrome blur slots
 * ([flashBackdropBlur] for the header and the composer).
 *
 * Security (D7 / §5.1): captured content stays in-process inside GPU/Skia layers, is never written
 * to disk, logged, or sent, and every layer is released in [release] (invoked from `onDispose`).
 *
 * Performance (D3 / EXP-148): no snapshot state is mutated during draw, and every modifier carries
 * its own `graphicsLayer { }` boundary so idle animations on sibling bars (blinking cursor,
 * presence pulse, typing indicator) add zero source records and zero blur passes.
 */
public class FlashBackdrop internal constructor(
    private val graphicsContext: GraphicsContext,
) {
    internal val sourceLayer: GraphicsLayer = graphicsContext.createGraphicsLayer()

    /** Window-space bounds of the recorded conversation content Box. */
    internal val contentBounds: FlashBackdropRect = FlashBackdropRect()

    /** Monotonic counter incremented each time [sourceLayer] is recorded. */
    internal var sourceGeneration: Long = 0L
        private set

    /** Diagnostic counter: how many times [sourceLayer] was recorded (for idle-cost tests / BLUR-03). */
    public var recordCount: Int = 0
        private set

    /** Diagnostic counter: how many times a downsampled blur layer was re-recorded. */
    public var blurPassCount: Int = 0
        private set

    /** When false, [flashBackdropSource] skips recording and draws content directly with zero capture cost. */
    internal var enabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                sourceNode?.invalidateDraw()
                for (i in slots.indices) {
                    slots[i].invalidateDraw()
                }
            }
        }

    /** True once [release] has disposed the layers; all draw operations become safe no-ops. */
    public var isDisposed: Boolean = false
        private set

    /** True once the underlying source [GraphicsLayer] has been released back to [GraphicsContext]. */
    public val isSourceLayerReleased: Boolean
        get() = sourceLayer.isReleased

    /**
     * D8: optional window-space bounds of non-capturable surfaces (e.g., `SurfaceView`) under the
     * chat. Currently empty on both Android (`TextureView` in full-screen viewer) and desktop
     * (`ImageBitmap`), but checked on every blur draw so any future native surface safely falls back
     * to Tint instead of showing a black hole.
     */
    internal val nonCapturableBounds: MutableList<FlashBackdropRect> = mutableListOf()

    /**
     * Replaces the current set of non-capturable surface bounds (D8) and invalidates attached
     * chrome slots so they immediately switch between Blur and Tint.
     */
    public fun setNonCapturableBounds(bounds: List<FlashBackdropRect>) {
        nonCapturableBounds.clear()
        for (i in bounds.indices) {
            val r = bounds[i]
            if (!r.isEmpty) {
                nonCapturableBounds.add(FlashBackdropRect(r.left, r.top, r.right, r.bottom))
            }
        }
        for (i in slots.indices) {
            slots[i].invalidateDraw()
        }
    }

    private var sourceNode: BackdropSourceNode? = null
    private val slots: MutableList<BackdropBlurNode> = ArrayList(2)

    internal fun registerSource(node: BackdropSourceNode) {
        sourceNode = node
    }

    internal fun unregisterSource(node: BackdropSourceNode) {
        if (sourceNode === node) sourceNode = null
    }

    internal fun registerSlot(node: BackdropBlurNode) {
        if (node !in slots) slots.add(node)
    }

    internal fun unregisterSlot(node: BackdropBlurNode) {
        slots.remove(node)
    }

    internal fun createSlotLayer(): GraphicsLayer = graphicsContext.createGraphicsLayer()

    internal fun releaseSlotLayer(layer: GraphicsLayer) {
        if (!layer.isReleased) {
            graphicsContext.releaseGraphicsLayer(layer)
        }
    }

    internal fun onSourceRecorded(density: Density, layoutDirection: LayoutDirection) {
        sourceGeneration++
        recordCount++
        for (i in slots.indices) {
            slots[i].onSourceUpdated(density, layoutDirection)
        }
    }

    internal fun onBlurPassCompleted() {
        blurPassCount++
    }

    internal fun release() {
        if (isDisposed) return
        isDisposed = true
        sourceNode = null
        for (i in slots.indices) {
            slots[i].releaseOwnedLayer()
        }
        slots.clear()
        if (!sourceLayer.isReleased) {
            graphicsContext.releaseGraphicsLayer(sourceLayer)
        }
    }
}

/**
 * Conversation-scoped [FlashBackdrop] provided around the conversation `Scaffold` so
 * [flashChromeGlass] on the header and composer can sample the conversation content without
 * exposing captured content to sheets, dialogs, or screens outside the conversation (D2, D7).
 */
internal val LocalFlashBackdrop = compositionLocalOf<FlashBackdrop?> { null }

/**
 * Remembers one [FlashBackdrop] for the current conversation screen and releases all owned
 * [GraphicsLayer]s when the screen leaves composition (A2.3 / §5.1).
 */
@Composable
public fun rememberFlashBackdrop(enabled: Boolean = true): FlashBackdrop {
    val graphicsContext = LocalGraphicsContext.current
    val backdrop = remember(graphicsContext) { FlashBackdrop(graphicsContext) }
    backdrop.enabled = enabled
    DisposableEffect(backdrop) {
        onDispose { backdrop.release() }
    }
    return backdrop
}

/**
 * Captures the conversation content (wallpaper + message list) into [backdrop]'s [GraphicsLayer]
 * inside its own draw pass and draws it normally (D2, D3).
 *
 * Includes a `.graphicsLayer { }` boundary so sibling invalidations (blinking cursor, header
 * animations) never cause the content layer to re-record while idle (EXP-148 finding 1).
 */
public fun Modifier.flashBackdropSource(backdrop: FlashBackdrop): Modifier =
    this
        .graphicsLayer { }
        .then(BackdropSourceElement(backdrop))

/**
 * Draws the blurred, downsampled region of [backdrop] under this chrome node's bounds, sampled
 * with a margin equal to [radius] so edges do not darken (D2, D4).
 *
 * When [blurTint] / [fallbackTint] are non-transparent, this modifier also paints the surface tint:
 * [blurTint] over the blurred copy, or [fallbackTint] whenever the backdrop is not ready yet or a
 * non-capturable surface intersects the sampling area (D8).
 *
 * Includes a `.graphicsLayer { }` boundary so this chrome bar is isolated from the content layer
 * (EXP-148 finding 1).
 */
public fun Modifier.flashBackdropBlur(
    backdrop: FlashBackdrop,
    radius: Dp = FlashChromeBlur.RADIUS_DP.dp,
    downsample: Int = FlashChromeBlur.DOWNSAMPLE,
    blurTint: Color = Color.Transparent,
    fallbackTint: Color = Color.Transparent,
): Modifier =
    this
        .graphicsLayer { }
        .then(BackdropBlurElement(backdrop, radius, downsample, blurTint, fallbackTint))

private data class BackdropSourceElement(
    val backdrop: FlashBackdrop,
) : ModifierNodeElement<BackdropSourceNode>() {
    override fun create(): BackdropSourceNode = BackdropSourceNode(backdrop)

    override fun update(node: BackdropSourceNode) {
        if (node.backdrop !== backdrop) {
            node.rebindBackdrop(backdrop)
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "flashBackdropSource"
    }
}

internal class BackdropSourceNode(
    var backdrop: FlashBackdrop,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {

    private var activeDrawScope: ContentDrawScope? = null

    // Reusable lambda: avoids per-frame lambda allocation when calling `GraphicsLayer.record`.
    private val recordBlock: DrawScope.() -> Unit = {
        activeDrawScope?.drawContent()
    }

    override fun onAttach() {
        backdrop.registerSource(this)
    }

    override fun onDetach() {
        backdrop.unregisterSource(this)
    }

    internal fun rebindBackdrop(next: FlashBackdrop) {
        backdrop.unregisterSource(this)
        backdrop = next
        if (isAttached) {
            backdrop.registerSource(this)
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val pos = coordinates.positionInWindow()
        val w = coordinates.size.width.toFloat()
        val h = coordinates.size.height.toFloat()
        val left = pos.x
        val top = pos.y
        val right = left + w
        val bottom = top + h
        val bounds = backdrop.contentBounds
        val moved = abs(bounds.left - left) >= 0.5f ||
            abs(bounds.top - top) >= 0.5f ||
            abs(bounds.right - right) >= 0.5f ||
            abs(bounds.bottom - bottom) >= 0.5f
        if (moved) {
            bounds.set(left, top, right, bottom)
            if (backdrop.enabled && !backdrop.isDisposed) {
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val b = backdrop
        if (!b.enabled || b.isDisposed || b.sourceLayer.isReleased || size.width < 1f || size.height < 1f) {
            drawContent()
            return
        }
        activeDrawScope = this
        try {
            b.sourceLayer.record(block = recordBlock)
        } finally {
            activeDrawScope = null
        }
        b.onSourceRecorded(this, layoutDirection)
        drawLayer(b.sourceLayer)
    }
}

private data class BackdropBlurElement(
    val backdrop: FlashBackdrop,
    val radius: Dp,
    val downsample: Int,
    val blurTint: Color,
    val fallbackTint: Color,
) : ModifierNodeElement<BackdropBlurNode>() {
    override fun create(): BackdropBlurNode =
        BackdropBlurNode(backdrop, radius, downsample, blurTint, fallbackTint)

    override fun update(node: BackdropBlurNode) {
        val backdropChanged = node.backdrop !== backdrop
        val paramsChanged = node.radius != radius || node.downsample != downsample
        val tintsChanged = node.blurTint != blurTint || node.fallbackTint != fallbackTint
        if (backdropChanged) {
            node.rebindBackdrop(backdrop)
        }
        node.radius = radius
        node.downsample = downsample
        node.blurTint = blurTint
        node.fallbackTint = fallbackTint
        if (backdropChanged || paramsChanged || tintsChanged) {
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "flashBackdropBlur"
    }
}

internal class BackdropBlurNode(
    var backdrop: FlashBackdrop,
    var radius: Dp,
    var downsample: Int,
    var blurTint: Color,
    var fallbackTint: Color,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {

    private var blurLayer: GraphicsLayer? = null

    private val chromeBounds = FlashBackdropRect()
    private val sampleRect = FlashBackdropRect()
    private val lastSampleRect = FlashBackdropRect()
    private val dsSize = FlashBackdropIntSize()

    private var valid = false
    private var lastGen = -1L
    private var lastRadiusPx = -1f
    private var lastDownsample = -1
    private var lastScaledRadius = -1f
    private var cachedBlurEffect: BlurEffect? = null

    // Fields read by [recordBlurBlock] so re-recording allocates no closure per frame.
    private var pendingInvScale = 1f
    private var pendingShiftLeft = 0f
    private var pendingShiftTop = 0f

    private val recordBlurBlock: DrawScope.() -> Unit = {
        val src = backdrop.sourceLayer
        if (!src.isReleased) {
            scale(scaleX = pendingInvScale, scaleY = pendingInvScale, pivot = Offset.Zero) {
                translate(left = pendingShiftLeft, top = pendingShiftTop) {
                    drawLayer(src)
                }
            }
        }
    }

    override fun onAttach() {
        backdrop.registerSlot(this)
        if (!backdrop.isDisposed) {
            blurLayer = backdrop.createSlotLayer()
        }
    }

    override fun onDetach() {
        backdrop.unregisterSlot(this)
        releaseOwnedLayer()
    }

    internal fun rebindBackdrop(next: FlashBackdrop) {
        backdrop.unregisterSlot(this)
        releaseOwnedLayer()
        backdrop = next
        lastGen = -1L
        valid = false
        if (isAttached) {
            backdrop.registerSlot(this)
            if (!backdrop.isDisposed) {
                blurLayer = backdrop.createSlotLayer()
            }
        }
    }

    internal fun releaseOwnedLayer() {
        blurLayer?.let { layer ->
            backdrop.releaseSlotLayer(layer)
        }
        blurLayer = null
        valid = false
        lastGen = -1L
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val pos = coordinates.positionInWindow()
        val w = coordinates.size.width.toFloat()
        val h = coordinates.size.height.toFloat()
        val left = pos.x
        val top = pos.y
        val right = left + w
        val bottom = top + h
        val moved = abs(chromeBounds.left - left) >= 0.5f ||
            abs(chromeBounds.top - top) >= 0.5f ||
            abs(chromeBounds.right - right) >= 0.5f ||
            abs(chromeBounds.bottom - bottom) >= 0.5f
        if (moved) {
            chromeBounds.set(left, top, right, bottom)
            if (chromeBounds.isEmpty) {
                valid = false
            }
            invalidateDraw()
        }
    }

    internal fun onSourceUpdated(density: Density, layoutDirection: LayoutDirection) {
        if (!isAttached) return
        if (ensureBlurred(density, layoutDirection)) {
            invalidateDraw()
        }
    }

    /**
     * Re-records [blurLayer] when the source generation, sampled rect, radius, or downsample
     * changed. Returns `true` if a new blur pass was performed.
     */
    private fun ensureBlurred(density: Density, layoutDirection: LayoutDirection): Boolean {
        val b = backdrop
        val layer = blurLayer
        if (!b.enabled || b.isDisposed || layer == null || layer.isReleased || b.sourceLayer.isReleased) {
            valid = false
            return false
        }
        if (b.sourceGeneration == 0L || chromeBounds.isEmpty || b.contentBounds.isEmpty) {
            valid = false
            return false
        }
        val radiusPx = with(density) { radius.toPx() }.coerceAtLeast(0f)
        if (FlashBackdropMath.videoIntersects(chromeBounds, b.nonCapturableBounds, radiusPx)) {
            valid = false
            return false
        }
        if (!FlashBackdropMath.sourceRect(chromeBounds, b.contentBounds, radiusPx, sampleRect)) {
            valid = false
            return false
        }
        val safeDownsample = downsample.coerceAtLeast(1)
        val unchanged = valid &&
            lastGen == b.sourceGeneration &&
            lastSampleRect.matches(sampleRect) &&
            lastRadiusPx == radiusPx &&
            lastDownsample == safeDownsample
        if (unchanged) return false

        if (!FlashBackdropMath.downsampledSize(sampleRect, safeDownsample, dsSize)) {
            valid = false
            return false
        }

        val scaledR = FlashBackdropMath.scaledRadius(radiusPx, safeDownsample)
        if (scaledR != lastScaledRadius) {
            cachedBlurEffect = if (scaledR > 0f) {
                BlurEffect(scaledR, scaledR, TileMode.Clamp)
            } else {
                null
            }
            lastScaledRadius = scaledR
        }
        layer.renderEffect = cachedBlurEffect
        layer.compositingStrategy = CompositingStrategy.Offscreen

        pendingInvScale = 1f / safeDownsample.toFloat()
        pendingShiftLeft = -sampleRect.left
        pendingShiftTop = -sampleRect.top

        layer.record(density, layoutDirection, IntSize(dsSize.width, dsSize.height), recordBlurBlock)

        lastSampleRect.copyFrom(sampleRect)
        lastGen = b.sourceGeneration
        lastRadiusPx = radiusPx
        lastDownsample = safeDownsample
        valid = true
        b.onBlurPassCompleted()
        return true
    }

    override fun ContentDrawScope.draw() {
        val b = backdrop
        val radiusPx = radius.toPx().coerceAtLeast(0f)
        val blockedByVideo = FlashBackdropMath.videoIntersects(chromeBounds, b.nonCapturableBounds, radiusPx)
        if (!blockedByVideo) {
            ensureBlurred(this, layoutDirection)
        }
        val layer = blurLayer
        if (!blockedByVideo && valid && layer != null && !layer.isReleased) {
            val safeDownsample = lastDownsample.coerceAtLeast(1).toFloat()
            val relChromeLeft = chromeBounds.left - b.contentBounds.left
            val relChromeTop = chromeBounds.top - b.contentBounds.top
            val dx = lastSampleRect.left - relChromeLeft
            val dy = lastSampleRect.top - relChromeTop
            clipRect {
                translate(left = dx, top = dy) {
                    scale(scaleX = safeDownsample, scaleY = safeDownsample, pivot = Offset.Zero) {
                        drawLayer(layer)
                    }
                }
            }
            if (blurTint.alpha > 0f) {
                drawRect(blurTint)
            }
        } else if (fallbackTint.alpha > 0f) {
            drawRect(fallbackTint)
        }
        drawContent()
    }
}
