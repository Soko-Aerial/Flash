@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.settings

import com.transfer.flash.ui.chat.FlashChatTextScale
import com.transfer.flash.ui.chat.FlashChatDensity
import com.transfer.flash.ui.theme.FlashPowerSaverEffects
import com.transfer.flash.ui.chat.FlashFolderLayout
import com.transfer.flash.ui.chat.FlashQuickReactionsCodec
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.chat.FlashConfirmHost
import com.transfer.flash.ui.chat.FlashOrgStrings
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashChromeGlassMode
import com.transfer.flash.ui.theme.FlashChromeGlassPolicy
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashThemePreset
import com.transfer.flash.ui.theme.FlashThemePresetMath
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.flashPressScale
import com.transfer.flash.ui.theme.rememberFlashHaptics

/**
 * P5 Settings tab (UI-049, docs/ui/settings-page.md): five grouped sections of Flash-owned
 * rows — no Material ListItems/switches. Demo model today; C1.4 DataStore substitutes at wiring.
 */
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
    /** "Translucent chat bars" (ADR-380 amendment 2026-12-01). Default on. */
    val chromeGlass: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val backgroundTransfers: Boolean = false,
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
     * Settings → Calling → "Calls only through a relay": the user's privacy choice. Forces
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

    /** Search terms matched against the Settings identity row. */
    fun identityRowTerms(
        displayName: String,
        syncStatus: FlashDeviceNameSyncStatus = FlashDeviceNameSyncStatus.IDLE,
    ): List<String> = listOfNotNull(
        FlashOrgStrings.DEVICE_NAME_TITLE,
        displayName,
        "Name",
        FlashOrgStrings.DEVICE_NAME_SUBTITLE,
        deviceNameSyncStatusText(syncStatus),
    )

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

    fun trustedPeersSubtitle(count: Int): String = when {
        count <= 0 -> "No verified devices yet"
        count == 1 -> "1 device verified"
        else -> "$count devices verified"
    }

    /**
     * Explains the battery-optimisation row (ERROR-031 / D7). Deliberately states the consequence
     * rather than the setting's name: "restricted" is the state that silently kills the mesh after
     * the screen goes off, and the user has no way to guess that from "battery optimisation".
     */
    fun batteryExemptionSubtitle(exempt: Boolean): String =
        if (exempt) {
            "Flash can stay connected while the screen is off"
        } else {
            "Android may disconnect Flash when the screen is off — tap to allow"
        }

    /** Trailing value for the same row: the state at a glance, with no jargon. */
    fun batteryExemptionValue(exempt: Boolean): String = if (exempt) "Allowed" else "Restricted"

    /**
     * Explains the calls row (ERROR-031 / D8) in terms of the trade the user is actually making.
     *
     * Both halves have to name *video* as the thing that gives, because the switch's title only
     * mentions voice: a user reading "Prioritise voice quality" cannot tell whether the cost is
     * their video, their battery, or nothing at all.
     */
    fun prioritiseVoiceSubtitle(enabled: Boolean): String =
        if (enabled) {
            "Video quality drops first when a call gets choppy"
        } else {
            "Voice and video share bandwidth equally"
        }

    /** Explains the "Send smaller video in groups" row (ADR-053): what shrinks, and when. */
    fun smallerVideoForManySubtitle(enabled: Boolean): String =
        if (enabled) {
            "Your video goes at 360p to everyone. Uses less processor"
        } else {
            "Your video goes at 540p (360p on lower-end devices) to everyone in a group call"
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
        enabled -> "Calls go through the relay only - others cannot see your IP address. Video and voice may use more data."
        else -> "Calls may connect directly, which reveals your IP address to the other device"
    }

    /** Segment labels for the performance picker. Null is the Auto segment (ERROR-033). */
    fun performanceModeLabel(mode: FlashPerformanceMode?): String = when (mode) {
        null -> "Auto"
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

    /**
     * The searchable sections of the page. [rows] lists the baseline keywords for each section;
     * [sectionVisible] filters conditional rows via the same row terms used by [rowVisible] so
     * searching never opens an empty section card.
     */
    enum class Section(val title: String, val subtitle: String, val rows: List<String>) {
        APPEARANCE(
            "Appearance & Feedback",
            "Theme, accent, and launch animation",
            listOf(
                "Theme", "System", "Light", "Dark", "Dynamic accent", "Haptics", "Launch animation",
                "Theme presets", "Import theme", "Export theme", ".flashtheme",
            ),
        ),
        CHATS("Chats", "Message preferences", listOf("Enter key", "Quick reactions", "Double-tap to react 👍", "Message text size")),
        STORAGE(
            "Storage & Downloads",
            "Received files and auto-download rules",
            listOf(
                "Save location", "Received files", "Clear received files", "Auto-download voice",
                "Auto-download images", "Auto-download videos", "Auto-download files",
            ),
        ),
        NETWORK(
            "Network & Background",
            "Background behaviour and system controls",
            listOf(
                "Keep listening in the background", "Close to tray", "Background transfers",
                "File Explorer context menu", "Unrestricted battery",
            ),
        ),
        CALLING(
            "Calling & Video",
            "Bandwidth prioritization, group video resolution, and call privacy",
            listOf("Prioritise voice quality", "Send smaller video in groups", "Calls only through a relay", "Relay", "IP address", "privacy", "TURN"),
        ),
        SECURITY(
            "Security & Trusted Devices",
            "Cryptographic protection and verified peers",
            listOf("Encryption", "Trusted peers"),
        ),
        ADVANCED(
            "Advanced & Power",
            "Discovery mode, performance, and group file sharing",
            listOf(
                "Discovery mode", "Standard", "Ghost", "Eco", "Boost",
                "Radio gateway (beta)",
                "Performance mode", "Auto", "Ultra Low", "Low", "Medium", "High",
                "Group file sharing (swarm, experimental)", "Swarm",
                "Help share group files", "Keep finished files available for others",
                "Export logs",
            ),
        ),
        ENTERPRISE(
            "Enterprise & Organization",
            "Corporate hub relay and account",
            listOf(
                "Organization hub", "Colleague trust", "Department", "Directory", "Role",
                "Enrolment", "Root fingerprint", "Disconnect", "Messages through the hub",
                "Connection", "Status", "Approve admin requests",
            ),
        ),
    }

    internal val themeRowTerms = listOf("Theme", "System", "Light", "Dark", "Appearance")
    internal val themePresetRowTerms = listOf(
        "New theme from a colour", "hex", "hue", "swatches",
        "Theme presets",
        "Theme preset",
        ".flashtheme",
        "Import theme",
        "Export theme",
    )
    internal fun appIconRowTerms(iconLabels: List<String> = emptyList()): List<String> =
        listOf("App icon", "Launcher icon", "Home screen icon") + iconLabels
    internal val dynamicAccentRowTerms = listOf("Dynamic accent", "Tint Flash with your wallpaper colors where supported", "Wallpaper")
    internal val chromeGlassRowTerms = listOf(
        "Translucent chat bars",
        "Glass",
        "Header",
        "Composer",
        "Transparency",
    )

    /** The Dynamic accent subtitle: the usual line, or why the switch is paused. */
    fun dynamicAccentSubtitle(blockedBy: String?): String =
        if (blockedBy == null) {
            "Tint Flash with your wallpaper colors where supported"
        } else {
            "Paused while the $blockedBy theme is selected. Choose Default to use wallpaper colors."
        }

    /** The Translucent chat bars subtitle, honest about the tier and motion gates. */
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
            "Off while reduced motion or a power-saving performance mode is on"
        }
    internal val interfaceSizeRowTerms = listOf(
        FlashCustomizationCopy.INTERFACE_SIZE_TITLE,
        "Interface",
        "Size",
        "Scale",
        "Zoom",
    )
    internal val quickRowTerms = listOf("Quick reactions", "emoji", "reorder")
    internal val doubleTapRowTerms = listOf("Double-tap to react 👍", "double tap", "thumbs up")
    internal val chatTextRowTerms = listOf("Message text size", "font", "bubbles", "zoom text")
    internal val folderLayoutTerms = listOf("Folders", "top bar", "side rail")
    internal val densityRowTerms = listOf("Chat list", "density", "compact", "comfortable", "two-line preview")
    internal val enterRowTerms = listOf("Enter key", "keyboard", "Ctrl+Enter", "send", "new line", "platform default")
    internal val animationsRowTerms = listOf(
        FlashCustomizationCopy.ANIMATIONS_TITLE,
        "Motion",
        "Reduce motion",
        "Reduced",
        "Full",
    )
    internal val hapticsRowTerms = listOf("Haptics", "Subtle vibration feedback on actions", "Vibration")
    internal val launchAnimationRowTerms = listOf(
        "Launch animation",
        "Splash",
        "Writes the Flash name when the app starts",
        "Flash opens straight away",
    )

    internal fun saveLocationRowTerms(saveLocationLabel: String?): List<String> =
        listOfNotNull("Save location", "Choose where received files go", "Folder", saveLocationLabel?.takeIf { it.isNotBlank() })

    internal val receivedFilesRowTerms = listOf("Received files", "Clear received files", "Storage usage", "Refresh", "Delete files", "Cache")
    internal val autoVoiceRowTerms = listOf("Auto-download voice", "Accept incoming voice messages automatically")
    internal val autoImageRowTerms = listOf("Auto-download images", "Accept incoming images automatically")
    internal val autoVideoRowTerms = listOf("Auto-download videos", "Accept incoming videos automatically")
    internal val autoFileRowTerms = listOf("Auto-download files", "Accept incoming files automatically")

    internal fun backgroundRowTerms(backgroundListenTitle: String, backgroundListenSubtitle: String): List<String> =
        listOf(backgroundListenTitle, backgroundListenSubtitle, "Background transfers")

    internal val windowsMenuRowTerms = listOf("File Explorer context menu", "Right-click any file or folder to send with Flash")
    internal val batteryRowTerms = listOf("Unrestricted battery", "Battery optimization", "Battery optimisation", "Android may disconnect Flash when the screen is off")

    internal val prioritiseVoiceRowTerms = listOf("Prioritise voice quality", "Prioritize voice quality", "Video quality drops first")
    internal val smallerVideoRowTerms = listOf("Send smaller video in groups", "360p", "540p", "Group call")
    internal val relayOnlyRowTerms = listOf("Calls only through a relay", "Relay", "IP address", "privacy", "TURN")

    internal val encryptionRowTerms = listOf("Encryption", "How Flash protects your transfers")
    internal val trustedPeersRowTerms = listOf("Trusted peers", "Verified devices", "devices verified", "No verified devices yet")

    internal val discoveryRowTerms = listOf("Discovery mode", "Standard", "Ghost", "Eco", "Boost", "Presence mode", "Discoverable", "Browse only", "Battery saver")

    internal fun radioGatewayRowTerms(): List<String> = listOf(
        "Radio gateway (beta)",
        "Radio",
        "Gateway",
        com.transfer.flash.ui.radio.FlashRadioCopy.SETTINGS_ROW_TITLE,
        com.transfer.flash.ui.radio.FlashRadioCopy.SETTINGS_ROW_SUBTITLE,
    )

    internal val powerEffectsTerms = listOf("Save battery on effects", "system battery saver", "Below 15%", "power saving")
    internal val performanceRowTerms = listOf("Performance mode", "Performance tuning", "Auto", "Ultra Low", "Low", "Medium", "High", "Hardware capability")
    internal val swarmMasterRowTerms = listOf("Group file sharing (swarm, experimental)", "Group file sharing", "Swarm", "Cooperative transfers")
    internal val swarmHelpShareRowTerms = listOf("Help share group files", "Share received file pieces")
    internal val swarmKeepFinishedRowTerms = listOf("Keep finished files available for others", "Keep completed group files")
    internal val exportLogsRowTerms = listOf("Export logs", "Diagnostics", "Share Flash's recent log")

    internal fun enterpriseHubRowTerms(
        enrolled: Boolean,
        hubName: String? = null,
        hubUrl: String? = null,
        rootFingerprint: String? = null,
    ): List<String> = if (enrolled) {
        listOfNotNull(
            "Organization hub", "Organisation hub", "Status", "Connection",
            "Root fingerprint", "Organisation key",
            hubName?.takeIf { it.isNotBlank() },
            hubUrl?.takeIf { it.isNotBlank() },
            rootFingerprint?.takeIf { it.isNotBlank() },
        )
    } else {
        listOf("Organization hub", "Organisation hub", "Enrol", "Enrolment", "Enrollment", "Invitation link", "flash://enroll")
    }

    internal val enterpriseTrustRowTerms = listOf("Colleague trust")
    internal val enterpriseRelinkRowTerms = listOf("Restore", "Linked groups")
    internal val enterpriseContentRowTerms = listOf("Messages through the hub")
    internal val enterpriseAnnouncementNotificationsRowTerms = listOf("Announcement notifications", "System notifications", "Mute")
    internal fun enterpriseDepartmentRowTerms(department: String? = null): List<String> =
        listOfNotNull("Department", "Directory", "Authorized organization directory scope", department?.takeIf { it.isNotBlank() })

    internal fun enterpriseRoleRowTerms(role: String? = null): List<String> =
        listOfNotNull("Role", "Delegated permission level inside company", role?.takeIf { it.isNotBlank() })

    internal val enterpriseApprovalsRowTerms = listOf("Approve admin requests", "Approver")
    internal val findOrganisationRowTerms = listOf(
        com.transfer.flash.ui.orgs.FlashOrgJoinCopy.SETTINGS_FIND_ORG,
        com.transfer.flash.ui.orgs.FlashOrgJoinCopy.SETTINGS_FIND_ORG_SUB,
        "Organisation list", "Join",
    )
    internal val masterOverrideRowTerms = listOf(
        com.transfer.flash.ui.orgs.FlashOrgJoinCopy.SETTINGS_MASTER_SERVER,
        com.transfer.flash.ui.orgs.FlashOrgJoinCopy.SETTINGS_MASTER_NOTE,
    )
    internal val enterpriseDisconnectRowTerms = listOf("Disconnect from Organization", "Disconnect", "Remove corporate certificates")

    /** True when [query] is blank or case-insensitively contained in any of [texts]. */
    fun matches(query: String, vararg texts: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return texts.any { it.contains(q, ignoreCase = true) }
    }

    /** True when the host supplies at least one launcher icon preset and a selection handler (Android-only). */
    fun isAppIconPickerAvailable(
        appIcons: List<FlashLauncherIconOption>,
        hasSelectHandler: Boolean,
    ): Boolean = appIcons.isNotEmpty() && hasSelectHandler

    /** Whether the section card shows at all for [query]: at least one row is visible and either the section or a visible row matches. */
    fun sectionVisible(
        query: String,
        section: Section,
        showRadioGateway: Boolean = true,
        showWindowsContextMenu: Boolean = true,
        showHaptics: Boolean = true,
        showThemePreset: Boolean = true,
        showAppIcon: Boolean = false,
        appIconLabels: List<String> = emptyList(),
        showInterfaceSize: Boolean = false,
        showAnimations: Boolean = false,
        showEnter: Boolean = true,
        showFolderLayout: Boolean = false,
        showDensity: Boolean = false,
        showChatText: Boolean = false,
        showQuick: Boolean = false,
        showDoubleTap: Boolean = false,
        showBattery: Boolean = true,
        showSaveLocation: Boolean = true,
        showEncryption: Boolean = true,
        showTrustedPeers: Boolean = true,
        showPowerEffects: Boolean = false,
        showExportLogs: Boolean = true,
        isEnterpriseEnrolled: Boolean = true,
        showColleagueTrust: Boolean = isEnterpriseEnrolled,
        showRelinkOffer: Boolean = false,
        showContentViaHub: Boolean = isEnterpriseEnrolled,
        showAnnouncementNotifications: Boolean = isEnterpriseEnrolled,
        showApprovals: Boolean = isEnterpriseEnrolled,
        showRelayOnly: Boolean = true,
        saveLocationLabel: String? = null,
        backgroundListenTitle: String = "Keep listening in the background",
        backgroundListenSubtitle: String = "Stay reachable with nobody connected; the system may still stop it",
        enterpriseHubName: String? = null,
        enterpriseHubUrl: String? = null,
        enterpriseRootFingerprint: String? = null,
        enterpriseDepartment: String? = null,
        enterpriseRole: String? = null,
        bannerTerms: List<String> = emptyList(),
        orgJoinTerms: List<String> = emptyList(),
    ): Boolean {
        val rowTermGroups: List<List<String>> = when (section) {
            Section.APPEARANCE -> buildList {
                add(themeRowTerms)
                if (showThemePreset) add(themePresetRowTerms)
                if (showAppIcon) add(appIconRowTerms(appIconLabels))
                if (showInterfaceSize) add(interfaceSizeRowTerms)
                add(dynamicAccentRowTerms)
                if (showAnimations) add(animationsRowTerms)
                add(chromeGlassRowTerms)
                if (showHaptics) add(hapticsRowTerms)
                add(launchAnimationRowTerms)
            }
            Section.CHATS -> buildList {
                if (showEnter) add(enterRowTerms)
                if (showFolderLayout) add(folderLayoutTerms)
                if (showDensity) add(densityRowTerms)
                if (showChatText) add(chatTextRowTerms)
                if (showQuick) add(quickRowTerms)
                if (showDoubleTap) add(doubleTapRowTerms)
            }
            Section.STORAGE -> buildList {
                if (showSaveLocation) add(saveLocationRowTerms(saveLocationLabel))
                add(receivedFilesRowTerms)
                add(autoVoiceRowTerms)
                add(autoImageRowTerms)
                add(autoVideoRowTerms)
                add(autoFileRowTerms)
            }
            Section.NETWORK -> buildList {
                add(backgroundRowTerms(backgroundListenTitle, backgroundListenSubtitle))
                if (showWindowsContextMenu) add(windowsMenuRowTerms)
                if (showBattery) add(batteryRowTerms)
            }
            Section.CALLING -> buildList {
                add(prioritiseVoiceRowTerms)
                add(smallerVideoRowTerms)
                if (showRelayOnly) add(relayOnlyRowTerms)
            }
            Section.SECURITY -> buildList {
                if (showEncryption) add(encryptionRowTerms)
                if (showTrustedPeers) add(trustedPeersRowTerms)
            }
            Section.ADVANCED -> buildList {
                add(discoveryRowTerms)
                if (showRadioGateway) add(radioGatewayRowTerms())
                add(performanceRowTerms)
                if (showPowerEffects) add(powerEffectsTerms)
                add(swarmMasterRowTerms)
                add(swarmHelpShareRowTerms)
                add(swarmKeepFinishedRowTerms)
                if (showExportLogs) add(exportLogsRowTerms)
            }
            Section.ENTERPRISE -> buildList {
                if (bannerTerms.isNotEmpty()) add(bannerTerms)
                if (orgJoinTerms.isNotEmpty()) add(orgJoinTerms)
                if (isEnterpriseEnrolled) {
                    add(enterpriseHubRowTerms(true, enterpriseHubName, enterpriseHubUrl, enterpriseRootFingerprint))
                    if (showColleagueTrust) add(enterpriseTrustRowTerms)
                    if (showRelinkOffer) add(enterpriseRelinkRowTerms)
                    if (showContentViaHub) add(enterpriseContentRowTerms)
                    if (showAnnouncementNotifications) add(enterpriseAnnouncementNotificationsRowTerms)
                    add(enterpriseDepartmentRowTerms(enterpriseDepartment))
                    add(enterpriseRoleRowTerms(enterpriseRole))
                    if (showApprovals) add(enterpriseApprovalsRowTerms)
                    add(enterpriseDisconnectRowTerms)
                } else {
                    add(enterpriseHubRowTerms(false))
                }
            }
        }
        if (rowTermGroups.isEmpty()) return false
        if (matches(query, section.title, section.subtitle)) return true
        return rowTermGroups.any { terms -> matches(query, *terms.toTypedArray()) }
    }

    /** Whether one row shows: everything in a section whose own title matches, else just the matching rows. */
    fun rowVisible(query: String, section: Section, vararg rowTexts: String): Boolean =
        matches(query, section.title, section.subtitle) || matches(query, *rowTexts)

    /**
     * True when every preference that "Reset to defaults" would change is already at its default.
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
            model.backgroundTransfers == d.backgroundTransfers &&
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

    fun discoveryModeShortLabel(mode: String): String = when (mode.uppercase()) {
        "GHOST" -> "Ghost"
        "ECO" -> "Eco"
        "BOOST" -> "Boost"
        else -> "Standard"
    }

    fun discoveryModeSubtitle(mode: String): String = when (mode.uppercase()) {
        "GHOST" -> "Browse only — other devices cannot see this phone"
        "ECO" -> "Battery saver — duty-cycled presence and browsing"
        "BOOST" -> "High responsiveness for crowded or flaky networks"
        else -> "Discoverable — nearby devices can find and reach this phone"
    }
}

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
     * Settings → Calling → "Calls only through a relay". Null hides the row; a host that cannot reach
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
    /** Settings → Appearance → "Translucent chat bars". Null hides the row. */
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
    backgroundListenTitle: String = "Keep listening in the background",
    backgroundListenSubtitle: String = "Stay reachable with nobody connected; the system may still stop it",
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
) {
    var query by remember { mutableStateOf("") }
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
    val searching = query.isNotBlank()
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
                if (model.backgroundTransfers != d.backgroundTransfers) onBackgroundTransfersChanged(d.backgroundTransfers)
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

    if (showDisconnectEnterpriseConfirmation && onDisconnectEnterprise != null) {
        val colors = FlashTheme.colors
        FlashConfirmHost(
            onDismiss = { showDisconnectEnterpriseConfirmation = false },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = "Disconnect from Organization?",
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                )
            },
            text = {
                FlashText(
                    text = "This will remove corporate certificates and stop hub relay messaging.",
                    style = FlashTheme.typography.bodyDefault,
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                FlashSettingsTextButton(
                    label = "Disconnect",
                    color = colors.textError,
                    onClick = {
                        showDisconnectEnterpriseConfirmation = false
                        onDisconnectEnterprise()
                    },
                )
            },
            dismissButton = {
                FlashSettingsTextButton(
                    label = "Cancel",
                    color = colors.textSecondary,
                    onClick = { showDisconnectEnterpriseConfirmation = false },
                )
            },
        )
    }

    val hubBanner = hubStatus?.let { FlashHubStatusMath.banner(it, hubNow) }
        ?: model.orgTrustState?.let { FlashHubStatusMath.orgTrustBanner(it) }
    val showRelinkOffer = model.isEnterpriseEnrolled && model.hubRelinkableGroups > 0 && onRestoreHubGroups != null && onForgetHubGroups != null
    val showHapticsRow = showHapticsToggle && onHapticsChanged != null
    val showAppIconRow = FlashSettingsMath.isAppIconPickerAvailable(
        appIcons = appIcons,
        hasSelectHandler = onSelectAppIcon != null,
    )
    val appIconLabels = remember(appIcons) { appIcons.map { it.label } }
    // Task 7a: the preset card exists only when the host can at least select a preset.
    val showThemePresetRow = onSelectThemePreset != null
    val showBatteryRow = showBatteryOptimization && onOpenBatterySettings != null
    val showEncryptionRow = showEncryption && onOpenEncryption != null
    val showTrustedPeersRow = showTrustedPeers
    val showAppearanceSection = FlashSettingsMath.sectionVisible(
        query,
        FlashSettingsMath.Section.APPEARANCE,
        showHaptics = showHapticsRow,
        showThemePreset = showThemePresetRow,
        showAppIcon = showAppIconRow,
        appIconLabels = appIconLabels,
        showInterfaceSize = onUiScaleSelected != null,
        showAnimations = onMotionPreferenceSelected != null,
    )
    val showChatsSection = FlashSettingsMath.sectionVisible(
        query, FlashSettingsMath.Section.CHATS,
        showEnter = onSendByEnterChanged != null,
        showFolderLayout = onFolderLayoutChanged != null,
        showDensity = onChatDensityChanged != null,
        showChatText = onChatTextScaleChanged != null,
        showQuick = onQuickReactionsChanged != null,
        showDoubleTap = onDoubleTapReactChanged != null,
    )
    val showStorageSection = FlashSettingsMath.sectionVisible(
        query,
        FlashSettingsMath.Section.STORAGE,
        showSaveLocation = showSaveLocation,
        saveLocationLabel = model.saveLocationLabel,
    )
    val showNetworkSection = FlashSettingsMath.sectionVisible(
        query,
        FlashSettingsMath.Section.NETWORK,
        showWindowsContextMenu = model.showWindowsContextMenu,
        showBattery = showBatteryRow,
        backgroundListenTitle = backgroundListenTitle,
        backgroundListenSubtitle = backgroundListenSubtitle,
    )
    val showCallingSection = FlashSettingsMath.sectionVisible(
        query,
        FlashSettingsMath.Section.CALLING,
        showRelayOnly = relayOnlyCallback != null,
    )
    val showSecuritySection = FlashSettingsMath.sectionVisible(
        query,
        FlashSettingsMath.Section.SECURITY,
        showEncryption = showEncryptionRow,
        showTrustedPeers = showTrustedPeersRow,
    )
    val showAdvancedSection = FlashSettingsMath.sectionVisible(
        query,
        FlashSettingsMath.Section.ADVANCED,
        showRadioGateway = radioGatewayAvailable,
        showPowerEffects = onPowerEffectsChanged != null,
        showExportLogs = onExportLogs != null,
    )
    val bannerTerms = listOfNotNull(hubBanner?.title, hubBanner?.body)
    val orgCard = orgJoin?.card?.takeIf { onOrgCardAction != null && orgLogoFiles != null }
    val showFindOrganisation = orgJoin?.canFind == true && onFindOrganisation != null && !model.isEnterpriseEnrolled
    val showMasterOverride = masterOverride != null && onEditMasterOverride != null
    val orgJoinTerms = buildList {
        if (orgCard != null) addAll(listOfNotNull(orgCard.title, orgCard.line))
        if (showFindOrganisation) addAll(FlashSettingsMath.findOrganisationRowTerms)
        if (showMasterOverride) addAll(FlashSettingsMath.masterOverrideRowTerms)
    }
    val showEnterpriseSection = FlashSettingsMath.sectionVisible(
        query,
        FlashSettingsMath.Section.ENTERPRISE,
        isEnterpriseEnrolled = model.isEnterpriseEnrolled,
        showColleagueTrust = model.orgTrustState != null,
        showRelinkOffer = showRelinkOffer,
        showContentViaHub = onSetHubContentViaHub != null,
        showAnnouncementNotifications = onAnnouncementNotificationsChanged != null,
        showApprovals = onLoadApprovals != null && onApprove != null,
        enterpriseHubName = hubStatus?.hubName,
        enterpriseHubUrl = model.enterpriseHubUrl,
        enterpriseRootFingerprint = model.enterpriseRootFingerprint,
        enterpriseDepartment = model.enterpriseDepartment,
        enterpriseRole = model.enterpriseRole,
        bannerTerms = bannerTerms,
        orgJoinTerms = orgJoinTerms,
    )
    val showIdentity = FlashSettingsMath.matches(
        query,
        *FlashSettingsMath.identityRowTerms(model.displayName, model.deviceNameSyncStatus).toTypedArray(),
    )
    val showAbout = FlashSettingsMath.matches(
        query,
        "About",
        "Version",
        model.appVersion,
        "Protocol",
        model.protocolVersion,
        "Device id",
        model.deviceIdShort.take(8),
    )

    LazyColumn(
        modifier = modifier.fillMaxSize().statusBarsPadding(),
        state = listState,
        contentPadding = PaddingValues(
            start = FlashSpacing.space16,
            end = FlashSpacing.space16,
            top = FlashSpacing.space16,
            bottom = FlashSpacing.space16 + bottomInset,
        ),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        item(key = "header", contentType = "header") {
            StaggerIn(0) {
                FlashText(
                    text = "Settings",
                    style = FlashTheme.typography.headingMedium,
                    color = FlashTheme.colors.textPrimary,
                )
            }
        }
        item(key = "search", contentType = "search") {
            StaggerIn(1) { SettingsSearchField(query = query, onQueryChange = { query = it }) }
        }
        if (showIdentity) {
            item(key = "identity", contentType = "identity") {
                StaggerIn(1) {
                    IdentityRow(
                        name = model.displayName,
                        syncStatus = model.deviceNameSyncStatus,
                        onEdit = onEditDisplayName,
                    )
                }
            }
        }

        // 1. Appearance & Feedback
        if (showAppearanceSection) item(key = "section-appearance", contentType = "section_appearance") {
            StaggerIn(2) {
                ExpandableSettingsSection(
                    title = FlashSettingsMath.Section.APPEARANCE.title,
                    subtitle = FlashSettingsMath.Section.APPEARANCE.subtitle,
                    iconSpec = FlashIcons.Gallery,
                    initiallyExpanded = true,
                    forceExpanded = searching,
                ) {
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.APPEARANCE, *FlashSettingsMath.themeRowTerms.toTypedArray())) SettingsCard {
                        ThemeModeSegmented(
                            selected = model.themeMode,
                            onSelected = onThemeModeSelected,
                        )
                    }
                    if (showThemePresetRow && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.APPEARANCE, *FlashSettingsMath.themePresetRowTerms.toTypedArray())) SettingsCard {
                        ThemePresetCard(
                            presets = model.themePresets,
                            catalog = model.themePresetCatalog,
                            selected = model.selectedThemePreset,
                            onSelect = { onSelectThemePreset?.invoke(it) },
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
                        if (onCreateThemePreset != null) {
                            FlashColourEditor(model.themePresetCatalog, onCreateThemePreset)
                        }
                    }
                    val appIconTerms = FlashSettingsMath.appIconRowTerms(appIconLabels)
                    if (showAppIconRow && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.APPEARANCE, *appIconTerms.toTypedArray())) SettingsCard {
                        AppIconPicker(
                            icons = appIcons,
                            selectedId = selectedAppIconId,
                            onSelected = onSelectAppIcon!!,
                        )
                    }
                    if (onUiScaleSelected != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.APPEARANCE, *FlashSettingsMath.interfaceSizeRowTerms.toTypedArray())) SettingsCard {
                        InterfaceSizeOptions(
                            current = model.uiScale,
                            onSelected = onUiScaleSelected,
                        )
                    }
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.APPEARANCE, *FlashSettingsMath.dynamicAccentRowTerms.toTypedArray())) SwitchRow(
                        title = "Dynamic accent",
                        subtitle = FlashSettingsMath.dynamicAccentSubtitle(model.dynamicAccentBlockedBy),
                        // 2026-12-01: a selected preset wins over the wallpaper accent, so the switch
                        // shows what is actually applied and is disabled with the reason.
                        checked = model.dynamicAccent && model.dynamicAccentBlockedBy == null,
                        onCheckedChange = onDynamicAccentChanged,
                        enabled = model.dynamicAccentBlockedBy == null,
                    )
                    if (onMotionPreferenceSelected != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.APPEARANCE, *FlashSettingsMath.animationsRowTerms.toTypedArray())) SettingsCard {
                        val tier = model.performanceMode ?: model.detectedPerformanceMode
                        SettingsModeOptions(
                            title = FlashCustomizationCopy.ANIMATIONS_TITLE,
                            options = FlashMotionPreference.entries,
                            selected = model.motionPreference,
                            labelFor = FlashCustomizationCopy::motionLabel,
                            subtitle = FlashCustomizationCopy.motionSubtitle(
                                preference = model.motionPreference,
                                tier = tier,
                                systemReduceMotion = model.systemReduceMotion,
                            ),
                            onSelected = onMotionPreferenceSelected,
                            enabled = !FlashCustomizationCopy.motionLockedByTier(tier),
                        )
                    }
                    if (onChromeGlassChanged != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.APPEARANCE, *FlashSettingsMath.chromeGlassRowTerms.toTypedArray())) {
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
                        SwitchRow(
                            title = "Translucent chat bars",
                            subtitle = FlashSettingsMath.chromeGlassSubtitle(glassAvailable, systemTransparency, glassMode),
                            checked = model.chromeGlass && glassAvailable,
                            onCheckedChange = onChromeGlassChanged,
                            enabled = glassAvailable,
                        )
                    }
                    if (showHapticsRow && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.APPEARANCE, *FlashSettingsMath.hapticsRowTerms.toTypedArray())) SwitchRow(
                        title = "Haptics",
                        subtitle = "Subtle vibration feedback on actions",
                        checked = model.hapticsEnabled,
                        onCheckedChange = { onHapticsChanged?.invoke(it) },
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.APPEARANCE, *FlashSettingsMath.launchAnimationRowTerms.toTypedArray())) SwitchRow(
                        title = "Launch animation",
                        subtitle = FlashSettingsMath.launchAnimationSubtitle(model.launchAnimation),
                        checked = model.launchAnimation,
                        onCheckedChange = onLaunchAnimationChanged,
                    )
                }
            }
        }

        if (showChatsSection) item(key = "section-chats", contentType = "section_chats") {
            val section = FlashSettingsMath.Section.CHATS
            ExpandableSettingsSection(
                title = section.title,
                subtitle = section.subtitle,
                iconSpec = FlashIcons.Chat,
                initiallyExpanded = true,
                forceExpanded = searching,
            ) {
                if (onFolderLayoutChanged != null &&
                    FlashSettingsMath.rowVisible(query, section, *FlashSettingsMath.folderLayoutTerms.toTypedArray())
                ) SettingsCard {
                    SettingsModeOptions(
                        title = "Folders",
                        options = FlashFolderLayout.entries,
                        selected = model.folderLayout,
                        labelFor = { it.label },
                        subtitle = "The side rail switches to the top bar in narrow windows.",
                        onSelected = onFolderLayoutChanged,
                    )
                }
                if (onChatDensityChanged != null &&
                    FlashSettingsMath.rowVisible(query, section, *FlashSettingsMath.densityRowTerms.toTypedArray())
                ) SettingsCard {
                    SettingsModeOptions(
                        title = "Chat list",
                        options = FlashChatDensity.entries,
                        selected = model.chatListDensity ?: model.defaultChatDensity,
                        labelFor = { it.name },
                        subtitle = "Compact shows one preview line. Comfortable shows up to two and names group senders.",
                        onSelected = onChatDensityChanged,
                    )
                }
                if (onSendByEnterChanged != null &&
                    FlashSettingsMath.rowVisible(query, section, *FlashSettingsMath.enterRowTerms.toTypedArray())
                ) SettingsCard {
                    SettingsModeOptions(
                        title = "Enter key",
                        options = FlashEnterMode.entries,
                        selected = model.sendByEnter,
                        labelFor = { it.label },
                        subtitle = "Shift+Enter always adds a line. When Enter adds a line, Ctrl+Enter sends.",
                        onSelected = onSendByEnterChanged,
                    )
                }
                if (onQuickReactionsChanged != null &&
                    FlashSettingsMath.rowVisible(query, section, *FlashSettingsMath.quickRowTerms.toTypedArray())
                ) SettingsCard {
                    FlashQuickReactionEditor(model.quickReactions, onQuickReactionsChanged)
                }
                if (onDoubleTapReactChanged != null &&
                    FlashSettingsMath.rowVisible(query, section, *FlashSettingsMath.doubleTapRowTerms.toTypedArray())
                ) SwitchRow(
                    title = "Double-tap to react 👍",
                    subtitle = "Double-tap a message to add or remove a thumbs up",
                    checked = model.doubleTapReact,
                    onCheckedChange = onDoubleTapReactChanged,
                )
                if (onChatTextScaleChanged != null &&
                    FlashSettingsMath.rowVisible(query, section, *FlashSettingsMath.chatTextRowTerms.toTypedArray())
                ) SettingsCard {
                    Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space12)) {
                        SettingsModeOptions(
                            title = "Message text size",
                            options = FlashChatTextScale.entries,
                            selected = model.chatTextScale,
                            labelFor = { it.token + "%" },
                            subtitle = "Applies to messages, captions and replies.",
                            onSelected = onChatTextScaleChanged,
                        )
                        FlashMessageTextPreview(model.chatTextScale)
                    }
                }
            }
        }

        // 2. Storage & Downloads
        if (showStorageSection) item(key = "section-storage", contentType = "section_storage") {
            StaggerIn(3) {
                ExpandableSettingsSection(
                    title = FlashSettingsMath.Section.STORAGE.title,
                    subtitle = FlashSettingsMath.Section.STORAGE.subtitle,
                    iconSpec = FlashIcons.Download,
                    initiallyExpanded = true,
                    forceExpanded = searching,
                ) {
                    val saveTerms = FlashSettingsMath.saveLocationRowTerms(model.saveLocationLabel)
                    if (showSaveLocation && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.STORAGE, *saveTerms.toTypedArray())) ValueRow(
                        iconSpec = FlashIcons.Download,
                        title = "Save location",
                        subtitle = model.saveLocationLabel ?: "Choose where received files go",
                        value = null,
                        onClick = onPickSaveLocation,
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.STORAGE, *FlashSettingsMath.receivedFilesRowTerms.toTypedArray())) StorageUsageCard(
                        model = model,
                        onRefresh = onRefreshStorageUsage,
                        onClear = { showClearStorageConfirmation = true },
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.STORAGE, *FlashSettingsMath.autoVoiceRowTerms.toTypedArray())) SwitchRow(
                        title = "Auto-download voice",
                        subtitle = "Accept incoming voice messages automatically",
                        checked = model.autoDownloadVoice,
                        onCheckedChange = onAutoDownloadVoiceChanged,
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.STORAGE, *FlashSettingsMath.autoImageRowTerms.toTypedArray())) SwitchRow(
                        title = "Auto-download images",
                        subtitle = "Accept incoming images automatically",
                        checked = model.autoDownloadImage,
                        onCheckedChange = onAutoDownloadImageChanged,
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.STORAGE, *FlashSettingsMath.autoVideoRowTerms.toTypedArray())) SwitchRow(
                        title = "Auto-download videos",
                        subtitle = "Accept incoming videos automatically",
                        checked = model.autoDownloadVideo,
                        onCheckedChange = onAutoDownloadVideoChanged,
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.STORAGE, *FlashSettingsMath.autoFileRowTerms.toTypedArray())) SwitchRow(
                        title = "Auto-download files",
                        subtitle = "Accept incoming files automatically",
                        checked = model.autoDownloadFile,
                        onCheckedChange = onAutoDownloadFileChanged,
                    )
                }
            }
        }

        // 3. Network & Background (everyday background & system behaviour)
        if (showNetworkSection) item(key = "section-network", contentType = "section_network") {
            StaggerIn(4) {
                ExpandableSettingsSection(
                    title = FlashSettingsMath.Section.NETWORK.title,
                    subtitle = FlashSettingsMath.Section.NETWORK.subtitle,
                    iconSpec = FlashIcons.Wifi,
                    initiallyExpanded = true,
                    forceExpanded = searching,
                ) {
                    // ADR-232: the old row promised "keep sending when you leave the app", which no foreground service can
                    // guarantee on every handset (EXP-002: 90 % alive on Samsung, 4 % on Infinix). The row now names what
                    // the switch actually does — hold the service up while idle — and says so.
                    val bgTerms = FlashSettingsMath.backgroundRowTerms(backgroundListenTitle, backgroundListenSubtitle)
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.NETWORK, *bgTerms.toTypedArray())) SwitchRow(
                        title = backgroundListenTitle,
                        subtitle = backgroundListenSubtitle,
                        checked = model.backgroundTransfers,
                        onCheckedChange = onBackgroundTransfersChanged,
                    )
                    if (model.showWindowsContextMenu && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.NETWORK, *FlashSettingsMath.windowsMenuRowTerms.toTypedArray())) SwitchRow(
                        title = "File Explorer context menu",
                        subtitle = "Right-click any file or folder to send with Flash",
                        checked = model.windowsContextMenu,
                        onCheckedChange = onWindowsContextMenuChanged,
                    )
                    if (showBatteryRow && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.NETWORK, *FlashSettingsMath.batteryRowTerms.toTypedArray())) ValueRow(
                        iconSpec = FlashIcons.Bolt,
                        title = "Unrestricted battery",
                        subtitle = FlashSettingsMath.batteryExemptionSubtitle(model.ignoringBatteryOptimizations),
                        value = FlashSettingsMath.batteryExemptionValue(model.ignoringBatteryOptimizations),
                        onClick = onOpenBatterySettings,
                    )
                }
            }
        }

        // 4. Calling & Video
        if (showCallingSection) item(key = "section-calling", contentType = "section_calling") {
            StaggerIn(5) {
                ExpandableSettingsSection(
                    title = FlashSettingsMath.Section.CALLING.title,
                    subtitle = FlashSettingsMath.Section.CALLING.subtitle,
                    iconSpec = FlashIcons.VideoCall,
                    initiallyExpanded = true,
                    forceExpanded = searching,
                ) {
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.CALLING, *FlashSettingsMath.prioritiseVoiceRowTerms.toTypedArray())) SwitchRow(
                        title = "Prioritise voice quality",
                        subtitle = FlashSettingsMath.prioritiseVoiceSubtitle(model.prioritiseVoiceQuality),
                        checked = model.prioritiseVoiceQuality,
                        onCheckedChange = onPrioritiseVoiceQualityChanged,
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.CALLING, *FlashSettingsMath.smallerVideoRowTerms.toTypedArray())) SwitchRow(
                        title = "Send smaller video in groups",
                        subtitle = FlashSettingsMath.smallerVideoForManySubtitle(model.smallerVideoForMany),
                        checked = model.smallerVideoForMany,
                        onCheckedChange = onSmallerVideoForManyChanged,
                    )
                    if (relayOnlyCallback != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.CALLING, *FlashSettingsMath.relayOnlyRowTerms.toTypedArray())) SwitchRow(
                        title = "Calls only through a relay",
                        subtitle = FlashSettingsMath.relayOnlySubtitle(
                            enabled = model.callsRelayOnly,
                            relayAvailable = model.relayAvailable,
                        ),
                        // The stored value is shown as it is: a stale "true" whose relay has gone
                        // must still be turnable OFF, or the only escape is Reset.
                        checked = model.callsRelayOnly,
                        enabled = model.relayAvailable || model.callsRelayOnly,
                        onCheckedChange = relayOnlyCallback,
                    )
                }
            }
        }

        // 5. Security & Trusted Devices
        if (showSecuritySection) item(key = "section-security", contentType = "section_security") {
            StaggerIn(6) {
                ExpandableSettingsSection(
                    title = FlashSettingsMath.Section.SECURITY.title,
                    subtitle = FlashSettingsMath.Section.SECURITY.subtitle,
                    iconSpec = FlashIcons.Verified,
                    initiallyExpanded = true,
                    forceExpanded = searching,
                ) {
                    if (showEncryptionRow && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.SECURITY, *FlashSettingsMath.encryptionRowTerms.toTypedArray())) ValueRow(
                        iconSpec = FlashIcons.Encryption,
                        title = "Encryption",
                        subtitle = "How Flash protects your transfers",
                        value = null,
                        onClick = onOpenEncryption,
                    )
                    if (showTrustedPeersRow && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.SECURITY, *FlashSettingsMath.trustedPeersRowTerms.toTypedArray())) ValueRow(
                        iconSpec = FlashIcons.Verified,
                        title = "Trusted peers",
                        subtitle = FlashSettingsMath.trustedPeersSubtitle(model.trustedPeerCount),
                        value = null,
                        onClick = onOpenTrustedPeers,
                    )
                }
            }
        }

        // 6. Advanced & Power (collapsed by default for progressive disclosure)
        if (showAdvancedSection) item(key = "section-advanced", contentType = "section_advanced") {
            StaggerIn(7) {
                ExpandableSettingsSection(
                    title = FlashSettingsMath.Section.ADVANCED.title,
                    subtitle = FlashSettingsMath.Section.ADVANCED.subtitle,
                    iconSpec = FlashIcons.Connection,
                    initiallyExpanded = false,
                    forceExpanded = searching,
                ) {
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ADVANCED, *FlashSettingsMath.discoveryRowTerms.toTypedArray())) SettingsCard {
                        DiscoveryModeSegmented(
                            selected = model.discoveryMode,
                            onSelected = onDiscoveryModeChanged,
                        )
                    }
                    if (radioGatewayAvailable && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ADVANCED, *FlashSettingsMath.radioGatewayRowTerms().toTypedArray())) ValueRow(
                        iconSpec = FlashIcons.Bluetooth,
                        title = com.transfer.flash.ui.radio.FlashRadioCopy.SETTINGS_ROW_TITLE,
                        subtitle = com.transfer.flash.ui.radio.FlashRadioCopy.SETTINGS_ROW_SUBTITLE,
                        value = if (model.radioGatewayEnabled) com.transfer.flash.ui.radio.FlashRadioCopy.VALUE_ON else com.transfer.flash.ui.radio.FlashRadioCopy.VALUE_OFF,
                        onClick = {
                            if (onOpenRadioGateway != null) onOpenRadioGateway() else showRadioGateway = radioGatewayController != null
                        },
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ADVANCED, *FlashSettingsMath.performanceRowTerms.toTypedArray())) SettingsCard {
                        PerformanceModeSegmented(
                            selected = model.performanceMode,
                            detected = model.detectedPerformanceMode,
                            onSelected = onPerformanceModeSelected,
                        )
                    }
                    if (onPowerEffectsChanged != null &&
                        FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ADVANCED, *FlashSettingsMath.powerEffectsTerms.toTypedArray())
                    ) SettingsCard {
                        SettingsModeOptions(
                            title = "Save battery on effects",
                            options = FlashPowerSaverEffects.entries,
                            selected = model.powerSaverEffects,
                            labelFor = { it.label },
                            subtitle = if (FlashTheme.powerEffects.saving) {
                                "Saving battery now. Motion is reduced and chat bars are solid."
                            } else {
                                "Reduces motion and visual effects. Below 15% stays on until the battery rises above 20%."
                            },
                            onSelected = onPowerEffectsChanged,
                        )
                    }
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ADVANCED, *FlashSettingsMath.swarmMasterRowTerms.toTypedArray())) SwitchRow(
                        title = "Group file sharing (swarm, experimental)",
                        subtitle = "Enable multi-device cooperative transfers in groups. Applies after restart",
                        checked = model.swarmEnabled,
                        onCheckedChange = {
                            onSwarmEnabledChanged(it)
                            if (onRestartApp != null) showRestartPrompt = true
                        },
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ADVANCED, *FlashSettingsMath.swarmHelpShareRowTerms.toTypedArray())) SwitchRow(
                        title = "Help share group files",
                        subtitle = "Share received file pieces with other group members on your local network",
                        checked = model.swarmHelpShare,
                        onCheckedChange = onSwarmHelpShareChanged,
                        enabled = model.swarmEnabled,
                        modifier = Modifier.padding(start = FlashSpacing.space16),
                    )
                    if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ADVANCED, *FlashSettingsMath.swarmKeepFinishedRowTerms.toTypedArray())) SwitchRow(
                        title = "Keep finished files available for others",
                        subtitle = "Keep completed group files available to help members who come online later",
                        checked = model.swarmKeepFinishedFiles,
                        onCheckedChange = onSwarmKeepFinishedFilesChanged,
                        enabled = model.swarmEnabled,
                        modifier = Modifier.padding(start = FlashSpacing.space16),
                    )
                    if (onExportLogs != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ADVANCED, *FlashSettingsMath.exportLogsRowTerms.toTypedArray())) ValueRow(
                        iconSpec = FlashIcons.Share,
                        title = "Export logs",
                        subtitle = "Share Flash's recent log to help find a problem. It holds no message text or keys",
                        value = null,
                        onClick = onExportLogs,
                    )
                }
            }
        }

        // 7. Enterprise & Organization
        if (showEnterpriseSection) item(key = "section-enterprise", contentType = "section_enterprise") {
            StaggerIn(8) {
                ExpandableSettingsSection(
                    title = FlashSettingsMath.Section.ENTERPRISE.title,
                    subtitle = FlashSettingsMath.Section.ENTERPRISE.subtitle,
                    iconSpec = FlashIcons.Relay,
                    initiallyExpanded = false,
                    forceExpanded = searching,
                ) {
                    if (hubBanner != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, hubBanner.title, hubBanner.body)) {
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
                    if (orgCard != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, orgCard.title, orgCard.line.orEmpty())) {
                        com.transfer.flash.ui.orgs.FlashOrgPendingCard(
                            card = orgCard,
                            orgName = orgJoin?.cardOrgName.orEmpty(),
                            onAction = onOrgCardAction!!,
                            logoFiles = orgLogoFiles!!,
                            busy = orgJoin?.cardBusy == true,
                            margin = 0.dp,
                            cardColor = FlashTheme.colors.backgroundSurfaceSubtle,
                        )
                    }
                    if (model.isEnterpriseEnrolled) {
                        val hubTerms = FlashSettingsMath.enterpriseHubRowTerms(
                            enrolled = true,
                            hubName = hubStatus?.hubName,
                            hubUrl = model.enterpriseHubUrl,
                            rootFingerprint = model.enterpriseRootFingerprint,
                        )
                        if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *hubTerms.toTypedArray())) {
                            if (hubStatus != null) {
                                FlashHubStatusRow(status = hubStatus, nowMs = hubNow, onOpenDetails = { showHubDetails = true })
                            } else {
                                ValueRow(
                                    iconSpec = FlashIcons.Relay,
                                    title = "Organization hub",
                                    subtitle = "Connected to corporate relay for remote & offline messaging",
                                    value = model.enterpriseHubUrl.orEmpty(),
                                    onClick = null,
                                )
                            }
                        }
                        if (model.orgTrustState != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *FlashSettingsMath.enterpriseTrustRowTerms.toTypedArray())) {
                            FlashOrgTrustStatusRow(state = model.orgTrustState)
                        }
                        if (showRelinkOffer && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *FlashSettingsMath.enterpriseRelinkRowTerms.toTypedArray())) {
                            FlashHubRelinkOffer(count = model.hubRelinkableGroups, onRestore = onRestoreHubGroups!!, onForget = onForgetHubGroups!!)
                        }
                        if (onSetHubContentViaHub != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *FlashSettingsMath.enterpriseContentRowTerms.toTypedArray())) SwitchRow(
                            title = "Messages through the hub",
                            subtitle = FlashHubStatusMath.CONTENT_VIA_HUB_SUBTITLE,
                            checked = model.hubContentViaHub,
                            onCheckedChange = { next ->
                                if (next) showHubContentDisclosure = true else onSetHubContentViaHub(false)
                            },
                            // Turning this on only asks for confirmation, so the row must not move until
                            // the setting really changed: a cancelled disclosure would otherwise leave the
                            // switch on while messages still do not go through the hub.
                            optimistic = false,
                        )
                        if (onAnnouncementNotificationsChanged != null && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *FlashSettingsMath.enterpriseAnnouncementNotificationsRowTerms.toTypedArray())) SwitchRow(
                            title = "Announcement notifications",
                            subtitle = "Show title-only system notifications for new announcements",
                            checked = model.announcementNotifications,
                            onCheckedChange = onAnnouncementNotificationsChanged,
                        )
                        val deptTerms = FlashSettingsMath.enterpriseDepartmentRowTerms(model.enterpriseDepartment)
                        if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *deptTerms.toTypedArray())) ValueRow(
                            iconSpec = FlashIcons.Device,
                            title = "Department",
                            subtitle = "Authorized organization directory scope",
                            value = model.enterpriseDepartment ?: "None",
                            onClick = null,
                        )
                        val roleTerms = FlashSettingsMath.enterpriseRoleRowTerms(model.enterpriseRole)
                        if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *roleTerms.toTypedArray())) ValueRow(
                            iconSpec = FlashIcons.Verified,
                            title = "Role",
                            subtitle = "Delegated permission level inside company",
                            value = model.enterpriseRole ?: "Member",
                            onClick = null,
                        )
                        if (onLoadApprovals != null && onApprove != null &&
                            FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *FlashSettingsMath.enterpriseApprovalsRowTerms.toTypedArray())
                        ) ValueRow(
                            iconSpec = FlashIcons.Relay,
                            title = "Approve admin requests",
                            subtitle = "If you set this phone as your approver, approve dangerous admin console actions here",
                            value = "Open",
                            onClick = { showApprovals = true },
                        )
                        if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *FlashSettingsMath.enterpriseDisconnectRowTerms.toTypedArray())) ValueRow(
                            iconSpec = FlashIcons.Close,
                            title = "Disconnect from Organization",
                            subtitle = "Remove corporate certificates and stop hub relay",
                            value = "Disconnect",
                            onClick = { showDisconnectEnterpriseConfirmation = true },
                            destructive = true,
                        )
                    } else {
                        val unenrolledHubTerms = FlashSettingsMath.enterpriseHubRowTerms(enrolled = false)
                        if (FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *unenrolledHubTerms.toTypedArray())) ValueRow(
                            iconSpec = FlashIcons.Relay,
                            title = "Organization hub",
                            subtitle = "Enrol with an invitation link (flash://enroll) from your admin",
                            value = "Enrol",
                            onClick = { showEnrollDialog = true },
                        )
                        if (showFindOrganisation && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *FlashSettingsMath.findOrganisationRowTerms.toTypedArray())) ValueRow(
                            iconSpec = FlashIcons.Search,
                            title = com.transfer.flash.ui.orgs.FlashOrgJoinCopy.SETTINGS_FIND_ORG,
                            subtitle = com.transfer.flash.ui.orgs.FlashOrgJoinCopy.SETTINGS_FIND_ORG_SUB,
                            value = null,
                            onClick = onFindOrganisation,
                        )
                    }
                    if (showMasterOverride && FlashSettingsMath.rowVisible(query, FlashSettingsMath.Section.ENTERPRISE, *FlashSettingsMath.masterOverrideRowTerms.toTypedArray())) {
                        ValueRow(
                            iconSpec = FlashIcons.Relay,
                            title = com.transfer.flash.ui.orgs.FlashOrgJoinCopy.SETTINGS_MASTER_SERVER,
                            subtitle = com.transfer.flash.ui.orgs.FlashOrgJoinCopy.SETTINGS_MASTER_NOTE,
                            value = masterOverride!!.ifEmpty { com.transfer.flash.ui.orgs.FlashOrgJoinCopy.SETTINGS_MASTER_BUILTIN },
                            onClick = onEditMasterOverride,
                        )
                    }
                }
            }
        }

        val anySection = showAppearanceSection || showChatsSection || showStorageSection || showNetworkSection ||
            showCallingSection || showSecuritySection || showAdvancedSection || showEnterpriseSection
        if (searching && !anySection && !showAbout && !showIdentity) {
            item(key = "no-results", contentType = "no_results") {
                FlashText(
                    text = "No settings match \"${query.trim()}\"",
                    style = FlashTheme.typography.bodyDefault,
                    color = FlashTheme.colors.textTertiary,
                    modifier = Modifier.padding(vertical = FlashSpacing.space16),
                )
            }
        }
        if (!searching) {
            item(key = "reset-defaults", contentType = "reset_defaults") {
                StaggerIn(9) {
                    ResetDefaultsRow(
                        enabled = !FlashSettingsMath.isAtDefaults(
                            model,
                            showHaptics = showHapticsRow,
                            showAppIcon = showAppIconRow,
                            selectedAppIconId = selectedAppIconId,
                        ),
                        onClick = { showResetConfirmation = true },
                    )
                }
            }
        }
        if (showAbout) item(key = "about", contentType = "about") { StaggerIn(10) { AboutCard(model) } }
    }
}

