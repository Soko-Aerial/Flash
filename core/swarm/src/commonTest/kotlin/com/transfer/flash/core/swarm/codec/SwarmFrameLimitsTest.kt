package com.transfer.flash.core.swarm.codec

import com.transfer.flash.core.swarm.model.ContentRoot
import com.transfer.flash.core.swarm.model.PieceRange
import com.transfer.flash.core.swarm.model.SwarmRejectReason
import com.transfer.flash.core.swarm.model.SwarmTombstone
import com.transfer.flash.core.swarm.model.SwarmTombstoneReason
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * SWM-R-009: every limit of the FSW1 wire (docs/protocol.md), at its last accepted value and one past it. Each frame is
 * complete and its length field is right, so the only thing wrong with a refused frame is the value under test: without
 * the limit it would decode.
 */
class SwarmFrameLimitsTest {

    private val rootBytes = ByteArray(32) { 1 }
    private val root = ContentRoot.fromBytes(rootBytes)

    private fun frame(type: Int, version: Int = 1, body: Buffer.() -> Unit): ByteArray {
        val content = Buffer().apply(body).readByteArray()
        return Buffer().apply {
            writeUtf8("FSW1")
            writeByte(version)
            writeByte(type)
            writeShortLe(0)
            writeIntLe(content.size)
            write(content)
        }.readByteArray()
    }

    private fun Buffer.text(value: String) {
        val bytes = value.encodeToByteArray()
        writeShortLe(bytes.size)
        write(bytes)
    }

    private fun Buffer.prefix(groupId: String = "g1") {
        text(groupId)
        write(rootBytes)
    }

    private fun Buffer.signature(size: Int) {
        writeShortLe(size)
        write(ByteArray(size) { 1 })
    }

    private fun accepts(what: String, bytes: ByteArray) {
        val result = SwarmFrameCodec.decode(bytes)
        assertTrue(result is DecodeResult.Decoded, "$what must be accepted, got $result")
    }

    private fun refuses(what: String, bytes: ByteArray) {
        val result = SwarmFrameCodec.decode(bytes)
        assertTrue(result is DecodeResult.Malformed, "$what must be refused, got $result")
    }

    private fun summary(tombstones: Int = 0, entries: Int = 0, reason: Int = 1, state: Int = 2) = frame(1) {
        text("g1")
        writeShortLe(tombstones)
        repeat(tombstones) {
            write(rootBytes); text("origin"); text("m$it"); writeByte(reason); writeLongLe(1L); signature(1)
        }
        writeShortLe(entries)
        repeat(entries) { write(rootBytes); writeByte(state); writeByte(1) }
    }

    @Test
    fun `a summary holds at most 64 cancels and 256 files with known reasons and states`() {
        accepts("64 cancels", summary(tombstones = 64))
        refuses("65 cancels", summary(tombstones = 65))
        accepts("256 files", summary(entries = 256))
        refuses("257 files", summary(entries = 257))
        accepts("reason 2", summary(tombstones = 1, reason = 2))
        refuses("reason 3", summary(tombstones = 1, reason = 3))
        accepts("state 0", summary(entries = 1, state = 0))
        refuses("state 3", summary(entries = 1, state = 3))
    }

    @Test
    fun `a manifest comes in at most 9 parts of 1 to 65536 bytes`() {
        fun get(index: Int) = frame(2) { prefix(); writeShortLe(index) }
        accepts("part 8", get(8))
        refuses("part 9", get(9))

        fun part(index: Int, count: Int, size: Int) = frame(3) {
            prefix(); writeShortLe(index); writeShortLe(count); writeIntLe(size); write(ByteArray(size))
        }
        accepts("9 parts", part(8, 9, 1))
        refuses("10 parts", part(0, 10, 1))
        refuses("no parts", part(0, 0, 1))
        refuses("a part past the last", part(2, 2, 1))
        accepts("65536 bytes", part(0, 1, 65_536))
        refuses("65537 bytes", part(0, 1, 65_537))
        refuses("no bytes", part(0, 1, 0))
    }

