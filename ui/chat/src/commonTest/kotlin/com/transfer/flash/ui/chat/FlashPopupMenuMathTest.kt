package com.transfer.flash.ui.chat

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FlashPopupMenuMathTest {
    @Test
    fun cascadeReboundsOnceWithinOneAndAHalfDpAndNeverMovesInFadeOnlyMode() {
        val item = FlashPopupMenuMath.ItemState()
        for (above in listOf(false, true)) {
            var peak = 0f
            var previousAlpha = 0f
            for (frame in 0..100) {
                val progress = frame / 100f
                FlashPopupMenuMath.fillItem(progress, 0, 1, above, false, -6f, true, item)
                assertTrue(item.alpha >= previousAlpha)
                previousAlpha = item.alpha
                val offset = if (above) -item.translationYPx else item.translationYPx
                if (peak > 0f) assertTrue(offset >= 0f)
                peak = maxOf(peak, offset)
                if (frame == 100) assertEquals(0f, offset, 0.0001f)
                FlashPopupMenuMath.fillItem(progress, 0, 1, above, true, -6f, true, item)
                assertEquals(0f, item.translationYPx)
                assertEquals(progress, item.alpha)
            }
            assertTrue(peak in 1f..1.5f, "rebound = $peak")
        }
    }

    @Test
    fun rowStartInsetMirrorsFlipsAndClampsWithoutTheButtonGap() {
        fun place(row: IntRect, direction: LayoutDirection) = FlashPopupMenuMath.place(
            anchorBounds = row, popupSize = IntSize(240, 150), windowSize = IntSize(640, 480),
            edgeMarginPx = 8, anchorGapPx = 4, layoutDirection = direction, rowStartInsetPx = 16,
        )

        val top = IntRect(24, 50, 616, 122)
        assertEquals(FlashPopupMenuMath.Placement(40, 122, false, 464), place(top, LayoutDirection.Ltr))
        assertEquals(FlashPopupMenuMath.Placement(360, 122, false, 464), place(top, LayoutDirection.Rtl))
        val bottom = IntRect(424, 392, 640, 464)
        assertEquals(FlashPopupMenuMath.Placement(392, 242, true, 464), place(bottom, LayoutDirection.Ltr))
        assertEquals(8, place(IntRect(0, 50, 180, 122), LayoutDirection.Rtl).x)
    }

    @Test
    fun unavailableActionsDoNotReserveAKeyboardSlot() {
        var selected = ""
        val actions = FlashPopupActions().apply {
            action("Absent", onClick = null)
            action("Verify", supportingText = "Code") { selected = "verify" }
            action("Absent too", onClick = null)
            action("Remove", destructive = true) { selected = "remove" }
        }.entries

        assertEquals(listOf("Verify", "Remove"), actions.map { it.label })
        assertEquals("Code", actions.first().supportingText)
        assertTrue(actions.last().destructive)
        actions.last().onClick()
        assertEquals("remove", selected)
    }

    @Test
    fun openDurationFollowsBasePlusPerItemUpToCap() {
        assertEquals(150, FlashPopupMenuMath.openDurationMs(-1))
        assertEquals(150, FlashPopupMenuMath.openDurationMs(0))
        assertEquals(166, FlashPopupMenuMath.openDurationMs(1))
        assertEquals(246, FlashPopupMenuMath.openDurationMs(6))
        assertEquals(294, FlashPopupMenuMath.openDurationMs(9))
        assertEquals(360, FlashPopupMenuMath.openDurationMs(14))
        assertEquals(360, FlashPopupMenuMath.openDurationMs(40))
    }

    @Test
    fun widthPxClampsBetweenMinMaxAndViewportMargin() {
        // Normal phone viewport: full 196..300 range allowed
        assertEquals(196, FlashPopupMenuMath.widthPx(120, 400, 196, 300, 40))
        assertEquals(240, FlashPopupMenuMath.widthPx(240, 400, 196, 300, 40))
        assertEquals(300, FlashPopupMenuMath.widthPx(420, 400, 196, 300, 40))

        // Narrow viewport (260px - 40px = 220px cap < maxWidth 300px)
        assertEquals(220, FlashPopupMenuMath.widthPx(280, 260, 196, 300, 40))
        assertEquals(196, FlashPopupMenuMath.widthPx(120, 260, 196, 300, 40))

        // Extreme narrow viewport where viewport cap drops below nominal minWidth
        assertEquals(140, FlashPopupMenuMath.widthPx(220, 180, 196, 300, 40))
    }

    @Test
    fun placementCoversLtrRtlBottomFlipEdgeClampingAndTinyDesktop640x480() {
        // 1. Standard LTR below anchor
        val ltrTopRight = FlashPopupMenuMath.place(
            anchorBounds = IntRect(left = 340, top = 16, right = 388, bottom = 64),
            popupSize = IntSize(width = 220, height = 260),
            windowSize = IntSize(width = 400, height = 800),
            edgeMarginPx = 8,
            anchorGapPx = 4,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertFalse(ltrTopRight.shownAbove)
        assertEquals(168, ltrTopRight.x)
        assertEquals(68, ltrTopRight.y)

        // 2. RTL below anchor: left edge snaps to anchor.left, origin flips X=0f
        val rtlTopLeft = FlashPopupMenuMath.place(
            anchorBounds = IntRect(left = 16, top = 16, right = 64, bottom = 64),
            popupSize = IntSize(width = 220, height = 260),
            windowSize = IntSize(width = 400, height = 800),
            edgeMarginPx = 8,
            anchorGapPx = 4,
            layoutDirection = LayoutDirection.Rtl,
        )
        assertFalse(rtlTopLeft.shownAbove)
        assertEquals(16, rtlTopLeft.x)
        assertEquals(68, rtlTopLeft.y)
        val rtlOrigin = FlashPopupMenuMath.transformOrigin(LayoutDirection.Rtl, rtlTopLeft.shownAbove)
        assertEquals(0f, rtlOrigin.pivotFractionX)
        assertEquals(0f, rtlOrigin.pivotFractionY)

        // 3. Near bottom edge: flips above anchor & pivots bottom (1f)
        val bottomFlip = FlashPopupMenuMath.place(
            anchorBounds = IntRect(left = 340, top = 700, right = 398, bottom = 748),
            popupSize = IntSize(width = 220, height = 260),
            windowSize = IntSize(width = 400, height = 800),
            edgeMarginPx = 8,
            anchorGapPx = 4,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertTrue(bottomFlip.shownAbove)
        assertEquals(172, bottomFlip.x) // clamped from 398-220=178 -> maxX = 400-8-220 = 172
        assertEquals(436, bottomFlip.y) // 700 - 4 - 260
        val aboveLtrOrigin = FlashPopupMenuMath.transformOrigin(LayoutDirection.Ltr, bottomFlip.shownAbove)
        assertEquals(1f, aboveLtrOrigin.pivotFractionX)
        assertEquals(1f, aboveLtrOrigin.pivotFractionY)

        // 4. Desktop 640x480 with oversized 200%-scaled menu content stays cleanly inside margins
        val tinyDesktop = FlashPopupMenuMath.place(
            anchorBounds = IntRect(left = 580, top = 12, right = 628, bottom = 60),
            popupSize = IntSize(width = 300, height = 560),
            windowSize = IntSize(width = 640, height = 480),
            edgeMarginPx = 8,
            anchorGapPx = 4,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(464, tinyDesktop.maxHeightPx)
        assertTrue(tinyDesktop.x >= 8 && tinyDesktop.x + 300 <= 640 - 8)
        assertTrue(tinyDesktop.y >= 8)
    }

    @Test
    fun containerMathHandlesBoundsOvershootReducedMotionAndReversalContinuity() {
        val state = FlashPopupMenuMath.ContainerState()
        val sampleProgresses = listOf(-0.05f, 0f, 0.25f, 0.5f, 1f, 1.08f)

        // Ensure sample range never produces NaN/negative/out-of-range values
        for (p in sampleProgresses) {
            FlashPopupMenuMath.fillContainer(
                progress = p,
                opening = true,
                shownAbove = false,
                reduceMotion = false,
                exitOffsetYPx = -5f,
                out = state,
            )
            assertTrue(state.clipFraction in 0f..1f)
            assertTrue(state.alpha in 0f..1f)
            assertEquals(0f, state.translationYPx)
        }

        // Exit below vs above sign flips cleanly
        FlashPopupMenuMath.fillContainer(
            progress = 0f,
            opening = false,
            shownAbove = false,
            reduceMotion = false,
            exitOffsetYPx = -10f,
            out = state,
        )
        assertEquals(-10f, state.translationYPx, 0.001f)
        assertEquals(0f, state.alpha, 0.001f)

        FlashPopupMenuMath.fillContainer(
            progress = 0f,
            opening = false,
            shownAbove = true,
            reduceMotion = false,
            exitOffsetYPx = -10f,
            out = state,
        )
        assertEquals(10f, state.translationYPx, 0.001f)

        // Reduced motion: instant clip=1, fade alpha=p, zero translation
        FlashPopupMenuMath.fillContainer(
            progress = 0.35f,
            opening = true,
            shownAbove = false,
            reduceMotion = true,
            exitOffsetYPx = -10f,
            out = state,
        )
        assertEquals(1f, state.clipFraction, 0.0001f)
        assertEquals(0.35f, state.alpha, 0.0001f)
        assertEquals(0f, state.translationYPx, 0.0001f)

        // Mid-flight Open -> Close reversal continuity at p=0.5 (<= 2% step)
        val openState = FlashPopupMenuMath.ContainerState()
        val closeState = FlashPopupMenuMath.ContainerState()
        FlashPopupMenuMath.fillContainer(
            progress = 0.5f,
            opening = true,
            shownAbove = false,
            reduceMotion = false,
            exitOffsetYPx = -10f,
            out = openState,
        )
        FlashPopupMenuMath.fillContainer(
            progress = 0.5f,
            opening = false,
            shownAbove = false,
            reduceMotion = false,
            exitOffsetYPx = -10f,
            out = closeState,
            closeStartProgress = 0.5f,
            closeStartClipFraction = openState.clipFraction,
        )
        assertTrue(abs(openState.clipFraction - closeState.clipFraction) <= 0.02f)
        assertTrue(abs(openState.alpha - closeState.alpha) <= 0.02f)
        assertTrue(abs(openState.translationYPx - closeState.translationYPx) <= 0.02f)

        // Close -> Reopen reversal continuity at p=0.35 (<= 2% step)
        val midClose = FlashPopupMenuMath.ContainerState()
        val midReopen = FlashPopupMenuMath.ContainerState()
        FlashPopupMenuMath.fillContainer(
            progress = 0.35f,
            opening = false,
            shownAbove = false,
            reduceMotion = false,
            exitOffsetYPx = -10f,
            out = midClose,
            closeStartProgress = 1f,
            closeStartClipFraction = 1f,
        )
        FlashPopupMenuMath.fillContainer(
            progress = 0.35f,
            opening = true,
            shownAbove = false,
            reduceMotion = false,
            exitOffsetYPx = -10f,
            out = midReopen,
            closeStartProgress = 1f,
            closeStartClipFraction = 1f,
            reopenFromAlpha = midClose.alpha,
            reopenStartProgress = 0.35f,
        )
        assertTrue(abs(midClose.clipFraction - midReopen.clipFraction) <= 0.02f)
        assertTrue(abs(midClose.alpha - midReopen.alpha) <= 0.02f)
        assertTrue(abs(midClose.translationYPx - midReopen.translationYPx) <= 0.02f)
    }

    @Test
    fun itemMathSupportsCascadeDirectionalityDisabledFadeAndHolderReuse() {
        val state = FlashPopupMenuMath.ItemState()

        // Below anchor: item 0 leads item 5 at t = 0.25
        val item0 = FlashPopupMenuMath.ItemState()
        val item5 = FlashPopupMenuMath.ItemState()
        FlashPopupMenuMath.fillItem(0.25f, 0, 6, shownAbove = false, reduceMotion = false, -12f, true, item0)
        FlashPopupMenuMath.fillItem(0.25f, 5, 6, shownAbove = false, reduceMotion = false, -12f, true, item5)
        assertTrue(item0.alpha > item5.alpha)
        assertTrue(item0.translationYPx <= 0f)

        // Above anchor: bottom-most item 5 leads item 0 at t = 0.25, and enters upward (+12f -> 0)
        FlashPopupMenuMath.fillItem(0.25f, 0, 6, shownAbove = true, reduceMotion = false, -12f, true, item0)
        FlashPopupMenuMath.fillItem(0.25f, 5, 6, shownAbove = true, reduceMotion = false, -12f, true, item5)
        assertTrue(item5.alpha > item0.alpha)
        assertTrue(item5.translationYPx >= 0f)

        // Overshoot & undershoot clamp cleanly; holder identity is reused in place
        val sameRef = state
        for (p in listOf(-0.05f, 0f, 0.5f, 1f, 1.08f)) {
            FlashPopupMenuMath.fillItem(p, 2, 6, shownAbove = false, reduceMotion = false, -12f, true, state)
            assertSame(sameRef, state)
            assertTrue(state.alpha in 0f..1f)
        }
        assertEquals(1f, state.alpha, 0.0001f)
        assertEquals(0f, state.translationYPx, 0.0001f)

        // Disabled item stays dimmed when settled
        FlashPopupMenuMath.fillItem(1f, 0, 4, shownAbove = false, reduceMotion = false, -12f, false, state)
        assertTrue(state.alpha in 0.4f..0.5f)
    }
}
