package com.transfer.flash.ui.chat

import androidx.compose.runtime.Immutable

/**
 * Pure message-body link detector for tappable links (`B6`, `D7`).
 *
 * Scans at most [MAX_SCAN_CHARS] characters per message using anchored patterns without nested
 * backtracking, excludes dangerous script/data schemes, trims trailing sentence punctuation while
 * preserving balanced Wikipedia-style parentheses, and prioritizes emails/explicit schemes before
 * bare domains and international phone numbers.
 */
object FlashLinkify {

    const val MAX_SCAN_CHARS: Int = 10_000
    const val MAX_SPANS: Int = 64

    enum class Kind {
        WEB,
        EMAIL,
        PHONE,
        INVITE,
        OTHER_SCHEME,
    }

    @Immutable
    data class LinkSpan(
        val start: Int,
        val end: Int,
        val rawUrl: String,
        val normalizedUri: String,
        val kind: Kind,
    )

    private val BLOCKED_SCHEMES = setOf("javascript", "data", "vbscript", "about", "blob")

    private val KNOWN_TLDS = setOf(
        "com", "org", "net", "io", "dev", "app", "co", "edu", "gov", "mil", "me", "info", "biz",
        "uk", "de", "fr", "jp", "in", "au", "ca", "nl", "ch", "se", "no", "fi", "dk", "es", "it",
        "br", "mx", "kr", "tw", "sg", "nz", "ie", "pl", "cz", "at", "be", "pt", "ru", "ua", "tr",
        "ai", "xyz", "cloud", "site", "online", "tech", "store", "shop", "page", "link", "club",
        "gg", "tv", "fm", "so", "sh", "to", "cc", "ly", "be", "live", "transfer", "local", "onion",
    )

    // Priority order within one scan:
    // 1) Explicit scheme (`https://...`, `http://...`, `ftp://...`, `flash://...`, `mailto:...`, `tel:...`, `javascript:...` blocked later)
    // 2) Email (`user@host.tld`)
    // 3) `www.` domain
    // 4) Bare domain (`example.com/a(b)`) or IPv4 (`192.168.1.50:8080/dl`)
    // 5) International phone (`+1-555-0100`)
    private val SCHEME_URL_REGEX = Regex(
        """(?<![\p{L}\p{N}_])([a-zA-Z][a-zA-Z0-9+.-]{1,15}:(?://[^\s<>"'`]+|[^\s<>"'`@]+@[^\s<>"'`]+|\+?[0-9][0-9\-().]{4,20}[0-9]))""",
    )
    private val EMAIL_REGEX = Regex(
        """(?<![\p{L}\p{N}_.%+-])([A-Za-z0-9._%+-]+@[\p{L}\p{N}.-]+\.[\p{L}]{2,24})(?![\p{L}\p{N}_-])""",
    )
    private val WWW_URL_REGEX = Regex(
        """(?<![\p{L}\p{N}_./@:-])(www\.[\p{L}\p{N}-]+(?:\.[\p{L}\p{N}-]+)+(?::\d{1,5})?(?:/[^\s<>"'`]*)?(?:\?[^\s<>"'`]*)?(?:#[^\s<>"'`]*)?)""",
        RegexOption.IGNORE_CASE,
    )
    private val IPV4_REGEX = Regex(
        """(?<![\p{L}\p{N}_.])((?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?(?:/[^\s<>"'`]*)?(?:\?[^\s<>"'`]*)?(?:#[^\s<>"'`]*)?)(?![\d.])""",
    )
    private val BARE_DOMAIN_REGEX = Regex(
        """(?<![\p{L}\p{N}_./@:-])((?:[\p{L}\p{N}][\p{L}\p{N}-]{0,62}\.)+([\p{L}]{2,24})(?::\d{1,5})?(?:/[^\s<>"'`]*)?(?:\?[^\s<>"'`]*)?(?:#[^\s<>"'`]*)?)""",
    )
    private val PHONE_REGEX = Regex(
        """(?<![\p{L}\p{N}_/+])(\+[1-9][0-9 \-.()]{5,18}[0-9])(?![0-9])""",
    )