    @Test
    fun `a have lists 1 to 1024 ascending ranges inside the piece limit`() {
        fun have(vararg ranges: Pair<Int, Int>) = frame(4) {
            prefix(); writeShortLe(ranges.size)
            for ((start, count) in ranges) { writeIntLe(start); writeIntLe(count) }
        }
        accepts("1024 ranges", have(*Array(1024) { it * 2 to 1 }))
        refuses("1025 ranges", have(*Array(1025) { it * 2 to 1 }))
        refuses("no ranges", have())
        accepts("touching ranges", have(0 to 5, 5 to 1))
        refuses("overlapping ranges", have(0 to 5, 4 to 1))
        refuses("descending ranges", have(9 to 1, 2 to 1))
        refuses("a negative start", have(-1 to 1))
        refuses("an empty range", have(0 to 0))
        accepts("the last piece", have(16_383 to 1))
        refuses("past the last piece", have(16_383 to 2))
    }

    /** REQUEST and UNREQUEST share a layout: a count and that many piece indexes. */
    private fun pieces(type: Int, indexes: List<Int>) = frame(type) {
        prefix(); writeByte(indexes.size); indexes.forEach { writeIntLe(it) }
    }

    @Test
    fun `a request and its withdrawal name 1 to 64 real pieces`() {
        for ((name, type) in listOf("request" to 6, "withdrawal" to 12)) {
            accepts("a $name for 64 pieces", pieces(type, List(64) { it }))
            refuses("a $name for 65 pieces", pieces(type, List(65) { it }))
            refuses("a $name for nothing", pieces(type, emptyList()))
            accepts("a $name for the last piece", pieces(type, listOf(16_383)))
            refuses("a $name past the last piece", pieces(type, listOf(16_384)))
            refuses("a $name for a negative piece", pieces(type, listOf(-1)))
        }
    }

    @Test
    fun `a piece carries 1 byte to 1 MiB for a real index`() {
        fun piece(index: Int, size: Int) = frame(7) { prefix(); writeIntLe(index); writeIntLe(size); write(ByteArray(size)) }
        accepts("1 MiB", piece(0, 1024 * 1024))
        refuses("1 MiB and a byte", piece(0, 1024 * 1024 + 1))
        refuses("no bytes", piece(0, 0))
        accepts("the last piece", piece(16_383, 1))
        refuses("past the last piece", piece(16_384, 1))
        refuses("a negative piece", piece(-1, 1))
    }

    @Test
    fun `a refusal names at most 64 real pieces and none when it covers everything`() {
        fun reject(all: Boolean, indexes: List<Int>) = frame(8) {
            prefix(); writeByte(4); writeIntLe(0); writeByte(if (all) 1 else 0)
            writeByte(indexes.size); indexes.forEach { writeIntLe(it) }
        }
        accepts("64 pieces", reject(false, List(64) { it }))
        refuses("65 pieces", reject(false, List(65) { it }))
        accepts("everything", reject(true, emptyList()))
        refuses("everything and a piece", reject(true, listOf(0)))
        refuses("past the last piece", reject(false, listOf(16_384)))
    }

    private fun cancel(
        origin: String = "origin", message: String = "m1", reason: Int = 1, at: Long = 1L, signature: Int = 64, group: String = "g1",
    ) = frame(9) { prefix(group); text(origin); text(message); writeByte(reason); writeLongLe(at); signature(signature) }

    private fun source(
        origin: String = "origin", message: String = "m1", status: Int = 1, reason: Int = 0, at: Long = 1L, signature: Int = 64,
    ) = frame(11) {
        prefix(); text(origin); text(message); writeByte(status); writeByte(reason); writeLongLe(at); signature(signature)
    }

    @Test
    fun `a signed statement is complete and its fields are within their limits`() {
        for ((name, build) in listOf<Pair<String, (String, String, Long, Int) -> ByteArray>>(
            "cancel" to { o, m, at, sig -> cancel(origin = o, message = m, at = at, signature = sig) },
            "source status" to { o, m, at, sig -> source(origin = o, message = m, at = at, signature = sig) },
        )) {
            accepts("a $name with 128-byte ids and signature", build("o".repeat(128), "m".repeat(128), 1L, 128))
            refuses("a $name with a 129-byte origin", build("o".repeat(129), "m1", 1L, 64))
            refuses("a $name with a 129-byte message id", build("origin", "m".repeat(129), 1L, 64))
            refuses("a $name with a 129-byte signature", build("origin", "m1", 1L, 129))
            refuses("a $name without an origin", build("", "m1", 1L, 64))
            refuses("a $name without a message id", build("origin", "", 1L, 64))
            refuses("a $name without a signature", build("origin", "m1", 1L, 0))
            refuses("a $name without a time", build("origin", "m1", 0L, 64))
        }
        refuses("an unknown cancel reason", cancel(reason = 0))
        accepts("source status 2, reason 3", source(status = 2, reason = 3))
        refuses("source status 3", source(status = 3))
        refuses("source reason 4", source(reason = 4))
    }

