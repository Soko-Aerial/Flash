@file:OptIn(
    com.transfer.flash.core.common.annotation.FlashInternalApi::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package com.transfer.flash.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.transfer.flash.core.enterprise.HubLinkState
import com.transfer.flash.core.enterprise.HubStatus
import com.transfer.flash.ui.orgs.FlashOrgCardUi
import com.transfer.flash.ui.orgs.FlashOrgSettingsUi
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ADR-409: draws every Settings page off screen, the way each app offers it, and checks that no setting got lost: each one is
 * on its own page, every page can be reached, and using a setting calls the action it is named after.
 */
class FlashSettingsPagesTest {

    private enum class Host { PHONE, PHONE_IN_ORGANISATION, DESKTOP }

    private val calls = mutableListOf<String>()

    private fun modelFor(host: Host) = when (host) {
        Host.PHONE -> FlashSettingsModel(relayAvailable = true, saveLocationLabel = "App storage", notificationsBlocked = true)
        Host.PHONE_IN_ORGANISATION -> FlashSettingsModel(
            relayAvailable = true,
            saveLocationLabel = "App storage",
            isEnterpriseEnrolled = true,
            hubContentViaHub = true,
            hubRelinkableGroups = 2,
            orgTrustState = FlashHubStatusMath.OrgTrustState.Expired,
            hubStatus = HubStatus(state = HubLinkState.CERT_EXPIRED, hubName = "Acme", hubHost = "hub.acme.test", role = "member"),
        )
        Host.DESKTOP -> FlashSettingsModel(
            relayAvailable = true,
            saveLocationLabel = "Downloads/Flash",
            showWindowsContextMenu = true,
            backgroundTransfers = true,
            backgroundTransfersDefault = true,
        )
    }

    /** What each app leaves out, so a setting that disappears by accident fails the test instead of being skipped. */
    private fun notOffered(host: Host): Set<FlashSettingId> = when (host) {
        Host.PHONE -> setOf(
            FlashSettingId.FOLDERS, FlashSettingId.NOTIFY_ALL, FlashSettingId.NOTIFY_ANNOUNCEMENTS,
            FlashSettingId.EXPLORER_MENU, FlashSettingId.INTERFACE_SIZE,
        ) + organisationOnly
        Host.PHONE_IN_ORGANISATION -> setOf(
            FlashSettingId.FOLDERS, FlashSettingId.NOTIFY_ALL, FlashSettingId.NOTIFY_BLOCKED,
            FlashSettingId.EXPLORER_MENU, FlashSettingId.INTERFACE_SIZE,
            FlashSettingId.HUB_REQUEST, FlashSettingId.HUB_JOIN, FlashSettingId.HUB_FIND,
        )
        Host.DESKTOP -> setOf(
            FlashSettingId.NOTIFY_BLOCKED, FlashSettingId.NOTIFY_SOUND, FlashSettingId.NOTIFY_ANNOUNCEMENTS,
            FlashSettingId.SCREEN_OFF, FlashSettingId.WALLPAPER_COLOURS, FlashSettingId.APP_ICON, FlashSettingId.VIBRATION,
            FlashSettingId.HUB_REQUEST, FlashSettingId.HUB_LIST_SERVER, FlashSettingId.EXPORT_LOGS,
        ) + organisationOnly
    }

    private val organisationOnly = setOf(
        FlashSettingId.HUB_NOTICE, FlashSettingId.HUB_CONNECTION, FlashSettingId.HUB_TRUST, FlashSettingId.HUB_DEPARTMENT,
        FlashSettingId.HUB_ROLE, FlashSettingId.HUB_MESSAGES, FlashSettingId.HUB_APPROVALS, FlashSettingId.HUB_GROUPS,
        FlashSettingId.HUB_LEAVE,
    )

    @Composable
    private fun Screen(host: Host, model: FlashSettingsModel, page: FlashSettingsPage?, log: FlashSettingsRenderLog) {
        val phone = host != Host.DESKTOP
        fun note(name: String): (Any?) -> Unit = { calls += "$name=$it" }
        FlashTheme(darkTheme = false, motion = rememberFlashMotion(reduceMotion = false)) {
            CompositionLocalProvider(LocalFlashSettingsRenderLog provides log) {
                FlashSettingsScreen(
                    model = model,
                    navigation = rememberFlashSettingsNavigation(page),
                    onThemeModeSelected = note("theme"),
                    onDynamicAccentChanged = note("wallpaperColours"),
                    onHapticsChanged = if (phone) note("vibration") else null,
                    onLaunchAnimationChanged = note("launchAnimation"),
                    onBackgroundTransfersChanged = note("background"),
                    onAutoDownloadVoiceChanged = note("autoVoice"),
                    onAutoDownloadImageChanged = note("autoImages"),
                    onAutoDownloadVideoChanged = note("autoVideos"),
                    onAutoDownloadFileChanged = note("autoFiles"),
                    onPrioritiseVoiceQualityChanged = note("voiceFirst"),
                    onSmallerVideoForManyChanged = note("smallerVideo"),
                    onCallsRelayOnlyChanged = note("hideIp"),
                    onSelectThemePreset = note("colours"),
                    onImportThemePreset = note("importTheme"),
                    onCreateThemePreset = note("createTheme"),
                    onExportThemePreset = { calls += "exportTheme" },
                    onChromeGlassChanged = note("seeThrough"),
                    onUiScaleSelected = if (phone) null else note("interfaceSize"),
                    onMotionPreferenceSelected = note("animations"),
                    onChatTextScaleChanged = note("textSize"),
                    onDoubleTapReactChanged = note("doubleTap"),
                    onQuickReactionsChanged = note("quickReactions"),
                    onSendByEnterChanged = note("enterKey"),
                    onFolderLayoutChanged = if (phone) null else note("folders"),
                    onPowerEffectsChanged = note("saveEffects"),
                    onChatDensityChanged = note("chatList"),
                    onPerformanceModeSelected = note("performance"),
                    onDiscoveryModeChanged = note("discovery"),
                    onWindowsContextMenuChanged = note("explorerMenu"),
                    onSwarmHelpShareChanged = note("groupHelp"),
                    onSwarmKeepFinishedFilesChanged = note("groupKeep"),
                    onSwarmEnabledChanged = note("groupSharing"),
                    onEditDisplayName = { calls += "editName" },
                    onOpenEncryption = { calls += "encryption" },
                    onOpenTrustedPeers = { calls += "trustedDevices" },
                    onPickSaveLocation = if (phone) null else ({ calls += "saveLocation" }),
                    onOpenBatterySettings = if (phone) ({ calls += "battery" }) else null,
                    onRestartApp = {},
                    onExportLogs = if (phone) ({ calls += "exportLogs" }) else null,
                    onEnrollDevice = note("enrol"),
                    onDisconnectEnterprise = { calls += "leave" },
                    orgJoin = FlashOrgSettingsUi(
                        card = FlashOrgCardUi(FlashOrgCardUi.Kind.WAITING, "Waiting for Acme", null, "acme", null, "Cancel")
                            .takeIf { host == Host.PHONE },
                        cardOrgName = "Acme",
                        cardBusy = false,
                        canFind = !model.isEnterpriseEnrolled,
                    ),
                    onOrgCardAction = {},
                    onFindOrganisation = { calls += "findOrganisation" },
                    orgLogoFiles = { _, _ -> null },
                    masterOverride = if (phone) "" else null,
                    onEditMasterOverride = if (phone) ({ calls += "listServer" }) else null,
                    onLoadApprovals = { emptyList() },
                    onApprove = { true },
                    onSetHubContentViaHub = note("messagesThroughHub"),
                    onAnnouncementNotificationsChanged = note("announcements"),
                    onRestoreHubGroups = {},
                    onForgetHubGroups = {},
                    onOpenRadioGateway = { calls += "radio" },
                    appIcons = if (phone) FlashLauncherIconPresets.all else emptyList(),
                    onSelectAppIcon = if (phone) note("appIcon") else null,
                    onNotificationSettingChanged = { setting, on -> calls += "notify $setting=$on" },
                    showNotificationMaster = !phone,
                    onOpenNotificationSettings = if (phone) ({ calls += "notificationSettings" }) else null,
                    showWallpaperColours = phone,
                )
            }
        }
    }

    private fun <T> draw(content: @Composable () -> Unit, then: (ImageComposeScene) -> T): T {
        // Tall enough for the whole page, narrow enough for one pane.
        val scene = ImageComposeScene(width = 390, height = 4_000, density = Density(1f), content = content)
        return try {
            repeat(3) { scene.render(nanoTime = 1_000_000_000L + it * 50_000_000L).close() }
            then(scene)
        } finally {
            scene.close()
        }
    }

    private fun logOf(host: Host, page: FlashSettingsPage?): FlashSettingsRenderLog {
        val log = FlashSettingsRenderLog()
        draw({ Screen(host, modelFor(host), page, log) }) { }
        return log
    }

    @Test
    fun `no setting is lost and each one is on its own page`() {
        for (host in Host.entries) {
            val drawn = mutableSetOf<FlashSettingId>()
            for (page in listOf(null) + FlashSettingsPage.entries) {
                if (page == FlashSettingsPage.APP_ICON && host == Host.DESKTOP) continue
                val settings = logOf(host, page).settings
                assertEquals(emptyList(), settings.filter { it.page != page }, "$host: on the wrong page $page")
                drawn += settings
            }
            val expected = FlashSettingId.entries.toSet() - notOffered(host)
            assertEquals(emptySet(), expected - drawn, "$host: missing")
            assertEquals(emptySet(), drawn - expected, "$host: not expected here")
        }
        val nowhere = Host.entries.map { notOffered(it) }.reduce { a, b -> a intersect b }
        assertEquals(emptySet(), nowhere, "offered by no app at all")
    }

    @Test
    fun `every page can be reached from the list`() {
        for (host in Host.entries) {
            val reached = mutableSetOf<FlashSettingsPage>()
            val queue = ArrayDeque<FlashSettingsPage?>(listOf(null))
            while (queue.isNotEmpty()) {
                for (link in logOf(host, queue.removeFirst()).links) if (reached.add(link)) queue += link
            }
            val expected = FlashSettingsPage.entries.toSet() -
                if (host == Host.DESKTOP) setOf(FlashSettingsPage.APP_ICON) else emptySet()
            assertEquals(expected, reached, "$host")
        }
    }

    @Test
    fun `using a setting calls the action it is named after`() {
        val everywhere = mapOf(
            FlashSettingId.NAME to "editName",
            FlashSettingId.DOUBLE_TAP to "doubleTap=false",
            FlashSettingId.NOTIFY_MESSAGES to "notify MESSAGES=false",
            FlashSettingId.NOTIFY_MESSAGE_TEXT to "notify MESSAGE_TEXT=false",
            FlashSettingId.NOTIFY_CALLS to "notify CALLS=false",
            FlashSettingId.NOTIFY_TRANSFERS to "notify TRANSFERS=false",
            FlashSettingId.NOTIFY_PAIRING to "notify PAIRING=false",
            FlashSettingId.VOICE_FIRST to "voiceFirst=false",
            FlashSettingId.SMALLER_VIDEO to "smallerVideo=true",
            FlashSettingId.AUTO_VOICE to "autoVoice=false",
            FlashSettingId.AUTO_IMAGES to "autoImages=false",
            FlashSettingId.AUTO_VIDEOS to "autoVideos=true",
            FlashSettingId.AUTO_FILES to "autoFiles=true",
            FlashSettingId.GROUP_SHARING to "groupSharing=false",
            FlashSettingId.GROUP_HELP to "groupHelp=false",
            FlashSettingId.GROUP_KEEP to "groupKeep=false",
            FlashSettingId.VISIBLE to "discovery=GHOST",
            FlashSettingId.RADIO to "radio",
            FlashSettingId.TRUSTED_DEVICES to "trustedDevices",
            FlashSettingId.ENCRYPTION to "encryption",
            FlashSettingId.HIDE_IP to "hideIp=true",
            FlashSettingId.SEE_THROUGH to "seeThrough=false",
            FlashSettingId.LAUNCH_ANIMATION to "launchAnimation=false",
        )
        val phone = mapOf(
            FlashSettingId.NOTIFY_SOUND to "notificationSettings",
            FlashSettingId.BACKGROUND to "background=true",
            FlashSettingId.SCREEN_OFF to "battery",
            FlashSettingId.WALLPAPER_COLOURS to "wallpaperColours=true",
            FlashSettingId.VIBRATION to "vibration=false",
            FlashSettingId.EXPORT_LOGS to "exportLogs",
            FlashSettingId.HUB_LIST_SERVER to "listServer",
        )
        val only = mapOf(
            Host.PHONE to phone + mapOf(
                FlashSettingId.NOTIFY_BLOCKED to "notificationSettings",
                FlashSettingId.HUB_FIND to "findOrganisation",
            ),
            Host.PHONE_IN_ORGANISATION to phone + mapOf(
                FlashSettingId.NOTIFY_ANNOUNCEMENTS to "announcements=false",
                FlashSettingId.HUB_MESSAGES to "messagesThroughHub=false",
            ),
            Host.DESKTOP to mapOf(
                FlashSettingId.NOTIFY_ALL to "notify ALL=false",
                FlashSettingId.BACKGROUND to "background=false",
                FlashSettingId.SAVE_LOCATION to "saveLocation",
                FlashSettingId.EXPLORER_MENU to "explorerMenu=false",
                FlashSettingId.HUB_FIND to "findOrganisation",
            ),
        )
        for (host in Host.entries) {
            for ((id, expected) in everywhere + only.getValue(host)) {
                calls.clear()
                val log = FlashSettingsRenderLog()
                draw({ Screen(host, modelFor(host), id.page, log) }) {
                    val use = log.actions[id]
                    assertTrue(use != null, "$host: $id can't be used")
                    use()
                }
                assertEquals(listOf(expected), calls.toList(), "$host: $id")
            }
        }
    }

    /** Being hidden and how hard to look share one stored value, so the page has to remember the second while hidden. */
    @Test
    fun `a hidden device goes back to the way it was looking for others`() {
        var model by mutableStateOf(modelFor(Host.PHONE).copy(discoveryMode = "ECO"))
        val log = FlashSettingsRenderLog()
        draw({ Screen(Host.PHONE, model, FlashSettingsPage.NEARBY, log) }) { scene ->
            log.actions.getValue(FlashSettingId.VISIBLE)()
            model = model.copy(discoveryMode = "GHOST")
            repeat(3) { scene.render(nanoTime = 2_000_000_000L + it * 50_000_000L).close() }
            log.actions.getValue(FlashSettingId.VISIBLE)()
        }
        assertEquals(listOf("discovery=GHOST", "discovery=ECO"), calls.toList())
    }

    /** The device is no longer in the organisation, so the notice must not depend on being in one. */
    @Test
    fun `a device removed from its organisation still gets the notice`() {
        val removed = modelFor(Host.PHONE).copy(hubStatus = HubStatus(state = HubLinkState.REVOKED, hubName = "Acme"))
        val log = FlashSettingsRenderLog()
        draw({ Screen(Host.PHONE, removed, FlashSettingsPage.HUB, log) }) { }
        assertTrue(FlashSettingId.HUB_NOTICE in log.settings)
        assertTrue(FlashSettingId.HUB_JOIN in log.settings, "joining again must be possible")
    }

    @Test
    fun `a switch that cannot apply does nothing`() {
        val off = modelFor(Host.DESKTOP).copy(notificationsEnabled = false, swarmEnabled = false, relayAvailable = false)
        val log = FlashSettingsRenderLog()
        for (page in listOf(FlashSettingsPage.NOTIFICATIONS, FlashSettingsPage.TRANSFERS, FlashSettingsPage.PRIVACY)) {
            draw({ Screen(Host.DESKTOP, off, page, log) }) { }
        }
        for (id in listOf(
            FlashSettingId.NOTIFY_MESSAGES, FlashSettingId.NOTIFY_CALLS, FlashSettingId.GROUP_HELP, FlashSettingId.GROUP_KEEP,
            FlashSettingId.HIDE_IP,
        )) {
            assertTrue(id in log.settings && id !in log.actions, "$id must be shown but switched off")
        }
        // A stored "on" whose relay has gone can still be turned off, or calls would stay refused.
        draw({ Screen(Host.DESKTOP, off.copy(callsRelayOnly = true), FlashSettingsPage.PRIVACY, log) }) { }
        assertTrue(FlashSettingId.HIDE_IP in log.actions)
    }
}
