package com.transfer.flash.core.engine.hubfiles

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.files.DiskHubFileStorage
import com.transfer.flash.core.enterprise.files.FakeHubFileServer
import com.transfer.flash.core.enterprise.files.FakeHubFilesApi
import com.transfer.flash.core.enterprise.files.HubDownloadOutcome
import com.transfer.flash.core.enterprise.files.HubDownloadRequest
import com.transfer.flash.core.enterprise.files.HubFileError
import com.transfer.flash.core.enterprise.files.HubFileResult
import com.transfer.flash.core.enterprise.files.HubFileSource
import com.transfer.flash.core.enterprise.files.HubFileTicket
import com.transfer.flash.core.enterprise.files.HubFileTransfers
import com.transfer.flash.core.enterprise.files.HubFilesApi
import com.transfer.flash.core.enterprise.files.HubTransferPolicy
import com.transfer.flash.core.enterprise.files.HubUploadOutcome
import com.transfer.flash.core.enterprise.files.HubUploadRequest
import com.transfer.flash.core.security.enterprise.HubFileSealing
import com.transfer.flash.core.transfer.chunked.ChunkFrame
import com.transfer.flash.core.transfer.chunked.ChunkSink
import com.transfer.flash.core.transfer.chunked.ReceiveEvent
import com.transfer.flash.core.transfer.chunked.ReceivePipeline
import com.transfer.flash.core.transfer.chunked.Sha256
import com.transfer.flash.core.transfer.chunked.WholeFileDigestProvider
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Path.Companion.toPath

@OptIn(FlashInternalApi::class)
class TransferContinuityTest {

    private lateinit var tempDir: File
    private lateinit var server: FakeHubFileServer
    private val hubUrl = "https://hub.example"
    private val fastPolicy = HubTransferPolicy(maxConsecutiveFailures = 1, baseBackoffMs = 0L, maxBackoffMs = 0L)

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("flash-hr8-continuity").toFile()
        server = FakeHubFileServer(maxFileBytes = 32L * 1024 * 1024)
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private class ByteArraySource(private val bytes: ByteArray) : HubFileSource {
        override val size: Long = bytes.size.toLong()
        override fun read(offset: Long, length: Int): ByteArray =
            bytes.copyOfRange(offset.toInt(), offset.toInt() + length)
    }

    private class MemoryChunkSink(totalBytes: Long, private val chunkSize: Int) : ChunkSink {
        val backing = ByteArray(totalBytes.toInt())
        override fun write(index: Int, data: ByteArray) {
            val start = index * chunkSize
            System.arraycopy(data, 0, backing, start, data.size)
        }
    }

    private fun testPayload(size: Int): ByteArray = ByteArray(size).also { Random(424242).nextBytes(it) }

    private suspend fun uploadToHub(bytes: ByteArray, fileId: String = HubFileSealing.newFileId()): HubFileTicket {
        val storage = DiskHubFileStorage(File(tempDir, "ann-up-$fileId").path)
        val uploader = HubFileTransfers(FakeHubFilesApi(server, "dev-a", hubUrl), storage, fastPolicy, Dispatchers.Default)
        val outcome = uploader.upload(
            HubUploadRequest(
                hubUrl = hubUrl,
                fileId = fileId,
                source = ByteArraySource(bytes),
                toDeviceId = "dev-b",
                maxFileBytes = server.maxFileBytes,
            ),
        )
        return assertIs<HubUploadOutcome.Done>(outcome).ticket
    }