@Composable
private fun ExpandableSettingsSection(
    title: String,
    iconSpec: FlashIconSpec,
    subtitle: String? = null,
    initiallyExpanded: Boolean = true,
    /** While a search is active every section opens so a match is never hidden behind a collapsed card. */
    forceExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var userExpanded by remember { mutableStateOf(initiallyExpanded) }
    val expanded = userExpanded || forceExpanded
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val haptics = rememberFlashHaptics()
    val reduceMotion = motion.reduceMotion || FlashTheme.ultraLowUi
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = if (reduceMotion) androidx.compose.animation.core.snap() else motion.tweenNormalSpec(),
        label = "expandChevronRotation",
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = FlashDimensions.minTouchTarget)
                .clip(FlashShapes.button)
                .background(colors.backgroundSurface)
                .border(
                    width = FlashDimensions.borderHairline,
                    color = colors.borderSubtle.copy(alpha = 0.4f),
                    shape = FlashShapes.button,
                )
                .clickable(role = Role.Button) {
                    haptics(FlashHaptic.Tick)
                    userExpanded = !userExpanded
                }
                .semantics {
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }
                .padding(FlashSpacing.space12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(FlashDimensions.avatarMd)
                    .clip(CircleShape)
                    .background(colors.accentFill.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                FlashIcon(
                    icon = iconSpec,
                    tint = colors.textLink,
                    size = FlashDimensions.iconSm,
                    contentDescription = null,
                )
            }
            Spacer(Modifier.width(FlashSpacing.space12))
            Column(modifier = Modifier.weight(1f)) {
                FlashText(
                    text = title,
                    style = FlashTheme.typography.bodyEmphasis,
                    color = colors.textPrimary,
                )
                if (subtitle != null) {
                    FlashText(
                        text = subtitle,
                        style = FlashTheme.typography.captionDefault,
                        color = colors.textSecondary,
                    )
                }
            }
            FlashIcon(
                icon = FlashIcons.ChevronDown,
                tint = colors.textSecondary,
                size = FlashDimensions.iconSm,
                contentDescription = null,
                modifier = Modifier.graphicsLayer { rotationZ = rotation },
            )
        }

        if (reduceMotion) {
            if (expanded) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                ) {
                    content()
                }
            }
        } else {
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                ) {
                    content()
                }
            }
        }
    }
}

