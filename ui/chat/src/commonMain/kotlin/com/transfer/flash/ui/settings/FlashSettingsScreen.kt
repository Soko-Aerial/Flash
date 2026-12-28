@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.enterprise.HubLinkState
import com.transfer.flash.ui.adaptive.FlashAdaptiveMath
import com.transfer.flash.ui.adaptive.rememberFlashAdaptiveWindowWidthDp
import com.transfer.flash.ui.chat.FlashChatDensity
import com.transfer.flash.ui.chat.FlashChatTextScale
import com.transfer.flash.ui.chat.FlashConfirmHost
import com.transfer.flash.ui.chat.FlashFolderLayout
import com.transfer.flash.ui.chat.FlashOrgStrings
import com.transfer.flash.ui.chat.FlashQuickReactionsCodec
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.orgs.FlashOrgJoinCopy
import com.transfer.flash.ui.orgs.FlashOrgPendingCard
import com.transfer.flash.ui.radio.FlashRadioCopy
import com.transfer.flash.ui.shims.FlashBackHandler
import com.transfer.flash.ui.theme.FlashChromeGlassMode
import com.transfer.flash.ui.theme.FlashChromeGlassPolicy
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.FlashPowerSaverEffects
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.FlashThemePreset
import com.transfer.flash.ui.theme.FlashThemePresetMath
import com.transfer.flash.ui.theme.flashPressScale
import com.transfer.flash.ui.theme.rememberFlashHaptics
import kotlin.math.roundToInt

enum class FlashThemeMode { System, Light, Dark }

/**
 * Sync status of this device's display name with the organisation Hub.
 *
 * Mirrors `DeviceNameSyncState` from `:core:enterprise` so UI layers can render queue/lock copy
 * without depending on enterprise state-flow internals.
 */
public enum class FlashDeviceNameSyncStatus { IDLE, QUEUED, ADMIN_LOCKED }


data class FlashSettingsModel(
    val displayName: String = "Flash device",
    /** Hub sync status for [displayName]: idle, queued for next Hub contact, or admin-locked. */
    val deviceNameSyncStatus: FlashDeviceNameSyncStatus = FlashDeviceNameSyncStatus.IDLE,
    val themeMode: FlashThemeMode = FlashThemeMode.System,
    val dynamicAccent: Boolean = false,
    /**
     * Task 7a: shareable `.flashtheme` presets offered as chips (built-ins plus the imported
     * preset's own name). Empty on a host that does not offer presets.
     */
    val themePresets: List<String> = emptyList(),
    /** The selected preset name, or null for the Default (authored Flash) palette. */
    val selectedThemePreset: String? = null,
    /**
     * 2026-12-01: the presets behind [themePresets] (built-ins then imported), so each chip can draw a
     * live mini chat preview. Empty keeps label-only chips.
     */
    val themePresetCatalog: List<FlashThemePreset> = emptyList(),
    /** Imported preset names; selecting one offers Delete. Built-ins are never listed here. */
    val deletableThemePresets: Set<String> = emptySet(),
    /**
     * The selected preset that overrides the wallpaper accent (Android picks the preset's colours
     * over Dynamic accent). Non-null shows the Dynamic accent row disabled with the reason instead
     * of a switch that reads ON while nothing happens.
     */
    val dynamicAccentBlockedBy: String? = null,
    /** "See-through chat bars" (ADR-380 amendment 2026-12-01). Default on. */
    val chromeGlass: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val backgroundTransfers: Boolean = false,
    /** What a new install of this app has for [backgroundTransfers]: desktop closes to the tray, Android does not stay on. */
    val backgroundTransfersDefault: Boolean = false,
    /** Notification switches ([FlashNotificationSetting]). All default to on. */
    val notificationsEnabled: Boolean = true,
    val notifyMessages: Boolean = true,
    val notifyMessageText: Boolean = true,
    val notifyCalls: Boolean = true,
    val notifyTransfers: Boolean = true,
    val notifyPairing: Boolean = true,
    /** The operating system blocks every notification from Flash, whatever the switches say. */
    val notificationsBlocked: Boolean = false,
    /** Discovery presence mode: STANDARD (Discoverable), GHOST (Hidden), ECO, BOOST. */
    val discoveryMode: String = "STANDARD",
    /** Whether Windows Explorer context menu ("Send with Flash") is enabled. */
    val windowsContextMenu: Boolean = true,
    val showWindowsContextMenu: Boolean = false,
    // Bug 3: per-MIME auto-download of inbound offers. Defaults: voice + images auto-download
    // (true); videos + files ask before downloading (false).
    val autoDownloadVoice: Boolean = true,
    val autoDownloadImage: Boolean = true,
    val autoDownloadVideo: Boolean = false,
    val autoDownloadFile: Boolean = false,
    /**
     * Whether the OS exempts Flash from battery optimisation (ERROR-031 / D7).
     *
     * On Transsion/Samsung builds this is the difference between the mesh surviving Doze and the
     * process being killed minutes after the screen goes off — and it is also what lets a refused
     * foreground-service promotion be retried at all, since the exemption *is* one of Android 12+'s
     * FGS-start exemptions while a screen-on broadcast is not. Surfaced read-only next to
     * "Keep listening in the background"; tapping the row opens the system prompt.
     */
    val ignoringBatteryOptimizations: Boolean = false,
    /**
     * Spend a congested link on voice before video in a video call (ERROR-031 / D8). Default on.
     *
     * Off restores WebRTC's symmetric treatment of the two streams: video keeps its full share of
     * the bandwidth estimate and nothing steps it down when the audio starts breaking up.
     */
    val prioritiseVoiceQuality: Boolean = true,
    /**
     * "Send smaller video in groups" (ADR-053), default off: in a group video call this device
     * sends its video at 540p to two people and 360p to three or more, to save processor time.
     */
    val smallerVideoForMany: Boolean = false,
    /**
     * Settings → Privacy and security → "Hide my IP address in calls": the user's privacy choice. Forces
     * `IceTransportPolicy.Relay`, and a call is refused when no relay is configured.
     */
    val callsRelayOnly: Boolean = false,
    /**
     * Whether the organisation hub currently offers a TURN relay. The relay row is disabled when it
     * does not, because "calls only through a relay" with nothing to relay through can only refuse.
     */
    val relayAvailable: Boolean = false,
    /**
     * The tier the user pinned, or null for "Auto" — follow [detectedPerformanceMode] (ERROR-033).
     *
     * Null is the default and the normal state: the pin exists for the case auto-detect cannot see,
     * which is the *link* rather than the handset. A phone with the silicon for 1080p still stutters
     * behind a mesh AP that keeps handing it off, and only the person holding it knows that.
     */
    val performanceMode: FlashPerformanceMode? = null,
    /**
     * What auto-detect made of this device's RAM, cores, API level and codec support.
     *
     * Carried even when [performanceMode] pins a tier, because "Auto" has to be able to say which
     * tier it would pick — a segment labelled only "Auto" tells the user nothing about what their
     * device is actually doing.
     */
    val detectedPerformanceMode: FlashPerformanceMode = FlashPerformanceMode.HIGH,
    val trustedPeerCount: Int = 0,
    val saveLocationLabel: String? = null,
    /** Last successful received-files scan. Null means no successful scan is cached yet. */
    val receivedFilesBytes: Long? = null,
    val storageUsageLoading: Boolean = false,
    val storageUsageError: Boolean = false,
    val clearingReceivedFiles: Boolean = false,
    val appVersion: String = "dev",
    val protocolVersion: String = "FLASH_XFER/1",
    val deviceIdShort: String = "00000000",
    /** Help share group files: share received file pieces with other group members. Default TRUE. */
    val swarmHelpShare: Boolean = true,
    /** Keep finished files available for others in the swarm. Default TRUE. */
    val swarmKeepFinishedFiles: Boolean = true,
    /** Group file sharing via swarm transfer (SW-8). Default TRUE since 2026-10-19 (owner decision O-8). */
    val swarmEnabled: Boolean = true,
    /** UI-056 / ADR-080: the handwritten launch animation on a cold start. Default TRUE. */
    val launchAnimation: Boolean = true,
    /** C1: desktop "Interface size" (`ui_scale`); the row shows its nearest [FlashInterfaceScale] step. */
    val uiScale: Float = FlashInterfaceScale.DEFAULT,
    /** C2: "Animations", persisted as `reduce_motion_override` on both hosts. */
    val motionPreference: FlashMotionPreference = FlashMotionPreference.System,
    /** Local chat_text_scale preference. */
    val chatTextScale: FlashChatTextScale = FlashChatTextScale.Normal,
    /** Local double_tap_react preference. */
    val doubleTapReact: Boolean = true,
    /** Local quick_reactions preference. */
    val quickReactions: List<String> = FlashQuickReactionsCodec.defaults,
    /** Local send_by_enter preference. */
    val sendByEnter: FlashEnterMode = FlashEnterMode.Platform,
    /** Temporary restrictions on expensive UI effects (ADR-406). */
    val powerSaverEffects: FlashPowerSaverEffects = FlashPowerSaverEffects.Off,
    /** Null follows the device default, even after a resize. */
    val chatListDensity: FlashChatDensity? = null,
    /** Desktop only. */
    val folderLayout: FlashFolderLayout = FlashFolderLayout.Bar,
    /** Host-resolved form factor and performance default. */
    val defaultChatDensity: FlashChatDensity = FlashChatDensity.Compact,
    /** What the OS reduce-motion setting asks for now, so the C2 row can say when Full overrides it. */
    val systemReduceMotion: Boolean = false,
    val isEnterpriseEnrolled: Boolean = false,
    val enterpriseHubUrl: String? = null,
    val enterpriseDepartment: String? = null,
    val enterpriseRole: String? = null,
    val enterpriseRootFingerprint: String? = null,
    /** Live state of the organisation hub link (CLI-07). Null on a host that has no hub. */
    val hubStatus: com.transfer.flash.core.enterprise.HubStatus? = null,
    /** The user's opt-in to let the hub carry readable chat text (ADR-121). Off by default; never reset by "Reset to defaults". */
    val hubContentViaHub: Boolean = false,
    /** HR7: whether new company/department announcement system notifications are enabled. */
    val announcementNotifications: Boolean = true,
    /** ADR-126: sealing key state and dropped-message counts for the connection details. Null on a host without a hub. */
    val hubSealing: FlashHubSealingUi? = null,
    /** Groups that were linked to this organisation before the last unenrol, restorable after enrolling again. */
    val hubRelinkableGroups: Int = 0,
    /** Plan B Phase B3: The evaluated organisation colleague trust state (null if not enrolled or unsupported). */
    val orgTrustState: FlashHubStatusMath.OrgTrustState? = null,
    /** Radio gateway enabled status (Plan R §1, §6). */
    val radioGatewayEnabled: Boolean = false,
)

/** The stored value of one notification switch. */
fun FlashSettingsModel.notification(setting: FlashNotificationSetting): Boolean = when (setting) {
    FlashNotificationSetting.ALL -> notificationsEnabled
    FlashNotificationSetting.MESSAGES -> notifyMessages
    FlashNotificationSetting.MESSAGE_TEXT -> notifyMessageText
    FlashNotificationSetting.CALLS -> notifyCalls
    FlashNotificationSetting.TRANSFERS -> notifyTransfers
    FlashNotificationSetting.PAIRING -> notifyPairing
}

/** Pure helpers backing the settings page (JVM-testable). */
object FlashSettingsMath {

    /**
     * One-line sync status shown beneath the device display name in Settings (A3.8), or null when
     * no special status applies ([FlashDeviceNameSyncStatus.IDLE]).
     */
    fun deviceNameSyncStatusText(status: FlashDeviceNameSyncStatus): String? = when (status) {
        FlashDeviceNameSyncStatus.IDLE -> null
        FlashDeviceNameSyncStatus.QUEUED -> FlashOrgStrings.DEVICE_NAME_QUEUED
        FlashDeviceNameSyncStatus.ADMIN_LOCKED -> FlashOrgStrings.DEVICE_NAME_ADMIN_LOCKED
    }

    /** True when the user can open the local display-name editor from Settings. */
    fun isDeviceNameEditable(status: FlashDeviceNameSyncStatus): Boolean =
        status != FlashDeviceNameSyncStatus.ADMIN_LOCKED

    /** TalkBack content description for the Settings identity row. */
    fun identityContentDescription(
        name: String,
        syncStatus: FlashDeviceNameSyncStatus = FlashDeviceNameSyncStatus.IDLE,
    ): String {
        val statusText = deviceNameSyncStatusText(syncStatus)
        val suffix = when (syncStatus) {
            FlashDeviceNameSyncStatus.IDLE -> "edit button"
            FlashDeviceNameSyncStatus.QUEUED -> "$statusText, edit button"
            FlashDeviceNameSyncStatus.ADMIN_LOCKED -> "$statusText, locked"
        }
        return "${FlashOrgStrings.DEVICE_NAME_TITLE} $name, $suffix"
    }

    fun themeModeLabel(mode: FlashThemeMode): String = when (mode) {
        FlashThemeMode.System -> "System"
        FlashThemeMode.Light -> "Light"
        FlashThemeMode.Dark -> "Dark"
    }

    /**
     * Resolves the Appearance selection against the OS setting. The host feeds the result to
     * both `FlashTheme(darkTheme = …)` and `FlashMaterialTheme(darkTheme = …)`, which is what
     * makes the Light/Dark segments actually repaint the app.
     */
    fun resolveDarkTheme(mode: FlashThemeMode, systemDark: Boolean): Boolean = when (mode) {
        FlashThemeMode.System -> systemDark
        FlashThemeMode.Light -> false
        FlashThemeMode.Dark -> true
    }

    /**
     * The launch animation row (UI-056). Says when it plays, because "launch" alone does not tell a
     * user that switching back to Flash will not replay it, and says what turning it off gives them.
     */
    fun launchAnimationSubtitle(enabled: Boolean): String =
        if (enabled) {
            "Writes the Flash name when the app starts, not when you switch back to it"
        } else {
            "Flash opens straight away"
        }

    /** The count on the Trusted devices row. */
    fun trustedDevicesValue(count: Int): String = if (count <= 0) "None" else count.toString()

    /**
     * The line under "Keep running in the background" and "Run with the screen off" (ERROR-031 / D7), or null when both are
     * allowed. It names the consequence, because nobody can guess that from a battery setting.
     */
    fun backgroundFooter(background: Boolean, batteryExempt: Boolean): String? =
        if (background && batteryExempt) null else "Android may disconnect Flash until you allow both."

