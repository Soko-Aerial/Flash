package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T9 / ADR-403: the chrome glass and live backdrop blur are applied to the header and the composer
 * only, never to message bubbles, menus, floating controls, or security/enrolment surfaces.
 *
 * The policy is unit-tested in `:ui:theme`; this guards the structural invariants across `:ui:chat`
 * that a future edit could break silently (A3.1, D2, D7, D10).
 */
class FlashChromeGlassWiringTest {

    private fun repoRoot(): File {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        error("Could not locate repository root")
    }

    private fun source(relativePath: String): String {
        val candidate = File(repoRoot(), relativePath)
        check(candidate.isFile) { "Could not locate $relativePath" }
        return candidate.readText()
    }

    private fun mainChatFiles(): List<File> {
        val dir = File(repoRoot(), "ui/chat/src")
        check(dir.isDirectory) { "Missing ${dir.absolutePath}" }
        return dir.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.endsWith("Main") }
            .flatMap { sourceSet ->
                sourceSet.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            }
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
        assertTrue(glass.contains("flashBackdropBlur("))
    }

    @Test
    fun `flashChromeGlass is called only from FlashChatHeader and FlashComposer (D10)`() {
        val callers = mainChatFiles()
            .filter { it.name != "FlashChromeGlass.kt" }
            .filter { it.readText().contains(".flashChromeGlass(") }
            .map { it.name }
            .sorted()

        assertEquals(
            listOf("FlashChatHeader.kt", "FlashComposer.kt"),
            callers,
            "Only the chat header and composer may use flashChromeGlass",
        )
    }

    @Test
    fun `flashBackdropSource is applied exactly once to the conversation content Box before overlays (D2)`() {
        val callers = mainChatFiles()
            .filter { it.name != "FlashBackdrop.kt" }
            .filter { it.readText().contains("flashBackdropSource(") }

        assertEquals(
            listOf("FlashConversationScreen.kt"),
            callers.map { it.name },
            "Only FlashConversationScreen may apply flashBackdropSource",
        )
        val conversation = callers.single().readText()
        val occurrences = Regex("""\.flashBackdropSource\(""").findAll(conversation).count()
        assertEquals(1, occurrences, "flashBackdropSource must be applied exactly once")

        // D2: sendMorph and FlashReactionFlightOverlay must appear AFTER the backdrop source so
        // overlays are never captured into the chrome blur, and wallpaperGround paints inside it.
        val sourceIdx = conversation.indexOf(".flashBackdropSource(")
        val groundIdx = conversation.indexOf(".background(wallpaperGround)", startIndex = sourceIdx)
        val listIdx = conversation.indexOf("FlashMessageList(", startIndex = sourceIdx)
        val morphIdx = conversation.indexOf("sendMorph?.let", startIndex = sourceIdx)
        val flightIdx = conversation.indexOf("FlashReactionFlightOverlay(", startIndex = sourceIdx)
        assertTrue(sourceIdx in 0 until listIdx, "flashBackdropSource must wrap FlashMessageList")
        assertTrue(groundIdx in sourceIdx until listIdx, "Opaque wallpaperGround must paint inside flashBackdropSource")
        assertTrue(listIdx < morphIdx, "sendMorph must draw after the backdrop source")
        assertTrue(morphIdx < flightIdx, "FlashReactionFlightOverlay must draw after the backdrop source")
        assertTrue(
            conversation.contains("CompositionLocalProvider(LocalFlashBackdrop provides conversationBackdrop)"),
            "Backdrop must be scoped strictly to the conversation Scaffold",
        )
    }

    @Test
    fun `flashBackdropBlur is reached only through FlashChromeGlass (A3_1)`() {
        val callers = mainChatFiles()
            .filter { it.name != "FlashBackdrop.kt" }
            .filter { it.readText().contains("flashBackdropBlur(") }
            .map { it.name }

        assertEquals(
            listOf("FlashChromeGlass.kt"),
            callers,
            "flashBackdropBlur must only be called from FlashChromeGlass.kt",
        )
    }

    @Test
    fun `no BlurEffect or renderEffect appears in any sheet, menu, bubble, or security file (A3_1, D7)`() {
        val offenders = mainChatFiles()
            .filter { it.name != "FlashBackdrop.kt" }
            .filter { file ->
                val text = file.readText()
                text.contains("BlurEffect(") || text.contains("renderEffect")
            }
            .map { it.name }

        assertEquals(
            emptyList(),
            offenders,
            "BlurEffect/renderEffect must stay strictly inside FlashBackdrop.kt, found in: $offenders",
        )
    }

    @Test
    fun `no security or enrolment surface uses the glass`() {
        val securityFiles = listOf(
            "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashEncryptionIndicators.kt",
            "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashEnrollDialog.kt",
            "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashHubNotice.kt",
            "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt",
            "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashConversationMenu.kt",
        )
        for (path in securityFiles) {
            val content = source(path)
            assertFalse(
                content.contains("flashChromeGlass"),
                "$path must keep an opaque, non-blurred surface",
            )
            assertFalse(
                content.contains("flashBackdropBlur"),
                "$path must not blur",
            )
            assertFalse(
                content.contains("flashBackdropSource"),
                "$path must not capture a backdrop",
            )
        }
    }
}
