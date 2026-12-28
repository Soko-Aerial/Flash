package com.transfer.flash.quicksettings

import android.app.Application
import android.content.Context
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode.BOOST
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode.ECO
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode.GHOST
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode.STANDARD
import com.transfer.flash.debug.DiscoveryEngineHolder
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** ERROR-1169: the Quick Settings tile used to put the search back to Normal. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FlashTileVisibilityTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("flash_discovery_mode", Context.MODE_PRIVATE)

    // The holder is a process-wide object; leave it as other tests expect it.
    @After
    fun reset() = set(STANDARD)

    private fun set(mode: FlashDiscoveryMode) = runBlocking { DiscoveryEngineHolder.setDiscoveryMode(mode, app) }

    private fun setVisible(visible: Boolean) = runBlocking { DiscoveryEngineHolder.setVisibleToOthers(visible, app) }

    @Test
    fun `hiding and showing keeps the search choice`() {
        for (choice in listOf(ECO, BOOST, STANDARD)) {
            set(choice)
            setVisible(false)
            assertEquals(GHOST, DiscoveryEngineHolder.currentDiscoveryMode())
            assertEquals("older versions must still read it as hidden", "GHOST", prefs.getString("mode", null))
            assertEquals("the settings page shows it while hidden", choice, DiscoveryEngineHolder.lastVisibleMode.value)
            setVisible(true)
            assertEquals(choice, DiscoveryEngineHolder.currentDiscoveryMode())
        }
    }

    @Test
    fun `an install hidden by an older version comes back with the normal search`() {
        prefs.edit().clear().putString("mode", "GHOST").commit()
        setVisible(true)
        assertEquals(STANDARD, DiscoveryEngineHolder.currentDiscoveryMode())
    }

    /** Flash is off, so nothing has loaded the stored choice yet: the tap must read it, not start in Normal. */
    @Test
    fun `starting Flash from the tile keeps the stored choice`() {
        prefs.edit().clear().putString("mode", "ECO").commit()
        Robolectric.buildService(FlashTileService::class.java).create().get().onClick()
        assertEquals(ECO, DiscoveryEngineHolder.currentDiscoveryMode())
        assertEquals("ECO", prefs.getString("mode", null))
    }
}
