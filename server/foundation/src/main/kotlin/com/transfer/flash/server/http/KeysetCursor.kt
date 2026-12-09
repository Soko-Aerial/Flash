package com.transfer.flash.server.http

import java.util.Base64

/**
 * An opaque keyset cursor: the sort key of the last row of a page and a tie-break that makes it unique. The sort key is
 * LENGTH-PREFIXED (`v1|<length>:<key>|<tieBreak>`), because a key may contain `|`; splitting on `|` cut such a key in half,
 * so the next page restarted before its row and a client following the cursor never finished (2026-10-22 review F2).
 *
 * Used by the people list (`DirectoryPrivacy`) and the master's organisation list (MASTER-MULTITENANT-PLAN §8.2).
 */
object KeysetCursor {
    data class Position(val key: String, val tieBreak: String)

    private const val TAG = "v1|"
    private const val MAX_TIE_BREAK_CHARS = 128

    fun encode(key: String, tieBreak: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString("$TAG${key.length}:$key|$tieBreak".toByteArray(Charsets.UTF_8))

    /**
     * Decodes [encode]'s output; null for anything malformed (the route answers 400). The unframed `v1|key|tieBreak` that hubs
     * wrote before F2 is still read, so a page in flight across an upgrade does not fail; its ambiguity is exactly the defect.
     */
    fun decode(raw: String?): Position? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val decoded = String(Base64.getUrlDecoder().decode(raw), Charsets.UTF_8)
            if (!decoded.startsWith(TAG)) return null
            val rest = decoded.removePrefix(TAG)
            if (looksFramed(rest)) parseFramed(rest) else parseLegacy(decoded)
        }.getOrNull()
    }

    /** `<digits>:` at the start: the framing [encode] writes. */
    private fun looksFramed(rest: String): Boolean {
        val colon = rest.indexOf(':')
        if (colon <= 0 || colon > 9) return false
        return rest.substring(0, colon).all { it in '0'..'9' }
    }

    private fun parseFramed(rest: String): Position? {
        val colon = rest.indexOf(':')
        val length = rest.substring(0, colon).toIntOrNull() ?: return null
        val start = colon + 1
        if (length < 0 || start + length >= rest.length) return null
        if (rest[start + length] != '|') return null
        return valid(rest.substring(start, start + length), rest.substring(start + length + 1))
    }

    private fun parseLegacy(decoded: String): Position? {
        val parts = decoded.split("|", limit = 3)
        if (parts.size != 3 || parts[0] != "v1") return null
        return valid(parts[1], parts[2])
    }

    private fun valid(key: String, tieBreak: String): Position? {
        if (tieBreak.isBlank() || tieBreak.length > MAX_TIE_BREAK_CHARS) return null
        return Position(key, tieBreak)
    }
}
