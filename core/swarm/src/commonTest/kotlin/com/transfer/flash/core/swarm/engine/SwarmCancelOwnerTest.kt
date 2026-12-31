package com.transfer.flash.core.swarm.engine

import com.transfer.flash.core.swarm.codec.ManifestCodec
import com.transfer.flash.core.swarm.codec.SwarmFrame
import com.transfer.flash.core.swarm.model.ContentRoot
import com.transfer.flash.core.swarm.model.SwarmContentRecord
import com.transfer.flash.core.swarm.model.SwarmLifecycleState
import com.transfer.flash.core.swarm.model.SwarmManifest
import com.transfer.flash.core.swarm.model.SwarmRejectReason
import com.transfer.flash.core.swarm.model.SwarmTombstone
import com.transfer.flash.core.swarm.model.SwarmTombstoneReason
import com.transfer.flash.core.transfer.chunked.Sha256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * SWM-R-004, INV-6: only the member who shared a file can cancel it for the group. A valid signature says who wrote a
 * cancel, not that the writer owns the file, so every cancel here is signed correctly by the member it names.
 */
class SwarmCancelOwnerTest {

    private val manifest: SwarmManifest = run {
        val pieceSize = 65536
        val unsigned = SwarmManifest(
            version = 1,
            pieceSize = pieceSize,
            totalSize = 2L * pieceSize,
            fileSha256 = Sha256.digest(byteArrayOf(1)),
            pieceHashes = List(2) { Sha256.digest(byteArrayOf(it.toByte())) },
            root = ContentRoot.fromBytes(ByteArray(32)),
        )
        unsigned.copy(root = ManifestCodec.computeRoot(ManifestCodec.encodeCanonical(unsigned)))
    }

    private fun engine(local: String = "me") =
        SwarmEngine(config = SwarmConfig(autoAcceptIncoming = true), localDeviceId = local, seed = 42L).also { e ->
            for (peer in listOf("owner", "other", "third") - local) e.handle(SwarmEvent.PeerUp(peer, setOf("sw1"), 1_000L))
        }

    private fun announced(isOrigin: Boolean = false) = SwarmEvent.Announced(
        groupId = "g1", messageId = "m1", originId = "owner", originKey = "key-owner", root = manifest.root,
        totalSize = manifest.totalSize, pieceSize = manifest.pieceSize, fileName = "f.bin", mime = "application/octet-stream",
        sentAtMs = 1_000L, expiresAtMs = 10_000_000L, isOrigin = isOrigin, manifest = manifest, nowMs = 1_000L,
    )

    private fun cancel(by: String, messageId: String = "m1") = SwarmFrame.Cancel(
        groupId = "g1", root = manifest.root, originId = by, messageId = messageId,
        reason = SwarmTombstoneReason.USER, cancelledAtMs = 1_050L, signature = ByteArray(64) { 1 },
    )

    private fun SwarmEngine.cancelArrives(from: String, by: String, messageId: String = "m1") =
        handle(SwarmEvent.CancelArrived(from, cancel(by, messageId), signatureValid = true, nowMs = 1_100L))

    private fun SwarmEngine.summaryArrives(from: String, tombstones: List<SwarmTombstone>) =
        handle(SwarmEvent.SummaryArrived(from, SwarmFrame.Summary("g1", tombstones, emptyList()), 1_100L))

    private fun SwarmEngine.stateOfFile() = snapshot().contents["g1" to manifest.root]?.state

    private fun List<SwarmCommand>.sent(): List<SwarmFrame> = filterIsInstance<SwarmCommand.Send>().map { it.frame }

    @Test
    fun `another member's signed cancel changes nothing and is neither stored nor passed on`() {
        val engine = engine()
        engine.handle(announced())

        val commands = engine.cancelArrives(from = "other", by = "other")

        assertEquals(SwarmLifecycleState.ACTIVE, engine.stateOfFile())
        assertTrue(commands.none { it is SwarmCommand.DeletePartial }, "the partial download is kept")
        assertTrue(commands.none { it is SwarmCommand.PersistTombstone }, "the cancel is not stored")
        assertTrue(commands.sent().none { it is SwarmFrame.Cancel }, "the cancel is not passed on")
        assertEquals(1, engine.strikeBook.getStrikes("other", manifest.root), "the member who tried it is struck")
    }