    /** The state of the battery row at a glance, with no jargon. */
    fun batteryExemptionValue(exempt: Boolean): String = if (exempt) "Allowed" else "Not allowed"

    /** The Notifications row of the short list. */
    fun notificationsValue(model: FlashSettingsModel): String {
        val kinds = listOf(model.notifyMessages, model.notifyCalls, model.notifyTransfers, model.notifyPairing)
        return when {
            model.notificationsBlocked || !model.notificationsEnabled || kinds.none { it } -> "Off"
            kinds.all { it } -> "On"
            else -> "Some off"
        }
    }

    /** The Company hub row of the short list, or null when there is nothing to say. [waiting] is a request to join. */
    fun hubValue(state: HubLinkState?, waiting: Boolean): String? = when (state) {
        HubLinkState.ONLINE -> "Connected"
        HubLinkState.CONNECTING, HubLinkState.AUTHENTICATING -> "Connecting"
        HubLinkState.OFFLINE, HubLinkState.DISCONNECTED -> "Offline"
        HubLinkState.CERT_EXPIRING -> "Renew soon"
        HubLinkState.CERT_EXPIRED -> "Access expired"
        HubLinkState.REVOKED -> "Removed"
        HubLinkState.SERVER_MISMATCH -> "Needs a check"
        HubLinkState.NOT_ENROLLED, null -> if (waiting) "Waiting" else null
    }

    /**
     * Explains the calls row (ERROR-031 / D8) in terms of the trade the user is actually making.
     *
     * Both halves have to name *video* as the thing that gives, because the switch's title only
     * mentions voice: a user reading "Prioritise voice quality" cannot tell whether the cost is
     * their video, their battery, or nothing at all.
     */
    fun prioritiseVoiceSubtitle(enabled: Boolean): String =
        if (enabled) {
            "When a call gets choppy, video quality drops first."
        } else {
            "Voice and video share the connection equally."
        }

    /** Explains the "Send smaller video in groups" row (ADR-053): what shrinks, and when. */
    fun smallerVideoForManySubtitle(enabled: Boolean): String =
        if (enabled) {
            "Your video goes to everyone at 360p, which uses less processor power on this device."
        } else {
            "Your video goes to everyone at 540p, or 360p on slower devices."
        }

    /**
     * Explains the "Calls only through a relay" row in the three states the user can actually be in.
     *
     * The unavailable state comes first because it is the one that must not read as a choice: with no
     * TURN server the switch is disabled, and the sentence has to say why and who can fix it rather
     * than leaving a dead control. The enabled state names the benefit (the address is hidden) and
     * the cost (more data), because a user turning it on is trading bandwidth for privacy.
     */
    fun relayOnlySubtitle(enabled: Boolean, relayAvailable: Boolean): String = when {
        // A stored "on" whose relay has gone: the resolver will refuse every call, so the sentence
        // has to say that and tell the person how to get calls back.
        enabled && !relayAvailable ->
            "No relay is configured right now, so calls will be refused. Turn this off to allow direct calls."
        !relayAvailable ->
            "No relay is configured, so calls can only go direct. Ask your hub administrator for a TURN relay."
        enabled -> "Calls go through the relay only, so others cannot see your IP address. They may use more data."
        else -> "Calls may connect directly, which reveals your IP address to the other device."
    }

    /** Labels for the performance choices. Null lets Flash choose (ERROR-033). */
    fun performanceModeLabel(mode: FlashPerformanceMode?): String = when (mode) {
        null -> "Automatic"
        FlashPerformanceMode.ULTRA_LOW -> "Ultra Low"
        FlashPerformanceMode.LOW -> "Low"
        FlashPerformanceMode.MEDIUM -> "Medium"
        FlashPerformanceMode.HIGH -> "High"
    }

    /**
     * Describes the tier that is actually in force, in the three terms the field testing turned on:
     * capture resolution, how often the radio has to wake for voice, and whether the UI animates.
     *
     * Derived from the profile tokens rather than written out per tier, so the row cannot drift away
     * from what the tier does. When nothing is pinned it names the tier auto-detect chose — "Auto"
     * on its own would leave the user unable to tell a misdetected device from a slow link.
     */
    fun performanceModeSubtitle(
        pinned: FlashPerformanceMode?,
        detected: FlashPerformanceMode,
    ): String {
        val effective = pinned ?: detected
        val voiceSummary = when {
            effective.voice.ptimeMs >= 60 && effective.voice.maxBitrateBps <= 12_000 -> "ultra-light voice"
            effective.voice.ptimeMs >= 60 -> "power-saving voice"
            effective.voice.maxBitrateBps >= 30_000 -> "full-quality voice"
            else -> "balanced voice"
        }
        val parts = buildList {
            if (pinned == null) add("Matched to this device: ${performanceModeLabel(effective)}")
            add("video ${effective.video.label}")
            add(voiceSummary)
            if (effective.reduceMotion) add("animations off")
        }
        return parts.joinToString(" · ")
    }

    /** Why "Use wallpaper colours" is paused, or null when it is not. */
    fun wallpaperColoursPaused(blockedBy: String?): String? =
        blockedBy?.let { "Paused while the $it colours are selected. Choose Default to use your wallpaper's." }

    /** The See-through chat bars subtitle, honest about the tier and motion gates. */
    fun chromeGlassSubtitle(
        available: Boolean,
        systemTransparency: Boolean = true,
        mode: FlashChromeGlassMode? = null,
    ): String =
        if (!systemTransparency) {
            FlashCustomizationCopy.CHROME_GLASS_SYSTEM_TRANSPARENCY_OFF
        } else if (available && mode == FlashChromeGlassMode.Blur) {
            FlashCustomizationCopy.CHROME_GLASS_BLURRED
        } else if (available && mode == FlashChromeGlassMode.Tint) {
            FlashCustomizationCopy.CHROME_GLASS_TINTED
        } else if (available) {
            "Let messages show softly behind the chat header and composer"
        } else {
            "Off while animations are reduced or performance mode is low"
        }

    /** True when the host supplies at least one launcher icon preset and a selection handler (Android-only). */
    fun isAppIconPickerAvailable(
        appIcons: List<FlashLauncherIconOption>,
        hasSelectHandler: Boolean,
    ): Boolean = appIcons.isNotEmpty() && hasSelectHandler

    /**
     * True when every preference that "Reset settings" would change is already at its default.
     * Identity (display name), save location, trusted peers and read-only values are never reset.
     * [FlashSettingsModel.windowsContextMenu] only counts where the host shows that row.
     */
    fun isAtDefaults(
        model: FlashSettingsModel,
        showHaptics: Boolean = true,
        showAppIcon: Boolean = false,
        selectedAppIconId: String = FlashLauncherIconPresets.DEFAULT_ID,
    ): Boolean {
        val d = FlashSettingsModel()
        return model.themeMode == d.themeMode &&
            model.selectedThemePreset == d.selectedThemePreset &&
            (!showAppIcon || selectedAppIconId.equals(FlashLauncherIconPresets.DEFAULT_ID, ignoreCase = true)) &&
            model.dynamicAccent == d.dynamicAccent &&
            model.chromeGlass == d.chromeGlass &&
            FlashInterfaceScale.nearestStep(model.uiScale) == d.uiScale &&
            model.motionPreference == d.motionPreference &&
            model.chatTextScale == d.chatTextScale &&
            model.doubleTapReact == d.doubleTapReact &&
            model.quickReactions == d.quickReactions &&
            model.sendByEnter == d.sendByEnter &&
            model.folderLayout == d.folderLayout &&
            model.chatListDensity == d.chatListDensity &&
            (!showHaptics || model.hapticsEnabled == d.hapticsEnabled) &&
            model.launchAnimation == d.launchAnimation &&
            model.backgroundTransfers == model.backgroundTransfersDefault &&
            model.notificationsEnabled == d.notificationsEnabled &&
            model.notifyMessages == d.notifyMessages &&
            model.notifyMessageText == d.notifyMessageText &&
            model.notifyCalls == d.notifyCalls &&
            model.notifyTransfers == d.notifyTransfers &&
            model.notifyPairing == d.notifyPairing &&
            (!model.isEnterpriseEnrolled || model.announcementNotifications == d.announcementNotifications) &&
            model.discoveryMode.equals(d.discoveryMode, ignoreCase = true) &&
            (!model.showWindowsContextMenu || model.windowsContextMenu == d.windowsContextMenu) &&
            model.autoDownloadVoice == d.autoDownloadVoice &&
            model.autoDownloadImage == d.autoDownloadImage &&
            model.autoDownloadVideo == d.autoDownloadVideo &&
            model.autoDownloadFile == d.autoDownloadFile &&
            model.prioritiseVoiceQuality == d.prioritiseVoiceQuality &&
            model.smallerVideoForMany == d.smallerVideoForMany &&
            model.callsRelayOnly == d.callsRelayOnly &&
            model.powerSaverEffects == d.powerSaverEffects &&
            model.performanceMode == d.performanceMode &&
            model.swarmHelpShare == d.swarmHelpShare &&
            model.swarmKeepFinishedFiles == d.swarmKeepFinishedFiles &&
            model.swarmEnabled == d.swarmEnabled
    }

    /** How hard Flash looks for devices. "Hidden" is not one of these: it is the visibility switch above them. */
    val searchModes: List<String> = listOf("STANDARD", "ECO", "BOOST")

    fun isHidden(mode: String): Boolean = mode.equals("GHOST", ignoreCase = true)

    /** The name of a stored discovery mode, short enough for the tray. */
    fun discoveryModeShortLabel(mode: String): String = when (mode.uppercase()) {
        "GHOST" -> "Hidden"
        "ECO" -> "Saving battery"
        "BOOST" -> "Searching harder"
        else -> "Normal"
    }

    fun searchModeLabel(mode: String): String = when (mode.uppercase()) {
        "ECO" -> "Search less to save battery"
        "BOOST" -> "Search harder"
        else -> "Normal"
    }

    fun searchModeHint(mode: String): String? = when (mode.uppercase()) {
        "ECO" -> "Devices can take longer to appear or connect"
        "BOOST" -> "For crowded or weak networks"
        else -> null
    }
}

/**
 * Settings (UI-049, ADR-409, docs/ui/settings-page.md): a short list of nine pages, or, in a wide window, that list beside
 * the open page. [FlashSettingId] is the one list of what exists; a row here, a search result and the tests all come from it.
 */
