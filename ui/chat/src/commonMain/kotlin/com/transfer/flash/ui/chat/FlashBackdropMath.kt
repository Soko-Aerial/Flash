package com.transfer.flash.ui.chat

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Reusable rectangle holder for backdrop geometry (ADR-403 / D2, allocation-free per frame).
 *
 * Mirrors the reusable-holder pattern of `FlashMediaHeroMath` so scroll and draw passes never
 * allocate `Rect` objects. Coordinates are in pixels; window-space for input bounds and
 * content-local for sampled source regions.
 */
public class FlashBackdropRect(
    public var left: Float = 0f,
    public var top: Float = 0f,
    public var right: Float = 0f,
    public var bottom: Float = 0f,
) {
    public val width: Float
        get() = (right - left).coerceAtLeast(0f)

    public val height: Float
        get() = (bottom - top).coerceAtLeast(0f)

    public val isEmpty: Boolean
        get() = !left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite() ||
            width < 1f || height < 1f

    public fun set(left: Float, top: Float, right: Float, bottom: Float) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
    }

    public fun clear() {
        left = 0f
        top = 0f
        right = 0f
        bottom = 0f
    }

    public fun matches(other: FlashBackdropRect): Boolean =
        left == other.left && top == other.top && right == other.right && bottom == other.bottom

    public fun copyFrom(other: FlashBackdropRect) {
        left = other.left
        top = other.top
        right = other.right
        bottom = other.bottom
    }
}

/**
 * Reusable integer pixel size holder for downsampled backdrop layers (ADR-403 / D4).
 */
public class FlashBackdropIntSize(
    public var width: Int = 0,
    public var height: Int = 0,
) {
    public val isEmpty: Boolean
        get() = width <= 0 || height <= 0

    public fun set(width: Int, height: Int) {
        this.width = width
        this.height = height
    }
}

/**
 * Pure geometry and D8 surface-intersection maths for the chat backdrop blur (ADR-403).
 *
 * Every function writes into caller-owned holders or returns primitives so the draw path allocates
 * nothing per frame.
 */
public object FlashBackdropMath {

    /**
     * Computes the region inside [contentBounds] that must be sampled to blur [chromeBounds] with a
     * margin of [radiusPx] on all sides (so edges inside the content do not darken, D2), clamped to
     * `[0..contentWidth] x [0..contentHeight]`.
     *
     * Writes the content-local pixel rect into [out] and returns `true` if a non-empty region
     * (`width >= 1f && height >= 1f`) exists; clears [out] and returns `false` otherwise.
     */
    public fun sourceRect(
        chromeBounds: FlashBackdropRect,
        contentBounds: FlashBackdropRect,
        radiusPx: Float,
        out: FlashBackdropRect,
    ): Boolean {
        if (chromeBounds.isEmpty || contentBounds.isEmpty) {
            out.clear()
            return false
        }
        val margin = if (radiusPx.isFinite()) radiusPx.coerceAtLeast(0f) else 0f
        val contentW = contentBounds.width
        val contentH = contentBounds.height
        val relLeft = chromeBounds.left - contentBounds.left
        val relTop = chromeBounds.top - contentBounds.top
        val relRight = chromeBounds.right - contentBounds.left
        val relBottom = chromeBounds.bottom - contentBounds.top

        val left = max(0f, relLeft - margin).coerceAtMost(contentW)
        val top = max(0f, relTop - margin).coerceAtMost(contentH)
        val right = min(contentW, relRight + margin).coerceAtLeast(0f)
        val bottom = min(contentH, relBottom + margin).coerceAtLeast(0f)

        if (right - left < 1f || bottom - top < 1f) {
            out.clear()
            return false
        }
        out.set(left, top, right, bottom)
        return true
    }

    /**
     * Computes the integer pixel dimensions of a layer downsampled by [factor] (D4).
     *
     * Values of [factor] below 1 are treated as 1. Writes into [out] and returns `false` when the
     * input dimensions are empty or non-finite.
     */
    public fun downsampledSize(
        widthPx: Float,
        heightPx: Float,
        factor: Int,
        out: FlashBackdropIntSize,
    ): Boolean {
        if (!widthPx.isFinite() || !heightPx.isFinite() || widthPx < 1f || heightPx < 1f) {
            out.set(0, 0)
            return false
        }
        val safeFactor = factor.coerceAtLeast(1)
        val w = ceil(widthPx / safeFactor.toDouble()).toInt().coerceAtLeast(1)
        val h = ceil(heightPx / safeFactor.toDouble()).toInt().coerceAtLeast(1)
        out.set(w, h)
        return true
    }

    /** Convenience overload reading [FlashBackdropRect.width] and [FlashBackdropRect.height]. */
    public fun downsampledSize(
        rect: FlashBackdropRect,
        factor: Int,
        out: FlashBackdropIntSize,
    ): Boolean = downsampledSize(rect.width, rect.height, factor, out)

    /**
     * Scales a pixel blur radius to match a [factor]-downsampled buffer (D4).
     *
     * Returns `0f` for non-positive or non-finite radii so callers never pass a non-positive radius
     * to platform `BlurEffect`.
     */
    public fun scaledRadius(radiusPx: Float, factor: Int): Float {
        if (!radiusPx.isFinite() || radiusPx <= 0f) return 0f
        val safeFactor = factor.coerceAtLeast(1)
        return radiusPx / safeFactor.toFloat()
    }

    /**
     * D8: returns `true` when [videoBounds] (a non-capturable platform surface such as a
     * `SurfaceView`) intersects the sampling area of [chromeBounds] expanded by [marginPx].
     */
    public fun videoIntersects(
        chromeBounds: FlashBackdropRect,
        videoBounds: FlashBackdropRect,
        marginPx: Float = 0f,
    ): Boolean {
        if (chromeBounds.isEmpty || videoBounds.isEmpty) return false
        val margin = if (marginPx.isFinite()) marginPx.coerceAtLeast(0f) else 0f
        val cLeft = chromeBounds.left - margin
        val cTop = chromeBounds.top - margin
        val cRight = chromeBounds.right + margin
        val cBottom = chromeBounds.bottom + margin
        return cLeft < videoBounds.right &&
            cRight > videoBounds.left &&
            cTop < videoBounds.bottom &&
            cBottom > videoBounds.top
    }

    /** D8: returns `true` when any rect in [videoBounds] intersects [chromeBounds] expanded by [marginPx]. */
    public fun videoIntersects(
        chromeBounds: FlashBackdropRect,
        videoBounds: List<FlashBackdropRect>,
        marginPx: Float = 0f,
    ): Boolean {
        if (chromeBounds.isEmpty || videoBounds.isEmpty()) return false
        for (i in videoBounds.indices) {
            if (videoIntersects(chromeBounds, videoBounds[i], marginPx)) return true
        }
        return false
    }

    /** Estimated offscreen RGBA8888 texture memory in bytes for a layer of [widthPx] x [heightPx]. */
    public fun estimatedLayerBytes(widthPx: Int, heightPx: Int): Long =
        widthPx.toLong().coerceAtLeast(0L) * heightPx.toLong().coerceAtLeast(0L) * 4L
}
