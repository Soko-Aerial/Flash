package com.transfer.flash.desktop

import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

internal enum class DesktopOs {
    WINDOWS,
    MACOS,
    LINUX,
    OTHER,
}

internal data class OsCommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String = "",
)

/**
 * Cross-platform OS reduce-motion preference probe for Desktop:
 * - **Windows**: documented `SPI_GETCLIENTAREAANIMATION` query via JNA `user32`.
 * - **macOS**: `defaults read com.apple.universalaccess reduceMotion` (short timeout, fail-safe).
 * - **Linux**: GNOME `gsettings get org.gnome.desktop.interface enable-animations` / GTK `settings.ini`
 *   and KDE `kdeglobals` / `kreadconfig6` / `kreadconfig5` `AnimationDurationFactor`.
 *
 * All probes fail safely to `null` (unknown) on missing tools, timeouts, or errors; [preferences]
 * collects off the UI thread on [Dispatchers.IO] and defaults to `false` until a positive probe
 * overrides it, preserving the last learned value across transient failures.
 */
public object DesktopOsReduceMotion {
    private const val SPI_GETCLIENTAREAANIMATION = 0x1042
    private const val PROBE_TIMEOUT_MS = 1_500L
    private const val READER_JOIN_MS = 250L
    private const val PROBE_CACHE_TTL_MS = 4_000L
    private const val MAX_OUTPUT_CHARS = 4_096

    private data class CachedProbe(
        val value: Boolean?,
        val timestampNanos: Long,
    )

    internal interface SystemParameters : StdCallLibrary {
        fun SystemParametersInfoW(action: Int, parameter: Int, value: IntByReference, flags: Int): Boolean
    }

    private val windowsApi: SystemParameters by lazy {
        Native.load("user32", SystemParameters::class.java, W32APIOptions.UNICODE_OPTIONS)
    }

    private val unavailableCommands = ConcurrentHashMap.newKeySet<String>()
    private val cachedProbe = AtomicReference<CachedProbe?>(null)

    public val preferences: Flow<Boolean> = desktopReduceMotionPreferences(::queryOsPreference)

    /** Compatibility query; composition uses [preferences], not this synchronous native call. */
    public fun isReduceMotion(): Boolean = queryOsPreference() ?: false

    internal fun queryOsPreference(): Boolean? {
        val now = System.nanoTime()
        val cached = cachedProbe.get()
        if (cached != null && (now - cached.timestampNanos) < PROBE_CACHE_TTL_MS * 1_000_000L) {
            return cached.value
        }
        val probed = queryOsPreferenceUncached()
        cachedProbe.set(CachedProbe(probed, now))
        return probed
    }

    internal fun clearCacheForTesting() {
        cachedProbe.set(null)
        unavailableCommands.clear()
    }

    private fun queryOsPreferenceUncached(): Boolean? = when (detectDesktopOs()) {
        DesktopOs.WINDOWS -> queryWindowsPreference()
        DesktopOs.MACOS -> queryMacOsPreference(::runCommandProbe)
        DesktopOs.LINUX -> queryLinuxOsPreference(
            runCommand = ::runCommandProbe,
            readTextFile = ::readSmallConfigFile,
            env = { name -> System.getenv(name) },
            userHome = System.getProperty("user.home"),
        )
        DesktopOs.OTHER -> null
    }

