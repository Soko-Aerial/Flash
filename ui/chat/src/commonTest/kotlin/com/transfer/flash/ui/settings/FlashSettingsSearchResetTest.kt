@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.settings

import com.transfer.flash.core.common.perf.FlashPerformanceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlashSettingsSearchResetTest {

    /** Every row a host could offer. A case narrows this down to what it is about. */
    private val all = FlashSettingsOffers()

    private val alone = FlashSettingsModel()
    private val enrolled = FlashSettingsModel(isEnterpriseEnrolled = true)

    private fun find(
        query: String,
        model: FlashSettingsModel = alone,
        offers: FlashSettingsOffers = all,
        extra: Map<FlashSettingId, List<String>> = emptyMap(),
    ): List<FlashSettingId> = FlashSettingsSearch.find(query, FlashSettingsSearch.visible(model, offers), extra).settings

    @Test
    fun `every setting has a page and a title of its own and nothing is listed twice`() {
        assertEquals(listOf(FlashSettingId.NAME), FlashSettingId.entries.filter { it.page == null }, "only the name sits on the list")
        val titles = FlashSettingId.entries.map { it.title }
        assertEquals(titles.size, titles.toSet().size, "a title used twice: ${titles.groupBy { it }.filter { it.value.size > 1 }.keys}")
        for (page in FlashSettingsPage.entries) {
            assertTrue(FlashSettingId.entries.any { it.page == page }, "$page would open empty")
            assertNull(page.parent?.parent, "$page is more than two levels deep")
        }
    }

    @Test
    fun `every setting can be found by its title and by each of its other names`() {
        // Enrolled and not enrolled show different company rows, so look through both.
        for (id in FlashSettingId.entries) {
            val model = listOf(
                alone.copy(notificationsBlocked = true, showWindowsContextMenu = true),
                enrolled.copy(orgTrustState = FlashHubStatusMath.OrgTrustState.NeverSynced),
            ).firstOrNull { id in FlashSettingsSearch.visible(it, all) }
            assertTrue(model != null, "$id is never shown")
            for (word in listOf(id.title) + id.terms) {
                assertTrue(id in find(word, model), "'$word' does not find $id")
            }
        }
    }

    @Test
    fun `searching for the organisation list finds its row only when it is offered`() {
        assertEquals(emptyList(), find("Find an organisation", offers = all.copy(hubFind = false)))
        assertEquals(FlashSettingId.HUB_FIND, find("Find an organisation").first())
        assertTrue(
            FlashSettingId.HUB_REQUEST in
                find("waiting for acme", extra = mapOf(FlashSettingId.HUB_REQUEST to listOf("Waiting for Acme to accept you"))),
        )
        assertTrue(FlashSettingId.HUB_LIST_SERVER in find("list server", enrolled), "the debug row shows for an enrolled device too")
        assertFalse(FlashSettingId.HUB_LIST_SERVER in find("list server", enrolled, all.copy(hubListServer = false)))
    }

    @Test
    fun `a blank query finds nothing so the list itself stays on screen`() {
        for (blank in listOf("", "   ")) assertTrue(FlashSettingsSearch.find(blank, FlashSettingId.entries.toSet()).isEmpty)
    }

    @Test
    fun `a query finds the settings it names and no others`() {
        assertEquals(listOf(FlashSettingId.SCREEN_OFF), find("Unrestricted battery"))
        assertEquals(
            setOf(FlashSettingId.LOOKING, FlashSettingId.SCREEN_OFF, FlashSettingId.SAVE_EFFECTS, FlashSettingId.PERFORMANCE),
            find("battery").toSet(),
        )
        assertEquals(emptyList(), find("zzzqq"))
    }

    @Test
    fun `search ignores case and surrounding spaces and puts titles first`() {
        assertEquals(listOf(FlashSettingId.VIBRATION), find("  HAPTICS "))
        assertEquals(FlashSettingId.AUTO_VIDEOS, find("videos").first())
        assertFalse(FlashSettingId.AUTO_VOICE in find("videos"))
        // The words may come from different places: the title says groups, another name says 540p.
        assertEquals(listOf(FlashSettingId.SMALLER_VIDEO), find("groups 540p"))
    }

    @Test
    fun `a page is found by its own name`() {
        val visible = FlashSettingsSearch.visible(alone, all)
        assertEquals(listOf(FlashSettingsPage.CALLS), FlashSettingsSearch.find("calls", visible).pages)
        assertEquals(listOf(FlashSettingsPage.TRANSFERS), FlashSettingsSearch.find("storage", visible).pages)
    }

    @Test
    fun `a fresh model is at defaults and each preference change leaves defaults`() {
        val d = FlashSettingsModel()
        assertTrue(FlashSettingsMath.isAtDefaults(d))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(themeMode = FlashThemeMode.Dark)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(autoDownloadVideo = true)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(discoveryMode = "ECO")))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(swarmEnabled = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(performanceMode = FlashPerformanceMode.LOW)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(callsRelayOnly = true)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(notificationsEnabled = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(notifyMessages = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(notifyMessageText = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(notifyCalls = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(notifyTransfers = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(notifyPairing = false)))
    }

    /** Task 7a: the default palette is "no preset"; choosing one is a preference reset must undo. */
    @Test
    fun `a selected theme preset is not the default`() {
        val d = FlashSettingsModel()
        assertNull(d.selectedThemePreset)
        assertTrue(FlashSettingsMath.isAtDefaults(d))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(selectedThemePreset = "Amber")))
        // The names are presentation data, not a preference; they never make a model non-default.
        assertTrue(FlashSettingsMath.isAtDefaults(d.copy(themePresets = listOf("Pulse", "Amber"))))
    }

    @Test
    fun `identity and read-only values do not count as changed preferences`() {
        val d = FlashSettingsModel()
        assertTrue(FlashSettingsMath.isAtDefaults(d.copy(displayName = "Kali", trustedPeerCount = 4, saveLocationLabel = "x")))
    }

    @Test
    fun `the Windows menu only counts where the host shows that row`() {
        val d = FlashSettingsModel()
        assertTrue(FlashSettingsMath.isAtDefaults(d.copy(windowsContextMenu = false, showWindowsContextMenu = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(d.copy(windowsContextMenu = false, showWindowsContextMenu = true)))
    }

    /** Desktop keeps "Close to tray" in this field and ships with it on; Reset used to turn it off. */
    @Test
    fun `the background switch is compared with the default of the app it runs in`() {
        val desktop = FlashSettingsModel(backgroundTransfers = true, backgroundTransfersDefault = true)
        assertTrue(FlashSettingsMath.isAtDefaults(desktop))
        assertFalse(FlashSettingsMath.isAtDefaults(desktop.copy(backgroundTransfers = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(alone.copy(backgroundTransfers = true)))
    }

    @Test
    fun `announcements only count for a device that has them`() {
        assertTrue(FlashSettingsMath.isAtDefaults(alone.copy(announcementNotifications = false)))
        assertFalse(FlashSettingsMath.isAtDefaults(enrolled.copy(announcementNotifications = false)))
    }

    @Test
    fun `hiding the IP address is found by privacy words and only where the host offers it`() {
        for (query in listOf("IP address", "TURN", "relay", "calls only through a relay")) {
            assertEquals(listOf(FlashSettingId.HIDE_IP), find(query), "query '$query'")
            assertEquals(emptyList(), find(query, offers = all.copy(hideIp = false)), "query '$query'")
        }
        assertTrue(FlashSettingId.HIDE_IP in find("privacy"))
        assertEquals(FlashSettingsPage.PRIVACY, FlashSettingId.HIDE_IP.page)
    }

    @Test
    fun `a row the host does not show is never a search result`() {
        val offersOf = mapOf<String, Pair<FlashSettingsOffers, FlashSettingId>>(
            "gateway" to (all.copy(radio = false) to FlashSettingId.RADIO),
            "haptics" to (all.copy(vibration = false) to FlashSettingId.VIBRATION),
            "unrestricted" to (all.copy(screenOff = false) to FlashSettingId.SCREEN_OFF),
            "save location" to (all.copy(saveLocation = false) to FlashSettingId.SAVE_LOCATION),
            "export logs" to (all.copy(exportLogs = false) to FlashSettingId.EXPORT_LOGS),
            "encryption" to (all.copy(encryption = false) to FlashSettingId.ENCRYPTION),
            "trusted" to (all.copy(trustedDevices = false) to FlashSettingId.TRUSTED_DEVICES),
            "material you" to (all.copy(wallpaperColours = false) to FlashSettingId.WALLPAPER_COLOURS),
            ".flashtheme" to (all.copy(colours = false) to FlashSettingId.COLOURS),
            "zoom" to (all.copy(interfaceSize = false) to FlashSettingId.INTERFACE_SIZE),
            "reduce motion" to (all.copy(animations = false) to FlashSettingId.ANIMATIONS),
        )
        for ((query, case) in offersOf) {
            val (without, id) = case
            assertTrue(id in find(query), "'$query' finds $id when it is shown")
            assertFalse(id in find(query, offers = without), "'$query' must not find a hidden $id")
        }
        val windows = alone.copy(showWindowsContextMenu = true)
        assertEquals(listOf(FlashSettingId.EXPLORER_MENU), find("context menu", windows))
        assertEquals(emptyList(), find("context menu"))
    }

    @Test
    fun `the old names and the choices inside a setting still find it`() {
        for (mode in listOf("System", "Light", "Dark")) assertTrue(FlashSettingId.THEME in find(mode), mode)
        for (mode in listOf("Eco", "Boost", "Standard", "Discovery mode")) assertTrue(FlashSettingId.LOOKING in find(mode), mode)
        for (word in listOf("Ghost", "Discoverable", "hidden")) assertTrue(FlashSettingId.VISIBLE in find(word), word)
        for (tier in listOf("Ultra Low", "Low", "Medium", "High")) assertTrue(FlashSettingId.PERFORMANCE in find(tier), tier)
        assertEquals(listOf(FlashSettingId.RECEIVED_FILES), find("Clear received files"))
        assertTrue(FlashSettingId.LAUNCH_ANIMATION in find("Flash opens straight away"))
        assertTrue(FlashSettingId.GROUP_SHARING in find("swarm"))
        assertTrue(FlashSettingId.VERSION in find("2.2.0", extra = mapOf(FlashSettingId.VERSION to listOf("2.2.0"))))
    }

    @Test
    fun `company rows follow whether this device belongs to an organisation`() {
        for (query in listOf("Enrolment", "invitation link")) {
            assertTrue(FlashSettingId.HUB_JOIN in find(query))
            assertFalse(FlashSettingId.HUB_JOIN in find(query, enrolled))
        }
        for (query in listOf("Department", "Directory", "Root fingerprint", "Leave the company hub", "announcements")) {
            assertEquals(emptyList(), find(query), query)
            assertTrue(find(query, enrolled).isNotEmpty(), query)
        }
    }

    @Test
    fun `vibration only counts where the device can vibrate`() {
        val off = alone.copy(hapticsEnabled = false)
        assertTrue(FlashSettingsMath.isAtDefaults(off, showHaptics = false))
        assertFalse(FlashSettingsMath.isAtDefaults(off, showHaptics = true))
    }

    @Test
    fun `the background switch is found by the words of the app it runs in`() {
        val tray = mapOf(
            FlashSettingId.BACKGROUND to
                listOf("Close to tray", "Closing the window keeps Flash running in the notification area"),
        )
        assertEquals(emptyList(), find("tray"))
        assertEquals(listOf(FlashSettingId.BACKGROUND), find("tray", extra = tray))
        assertTrue(FlashSettingId.BACKGROUND in find("stay reachable"))
    }

    @Test
    fun `a search result opens the page of its setting and points at the row`() {
        val nav = FlashSettingsNavigation(null)
        nav.openSetting(FlashSettingId.HIDE_IP)
        assertEquals(FlashSettingsPage.PRIVACY, nav.page)
        assertEquals(FlashSettingId.HIDE_IP, nav.highlighted)
        // A page that holds one setting has nothing to point out.
        nav.openSetting(FlashSettingId.CHAT_TEXT_SIZE)
        assertEquals(FlashSettingsPage.TEXT_SIZE, nav.page)
        assertNull(nav.highlighted)
    }

    @Test
    fun `back goes up one level and beside the list a top page is already the first`() {
        val nav = FlashSettingsNavigation(FlashSettingsPage.COLOURS)
        assertTrue(nav.canGoBack(twoPane = true))
        nav.back()
        assertEquals(FlashSettingsPage.APPEARANCE, nav.page)
        assertFalse(nav.canGoBack(twoPane = true))
        assertTrue(nav.canGoBack(twoPane = false))
        nav.back()
        assertNull(nav.page)
        assertFalse(nav.canGoBack(twoPane = false))
    }

    @Test
    fun `the notifications row says off only when nothing gets through`() {
        assertEquals("On", FlashSettingsMath.notificationsValue(alone))
        assertEquals("Some off", FlashSettingsMath.notificationsValue(alone.copy(notifyCalls = false)))
        assertEquals("Off", FlashSettingsMath.notificationsValue(alone.copy(notificationsEnabled = false)))
        assertEquals("Off", FlashSettingsMath.notificationsValue(alone.copy(notificationsBlocked = true)))
    }
}
