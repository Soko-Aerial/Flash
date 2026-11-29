package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Task 4 wiring guard: the viewer forwards a chunk-aware source to the platform surface, closes it
 * when the page leaves composition, and only the **Android** surface knows about Media3.
 *
 * A source test on purpose. The seam is `@Composable`, the player needs a device, and the failure
 * this prevents is silent: a later refactor that drops the parameter or closes the media inside the
 * DataSource leaves every other test green while the feature either stops working or closes the file
 * handle the next Media3 load needs.
 */
class FlashProgressiveVideoWiringTest {

    private fun repoFile(relativePath: String): File {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, relativePath)
            if (candidate.isFile) return candidate
            if (File(dir, "settings.gradle.kts").isFile) break
            dir = dir.parentFile
        }
        val rooted = File(relativePath)
        assertTrue(rooted.isFile, "Could not locate $relativePath from ${File(".").absolutePath}")
        return rooted
    }

    private fun stripComments(source: String): String =
        source
            .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            .lineSequence()
            .map { line -> line.replace(Regex("//.*$"), "") }
            .joinToString("\n")

    @Test
    fun `the media viewer forwards the source and closes it when the page disposes`() {
        val code = stripComments(
            repoFile("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMediaViewer.kt").readText(),
        )

        assertTrue(
            code.contains("progressiveFor: (String) -> FlashProgressiveMedia?"),
            "FlashMediaViewer must take a uri-keyed progressive source (default null keeps desktop/previews unchanged)",
        )
        assertTrue(
            code.contains("progressiveFor(videoUri)"),
            "The viewer must ask for a source for the page's own uri",
        )
        assertTrue(
            code.contains("DisposableEffect(progressive)"),
            "The viewer owns the handle, so it must have a DisposableEffect keyed on it",
        )
        assertTrue(
            code.contains("progressive?.close()"),
            "The handle must be closed when the page leaves composition",
        )
        assertTrue(
            code.contains("progressiveMedia = progressive"),
            "The source must reach the platform surface",
        )
    }

    @Test
    fun `the android surface binds a progressive DataSource with a retryable error policy`() {
        val code = stripComments(
            repoFile("ui/platform-shims/src/androidMain/kotlin/com/transfer/flash/ui/shims/FlashVideoSurface.android.kt")
                .readText(),
        )

        assertTrue(
            code.contains("FlashProgressiveDataSourceFactory("),
            "The Android surface must route the item through the chunk-aware DataSource",
        )
        assertTrue(
            code.contains("setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(3))"),
            "Three retries is the specified budget for 'the bytes have not arrived yet'",
        )
        assertTrue(
            code.contains("ExoPlayer.Builder(context, mediaSourceFactory)"),
            "ExoPlayer.Builder has no DataSource overload; the DataSourceFactory goes through the media source factory",
        )
        assertTrue(
            code.contains("key(mediaUri, progressiveMedia)"),
            "A different partial file must rebuild the player, not repoint it",
        )
    }

    @Test
    fun `the data source throws a retryable IOException for a hole and never a position error`() {
        val code = stripComments(
            repoFile("ui/platform-shims/src/androidMain/kotlin/com/transfer/flash/ui/shims/FlashProgressiveDataSource.android.kt")
                .readText(),
        )

        assertTrue(
            code.contains("FlashProgressiveUnavailable"),
            "A bounded-wait timeout must be recognised as 'not yet'",
        )
        assertTrue(
            code.contains("throw IOException("),
            "A hole must surface as a plain IOException so DefaultLoadErrorHandlingPolicy retries it",
        )
        assertTrue(
            code.contains("POSITION_OUT_OF_RANGE"),
            "A seek past the end is still a position error (the one shape the policy must not retry)",
        )
    }

    @Test
    fun `the desktop surface keeps no media3 dependency`() {
        val code = stripComments(
            repoFile("ui/platform-shims/src/jvmMain/kotlin/com/transfer/flash/ui/shims/FlashVideoSurface.jvm.kt").readText(),
        )

        assertFalse(
            code.contains("media3"),
            "The JVM actual must accept the parameter and ignore it; media3 is an Android-only dependency",
        )
        assertFalse(
            code.contains("FlashProgressiveDataSourceFactory"),
            "The desktop surface must not build the Android DataSource",
        )
        assertTrue(
            code.contains("progressiveMedia: FlashProgressiveMedia?"),
            "Both actuals must accept the new trailing parameter or the expect/actual contract breaks",
        )
    }
}
