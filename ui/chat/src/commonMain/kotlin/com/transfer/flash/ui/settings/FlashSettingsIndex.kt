package com.transfer.flash.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.transfer.flash.ui.orgs.FlashOrgJoinCopy
import com.transfer.flash.ui.radio.FlashRadioCopy

/**
 * The pages behind the short Settings list (ADR-409, docs/ui/settings-page.md).
 *
 * The nine without a [parent] are the rows of that list. The others open from a row of their parent, because they hold an
 * editor that would crowd it.
 */
enum class FlashSettingsPage(val title: String, val parent: FlashSettingsPage? = null) {
    CHATS("Chats"),
    NOTIFICATIONS("Notifications"),
    CALLS("Calls"),
    TRANSFERS("Transfers and storage"),
    NEARBY("Nearby and connections"),
    PRIVACY("Privacy and security"),
    HUB("Company hub"),
    APPEARANCE("Appearance"),
    HELP("Help and about"),
    TEXT_SIZE("Message text size", CHATS),
    QUICK_REACTIONS("Quick reactions", CHATS),
    RECEIVED_FILES("Received files", TRANSFERS),
    COLOURS("Colours", APPEARANCE),
    APP_ICON("App icon", APPEARANCE),
    ;

    /** The row of the short list this page belongs to. */
    val top: FlashSettingsPage get() = parent ?: this
}

/** A kind of notification the person can switch off. [key] is stored by both apps and must never change. */
enum class FlashNotificationSetting(val key: String) {
    /** Everything at once. Desktop only: Android has its own switch for the whole app. */
    ALL("show_notifications"),
    MESSAGES("notify_messages"),

    /** Off shows who a message is from, never what it says. */
    MESSAGE_TEXT("notify_message_text"),
    CALLS("notify_calls"),
    TRANSFERS("notify_transfers"),
    PAIRING("notify_pairing"),
}

/**
 * Every setting, with the page it lives on and the other words people search for.
 *
 * This is the one list behind the pages, the search and the test that every setting is still on screen, so a setting cannot
 * be findable but missing, or present but unfindable. [page] is null for the name, which sits on the short list itself.
 */
enum class FlashSettingId(val title: String, val page: FlashSettingsPage?, vararg terms: String) {
    NAME("Name", null, "Display name", "Device name", "Rename"),

    CHAT_TEXT_SIZE("Message text size", FlashSettingsPage.TEXT_SIZE, "font", "bubbles", "zoom text", "bigger text"),
    CHAT_LIST("Chat list", FlashSettingsPage.CHATS, "density", "compact", "comfortable", "two-line preview"),
    FOLDERS("Folders", FlashSettingsPage.CHATS, "top bar", "side rail"),
    ENTER_KEY("Enter key", FlashSettingsPage.CHATS, "keyboard", "Ctrl+Enter", "send", "new line", "platform default", "automatic"),
    QUICK_REACTIONS("Quick reactions", FlashSettingsPage.QUICK_REACTIONS, "emoji", "reorder"),
    DOUBLE_TAP("Double-tap for thumbs up", FlashSettingsPage.CHATS, "Double-tap to react", "double tap", "like", "👍"),

    NOTIFY_BLOCKED("Turn on notifications", FlashSettingsPage.NOTIFICATIONS, "blocked", "permission"),
    NOTIFY_ALL("Show notifications", FlashSettingsPage.NOTIFICATIONS, "pop-ups", "toasts", "mute", "do not disturb"),
    NOTIFY_MESSAGES("Messages", FlashSettingsPage.NOTIFICATIONS, "message notifications", "mute", "new message"),
    NOTIFY_MESSAGE_TEXT("Show message text", FlashSettingsPage.NOTIFICATIONS, "preview", "hide message", "privacy", "lock screen"),
    NOTIFY_CALLS("Incoming calls", FlashSettingsPage.NOTIFICATIONS, "call notifications", "ringing", "ringtone"),
    NOTIFY_TRANSFERS("Transfers", FlashSettingsPage.NOTIFICATIONS, "file notifications", "download progress"),
    NOTIFY_PAIRING("Pairing requests", FlashSettingsPage.NOTIFICATIONS, "new device"),
    NOTIFY_ANNOUNCEMENTS("Company announcements", FlashSettingsPage.NOTIFICATIONS, "Announcement notifications", "System notifications", "Mute"),
    NOTIFY_SOUND("Sound and vibration", FlashSettingsPage.NOTIFICATIONS, "ringtone", "notification sound", "Android settings", "channels"),

