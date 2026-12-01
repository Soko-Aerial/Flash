package com.transfer.flash.ui.chat

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One frame of the viewer's shared-bounds transition (UI-018 "Hero v2", ADR-382).
 *
 * Mutable on purpose: the page's `graphicsLayer` and clip read it every frame while the spring
 * runs, and a fresh object per frame is exactly the allocation the motion rules forbid. One holder
 * is remembered per viewer and refilled by [FlashMediaHeroMath.fill].
 */
public class FlashHeroFrame {
    /** Uniform page scale (1 = full viewport). */
    public var scale: Float = 1f

    /** Page translation from the viewport centre, in px. */
    public var translationX: Float = 0f
    public var translationY: Float = 0f

    /** Clip size in the page's own (unscaled) coordinates, centred on the page. */
    public var clipWidth: Float = 0f
    public var clipHeight: Float = 0f

    /** Clip corner radius in the page's own coordinates. */
    public var cornerRadius: Float = 0f

    /** False once the page has fully opened: no clip at all, so pinch-zoom is never cropped. */
    public var clipping: Boolean = false

    public fun setIdentity(viewportWidth: Float, viewportHeight: Float) {
        scale = 1f
        translationX = 0f
        translationY = 0f
        clipWidth = viewportWidth
        clipHeight = viewportHeight
        cornerRadius = 0f
        clipping = false
    }
}

/**
 * Pure geometry of the thumbnail <-> viewer transition, the drag-to-dismiss gesture and its
 * release. Free of Compose runtime types beyond [Rect] so every rule is unit-testable.
 *
 * The transition is a **crop morph**: at progress 0 the photo's fitted content is scaled to cover
 * the tile (like the tile's own centre crop) and clipped to the tile's rect and corner radius; at 1
 * it is the whole fitted photo, unclipped. Translation, scale, clip size and corner radius are all
 * functions of one progress value, so one spring drives them and an interruption (a second tap, a
 * drag mid-flight) simply retargets that spring.
 */
public object FlashMediaHeroMath {

    /** Corner radius of a chat media tile (FlashImageGrid's outer clip). */
    public const val TILE_CORNER_DP: Float = 12f

    /** Page scale at a drag of [DRAG_FULL_FRACTION] x the dismiss threshold. */
    public const val DRAG_MIN_SCALE: Float = 0.82f

    /** Drag distance, in dismiss thresholds, over which the scale and scrim reach their floor. */
    public const val DRAG_FULL_FRACTION: Float = 2f

    /** Release velocity (px/s) above which a drag dismisses regardless of distance. */
    public const val DISMISS_VELOCITY_PX_PER_SEC: Float = 900f

    /**
     * Whether the shared-bounds transition may run. Reduced motion, the ultra-low tier and the
     * minimal-chrome (LOW) tier fall back to the quick fade, as does a missing or empty rect.
     */
    public fun enabled(
        reduceMotion: Boolean,
        ultraLowUi: Boolean,
        minimalChrome: Boolean,
        origin: Rect?,
    ): Boolean = !reduceMotion && !ultraLowUi && !minimalChrome &&
        origin != null && origin.width > 0f && origin.height > 0f

    /** A window-space rect moved into the viewer's own coordinates (its root may not be at 0,0). */
    public fun toViewerSpace(window: Rect, rootLeft: Float, rootTop: Float): Rect =
        Rect(window.left - rootLeft, window.top - rootTop, window.right - rootLeft, window.bottom - rootTop)

    /**
     * The rect the close animation may fly to, or null for the fade. A tile that scrolled out of the
     * viewer (or never measured) must not pull the photo off-screen.
     */
    public fun visibleCloseTarget(target: Rect?, viewportWidth: Float, viewportHeight: Float): Rect? {
        if (target == null || target.width <= 0f || target.height <= 0f) return null
        if (viewportWidth <= 0f || viewportHeight <= 0f) return null
        val visibleWidth = min(target.right, viewportWidth) - max(target.left, 0f)
        val visibleHeight = min(target.bottom, viewportHeight) - max(target.top, 0f)
        // At least a quarter of the tile has to be on screen for the flight to read as "back to it".
        return if (visibleWidth * visibleHeight >= target.width * target.height * 0.25f) target else null
    }

