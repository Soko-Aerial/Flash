package com.transfer.flash.core.hubprotocol

import com.transfer.flash.core.common.annotation.FlashInternalApi

/**
 * Shared device display-name cleaner used by the Hub, Android, and desktop clients (D3).
 *
 * Applies, in order:
 * 1. Bounded single-pass prefix scan removing control characters (`< 0x20`, `0x7F`, `0x80..0x9F`),
 *    bidi overrides/isolates (`U+202A..202E`, `U+2066..2069`), zero-width/format characters
 *    (`U+200B`, `U+200E`, `U+200F`, `U+2060`, `U+FEFF`), and unpaired UTF-16 surrogates. `U+200C` (ZWNJ) is kept
 *    only between two letters (or a letter and a mark) of the Arabic-script and Indic blocks, where it is part of the
 *    spelling; anywhere else, Latin included, it is an invisible character and is removed (SCH-05, review 2026-12-17),
 *    while collapsing whitespace runs to a single ASCII space (`' '`).
 * 2. Unicode NFC normalisation (`Normalizer.Form.NFC`).
 * 3. `U+200D` (ZWJ, Q2) filtering: retained **only** when immediately joining two emoji code points
 *    (allowing a trailing `U+FE0F` variation selector on the left emoji, e.g. `🏳️‍🌈`), and stripped
 *    everywhere else (with NFC and whitespace collapsing re-applied if any `U+200D` was removed).
 *    Limitation: ZWJ sequences using non-emoji scripts (e.g. Indic/Arabic joining) or emoji outside
 *    the standard Unicode symbol/pictograph blocks have `U+200D` stripped.
 * 4. Truncation to [HubContract.MAX_NAME_LENGTH] Unicode code points (never splitting a UTF-16
 *    surrogate pair), followed by dropping any trailing `' '` or `U+200D` so the result is always
 *    idempotent (`clean(clean(x)) == clean(x)`).
 * 5. Returns `null` if the cleaned result is empty.
 */
@FlashInternalApi
public object HubNames {

    private const val PRE_SCAN_MAX_CODE_POINTS: Int = HubContract.MAX_NAME_LENGTH * 4

    private const val CP_ZWSP: Int = 0x200B
    private const val CP_ZWNJ: Int = 0x200C
    private const val CP_ZWJ: Int = 0x200D
    private const val CP_LRM: Int = 0x200E
    private const val CP_RLM: Int = 0x200F
    private const val CP_WORD_JOINER: Int = 0x2060
    private const val CP_BOM: Int = 0xFEFF
    private const val CP_VS16: Int = 0xFE0F

    /**
     * Cleans [raw] into a display name of at most [HubContract.MAX_NAME_LENGTH] Unicode code points,
     * or returns `null` if nothing printable remains.
     */
    /**
     * Unicode code points in [text]: a surrogate pair counts once, a lone surrogate counts as one. The unit of every
     * name and note limit on the wire, so the app and the hub count the same way.
     */
    public fun codePointCount(text: String): Int {
        var n = 0
        var i = 0
        while (i < text.length) {
            i += if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
            n++
        }
        return n
    }

    public fun clean(raw: String): String? {
        if (raw.isEmpty()) return null

        val preFiltered = preFilterBounded(raw)
        if (preFiltered.isEmpty()) return null

        val nfc = normalizeNfc(preFiltered)
        val (zwjFiltered, strippedAnyZwj) = filterZwj(nfc)
        if (zwjFiltered.isEmpty()) return null

        val normalized = if (strippedAnyZwj) {
            collapseWhitespaceAndTrim(normalizeNfc(zwjFiltered))
        } else {
            zwjFiltered
        }
        if (normalized.isEmpty()) return null

        val truncated = truncateAndTrim(normalized, HubContract.MAX_NAME_LENGTH)
        return truncated.ifEmpty { null }
    }

