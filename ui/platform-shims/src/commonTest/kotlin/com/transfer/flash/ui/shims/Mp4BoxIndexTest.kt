package com.transfer.flash.ui.shims

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Task 4: the bounded top-level box walk that decides whether a still-arriving MP4 can start at all.
 *
 * Every case is a hand-built box list over a fake reader, so "what is on disk right now" is a
 * variable (`contiguous`) rather than a file system.
 */
class Mp4BoxIndexTest {

    private class Fixture(vararg blocks: ByteArray) {
        val bytes: ByteArray = blocks.fold(ByteArray(0)) { acc, block -> acc + block }
        val total: Long get() = bytes.size.toLong()

        /** How much of the file has been verified and written; the test moves this. */
        var contiguous: Long = bytes.size.toLong()

        fun probe(): Moov = Mp4BoxIndex.probe(::readAt, contiguous, total)

        fun readAt(offset: Long, into: ByteArray, length: Int): Int {
            if (offset >= contiguous) return -1
            val count = minOf(length.toLong(), contiguous - offset).toInt()
            bytes.copyInto(into, 0, offset.toInt(), offset.toInt() + count)
            return count
        }
    }

    private fun ascii(text: String): ByteArray = text.encodeToByteArray()

    private fun header(out: ByteArray, size: Long, type: String, wide: Boolean) {
        writeU32(out, 0, if (wide) 1 else size.toInt())
        ascii(type).copyInto(out, 4)
        if (wide) writeU64(out, 8, size)
    }

    /** A normal 32-bit-size box. */
    private fun box(type: String, payload: ByteArray = ByteArray(0)): ByteArray {
        val size = 8 + payload.size
        val out = ByteArray(size)
        header(out, size.toLong(), type, wide = false)
        payload.copyInto(out, 8)
        return out
    }

    /** `size == 1`: a 64-bit largesize follows the type. */
    private fun wideBox(type: String, payload: ByteArray = ByteArray(0)): ByteArray {
        val size = 16 + payload.size
        val out = ByteArray(size)
        header(out, size.toLong(), type, wide = true)
        payload.copyInto(out, 16)
        return out
    }

