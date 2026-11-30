package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T9: the chrome glass is applied to the header and the composer only.
 *
 * The policy is unit-tested in `:ui:theme`; this guards the two properties a future edit could break
 * silently: that the two chrome surfaces use the material at all, and that no security surface does.
 */
class FlashChromeGlassWiringTest {

    private fun source(relativePath: String): String {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, relativePath)
            if (candidate.isFile) return candidate.readText()
            if (File(dir, "settings.gradle.kts").isFile) break
            dir = dir.parentFile
        }
        error("Could not locate $relativePath")
    }

    @Test
    fun `the header and composer use the chrome material`() {
        val header = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashChatHeader.kt")
        val composer = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashComposer.kt")
        val glass = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashChromeGlass.kt")

        assertTrue(header.contains(".flashChromeGlass(FlashChromeRole.Header, colors.backgroundSurface)"))
        assertTrue(composer.contains(".flashChromeGlass(FlashChromeRole.Composer, colors.composerSurface)"))
        assertTrue(glass.contains("FlashChromeGlassPolicy.mode("))
        assertTrue(glass.contains("drawWithCache"))
    }

    @Test
    fun `no security or enrolment surface uses the glass`() {
        val securityFiles = listOf(
            "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashEncryptionIndicators.kt",
            "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashEnrollDialog.kt",
        )
        for (path in securityFiles) {
            assertFalse(
                source(path).contains("flashChromeGlass"),
                "$path must keep an opaque, non-blurred surface",
            )
        }
    }
}
