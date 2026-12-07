package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashLinkifyTest {

    @Test
    fun `detects standard schemes www bare domains ipv4 email phone and invite urls`() {
        val text = "Visit https://example.com/docs and http://192.168.1.50:8080/dl or www.flash.org/app, " +
            "bare example.com/a(b), email user@example.com, call +1-555-0100 or tel:+441234567."

        val spans = FlashLinkify.find(text)
        val rawUrls = spans.map { it.rawUrl }

        assertEquals(
            listOf(
                "https://example.com/docs",
                "http://192.168.1.50:8080/dl",
                "www.flash.org/app",
                "example.com/a(b)",
                "user@example.com",
                "+1-555-0100",
                "tel:+441234567",
            ),
            rawUrls,
        )

        assertEquals(FlashLinkify.Kind.WEB, spans[0].kind)
        assertEquals("https://www.flash.org/app", spans[2].normalizedUri)
        assertEquals("https://example.com/a(b)", spans[3].normalizedUri)
        assertEquals(FlashLinkify.Kind.EMAIL, spans[4].kind)
        assertEquals("mailto:user@example.com", spans[4].normalizedUri)
        assertEquals(FlashLinkify.Kind.PHONE, spans[5].kind)
        assertEquals("tel:+15550100", spans[5].normalizedUri)
        assertEquals(FlashLinkify.Kind.PHONE, spans[6].kind)
    }

    @Test
    fun `strips trailing punctuation while preserving balanced parentheses in wikipedia urls`() {
        val text = "See (https://en.wikipedia.org/wiki/Flash_(computing)) and example.org/test?!"
        val spans = FlashLinkify.find(text)
        assertEquals(
            listOf(
                "https://en.wikipedia.org/wiki/Flash_(computing)",
                "example.org/test",
            ),
            spans.map { it.rawUrl },
        )
    }

    @Test
    fun `rejects dangerous schemes plain filenames and version numbers`() {
        val text = "Bad javascript:alert(1) javascript:evil.com data:text/html,<script>alert(1)</script> " +
            "files photo.jpg report.pdf Main.kt versions v2.3.2 3.14"
        val spans = FlashLinkify.find(text)
        assertTrue(spans.isEmpty(), "Expected no links in adversarial plain text, got $spans")
    }

    @Test
    fun `classifies group invite urls as INVITE and handles ftp as OTHER_SCHEME`() {
        val text = "Join flash://g/2/grp-1_secret or fetch ftp://files.example.com/archive.zip"
        val spans = FlashLinkify.find(text)
        assertEquals(2, spans.size)
        assertEquals(FlashLinkify.Kind.INVITE, spans[0].kind)
        assertEquals(FlashLinkify.Kind.OTHER_SCHEME, spans[1].kind)
    }

    @Test
    fun `caps scanning cleanly on 10k plus character messages without catastrophic backtracking`() {
        val longPrefix = "word ".repeat(1980) // ~9,900 chars
        val text = "${longPrefix}https://example.com/ok " + "tail ".repeat(200)
        val spans = FlashLinkify.find(text)
        assertEquals(listOf("https://example.com/ok"), spans.map { it.rawUrl })
    }
}
