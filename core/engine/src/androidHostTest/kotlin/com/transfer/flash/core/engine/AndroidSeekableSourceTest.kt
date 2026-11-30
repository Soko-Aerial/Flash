package com.transfer.flash.core.engine

import android.content.ContentResolver
import android.content.ContextWrapper
import android.net.Uri
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import okio.Buffer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class AndroidSeekableSourceTest {
    @get:Rule
    val files = TemporaryFolder()

    @Test
    fun `negative offset is rejected before consulting the Android resolver`() {
        var resolverRequested = false
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getContentResolver(): ContentResolver {
                resolverRequested = true
                return super.getContentResolver()
            }
        }
        val uri = Uri.fromFile(files.newFile()).toString()

        assertNull(openSeekableSource(uri, context, -1L))
        assertFalse(resolverRequested)
    }

    @Test
    fun `a real file source starts at the given offset and advances only on valid reads`() {
        val file = files.newFile().apply { writeText("0123456789") }
        val uri = Uri.fromFile(file).toString()
        val context = RuntimeEnvironment.getApplication()
        val source = assertNotNull(openSeekableSource(uri, context, 4L))
        val sink = Buffer()

        source.use {
            assertFailsWith<IllegalArgumentException> { source.read(sink, -1L) }
            assertEquals(0L, source.read(sink, 0L))
            assertEquals(2L, source.read(sink, 2L))
            assertEquals(4L, source.read(sink, 10L))
            assertEquals(-1L, source.read(sink, 1L))
        }
        assertEquals("456789", sink.readUtf8())
    }

    @Test
    fun `the resolver accepts exact EOF and rejects offsets beyond EOF`() {
        val file = files.newFile().apply { writeText("123") }
        val uri = Uri.fromFile(file).toString()
        val context = RuntimeEnvironment.getApplication()

        assertNotNull(openSeekableSource(uri, context, 3L)).use { source ->
            assertEquals(-1L, source.read(Buffer(), 1L))
        }
        assertNull(openSeekableSource(uri, context, 4L))
    }
}
