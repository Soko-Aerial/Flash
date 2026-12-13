@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.settings

import com.transfer.flash.ui.chat.FlashChatTextScale
import com.transfer.flash.core.common.perf.FlashMotionPolicy
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** C1 (interface size) and C2 (animations) of docs/plans/CHAT-CUSTOMIZATION-PORT.md. */
class FlashCustomizationSettingsTest {

    // ---- C2 ----------------------------------------------------------------------------------

    @Test
    fun `motion tokens are Android's reduce_motion_override strings and never change`() {
        assertEquals("system", FlashMotionPreference.System.token)
        assertEquals("on", FlashMotionPreference.Reduced.token)
        assertEquals("off", FlashMotionPreference.Full.token)
        for (preference in FlashMotionPreference.entries) {
            assertEquals(preference, FlashMotionPreference.fromToken(preference.token))
        }
    }

    @Test
    fun `an unknown, empty or null motion token falls back to System`() {
        for (token in listOf(null, "", "ON", "true", "reduced", " on", "\u0000")) {
            assertEquals(FlashMotionPreference.System, FlashMotionPreference.fromToken(token), "token=$token")
        }
    }

    @Test
    fun `the tri-state matches what FlashMotionPolicy expects`() {
        assertNull(FlashMotionPreference.System.forcesReduce)
        assertEquals(true, FlashMotionPreference.Reduced.forcesReduce)
        assertEquals(false, FlashMotionPreference.Full.forcesReduce)
    }

    /** Owner Q2: Full overrides the OS; LOW and ULTRA_LOW still always reduce. Every combination. */
    @Test
    fun `resolved motion for every tier, choice and OS setting`() {
        for (tier in FlashPerformanceMode.entries) {
            for (preference in FlashMotionPreference.entries) {
                for (os in listOf(false, true)) {
                    val resolved = FlashMotionPolicy.resolveReduceMotion(tier, preference.forcesReduce, os)
                    val expected = when {
                        tier == FlashPerformanceMode.LOW || tier == FlashPerformanceMode.ULTRA_LOW -> true
                        preference == FlashMotionPreference.Reduced -> true
                        preference == FlashMotionPreference.Full -> false
                        else -> os
                    }
                    assertEquals(expected, resolved, "tier=$tier preference=$preference os=$os")
                }
            }
        }
    }

    @Test
    fun `the row is locked with the plan's sentence on LOW and ULTRA_LOW only`() {
        for (tier in FlashPerformanceMode.entries) {
            val locked = tier == FlashPerformanceMode.LOW || tier == FlashPerformanceMode.ULTRA_LOW
            assertEquals(locked, FlashCustomizationCopy.motionLockedByTier(tier), "tier=$tier")
            if (locked) {
                for (preference in FlashMotionPreference.entries) {
                    assertEquals(
                        "Reduced by Performance mode",
                        FlashCustomizationCopy.motionSubtitle(preference, tier, systemReduceMotion = true),
                    )
                }
            }
        }
    }

    @Test
    fun `Full explains that it is overriding the system, and only when the system asks for less`() {
        assertEquals(
            "Your system asks for less motion; Flash is following your choice here.",
            FlashCustomizationCopy.motionSubtitle(FlashMotionPreference.Full, FlashPerformanceMode.HIGH, true),
        )
        assertEquals(
            "All animations, even when your system asks for less",
            FlashCustomizationCopy.motionSubtitle(FlashMotionPreference.Full, FlashPerformanceMode.HIGH, false),
        )
        assertEquals(
            "Following your system, which asks for less motion",
            FlashCustomizationCopy.motionSubtitle(FlashMotionPreference.System, FlashPerformanceMode.MEDIUM, true),
        )
        assertEquals(
            "Following your system setting",
            FlashCustomizationCopy.motionSubtitle(FlashMotionPreference.System, FlashPerformanceMode.HIGH, false),
        )
        assertEquals(
            "Fewer animations everywhere in Flash",
            FlashCustomizationCopy.motionSubtitle(FlashMotionPreference.Reduced, FlashPerformanceMode.HIGH, false),
        )
    }

    // ---- C1 ----------------------------------------------------------------------------------

    @Test
    fun `interface size offers exactly the six contract steps inside the stored clamp`() {
        assertEquals(listOf(0.75f, 0.85f, 1.0f, 1.15f, 1.25f, 1.5f), FlashInterfaceScale.STEPS)
        assertTrue(FlashInterfaceScale.STEPS.all { it in FlashInterfaceScale.MIN..FlashInterfaceScale.MAX })
        assertEquals(
            listOf("75 %", "85 %", "100 %", "115 %", "125 %", "150 %"),
            FlashInterfaceScale.STEPS.map(FlashInterfaceScale::label),
        )
    }

