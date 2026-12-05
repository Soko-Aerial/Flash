package com.transfer.flash.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Windows Settings → Personalization → Colors → "Transparency effects" (CHROME-BACKDROP-BLUR Q5,
 * owner 2026-12-01: when it is off, Flash's chat bars are solid, not tinted).
 *
 * The switch is stored as the `EnableTransparency` DWORD (1 = on, 0 = off) under
 * `HKCU\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize`. Label: *reported* (the
 * documented API is WinRT `UISettings.AdvancedEffectsEnabled`; the registry value is what it reads),
 * and *observed* on this project's Windows 11 PC on 2026-12-05 (`reg query` → `0x1`). Recorded in
 * `docs/plans/CHROME-BACKDROP-BLUR.md` section 1.
 *
 * Every failure (no value, no key, not Windows, JNA missing) answers "on", which is Windows' own
 * default and today's look. [preferences] polls off the UI thread like [DesktopOsReduceMotion].
 */
public object DesktopOsTransparency {
    private const val PERSONALIZE_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"
    private const val VALUE_NAME = "EnableTransparency"

    public val preferences: Flow<Boolean> = desktopTransparencyPreferences(::queryWindowsTransparency)

    internal fun queryWindowsTransparency(): Boolean? {
        if (detectDesktopOs() != DesktopOs.WINDOWS) return null
        return try {
            if (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, PERSONALIZE_KEY, VALUE_NAME)) {
                null
            } else {
                transparencyFromRegistry(
                    Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, PERSONALIZE_KEY, VALUE_NAME),
                )
            }
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }
}

/** `EnableTransparency`: 0 is off; any other value is on (Windows treats non-zero as enabled). */
internal fun transparencyFromRegistry(value: Int): Boolean = value != 0

/**
 * Polls [query]; null (unknown) keeps the last learned value, which starts as **on**, so a failed
 * probe never turns the bars solid on its own.
 */
internal fun desktopTransparencyPreferences(
    query: () -> Boolean?,
    pollIntervalMs: Long = 5_000L,
): Flow<Boolean> = flow {
    require(pollIntervalMs > 0)
    var current = true
    while (true) {
        val learned = try {
            query()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (learned != null) current = learned
        emit(current)
        delay(pollIntervalMs)
    }
}.distinctUntilChanged().flowOn(Dispatchers.IO)
