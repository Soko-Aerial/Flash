package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression guards for P1-3 bubble & layout optimizations and MD-09 voice tick isolation.
 */
class FlashHotScreenLayoutRegressionTest {

    private fun uiChatFile(relativePath: String): File {
        val candidates = listOf(
            File("src/commonMain/kotlin/com/transfer/flash/ui/$relativePath"),
            File("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    private fun stripComments(source: String): String =
        source
            .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            .lineSequence()
            .map { line -> line.replace(Regex("//.*$"), "") }
            .joinToString("\n")

    @Test
    fun `hot screens contain no BoxWithConstraints or IntrinsicSize_Min subcomposition`() {
        val hotFiles = listOf(
            "nearby/FlashNearbyScreen.kt",
            "transfers/FlashTransfersScreen.kt",
            "hub/FlashHubScreen.kt",
            "hub/FlashHubNews.kt",
            "hub/competition/opencode/HcComponents.kt",
            "settings/FlashSettingsScreen.kt",
            "chat/FlashMediaViewer.kt",
        )
        for (rel in hotFiles) {
            val content = stripComments(uiChatFile(rel).readText())
            assertFalse(
                content.contains("BoxWithConstraints"),
                "$rel must not use BoxWithConstraints (SubcomposeLayout)",
            )
            assertFalse(
                content.contains("IntrinsicSize.Min"),
                "$rel must not use IntrinsicSize.Min (double-pass intrinsic measurement)",
            )
        }
    }

    @Test
    fun `FlashBubbleSurface avoids idle clip, animateFloatAsState, and Android pointerInput`() {
        val content = stripComments(uiChatFile("chat/FlashMessageBubble.kt").readText())
        val surfaceStart = content.indexOf("private fun FlashBubbleSurface(")
        assertTrue(surfaceStart >= 0, "FlashBubbleSurface must exist")
        val surfaceBody = content.substring(surfaceStart, content.indexOf("private fun FlashRadioDeliveryLine("))

        assertFalse(
            surfaceBody.contains("animateFloatAsState("),
            "FlashBubbleSurface must not allocate animateFloatAsState() on every idle bubble",
        )
        assertFalse(
            surfaceBody.contains(".clip(shape)"),
            "FlashBubbleSurface must not apply unconditional .clip(shape) on idle bubbles",
        )
        assertTrue(
            surfaceBody.contains("if (isDesktopChatPlatform)"),
            "FlashBubbleSurface right-click pointerInput must be gated behind isDesktopChatPlatform",
        )
    }

    @Test
    fun `FlashVoiceMessageCard isolates coordinator observation and waveform ticks from composition`() {
        val content = stripComments(uiChatFile("chat/FlashVoiceMessageCard.kt").readText())
        val cardStart = content.indexOf("fun FlashVoiceMessageCard(")
        assertTrue(cardStart >= 0)
        val cardEnd = content.indexOf("internal fun FlashVoicePlaybackFrames(", startIndex = cardStart)
        assertTrue(cardEnd > cardStart)
        val cardBody = content.substring(cardStart, cardEnd)

        assertFalse(
            cardBody.contains("val activePlaybackKey = FlashVoicePlaybackCoordinator.activePlaybackKey"),
            "FlashVoiceMessageCard must not read activePlaybackKey directly in composition",
        )
        assertTrue(
            cardBody.contains("snapshotFlow { FlashVoicePlaybackCoordinator.activePlaybackKey }"),
            "FlashVoiceMessageCard must observe activePlaybackKey via snapshotFlow only while it holds the claim",
        )
    }

    @Test
    fun `SettingsModeOptions clamps minimum touch bounds and FlashHubScreen seeds initial width`() {
        val settingsContent = stripComments(uiChatFile("settings/FlashSettingsScreen.kt").readText())
        assertTrue(
            settingsContent.contains("minTouchPx.coerceAtMost(constraints.maxWidth)") &&
                settingsContent.contains("minTouchPx.coerceAtMost(constraints.maxHeight)"),
            "SettingsModeOptions Layout must clamp minWidth/minHeight against bounded parent constraints",
        )

        val hubContent = stripComments(uiChatFile("hub/FlashHubScreen.kt").readText())
        assertTrue(
            hubContent.contains("LocalWindowInfo.current.containerSize.width"),
            "FlashHubScreen must seed initial width from LocalWindowInfo before first onSizeChanged",
        )
    }
}