    @Test
    fun `HR8 byte alignment converts 1MiB Hub chunks to 64KiB LAN chunks without partial overlap`() {
        val totalBytes = 2_500_000L
        val hubChunkSize = 1_048_560 // Hub plaintext chunk size (1 MiB ciphertext - 16-byte tag)
        val lanChunkSize = 65_536

        // Only Hub chunk 0 is complete -> [0, 1_048_560). That spans 15 full 64 KiB chunks (0..14 = 983,040 bytes),
        // leaving LAN chunk 15 [983,040, 1_048_576) short by 16 bytes -> MUST NOT be marked covered!
        val spans = TransferByteAlignment.chunkRanges(setOf(0), hubChunkSize, totalBytes)
        val lanChunks = TransferByteAlignment.intersectChunksCoveredBySpans(spans, lanChunkSize, totalBytes)
        assertEquals((0..14).toSet(), lanChunks)
        assertFalse(15 in lanChunks, "partial LAN chunk overlapping by 16 bytes must be excluded")

        // Inverse: 32 contiguous 64 KiB LAN chunks = 2,097,152 bytes covers Hub chunks 0 and 1 (2 * 1,048,560 = 2,097,120).
        val lanSpans = TransferByteAlignment.chunkRanges((0..31).toSet(), lanChunkSize, totalBytes)
        val hubChunks = TransferByteAlignment.intersectChunksCoveredBySpans(lanSpans, hubChunkSize, totalBytes)
        assertEquals(setOf(0, 1), hubChunks)

        // 31 LAN chunks = 2,031,616 bytes -> covers Hub chunk 0 only, NOT Hub chunk 1 (needs 2,097,120).
        val partialLanSpans = TransferByteAlignment.chunkRanges((0..30).toSet(), lanChunkSize, totalBytes)
        val hubChunksPartial = TransferByteAlignment.intersectChunksCoveredBySpans(partialLanSpans, hubChunkSize, totalBytes)
        assertEquals(setOf(0), hubChunksPartial)
    }

    @Test
    fun `HR8 end-to-end Hub interrupted download resumes over LAN ReceivePipeline with single completion`() =
        interruptedHubDownloadResumesOverLan(arrived = setOf(0), covered = (0..14).toSet())

    @Test
    fun `HR8 a later Hub chunk that arrived before the interruption is not sent again over LAN`() =
        interruptedHubDownloadResumesOverLan(arrived = setOf(0, 2), covered = (0..14).toSet() + (32..36))

