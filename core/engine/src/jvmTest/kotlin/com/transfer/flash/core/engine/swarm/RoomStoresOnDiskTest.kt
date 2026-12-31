package com.transfer.flash.core.engine.swarm

import com.transfer.flash.core.engine.group.RoomGroupSecretStore
import com.transfer.flash.core.engine.swarm.RoomSwarmStateStore.Companion.toEntity
import com.transfer.flash.core.messaging.group.GroupSecretSource
import com.transfer.flash.core.messaging.group.StoredGroupSecret
import com.transfer.flash.core.persistence.db.FlashDatabase
import com.transfer.flash.core.persistence.db.openEncryptedFlashDatabase
import com.transfer.flash.core.security.group.GroupSecret
import com.transfer.flash.core.swarm.model.ContentRoot
import com.transfer.flash.core.swarm.model.SwarmContentRecord
import com.transfer.flash.core.swarm.model.SwarmLifecycleState
import com.transfer.flash.core.swarm.model.SwarmRole
import com.transfer.flash.core.swarm.model.SwarmTombstone
import com.transfer.flash.core.swarm.model.SwarmTombstoneReason
import com.transfer.flash.core.swarm.model.SwarmWaitReason
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * What group file sharing and group keys leave on disk, read back by a second start of the app. The database is the real encrypted
 * one: the stand-ins of the other tests cannot show a wrong query, a missing column or a write that never reached the file.
 */
class RoomStoresOnDiskTest {

    private val dir: File = Files.createTempDirectory("flash-stores").toFile()
    private var db: FlashDatabase? = null

    @AfterTest
    fun cleanUp() {
        db?.close()
        dir.deleteRecursively()
    }

    /** Closes the database if it is open and opens the same file, as the next start of the app does. */
    private fun start(): FlashDatabase {
        db?.close()
        return openEncryptedFlashDatabase(File(dir, "flash.db"), "key").also { db = it }
    }

    private val root = ContentRoot("ab".repeat(32))
    private val otherRoot = ContentRoot("cd".repeat(32))

    private fun file(
        root: ContentRoot = this.root,
        group: String = "g2-crew",
        message: String = "m1",
        state: SwarmLifecycleState = SwarmLifecycleState.ACTIVE,
        createdAt: Long = 1_000L,
    ) = SwarmContentRecord(
        root = root, groupId = group, messageId = message, role = SwarmRole.RECEIVER, originId = "ama", originKey = "key-ama",
        fileName = "Übung, 1.zip", mime = "application/zip", totalSize = 5_000_000_000L, pieceSize = 1_048_576,
        manifestBytes = ByteArray(300) { it.toByte() }, bits = byteArrayOf(0, 0), bytesDone = 0L, state = state,
        waitReason = SwarmWaitReason.WAITING_FOR_HOLDERS, failReason = "why", localTransferId = "t-$message", sourceUri = "content://a/1",
        sourcePersistent = true, partialKey = "part-$message", finalPath = "/x/y.zip", identitySize = 5_000_000_000L,
        identityModifiedMs = 7L, deliveredTo = setOf("bo", "cy"), createdAtMs = createdAt, lastProgressAtMs = 2_000L, expiresAtMs = 9_000L,
    )

    private fun cancel(message: String, atMs: Long, root: ContentRoot = this.root) =
        SwarmTombstone("g2-crew", root, "ama", message, SwarmTombstoneReason.DELETED, atMs, byteArrayOf(1, -1, 0))

    @Test
    fun `an unfinished group file has every detail and its progress after the next start`() = runBlocking<Unit> {
        val store = RoomSwarmStateStore(start().swarmDao())
        store.upsert(file())
        store.upsert(file(group = "g2-other", message = "m2", createdAt = 500L))
        store.setBits(root, "g2-crew", byteArrayOf(-1, 1), bytesDone = 9_437_184L)
        store.setBits(root, "g2-crew", byteArrayOf(1, 0), bytesDone = 1_048_576L)

        val (first, second) = RoomSwarmStateStore(start().swarmDao()).loadAll()

        assertEquals(
            file().copy(bits = byteArrayOf(-1, 1), bytesDone = 9_437_184L, lastProgressAtMs = first.lastProgressAtMs), first,
            "a late, older progress report does not take pieces back",
        )
        assertEquals(file(group = "g2-other", message = "m2", createdAt = 500L), second, "the same file in another group has its own progress")
    }

    @Test
    fun `a stored file this version cannot read does not hide the others`() = runBlocking<Unit> {
        val dao = start().swarmDao()
        dao.upsertContent(file(root = otherRoot, message = "m9").toEntity().copy(state = "FROM_A_LATER_VERSION"))
        RoomSwarmStateStore(dao).upsert(file())

        assertEquals(listOf("m1"), RoomSwarmStateStore(start().swarmDao()).loadAll().map { it.messageId })
    }

    @Test
    fun `clearing old entries keeps files on their way and cancels that still matter`() = runBlocking<Unit> {
        val day = 24L * 60 * 60 * 1000
        val store = RoomSwarmStateStore(start().swarmDao())
        store.upsert(file())
        store.upsert(file(root = otherRoot, message = "m2", state = SwarmLifecycleState.COMPLETE))
        store.putTombstone(cancel("m3", atMs = 1L * day))
        store.putTombstone(cancel("m4", atMs = 10L * day))

        store.purgeExpired(nowMs = 40L * day)

        val next = RoomSwarmStateStore(start().swarmDao())
        assertEquals(listOf("m1"), next.loadAll().map { it.messageId }, "unfinished stays however old, finished goes")
        assertEquals(listOf(cancel("m4", atMs = 10L * day)), next.tombstones(), "a cancel is kept for 37 days, with its signature")
    }

    @Test
    fun `the keys of a group are the same after the next start until the group is forgotten`() = runBlocking<Unit> {
        fun key(group: String, epoch: Long) = StoredGroupSecret(
            groupId = group, epoch = epoch, secret = GroupSecret.fromBytes(ByteArray(32) { (it + epoch).toByte() }),
            source = GroupSecretSource.CREATED, receivedAtMs = epoch * 10,
        )
        val store = RoomGroupSecretStore(start().groupSecretDao())
        // Written out of order, and past 2^31: the newest is the highest number, not the last one written.
        for (epoch in listOf(3_000_000_000L, 1L, 2L)) store.put(key("g2-crew", epoch))
        store.put(key("g2-other", 1L))

        val next = RoomGroupSecretStore(start().groupSecretDao())
        assertEquals(key("g2-crew", 3_000_000_000L), next.current("g2-crew"))
        assertEquals(key("g2-crew", 1L), next.get("g2-crew", 1L), "an older key still opens older messages")
        assertContentEquals(key("g2-crew", 2L).secret.toByteArray(), next.get("g2-crew", 2L)?.secret?.toByteArray())

        next.forget("g2-crew")
        val last = RoomGroupSecretStore(start().groupSecretDao())
        assertNull(last.current("g2-crew"))
        assertNull(last.get("g2-crew", 1L), "no key of a forgotten group is left")
        assertEquals(key("g2-other", 1L), last.current("g2-other"))
    }
}
