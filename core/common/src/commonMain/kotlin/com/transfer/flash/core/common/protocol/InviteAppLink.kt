package com.transfer.flash.core.common.protocol

/**
 * An HTTPS wrapper for an existing Flash invite. The credential lives in the fragment, so the
 * link host can serve a static install page without receiving the invite or its Hub address.
 */
public object InviteAppLink {
    public const val GROUP_PATH: String = "/invite/group"
    public const val ENROLL_PATH: String = "/invite/enroll"
    public const val MAX_LINK_CHARS: Int = 4096

    private const val GROUP_SCHEME = "flash://g/1/"
    private const val HUB_GROUP_SCHEME = "flash://g/2/"
    private val hubGroupToken = Regex("[A-Za-z0-9_-]{1,2048}")
    private const val ENROLL_SCHEME = "flash://enroll?"
    private const val ENROLL_SLASH_SCHEME = "flash://enroll/?"
    // SCH-08 (review 2026-12-17): the authority may also be a bracketed IPv6 literal, `[2001:db8::1]:8443`.
    private val webLink = Regex("""https://((?:[A-Za-z0-9.-]+|\[[0-9A-Fa-f:.]{2,45}\])(?::[0-9]{1,5})?)(/invite/(?:group|enroll))#([A-Za-z0-9_-]+)""")
    private val hostPattern = Regex("""[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+""")

    /** Unwrapped HTTPS invite link along with the validated origin `host[:port]` from the wrapper URL. */
    public data class UnwrappedInvite(
        val invite: String,
        val originHost: String?,
    )

    /** True for a Flash group activation, either LAN peer or Hub directory. */
    public fun isGroupInvite(invite: String): Boolean =
        invite.startsWith(GROUP_SCHEME, ignoreCase = true) ||
            invite.startsWith(HUB_GROUP_SCHEME, ignoreCase = true)

    /** Reads an opaque Hub group token from a direct invite or its HTTPS wrapper. */
    public fun hubGroupJoinToken(link: String): String? {
        val raw = unwrap(link) ?: link
        if (!raw.startsWith(HUB_GROUP_SCHEME, ignoreCase = true)) return null
        return raw.substring(HUB_GROUP_SCHEME.length).takeIf(hubGroupToken::matches)
    }

    /** Creates a native app activation for a Hub-issued group token. */
    public fun hubGroupInvite(token: String): String? =
        if (hubGroupToken.matches(token)) "$HUB_GROUP_SCHEME$token" else null

    /** Wraps a legacy invite for a configured HTTPS host, leaving the legacy format available. */
    public fun wrap(host: String, invite: String): String? {
        val normalizedHost = host.lowercase()
        if (!validHost(normalizedHost) || !isInvite(invite)) return null
        val path = if (isGroupInvite(invite)) GROUP_PATH else ENROLL_PATH
        val payload = Base64Url.encode(invite.encodeToByteArray())
        return "https://$normalizedHost$path#$payload".takeIf { it.length <= MAX_LINK_CHARS }
    }

    /**
     * Unwraps an HTTPS invite. OS activation supplies [expectedHost] to enforce the configured
     * origin. Explicit Paste invite may use any host because no request is sent to that host.
     * The original group or enrollment parser still validates the resulting invite.
     */
    public fun unwrap(link: String, expectedHost: String? = null): String? =
        unwrapWithOrigin(link, expectedHost)?.invite

    /** Extracts the validated HTTPS origin `host[:port]` from a wrapped invite link, or null if not wrapped. */
    public fun extractOriginHost(link: String): String? =
        unwrapWithOrigin(link)?.originHost

    /**
     * Unwraps an HTTPS invite and returns both the normalized inner invite URI and the validated
     * wrapper origin `host[:port]`.
     */
    public fun unwrapWithOrigin(link: String, expectedHost: String? = null): UnwrappedInvite? {
        if (link.length > MAX_LINK_CHARS) return null
        val match = webLink.matchEntire(link) ?: return null
        val (host, path, payload) = match.destructured
        val normalizedHost = host.lowercase()
        if (expectedHost != null && !normalizedHost.equals(expectedHost, ignoreCase = true)) return null
        if (!validHost(normalizedHost)) return null
        val bytes = Base64Url.decodeOrNull(payload) ?: return null
        val decoded = try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: Exception) {
            return null
        }
        if (!isInvite(decoded)) return null
        val invite = normalizeSchemePrefix(decoded)
        if ((path == GROUP_PATH) != isGroupInvite(invite)) return null
        return UnwrappedInvite(invite = invite, originHost = normalizedHost)
    }

    private fun normalizeSchemePrefix(invite: String): String = when {
        invite.startsWith(GROUP_SCHEME, ignoreCase = true) -> GROUP_SCHEME + invite.substring(GROUP_SCHEME.length)
        invite.startsWith(HUB_GROUP_SCHEME, ignoreCase = true) -> HUB_GROUP_SCHEME + invite.substring(HUB_GROUP_SCHEME.length)
        invite.startsWith(ENROLL_SLASH_SCHEME, ignoreCase = true) -> ENROLL_SLASH_SCHEME + invite.substring(ENROLL_SLASH_SCHEME.length)
        invite.startsWith(ENROLL_SCHEME, ignoreCase = true) -> ENROLL_SCHEME + invite.substring(ENROLL_SCHEME.length)
        else -> invite
    }

    private fun validHost(host: String): Boolean {
        if (host.startsWith('[')) {
            val close = host.indexOf(']')
            if (close < 0) return false
            val rest = host.substring(close + 1)
            val port = rest.removePrefix(":").toIntOrNull()
            return validIpv6Literal(host.substring(1, close)) && (rest.isEmpty() || (rest.startsWith(':') && port != null && port in 1..65535))
        }
        val name = host.substringBefore(':')
        val port = host.substringAfter(':', "").toIntOrNull()
        return name.length <= 253 && hostPattern.matches(name) && (':' !in host || (port != null && port in 1..65535))
    }

    /** A plausible IPv6 literal: hex groups of up to four digits, at most one `::`, optional dotted IPv4 tail (SCH-08). */
    private fun validIpv6Literal(literal: String): Boolean {
        if (literal.length !in 2..45 || literal.count { it == ':' } < 2) return false
        if (literal.indexOf("::") != literal.lastIndexOf("::") || ":::" in literal) return false
        val groups = literal.split(':')
        val last = groups.last()
        val v4Tail = '.' in last
        if (v4Tail && !Regex("""(?:(?:25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])\.){3}(?:25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])""").matches(last)) return false
        val hexGroups = if (v4Tail) groups.dropLast(1) else groups
        if (hexGroups.any { it.length > 4 || it.any { c -> !c.isDigit() && c.lowercaseChar() !in 'a'..'f' } }) return false
        val written = hexGroups.count { it.isNotEmpty() } + if (v4Tail) 2 else 0
        return if ("::" in literal) written <= 7 else written == 8
    }

    private fun isInvite(invite: String): Boolean =
        invite.length in 1..MAX_LINK_CHARS && invite.none { it.isWhitespace() || it.isISOControl() || it == '#' } &&
            (
                isGroupInvite(invite) ||
                    invite.startsWith(ENROLL_SCHEME, ignoreCase = true) ||
                    invite.startsWith(ENROLL_SLASH_SCHEME, ignoreCase = true)
                )
}
