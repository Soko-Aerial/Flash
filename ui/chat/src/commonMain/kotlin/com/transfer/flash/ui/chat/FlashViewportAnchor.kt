package com.transfer.flash.ui.chat

import androidx.compose.foundation.lazy.LazyListState

/**
 * Task 7d: where a row sits in the message list's viewport, for the outgoing-bubble gradient.
 *
 * The wallpaper is painted on the list, so it is already viewport-anchored; this is what lets one
 * bubble's own wash agree with that: a bubble near the top of the screen is tinted towards its top
 * edge and one near the bottom towards its bottom edge.
 *
 * The class is only a read of [LazyListState.layoutInfo]. Compose exposes `layoutInfo` as observable
 * state, so reading it in composition would recompose every visible row on every scroll frame. The
 * only caller reads it from `Modifier.drawWithCache`'s draw-phase cache build, where a change
 * invalidates the draw cache instead of the composition.
 *
 * It is `public` with an `internal` constructor because [FlashMessageBubble] is a public composable
 * and a public declaration cannot expose an internal parameter type; nothing outside `:ui:chat` can
 * build one, and every parameter that takes one defaults to null.
 */
public class FlashViewportAnchor internal constructor(private val state: LazyListState) {

    /**
     * The visible row's centre as a fraction of the viewport: 0 is the viewport top, 1 the bottom.
     * 0.5f when the row is not visible (a cache build for a row that just left the screen) or when
     * there is no index to look up, so the bubble falls back to a centred wash rather than a jump.
     *
     * READ ONLY FROM A DRAW SCOPE: reading `layoutInfo` in composition would recompose every row per
     * frame.
     */
    public fun centreFraction(layoutIndex: Int): Float {
        if (layoutIndex < 0) return 0.5f
        val layoutInfo = state.layoutInfo
        val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == layoutIndex }
            ?: return 0.5f
        val viewportStart = layoutInfo.viewportStartOffset.toFloat()
        val viewportEnd = layoutInfo.viewportEndOffset.toFloat()
        val viewportSize = viewportEnd - viewportStart
        if (viewportSize <= 0f) return 0.5f
        val itemCentre = item.offset + item.size / 2f
        val fractionFromStart = ((itemCentre - viewportStart) / viewportSize).coerceIn(0f, 1f)
        // A chat list is usually `reverseLayout` (newest at the bottom). LazyList measures item
        // offsets from the scroll-direction start, which is then the BOTTOM edge, so without this
        // flip a bubble's wash would point the wrong way in the common case.
        return if (layoutInfo.reverseLayout) 1f - fractionFromStart else fractionFromStart
    }
}
