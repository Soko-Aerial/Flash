package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Task 7c: the folder codec is total — a bad stored value can only cost folders, never a launch. */
class FlashChatFolderCodecTest {

    @Test
    fun `round trip keeps order, kind, visibility and members`() {
        val folders = listOf(
            FlashChatFolder(
                id = "f1",
                name = "Work",
                kind = FlashChatFolderKind.Custom,
                includeIds = linkedSetOf("peer-1", "group-2"),
                showInTabBar = true,
            ),
            FlashChatFolder(
                id = "f2",
                name = "Quiet",
                kind = FlashChatFolderKind.Custom,
                includeIds = emptySet(),
                showInTabBar = false,
            ),
        )
        val stored = FlashChatFolderCodec.encode(folders)
        assertEquals(folders, FlashChatFolderCodec.decode(stored))
        // Re-encoding what was decoded must not drift.
        assertEquals(stored, FlashChatFolderCodec.encode(FlashChatFolderCodec.decode(stored)))
    }

    @Test
    fun `ids and names containing the separators survive the round trip`() {
        val folders = listOf(
            FlashChatFolder(
                id = "peer|a;b,c%d",
                name = "A|B;C,D%20",
                includeIds = setOf("id|1", "id;2", "id,3", "id%4"),
            ),
        )
        val stored = FlashChatFolderCodec.encode(folders)
        // The stored value must not contain a raw separator from the escaped parts: one record means
        // no record separator at all, and exactly the four field separators.
        assertEquals(0, stored.count { it == ';' })
        assertEquals(4, stored.count { it == '|' })
        assertEquals(folders, FlashChatFolderCodec.decode(stored))
    }

    @Test
    fun `a duplicate id is written once and read once`() {
        val folders = listOf(
            FlashChatFolder("f1", "One"),
            FlashChatFolder("f1", "Two"),
        )
        assertEquals(listOf("One"), FlashChatFolderCodec.decode(FlashChatFolderCodec.encode(folders)).map { it.name })

        val handWritten = "f1|One|custom|1|;f1|Two|custom|1|"
        assertEquals(listOf("f1"), FlashChatFolderCodec.decode(handWritten).map { it.id })
        assertEquals("One", FlashChatFolderCodec.decode(handWritten).single().name)
    }

    @Test
    fun `a custom folder may not take a built-in id`() {
        val folders = listOf(
            FlashChatFolder("unread", "Shadow"),
            FlashChatFolder("f1", "Real"),
        )
        val decoded = FlashChatFolderCodec.decode(FlashChatFolderCodec.encode(folders))
        assertEquals(listOf("f1"), decoded.map { it.id })
        // Even hand-written, a built-in id is refused rather than shadowing the built-in chip.
        assertEquals(emptyList(), FlashChatFolderCodec.decode("unread|Shadow|custom|1|"))
    }

    @Test
    fun `names with control, bidi or zero-width characters are refused`() {
        val bad = listOf(
            FlashChatFolder("f1", "Bad\u0007name"),
            FlashChatFolder("f2", "Bad\u202Ename"),
            FlashChatFolder("f3", "Bad\u2066name"),
            FlashChatFolder("f4", "Bad\u200Bname"),
            FlashChatFolder("f5", "Bad\uFEFFname"),
            FlashChatFolder("f6", ""),
            FlashChatFolder("f7", "A".repeat(FlashChatFolderMath.MAX_NAME_LENGTH + 1)),
            FlashChatFolder("f8", " Leading"),
            FlashChatFolder("f9", "Trailing "),
            FlashChatFolder("f10", "Fine"),
        )
        val decoded = FlashChatFolderCodec.decode(FlashChatFolderCodec.encode(bad))
        assertEquals(listOf("f10"), decoded.map { it.id })
        // A hand-written bad name is dropped, not repaired.
        assertEquals(emptyList(), FlashChatFolderCodec.decode("f1|Bad\u202Ename|custom|1|"))
    }

    @Test
    fun `more than MAX_FOLDERS is capped on write and on read`() {
        val many = (1..FlashChatFolderMath.MAX_FOLDERS + 5).map { FlashChatFolder("f$it", "Folder $it") }
        val stored = FlashChatFolderCodec.encode(many)
        assertEquals(FlashChatFolderMath.MAX_FOLDERS, FlashChatFolderCodec.decode(stored).size)

        val handWritten = (1..FlashChatFolderMath.MAX_FOLDERS + 5)
            .joinToString(";") { "f$it|Folder $it|custom|1|" }
        assertEquals(FlashChatFolderMath.MAX_FOLDERS, FlashChatFolderCodec.decode(handWritten).size)
    }

    @Test
    fun `oversized input is treated as garbage`() {
        val oversized = "f1|" + "A".repeat(FlashChatFolderCodec.MAX_BYTES) + "|custom|1|"
        assertTrue(oversized.length > FlashChatFolderCodec.MAX_BYTES)
        assertEquals(emptyList(), FlashChatFolderCodec.decode(oversized))
        // Encode never writes a value this long in the first place.
        val huge = (1..FlashChatFolderMath.MAX_FOLDERS).map { index ->
            FlashChatFolder("f$index", "F".repeat(20) + " $index")
        }
        assertTrue(FlashChatFolderCodec.encode(huge).length <= FlashChatFolderCodec.MAX_BYTES)
    }

