package com.transfer.flash.desktop

import com.transfer.flash.ui.chat.FlashChatTextScale
import com.transfer.flash.ui.chat.FlashQuickReactionsCodec
import com.transfer.flash.ui.settings.FlashEnterMode
import androidx.compose.ui.input.key.Key
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.jetbrains.skiko.GraphicsApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * C1 (interface size), C2 (animations) and the blur plan's Q5 (Windows transparency off = solid
 * chat bars) on the desktop host.
 */
class DesktopCustomizationTest {

    private fun source(name: String): String {
        val rel = "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/$name.kt"
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, rel).isFile }
        return File(base, rel).readText()
    }

    private fun newDir(): File = Files.createTempDirectory("flash-desktop-customization").toFile()

    // ---- persistence -----------------------------------------------------------------------------

    @Test
    fun `the animations choice round-trips under Android's key and values`() {
        assertEquals("reduce_motion_override", DesktopSettingsStore.KEY_REDUCE_MOTION_OVERRIDE)
        val dir = newDir()
        assertEquals("system", DesktopSettingsStore(dir).loadSettings().reduceMotionOverride)
        for (token in listOf("on", "off", "system")) {
            val store = DesktopSettingsStore(dir)
            store.saveSettings(store.loadSettings().copy(reduceMotionOverride = token))
            assertEquals(token, DesktopSettingsStore(dir).loadSettings().reduceMotionOverride)
            assertTrue(File(dir, "settings.properties").readText().contains("reduce_motion_override=$token"))
        }
    }

    @Test
    fun `a corrupt animations token or interface size falls back to the default`() {
        val dir = newDir()
        File(dir, "settings.properties").writeText("reduce_motion_override=sideways\nui_scale=NaN\n")
        val loaded = DesktopSettingsStore(dir).loadSettings()
        assertEquals("system", loaded.reduceMotionOverride)
        assertEquals(1.0f, loaded.uiScale)
        File(dir, "settings.properties").writeText("ui_scale=Infinity\n")
        assertEquals(1.0f, DesktopSettingsStore(dir).loadSettings().uiScale)
        File(dir, "settings.properties").writeText("ui_scale=1.25\n")
        assertEquals(1.25f, DesktopSettingsStore(dir).loadSettings().uiScale)
    }

    // ---- motion resolution -----------------------------------------------------------------------

    @Test
    fun `the desktop resolves motion through FlashMotionPolicy with the user's choice`() {
        val high = DesktopSettings(performanceMode = FlashPerformanceMode.HIGH)
        assertFalse(desktopReduceMotion(high, osReduceMotion = false))
        assertTrue(desktopReduceMotion(high, osReduceMotion = true))
        // Full overrides the OS (owner Q2); Reduced always reduces.
        assertFalse(desktopReduceMotion(high.copy(reduceMotionOverride = "off"), osReduceMotion = true))
        assertTrue(desktopReduceMotion(high.copy(reduceMotionOverride = "on"), osReduceMotion = false))
        // The tier is a floor.
        val low = DesktopSettings(performanceMode = FlashPerformanceMode.LOW, reduceMotionOverride = "off")
        assertTrue(desktopReduceMotion(low, osReduceMotion = false))
        // No pinned tier means what the hardware says (ERROR-1171), never the machine this test runs on.
        val automatic = DesktopSettings(performanceMode = null)
        assertFalse(desktopReduceMotion(automatic, osReduceMotion = false, detected = FlashPerformanceMode.HIGH))
        assertTrue(desktopReduceMotion(automatic, osReduceMotion = false, detected = FlashPerformanceMode.LOW))
    }

    // ---- keyboard --------------------------------------------------------------------------------

    @Test
    fun `Ctrl+Plus, Ctrl+Minus and Ctrl+0 step the interface size`() {
        for (key in listOf(Key.Equals, Key.Plus, Key.NumPadAdd)) {
            for (shift in listOf(false, true)) {
                assertEquals(DesktopShortcutAction.InterfaceLarger, resolveDesktopShortcut(key, shift, hubEnrolled = false))
            }
        }
        for (key in listOf(Key.Minus, Key.NumPadSubtract)) {
            assertEquals(DesktopShortcutAction.InterfaceSmaller, resolveDesktopShortcut(key, false, hubEnrolled = true))
        }
        for (key in listOf(Key.Zero, Key.NumPad0)) {
            assertEquals(DesktopShortcutAction.InterfaceReset, resolveDesktopShortcut(key, false, hubEnrolled = false))
        }
        // The size can be fixed during a call (it only changes the layout scale).
        assertEquals(
            DesktopShortcutAction.InterfaceLarger,
            resolveDesktopShortcut(Key.Equals, false, hubEnrolled = false, hasActiveCall = true),
        )
        // The existing shortcuts are unchanged.
        assertEquals(DesktopShortcutAction.OpenSearch, resolveDesktopShortcut(Key.F, false, hubEnrolled = false))
        assertEquals(null, resolveDesktopShortcut(Key.F, false, hubEnrolled = false, hasActiveCall = true))
    }

    @Test
    fun `the shortcut handler stores the stepped scale`() {
        val shell = source("DesktopShell")
        assertTrue(shell.contains("engine.storeUiScale(FlashInterfaceScale.larger(engine.settings.value.uiScale))"))
        assertTrue(shell.contains("engine.storeUiScale(FlashInterfaceScale.smaller(engine.settings.value.uiScale))"))
        assertTrue(shell.contains("engine.storeUiScale(FlashInterfaceScale.DEFAULT)"))
    }

    // ---- Settings wiring -------------------------------------------------------------------------

    @Test
    fun `desktop settings wires Interface size and Animations into the shared screen`() {
        val settingsBlock = source("DesktopShell").substringAfter("private fun DesktopSettingsDestination(")
        assertTrue(settingsBlock.contains("onUiScaleSelected = { scale -> engine.storeUiScale(scale) }"))
        assertTrue(settingsBlock.contains("uiScale = desktopSettings.uiScale"))
        assertTrue(settingsBlock.contains("it.copy(reduceMotionOverride = preference.token)"))
        assertTrue(settingsBlock.contains("motionPreference = FlashMotionPreference.fromToken(desktopSettings.reduceMotionOverride)"))
        assertTrue(settingsBlock.contains("systemReduceMotion = osReduceMotion"))
    }

    @Test
    fun `the window minimum follows the interface size without double-counting the OS scale`() {
        val main = source("DesktopMain")
        assertTrue(main.contains("FlashInterfaceScale.minimumWindowUnits(640, minimumScale"))
        assertTrue(main.contains("FlashInterfaceScale.minimumWindowUnits(480, minimumScale"))
        assertFalse(main.contains("640 * density.density"))
        assertTrue(main.contains("DisposableEffect(window, density, minimumScale)"))
    }

    // ---- Windows transparency (blur plan Q5) -----------------------------------------------------

    @Test
    fun `EnableTransparency 0 is off and anything else is on`() {
        assertFalse(transparencyFromRegistry(0))
        assertTrue(transparencyFromRegistry(1))
        assertTrue(transparencyFromRegistry(2))
    }

    @Test
    fun `a failed transparency probe keeps the last value and starts as on`() = runBlocking {
        val answers = ArrayDeque(listOf<Boolean?>(null, false, null, true))
        val seen = desktopTransparencyPreferences({ answers.removeFirst() }, pollIntervalMs = 1)
            .take(3)
            .toList()
        assertEquals(listOf(true, false, true), seen)
    }

    @Test
    fun `the main window passes the OS transparency into FlashTheme`() {
        val main = source("DesktopMain")
        assertTrue(main.contains("DesktopOsTransparency.preferences.collectAsState(initial = true)"))
        assertTrue(main.contains("systemTransparency = osTransparency"))
    }

    @Test
    fun `only a GPU renderer can blur and an unknown or software renderer keeps the tint`() {
        for (gpu in listOf(GraphicsApi.OPENGL, GraphicsApi.DIRECT3D, GraphicsApi.VULKAN, GraphicsApi.METAL)) {
            assertTrue(desktopBlurCapability(gpu).canBlur, "$gpu")
        }
        for (soft in listOf(GraphicsApi.SOFTWARE_FAST, GraphicsApi.SOFTWARE_COMPAT, GraphicsApi.UNKNOWN, null)) {
            assertFalse(desktopBlurCapability(soft).canBlur, "$soft")
        }
        val main = source("DesktopMain")
        assertTrue(main.contains("blurCapability = blurCapability,"))
        assertTrue(main.contains("highTier = effectivePerformanceMode == FlashPerformanceMode.HIGH,"))
        assertTrue(main.contains("desktopBlurCapability(window.renderApi)"))
    }

    @Test
    fun sendByEnterConnectsSettingsToConversation() {
        val host = source("DesktopShell")
        assertTrue(host.contains("engine.settings.map { it.sendByEnter }"))
        assertTrue(host.contains("sendByEnter = desktopSettings.sendByEnter"))
        assertTrue(host.contains("it.copy(sendByEnter = choice)"))
        assertTrue(host.contains("onSendByEnterChanged ="))
        assertTrue(host.contains("sendByEnter = sendByEnter,"))
    }

    @Test
    fun enterModesRoundTripAndRecoverFromUnknownValues() {
        val dir = newDir()
        val store = DesktopSettingsStore(dir)
        assertEquals("send_by_enter", DesktopSettingsStore.KEY_SEND_BY_ENTER)
        assertEquals(FlashEnterMode.Platform, store.loadSettings().sendByEnter)
        for (mode in FlashEnterMode.entries) {
            store.saveSettings(store.loadSettings().copy(sendByEnter = mode))
            assertEquals(mode, DesktopSettingsStore(dir).loadSettings().sendByEnter)
        }
        File(dir, "settings.properties").writeText("send_by_enter=bad")
        assertEquals(FlashEnterMode.Platform, store.loadSettings().sendByEnter)
    }

    @Test
    fun quickReactionsConnectsSettingsToConversation() {
        val host = source("DesktopShell")
        assertTrue(host.contains("engine.settings.map { it.quickReactions }"))
        assertTrue(host.contains("quickReactions = desktopSettings.quickReactions"))
        assertTrue(host.contains("it.copy(quickReactions = choice)"))
        assertTrue(host.contains("onQuickReactionsChanged ="))
        assertTrue(host.contains("quickReactions = quickReactions,"))
    }

    @Test
    fun doubleTapReactConnectsSettingsToConversation() {
        val host = source("DesktopShell")
        assertTrue(host.contains("engine.settings.map { it.doubleTapReact }"))
        assertTrue(host.contains("doubleTapReact = desktopSettings.doubleTapReact"))
        assertTrue(host.contains("it.copy(doubleTapReact = choice)"))
        assertTrue(host.contains("onDoubleTapReactChanged ="))
        assertTrue(host.contains("doubleTapReact = doubleTapReact,"))
    }

    @Test
    fun quickReactionsRoundTripAndMalformedPreferences() {
        val dir = newDir()
        val store = DesktopSettingsStore(dir)
        assertEquals("quick_reactions", DesktopSettingsStore.KEY_QUICK_REACTIONS)
        assertEquals("double_tap_react", DesktopSettingsStore.KEY_DOUBLE_TAP_REACT)
        val bar = listOf("👍🏾", "👩‍💻", "🔥", "😂", "❤️", "🙏")
        for (enabled in listOf(false, true)) {
            store.saveSettings(store.loadSettings().copy(quickReactions = bar, doubleTapReact = enabled))
            val loaded = DesktopSettingsStore(dir).loadSettings()
            assertEquals(bar, loaded.quickReactions)
            assertEquals(enabled, loaded.doubleTapReact)
        }
        File(dir, "settings.properties").writeText("quick_reactions=bad\ndouble_tap_react=broken")
        assertEquals(FlashQuickReactionsCodec.defaults, store.loadSettings().quickReactions)
        assertTrue(store.loadSettings().doubleTapReact)
    }

    @Test
    fun chatTextScaleConnectsSettingsToConversation() {
        val host = source("DesktopShell")
        assertTrue(host.contains("engine.settings.map { it.chatTextScale }"))
        assertTrue(host.contains("chatTextScale = desktopSettings.chatTextScale"))
        assertTrue(host.contains("it.copy(chatTextScale = choice)"))
        assertTrue(host.contains("onChatTextScaleChanged ="))
        assertTrue(host.contains("chatTextScale = chatTextScale,"))
    }

    @Test
    fun messageTextScaleRoundTripAndFallback() {
        val dir = newDir()
        val store = DesktopSettingsStore(dir)
        assertEquals("chat_text_scale", DesktopSettingsStore.KEY_CHAT_TEXT_SCALE)
        assertEquals(FlashChatTextScale.Normal, store.loadSettings().chatTextScale)
        for (scale in FlashChatTextScale.entries) {
            store.saveSettings(store.loadSettings().copy(chatTextScale = scale))
            assertEquals(scale, DesktopSettingsStore(dir).loadSettings().chatTextScale)
        }
        File(dir, "settings.properties").writeText("chat_text_scale=125")
        assertEquals(FlashChatTextScale.Normal, store.loadSettings().chatTextScale)
    }
}
