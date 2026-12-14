package com.transfer.flash.ui.chat

import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class FlashChatDensityTest {
    private val compact = FlashChatDensity.Compact
    private val comfortable = FlashChatDensity.Comfortable

    @Test
    fun adaptiveUntilOverridden() {
        assertEquals(compact, FlashChatDensity.resolve(null, false, 599f, false))
        assertEquals(comfortable, FlashChatDensity.resolve("broken", false, 600f, false))
        assertEquals(comfortable, FlashChatDensity.resolve("", true, 320f, false))
        assertEquals(compact, FlashChatDensity.resolve("", true, 840f, true))
        assertEquals(comfortable, FlashChatDensity.resolve("comfortable", false, 320f, true))
        assertEquals(compact, FlashChatDensity.resolve("compact", true, 840f, false))
    }

    @Test
    fun previewUsesPreparedLabelsAndLineLimits() {
        assertEquals(72.dp, compact.rowHeight)
        assertEquals(88.dp, comfortable.rowHeight)
        assertEquals(1, compact.lines)
        assertEquals(2, comfortable.lines)
        for (label in listOf("Draft: hello", "file.pdf", "Voice message", "Catching up…", "a".repeat(800))) {
            val item = FlashChatListItemUi(
                id = "group", title = "Team", avatarInitials = "T", timestamp = "",
                isGroup = true, previewText = label,
                comfortablePreview = if (label.startsWith("Draft:") || label == "Catching up…") label else "Ana: $label",
            )
            assertSame(item.previewText, compact.preview(item))
            assertSame(item.comfortablePreview, comfortable.preview(item))
            assertEquals("typing…", comfortable.preview(item.copy(isTyping = true)))
        }
    }
}
