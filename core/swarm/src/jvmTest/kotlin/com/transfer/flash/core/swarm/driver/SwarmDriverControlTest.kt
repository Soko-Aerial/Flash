package com.transfer.flash.core.swarm.driver

import com.transfer.flash.core.swarm.api.FlashSwarmConfig
import com.transfer.flash.core.swarm.codec.DecodeResult
import com.transfer.flash.core.swarm.codec.ManifestCodec
import com.transfer.flash.core.swarm.codec.SourceReason
import com.transfer.flash.core.swarm.codec.SourceState
import com.transfer.flash.core.swarm.codec.SwarmFrame
import com.transfer.flash.core.swarm.codec.SwarmFrameCodec
import com.transfer.flash.core.swarm.codec.SwarmStatement
import com.transfer.flash.core.swarm.engine.SwarmEvent
import com.transfer.flash.core.swarm.model.ContentRoot
import com.transfer.flash.core.swarm.model.PartialHandle
import com.transfer.flash.core.swarm.model.PieceStorage
import com.transfer.flash.core.swarm.model.SourceHandle
import com.transfer.flash.core.swarm.model.StorageFinalizeResult
import com.transfer.flash.core.swarm.model.SwarmContentRecord
import com.transfer.flash.core.swarm.model.SwarmLifecycleState
import com.transfer.flash.core.swarm.model.SwarmManifest
import com.transfer.flash.core.swarm.model.SwarmRole
import com.transfer.flash.core.swarm.model.SwarmStateStore
import com.transfer.flash.core.swarm.model.SwarmTombstone
import com.transfer.flash.core.swarm.model.SwarmTombstoneReason
import com.transfer.flash.core.transfer.model.FlashTransfer
import com.transfer.flash.core.transfer.model.FlashTransferState
import com.transfer.flash.core.transfer.model.FlashTransferWaitReason
import com.transfer.flash.core.transfer.chunked.Sha256
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The driver between the wire and the engine: which signed statements it believes, and what a person's or the system's
 * action does to the row they see. "Ada" shared the file; "other" is a member who did not.
 */
class SwarmDriverControlTest {

    private class Store(private val records: List<SwarmContentRecord> = emptyList()) : SwarmStateStore {
        val tombstones = MutableStateFlow<List<SwarmTombstone>>(emptyList())
        override suspend fun loadAll(): List<SwarmContentRecord> = records
        override suspend fun upsert(record: SwarmContentRecord) {}
        override suspend fun setBits(root: ContentRoot, groupId: String, bits: ByteArray, bytesDone: Long) {}
        override suspend fun putTombstone(tombstone: SwarmTombstone) { tombstones.update { it + tombstone } }
        override suspend fun tombstones(): List<SwarmTombstone> = emptyList()
        override suspend fun delete(root: ContentRoot, groupId: String) {}
        override suspend fun purgeExpired(nowMs: Long) {}
    }

    private class Storage : PieceStorage {
        val deleted = MutableStateFlow(0)
        override suspend fun openPartial(key: String, size: Long): PartialHandle? = null
        override suspend fun openSource(uri: String): SourceHandle? = null
        override suspend fun freeBytesFor(key: String): Long = 10_000_000_000L
        override suspend fun deletePartial(key: String) { deleted.update { it + 1 } }
        override suspend fun finalize(key: String, fileName: String, mime: String, expectedSha256: ByteArray): StorageFinalizeResult =
            StorageFinalizeResult(false)
        override suspend fun purgeOrphanedPartials(activeKeys: Set<String>) {}
    }

    /** A signature is the hash of the writer's key and the statement, so one changed field makes it wrong. */
    private object Group : SwarmGroupContext {
        fun sign(member: String, statement: ByteArray): ByteArray = Sha256.digest("key-$member".encodeToByteArray() + statement)
        override suspend fun isPeerAllowed(groupId: String, peerId: String): Boolean = true
        override suspend fun isLocalActiveMember(groupId: String): Boolean = true
        override suspend fun signStatement(groupId: String, statement: ByteArray): ByteArray = sign("me", statement)
        override fun verifyStatement(authorKey: String, statement: ByteArray, signature: ByteArray): Boolean =
            signature.contentEquals(Sha256.digest(authorKey.encodeToByteArray() + statement))
        override suspend fun authorKey(groupId: String, authorId: String): String? =
            "key-$authorId".takeIf { authorId in setOf("owner", "other", "me") }
        override suspend fun memberName(groupId: String, memberId: String): String = if (memberId == "owner") "Ada" else memberId
        override val membershipChanges: Flow<String> get() = emptyFlow()
    }

    private class Transport : SwarmTransport {
        val sent = CopyOnWriteArrayList<SwarmFrame>()
        override val connectedPeers: StateFlow<Map<String, Set<String>>> =
            MutableStateFlow(mapOf("owner" to setOf("sw1"), "other" to setOf("sw1")))
        override suspend fun send(peerId: String, frame: ByteArray): Boolean {
            (SwarmFrameCodec.decode(frame) as? DecodeResult.Decoded)?.let { sent += it.frame }
            return true
        }
        override fun requestSession(peerId: String) {}
    }