    /**
     * Fills [frame] for [progress] (0 = tile, 1 = full viewer).
     *
     * [contentWidth]/[contentHeight] are the photo's pixel size; unknown (0) treats the whole
     * viewport as the content, which is the v1 behaviour. [tileCornerPx] is the tile's radius in
     * px on screen.
     */
    public fun fill(
        frame: FlashHeroFrame,
        origin: Rect,
        viewportWidth: Float,
        viewportHeight: Float,
        contentWidth: Int,
        contentHeight: Int,
        progress: Float,
        tileCornerPx: Float,
    ) {
        if (viewportWidth <= 0f || viewportHeight <= 0f || origin.width <= 0f || origin.height <= 0f) {
            frame.setIdentity(viewportWidth, viewportHeight)
            return
        }
        val fittedWidth: Float
        val fittedHeight: Float
        if (contentWidth > 0 && contentHeight > 0) {
            val fit = min(viewportWidth / contentWidth, viewportHeight / contentHeight)
            fittedWidth = contentWidth * fit
            fittedHeight = contentHeight * fit
        } else {
            fittedWidth = viewportWidth
            fittedHeight = viewportHeight
        }
        val t = progress.coerceIn(0f, 1f)
        val startScale = max(origin.width / fittedWidth, origin.height / fittedHeight).coerceIn(0.01f, 4f)
        val scale = startScale + (1f - startScale) * t
        frame.scale = scale
        frame.translationX = (origin.center.x - viewportWidth / 2f) * (1f - t)
        frame.translationY = (origin.center.y - viewportHeight / 2f) * (1f - t)
        val startClipWidth = origin.width / startScale
        val startClipHeight = origin.height / startScale
        frame.clipWidth = startClipWidth + (fittedWidth - startClipWidth) * t
        frame.clipHeight = startClipHeight + (fittedHeight - startClipHeight) * t
        frame.cornerRadius = tileCornerPx * (1f - t) / scale
        frame.clipping = t < 0.999f
    }

    /** Drag distance as a fraction of the dismiss threshold, clamped to `[0, DRAG_FULL_FRACTION]`. */
    public fun dragFraction(dragY: Float, thresholdPx: Float): Float =
        if (thresholdPx <= 0f) 0f else (abs(dragY) / thresholdPx).coerceIn(0f, DRAG_FULL_FRACTION)

    /** Page scale while dragging: shrinks with distance in either direction. */
    public fun dragScale(dragY: Float, thresholdPx: Float): Float =
        1f - (1f - DRAG_MIN_SCALE) * (dragFraction(dragY, thresholdPx) / DRAG_FULL_FRACTION)

    /**
     * Scrim alpha: follows the open/close progress and fades with drag distance, so the chat shows
     * through while the photo is pulled away.
     */
    public fun scrimAlpha(heroProgress: Float, dragY: Float, thresholdPx: Float): Float =
        (heroProgress.coerceIn(0f, 1f) * (1f - dragFraction(dragY, thresholdPx) / DRAG_FULL_FRACTION))
            .coerceIn(0f, 1f)

    /** Chrome fades twice as fast as the scrim, so the controls are gone before the photo lands. */
    public fun chromeAlpha(heroProgress: Float, dragY: Float, thresholdPx: Float): Float =
        (heroProgress.coerceIn(0f, 1f) * (1f - dragFraction(dragY, thresholdPx))).coerceIn(0f, 1f)

    /**
     * Release decision, velocity aware: a fast flick in either vertical direction dismisses, a slow
     * release dismisses only past the threshold, and a flick back toward the centre always settles.
     */
    public fun shouldDismiss(dragY: Float, velocityY: Float, thresholdPx: Float): Boolean {
        val movingBack = dragY != 0f && velocityY != 0f && (dragY > 0f) != (velocityY > 0f) &&
            abs(velocityY) > DISMISS_VELOCITY_PX_PER_SEC / 3f
        if (movingBack) return false
        return abs(velocityY) >= DISMISS_VELOCITY_PX_PER_SEC || abs(dragY) >= thresholdPx
    }

    /**
     * The close spring's starting velocity in progress units per second, from the finger's px/s,
     * so a hard flick lands faster than a slow release. Always toward 0 (closing), capped.
     */
    public fun closeProgressVelocity(velocityY: Float, distancePx: Float): Float =
        -(abs(velocityY) / max(distancePx, 200f)).coerceAtMost(8f)

    /**
     * Where a fade-dismissed page flies to when there is no tile to return to: away in the drag
     * direction (down when there is none), far enough to leave the viewport.
     */
    public fun flingAwayTarget(dragY: Float, velocityY: Float, viewportHeight: Float): Float {
        val direction = when {
            velocityY != 0f -> if (velocityY > 0f) 1f else -1f
            dragY != 0f -> if (dragY > 0f) 1f else -1f
            else -> 1f
        }
        return direction * viewportHeight
    }
}
