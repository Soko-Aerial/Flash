package com.transfer.flash.server.master

import com.transfer.flash.server.security.AuditChain
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.update
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The master's hash-chained audit log (MASTER-MULTITENANT-PLAN §7.3). */
class MasterAuditTest {
    private val db = freshMasterDatabase()
    private var now = 1_765_000_000_000L
    private val audit = MasterAudit(db.also { MasterStore(it) }) { now++ }

    @AfterTest
    fun cleanUp() = db.close()

    @Test
    fun anEmptyLogIsIntact() {
        assertEquals(MasterAuditVerification(ok = true, entries = 0, firstBrokenId = null), audit.verify())
    }

    @Test
    fun eachEntryChainsToTheOneBeforeWithTheHubsHash() {
        val a = audit.record("ops", "org.create", "org:1", "slug=acme")
        val b = audit.record("ops", "org.suspend", "org:1", "reason=unpaid")
        assertEquals(AuditChain.GENESIS_HASH, a.prevHash)
        assertEquals(a.entryHash, b.prevHash)
        assertEquals(AuditChain.hash(2, a.prevHash, a.atMs, "ops", "org.create", "org:1\nslug=acme"), a.entryHash)
        assertEquals(listOf(b, a), audit.page(10, 0))
        assertEquals(2, audit.count())
        assertTrue(audit.verify().ok)
    }

    @Test
    fun controlCharactersCannotSplitALine() {
        val e = audit.record("ops\nfake", "org.create", "org:1\nadmin:x", "a\u0000b")
        assertEquals("ops fake", e.actor)
        assertEquals("org:1 admin:x", e.target)
        assertEquals("a b", e.details)
        assertEquals(2000, audit.record("ops", "x", "y", "d".repeat(5000)).details.length)
    }

    @Test
    fun anEditedDeletedOrReorderedEntryBreaksTheChainAtThatEntry() {
        val entries = (1..5).map { audit.record("ops", "step", "org:1", "n=$it") }
        db.immediate { it.update("UPDATE master_audit SET details = 'n=99' WHERE id = ?", entries[2].id) }
        assertEquals(MasterAuditVerification(false, 2, entries[2].id), audit.verify())

        db.immediate { it.update("UPDATE master_audit SET details = 'n=3' WHERE id = ?", entries[2].id) }
        assertTrue(audit.verify().ok)
        db.immediate { it.update("DELETE FROM master_audit WHERE id = ?", entries[1].id) }
        assertFalse(audit.verify().ok)
        assertEquals(entries[2].id, audit.verify().firstBrokenId)
    }

    @Test
    fun manyWritersNeverForkTheChain() {
        val pool = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        repeat(4) { t -> pool.submit { start.await(); repeat(25) { audit.record("ops-$t", "step", "org:1", "n=$it") } } }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        assertEquals(MasterAuditVerification(true, 100, null), audit.verify())
    }

    @Test
    fun aPageIsBoundedAndNewestFirst() {
        repeat(3) { audit.record("ops", "step", "org:1", "n=$it") }
        assertEquals(listOf("n=2", "n=1"), audit.page(2, 0).map { it.details })
        assertEquals(listOf("n=0"), audit.page(2, 2).map { it.details })
        assertEquals(1, audit.page(0, 0).size, "a limit below 1 reads one")
        assertEquals(emptyList(), audit.page(10, 10))
    }

    @Test
    fun verifyCachedAdvancesIncrementallyAndDetectsNewOrDeletedRows() {
        val a = audit.record("ops", "step", "org:1", "n=1")
        assertEquals(MasterAuditVerification(true, 1, null), audit.verifyCached())
        val b = audit.record("ops", "step", "org:1", "n=2")
        assertEquals(MasterAuditVerification(true, 2, null), audit.verifyCached())
        // Deleting a row drops count below the cached tip, forcing full re-verification.
        db.immediate { it.update("DELETE FROM master_audit WHERE id = ?", a.id) }
        val broken = audit.verifyCached()
        assertFalse(broken.ok)
        assertEquals(b.id, broken.firstBrokenId)
    }
}
