package com.transfer.flash.desktop

import com.transfer.flash.ui.chat.FlashChatTextScale
import com.transfer.flash.ui.chat.FlashQuickReactionsCodec
import com.transfer.flash.ui.settings.FlashEnterMode
import com.transfer.flash.ui.settings.FlashInterfaceScale
import com.transfer.flash.ui.settings.FlashMotionPreference
import com.transfer.flash.ui.settings.FlashNotificationSetting
import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.discovery.core.DiscoveryVisibility
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.ui.settings.FlashSettingsMath
import com.transfer.flash.ui.settings.FlashThemeMode
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashLog
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Data model for persisted desktop settings.
 */
public data class DesktopSettings(
    val themeMode: FlashThemeMode = FlashThemeMode.System,
    val discoveryMode: FlashDiscoveryMode = FlashDiscoveryMode.STANDARD,
    /** The search choice to go back to when a hidden device is shown again; never GHOST ([DiscoveryVisibility]). */
    val lastVisibleMode: FlashDiscoveryMode = FlashDiscoveryMode.STANDARD,
    val saveLocation: String = runCatching { DesktopPaths.receivedRoot().canonicalPath }.getOrDefault("FlashReceived"),
    val autoDownloadVoice: Boolean = true,
    val autoDownloadImage: Boolean = true,
    val autoDownloadVideo: Boolean = false,
    val autoDownloadFile: Boolean = false,
    val prioritiseVoiceQuality: Boolean = true,
    /** "Send smaller video in groups" (ADR-053), default off. */
    val smallerVideoForMany: Boolean = false,
    /**
     * Settings → Calling → "Calls only through a relay": force `IceTransportPolicy.Relay` when the
     * hub offers TURN, refuse the call when it does not, never fall back to direct. Default false.
     */
    val callsRelayOnly: Boolean = false,
    val dynamicAccent: Boolean = false,
    val performanceMode: FlashPerformanceMode? = null,
    val closeToTray: Boolean = true,
    /** Settings, Notifications: every pop-up at once. The kinds below only count while this is on. */
    val showNotifications: Boolean = true,
    val notifyMessages: Boolean = true,
    /** Off names the sender and leaves out what they wrote. */
    val notifyMessageText: Boolean = true,
    val notifyCalls: Boolean = true,
    val notifyTransfers: Boolean = true,
    val notifyPairing: Boolean = true,
    val autoStartOnBoot: Boolean = false,
    val windowsContextMenu: Boolean = true,
    val uiScale: Float = 1.0f,
    /**
     * Announce and sweep on virtual and tunnel adapters too (Hyper-V, VPN, VM host-only), which discovery skips by
     * default (DR5, ADR-047). For a desktop whose real network lives on an adapter that looks virtual. Read at each
     * rebind; edit `~/.flash/settings.properties` (`include_virtual_adapters=true`) and restart Flash. No settings
     * row: it is a workaround, not a preference.
     */
    val includeVirtualAdapters: Boolean = false,
    /**
     * Group file sharing via swarm transfer (SW-8). Default TRUE since 2026-10-19 (owner decision O-8: turn the
     * swarm on by default). An explicit opt-out is stored and wins over the default.
     */
    val groupSwarmEnabled: Boolean = true,
    /** Help share group files: share received file pieces with other group members. Default TRUE. */
    val swarmHelpShare: Boolean = true,
    /** Keep finished files available for others in the swarm. Default TRUE. */
    val swarmKeepFinishedFiles: Boolean = true,
    /** UI-056 / ADR-080: the handwritten launch animation when Flash starts. Default TRUE. */
    val launchAnimation: Boolean = true,
    /** UI-080: the first-run "Do you belong to an organisation?" question was answered. Default FALSE. */
    val orgChooserSeen: Boolean = false,
    /** ADR-355: one app-wide chat wallpaper (option a). */
    val chatWallpaper: FlashChatWallpaper = FlashChatWallpaper.Default,
    /** ADR-355: the "Yours" ground, `#RRGGBB`. */
    val chatWallpaperCustom: String = FlashChatWallpaper.DefaultCustomColour,
    /**
     * Task 7b: per-conversation accent colours as `conversationId=#RRGGBB;...`, owned by
     * `FlashChatAccentCodec` in `:ui:chat`. Same token as Android's DataStore key.
     */
    val chatAccents: String = "",
    /** D7 local wallpaper overrides, oldest first. */
    val chatWallpapers: String = "",
    /** ADR-406. UI effects only. */
    val powerSaverEffects: String = "off",
    /** Latest direct suggestion and local answer per chat. */
    val lookInbox: String = "",
    /** Preferred folder placement on expanded desktop windows. */
    val folderLayout: String = "bar",
    /** Empty follows the current device default (Q4). */
    val chatListDensity: String = "",
    /**
     * Task 7c: the user's chat folders as the `FlashChatFolderCodec` string, owned by `:ui:chat`.
     * Same token as Android's DataStore key.
     */
    val chatFolders: String = "",
    /** ADR-121: let the organisation hub carry readable chat text to colleagues who are not reachable directly. Default FALSE. */
    val hubContentViaHub: Boolean = false,
    /** HR7: whether new company/department announcement notifications are shown. Default TRUE. */
    val announcementNotifications: Boolean = true,
    /** Task 7a: the selected shareable `.flashtheme` document, or "" for the default palette. */
    val themePreset: String = "",
    /**
     * Task 7a (F6): the imported `.flashtheme` library. Since 2026-12-01 a JSON array of up to
     * `FlashThemeLibrary.MAX_IMPORTED` documents; an older single document still reads.
     */
    val themePresetImported: String = "",
    /** Settings -> Appearance -> "Translucent chat bars" (ADR-380 amendment 2026-12-01). */
    val chromeGlass: Boolean = true,
    /**
     * C2: Settings -> Appearance -> "Animations". The `FlashMotionPreference` token: "system",
     * "on" (always reduce) or "off" (allow motion), exactly Android's `reduce_motion_override` values.
     */
    val reduceMotionOverride: String = "system",
    /** Local chat_text_scale preference. */
    val chatTextScale: FlashChatTextScale = FlashChatTextScale.Normal,
    /** Local double_tap_react preference. */
    val doubleTapReact: Boolean = true,
    /** Local quick_reactions preference. */
    val quickReactions: List<String> = FlashQuickReactionsCodec.defaults,
    /** Local send_by_enter preference. */
    val sendByEnter: FlashEnterMode = FlashEnterMode.Platform,
) {
    /** The stored value of one switch on the Notifications page. */
    public fun notification(setting: FlashNotificationSetting): Boolean = when (setting) {
        FlashNotificationSetting.ALL -> showNotifications
        FlashNotificationSetting.MESSAGES -> notifyMessages
        FlashNotificationSetting.MESSAGE_TEXT -> notifyMessageText
        FlashNotificationSetting.CALLS -> notifyCalls
        FlashNotificationSetting.TRANSFERS -> notifyTransfers
        FlashNotificationSetting.PAIRING -> notifyPairing
    }

    public fun withNotification(setting: FlashNotificationSetting, on: Boolean): DesktopSettings = when (setting) {
        FlashNotificationSetting.ALL -> copy(showNotifications = on)
        FlashNotificationSetting.MESSAGES -> copy(notifyMessages = on)
        FlashNotificationSetting.MESSAGE_TEXT -> copy(notifyMessageText = on)
        FlashNotificationSetting.CALLS -> copy(notifyCalls = on)
        FlashNotificationSetting.TRANSFERS -> copy(notifyTransfers = on)
        FlashNotificationSetting.PAIRING -> copy(notifyPairing = on)
    }
}