/**
 * UI-050 entrance: alpha + a short rise driven by the shared stagger progress, read inside
 * `graphicsLayer` so the reveal is a render pass and never recomposes the row.
 */
@Composable
private fun StaggerIn(index: Int, content: @Composable () -> Unit) {
    if (FlashTheme.ultraLowUi || FlashTheme.motion.reduceMotion) {
        content()
        return
    }
    val progress = FlashTheme.motion.rememberStaggerProgress(index = index, key = Unit)
    Box(
        Modifier.graphicsLayer {
            alpha = progress.value
            translationY = (1f - progress.value) * StaggerRise.toPx()
        },
    ) { content() }
}

private val StaggerRise = 12.dp

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    // A column, not a box: a card with two parts must stack them (ERROR-1164).
    Column(
        Modifier
            .fillMaxWidth()
            .clip(FlashShapes.button)
            .background(FlashTheme.colors.backgroundSurface)
            .padding(FlashSpacing.space12),
    ) { content() }
}

@Composable
private fun IdentityRow(
    name: String,
    syncStatus: FlashDeviceNameSyncStatus,
    onEdit: () -> Unit,
) {
    val colors = FlashTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val editable = FlashSettingsMath.isDeviceNameEditable(syncStatus)
    val statusText = FlashSettingsMath.deviceNameSyncStatusText(syncStatus)
    val contentDesc = FlashSettingsMath.identityContentDescription(name, syncStatus)
    val clickModifier = if (editable) {
        Modifier
            .flashPressScale(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = "Edit display name",
                onClick = onEdit,
            )
    } else {
        Modifier
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = FlashDimensions.minTouchTarget)
            .clip(FlashShapes.button)
            .background(colors.backgroundSurface)
            .then(clickModifier)
            .padding(FlashSpacing.space12)
            .semantics(mergeDescendants = true) {
                contentDescription = contentDesc
            },
        verticalAlignment = Alignment.CenterVertically,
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
        Spacer(Modifier.width(FlashSpacing.space12))
        Column(Modifier.weight(1f)) {
            FlashText(text = name, style = FlashTheme.typography.bodyEmphasis, color = colors.textPrimary)
            FlashText(
                text = FlashOrgStrings.DEVICE_NAME_SUBTITLE,
                style = FlashTheme.typography.metadataDefault,
                color = colors.textTertiary,
            )
            if (statusText != null) {
                FlashText(
                    text = statusText,
                    style = FlashTheme.typography.metadataDefault,
                    color = if (syncStatus == FlashDeviceNameSyncStatus.QUEUED) {
                        colors.textLink
                    } else {
                        colors.textSecondary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
            .clip(FlashShapes.navBar)
            .background(colors.backgroundSurfaceSubtle)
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
                .clip(FlashShapes.navBar)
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

private val SegmentTrackHeight = FlashDimensions.minTouchTarget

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
        Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space2)) {
            FlashText(text = "Theme presets", style = typography.bodyDefault, color = colors.textPrimary)
            FlashText(
                text = "Shareable accent presets. Surfaces and text stay Flash's own.",
                style = typography.metadataDefault,
                color = colors.textSecondary,
            )
        }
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
        Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space2)) {
            FlashText(
                text = "App icon",
                style = typography.bodyDefault,
                color = colors.textPrimary,
            )
            FlashText(
                text = "Choose the Flash icon shown on your home screen",
                style = typography.metadataDefault,
                color = colors.textSecondary,
            )
        }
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

/** C1: the six interface-size steps plus "Reset to 100 %"; a step applies when it is picked (plan D3). */
@Composable
private fun InterfaceSizeOptions(current: Float, onSelected: (Float) -> Unit) {
    val shown = FlashInterfaceScale.nearestStep(current)
    Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space4)) {
        SettingsModeOptions(
            title = FlashCustomizationCopy.INTERFACE_SIZE_TITLE,
            options = FlashInterfaceScale.STEPS,
            selected = shown,
            labelFor = FlashInterfaceScale::label,
            subtitle = FlashCustomizationCopy.INTERFACE_SIZE_SUBTITLE,
            onSelected = onSelected,
        )
        if (shown != FlashInterfaceScale.DEFAULT) {
            FlashSettingsTextButton(
                label = FlashCustomizationCopy.INTERFACE_SIZE_RESET,
                color = FlashTheme.colors.textLink,
                onClick = { onSelected(FlashInterfaceScale.DEFAULT) },
            )
        }
    }
}

