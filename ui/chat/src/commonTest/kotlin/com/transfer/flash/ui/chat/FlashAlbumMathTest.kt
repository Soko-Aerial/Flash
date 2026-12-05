package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashCallEventKind
import com.transfer.flash.core.messaging.model.FlashCallEventUi
import com.transfer.flash.core.messaging.model.FlashFileAttachmentUi
import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.model.FlashQuotedReplyUi
import com.transfer.flash.core.messaging.model.FlashVoiceAttachmentUi
import com.transfer.flash.core.messaging.radio.RadioDeliveryNote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Task 7d (part two): the album folding rules, tested as pure data.
 *
 * The list itself is only wiring; every decision that can be wrong (which messages merge, where a
 * row starts, how an anchor resolves) lives in [FlashAlbumMath] so it can be pinned here.
 */
class FlashAlbumMathTest {

    private fun photo(
        id: String,
        sentAtMs: Long,
        isMine: Boolean = false,
        senderName: String = if (isMine) "You" else "Alice",
        daySeparator: String? = null,
        text: String = "",
        imageCount: Int = 1,
        withFile: Boolean = false,
        withVoice: Boolean = false,
        withReply: Boolean = false,
        withCall: Boolean = false,
        withRadioNote: Boolean = false,
        deliveryStatus: FlashMessageStatus? = null,
        senderId: String = "",
    ): FlashMessageUi = FlashMessageUi(
        id = id,
        senderName = senderName,
        senderInitials = if (isMine) "YO" else "AL",
        timeLabel = "12:0${(sentAtMs / 1_000L) % 10}",
        text = text,
        isMine = isMine,
        images = (0 until imageCount).map { index ->
            FlashImageAttachmentUi(id = "img-$id-$index", uri = "file:///$id-$index.jpg")
        },
        fileAttachments = if (withFile) {
            listOf(FlashFileAttachmentUi(id = "file-$id", name = "doc.pdf", sizeBytes = 12L))
        } else {
            emptyList()
        },
        voiceAttachments = if (withVoice) {
            listOf(FlashVoiceAttachmentUi(id = "voice-$id"))
        } else {
            emptyList()
        },
        replyTo = if (withReply) {
            FlashQuotedReplyUi(messageId = "parent", senderName = "Bob", textSnippet = "hi", isMine = false)
        } else {
            null
        },
        daySeparator = daySeparator,
        callEvent = if (withCall) FlashCallEventUi(kind = FlashCallEventKind.Outgoing, video = false) else null,
        radioNote = if (withRadioNote) RadioDeliveryNote(RadioDeliveryNote.STATE_DELIVERED) else null,
        sentAtMs = sentAtMs,
        deliveryStatus = deliveryStatus,
        senderId = senderId,
    )

    @Test
    fun `a standalone row reuses its attachments and keeps the day label`() {
        val message = photo("a", 1_000L, imageCount = 2, daySeparator = "Today")
        val row = FlashAlbumMath.buildRows(listOf(message)).single()
        assertSame(message.images, row.images)
        assertSame(message, row.representative)
        assertEquals("Today", row.daySeparator)
    }

