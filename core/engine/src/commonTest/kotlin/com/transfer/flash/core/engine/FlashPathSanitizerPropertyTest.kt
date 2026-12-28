package com.transfer.flash.core.engine

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * XFER-R-006 / XFER-R-007 (docs/testing/BUSINESS-RULES.md): whatever name a peer sends, the sanitized result stays inside
 * the destination and is a name Windows, Android and Linux can create.
 *
 * A seeded generator (no library: Kotest-property is a Stage 2 decision, T-1) builds hostile names from fragments that
 * have broken path handling elsewhere: parent segments, both separators, drive letters, device names, control and bidi
 * characters, lone surrogates and very long runs. The oracle is independent of the production code: literal sets and
 * plain string checks, never `FlashPathSanitizer`'s own helpers.
 *
 * Seed [SEED] is fixed so a failure names the exact input; change it only to explore, and record any new failing seed as
 * a regression example in [FlashPathSanitizerTest].
 *
 * Written 2026-12-10 without a build (TQ Stage 4). Status WRITTEN until it has run and been mutation-checked
 * (mutations: drop the `seg == ".."` skip in `sanitizeRelativePath`; drop ':' from the illegal-character class).
 */
class FlashPathSanitizerPropertyTest {

    private companion object {
        const val SEED = 20261210L
        const val CASES = 2_000
        val FRAGMENTS = listOf(
            "a", "report", "photo.jpg", ".", "..", "...", "/", "//", "\\", "\\\\", ":", "C:", "c:\\", "~",
            "CON", "con.txt", "NUL", "aux", "COM1", "lpt9.log", "CON .txt", " ", "  ", "\t", "\u0000", "\u001F", "\u007F",
            "<", ">", "|", "?", "*", "\"", "é", "名前", "\uD83D\uDE00", "\uD800", "\uDC00",
            "\u202E", "\u2066", "\u200B", "x".repeat(150), "%2e%2e", ".git", "-rf",
        )
        val RESERVED = buildSet {
            addAll(listOf("CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$", "CLOCK$"))
            for (d in 0..9) { add("COM$d"); add("LPT$d") }
        }
        val ILLEGAL = setOf('\\', '/', ':', '*', '?', '"', '<', '>', '|') + (0..0x1F).map { it.toChar() } + '\u007F'
        val BIDI = setOf('\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067', '\u2068', '\u2069')
    }

    private fun hostileName(random: Random): String {
        val parts = random.nextInt(1, 9)
        return buildString { repeat(parts) { append(FRAGMENTS[random.nextInt(FRAGMENTS.size)]) } }
    }

    private fun baseOf(segment: String): String = segment.substringBefore('.').trimEnd(' ', '.').uppercase()

    private fun checkSegment(input: String, segment: String) {
        fun bad(why: String): Nothing = fail("input ${input.debug()} gave segment ${segment.debug()}: $why")
        if (segment.isEmpty()) bad("empty segment")
        if (segment == "." || segment == "..") bad("a dot segment")
        segment.firstOrNull { it in ILLEGAL }?.let { bad("illegal character U+${it.code.toString(16)}") }
        segment.firstOrNull { it in BIDI }?.let { bad("bidi control U+${it.code.toString(16)}") }
        if (segment.endsWith('.') || segment.endsWith(' ')) bad("trailing dot or space")
        if (baseOf(segment) in RESERVED) bad("a Windows device name")
        if (segment.encodeToByteArray().size > 255) bad("longer than 255 UTF-8 bytes")
    }

    @Test
    fun `no sanitized path ever contains a parent segment or an absolute root`() {
        val random = Random(SEED)
        repeat(CASES) {
            // Given a hostile relative path from a peer
            val input = hostileName(random)

            // When it is sanitized for a folder transfer
            val out = FlashPathSanitizer.sanitizeRelativePath(input, separator = "/")

            // Then it is a non-empty relative path whose every segment is safe
            assertTrue(out.isNotEmpty(), "empty result for ${input.debug()}")
            assertFalse(out.startsWith("/"), "absolute result ${out.debug()} for ${input.debug()}")
            out.split('/').forEach { checkSegment(input, it) }
        }
    }

    @Test
    fun `a sanitized single file name is one safe segment`() {
        val random = Random(SEED + 1)
        repeat(CASES) {
            val input = hostileName(random)

            val out = FlashPathSanitizer.sanitizeFileName(input)

            assertFalse('/' in out || '\\' in out, "separator in ${out.debug()} for ${input.debug()}")
            checkSegment(input, out)
        }
    }

    @Test
    fun `sanitizing is idempotent`() {
        val random = Random(SEED + 2)
        repeat(CASES) {
            val once = FlashPathSanitizer.sanitizeRelativePath(hostileName(random))

            assertTrue(FlashPathSanitizer.sanitizeRelativePath(once) == once, "not idempotent: ${once.debug()}")
        }
    }

    private fun String.debug(): String =
        "\"" + map { c -> if (c.code < 0x20 || c.code == 0x7F || c.isSurrogate() || c in BIDI) "\\u" + c.code.toString(16).padStart(4, '0') else "$c" }
            .joinToString("") + "\""
}
