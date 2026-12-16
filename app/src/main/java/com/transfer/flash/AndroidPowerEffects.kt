package com.transfer.flash

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.transfer.flash.ui.theme.FlashEffects
import com.transfer.flash.ui.theme.FlashEffectsPolicy
import com.transfer.flash.ui.theme.FlashPowerSaverEffects

private fun Intent?.percentage(): Int? {
    if (this == null || !getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)) return null
    val level = getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return if (scale > 0 && level in 0..scale) (level * 100L / scale).toInt() else null
}

private fun Context.systemSaver(): Boolean =
    (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

/** One snapshot before the app splash can play. The normal observer takes over in composition. */
internal fun readLaunchEffects(context: Context, mode: FlashPowerSaverEffects): FlashEffects {
    if (mode == FlashPowerSaverEffects.Off) return FlashEffects()
    val battery = if (mode == FlashPowerSaverEffects.Below15) {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    } else null
    return FlashEffectsPolicy.resolve(mode, mode == FlashPowerSaverEffects.System && context.systemSaver(), battery.percentage())
}

@Composable
internal fun rememberAndroidEffects(mode: FlashPowerSaverEffects?): FlashEffects {
    val app = LocalContext.current.applicationContext
    // A restored latch must survive the brief null while DataStore reopens after rotation.
    var below by rememberSaveable { mutableStateOf(false) }
    var sample by remember(mode) { mutableStateOf<FlashEffects?>(null) }
    DisposableEffect(app, mode) {
        if (mode == null) return@DisposableEffect onDispose { }
        if (mode != FlashPowerSaverEffects.Below15) below = false
        if (mode == FlashPowerSaverEffects.Off) return@DisposableEffect onDispose { }
        val system = mode == FlashPowerSaverEffects.System
        val filter = IntentFilter(if (system) PowerManager.ACTION_POWER_SAVE_MODE_CHANGED else Intent.ACTION_BATTERY_CHANGED)
        fun refresh(intent: Intent?) {
            val current = FlashEffectsPolicy.resolve(mode, system && app.systemSaver(), intent.percentage(), below)
            if (!system) below = current.saving
            sample = current
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh(intent)
        }
        val sticky = ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh(sticky)
        onDispose { app.unregisterReceiver(receiver) }
    }
    return sample ?: remember(mode, below) {
        // The launch gate already sampled power. Do not cancel it just because registration is pending.
        FlashEffects(saving = below && mode != FlashPowerSaverEffects.Off)
    }
}
