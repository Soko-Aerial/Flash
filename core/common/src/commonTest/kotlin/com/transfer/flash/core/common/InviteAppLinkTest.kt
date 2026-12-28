package com.transfer.flash.core.common

import com.transfer.flash.core.common.protocol.InviteAppLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class InviteAppLinkTest {
    @Test
    fun groupInviteOnlyCarriesItsCredentialInTheFragment() {
        val invite = "flash://g/1/exampleCredential"
        val link = assertNotNull(InviteAppLink.wrap("join.example.org", invite))
        assertEquals("https://join.example.org/invite/group", link.substringBefore('#'))
        assertFalse(link.substringBefore('#').contains("exampleCredential"))
        assertEquals(invite, InviteAppLink.unwrap(link, "join.example.org"))
        assertNull(InviteAppLink.unwrap(link, "another.example.org"))
        assertNull(InviteAppLink.unwrap(link.replace("/group#", "/enroll#")))
        assertNull(InviteAppLink.unwrap(link.replace("#", "?tracking=1#")))
        assertNull(InviteAppLink.unwrap(link.replace("https:", "http:")))
    }

    @Test
    fun hubInviteSupportsConfiguredTlsPortsAndRejectsOtherSchemes() {
        val invite = "flash://enroll?server=https%3A%2F%2Fhub.example.org%3A8443&token=example"
        val link = assertNotNull(InviteAppLink.wrap("hub.example.org:8443", invite))
        assertEquals(invite, InviteAppLink.unwrap(link))
        assertNull(InviteAppLink.wrap("hub.example.org:99999", invite))
        assertNull(InviteAppLink.wrap("hub.example.org", "javascript:alert(1)"))
        assertNull(InviteAppLink.wrap("hub.example.org", invite + "\n"))
    }

    @Test
    fun supportsEnrollWithSlashAndCaseInsensitiveFlashSchemeAndOriginExtraction() {
        val slashEnroll = "FLASH://enroll/?server=https%3A%2F%2Fhub.example.org&token=abc"
        val wrappedEnroll = assertNotNull(InviteAppLink.wrap("hub.example.org", slashEnroll))
        assertEquals("hub.example.org", InviteAppLink.extractOriginHost(wrappedEnroll))
        assertEquals(
            "flash://enroll/?server=https%3A%2F%2Fhub.example.org&token=abc",
            InviteAppLink.unwrap(wrappedEnroll),
        )

        val upperGroup = "FLASH://g/2/TokenWithCase_123"
        val wrappedGroup = assertNotNull(InviteAppLink.wrap("Join.Example.ORG:8443", upperGroup))
        val unwrapped = assertNotNull(InviteAppLink.unwrapWithOrigin(wrappedGroup))
        assertEquals("join.example.org:8443", unwrapped.originHost)
        assertEquals("flash://g/2/TokenWithCase_123", unwrapped.invite)
        assertEquals("TokenWithCase_123", InviteAppLink.hubGroupJoinToken(wrappedGroup))
        assertEquals("TokenWithCase_123", InviteAppLink.hubGroupJoinToken(upperGroup))
        assertNull(InviteAppLink.extractOriginHost(upperGroup))
    }

    // SCH-08 (review 2026-12-17): a hub reached by an IPv6 literal can still wrap and unwrap its invites.
    @Test
    fun anIpv6LiteralHostWrapsAndUnwraps() {
        val invite = "flash://g/1/exampleCredential"
        val link = assertNotNull(InviteAppLink.wrap("[2001:DB8::1]:8443", invite))
        assertEquals("[2001:db8::1]:8443", InviteAppLink.extractOriginHost(link))
        assertEquals(invite, InviteAppLink.unwrap(link, "[2001:db8::1]:8443"))
        assertNotNull(InviteAppLink.wrap("[::ffff:192.0.2.1]", invite))
        assertNull(InviteAppLink.wrap("[2001:db8:::1]", invite))
        assertNull(InviteAppLink.wrap("[12345::1]", invite))
        assertNull(InviteAppLink.wrap("[2001:db8::1]:0", invite))
        assertNull(InviteAppLink.wrap("[2001:db8::1", invite))
    }
}
