@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FlashIdentityNamespaceTest {
    @Test
    fun defaultNamespaceKeepsTheOriginalNames() {
        assertEquals("", FlashIdentityNamespace.suffix(null))
    }

    @Test
    fun aNamespaceMapsToAStableFileSafeHash() {
        val hash = FlashIdentityNamespace.hash("user-123@example")
        assertEquals(16, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(hash, FlashIdentityNamespace.hash("user-123@example"))
        assertEquals("_$hash", FlashIdentityNamespace.suffix("user-123@example"))
        assertNotEquals(hash, FlashIdentityNamespace.hash("user-124@example"))
    }

    @Test
    fun blankIsRejected() {
        assertFailsWith<IllegalArgumentException> { FlashIdentityNamespace.suffix(" ") }
    }
}
