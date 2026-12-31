package com.transfer.flash.core.swarm.engine

import com.transfer.flash.core.swarm.codec.ManifestCodec
import com.transfer.flash.core.swarm.codec.SwarmFrame
import com.transfer.flash.core.swarm.model.ContentRoot
import com.transfer.flash.core.swarm.model.SwarmLifecycleState
import com.transfer.flash.core.swarm.model.SwarmManifest
import com.transfer.flash.core.swarm.model.SwarmTombstoneReason
import com.transfer.flash.core.transfer.chunked.Sha256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * SWM-R-016, ADR-072 point 5: the same bytes shared a second time in a group. A cancel ends one share of a file, not the
 * file for ever, and a second share of a file that is here or on its way must not start over or stay without a row.
 */
class SwarmShareAgainTest {

    private val manifest: SwarmManifest = run {
        val unsigned = SwarmManifest(
            version = 1, pieceSize = 65_536, totalSize = 2L * 65_536, fileSha256 = Sha256.digest(byteArrayOf(1)),
            pieceHashes = List(2) { Sha256.digest(byteArrayOf(it.toByte())) }, root = ContentRoot.fromBytes(ByteArray(32)),
        )
        unsigned.copy(root = ManifestCodec.computeRoot(ManifestCodec.encodeCanonical(unsigned)))
    }

    private fun engine() = SwarmEngine(SwarmConfig(autoAcceptIncoming = true), localDeviceId = "me", seed = 7L).also { e ->
        for (peer in listOf("owner", "other")) e.handle(SwarmEvent.PeerUp(peer, setOf("sw1"), 1_000L))
    }

    private fun SwarmEngine.share(messageId: String, by: String = "owner", atMs: Long = 1_000L) = handle(
        SwarmEvent.Announced(
            groupId = "g1", messageId = messageId, originId = by, originKey = "key-$by", root = manifest.root,
            totalSize = manifest.totalSize, pieceSize = manifest.pieceSize, fileName = "f.bin", mime = "application/octet-stream",
            sentAtMs = atMs, expiresAtMs = 10_000_000L, isOrigin = by == "me", manifest = manifest, nowMs = atMs,
        )
    )

    private fun SwarmEngine.ownerCancels(messageId: String, atMs: Long = 1_100L) = handle(
        SwarmEvent.CancelArrived(
            "owner",
            SwarmFrame.Cancel("g1", manifest.root, "owner", messageId, SwarmTombstoneReason.USER, atMs, ByteArray(64) { 1 }),
            signatureValid = true, nowMs = atMs,
        )
    )

    private fun SwarmEngine.receive(piece: Int, atMs: Long) {
        handle(SwarmEvent.PieceArrived("owner", "g1", manifest.root, piece, ByteArray(65_536), verified = true, nowMs = atMs))
        handle(SwarmEvent.PieceStored("g1", manifest.root, piece, atMs))
    }

    private fun SwarmEngine.content() = snapshot().contents.getValue("g1" to manifest.root)

    private fun List<SwarmCommand>.rowStates() = filterIsInstance<SwarmCommand.PublishRow>().map { it.state }

    private fun List<SwarmCommand>.records() = filterIsInstance<SwarmCommand.PersistRecord>().map { it.record }

    @Test
    fun `a file its owner cancelled can be shared again and an old copy of the cancel does not stop it`() {
        val engine = engine()
        engine.share("m1")
        engine.receive(piece = 0, atMs = 1_050L)
        engine.ownerCancels("m1")
        assertEquals(SwarmLifecycleState.CANCELLED, engine.content().state)

        val again = engine.share("m2", atMs = 2_000L)

        assertEquals(SwarmLifecycleState.ACTIVE, engine.content().state)
        assertEquals(SwarmLifecycleState.ACTIVE, again.rowStates().last())
        val record = again.records().last()
        assertEquals("m2" to "m2", record.messageId to record.localTransferId, "the new message owns the transfer")
        assertEquals(0L, record.bytesDone, "the partial file was deleted with the cancel, so nothing of it counts")

        engine.ownerCancels("m1", atMs = 2_100L)
        assertEquals(SwarmLifecycleState.ACTIVE, engine.content().state, "that cancel is about the first message")
        engine.ownerCancels("m2", atMs = 2_200L)
        assertEquals(SwarmLifecycleState.CANCELLED, engine.content().state)
    }

