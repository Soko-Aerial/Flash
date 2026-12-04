package com.transfer.flash.ui.chat

/**
 * Pure extended-grapheme emoji detector for jumbo emoji-only messages (B3, D4, ADR-388).
 *
 * Counts 1..3 standalone emoji clusters when [text] contains zero non-emoji text (ASCII letters,
 * digits, `#`, `*`, plain punctuation/symbols, lone ZWJ, or lone regional indicators all return null).
 */
object FlashEmojiOnly {

    const val MAX_JUMBO_COUNT: Int = 3

    /**
     * Returns the 1..3 emoji count only when [emojiCount] is non-null and the message has no reply,
     * attachments, call event, active search highlight, or ultra-low tier restriction (B3, D4, D9).
     * (Flash messages currently have no `forwardedFrom` field; forwards will be excluded when added.)
     */
    fun eligibleCount(
        emojiCount: Int?,
        hasReply: Boolean,
        hasAttachments: Boolean,
        hasCallEvent: Boolean,
        hasSearchQuery: Boolean,
        ultraLowUi: Boolean,
    ): Int? {
        if (ultraLowUi || hasReply || hasAttachments || hasCallEvent || hasSearchQuery) return null
        return emojiCount?.takeIf { it in 1..MAX_JUMBO_COUNT }
    }

    /**
     * Returns 1..[MAX_JUMBO_COUNT] when trimmed [text] consists exclusively of 1 to 3 valid emoji
     * clusters (separated at most by spaces/tabs/newlines), or `null` otherwise.
     */
    fun count(text: String): Int? {
        if (text.isEmpty()) return null
        var i = 0
        val len = text.length
        var emojiCount = 0

        while (i < len) {
            val cp = codePointAtSafe(text, i) ?: return null
            if (isAllowedWhitespace(cp)) {
                i += charCount(cp)
                continue
            }

            val nextIndex = consumeEmojiCluster(text, i, len) ?: return null
            emojiCount++
            if (emojiCount > MAX_JUMBO_COUNT) return null
            i = nextIndex
        }

        return emojiCount.takeIf { it in 1..MAX_JUMBO_COUNT }
    }

    /**
     * Parses a single emoji cluster starting at UTF-16 offset [start], returning the exclusive end
     * index after the full cluster, or `null` if [start] does not begin a valid emoji cluster.
     */
    private fun consumeEmojiCluster(text: String, start: Int, len: Int): Int? {
        val first = codePointAtSafe(text, start) ?: return null
        val firstLen = charCount(first)

        // Case 1: Flag pair of exactly two Regional Indicator symbols (U+1F1E6..U+1F1FF).
        if (isRegionalIndicator(first)) {
            val secondIdx = start + firstLen
            if (secondIdx >= len) return null // Lone regional indicator -> not a flag.
            val second = codePointAtSafe(text, secondIdx) ?: return null
            if (!isRegionalIndicator(second)) return null
            return secondIdx + charCount(second)
        }

        // Case 2: Keycap sequence: [0-9#*] + optional FE0F + U+20E3.
        if (isKeycapBase(first)) {
            var idx = start + firstLen
            if (idx < len && codePointAtSafe(text, idx) == VS16) {
                idx += 1
            }
            if (idx < len && codePointAtSafe(text, idx) == COMBINING_ENCLOSING_KEYCAP) {
                return idx + 1
            }
            return null
        }

        // Case 3: Single base emoji (+ optional skin tone / VS16 / tag seq) and optional ZWJ chain.
        var idx = consumeSimpleEmojiAtom(text, start, len) ?: return null
        while (idx < len && codePointAtSafe(text, idx) == ZWJ) {
            val afterZwj = idx + 1
            if (afterZwj >= len) return null // Trailing or double ZWJ is invalid.
            idx = consumeSimpleEmojiAtom(text, afterZwj, len) ?: return null
        }
        return idx
    }

    private fun consumeSimpleEmojiAtom(text: String, start: Int, len: Int): Int? {
        val base = codePointAtSafe(text, start) ?: return null
        var idx = start + charCount(base)

        val defaultEmoji = isEmojiPresentation(base)
        val needsVs16 = !defaultEmoji && isTextDefaultEmojiRequiringVs16(base)
        if (!defaultEmoji && !needsVs16) return null

        var sawVs16 = false
        var sawModifier = false
        while (idx < len) {
            val next = codePointAtSafe(text, idx) ?: return null
            when {
                next == VS16 -> {
                    if (sawVs16) return null
                    sawVs16 = true
                    idx += 1
                }
                isSkinToneModifier(next) -> {
                    if (sawModifier) return null
                    sawModifier = true
                    idx += charCount(next)
                }
                base == BLACK_FLAG && isTagChar(next) -> {
                    // Tag sequence under waving black flag (subdivision flags, terminated by U+E007F).
                    var tIdx = idx
                    var closed = false
                    while (tIdx < len) {
                        val tagCp = codePointAtSafe(text, tIdx) ?: return null
                        tIdx += charCount(tagCp)
                        if (tagCp == CANCEL_TAG) {
                            closed = true
                            break
                        }
                        if (!isTagChar(tagCp)) return null
                    }
                    if (!closed) return null
                    idx = tIdx
                    return idx
                }
                else -> break
            }
        }

        // Note: a few sequences (e.g. "❤️" or ZWJ hearts/symbols with FE0F) require VS16 when the
        // base itself has default text presentation; if caller wrote bare text-presentation char like
        // '✓' or '→' without FE0F, treat it as plain text. Exception: key ZWJ join targets U+2764
        // (heavy black heart) in "👩‍❤️‍👨" sometimes omit FE0F after ZWJ depending on normalization, so only
        // require FE0F when standalone (handled cleanly here because we check needsVs16 -> sawVs16 ||
        // preceded/followed by ZWJ? Require FE0F unless inside ZWJ heart U+2764!).
        if (needsVs16 && !sawVs16) {
            val followedByZwj = idx < len && codePointAtSafe(text, idx) == ZWJ
            val precededByZwj = start > 0 && text[start - 1].code == ZWJ
            if (!(base == HEAVY_HEART && (followedByZwj || precededByZwj))) {
                return null
            }
        }
        return idx
    }