    private val manifest: SwarmManifest = run {
        val unsigned = SwarmManifest(
            version = 1, pieceSize = 65_536, totalSize = 2L * 65_536, fileSha256 = ByteArray(32) { 9 },
            pieceHashes = List(2) { ByteArray(32) { 3 } }, root = ContentRoot.fromBytes(ByteArray(32)),
        )
        unsigned.copy(root = ManifestCodec.computeRoot(ManifestCodec.encodeCanonical(unsigned)))
    }

    private inner class Device(val driver: SwarmDriver, val store: Store, val storage: Storage, val transport: Transport) {
        private val barriers = AtomicInteger()

        suspend fun row(id: String = "m1", until: (FlashTransfer) -> Boolean): FlashTransfer = withTimeout(10_000) {
            driver.rows.first { rows -> rows.any { it.id.value == id && until(it) } }.first { it.id.value == id }
        }

        /** The owner shares the file in message [id]. */
        suspend fun share(id: String) {
            val now = System.currentTimeMillis()
            driver.announceContent(
                SwarmEvent.Announced(
                    groupId = "g1", messageId = id, originId = "owner", originKey = "key-owner", root = manifest.root,
                    totalSize = manifest.totalSize, pieceSize = manifest.pieceSize, fileName = "f.bin",
                    mime = "application/octet-stream", sentAtMs = now, expiresAtMs = now + 3_600_000L, isOrigin = false,
                    manifest = manifest, nowMs = now,
                )
            )
        }

        suspend fun arrives(from: String, frame: SwarmFrame) = driver.onInboundFrame(from, SwarmFrameCodec.encode(frame))

        /** Returns once everything that arrived before it has been handled: events are handled in order. */
        suspend fun settled(): FlashTransfer {
            val id = "barrier-${barriers.incrementAndGet()}"
            arrives("owner", cancel("owner", messageId = id, root = ContentRoot("ab".repeat(32))))
            withTimeout(10_000) { store.tombstones.first { all -> all.any { it.messageId == id } } }
            return row { true }
        }

        fun storedForFile() = store.tombstones.value.filter { it.messageId == "m1" }
    }