@Composable
private fun PerformanceModeSegmented(
    selected: FlashPerformanceMode?,
    detected: FlashPerformanceMode,
    onSelected: (FlashPerformanceMode?) -> Unit,
) {
    SettingsModeOptions(
        title = "Performance mode",
        options = listOf(null, FlashPerformanceMode.ULTRA_LOW, FlashPerformanceMode.LOW,
            FlashPerformanceMode.MEDIUM, FlashPerformanceMode.HIGH),
        selected = selected,
        labelFor = FlashSettingsMath::performanceModeLabel,
        subtitle = FlashSettingsMath.performanceModeSubtitle(pinned = selected, detected = detected),
        onSelected = onSelected,
    )
}

@Composable
private fun DiscoveryModeSegmented(selected: String, onSelected: (String) -> Unit) {
    SettingsModeOptions(
        title = "Discovery mode",
        options = listOf("STANDARD", "GHOST", "ECO", "BOOST"),
        selected = selected.uppercase(),
        labelFor = FlashSettingsMath::discoveryModeShortLabel,
        subtitle = FlashSettingsMath.discoveryModeSubtitle(selected),
        onSelected = onSelected,
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun <T> SettingsModeOptions(
    title: String,
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    subtitle: String,
    onSelected: (T) -> Unit,
    enabled: Boolean = true,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val haptics = rememberFlashHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
        FlashText(title, style = typography.bodyDefault, color = if (enabled) colors.textPrimary else colors.textTertiary)
        Layout(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            content = {
                options.forEach { option ->
                    val checked = option == selected
                    Box(
                        modifier = Modifier
                            .heightIn(min = FlashDimensions.minTouchTarget)
                            .clip(FlashShapes.bubbleGrouped)
                            .background(
                                when {
                                    checked && enabled -> colors.accentFill
                                    checked -> colors.backgroundSurfaceStrong
                                    else -> colors.backgroundSurfaceSubtle
                                },
                            )
                            .selectable(selected = checked, enabled = enabled, role = Role.RadioButton) {
                                if (!checked) {
                                    haptics(FlashHaptic.Tick)
                                    onSelected(option)
                                }
                            }
                            .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space4),
                        contentAlignment = Alignment.Center,
                    ) {
                        FlashText(
                            text = labelFor(option),
                            style = typography.captionEmphasis,
                            color = when {
                                !enabled -> colors.textTertiary
                                checked -> colors.onAccentFill
                                else -> colors.textPrimary
                            },
                        )
                    }
                }
            },
        ) { measurables, constraints ->
            val n = measurables.size
            if (n == 0) {
                layout(0, 0) {}
            } else {
                val gap2Px = FlashSpacing.space2.roundToPx()
                val gap8Px = FlashSpacing.space8.roundToPx()
                val minTouchPx = FlashDimensions.minTouchTarget.roundToPx()
                val minNeeded = measurables.maxOf { it.maxIntrinsicWidth(constraints.maxHeight) }
                    .coerceAtLeast(minTouchPx)
                val clampedMinW = minTouchPx.coerceAtMost(constraints.maxWidth)
                val clampedMinH = minTouchPx.coerceAtMost(constraints.maxHeight)
                val inline = constraints.hasBoundedWidth &&
                    constraints.maxWidth >= minNeeded * n + gap2Px * (n - 1)
                if (inline) {
                    val totalGap = gap2Px * (n - 1)
                    val available = (constraints.maxWidth - totalGap).coerceAtLeast(0)
                    val baseSlot = available / n
                    val remainder = available % n
                    val placeables = measurables.mapIndexed { index, measurable ->
                        val slotW = baseSlot + if (index < remainder) 1 else 0
                        measurable.measure(
                            constraints.copy(minWidth = slotW, maxWidth = slotW, minHeight = clampedMinH),
                        )
                    }
                    val height = placeables.maxOf { it.height }
                        .coerceAtLeast(clampedMinH)
                        .coerceIn(constraints.minHeight, constraints.maxHeight)
                    layout(constraints.maxWidth, height) {
                        var x = 0
                        for (p in placeables) {
                            p.placeRelative(x, (height - p.height) / 2)
                            x += p.width + gap2Px
                        }
                    }
                } else {
                    val childConstraints = constraints.copy(minWidth = clampedMinW, minHeight = clampedMinH)
                    val placeables = measurables.map { it.measure(childConstraints) }
                    val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
                    val rows = mutableListOf<List<Placeable>>()
                    var currentRow = mutableListOf<Placeable>()
                    var rowWidth = 0
                    for (p in placeables) {
                        val needed = if (currentRow.isEmpty()) p.width else rowWidth + gap8Px + p.width
                        if (currentRow.isNotEmpty() && needed > maxW) {
                            rows.add(currentRow)
                            currentRow = mutableListOf(p)
                            rowWidth = p.width
                        } else {
                            currentRow.add(p)
                            rowWidth = needed
                        }
                    }
                    if (currentRow.isNotEmpty()) rows.add(currentRow)
                    val totalHeight = (
                        rows.sumOf { row -> row.maxOf { it.height } } +
                            gap8Px * (rows.size - 1).coerceAtLeast(0)
                        ).coerceIn(constraints.minHeight, constraints.maxHeight)
                    val layoutWidth = if (constraints.hasBoundedWidth) {
                        constraints.maxWidth
                    } else {
                        rows.maxOf { row -> row.sumOf { it.width } + gap8Px * (row.size - 1).coerceAtLeast(0) }
                    }
                    layout(layoutWidth, totalHeight) {
                        var y = 0
                        for (row in rows) {
                            val rowH = row.maxOf { it.height }
                            var x = 0
                            for (p in row) {
                                p.placeRelative(x, y + (rowH - p.height) / 2)
                                x += p.width + gap8Px
                            }
                            y += rowH + gap8Px
                        }
                    }
                }
            }
        }
        FlashText(subtitle, style = typography.captionDefault, color = colors.textSecondary)
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /**
     * OPT-O24-05: whether toggling this row writes the setting immediately.
     *
     * True (the normal case) moves the thumb on the spot and drops the local value as soon as the
     * stored value arrives. False is for a toggle whose change is not the write itself — a row that
     * only opens a confirmation dialog — because the switch must never show a state that no write is
     * behind: a cancelled or never-issued write would otherwise leave it on the new position for good
     * while the stored setting stayed where it was.
     */
    optimistic: Boolean = true,
) {
    val colors = FlashTheme.colors
    val haptics = rememberFlashHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    // The latch only exists for a row that writes; it re-syncs whenever the stored value arrives.
    var optimisticChecked by remember(checked) { mutableStateOf(checked) }
    val shownChecked = if (optimistic) optimisticChecked else checked
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = FlashDimensions.minTouchTarget)
            .then(if (enabled) Modifier.flashPressScale(interactionSource) else Modifier)
            .clip(FlashShapes.button)
            .background(colors.backgroundSurface)
            // Role.Switch + toggleable gives TalkBack the real on/off state and the
            // "double-tap to toggle" affordance; a clickable + contentDescription pair
            // announced the state only at first read and never on change.
            .toggleable(
                value = shownChecked,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
                onValueChange = { next ->
                    if (optimistic) optimisticChecked = next
                    haptics(FlashHaptic.Tick)
                    onCheckedChange(next)
                },
            )
            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space12)
            .semantics(mergeDescendants = true) {
                contentDescription = title
                stateDescription = if (shownChecked) "on" else "off"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            FlashText(
                text = title,
                style = FlashTheme.typography.bodyDefault,
                color = if (enabled) colors.textPrimary else colors.textTertiary,
            )
            FlashText(
                text = subtitle,
                style = FlashTheme.typography.metadataDefault,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.width(FlashSpacing.space8))
        FlashSwitch(checked = shownChecked, enabled = enabled)
    }
}

