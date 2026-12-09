package com.transfer.flash.server.text

import java.text.Normalizer

/**
 * An organisation's description in the organisation list (MASTER-MULTITENANT-PLAN §8.3): one line of plain text, 0 to
 * [MAX_CODE_POINTS] code points, shown in the app's list row and signed into the listing entry.
 *
 * Cleaning: NFC; control characters (line breaks included), bidi overrides and isolates and zero-width characters become
 * nothing or a space; runs of whitespace fold to one space; the ends are trimmed. Neither `HubNames` (128-point names) nor
 * `AnnouncementText` (keeps line breaks) fits a single list line.
 */
object OrgDescription {
    const val MAX_CODE_POINTS: Int = 280

    /** The cleaned description, or null when it is longer than [MAX_CODE_POINTS] code points after cleaning. */
    fun clean(raw: String): String? {
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
        val out = StringBuilder(nfc.length)
        var pendingSpace = false
        var i = 0
        while (i < nfc.length) {
            val cp = nfc.codePointAt(i)
            i += Character.charCount(cp)
            when {
                invisible(cp) -> Unit
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) || Character.isISOControl(cp) -> pendingSpace = out.isNotEmpty()
                Character.getType(cp) == Character.SURROGATE.toInt() -> Unit
                else -> {
                    if (pendingSpace) out.append(' ')
                    pendingSpace = false
                    out.appendCodePoint(cp)
                }
            }
        }
        val text = out.toString()
        return text.takeIf { it.codePointCount(0, it.length) <= MAX_CODE_POINTS }
    }

    private fun invisible(cp: Int): Boolean =
        cp in 0x202A..0x202E || cp in 0x2066..0x2069 || cp in 0x200B..0x200F || cp == 0x2060 || cp == 0xFEFF || cp == 0x061C
}
