package com.transfer.flash.notifications

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import com.transfer.flash.ui.settings.FlashNotificationSetting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The Notifications page's switches on Android. Everything is on until the person turns it off.
 *
 * SharedPreferences rather than the settings DataStore: a message can arrive in a process that has just been started in the
 * background, and the choice must be known at the moment the notification is built, not after a flow has loaded.
 */
object FlashNotificationPrefs {
    private const val FILE = "flash_notification_settings"

    private val offState = MutableStateFlow<Set<FlashNotificationSetting>>(emptySet())
    private var prefs: SharedPreferences? = null

    /** The switches that are off, for the Settings page. */
    fun off(context: Context): StateFlow<Set<FlashNotificationSetting>> {
        open(context)
        return offState.asStateFlow()
    }

    fun isOn(context: Context, setting: FlashNotificationSetting): Boolean {
        open(context)
        return setting !in offState.value
    }

    fun set(context: Context, setting: FlashNotificationSetting, on: Boolean) {
        val store = open(context)
        synchronized(this) {
            store.edit().putBoolean(setting.key, on).apply()
            offState.value = if (on) offState.value - setting else offState.value + setting
        }
    }

    /** Drops what is held in memory, so the next read comes from the file, as after a restart. */
    @VisibleForTesting
    internal fun forget() = synchronized(this) { prefs = null }

    private fun open(context: Context): SharedPreferences = synchronized(this) {
        prefs ?: context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).also { store ->
            offState.value = FlashNotificationSetting.entries.filterNot { store.getBoolean(it.key, true) }.toSet()
            prefs = store
        }
    }
}