@Composable
fun FlashSettingsScreen(
    model: FlashSettingsModel,
    onThemeModeSelected: (FlashThemeMode) -> Unit,
    onDynamicAccentChanged: (Boolean) -> Unit = {},
    onHapticsChanged: ((Boolean) -> Unit)? = null,
    /** UI-056: takes effect on the next cold start; the splash of this one has already played. */
    onLaunchAnimationChanged: (Boolean) -> Unit = {},
    onBackgroundTransfersChanged: (Boolean) -> Unit = {},
    onAutoDownloadVoiceChanged: (Boolean) -> Unit = {},
    onAutoDownloadImageChanged: (Boolean) -> Unit = {},
    onAutoDownloadVideoChanged: (Boolean) -> Unit = {},
    onAutoDownloadFileChanged: (Boolean) -> Unit = {},
    onPrioritiseVoiceQualityChanged: (Boolean) -> Unit = {},
    onSmallerVideoForManyChanged: (Boolean) -> Unit = {},
    /**
     * Settings → Privacy and security → "Hide my IP address in calls". Null hides the row; a host that cannot reach
     * a TURN relay passes null so the page never offers a privacy switch that can only refuse calls.
     * [FlashSettingsModel.relayAvailable] carries whether a relay exists (it disables the switch).
     */
    onCallsRelayOnlyChanged: ((Boolean) -> Unit)? = null,
    /**
     * Task 7a: selects a `.flashtheme` preset by name, or null for the Default palette. Null hides
     * the preset chips; a host without persistence leaves the section out entirely.
     */
    onSelectThemePreset: ((String?) -> Unit)? = null,
    /** Receives the pasted or read `.flashtheme` JSON text for validation and storage. */
    onImportThemePreset: ((String) -> Unit)? = null,
    onCreateThemePreset: ((String) -> Unit)? = null,
    /**
     * Task 7a (F6): opens a real file picker (SAF `OpenDocument` on Android, `JFileChooser` on
     * Desktop) and feeds the chosen file through [onImportThemePreset]. Null keeps the dialog
     * paste-only, which is what a host without a picker wants.
     */
    onPickThemeFile: (() -> Unit)? = null,
    /** Writes/shares the current preset as `.flashtheme` JSON. Null hides the Export action. */
    onExportThemePreset: (() -> Unit)? = null,
    /** A quiet line under the chips, e.g. "Accent adjusted for contrast". */
    themePresetNotice: String? = null,
    /** Deletes an imported preset by name. Null hides Delete. */
    onDeleteThemePreset: ((String) -> Unit)? = null,
    /** Settings → Appearance → "See-through chat bars". Null hides the row. */
    onChromeGlassChanged: ((Boolean) -> Unit)? = null,
    /** C1: Settings → Appearance → "Interface size" (desktop). Null hides the row. */
    onUiScaleSelected: ((Float) -> Unit)? = null,
    /** C2: Settings → Appearance → "Animations". Null hides the row. */
    onMotionPreferenceSelected: ((FlashMotionPreference) -> Unit)? = null,
    /** Update message text size on selection. */
    onChatTextScaleChanged: ((FlashChatTextScale) -> Unit)? = null,
    /** Toggle double-tap on message bubbles. */
    onDoubleTapReactChanged: ((Boolean) -> Unit)? = null,
    /** Persist the six ordered quick reactions. */
    onQuickReactionsChanged: ((List<String>) -> Unit)? = null,
    /** A null callback hides the Enter key selector. */
    onSendByEnterChanged: ((FlashEnterMode) -> Unit)? = null,
    onFolderLayoutChanged: ((FlashFolderLayout) -> Unit)? = null,
    onPowerEffectsChanged: ((FlashPowerSaverEffects) -> Unit)? = null,
    onChatDensityChanged: ((FlashChatDensity?) -> Unit)? = null,
    /** Pins a performance tier, or null to hand the choice back to auto-detect (ERROR-033). */
    onPerformanceModeSelected: (FlashPerformanceMode?) -> Unit = {},
    /** Sets the active discovery presence mode (STANDARD, GHOST, ECO, BOOST). */
    onDiscoveryModeChanged: (String) -> Unit = {},
    /** Toggles Windows Explorer context menu integration. */
    onWindowsContextMenuChanged: (Boolean) -> Unit = {},
    onSwarmHelpShareChanged: (Boolean) -> Unit = {},
    onSwarmKeepFinishedFilesChanged: (Boolean) -> Unit = {},
    onSwarmEnabledChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    /** Space the hanging shell bar occupies; content scrolls under it (UI-046). */
    bottomInset: Dp = 0.dp,
    onEditDisplayName: () -> Unit = {},
    onOpenEncryption: (() -> Unit)? = null,
    onOpenTrustedPeers: (() -> Unit)? = null,
    onPickSaveLocation: (() -> Unit)? = null,
    onRefreshStorageUsage: () -> Unit = {},
    onClearReceivedFiles: () -> Unit = {},
    /**
     * Opens the system battery-optimisation prompt (ERROR-031 / D7). Host-side because the
     * `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` intent needs an Activity. Null on non-Android hosts.
     */
    onOpenBatterySettings: (() -> Unit)? = null,
    /**
     * Relaunches the app. Null on a host that cannot (the swarm switch then only says it applies after a restart).
     * Offered right after the swarm switch changes, because the engine reads that setting once when it starts.
     */
    onRestartApp: (() -> Unit)? = null,
    /** Shares Flash's own log file(s). Null hides the row (a host with no persistent log). */
    onExportLogs: (() -> Unit)? = null,
    /** Enrolls device into an enterprise hub using a flash://enroll link. */
    onEnrollDevice: ((String) -> Unit)? = null,
    /** Disconnects/un-enrolls device from enterprise hub. */
    onDisconnectEnterprise: (() -> Unit)? = null,
    /** UI-080: the organisation-join rows (the request's card, "Find an organisation"). Null in a build with no organisation list. */
    orgJoin: com.transfer.flash.ui.orgs.FlashOrgSettingsUi? = null,
    /** The card's button: cancel the waiting request, or dismiss an outcome. */
    onOrgCardAction: (() -> Unit)? = null,
    /** Opens the organisation list. */
    onFindOrganisation: (() -> Unit)? = null,
    /** Finds a cached organisation logo for the card. */
    orgLogoFiles: com.transfer.flash.ui.orgs.FlashOrgLogoFiles? = null,
    /** The debug-only "Organisation list server" row: the override's address, "" for built-in. Null hides it (every release build). */
    masterOverride: String? = null,
    /** Opens the organisation-list server editor. */
    onEditMasterOverride: (() -> Unit)? = null,
    /**
     * Lists the console actions waiting for this phone to approve (ADR-131, FO-14). Null on a host without a hub; the result is
     * null when the hub could not be asked.
     */
    onLoadApprovals: (suspend () -> List<com.transfer.flash.core.enterprise.EnterpriseApproval>?)? = null,
    /** Approves one listed request with this device's key; true when the hub accepted it. */
    onApprove: (suspend (com.transfer.flash.core.enterprise.EnterpriseApproval) -> Boolean)? = null,
    /** Connects to the hub now ("Retry now" on a banner). */
    onRetryHub: (() -> Unit)? = null,
    /** Forgets the "your organisation removed this device" notice. */
    onDismissHubRevoked: (() -> Unit)? = null,
    /** Turns readable chat content through the hub on or off (the disclosure is shown here before it turns on). */
    onSetHubContentViaHub: ((Boolean) -> Unit)? = null,
    /** HR7: enables or mutes announcement notifications in the system tray / shade. */
    onAnnouncementNotificationsChanged: ((Boolean) -> Unit)? = null,
    /** Links the groups remembered from the previous enrolment again. */
    onRestoreHubGroups: (() -> Unit)? = null,
    /** Throws the remembered groups away. */
    onForgetHubGroups: (() -> Unit)? = null,
    /** Live indicator whether enrollment is in progress. */
    isEnrollingDevice: Boolean = false,
    /** Error message to display in the enrollment dialog. */
    enrollDeviceError: String? = null,
    pendingEnrollmentLink: String? = null,
    onEnrollmentLinkHandled: () -> Unit = {},
    onOpenRadioGateway: (() -> Unit)? = null,
    radioGatewayController: com.transfer.flash.ui.radio.RadioGatewayController? = null,
    /**
     * The row backed by [FlashSettingsModel.backgroundTransfers]. Android's wording names what the switch actually does
     * there — hold the foreground service up while the mesh is idle (ADR-232). Windows wires the same model field to
     * close-to-tray, where "the system may still stop it" describes nothing, so the host passes its own words.
     */
    backgroundListenTitle: String = FlashSettingId.BACKGROUND.title,
    backgroundListenSubtitle: String? = null,
    /** False where the system cannot do it, such as a desktop with no notification area. */
    backgroundListenEnabled: Boolean = true,
    /** Visibility flags; null callbacks hide or render read-only by default. */
    showHapticsToggle: Boolean = onHapticsChanged != null,
    showBatteryOptimization: Boolean = onOpenBatterySettings != null,
    showSaveLocation: Boolean = onPickSaveLocation != null || !model.saveLocationLabel.isNullOrBlank(),
    showEncryption: Boolean = onOpenEncryption != null,
    showTrustedPeers: Boolean = onOpenTrustedPeers != null,
    /** Selectable launcher icon presets (Android-only; empty hides the App Icon picker). */
    appIcons: List<FlashLauncherIconOption> = emptyList(),
    /** Currently active launcher icon preset ID (matches [FlashLauncherIconOption.id]). */
    selectedAppIconId: String = FlashLauncherIconPresets.DEFAULT_ID,
    /** Called when the user picks a different launcher icon. Null hides the App Icon picker. */
    onSelectAppIcon: ((String) -> Unit)? = null,
    /** The open page. A host that keeps it can open a page itself and come back to the same place. */
    navigation: FlashSettingsNavigation = rememberFlashSettingsNavigation(),
    /** Stores one notification switch. Null hides them. */
    onNotificationSettingChanged: ((FlashNotificationSetting, Boolean) -> Unit)? = null,
    /** Offers one switch for every notification. Android has its own for the whole app, so only desktop passes true. */
    showNotificationMaster: Boolean = false,
    /** Opens the operating system's notification settings for Flash. Null hides the row. */
    onOpenNotificationSettings: (() -> Unit)? = null,
    /** Offers "Use wallpaper colours". False where the system has no wallpaper palette. */
    showWallpaperColours: Boolean = true,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var showRadioGateway by remember { mutableStateOf(false) }
    // The entry exists only when a host supplied a real controller (or its own opener): a build without a
    // radio backend must never show a screen that plays fake states. Fakes live in demo entry points only.
    val radioGatewayAvailable = com.transfer.flash.ui.radio.FlashRadioMath.isGatewayEntryAvailable(
        hasController = radioGatewayController != null,
        hasOpenHandler = onOpenRadioGateway != null,
    )
    if (showRadioGateway && radioGatewayController != null) {
        com.transfer.flash.ui.radio.FlashRadioGatewayScreen(
            controller = radioGatewayController,
            onBack = { showRadioGateway = false },
            bottomInset = bottomInset,
        )
        return
    }
    var showResetConfirmation by remember { mutableStateOf(false) }
    // Non-null only on a host that can offer the privacy switch; one local so every use below smart-casts.
    val relayOnlyCallback = onCallsRelayOnlyChanged
    var showClearStorageConfirmation by remember { mutableStateOf(false) }
    var showRestartPrompt by remember { mutableStateOf(false) }
    var showEnrollDialog by remember { mutableStateOf(false) }
    var initialEnrollmentLink by remember { mutableStateOf("") }
    var showThemeImportDialog by remember { mutableStateOf(false) }
    LaunchedEffect(pendingEnrollmentLink) {
        val invite = pendingEnrollmentLink ?: return@LaunchedEffect
        initialEnrollmentLink = invite
        showEnrollDialog = true
        onEnrollmentLinkHandled()
    }
    var showDisconnectEnterpriseConfirmation by remember { mutableStateOf(false) }
    var showApprovals by remember { mutableStateOf(false) }
    var showHubDetails by remember { mutableStateOf(false) }
    var showHubContentDisclosure by remember { mutableStateOf(false) }
    val hubStatus = model.hubStatus
    val hubNeedsClock = hubStatus != null && hubStatus.state != com.transfer.flash.core.enterprise.HubLinkState.NOT_ENROLLED
    val hubNow by rememberHubNow(hubNeedsClock)

    androidx.compose.runtime.LaunchedEffect(model.isEnterpriseEnrolled) {
        if (model.isEnterpriseEnrolled) {
            showEnrollDialog = false
            initialEnrollmentLink = ""
        }
    }

    if (showRestartPrompt && onRestartApp != null) {
        RestartForSwarmDialog(
            onRestart = {
                showRestartPrompt = false
                onRestartApp()
            },
            onLater = { showRestartPrompt = false },
        )
    }

    if (showResetConfirmation) {
        ResetDefaultsDialog(
            onConfirm = {
                showResetConfirmation = false
                val d = FlashSettingsModel()
                // Only calls a setter whose value differs, so an untouched preference is never rewritten.
                if (model.themeMode != d.themeMode) onThemeModeSelected(d.themeMode)
                if (
                    FlashSettingsMath.isAppIconPickerAvailable(appIcons, onSelectAppIcon != null) &&
                    !selectedAppIconId.equals(FlashLauncherIconPresets.DEFAULT_ID, ignoreCase = true)
                ) {
                    onSelectAppIcon?.invoke(FlashLauncherIconPresets.DEFAULT_ID)
                }
                if (model.dynamicAccent != d.dynamicAccent) onDynamicAccentChanged(d.dynamicAccent)
                if (model.chromeGlass != d.chromeGlass) onChromeGlassChanged?.invoke(d.chromeGlass)
                if (FlashInterfaceScale.nearestStep(model.uiScale) != d.uiScale) onUiScaleSelected?.invoke(d.uiScale)
                if (model.motionPreference != d.motionPreference) onMotionPreferenceSelected?.invoke(d.motionPreference)
                if (model.chatTextScale != d.chatTextScale) onChatTextScaleChanged?.invoke(d.chatTextScale)
                if (model.doubleTapReact != d.doubleTapReact) onDoubleTapReactChanged?.invoke(d.doubleTapReact)
                if (model.quickReactions != d.quickReactions) onQuickReactionsChanged?.invoke(d.quickReactions)
                if (model.sendByEnter != d.sendByEnter) onSendByEnterChanged?.invoke(d.sendByEnter)
                if (model.folderLayout != FlashFolderLayout.Bar) onFolderLayoutChanged?.invoke(FlashFolderLayout.Bar)
                if (model.chatListDensity != null) onChatDensityChanged?.invoke(null)
                if (model.selectedThemePreset != d.selectedThemePreset) onSelectThemePreset?.invoke(d.selectedThemePreset)
                if (showHapticsToggle && onHapticsChanged != null && model.hapticsEnabled != d.hapticsEnabled) {
                    onHapticsChanged(d.hapticsEnabled)
                }
                if (model.launchAnimation != d.launchAnimation) onLaunchAnimationChanged(d.launchAnimation)
                if (model.backgroundTransfers != model.backgroundTransfersDefault) {
                    onBackgroundTransfersChanged(model.backgroundTransfersDefault)
                }
                if (onNotificationSettingChanged != null) {
                    for (setting in FlashNotificationSetting.entries) {
                        val default = d.notification(setting)
                        if (model.notification(setting) != default) onNotificationSettingChanged(setting, default)
                    }
                }
                if (model.isEnterpriseEnrolled && model.announcementNotifications != d.announcementNotifications) {
                    onAnnouncementNotificationsChanged?.invoke(d.announcementNotifications)
                }
                if (!model.discoveryMode.equals(d.discoveryMode, ignoreCase = true)) onDiscoveryModeChanged(d.discoveryMode)
                if (model.showWindowsContextMenu && model.windowsContextMenu != d.windowsContextMenu) {
                    onWindowsContextMenuChanged(d.windowsContextMenu)
                }
                if (model.autoDownloadVoice != d.autoDownloadVoice) onAutoDownloadVoiceChanged(d.autoDownloadVoice)
                if (model.autoDownloadImage != d.autoDownloadImage) onAutoDownloadImageChanged(d.autoDownloadImage)
                if (model.autoDownloadVideo != d.autoDownloadVideo) onAutoDownloadVideoChanged(d.autoDownloadVideo)
                if (model.autoDownloadFile != d.autoDownloadFile) onAutoDownloadFileChanged(d.autoDownloadFile)
                if (model.prioritiseVoiceQuality != d.prioritiseVoiceQuality) onPrioritiseVoiceQualityChanged(d.prioritiseVoiceQuality)
                if (model.smallerVideoForMany != d.smallerVideoForMany) onSmallerVideoForManyChanged(d.smallerVideoForMany)
                if (relayOnlyCallback != null && model.callsRelayOnly != d.callsRelayOnly) {
                    relayOnlyCallback(d.callsRelayOnly)
                }
                if (model.powerSaverEffects != d.powerSaverEffects) onPowerEffectsChanged?.invoke(d.powerSaverEffects)
                if (model.performanceMode != d.performanceMode) onPerformanceModeSelected(d.performanceMode)
                if (model.swarmHelpShare != d.swarmHelpShare) onSwarmHelpShareChanged(d.swarmHelpShare)
                if (model.swarmKeepFinishedFiles != d.swarmKeepFinishedFiles) onSwarmKeepFinishedFilesChanged(d.swarmKeepFinishedFiles)
                if (model.swarmEnabled != d.swarmEnabled) {
                    onSwarmEnabledChanged(d.swarmEnabled)
                    if (onRestartApp != null) showRestartPrompt = true
                }
            },
            onDismiss = { showResetConfirmation = false },
        )
    }

    if (showClearStorageConfirmation) {
        ClearReceivedFilesDialog(
            totalBytes = model.receivedFilesBytes,
            onConfirm = {
                showClearStorageConfirmation = false
                onClearReceivedFiles()
            },
            onDismiss = { showClearStorageConfirmation = false },
        )
    }

    if (showEnrollDialog) {
        FlashEnrollDialog(
            onDismiss = {
                showEnrollDialog = false
                initialEnrollmentLink = ""
            },
            initialLink = initialEnrollmentLink,
            onEnroll = { link ->
                onEnrollDevice?.invoke(link)
            },
            isEnrolling = isEnrollingDevice,
            enrollError = enrollDeviceError,
        )
    }

    if (showThemeImportDialog && onImportThemePreset != null) {
        ThemeImportDialog(
            onDismiss = { showThemeImportDialog = false },
            onImport = { text ->
                showThemeImportDialog = false
                onImportThemePreset?.invoke(text)
            },
            onPickFile = onPickThemeFile,
        )
    }

    if (showHubDetails && hubStatus != null) {
        FlashHubDetailDialog(status = hubStatus, nowMs = hubNow, onClose = { showHubDetails = false }, sealing = model.hubSealing)
    }
    if (showHubContentDisclosure) {
        FlashHubContentDisclosureDialog(
            onConfirm = {
                showHubContentDisclosure = false
                onSetHubContentViaHub?.invoke(true)
            },
            onCancel = { showHubContentDisclosure = false },
        )
    }

    if (showApprovals && onLoadApprovals != null && onApprove != null) {
        FlashApprovalsDialog(load = onLoadApprovals, approve = onApprove, onDismiss = { showApprovals = false })
    }

    val hubName = hubStatus?.hubName?.takeIf { it.isNotBlank() }
    if (showDisconnectEnterpriseConfirmation && onDisconnectEnterprise != null) {
        LeaveHubDialog(
            hubName = hubName,
            onConfirm = {
                showDisconnectEnterpriseConfirmation = false
                onDisconnectEnterprise()
            },
            onDismiss = { showDisconnectEnterpriseConfirmation = false },
        )
    }

    val hubBanner = hubStatus?.let { FlashHubStatusMath.banner(it, hubNow) }
        ?: model.orgTrustState?.let { FlashHubStatusMath.orgTrustBanner(it) }
    val showRelinkOffer = model.isEnterpriseEnrolled && model.hubRelinkableGroups > 0 && onRestoreHubGroups != null && onForgetHubGroups != null
    val orgCard = orgJoin?.card?.takeIf { onOrgCardAction != null && orgLogoFiles != null }
    val offers = FlashSettingsOffers(
        textSize = onChatTextScaleChanged != null,
        chatList = onChatDensityChanged != null,
        folders = onFolderLayoutChanged != null,
        enterKey = onSendByEnterChanged != null,
        quickReactions = onQuickReactionsChanged != null,
        doubleTap = onDoubleTapReactChanged != null,
        notifications = onNotificationSettingChanged != null,
        notificationMaster = showNotificationMaster,
        notificationSound = onOpenNotificationSettings != null,
        announcements = onAnnouncementNotificationsChanged != null,
        saveLocation = showSaveLocation,
        screenOff = showBatteryOptimization && onOpenBatterySettings != null,
        radio = radioGatewayAvailable,
        trustedDevices = showTrustedPeers,
        encryption = showEncryption && onOpenEncryption != null,
        hideIp = relayOnlyCallback != null,
        hubNotice = hubBanner != null,
        hubRequest = orgCard != null,
        hubMessages = onSetHubContentViaHub != null,
        hubApprovals = onLoadApprovals != null && onApprove != null,
        hubGroups = showRelinkOffer,
        hubFind = orgJoin?.canFind == true && onFindOrganisation != null,
        hubListServer = masterOverride != null && onEditMasterOverride != null,
        colours = onSelectThemePreset != null,
        wallpaperColours = showWallpaperColours,
        appIcon = FlashSettingsMath.isAppIconPickerAvailable(appIcons, hasSelectHandler = onSelectAppIcon != null),
        interfaceSize = onUiScaleSelected != null,
        animations = onMotionPreferenceSelected != null,
        seeThrough = onChromeGlassChanged != null,
        vibration = showHapticsToggle && onHapticsChanged != null,
        saveEffects = onPowerEffectsChanged != null,
        exportLogs = onExportLogs != null,
    )
    val visible = remember(model, offers) { FlashSettingsSearch.visible(model, offers) }
    fun shows(vararg ids: FlashSettingId): Boolean = ids.any { it in visible }

    val results = remember(query, visible, hubBanner, orgCard) {
        FlashSettingsSearch.find(
            query = query,
            visible = visible,
            // Words only the running app knows.
            extra = mapOf(
                FlashSettingId.NAME to
                    listOfNotNull(model.displayName, FlashSettingsMath.deviceNameSyncStatusText(model.deviceNameSyncStatus)),
                FlashSettingId.SAVE_LOCATION to listOfNotNull(model.saveLocationLabel),
                FlashSettingId.BACKGROUND to listOfNotNull(backgroundListenTitle, backgroundListenSubtitle),
                FlashSettingId.APP_ICON to appIcons.map { it.label },
                FlashSettingId.COLOURS to model.themePresets,
                FlashSettingId.HUB_NOTICE to listOfNotNull(hubBanner?.title, hubBanner?.body),
                FlashSettingId.HUB_REQUEST to listOfNotNull(orgCard?.title, orgCard?.line),
                FlashSettingId.HUB_CONNECTION to
                    listOfNotNull(hubName, model.enterpriseHubUrl, model.enterpriseRootFingerprint),
                FlashSettingId.HUB_LEAVE to listOfNotNull(hubName),
                FlashSettingId.HUB_DEPARTMENT to listOfNotNull(model.enterpriseDepartment),
                FlashSettingId.HUB_ROLE to listOfNotNull(model.enterpriseRole),
                FlashSettingId.VERSION to listOf(model.appVersion),
                FlashSettingId.PROTOCOL to listOf(model.protocolVersion),
                FlashSettingId.DEVICE_ID to listOf(model.deviceIdShort.take(8)),
            ),
        )
    }

    // The mode to go back to when the device becomes visible again. "Hidden" and the search effort share one stored value.
    var lastSearchMode by rememberSaveable { mutableStateOf("STANDARD") }
    val hidden = FlashSettingsMath.isHidden(model.discoveryMode)
    LaunchedEffect(model.discoveryMode) {
        if (!FlashSettingsMath.isHidden(model.discoveryMode)) lastSearchMode = model.discoveryMode.uppercase()
    }

    LaunchedEffect(Unit) {
        // The host does not measure received files at start-up (OPT-O01-02), so the short list asks once for its figure.
        if (model.receivedFilesBytes == null && !model.storageUsageLoading) onRefreshStorageUsage()
    }

    val pageContent: @Composable (FlashSettingsPage) -> Unit = { page ->
        when (page) {
            FlashSettingsPage.CHATS -> {
                if (shows(FlashSettingId.CHAT_TEXT_SIZE, FlashSettingId.CHAT_LIST, FlashSettingId.FOLDERS)) {
                    SettingsGroup(label = "Reading") {
                        if (shows(FlashSettingId.CHAT_TEXT_SIZE)) {
                            SettingsRow(
                                id = null,
                                title = FlashSettingsPage.TEXT_SIZE.title,
                                value = "${model.chatTextScale.percent}%",
                                opens = FlashSettingsPage.TEXT_SIZE,
                                onClick = { navigation.open(FlashSettingsPage.TEXT_SIZE) },
                            )
                        }
                        if (onChatDensityChanged != null) {
                            SettingsChoiceRow(
                                id = FlashSettingId.CHAT_LIST,
                                options = FlashChatDensity.entries,
                                selected = model.chatListDensity ?: model.defaultChatDensity,
                                labelFor = { it.name },
                                hintFor = {
                                    when (it) {
                                        FlashChatDensity.Compact -> "One line of each message"
                                        FlashChatDensity.Comfortable -> "Up to two lines, with the sender's name in groups"
                                    }
                                },
                                onSelected = onChatDensityChanged,
                            )
                        }
                        if (onFolderLayoutChanged != null) {
                            SettingsChoiceRow(
                                id = FlashSettingId.FOLDERS,
                                options = FlashFolderLayout.entries,
                                selected = model.folderLayout,
                                labelFor = { it.label },
                                explain = "The side rail switches to the top bar in narrow windows.",
                                onSelected = onFolderLayoutChanged,
                            )
                        }
                    }
                }
                if (onSendByEnterChanged != null) {
                    SettingsGroup(label = "Writing", footer = "Shift+Enter always adds a line.") {
                        SettingsChoiceRow(
                            id = FlashSettingId.ENTER_KEY,
                            options = FlashEnterMode.entries,
                            selected = model.sendByEnter,
                            labelFor = { it.label },
                            explain = "When Enter adds a line, Ctrl+Enter sends.",
                            onSelected = onSendByEnterChanged,
                        )
                    }
                }
                if (shows(FlashSettingId.QUICK_REACTIONS, FlashSettingId.DOUBLE_TAP)) {
                    SettingsGroup(label = "Reactions") {
                        if (shows(FlashSettingId.QUICK_REACTIONS)) {
                            SettingsRow(
                                id = null,
                                title = FlashSettingsPage.QUICK_REACTIONS.title,
                                value = "${model.quickReactions.size} emoji",
                                opens = FlashSettingsPage.QUICK_REACTIONS,
                                onClick = { navigation.open(FlashSettingsPage.QUICK_REACTIONS) },
                            )
                        }
                        if (onDoubleTapReactChanged != null) {
                            SettingsSwitchRow(
                                id = FlashSettingId.DOUBLE_TAP,
                                checked = model.doubleTapReact,
                                onCheckedChange = onDoubleTapReactChanged,
                            )
                        }
                    }
                }
            }

            FlashSettingsPage.TEXT_SIZE -> if (onChatTextScaleChanged != null) {
                SettingRendered(FlashSettingId.CHAT_TEXT_SIZE)
                FlashMessageTextPreview(model.chatTextScale)
                SettingsGroup(modifier = Modifier.selectableGroup(), footer = "Applies to messages, captions and replies.") {
                    FlashChatTextScale.entries.forEach { scale ->
                        SettingsRadioRow(
                            title = "${scale.percent}%",
                            selected = scale == model.chatTextScale,
                            onSelect = { if (scale != model.chatTextScale) onChatTextScaleChanged(scale) },
                        )
                    }
                }
            }

            FlashSettingsPage.QUICK_REACTIONS -> if (onQuickReactionsChanged != null) {
                SettingRendered(FlashSettingId.QUICK_REACTIONS)
                SettingsGroup {
                    SettingsGroupBlock { FlashQuickReactionEditor(model.quickReactions, onQuickReactionsChanged) }
                }
            }

            FlashSettingsPage.NOTIFICATIONS -> {
                if (shows(FlashSettingId.NOTIFY_BLOCKED)) {
                    SettingsGroup(footer = "Your system blocks every notification from Flash, so the choices below do nothing yet.") {
                        SettingsRow(
                            id = FlashSettingId.NOTIFY_BLOCKED,
                            title = FlashSettingId.NOTIFY_BLOCKED.title,
                            onClick = onOpenNotificationSettings,
                        )
                    }
                }
                val change = onNotificationSettingChanged
                val on = model.notificationsEnabled || !showNotificationMaster
                if (change != null && shows(FlashSettingId.NOTIFY_ALL)) {
                    SettingsGroup {
                        SettingsSwitchRow(
                            id = FlashSettingId.NOTIFY_ALL,
                            checked = model.notificationsEnabled,
                            onCheckedChange = { change(FlashNotificationSetting.ALL, it) },
                        )
                    }
                }
                if (change != null) {
                    SettingsGroup {
                        SettingsSwitchRow(
                            id = FlashSettingId.NOTIFY_MESSAGES,
                            checked = model.notifyMessages,
                            enabled = on,
                            onCheckedChange = { change(FlashNotificationSetting.MESSAGES, it) },
                        )
                        SettingsSwitchRow(
                            id = FlashSettingId.NOTIFY_MESSAGE_TEXT,
                            subtitle = "Off shows only who it is from",
                            checked = model.notifyMessageText,
                            enabled = on && model.notifyMessages,
                            onCheckedChange = { change(FlashNotificationSetting.MESSAGE_TEXT, it) },
                        )
                    }
                }
                if (change != null || shows(FlashSettingId.NOTIFY_ANNOUNCEMENTS)) {
                    SettingsGroup(label = "Also notify me about") {
                        if (change != null) {
                            SettingsSwitchRow(
                                id = FlashSettingId.NOTIFY_CALLS,
                                subtitle = if (model.notifyCalls) null else "Calls ring only while Flash is open",
                                checked = model.notifyCalls,
                                enabled = on,
                                onCheckedChange = { change(FlashNotificationSetting.CALLS, it) },
                            )
                            SettingsSwitchRow(
                                id = FlashSettingId.NOTIFY_TRANSFERS,
                                subtitle = if (model.notifyTransfers) null else "Open Flash to accept files that need your OK",
                                checked = model.notifyTransfers,
                                enabled = on,
                                onCheckedChange = { change(FlashNotificationSetting.TRANSFERS, it) },
                            )
                            SettingsSwitchRow(
                                id = FlashSettingId.NOTIFY_PAIRING,
                                subtitle = if (model.notifyPairing) null else "Open Flash to answer them",
                                checked = model.notifyPairing,
                                enabled = on,
                                onCheckedChange = { change(FlashNotificationSetting.PAIRING, it) },
                            )
                        }
                        if (onAnnouncementNotificationsChanged != null && model.isEnterpriseEnrolled) {
                            SettingsSwitchRow(
                                id = FlashSettingId.NOTIFY_ANNOUNCEMENTS,
                                subtitle = "Shows only the title",
                                checked = model.announcementNotifications,
                                enabled = on,
                                onCheckedChange = onAnnouncementNotificationsChanged,
                            )
                        }
                    }
                }
                if (shows(FlashSettingId.NOTIFY_SOUND)) {
                    SettingsGroup(footer = "Opens your system's settings for Flash, where each kind has its own sound.") {
                        SettingsRow(
                            id = FlashSettingId.NOTIFY_SOUND,
                            title = FlashSettingId.NOTIFY_SOUND.title,
                            onClick = onOpenNotificationSettings,
                        )
                    }
                }
            }

            FlashSettingsPage.CALLS -> {
                SettingsGroup(footer = FlashSettingsMath.prioritiseVoiceSubtitle(model.prioritiseVoiceQuality)) {
                    SettingsSwitchRow(
                        id = FlashSettingId.VOICE_FIRST,
                        checked = model.prioritiseVoiceQuality,
                        onCheckedChange = onPrioritiseVoiceQualityChanged,
                    )
                }
                SettingsGroup(footer = FlashSettingsMath.smallerVideoForManySubtitle(model.smallerVideoForMany)) {
                    SettingsSwitchRow(
                        id = FlashSettingId.SMALLER_VIDEO,
                        checked = model.smallerVideoForMany,
                        onCheckedChange = onSmallerVideoForManyChanged,
                    )
                }
            }

            FlashSettingsPage.TRANSFERS -> {
                SettingsGroup {
                    if (shows(FlashSettingId.SAVE_LOCATION)) {
                        SettingsRow(
                            id = FlashSettingId.SAVE_LOCATION,
                            title = FlashSettingId.SAVE_LOCATION.title,
                            subtitle = model.saveLocationLabel?.takeIf { it.isNotBlank() } ?: "Choose where received files go",
                            onClick = onPickSaveLocation,
                        )
                    }
                    SettingsRow(
                        id = null,
                        title = FlashSettingsPage.RECEIVED_FILES.title,
                        value = model.receivedFilesBytes?.let(FlashStorageMath::formatBytes),
                        opens = FlashSettingsPage.RECEIVED_FILES,
                        onClick = { navigation.open(FlashSettingsPage.RECEIVED_FILES) },
                    )
                }
                SettingsGroup(
                    label = "Download automatically",
                    footer = "Only from devices you trust. You'll be asked before anything else is downloaded.",
                ) {
                    SettingsSwitchRow(
                        id = FlashSettingId.AUTO_VOICE,
                        title = "Voice messages",
                        checked = model.autoDownloadVoice,
                        onCheckedChange = onAutoDownloadVoiceChanged,
                    )
                    SettingsSwitchRow(
                        id = FlashSettingId.AUTO_IMAGES,
                        title = "Images",
                        checked = model.autoDownloadImage,
                        onCheckedChange = onAutoDownloadImageChanged,
                    )
                    SettingsSwitchRow(
                        id = FlashSettingId.AUTO_VIDEOS,
                        title = "Videos",
                        checked = model.autoDownloadVideo,
                        onCheckedChange = onAutoDownloadVideoChanged,
                    )
                    SettingsSwitchRow(
                        id = FlashSettingId.AUTO_FILES,
                        title = "Other files",
                        checked = model.autoDownloadFile,
                        onCheckedChange = onAutoDownloadFileChanged,
                    )
                }
                SettingsGroup(
                    label = "Groups",
                    footer = "People in a group fetch pieces from each other, so large files arrive sooner. " +
                        "Turning this on or off takes effect after Flash restarts.",
                ) {
                    SettingsSwitchRow(
                        id = FlashSettingId.GROUP_SHARING,
                        badge = "Beta",
                        checked = model.swarmEnabled,
                        onCheckedChange = {
                            onSwarmEnabledChanged(it)
                            if (onRestartApp != null) showRestartPrompt = true
                        },
                    )
                    SettingsSwitchRow(
                        id = FlashSettingId.GROUP_HELP,
                        subtitle = "Pass on pieces this device already has",
                        checked = model.swarmHelpShare,
                        enabled = model.swarmEnabled,
                        onCheckedChange = onSwarmHelpShareChanged,
                    )
                    SettingsSwitchRow(
                        id = FlashSettingId.GROUP_KEEP,
                        subtitle = "For members who come online later",
                        checked = model.swarmKeepFinishedFiles,
                        enabled = model.swarmEnabled && model.swarmHelpShare,
                        onCheckedChange = onSwarmKeepFinishedFilesChanged,
                    )
                }
                if (model.showWindowsContextMenu) {
                    SettingsGroup(label = "This computer", footer = "Right-click any file or folder to send it.") {
                        SettingsSwitchRow(
                            id = FlashSettingId.EXPLORER_MENU,
                            checked = model.windowsContextMenu,
                            onCheckedChange = onWindowsContextMenuChanged,
                        )
                    }
                }
            }

            FlashSettingsPage.RECEIVED_FILES -> {
                SettingRendered(FlashSettingId.RECEIVED_FILES)
                LaunchedEffect(Unit) { onRefreshStorageUsage() }
                val busy = model.storageUsageLoading || model.clearingReceivedFiles
                SettingsGroup {
                    SettingsRow(
                        id = null,
                        title = "On this device",
                        subtitle = FlashStorageMath.usageSummary(
                            totalBytes = model.receivedFilesBytes,
                            isLoading = model.storageUsageLoading,
                            hasError = model.storageUsageError,
                        ),
                        onClick = null,
                        trailing = if (busy) {
                            { FlashSettingsSpinner(size = FlashDimensions.iconMd, tint = FlashTheme.colors.accentFill) }
                        } else {
                            null
                        },
                    )
                    SettingsRow(id = null, title = "Check again", enabled = !busy, chevron = false, onClick = onRefreshStorageUsage)
                }
                SettingsGroup(footer = "Deletes every file Flash has received on this device. This can't be undone.") {
                    SettingsRow(
                        id = null,
                        title = "Clear received files",
                        danger = true,
                        enabled = FlashStorageMath.canClearReceivedFiles(
                            totalBytes = model.receivedFilesBytes,
                            isLoading = model.storageUsageLoading,
                            hasError = model.storageUsageError,
                            isClearing = model.clearingReceivedFiles,
                        ),
                        onClick = { showClearStorageConfirmation = true },
                    )
                }
            }

            FlashSettingsPage.NEARBY -> {
                SettingsGroup(footer = "When off, you can see other devices but they can't see this one.") {
                    SettingsSwitchRow(
                        id = FlashSettingId.VISIBLE,
                        checked = !hidden,
                        onCheckedChange = { onDiscoveryModeChanged(if (it) lastSearchMode else "GHOST") },
                    )
                }
                SettingsGroup(
                    modifier = Modifier.selectableGroup(),
                    label = FlashSettingId.LOOKING.title,
                    footer = if (hidden) "Make this device visible to change how it looks for others." else null,
                ) {
                    SettingRendered(FlashSettingId.LOOKING)
                    val current = if (hidden) lastSearchMode else model.discoveryMode.uppercase()
                    FlashSettingsMath.searchModes.forEach { mode ->
                        SettingsRadioRow(
                            title = FlashSettingsMath.searchModeLabel(mode),
                            subtitle = FlashSettingsMath.searchModeHint(mode),
                            selected = mode == current,
                            enabled = !hidden,
                            onSelect = { if (mode != current) onDiscoveryModeChanged(mode) },
                        )
                    }
                }
                SettingsGroup(
                    label = "When Flash is closed",
                    footer = if (shows(FlashSettingId.SCREEN_OFF)) {
                        FlashSettingsMath.backgroundFooter(model.backgroundTransfers, model.ignoringBatteryOptimizations)
                    } else {
                        null
                    },
                ) {
                    SettingsSwitchRow(
                        id = FlashSettingId.BACKGROUND,
                        title = backgroundListenTitle,
                        subtitle = backgroundListenSubtitle,
                        checked = model.backgroundTransfers && backgroundListenEnabled,
                        enabled = backgroundListenEnabled,
                        onCheckedChange = onBackgroundTransfersChanged,
                    )
                    if (shows(FlashSettingId.SCREEN_OFF)) {
                        SettingsRow(
                            id = FlashSettingId.SCREEN_OFF,
                            title = FlashSettingId.SCREEN_OFF.title,
                            value = FlashSettingsMath.batteryExemptionValue(model.ignoringBatteryOptimizations),
                            onClick = onOpenBatterySettings,
                        )
                    }
                }
                if (radioGatewayAvailable) {
                    SettingsGroup(label = "Without a network") {
                        SettingsRow(
                            id = FlashSettingId.RADIO,
                            title = FlashSettingId.RADIO.title,
                            badge = "Beta",
                            value = if (model.radioGatewayEnabled) FlashRadioCopy.VALUE_ON else FlashRadioCopy.VALUE_OFF,
                            onClick = {
                                if (onOpenRadioGateway != null) {
                                    onOpenRadioGateway()
                                } else {
                                    showRadioGateway = radioGatewayController != null
                                }
                            },
                        )
                    }
                }
            }

            FlashSettingsPage.PRIVACY -> {
                if (shows(FlashSettingId.TRUSTED_DEVICES, FlashSettingId.ENCRYPTION)) {
                    SettingsGroup {
                        if (shows(FlashSettingId.TRUSTED_DEVICES)) {
                            SettingsRow(
                                id = FlashSettingId.TRUSTED_DEVICES,
                                title = FlashSettingId.TRUSTED_DEVICES.title,
                                value = FlashSettingsMath.trustedDevicesValue(model.trustedPeerCount),
                                onClick = onOpenTrustedPeers,
                            )
                        }
                        if (shows(FlashSettingId.ENCRYPTION)) {
                            SettingsRow(
                                id = FlashSettingId.ENCRYPTION,
                                title = FlashSettingId.ENCRYPTION.title,
                                onClick = onOpenEncryption,
                            )
                        }
                    }
                }
                if (relayOnlyCallback != null) {
                    SettingsGroup(
                        label = "Calls",
                        footer = FlashSettingsMath.relayOnlySubtitle(
                            enabled = model.callsRelayOnly,
                            relayAvailable = model.relayAvailable,
                        ),
                    ) {
                        SettingsSwitchRow(
                            id = FlashSettingId.HIDE_IP,
                            // The stored value is shown as it is: a stale "true" whose relay has gone
                            // must still be turnable OFF, or the only escape is Reset.
                            checked = model.callsRelayOnly,
                            enabled = model.relayAvailable || model.callsRelayOnly,
                            onCheckedChange = relayOnlyCallback,
                        )
                    }
                }
                SettingsGroup(label = "This device", footer = "Tells this device apart from others with the same name.") {
                    SettingsRow(
                        id = FlashSettingId.DEVICE_ID,
                        title = FlashSettingId.DEVICE_ID.title,
                        value = model.deviceIdShort.take(8),
                        onClick = null,
                    )
                }
            }

            FlashSettingsPage.HUB -> {
                if (hubBanner != null) {
                    SettingRendered(FlashSettingId.HUB_NOTICE)
                    FlashHubBannerCard(
                        banner = hubBanner,
                        onPrimary = {
                            when (hubBanner.primary) {
                                FlashHubBannerAction.RETRY_NOW -> onRetryHub?.invoke()
                                FlashHubBannerAction.RE_ENROL -> {
                                    onDismissHubRevoked?.invoke()
                                    showEnrollDialog = true
                                }
                                FlashHubBannerAction.DISMISS -> onDismissHubRevoked?.invoke()
                                FlashHubBannerAction.NONE -> Unit
                            }
                        },
                        onDismiss = { onDismissHubRevoked?.invoke() },
                    )
                }
                if (orgCard != null) {
                    SettingRendered(FlashSettingId.HUB_REQUEST)
                    FlashOrgPendingCard(
                        card = orgCard,
                        orgName = orgJoin?.cardOrgName.orEmpty(),
                        onAction = onOrgCardAction!!,
                        logoFiles = orgLogoFiles!!,
                        busy = orgJoin?.cardBusy == true,
                        margin = 0.dp,
                    )
                }
                if (model.isEnterpriseEnrolled) {
                    if (showRelinkOffer) {
                        SettingRendered(FlashSettingId.HUB_GROUPS)
                        FlashHubRelinkOffer(count = model.hubRelinkableGroups, onRestore = onRestoreHubGroups!!, onForget = onForgetHubGroups!!)
                    }
                    SettingsGroup {
                        if (hubStatus != null) {
                            FlashHubStatusRow(status = hubStatus, nowMs = hubNow)
                        } else {
                            SettingsRow(
                                id = FlashSettingId.HUB_CONNECTION,
                                title = "Organisation hub",
                                subtitle = model.enterpriseHubUrl?.takeIf { it.isNotBlank() },
                                onClick = null,
                            )
                        }
                        if (model.orgTrustState != null) FlashOrgTrustStatusRow(state = model.orgTrustState)
                        SettingsRow(
                            id = FlashSettingId.HUB_DEPARTMENT,
                            title = FlashSettingId.HUB_DEPARTMENT.title,
                            value = model.enterpriseDepartment?.takeIf { it.isNotBlank() } ?: "None",
                            onClick = null,
                        )
                        SettingsRow(
                            id = FlashSettingId.HUB_ROLE,
                            title = FlashSettingId.HUB_ROLE.title,
                            value = model.enterpriseRole?.takeIf { it.isNotBlank() } ?: "Member",
                            onClick = null,
                        )
                    }
                    if (onSetHubContentViaHub != null) {
                        SettingsGroup(footer = FlashHubStatusMath.CONTENT_VIA_HUB_SUBTITLE) {
                            SettingsSwitchRow(
                                id = FlashSettingId.HUB_MESSAGES,
                                checked = model.hubContentViaHub,
                                onCheckedChange = { next ->
                                    if (next) showHubContentDisclosure = true else onSetHubContentViaHub(false)
                                },
                                // Turning this on only asks for confirmation, so the switch must not move until
                                // the setting really changed: a cancelled disclosure would otherwise leave it
                                // on while messages still do not go through the hub.
                                optimistic = false,
                            )
                        }
                    }
                    if (shows(FlashSettingId.HUB_APPROVALS) || hubStatus != null) {
                        SettingsGroup {
                            if (shows(FlashSettingId.HUB_APPROVALS)) {
                                SettingsRow(
                                    id = FlashSettingId.HUB_APPROVALS,
                                    title = FlashSettingId.HUB_APPROVALS.title,
                                    subtitle = "For administrators who chose this device as their approver",
                                    onClick = { showApprovals = true },
                                )
                            }
                            if (hubStatus != null) {
                                SettingsRow(id = null, title = "Connection details", onClick = { showHubDetails = true })
                            }
                        }
                    }
                    SettingsGroup(footer = "Stops messages through the hub and removes your work certificate from this device.") {
                        SettingsRow(
                            id = FlashSettingId.HUB_LEAVE,
                            title = "Leave ${hubName ?: "the company hub"}",
                            danger = true,
                            enabled = onDisconnectEnterprise != null,
                            onClick = { showDisconnectEnterpriseConfirmation = true },
                        )
                    }
                } else {
                    SettingsGroup {
                        SettingsRow(
                            id = FlashSettingId.HUB_JOIN,
                            title = FlashSettingId.HUB_JOIN.title,
                            subtitle = "Your administrator can send you one",
                            onClick = { showEnrollDialog = true },
                        )
                        if (shows(FlashSettingId.HUB_FIND)) {
                            SettingsRow(
                                id = FlashSettingId.HUB_FIND,
                                title = FlashSettingId.HUB_FIND.title,
                                subtitle = FlashOrgJoinCopy.SETTINGS_FIND_ORG_SUB,
                                onClick = onFindOrganisation,
                            )
                        }
                    }
                }
                if (shows(FlashSettingId.HUB_LIST_SERVER)) {
                    SettingsGroup(footer = FlashOrgJoinCopy.SETTINGS_MASTER_NOTE) {
                        SettingsRow(
                            id = FlashSettingId.HUB_LIST_SERVER,
                            title = FlashSettingId.HUB_LIST_SERVER.title,
                            value = masterOverride.orEmpty().ifEmpty { FlashOrgJoinCopy.SETTINGS_MASTER_BUILTIN },
                            onClick = onEditMasterOverride,
                        )
                    }
                }
            }

            FlashSettingsPage.APPEARANCE -> {
                SettingRendered(FlashSettingId.THEME)
                ThemeModeSegmented(selected = model.themeMode, onSelected = onThemeModeSelected)
                if (shows(
                        FlashSettingId.COLOURS,
                        FlashSettingId.WALLPAPER_COLOURS,
                        FlashSettingId.APP_ICON,
                        FlashSettingId.INTERFACE_SIZE,
                    )
                ) {
                    SettingsGroup {
                        if (shows(FlashSettingId.COLOURS)) {
                            SettingsRow(
                                id = null,
                                title = FlashSettingsPage.COLOURS.title,
                                value = model.selectedThemePreset ?: "Default",
                                opens = FlashSettingsPage.COLOURS,
                                onClick = { navigation.open(FlashSettingsPage.COLOURS) },
                            )
                        }
                        if (showWallpaperColours) {
                            SettingsSwitchRow(
                                id = FlashSettingId.WALLPAPER_COLOURS,
                                subtitle = FlashSettingsMath.wallpaperColoursPaused(model.dynamicAccentBlockedBy),
                                // 2026-12-01: selected colours win over the wallpaper's, so the switch shows what is
                                // really applied and is disabled with the reason.
                                checked = model.dynamicAccent && model.dynamicAccentBlockedBy == null,
                                enabled = model.dynamicAccentBlockedBy == null,
                                onCheckedChange = onDynamicAccentChanged,
                            )
                        }
                        if (shows(FlashSettingId.APP_ICON)) {
                            SettingsRow(
                                id = null,
                                title = FlashSettingsPage.APP_ICON.title,
                                value = appIcons.firstOrNull { it.id.equals(selectedAppIconId, ignoreCase = true) }?.label,
                                opens = FlashSettingsPage.APP_ICON,
                                onClick = { navigation.open(FlashSettingsPage.APP_ICON) },
                            )
                        }
                        if (onUiScaleSelected != null) {
                            SettingsChoiceRow(
                                id = FlashSettingId.INTERFACE_SIZE,
                                options = FlashInterfaceScale.STEPS,
                                selected = FlashInterfaceScale.nearestStep(model.uiScale),
                                labelFor = FlashInterfaceScale::label,
                                explain = FlashCustomizationCopy.INTERFACE_SIZE_SUBTITLE,
                                onSelected = onUiScaleSelected,
                            )
                        }
                    }
                }
                SettingsGroup(label = "Effects") {
                    if (onMotionPreferenceSelected != null) {
                        val tier = model.performanceMode ?: model.detectedPerformanceMode
                        val locked = FlashCustomizationCopy.motionLockedByTier(tier)
                        SettingsChoiceRow(
                            id = FlashSettingId.ANIMATIONS,
                            options = FlashMotionPreference.entries,
                            selected = model.motionPreference,
                            labelFor = FlashCustomizationCopy::motionLabel,
                            subtitle = if (locked) FlashCustomizationCopy.ANIMATIONS_TIER_LOCKED else null,
                            hintFor = { FlashCustomizationCopy.motionSubtitle(it, tier, model.systemReduceMotion) },
                            enabled = !locked,
                            onSelected = onMotionPreferenceSelected,
                        )
                    }
                    if (onChromeGlassChanged != null) {
                        val systemTransparency = FlashTheme.systemTransparency
                        val glassAvailable = FlashChromeGlassPolicy.available(
                            minimalChrome = FlashTheme.minimalChrome,
                            ultraLowUi = FlashTheme.ultraLowUi,
                            reduceMotion = FlashTheme.motion.reduceMotion,
                            systemTransparency = systemTransparency,
                        )
                        val glassMode = FlashChromeGlassPolicy.mode(
                            minimalChrome = FlashTheme.minimalChrome,
                            ultraLowUi = FlashTheme.ultraLowUi,
                            reduceMotion = FlashTheme.motion.reduceMotion,
                            userEnabled = true,
                            systemTransparency = systemTransparency,
                            blurCapability = FlashTheme.blurCapability,
                            highTier = FlashTheme.highTier,
                        )
                        SettingsSwitchRow(
                            id = FlashSettingId.SEE_THROUGH,
                            subtitle = FlashSettingsMath.chromeGlassSubtitle(glassAvailable, systemTransparency, glassMode),
                            checked = model.chromeGlass && glassAvailable,
                            enabled = glassAvailable,
                            onCheckedChange = onChromeGlassChanged,
                        )
                    }
                    if (onHapticsChanged != null && showHapticsToggle) {
                        SettingsSwitchRow(
                            id = FlashSettingId.VIBRATION,
                            checked = model.hapticsEnabled,
                            onCheckedChange = onHapticsChanged,
                        )
                    }
                    SettingsSwitchRow(
                        id = FlashSettingId.LAUNCH_ANIMATION,
                        subtitle = FlashSettingsMath.launchAnimationSubtitle(model.launchAnimation),
                        checked = model.launchAnimation,
                        onCheckedChange = onLaunchAnimationChanged,
                    )
                }
                SettingsGroup(label = "Speed and battery") {
                    if (onPowerEffectsChanged != null) {
                        SettingsChoiceRow(
                            id = FlashSettingId.SAVE_EFFECTS,
                            options = FlashPowerSaverEffects.entries,
                            selected = model.powerSaverEffects,
                            labelFor = { it.label },
                            subtitle = if (FlashTheme.powerEffects.saving) "Saving now" else null,
                            explain = "Reduces motion and visual effects. Below 15% stays on until the battery rises above 20%.",
                            onSelected = onPowerEffectsChanged,
                        )
                    }
                    SettingsChoiceRow(
                        id = FlashSettingId.PERFORMANCE,
                        options = listOf(null) + FlashPerformanceMode.entries,
                        selected = model.performanceMode,
                        labelFor = FlashSettingsMath::performanceModeLabel,
                        hintFor = { FlashSettingsMath.performanceModeSubtitle(pinned = it, detected = model.detectedPerformanceMode) },
                        onSelected = onPerformanceModeSelected,
                    )
                }
            }

            FlashSettingsPage.COLOURS -> if (onSelectThemePreset != null) {
                SettingRendered(FlashSettingId.COLOURS)
                SettingsGroup {
                    SettingsGroupBlock {
                        ThemePresetCard(
                            presets = model.themePresets,
                            catalog = model.themePresetCatalog,
                            selected = model.selectedThemePreset,
                            onSelect = onSelectThemePreset,
                            onDelete = onDeleteThemePreset?.takeIf {
                                model.selectedThemePreset != null &&
                                    model.selectedThemePreset in model.deletableThemePresets
                            },
                            onImport = if (onImportThemePreset != null) {
                                { showThemeImportDialog = true }
                            } else {
                                null
                            },
                            onExport = onExportThemePreset,
                            notice = themePresetNotice,
                        )
                    }
                    if (onCreateThemePreset != null) {
                        SettingsGroupBlock { FlashColourEditor(model.themePresetCatalog, onCreateThemePreset) }
                    }
                }
            }

            FlashSettingsPage.APP_ICON -> if (onSelectAppIcon != null) {
                SettingRendered(FlashSettingId.APP_ICON)
                SettingsGroup {
                    SettingsGroupBlock {
                        AppIconPicker(icons = appIcons, selectedId = selectedAppIconId, onSelected = onSelectAppIcon)
                    }
                }
            }

            FlashSettingsPage.HELP -> {
                if (onExportLogs != null) {
                    SettingsGroup(footer = "Sends Flash's recent log to someone you choose. It holds no message text or keys.") {
                        SettingsRow(id = FlashSettingId.EXPORT_LOGS, title = FlashSettingId.EXPORT_LOGS.title, onClick = onExportLogs)
                    }
                }
                SettingsGroup(label = "About") {
                    SettingsRow(
                        id = FlashSettingId.VERSION,
                        title = FlashSettingId.VERSION.title,
                        value = model.appVersion,
                        onClick = null,
                    )
                    SettingsRow(
                        id = FlashSettingId.PROTOCOL,
                        title = FlashSettingId.PROTOCOL.title,
                        value = model.protocolVersion,
                        onClick = null,
                    )
                }
                val atDefaults = FlashSettingsMath.isAtDefaults(
                    model,
                    showHaptics = shows(FlashSettingId.VIBRATION),
                    showAppIcon = shows(FlashSettingId.APP_ICON),
                    selectedAppIconId = selectedAppIconId,
                )
                SettingsGroup(
                    footer = if (atDefaults) {
                        "Every setting is as Flash first came."
                    } else {
                        "Your chats, files and trusted devices stay as they are."
                    },
                ) {
                    SettingsRow(
                        id = FlashSettingId.RESET,
                        title = FlashSettingId.RESET.title,
                        danger = true,
                        enabled = !atDefaults,
                        onClick = { showResetConfirmation = true },
                    )
                }
            }
        }
    }

    // ── The short list, the open page, and how they sit together ────────────────────────────────────────────────
    val twoPane = FlashAdaptiveMath.isTwoPaneAllowed(
        FlashAdaptiveMath.windowSizeForWidth(rememberFlashAdaptiveWindowWidthDp()),
    )
    val topPages = FlashSettingsPage.entries.filter { page -> page.parent == null && visible.any { it.page?.top == page } }
    // A page whose settings the app stopped offering (left the hub, say) falls back to the list.
    val open = navigation.page?.takeIf { page -> visible.any { it.page == page || it.page?.top == page } }
    val pageStates = rememberSaveableStateHolder()

    FlashBackHandler(enabled = (open != null && navigation.canGoBack(twoPane)) || query.isNotEmpty()) {
        if (open != null && navigation.canGoBack(twoPane)) navigation.back() else query = ""
    }

    val index: @Composable (Modifier, FlashSettingsPage?) -> Unit = { indexModifier, selected ->
        SettingsIndex(
            model = model,
            pages = topPages,
            valueFor = { page ->
                when (page) {
                    FlashSettingsPage.NOTIFICATIONS ->
                        if (onNotificationSettingChanged != null) FlashSettingsMath.notificationsValue(model) else null
                    FlashSettingsPage.TRANSFERS -> model.receivedFilesBytes?.let(FlashStorageMath::formatBytes)
                    FlashSettingsPage.NEARBY -> if (hidden) "Hidden" else "Visible"
                    FlashSettingsPage.HUB -> FlashSettingsMath.hubValue(hubStatus?.state, waiting = orgCard != null)
                    FlashSettingsPage.APPEARANCE -> FlashSettingsMath.themeModeLabel(model.themeMode)
                    else -> null
                }
            },
            hubProblem = hubStatus != null && FlashHubStatusMath.dot(hubStatus) == FlashHubDot.BAD,
            query = query,
            onQueryChange = { query = it },
            results = results,
            selected = selected,
            asPane = twoPane,
            listState = listState,
            bottomInset = bottomInset,
            onEditName = onEditDisplayName,
            onOpenPage = { page ->
                pageStates.removeState(page.name)
                navigation.open(page)
            },
            onOpenSetting = { id ->
                val target = id.page
                if (target == null) {
                    if (FlashSettingsMath.isDeviceNameEditable(model.deviceNameSyncStatus)) onEditDisplayName()
                } else {
                    pageStates.removeState(target.name)
                    navigation.openSetting(id)
                }
            },
            modifier = indexModifier,
        )
    }
    val pageView: @Composable (FlashSettingsPage, Modifier) -> Unit = { page, pageModifier ->
        pageStates.SaveableStateProvider(page.name) {
            SettingsPageView(
                page = page,
                onBack = if (twoPane && page.parent == null) null else navigation::back,
                asPane = twoPane,
                bottomInset = bottomInset,
                modifier = pageModifier,
            ) { pageContent(page) }
        }
    }

    CompositionLocalProvider(LocalFlashSettingsPage provides FlashSettingsPageScope(navigation, bottomInset)) {
        val root = modifier.fillMaxSize().background(FlashTheme.colors.backgroundApp).statusBarsPadding()
        if (twoPane) {
            val shown = open ?: topPages.first()
            Row(root) {
                index(Modifier.width(SettingsPaneWidth).fillMaxHeight(), shown.top)
                Box(Modifier.width(FlashDimensions.borderHairline).fillMaxHeight().background(FlashTheme.colors.borderSubtle))
                Box(Modifier.weight(1f).fillMaxHeight()) { key(shown) { pageView(shown, Modifier.fillMaxSize()) } }
            }
        } else {
            val motion = FlashTheme.motion
            val still = motion.reduceMotion || FlashTheme.ultraLowUi
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            AnimatedContent(
                targetState = open,
                modifier = root,
                transitionSpec = {
                    when {
                        still -> EnterTransition.None togetherWith ExitTransition.None
                        settingsDepth(targetState) > settingsDepth(initialState) ->
                            motion.screenPushEnter(rtl) togetherWith motion.screenPushExit(rtl)
                        else -> motion.screenPopEnter(rtl) togetherWith motion.screenPopExit(rtl)
                    }
                },
                label = "settingsPage",
            ) { page ->
                if (page == null) index(Modifier.fillMaxSize(), null) else pageView(page, Modifier.fillMaxSize())
            }
        }
    }
}