    @Test
    fun `a group id is at most 64 bytes`() {
        accepts("64 bytes", cancel(group = "g".repeat(64)))
        refuses("65 bytes", cancel(group = "g".repeat(65)))
    }

    @Test
    fun `bytes after the last field are refused even when the length field counts them`() {
        refuses("a longer body", frame(5) { prefix(); writeByte(0) })
    }

    @Test
    fun `a newer version or an unknown type is reported as unknown and not as damage`() {
        assertEquals(DecodeResult.Unknown(typeCode = 5, version = 2), SwarmFrameCodec.decode(frame(5, version = 2) { prefix() }))
        assertEquals(DecodeResult.Unknown(typeCode = 13, version = 1), SwarmFrameCodec.decode(frame(13) { prefix() }))
        assertEquals(DecodeResult.Unknown(typeCode = 0, version = 1), SwarmFrameCodec.decode(frame(0) { prefix() }))
    }

    /** What the decoder refuses, the encoder does not produce: a frame the other side would drop is a bug on this side. */
    @Test
    fun `this device never builds a frame that the others would refuse`() {
        val tombstone = SwarmTombstone("g1", root, "origin", "m1", SwarmTombstoneReason.USER, 1L, byteArrayOf(1))
        val entry = SwarmFrame.Summary.Entry(root, SwarmContentState.ALL, servingEnabled = true)
        val tooMuch = listOf(
            SwarmFrame.Summary("g1", List(65) { tombstone }, emptyList()),
            SwarmFrame.Summary("g1", emptyList(), List(257) { entry }),
            SwarmFrame.ManifestGet("g1", root, 9),
            SwarmFrame.ManifestPart("g1", root, 0, 10, ByteArray(1)),
            SwarmFrame.ManifestPart("g1", root, 1, 1, ByteArray(1)),
            SwarmFrame.ManifestPart("g1", root, 0, 1, ByteArray(65_537)),
            SwarmFrame.Have("g1", root, List(1025) { PieceRange(it * 2, 1) }),
            SwarmFrame.Have("g1", root, emptyList()),
            SwarmFrame.Request("g1", root, List(65) { it }),
            SwarmFrame.Request("g1", root, emptyList()),
            SwarmFrame.Request("g1", root, listOf(16_384)),
            SwarmFrame.Piece("g1", root, 16_384, ByteArray(1)),
            SwarmFrame.Piece("g1", root, 0, ByteArray(1024 * 1024 + 1)),
            SwarmFrame.Reject("g1", root, SwarmRejectReason.BUSY, 0L, scopeAll = false, pieces = List(65) { it }),
            SwarmFrame.Reject("g1", root, SwarmRejectReason.BUSY, 0L, scopeAll = true, pieces = listOf(1)),
            SwarmFrame.Reject("g1", root, SwarmRejectReason.BUSY, 0L, scopeAll = false, pieces = listOf(16_384)),
            SwarmFrame.Unrequest("g1", root, List(65) { it }),
            SwarmFrame.Unrequest("g1", root, emptyList()),
            SwarmFrame.Unrequest("g1", root, listOf(-1)),
            SwarmFrame.CancelAck("g".repeat(65), root, "m1"),
            SwarmFrame.Cancel("g1", root, "origin", "m1", SwarmTombstoneReason.USER, 1L, ByteArray(129) { 1 }),
        )
        for (frame in tooMuch) {
            assertFailsWith<IllegalArgumentException>("type ${frame.typeCode} was encoded") { SwarmFrameCodec.encode(frame) }
        }
    }
}