    /** Chunks are fetched side by side, so the failing one waits until those in [arrived] are stored; the others never come. */
    private fun interruptedHubDownloadResumesOverLan(arrived: Set<Int>, covered: Set<Int>): Unit = runBlocking<Unit> {
        val payload = testPayload(2_400_000) // > 2 Hub chunks (chunk 0 = 1,048,560, chunk 1 = 1,048,560, chunk 2 = 302,880)
        val sha256 = Sha256.digestHex(payload)
        val ticket = uploadToHub(payload)
        val identity = LogicalTransferIdentity(
            logicalTransferId = ticket.fileId,
            senderDeviceId = "dev-a",
            recipientDeviceId = "dev-b",
            fileName = "archive.tar",
            plainBytes = payload.size.toLong(),
            fileSha256Hex = sha256,
        )

        val coordinator = TransferRouteCoordinator()
        val hubClaim = assertNotNull(coordinator.tryAcquireRoute(identity, RouteOwner.HUB))

        // Simulate a Hub download interrupted once the chunks in [arrived] were stored.
        val baseApi = FakeHubFilesApi(server, "dev-b", hubUrl)
        val stored = arrived.associateWith { CompletableDeferred<Unit>() }
        val offlineAfterArrived = object : HubFilesApi by baseApi {
            override suspend fun readChunk(hubUrl: String, fileId: String, index: Int, expectedBytes: Int): HubFileResult<ByteArray> {
                if (index !in arrived) {
                    stored.values.awaitAll()
                    return HubFileResult.Err(HubFileError.Offline)
                }
                return baseApi.readChunk(hubUrl, fileId, index, expectedBytes)
            }
        }
        val hubStorage = DiskHubFileStorage(File(tempDir, "bob-hub-down").path)
        val hubTransfers = HubFileTransfers(offlineAfterArrived, hubStorage, fastPolicy, Dispatchers.Default)
        val interrupted = hubTransfers.download(
            HubDownloadRequest(hubUrl = hubUrl, ticket = ticket, senderDeviceId = "dev-a", plainSha256 = sha256),
            onChunkVerified = { index -> stored[index]?.complete(Unit) },
        )
        assertIs<HubDownloadOutcome.Interrupted>(interrupted)

        // Export the verified Hub chunks and hand over ownership to the LAN route.
        val lanClaim = assertNotNull(coordinator.handoverRoute(ticket.fileId, hubClaim.epoch, RouteOwner.HUB, RouteOwner.LAN))
        val lanChunkSize = 65_536
        val lanSink = MemoryChunkSink(payload.size.toLong(), lanChunkSize)
        val plan = coordinator.adoptHubToLan(
            transfers = hubTransfers,
            fileId = ticket.fileId,
            candidateIdentity = identity,
            lanChunkSize = lanChunkSize,
            writeLanChunk = { _, offset, bytes ->
                System.arraycopy(bytes, 0, lanSink.backing, offset.toInt(), bytes.size)
                true
            },
            verifyChunkPlaintext = { idx, bytes ->
                val expectedSlice = payload.copyOfRange(idx * lanChunkSize, idx * lanChunkSize + bytes.size)
                bytes.contentEquals(expectedSlice)
            },
        )
        assertTrue(plan.compatible)
        assertEquals(covered, plan.coveredTargetChunks)

        val receivePipeline = ReceivePipeline(
            sink = lanSink,
            recheckWholeFileDigest = true,
            wholeFileDigest = WholeFileDigestProvider { Sha256.digestHex(lanSink.backing) },
            resumeIndexesProvider = { plan.coveredTargetChunks.toList() },
        )

        val totalLanChunks = TransferByteAlignment.chunkCount(payload.size.toLong(), lanChunkSize)
        val fileStartBytes = ChunkFrame.serialize(
            ChunkFrame.FileStart(
                transferId = ticket.fileId,
                fileId = ticket.fileId,
                fileName = "archive.tar",
                totalBytes = payload.size.toLong(),
                totalChunks = totalLanChunks,
                chunkSize = lanChunkSize,
                fileSha256Hex = sha256,
            ),
        )
        receivePipeline.onFrame(fileStartBytes)

        // Send only LAN chunks NOT already covered by the Hub chunks!
        var completedCount = 0
        for (idx in 0 until totalLanChunks) {
            if (idx in plan.coveredTargetChunks) continue
            val start = idx * lanChunkSize
            val end = kotlin.math.min(payload.size, start + lanChunkSize)
            val slice = payload.copyOfRange(start, end)
            val frame = ChunkFrame.serialize(
                ChunkFrame.Chunk(
                    transferId = ticket.fileId,
                    fileId = ticket.fileId,
                    index = idx,
                    data = slice,
                    chunkSha256 = Sha256.digest(slice),
                ),
            )
            val events = receivePipeline.onFrame(frame)
            events.filterIsInstance<ReceiveEvent.Completed>().forEach { ev ->
                assertTrue(ev.frame.verified, "whole-file digest after cross-route resume must verify")
                completedCount++
            }
        }
        assertEquals(1, completedCount)
        assertEquals(sha256, Sha256.digestHex(lanSink.backing))

        assertTrue(
            coordinator.completeTransfer(
                logicalTransferId = ticket.fileId,
                expectedEpoch = lanClaim.epoch,
                route = RouteOwner.LAN,
                publishedPath = "/received/archive.tar",
                actualSha256Hex = sha256,
            ),
        )
        // Stale Hub route trying to complete after LAN already won MUST be rejected!
        assertFalse(
            coordinator.completeTransfer(
                logicalTransferId = ticket.fileId,
                expectedEpoch = hubClaim.epoch,
                route = RouteOwner.HUB,
                publishedPath = "/received/archive (2).tar",
                actualSha256Hex = sha256,
            ),
        )
    }