    /** `size == 0`: the box runs to EOF. */
    private fun openBox(type: String, payload: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArray(8 + payload.size)
        ascii(type).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    /** A header that declares [declaredSize] whatever the bytes really are (malformed cases). */
    private fun declaredBox(type: String, declaredSize: Long, payload: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArray(8 + payload.size)
        writeU32(out, 0, declaredSize.toInt())
        ascii(type).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    private fun writeU32(out: ByteArray, at: Int, value: Int) {
        out[at] = (value ushr 24).toByte()
        out[at + 1] = (value ushr 16).toByte()
        out[at + 2] = (value ushr 8).toByte()
        out[at + 3] = value.toByte()
    }

    private fun writeU64(out: ByteArray, at: Int, value: Long) {
        writeU32(out, at, (value ushr 32).toInt())
        writeU32(out, at + 4, value.toInt())
    }

    @Test
    fun `a faststart file is ready as soon as its moov is on disk`() {
        val ftyp = box("ftyp", ByteArray(8))
        val moov = box("moov", ByteArray(16))
        val fixture = Fixture(ftyp, moov, box("mdat", ByteArray(32)))

        assertEquals(Moov.Ready(ftyp.size.toLong(), moov.size.toLong()), fixture.probe())
    }

    @Test
    fun `a half-written moov header is not yet, not impossible`() {
        val ftyp = box("ftyp", ByteArray(8))
        val fixture = Fixture(ftyp, box("moov", ByteArray(16)), box("mdat", ByteArray(32)))
        // Everything but the last two bytes of the moov header has landed.
        fixture.contiguous = ftyp.size + 6L

        assertEquals(Moov.NotYet(ftyp.size + 8L), fixture.probe())
    }

    @Test
    fun `an mdat before the moov is refused immediately`() {
        val fixture = Fixture(
            box("ftyp", ByteArray(8)),
            box("mdat", ByteArray(64)),
            box("moov", ByteArray(16)),
        )

        assertEquals(Moov.Impossible(Moov.Reason.MdatBeforeMoov), fixture.probe())
    }

    @Test
    fun `sixty-four bit sizes are walked through`() {
        val ftyp = wideBox("ftyp", ByteArray(8))
        val moov = wideBox("moov", ByteArray(100))
        val fixture = Fixture(ftyp, moov)

        assertEquals(Moov.Ready(ftyp.size.toLong(), moov.size.toLong()), fixture.probe())
    }

    @Test
    fun `a 64-bit header whose largesize has not arrived yet is not yet`() {
        val ftyp = box("ftyp")
        val fixture = Fixture(ftyp, wideBox("moov", ByteArray(8)))
        fixture.contiguous = ftyp.size + 10L

        assertEquals(Moov.NotYet(ftyp.size + 16L), fixture.probe())
    }

    @Test
    fun `a box that runs to EOF before the moov ends the walk`() {
        assertEquals(
            Moov.Impossible(Moov.Reason.OpenEndedMdat),
            Fixture(box("ftyp"), openBox("free", ByteArray(8))).probe(),
        )
        // An open-ended mdat is reported as the more specific diagnosis.
        assertEquals(
            Moov.Impossible(Moov.Reason.MdatBeforeMoov),
            Fixture(box("ftyp"), openBox("mdat", ByteArray(8))).probe(),
        )
    }

    @Test
    fun `a reserved size of two to seven bytes is unparseable`() {
        assertEquals(
            Moov.Impossible(Moov.Reason.Unparseable),
            Fixture(box("ftyp"), declaredBox("free", 3L)).probe(),
        )
    }

    @Test
    fun `a box that declares more bytes than the file holds is unparseable`() {
        assertEquals(
            Moov.Impossible(Moov.Reason.Unparseable),
            Fixture(box("ftyp"), declaredBox("free", 1_000L)).probe(),
        )
    }

    @Test
    fun `a file of three hundred boxes is given up on`() {
        val parts = ArrayList<ByteArray>(301)
        parts += box("ftyp")
        repeat(300) { parts += box("free") }

        val fixture = Fixture(*parts.toTypedArray())

        assertEquals(Moov.Impossible(Moov.Reason.TooManyBoxes), fixture.probe())
    }

    @Test
    fun `a uuid box is skipped using its sixteen byte usertype`() {
        val ftyp = box("ftyp")
        val uuid = box("uuid", ByteArray(16 + 8))
        val moov = box("moov", ByteArray(4))
        val fixture = Fixture(ftyp, uuid, moov)

        assertEquals(Moov.Ready((ftyp.size + uuid.size).toLong(), moov.size.toLong()), fixture.probe())
    }

    @Test
    fun `an empty or foreign file has no ftyp`() {
        assertEquals(
            Moov.Impossible(Moov.Reason.NoFtyp),
            Mp4BoxIndex.probe({ _, _, _ -> -1 }, contiguous = 0L, total = 0L),
        )
        // Boxes but no ftyp: it ran out of file without ever meeting one.
        assertEquals(
            Moov.Impossible(Moov.Reason.NoFtyp),
            Fixture(box("free", ByteArray(8))).probe(),
        )
    }

    @Test
    fun `a moov at the end only becomes ready when the tail has arrived`() {
        val ftyp = box("ftyp")
        val free = box("free", ByteArray(8))
        val moov = box("moov", ByteArray(64))
        val fixture = Fixture(ftyp, free, moov)
        val moovOffset = (ftyp.size + free.size).toLong()

        fixture.contiguous = fixture.total - 4L
        assertEquals(Moov.NotYet(fixture.total), fixture.probe())

        fixture.contiguous = fixture.total
        assertEquals(Moov.Ready(moovOffset, moov.size.toLong()), fixture.probe())
    }

    @Test
    fun `a short read that returns fewer bytes than asked is completed`() {
        val ftyp = box("ftyp")
        val moov = box("moov", ByteArray(8))
        val fixture = Fixture(ftyp, moov)
        // A reader that uses `RandomAccessFile`'s licence to return one byte at a time.
        val oneByteAtATime: (Long, ByteArray, Int) -> Int = { offset, into, length ->
            fixture.readAt(offset, into, minOf(length, 1))
        }

        assertEquals(
            Moov.Ready(ftyp.size.toLong(), moov.size.toLong()),
            Mp4BoxIndex.probe(oneByteAtATime, fixture.contiguous, fixture.total),
        )
    }

    @Test
    fun `the media overload probes the growing file`() {
        val ftyp = box("ftyp")
        val moov = box("moov", ByteArray(8))
        val fixture = Fixture(ftyp, moov)
        val media = object : FlashProgressiveMedia {
            override val totalBytes: Long get() = fixture.total
            override fun contiguousBytes(): Long = fixture.contiguous
            override fun isComplete(): Boolean = fixture.contiguous >= fixture.total
            override fun isTerminal(): Boolean = false
            override fun readAt(offset: Long, into: ByteArray, length: Int): Int =
                fixture.readAt(offset, into, length)

            override fun close() = Unit
        }

        assertEquals(Moov.Ready(ftyp.size.toLong(), moov.size.toLong()), Mp4BoxIndex.probe(media))
    }
}