    private fun codePointAtSafe(text: String, index: Int): Int? {
        val c1 = text[index]
        if (c1.isHighSurrogate()) {
            if (index + 1 >= text.length) return null
            val c2 = text[index + 1]
            if (!c2.isLowSurrogate()) return null
            return 0x10000 + ((c1.code - 0xD800) shl 10) + (c2.code - 0xDC00)
        }
        if (c1.isLowSurrogate()) return null
        return c1.code
    }

    private fun charCount(codePoint: Int): Int = if (codePoint >= 0x10000) 2 else 1

    private fun isAllowedWhitespace(cp: Int): Boolean =
        cp == 0x20 || cp == 0x09 || cp == 0x0A || cp == 0x0D || cp == 0xA0

    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

    private fun isSkinToneModifier(cp: Int): Boolean = cp in 0x1F3FB..0x1F3FF

    private fun isTagChar(cp: Int): Boolean = cp in 0xE0020..0xE007E

    private fun isKeycapBase(cp: Int): Boolean =
        cp in '0'.code..'9'.code || cp == '#'.code || cp == '*'.code

    private fun isEmojiPresentation(cp: Int): Boolean = when {
        cp in 0x1F300..0x1FAFF -> !isRegionalIndicator(cp) && !isSkinToneModifier(cp)
        cp == 0x1F004 || cp == 0x1F0CF || cp == 0x1F18E || cp in 0x1F191..0x1F19A -> true
        cp == 0x1F201 || cp == 0x1F21A || cp == 0x1F22F || cp in 0x1F232..0x1F236 ||
            cp in 0x1F238..0x1F23A || cp in 0x1F250..0x1F251 -> true
        cp == 0x231A || cp == 0x231B || cp in 0x23E9..0x23EC || cp == 0x23F0 || cp == 0x23F3 -> true
        cp == 0x25FD || cp == 0x25FE -> true
        cp == 0x2614 || cp == 0x2615 || cp in 0x2648..0x2653 || cp == 0x267F || cp == 0x2693 ||
            cp == 0x26A1 || cp == 0x26AA || cp == 0x26AB || cp == 0x26BD || cp == 0x26BE ||
            cp == 0x26C4 || cp == 0x26C5 || cp == 0x26CE || cp == 0x26D4 || cp == 0x26EA ||
            cp == 0x26F2 || cp == 0x26F3 || cp == 0x26F5 || cp == 0x26FA || cp == 0x26FD -> true
        cp == 0x2705 || cp == 0x270A || cp == 0x270B || cp == 0x2728 || cp == 0x274C ||
            cp == 0x274E || cp in 0x2753..0x2755 || cp == 0x2757 || cp in 0x2795..0x2797 ||
            cp == 0x27B0 || cp == 0x27BF -> true
        cp == 0x2B1B || cp == 0x2B1C || cp == 0x2B50 || cp == 0x2B55 -> true
        else -> false
    }

    private fun isTextDefaultEmojiRequiringVs16(cp: Int): Boolean = when {
        cp == 0x203C || cp == 0x2049 || cp == 0x2122 || cp == 0x2139 -> true
        cp in 0x2194..0x2199 || cp == 0x21A9 || cp == 0x21AA -> true
        cp in 0x2328..0x23FA -> true
        cp == 0x24C2 || cp == 0x25AA || cp == 0x25AB || cp == 0x25B6 || cp == 0x25C0 ||
            cp in 0x25FB..0x25FC -> true
        cp in 0x2600..0x27BF -> true
        cp == 0x2934 || cp == 0x2935 || cp in 0x2B05..0x2B07 -> true
        cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299 -> true
        cp == 0x1F170 || cp == 0x1F171 || cp == 0x1F17E || cp == 0x1F17F -> true
        else -> false
    }

    private const val ZWJ = 0x200D
    private const val VS16 = 0xFE0F
    private const val COMBINING_ENCLOSING_KEYCAP = 0x20E3
    private const val HEAVY_HEART = 0x2764
    private const val BLACK_FLAG = 0x1F3F4
    private const val CANCEL_TAG = 0xE007F
}