    private fun queryWindowsPreference(): Boolean? = try {
        val animationsEnabled = IntByReference()
        clientAreaAnimationsToReduceMotion(
            windowsApi.SystemParametersInfoW(SPI_GETCLIENTAREAANIMATION, 0, animationsEnabled, 0),
            animationsEnabled.value,
        )
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    private fun runCommandProbe(command: List<String>): OsCommandResult? {
        val binary = command.firstOrNull() ?: return null
        if (binary in unavailableCommands) return null
        var process: Process? = null
        return try {
            process = ProcessBuilder(command).start()
            // D4: the streams are drained on daemon threads and the timeout applies to the process. Reading them to the end
            // first meant a hung gsettings/kreadconfig/defaults blocked this thread forever and the timeout never ran.
            val stdout = java.util.concurrent.atomic.AtomicReference("")
            val stderr = java.util.concurrent.atomic.AtomicReference("")
            val running = process
            val readers = listOf(
                Thread({ stdout.set(runCatching { readBoundedStream(running.inputStream) }.getOrDefault("")) }, "flash-os-probe-out"),
                Thread({ stderr.set(runCatching { readBoundedStream(running.errorStream) }.getOrDefault("")) }, "flash-os-probe-err"),
            )
            readers.forEach { it.isDaemon = true; it.start() }
            val finished = process.waitFor(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return null
            }
            readers.forEach { it.join(READER_JOIN_MS) }
            OsCommandResult(
                exitCode = process.exitValue(),
                stdout = stdout.get(),
                stderr = stderr.get(),
            )
        } catch (_: IOException) {
            // Missing binary or non-executable tool: avoid re-spawning it on every poll tick.
            unavailableCommands.add(binary)
            null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            process?.destroyForcibly()
            null
        } catch (_: Exception) {
            process?.destroyForcibly()
            null
        }
    }

    private fun readBoundedStream(stream: java.io.InputStream): String {
        val buffer = CharArray(512)
        val out = StringBuilder()
        stream.bufferedReader(Charsets.UTF_8).use { reader ->
            while (out.length < MAX_OUTPUT_CHARS) {
                val read = reader.read(buffer)
                if (read <= 0) break
                val toAppend = minOf(read, MAX_OUTPUT_CHARS - out.length)
                out.append(buffer, 0, toAppend)
            }
        }
        return out.toString()
    }

    private fun readSmallConfigFile(path: String): String? = try {
        val file = File(path)
        if (file.isFile && file.length() <= 512 * 1024L) file.readText(Charsets.UTF_8) else null
    } catch (_: Exception) {
        null
    }
}

internal fun detectDesktopOs(
    osName: String = System.getProperty("os.name", ""),
): DesktopOs = when {
    osName.startsWith("Windows", ignoreCase = true) -> DesktopOs.WINDOWS
    osName.startsWith("Mac", ignoreCase = true) || osName.contains("Darwin", ignoreCase = true) -> DesktopOs.MACOS
    osName.startsWith("Linux", ignoreCase = true) -> DesktopOs.LINUX
    else -> DesktopOs.OTHER
}

/** A failed query is not "animations disabled" and does not replace the last learned preference. */
internal fun clientAreaAnimationsToReduceMotion(querySucceeded: Boolean, enabled: Int): Boolean? =
    if (querySucceeded) enabled == 0 else null

internal fun parseMacOsReduceMotion(
    exitCode: Int,
    stdout: String,
    stderr: String = "",
): Boolean? {
    if (exitCode == 0) {
        return when (stdout.trim().lowercase()) {
            "1", "true", "yes" -> true
            "0", "false", "no" -> false
            else -> null
        }
    }
    if (stderr.contains("does not exist", ignoreCase = true)) {
        // Key never customized in com.apple.universalaccess -> system default is animations enabled.
        return false
    }
    return null
}

internal fun parseGsettingsEnableAnimations(
    exitCode: Int,
    stdout: String,
): Boolean? {
    if (exitCode != 0) return null
    return when (stdout.trim().lowercase()) {
        "false" -> true
        "true" -> false
        else -> null
    }
}

internal fun parseKreadConfigAnimationDurationFactor(
    exitCode: Int,
    stdout: String,
): Boolean? {
    if (exitCode != 0) return null
    val trimmed = stdout.trim()
    if (trimmed.isEmpty()) return false
    val factor = trimmed.toDoubleOrNull() ?: return null
    return factor <= 0.0
}

internal fun parseKdeGlobalsAnimationDurationFactor(iniContent: String): Boolean? {
    var inKdeSection = false
    for (rawLine in iniContent.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
        if (line.startsWith("[") && line.endsWith("]")) {
            inKdeSection = line.substring(1, line.length - 1).trim().equals("KDE", ignoreCase = true)
            continue
        }
        if (!inKdeSection) continue
        val eqIdx = line.indexOf('=')
        if (eqIdx <= 0) continue
        val key = line.substring(0, eqIdx).trim()
        if (key.equals("AnimationDurationFactor", ignoreCase = true)) {
            val value = line.substring(eqIdx + 1).trim().toDoubleOrNull() ?: return null
            return value <= 0.0
        }
    }
    return null
}

internal fun parseGtkSettingsIniAnimations(iniContent: String): Boolean? {
    var inSettingsSection = false
    for (rawLine in iniContent.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
        if (line.startsWith("[") && line.endsWith("]")) {
            inSettingsSection = line.substring(1, line.length - 1).trim().equals("Settings", ignoreCase = true)
            continue
        }
        if (!inSettingsSection) continue
        val eqIdx = line.indexOf('=')
        if (eqIdx <= 0) continue
        val key = line.substring(0, eqIdx).trim()
        if (key.equals("gtk-enable-animations", ignoreCase = true)) {
            return when (line.substring(eqIdx + 1).trim().lowercase()) {
                "0", "false", "no" -> true
                "1", "true", "yes" -> false
                else -> null
            }
        }
    }
    return null
}

internal fun queryMacOsPreference(
    runCommand: (List<String>) -> OsCommandResult?,
): Boolean? {
    val result = runCommand(listOf("defaults", "read", "com.apple.universalaccess", "reduceMotion")) ?: return null
    return parseMacOsReduceMotion(result.exitCode, result.stdout, result.stderr)
}

internal fun queryLinuxOsPreference(
    runCommand: (List<String>) -> OsCommandResult?,
    readTextFile: (String) -> String?,
    env: (String) -> String?,
    userHome: String?,
): Boolean? {
    val desktopHint = listOfNotNull(env("XDG_CURRENT_DESKTOP"), env("DESKTOP_SESSION"))
        .joinToString(":")
        .lowercase()
    val isKde = desktopHint.contains("kde") || desktopHint.contains("plasma")
    val xdgConfigHome = env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
        ?: userHome?.takeIf { it.isNotBlank() }?.let { "$it/.config" }

    fun probeKde(): Boolean? {
        xdgConfigHome?.let { configDir ->
            readTextFile("$configDir/kdeglobals")?.let { content ->
                parseKdeGlobalsAnimationDurationFactor(content)?.let { return it }
            }
        }
        for (tool in listOf("kreadconfig6", "kreadconfig5")) {
            val res = runCommand(listOf(tool, "--group", "KDE", "--key", "AnimationDurationFactor"))
            if (res != null) {
                parseKreadConfigAnimationDurationFactor(res.exitCode, res.stdout)?.let { return it }
            }
        }
        return null
    }

    fun probeGnomeAndGtk(): Boolean? {
        val gsettings = runCommand(
            listOf("gsettings", "get", "org.gnome.desktop.interface", "enable-animations"),
        )
        if (gsettings != null) {
            parseGsettingsEnableAnimations(gsettings.exitCode, gsettings.stdout)?.let { return it }
        }
        xdgConfigHome?.let { configDir ->
            for (gtkDir in listOf("gtk-4.0", "gtk-3.0")) {
                readTextFile("$configDir/$gtkDir/settings.ini")?.let { content ->
                    parseGtkSettingsIniAnimations(content)?.let { return it }
                }
            }
        }
        return null
    }

    return if (isKde) {
        probeKde() ?: probeGnomeAndGtk()
    } else {
        probeGnomeAndGtk() ?: probeKde()
    }
}

internal fun desktopReduceMotionPreferences(
    query: () -> Boolean?,
    pollIntervalMs: Long = 5_000L,
): Flow<Boolean> = flow {
    require(pollIntervalMs > 0)
    var current = false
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
