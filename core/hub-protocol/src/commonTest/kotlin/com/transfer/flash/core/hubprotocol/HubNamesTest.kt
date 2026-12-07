@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.hubprotocol

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class HubNamesTest {

    @Test
    fun emptyAndBlankReturnNull() {
        assertNull(HubNames.clean(""))
        assertNull(HubNames.clean("   "))
        assertNull(HubNames.clean("\u00A0\u2003\u3000"))
    }

    @Test
    fun controlOnlyReturnsNullAndControlCharsAreStripped() {
        assertNull(HubNames.clean("\u0000"))
        assertNull(HubNames.clean("\n\r\t"))
        assertNull(HubNames.clean("\u007F\u0080\u0085\u009F"))
        assertNull(HubNames.clean("  \u0000 \t \u009F "))

        assertEquals("Alice", HubNames.clean("Al\u0000ice\u007F\u0085"))
        assertEquals("AliceBob", HubNames.clean("Alice\n\r\tBob"))
        assertEquals("Alice Bob", HubNames.clean("Alice \n Bob"))
    }

    @Test
    fun zeroWidthAndBidiOnlyReturnNullAndAreStrippedFromNames() {
        assertNull(HubNames.clean("\u200B\u200C\u200D\u200E\u200F\u2060\uFEFF"))
        assertNull(HubNames.clean("\u202A\u202B\u202C\u202D\u202E"))
        assertNull(HubNames.clean("\u2066\u2067\u2068\u2069"))

        assertEquals("photo_fdp.exe", HubNames.clean("photo_\u202Efdp.exe\u202C"))
        assertEquals("Alice", HubNames.clean("\u200B\u200CAl\u2060ice\uFEFF\u2066\u2069"))
    }

    @Test
    fun whitespaceRunsCollapseToSingleAsciiSpaceAndTrim() {
        assertEquals("Alice Bob", HubNames.clean("   Alice   \u00A0\u2003\u3000  Bob   "))
        assertEquals("A B C", HubNames.clean(" A   B\u202FC "))
    }

    @Test
    fun combiningMarksComposeToNfc() {
        assertEquals("\u00E9", HubNames.clean("e\u0301"))
        assertEquals("\u00E9", HubNames.clean("e\u200B\u0301"))
        assertEquals("\u00E9", HubNames.clean("e\u200D\u0301"))
        assertEquals("Caf\u00E9", HubNames.clean("Cafe\u0301"))
    }

    @Test
    fun truncatesAt128CodePointsNot129AndTrimsTrailingSpaceAtBoundary() {
        val exact128 = "a".repeat(HubContract.MAX_NAME_LENGTH)
        val over129 = "a".repeat(HubContract.MAX_NAME_LENGTH + 1)
        assertEquals(exact128, HubNames.clean(exact128))
        assertEquals(exact128, HubNames.clean(over129))

        val spaceAt128 = "a".repeat(HubContract.MAX_NAME_LENGTH - 1) + " b"
        val cleanedSpaceBoundary = HubNames.clean(spaceAt128)
        assertEquals("a".repeat(HubContract.MAX_NAME_LENGTH - 1), cleanedSpaceBoundary)
        assertEquals(cleanedSpaceBoundary, HubNames.clean(cleanedSpaceBoundary!!))
    }

    @Test
    fun surrogatePairAtCutPoint128IsNeverSplit() {
        val emoji = "\uD83D\uDE00" // U+1F600 (1 code point, 2 UTF-16 units)
        val exact128WithSurrogateAtEnd = "a".repeat(HubContract.MAX_NAME_LENGTH - 1) + emoji
        val cleanedExact = HubNames.clean(exact128WithSurrogateAtEnd)
        assertEquals(exact128WithSurrogateAtEnd, cleanedExact)
        assertEquals(HubContract.MAX_NAME_LENGTH, countCodePoints(cleanedExact!!))

        val over129WithSurrogateAt129 = "a".repeat(HubContract.MAX_NAME_LENGTH) + emoji
        assertEquals("a".repeat(HubContract.MAX_NAME_LENGTH), HubNames.clean(over129WithSurrogateAt129))

        val manyEmojis = emoji.repeat(HubContract.MAX_NAME_LENGTH + 5)
        val cleanedEmojis = HubNames.clean(manyEmojis)
        assertEquals(emoji.repeat(HubContract.MAX_NAME_LENGTH), cleanedEmojis)
        assertEquals(HubContract.MAX_NAME_LENGTH, countCodePoints(cleanedEmojis!!))

        // Unpaired surrogates are stripped rather than crashing or surviving as invalid UTF-16.
        assertEquals("Alice", HubNames.clean("Alice\uD83D"))
        assertNull(HubNames.clean("\uD83D"))
        assertNull(HubNames.clean("\uDE00"))
    }

    @Test
    fun rtlNamesPreserveTextWhileRemovingBidiOverrides() {
        assertEquals("\u05D0\u05DC\u05D9\u05E1 \u05D3\u05D5\u05D3", HubNames.clean("\u200E\u05D0\u05DC\u05D9\u05E1 \u202E\u05D3\u05D5\u05D3\u202C\u200F"))
        assertEquals("\u0633\u0627\u0631\u0629", HubNames.clean("\u2067\u0633\u0627\u0631\u0629\u2069"))
    }

    @Test
    fun zwjKeptBetweenEmojiAndStrippedElsewhere() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66"
        assertEquals(family, HubNames.clean(family))

        val rainbowFlag = "\uD83C\uDFF3\uFE0F\u200D\uD83C\uDF08"
        assertEquals(rainbowFlag, HubNames.clean(rainbowFlag))

        assertEquals("ab", HubNames.clean("a\u200Db"))
        assertEquals("\uD83D\uDC68", HubNames.clean("\uD83D\uDC68\u200D"))
        assertEquals("\uD83D\uDC68", HubNames.clean("\u200D\uD83D\uDC68"))
        assertEquals("\uD83D\uDC68 \uD83D\uDC69", HubNames.clean("\uD83D\uDC68\u200D \uD83D\uDC69"))
        assertEquals("\uD83D\uDC68\u200D\uD83D\uDC69", HubNames.clean("\uD83D\uDC68\u200D\u200D\uD83D\uDC69"))

        // If truncation at 128 code points lands directly on U+200D, drop the trailing joiner so output stays idempotent.
        val man = "\uD83D\uDC68"
        val woman = "\uD83D\uDC69"
        val sequenceEndingWithZwjAt128 = "$man\u200D$woman".repeat(42) + "$man\u200D$woman" // 129 code points: idx 127 is \u200D
        val cleaned = HubNames.clean(sequenceEndingWithZwjAt128)!!
        assertFalse(cleaned.endsWith("\u200D"))
        assertEquals(HubContract.MAX_NAME_LENGTH - 1, countCodePoints(cleaned))
        assertEquals(cleaned, HubNames.clean(cleaned))
    }

    @Test
    fun oneMillionCharInputsFinishWellUnder100Ms() {
        val millionAs = "a".repeat(1_000_000)
        val m1 = TimeSource.Monotonic.markNow()
        val r1 = HubNames.clean(millionAs)
        val elapsed1 = m1.elapsedNow()
        assertEquals("a".repeat(HubContract.MAX_NAME_LENGTH), r1)
        assertTrue(elapsed1.inWholeMilliseconds < 100L, "1M 'a' took ${elapsed1.inWholeMilliseconds} ms")

        val millionLeadingNulls = "\u0000".repeat(999_990) + "Alice"
        val m2 = TimeSource.Monotonic.markNow()
        val r2 = HubNames.clean(millionLeadingNulls)
        val elapsed2 = m2.elapsedNow()
        assertEquals("Alice", r2)
        assertTrue(elapsed2.inWholeMilliseconds < 250L, "1M nulls + Alice took ${elapsed2.inWholeMilliseconds} ms")

        val millionNulls = "\u0000".repeat(1_000_000)
        val m3 = TimeSource.Monotonic.markNow()
        val r3 = HubNames.clean(millionNulls)
        val elapsed3 = m3.elapsedNow()
        assertNull(r3)
        assertTrue(elapsed3.inWholeMilliseconds < 250L, "1M nulls took ${elapsed3.inWholeMilliseconds} ms")
    }

    @Test
    fun propertyLoop1000RandomInputsNeverThrowsBoundedNoBannedIdempotent() {
        val random = Random(20261203)
        val alphabet = listOf(
            "a", "e", "Z", " ", "\u00A0", "\u3000", "\n", "\t", "\u0000", "\u007F", "\u0085",
            "\u0301", "\u0308", "\u05D0", "\u0633", "\u200B", "\u200C", "\u200D", "\u200E",
            "\u200F", "\u202A", "\u202E", "\u2060", "\u2066", "\u2069", "\uFEFF", "\uFE0F",
            "\uD83D", "\uDE00", "\uD83D\uDE00", "\uD83D\uDC68", "\uD83D\uDC69", "\uD83C\uDF08",
        )

        repeat(1_000) { iteration ->
            val length = random.nextInt(0, 300)
            val raw = buildString(length * 2) {
                repeat(length) {
                    append(alphabet[random.nextInt(alphabet.size)])
                }
            }
            val cleaned = HubNames.clean(raw)
            if (cleaned != null) {
                assertTrue(cleaned.isNotEmpty(), "iteration $iteration produced empty non-null string")
                val cpCount = countCodePoints(cleaned)
                assertTrue(cpCount <= HubContract.MAX_NAME_LENGTH, "iteration $iteration had $cpCount code points")
                assertFalse(cleaned.startsWith(' '), "iteration $iteration started with space")
                assertFalse(cleaned.endsWith(' '), "iteration $iteration ended with space")
                assertFalse(cleaned.contains("  "), "iteration $iteration had double space")
                assertFalse(cleaned.endsWith("\u200D"), "iteration $iteration ended with ZWJ")
                assertNoBannedCodePoints(cleaned, iteration)
                assertEquals(cleaned, HubNames.clean(cleaned), "iteration $iteration not idempotent")
            }
        }
    }

    private fun countCodePoints(s: String): Int {
        var count = 0
        var i = 0
        while (i < s.length) {
            val c1 = s[i]
            val step = if (c1.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) 2 else 1
            count++
            i += step
        }
        return count
    }

    private fun assertNoBannedCodePoints(s: String, iteration: Int) {
        var i = 0
        while (i < s.length) {
            val c1 = s[i]
            val cp: Int
            val step: Int
            if (c1.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                cp = 0x10000 + ((c1.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00)
                step = 2
            } else {
                cp = c1.code
                step = 1
            }
            assertFalse(cp < 0x20, "iteration $iteration has control <0x20: $cp")
            assertFalse(cp == 0x7F, "iteration $iteration has 0x7F")
            assertFalse(cp in 0x80..0x9F, "iteration $iteration has C1 control: $cp")
            assertFalse(cp in 0x202A..0x202E, "iteration $iteration has bidi override: $cp")
            assertFalse(cp in 0x2066..0x2069, "iteration $iteration has bidi isolate: $cp")
            assertFalse(cp == 0x200B || cp == 0x200C || cp == 0x200E || cp == 0x200F, "iteration $iteration has zero-width: $cp")
            assertFalse(cp == 0x2060 || cp == 0xFEFF, "iteration $iteration has format char: $cp")
            assertFalse(cp in 0xD800..0xDFFF, "iteration $iteration has unpaired surrogate: $cp")
            i += step
        }
    }
}
