@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.transfer.flash.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import com.transfer.flash.core.messaging.model.FlashGroupMemberUi
import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.ui.chat.FlashChatListRow
import com.transfer.flash.ui.chat.FlashChatListSelectionBar
import com.transfer.flash.ui.chat.FlashChatListTopBar
import com.transfer.flash.ui.chat.FlashGroupMembersSheet
import com.transfer.flash.ui.nearby.FlashNearbyScreen
import com.transfer.flash.ui.nearby.NearbyIdentityUi
import com.transfer.flash.ui.nearby.NearbyPeerUi
import com.transfer.flash.ui.nearby.NearbyTrustedPeerUi
import com.transfer.flash.ui.nearby.NearbyUiState
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Exercise actual triggers and handlers, including sparse action lists, in a compact 390 dp window. */
class DesktopOverflowActionsTest {
    @Test
    fun newChatFallsBackToLanWhenGroupIsMissing() = exercise(
        expected = "lan", anchor = Offset(362f, 28f), keys = listOf(Key.MoveHome),
    ) { select ->
        FlashChatListTopBar(onLanClick = { select("lan") }, onJoinWithLinkClick = { select("join") })
    }

    @Test
    fun compactArchivedSelectionOffersUnarchive() = exercise(
        expected = "unarchive", anchor = Offset(362f, 28f), keys = listOf(Key.MoveEnd),
    ) { select ->
        FlashChatListSelectionBar(
            selectedCount = 2, onClose = {}, onPin = {}, onMute = {}, onMarkRead = { select("read") },
            onArchive = { select("archive") }, onDelete = { select("delete") }, isArchivedView = true,
            onUnarchive = { select("unarchive") },
        )
    }

    @Test
    fun secondaryClickSkipsReadAndMissingPinWithoutOpeningTheChat() = exercise(
        expected = "row", anchor = Offset(190f, 36f), keys = listOf(Key.MoveHome, Key.DirectionDown),
        button = PointerButton.Secondary,
    ) { select ->
        FlashChatListRow(
            item = FlashChatListItemUi("row", "Mira", "M", previewText = "Hello", timestamp = "12:00"),
            onClick = { select("opened") }, onArchive = select, onMuteToggle = { select("mute") },
            onMarkRead = { select("read") }, onLongClick = { select("selection") },
            enableRightClickMenu = true, enableSwipe = false,
        )
    }

    @Test
    fun memberActionsOpenInsideSheetAndRemoveTheRightMember() = exercise(
        expected = "member", anchor = Offset(322f, 444f), keys = listOf(Key.MoveEnd),
    ) { select ->
        FlashGroupMembersSheet(
            members = listOf(FlashGroupMemberUi("member", "Mira", "M", isOnline = true, transport = FlashNetworkTransport.Lan)),
            onDismiss = { select("dismissed sheet") }, isOwner = true,
            onPromoteAdmin = { select("promote") }, onRemoveMember = { select(it.id) },
        )
    }

    @Test
    fun verifyHintConsumesOneKeyboardSlotAndTicksOnce() = exercise(
        expected = "verify", anchor = Offset(346f, 481f), keys = listOf(Key.MoveEnd, Key.DirectionUp),
    ) { select ->
        FlashNearbyScreen(
            state = NearbyUiState(
                identity = NearbyIdentityUi("Laptop", "device", 4747),
                peers = listOf(NearbyPeerUi("new", "Studio", FlashNetworkTransport.Lan)),
                trustedPeers = listOf(
                    NearbyTrustedPeerUi("a", "Phone"), NearbyTrustedPeerUi("b", "Laptop"),
                    NearbyTrustedPeerUi("verify", "Studio archive", verified = false),
                ),
            ),
            onPairClick = {}, onChatClick = {}, onChatTrustedClick = { select("chat") },
            onRevokeClick = { select("revoke") }, onVerifyTrustedClick = { select(it.id) },
            onManualConnect = { _, _ -> }, onScanNetwork = {},
        )
    }

    private fun exercise(
        expected: String,
        anchor: Offset,
        keys: List<Key>,
        button: PointerButton = PointerButton.Primary,
        content: @Composable ((String) -> Unit) -> Unit,
    ) {
        val events = mutableListOf<String>()
        val feedback = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                assertEquals(HapticFeedbackType.TextHandleMove, hapticFeedbackType)
                events += "tick"
            }
        }
        SwingUtilities.invokeAndWait {
            val scene = ImageComposeScene(390, 844, density = Density(1f)) {
                CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                    FlashTheme(darkTheme = false, motion = rememberFlashMotion(reduceMotion = false)) {
                        Box(Modifier.fillMaxSize().background(FlashTheme.colors.backgroundApp)) {
                            content { events += it }
                        }
                    }
                }
            }
            val output = System.getenv("FLASH_M2_RENDER_DIR")?.let { File(it, expected).apply { mkdirs() } }
            var frame = 0L
            fun draw(count: Int, capture: Boolean = true) {
                repeat(count) {
                    scene.render(frame++ * 1_000_000_000L / 60).use { image ->
                        if (capture && output != null) {
                            val file = output.resolve("${frame.toString().padStart(4, '0')}.png")
                            checkNotNull(image.encodeToData()).use { file.writeBytes(it.bytes) }
                        }
                    }
                }
            }
            fun open() {
                for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                    scene.sendPointerEvent(type, anchor, type = PointerType.Mouse, button = button)
                }
            }
            fun press(key: Key): Boolean {
                val handled = scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                return handled
            }
            try {
                draw(6)
                open()
                draw(23)
                assertTrue(events.isEmpty(), "$expected triggered $events before selection")
                for (key in keys + Key.Enter + Key.Enter) press(key)
                assertEquals(listOf("tick", expected), events, "Dispatch once before any exit frame")
                draw(13)
                assertEquals(2, events.size)

                // Cancel a second opening. The next Enter must reach the original trigger.
                events.clear()
                open()
                draw(6, capture = false)
                assertTrue(press(Key.Escape), "$expected did not handle Escape")
                draw(13, capture = false)
                assertTrue(events.isEmpty(), "$expected dispatched on cancel")
                press(Key.Enter)
                draw(6, capture = false)
                if (button == PointerButton.Secondary) {
                    assertEquals(listOf("opened"), events, "Focus must return to the clickable chat row")
                } else {
                    assertTrue(press(Key.MoveEnd), "$expected did not reopen from its keyboard anchor")
                    assertTrue(events.isEmpty())
                }
            } finally {
                scene.close()
            }
        }
    }
}
