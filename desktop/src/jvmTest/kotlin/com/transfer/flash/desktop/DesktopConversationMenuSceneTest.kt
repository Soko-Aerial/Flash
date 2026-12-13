@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package com.transfer.flash.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.FlashChatHeaderUiState
import com.transfer.flash.ui.chat.FlashChatHeader
import com.transfer.flash.ui.chat.FlashConversationMenu
import com.transfer.flash.ui.chat.FlashConversationMenuItem
import com.transfer.flash.ui.chat.FlashConversationMenuMath
import com.transfer.flash.ui.theme.FlashPopupMenuTokens
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Synthetic 60 Hz frames for UI-079. Native DPI, latency and Telegram comparisons require PARITY-OVF-DESK. */
class DesktopConversationMenuSceneTest {
    @Test
    fun directMenuMirrorsAndFlipsAtBothDisplayScales() {
        for (scale in listOf(1f, 1.5f)) {
            for (direction in LayoutDirection.entries) {
                for (bottom in listOf(false, true)) {
                    runScene(scale, direction, bottom = bottom)
                }
            }
        }
    }

    @Test
    fun groupMenuFitsAndDispatchesLastActionAtLargeFontAndReducedMotion() {
        for (scale in listOf(1f, 1.5f)) {
            runScene(scale, LayoutDirection.Ltr, group = true, reduceMotion = true)
            runScene(scale, LayoutDirection.Rtl, group = true, ultraLow = true)
        }
    }

    private fun runScene(
        scale: Float,
        direction: LayoutDirection,
        bottom: Boolean = false,
        group: Boolean = false,
        reduceMotion: Boolean = false,
        ultraLow: Boolean = false,
    ) {
        val width = (640 * scale).toInt()
        val height = (480 * scale).toInt()
        val density = Density(scale, fontScale = if (group) 2f else 1f)
        val case = "${width}x${height}-$direction-" + when {
            reduceMotion -> "group-snap"
            ultraLow -> "group-fade"
            bottom -> "direct-bottom"
            else -> "direct-top"
        }
        val output = System.getenv("FLASH_M1_RENDER_DIR")?.let { File(it, case).apply { mkdirs() } }
        val items = if (group) {
            FlashConversationMenuMath.groupItems(
                canLeave = true, isV2 = true, canShareInvite = true, canContinueInNewGroup = true,
            )
        } else {
            FlashConversationMenuMath.directItems(canRevokeTrust = true)
        }
        val header = FlashChatHeaderUiState("Test chat", "TC", isGroup = group)
        var expanded by mutableStateOf(false)
        val events = mutableListOf<String>()
        lateinit var anchor: Rect
        lateinit var menu: Rect
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = width, height = height, density = density) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    FlashTheme(
                        darkTheme = bottom, ultraLowUi = ultraLow,
                        motion = rememberFlashMotion(reduceMotion = reduceMotion),
                    ) {
                        Box(Modifier.fillMaxSize().padding(16.dp)) {
                            FlashChatHeader(
                                state = header, onBack = {}, onAvatarClick = {},
                                modifier = Modifier.align(if (bottom) Alignment.BottomStart else Alignment.TopStart),
                                onMenuClick = { expanded = true },
                                menuContent = {
                                    // Read the real More button's enclosing Box without changing its size or focus.
                                    Spacer(Modifier.onGloballyPositioned {
                                        anchor = checkNotNull(it.parentLayoutCoordinates).boundsInWindow()
                                    })
                                    FlashConversationMenu(
                                        expanded = expanded, items = items,
                                        onDismiss = { events += "dismiss"; expanded = false },
                                        onItemSelected = { events += it.name },
                                        modifier = Modifier.onGloballyPositioned { menu = it.boundsInWindow() },
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        var frame = 0L
        fun render(count: Int, probe: Offset? = null): Int? {
            var pixel: Int? = null
            repeat(count) { index ->
                scene.render(frame++ * 1_000_000_000L / 60).use { image ->
                    val sample = probe != null && index == count - 1
                    if (output != null || sample) {
                        val bytes = checkNotNull(image.encodeToData()).use { it.bytes }
                        output?.resolve("${frame.toString().padStart(4, '0')}.png")?.writeBytes(bytes)
                        if (sample) {
                            pixel = ImageIO.read(bytes.inputStream()).getRGB(probe.x.toInt(), probe.y.toInt())
                        }
                    }
                }
            }
            return pixel
        }
        fun click(point: Offset) {
            scene.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Mouse)
        }
        fun key(key: Key) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
        }

        try {
            SwingUtilities.invokeAndWait {
                render(3)
                click(anchor.center)
                assertTrue(expanded, case)
                render(if (reduceMotion) 3 else 22)
                with(FlashPopupMenuTokens) {
                    val margin = windowEdgeMargin.value * scale
                    val gap = anchorOffsetY.value * scale
                    assertTrue(menu.width in minWidth.value * scale..maxWidth.value * scale, "$case $menu")
                    assertTrue(menu.left >= margin && menu.right <= width - margin, "$case $menu")
                    assertTrue(menu.top >= margin && menu.bottom <= height - margin, "$case $menu")
                    if (direction == LayoutDirection.Ltr) {
                        assertEquals(anchor.right, menu.right, case)
                    } else {
                        assertEquals(anchor.left, menu.left, case)
                    }
                    if (group) {
                        assertEquals(height - 2 * margin, menu.height, case)
                    } else if (bottom) {
                        assertEquals(anchor.top - gap, menu.bottom, case)
                    } else {
                        assertEquals(anchor.bottom + gap, menu.top, case)
                    }
                }

                // Sample inside the selector, clear of both the icon and text.
                val firstRow = menu.topLeft + Offset(12f, 32f) * scale
                // A tall popup can cover More and start with the first item already hovered.
                scene.sendPointerEvent(PointerEventType.Move, Offset.Zero, type = PointerType.Mouse)
                val idle = render(3, firstRow)
                scene.sendPointerEvent(PointerEventType.Move, firstRow, type = PointerType.Mouse)
                assertNotEquals(idle, render(3, firstRow), "$case missing hover")
                key(Key.Escape)
                assertFalse(expanded, case)
                assertEquals(listOf("dismiss"), events, case)
                render(12)
                key(Key.Enter)
                assertTrue(expanded, "$case Esc must restore keyboard focus to More")
                render(22)
                key(Key.MoveEnd)
                if (!group) {
                    key(Key.MoveHome)
                    key(Key.DirectionDown)
                    key(Key.DirectionDown)
                    key(Key.DirectionUp)
                }
                key(Key.Enter)
                val selected = if (group) FlashConversationMenuItem.LEAVE_GROUP else FlashConversationMenuItem.SEARCH
                assertEquals(listOf("dismiss", "dismiss", selected.name), events, "$case before exit frame")
                assertFalse(expanded, case)
                render(12)
                assertEquals(3, events.size, "$case duplicate action")
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }
}
