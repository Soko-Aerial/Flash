@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OrgLogoCacheTest {
    private val dir: File = Files.createTempDirectory("org-logos").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun logo(n: Int) = byteArrayOf(-119, 80, 78, 71, n.toByte())
    private fun sha(n: Int) = MasterDirectoryClient.sha256Hex(logo(n))
    private fun read(path: String?): ByteArray? = path?.let { File(it).readBytes() }

    private fun cache(max: Int = 3) = OrgLogoCache(dir.path, max, Dispatchers.Unconfined)

    @Test
    fun aStoredLogoIsReadBackByItsHash() = runTest {
        val cache = cache()
        assertNull(cache.get(sha(1)))
        assertEquals(File(dir, sha(1) + ".png").path, cache.put(sha(1), logo(1))?.let { File(it).path })
        assertNull(cache.put("not-a-hash", logo(1)))
        assertContentEquals(logo(1), read(cache.get(sha(1))))
        assertNull(cache.get("not-a-hash"))
    }

    @Test
    fun theLeastRecentlyUsedLogoGoesFirst() = runTest {
        val cache = cache()
        (1..3).forEach { cache.put(sha(it), logo(it)) }
        cache.get(sha(1))
        cache.put(sha(4), logo(4))
        assertNull(cache.get(sha(2)), "2 was used least recently")
        assertFalse(File(dir, sha(2) + ".png").exists())
        listOf(1, 3, 4).forEach { assertContentEquals(logo(it), read(cache.get(sha(it))), "logo $it") }
    }

    @Test
    fun theUseOrderSurvivesANewInstance() = runTest {
        val first = cache()
        (1..3).forEach { first.put(sha(it), logo(it)) }
        first.get(sha(1))
        first.flush()
        val second = cache()
        second.put(sha(4), logo(4))
        assertNull(second.get(sha(2)))
        assertContentEquals(logo(1), read(second.get(sha(1))))
    }

    @Test
    fun aFileThatNoLongerMatchesItsNameIsDropped() = runTest {
        val cache = cache()
        cache.put(sha(1), logo(1))
        File(dir, sha(1) + ".png").writeBytes(logo(9))
        assertNull(cache.get(sha(1)))
        assertFalse(File(dir, sha(1) + ".png").exists())
    }

    @Test
    fun filesTheIndexDoesNotKnowCountAsTheOldest() = runTest {
        dir.mkdirs()
        File(dir, sha(1) + ".png").writeBytes(logo(1))
        val cache = cache(max = 2)
        cache.put(sha(2), logo(2))
        cache.put(sha(3), logo(3))
        assertNull(cache.get(sha(1)))
        assertTrue(File(dir, sha(3) + ".png").exists())
        assertEquals(2, dir.listFiles { f -> f.name.endsWith(".png") }!!.size)
    }
}