/**
 * File-backed settings for the desktop shell.
 *
 * Stands in for `androidMain`'s `FlashSettingsDataStore` (a Preferences DataStore), the same way
 * [DesktopIdentityStore] stands in for `AndroidPreferencesIdentityStore`: the contract that matters
 * is "the choice survives restart", and a `Properties` file under `~/.flash/` is a faithful
 * equivalent. State layout: `~/.flash/settings.properties`.
 */
@OptIn(FlashInternalApi::class)
internal class DesktopSettingsStore(
    private val stateDir: File,
    private val syncAutoStart: (Boolean) -> Unit = { enabled ->
        if (DesktopAutoStartManager.isSupported) {
            DesktopAutoStartManager.setAutoStart(enabled)
        }
    },
    private val syncContextMenu: (Boolean, File) -> Unit = { enabled, dir ->
        if (WindowsContextMenuManager.isSupported) {
            WindowsContextMenuManager.setContextMenuEnabled(enabled, dir)
        }
    },
    private val osSyncExecutor: Executor = defaultOsSyncExecutor,
) {

    private val file = File(stateDir, "settings.properties")
    private val lock = Any()

    init {
        runCatching { stateDir.mkdirs() }
    }

    private val backup = File(stateDir, "settings.properties.bak")

    /**
     * D8: [save] replaces the file atomically, so a crash or power cut mid-write can no longer leave half a file that
     * reads as "defaults" (folders, wallpapers, accents, theme library and look inbox all live here). If the file still
     * cannot be read, the previous good copy is used instead of silently starting from defaults.
     */
    private fun load(): Properties {
        readProperties(file)?.let { return it }
        if (file.exists()) {
            FlashLog.w("SETTINGS", "settings.properties could not be read; using the previous copy")
            readProperties(backup)?.let { return it }
        }
        return Properties()
    }

    private fun readProperties(source: File): Properties? {
        if (!source.isFile) return null
        return runCatching {
            Properties().also { props -> source.inputStream().use { input: InputStream -> props.load(input) } }
        }.getOrNull()
    }

    private fun save(props: Properties) {
        runCatching {
            val temp = File(stateDir, "settings.properties.tmp")
            java.io.FileOutputStream(temp).use { output: OutputStream ->
                props.store(output, "Flash desktop settings")
                output.flush()
                (output as java.io.FileOutputStream).fd.sync()
            }
            if (file.isFile) {
                runCatching { java.nio.file.Files.copy(file.toPath(), backup.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            }
            try {
                java.nio.file.Files.move(
                    temp.toPath(),
                    file.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        }.onFailure { FlashLog.w("SETTINGS", "settings could not be saved: ${it::class.simpleName}") }
    }

    /** Loads all persisted desktop settings with sensible defaults. */
    fun loadSettings(): DesktopSettings = synchronized(lock) {
        val props = load()
        val defaultSaveLocation = runCatching { DesktopPaths.receivedRoot().canonicalPath }.getOrDefault("FlashReceived")
        DesktopSettings(
            themeMode = themeModeFromKey(props.getProperty(KEY_THEME_MODE)),
            discoveryMode = discoveryModeFromKey(props.getProperty(KEY_DISCOVERY_MODE)),
            lastVisibleMode = DiscoveryVisibility.restore(
                stored = props.getProperty(KEY_LAST_VISIBLE_MODE)?.let(::discoveryModeFromKey),
                current = discoveryModeFromKey(props.getProperty(KEY_DISCOVERY_MODE)),
            ),
            saveLocation = props.getProperty(KEY_SAVE_LOCATION, defaultSaveLocation),
            autoDownloadVoice = props.getProperty(KEY_AUTO_DOWNLOAD_VOICE, "true").toBoolean(),
            autoDownloadImage = props.getProperty(KEY_AUTO_DOWNLOAD_IMAGE, "true").toBoolean(),
            autoDownloadVideo = props.getProperty(KEY_AUTO_DOWNLOAD_VIDEO, "false").toBoolean(),
            autoDownloadFile = props.getProperty(KEY_AUTO_DOWNLOAD_FILE, "false").toBoolean(),
            prioritiseVoiceQuality = props.getProperty(KEY_PRIORITISE_VOICE_QUALITY, "true").toBoolean(),
            smallerVideoForMany = props.getProperty(KEY_SMALLER_VIDEO_FOR_MANY, "false").toBoolean(),
            callsRelayOnly = props.getProperty(KEY_CALLS_RELAY_ONLY, "false").toBoolean(),
            dynamicAccent = props.getProperty(KEY_DYNAMIC_ACCENT, "false").toBoolean(),
            performanceMode = performanceModeFromKey(props.getProperty(KEY_PERFORMANCE_MODE)),
            closeToTray = props.getProperty(KEY_CLOSE_TO_TRAY, "true").toBoolean(),
            showNotifications = props.getProperty(KEY_SHOW_NOTIFICATIONS, "true").toBoolean(),
            notifyMessages = props.getProperty(FlashNotificationSetting.MESSAGES.key, "true").toBoolean(),
            notifyMessageText = props.getProperty(FlashNotificationSetting.MESSAGE_TEXT.key, "true").toBoolean(),
            notifyCalls = props.getProperty(FlashNotificationSetting.CALLS.key, "true").toBoolean(),
            notifyTransfers = props.getProperty(FlashNotificationSetting.TRANSFERS.key, "true").toBoolean(),
            notifyPairing = props.getProperty(FlashNotificationSetting.PAIRING.key, "true").toBoolean(),
            autoStartOnBoot = props.getProperty(KEY_AUTO_START_ON_BOOT, "false").toBoolean(),
            windowsContextMenu = props.getProperty(KEY_WINDOWS_CONTEXT_MENU, "true").toBoolean(),
            // C1: NaN / Infinity in a hand-edited file used to pass coerceIn and reach the density.
            uiScale = FlashInterfaceScale.sanitize(props.getProperty(KEY_UI_SCALE)?.toFloatOrNull()),
            includeVirtualAdapters = props.getProperty(KEY_INCLUDE_VIRTUAL_ADAPTERS, "false").toBoolean(),
            groupSwarmEnabled = props.getProperty(KEY_GROUP_SWARM_ENABLED, "true").toBoolean(),
            swarmHelpShare = props.getProperty(KEY_SWARM_HELP_SHARE, "true").toBoolean(),
            swarmKeepFinishedFiles = props.getProperty(KEY_SWARM_KEEP_FINISHED_FILES, "true").toBoolean(),
            launchAnimation = props.getProperty(KEY_LAUNCH_ANIMATION, "true").toBoolean(),
            orgChooserSeen = props.getProperty(KEY_ORG_CHOOSER_SEEN, "false").toBoolean(),
            chatWallpaper = FlashChatWallpaper.fromStorageKey(props.getProperty(KEY_CHAT_WALLPAPER)),
            chatWallpaperCustom = props.getProperty(KEY_CHAT_WALLPAPER_CUSTOM)
                ?: FlashChatWallpaper.DefaultCustomColour,
            chatWallpapers = props.getProperty(KEY_CHAT_WALLPAPERS, ""),
            chatListDensity = props.getProperty(KEY_CHAT_LIST_DENSITY, ""),
            folderLayout = props.getProperty(KEY_FOLDER_LAYOUT, "bar"),
            lookInbox = props.getProperty(KEY_LOOK_INBOX, ""),
            powerSaverEffects = props.getProperty(KEY_POWER_SAVER_EFFECTS, "off"),
            chatAccents = props.getProperty(KEY_CHAT_ACCENTS, ""),
            chatFolders = props.getProperty(KEY_CHAT_FOLDERS, ""),
            hubContentViaHub = props.getProperty(KEY_HUB_CONTENT_VIA_HUB, "false").toBoolean(),
            announcementNotifications = props.getProperty(KEY_ANNOUNCEMENT_NOTIFICATIONS, "true").toBoolean(),
            themePreset = props.getProperty(KEY_THEME_PRESET, ""),
            themePresetImported = props.getProperty(KEY_THEME_PRESET_IMPORTED, ""),
            chromeGlass = props.getProperty(KEY_CHROME_GLASS, "true").toBoolean(),
            reduceMotionOverride = FlashMotionPreference.fromToken(props.getProperty(KEY_REDUCE_MOTION_OVERRIDE)).token,
            chatTextScale = FlashChatTextScale.fromToken(props.getProperty(KEY_CHAT_TEXT_SCALE)),
            doubleTapReact = props.getProperty(KEY_DOUBLE_TAP_REACT)?.toBooleanStrictOrNull() ?: true,
            quickReactions = FlashQuickReactionsCodec.decode(props.getProperty(KEY_QUICK_REACTIONS)),
            sendByEnter = FlashEnterMode.fromToken(props.getProperty(KEY_SEND_BY_ENTER)),
        )
    }

    /** Records all desktop settings to the properties file. */
    fun saveSettings(settings: DesktopSettings) {
        var shouldSyncAutoStart = false
        var shouldSyncContextMenu = false
        synchronized(lock) {
            val props = load()
            val hasAutoStartKey = props.containsKey(KEY_AUTO_START_ON_BOOT)
            val prevAutoStart = props.getProperty(KEY_AUTO_START_ON_BOOT, "false").toBoolean()
            val hasContextMenuKey = props.containsKey(KEY_WINDOWS_CONTEXT_MENU)
            val prevContextMenu = props.getProperty(KEY_WINDOWS_CONTEXT_MENU, "true").toBoolean()

            shouldSyncAutoStart = if (hasAutoStartKey) {
                prevAutoStart != settings.autoStartOnBoot
            } else {
                settings.autoStartOnBoot
            }
            shouldSyncContextMenu = if (hasContextMenuKey) {
                prevContextMenu != settings.windowsContextMenu
            } else {
                true
            }

            props.setProperty(KEY_THEME_MODE, themeModeToKey(settings.themeMode))
            props.setProperty(KEY_DISCOVERY_MODE, settings.discoveryMode.name)
            props.setProperty(KEY_LAST_VISIBLE_MODE, settings.lastVisibleMode.name)
            props.setProperty(KEY_SAVE_LOCATION, settings.saveLocation)
            props.setProperty(KEY_AUTO_DOWNLOAD_VOICE, settings.autoDownloadVoice.toString())
            props.setProperty(KEY_AUTO_DOWNLOAD_IMAGE, settings.autoDownloadImage.toString())
            props.setProperty(KEY_AUTO_DOWNLOAD_VIDEO, settings.autoDownloadVideo.toString())
            props.setProperty(KEY_AUTO_DOWNLOAD_FILE, settings.autoDownloadFile.toString())
            props.setProperty(KEY_PRIORITISE_VOICE_QUALITY, settings.prioritiseVoiceQuality.toString())
            props.setProperty(KEY_SMALLER_VIDEO_FOR_MANY, settings.smallerVideoForMany.toString())
            props.setProperty(KEY_CALLS_RELAY_ONLY, settings.callsRelayOnly.toString())
            props.setProperty(KEY_DYNAMIC_ACCENT, settings.dynamicAccent.toString())
            props.setProperty(KEY_CLOSE_TO_TRAY, settings.closeToTray.toString())
            for (kind in FlashNotificationSetting.entries) {
                props.setProperty(kind.key, settings.notification(kind).toString())
            }
            props.setProperty(KEY_AUTO_START_ON_BOOT, settings.autoStartOnBoot.toString())
            props.setProperty(KEY_WINDOWS_CONTEXT_MENU, settings.windowsContextMenu.toString())
            props.setProperty(KEY_UI_SCALE, FlashInterfaceScale.sanitize(settings.uiScale).toString())
            props.setProperty(KEY_INCLUDE_VIRTUAL_ADAPTERS, settings.includeVirtualAdapters.toString())
            props.setProperty(KEY_GROUP_SWARM_ENABLED, settings.groupSwarmEnabled.toString())
            props.setProperty(KEY_SWARM_HELP_SHARE, settings.swarmHelpShare.toString())
            props.setProperty(KEY_SWARM_KEEP_FINISHED_FILES, settings.swarmKeepFinishedFiles.toString())
            props.setProperty(KEY_LAUNCH_ANIMATION, settings.launchAnimation.toString())
            props.setProperty(KEY_ORG_CHOOSER_SEEN, settings.orgChooserSeen.toString())
            props.setProperty(KEY_CHAT_WALLPAPER, settings.chatWallpaper.storageKey)
            props.setProperty(KEY_CHAT_WALLPAPER_CUSTOM, settings.chatWallpaperCustom)
            props.setProperty(KEY_CHAT_WALLPAPERS, settings.chatWallpapers)
            props.setProperty(KEY_CHAT_LIST_DENSITY, settings.chatListDensity)
            props.setProperty(KEY_FOLDER_LAYOUT, settings.folderLayout)
            props.setProperty(KEY_LOOK_INBOX, settings.lookInbox)
            props.setProperty(KEY_POWER_SAVER_EFFECTS, settings.powerSaverEffects)
            props.setProperty(KEY_CHAT_ACCENTS, settings.chatAccents)
            props.setProperty(KEY_CHAT_FOLDERS, settings.chatFolders)
            props.setProperty(KEY_HUB_CONTENT_VIA_HUB, settings.hubContentViaHub.toString())
            props.setProperty(KEY_ANNOUNCEMENT_NOTIFICATIONS, settings.announcementNotifications.toString())
            props.setProperty(KEY_THEME_PRESET, settings.themePreset)
            props.setProperty(KEY_THEME_PRESET_IMPORTED, settings.themePresetImported)
            props.setProperty(KEY_CHROME_GLASS, settings.chromeGlass.toString())
            props.setProperty(KEY_CHAT_TEXT_SCALE, settings.chatTextScale.token)
            props.setProperty(KEY_DOUBLE_TAP_REACT, settings.doubleTapReact.toString())
            props.setProperty(KEY_QUICK_REACTIONS, FlashQuickReactionsCodec.encode(settings.quickReactions))
            props.setProperty(KEY_SEND_BY_ENTER, settings.sendByEnter.token)
            props.setProperty(
                KEY_REDUCE_MOTION_OVERRIDE,
                FlashMotionPreference.fromToken(settings.reduceMotionOverride).token,
            )
            if (settings.performanceMode != null) {
                props.setProperty(KEY_PERFORMANCE_MODE, settings.performanceMode.name)
            } else {
                props.remove(KEY_PERFORMANCE_MODE)
            }
            save(props)
        }
        // Run registry subprocesses off the caller/UI thread and only when OS-backed flags actually change.
        if (shouldSyncAutoStart || shouldSyncContextMenu) {
            val autoStart = settings.autoStartOnBoot
            val contextMenu = settings.windowsContextMenu
            osSyncExecutor.execute {
                if (shouldSyncAutoStart) syncAutoStart(autoStart)
                if (shouldSyncContextMenu) syncContextMenu(contextMenu, stateDir)
            }
        }
    }

    /** The stored Appearance selection, or [FlashThemeMode.System] if unset or unreadable. */
    fun themeMode(): FlashThemeMode = loadSettings().themeMode

    /** Records the Appearance selection. A failure here is swallowed — see the class KDoc. */
    fun setThemeMode(mode: FlashThemeMode) {
        saveSettings(loadSettings().copy(themeMode = mode))
    }

    /**
     * The dark/light decision for the whole desktop window.
     *
     * Delegates to the SHARED resolver rather than repeating the `when`, so desktop and Android
     * cannot drift on what "System" means. `systemDark` is supplied by the caller because
     * `isSystemInDarkTheme()` is a `@Composable` read and this is plain code.
     */
    fun isDarkTheme(mode: FlashThemeMode, systemDark: Boolean): Boolean =
        FlashSettingsMath.resolveDarkTheme(mode = mode, systemDark = systemDark)

    internal companion object {
        private val defaultOsSyncExecutor: Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "flash-settings-os-sync").apply { isDaemon = true }
        }
        const val KEY_THEME_MODE: String = "theme_mode"
        const val KEY_HUB_CONTENT_VIA_HUB: String = "hub_content_via_hub"
        const val KEY_ANNOUNCEMENT_NOTIFICATIONS: String = "announcement_notifications"
        const val KEY_DISCOVERY_MODE: String = "discovery_mode"
        const val KEY_LAST_VISIBLE_MODE: String = "discovery_mode_when_visible"
        const val KEY_SAVE_LOCATION: String = "save_location"
        const val KEY_AUTO_DOWNLOAD_VOICE: String = "auto_download_voice"
        const val KEY_AUTO_DOWNLOAD_IMAGE: String = "auto_download_image"
        const val KEY_AUTO_DOWNLOAD_VIDEO: String = "auto_download_video"
        const val KEY_AUTO_DOWNLOAD_FILE: String = "auto_download_file"
        const val KEY_PRIORITISE_VOICE_QUALITY: String = "prioritise_voice_quality"
        const val KEY_SMALLER_VIDEO_FOR_MANY: String = "smaller_video_for_many"
        /** Same token as Android's `FlashSettingsDataStore.Keys.callsRelayOnly`. */
        const val KEY_CALLS_RELAY_ONLY: String = "calls_relay_only"
        const val KEY_DYNAMIC_ACCENT: String = "dynamic_accent"
        const val KEY_PERFORMANCE_MODE: String = "performance_mode"
        const val KEY_CLOSE_TO_TRAY: String = "close_to_tray"
        /** The same as `FlashNotificationSetting.ALL.key`; the other kinds use their own keys. */
        const val KEY_SHOW_NOTIFICATIONS: String = "show_notifications"
        const val KEY_AUTO_START_ON_BOOT: String = "auto_start_on_boot"
        const val KEY_WINDOWS_CONTEXT_MENU: String = "windows_context_menu"
        const val KEY_UI_SCALE: String = "ui_scale"
        const val KEY_INCLUDE_VIRTUAL_ADAPTERS: String = "include_virtual_adapters"
        const val KEY_GROUP_SWARM_ENABLED: String = "group_swarm_enabled"
        const val KEY_SWARM_HELP_SHARE: String = "swarm_help_share"
        const val KEY_SWARM_KEEP_FINISHED_FILES: String = "swarm_keep_finished_files"
        const val KEY_LAUNCH_ANIMATION: String = "launch_animation"
        /** Same token as Android's `FlashSettingsDataStore.Keys.orgChooserSeen`. */
        const val KEY_ORG_CHOOSER_SEEN: String = "org_chooser_seen"
        const val KEY_CHAT_WALLPAPER: String = "chat_wallpaper"
        const val KEY_CHAT_WALLPAPER_CUSTOM: String = "chat_wallpaper_custom"
        /** Task 7b: same snake_case token as Android's `FlashSettingsDataStore.Keys.chatAccents`. */
        const val KEY_CHAT_ACCENTS: String = "chat_accents"
        /** D7 local wallpaper overrides, oldest first. */
        const val KEY_CHAT_WALLPAPERS: String = "chat_wallpapers"
        const val KEY_POWER_SAVER_EFFECTS: String = "power_saver_effects"
        const val KEY_LOOK_INBOX: String = "look_inbox"
        const val KEY_FOLDER_LAYOUT: String = "folder_layout"
        const val KEY_CHAT_LIST_DENSITY: String = "chat_list_density"
        /** Task 7c: same snake_case token as Android's `FlashSettingsDataStore.Keys.chatFolders`. */
        const val KEY_CHAT_FOLDERS: String = "chat_folders"
        /** Task 7a: same snake_case token as Android's `FlashSettingsDataStore.Keys.themePreset`. */
        const val KEY_THEME_PRESET: String = "theme_preset"
        /** Task 7a (F6): same token as Android's `Keys.themePresetImported`. */
        const val KEY_THEME_PRESET_IMPORTED: String = "theme_preset_imported"
        /** 2026-12-01: same token as Android's `Keys.chromeGlass` (Android gained it 2026-12-05). */
        const val KEY_CHROME_GLASS: String = "chrome_glass"
        /** Same key as Android. */
        const val KEY_SEND_BY_ENTER = "send_by_enter"
        /** Same key as Android. */
        const val KEY_QUICK_REACTIONS = "quick_reactions"
        /** Same key as Android. */
        const val KEY_DOUBLE_TAP_REACT = "double_tap_react"
        /** Same key as Android. */
        const val KEY_CHAT_TEXT_SCALE = "chat_text_scale"
        /** C2: same token and values as Android's `Keys.reduceMotionOverride`. */
        const val KEY_REDUCE_MOTION_OVERRIDE: String = "reduce_motion_override"

        /** Same three tokens `FlashSettingsDataStore.THEME_MODE_*` uses. */
        const val THEME_MODE_SYSTEM: String = "system"
        const val THEME_MODE_LIGHT: String = "light"
        const val THEME_MODE_DARK: String = "dark"

        /**
         * Key → mode. An absent, empty or unrecognised key reads as [FlashThemeMode.System].
         */
        fun themeModeFromKey(key: String?): FlashThemeMode = when (key) {
            THEME_MODE_LIGHT -> FlashThemeMode.Light
            THEME_MODE_DARK -> FlashThemeMode.Dark
            else -> FlashThemeMode.System
        }

        fun themeModeToKey(mode: FlashThemeMode): String = when (mode) {
            FlashThemeMode.Light -> THEME_MODE_LIGHT
            FlashThemeMode.Dark -> THEME_MODE_DARK
            FlashThemeMode.System -> THEME_MODE_SYSTEM
        }

        /** Every tier by name, so a new one cannot be saved and then read back as Automatic (ULTRA_LOW was). */
        fun performanceModeFromKey(key: String?): FlashPerformanceMode? =
            FlashPerformanceMode.entries.firstOrNull { it.name == key?.trim()?.uppercase() }

        fun discoveryModeFromKey(key: String?): FlashDiscoveryMode = runCatching {
            if (key != null) FlashDiscoveryMode.valueOf(key.trim().uppercase()) else FlashDiscoveryMode.STANDARD
        }.getOrDefault(FlashDiscoveryMode.STANDARD)
    }
}
