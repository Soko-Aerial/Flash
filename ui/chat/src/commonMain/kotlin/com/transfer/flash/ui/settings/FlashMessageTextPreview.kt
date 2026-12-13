package com.transfer.flash.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashQuotedReplyUi
import com.transfer.flash.ui.chat.FlashChatTextScale
import com.transfer.flash.ui.chat.FlashMessageBubble
import com.transfer.flash.ui.chat.LocalFlashChatTextScale
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashTheme

private val incoming = FlashMessageUi(
    id = "sample-in", senderName = "Ama", senderInitials = "A", timeLabel = "10:24",
    text = "Meet me by the library?", isMine = false,
)
private val outgoing = FlashMessageUi(
    id = "sample-out", senderName = "You", senderInitials = "Y", timeLabel = "10:25",
    text = "See you at noon.", isMine = true,
    replyTo = FlashQuotedReplyUi(incoming.id, incoming.senderName, incoming.text),
)

/** A read-only pair of real conversation bubbles for the message size selector. */
@Composable
fun FlashMessageTextPreview(scale: FlashChatTextScale, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalFlashChatTextScale provides scale) {
        Box(
            modifier = modifier.fillMaxWidth()
                .clip(FlashShapes.button)
                .background(FlashTheme.colors.backgroundSurfaceSubtle)
                .focusProperties { canFocus = false }
                .clearAndSetSemantics { contentDescription = "Message preview at ${scale.percent} percent" },
        ) {
            Column(
                modifier = Modifier.padding(FlashSpacing.space8),
                verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
            ) {
                FlashMessageBubble(message = incoming, onOpenActions = {}, suppressSenderHeader = true)
                FlashMessageBubble(message = outgoing, onOpenActions = {}, suppressSenderHeader = true)
            }
            // Hit-test above the sample replies without consuming scroll from the settings list.
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent() }
            })
        }
    }
}
