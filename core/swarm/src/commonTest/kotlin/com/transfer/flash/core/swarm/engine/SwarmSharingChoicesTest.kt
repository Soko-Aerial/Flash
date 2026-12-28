package com.transfer.flash.core.swarm.engine

import com.transfer.flash.core.swarm.codec.ManifestCodec
import com.transfer.flash.core.swarm.codec.SwarmFrame
import com.transfer.flash.core.swarm.model.Bitfield
import com.transfer.flash.core.swarm.model.ContentRoot
import com.transfer.flash.core.swarm.model.SwarmContentRecord
import com.transfer.flash.core.swarm.model.SwarmLifecycleState
import com.transfer.flash.core.swarm.model.SwarmManifest
import com.transfer.flash.core.swarm.model.SwarmRejectReason
import com.transfer.flash.core.swarm.model.SwarmRole
import com.transfer.flash.core.transfer.chunked.Sha256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ERROR-1167: "Help share group files" and "Keep finished files available" were stored and shown, and changed nothing. */
class SwarmSharingChoicesTest {

    private val pieceSize = 65_536

    private val manifest: SwarmManifest = run {
        val unsigned = SwarmManifest(
            version = 1,
            pieceSize = pieceSize,
            totalSize = 4L * pieceSize,
            fileSha256 = Sha256.digest(ByteArray(8) { 1 }),
            pieceHashes = List(4) { Sha256.digest(byteArrayOf(it.toByte())) },
            root = ContentRoot.fromBytes(ByteArray(32)),
        )
        unsigned.copy(root = ManifestCodec.computeRoot(ManifestCodec.encodeCanonical(unsigned)))
    }

    /** A device that holds [held] of the four pieces, as the sender or as a member who received them. */
    private fun device(role: SwarmRole, held: Set<Int>): SwarmEngine {
        val bits = Bitfield(4).also { b -> held.forEach { b.set(it, true) } }
        val record = SwarmContentRecord(
            root = manifest.root,
            groupId = "g1",
            messageId = "m1",
            role = role,
            originId = if (role == SwarmRole.ORIGIN) "me" else "origin",
            originKey = "key",
            fileName = "f.bin",
            mime = "application/octet-stream",
            totalSize = manifest.totalSize,
            pieceSize = pieceSize,
            manifestBytes = ManifestCodec.encodeCanonical(manifest),
            bits = bits.toByteArray(),
            bytesDone = 0L,
            state = if (role == SwarmRole.RECEIVER && held.size == 4) SwarmLifecycleState.COMPLETE else SwarmLifecycleState.ACTIVE,
            waitReason = null,
            failReason = null,
            localTransferId = "m1",
            sourceUri = "file://src",
            sourcePersistent = true,
            partialKey = "key",
            finalPath = "/tmp/f.bin",
            identitySize = manifest.totalSize,
            identityModifiedMs = 1L,
            deliveredTo = emptySet(),
            createdAtMs = 1_000L,
            lastProgressAtMs = 1_000L,
            expiresAtMs = 10_000_000L,
        )
        return SwarmEngine(SwarmConfig(), "me", seed = 1L).also { it.handle(SwarmEvent.Restored(record, 1_000L)) }
    }

    private fun SwarmEngine.ask(nowMs: Long, peer: String = "peerA"): List<SwarmCommand> =
        handle(SwarmEvent.RequestArrived(peer, SwarmFrame.Request("g1", manifest.root, listOf(0)), allowed = true, nowMs = nowMs))

    private fun List<SwarmCommand>.serves(): Boolean = any { it is SwarmCommand.ReadPiece }

    private fun List<SwarmCommand>.rejectReason(): SwarmRejectReason? =
        filterIsInstance<SwarmCommand.Send>().map { it.frame }.filterIsInstance<SwarmFrame.Reject>().firstOrNull()?.reason

    private fun SwarmEngine.advertisesServing(nowMs: Long): Boolean =
        handle(SwarmEvent.PeerUp("peerB", setOf("sw1"), nowMs))
            .filterIsInstance<SwarmCommand.Send>().map { it.frame }.filterIsInstance<SwarmFrame.Summary>()
            .single().entries.single().servingEnabled

    @Test
    fun `without help sharing a member keeps received pieces to itself and says so`() {
        val member = device(SwarmRole.RECEIVER, held = setOf(0, 1))
        member.handle(SwarmEvent.SharingChanged(helpOthers = false, keepFinished = true, nowMs = 1_100L))

        val answer = member.ask(1_200L)
        assertFalse(answer.serves())
        assertEquals(SwarmRejectReason.BUSY, answer.rejectReason(), "an older app understands BUSY and asks someone else")
        assertFalse(member.advertisesServing(1_300L), "others must not pick this device as a source")

        member.handle(SwarmEvent.SharingChanged(helpOthers = true, keepFinished = true, nowMs = 1_400L))
        assertTrue(member.ask(1_500L).serves(), "turning it on again applies at once")
    }

    @Test
    fun `without keeping finished files only a complete file stops being passed on`() {
        val finished = device(SwarmRole.RECEIVER, held = setOf(0, 1, 2, 3))
        assertTrue(finished.ask(1_050L).serves(), "both choices are on by default")
        finished.handle(SwarmEvent.SharingChanged(helpOthers = true, keepFinished = false, nowMs = 1_100L))
        assertFalse(finished.ask(1_200L, peer = "peerC").serves())

        val halfWay = device(SwarmRole.RECEIVER, held = setOf(0, 1))
        halfWay.handle(SwarmEvent.SharingChanged(helpOthers = true, keepFinished = false, nowMs = 1_100L))
        assertTrue(halfWay.ask(1_200L).serves(), "a file still arriving is shared as before")
    }

    @Test
    fun `a file this device sent itself is always served`() {
        val sender = device(SwarmRole.ORIGIN, held = setOf(0, 1, 2, 3))
        sender.handle(SwarmEvent.SharingChanged(helpOthers = false, keepFinished = false, nowMs = 1_100L))
        assertTrue(sender.ask(1_200L).serves(), "or nobody in the group could receive it")
        assertTrue(sender.advertisesServing(1_300L))
    }
}
