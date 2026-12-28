package com.transfer.flash.server.http

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * HUB-R-007 (docs/testing/BUSINESS-RULES.md): every security decision reads `CanonicalPath.of`, so its output must be a
 * path the router would match the same way, with nothing left to decode (REV-02).
 *
 * A seeded generator joins fragments that have bypassed path checks elsewhere (dot segments plain and encoded, encoded
 * separators, double encoding, overlong UTF-8, NUL, backslashes). The oracle is plain string checks on the output.
 *
 * One behaviour is characterised, not approved (A-3 in BUSINESS-RULES.md): `%3F` and `%23` decode to a literal `?` or
 * `#` inside a segment, and a second `of` call then cuts the path there, so the output is not a fixed point for those
 * inputs. The fixed-point property is asserted for every other output.
 *
 * Written 2026-12-10 without a build (TQ Stage 4). Status WRITTEN until it has run and been mutation-checked
 * (mutations: let `..` through as a segment; drop `"%2f" in lower`).
 */
class CanonicalPathPropertyTest {

    private val fragments = listOf(
        "/", "//", "/.", "/..", "/a", "/api", "/v1", "/admin", "/%61pi", "/%2e", "/%2E%2e", "/.%2e", "/%2f", "/a%2Fb",
        "/%5c", "/%00", "/%25", "/%2561", "/%zz", "/%4", "/%c0%af", "/%c3%a9", "/é", "?x=1", "#frag", "\\", "/\n",
        "/%3f", "/%23", "/~user", "/a.b", "/...",
    )

    private fun hostilePath(random: Random): String = buildString {
        if (random.nextInt(10) > 0) append('/')
        repeat(random.nextInt(1, 7)) { append(fragments[random.nextInt(fragments.size)]) }
    }

    @Test
    fun `a canonical path is a fixed point and never holds a dot segment, an empty segment or an escape`() {
        val random = Random(20261210L)
        repeat(3_000) {
            val input = hostilePath(random)

            val out = CanonicalPath.of(input) ?: return@repeat

            assertTrue(out.startsWith("/"), "not absolute: $out from $input")
            assertFalse('%' in out, "an escape survived: $out from $input")
            assertFalse(out.any { it == '\\' || it.code < 0x20 || it.code == 0x7F }, "control or backslash: $out from $input")
            if (out != "/") {
                val segments = out.removePrefix("/").split('/')
                assertFalse(segments.any { it.isEmpty() }, "empty segment: $out from $input")
                assertFalse(segments.any { it == "." || it == ".." }, "dot segment: $out from $input")
            }
            if ('?' !in out && '#' !in out) {
                assertEquals(out, CanonicalPath.of(out), "not a fixed point: $out from $input")
            }
        }
    }

    @Test
    fun `any parent segment, plain or encoded, is refused`() {
        val random = Random(20261211L)
        val parents = listOf("..", "%2e%2e", "%2E%2E", ".%2e", "%2e.")
        repeat(1_000) {
            val prefix = hostilePath(random).substringBefore('?').substringBefore('#').trimEnd('/')
            val input = "$prefix/${parents[random.nextInt(parents.size)]}/admin"

            assertNull(CanonicalPath.of(input), "accepted $input")
        }
    }

    @Test
    fun `an encoded question mark becomes part of the segment_characterised`() {
        // Characterised (A-3): today "/a%3fb" is accepted as "/a?b". Whether it should be refused like %2f is the owner's call.
        assertEquals("/a?b", CanonicalPath.of("/a%3fb"))
        assertEquals("/a", CanonicalPath.of(CanonicalPath.of("/a%3fb")!!))
    }
}
