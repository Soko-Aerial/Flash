package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T8: the motion maths are unit-tested in `FlashMotionPolishTest`; this guards the wiring that makes
 * them reachable — a hero from the tapped tile, a send morph from the composer, and a reaction flight
 * from the picker. A dropped parameter here leaves every maths test green and the animation dead.
 */
class FlashMotionWiringTest {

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

    private fun stripComments(text: String): String = text
        // Only a line-leading block comment. A naive `/*...*/` regex also matches the MIME
        // wildcard "*/*" and would eat the rest of the file.
        .replace(Regex("(?m)^\\s*/\\*[\\s\\S]*?\\*/"), "")
        .lineSequence()
        .map { line -> line.replace(Regex("//.*$"), "") }
        .joinToString("\n")

    @Test
    fun `the viewer opens from the tapped tile's bounds`() {
        val screen = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashConversationScreen.kt"))
        val viewer = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMediaViewer.kt"))

        // TGFIX-CHAT-05: the tapped tile, by (message id, tile index), from the per-conversation
        // geometry; the registry itself is behaviour-tested in FlashChatGeometryTest.
        assertTrue(screen.contains("pendingViewerOrigin = chatGeometry.tile(msg.id, index)"))
        assertTrue(screen.contains("originBounds = pendingViewerOrigin"))
        assertTrue(screen.contains("val chatGeometry = remember(conversationId) { FlashChatGeometry() }"))
        assertTrue(screen.contains("geometry = chatGeometry,"))
        assertTrue(viewer.contains("originBounds: Rect? = null"))
        // Hero v2: the geometry, gates, release and return target are behaviour-tested in
        // FlashMediaHeroMathTest; these lines only prove the viewer is wired to that math.
        assertTrue(viewer.contains("FlashMediaHeroMath.fill("))
        assertTrue(viewer.contains("FlashMediaHeroMath.enabled("))
        assertTrue(viewer.contains("FlashMediaHeroMath.shouldDismiss("))
        assertTrue(viewer.contains("FlashMediaHeroMath.visibleCloseTarget("))
        // The close path must animate back before dismissing, not cut: a spring to 0, then onDismiss.
        assertTrue(Regex("""heroProgress\.animateTo\(\s*targetValue = 0f,\s*animationSpec = motion\.springDefaultSpec\(\)""").containsMatchIn(viewer))
        // The dismiss returns to the tile of the page being shown, not the opening tile.
        assertTrue(screen.contains("originBoundsFor = { page -> mediaViewerItems.getOrNull(page)?.image?.id?.let { chatGeometry.boundsForImage(it) } }"))
    }

    @Test
    fun `a single text send morphs from the composer into its row`() {
        val screen = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashConversationScreen.kt"))
        val composer = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashComposer.kt"))
        val list = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageList.kt"))

        assertTrue(composer.contains("onInputBounds: ((Rect) -> Unit)? = null"))
        assertTrue(composer.contains("onInputBounds.invoke(coordinates.boundsInWindow())"))
        assertTrue(screen.contains("onInputBounds = { composerBounds = it }"))
        assertTrue(screen.contains("sendMorph = SendMorphToken("))
        assertTrue(screen.contains("FlashSendMorphMath.overlayRect("))
        assertTrue(screen.contains("morphTargetId = sendMorph?.takeIf { it.to != null }?.targetId"))
        assertTrue(list.contains("onRowBounds: (rowKey: String, bounds: Rect) -> Unit"))
        assertTrue(list.contains("Modifier.alpha(0f)"))
    }

    @Test
    fun `a picked reaction flies from its emoji to the bubble`() {
        val screen = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashConversationScreen.kt"))
        val menu = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageContextMenu.kt"))

        assertTrue(menu.contains("onEmojiBounds.invoke(emoji, coordinates.boundsInWindow())"))
        assertTrue(screen.contains("onEmojiBounds = { emoji, bounds -> emojiBounds[emoji] = bounds }"))
        assertTrue(screen.contains("launchReactionFlight(msg.id, reaction, emojiBounds[reaction])"))
        assertTrue(screen.contains("FlashReactionFlightMath.add("))
        assertTrue(screen.contains("FlashReactionFlightMath.pointAt("))
        // TGFIX-CHAT-08/-09: expiry and scroll-out are FlashReactionFlightMath.live (behaviour-tested
        // in FlashChatGeometryTest), driven by the overlay's own frame clock.
        assertTrue(screen.contains("FlashReactionFlightMath.live("))
        assertTrue(screen.contains("FlashReactionFlightOverlay("))
        assertTrue(screen.contains("FlashReactionFlightMath.landingPoint(chatGeometry, messageId)"))
    }
}
