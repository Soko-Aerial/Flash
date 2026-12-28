@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.transfer.flash.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import com.transfer.flash.core.enterprise.HubLinkState
import com.transfer.flash.core.enterprise.HubStatus
import com.transfer.flash.ui.settings.FlashHubStatusMath
import com.transfer.flash.ui.settings.FlashLauncherIconPresets
import com.transfer.flash.ui.settings.FlashSettingsModel
import com.transfer.flash.ui.settings.FlashSettingsPage
import com.transfer.flash.ui.settings.FlashSettingsScreen
import com.transfer.flash.ui.settings.rememberFlashSettingsNavigation
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.FlashThemeLibrary
import com.transfer.flash.ui.theme.rememberFlashMotion
import java.io.File
import javax.swing.SwingUtilities
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertTrue

/** Layout checks and opt-in pictures of the settings page, from sample data. Opens no database and uses no network. */
class FlashSettingsRenderTest {
    private data class Case(
        val name: String,
        val phone: Boolean,
        val width: Int,
        val height: Int,
        val dark: Boolean = false,
        val fontScale: Float = 1f,
        val page: FlashSettingsPage? = null,
    )

    @Test fun renderSettings() {
        val output = System.getenv("FLASH_SETTINGS_RENDER_DIR")
        assumeTrue("Set FLASH_SETTINGS_RENDER_DIR to write the settings pictures", output != null)
        val directory = File(output!!).apply { mkdirs() }
        val catalog = FlashThemeLibrary.catalog(emptyList())
        val model = FlashSettingsModel(
            displayName = "Amara’s phone",
            themePresets = catalog.map { it.name },
            themePresetCatalog = catalog,
            trustedPeerCount = 4,
            receivedFilesBytes = 1_284_000_000L,
            relayAvailable = true,
            appVersion = "2.3.2",
            deviceIdShort = "a1b2c3d4",
            backgroundTransfers = true,
        )
        val enrolled = model.copy(
            isEnterpriseEnrolled = true,
            enterpriseDepartment = "Operations",
            hubRelinkableGroups = 2,
            orgTrustState = FlashHubStatusMath.OrgTrustState.Expired,
            hubStatus = HubStatus(state = HubLinkState.CERT_EXPIRED, hubName = "Acme", hubHost = "hub.acme.test", role = "member"),
        )
        val pages = FlashSettingsPage.entries.flatMap { page ->
            val name = page.name.lowercase()
            listOf(Case("phone-$name", phone = true, width = 390, height = 844, page = page)) +
                if (page == FlashSettingsPage.APP_ICON) emptyList()
                else listOf(Case("desktop-$name", phone = false, width = 1100, height = 760, page = page))
        }
        val cases = listOf(
            Case("phone-list", phone = true, width = 390, height = 844),
            Case("phone-list-dark", phone = true, width = 390, height = 844, dark = true),
            Case("phone-list-large-text", phone = true, width = 390, height = 844, fontScale = 1.6f),
            Case("phone-nearby-dark", phone = true, width = 390, height = 844, dark = true, page = FlashSettingsPage.NEARBY),
            Case("phone-transfers-large-text", phone = true, width = 390, height = 844, fontScale = 1.6f, page = FlashSettingsPage.TRANSFERS),
            Case("phone-narrow-privacy", phone = true, width = 320, height = 640, page = FlashSettingsPage.PRIVACY),
            Case("desktop-dark", phone = false, width = 1100, height = 760, dark = true, page = FlashSettingsPage.NOTIFICATIONS),
        ) + pages
        cases.map { it to model }
            .plus(Case("phone-hub-enrolled", phone = true, width = 390, height = 1100, page = FlashSettingsPage.HUB) to enrolled)
            .plus(Case("phone-list-enrolled", phone = true, width = 390, height = 844) to enrolled)
            .forEach { (case, shown) ->
                render(case, shown) { image ->
                    image.encodeToData()!!.use { File(directory, "${case.name}.png").writeBytes(it.bytes) }
                }
            }
    }