    @Test
    fun `a file one person cancelled can be shared by somebody else`() {
        val engine = engine()
        engine.share("m1")
        engine.ownerCancels("m1")

        engine.share("m2", by = "other", atMs = 2_000L)

        assertEquals(SwarmLifecycleState.ACTIVE, engine.content().state)
    }

    @Test
    fun `a file this person stopped or that ran out of time starts anew when it is shared again`() {
        val stopped = engine()
        stopped.share("m1")
        stopped.handle(SwarmEvent.LocalCancel("g1", manifest.root, asOrigin = false, reason = SwarmTombstoneReason.USER, nowMs = 1_200L))
        assertEquals(SwarmLifecycleState.CANCELLED, stopped.content().state)
        stopped.share("m2", atMs = 2_000L)
        assertEquals(SwarmLifecycleState.ACTIVE, stopped.content().state)

        val expired = engine()
        expired.share("m1")
        expired.handle(SwarmEvent.Tick(10_000_001L))
        assertEquals(SwarmLifecycleState.FAILED, expired.content().state)
        expired.handle(
            SwarmEvent.Announced(
                "g1", "m2", "owner", "key-owner", manifest.root, manifest.totalSize, manifest.pieceSize, "f.bin",
                "application/octet-stream", 10_000_002L, 20_000_000L, false, manifest = manifest, nowMs = 10_000_002L,
            )
        )
        assertEquals(SwarmLifecycleState.ACTIVE, expired.content().state)
    }

    @Test
    fun `a second share of a file on its way keeps what arrived and shows the same progress`() {
        val engine = engine()
        engine.share("m1")
        engine.receive(piece = 0, atMs = 1_050L)

        val again = engine.share("m2", atMs = 1_100L)

        assertEquals(1, engine.content().piecesDone, "nothing is fetched twice")
        assertEquals(listOf<SwarmCommand>(SwarmCommand.ShowAlsoAs("g1", manifest.root, "m2")), again.filterIsInstance<SwarmCommand.ShowAlsoAs>())
        assertEquals(listOf(SwarmLifecycleState.ACTIVE), again.rowStates())
        assertTrue(again.records().isEmpty(), "the first message still owns the transfer")
    }

    @Test
    fun `a second share of a file that arrived shows as finished at once`() {
        val engine = engine()
        engine.share("m1")
        for (piece in 0..1) engine.receive(piece, atMs = 1_050L)
        engine.handle(SwarmEvent.FinalizeResult("g1", manifest.root, ok = true, finalPath = "/f.bin", nowMs = 1_060L))
        assertEquals(SwarmLifecycleState.COMPLETE, engine.content().state)

        val again = engine.share("m2", atMs = 1_100L)

        assertEquals(listOf(SwarmLifecycleState.COMPLETE), again.rowStates())
        assertEquals("m2", again.filterIsInstance<SwarmCommand.ShowAlsoAs>().single().transferId)
    }

    @Test
    fun `the same message arriving twice does nothing`() {
        val engine = engine()
        engine.share("m1")
        assertEquals(emptyList(), engine.share("m1", atMs = 1_100L))
        engine.ownerCancels("m1")
        assertTrue(engine.share("m1", atMs = 1_200L).none { it is SwarmCommand.PublishRow }, "a cancelled message stays cancelled")
        assertEquals(SwarmLifecycleState.CANCELLED, engine.content().state)
    }
}
