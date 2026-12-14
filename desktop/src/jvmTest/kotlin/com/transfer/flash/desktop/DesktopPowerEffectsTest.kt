package com.transfer.flash.desktop

import java.nio.file.Files
import kotlin.test.*

class DesktopPowerEffectsTest {
    @Test
    fun windowsBytesIncludeSaverOnMainsAndAbsentOrUnknownBattery() {
        val status = ByteArray(12)
        status[0] = 1
        status[1] = 8
        status[2] = 14
        status[3] = 1
        assertEquals(DesktopPower(true, 14), windowsPower(status))
        status[1] = 128.toByte()
        assertEquals(DesktopPower(true, null), windowsPower(status))
        status[1] = 0
        status[2] = 255.toByte()
        status[3] = 0
        assertEquals(DesktopPower(), windowsPower(status))
        assertEquals(DesktopPower(), windowsPower(byteArrayOf()))
    }

    @Test
    fun linuxIgnoresDisconnectedBatteriesAndPeripheralLevels() {
        val root = Files.createTempDirectory("flash-power").toFile()
        try {
            assertNull(linuxCapacity(root))
            val battery = root.resolve("BAT0").apply { mkdir() }
            battery.resolve("type").writeText("Battery")
            battery.resolve("capacity").writeText("12")
            battery.resolve("scope").writeText("Device")
            assertNull(linuxCapacity(root))
            battery.resolve("scope").writeText("System")
            assertEquals(12, linuxCapacity(root))
            battery.resolve("present").writeText("0")
            assertNull(linuxCapacity(root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun macParsesOnlyTheRequestedSignals() {
        assertTrue(macPower(" lowpowermode   1").systemSaver)
        assertEquals(14, macPower("InternalBattery-0 14%; charging").percent)
        assertEquals(DesktopPower(), macPower("AC Power"))
    }
}