    @Test
    fun `HR8 end-to-end LAN partial receive resumes over Hub skipping verified chunks`(): Unit = runBlocking<Unit> {
        val payload = testPayload(2_400_000)
        val sha256 = Sha256.digestHex(payload)
        val ticket = uploadToHub(payload)
        val identity = LogicalTransferIdentity(
            logicalTransferId = ticket.fileId,
            senderDeviceId = "dev-a",
            recipientDeviceId = "dev-b",
            fileName = "video.mp4",
            plainBytes = payload.size.toLong(),
            fileSha256Hex = sha256,
        )

        val coordinator = TransferRouteCoordinator()
        val lanClaim = assertNotNull(coordinator.tryAcquireRoute(identity, RouteOwner.LAN))
        val lanChunkSize = 65_536
        val totalLanChunks = TransferByteAlignment.chunkCount(payload.size.toLong(), lanChunkSize)
        val lanSink = MemoryChunkSink(payload.size.toLong(), lanChunkSize)
        val receivePipeline = ReceivePipeline(sink = lanSink)
        receivePipeline.onFrame(
            ChunkFrame.serialize(
                ChunkFrame.FileStart(
                    transferId = ticket.fileId,
                    fileId = ticket.fileId,
                    fileName = "video.mp4",
                    totalBytes = payload.size.toLong(),
                    totalChunks = totalLanChunks,
                    chunkSize = lanChunkSize,
                    fileSha256Hex = sha256,
                ),
            ),
        )
        // Receive LAN chunks 0..19 (20 * 65536 = 1,310,720 bytes -> fully covers Hub chunk 0 = 1,048,560 bytes).
        val receivedLan = (0..19).toSet()
        for (idx in receivedLan) {
            val start = idx * lanChunkSize
            val end = kotlin.math.min(payload.size, start + lanChunkSize)
            val slice = payload.copyOfRange(start, end)
            receivePipeline.onFrame(
                ChunkFrame.serialize(
                    ChunkFrame.Chunk(ticket.fileId, ticket.fileId, idx, slice, Sha256.digest(slice)),
                ),
            )
        }
        assertTrue(coordinator.recordVerifiedChunks(ticket.fileId, lanClaim.epoch, receivedLan, lanChunkSize))

        // Hand over to Hub and seed Hub storage with verified bytes from LAN sink.
        val hubClaim = assertNotNull(coordinator.handoverRoute(ticket.fileId, lanClaim.epoch, RouteOwner.LAN, RouteOwner.HUB))
        val fetchedIndexes = mutableListOf<Int>()
        val baseApi = FakeHubFilesApi(server, "dev-b", hubUrl)
        val countingApi = object : HubFilesApi by baseApi {
            override suspend fun readChunk(hubUrl: String, fileId: String, index: Int, expectedBytes: Int): HubFileResult<ByteArray> {
                fetchedIndexes.add(index)
                return baseApi.readChunk(hubUrl, fileId, index, expectedBytes)
            }
        }
        val hubStorage = DiskHubFileStorage(File(tempDir, "bob-lan-to-hub").path)
        val hubTransfers = HubFileTransfers(countingApi, hubStorage, fastPolicy, Dispatchers.Default)
        val downloadRequest = HubDownloadRequest(
            hubUrl = hubUrl,
            ticket = ticket,
            senderDeviceId = "dev-a",
            plainSha256 = sha256,
        )

        val adoptPlan = coordinator.adoptLanToHub(
            transfers = hubTransfers,
            candidateIdentity = identity,
            request = downloadRequest,
            readLanSpan = { offset, len ->
                lanSink.backing.copyOfRange(offset.toInt(), offset.toInt() + len)
            },
        )
        assertTrue(adoptPlan.compatible)
        assertEquals(setOf(0), adoptPlan.coveredTargetChunks)

        val outcome = hubTransfers.download(downloadRequest)
        val done = assertIs<HubDownloadOutcome.Done>(outcome)
        assertEquals(sha256, done.plainSha256)
        assertFalse(0 in fetchedIndexes, "Hub download must skip chunk 0 already verified from LAN")
        assertTrue(1 in fetchedIndexes && 2 in fetchedIndexes)
        assertTrue(coordinator.completeTransfer(ticket.fileId, hubClaim.epoch, RouteOwner.HUB, done.path, done.plainSha256))
    }

