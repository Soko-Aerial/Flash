package com.transfer.flash.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Structural caller contracts; real AWT/Compose interactions remain PERF-E device checks. */
class DesktopCompositionOwnershipTest {
    private fun source(name: String): String {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/$name.kt").isFile }
        return File(base, "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/$name.kt").readText()
    }

    /**
     * ERROR-1187. References to a local function are equal whatever they captured, so `rememberUpdatedState(::localFunction)`
     * never lets go of the first one. What the sender does with the chats of the moment is `ChatFileSenderTest`.
     */
    @Test
    fun `window scoped drop target uses the sender that asks for the chats at every send`() {
        val shell = source("DesktopShell")
        val drop = shell.substringAfter("DisposableEffect(window)").substringBefore("// ──", "")
        assertTrue(drop.contains("fileSender.send("))
        assertFalse(drop.contains("sendFileToPeer("), "a long-lived DropTarget must not keep a local function")
        for (file in listOf("DesktopShell", "DesktopMain")) {
            assertFalse(source(file).contains("rememberUpdatedState(::"), "$file: this never updates")
        }
    }

    @Test
    fun `production root owns radio above conditional window and passes it into settings`() {
        val main = source("DesktopMain")
        assertTrue(main.indexOf("val radioGatewayController = remember(engine)") < main.indexOf("if (isWindowVisible) {"))
        assertTrue(main.contains("scope = engine.scope"))
        assertTrue(main.contains("radioGatewayController = radioGatewayController"))
        val settings = source("DesktopShell").substringAfter("private fun DesktopSettingsDestination(")
        assertFalse(settings.contains("DesktopRadioGatewayController("), "Settings must not recreate a stored-ON manager")
        assertTrue(settings.contains("radioGatewayController.state.collectAsState()"))
    }

    @Test
    fun `composition reads only the non initializing ready pairing view`() {
        val shell = source("DesktopShell")
        assertTrue(shell.contains("remember(engine, ready) { engine.readyPairing }"))
        assertFalse(shell.contains("engine.pairing.pairing.collect"))
        assertFalse(shell.contains("engine.pairing.trustedPeers.collectAsState"))
        assertFalse(shell.contains("localFingerprint = engine.pairing"))
    }

    @Test
    fun `application observes OS motion preference for window and toast without synchronous composition queries`() {
        val main = source("DesktopMain")
        assertTrue(main.contains("DesktopOsReduceMotion.preferences.collectAsState(initial = false)"))
        // C2 (2026-12-05): both windows resolve through one FlashMotionPolicy helper, which also
        // reads the "Animations" choice; the OS value still reaches the main window and the toast.
        assertEquals(2, Regex(Regex.escape("desktopReduceMotion(desktopSettings, osReduceMotion)")).findAll(main).count())
        assertTrue(main.contains("FlashMotionPolicy.resolveReduceMotion("))
        assertFalse(main.contains("DesktopOsReduceMotion.isReduceMotion()"))
    }
}
