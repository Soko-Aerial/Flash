package com.transfer.flash.desktop

import androidx.compose.runtime.*
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import com.transfer.flash.ui.theme.FlashEffects
import com.transfer.flash.ui.theme.FlashEffectsPolicy
import com.transfer.flash.ui.theme.FlashPowerSaverEffects
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class DesktopPower(val systemSaver: Boolean = false, val percent: Int? = null)

/** SYSTEM_POWER_STATUS has four BYTEs followed by two DWORDs. Never sign-extend the battery flags. */
internal fun windowsPower(bytes: ByteArray): DesktopPower {
    if (bytes.size != 12) return DesktopPower()
    val flags = bytes[1].toInt() and 255
    val percent = (bytes[2].toInt() and 255).takeIf { it <= 100 && flags != 255 && flags and 128 == 0 }
    return DesktopPower(bytes[3].toInt() == 1, percent)
}

private interface KernelPower : StdCallLibrary {
    fun GetSystemPowerStatus(status: Pointer): Boolean
}

private val kernelPower by lazy { Native.load("kernel32", KernelPower::class.java) }

private fun command(vararg args: String): String? {
    val process = ProcessBuilder(*args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    return try {
        if (!process.waitFor(500, TimeUnit.MILLISECONDS) || process.exitValue() != 0) null
        else process.inputStream.use { it.readNBytes(4096).decodeToString().trim() }
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
}

internal fun linuxCapacity(root: File): Int? =
    root.listFiles()?.mapNotNull { supply ->
        runCatching {
            if (supply.resolve("type").readText().trim() != "Battery") return@runCatching null
            if (supply.resolve("scope").takeIf { it.isFile }?.readText()?.trim() == "Device") return@runCatching null
            if (supply.resolve("present").takeIf { it.isFile }?.readText()?.trim() == "0") return@runCatching null
            supply.resolve("capacity").readText().trim().toIntOrNull()?.takeIf { it in 0..100 }
        }.getOrNull()
    }?.minOrNull()

internal fun macPower(output: String): DesktopPower = DesktopPower(
    systemSaver = Regex("""(?m)^\s*lowpowermode\s+1\s*$""").containsMatchIn(output),
    percent = Regex("""\b(\d{1,3})%""").find(output)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..100 },
)

private fun desktopPower(mode: FlashPowerSaverEffects): DesktopPower = try {
    when (detectDesktopOs()) {
        DesktopOs.WINDOWS -> Memory(12L).use { status ->
            if (kernelPower.GetSystemPowerStatus(status)) windowsPower(status.getByteArray(0, 12)) else DesktopPower()
        }
        DesktopOs.LINUX -> if (mode == FlashPowerSaverEffects.System) {
            DesktopPower(systemSaver = command("powerprofilesctl", "get") == "power-saver")
        } else DesktopPower(percent = linuxCapacity(File("/sys/class/power_supply")))
        DesktopOs.MACOS -> macPower(
            command("/usr/bin/pmset", "-g", if (mode == FlashPowerSaverEffects.System) "live" else "batt").orEmpty(),
        )
        DesktopOs.OTHER -> DesktopPower()
    }
} catch (_: LinkageError) {
    DesktopPower()
} catch (_: Exception) {
    DesktopPower()
}

/** Shared by the main and toast windows. No subprocess or timer in the default Off mode. */
@Composable
internal fun rememberDesktopPowerEffects(mode: FlashPowerSaverEffects): State<FlashEffects?> = key(mode) {
    produceState<FlashEffects?>(if (mode == FlashPowerSaverEffects.Off) FlashEffects() else null) {
        if (mode == FlashPowerSaverEffects.Off) return@produceState
        while (true) {
            val power = withContext(Dispatchers.IO) { desktopPower(mode) }
            value = FlashEffectsPolicy.resolve(mode, power.systemSaver, power.percent, value?.saving == true)
            delay(15_000)
        }
    }
}