    VOICE_FIRST("Prioritise voice quality", FlashSettingsPage.CALLS, "Prioritize voice quality", "Video quality drops first", "choppy"),
    SMALLER_VIDEO("Send smaller video in groups", FlashSettingsPage.CALLS, "360p", "540p", "Group call"),

    SAVE_LOCATION("Save location", FlashSettingsPage.TRANSFERS, "Folder", "Choose where received files go"),
    RECEIVED_FILES(
        "Received files", FlashSettingsPage.RECEIVED_FILES,
        "Clear received files", "Storage usage", "Refresh", "Delete files", "Cache", "free up space",
    ),
    AUTO_VOICE("Download voice messages", FlashSettingsPage.TRANSFERS, "Auto-download voice", "automatically", "audio"),
    AUTO_IMAGES("Download images", FlashSettingsPage.TRANSFERS, "Auto-download images", "automatically", "photos", "pictures"),
    AUTO_VIDEOS("Download videos", FlashSettingsPage.TRANSFERS, "Auto-download videos", "automatically"),
    AUTO_FILES("Download other files", FlashSettingsPage.TRANSFERS, "Auto-download files", "automatically", "documents"),
    GROUP_SHARING(
        "Faster group sharing", FlashSettingsPage.TRANSFERS,
        "Group file sharing (swarm, experimental)", "Swarm", "Cooperative transfers",
    ),
    GROUP_HELP("Help share group files", FlashSettingsPage.TRANSFERS, "Share received file pieces", "swarm"),
    GROUP_KEEP("Keep finished files available", FlashSettingsPage.TRANSFERS, "Keep completed group files", "seed", "swarm"),
    EXPLORER_MENU(
        "“Send with Flash” in File Explorer", FlashSettingsPage.TRANSFERS,
        "File Explorer context menu", "Right-click any file or folder to send with Flash", "Windows",
    ),

    VISIBLE(
        "Visible to nearby devices", FlashSettingsPage.NEARBY,
        "Ghost", "hidden", "hide", "invisible", "Discoverable", "Browse only", "Presence mode",
    ),
    LOOKING(
        "Looking for devices", FlashSettingsPage.NEARBY,
        "Discovery mode", "Standard", "Normal", "Eco", "Boost", "Battery saver", "Search less to save battery", "Search harder",
    ),
    BACKGROUND("Keep running in the background", FlashSettingsPage.NEARBY, "Background transfers", "Stay reachable"),
    SCREEN_OFF(
        "Run with the screen off", FlashSettingsPage.NEARBY,
        "Unrestricted battery", "Battery optimization", "Battery optimisation", "Android may disconnect Flash when the screen is off",
    ),
    RADIO(
        "Handheld radio", FlashSettingsPage.NEARBY,
        FlashRadioCopy.SETTINGS_ROW_TITLE, FlashRadioCopy.SETTINGS_ROW_SUBTITLE, "Gateway", "Bluetooth",
    ),

    TRUSTED_DEVICES("Trusted devices", FlashSettingsPage.PRIVACY, "Trusted peers", "Verified devices", "paired", "unpair"),
    ENCRYPTION("How Flash protects your chats", FlashSettingsPage.PRIVACY, "Encryption", "security", "How Flash protects your transfers"),
    HIDE_IP(
        "Hide my IP address in calls", FlashSettingsPage.PRIVACY,
        "Calls only through a relay", "Relay", "privacy", "TURN",
    ),
    DEVICE_ID("Device ID", FlashSettingsPage.PRIVACY, "identity"),

