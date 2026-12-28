package com.transfer.flash.core.transfer.chunked

import kotlin.test.Test
import kotlin.test.assertEquals

/** TP-01: a done-set recorded in one chunk size never claims bytes it did not confirm in another. */
class ChunkUnitsTest {
    private val k16 = 16 * 1024
    private val k64 = 64 * 1024

    @Test
    fun smallToLargeNeedsEveryCoveredSmallChunk() {
        val total = 10L * k64
        // 16 KiB chunks 0..7 = 64 KiB chunks 0..1; chunk 9 alone does not complete 64 KiB chunk 2.
        assertEquals(listOf(0, 1), ChunkUnits.convert((0..7).toList() + 9, k16, k64, total))
    }

    @Test
    fun largeToSmallExpandsEachChunk() {
        val total = 3L * k64
        assertEquals((4..7).toList(), ChunkUnits.convert(listOf(1), k64, k16, total))
    }

    @Test
    fun shortLastChunkIsCoveredByItsOwnBytesOnly() {
        val total = 2L * k64 + 100
        // Last 64 KiB chunk (index 2) is 100 bytes: one 16 KiB chunk (index 8) covers it.
        assertEquals(listOf(2), ChunkUnits.convert(listOf(8), k16, k64, total))
        assertEquals(listOf(8), ChunkUnits.convert(listOf(2), k64, k16, total))
    }

    @Test
    fun sameSizeDropsOutOfRangeAndDuplicates() {
        assertEquals(listOf(0, 2), ChunkUnits.convert(listOf(2, 0, 2, 5, -1), k16, k16, 3L * k16))
    }

    @Test
    fun unusableArgumentsGiveNothing() {
        assertEquals(emptyList(), ChunkUnits.convert(listOf(0), 0, k16, 100L))
        assertEquals(emptyList(), ChunkUnits.convert(listOf(0), k16, k64, 0L))
        assertEquals(emptyList(), ChunkUnits.convert(emptyList(), k16, k64, 100L))
    }
}