/** Flash-drawn switch: pill track + spring thumb, no Material Switch. */
@Composable
private fun FlashSwitch(checked: Boolean, enabled: Boolean = true) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val thumbOffset = animateDpAsState(
        targetValue = if (checked) SwitchThumbTravel else FlashSpacing.space2,
        animationSpec = motion.springSnappySpec(),
        label = "flashSwitchThumb",
    )
    val baseTrack = if (checked) colors.accentFill else colors.borderStrong
    val baseThumb = if (checked) colors.onAccentFill else colors.backgroundSurface
    val trackTint by animateColorAsState(
        targetValue = if (enabled) baseTrack else baseTrack.copy(alpha = 0.45f),
        animationSpec = motion.tweenFastSpec(),
        label = "flashSwitchTrack",
    )
    val thumbTint by animateColorAsState(
        targetValue = if (enabled) baseThumb else baseThumb.copy(alpha = 0.75f),
        animationSpec = motion.tweenFastSpec(),
        label = "flashSwitchThumbTint",
    )
    Box(
        Modifier
            .width(SwitchTrackWidth)
            .height(SwitchTrackHeight)
            .clip(FlashShapes.navBar)
            .background(trackTint),
    ) {
        Box(
            Modifier
                .offset {
                    IntOffset(thumbOffset.value.roundToPx(), FlashSpacing.space2.roundToPx())
                }
                .size(SwitchTrackHeight - FlashSpacing.space4)
                .clip(CircleShape)
                .background(thumbTint),
        )
    }
}

