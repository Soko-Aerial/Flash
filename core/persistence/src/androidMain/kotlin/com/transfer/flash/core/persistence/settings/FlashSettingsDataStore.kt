package com.transfer.flash.core.persistence.settings

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/**
 * Typed wrapper around Jetpack Preferences DataStore holding every user-facing
 * setting required by core-upgrade-plan step C1.5 / capability A14.
 *
 * Construction contract:
 * - Takes a file-producing lambda instead of a Context so it is constructible
 *   and unit-testable on the plain JVM (datastore-preferences-core ships a JVM
 *   target per the official KMP setup guide).
 * - The lambda MUST return the same [File] path on every invocation and that
 *   file MUST have the `.preferences_pb` extension (enforced by
 *   PreferenceDataStoreFactory.create).
 * - The app layer provides a long-lived scope and treats the instance as a
 *   SINGLETON per file: never create more than one DataStore instance for the
 *   same file in a process, otherwise reading/updating throws
 *   IllegalStateException ("multiple DataStores active for the same file").
 *
 * Error handling:
 * - CorruptionException (unparseable preferences_pb) is handled by
 *   ReplaceFileCorruptionHandler returning emptyPreferences(), i.e. corrupted
 *   settings reset to defaults rather than crashing reads forever.
 * - IOException while reading is caught and mapped to emptyPreferences()
 *   following the documented graceful-read pattern.
 *
 * Key naming uses stable snake_case names under no prefix; renaming a key here
 * would silently reset the user's value, so treat key strings as migration-
 * sensitive (C1.5 "migration-safe key naming").
 */