private val SettingsPaneWidth = 300.dp
private val SettingsMaxWidth = 640.dp
private val SettingsPaneMaxWidth = 560.dp

private fun settingsDepth(page: FlashSettingsPage?): Int = if (page == null) 0 else if (page.parent == null) 1 else 2

/** As wide as the screen up to [max], then centred, so a switch never sits a whole window away from its label. */
private fun Modifier.settingsColumn(max: Dp): Modifier =
    fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = max).fillMaxWidth()

private fun settingsIcon(page: FlashSettingsPage): FlashIconSpec = when (page.top) {
    FlashSettingsPage.CHATS -> FlashIcons.Chat
    FlashSettingsPage.NOTIFICATIONS -> FlashIcons.Announcement
    FlashSettingsPage.CALLS -> FlashIcons.Call
    FlashSettingsPage.TRANSFERS -> FlashIcons.Transfer
    FlashSettingsPage.NEARBY -> FlashIcons.Nearby
    FlashSettingsPage.PRIVACY -> FlashIcons.Encryption
    FlashSettingsPage.HUB -> FlashIcons.Hub
    FlashSettingsPage.APPEARANCE -> FlashIcons.Sliders
    else -> FlashIcons.Device
}

/** The three cards of the short list: what you use Flash for, who can reach you, and the app itself. */
private val SettingsIndexGroups = listOf(
    listOf(FlashSettingsPage.CHATS, FlashSettingsPage.NOTIFICATIONS, FlashSettingsPage.CALLS, FlashSettingsPage.TRANSFERS),
    listOf(FlashSettingsPage.NEARBY, FlashSettingsPage.PRIVACY, FlashSettingsPage.HUB),
    listOf(FlashSettingsPage.APPEARANCE, FlashSettingsPage.HELP),
)

