package com.transfer.flash.server.text

import java.text.Normalizer

/**
 * One line of plain text a person typed for another person to read: an organisation's description in the list (§8.3),
 * a join request's note and an administrator's reject reason (§9). It is shown as one line, so it may not carry layout
 * or hidden text.
 *
 * Cleaning: NFC; bidi overrides and isolates, zero-width characters and unpaired surrogates are dropped; control
 * characters (line breaks included) and every other kind of space become one space; runs of them fold to one; the ends
 * are trimmed. Neither `HubNames` (128-point names) nor `AnnouncementText` (keeps line breaks) fits a single line.
 * The console repeats this in `admin-ui/js/listing.js` (`cleanDescription`) for its counter.
 */
object OneLineText {
    /** The cleaned text, or null when it is longer than [maxCodePoints] code points after cleaning. */
    fun clean(raw: String, maxCodePoints: Int): String? {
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
        return text.takeIf { it.codePointCount(0, it.length) <= maxCodePoints }
    }

    private fun invisible(cp: Int): Boolean =
        cp in 0x202A..0x202E || cp in 0x2066..0x2069 || cp in 0x200B..0x200F || cp == 0x2060 || cp == 0xFEFF || cp == 0x061C ||
            // SCH-01: aligned with the client's HubNames.clean.
            cp == 0x00AD || cp == 0x180E || cp in 0x2061..0x2064 || cp in 0x206A..0x206F || cp in 0xFFF9..0xFFFB ||
            cp in 0xE0000..0xE007F || cp == 0x115F || cp == 0x1160 || cp == 0x3164 || cp == 0xFFA0 || cp == 0x2800
}
