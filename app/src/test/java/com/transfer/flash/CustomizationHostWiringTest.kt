package com.transfer.flash

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C2 (docs/plans/CHAT-CUSTOMIZATION-PORT.md) and CHROME-BACKDROP-BLUR D9 on Android: the
 * "Animations" row and the "Translucent chat bars" switch reach storage and the theme.
 */
class CustomizationHostWiringTest {

    private fun mainActivity(): String {
        val rel = "app/src/main/java/com/transfer/flash/MainActivity.kt"
        val base = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .first { File(it, rel).isFile }
        return File(base, rel).readText()
    }

    @Test
    fun `the Animations row writes the shared reduce_motion_override token`() {
        val source = mainActivity()
        assertTrue(source.contains("onMotionPreferenceSelected = {"))
        assertTrue(source.contains("motionPreference = FlashMotionPreference.fromToken(motionOverrideToken)"))
        assertTrue(source.contains("store.setReduceMotionOverride(updated.motionPreference.token)"))
        assertTrue(source.contains("systemReduceMotion = settingsSystemReduceMotion"))
        // The theme still resolves through the one policy (tier floor, then choice, then OS).
        assertTrue(source.contains("FlashMotionPolicy.resolveReduceMotion("))
    }

    @Test
    fun `the Translucent chat bars switch is stored and reaches FlashTheme`() {
        val source = mainActivity()
        assertTrue(source.contains("onChromeGlassChanged = {"))
        assertTrue(source.contains("store.setChromeGlass(updated.chromeGlass)"))
        assertTrue(source.contains("chromeGlass = settingsChromeGlass"))
        assertTrue(source.contains("val chromeGlass by store.chromeGlass.collectAsStateWithLifecycle(initialValue = true)"))
        assertTrue(source.contains("            chromeGlass = chromeGlass,\n"))
    }

    @Test
    fun `the Android host tells the theme whether this API level can blur`() {
        val source = mainActivity()
        assertTrue(source.contains("blurCapability = FlashBlurCapability.forAndroid(Build.VERSION.SDK_INT),"))
        assertTrue(source.contains("highTier = effectivePerformanceMode == FlashPerformanceMode.HIGH,"))
    }

    @Test
    fun sendByEnterConnectsSettingsToConversation() {
        val host = mainActivity()
        assertTrue(host.contains("store.sendByEnter.collectAsStateWithLifecycle"))
        assertTrue(host.contains("store.setSendByEnter(updated.sendByEnter.token)"))
        assertTrue(host.contains("settings.copy(sendByEnter = it)"))
        assertTrue(host.contains("onSendByEnterChanged ="))
        assertTrue(host.substringAfter("FlashConversationScreen(").substringBefore("chatWallpaperCustom =")
            .contains("sendByEnter = sendByEnter,"))
        assertTrue(host.substringAfter("val settings = FlashSettingsModel(").substringBefore("val onSettingsChange")
            .contains("sendByEnter = sendByEnter,"))
    }

    @Test
    fun quickReactionsConnectsSettingsToConversation() {
        val host = mainActivity()
        assertTrue(host.contains("store.quickReactions.collectAsStateWithLifecycle"))
        assertTrue(host.contains("store.setQuickReactions(FlashQuickReactionsCodec.encode(updated.quickReactions))"))
        assertTrue(host.contains("settings.copy(quickReactions = it)"))
        assertTrue(host.contains("onQuickReactionsChanged ="))
        assertTrue(host.substringAfter("FlashConversationScreen(").substringBefore("chatWallpaperCustom =")
            .contains("quickReactions = quickReactions,"))
        assertTrue(host.substringAfter("val settings = FlashSettingsModel(").substringBefore("val onSettingsChange")
            .contains("quickReactions = quickReactions,"))
    }

    @Test
    fun doubleTapReactConnectsSettingsToConversation() {
        val host = mainActivity()
        assertTrue(host.contains("store.doubleTapReact.collectAsStateWithLifecycle"))
        assertTrue(host.contains("store.setDoubleTapReact(updated.doubleTapReact)"))
        assertTrue(host.contains("settings.copy(doubleTapReact = it)"))
        assertTrue(host.contains("onDoubleTapReactChanged ="))
        assertTrue(host.substringAfter("FlashConversationScreen(").substringBefore("chatWallpaperCustom =")
            .contains("doubleTapReact = doubleTapReact,"))
        assertTrue(host.substringAfter("val settings = FlashSettingsModel(").substringBefore("val onSettingsChange")
            .contains("doubleTapReact = doubleTapReact,"))
    }

    @Test
    fun chatTextScaleConnectsSettingsToConversation() {
        val host = mainActivity()
        assertTrue(host.contains("store.chatTextScale.collectAsStateWithLifecycle"))
        assertTrue(host.contains("store.setChatTextScale(updated.chatTextScale.token)"))
        assertTrue(host.contains("settings.copy(chatTextScale = it)"))
        assertTrue(host.contains("onChatTextScaleChanged ="))
        assertTrue(host.substringAfter("FlashConversationScreen(").substringBefore("chatWallpaperCustom =")
            .contains("chatTextScale = chatTextScale,"))
        assertTrue(host.substringAfter("val settings = FlashSettingsModel(").substringBefore("val onSettingsChange")
            .contains("chatTextScale = chatTextScale,"))
    }
}
