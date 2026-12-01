package com.transfer.flash.debug

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The host's copy of Settings → Calling → "Calls only through a relay" (ADR-373, ADR-381).
 *
 * The persisted value lives in `FlashSettingsDataStore`, which only `AppEngine` opens (a DataStore may
 * be opened once per process). A process booted by `FlashBackgroundService`, `FlashKeepaliveWorker` or
 * `FlashTransferActionReceiver` never builds `AppEngine`, so the holder used to answer `false` — a
 * stored "on" was then ignored and an incoming call offered host/server-reflexive candidates the user
 * had forbidden (TGFIX finding 1).
 *
 * Three rules make that impossible:
 * - **Unknown is `null`, and `null` fails closed**: `resolvePeerCallIce` treats it as "on", so a call
 *   resolved before the value is known is relayed or refused, never direct.
 * - **A cold-process copy** ([readCached]/[writeCached], the `flash_flags` SharedPreferences file the
 *   keep-listening opt-in already uses) is loaded when the engine boots, so a background boot knows
 *   the stored answer without the DataStore.
 * - **Every DataStore value is written through** by [set], so the copy follows the setting.
 *
 * A cache read failure leaves the value unknown (fail closed) rather than guessing "off".
 */
class RelayOnlyCallsGate(
    private val readCached: () -> Boolean?,
    private val writeCached: (Boolean) -> Unit,
) {
    private val _value = MutableStateFlow<Boolean?>(null)

    /** The known setting, or `null` while unknown (treated as "on" by the call resolver). */
    val value: Boolean? get() = _value.value

    /** Observed by the chat header so the call buttons follow the setting. */
    val flow: StateFlow<Boolean?> = _value.asStateFlow()

    /** The value to apply to anything that must not leak: unknown counts as "on". */
    val effective: Boolean get() = _value.value ?: true

    /** Loads the cold-process copy when nothing better is known yet. Called at engine boot. */
    fun loadCachedIfUnknown() {
        if (_value.value != null) return
        val cached = runCatching { readCached() }.getOrNull() ?: return
        _value.compareAndSet(null, cached)
    }

    /** The authoritative value from the settings store; also refreshes the cold-process copy. */
    fun set(enabled: Boolean) {
        _value.value = enabled
        runCatching { writeCached(enabled) }
    }
}