    @Test
    fun `a corrupt stored scale never reaches the density`() {
        assertEquals(1.0f, FlashInterfaceScale.sanitize(null))
        assertEquals(1.0f, FlashInterfaceScale.sanitize(Float.NaN))
        assertEquals(1.0f, FlashInterfaceScale.sanitize(Float.POSITIVE_INFINITY))
        assertEquals(1.0f, FlashInterfaceScale.sanitize(Float.NEGATIVE_INFINITY))
        assertEquals(0.75f, FlashInterfaceScale.sanitize(0.1f))
        assertEquals(1.5f, FlashInterfaceScale.sanitize(9f))
        assertEquals(1.1f, FlashInterfaceScale.sanitize(1.1f))
    }

    @Test
    fun `an in-between stored value shows on its nearest step`() {
        assertEquals(1.0f, FlashInterfaceScale.nearestStep(1.04f))
        assertEquals(1.15f, FlashInterfaceScale.nearestStep(1.1f))
        assertEquals(0.75f, FlashInterfaceScale.nearestStep(0.8f)) // tie goes to the smaller step
        assertEquals(1.5f, FlashInterfaceScale.nearestStep(1.45f))
        assertEquals(1.0f, FlashInterfaceScale.nearestStep(Float.NaN))
        for (step in FlashInterfaceScale.STEPS) assertEquals(step, FlashInterfaceScale.nearestStep(step))
    }

    @Test
    fun `keyboard steps walk the list and stop at both ends`() {
        assertEquals(1.15f, FlashInterfaceScale.larger(1.0f))
        assertEquals(1.5f, FlashInterfaceScale.larger(1.5f))
        assertEquals(1.15f, FlashInterfaceScale.larger(1.1f))
        assertEquals(0.85f, FlashInterfaceScale.smaller(1.0f))
        assertEquals(0.75f, FlashInterfaceScale.smaller(0.75f))
        assertEquals(1.0f, FlashInterfaceScale.smaller(1.1f))
        var scale = FlashInterfaceScale.MIN
        val walked = mutableListOf(scale)
        repeat(8) { scale = FlashInterfaceScale.larger(scale); walked += scale }
        assertEquals(FlashInterfaceScale.STEPS + List(3) { 1.5f }, walked)
    }

    @Test
    fun `the window minimum follows the scale in AWT units and fits the screen`() {
        assertEquals(640, FlashInterfaceScale.minimumWindowUnits(640, 1.0f, maxUnits = 1920))
        assertEquals(960, FlashInterfaceScale.minimumWindowUnits(640, 1.5f, maxUnits = 1366))
        assertEquals(720, FlashInterfaceScale.minimumWindowUnits(480, 1.5f, maxUnits = 728))
        // 150 % on a 1366 x 768 screen with a 48-unit taskbar: capped so the window still fits.
        assertEquals(720, FlashInterfaceScale.minimumWindowUnits(480, 1.5f, maxUnits = 720))
        assertEquals(700, FlashInterfaceScale.minimumWindowUnits(480, 1.5f, maxUnits = 700))
        assertEquals(480, FlashInterfaceScale.minimumWindowUnits(640, 0.75f, maxUnits = 0))
        assertEquals(640, FlashInterfaceScale.minimumWindowUnits(640, Float.NaN, maxUnits = 0))
    }

    // ---- Settings page integration -------------------------------------------------------------

    @Test
    fun `the new rows are found by search only where the host shows them`() {
        val appearance = FlashSettingsMath.Section.APPEARANCE
        assertFalse(FlashSettingsMath.sectionVisible("zoom", appearance))
        assertTrue(FlashSettingsMath.sectionVisible("zoom", appearance, showInterfaceSize = true))
        assertTrue(FlashSettingsMath.sectionVisible("interface size", appearance, showInterfaceSize = true))
        assertFalse(FlashSettingsMath.sectionVisible("reduce motion", appearance))
        assertTrue(FlashSettingsMath.sectionVisible("reduce motion", appearance, showAnimations = true))
        assertTrue(FlashSettingsMath.sectionVisible("animations", appearance, showAnimations = true))
    }

    @Test
    fun `reset to defaults counts the interface size and the animations choice`() {
        val defaults = FlashSettingsModel()
        assertEquals(FlashInterfaceScale.DEFAULT, defaults.uiScale)
        assertEquals(FlashMotionPreference.System, defaults.motionPreference)
        assertTrue(FlashSettingsMath.isAtDefaults(defaults))
        assertFalse(FlashSettingsMath.isAtDefaults(defaults.copy(uiScale = 1.25f)))
        assertFalse(FlashSettingsMath.isAtDefaults(defaults.copy(motionPreference = FlashMotionPreference.Full)))
        // A stored value that rounds to the 100 % step is shown as 100 % and is not "changed".
        assertTrue(FlashSettingsMath.isAtDefaults(defaults.copy(uiScale = 1.02f)))
        // What the OS asks for is not a preference: it never makes the page "not at defaults".
        assertTrue(FlashSettingsMath.isAtDefaults(defaults.copy(systemReduceMotion = true)))
    }

