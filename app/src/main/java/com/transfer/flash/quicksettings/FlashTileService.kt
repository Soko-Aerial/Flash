package com.transfer.flash.quicksettings

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.debug.DiscoveryEngineHolder
import com.transfer.flash.debug.FlashBackgroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android Quick Settings Tile allowing users to toggle Flash discoverability
 * cleanly between Discoverable and Hidden from the Quick Settings shade.
 *
 * Long-pressing the tile opens Flash directly to the Nearby sharing screen via
 * the system [android.service.quicksettings.action.QS_TILE_PREFERENCES] intent filter.
 */
class FlashTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        serviceScope.launch {
            val running = DiscoveryEngineHolder.isRunning()
            val mode = DiscoveryEngineHolder.currentDiscoveryMode()
            when (FlashTileMath.tapAction(running, mode)) {
                FlashTileTapAction.START_DISCOVERABLE -> {
                    DiscoveryEngineHolder.setDiscoveryMode(FlashDiscoveryMode.STANDARD, applicationContext)
                    FlashBackgroundService.start(applicationContext)
                    // A-02: say "Starting…" and then what is really running; the service can be refused or slow to start.
                    showSpec(FlashTileMath.startingSpec())
                    kotlinx.coroutines.withTimeoutOrNull(START_WAIT_MS) {
                        while (!DiscoveryEngineHolder.isRunning()) kotlinx.coroutines.delay(200)
                    }
                    updateTileState()
                }
                FlashTileTapAction.HIDE -> {
                    DiscoveryEngineHolder.setDiscoveryMode(FlashDiscoveryMode.GHOST, applicationContext)
                    updateTileState()
                }
            }
        }
    }

    private fun updateTileState(
        mode: FlashDiscoveryMode = DiscoveryEngineHolder.currentDiscoveryMode(),
        running: Boolean = DiscoveryEngineHolder.isRunning(),
    ) {
        showSpec(FlashTileMath.tileSpec(running = running, mode = mode))
    }

    private fun showSpec(spec: FlashTileUiSpec) {
        val tile = qsTile ?: return
        tile.state = spec.tileState()
        tile.label = spec.label
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = spec.subtitle
        }
        tile.updateTile()
    }
}

/** A-02: how long a tap waits for the discovery service before the tile shows what is really running. */
private const val START_WAIT_MS: Long = 5_000L

internal enum class FlashTileTapAction {
    START_DISCOVERABLE,
    HIDE,
}

internal data class FlashTileUiSpec(
    val isActive: Boolean,
    val label: String,
    val subtitle: String,
) {
    fun tileState(): Int = if (isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
}

internal object FlashTileMath {
    fun tapAction(isRunning: Boolean, mode: FlashDiscoveryMode): FlashTileTapAction =
        if (isRunning && mode != FlashDiscoveryMode.GHOST) FlashTileTapAction.HIDE
        else FlashTileTapAction.START_DISCOVERABLE

    /** Shown between a tap and the service actually running (A-02). */
    fun startingSpec(): FlashTileUiSpec = FlashTileUiSpec(isActive = false, label = "Flash Share", subtitle = "Starting…")

    fun tileSpec(running: Boolean, mode: FlashDiscoveryMode): FlashTileUiSpec {
        if (!running) {
            return FlashTileUiSpec(
                isActive = false,
                label = "Flash Share",
                subtitle = "Off (Tap to start)",
            )
        }
        val subtitle = when (mode) {
            FlashDiscoveryMode.STANDARD -> "Discoverable"
            FlashDiscoveryMode.GHOST -> "Hidden"
            FlashDiscoveryMode.ECO -> "Battery saver"
            FlashDiscoveryMode.BOOST -> "Fast discovery"
            FlashDiscoveryMode.RECEIVE_KIOSK -> "Receive ready"
        }
        return FlashTileUiSpec(
            isActive = mode != FlashDiscoveryMode.GHOST,
            label = "Flash Share",
            subtitle = subtitle,
        )
    }
}
