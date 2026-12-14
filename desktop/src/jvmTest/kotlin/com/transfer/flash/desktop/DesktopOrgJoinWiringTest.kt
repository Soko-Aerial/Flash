@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import java.io.File
import java.io.StringReader
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** UI-080 / MASTER-MULTITENANT-PLAN M7 on the desktop: the built-in master and how the shell is wired to the shared layer. */
class DesktopOrgJoinWiringTest {

    private fun source(rel: String): String {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, rel).isFile }
        return File(base, rel).readText()
    }

    private fun p256Spki(): ByteArray =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public.encoded

    /** Parses the file exactly as `FlashMasterPropertiesTask` writes it. */
    private fun written(url: String, key: String): Properties =
        Properties().apply { load(StringReader("url=$url\nlistingSpki=$key\n")) }

    @Test
    fun `the generated properties name the built-in master`() {
        val spki = p256Spki()
        val endpoint = DesktopMasterConfig.parse(written("https://master.example:8443", Base64.getEncoder().encodeToString(spki)))
        assertEquals("https://master.example:8443", endpoint?.url)
        assertContentEquals(spki, endpoint?.listingKeySpki)
    }

    @Test
    fun `a build without a master, or with a broken one, has no list`() {
        assertNull(DesktopMasterConfig.parse(written("", "")))
        assertNull(DesktopMasterConfig.parse(Properties()), "no resource values at all")
        val key = Base64.getEncoder().encodeToString(p256Spki())
        assertNull(DesktopMasterConfig.parse(written("http://master.example", key)), "cleartext")
        assertNull(DesktopMasterConfig.parse(written("https://master.example/o/acme", key)), "a path")
        assertNull(DesktopMasterConfig.parse(written("https://master.example", "")), "no key")
        val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public.encoded
        assertNull(DesktopMasterConfig.parse(written("https://master.example", Base64.getEncoder().encodeToString(rsa))), "not P-256")
    }

    @Test
    fun `the reader and the build task agree on the keys`() {
        val task = source("build-logic/src/main/kotlin/com/transfer/flash/buildlogic/FlashMasterConfig.kt")
        assertTrue(task.contains("\"url=\${values.url}\\nlistingSpki=\${values.listingSpki}\\n\""))
        val desktopBuild = source("desktop/build.gradle.kts")
        assertTrue(desktopBuild.contains("generateFlashMasterProperties"))
    }

    @Test
    fun `an invite link while a request waits goes through the shared question on every desktop path`() {
        val shell = source("desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt")
        val settingsBlock = shell.substringAfter("private fun DesktopSettingsDestination(")
        val settingsEnrol = settingsBlock.substringAfter("val onEnrollDeviceAction").substringBefore("hub.enroll(invite)")
        assertTrue(settingsEnrol.contains("orgController?.admitInvite(link) == false"))
        val dialogEnrol = shell.substringAfter("com.transfer.flash.ui.settings.FlashEnrollDialog(").substringBefore("hub.enroll(invite)")
        assertTrue(dialogEnrol.contains("orgController?.admitInvite(link) == false"))
        assertEquals(2, Regex("""hub\.enroll\(invite\)""").findAll(shell).count(), "no third enrolment path skips the question")
    }

    @Test
    fun `desktop shows the layer after the splash and never offers the debug override`() {
        val shell = source("desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt")
        val main = source("desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopMain.kt")
        assertTrue(shell.contains("com.transfer.flash.ui.orgs.FlashOrgOnboardingLayer("))
        assertTrue(shell.contains("splashSettled = splashSettled,"))
        assertTrue(main.contains("splashSettled = launchSplash.phase == FlashLaunchSplashGate.Phase.Skipped"))
        val settingsBlock = shell.substringAfter("private fun DesktopSettingsDestination(")
        assertTrue(settingsBlock.contains("masterOverride = null,"))
        assertTrue(settingsBlock.contains("onEditMasterOverride = null,"))
        assertFalse(shell.contains("FlashMasterOverrideDialog"))
    }

    @Test
    fun `desktop composes the onboarding layer after the main shell so chooser and list paint on top`() {
        val shell = source("desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt")
        val body = shell.substringBefore("private fun DesktopOrgOnboardingHost(")
        val navRailIndex = body.indexOf("if (useNavRail)")
        val callOverlayIndex = body.indexOf("DesktopCallOverlayHost(")
        val onboardingIndex = body.indexOf("DesktopOrgOnboardingHost(")
        val snackbarIndex = body.indexOf("SnackbarHost(")
        assertTrue(navRailIndex > 0, "expected main desktop shell layout")
        assertTrue(
            onboardingIndex > navRailIndex,
            "DesktopOrgOnboardingHost must be composed after the main desktop shell so FlashOrgChooserScreen/FlashOrgListScreen paint on top (ERROR-1150)",
        )
        assertTrue(
            callOverlayIndex > onboardingIndex,
            "DesktopCallOverlayHost should remain above the onboarding layer so incoming calls are never hidden",
        )
        assertTrue(snackbarIndex > onboardingIndex, "SnackbarHost should stay above the onboarding layer")
    }
}