    private fun preFilterBounded(raw: String): String {
        val sb = StringBuilder(minOf(raw.length, PRE_SCAN_MAX_CODE_POINTS * 2))
        var prevWasSpace = false
        var prevCp = -1
        var prevPrevCp = -1
        var keptNonZwj = 0

        var i = 0
        while (i < raw.length) {
            val c1 = raw[i]
            val cp: Int
            val step: Int
            if (c1.isHighSurrogate() && i + 1 < raw.length && raw[i + 1].isLowSurrogate()) {
                cp = 0x10000 + ((c1.code - 0xD800) shl 10) + (raw[i + 1].code - 0xDC00)
                step = 2
            } else {
                cp = c1.code
                step = 1
            }
            i += step

            if (cp == CP_ZWNJ) {
                // SCH-05: the raw next code point decides; a letter is never stripped, so a second pass decides the same.
                val next = if (i < raw.length) raw[i] else null
                if (next != null && isZwnjScript(prevCp) && isZwnjScript(next.code)) {
                    sb.appendCodePointCompat(cp)
                    prevPrevCp = prevCp
                    prevCp = cp
                    prevWasSpace = false
                    keptNonZwj++
                    if (keptNonZwj >= PRE_SCAN_MAX_CODE_POINTS) break
                }
                continue
            }

            if (isStrippedAlways(cp)) continue

            if (cp == CP_ZWJ) {
                if (isValidLeftOfZwj(prevCp, prevPrevCp)) {
                    sb.appendCodePointCompat(cp)
                    prevPrevCp = prevCp
                    prevCp = cp
                    prevWasSpace = false
                }
                continue
            }

            if (cp <= 0xFFFF && cp.toChar().isWhitespace()) {
                if (sb.isNotEmpty() && !prevWasSpace) {
                    sb.append(' ')
                    prevPrevCp = prevCp
                    prevCp = ' '.code
                    prevWasSpace = true
                    keptNonZwj++
                    if (keptNonZwj >= PRE_SCAN_MAX_CODE_POINTS) break
                }
                continue
            }

            sb.appendCodePointCompat(cp)
            prevPrevCp = prevCp
            prevCp = cp
            prevWasSpace = false
            keptNonZwj++
            if (keptNonZwj >= PRE_SCAN_MAX_CODE_POINTS) break
        }

        if (sb.isEmpty()) return ""
        if (sb[sb.length - 1] == ' ') {
            sb.setLength(sb.length - 1)
        }
        return sb.toString()
    }

