package com.transfer.flash

import com.transfer.flash.core.transfer.model.FlashTransferDirection
import com.transfer.flash.core.transfer.model.FlashTransferState
import com.transfer.flash.transfer.ProgressiveMediaPolicy
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Task 4: the host half of "play this receive while it is still downloading".
 *
 * The Android-only part (opening the file, probing the boxes) needs a device; what a unit test can
 * pin is the decision that gates it — a source is offered for an inbound, unfinished MP4 and for
 * nothing else — plus the fact that `MainActivity` actually passes the lambda into the chat screen.
 */
class ProgressiveVideoWiringTest {

    private fun repoFile(relativePath: String): String {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath).readText()
    }

    @Test
    fun `a video still being received is streamable while paused or transferring`() {
        assertTrue(
            ProgressiveMediaPolicy.shouldStream(
                FlashTransferDirection.Receiving,
                FlashTransferState.Transferring,
                mime = "video/mp4",
                fileName = "clip.mp4",
            ),
        )
        assertTrue(
            ProgressiveMediaPolicy.shouldStream(
                FlashTransferDirection.Receiving,
                FlashTransferState.Paused,
                mime = "video/mp4",
                fileName = "clip.mp4",
            ),
        )
    }

    @Test
    fun `a sending row is never streamed from`() {
        assertFalse(
            ProgressiveMediaPolicy.shouldStream(
                FlashTransferDirection.Sending,
                FlashTransferState.Transferring,
                mime = "video/mp4",
                fileName = "clip.mp4",
            ),
        )
    }

    @Test
    fun `finished and failed rows take the normal path`() {
        listOf(
            FlashTransferState.Completed,
            FlashTransferState.Failed,
            FlashTransferState.Cancelled,
            FlashTransferState.Offered,
            FlashTransferState.Verifying,
            FlashTransferState.Queued,
        ).forEach { state ->
            assertFalse(
                "state $state must not stream",
                ProgressiveMediaPolicy.shouldStream(
                    FlashTransferDirection.Receiving,
                    state,
                    mime = "video/mp4",
                    fileName = "clip.mp4",
                ),
            )
        }
    }

    @Test
    fun `only MP4 family containers stream`() {
        assertTrue(ProgressiveMediaPolicy.isMp4("video/mp4", "clip.mp4"))
        assertTrue(ProgressiveMediaPolicy.isMp4("video/quicktime", "clip.mov"))
        assertTrue(ProgressiveMediaPolicy.isMp4(null, "clip.m4v"))
        assertTrue(ProgressiveMediaPolicy.isMp4("application/octet-stream", "clip.mp4"))

        // Another video container: the box walk does not understand it, so no guessing from the name.
        assertFalse(ProgressiveMediaPolicy.isMp4("video/webm", "clip.webm"))
        assertFalse(ProgressiveMediaPolicy.isMp4("video/x-matroska", "clip.mkv"))
        assertFalse(ProgressiveMediaPolicy.isMp4("audio/mp4", "note.m4a"))
        assertFalse(ProgressiveMediaPolicy.isMp4("application/pdf", "document.pdf"))
        // A mime parameter list must not defeat the exact match.
        assertTrue(ProgressiveMediaPolicy.isMp4("video/mp4; codecs=avc1", "clip.bin"))
    }

    @Test
    fun `MainActivity passes a progressive source into the conversation screen`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")

        // JUnit 4's Assert.assertTrue takes the message FIRST (`assertTrue(String, boolean)`); the
        // kotlin.test overload the other wiring tests use has the opposite order.
        assertTrue(
            "MainActivity must build one stable uri-keyed lambda rather than a new one per recomposition",
            main.contains("val progressiveVideoFor: (String) -> FlashProgressiveMedia? = remember"),
        )
        assertTrue(
            "The uri-keyed lambda must resolve the live transfer repository, not a snapshot",
            main.contains("progressiveMediaFor(toastContext, DiscoveryEngineHolder.currentTransfers(), uri)"),
        )
        assertTrue(
            "The rotation-safe lookup is keyed by the transfer id, which is what a restored viewer still holds",
            main.contains("val progressiveVideoForTransfer: (String) -> FlashProgressiveMedia? = remember"),
        )
        assertTrue(
            "The conversation screen needs both lambdas; without them every card falls back to Download-Only",
            main.contains("progressiveFor = progressiveVideoFor,"),
        )
        assertTrue(
            "The id-keyed form must reach the viewer as well",
            main.contains("progressiveForTransfer = progressiveVideoForTransfer,"),
        )
    }

    @Test
    fun `the policy module stays free of Android types`() {
        val source = repoFile("app/src/main/java/com/transfer/flash/transfer/AndroidProgressiveMedia.kt")

        assertTrue(
            "The pure predicates must stay in a testable object",
            source.contains("internal object ProgressiveMediaPolicy"),
        )
        val policy = source.substringAfter("internal object ProgressiveMediaPolicy")
            .substringBefore("internal class AndroidProgressiveMedia")
        assertFalse(
            "ProgressiveMediaPolicy must not name android.* types or the JVM unit test cannot load it",
            policy.contains("android."),
        )
    }
}
