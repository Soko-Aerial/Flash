package com.transfer.flash.ui.theme

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** The three type tokens added for the Hub v3 front page (`docs/ui/hub-v3-redesign.md`, implementation note 1). */
class FlashHubTypographyTokensTest {

    private val type = FlashTypography.default()

    @Test
    fun mastheadIs28On34SemiBoldWithTightTracking() {
        assertEquals(28.sp, type.masthead.fontSize)
        assertEquals(34.sp, type.masthead.lineHeight)
        assertEquals(FontWeight.SemiBold, type.masthead.fontWeight)
        assertEquals((-0.4).sp, type.masthead.letterSpacing)
    }

    @Test
    fun eyebrowIs12On16SemiBoldWithOpenTracking() {
        assertEquals(12.sp, type.eyebrow.fontSize)
        assertEquals(16.sp, type.eyebrow.lineHeight)
        assertEquals(FontWeight.SemiBold, type.eyebrow.fontWeight)
        assertEquals(0.7.sp, type.eyebrow.letterSpacing)
    }

    @Test
    fun bodyReadingKeepsBodySizeWithAReadingLineHeight() {
        assertEquals(type.bodyDefault.fontSize, type.bodyReading.fontSize)
        assertEquals(26.sp, type.bodyReading.lineHeight)
        assertEquals(FontWeight.Normal, type.bodyReading.fontWeight)
    }

    @Test
    fun theSystemTypographyIsStillBuiltOnce() {
        assertSame(FlashTypography.default(), FlashTypography.default())
    }
}