    @Test
    fun `HR8 refuses changed source digest, wrong peer, tampered partial bytes, route race, and cancel`(): Unit = runBlocking<Unit> {
        val payload = testPayload(1_200_000)
        val sha256 = Sha256.digestHex(payload)
        val ticket = uploadToHub(payload)
        val identity = LogicalTransferIdentity(
            logicalTransferId = ticket.fileId,
            senderDeviceId = "dev-a",
            recipientDeviceId = "dev-b",
            fileName = "doc.bin",
            plainBytes = payload.size.toLong(),
            fileSha256Hex = sha256,
        )

        val coordinator = TransferRouteCoordinator()
        val claim = assertNotNull(coordinator.tryAcquireRoute(identity, RouteOwner.LAN))
        assertTrue(coordinator.recordVerifiedChunks(ticket.fileId, claim.epoch, setOf(0, 1), 65_536))

        // Concurrent route acquisition by HUB while LAN holds ownership MUST fail.
        assertNull(coordinator.tryAcquireRoute(identity, RouteOwner.HUB))

        // Wrong source digest -> incompatible.
        val badDigest = "0".repeat(64)
        val changedSourcePlan = coordinator.planResume(identity.copy(fileSha256Hex = badDigest), 65_536)
        assertFalse(changedSourcePlan.compatible)
        assertEquals("source_identity_mismatch", changedSourcePlan.reason)

        // Wrong recipient -> incompatible.
        val wrongPeerPlan = coordinator.planResume(identity.copy(recipientDeviceId = "dev-evil"), 65_536)
        assertFalse(wrongPeerPlan.compatible)

        // Reset clean checkpoint for Hub->LAN tamper rejection check.
        val coord2 = TransferRouteCoordinator()
        val hubStorage = DiskHubFileStorage(File(tempDir, "bob-tamper").path)
        val hubTransfers = HubFileTransfers(FakeHubFilesApi(server, "dev-b", hubUrl), hubStorage, fastPolicy, Dispatchers.Default)
        val req = HubDownloadRequest(hubUrl = hubUrl, ticket = ticket, senderDeviceId = "dev-a", plainSha256 = sha256)
        assertEquals(
            1,
            hubTransfers.seedDownloadFromVerifiedBytes(
                request = req,
                verifiedChunkIndexes = setOf(0),
                readChunkPlaintext = { _, offset, len ->
                    val copy = payload.copyOfRange(offset.toInt(), offset.toInt() + len)
                    copy[0] = (copy[0].toInt() xor 0xFF).toByte() // tamper byte 0!
                    copy
                },
            ),
        )
        coord2.tryAcquireRoute(identity, RouteOwner.HUB)
        val tamperPlan = coord2.adoptHubToLan(
            transfers = hubTransfers,
            fileId = ticket.fileId,
            candidateIdentity = identity,
            lanChunkSize = 65_536,
            writeLanChunk = { _, _, _ -> true },
            verifyChunkPlaintext = { idx, bytes ->
                bytes.contentEquals(payload.copyOfRange(idx * 65_536, idx * 65_536 + bytes.size))
            },
        )
        assertFalse(tamperPlan.compatible)
        assertEquals("tampered_partial_bytes", tamperPlan.reason)

        // Cancellation blocks subsequent acquire, resume, and completion.
        assertTrue(coordinator.cancelTransfer(ticket.fileId))
        assertNull(coordinator.tryAcquireRoute(identity, RouteOwner.HUB))
        assertEquals("cancelled", coordinator.planResume(identity, 65_536).reason)
        assertFalse(coordinator.completeTransfer(ticket.fileId, claim.epoch, RouteOwner.LAN, "/tmp/x", sha256))
    }