    // ERROR-1164: the row was drawn over the preset list, so it added no height and its editor covered the presets.
    @Test fun newThemeRowHasItsOwnSpace() {
        val catalog = FlashThemeLibrary.catalog(emptyList())
        val model = FlashSettingsModel(themePresets = catalog.map { it.name }, themePresetCatalog = catalog)
        val case = Case("height", phone = true, width = 390, height = 9000, page = FlashSettingsPage.COLOURS)
        fun height(newTheme: Boolean): Int {
            var result = 0
            render(case, model, newTheme) { image ->
                val pixels = image.toComposeImageBitmap().toPixelMap()
                val background = pixels[2, pixels.height - 1]
                result = (pixels.height - 1 downTo 0).first { y -> (0 until pixels.width step 6).any { pixels[it, y] != background } }
            }
            return result
        }
        val added = height(newTheme = true) - height(newTheme = false)
        assertTrue(added >= 48, "the new-theme row must add its own height, added $added")
    }

    private fun render(case: Case, model: FlashSettingsModel, newTheme: Boolean = true, onImage: (org.jetbrains.skia.Image) -> Unit) {
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(case.width, case.height, density = Density(1f, case.fontScale)) {
                FlashTheme(darkTheme = case.dark, motion = rememberFlashMotion(reduceMotion = true)) {
                    Box(Modifier.fillMaxSize().background(FlashTheme.colors.backgroundApp)) {
                        FlashSettingsScreen(
                            model = if (case.phone) model else model.copy(displayName = "Amara’s laptop", showWindowsContextMenu = true, saveLocationLabel = "Downloads/Flash"),
                            navigation = rememberFlashSettingsNavigation(case.page),
                            onNotificationSettingChanged = { _, _ -> },
                            showNotificationMaster = !case.phone,
                            onOpenNotificationSettings = if (case.phone) ({}) else null,
                            showWallpaperColours = case.phone,
                            onThemeModeSelected = {},
                            onHapticsChanged = if (case.phone) ({}) else null,
                            onChromeGlassChanged = {},
                            onUiScaleSelected = if (case.phone) null else ({}),
                            onFolderLayoutChanged = if (case.phone) null else ({}),
                            onMotionPreferenceSelected = {},
                            onChatTextScaleChanged = {},
                            onDoubleTapReactChanged = {},
                            onQuickReactionsChanged = {},
                            onSendByEnterChanged = {},
                            onChatDensityChanged = {},
                            onPowerEffectsChanged = {},
                            onCallsRelayOnlyChanged = {},
                            onSelectThemePreset = {},
                            onImportThemePreset = {},
                            onCreateThemePreset = if (newTheme) ({}) else null,
                            onPickThemeFile = {},
                            onExportThemePreset = {},
                            onOpenEncryption = {},
                            onOpenTrustedPeers = {},
                            onPickSaveLocation = if (case.phone) null else ({}),
                            onOpenBatterySettings = if (case.phone) ({}) else null,
                            onRestartApp = {},
                            onExportLogs = {},
                            onEnrollDevice = {},
                            onDisconnectEnterprise = {},
                            onRetryHub = {},
                            onSetHubContentViaHub = {},
                            onRestoreHubGroups = {},
                            onForgetHubGroups = {},
                            onOpenRadioGateway = {},
                            appIcons = if (case.phone) FlashLauncherIconPresets.all else emptyList(),
                            onSelectAppIcon = if (case.phone) ({}) else null,
                        )
                    }
                }
            }
        }
        var last: org.jetbrains.skia.Image? = null
        try {
            repeat(6) { frame ->
                SwingUtilities.invokeAndWait {
                    last?.close()
                    last = scene.render(frame * 100_000_000L)
                }
            }
            onImage(last!!)
        } finally {
            last?.close()
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }
}
