package com.shepeliev.webrtckmp.capturer

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Flash (audit 2026-12-04 §3 item 8): the camera mode to open for a requested size, never larger
 * than the request when the camera has a mode that fits.
 *
 * Android's `CameraEnumerationAndroid.getClosestSupportedSize` minimises the summed width and
 * height difference, so a phone asked for 960 × 540 could open 1280 × 720 (or a 1080p mode) and
 * then convert and scale every frame down before encoding. This mirrors the jvm choice in
 * `MediaDevices.getMatchingCapabilities` (ERROR-075): the largest mode within the request, with
 * the requested shape preferred. Orientation is ignored (camera modes are landscape; a request may
 * be portrait). Null when no mode fits, so the caller keeps its own closest-size fallback.
 */
internal object CaptureSizeChoice {

    /** Aspect ratios within this relative difference count as the requested shape. */
    private const val ASPECT_TOLERANCE = 0.05

    fun largestWithin(sizes: List<Pair<Int, Int>>, requestedWidth: Int, requestedHeight: Int): Pair<Int, Int>? {
        if (requestedWidth <= 0 || requestedHeight <= 0) return null
        val reqLong = max(requestedWidth, requestedHeight)
        val reqShort = min(requestedWidth, requestedHeight)
        val requestedAspect = reqLong.toDouble() / reqShort
        val fits = sizes.filter { (w, h) ->
            w > 0 && h > 0 && max(w, h) <= reqLong && min(w, h) <= reqShort
        }
        if (fits.isEmpty()) return null
        val sameShape = fits.filter { (w, h) ->
            val aspect = max(w, h).toDouble() / min(w, h)
            abs(aspect - requestedAspect) / requestedAspect <= ASPECT_TOLERANCE
        }
        return (sameShape.ifEmpty { fits }).maxWith(compareBy({ it.first.toLong() * it.second }, { it.first }))
    }
}
