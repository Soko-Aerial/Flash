package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The wiring guard for voice-note playback (Task 3): the bubble still drives the speed, and the
 * Android player is the Media3 one with audio focus rather than the old `MediaPlayer`.
 *
 * This is a source test on purpose. The seam is `@Composable` and the real decoder needs a device, so
 * nothing in this repo can execute it: every other kind of test here would be green while a later
 * "simplification" quietly put `MediaPlayer` back — restoring synchronous `prepare()` on the main
 * thread and losing audio focus, which is exactly the regression this task exists to prevent.
 * Source-level assertions are the only cheap tripwire for that.
 */
class FlashVoicePlayerWiringSourceTest {

    /** Resolves a repository-relative path from either working-directory shape Gradle uses. */
    private fun repoFile(relativePath: String): File {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, relativePath)
            if (candidate.isFile) return candidate
            // Stop at the repository root: below it, a miss means the file was moved or deleted.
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

    private fun voiceCardSource(): String = stripComments(
        repoFile("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashVoiceMessageCard.kt").readText(),
    )

    private fun androidPlayerFile(): File =
        repoFile("ui/platform-shims/src/androidMain/kotlin/com/transfer/flash/ui/shims/FlashAudioPlayer.android.kt")

    @Test
    fun `the voice card applies the selected speed to the player`() {
        // The speed pill sets `playbackSpeed`; if nothing forwards it, the pill is a decoration and the
        // note plays at 1x. Comments are stripped so a commented-out call cannot satisfy this.
        assertTrue(
            voiceCardSource().contains("audioPlayer.setSpeed("),
            "FlashVoiceMessageCard must call audioPlayer.setSpeed(…) so the 1x/1.5x/2x pill reaches the decoder",
        )
    }

    @Test
    fun `the android player asks for audio focus and sets playback speed through media3`() {
        // Not stripped: `handleAudioFocus` is documented as a named argument on purpose (the Java
        // overload has no parameter names), so it lives in the inline comment next to the call.
        val source = androidPlayerFile().readText()

        assertTrue(
            source.contains("setAudioAttributes("),
            "The Android player must apply media AudioAttributes (usage MEDIA, content type MUSIC)",
        )
        assertTrue(
            source.contains("/* handleAudioFocus = true */"),
            "The Android player must request audio focus (handleAudioFocus = true), so a call or another player pauses the note",
        )
        assertTrue(
            source.contains("PlaybackParameters("),
            "Playback speed must go through Media3 PlaybackParameters, not MediaPlayer.playbackParams",
        )
        assertTrue(
            source.contains("prepare()"),
            "The Media3 player must be prepared; the call is asynchronous by contract",
        )
    }

    @Test
    fun `the android player no longer uses android media MediaPlayer`() {
        // The whole point of Task 3: `MediaPlayer` in this file again would mean synchronous prepare
        // on the main thread and no audio focus. Comment stripping keeps prose ("we left MediaPlayer
        // behind") from tripping it, while an import or a constructor call still does — the two shapes
        // the regression could actually take.
        val code = stripComments(androidPlayerFile().readText())

        assertFalse(
            code.contains("android.media.MediaPlayer"),
            "The Android voice player must not import android.media.MediaPlayer again",
        )
        assertFalse(
            Regex("""\bMediaPlayer\s*\(""").containsMatchIn(code),
            "The Android voice player must not construct a MediaPlayer",
        )
        assertFalse(
            code.contains("setDataSource("),
            "setDataSource is the MediaPlayer API; Media3 uses MediaItem.fromUri",
        )
    }
}
