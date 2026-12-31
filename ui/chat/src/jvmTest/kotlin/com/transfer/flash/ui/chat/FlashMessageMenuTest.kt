@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.transfer.flash.ui.chat

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Draws the real message menu and taps down the whole card. The menu and [messageActionLabels] are two lists, so tests on
 * the labels alone say nothing about what a person can tap; here the two must agree.
 */
class FlashMessageMenuTest {

    private fun message(isMine: Boolean, text: String = "hello") = FlashMessageUi(
        id = "m1", senderName = "Alex", senderInitials = "A", timeLabel = "10:45", text = text, isMine = isMine,
    )

    /** The label of every row that answered a tap, top to bottom, with every action offered by the caller. */
    private fun rowsOf(message: FlashMessageUi): List<String> {
        val tapped = mutableListOf<String>()
        fun row(label: String): () -> Unit = { tapped += label }
        val scene = ImageComposeScene(width = 280, height = HEIGHT, density = Density(1f)) {
            FlashTheme(darkTheme = false, motion = rememberFlashMotion(reduceMotion = false)) {
                FlashContextMenuCard(
                    message = message,
                    onReply = row("Reply"),
                    onCopy = row("Copy Text"),
                    onForward = row("Forward"),
                    onSelectMultiple = row("Select Multiple"),
                    onDelete = row("Delete"),
                    onDeleteForEveryone = row("Delete for everyone"),
                    onStopRadioRetry = row("Stop sending"),
                    onMessageInfo = row(FlashMessageInfoMath.MENU_LABEL),
                    onPin = row("Pin"),
                    onCopyLink = row("Copy link"),
                    onSaveFile = row(SAVE_FILE_LABEL),
                )
            }
        }
        try {
            var time = 1_000_000_000L
            fun frame() {
                scene.render(nanoTime = time).close()
                time += 50_000_000L
            }
            repeat(3) { frame() }
            for (y in 2 until HEIGHT step 8) {
                val at = Offset(100f, y.toFloat())
                scene.sendPointerEvent(PointerEventType.Press, at)
                frame()
                scene.sendPointerEvent(PointerEventType.Release, at)
                frame()
            }
        } finally {
            scene.close()
        }
        return tapped.distinct()
    }

    private fun labels(isMine: Boolean, hasText: Boolean = true) = messageActionLabels(
        isMine = isMine, hasMessageInfo = true, canPin = true, canStopRadioRetry = true, hasText = hasText, hasLink = true, canSaveFile = true,
    )

    @Test
    fun `delete for everyone is never on someone else's message, even when the caller offers it`() {
        assertEquals(labels(isMine = true), rowsOf(message(isMine = true)))
        assertEquals(labels(isMine = true) - "Delete for everyone", rowsOf(message(isMine = false)))
    }

    @Test
    fun `a message without text has nothing to copy`() {
        assertEquals(labels(isMine = true, hasText = false), rowsOf(message(isMine = true, text = "")))
    }

    private companion object {
        const val HEIGHT = 800
    }
}