    fun find(text: String): List<LinkSpan> {
        if (text.isEmpty() || !mightContainLink(text)) return emptyList()
        val scanText = if (text.length > MAX_SCAN_CHARS) text.substring(0, MAX_SCAN_CHARS) else text
        val accepted = ArrayList<LinkSpan>(8)
        val blockedRanges = ArrayList<IntRange>(2)

        fun overlapsExisting(start: Int, end: Int): Boolean {
            for (span in accepted) {
                if (start < span.end && end > span.start) return true
            }
            for (blocked in blockedRanges) {
                if (start <= blocked.last && end > blocked.first) return true
            }
            return false
        }

        // 1. Explicit schemes (including blocked script schemes recorded in blockedRanges so we don't match substrings inside them).
        for (match in SCHEME_URL_REGEX.findAll(scanText)) {
            if (accepted.size >= MAX_SPANS) break
            val rawCandidate = match.groupValues[1]
            val trimmedEnd = trimEndIndex(scanText, match.range.first, match.range.first + rawCandidate.length)
            if (trimmedEnd <= match.range.first) continue
            val raw = scanText.substring(match.range.first, trimmedEnd)
            val colon = raw.indexOf(':')
            if (colon <= 0) continue
            val scheme = raw.substring(0, colon).lowercase()
            if (scheme in BLOCKED_SCHEMES) {
                blockedRanges.add(match.range.first until trimmedEnd)
                continue
            }
            val kind = when {
                FlashGroupInviteJoinMath.isInviteUrl(raw) -> Kind.INVITE
                scheme == "http" || scheme == "https" -> Kind.WEB
                scheme == "mailto" -> Kind.EMAIL
                scheme == "tel" -> Kind.PHONE
                else -> Kind.OTHER_SCHEME
            }
            if (kind == Kind.PHONE) {
                val digits = raw.substring(colon + 1).count { it.isDigit() }
                if (digits < 5) continue
            }
            accepted.add(
                LinkSpan(
                    start = match.range.first,
                    end = trimmedEnd,
                    rawUrl = raw,
                    normalizedUri = if (scheme == "http" || scheme == "https" || scheme == "mailto" || scheme == "tel") {
                        scheme + raw.substring(colon)
                    } else {
                        raw
                    },
                    kind = kind,
                ),
            )
        }

        // 2. Emails
        for (match in EMAIL_REGEX.findAll(scanText)) {
            if (accepted.size >= MAX_SPANS) break
            val start = match.range.first
            val end = trimEndIndex(scanText, start, match.range.last + 1)
            if (end <= start || overlapsExisting(start, end)) continue
            val raw = scanText.substring(start, end)
            val at = raw.indexOf('@')
            val tld = raw.substring(raw.lastIndexOf('.') + 1).lowercase()
            if (at <= 0 || tld.length < 2) continue
            accepted.add(
                LinkSpan(
                    start = start,
                    end = end,
                    rawUrl = raw,
                    normalizedUri = "mailto:$raw",
                    kind = Kind.EMAIL,
                ),
            )
        }

        // 3. www. URLs
        for (match in WWW_URL_REGEX.findAll(scanText)) {
            if (accepted.size >= MAX_SPANS) break
            val start = match.range.first
            val end = trimEndIndex(scanText, start, match.range.last + 1)
            if (end <= start || overlapsExisting(start, end)) continue
            val raw = scanText.substring(start, end)
            val normalized = "https://$raw"
            val kind = if (FlashGroupInviteJoinMath.isInviteUrl(normalized)) Kind.INVITE else Kind.WEB
            accepted.add(
                LinkSpan(
                    start = start,
                    end = end,
                    rawUrl = raw,
                    normalizedUri = normalized,
                    kind = kind,
                ),
            )
        }

        // 4a. IPv4 hosts (with optional port/path, requires valid 0..255 octets)
        for (match in IPV4_REGEX.findAll(scanText)) {
            if (accepted.size >= MAX_SPANS) break
            val start = match.range.first
            val end = trimEndIndex(scanText, start, match.range.last + 1)
            if (end <= start || overlapsExisting(start, end)) continue
            val raw = scanText.substring(start, end)
            if (!isValidIpv4Prefix(raw)) continue
            // Only bare-linkify IPv4 if it carries a port or path, reducing noise for version-like quads.
            val hostEnd = raw.indexOfAny(charArrayOf(':', '/', '?', '#')).let { if (it < 0) raw.length else it }
            if (hostEnd == raw.length) continue
            accepted.add(
                LinkSpan(
                    start = start,
                    end = end,
                    rawUrl = raw,
                    normalizedUri = "http://$raw",
                    kind = Kind.WEB,
                ),
            )
        }

        // 4b. Bare domains (`example.com/path`)
        for (match in BARE_DOMAIN_REGEX.findAll(scanText)) {
            if (accepted.size >= MAX_SPANS) break
            val start = match.range.first
            val end = trimEndIndex(scanText, start, match.range.last + 1)
            if (end <= start || overlapsExisting(start, end)) continue
            val raw = scanText.substring(start, end)
            val tld = extractHostTld(raw).lowercase()
            if (tld !in KNOWN_TLDS) continue
            val normalized = "https://$raw"
            val kind = if (FlashGroupInviteJoinMath.isInviteUrl(normalized)) Kind.INVITE else Kind.WEB
            accepted.add(
                LinkSpan(
                    start = start,
                    end = end,
                    rawUrl = raw,
                    normalizedUri = normalized,
                    kind = kind,
                ),
            )
        }

        // 5. International phone numbers (`+1-555-0100`)
        for (match in PHONE_REGEX.findAll(scanText)) {
            if (accepted.size >= MAX_SPANS) break
            val start = match.range.first
            val end = trimEndIndex(scanText, start, match.range.last + 1)
            if (end <= start || overlapsExisting(start, end)) continue
            val raw = scanText.substring(start, end)
            val digits = raw.count { it.isDigit() }
            if (digits < 7 || digits > 15) continue
            val telTarget = buildString(raw.length) {
                append("tel:")
                for (c in raw) {
                    if (c == '+' || c.isDigit()) append(c)
                }
            }
            accepted.add(
                LinkSpan(
                    start = start,
                    end = end,
                    rawUrl = raw,
                    normalizedUri = telTarget,
                    kind = Kind.PHONE,
                ),
            )
        }

        if (accepted.size > 1) accepted.sortBy { it.start }
        return accepted
    }