@Composable
private fun SettingsIndex(
    model: FlashSettingsModel,
    pages: List<FlashSettingsPage>,
    valueFor: (FlashSettingsPage) -> String?,
    hubProblem: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    results: FlashSettingsResults,
    /** The page open beside the list. Null when the list is the whole screen. */
    selected: FlashSettingsPage?,
    asPane: Boolean,
    listState: LazyListState,
    bottomInset: Dp,
    onEditName: () -> Unit,
    onOpenPage: (FlashSettingsPage) -> Unit,
    onOpenSetting: (FlashSettingId) -> Unit,
    modifier: Modifier,
) {
    val colors = FlashTheme.colors
    val side = if (asPane) FlashSpacing.space12 else FlashSpacing.space16
    val column = Modifier.settingsColumn(SettingsMaxWidth)
    LazyColumn(
        modifier = if (asPane) modifier.background(colors.backgroundSurface) else modifier,
        state = listState,
        contentPadding = PaddingValues(
            start = side,
            end = side,
            top = if (asPane) FlashSpacing.space20 else FlashSpacing.space16,
            bottom = FlashSpacing.space16 + bottomInset,
        ),
        verticalArrangement = Arrangement.spacedBy(if (asPane) FlashSpacing.space8 else FlashSpacing.space16),
    ) {
        item(key = "header", contentType = "header") {
            FlashText(
                text = "Settings",
                style = FlashTheme.typography.display,
                color = colors.textPrimary,
                modifier = column.then(if (asPane) Modifier.padding(horizontal = FlashSpacing.space12) else Modifier).semantics { heading() },
            )
        }
        item(key = "search", contentType = "search") {
            Box(column) { SettingsSearchField(query = query, onQueryChange = onQueryChange) }
        }
        if (query.isNotBlank()) {
            if (results.isEmpty) {
                item(key = "no-results", contentType = "no_results") {
                    FlashText(
                        text = "No settings match “${query.trim()}”",
                        style = FlashTheme.typography.bodyDefault,
                        color = colors.textSecondary,
                        modifier = column.padding(FlashSpacing.space16),
                    )
                }
            }
            if (results.pages.isNotEmpty()) {
                item(key = "result-pages", contentType = "results") {
                    SettingsGroup(column) {
                        results.pages.forEach { page ->
                            SettingsRow(id = null, title = page.title, icon = settingsIcon(page), onClick = { onOpenPage(page) })
                        }
                    }
                }
            }
            if (results.settings.isNotEmpty()) {
                item(key = "result-settings", contentType = "results") {
                    SettingsGroup(column) {
                        results.settings.forEach { id ->
                            SettingsRow(
                                id = null,
                                title = id.title,
                                subtitle = id.page?.top?.title ?: "Your profile",
                                icon = id.page?.let(::settingsIcon) ?: FlashIcons.Edit,
                                onClick = { onOpenSetting(id) },
                            )
                        }
                    }
                }
            }
            return@LazyColumn
        }
        item(key = "identity", contentType = "identity") {
            Box(column) {
                IdentityRow(
                    name = model.displayName,
                    syncStatus = model.deviceNameSyncStatus,
                    onEdit = onEditName,
                )
            }
        }
        if (asPane) {
            items(pages, key = { it.name }, contentType = { "page" }) { page ->
                SettingsPaneRow(
                    title = page.title,
                    icon = settingsIcon(page),
                    value = valueFor(page).takeIf { page == FlashSettingsPage.HUB && hubProblem },
                    selected = page == selected,
                    onClick = { onOpenPage(page) },
                )
            }
        } else {
            SettingsIndexGroups.forEachIndexed { index, group ->
                val shown = group.filter { it in pages }
                if (shown.isNotEmpty()) {
                    item(key = "group-$index", contentType = "group") {
                        SettingsGroup(column) {
                            shown.forEach { page ->
                                SettingsRow(
                                    id = null,
                                    title = page.title,
                                    icon = settingsIcon(page),
                                    value = valueFor(page),
                                    valueIsProblem = page == FlashSettingsPage.HUB && hubProblem,
                                    opens = page,
                                    onClick = { onOpenPage(page) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One page in the list beside the open one. */
@Composable
private fun SettingsPaneRow(title: String, icon: FlashIconSpec, value: String?, selected: Boolean, onClick: () -> Unit) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(FlashShapes.button)
            .background(if (selected) colors.accentPrimary.copy(alpha = 0.12f) else Color.Transparent)
            .settingsInk(source)
            .selectable(
                selected = selected,
                interactionSource = source,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .heightIn(min = FlashSpacing.space44)
            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
    ) {
        FlashIcon(
            icon = icon,
            tint = if (selected) colors.textLink else colors.textSecondary,
            size = FlashSpacing.space20,
            contentDescription = null,
        )
        FlashText(
            text = title,
            style = if (selected) type.bodyEmphasis else type.bodyDefault,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (value != null) FlashText(text = value, style = type.captionDefault, color = colors.textError)
    }
}

/** A page: its name (with the way back, where there is one) above its scrolling groups. */
@Composable
private fun SettingsPageView(
    page: FlashSettingsPage,
    onBack: (() -> Unit)?,
    asPane: Boolean,
    bottomInset: Dp,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val colors = FlashTheme.colors
    val max = if (asPane) SettingsPaneMaxWidth else SettingsMaxWidth
    val side = if (asPane) FlashSpacing.space24 else FlashSpacing.space16
    Column(modifier.background(colors.backgroundApp)) {
        Row(
            modifier = Modifier
                .padding(start = side, end = side, top = if (asPane) FlashSpacing.space16 else FlashSpacing.space4)
                .settingsColumn(max)
                .heightIn(min = FlashDimensions.minTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                val source = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        // The arrow itself lines up with the cards; its touch area reaches into the margin.
                        .offset(x = -FlashSpacing.space12)
                        .size(FlashDimensions.minTouchTarget)
                        .clip(CircleShape)
                        .settingsInk(source)
                        .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onBack)
                        .semantics { contentDescription = "Back" },
                    contentAlignment = Alignment.Center,
                ) {
                    FlashIcon(icon = FlashIcons.Back, tint = colors.textPrimary, size = FlashDimensions.iconMd, contentDescription = null)
                }
            }
            FlashText(
                text = page.title,
                style = FlashTheme.typography.headingLarge,
                color = colors.textPrimary,
                modifier = Modifier
                    .weight(1f)
                    // Room around a name that needs two lines at a large text size.
                    .padding(start = if (onBack == null) FlashSpacing.space16 else 0.dp, top = FlashSpacing.space8, bottom = FlashSpacing.space8)
                    .semantics { heading() },
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = side, end = side, top = FlashSpacing.space8, bottom = FlashSpacing.space24 + bottomInset)
                .settingsColumn(max),
            verticalArrangement = Arrangement.spacedBy(FlashSpacing.space20),
        ) { content() }
    }
}

@Composable
private fun IdentityRow(
    name: String,
    syncStatus: FlashDeviceNameSyncStatus,
    onEdit: () -> Unit,
) {
    val colors = FlashTheme.colors
    val source = remember { MutableInteractionSource() }
    val editable = FlashSettingsMath.isDeviceNameEditable(syncStatus)
    val statusText = FlashSettingsMath.deviceNameSyncStatusText(syncStatus)
    val description = FlashSettingsMath.identityContentDescription(name, syncStatus)
    SettingRendered(FlashSettingId.NAME, onEdit.takeIf { editable })
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FlashShapes.radius20))
            .background(colors.backgroundSurface)
            .then(
                if (editable) {
                    Modifier.settingsInk(source).clickable(
                        interactionSource = source,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "Edit name",
                        onClick = onEdit,
                    )
                } else {
                    Modifier
                },
            )
            .heightIn(min = 80.dp)
            .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space12)
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space14),
    ) {
        Box(
            Modifier
                .size(FlashDimensions.avatarLg)
                .clip(CircleShape)
                .background(colors.accentFill.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            FlashText(
                text = name.take(1).uppercase().ifBlank { "?" },
                style = FlashTheme.typography.headingSmall,
                color = colors.textLink,
            )
        }
        Column(Modifier.weight(1f)) {
            FlashText(text = name, style = FlashTheme.typography.bodyEmphasis, color = colors.textPrimary)
            FlashText(
                text = statusText ?: FlashOrgStrings.DEVICE_NAME_SUBTITLE,
                style = FlashTheme.typography.captionDefault,
                color = if (syncStatus == FlashDeviceNameSyncStatus.QUEUED) colors.textLink else colors.textSecondary,
            )
        }
        FlashIcon(
            icon = if (editable) FlashIcons.Edit else FlashIcons.Encryption,
            tint = colors.textSecondary,
            size = FlashDimensions.iconSm,
            contentDescription = null,
        )
    }
}

@Composable
private fun ThemeModeSegmented(
    selected: FlashThemeMode,
    onSelected: (FlashThemeMode) -> Unit,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val haptics = rememberFlashHaptics()
    val modes = FlashThemeMode.entries
    val selectedIndex = modes.indexOf(selected).coerceAtLeast(0)

    // Read the animated slot index inside layout { } so the slide is a single-pass
    // placement pass only — no subcomposition and no recomposition per frame.
    val indicatorSlot = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = motion.springSnappySpec(),
        label = "flashThemeSegment",
    )

    Box(
        Modifier
            .fillMaxWidth()
            .height(SegmentTrackHeight)
            .clip(SegmentTrackShape)
            .background(colors.backgroundSurface)
            .selectableGroup(),
    ) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val segCount = modes.size.coerceAtLeast(1)
                    val segmentWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth / segCount else 0
                    val pad4Px = FlashSpacing.space4.roundToPx()
                    val pad8Px = FlashSpacing.space8.roundToPx()
                    val indicatorWidth = (segmentWidthPx - pad8Px).coerceAtLeast(0)
                    val indicatorHeight = (constraints.maxHeight - pad8Px).coerceAtLeast(0)
                    val placeable = measurable.measure(Constraints.fixed(indicatorWidth, indicatorHeight))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val x = pad4Px + (segmentWidthPx * indicatorSlot.value).roundToInt()
                        placeable.placeRelative(x, pad4Px)
                    }
                }
                .clip(FlashShapes.button)
                .background(colors.accentFill),
        )
        Row(Modifier.fillMaxSize()) {
            modes.forEach { mode ->
                val label = FlashSettingsMath.themeModeLabel(mode)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .selectable(
                            selected = mode == selected,
                            role = Role.RadioButton,
                            onClick = {
                                if (mode != selected) {
                                    haptics(FlashHaptic.Tick)
                                    onSelected(mode)
                                }
                            },
                        )
                        .semantics { contentDescription = "$label theme" },
                    contentAlignment = Alignment.Center,
                ) {
                    FlashText(
                        text = label,
                        style = FlashTheme.typography.captionEmphasis,
                        color = if (mode == selected) colors.onAccentFill else colors.textSecondary,
                    )
                }
            }
        }
    }
}

