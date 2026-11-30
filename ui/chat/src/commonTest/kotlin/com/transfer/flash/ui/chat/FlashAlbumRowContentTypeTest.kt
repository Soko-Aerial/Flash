package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMessageUi
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Task 7d (part two): the lazy-list content type each row is recycled under.
 *
 * The type has to change shape when a row becomes an album (one message, one image, one height) or
 * when a day separator is rendered above it, or the list reuses a slot across two different layouts.
 */
class FlashAlbumRowContentTypeTest {

    private fun photo(
        id: String,
        sentAtMs: Long,
        isMine: Boolean = false,
        daySeparator: String? = null,
    ): FlashMessageUi = FlashMessageUi(
        id = id,
        senderName = if (isMine) "You" else "Alice",
        senderInitials = if (isMine) "YO" else "AL",
        timeLabel = "12:00",
        text = "",
        isMine = isMine,
        images = listOf(FlashImageAttachmentUi(id = "img-$id", uri = "file:///$id.jpg")),
        daySeparator = daySeparator,
        sentAtMs = sentAtMs,
    )

    private fun text(id: String, isMine: Boolean, daySeparator: String? = null): FlashMessageUi = FlashMessageUi(
        id = id,
        senderName = if (isMine) "You" else "Alice",
        senderInitials = if (isMine) "YO" else "AL",
        timeLabel = "12:00",
        text = "hello",
        isMine = isMine,
        daySeparator = daySeparator,
        sentAtMs = 1_000L,
    )

    @Test
    fun `an album row gets its own outgoing and incoming types`() {
        val outgoing = FlashAlbumMath.buildRows(
            listOf(photo("m1", 1_000L, isMine = true), photo("m2", 2_000L, isMine = true)),
        ).single()
        val incoming = FlashAlbumMath.buildRows(
            listOf(photo("m1", 1_000L), photo("m2", 2_000L)),
        ).single()

        assertEquals("album_out", flashRowContentType(outgoing))
        assertEquals("album_in", flashRowContentType(incoming))
    }

    @Test
    fun `a day separator appends the separator type`() {
        val single = FlashAlbumMath.buildRows(
            listOf(photo("m1", 1_000L, daySeparator = "Today")),
        ).single()
        assertEquals("Today", single.daySeparator)
        assertEquals("image_in_sep", flashRowContentType(single))

        // A day-separated photo always starts its own row (see FlashAlbumMathTest), so "album plus
        // separator" is not reachable through buildRows today. The mapping still has to be correct
        // because FlashMessageRow is a public type and the list recycles slots by this string.
        val albumWithSeparator = FlashMessageRow(
            key = "m2",
            messages = listOf(photo("m2", 2_000L), photo("m3", 3_000L)),
            daySeparator = "Today",
        )
        assertEquals("album_in_sep", flashRowContentType(albumWithSeparator))
    }

    @Test
    fun `single-message rows keep the existing content types`() {
        val textRow = FlashAlbumMath.buildRows(listOf(text("m1", isMine = false))).single()
        val outgoingTextRow = FlashAlbumMath.buildRows(listOf(text("m2", isMine = true))).single()
        val photoRow = FlashAlbumMath.buildRows(listOf(photo("m3", 2_000L))).single()
        val separatedPhotoRow = FlashAlbumMath.buildRows(
            listOf(photo("m4", 3_000L, daySeparator = "Yesterday")),
        ).single()

        assertEquals("text_in", flashRowContentType(textRow))
        assertEquals("text_out", flashRowContentType(outgoingTextRow))
        assertEquals("image_in", flashRowContentType(photoRow))
        assertEquals("image_in_sep", flashRowContentType(separatedPhotoRow))
        // A single-message row must delegate to the historical mapping exactly.
        assertEquals(flashMessageContentType(textRow.representative), flashRowContentType(textRow))
        assertEquals(flashMessageContentType(separatedPhotoRow.representative), flashRowContentType(separatedPhotoRow))
    }
}