    HUB_NOTICE("Hub notice", FlashSettingsPage.HUB, "warning", "Retry now"),
    HUB_REQUEST("Your request to join", FlashSettingsPage.HUB, "waiting", "cancel request"),
    HUB_CONNECTION(
        "Hub connection", FlashSettingsPage.HUB,
        "Organization hub", "Organisation hub", "Status", "Connection details", "Root fingerprint", "Organisation key", "security code",
    ),
    HUB_TRUST("Colleague trust", FlashSettingsPage.HUB, "trust list"),
    HUB_DEPARTMENT("Department", FlashSettingsPage.HUB, "Directory"),
    HUB_ROLE("Role", FlashSettingsPage.HUB, "permission level"),
    HUB_MESSAGES("Send messages through the hub", FlashSettingsPage.HUB, "Messages through the hub", "offline colleagues"),
    HUB_APPROVALS("Approve admin requests", FlashSettingsPage.HUB, "Approver"),
    HUB_GROUPS("Restore linked groups", FlashSettingsPage.HUB, "Forget linked groups"),
    HUB_LEAVE(
        "Leave the company hub", FlashSettingsPage.HUB,
        "Disconnect from Organization", "Disconnect", "Remove corporate certificates",
    ),
    HUB_JOIN("Join with an invitation link", FlashSettingsPage.HUB, "Enrol", "Enrolment", "Enrollment", "flash://enroll", "Organisation hub"),
    HUB_FIND(
        FlashOrgJoinCopy.SETTINGS_FIND_ORG, FlashSettingsPage.HUB,
        FlashOrgJoinCopy.SETTINGS_FIND_ORG_SUB, "Organisation list",
    ),
    HUB_LIST_SERVER(FlashOrgJoinCopy.SETTINGS_MASTER_SERVER, FlashSettingsPage.HUB, FlashOrgJoinCopy.SETTINGS_MASTER_NOTE),

    THEME("Theme", FlashSettingsPage.APPEARANCE, "System", "Light", "Dark mode"),
    COLOURS(
        "Colours", FlashSettingsPage.COLOURS,
        "Theme presets", ".flashtheme", "Import theme", "Export theme", "Delete theme", "New theme from a colour", "hex", "hue",
        "swatches", "accent",
    ),
    WALLPAPER_COLOURS("Use wallpaper colours", FlashSettingsPage.APPEARANCE, "Dynamic accent", "Wallpaper", "Material You"),
    APP_ICON("App icon", FlashSettingsPage.APP_ICON, "Launcher icon", "Home screen icon"),
    INTERFACE_SIZE("Interface size", FlashSettingsPage.APPEARANCE, "Scale", "Zoom"),
    ANIMATIONS("Animations", FlashSettingsPage.APPEARANCE, "Motion", "Reduce motion", "Reduced", "Full"),
    SEE_THROUGH(
        "See-through chat bars", FlashSettingsPage.APPEARANCE,
        "Translucent chat bars", "Glass", "Header", "Composer", "Transparency", "blur",
    ),
    VIBRATION("Vibrate on actions", FlashSettingsPage.APPEARANCE, "Haptics", "Subtle vibration feedback on actions"),
    LAUNCH_ANIMATION(
        "Launch animation", FlashSettingsPage.APPEARANCE,
        "Splash", "Writes the Flash name when the app starts", "Flash opens straight away",
    ),
    SAVE_EFFECTS(
        "Reduce effects to save battery", FlashSettingsPage.APPEARANCE,
        "Save battery on effects", "system battery saver", "Below 15%", "power saving",
    ),
    PERFORMANCE(
        "Performance mode", FlashSettingsPage.APPEARANCE,
        "Performance tuning", "Auto", "Ultra Low", "Low", "Medium", "High", "Hardware capability", "slow", "battery",
    ),

    EXPORT_LOGS("Share a problem report", FlashSettingsPage.HELP, "Export logs", "Diagnostics", "Share Flash's recent log", "bug"),
    VERSION("Version", FlashSettingsPage.HELP, "About"),
    PROTOCOL("Protocol", FlashSettingsPage.HELP, "About"),
    RESET("Reset settings", FlashSettingsPage.HELP, "Reset to defaults", "factory"),
    ;

    val terms: List<String> = terms.toList()
}

/** What this app, on this device, can offer. False keeps the setting off its page and out of the search. */
data class FlashSettingsOffers(
    val textSize: Boolean = true,
    val chatList: Boolean = true,
    val folders: Boolean = true,
    val enterKey: Boolean = true,
    val quickReactions: Boolean = true,
    val doubleTap: Boolean = true,
    val notifications: Boolean = true,
    val notificationMaster: Boolean = true,
    val notificationSound: Boolean = true,
    val announcements: Boolean = true,
    val saveLocation: Boolean = true,
    val screenOff: Boolean = true,
    val radio: Boolean = true,
    val trustedDevices: Boolean = true,
    val encryption: Boolean = true,
    val hideIp: Boolean = true,
    val hubNotice: Boolean = true,
    val hubRequest: Boolean = true,
    val hubMessages: Boolean = true,
    val hubApprovals: Boolean = true,
    val hubGroups: Boolean = true,
    val hubFind: Boolean = true,
    val hubListServer: Boolean = true,
    val colours: Boolean = true,
    val wallpaperColours: Boolean = true,
    val appIcon: Boolean = true,
    val interfaceSize: Boolean = true,
    val animations: Boolean = true,
    val seeThrough: Boolean = true,
    val vibration: Boolean = true,
    val saveEffects: Boolean = true,
    val exportLogs: Boolean = true,
)