    @Test
    fun `HR8 HubFileTransfers seedDownloadFromVerifiedBytes rejects mismatched SHA or chunk length`(): Unit = runBlocking<Unit> {
        val payload = testPayload(200_000)
        val ticket = uploadToHub(payload)
        val hubStorage = DiskHubFileStorage(File(tempDir, "bob-badseed").path)
        val hubTransfers = HubFileTransfers(FakeHubFilesApi(server, "dev-b", hubUrl), hubStorage, fastPolicy, Dispatchers.Default)
        val req = HubDownloadRequest(hubUrl = hubUrl, ticket = ticket, senderDeviceId = "dev-a")

        // Seed returns wrong length -> must not mark chunk done.
        val seeded = hubTransfers.seedDownloadFromVerifiedBytes(
            request = req,
            verifiedChunkIndexes = setOf(0),
            readChunkPlaintext = { _, _, _ -> ByteArray(10) },
        )
        assertEquals(0, seeded)
        assertNull(hubTransfers.exportVerifiedChunks(ticket.fileId))

        // Verify file status is still readable via FakeHubFilesApi.
        assertIs<HubFileResult.Ok<*>>(FakeHubFilesApi(server, "dev-b", hubUrl).status(hubUrl, ticket.fileId))
    }

    @Test
    fun `checkpoint save failure leaves in-memory coordinator state unchanged`() {
        var failSaves = false
        val inner = FileContinuityCheckpointStore(File(tempDir, "store-fail").path)
        val store = object : ContinuityCheckpointStore {
            override fun loadAll(): List<ContinuityCheckpoint> = inner.loadAll()
            override fun save(checkpoint: ContinuityCheckpoint) {
                if (failSaves) throw okio.IOException("disk full")
                inner.save(checkpoint)
            }
            override fun delete(logicalTransferId: String) = inner.delete(logicalTransferId)
        }
        val coord = TransferRouteCoordinator(store)
        val id = LogicalTransferIdentity("f-fail", "dev-a", "dev-b", "a.bin", 1024L, "a".repeat(64))
        val claim = assertNotNull(coord.tryAcquireRoute(id, RouteOwner.LAN))
        assertTrue(coord.recordVerifiedChunks("f-fail", claim.epoch, setOf(0), 512))

        failSaves = true
        assertFailsWith<okio.IOException> {
            coord.completeTransfer("f-fail", claim.epoch, RouteOwner.LAN, "/tmp/a.bin", "a".repeat(64))
        }
        val snap = assertNotNull(coord.snapshot("f-fail"))
        assertEquals(ContinuityStatus.ACTIVE, snap.status, "failed persist must not mark memory COMPLETED")
        assertEquals(RouteOwner.LAN, snap.activeRoute)
        assertEquals(claim.epoch, snap.routeEpoch)
    }

    @Test
    fun `FileContinuityCheckpointStore recovers backup without losing prior checkpoint on move failure`() {
        val dir = File(tempDir, "atomic-store")
        var rejectOverwrite = false
        var failSecondMove = false
        val fs = object : ForwardingFileSystem(FileSystem.SYSTEM) {
            override fun atomicMove(source: Path, target: Path) {
                if (rejectOverwrite && target.name.endsWith(".chk") && exists(target)) {
                    throw okio.IOException("simulated non-overwriting atomicMove")
                }
                if (failSecondMove && source.name.endsWith(".tmp") && target.name.endsWith(".chk")) {
                    throw okio.IOException("simulated crash before tmp->chk move")
                }
                super.atomicMove(source, target)
            }
        }
        val store = FileContinuityCheckpointStore(dir.path, fs)
        val id = LogicalTransferIdentity("f-atomic", "dev-a", "dev-b", "a.bin", 1024L, "b".repeat(64))
        val cp1 = ContinuityCheckpoint(id, listOf(VerifiedByteSpan(0L, 512L)), RouteOwner.LAN, 1L, ContinuityStatus.ACTIVE, updatedAtMs = 100L)
        store.save(cp1)

        // When atomicMove throws on existing target AND second move fails, backup restores cp1.
        rejectOverwrite = true
        failSecondMove = true
        val cp2 = cp1.copy(verifiedSpans = listOf(VerifiedByteSpan(0L, 1024L)), routeEpoch = 2L, updatedAtMs = 200L)
        assertFailsWith<okio.IOException> { store.save(cp2) }
        val loadedAfterAbort = FileContinuityCheckpointStore(dir.path).loadAll()
        assertEquals(1, loadedAfterAbort.size)
        assertEquals(1L, loadedAfterAbort.single().routeEpoch, "prior checkpoint must survive failed replace")

        // Simulate crash leaving only .chk.bak beside missing .chk: loadAll recovers .chk.bak.
        failSecondMove = false
        rejectOverwrite = false
        val chkFile = dir.listFiles()!!.single { it.name.endsWith(".chk") }
        val bakFile = File(chkFile.parentFile, "${chkFile.name}.bak")
        assertTrue(chkFile.renameTo(bakFile))
        val recovered = FileContinuityCheckpointStore(dir.path).loadAll()
        assertEquals(1, recovered.size)
        assertEquals(1L, recovered.single().routeEpoch)
        assertTrue(chkFile.exists(), "backup must be promoted back to .chk")
        assertFalse(bakFile.exists())
    }