private val SegmentTrackHeight = 52.dp
private val SegmentTrackShape = RoundedCornerShape(FlashShapes.radius16)

/**
 * Task 7a: one accent-preset picker. "Default" means the authored Flash palette; every other chip
 * is a built-in or imported `.flashtheme` name. Import/Export/Delete are optional so a host that
 * cannot persist presets never shows a dead control.
 *
 * 2026-12-01 (docs/ui/chat-customization-pack.md, revision 2): each chip carries a live mini chat
 * preview drawn from the preset's own resolved palette, and the selection ring grows with a spring
 * (it snaps under reduced motion and the low tiers).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ThemePresetCard(
    presets: List<String>,
    catalog: List<FlashThemePreset>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onDelete: ((String) -> Unit)?,
    onImport: (() -> Unit)?,
    onExport: (() -> Unit)?,
    notice: String?,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val haptics = rememberFlashHaptics()
    val dark = FlashTheme.isDark
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashText(
            text = "Changes the accent. Backgrounds and text keep Flash's own colours.",
            style = typography.captionDefault,
            color = colors.textSecondary,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
            verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
        ) {
            val defaultPreview = remember(dark, catalog.isEmpty()) {
                if (catalog.isEmpty()) null else if (dark) FlashColors.dark() else FlashColors.light()
            }
            ThemePresetChip(
                label = "Default",
                preview = defaultPreview,
                isSelected = selected == null,
                onClick = {
                    haptics(FlashHaptic.Tick)
                    onSelect(null)
                },
            )
            presets.forEach { name ->
                val isSelected = name == selected
                val preset = catalog.firstOrNull { it.name == name }
                val preview = remember(preset, dark) { preset?.let { FlashThemePresetMath.apply(it, dark) } }
                ThemePresetChip(
                    label = name,
                    preview = preview,
                    isSelected = isSelected,
                    onClick = {
                        haptics(FlashHaptic.Tick)
                        onSelect(name)
                    },
                )
            }
        }
        val deletable = if (onDelete != null) selected else null
        if (onImport != null || onExport != null || deletable != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onImport != null) {
                    FlashSettingsTextButton(label = "Import", color = colors.textLink, onClick = onImport)
                }
                if (onExport != null) {
                    FlashSettingsTextButton(label = "Export", color = colors.textLink, onClick = onExport)
                }
                if (deletable != null && onDelete != null) {
                    FlashSettingsTextButton(
                        label = "Delete",
                        color = colors.textLink,
                        onClick = {
                            haptics(FlashHaptic.Tick)
                            onDelete(deletable)
                        },
                    )
                }
            }
        }
        if (notice != null) {
            FlashText(text = notice, style = typography.metadataDefault, color = colors.textTertiary)
        }
    }
}

@Composable
private fun ThemePresetChip(label: String, preview: FlashColors?, isSelected: Boolean, onClick: () -> Unit) {
    val colors = FlashTheme.colors
    val instant = FlashTheme.motion.reduceMotion || FlashTheme.minimalChrome || FlashTheme.ultraLowUi
    // The ring is the one animated property: a gentle spring on select, a snap when motion is off.
    val ringWidth by animateDpAsState(
        targetValue = if (isSelected) 2.dp else FlashDimensions.borderHairline,
        animationSpec = if (instant) {
            androidx.compose.animation.core.snap()
        } else {
            androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 500f)
        },
        label = "themePresetRing",
    )
    Box(
        modifier = Modifier
            // Matches AppIconPicker: a chip is a selection control, so it gets the project's
            // minimum touch target and the selectable semantics (radio, not a plain button).
            .heightIn(min = FlashDimensions.minTouchTarget)
            .clip(FlashShapes.chip)
            .background(
                color = if (isSelected) colors.accentPrimary.copy(alpha = 0.18f) else colors.backgroundSurfaceSubtle,
            )
            .border(
                width = ringWidth,
                color = if (isSelected) colors.accentPrimary else colors.borderSubtle,
                shape = FlashShapes.chip,
            )
            .selectable(
                selected = isSelected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space4)
            .semantics {
                contentDescription = "$label theme preset"
                stateDescription = if (isSelected) "Selected" else "Not selected"
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (preview != null) ThemePresetMiniChat(preview)
            FlashText(
                text = label,
                style = FlashTheme.typography.captionDefault,
                // textLink is the 4.5:1 clamped accent; the raw accentPrimary is only guaranteed 3:1
                // (it is an icon/indicator token), so a white or black imported accent could vanish.
                color = if (isSelected) colors.textLink else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A 30x22 dp chat in miniature painted from [palette]: the chat ground, an incoming bubble, an
 * outgoing bubble washed toward the accent, and the accent tick. Decorative: the chip's own
 * description names the preset.
 */