/** What a search found: whole pages by name, then single settings. */
data class FlashSettingsResults(val pages: List<FlashSettingsPage>, val settings: List<FlashSettingId>) {
    val isEmpty: Boolean get() = pages.isEmpty() && settings.isEmpty()
}

object FlashSettingsSearch {

    /** The settings on screen now, across every page. */
    fun visible(model: FlashSettingsModel, offers: FlashSettingsOffers): Set<FlashSettingId> = buildSet {
        fun add(id: FlashSettingId, shown: Boolean) {
            if (shown) add(id)
        }
        add(FlashSettingId.NAME)

        add(FlashSettingId.CHAT_TEXT_SIZE, offers.textSize)
        add(FlashSettingId.CHAT_LIST, offers.chatList)
        add(FlashSettingId.FOLDERS, offers.folders)
        add(FlashSettingId.ENTER_KEY, offers.enterKey)
        add(FlashSettingId.QUICK_REACTIONS, offers.quickReactions)
        add(FlashSettingId.DOUBLE_TAP, offers.doubleTap)

        add(FlashSettingId.NOTIFY_BLOCKED, model.notificationsBlocked && offers.notificationSound)
        add(FlashSettingId.NOTIFY_ALL, offers.notifications && offers.notificationMaster)
        add(FlashSettingId.NOTIFY_MESSAGES, offers.notifications)
        add(FlashSettingId.NOTIFY_MESSAGE_TEXT, offers.notifications)
        add(FlashSettingId.NOTIFY_CALLS, offers.notifications)
        add(FlashSettingId.NOTIFY_TRANSFERS, offers.notifications)
        add(FlashSettingId.NOTIFY_PAIRING, offers.notifications)
        add(FlashSettingId.NOTIFY_ANNOUNCEMENTS, model.isEnterpriseEnrolled && offers.announcements)
        add(FlashSettingId.NOTIFY_SOUND, offers.notificationSound)

        add(FlashSettingId.VOICE_FIRST)
        add(FlashSettingId.SMALLER_VIDEO)

        add(FlashSettingId.SAVE_LOCATION, offers.saveLocation)
        add(FlashSettingId.RECEIVED_FILES)
        add(FlashSettingId.AUTO_VOICE)
        add(FlashSettingId.AUTO_IMAGES)
        add(FlashSettingId.AUTO_VIDEOS)
        add(FlashSettingId.AUTO_FILES)
        add(FlashSettingId.GROUP_SHARING)
        add(FlashSettingId.GROUP_HELP)
        add(FlashSettingId.GROUP_KEEP)
        add(FlashSettingId.EXPLORER_MENU, model.showWindowsContextMenu)

        add(FlashSettingId.VISIBLE)
        add(FlashSettingId.LOOKING)
        add(FlashSettingId.BACKGROUND)
        add(FlashSettingId.SCREEN_OFF, offers.screenOff)
        add(FlashSettingId.RADIO, offers.radio)

        add(FlashSettingId.TRUSTED_DEVICES, offers.trustedDevices)
        add(FlashSettingId.ENCRYPTION, offers.encryption)
        add(FlashSettingId.HIDE_IP, offers.hideIp)
        add(FlashSettingId.DEVICE_ID)

        add(FlashSettingId.HUB_NOTICE, offers.hubNotice)
        add(FlashSettingId.HUB_REQUEST, offers.hubRequest)
        if (model.isEnterpriseEnrolled) {
            add(FlashSettingId.HUB_CONNECTION)
            add(FlashSettingId.HUB_TRUST, model.orgTrustState != null)
            add(FlashSettingId.HUB_DEPARTMENT)
            add(FlashSettingId.HUB_ROLE)
            add(FlashSettingId.HUB_MESSAGES, offers.hubMessages)
            add(FlashSettingId.HUB_APPROVALS, offers.hubApprovals)
            add(FlashSettingId.HUB_GROUPS, offers.hubGroups)
            add(FlashSettingId.HUB_LEAVE)
        } else {
            add(FlashSettingId.HUB_JOIN)
            add(FlashSettingId.HUB_FIND, offers.hubFind)
        }
        add(FlashSettingId.HUB_LIST_SERVER, offers.hubListServer)

        add(FlashSettingId.THEME)
        add(FlashSettingId.COLOURS, offers.colours)
        add(FlashSettingId.WALLPAPER_COLOURS, offers.wallpaperColours)
        add(FlashSettingId.APP_ICON, offers.appIcon)
        add(FlashSettingId.INTERFACE_SIZE, offers.interfaceSize)
        add(FlashSettingId.ANIMATIONS, offers.animations)
        add(FlashSettingId.SEE_THROUGH, offers.seeThrough)
        add(FlashSettingId.VIBRATION, offers.vibration)
        add(FlashSettingId.LAUNCH_ANIMATION)
        add(FlashSettingId.SAVE_EFFECTS, offers.saveEffects)
        add(FlashSettingId.PERFORMANCE)

        add(FlashSettingId.EXPORT_LOGS, offers.exportLogs)
        add(FlashSettingId.VERSION)
        add(FlashSettingId.PROTOCOL)
        add(FlashSettingId.RESET)
    }

