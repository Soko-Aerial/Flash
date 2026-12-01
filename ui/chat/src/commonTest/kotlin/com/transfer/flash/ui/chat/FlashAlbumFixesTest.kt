package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashReaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * TGFIX-CHAT: behavioural tests for the album fixes — merged reactions (ERROR-1089), stable row keys
 * across head deletion and older-page prepends (ERROR-1091), "newly arrived" entrance, pending
 * photos folding with the least-advanced status, and the decoded-tile cross-fade gate.
 */
class FlashAlbumFixesTest {

    private fun photo(
        id: String,
        sentAtMs: Long,
        reactions: List<FlashReaction> = emptyList(),
        deliveryStatus: FlashMessageStatus? = null,
    ): FlashMessageUi = FlashMessageUi(
        id = id,
        senderName = "Alice",
        senderInitials = "AL",
        timeLabel = "12:00",
        text = "",
        isMine = false,
        images = listOf(FlashImageAttachmentUi(id = "img-$id", uri = "file:///$id.jpg")),
        reactions = reactions,
        sentAtMs = sentAtMs,
        deliveryStatus = deliveryStatus,
    )

    // --- ERROR-1089: merged reactions --------------------------------------------------------------

    @Test
    fun `the same reactor on two photos counts once`() {
        val a = photo("a", 1_000L, listOf(FlashReaction("👍", 1, isSelfReacted = true, reactorIds = listOf("me"))))
        val b = photo("b", 2_000L, listOf(FlashReaction("👍", 2, isSelfReacted = true, reactorIds = listOf("me", "bob"))))
        val merged = FlashAlbumReactionMath.merge(listOf(a, b)).single()
        assertEquals(2, merged.count, "two people, not three reactions")
        assertEquals(listOf("me", "bob"), merged.reactorIds)
        assertTrue(merged.isSelfReacted)
    }

    @Test
    fun `without reactor ids only the own repeated reaction is de-duplicated`() {
        val a = photo("a", 1_000L, listOf(FlashReaction("❤", 2, isSelfReacted = true)))
        val b = photo("b", 2_000L, listOf(FlashReaction("❤", 1, isSelfReacted = true)))
        assertEquals(2, FlashAlbumReactionMath.merge(listOf(a, b)).single().count)
        val c = photo("c", 3_000L, listOf(FlashReaction("❤", 3)))
        assertEquals(3, FlashAlbumReactionMath.merge(listOf(c)).single().count)
    }

    @Test
    fun `tapping your merged reaction removes it from every photo carrying it`() {
        val mine = FlashReaction("👍", 1, isSelfReacted = true, reactorIds = listOf("me"))
        val theirs = FlashReaction("👍", 1, isSelfReacted = false, reactorIds = listOf("bob"))
        val members = listOf(photo("a", 1_000L, listOf(mine)), photo("b", 2_000L, listOf(theirs)), photo("c", 3_000L, listOf(mine)))
        assertEquals(listOf("a", "c"), FlashAlbumReactionMath.toggleTargets(members, "👍"))
    }

    @Test
    fun `adding a reaction the user does not have targets only the newest photo`() {
        val theirs = FlashReaction("👍", 1, reactorIds = listOf("bob"))
        val members = listOf(photo("a", 1_000L, listOf(theirs)), photo("b", 2_000L))
        assertEquals(listOf("b"), FlashAlbumReactionMath.toggleTargets(members, "👍"))
        assertEquals(listOf("b"), FlashAlbumReactionMath.toggleTargets(members, "🔥"))
    }

    @Test
    fun `details open on the member with the most reactors for that emoji`() {
        val members = listOf(
            photo("a", 1_000L, listOf(FlashReaction("👍", 1))),
            photo("b", 2_000L, listOf(FlashReaction("👍", 3))),
            photo("c", 3_000L),
        )
        assertEquals("b", FlashAlbumReactionMath.detailsOwner(members, "👍")?.id)
        assertEquals("c", FlashAlbumReactionMath.detailsOwner(members, null)?.id)
        assertEquals("c", FlashAlbumReactionMath.detailsOwner(members, "🔥")?.id)
    }

    // --- ERROR-1091: stable keys -------------------------------------------------------------------