    @Test
    fun `a member who only passes on somebody else's false cancel is not struck`() {
        val engine = engine()
        engine.handle(announced())

        engine.cancelArrives(from = "third", by = "other")

        assertEquals(SwarmLifecycleState.ACTIVE, engine.stateOfFile())
        assertEquals(0, engine.strikeBook.getStrikes("third", manifest.root))
    }

    @Test
    fun `another member's cancel inside a summary changes nothing and is not repeated in ours`() {
        val engine = engine()
        engine.handle(announced())

        val commands = engine.summaryArrives("other", listOf(cancel("other").toTombstone()))
        val greeting = engine.handle(SwarmEvent.PeerUp("newcomer", setOf("sw1"), 1_200L))

        assertEquals(SwarmLifecycleState.ACTIVE, engine.stateOfFile())
        assertTrue(commands.none { it is SwarmCommand.PersistTombstone || it is SwarmCommand.DeletePartial })
        val summary = greeting.sent().filterIsInstance<SwarmFrame.Summary>().single()
        assertEquals(emptyList(), summary.tombstones)
    }

    @Test
    fun `a false cancel that arrives before the file does not stop the file or hide the owner's own cancel`() {
        val engine = engine()
        engine.cancelArrives(from = "other", by = "other")

        engine.handle(announced())
        assertEquals(SwarmLifecycleState.ACTIVE, engine.stateOfFile(), "the file starts normally")

        val commands = engine.cancelArrives(from = "owner", by = "owner")
        assertEquals(SwarmLifecycleState.CANCELLED, engine.stateOfFile(), "the owner's cancel still counts")
        assertEquals("owner", commands.filterIsInstance<SwarmCommand.PersistTombstone>().single().tombstone.originId)
    }

    @Test
    fun `the owner's cancel that arrives before the file stops it from ever starting`() {
        val engine = engine()
        engine.cancelArrives(from = "third", by = "owner")

        engine.handle(announced())

        assertNull(engine.stateOfFile())
    }

    @Test
    fun `another member's cancel for the same bytes does not stop the owner from serving them`() {
        val engine = engine(local = "owner")
        engine.handle(announced(isOrigin = true))
        engine.cancelArrives(from = "other", by = "other", messageId = "a-message-nobody-knows")

        val commands = engine.handle(
            SwarmEvent.RequestArrived("third", SwarmFrame.Request("g1", manifest.root, listOf(0)), allowed = true, nowMs = 1_200L),
        )

        assertTrue(
            commands.sent().none { it is SwarmFrame.Reject && it.reason == SwarmRejectReason.CANCELLED },
            "the file is not cancelled, so the request must not be answered that way",
        )
        assertEquals(1, commands.count { it is SwarmCommand.ReadPiece })
    }

    @Test
    fun `after a restart a stored cancel counts only when the owner wrote it`() {
        for ((author, expected) in listOf("other" to SwarmLifecycleState.ACTIVE, "owner" to SwarmLifecycleState.CANCELLED)) {
            val before = engine()
            val record: SwarmContentRecord =
                before.handle(announced()).filterIsInstance<SwarmCommand.PersistRecord>().last().record

            val after = engine()
            after.handle(SwarmEvent.TombstonesRestored(listOf(cancel(author).toTombstone()), 2_000L))
            after.handle(SwarmEvent.Restored(record, 2_000L))

            assertEquals(expected, after.stateOfFile(), "a cancel written by $author")
            // What this device tells a member who connects next: a cancel that does not count must not travel on.
            val told = after.handle(SwarmEvent.PeerUp("late", setOf("sw1"), 2_100L)).sent().filterIsInstance<SwarmFrame.Summary>()
            assertTrue(told.isNotEmpty(), "a member who connects gets a summary")
            val writers = told.flatMap { it.tombstones }.map { it.originId }.distinct()
            assertEquals(listOf(author).filter { it == "owner" }, writers, "cancels passed on after a restart")
        }
    }

    @Test
    fun `the owner's cancel is passed on once however often it arrives`() {
        val engine = engine()
        engine.handle(announced())

        val first = engine.cancelArrives(from = "owner", by = "owner")
        val again = engine.cancelArrives(from = "other", by = "owner")

        val passedTo = first.filterIsInstance<SwarmCommand.Send>().filter { it.frame is SwarmFrame.Cancel }.map { it.peerId }
        assertEquals(setOf("other", "third"), passedTo.toSet())
        assertTrue(again.sent().none { it is SwarmFrame.Cancel }, "a cancel already known must not travel again")
        assertNotNull(again.sent().filterIsInstance<SwarmFrame.CancelAck>().singleOrNull(), "it is still acknowledged")
    }
}