    @Test
    fun `encodeOrNull refuses an oversized document instead of dropping folders`() {
        // One folder with enough chats to exceed the cap on its own.
        val huge = FlashChatFolder(
            id = "f1",
            name = "Huge",
            includeIds = (0 until 4_000).mapTo(LinkedHashSet()) { "conversation-$it" },
        )
        assertNull(
            FlashChatFolderCodec.encodeOrNull(listOf(huge)),
            "a document that cannot fit must be refused, never silently truncated",
        )

        val fits = FlashChatFolder(id = "f2", name = "Small", includeIds = setOf("a", "b"))
        val encoded = FlashChatFolderCodec.encodeOrNull(listOf(fits))
        assertEquals(listOf(fits), FlashChatFolderCodec.decode(encoded!!))
    }

    @Test
    fun `garbage decodes to an empty list`() {
        assertEquals(emptyList(), FlashChatFolderCodec.decode(""))
        assertEquals(emptyList(), FlashChatFolderCodec.decode("   "))
        assertEquals(emptyList(), FlashChatFolderCodec.decode("this is not a folder list"))
        assertEquals(emptyList(), FlashChatFolderCodec.decode(";;;;"))
        assertEquals(emptyList(), FlashChatFolderCodec.decode("f1|Work"))
        assertEquals(emptyList(), FlashChatFolderCodec.decode("f1|Work|custom"))
        assertEquals(emptyList(), FlashChatFolderCodec.decode("f1|Work|custom|1"))
        assertEquals(emptyList(), FlashChatFolderCodec.decode("f1|Work|custom|1|extra|field"))
    }

    @Test
    fun `an unknown kind drops that folder and keeps the rest`() {
        val stored = "f1|Work|weird|1|;f2|Quiet|custom|1|peer-1"
        val decoded = FlashChatFolderCodec.decode(stored)
        assertEquals(listOf("f2"), decoded.map { it.id })
        assertEquals(setOf("peer-1"), decoded.single().includeIds)
    }

    @Test
    fun `an unknown visibility flag drops that folder and keeps the rest`() {
        val stored = "f1|Work|custom|yes|;f2|Quiet|custom|0|"
        val decoded = FlashChatFolderCodec.decode(stored)
        assertEquals(listOf("f2"), decoded.map { it.id })
        assertEquals(false, decoded.single().showInTabBar)
    }

    @Test
    fun `a percent sequence this codec did not write drops that folder only`() {
        val stored = "f1|Bad%ZZ|custom|1|;f2|Fine|custom|1|;f3|Short%2|custom|1|;f4|Plus%+1|custom|1|"
        val decoded = FlashChatFolderCodec.decode(stored)
        assertEquals(listOf("f2"), decoded.map { it.id })
    }

    @Test
    fun `an empty member field is a folder with no chats yet`() {
        val decoded = FlashChatFolderCodec.decode("f1|Work|custom|1|")
        assertEquals(1, decoded.size)
        assertTrue(decoded.single().includeIds.isEmpty())
    }

    @Test
    fun `empty ids are dropped from the member list`() {
        val decoded = FlashChatFolderCodec.decode("f1|Work|custom|1|,peer-1,,peer-2,")
        assertEquals(setOf("peer-1", "peer-2"), decoded.single().includeIds)
    }

    @Test
    fun `an empty list encodes to the empty string`() {
        assertEquals("", FlashChatFolderCodec.encode(emptyList()))
        assertEquals(emptyList(), FlashChatFolderCodec.decode(""))
    }

    @Test
    fun `a blank id is not written`() {
        assertEquals("", FlashChatFolderCodec.encode(listOf(FlashChatFolder("", "No id"))))
        assertEquals("", FlashChatFolderCodec.encode(listOf(FlashChatFolder("  ", "Blank id"))))
    }

    @Test
    fun preIconDocumentStaysByteIdenticalAndOnlyFlashIconsAreAccepted() {
        val old = "f1|Work|custom|1|conv-a,conv-b;f2|Quiet|custom|1|;f3|Later|custom|0|conv-c"
        val folders = FlashChatFolderCodec.decode(old)
        assertEquals(3, folders.size)
        assertTrue(folders.all { it.icon == null })
        assertEquals(old, FlashChatFolderCodec.encodeOrNull(folders))
        assertEquals(16, FlashFolderIcon.entries.size)
        FlashFolderIcon.entries.forEach { icon ->
            val changed = folders.map { it.copy(icon = icon) }
            assertEquals(changed, FlashChatFolderCodec.decode(FlashChatFolderCodec.encodeOrNull(changed)!!))
        }
        assertEquals(folders, FlashChatFolderCodec.decode("$old|icon:FutureGlyph"))
    }

    @Test
    fun railFollowsExpandedWindowAndCorruptTokensUseBar() {
        assertEquals(FlashFolderLayout.Bar, FlashFolderLayout.stored("rail!"))
        assertTrue(!FlashFolderLayout.Bar.usesRail(1920f))
        assertTrue(!FlashFolderLayout.Rail.usesRail(839.99f))
        assertTrue(FlashFolderLayout.stored("rail").usesRail(840f))
    }
}