    @Test
    fun `two consecutive same-sender photos inside the window fold into one album row`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(photo("m1", 1_000L), photo("m2", 5_000L)),
        )

        assertEquals(1, rows.size)
        assertTrue(rows[0].isAlbum)
        assertEquals(listOf("m1", "m2"), rows[0].messages.map { it.id })
        assertEquals(2, rows[0].images.size)
        assertEquals("12:01", rows[0].messages.first().timeLabel)
    }

    @Test
    fun `another sender breaks the album`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("m1", 1_000L, senderName = "Alice"),
                photo("m2", 2_000L, senderName = "Bob"),
                photo("m3", 3_000L, senderName = "Alice"),
            ),
        )

        // Alice, Bob, Alice: m3 cannot join Alice's row across Bob's photo.
        assertEquals(3, rows.size)
        assertFalse(rows.any { it.isAlbum })
    }

    @Test
    fun `outgoing and incoming photos never merge`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("m1", 1_000L, isMine = false),
                photo("m2", 2_000L, isMine = true),
                photo("m3", 3_000L, isMine = false),
            ),
        )

        assertEquals(3, rows.size)
        assertFalse(rows.any { it.isAlbum })
        assertTrue(rows[1].isMine)
    }

    @Test
    fun `a day separator on the later photo starts a new row`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("m1", 1_000L, daySeparator = "Yesterday"),
                photo("m2", 2_000L, daySeparator = "Today"),
            ),
        )

        assertEquals(2, rows.size)
        assertEquals("Yesterday", rows[0].daySeparator)
        assertEquals("Today", rows[1].daySeparator)
        assertFalse(rows.any { it.isAlbum })
    }

    @Test
    fun `a captioned photo keeps its own row`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("m1", 1_000L),
                photo("m2", 2_000L, text = "Sunset"),
                photo("m3", 3_000L),
            ),
        )

        assertEquals(3, rows.size)
        assertEquals("Sunset", rows[1].representative.text)
        assertFalse(rows.any { it.isAlbum })
    }

    @Test
    fun `unknown send time falls back to single rows`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("m1", 0L),
                photo("m2", 0L),
                photo("m3", 1_000L),
            ),
        )

        assertEquals(3, rows.size)
        assertFalse(rows.any { it.isAlbum })
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("m4", 0L)))
    }

    @Test
    fun `at most four photos fold, a fifth starts a second album`() {
        val photos = (1..8).map { index -> photo("m$index", index * 1_000L) }
        val rows = FlashAlbumMath.buildRows(photos)

        assertEquals(2, rows.size)
        assertEquals(4, rows[0].messages.size)
        assertEquals(4, rows[1].messages.size)
        assertEquals("m1", rows[0].key)
        assertEquals("m5", rows[1].key)

        val five = FlashAlbumMath.buildRows((1..5).map { index -> photo("m$index", index * 1_000L) })
        assertEquals(2, five.size)
        assertEquals(4, five[0].messages.size)
        assertEquals(1, five[1].messages.size)
    }

    @Test
    fun `a photo sent outside the window starts its own row`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("m1", 1_000L),
                photo("m2", 1_000L + FLASH_ALBUM_WINDOW_MS),
                photo("m3", 2_000L + FLASH_ALBUM_WINDOW_MS * 2),
            ),
        )

        assertEquals(2, rows.size)
        assertEquals(2, rows[0].messages.size)
        assertEquals(1, rows[1].messages.size)
    }

    @Test
    fun `a five-image single message stays one row for the grid overflow`() {
        val rows = FlashAlbumMath.buildRows(listOf(photo("m1", 1_000L, imageCount = 5)))

        assertEquals(1, rows.size)
        assertFalse(rows[0].isAlbum)
        assertEquals(5, rows[0].images.size)
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("m2", 2_000L, imageCount = 5)))
    }

    @Test
    fun `row key is the first member id and stays unique`() {
        val rows = FlashAlbumMath.buildRows((1..6).map { index -> photo("m$index", index * 1_000L) })

        assertEquals(listOf("m1", "m5"), rows.map { it.key })
        assertEquals(rows.map { it.key }.toSet().size, rows.size)
        assertEquals(rows[0].messages.first().id, rows[0].key)
        assertEquals(rows[1].messages.first().id, rows[1].key)
        // Anchors are captured from lazy-item keys, so a key must always name a real message.
        assertTrue(rows.all { row -> row.messages.any { it.id == row.key } })
    }

    @Test
    fun `rowIndexForAnyMessage resolves a member id and then the fallbacks`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("m1", 1_000L),
                photo("m2", 2_000L),
                photo("m3", 200_000L),
            ),
        )

        assertEquals(0, FlashAlbumMath.rowIndexForMessage(rows, "m1"))
        assertEquals(0, FlashAlbumMath.rowIndexForAnyMessage(rows, listOf("m2")))
        assertEquals(1, FlashAlbumMath.rowIndexForAnyMessage(rows, listOf("gone", "m3")))
        assertEquals(-1, FlashAlbumMath.rowIndexForAnyMessage(rows, listOf("gone", "also-gone")))
        assertEquals(0, FlashAlbumMath.rowIndexForAnyMessage(rows, listOf("gone", "m1", "m3")))
    }

    @Test
    fun `the representative is the newest member`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(photo("m1", 1_000L), photo("m2", 2_000L), photo("m3", 3_000L)),
        )

        assertEquals(1, rows.size)
        assertEquals("m3", rows[0].representative.id)
        assertEquals(FlashAlbumMath.buildRows(listOf(photo("m3", 3_000L)))[0].representative.timeLabel, rows[0].representative.timeLabel)
        assertEquals(rows[0].representative.groupPosition, rows[0].groupPosition)
        assertEquals(rows[0].representative.isMine, rows[0].isMine)
    }

    @Test
    fun `eligibility rejects calls, voice, files, replies and radio notes`() {
        assertTrue(FlashAlbumMath.isAlbumEligible(photo("ok", 1_000L)))
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("call", 1_000L, withCall = true)))
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("voice", 1_000L, withVoice = true)))
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("file", 1_000L, withFile = true)))
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("reply", 1_000L, withReply = true)))
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("radio", 1_000L, withRadioNote = true)))
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("text", 1_000L, text = "hello")))
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("none", 1_000L, imageCount = 0)))
        assertFalse(
            FlashAlbumMath.isAlbumEligible(
                photo("no-uri", 1_000L).copy(
                    images = listOf(FlashImageAttachmentUi(id = "x", uri = " ")),
                ),
            ),
        )
    }

    @Test
    fun `the first photo of a day starts an album and carries the separator`() {
        // F7: a day separator used to disqualify the photo that STARTS a day, so no album ever
        // carried one and the day label could only appear above a single photo.
        assertTrue(FlashAlbumMath.isAlbumEligible(photo("day", 1_000L, daySeparator = "Today")))

        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("m1", 1_000L, daySeparator = "Today"),
                photo("m2", 2_000L),
                photo("m3", 3_000L, daySeparator = "Tomorrow"),
            ),
        )

        assertEquals(2, rows.size)
        assertTrue(rows[0].isAlbum)
        assertEquals("Today", rows[0].daySeparator)
        assertEquals(2, rows[0].messages.size)
        assertFalse(rows[1].isAlbum)
        assertEquals("Tomorrow", rows[1].daySeparator)
    }

    @Test
    fun `two senders with the same display name but different ids never fold`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("m1", 1_000L, senderName = "Alex", senderId = "device-a"),
                photo("m2", 2_000L, senderName = "Alex", senderId = "device-b"),
            ),
        )

        assertEquals(2, rows.size)
        assertFalse(rows.any { it.isAlbum })

        // Without ids the display name is still the only signal, and it keeps folding as before.
        val anonymous = FlashAlbumMath.buildRows(
            listOf(
                photo("m3", 1_000L, senderName = "Alex"),
                photo("m4", 2_000L, senderName = "Alex"),
            ),
        )
        assertTrue(anonymous.single().isAlbum)
    }

    @Test
    fun `a failed outgoing photo keeps its own retryable row while a pending one folds`() {
        assertFalse(FlashAlbumMath.isAlbumEligible(photo("failed", 1_000L, isMine = true, deliveryStatus = FlashMessageStatus.Failed)))
        // TGFIX-CHAT-07: a pending photo has no retry action to hide, so a send batch folds at once;
        // FlashAlbumFixesTest pins that the album then shows the pending clock.
        assertTrue(FlashAlbumMath.isAlbumEligible(photo("pending", 1_000L, isMine = true, deliveryStatus = FlashMessageStatus.Pending)))
        assertTrue(FlashAlbumMath.isAlbumEligible(photo("sent", 1_000L, isMine = true, deliveryStatus = FlashMessageStatus.Sent)))
    }

    @Test
    fun `an album shows the sender header of its first member, not its newest`() {
        val first = photo("a", 1_000L).copy(senderName = "Alice", showSenderHeader = true)
        val second = photo("b", 2_000L).copy(senderName = "Alice", showSenderHeader = false)
        val row = FlashAlbumMath.buildRows(listOf(first, second)).single()

        assertTrue(row.showsSenderHeader, "the run's first message decides attribution")
        assertEquals("b", row.representative.id)
        assertFalse(row.representative.showSenderHeader)
    }

    @Test
    fun `a jump to a member resolves to the row that holds it`() {
        val rows = FlashAlbumMath.buildRows(
            (1..6).map { index -> photo("p$index", index * 1_000L) },
        )
        // Six photos fold into two rows of four and two; after reversal the newest row is index 0.
        assertEquals(2, rows.size)
        assertEquals(1, FlashAlbumMath.rowIndexForMessage(rows.asReversed(), "p4"))
        assertEquals(0, FlashAlbumMath.rowIndexForMessage(rows.asReversed(), "p6"))
        assertEquals(-1, FlashAlbumMath.rowIndexForMessage(rows, "absent"))
    }

    @Test
    fun `an empty page has no rows`() {
        assertEquals(0, FlashAlbumMath.buildRows(emptyList()).size)
        assertEquals(-1, FlashAlbumMath.rowIndexForAnyMessage(emptyList(), listOf("m1")))
    }
}
