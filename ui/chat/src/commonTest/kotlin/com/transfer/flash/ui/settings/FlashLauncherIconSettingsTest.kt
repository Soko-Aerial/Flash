@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Common KMP tests for P0-5 launcher icon presets, settings visibility, search, and reset math. */
class FlashLauncherIconSettingsTest {

    @Test
    fun `five built-in presets have unique IDs and user-facing labels`() {
        val all = FlashLauncherIconPresets.all
        assertEquals(5, all.size)
        assertEquals(
            listOf("default", "midnight", "signal", "amber", "mono"),
            all.map { it.id },
        )
        assertEquals(
            listOf("Default", "Midnight", "Signal", "Amber", "Mono"),
            all.map { it.label },
        )
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.size, all.map { it.label }.toSet().size)
    }

    @Test
    fun `app icon picker is hidden on hosts without presets or handler and shown when both are provided`() {
        assertFalse(FlashSettingsMath.isAppIconPickerAvailable(emptyList(), hasSelectHandler = false))
        assertFalse(FlashSettingsMath.isAppIconPickerAvailable(emptyList(), hasSelectHandler = true))
        assertFalse(FlashSettingsMath.isAppIconPickerAvailable(FlashLauncherIconPresets.all, hasSelectHandler = false))
        assertTrue(FlashSettingsMath.isAppIconPickerAvailable(FlashLauncherIconPresets.all, hasSelectHandler = true))
    }

    @Test
    fun `search only matches app icon names when the host exposes the picker`() {
        val names = mapOf(FlashSettingId.APP_ICON to FlashLauncherIconPresets.all.map { it.label })
        fun find(query: String, offered: Boolean) = FlashSettingsSearch.find(
            query,
            FlashSettingsSearch.visible(FlashSettingsModel(), FlashSettingsOffers(appIcon = offered)),
            names,
        ).settings
        for (query in listOf("App icon", "Midnight", "Signal")) {
            assertTrue(FlashSettingId.APP_ICON in find(query, offered = true), query)
            assertFalse(FlashSettingId.APP_ICON in find(query, offered = false), query)
        }
    }

    @Test
    fun `reset-to-defaults tracks non-default app icon only when picker is shown`() {
        val defaults = FlashSettingsModel()
        assertTrue(
            FlashSettingsMath.isAtDefaults(
                model = defaults,
                showAppIcon = true,
                selectedAppIconId = FlashLauncherIconPresets.DEFAULT_ID,
            ),
        )
        assertFalse(
            FlashSettingsMath.isAtDefaults(
                model = defaults,
                showAppIcon = true,
                selectedAppIconId = FlashLauncherIconPresets.AMBER_ID,
            ),
        )
        assertTrue(
            FlashSettingsMath.isAtDefaults(
                model = defaults,
                showAppIcon = false,
                selectedAppIconId = FlashLauncherIconPresets.AMBER_ID,
            ),
        )
    }
}
