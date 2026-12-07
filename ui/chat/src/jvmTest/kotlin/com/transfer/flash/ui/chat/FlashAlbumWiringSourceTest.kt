package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Task 7d (part two): the structural half of album grouping — the wiring a pure unit test cannot see.
 *
 * [FlashAlbumMath] decides *which* messages fold (pinned in `FlashAlbumMathTest`); these cases pin that
 * the list actually consumes those rows, keeps the message-id row key the anchor capture depends on,
 * pages against the row count, and that the album surface uses the shared image grid and reaction dock
 * with the newest photo as its attribution target.
 */
class FlashAlbumWiringSourceTest {

    private fun uiChatFile(relativePath: String): File {
        val candidates = listOf(
            File("src/commonMain/kotlin/com/transfer/flash/ui/$relativePath"),
            File("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    /**
     * Line-based comment stripping.
     *
     * A whole-file block-comment regex would treat the opening delimiter inside a Kotlin string
     * literal (for example a MIME wildcard used by the file picker) as a comment opener and delete
     * real code up to the next closing delimiter — which is exactly what happened when scanning
     * `FlashConversationScreen.kt`. Only full-line block comments are stripped; a trailing line
     * comment is removed in place.
     */
    private fun stripComments(source: String): String {
        val out = StringBuilder()
        var inBlock = false
        for (line in source.lineSequence()) {
            val trimmed = line.trimStart()
            if (inBlock) {
                if (line.contains("*/")) inBlock = false
                out.append('\n')
                continue
            }
            if (trimmed.startsWith("/*")) {
                if (!line.contains("*/")) inBlock = true
                out.append('\n')
                continue
            }
            out.append(line.replace(Regex("//.*$"), "")).append('\n')
        }
        return out.toString()
    }

    @Test
    fun `the message list renders album rows built by FlashAlbumMath`() {
        val list = stripComments(uiChatFile("chat/FlashMessageList.kt").readText())

        assertTrue(
            list.contains("FlashAlbumMath.buildRows(messages)"),
            "the list must fold rows through FlashAlbumMath, not ad hoc in the item lambda",
        )
        assertTrue(list.contains("val orderedRows = rows.asReversed()"), "rows are rendered newest first")
        assertTrue(
            list.contains("key = { _, row -> row.key }"),
            "each lazy item must be keyed by the row key (the first member's message id)",
        )
        assertTrue(
            list.contains("FlashMessageAlbumRow("),
            "an album row must render the album surface",
        )
        assertTrue(
            list.contains("flashRowContentType(row)"),
            "rows must use their own content type",
        )
        assertFalse(
            list.contains("key = { _, message -> flashMessageKey(message) }"),
            "the lazy key must not go back to the per-message key now that a row can hold several messages",
        )
        // The anchor capture stores lazy-item keys, so those keys must remain message ids.
        assertTrue(
            list.contains("internal fun flashMessageKey(message: FlashMessageUi): String = message.id"),
            "flashMessageKey must stay message.id (FlashDateSeparatorLogicTest pins its behaviour)",
        )
    }

    @Test
    fun `paging and anchor restore are measured in rows`() {
        val list = stripComments(uiChatFile("chat/FlashMessageList.kt").readText())

        assertTrue(
            list.contains("rememberUpdatedState(orderedRows.size)"),
            "the older-history threshold must compare against the row count, not the message count",
        )
        assertTrue(
            list.contains("FlashAlbumMath.rowIndexForAnyMessage("),
            "a restored anchor must resolve through the album rows",
        )
        assertTrue(
            list.contains("listOf(anchor.messageId) + anchor.fallbackMessageIds"),
            "the anchor's primary id and its fallbacks must all be tried",
        )
    }

    @Test
    fun `the album surface reuses the image grid and one merged reaction dock`() {
        val album = stripComments(uiChatFile("chat/FlashMessageAlbum.kt").readText())

        assertTrue(album.contains("FlashImageGrid("), "the mosaic must reuse FlashImageGrid")
        assertTrue(album.contains("FlashReactionsDock("), "the album must reuse FlashReactionsDock")
        // TGFIX-CHAT-02: which members a chip edits and which one the details open on are
        // behaviour-tested in FlashAlbumFixesTest; this pins that the surface uses them.
        assertTrue(
            album.contains("FlashAlbumReactionMath.toggleTargets(currentMessages, emoji)"),
            "F7: a reaction must be attributed to the members that actually carry the emoji",
        )
        assertTrue(
            album.contains("FlashAlbumReactionMath.detailsOwner(currentMessages, emoji)"),
            "F7: the details sheet must open on a member carrying that reaction",
        )
        assertTrue(
            album.contains("onImageClick(currentMessages, index)"),
            "a tile tap must open the photo that was tapped",
        )
        assertTrue(
            album.contains("onToggleSelectionForAlbum?.invoke(memberIds)"),
            "selection mode must toggle the whole album at once",
        )
        assertTrue(
            album.contains("onImageLongPress = imageLongPress"),
            "F7: a long press must name the tile that was pressed",
        )
        assertTrue(album.contains("albumRowContentDescription(row)"), "the surface must be announced as an album")
        assertFalse(album.contains("BoxWithConstraints"), "albums must not add a subcomposition to the hot list")
        assertFalse(album.contains("IntrinsicSize.Min"), "albums must not add a double-pass measurement")
    }

    @Test
    fun `the conversation screen wires album taps into the media viewer and message actions`() {
        val screen = stripComments(uiChatFile("chat/FlashConversationScreen.kt").readText())

        assertTrue(screen.contains("onAlbumImageClick = { members, index ->"), "album tile taps must be wired")
        assertTrue(screen.contains("onAlbumLongPress = { message ->"), "album long-press must open message actions")
        assertTrue(
            screen.contains("mediaViewerStartIndex = index"),
            "the viewer must open on the tapped tile's index",
        )
    }
}