public class FlashSettingsDataStore(
    produceFile: () -> File,
    /**
     * Scope in which DataStore performs its IO. Provided by the app layer
     * (e.g. an application-scoped CoroutineScope injected via DI, C0.5);
     * defaults to Dispatchers.IO + SupervisorJob for standalone/JVM use.
     */
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
) {
    public object Keys {
        /** Local chat preference shared with the desktop. */
        public val chatTextScale: Preferences.Key<String> = stringPreferencesKey("chat_text_scale")
        /** Local chat preference shared with the desktop. */
        public val doubleTapReact: Preferences.Key<Boolean> = booleanPreferencesKey("double_tap_react")
        /** Local chat preference shared with the desktop. */
        public val quickReactions: Preferences.Key<String> = stringPreferencesKey("quick_reactions")
        /** Local chat preference shared with the desktop. */
        public val sendByEnter: Preferences.Key<String> = stringPreferencesKey("send_by_enter")
        public val themeMode: Preferences.Key<String> = stringPreferencesKey("theme_mode")
        public val dynamicAccent: Preferences.Key<Boolean> = booleanPreferencesKey("dynamic_accent")
        public val hapticsEnabled: Preferences.Key<Boolean> = booleanPreferencesKey("haptics_enabled")
        public val reduceMotionOverride: Preferences.Key<String> = stringPreferencesKey("reduce_motion_override")
        public val soundsEnabled: Preferences.Key<Boolean> = booleanPreferencesKey("sounds_enabled")
        public val autoAcceptTrusted: Preferences.Key<Boolean> = booleanPreferencesKey("auto_accept_trusted")
        public val backgroundTransfers: Preferences.Key<Boolean> = booleanPreferencesKey("background_transfers")
        public val autoDownloadVoice: Preferences.Key<Boolean> = booleanPreferencesKey("auto_download_voice")
        public val autoDownloadImage: Preferences.Key<Boolean> = booleanPreferencesKey("auto_download_image")
        public val autoDownloadVideo: Preferences.Key<Boolean> = booleanPreferencesKey("auto_download_video")
        public val autoDownloadFile: Preferences.Key<Boolean> = booleanPreferencesKey("auto_download_file")
        public val prioritiseVoiceQuality: Preferences.Key<Boolean> =
            booleanPreferencesKey("prioritise_voice_quality")
        public val smallerVideoForMany: Preferences.Key<Boolean> =
            booleanPreferencesKey("smaller_video_for_many")
        /**
         * Settings → Calling → "Calls only through a relay". Same token as the desktop store
         * (`DesktopSettingsStore.KEY_CALLS_RELAY_ONLY`) so the two hosts agree on the vocabulary.
         */
        public val callsRelayOnly: Preferences.Key<Boolean> =
            booleanPreferencesKey("calls_relay_only")
        public val performanceMode: Preferences.Key<String> = stringPreferencesKey("performance_mode")
        public val saveLocationUri: Preferences.Key<String> = stringPreferencesKey("save_location_uri")
        public val retentionDays: Preferences.Key<Int> = intPreferencesKey("retention_days")
        public val displayName: Preferences.Key<String> = stringPreferencesKey("display_name")
        public val groupSwarmEnabled: Preferences.Key<Boolean> = booleanPreferencesKey("group_swarm_enabled")
        public val swarmHelpShare: Preferences.Key<Boolean> = booleanPreferencesKey("swarm_help_share")
        public val swarmKeepFinishedFiles: Preferences.Key<Boolean> = booleanPreferencesKey("swarm_keep_finished_files")
        public val launchAnimation: Preferences.Key<Boolean> = booleanPreferencesKey("launch_animation")
        public val orgChooserSeen: Preferences.Key<Boolean> = booleanPreferencesKey("org_chooser_seen")
        /**
         * "Translucent chat bars" (ADR-380 amendment; CHROME-BACKDROP-BLUR D9 / Q2). The same token
         * the desktop has stored since 2026-12-01 (`DesktopSettingsStore.KEY_CHROME_GLASS`).
         */
        public val chromeGlass: Preferences.Key<Boolean> = booleanPreferencesKey("chrome_glass")
        /** ADR-355: one app-wide chat wallpaper, stored as [FlashChatWallpaper.storageKey]. */
        public val chatWallpaper: Preferences.Key<String> = stringPreferencesKey("chat_wallpaper")
        /** ADR-355: the "Yours" ground, `#RRGGBB`. Only read when the wallpaper is Custom. */
        public val chatWallpaperCustom: Preferences.Key<String> = stringPreferencesKey("chat_wallpaper_custom")
        /**
         * Task 7b: per-conversation accent colours as `conversationId=#RRGGBB;...`, owned by
         * `FlashChatAccentCodec` in `:ui:chat`. Same token as the desktop store, so the two hosts
         * agree on the vocabulary.
         */
        public val chatAccents: Preferences.Key<String> = stringPreferencesKey("chat_accents")
        /** Local power_saver_effects preference. */
        public val powerSaverEffects: Preferences.Key<String> = stringPreferencesKey("power_saver_effects")
        /** Local look_inbox preference. */
        public val lookInbox: Preferences.Key<String> = stringPreferencesKey("look_inbox")
        /** Local chat_list_density preference. */
        public val chatListDensity: Preferences.Key<String> = stringPreferencesKey("chat_list_density")
        /** Local chat_wallpapers preference. */
        public val chatWallpapers: Preferences.Key<String> = stringPreferencesKey("chat_wallpapers")
        /**
         * Task 7c: the user's chat folders as the `FlashChatFolderCodec` string, owned by `:ui:chat`.
         * Same token as the desktop store, so the two hosts agree on the vocabulary.
         */
        public val chatFolders: Preferences.Key<String> = stringPreferencesKey("chat_folders")
        /**
         * Task 7a: the selected shareable `.flashtheme` preset (its encoded JSON), or "" for the
         * default palette. Stored as the document itself so an imported preset survives restart
         * with no separate file management.
         */
        public val themePreset: Preferences.Key<String> = stringPreferencesKey("theme_preset")

        /**
         * Task 7a (F6): the imported library or a legacy single `.flashtheme` document, kept separately from
         * [themePreset] so choosing a built-in preset does not erase the user's own theme.
         */
        public val themePresetImported: Preferences.Key<String> = stringPreferencesKey("theme_preset_imported")
    }

    public companion object {
        public const val THEME_MODE_SYSTEM: String = "system"
        public const val THEME_MODE_LIGHT: String = "light"
        public const val THEME_MODE_DARK: String = "dark"

        public const val MOTION_OVERRIDE_SYSTEM: String = "system"
        public const val MOTION_OVERRIDE_ON: String = "on"
        public const val MOTION_OVERRIDE_OFF: String = "off"

        /**
         * Maps a [Keys.reduceMotionOverride] token to the tri-state
         * `com.transfer.flash.core.common.perf.FlashMotionPolicy` wants: true = always reduce,
         * false = allow motion, **null = follow the platform**.
         *
         * Lives here, beside the tokens, so `:core:common` never has to know the persisted
         * vocabulary and the motion policy stays a pure function of already-decoded inputs.
         */
        public fun motionOverrideForcesReduce(token: String?): Boolean? = when (token) {
            MOTION_OVERRIDE_ON -> true
            MOTION_OVERRIDE_OFF -> false
            else -> null
        }

        public const val DEFAULT_RETENTION_DAYS: Int = 365
    }

    private val dataStore = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = scope,
        produceFile = produceFile,
    )

    private val preferences: Flow<Preferences> = dataStore.data
        .catch { throwable ->
            if (throwable is IOException) emit(emptyPreferences()) else throw throwable
        }

    public val themeMode: Flow<String> =
        preferences.map { it[Keys.themeMode] ?: THEME_MODE_SYSTEM }

    /** Default FALSE: matches the shipped UI default (dynamic accent is opt-in, UI-049). */
    public val dynamicAccent: Flow<Boolean> =
        preferences.map { it[Keys.dynamicAccent] ?: false }

    public val hapticsEnabled: Flow<Boolean> =
        preferences.map { it[Keys.hapticsEnabled] ?: true }

    public val reduceMotionOverride: Flow<String> =
        preferences.map { it[Keys.reduceMotionOverride] ?: MOTION_OVERRIDE_SYSTEM }

    /** Stored chat_text_scale preference, decoded by the chat UI. */
    public val chatTextScale: Flow<String> = preferences.map { it.asMap()[Keys.chatTextScale] as? String ?: "100" }

    /** Persist the local chat_text_scale choice. */
    public suspend fun setChatTextScale(value: String) {
        dataStore.edit { it[Keys.chatTextScale] = value }
    }

    /** Stored double_tap_react preference, decoded by the chat UI. */
    public val doubleTapReact: Flow<Boolean> = preferences.map { it.asMap()[Keys.doubleTapReact] as? Boolean ?: true }

    /** Persist the local double_tap_react choice. */
    public suspend fun setDoubleTapReact(value: Boolean) {
        dataStore.edit { it[Keys.doubleTapReact] = value }
    }

    /** Stored quick_reactions preference, decoded by the chat UI. */
    public val quickReactions: Flow<String> = preferences.map { it.asMap()[Keys.quickReactions] as? String ?: "" }

    /** Persist the local quick_reactions choice. */
    public suspend fun setQuickReactions(value: String) {
        dataStore.edit { it[Keys.quickReactions] = value }
    }

    /** Stored send_by_enter preference, decoded by the chat UI. */
    public val sendByEnter: Flow<String> = preferences.map { it.asMap()[Keys.sendByEnter] as? String ?: "platform" }

    /** Persist the local send_by_enter choice. */
    public suspend fun setSendByEnter(value: String) {
        dataStore.edit { it[Keys.sendByEnter] = value }
    }

    /** [reduceMotionOverride] decoded for `FlashMotionPolicy`; null means "follow the platform". */
    public val reduceMotionOverrideForcesReduce: Flow<Boolean?> =
        preferences.map { motionOverrideForcesReduce(it[Keys.reduceMotionOverride]) }

    /** Default FALSE: sounds are opt-in only (owner decision D6, UI-040). */
    public val soundsEnabled: Flow<Boolean> =
        preferences.map { it[Keys.soundsEnabled] ?: false }

    public val autoAcceptTrusted: Flow<Boolean> =
        preferences.map { it[Keys.autoAcceptTrusted] ?: false }

    /** Keep transfers running when the app leaves the foreground (UI-049). Default FALSE. */
    public val backgroundTransfers: Flow<Boolean> =
        preferences.map { it[Keys.backgroundTransfers] ?: false }

    /**
     * Bug 3: per-MIME auto-download of inbound offers, resolved in the chat bubble.
     * Defaults (owner decision): voice + images auto-download (TRUE); videos + files ask (FALSE).
     */
    public val autoDownloadVoice: Flow<Boolean> =
        preferences.map { it[Keys.autoDownloadVoice] ?: true }

    public val autoDownloadImage: Flow<Boolean> =
        preferences.map { it[Keys.autoDownloadImage] ?: true }

    public val autoDownloadVideo: Flow<Boolean> =
        preferences.map { it[Keys.autoDownloadVideo] ?: false }

    public val autoDownloadFile: Flow<Boolean> =
        preferences.map { it[Keys.autoDownloadFile] ?: false }

    /**
     * Spend a congested link on voice before video in a video call. Default TRUE.
     *
     * Default-on because the failure it prevents is worse than the one it causes: a caller who
     * cannot be understood has lost the call, whereas a caller whose picture went soft for a few
     * seconds has not. Turning it off restores WebRTC's symmetric treatment of the two streams
     * and disables the adaptive governor in `core:calling` entirely.
     */
    public val prioritiseVoiceQuality: Flow<Boolean> =
        preferences.map { it[Keys.prioritiseVoiceQuality] ?: true }

    /**
     * "Send smaller video in groups" (ADR-053): in a group video call, send this device's video at
     * 540p to two people and 360p to three or more. Default off; the CPU warning offers it.
     */
    public val smallerVideoForMany: Flow<Boolean> =
        preferences.map { it[Keys.smallerVideoForMany] ?: false }

    /**
     * "Calls only through a relay" (Settings → Calling). Default FALSE: a direct path is what a LAN
     * install expects, and forcing the relay costs TURN quota and bandwidth.
     *
     * When on, the call resolver forces `IceTransportPolicy.Relay` if the hub offers a TURN server,
     * and refuses the call when it does not — it never falls back to a direct path.
     */
    public val callsRelayOnly: Flow<Boolean> =
        preferences.map { it[Keys.callsRelayOnly] ?: false }

    /**
     * The pinned [FlashPerformanceMode], or **null meaning "detect from the hardware"**.
     *
     * Null is the shipped default and it is what makes the tiers detect themselves on first run
     * with no first-run flag anywhere: an unset preference is auto, auto is resolved on every
     * boot, and so is a token this build does not recognise (see
     * [FlashPerformanceMode.fromKey]). The host resolves auto by classifying the device; nothing
     * writes the detected value back, because a device that gains a capability — or an OEM update
     * that fixes an under-reported `totalMem` — should be re-read rather than remembered.
     */
    public val performanceMode: Flow<FlashPerformanceMode?> =
        preferences.map { FlashPerformanceMode.fromKey(it[Keys.performanceMode]) }

    public val saveLocationUri: Flow<String?> =
        preferences.map { it[Keys.saveLocationUri] }

    /** Retention window in days feeding C1.6 ([com.transfer.flash.core.persistence.retention]). 0 disables retention pruning. */
    public val retentionDays: Flow<Int> =
        preferences.map { it[Keys.retentionDays] ?: DEFAULT_RETENTION_DAYS }

    public val displayName: Flow<String> =
        preferences.map { it[Keys.displayName].orEmpty() }

    /**
     * Group file sharing via swarm transfer (SW-8). Default TRUE since 2026-10-19 (owner decision O-8: turn the
     * swarm on by default). An explicit opt-out is stored and wins over the default. Takes effect after app restart.
     */
    public val groupSwarmEnabled: Flow<Boolean> =
        preferences.map { it[Keys.groupSwarmEnabled] ?: true }

    /** Help share group files: share received file pieces with other group members. Default TRUE. */
    public val swarmHelpShare: Flow<Boolean> =
        preferences.map { it[Keys.swarmHelpShare] ?: true }

    /** Keep finished files available for others in the swarm. Default TRUE. */
    public val swarmKeepFinishedFiles: Flow<Boolean> =
        preferences.map { it[Keys.swarmKeepFinishedFiles] ?: true }

    /**
     * UI-056 / ADR-080: play the handwritten "Flash" launch animation on a cold start. Default TRUE.
     * Read once per process, before the first frame, so a change takes effect on the next cold start.
     */
    public val launchAnimation: Flow<Boolean> =
        preferences.map { it[Keys.launchAnimation] ?: true }

    /**
     * UI-080: the first-run "Do you belong to an organisation?" question was answered (any of its three answers). Default
     * FALSE; once true the chooser never shows again on this install.
     */
    public val orgChooserSeen: Flow<Boolean> =
        preferences.map { it[Keys.orgChooserSeen] ?: false }

    /** "Translucent chat bars". Default TRUE, the look Android has had without a setting. */
    public val chromeGlass: Flow<Boolean> =
        preferences.map { it[Keys.chromeGlass] ?: true }

    /**
     * ADR-355: the app-wide chat wallpaper. Unset, blank or unknown reads as
     * [FlashChatWallpaper.Default], so this can never fail a launch on an older file.
     */
    public val chatWallpaper: Flow<FlashChatWallpaper> =
        preferences.map { FlashChatWallpaper.fromStorageKey(it[Keys.chatWallpaper]) }

    /** ADR-355: the "Yours" ground. A blank or unparseable value reads as the mock's default. */
    public val chatWallpaperCustom: Flow<String> =
        preferences.map { it[Keys.chatWallpaperCustom] ?: FlashChatWallpaper.DefaultCustomColour }

    /**
     * Task 7b: the stored `conversationId=#RRGGBB;...` accent map. "" (the default) means no chat
     * has an accent; the codec drops anything malformed, so this flow never throws on a bad value.
     */
    public val chatAccents: Flow<String> =
        preferences.map { it[Keys.chatAccents].orEmpty() }

    /**
     * Task 7c: the stored chat folders. "" (the default) means the user made none; the codec drops
     * anything malformed, so this flow never throws on a bad value.
     */
    public val chatFolders: Flow<String> =
        preferences.map { it[Keys.chatFolders].orEmpty() }

    /** Task 7a: the selected `.flashtheme` document, or "" for the default palette. */
    public val themePreset: Flow<String> =
        preferences.map { it[Keys.themePreset].orEmpty() }

    /** Task 7a (F6): the last imported `.flashtheme` document, or "" when nothing was imported. */
    public val themePresetImported: Flow<String> =
        preferences.map { it.asMap()[Keys.themePresetImported] as? String ?: "" }

    public suspend fun setThemePresetImported(value: String) {
        dataStore.edit { it[Keys.themePresetImported] = value }
    }

    /** Apply a library operation and its selection in one serialized read-modify-write. */
    public suspend fun setThemePresetImported(transform: (library: String, selection: String) -> Pair<String, String>) {
        dataStore.edit {
            val values = it.asMap()
            val (library, selection) = transform(
                values[Keys.themePresetImported] as? String ?: "",
                values[Keys.themePreset] as? String ?: "",
            )
            it[Keys.themePresetImported] = library
            it[Keys.themePreset] = selection
        }
    }

    public suspend fun setThemeMode(value: String) {
        dataStore.edit { it[Keys.themeMode] = value }
    }

    public suspend fun setDynamicAccent(value: Boolean) {
        dataStore.edit { it[Keys.dynamicAccent] = value }
    }

    public suspend fun setHapticsEnabled(value: Boolean) {
        dataStore.edit { it[Keys.hapticsEnabled] = value }
    }

    public suspend fun setReduceMotionOverride(value: String) {
        dataStore.edit { it[Keys.reduceMotionOverride] = value }
    }

    public suspend fun setSoundsEnabled(value: Boolean) {
        dataStore.edit { it[Keys.soundsEnabled] = value }
    }

    public suspend fun setAutoAcceptTrusted(value: Boolean) {
        dataStore.edit { it[Keys.autoAcceptTrusted] = value }
    }

    public suspend fun setBackgroundTransfers(value: Boolean) {
        dataStore.edit { it[Keys.backgroundTransfers] = value }
    }

    public suspend fun setAutoDownloadVoice(value: Boolean) {
        dataStore.edit { it[Keys.autoDownloadVoice] = value }
    }

    public suspend fun setAutoDownloadImage(value: Boolean) {
        dataStore.edit { it[Keys.autoDownloadImage] = value }
    }

    public suspend fun setAutoDownloadVideo(value: Boolean) {
        dataStore.edit { it[Keys.autoDownloadVideo] = value }
    }

    public suspend fun setAutoDownloadFile(value: Boolean) {
        dataStore.edit { it[Keys.autoDownloadFile] = value }
    }

    public suspend fun setPrioritiseVoiceQuality(value: Boolean) {
        dataStore.edit { it[Keys.prioritiseVoiceQuality] = value }
    }

    public suspend fun setSmallerVideoForMany(value: Boolean) {
        dataStore.edit { it[Keys.smallerVideoForMany] = value }
    }

    public suspend fun setCallsRelayOnly(value: Boolean) {
        dataStore.edit { it[Keys.callsRelayOnly] = value }
    }

    /** Pins a tier, or restores hardware detection when [value] is null. */
    public suspend fun setPerformanceMode(value: FlashPerformanceMode?) {
        dataStore.edit { it[Keys.performanceMode] = FlashPerformanceMode.toKey(value) }
    }

    public suspend fun setSaveLocationUri(value: String?) {
        dataStore.edit { prefs ->
            if (value == null) prefs.remove(Keys.saveLocationUri) else prefs[Keys.saveLocationUri] = value
        }
    }

    public suspend fun setRetentionDays(value: Int) {
        dataStore.edit { it[Keys.retentionDays] = value }
    }

    public suspend fun setGroupSwarmEnabled(value: Boolean) {
        dataStore.edit { it[Keys.groupSwarmEnabled] = value }
    }

    public suspend fun setLaunchAnimation(value: Boolean) {
        dataStore.edit { it[Keys.launchAnimation] = value }
    }

    public suspend fun setOrgChooserSeen() {
        dataStore.edit { it[Keys.orgChooserSeen] = true }
    }

    public suspend fun setChromeGlass(value: Boolean) {
        dataStore.edit { it[Keys.chromeGlass] = value }
    }

    /** ADR-355: stores the app-wide chat wallpaper by its stable [FlashChatWallpaper.storageKey]. */
    public suspend fun setChatWallpaper(value: FlashChatWallpaper) {
        dataStore.edit { it[Keys.chatWallpaper] = value.storageKey }
    }

    /** ADR-355: stores the "Yours" ground; the sheet only offers values it can parse. */
    public suspend fun setChatWallpaperCustom(value: String) {
        dataStore.edit { it[Keys.chatWallpaperCustom] = value }
    }

    /** Task 7b: stores the per-conversation accent map; "" clears every chat's accent. */
    public suspend fun setChatAccents(value: String) {
        dataStore.edit { it[Keys.chatAccents] = value }
    }

    /**
     * Task 7b (F6): read-modify-write the accent document **inside one edit**.
     *
     * The host used to read `chatAccents.first()` and then call [setChatAccents] separately, so two
     * conversations changed at the same moment could overwrite each other's accent. A transform is
     * applied to the value the edit actually sees, which closes that window.
     */
    public suspend fun updateChatAccents(transform: (String) -> String) {
        dataStore.edit { prefs ->
            prefs[Keys.chatAccents] = transform(prefs[Keys.chatAccents].orEmpty())
        }
    }

    /** Task 7c: stores the user's chat folders; "" removes every custom folder. */
    public suspend fun setChatFolders(value: String) {
        dataStore.edit { it[Keys.chatFolders] = value }
    }

    /** Task 7a: stores the selected `.flashtheme` document; "" restores the default palette. */
    public suspend fun setThemePreset(value: String) {
        dataStore.edit { it[Keys.themePreset] = value }
    }

    public suspend fun setSwarmHelpShare(value: Boolean) {
        dataStore.edit { it[Keys.swarmHelpShare] = value }
    }

    public suspend fun setSwarmKeepFinishedFiles(value: Boolean) {
        dataStore.edit { it[Keys.swarmKeepFinishedFiles] = value }
    }

    public suspend fun setDisplayName(value: String) {
        dataStore.edit { it[Keys.displayName] = value }
    }

    /** Stored chat_wallpapers token, validated by the shared UI. */
    public val chatWallpapers: Flow<String> = preferences.map { it.asMap()[Keys.chatWallpapers] as? String ?: "" }

    /** Persist the shared chat_wallpapers token. */
    public suspend fun setChatWallpapers(value: String) {
        dataStore.edit { it[Keys.chatWallpapers] = value }
    }

    /** Merge concurrent pane edits against the latest map. */
    public suspend fun updateChatWallpapers(transform: (String) -> String) {
        dataStore.edit { it[Keys.chatWallpapers] = transform(it.asMap()[Keys.chatWallpapers] as? String ?: "") }
    }

    /** Select a wallpaper and its colour in one transaction. */
    public suspend fun setWallpaperChoice(preset: FlashChatWallpaper, custom: String) {
        dataStore.edit {
            it[Keys.chatWallpaper] = preset.storageKey
            it[Keys.chatWallpaperCustom] = custom
        }
    }

    /** Coherent global and per-chat snapshot for the first frame and Undo. */
    public val wallpaperSettings: Flow<Triple<FlashChatWallpaper, String, String>> = preferences.map {
        val stored = it.asMap()
        Triple(
            FlashChatWallpaper.fromStorageKey(stored[Keys.chatWallpaper] as? String),
            stored[Keys.chatWallpaperCustom] as? String ?: FlashChatWallpaper.DefaultCustomColour,
            stored[Keys.chatWallpapers] as? String ?: "",
        )
    }

    /** Stored chat_list_density token, validated by the shared UI. */
    public val chatListDensity: Flow<String> = preferences.map { it.asMap()[Keys.chatListDensity] as? String ?: "" }

    /** Persist the shared chat_list_density token. */
    public suspend fun setChatListDensity(value: String) {
        dataStore.edit { it[Keys.chatListDensity] = value }
    }

    /** Stored look_inbox token, validated by the shared UI. */
    public val lookInbox: Flow<String> = preferences.map { it.asMap()[Keys.lookInbox] as? String ?: "" }

    /** Persist the shared look_inbox token. */
    public suspend fun setLookInbox(value: String) {
        dataStore.edit { it[Keys.lookInbox] = value }
    }

    /** One DataStore edit for the local answer, per-chat wallpaper and per-chat accent. */
    public suspend fun answerLook(
        transform: (String, String, String) -> Triple<String, String, String>,
    ) {
        dataStore.edit { prefs ->
            val (inbox, walls, accents) = transform(
                prefs.asMap()[Keys.lookInbox] as? String ?: "",
                prefs.asMap()[Keys.chatWallpapers] as? String ?: "",
                prefs.asMap()[Keys.chatAccents] as? String ?: "",
            )
            prefs[Keys.lookInbox] = inbox
            prefs[Keys.chatWallpapers] = walls
            prefs[Keys.chatAccents] = accents
        }
    }

    /** Stored power_saver_effects token, validated by the shared UI. */
    public val powerSaverEffects: Flow<String> = preferences.map { it.asMap()[Keys.powerSaverEffects] as? String ?: "off" }

    /** Persist the shared power_saver_effects token. */
    public suspend fun setPowerSaverEffects(value: String) {
        dataStore.edit { it[Keys.powerSaverEffects] = value }
    }
}
