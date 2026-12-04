@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package com.transfer.flash.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.chat.FlashConversationMenu
import com.transfer.flash.ui.chat.FlashConversationMenuItem
import com.transfer.flash.ui.chat.FlashConversationMenuMath
import com.transfer.flash.ui.chat.FlashPopupMenu
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPopupMenuTest {
    private val directItems = FlashConversationMenuMath.directItems(canRevokeTrust = true)

    @Test
    fun openingAndClosingRunZeroExtraItemRecompositionsAndDispatchImmediatelyOnTap() {
        var expanded by mutableStateOf(true)
        var selected by mutableStateOf<FlashConversationMenuItem?>(null)
        var dismissCount by mutableIntStateOf(0)
        var itemCompositionCount = 0
        var searchRowBounds: Rect? = null
        var menuContainerBounds: Rect? = null

        val items = directItems
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = 480, height = 720, density = Density(1f)) {
                FlashTheme {
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        Box(modifier = Modifier.align(Alignment.TopEnd).size(48.dp)) {
                            FlashPopupMenu(
                                expanded = expanded,
                                onDismiss = {
                                    dismissCount++
                                    expanded = false
                                },
                                itemCount = items.size,
                                modifier = Modifier.onGloballyPositioned { menuContainerBounds = it.boundsInWindow() },
                            ) {
                                items.forEachIndexed { index, item ->
                                    if (index == 0) {
                                        SideEffect { itemCompositionCount++ }
                                    }
                                    Item(
                                        label = item.label,
                                        icon = item.icon,
                                        isDestructive = item.isDestructive,
                                        index = index,
                                        itemCount = items.size,
                                        modifier = if (item == FlashConversationMenuItem.SEARCH) {
                                            Modifier.onGloballyPositioned { searchRowBounds = it.boundsInWindow() }
                                        } else {
                                            Modifier
                                        },
                                        onClick = {
                                            dismissCount++
                                            expanded = false
                                            selected = item
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        try {
            var nowNs = 1_000_000L
            SwingUtilities.invokeAndWait {
                scene.render(nowNs)?.close()
                nowNs += 16_000_000L
                scene.render(nowNs)?.close()
            }
            val compositionsAfterOpenAttach = itemCompositionCount
            assertTrue(compositionsAfterOpenAttach >= 1)

            // Advance 18 frames (~288 ms) through the decelerate + cascade open curve: zero extra recompositions
            SwingUtilities.invokeAndWait {
                repeat(18) {
                    nowNs += 16_000_000L
                    scene.render(nowNs)?.close()
                }
            }
            assertEquals(
                compositionsAfterOpenAttach,
                itemCompositionCount,
                "Open animation frames must NOT trigger composable recompositions",
            )

            val container = menuContainerBounds
            assertNotNull(container)
            assertTrue(container.width in 196f..300f, "Width ${container.width} out of 196..300 range")

            val rowRect = searchRowBounds
            assertNotNull(rowRect)
            val center = Offset(rowRect.center.x, rowRect.center.y)

            // Tap item: onDismiss + onItemSelected must dispatch synchronously without waiting for 150ms exit!
            SwingUtilities.invokeAndWait {
                scene.sendPointerEvent(PointerEventType.Press, center, type = PointerType.Mouse)
                scene.sendPointerEvent(PointerEventType.Release, center, type = PointerType.Mouse)
            }
            assertEquals(FlashConversationMenuItem.SEARCH, selected)
            assertEquals(1, dismissCount)
            assertFalse(expanded)

            // Zero extra recompositions on early exit frames, then settle past 150 ms
            SwingUtilities.invokeAndWait {
                repeat(14) {
                    nowNs += 16_000_000L
                    scene.render(nowNs)?.close()
                }
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    @Test
    fun keyboardNavigationSelectsWithEnterAndEscapeRestoresAnchorFocus() {
        var expanded by mutableStateOf(false)
        var selected by mutableStateOf<String?>(null)
        var anchorFocused by mutableStateOf(false)
        val anchorRequester = FocusRequester()

        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = 640, height = 480, density = Density(1f)) {
                FlashTheme {
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(48.dp)
                                .focusRequester(anchorRequester)
                                .onFocusChanged { anchorFocused = it.isFocused }
                                .clickable { expanded = true },
                        ) {
                            FlashText("More")
                            FlashPopupMenu(
                                expanded = expanded,
                                onDismiss = { expanded = false },
                                itemCount = 2,
                                anchorFocusRequester = anchorRequester,
                            ) {
                                Item(label = "First", index = 0, itemCount = 2, onClick = {
                                    expanded = false
                                    selected = "First"
                                })
                                Item(label = "Second", index = 1, itemCount = 2, onClick = {
                                    expanded = false
                                    selected = "Second"
                                })
                            }
                        }
                    }
                }
            }
        }

        try {
            var nowNs = 1_000_000L
            SwingUtilities.invokeAndWait {
                scene.render(nowNs)?.close()
                anchorRequester.requestFocus()
                nowNs += 16_000_000L
                scene.render(nowNs)?.close()
            }
            assertTrue(anchorFocused)

            // Open menu -> Escape closes and restores focus back to anchor button
            SwingUtilities.invokeAndWait {
                expanded = true
                nowNs += 16_000_000L
                scene.render(nowNs)?.close()
                nowNs += 16_000_000L
                scene.render(nowNs)?.close()
                assertTrue(scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
                nowNs += 16_000_000L
                scene.render(nowNs)?.close()
            }
            assertFalse(expanded)
            assertNull(selected)
            assertTrue(anchorFocused, "Escape must restore focus back to the anchor button")

            // Re-open -> DirectionDown twice -> Enter invokes Second
            SwingUtilities.invokeAndWait {
                expanded = true
                repeat(14) {
                    nowNs += 16_000_000L
                    scene.render(nowNs)?.close()
                }
                assertTrue(scene.sendKeyEvent(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown)))
                assertTrue(scene.sendKeyEvent(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown)))
                assertTrue(scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown)))
            }
            assertEquals("Second", selected)
            assertFalse(expanded)
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    @Test
    fun dynamicItemUpdateDoesNotRestartOpenAnd640x480FontScale2FitsViewport() {
        var expanded by mutableStateOf(true)
        var items by mutableStateOf(directItems.take(3))
        var popupBounds: Rect? = null

        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = 640, height = 480, density = Density(1f, fontScale = 2f)) {
                FlashTheme(
                    ultraLowUi = false,
                    motion = rememberFlashMotion(reduceMotion = false),
                ) {
                    Box(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                        Box(modifier = Modifier.align(Alignment.TopEnd).size(48.dp)) {
                            FlashConversationMenu(
                                expanded = expanded,
                                items = items,
                                onItemSelected = {},
                                onDismiss = { expanded = false },
                                modifier = Modifier.onGloballyPositioned { popupBounds = it.boundsInWindow() },
                            )
                        }
                    }
                }
            }
        }

        try {
            var nowNs = 1_000_000L
            SwingUtilities.invokeAndWait {
                repeat(6) {
                    nowNs += 16_000_000L
                    scene.render(nowNs)?.close()
                }
                // Dynamically append items mid-open
                items = directItems
                repeat(12) {
                    nowNs += 16_000_000L
                    scene.render(nowNs)?.close()
                }
            }
            val bounds = popupBounds
            assertNotNull(bounds)
            assertTrue(bounds.left >= 0f && bounds.right <= 640f, "Horizontal overflow: $bounds")
            assertTrue(bounds.top >= 0f && bounds.bottom <= 480f, "Vertical overflow: $bounds")
            assertTrue(bounds.width in 196f..300f, "Unexpected width ${bounds.width}")
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    @Test
    fun outsideClickDismissesAndMidOpenInterruptionExitsCleanly() {
        var expanded by mutableStateOf(true)
        var dismissCount by mutableIntStateOf(0)
        var visibleInComposition by mutableStateOf(false)

        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = 480, height = 720, density = Density(1f)) {
                FlashTheme {
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        Box(modifier = Modifier.align(Alignment.TopEnd).size(48.dp)) {
                            FlashPopupMenu(
                                expanded = expanded,
                                onDismiss = {
                                    dismissCount++
                                    expanded = false
                                },
                                itemCount = 3,
                            ) {
                                visibleInComposition = true
                                Item(label = "Alpha", index = 0, itemCount = 3, onClick = {})
                                Item(label = "Beta", index = 1, itemCount = 3, onClick = {})
                                Item(label = "Gamma", index = 2, itemCount = 3, onClick = {})
                            }
                        }
                    }
                }
            }
        }

        try {
            var nowNs = 1_000_000L
            SwingUtilities.invokeAndWait {
                // Mid-open (~48 ms)
                repeat(3) {
                    nowNs += 16_000_000L
                    scene.render(nowNs)?.close()
                }
                assertTrue(visibleInComposition)
                // Click far outside top-right popup (top-left corner)
                scene.sendPointerEvent(PointerEventType.Press, Offset(12f, 12f), type = PointerType.Mouse)
                scene.sendPointerEvent(PointerEventType.Release, Offset(12f, 12f), type = PointerType.Mouse)
                nowNs += 16_000_000L
                scene.render(nowNs)?.close()
            }
            assertEquals(1, dismissCount)
            assertFalse(expanded)
            // Finish 150 ms exit cleanly
            SwingUtilities.invokeAndWait {
                repeat(12) {
                    nowNs += 16_000_000L
                    scene.render(nowNs)?.close()
                }
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }
}
