package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class FlashCustomizationWiringTest {
    private fun source(path: String): String =
        generateSequence(File(".").absoluteFile) { it.parentFile }
            .map { File(it, "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/$path.kt") }
            .first { it.isFile }.readText()

    @Test
    fun enterModeReachesHardwareAndImeHandlers() {
        val settings = source("settings/FlashSettingsScreen")
        val screen = source("chat/FlashConversationScreen")
        val composer = source("chat/FlashComposer")
        assertTrue(settings.contains("selected = model.sendByEnter"))
        assertTrue(settings.contains("onSelected = onSendByEnterChanged"))
        assertTrue(screen.substringAfter("else FlashComposer(").contains("sendByEnter = sendByEnter"))
        assertTrue(composer.contains("mode = sendByEnter"))
        assertTrue(composer.contains("!isDesktopChatPlatform && sendByEnter == FlashEnterMode.Enter"))
        assertTrue(composer.contains("KeyboardOptions(imeAction = ImeAction.Send)"))
        assertTrue(composer.contains("onSend = { if (imeSend) submitOrCommit() }"))
        assertTrue(composer.contains("editor.copy(composition = null)"))
        assertTrue(composer.contains("if (key == consumedEnter)"))
        assertTrue(composer.contains("if (event.type == KeyEventType.KeyUp) consumedEnter = null"))
        assertTrue(composer.contains("val textChanged = editor.text != capped"))
        assertTrue(composer.contains("draft.isNotBlank() || stagedAttachments.any { !it.isSending }"))
    }

    @Test
    fun orderedReactionsAndSwitchReachBothBubblePaths() {
        val settings = source("settings/FlashSettingsScreen")
        val screen = source("chat/FlashConversationScreen")
        val menu = source("chat/FlashMessageContextMenu")
        val bubble = source("chat/FlashMessageBubble")
        assertTrue(settings.contains("FlashQuickReactionEditor(model.quickReactions, onQuickReactionsChanged)"))
        assertTrue(settings.contains("checked = model.doubleTapReact"))
        assertTrue(screen.contains("quickReactions = quickReactions"))
        assertTrue(menu.contains("reactions = quickReactions"))
        assertTrue(menu.contains("reactions.takeIf(FlashQuickReactionsCodec::valid)"))
        assertTrue(screen.contains("doubleTapReact = doubleTapReact"))
        assertTrue(source("chat/FlashMessageList").contains("doubleTapReact = doubleTapReact"))
        assertTrue(bubble.contains("doubleTapEnabled = doubleTapReact"))
        assertTrue(bubble.split("onQuickReact = effectiveQuickReact").size == 3)
        assertTrue(bubble.split("onDoubleClick = onQuickReact?.let").size == 3)
    }
}