    private fun withDevice(autoAccept: Boolean = true, test: suspend Device.() -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = Store()
            val storage = Storage()
            val transport = Transport()
            val driver = SwarmDriver(
                config = FlashSwarmConfig(autoAccept = autoAccept), localDeviceId = "me", transport = transport,
                groupContext = Group, storage = storage, stateStore = store, scope = scope,
            )
            val device = Device(driver, store, storage, transport)
            device.share("m1")
            device.test()
        } finally {
            scope.cancel()
        }
    }

    private fun cancel(
        by: String,
        signedBy: String = by,
        messageId: String = "m1",
        root: ContentRoot = manifest.root,
    ): SwarmFrame.Cancel {
        val statement = SwarmStatement.cancel("g1", root, by, messageId, "USER", 5_000L)
        return SwarmFrame.Cancel("g1", root, by, messageId, SwarmTombstoneReason.USER, 5_000L, Group.sign(signedBy, statement))
    }

    private fun lost(signedBy: String): SwarmFrame.SourceStatus {
        val statement = SwarmStatement.source("g1", manifest.root, "owner", "m1", "LOST", "DELETED", 6_000L)
        return SwarmFrame.SourceStatus(
            "g1", manifest.root, "owner", "m1", SourceState.LOST, SourceReason.DELETED, 6_000L, Group.sign(signedBy, statement),
        )
    }

    /**
     * ERROR-1190: the restore starts in the constructor on another thread. Unconfined runs it right there, which is the
     * earliest a busy device can run it.
     */
    @Test
    fun `an unfinished file is listed even when the restore overtakes the rest of the start`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val now = System.currentTimeMillis()
            val unfinished = SwarmContentRecord(
                root = manifest.root, groupId = "g1", messageId = "m1", role = SwarmRole.RECEIVER, originId = "owner",
                originKey = "key-owner", fileName = "f.bin", mime = "application/octet-stream", totalSize = manifest.totalSize,
                pieceSize = manifest.pieceSize, manifestBytes = null, bits = byteArrayOf(1), bytesDone = 65_536L,
                state = SwarmLifecycleState.ACTIVE, waitReason = null, failReason = null, localTransferId = "m1",
                sourceUri = null, sourcePersistent = false, partialKey = "part", finalPath = null, identitySize = 0L,
                identityModifiedMs = 0L, deliveredTo = emptySet(), createdAtMs = now, lastProgressAtMs = now,
                expiresAtMs = now + 3_600_000L,
            )
            val driver = SwarmDriver(
                config = FlashSwarmConfig(), localDeviceId = "me", transport = Transport(), groupContext = Group,
                storage = Storage(), stateStore = Store(listOf(unfinished)), scope = scope,
                workerDispatcher = Dispatchers.Unconfined,
            )
            assertEquals(listOf("m1" to 65_536L), driver.rows.value.map { it.id.value to it.bytesDone })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `only an unchanged cancel by the person who shared the file cancels it`() = withDevice {
        val genuine = cancel("owner")
        val notGenuine = listOf(
            "signed by another member" to cancel("owner", signedBy = "other"),
            "with another time" to genuine.copy(cancelledAtMs = 5_001L),
            "with another reason" to genuine.copy(reason = SwarmTombstoneReason.DELETED),
            "moved from another message" to cancel("owner", messageId = "m0").copy(messageId = "m1"),
            "moved from another file" to cancel("owner", root = ContentRoot("cd".repeat(32))).copy(root = manifest.root),
            "by someone outside the group" to cancel("stranger"),
            "by a member who did not share it" to cancel("other"),
        )
        for ((what, frame) in notGenuine) {
            arrives("other", frame)
            assertEquals(FlashTransferState.Transferring, settled().state, "a cancel $what")
        }
        assertEquals(emptyList(), storedForFile(), "no false cancel is stored")

        arrives("owner", genuine)

        val row = row { it.state == FlashTransferState.Cancelled }
        assertTrue("Ada" in row.errorMessage.orEmpty(), "the row says who cancelled: ${row.errorMessage}")
        settled()
        assertEquals(listOf("owner"), storedForFile().map { it.originId })
    }

    @Test
    fun `a false cancel in a summary does not hide the real one that comes later`() = withDevice {
        fun summary(frame: SwarmFrame.Cancel) = SwarmFrame.Summary("g1", listOf(frame.toTombstone()), emptyList())

        arrives("other", summary(cancel("other")))
        assertEquals(FlashTransferState.Transferring, settled().state)

        arrives("other", summary(cancel("owner")))
        row { it.state == FlashTransferState.Cancelled }
        settled()
        assertEquals(listOf("owner"), storedForFile().map { it.originId })
    }

    @Test
    fun `only the owner can say that the source file is gone`() = withDevice {
        arrives("other", lost(signedBy = "other"))
        assertNull(settled().waitReason, "a false statement changes nothing")

        arrives("owner", lost(signedBy = "owner"))
        assertEquals(FlashTransferState.Queued, row { it.waitReason == FlashTransferWaitReason.WaitingForHolders }.state)
    }

    @Test
    fun `damaged and unknown frames are dropped and the next good one is still handled`() = withDevice {
        val good = SwarmFrameCodec.encode(SwarmFrame.HaveAll("g1", manifest.root))
        driver.onInboundFrame("other", ByteArray(40) { 7 })
        driver.onInboundFrame("other", good.copyOf(good.size - 1))
        driver.onInboundFrame("other", good.copyOf().also { it[4] = 2 })
        assertEquals(FlashTransferState.Transferring, settled().state)
    }

    @Test
    fun `an offered file waits for the person and starts when they accept`() = withDevice(autoAccept = false) {
        assertEquals(FlashTransferState.Offered, settled().state)
        driver.accept("m1")
        row { it.state == FlashTransferState.Transferring }
    }

    @Test
    fun `a declined file is cancelled here only`() = withDevice(autoAccept = false) {
        driver.decline("m1")
        val row = row { it.state == FlashTransferState.Cancelled }
        assertNull(row.errorMessage, "nobody else cancelled it")
        settled()
        assertEquals(emptyList(), storedForFile())
        assertTrue(transport.sent.none { it is SwarmFrame.Cancel && it.messageId == "m1" }, "the group is not told to cancel")
    }

    @Test
    fun `a person can pause, continue and stop their own download without cancelling it for the group`() = withDevice {
        driver.pause("m1")
        row { it.state == FlashTransferState.Paused }

        driver.resume("m1")
        row { it.state == FlashTransferState.Transferring }

        driver.cancelLocal("m1")
        row { it.state == FlashTransferState.Cancelled }
        withTimeout(10_000) { storage.deleted.first { it == 1 } }
        settled()
        assertEquals(emptyList(), storedForFile())
        assertTrue(transport.sent.none { it is SwarmFrame.Cancel && it.messageId == "m1" }, "the group is not told to cancel")
    }

    @Test
    fun `when the system stops the work the file waits and continues later instead of being cancelled`() = withDevice {
        driver.pauseForSystem("m1", "service time limit")
        assertEquals(FlashTransferState.Queued, row { it.waitReason == FlashTransferWaitReason.WaitingForSystem }.state)

        driver.reevaluate()
        assertEquals(FlashTransferState.Transferring, row { it.waitReason == null }.state)
        settled()
        assertEquals(emptyList(), storedForFile())
    }

    @Test
    fun `a file shared twice has a row for each message and both follow the one download`() = withDevice {
        row { it.state == FlashTransferState.Transferring }
        share("m2")
        row("m2") { it.state == FlashTransferState.Transferring }

        driver.pause("m2")

        row("m2") { it.state == FlashTransferState.Paused }
        row("m1") { it.state == FlashTransferState.Paused }
    }

    @Test
    fun `a cancelled file that is shared again moves on in its new row and the old row stays cancelled`() = withDevice {
        arrives("owner", cancel("owner"))
        row { it.state == FlashTransferState.Cancelled }

        share("m2")

        row("m2") { it.state == FlashTransferState.Transferring }
        assertEquals(FlashTransferState.Cancelled, settled().state)
    }
}