    @Test
    fun `TransferRouteCoordinator prune removes expired terminal and obsolete checkpoints while preserving active and protected`() {
        var now = 1_000_000L
        val clock = object : FlashTimeSource {
            override fun nowMs(): Long = now
        }
        val dir = File(tempDir, "prune-store")
        val store = FileContinuityCheckpointStore(dir.path)
        val coord = TransferRouteCoordinator(store, clock)

        val doneOld = LogicalTransferIdentity("f-done-old", "dev-a", "dev-b", "1.bin", 512L, "1".repeat(64))
        val c1 = assertNotNull(coord.tryAcquireRoute(doneOld, RouteOwner.LAN))
        assertTrue(coord.completeTransfer("f-done-old", c1.epoch, RouteOwner.LAN, "/tmp/1.bin", "1".repeat(64)))

        val doneProtected = LogicalTransferIdentity("f-done-prot", "dev-a", "dev-b", "2.bin", 512L, "2".repeat(64))
        val c2 = assertNotNull(coord.tryAcquireRoute(doneProtected, RouteOwner.LAN))
        assertTrue(coord.completeTransfer("f-done-prot", c2.epoch, RouteOwner.LAN, "/tmp/2.bin", "2".repeat(64)))

        val activeOld = LogicalTransferIdentity("f-active-held", "dev-a", "dev-b", "3.bin", 512L, "3".repeat(64))
        assertNotNull(coord.tryAcquireRoute(activeOld, RouteOwner.HUB))

        val idleObsolete = LogicalTransferIdentity("f-idle-old", "dev-a", "dev-b", "4.bin", 512L, "4".repeat(64))
        val c4 = assertNotNull(coord.tryAcquireRoute(idleObsolete, RouteOwner.LAN))
        assertTrue(coord.releaseRoute("f-idle-old", c4.epoch, RouteOwner.LAN))

        // Advance time by 31 days; create one fresh completed checkpoint for dedup.
        now += 31L * 24 * 60 * 60 * 1000
        val doneFresh = LogicalTransferIdentity("f-done-fresh", "dev-a", "dev-b", "5.bin", 512L, "5".repeat(64))
        val c5 = assertNotNull(coord.tryAcquireRoute(doneFresh, RouteOwner.LAN))
        assertTrue(coord.completeTransfer("f-done-fresh", c5.epoch, RouteOwner.LAN, "/tmp/5.bin", "5".repeat(64)))

        val removed = coord.prune(protectedFileIds = setOf("f-done-prot"))
        assertEquals(2, removed)
        assertNull(coord.snapshot("f-done-old"))
        assertNull(coord.snapshot("f-idle-old"))
        assertNotNull(coord.snapshot("f-done-prot"), "protected checkpoint must stay")
        assertNotNull(coord.snapshot("f-active-held"), "held active route must stay")
        assertNotNull(coord.snapshot("f-done-fresh"), "recent completed checkpoint must stay for deduplication")

        val reloaded = TransferRouteCoordinator(FileContinuityCheckpointStore(dir.path), clock)
        assertNull(reloaded.snapshot("f-done-old"), "deleted checkpoints must be gone from disk")
        assertNotNull(reloaded.snapshot("f-done-fresh"))
    }
}