    @Test
    fun `the chat bars subtitle names Windows transparency when the OS keeps them solid`() {
        assertEquals(
            "Solid while Windows transparency effects are off",
            FlashSettingsMath.chromeGlassSubtitle(available = false, systemTransparency = false),
        )
        assertEquals(
            "Let messages show softly behind the chat header and composer",
            FlashSettingsMath.chromeGlassSubtitle(available = true),
        )
        assertEquals(
            "Off while reduced motion or a power-saving performance mode is on",
            FlashSettingsMath.chromeGlassSubtitle(available = false),
        )
    }

    @Test
    fun `the chat bars subtitle names what this device does`() {
        assertEquals(
            "Blurred behind the chat header and composer",
            FlashSettingsMath.chromeGlassSubtitle(available = true, mode = com.transfer.flash.ui.theme.FlashChromeGlassMode.Blur),
        )
        assertEquals(
            "Tinted on this device",
            FlashSettingsMath.chromeGlassSubtitle(available = true, mode = com.transfer.flash.ui.theme.FlashChromeGlassMode.Tint),
        )
        // The OS switch and the tier gates still win over a mode.
        assertEquals(
            "Solid while Windows transparency effects are off",
            FlashSettingsMath.chromeGlassSubtitle(available = false, systemTransparency = false, mode = com.transfer.flash.ui.theme.FlashChromeGlassMode.Blur),
        )
        assertEquals(
            "Off while reduced motion or a power-saving performance mode is on",
            FlashSettingsMath.chromeGlassSubtitle(available = false, mode = com.transfer.flash.ui.theme.FlashChromeGlassMode.None),
        )
    }

    @Test
    fun enterTokensSearchAndReset() {
        assertEquals(listOf("platform", "enter", "ctrl_enter"), FlashEnterMode.entries.map { it.token })
        for (mode in FlashEnterMode.entries) assertEquals(mode, FlashEnterMode.fromToken(mode.token))
        for (bad in listOf(null, "", "ENTER", " ctrl_enter")) {
            assertEquals(FlashEnterMode.Platform, FlashEnterMode.fromToken(bad))
        }
        val chats = FlashSettingsMath.Section.CHATS
        assertTrue(FlashSettingsMath.sectionVisible("keyboard", chats))
        assertFalse(FlashSettingsMath.sectionVisible("keyboard", chats, showEnter = false))
        assertFalse(FlashSettingsMath.isAtDefaults(FlashSettingsModel(sendByEnter = FlashEnterMode.Enter)))
    }

    @Test
    fun allEnterShortcutsRespectComposition() {
        val flags = listOf(false, true)
        for (desktop in flags) for (mode in FlashEnterMode.entries) for (shift in flags) {
            for (ctrl in flags) for (composing in flags) {
                val expected = !composing && !shift && when (mode) {
                    FlashEnterMode.Platform -> if (desktop) !ctrl else ctrl
                    FlashEnterMode.Enter -> !ctrl
                    FlashEnterMode.CtrlEnter -> ctrl
                }
                assertEquals(
                    expected,
                    com.transfer.flash.ui.chat.FlashComposerMath.shouldSendOnEnterKey(desktop, shift, ctrl, mode, composing),
                    "$mode desktop=$desktop shift=$shift ctrl=$ctrl composing=$composing",
                )
            }
        }
    }

    @Test
    fun quickReactionsSearchAndReset() {
        val chats = FlashSettingsMath.Section.CHATS
        assertTrue(FlashSettingsMath.sectionVisible("emoji", chats, showQuick = true))
        assertTrue(FlashSettingsMath.sectionVisible("double tap", chats, showDoubleTap = true))
        val model = FlashSettingsModel()
        assertTrue(model.doubleTapReact)
        assertFalse(FlashSettingsMath.isAtDefaults(model.copy(doubleTapReact = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(model.copy(quickReactions = model.quickReactions.reversed())))
    }

    @Test
    fun chatTextSearchAndReset() {
        val chats = FlashSettingsMath.Section.CHATS
        assertTrue(FlashSettingsMath.sectionVisible("font", chats, showChatText = true))
        assertFalse(FlashSettingsMath.sectionVisible("font", chats, showChatText = false))
        val model = FlashSettingsModel()
        assertEquals(FlashChatTextScale.Normal, model.chatTextScale)
        assertFalse(FlashSettingsMath.isAtDefaults(model.copy(chatTextScale = FlashChatTextScale.Small)))
    }
}
