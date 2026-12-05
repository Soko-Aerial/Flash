package com.transfer.flash.ui.chat

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashContrast

/**
 * KMP platform helper converting internationalized domain names to ASCII Punycode (`IDN.toASCII`).
 */
internal expect fun toAsciiHost(host: String): String

/**
 * UI model for the mandatory link-confirmation dialog (`B6`, `D7`, Q3).
 */
@Immutable
data class FlashLinkConfirmationUi(
    val rawUrl: String,
    val normalizedUri: String,
    val scheme: String,
    val displayHost: String,
    val punycodeHost: String,
    val isPunycodeDifferent: Boolean,
    val isInvite: Boolean,
    val isOpenableScheme: Boolean,
)

/**
 * Builds confirmation-dialog metadata (normalized URI, scheme, decoded host, Punycode check) and
 * chooses link span contrast colors across incoming bubbles and outgoing gradient wash stops.
 */
object FlashLinkConfirmMath {

    private val OPENABLE_SCHEMES = setOf("http", "https", "mailto", "tel")

    /** WHATWG "special" schemes: their parsers treat `\` like `/` before the query (ERROR-1106). */
    private val SPECIAL_SCHEMES = setOf("http", "https", "ws", "wss", "ftp", "file")

    fun build(span: FlashLinkify.LinkSpan): FlashLinkConfirmationUi {
        val colon = span.normalizedUri.indexOf(':')
        val scheme = if (colon > 0) span.normalizedUri.substring(0, colon).lowercase() else "https"
        // ERROR-1106: the dialog names the host the browser will open, and what is opened is this
        // same canonical string, so the two can never disagree.
        val uri = canonicalUri(span.normalizedUri, scheme)
        val displayHost = extractHostOrTarget(uri, scheme)
        val ascii = if (scheme == "http" || scheme == "https" || span.kind == FlashLinkify.Kind.OTHER_SCHEME) {
            if (displayHost.isNotBlank()) toAsciiHost(displayHost) else ""
        } else {
            displayHost
        }
        val punyDiff = ascii.isNotBlank() && !ascii.equals(displayHost, ignoreCase = true)
        return FlashLinkConfirmationUi(
            rawUrl = span.rawUrl,
            normalizedUri = uri,
            scheme = scheme,
            displayHost = displayHost,
            punycodeHost = ascii,
            isPunycodeDifferent = punyDiff,
            isInvite = span.kind == FlashLinkify.Kind.INVITE,
            isOpenableScheme = scheme in OPENABLE_SCHEMES,
        )
    }

    /**
     * Resolves an inline link foreground color guaranteed to meet WCAG AA (4.5:1) against both the
     * bubble fill and (when [isMine]) every stop of [FlashBubbleGradientMath.viewportStops].
     */
    fun resolveLinkColor(colors: FlashColors, isMine: Boolean, isDark: Boolean): Color {
        if (!isMine) {
            return if (FlashContrast.ratio(colors.textLink, colors.chatBgIncoming) >= FlashContrast.TEXT_AA) {
                colors.textLink
            } else {
                colors.chatTextIncoming
            }
        }
        val outgoingSurfaces = listOf(colors.chatBgOutgoing) +
            FlashBubbleGradientMath.viewportStops(colors, isDark)
        val linkPasses = outgoingSurfaces.all { bg ->
            FlashContrast.ratio(colors.textLink, bg) >= FlashContrast.TEXT_AA
        }
        return if (linkPasses) colors.textLink else colors.chatTextOutgoing
    }

    /**
     * ERROR-1106: `https://evil.com\@google.com` is `evil.com` to a browser (WHATWG reads `\` as `/` in a
     * special scheme) but its last `@` made the dialog show `google.com`. For a special scheme every
     * `\` before the query or fragment becomes `/`, which is exactly what the browser does, so the
     * dialog's host, the IDN check and the opened link all see the same authority.
     */
    internal fun canonicalUri(normalizedUri: String, scheme: String): String {
        if (scheme !in SPECIAL_SCHEMES || '\\' !in normalizedUri) return normalizedUri
        val cut = normalizedUri.indexOfFirst { it == '?' || it == '#' }.let { if (it < 0) normalizedUri.length else it }
        return normalizedUri.substring(0, cut).replace('\\', '/') + normalizedUri.substring(cut)
    }

    internal fun extractHostOrTarget(normalizedUri: String, scheme: String): String {
        val afterColon = normalizedUri.substringAfter(':', "")
        return if (afterColon.startsWith("//")) {
            val authority = afterColon.removePrefix("//")
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
                .substringAfterLast('@')
            if (authority.startsWith('[')) {
                authority.substringBefore(']').removePrefix("[")
            } else {
                authority.substringBefore(':')
            }
        } else if (scheme == "mailto") {
            afterColon.substringBefore('?')
        } else {
            afterColon
        }
    }
}

/**
 * Merges detected [links] (`LinkAnnotation.Clickable` when [onLinkClick] != null, plus visual link
 * style) and active [searchQuery] background highlights into a single [AnnotatedString] (`B6`, D7).
 */
fun buildBubbleBodyAnnotatedText(
    text: String,
    links: List<FlashLinkify.LinkSpan>,
    searchQuery: String?,
    linkColor: Color,
    highlightColor: Color,
    onLinkClick: ((FlashLinkify.LinkSpan) -> Unit)? = null,
): AnnotatedString {
    val searchRanges = if (searchQuery.isNullOrBlank()) {
        emptyList()
    } else {
        FlashChatSearchMath.matchRanges(text, searchQuery)
    }
    if (links.isEmpty() && searchRanges.isEmpty()) {
        return AnnotatedString(text)
    }
    val linkStyle = SpanStyle(
        color = linkColor,
        textDecoration = TextDecoration.Underline,
    )
    return buildAnnotatedString {
        append(text)
        for (range in searchRanges) {
            addStyle(
                SpanStyle(background = highlightColor, fontWeight = FontWeight.SemiBold),
                range.first,
                range.last + 1,
            )
        }
        for (span in links) {
            if (onLinkClick != null) {
                addLink(
                    clickable = LinkAnnotation.Clickable(
                        tag = span.normalizedUri,
                        styles = TextLinkStyles(style = linkStyle),
                        linkInteractionListener = LinkInteractionListener {
                            onLinkClick(span)
                        },
                    ),
                    start = span.start,
                    end = span.end,
                )
            } else {
                addStyle(linkStyle, span.start, span.end)
            }
        }
    }
}