@Composable
internal fun ThemePresetMiniChat(palette: FlashColors) {
    Canvas(modifier = Modifier.size(width = 30.dp, height = 22.dp)) {
        val radius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
        drawRoundRect(color = palette.backgroundChat, cornerRadius = radius)
        val pad = 3.dp.toPx()
        val rowHeight = (size.height - pad * 3) / 2f
        drawRoundRect(
            color = palette.chatBgIncoming,
            topLeft = androidx.compose.ui.geometry.Offset(pad, pad),
            size = androidx.compose.ui.geometry.Size(size.width * 0.55f, rowHeight),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = androidx.compose.ui.graphics.lerp(palette.chatBgOutgoing, palette.accentFill, 0.35f),
            topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.35f, pad * 2 + rowHeight),
            size = androidx.compose.ui.geometry.Size(size.width * 0.65f - pad, rowHeight),
            cornerRadius = radius,
        )
        drawCircle(
            color = palette.accentPrimary,
            radius = 1.6.dp.toPx(),
            center = androidx.compose.ui.geometry.Offset(size.width - pad - 3.dp.toPx(), pad * 2 + rowHeight * 1.5f),
        )
    }
}

/**
 * Task 7a: the paste half of import. An `OutlinedTextField` is deliberate here — it is a dialog
 * field, not the chat composer, and it is where a user pastes a whole `.flashtheme` document.
 */
