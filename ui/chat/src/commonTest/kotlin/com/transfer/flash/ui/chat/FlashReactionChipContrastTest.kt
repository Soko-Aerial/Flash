package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashContrast
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertTrue

class FlashReactionChipContrastTest {

    @Test
    fun `in-bubble reaction chips meet WCAG contrast on incoming outgoing and gradient wash stops`() {
        val palettes = listOf(
            "light" to (false to FlashColors.light()),
            "dark" to (true to FlashColors.dark()),
            "custom-bright-accent" to (false to FlashColors.light().withAccent(Color(0xFFFFFF00), Color(0xFF00FF00))),
            "custom-dark-accent" to (true to FlashColors.dark().withAccent(Color(0xFF111111), Color(0xFF333333))),
        )

        for ((label, entry) in palettes) {
            val (isDark, colors) = entry
            for (isOutgoing in listOf(false, true)) {
                val surfaces = FlashReactionChipColorsMath.bubbleSurfaces(colors, isOutgoing, isDark)
                for (selfReacted in listOf(false, true)) {
                    val resolved = FlashReactionChipColorsMath.resolve(
                        colors = colors,
                        isSelfReacted = selfReacted,
                        inBubble = true,
                        isOutgoingBubble = isOutgoing,
                        isDark = isDark,
                    )
                    for (bg in surfaces) {
                        val visualBoundaryContrast = max(
                            FlashContrast.ratio(resolved.background, bg),
                            FlashContrast.ratio(resolved.border, bg),
                        )
                        assertTrue(
                            visualBoundaryContrast >= FlashContrast.NON_TEXT,
                            "$label outgoing=$isOutgoing self=$selfReacted failed 3:1 chip boundary contrast ($visualBoundaryContrast)",
                        )
                    }
                    val countContrast = FlashContrast.ratio(resolved.countText, resolved.background)
                    assertTrue(
                        countContrast >= FlashContrast.TEXT_AA,
                        "$label outgoing=$isOutgoing self=$selfReacted failed 4.5:1 count text contrast ($countContrast)",
                    )
                }
            }
        }
    }
}