    @Test
    fun `deleting the head photo keeps the album key`() {
        val keyer = FlashAlbumRowKeyer()
        val first = keyer.assign(FlashAlbumMath.buildRows(listOf(photo("a", 1_000L), photo("b", 2_000L), photo("c", 3_000L))))
        assertEquals("a", first.single().key)
        val afterDelete = keyer.assign(FlashAlbumMath.buildRows(listOf(photo("b", 2_000L), photo("c", 3_000L))))
        assertEquals("a", afterDelete.single().key, "the lazy item must survive the head deletion")
        // An anchor saved on the old key still resolves.
        assertEquals(0, FlashAlbumMath.rowIndexForMessage(afterDelete, "a"))
    }

    @Test
    fun `an older page prepending onto the album keeps its key`() {
        val keyer = FlashAlbumRowKeyer()
        keyer.assign(FlashAlbumMath.buildRows(listOf(photo("b", 2_000L), photo("c", 3_000L))))
        val after = keyer.assign(FlashAlbumMath.buildRows(listOf(photo("a", 1_000L), photo("b", 2_000L), photo("c", 3_000L))))
        assertEquals("b", after.single().key)
        assertEquals(listOf("a", "b", "c"), after.single().messages.map { it.id })
    }

    @Test
    fun `an album split by a deletion keeps keys unique`() {
        val keyer = FlashAlbumRowKeyer()
        keyer.assign(FlashAlbumMath.buildRows(listOf(photo("a", 1_000L), photo("b", 50_000L), photo("c", 100_000L))))
        // b deleted: a and c are now 99 s apart, so they no longer fold.
        val split = keyer.assign(FlashAlbumMath.buildRows(listOf(photo("a", 1_000L), photo("c", 100_000L))))
        assertEquals(2, split.size)
        assertEquals(split.size, split.map { it.key }.toSet().size)
        assertEquals("a", split[0].key)
        assertEquals("c", split[1].key)
    }

    @Test
    fun `an unchanged list returns the same rows`() {
        val keyer = FlashAlbumRowKeyer()
        val messages = listOf(photo("a", 1_000L), photo("b", 2_000L))
        keyer.assign(FlashAlbumMath.buildRows(messages))
        val rows = FlashAlbumMath.buildRows(messages)
        assertSame(rows, keyer.assign(rows))
    }

    @Test
    fun `entrance means newly arrived, not new key`() {
        val known = setOf("a", "b")
        val grown = FlashAlbumMath.buildRows(listOf(photo("a", 1_000L), photo("b", 2_000L), photo("c", 3_000L))).single()
        assertFalse(FlashAlbumMath.isNewArrival(grown, known), "a photo folding into a visible album")
        val fresh = FlashAlbumMath.buildRows(listOf(photo("x", 1_000L), photo("y", 2_000L))).single()
        assertTrue(FlashAlbumMath.isNewArrival(fresh, known))
        val rekeyed = fresh.copy(key = "a")
        assertFalse(FlashAlbumMath.isNewArrival(rekeyed, known), "a retained key was already on screen")
    }

    // --- TGFIX-CHAT-07: pending photos ------------------------------------------------------------

    @Test
    fun `pending photos of one batch fold and show the least-advanced status`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(
                photo("a", 1_000L, deliveryStatus = FlashMessageStatus.Read),
                photo("b", 2_000L, deliveryStatus = FlashMessageStatus.Pending),
                photo("c", 3_000L, deliveryStatus = FlashMessageStatus.Delivered),
            ),
        )
        assertTrue(rows.single().isAlbum)
        assertEquals(FlashMessageStatus.Pending, FlashAlbumMath.albumDeliveryStatus(rows.single()))
    }

    @Test
    fun `a failed photo still splits the album so its retry stays reachable`() {
        val rows = FlashAlbumMath.buildRows(
            listOf(photo("a", 1_000L), photo("b", 2_000L, deliveryStatus = FlashMessageStatus.Failed)),
        )
        assertEquals(2, rows.size)
    }

    // --- polish gates ------------------------------------------------------------------------------

    @Test
    fun `a decoded tile cross-fades only when it was visibly waiting`() {
        assertFalse(FlashImageRevealMath.shouldCrossFade(10L, reduceMotion = false, ultraLowUi = false), "cache hit snaps")
        assertTrue(FlashImageRevealMath.shouldCrossFade(400L, reduceMotion = false, ultraLowUi = false))
        assertFalse(FlashImageRevealMath.shouldCrossFade(400L, reduceMotion = true, ultraLowUi = false))
        assertFalse(FlashImageRevealMath.shouldCrossFade(400L, reduceMotion = false, ultraLowUi = true))
    }
}
