package com.transfer.flash.ui.theme

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashPopupMenuTokensTest {
    @Test
    fun sourceDerivedGeometryAndMotionTokensMatchSpec() {
        assertEquals(196.dp, FlashPopupMenuTokens.minWidth)
        assertEquals(300.dp, FlashPopupMenuTokens.maxWidth)
        assertEquals(40.dp, FlashPopupMenuTokens.windowHorizontalMarginTotal)
        assertEquals(8.dp, FlashPopupMenuTokens.windowEdgeMargin)
        assertEquals(4.dp, FlashPopupMenuTokens.anchorOffsetY)
        assertEquals(12.dp, FlashPopupMenuTokens.cornerRadius)
        assertEquals(8.dp, FlashPopupMenuTokens.verticalPadding)
        assertEquals(48.dp, FlashPopupMenuTokens.itemHeight)
        assertEquals(8.dp, FlashPopupMenuTokens.itemMultilineExtraHeight)
        assertEquals(18.dp, FlashPopupMenuTokens.itemHorizontalPadding)
        assertEquals(24.dp, FlashPopupMenuTokens.iconSize)
        assertEquals(19.dp, FlashPopupMenuTokens.iconTextGap)
        assertEquals(12.dp, FlashPopupMenuTokens.itemSelectorCornerRadius)
        assertEquals(6.dp, FlashPopupMenuTokens.separatorHeight)
        assertEquals(8.dp, FlashPopupMenuTokens.shadowElevation)

        assertEquals(150, FlashPopupMenuTokens.openBaseDurationMs)
        assertEquals(16, FlashPopupMenuTokens.openPerItemDurationMs)
        assertEquals(360, FlashPopupMenuTokens.openMaxDurationMs)
        assertEquals(150, FlashPopupMenuTokens.closeDurationMs)
        assertEquals(4f, FlashPopupMenuTokens.itemStaggerWaveLength)
        assertEquals((-6).dp, FlashPopupMenuTokens.itemEnterOffsetY)
        assertEquals((-5).dp, FlashPopupMenuTokens.closeExitOffsetY)
        assertEquals(0.97f, FlashPopupMenuTokens.itemPressedScale)
    }

    @Test
    fun flashItemReboundUsesTheDocumentedStrength() {
        assertEquals(5f, FlashPopupMenuTokens.itemReboundStrength)
    }

    @Test
    fun decelerateEasingMatchesQuadraticDecelerateAndClampsBounds() {
        val easing = FlashPopupMenuTokens.decelerateEasing
        assertEquals(0f, easing.transform(-0.5f), 0.0001f)
        assertEquals(0f, easing.transform(0f), 0.0001f)
        assertEquals(0.75f, easing.transform(0.5f), 0.0001f)
        assertEquals(1f, easing.transform(1f), 0.0001f)
        assertEquals(1f, easing.transform(1.25f), 0.0001f)
        assertTrue(easing.transform(0.25f) > 0.25f)
    }
}