    private fun filterZwj(s: String): Pair<String, Boolean> {
        if (s.indexOf('\u200D') < 0) return s to false

        val cps = IntArray(s.length)
        var len = 0
        var i = 0
        while (i < s.length) {
            val c1 = s[i]
            if (c1.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                cps[len++] = 0x10000 + ((c1.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00)
                i += 2
            } else {
                cps[len++] = c1.code
                i += 1
            }
        }

        val out = StringBuilder(s.length)
        var stripped = false
        var lastKept = -1
        var prevLastKept = -1
        for (idx in 0 until len) {
            val cp = cps[idx]
            if (cp == CP_ZWJ) {
                val okLeft = isValidLeftOfZwj(lastKept, prevLastKept)
                val okRight = idx + 1 < len && isEmojiCodePoint(cps[idx + 1])
                if (okLeft && okRight) {
                    out.appendCodePointCompat(cp)
                    prevLastKept = lastKept
                    lastKept = cp
                } else {
                    stripped = true
                }
            } else {
                out.appendCodePointCompat(cp)
                prevLastKept = lastKept
                lastKept = cp
            }
        }
        return out.toString() to stripped
    }

    private fun collapseWhitespaceAndTrim(s: String): String {
        val sb = StringBuilder(s.length)
        var prevWasSpace = false
        var i = 0
        while (i < s.length) {
            val c1 = s[i]
            if (c1.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                sb.append(c1).append(s[i + 1])
                prevWasSpace = false
                i += 2
            } else {
                if (c1.isWhitespace()) {
                    if (sb.isNotEmpty() && !prevWasSpace) {
                        sb.append(' ')
                        prevWasSpace = true
                    }
                } else {
                    sb.append(c1)
                    prevWasSpace = false
                }
                i += 1
            }
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
            sb.setLength(sb.length - 1)
        }
        return sb.toString()
    }

    private fun truncateAndTrim(s: String, maxCodePoints: Int): String {
        var cpCount = 0
        var cutEnd = 0
        var i = 0
        while (i < s.length) {
            val c1 = s[i]
            val step = if (c1.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) 2 else 1
            cpCount++
            if (cpCount > maxCodePoints) break
            i += step
            cutEnd = i
        }
        while (cutEnd > 0) {
            val tail = s[cutEnd - 1]
            if (tail == ' ' || tail == '\u200D' || tail == '\u200C') {
                cutEnd--
            } else {
                break
            }
        }
        return s.substring(0, cutEnd)
    }

    /**
     * A letter or mark of a script that spells with ZWNJ: Arabic, Syriac-adjacent Arabic supplements and presentation
     * forms, and the Indic blocks Devanagari to Sinhala (SCH-05).
     */
    private fun isZwnjScript(cp: Int): Boolean {
        val inBlock = cp in 0x0600..0x06FF || cp in 0x0750..0x077F || cp in 0x08A0..0x08FF ||
            cp in 0xFB50..0xFDFF || cp in 0xFE70..0xFEFC || cp in 0x0900..0x0DFF
        if (!inBlock) return false
        val c = cp.toChar()
        return c.isLetter() || c.category == CharCategory.NON_SPACING_MARK || c.category == CharCategory.COMBINING_SPACING_MARK
    }

    private fun isStrippedAlways(cp: Int): Boolean =
        cp < 0x20 ||
            cp == 0x7F ||
            cp in 0x80..0x9F ||
            cp in 0x202A..0x202E ||
            cp in 0x2066..0x2069 ||
            cp == CP_ZWSP ||
            cp == CP_ZWNJ ||
            cp == CP_LRM ||
            cp == CP_RLM ||
            cp == CP_WORD_JOINER ||
            cp == CP_BOM ||
            cp in 0xD800..0xDFFF ||
            // SCH-01 (audit N8): invisible format characters and blank-rendering letters, so "Sam" and "Sam<mark>" cannot
            // be two different names that look the same, and a name cannot render blank.
            cp == 0x00AD || // soft hyphen
            cp == 0x061C || // Arabic letter mark (a bidi mark like the ones above)
            cp == 0x180E || // Mongolian vowel separator
            cp in 0x2061..0x2064 || // invisible operators
            cp in 0x206A..0x206F || // deprecated format characters
            cp in 0xFFF9..0xFFFB || // interlinear annotation
            cp in 0xE0000..0xE007F || // tag characters (invisible text)
            cp == 0x115F || cp == 0x1160 || cp == 0x3164 || cp == 0xFFA0 || // Hangul fillers
            cp == 0x2800 // braille blank

    private fun isValidLeftOfZwj(prevCp: Int, prevPrevCp: Int): Boolean =
        isEmojiCodePoint(prevCp) || (prevCp == CP_VS16 && isEmojiCodePoint(prevPrevCp))

    private fun isEmojiCodePoint(cp: Int): Boolean =
        cp in 0x2300..0x23FF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2B00..0x2BFF ||
            cp in 0x1F000..0x1FAFF

    private fun StringBuilder.appendCodePointCompat(cp: Int) {
        if (cp <= 0xFFFF) {
            append(cp.toChar())
        } else {
            val offset = cp - 0x10000
            append((0xD800 + (offset ushr 10)).toChar())
            append((0xDC00 + (offset and 0x3FF)).toChar())
        }
    }
}
