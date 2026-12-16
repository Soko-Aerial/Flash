package com.transfer.flash.core.persistence.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import com.transfer.flash.core.common.model.FlashChatWallpaper
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Plain-JVM unit tests: datastore-preferences-core has a JVM target, so no
 * Robolectric is needed. Each test gets a fresh DataStore instance backed by a
 * uniquely-named file in a temp folder to avoid the "multiple DataStores for
 * the same file" singleton conflict.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FlashSettingsDataStoreTest {

    @get:Rule(order = 0)
    val sdkInt = HostSdkIntRule()

    @get:Rule(order = 1)
    val tmp = TemporaryFolder()

    private fun newSettings(): FlashSettingsDataStore {
        val file = File(tmp.root, "settings-${Random.nextLong()}.preferences_pb")
        val scope = CoroutineScope(UnconfinedTestDispatcher() + Job())
        return FlashSettingsDataStore(produceFile = { file }, scope = scope)
    }

    @Test
    fun `defaults are returned when store is empty`() = runTest {
        val settings = newSettings()

        assertEquals("system", settings.themeMode.first())
        assertFalse(settings.dynamicAccent.first())
        assertTrue(settings.hapticsEnabled.first())
        assertEquals("system", settings.reduceMotionOverride.first())
        assertFalse(settings.soundsEnabled.first())
        assertFalse(settings.autoAcceptTrusted.first())
        assertFalse(settings.backgroundTransfers.first())
        assertNull(settings.saveLocationUri.first())
        assertEquals(365, settings.retentionDays.first())
        assertEquals("", settings.displayName.first())
        assertEquals(FlashChatWallpaper.Default, settings.chatWallpaper.first())
        assertEquals("", settings.chatAccents.first())
    }

    @Test
    fun `the organisation chooser is unanswered until answered once`() = runTest {
        val settings = newSettings()
        assertFalse(settings.orgChooserSeen.first())
        settings.setOrgChooserSeen()
        assertTrue(settings.orgChooserSeen.first())
        settings.setOrgChooserSeen()
        assertTrue("answering again keeps it answered", settings.orgChooserSeen.first())
    }

    @Test
    fun `chatWallpaper roundtrip stores the stable key`() = runTest {
        val settings = newSettings()
        for (wallpaper in FlashChatWallpaper.entries) {
            settings.setChatWallpaper(wallpaper)
            assertEquals(wallpaper.name, wallpaper, settings.chatWallpaper.first())
        }
    }

    @Test
    fun `chatWallpaperCustom roundtrip`() = runTest {
        val settings = newSettings()
        assertEquals(FlashChatWallpaper.DefaultCustomColour, settings.chatWallpaperCustom.first())
        for (hex in listOf("#E4EDE3", "#DEE9F2", "#F0E1DC")) {
            settings.setChatWallpaperCustom(hex)
            assertEquals(hex, settings.chatWallpaperCustom.first())
        }
    }

    @Test
    fun `an unknown chatWallpaper key reads as the default`() = runTest {
        val settings = newSettings()
        settings.setChatWallpaper(FlashChatWallpaper.Pulse)
        assertEquals(FlashChatWallpaper.Pulse, settings.chatWallpaper.first())
        // A value this build does not know must not throw or leave the chat without a wallpaper.
        assertEquals(FlashChatWallpaper.Default, FlashChatWallpaper.fromStorageKey("from-a-newer-build"))
    }

    /**
     * Task 7b: per-conversation accents. `:core:persistence` does not depend on `:ui:chat`, so the
     * stored form is exercised as the opaque string it is — the codec that produces it is tested in
     * `:ui:chat`. Default must be "" (no chat has an accent), and the write/read pair must not
     * rewrite the value.
     */
    @Test
    fun `chat accents default to empty and round trip`() = runTest {
        val settings = newSettings()
        assertEquals("", settings.chatAccents.first())

        val stored = "a=#112233;b=#445566"
        settings.setChatAccents(stored)
        assertEquals(stored, settings.chatAccents.first())

        settings.setChatAccents("")
        assertEquals("", settings.chatAccents.first())
    }

    /**
     * Task 7c: the user's chat folders. `:core:persistence` does not depend on `:ui:chat`, so the
     * stored form is exercised as the opaque string it is — the codec that produces it is tested in
     * `:ui:chat`. Default must be "" (no custom folder), and the write/read pair must not rewrite the
     * value.
     */
    @Test
    fun `chat folders default to empty and round trip`() = runTest {
        val settings = newSettings()
        assertEquals("", settings.chatFolders.first())

        val stored = "f1|Work|custom|1|peer-1,group-2;f2|Quiet|custom|0|"
        settings.setChatFolders(stored)
        assertEquals(stored, settings.chatFolders.first())

        settings.setChatFolders("")
        assertEquals("", settings.chatFolders.first())
    }

    @Test
    fun `soundsEnabled defaults to FALSE specifically (D6 opt-in)`() = runTest {
        val settings = newSettings()
        assertFalse(settings.soundsEnabled.first())
    }

    @Test
    fun `themeMode roundtrip`() = runTest {
        val settings = newSettings()
        listOf("light", "dark", "system").forEach { value ->
            settings.setThemeMode(value)
            assertEquals(value, settings.themeMode.first())
        }
    }

    @Test
    fun `dynamicAccent roundtrip`() = runTest {
        val settings = newSettings()
        settings.setDynamicAccent(false)
        assertFalse(settings.dynamicAccent.first())
        settings.setDynamicAccent(true)
        assertTrue(settings.dynamicAccent.first())
    }

    @Test
    fun `hapticsEnabled roundtrip`() = runTest {
        val settings = newSettings()
        settings.setHapticsEnabled(false)
        assertFalse(settings.hapticsEnabled.first())
        settings.setHapticsEnabled(true)
        assertTrue(settings.hapticsEnabled.first())
    }

    @Test
    fun `reduceMotionOverride roundtrip`() = runTest {
        val settings = newSettings()
        listOf("on", "off", "system").forEach { value ->
            settings.setReduceMotionOverride(value)
            assertEquals(value, settings.reduceMotionOverride.first())
        }
    }

    @Test
    fun `reduceMotionOverride tokens are the desktop's and an unknown token follows the platform`() = runTest {
        // C2: the desktop stores the same strings under the same key; renaming one resets users.
        assertEquals("reduce_motion_override", FlashSettingsDataStore.Keys.reduceMotionOverride.name)
        assertEquals("system", FlashSettingsDataStore.MOTION_OVERRIDE_SYSTEM)
        assertEquals("on", FlashSettingsDataStore.MOTION_OVERRIDE_ON)
        assertEquals("off", FlashSettingsDataStore.MOTION_OVERRIDE_OFF)
        assertEquals(null, FlashSettingsDataStore.motionOverrideForcesReduce("garbage"))
    }

    @Test
    fun `chromeGlass defaults to true, round-trips and uses the desktop token`() = runTest {
        val settings = newSettings()
        assertTrue(settings.chromeGlass.first())
        settings.setChromeGlass(false)
        assertFalse(settings.chromeGlass.first())
        settings.setChromeGlass(true)
        assertTrue(settings.chromeGlass.first())
        assertEquals("chrome_glass", FlashSettingsDataStore.Keys.chromeGlass.name)
    }

    @Test
    fun `soundsEnabled roundtrip`() = runTest {
        val settings = newSettings()
        settings.setSoundsEnabled(true)
        assertTrue(settings.soundsEnabled.first())
        settings.setSoundsEnabled(false)
        assertFalse(settings.soundsEnabled.first())
    }

    @Test
    fun `autoAcceptTrusted roundtrip`() = runTest {
        val settings = newSettings()
        settings.setAutoAcceptTrusted(true)
        assertTrue(settings.autoAcceptTrusted.first())
        settings.setAutoAcceptTrusted(false)
        assertFalse(settings.autoAcceptTrusted.first())
    }

    @Test
    fun `saveLocationUri roundtrip and clear-to-null`() = runTest {
        val settings = newSettings()
        settings.setSaveLocationUri("content://com.android.externalstorage/tree/primary")
        assertEquals(
            "content://com.android.externalstorage/tree/primary",
            settings.saveLocationUri.first(),
        )
        settings.setSaveLocationUri(null)
        assertNull(settings.saveLocationUri.first())
    }

    @Test
    fun `retentionDays roundtrip`() = runTest {
        val settings = newSettings()
        settings.setRetentionDays(30)
        assertEquals(30, settings.retentionDays.first())
        settings.setRetentionDays(0)
        assertEquals(0, settings.retentionDays.first())
    }

    @Test
    fun `displayName roundtrip`() = runTest {
        val settings = newSettings()
        settings.setDisplayName("Kali")
        assertEquals("Kali", settings.displayName.first())
        settings.setDisplayName("")
        assertEquals("", settings.displayName.first())
    }

    @Test
    fun `backgroundTransfers roundtrip`() = runTest {
        val settings = newSettings()
        settings.setBackgroundTransfers(true)
        assertTrue(settings.backgroundTransfers.first())
        settings.setBackgroundTransfers(false)
        assertFalse(settings.backgroundTransfers.first())
    }

    /** Settings → Calling → "Calls only through a relay": off unless the user turned it on. */
    @Test
    fun `callsRelayOnly defaults to FALSE and roundtrips`() = runTest {
        val settings = newSettings()
        assertFalse(settings.callsRelayOnly.first())

        settings.setCallsRelayOnly(true)
        assertTrue(settings.callsRelayOnly.first())

        settings.setCallsRelayOnly(false)
        assertFalse(settings.callsRelayOnly.first())
    }

    /**
     * O-8 (owner decision 2026-10-19): group file sharing via the swarm is on for a fresh install, so the default
     * must be TRUE, and an explicit opt-out must be stored rather than falling back to the default.
     */
    @Test
    fun `groupSwarmEnabled defaults to TRUE and an explicit opt-out is stored`() = runTest {
        val settings = newSettings()
        assertTrue(settings.groupSwarmEnabled.first())

        settings.setGroupSwarmEnabled(false)
        assertFalse(settings.groupSwarmEnabled.first())

        settings.setGroupSwarmEnabled(true)
        assertTrue(settings.groupSwarmEnabled.first())
    }

    @Test
    fun `theme preset defaults to empty and round trips`() = runTest {
        val settings = newSettings()
        assertEquals("", settings.themePreset.first())

        val document =
            """{"format":"flashtheme","version":1,"name":"Sunset",""" +
                """"light":{"accent":"#E8950A","accentSecondary":"#0D9488"},""" +
                """"dark":{"accent":"#FFB84D","accentSecondary":"#4ECCBE"}}"""
        settings.setThemePreset(document)
        assertEquals(document, settings.themePreset.first())

        settings.setThemePreset("")
        assertEquals("", settings.themePreset.first())
    }

    @Test
    fun `the imported theme document is stored separately from the active selection`() = runTest {
        val settings = newSettings()
        assertEquals("", settings.themePresetImported.first())

        val imported =
            """{"format":"flashtheme","version":1,"name":"Sunset",""" +
                """"light":{"accent":"#E8950A","accentSecondary":"#0D9488"},""" +
                """"dark":{"accent":"#FFB84D","accentSecondary":"#4ECCBE"}}"""
        settings.setThemePresetImported(imported)
        settings.setThemePreset("""{"format":"flashtheme","version":1,"name":"Pulse",""" +
            """"light":{"accent":"#0D9488","accentSecondary":"#E8950A"},""" +
            """"dark":{"accent":"#4ECCBE","accentSecondary":"#FFB84D"}}""")

        // Choosing a built-in must not erase the user's imported document.
        assertEquals(imported, settings.themePresetImported.first())
        assertTrue(settings.themePreset.first().contains("Pulse"))
    }

    @Test
    fun `updateChatAccents applies the transform inside one edit`() = runTest {
        val settings = newSettings()
        settings.updateChatAccents { "a=#112233" }
        settings.updateChatAccents { current -> "$current;b=#445566" }

        assertEquals("a=#112233;b=#445566", settings.chatAccents.first())
    }

    @Test
    fun `corrupted preferences file falls back to emptyPreferences`() = runTest {
        val file = File(tmp.root, "corrupt-${Random.nextLong()}.preferences_pb")
        file.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03))
        val scope = CoroutineScope(UnconfinedTestDispatcher() + Job())
        val settings = FlashSettingsDataStore(produceFile = { file }, scope = scope)

        assertEquals("system", settings.themeMode.first())
        assertFalse(settings.soundsEnabled.first())

        settings.setDisplayName("after-corruption")
        assertEquals("after-corruption", settings.displayName.first())
    }

    @Test
    fun sendByEnterRoundTrip() = runTest {
        val store = newSettings()
        assertEquals("send_by_enter", FlashSettingsDataStore.Keys.sendByEnter.name)
        assertEquals("platform", store.sendByEnter.first())
        for (token in listOf("enter", "ctrl_enter", "platform")) {
            store.setSendByEnter(token)
            assertEquals(token, store.sendByEnter.first())
        }
    }

    @Test
    fun quickReactionsRoundTrip() = runTest {
        val store = newSettings()
        assertEquals("quick_reactions", FlashSettingsDataStore.Keys.quickReactions.name)
        assertEquals("double_tap_react", FlashSettingsDataStore.Keys.doubleTapReact.name)
        assertEquals("", store.quickReactions.first())
        assertTrue(store.doubleTapReact.first())
        val bar = "👍🏾|👩‍💻|🔥|😂|❤️|🙏"
        store.setQuickReactions(bar)
        assertEquals(bar, store.quickReactions.first())
        for (value in listOf(false, true)) {
            store.setDoubleTapReact(value)
            assertEquals(value, store.doubleTapReact.first())
        }
    }

    @Test
    fun wrongPreferenceTypesUseChatDefaults() = runTest {
        val file = File(tmp.root, "wrong.preferences_pb")
        val job = Job()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val seed = PreferenceDataStoreFactory.create(scope = CoroutineScope(dispatcher + job)) { file }
        seed.edit {
            it[intPreferencesKey("double_tap_react")] = 0
            it[intPreferencesKey("quick_reactions")] = 1
            it[intPreferencesKey("send_by_enter")] = 2
            it[intPreferencesKey("chat_text_scale")] = 3
            it[intPreferencesKey("chat_wallpapers")] = 4
        }
        job.cancelAndJoin()
        val store = FlashSettingsDataStore(produceFile = { file }, scope = backgroundScope)
        assertTrue(store.doubleTapReact.first())
        assertEquals("", store.quickReactions.first())
        assertEquals("", store.wallpaperSettings.first().third)
        assertEquals("platform", store.sendByEnter.first())
        assertEquals("100", store.chatTextScale.first())
    }

    @Test
    fun messageTextScaleRoundTrip() = runTest {
        val store = newSettings()
        assertEquals("chat_text_scale", FlashSettingsDataStore.Keys.chatTextScale.name)
        assertEquals("100", store.chatTextScale.first())
        for (value in listOf("85", "115", "130", "150", "100")) {
            store.setChatTextScale(value)
            assertEquals(value, store.chatTextScale.first())
        }
    }

    @Test
    fun chatWallpapersPersists() = runTest {
        val settings = newSettings()
        assertEquals("", settings.chatWallpapers.first())
        settings.setChatWallpapers("group=ember")
        assertEquals("group=ember", settings.chatWallpapers.first())
        settings.setWallpaperChoice(FlashChatWallpaper.Custom, "#123ABC")
        settings.updateChatWallpapers { "$it;peer=signal" }
        assertEquals(
            Triple(FlashChatWallpaper.Custom, "#123ABC", "group=ember;peer=signal"),
            settings.wallpaperSettings.first(),
        )
    }

    @Test
    fun chatListDensityPersists() = runTest {
        val settings = newSettings()
        assertEquals("", settings.chatListDensity.first())
        settings.setChatListDensity("comfortable")
        assertEquals("comfortable", settings.chatListDensity.first())
    }

    @Test
    fun libraryAndSelectionPersistTogether() = runTest {
        val settings = newSettings()
        val first = """{"format":"flashtheme","version":1,"name":"Moss","light":{"accent":"#337755"},"dark":{"accent":"#77BB66"}}"""
        val second = first.replace("Moss", "Fern")
        settings.setThemePresetImported(first)
        settings.setThemePresetImported { prior, _ -> "[$prior,$second]" to second }
        assertEquals("[$first,$second]", settings.themePresetImported.first())
        assertEquals(second, settings.themePreset.first())
        settings.setThemePresetImported { _, chosen -> "[$second]" to chosen }
        assertEquals(second, settings.themePreset.first())
        settings.setThemePresetImported { _, _ -> "" to "" }
        assertEquals("", settings.themePreset.first())
        val writers = (1..8).map { i ->
            launch { settings.setThemePresetImported { prior, selected -> (prior + i) to selected } }
        }
        writers.forEach { it.join() }
        assertEquals("12345678".toList(), settings.themePresetImported.first().toList().sorted())
    }

    @Test
    fun localPhotoReferencePersistsInBothScopes() = runTest {
        val store = newSettings()
        val token = "p1:1111111111111111111111111111111111111111111111111111111111111111:#001122:30:85:15:-:0"
        store.setWallpaperChoice(FlashChatWallpaper.Custom, token)
        store.updateChatWallpapers { "group=$token" }
        assertEquals(Triple(FlashChatWallpaper.Custom, token, "group=$token"), store.wallpaperSettings.first())
    }

    @Test
    fun iconFolderPersists() = runTest {
        val settings = newSettings()
        val record = "f3|Later|custom|0|conv-c|icon:Clock"
        settings.setChatFolders(record)
        assertEquals(record, settings.chatFolders.first())
    }

    @Test
    fun lookInboxPersists() = runTest {
        val settings = newSettings()
        assertEquals("", settings.lookInbox.first())
        settings.setLookInbox("peer=P:FLASH_LOOK 1|lk1-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa|aurora|-|-")
        assertEquals("peer=P:FLASH_LOOK 1|lk1-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa|aurora|-|-", settings.lookInbox.first())
    }

    @Test
    fun answerCommitsTheThreeLocalDocumentsTogether() = runTest {
        val settings = newSettings()
        settings.answerLook { _, _, _ -> Triple("answered", "p=aurora", "p=#123456") }
        assertEquals("answered", settings.lookInbox.first())
        assertEquals("p=aurora", settings.chatWallpapers.first())
        assertEquals("p=#123456", settings.chatAccents.first())
    }

    @Test
    fun powerSaverEffectsPersists() = runTest {
        val settings = newSettings()
        assertEquals("off", settings.powerSaverEffects.first())
        settings.setPowerSaverEffects("below15")
        assertEquals("below15", settings.powerSaverEffects.first())
    }
}
