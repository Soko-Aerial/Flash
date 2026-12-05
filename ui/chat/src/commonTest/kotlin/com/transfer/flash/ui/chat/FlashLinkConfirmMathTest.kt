package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashContrast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlashLinkConfirmMathTest {

    @Test
    fun `builds link confirmation with normalized uri scheme host and punycode warning for IDN`() {
        val idnSpan = FlashLinkify.find("Check https://аррӏе.com/login now").single()
        val idnModel = FlashLinkConfirmMath.build(idnSpan)
        assertEquals("https", idnModel.scheme)
        assertEquals("аррӏе.com", idnModel.displayHost)
        assertTrue(idnModel.isPunycodeDifferent)
        assertTrue(idnModel.punycodeHost.startsWith("xn--"))
        assertTrue(idnModel.isOpenableScheme)

        val asciiSpan = FlashLinkify.find("Visit www.example.com/a").single()
        val asciiModel = FlashLinkConfirmMath.build(asciiSpan)
        assertEquals("https://www.example.com/a", asciiModel.normalizedUri)
        assertEquals("www.example.com", asciiModel.displayHost)
        assertFalse(asciiModel.isPunycodeDifferent)
        assertTrue(asciiModel.isOpenableScheme)

        val ftpSpan = FlashLinkify.find("Get ftp://files.example.com/a.zip").single()
        val ftpModel = FlashLinkConfirmMath.build(ftpSpan)
        assertEquals("ftp", ftpModel.scheme)
        assertFalse(ftpModel.isOpenableScheme)
    }

    /** ERROR-1106: the dialog must name the host the browser opens, and open exactly what it shows. */
    @Test
    fun `a backslash before the at sign cannot hide the real host`() {
        val span = FlashLinkify.find("see https://evil.com\\@google.com/login").single()
        val model = FlashLinkConfirmMath.build(span)
        assertEquals("evil.com", model.displayHost)
        assertEquals("https://evil.com/@google.com/login", model.normalizedUri)

        // Mixed slashes and a userinfo still resolve to what a WHATWG parser opens.
        val mixed = FlashLinkConfirmMath.build(FlashLinkify.find("https://evil.com\\\\x@good.example/").single())
        assertEquals("evil.com", mixed.displayHost)

        // A plain userinfo keeps the browser's answer (the part after the last @).
        val userinfo = FlashLinkConfirmMath.build(FlashLinkify.find("https://google.com@evil.com/").single())
        assertEquals("evil.com", userinfo.displayHost)

        // A backslash in the query or fragment is data, not a path separator.
        val query = FlashLinkConfirmMath.build(FlashLinkify.find("https://example.com/a?x=1\\2#c\\d").single())
        assertEquals("example.com", query.displayHost)
        assertEquals("https://example.com/a?x=1\\2#c\\d", query.normalizedUri)
    }

    @Test
    fun `canonicalisation leaves non-special schemes and clean links untouched`() {
        assertEquals("https://example.com/a", FlashLinkConfirmMath.canonicalUri("https://example.com/a", "https"))
        assertEquals("mailto:a\\b@example.com", FlashLinkConfirmMath.canonicalUri("mailto:a\\b@example.com", "mailto"))
        assertEquals("http://a/b/c", FlashLinkConfirmMath.canonicalUri("http://a\\b\\c", "http"))
    }

    @Test
    fun `resolved link color meets WCAG AA contrast across incoming outgoing and gradient wash stops`() {
        for ((isDark, colors) in listOf(false to FlashColors.light(), true to FlashColors.dark())) {
            val incomingLink = FlashLinkConfirmMath.resolveLinkColor(colors, isMine = false, isDark = isDark)
            assertTrue(
                FlashContrast.ratio(incomingLink, colors.chatBgIncoming) >= FlashContrast.TEXT_AA,
                "Incoming link failed 4.5:1 (isDark=$isDark)",
            )

            val outgoingLink = FlashLinkConfirmMath.resolveLinkColor(colors, isMine = true, isDark = isDark)
            val stops = listOf(colors.chatBgOutgoing) + FlashBubbleGradientMath.viewportStops(colors, isDark)
            for (stop in stops) {
                assertTrue(
                    FlashContrast.ratio(outgoingLink, stop) >= FlashContrast.TEXT_AA,
                    "Outgoing link failed 4.5:1 against gradient stop (isDark=$isDark)",
                )
            }
        }
    }

    @Test
    fun `merged annotated text preserves both link annotations and search highlights and omits links when inert`() {
        val text = "See https://example.com/docs for docs"
        val links = FlashLinkify.find(text)
        var clicked: String? = null

        val interactive = buildBubbleBodyAnnotatedText(
            text = text,
            links = links,
            searchQuery = "docs",
            linkColor = Color.Blue,
            highlightColor = Color.Yellow,
            onLinkClick = { clicked = it.normalizedUri },
        )
        assertEquals(text, interactive.text)
        val linkAnnotations = interactive.getLinkAnnotations(0, text.length)
        assertEquals(1, linkAnnotations.size)
        assertTrue(interactive.spanStyles.size >= 2, "Expected both search highlight spanStyles")
        assertTrue(clicked == null)

        val selectionMode = buildBubbleBodyAnnotatedText(
            text = text,
            links = links,
            searchQuery = "docs",
            linkColor = Color.Blue,
            highlightColor = Color.Yellow,
            onLinkClick = null,
        )
        assertTrue(
            selectionMode.getLinkAnnotations(0, text.length).isEmpty(),
            "In selection mode links must be inert so taps toggle selection",
        )
        assertTrue(selectionMode.spanStyles.isNotEmpty())
    }
}
