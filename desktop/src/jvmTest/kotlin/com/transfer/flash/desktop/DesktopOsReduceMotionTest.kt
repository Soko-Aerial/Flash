package com.transfer.flash.desktop

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DesktopOsReduceMotionTest {

    @AfterTest
    fun tearDown() {
        DesktopOsReduceMotion.clearCacheForTesting()
    }

    @Test
    fun `disabled animations mean reduce motion but query failure is unknown`() {
        assertEquals(true, clientAreaAnimationsToReduceMotion(true, 0))
        assertEquals(false, clientAreaAnimationsToReduceMotion(true, 1))
        assertNull(clientAreaAnimationsToReduceMotion(false, 0))
        assertNull(clientAreaAnimationsToReduceMotion(false, 1))
    }

    @Test
    fun `preference changes emit without another UI event and failed queries preserve state`() = runBlocking {
        val results = listOf<Boolean?>(false, false, true, null, null, false)
        var index = 0
        val collected = withTimeout(5_000L) {
            desktopReduceMotionPreferences({ results[(index++).coerceAtMost(results.lastIndex)] }, 1L)
                .take(3).toList()
        }
        assertEquals(listOf(false, true, false), collected)
    }

    @Test
    fun `unsupported initial query keeps app default and later success emits`() = runBlocking {
        var count = 0
        val collected = withTimeout(5_000L) {
            desktopReduceMotionPreferences({ if (count++ == 0) null else true }, 1L).take(2).toList()
        }
        assertEquals(listOf(false, true), collected)
    }

    @Test
    fun `detectDesktopOs classifies Windows, macOS, Linux, and other hosts`() {
        assertEquals(DesktopOs.WINDOWS, detectDesktopOs("Windows 11"))
        assertEquals(DesktopOs.MACOS, detectDesktopOs("Mac OS X"))
        assertEquals(DesktopOs.MACOS, detectDesktopOs("Darwin"))
        assertEquals(DesktopOs.LINUX, detectDesktopOs("Linux"))
        assertEquals(DesktopOs.OTHER, detectDesktopOs("FreeBSD"))
    }

    @Test
    fun `parseMacOsReduceMotion handles enabled, disabled, unset default, and errors`() {
        assertEquals(true, parseMacOsReduceMotion(0, "1\n"))
        assertEquals(true, parseMacOsReduceMotion(0, "YES"))
        assertEquals(true, parseMacOsReduceMotion(0, "true"))
        assertEquals(false, parseMacOsReduceMotion(0, "0\n"))
        assertEquals(false, parseMacOsReduceMotion(0, "false"))
        assertEquals(
            false,
            parseMacOsReduceMotion(
                1,
                "",
                "The domain/default pair of (com.apple.universalaccess, reduceMotion) does not exist",
            ),
        )
        assertNull(parseMacOsReduceMotion(1, "", "command failed"))
        assertNull(parseMacOsReduceMotion(0, "unexpected"))
    }

    @Test
    fun `parseGsettingsEnableAnimations inverts enable-animations to reduceMotion`() {
        assertEquals(true, parseGsettingsEnableAnimations(0, "false\n"))
        assertEquals(false, parseGsettingsEnableAnimations(0, "true\n"))
        assertNull(parseGsettingsEnableAnimations(1, "false"))
        assertNull(parseGsettingsEnableAnimations(0, "maybe"))
    }

    @Test
    fun `parseKreadConfigAnimationDurationFactor and parseKdeGlobals handle zero and positive factors`() {
        assertEquals(true, parseKreadConfigAnimationDurationFactor(0, "0\n"))
        assertEquals(true, parseKreadConfigAnimationDurationFactor(0, "0.0"))
        assertEquals(false, parseKreadConfigAnimationDurationFactor(0, "0.5"))
        assertEquals(false, parseKreadConfigAnimationDurationFactor(0, "1"))
        assertEquals(false, parseKreadConfigAnimationDurationFactor(0, ""))
        assertNull(parseKreadConfigAnimationDurationFactor(1, "0"))
        assertNull(parseKreadConfigAnimationDurationFactor(0, "invalid"))

        val kdeIniDisabled = """
            [General]
            ColorScheme=BreezeDark

            [KDE]
            # User toggled off animations
            AnimationDurationFactor=0
        """.trimIndent()
        assertEquals(true, parseKdeGlobalsAnimationDurationFactor(kdeIniDisabled))

        val kdeIniFast = """
            [KDE]
            AnimationDurationFactor=0.25
        """.trimIndent()
        assertEquals(false, parseKdeGlobalsAnimationDurationFactor(kdeIniFast))

        val kdeIniOtherSection = """
            [Other]
            AnimationDurationFactor=0
        """.trimIndent()
        assertNull(parseKdeGlobalsAnimationDurationFactor(kdeIniOtherSection))
    }

    @Test
    fun `parseGtkSettingsIniAnimations parses Settings section cleanly`() {
        assertEquals(true, parseGtkSettingsIniAnimations("[Settings]\ngtk-enable-animations=0\n"))
        assertEquals(true, parseGtkSettingsIniAnimations("[Settings]\ngtk-enable-animations = false\n"))
        assertEquals(false, parseGtkSettingsIniAnimations("[Settings]\ngtk-enable-animations=1\n"))
        assertEquals(false, parseGtkSettingsIniAnimations("[Settings]\ngtk-enable-animations=true\n"))
        assertNull(parseGtkSettingsIniAnimations("[Settings]\ngtk-theme-name=Adwaita\n"))
    }

    @Test
    fun `queryLinuxOsPreference routes KDE and GNOME probes and falls back gracefully when tools are missing`() {
        val commandsSeen = mutableListOf<List<String>>()
        val kdeResult = queryLinuxOsPreference(
            runCommand = { cmd ->
                commandsSeen += cmd
                if (cmd.first() == "kreadconfig6") OsCommandResult(0, "0") else null
            },
            readTextFile = { null },
            env = { key -> if (key == "XDG_CURRENT_DESKTOP") "KDE" else null },
            userHome = "/home/tester",
        )
        assertEquals(true, kdeResult)
        assertTrue(commandsSeen.any { it.first() == "kreadconfig6" })

        val gnomeResult = queryLinuxOsPreference(
            runCommand = { cmd ->
                if (cmd.first() == "gsettings") OsCommandResult(0, "false\n") else null
            },
            readTextFile = { null },
            env = { key -> if (key == "XDG_CURRENT_DESKTOP") "ubuntu:GNOME" else null },
            userHome = "/home/tester",
        )
        assertEquals(true, gnomeResult)

        // When gsettings is missing, fallback reads GTK settings.ini without error.
        val gtkFallback = queryLinuxOsPreference(
            runCommand = { null },
            readTextFile = { path ->
                if (path == "/home/tester/.config/gtk-3.0/settings.ini") {
                    "[Settings]\ngtk-enable-animations=0"
                } else {
                    null
                }
            },
            env = { key -> if (key == "XDG_CURRENT_DESKTOP") "XFCE" else null },
            userHome = "/home/tester",
        )
        assertEquals(true, gtkFallback)

        // When all probes fail/missing, returns null so preferences default gracefully to false.
        val missingAll = queryLinuxOsPreference(
            runCommand = { null },
            readTextFile = { null },
            env = { null },
            userHome = null,
        )
        assertNull(missingAll)
    }

    @Test
    fun `queryMacOsPreference handles missing defaults binary and enabled probe`() {
        assertNull(queryMacOsPreference { null })
        assertEquals(true, queryMacOsPreference { OsCommandResult(0, "1\n") })
        assertEquals(false, queryMacOsPreference { OsCommandResult(0, "0\n") })
    }

    @Test
    fun `documented Windows read succeeds on Windows and other hosts never throw`() {
        val result = DesktopOsReduceMotion.queryOsPreference()
        if (System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) {
            assertNotNull(result, "SPI_GETCLIENTAREAANIMATION read or its JNA binding failed")
        } else {
            // On Linux/macOS hosts result may be true/false or null if headless/no DE tools installed.
            assertFalse(false)
            DesktopOsReduceMotion.isReduceMotion()
        }
    }
}
