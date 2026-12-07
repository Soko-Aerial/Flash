package com.transfer.flash.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Task 7a: `.flashtheme` parsing must be strict and must never throw on arbitrary input. */
class FlashThemePresetCodecTest {

    private val sunset = FlashThemePreset(
        name = "Sunset",
        light = FlashThemeAccent(Color(0xFFE8950A), Color(0xFF0D9488)),
        dark = FlashThemeAccent(Color(0xFFFFB84D), Color(0xFF4ECCBE)),
    )

    private val valid =
        """{"format":"flashtheme","version":1,"name":"Sunset",""" +
            """"light":{"accent":"#E8950A","accentSecondary":"#0D9488"},""" +
            """"dark":{"accent":"#FFB84D","accentSecondary":"#4ECCBE"}}"""

    @Test
    fun `encode then decode round trips a light and dark pair`() {
        val encoded = FlashThemePresetCodec.encode(sunset)
        assertEquals(sunset, FlashThemePresetCodec.decode(encoded))
        assertEquals(sunset, FlashThemePresetCodec.decode(valid))
        assertEquals(FlashThemePresetCodec.FORMAT, "flashtheme")
        assertEquals(FlashThemePresetCodec.VERSION, 1)
    }

    @Test
    fun `decode rejects an unknown version`() {
        assertNull(FlashThemePresetCodec.decode(valid.replace("\"version\":1", "\"version\":2")))
        // The wire carries a number, not a string.
        assertNull(FlashThemePresetCodec.decode(valid.replace("\"version\":1", "\"version\":\"1\"")))
        assertNull(FlashThemePresetCodec.decode(valid.replace("\"version\":1,", "")))
    }

    @Test
    fun `decode rejects a missing role or variant`() {
        assertNull(
            FlashThemePresetCodec.decode(
                """{"format":"flashtheme","version":1,"name":"X","dark":{"accent":"#FF0000"}}""",
            ),
        )
        assertNull(
            FlashThemePresetCodec.decode(
                """{"format":"flashtheme","version":1,"name":"X","light":{"accent":"#FF0000"}}""",
            ),
        )
        assertNull(
            FlashThemePresetCodec.decode(
                """{"format":"flashtheme","version":1,"name":"X","light":{},"dark":{"accent":"#00FF00"}}""",
            ),
        )
        assertNull(
            FlashThemePresetCodec.decode(
                """{"format":"flashtheme","version":1,"name":"X","light":{"accent":"#FF0000"},"dark":{}}""",
            ),
        )
        assertNull(FlashThemePresetCodec.decode("""{"version":1,"name":"X"}"""))
    }

    @Test
    fun `decode rejects malformed hex, alpha hex and named colours`() {
        val badColours = listOf(
            "#GGGGGG",
            "#80FF0000",
            "#FFF",
            "#FF00000",
            "red",
            "FF0000",
            "#FF 000",
            "#",
        )
        for (bad in badColours) {
            val document = valid.replace("#E8950A", bad)
            assertNull(FlashThemePresetCodec.decode(document), "colour '$bad' must be rejected")
        }
    }

    @Test
    fun `decode rejects a control character or an overlong name`() {
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sun\u0001set")))
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "N".repeat(FlashThemePresetCodec.MAX_NAME_CHARS + 1))))
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "")))
        // Bidi overrides/isolates and zero-width characters could reorder or hide what the chip says.
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sun\u202Eset")))
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sun\u2066set\u2069")))
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sun\u200Bset")))
        // Exactly the cap is accepted.
        val atCap = valid.replace("Sunset", "N".repeat(FlashThemePresetCodec.MAX_NAME_CHARS))
        assertNotNull(FlashThemePresetCodec.decode(atCap))
    }

    @Test
    fun `decode rejects blank, padded and separator names`() {
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "   ")), "whitespace-only")
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", " Sunset")), "leading space")
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sunset ")), "trailing space")
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sun\u2028set")), "line separator")
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sun\u2029set")), "paragraph separator")
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sun\u00ADset")), "soft hyphen")
        assertNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sun\u200Bset")), "zero width")
        // A single internal space is still a perfectly good name.
        assertNotNull(FlashThemePresetCodec.decode(valid.replace("Sunset", "Sunset Glow")))
    }

    @Test
    fun `decode rejects a file over the size cap`() {
        val oversized = valid.replace(
            "\"name\":\"Sunset\"",
            "\"name\":\"Sunset\",\"padding\":\"" + "x".repeat(FlashThemePresetCodec.MAX_BYTES) + "\"",
        )
        assertNull(FlashThemePresetCodec.decode(oversized))
    }

    @Test
    fun `decode returns null instead of throwing for arbitrary garbage`() {
        val garbage = listOf(
            "",
            " ",
            "{}",
            "[]",
            "null",
            "not json",
            "{",
            valid.dropLast(1),
            "\u0000",
        )
        garbage.forEach { assertNull(FlashThemePresetCodec.decode(it), it) }

        val random = Random(7)
        val alphabet = listOf('{', '}', '[', ']', '"', ':', ',', 'x', '0', ' ', '\\')
        repeat(100) {
            val index = random.nextInt(valid.length)
            val replacement = alphabet[random.nextInt(alphabet.size)]
            val mutated = valid.substring(0, index) + replacement + valid.substring(index + 1)
            // Must never throw. A mutant that is still valid JSON may legitimately decode.
            FlashThemePresetCodec.decode(mutated)
        }
    }

    @Test
    fun `unknown keys are ignored for forward compatibility`() {
        val withExtras = valid
            .replace("\"format\"", "\"author\":\"someone\",\"format\"")
            .replace("\"accentSecondary\":\"#0D9488\"", "\"accentSecondary\":\"#0D9488\",\"note\":\"warm\"")
        assertEquals(sunset, FlashThemePresetCodec.decode(withExtras))
    }

    @Test
    fun `accentSecondary is optional and defaults to the accent`() {
        val minimal =
            """{"format":"flashtheme","version":1,"name":"Mono",""" +
                """"light":{"accent":"#0D9488"},"dark":{"accent":"#4ECCBE"}}"""
        val decoded = assertNotNull(FlashThemePresetCodec.decode(minimal))
        assertEquals(decoded.light.accent, decoded.light.accentSecondary)
        assertEquals(decoded.dark.accent, decoded.dark.accentSecondary)
    }

    @Test
    fun `encodeSelection round trips null as empty`() {
        assertEquals("", FlashThemePresetCodec.encodeSelection(null))
        assertNull(FlashThemePresetCodec.decodeSelection(""))
        assertNull(FlashThemePresetCodec.decodeSelection("   "))
        assertEquals(sunset, FlashThemePresetCodec.decodeSelection(FlashThemePresetCodec.encodeSelection(sunset)))
    }
}