private val SwitchTrackWidth = 44.dp
private val SwitchTrackHeight = 24.dp
private val SwitchThumbTravel = SwitchTrackWidth - SwitchTrackHeight + FlashSpacing.space2

@Composable
private fun ValueRow(
    iconSpec: com.transfer.flash.ui.icons.FlashIconSpec,
    title: String,
    subtitle: String,
    value: String?,
    onClick: (() -> Unit)? = null,
    destructive: Boolean = false,
) {
    val colors = FlashTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val clickModifier = if (onClick != null) {
        Modifier
            .flashPressScale(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = title,
                onClick = onClick,
            )
    } else {
        Modifier
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = FlashDimensions.minTouchTarget)
            .clip(FlashShapes.button)
            .background(colors.backgroundSurface)
            .then(clickModifier)
            .padding(FlashSpacing.space12)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(title, subtitle, value).joinToString(", ")
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlashIcon(
            icon = iconSpec,
            tint = if (destructive) colors.textError else colors.textSecondary,
            size = FlashDimensions.iconMd,
            contentDescription = null,
        )
        Spacer(Modifier.width(FlashSpacing.space12))
        Column(Modifier.weight(1f)) {
            FlashText(
                text = title,
                style = FlashTheme.typography.bodyDefault,
                color = if (destructive) colors.textError else colors.textPrimary,
            )
            FlashText(
                text = subtitle,
                style = FlashTheme.typography.metadataDefault,
                color = colors.textTertiary,
            )
        }
        if (value != null) {
            Spacer(Modifier.width(FlashSpacing.space8))
            FlashText(
                text = value,
                style = FlashTheme.typography.metadataDefault,
                color = colors.textSecondary,
            )
        }
        if (onClick != null) {
            Spacer(Modifier.width(FlashSpacing.space4))
            FlashIcon(
                icon = FlashIcons.ChevronDown,
                tint = if (destructive) colors.textError else colors.textTertiary,
                size = FlashDimensions.iconSm,
                contentDescription = null,
                modifier = Modifier.rotate(-90f),
            )
        }
    }
}