@Composable
private fun ThemeImportDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
    onPickFile: (() -> Unit)? = null,
) {
    val colors = FlashTheme.colors
    var pasted by remember { mutableStateOf("") }
    FlashConfirmHost(
        onDismiss = onDismiss,
        containerColor = colors.backgroundSurface,
        title = {
            FlashText(
                text = "Import a theme",
                style = FlashTheme.typography.headingMedium,
                color = colors.textPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
            ) {
                FlashText(
                    text = "Open a .flashtheme file, or paste one a friend sent you.",
                    style = FlashTheme.typography.bodyDefault,
                    color = colors.textSecondary,
                )
                if (onPickFile != null) {
                    FlashSettingsTextButton(
                        label = "Choose file",
                        color = colors.textLink,
                        onClick = {
                            // Close first: the picker is a separate activity/dialog and a stale
                            // import sheet behind it would double-dismiss on return.
                            onDismiss()
                            onPickFile()
                        },
                    )
                }
                OutlinedTextField(
                    value = pasted,
                    onValueChange = { pasted = it },
                    textStyle = FlashTheme.typography.bodyDefault.copy(color = colors.textPrimary),
                    shape = FlashShapes.attachment,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                        cursorColor = colors.accentFill,
                        focusedBorderColor = colors.accentFill,
                        unfocusedBorderColor = colors.borderDefault,
                        focusedPlaceholderColor = colors.textTertiary,
                        unfocusedPlaceholderColor = colors.textTertiary,
                        focusedContainerColor = colors.composerInputBackground,
                        unfocusedContainerColor = colors.composerInputBackground,
                    ),
                    placeholder = {
                        FlashText(
                            text = "{\"format\":\"flashtheme\", …}",
                            style = FlashTheme.typography.metadataDefault,
                            color = colors.textTertiary,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp),
                    maxLines = 8,
                )
            }
        },
        confirmButton = {
            FlashSettingsTextButton(
                label = "Import",
                color = if (pasted.isNotBlank()) colors.textLink else colors.textTertiary,
                enabled = pasted.isNotBlank(),
                onClick = { onImport(pasted.trim()) },
            )
        },
        dismissButton = {
            FlashSettingsTextButton(
                label = "Cancel",
                color = colors.textSecondary,
                onClick = onDismiss,
            )
        },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AppIconPicker(
    icons: List<FlashLauncherIconOption>,
    selectedId: String,
    onSelected: (String) -> Unit,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val haptics = rememberFlashHaptics()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("app_icon_picker"),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashText(
            text = "Shown on your home screen.",
            style = typography.captionDefault,
            color = colors.textSecondary,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
            verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
        ) {
            icons.forEach { icon ->
                val isSelected = icon.id.equals(selectedId, ignoreCase = true)
                val interactionSource = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .widthIn(min = 68.dp)
                        .heightIn(min = FlashDimensions.minTouchTarget)
                        .flashPressScale(interactionSource)
                        .clip(FlashShapes.button)
                        .background(
                            if (isSelected) {
                                colors.accentFill.copy(alpha = 0.14f)
                            } else {
                                colors.backgroundSurfaceSubtle
                            },
                        )
                        .border(
                            width = if (isSelected) 2.dp else FlashDimensions.borderHairline,
                            color = if (isSelected) colors.accentFill else colors.borderSubtle.copy(alpha = 0.5f),
                            shape = FlashShapes.button,
                        )
                        .selectable(
                            selected = isSelected,
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.RadioButton,
                            onClick = {
                                if (!isSelected) {
                                    haptics(FlashHaptic.Tick)
                                    onSelected(icon.id)
                                }
                            },
                        )
                        .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space8)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "${icon.label} app icon"
                            stateDescription = if (isSelected) "Selected" else "Not selected"
                        }
                        .testTag("app_icon_option_${icon.id}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
                ) {
                    AppIconPreviewBadge(icon = icon)
                    FlashText(
                        text = icon.label,
                        style = if (isSelected) typography.captionEmphasis else typography.captionDefault,
                        color = if (isSelected) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppIconPreviewBadge(icon: FlashLauncherIconOption) {
    val bgStart = Color(icon.backgroundStartArgb)
    val bgEnd = Color(icon.backgroundEndArgb)
    val boltStart = Color(icon.boltStartArgb)
    val boltEnd = Color(icon.boltEndArgb)
    Box(
        modifier = Modifier
            .size(FlashSpacing.space44)
            .clip(FlashShapes.button)
            .background(Brush.verticalGradient(listOf(bgStart, bgEnd)))
            .border(
                width = FlashDimensions.borderHairline,
                color = Color.White.copy(alpha = 0.16f),
                shape = FlashShapes.button,
            )
            .drawWithCache {
                val scale = minOf(size.width, size.height) * 0.68f / 24f
                val cx = size.width / 2f
                val cy = size.height / 2f
                fun px(x: Float): Float = cx + (x - 12f) * scale
                fun py(y: Float): Float = cy + (y - 12f) * scale
                val boltPath = Path().apply {
                    moveTo(px(13.6f), py(2.2f))
                    lineTo(px(4.2f), py(13.9f))
                    lineTo(px(10.8f), py(13.9f))
                    lineTo(px(9.4f), py(21.8f))
                    lineTo(px(19.8f), py(9.7f))
                    lineTo(px(13.2f), py(9.7f))
                    close()
                }
                val boltBrush = Brush.linearGradient(
                    colors = listOf(boltStart, boltEnd),
                    start = Offset(px(4.2f), py(2.2f)),
                    end = Offset(px(19.8f), py(21.8f)),
                )
                onDrawBehind {
                    drawPath(path = boltPath, brush = boltBrush)
                }
            },
    )
}

@Composable
private fun ClearReceivedFilesDialog(
    totalBytes: Long?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FlashTheme.colors
    val amount = totalBytes?.let(FlashStorageMath::formatBytes) ?: "these files"
    FlashConfirmHost(
        onDismiss = onDismiss,
        containerColor = colors.backgroundSurface,
        title = {
            FlashText(
                text = "Clear received files?",
                style = FlashTheme.typography.headingMedium,
                color = colors.textPrimary,
            )
        },
        text = {
            FlashText(
                text = "Permanently delete $amount from Flash's received-files storage? " +
                    "This clears all received files and cannot be undone.",
                style = FlashTheme.typography.bodyDefault,
                color = colors.textSecondary,
            )
        },
        confirmButton = {
            FlashSettingsTextButton(label = "Delete files", color = colors.textError, onClick = onConfirm)
        },
        dismissButton = {
            FlashSettingsTextButton(label = "Cancel", color = colors.textSecondary, onClick = onDismiss)
        },
    )
}

@Composable
private fun SettingsSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = FlashDimensions.minTouchTarget)
            .clip(FlashShapes.composerInput)
            .background(colors.composerInputBackground)
            .border(
                width = FlashDimensions.borderHairline,
                color = colors.borderSubtle,
                shape = FlashShapes.composerInput,
            )
            .padding(start = FlashSpacing.space12, end = FlashSpacing.space4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlashIcon(
            icon = FlashIcons.Search,
            contentDescription = null,
            tint = colors.textTertiary,
            size = FlashDimensions.iconSm,
        )
        Spacer(Modifier.width(FlashSpacing.space8))
        Box(
            Modifier
                .weight(1f)
                .padding(vertical = FlashSpacing.space10)
                .semantics { contentDescription = "Search settings" },
        ) {
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = typography.bodyDefault.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accentFill),
                decorationBox = { innerTextField ->
                    if (query.isEmpty()) {
                        FlashText(
                            text = "Search settings",
                            style = typography.bodyDefault,
                            color = colors.textTertiary,
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                },
            )
        }
        // Always reserve the 48.dp trailing slot so showing the Clear button never changes height.
        Box(
            modifier = Modifier.size(FlashDimensions.minTouchTarget),
            contentAlignment = Alignment.Center,
        ) {
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(FlashDimensions.minTouchTarget)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = { onQueryChange("") })
                        .semantics { contentDescription = "Clear search" },
                    contentAlignment = Alignment.Center,
                ) {
                    FlashIcon(
                        icon = FlashIcons.Close,
                        size = FlashDimensions.iconSm,
                        tint = colors.textSecondary,
                        contentDescription = null,
                    )
                }
            }
        }
    }
}

@Composable
private fun ResetDefaultsDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = FlashTheme.colors
    FlashConfirmHost(
        onDismiss = onDismiss,
        containerColor = colors.backgroundSurface,
        title = {
            FlashText(
                text = "Reset settings?",
                style = FlashTheme.typography.headingMedium,
                color = colors.textPrimary,
            )
        },
        text = {
            FlashText(
                text = "Every setting goes back to how Flash first came. Your chats, files, name, save location, " +
                    "trusted devices and company hub stay as they are.",
                style = FlashTheme.typography.bodyDefault,
                color = colors.textSecondary,
            )
        },
        confirmButton = {
            FlashSettingsTextButton(label = "Reset", color = colors.textError, onClick = onConfirm)
        },
        dismissButton = {
            FlashSettingsTextButton(label = "Cancel", color = colors.textSecondary, onClick = onDismiss)
        },
    )
}

@Composable
private fun RestartForSwarmDialog(onRestart: () -> Unit, onLater: () -> Unit) {
    val colors = FlashTheme.colors
    FlashConfirmHost(
        onDismiss = onLater,
        containerColor = colors.backgroundSurface,
        title = {
            FlashText(
                text = "Restart Flash?",
                style = FlashTheme.typography.headingMedium,
                color = colors.textPrimary,
            )
        },
        text = {
            FlashText(
                text = "Faster group sharing changes when Flash starts. Restart now to apply it; " +
                    "transfers and calls in progress will stop.",
                style = FlashTheme.typography.bodyDefault,
                color = colors.textSecondary,
            )
        },
        confirmButton = {
            FlashSettingsTextButton(label = "Restart now", color = colors.textLink, onClick = onRestart)
        },
        dismissButton = {
            FlashSettingsTextButton(label = "Later", color = colors.textSecondary, onClick = onLater)
        },
    )
}

@Composable
private fun LeaveHubDialog(hubName: String?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = FlashTheme.colors
    FlashConfirmHost(
        onDismiss = onDismiss,
        containerColor = colors.backgroundSurface,
        title = {
            FlashText(
                text = "Leave ${hubName ?: "the company hub"}?",
                style = FlashTheme.typography.headingMedium,
                color = colors.textPrimary,
            )
        },
        text = {
            FlashText(
                text = "This removes your work certificate from this device and stops messages through the hub. " +
                    "To come back, you need to join again.",
                style = FlashTheme.typography.bodyDefault,
                color = colors.textSecondary,
            )
        },
        confirmButton = {
            FlashSettingsTextButton(label = "Leave", color = colors.textError, onClick = onConfirm)
        },
        dismissButton = {
            FlashSettingsTextButton(label = "Cancel", color = colors.textSecondary, onClick = onDismiss)
        },
    )
}

/** Shared Flash-themed text button (`>= 48.dp` hit target, zero M3 `TextButton`/`Text` leakage). */
@Composable
internal fun FlashSettingsTextButton(
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .heightIn(min = FlashDimensions.minTouchTarget)
            .then(if (enabled) Modifier.flashPressScale(interactionSource) else Modifier)
            .clip(FlashShapes.button)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = FlashSpacing.space12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        if (leading != null) leading()
        FlashText(
            text = label,
            style = FlashTheme.typography.bodyEmphasis,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Shared Flash-owned progress spinner that respects `reduceMotion` and `ultraLowUi`. */
@Composable
internal fun FlashSettingsSpinner(
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val still = FlashTheme.motion.reduceMotion || FlashTheme.ultraLowUi
    val angle = if (still) {
        0f
    } else {
        rememberInfiniteTransition(label = "settingsSpinner").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "settingsSpinnerAngle",
        ).value
    }
    Canvas(modifier.size(size)) {
        val strokePx = 2.dp.toPx()
        drawArc(
            color = tint,
            startAngle = angle,
            sweepAngle = 270f,
            useCenter = false,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }
}
