package com.transfer.flash.server.text

import java.util.Locale

/**
 * A console sign-in email (MASTER-MULTITENANT-PLAN §10.1a): one `@`, a non-empty local part, a domain with a dot, at most
 * [MAX_CHARS] characters, no whitespace or control characters, stored lower-case. It is deliberately not a full RFC 5322
 * parser: the address is checked again by the mail server, and a person who can not receive mail there can not finish
 * setup. Shared by the master's create form and the tenant console, so both refuse the same addresses.
 */
object ConsoleEmail {
    const val MAX_CHARS: Int = 254
    /** RFC 5322 separators/comments/quotes that strict `InternetAddress(addr, true)` refuses or splits. */
    private const val FORBIDDEN_CHARS: String = ",;()\"<>[]\\"

    /** The lower-cased address, or null when [raw] is not a valid console email. */
    fun normalize(raw: String): String? {
        val text = raw.trim().lowercase(Locale.ROOT)
        if (text.isEmpty() || text.length > MAX_CHARS) return null
        if (text.any { it.isWhitespace() || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it in FORBIDDEN_CHARS }) return null
        val at = text.indexOf('@')
        if (at <= 0 || at != text.lastIndexOf('@')) return null
        val domain = text.substring(at + 1)
        if (!domain.contains('.') || domain.startsWith('.') || domain.endsWith('.') || domain.contains("..")) return null
        return text
    }

    /**
     * The address as logs and the audit show it: the first character of the local part, `***`, and the domain
     * (`j***@example.com`). An address that is not valid becomes `***`.
     */
    fun mask(email: String): String {
        val normalized = normalize(email) ?: return "***"
        return normalized.first() + "***" + normalized.substring(normalized.indexOf('@'))
    }

    private val ADDRESS_IN_TEXT = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

    /** Replaces every email-shaped token in [text] (e.g. SMTP error details) with its [mask] form. */
    fun redactAddresses(text: String): String = ADDRESS_IN_TEXT.replace(text) { mask(it.value) }
}
