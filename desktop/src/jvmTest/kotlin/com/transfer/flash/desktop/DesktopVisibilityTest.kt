package com.transfer.flash.desktop

import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode.BOOST
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode.ECO
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode.GHOST
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode.STANDARD
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** ERROR-1169: the tray's "Visible to nearby devices" box used to put the search back to Normal. */
class DesktopVisibilityTest {
    private val dirs = mutableListOf<File>()

    @AfterTest
    fun tearDown() = dirs.forEach { it.deleteRecursively() }

    private fun dir(): File = Files.createTempDirectory("flash-visibility").toFile().also { dirs += it }

    @Test
    fun `hiding and showing from the tray keeps the search choice`() {
        val engine = testDesktopEngine(stateDir = dir())
        try {
            for (choice in listOf(ECO, BOOST, STANDARD)) {
                engine.setDiscoveryMode(choice)
                engine.setVisibleToOthers(false)
                assertEquals(GHOST, engine.discoveryMode.value)
                assertEquals(GHOST, engine.settings.value.discoveryMode, "older versions must still read it as hidden")
                engine.setVisibleToOthers(true)
                assertEquals(choice, engine.discoveryMode.value)
            }
        } finally {
            engine.stop()
        }
    }

    @Test
    fun `the search choice survives a restart while hidden`() {
        val store = dir()
        DesktopSettingsStore(store).saveSettings(DesktopSettings(discoveryMode = GHOST, lastVisibleMode = ECO))
        val loaded = DesktopSettingsStore(store).loadSettings()
        assertEquals(GHOST, loaded.discoveryMode)
        assertEquals(ECO, loaded.lastVisibleMode)
    }

    @Test
    fun `settings from an older version take the choice from the mode they hold`() {
        for ((stored, expected) in mapOf("BOOST" to BOOST, "GHOST" to STANDARD)) {
            val store = dir()
            DesktopSettingsStore(store).saveSettings(DesktopSettings())
            val file = store.walk().first { it.isFile && it.extension == "properties" }
            val props = Properties().apply { file.inputStream().use(::load) }
            props.remove(DesktopSettingsStore.KEY_LAST_VISIBLE_MODE)
            props.setProperty(DesktopSettingsStore.KEY_DISCOVERY_MODE, stored)
            file.outputStream().use { props.store(it, null) }
            assertEquals(expected, DesktopSettingsStore(store).loadSettings().lastVisibleMode, stored)
        }
    }

    @Test
    fun `the tray's search row goes through the three choices and never hides or shows the device`() {
        val seen = generateSequence(STANDARD, ::nextTraySearchMode).take(4).toList()
        assertEquals(listOf(STANDARD, ECO, BOOST, STANDARD), seen)
        assertEquals(GHOST, nextTraySearchMode(GHOST))
        for (mode in FlashDiscoveryMode.entries - GHOST) assert(nextTraySearchMode(mode) != GHOST)
    }
}