    /**
     * Finds [query] among the [visible] settings. [extra] adds words only the running app knows, such as the hub's name.
     *
     * A setting matches when the whole query is part of its title or one of its words, or when every word of the query is
     * (so "group video" finds "Send smaller video in groups"). Title matches come first.
     */
    fun find(
        query: String,
        visible: Set<FlashSettingId>,
        extra: Map<FlashSettingId, List<String>> = emptyMap(),
    ): FlashSettingsResults {
        val q = query.trim()
        if (q.isEmpty()) return FlashSettingsResults(emptyList(), emptyList())
        val words = q.split(' ').filter { it.isNotEmpty() }
        val pages = FlashSettingsPage.entries.filter { page ->
            page.parent == null && page.title.contains(q, ignoreCase = true) && visible.any { it.page?.top == page }
        }
        val matches = visible.filter { id ->
            val texts = listOf(id.title) + id.terms + extra[id].orEmpty()
            texts.any { it.contains(q, ignoreCase = true) } ||
                words.all { word -> texts.any { it.contains(word, ignoreCase = true) } }
        }
        val (byTitle, byTerm) = matches.sortedBy { it.ordinal }.partition { it.title.contains(q, ignoreCase = true) }
        return FlashSettingsResults(pages, byTitle + byTerm)
    }
}

/** Which Settings page is open. The host keeps it, so leaving for another tab or the radio screen comes back to the same place. */
@Stable
class FlashSettingsNavigation internal constructor(initial: FlashSettingsPage?) {
    /** The open page, or null for the short list. */
    var page: FlashSettingsPage? by mutableStateOf(initial)
        private set

    /** The setting a search result led to: scrolled to and tinted for a moment. */
    internal var highlighted: FlashSettingId? by mutableStateOf(null)
        private set

    fun open(page: FlashSettingsPage?) {
        this.page = page
        highlighted = null
    }

    internal fun openSetting(id: FlashSettingId) {
        val target = id.page ?: return
        page = target
        // A page of its own holds only this setting, so there is nothing to point out on it.
        highlighted = id.takeIf { target.parent == null }
    }

    internal fun clearHighlight(id: FlashSettingId) {
        if (highlighted == id) highlighted = null
    }

    /** Whether Back stays inside Settings. Beside the list ([twoPane]) a top page is already the first level. */
    fun canGoBack(twoPane: Boolean): Boolean = if (twoPane) page?.parent != null else page != null

    fun back() = open(page?.parent)

    internal companion object {
        val Saver: Saver<FlashSettingsNavigation, String> = Saver(
            save = { it.page?.name.orEmpty() },
            restore = { name -> FlashSettingsNavigation(FlashSettingsPage.entries.firstOrNull { it.name == name }) },
        )
    }
}

@Composable
fun rememberFlashSettingsNavigation(initial: FlashSettingsPage? = null): FlashSettingsNavigation =
    rememberSaveable(saver = FlashSettingsNavigation.Saver) { FlashSettingsNavigation(initial) }