@Composable
private fun StorageUsageCard(
    model: FlashSettingsModel,
    onRefresh: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = FlashTheme.colors
    // The host no longer measures received storage during activity start-up (OPT-O01-02 moved that database work off the
    // main thread), so the card asks for a fresh figure when it appears instead of showing "0 B" until Refresh is tapped.
    LaunchedEffect(Unit) { onRefresh() }
    val clearEnabled = FlashStorageMath.canClearReceivedFiles(
        totalBytes = model.receivedFilesBytes,
        isLoading = model.storageUsageLoading,
        hasError = model.storageUsageError,
        isClearing = model.clearingReceivedFiles,
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(FlashShapes.button)
            .background(colors.backgroundSurface)
            .padding(FlashSpacing.space12),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlashIcon(
                icon = FlashIcons.Archive,
                tint = colors.textSecondary,
                size = FlashDimensions.iconMd,
                contentDescription = null,
            )
            Spacer(Modifier.width(FlashSpacing.space12))
            Column(Modifier.weight(1f)) {
                FlashText(
                    text = "Received files",
                    style = FlashTheme.typography.bodyEmphasis,
                    color = colors.textPrimary,
                )
                FlashText(
                    text = FlashStorageMath.usageSummary(
                        totalBytes = model.receivedFilesBytes,
                        isLoading = model.storageUsageLoading,
                        hasError = model.storageUsageError,
                    ),
                    style = FlashTheme.typography.metadataDefault,
                    color = if (model.storageUsageError) colors.textError else colors.textTertiary,
                )
            }
            if (model.storageUsageLoading || model.clearingReceivedFiles) {
                FlashSettingsSpinner(
                    size = FlashDimensions.iconMd,
                    tint = colors.accentFill,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8, Alignment.End),
        ) {
            val refreshEnabled = !model.storageUsageLoading && !model.clearingReceivedFiles
            FlashSettingsTextButton(
                label = "Refresh",
                color = if (refreshEnabled) colors.textLink else colors.textTertiary,
                enabled = refreshEnabled,
                onClick = onRefresh,
                modifier = Modifier.semantics {
                    contentDescription = if (model.storageUsageLoading) {
                        "Refreshing received files storage usage"
                    } else {
                        "Refresh received files storage usage"
                    }
                },
            )
            FlashSettingsTextButton(
                label = "Clear received files",
                color = if (clearEnabled) colors.textError else colors.textTertiary,
                enabled = clearEnabled,
                onClick = onClear,
                modifier = Modifier.semantics {
                    contentDescription = if (clearEnabled) {
                        "Clear all received files"
                    } else {
                        "Clear received files unavailable"
                    }
                },
            )
        }
    }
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
private fun ResetDefaultsRow(enabled: Boolean, onClick: () -> Unit) {
    val colors = FlashTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        FlashSettingsTextButton(
            label = "Reset to defaults",
            color = if (enabled) colors.textError else colors.textTertiary,
            enabled = enabled,
            onClick = onClick,
            modifier = Modifier.semantics {
                contentDescription = if (enabled) "Reset settings to defaults" else "Settings are already at their defaults"
            },
        )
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
                text = "Reset to defaults?",
                style = FlashTheme.typography.headingMedium,
                color = colors.textPrimary,
            )
        },
        text = {
            FlashText(
                text = "Appearance, downloads, network, calling, performance and group sharing options go back to " +
                    "how Flash first shipped. Your name, save location and trusted devices stay as they are.",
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
                text = "Group file sharing changes when Flash starts. Restart now to apply it; " +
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
private fun AboutCard(model: FlashSettingsModel) {
    val colors = FlashTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(FlashShapes.button)
            .background(colors.backgroundSurface)
            .padding(FlashSpacing.space12),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
    ) {
        AboutLine("Version", model.appVersion)
        AboutLine("Protocol", model.protocolVersion)
        AboutLine("Device id", model.deviceIdShort.take(8))
        FlashText(
            text = "Flash keeps your files on your network — no cloud, no accounts.",
            style = FlashTheme.typography.metadataDefault,
            color = colors.textTertiary,
        )
    }
}

@Composable
private fun AboutLine(label: String, value: String) {
    val colors = FlashTheme.colors
    Row {
        FlashText(
            text = label,
            style = FlashTheme.typography.captionDefault,
            color = colors.textTertiary,
            modifier = Modifier.width(FlashSpacing.space40 * 2),
        )
        FlashText(
            text = value,
            style = FlashTheme.typography.captionDefault,
            color = colors.textSecondary,
        )
    }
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
