package com.transfer.flash.server.mail

import com.transfer.flash.server.tenancy.MailTemplateId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** §10.6.2: the exact texts, escaped HTML, and parameters that cannot add a header line. */
class MailTemplatesTest {

    private val templates = MailTemplates.load()

    private val sample = mapOf(
        "org" to "Acme", "link" to "https://flash.test/l", "inviter" to "Ann", "email" to "bob@example.com",
        "time" to "2026-12-09 10:00", "new_email" to "new@example.com", "new_email_masked" to "n***@example.com",
        "label" to "Pool A", "percent" to "81", "included" to "1000", "used" to "812.4",
    )

    private fun params(id: MailTemplateId) = sample.filterKeys { it in id.params }

    /** The plan's table, with the sample parameters filled in. */
    private val expected: Map<MailTemplateId, Pair<String, String>> = mapOf(
        MailTemplateId.ADMIN_WELCOME to ("Set up the Acme console in Flash" to
            "You've been made an admin of Acme on Flash. Set your password here (the link works once, for 72 hours): https://flash.test/l"),
        MailTemplateId.ADMIN_INVITE to ("You're invited to manage Acme in Flash" to
            "Ann added you as an admin of Acme. Set your password here (the link works once, for 72 hours): https://flash.test/l"),
        MailTemplateId.PASSWORD_RESET to ("Reset your Acme console password" to
            "Someone asked to reset the password for bob@example.com. If it was you, open this link within 60 minutes: https://flash.test/l — If it wasn't you, ignore this email; your password stays the same."),
        MailTemplateId.PASSWORD_CHANGED to ("Your Acme console password was changed" to
            "The password for bob@example.com was changed on 2026-12-09 10:00 (UTC). If this wasn't you, contact your Flash contact now."),
        MailTemplateId.EMAIL_CHANGE_CONFIRM to ("Confirm your new Acme console email" to
            "Open this link within 24 hours to make new@example.com your sign-in email: https://flash.test/l"),
        MailTemplateId.EMAIL_CHANGED_OLD to ("Your Acme console email was changed" to
            "The sign-in email for your Acme console account was changed from this address to n***@example.com on 2026-12-09 10:00 (UTC). If this wasn't you, contact your Flash contact now."),
        MailTemplateId.EMAIL_CHANGED_NEW to ("Your Acme console email is now new@example.com" to
            "You now sign in to the Acme console with this address."),
        MailTemplateId.TOTP_REMOVED to ("Authenticator codes turned off for Acme console" to
            "The Flash operator turned off authenticator codes for bob@example.com. You can turn them on again in Settings."),
        MailTemplateId.MASTER_TEST to ("Flash test email" to "This is a test email from your Flash master server, sent 2026-12-09 10:00 (UTC)."),
        // Stream C §5.3; written without a build, not compiled or run.
        MailTemplateId.CF_USAGE_WARNING to ("Cloudflare account Pool A is at 81% of its allowance" to
            "Cloudflare account Pool A has used 81% of its 1000 GB this month (812.4 GB)."),
    )

    @Test
    fun everyTemplateSaysExactlyWhatThePlanSays() {
        assertEquals(MailTemplateId.entries.toSet(), expected.keys)
        for ((id, text) in expected) {
            val mail = templates.render(id, params(id))
            assertEquals(text.first, mail.subject, id.id)
            assertEquals(text.second, mail.text, id.id)
            assertTrue(mail.html.startsWith("<!DOCTYPE html>"), id.id)
            for (value in params(id).values) {
                if (mail.text.contains(value)) assertTrue(mail.html.contains(value), "${id.id}: the HTML says the same ($value)")
            }
            assertFalse(mail.html.contains("<img") || mail.html.contains("<script"), id.id)
        }
    }

    @Test
    fun theHtmlPartEscapesEveryParameter() {
        val mail = templates.render(MailTemplateId.ADMIN_INVITE, mapOf("inviter" to "<script>alert('x')</script>", "org" to "A&B \"Co\"", "link" to "https://flash.test/l?a=1&b=2"))
        assertFalse(mail.html.contains("<script>"))
        assertTrue(mail.html.contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;"))
        assertTrue(mail.html.contains("A&amp;B &quot;Co&quot;"))
        assertTrue(mail.html.contains("href=\"https://flash.test/l?a=1&amp;b=2\""))
        assertTrue(mail.text.contains("<script>alert('x')</script>"), "the plain part is plain")
    }

    @Test
    fun aParameterCannotAddAHeaderLine() {
        val mail = templates.render(MailTemplateId.ADMIN_WELCOME, mapOf("org" to "Acme\r\nBcc: evil@example.com", "link" to "https://flash.test/l"))
        assertFalse(mail.subject.contains('\n') || mail.subject.contains('\r'))
        assertEquals("Set up the Acme  Bcc: evil@example.com console in Flash", mail.subject)
        val bidi = templates.render(MailTemplateId.ADMIN_WELCOME, mapOf("org" to "Ac‮me", "link" to "https://flash.test/l"))
        assertFalse(bidi.subject.contains('‮'))
    }

    @Test
    fun aMissingOrForeignParameterIsRefused() {
        assertFailsWith<IllegalArgumentException> { templates.render(MailTemplateId.ADMIN_WELCOME, mapOf("org" to "Acme")) }
        assertFailsWith<IllegalArgumentException> { templates.render(MailTemplateId.MASTER_TEST, mapOf("time" to "now", "link" to "https://x")) }
    }
}