    private fun mightContainLink(text: String): Boolean {
        for (i in text.indices) {
            when (text[i]) {
                '.', '@', ':', '+' -> return true
            }
        }
        return false
    }

    private fun trimEndIndex(text: String, start: Int, initialEnd: Int): Int {
        var end = initialEnd
        while (end > start) {
            val last = text[end - 1]
            val drop = when (last) {
                '.', ',', '!', '?', ';', ':', '\'', '"', '\u201D', '\u2019', ' ' -> true
                ')' -> countChar(text, start, end, ')') > countChar(text, start, end, '(')
                ']' -> countChar(text, start, end, ']') > countChar(text, start, end, '[')
                '}' -> countChar(text, start, end, '}') > countChar(text, start, end, '{')
                else -> false
            }
            if (!drop) break
            end--
        }
        return end
    }

    private fun countChar(text: String, start: Int, end: Int, ch: Char): Int {
        var count = 0
        for (i in start until end) {
            if (text[i] == ch) count++
        }
        return count
    }

    private fun extractHostTld(raw: String): String {
        val slashOrDelim = raw.indexOfAny(charArrayOf(':', '/', '?', '#')).let { if (it < 0) raw.length else it }
        val host = raw.substring(0, slashOrDelim)
        val dot = host.lastIndexOf('.')
        return if (dot >= 0 && dot + 1 < host.length) host.substring(dot + 1) else ""
    }

    private fun isValidIpv4Prefix(raw: String): Boolean {
        val hostEnd = raw.indexOfAny(charArrayOf(':', '/', '?', '#')).let { if (it < 0) raw.length else it }
        val parts = raw.substring(0, hostEnd).split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val v = part.toIntOrNull() ?: return false
            v in 0..255
        }
    }
}
