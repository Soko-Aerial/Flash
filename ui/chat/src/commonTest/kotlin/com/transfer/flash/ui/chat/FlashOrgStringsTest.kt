package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Plan B Section 9: Canonical user-facing strings verification.
 * Verifies that all constants match Section 9 verbatim and that formatting helpers behave correctly.
 */
class FlashOrgStringsTest {

    @Test
    fun `ORGT_U35_plan_b_section_9_exact_strings_verbatim_match`() {
        // Table 9 exact strings from HUB-OFFLINE-ORG-TRUST-PLAN.md
        assertEquals(
            "Colleague trust valid until %s",
            FlashOrgStrings.ORG_TRUST_VALID,
            "org_trust_valid must match Plan B §9 verbatim",
        )
        assertEquals(
            "Connect to the company network within %d days to keep chatting with colleagues offline.",
            FlashOrgStrings.ORG_TRUST_EXPIRING,
            "org_trust_expiring must match Plan B §9 verbatim",
        )
        assertEquals(
            "Reconnect to your company network to chat with colleagues who are not paired with you.",
            FlashOrgStrings.ORG_TRUST_EXPIRED,
            "org_trust_expired must match Plan B §9 verbatim",
        )
        assertEquals(
            "Connect to the company network once to load your colleagues.",
            FlashOrgStrings.ORG_TRUST_NEVER,
            "org_trust_never must match Plan B §9 verbatim",
        )
        assertEquals(
            "This company server does not support offline colleague chat yet.",
            FlashOrgStrings.ORG_TRUST_UNSUPPORTED,
            "org_trust_unsupported must match Plan B §9 verbatim",
        )
        assertEquals(
            "Your device clock looks wrong. Colleague trust may fail until it is fixed.",
            FlashOrgStrings.ORG_TRUST_CLOCK,
            "org_trust_clock must match Plan B §9 verbatim",
        )
        assertEquals(
            "Your device identity changed. Rejoin your organisation to chat with colleagues again.",
            FlashOrgStrings.ORG_TRUST_IDENTITY,
            "org_trust_identity must match Plan B §9 verbatim",
        )
        assertEquals(
            "Colleague · verified by %s",
            FlashOrgStrings.ORG_CHIP_COLLEAGUE,
            "org_chip_colleague must match Plan B §9 verbatim",
        )
        assertEquals(
            "Colleague verified by the company server",
            FlashOrgStrings.ORG_CHIP_A11Y,
            "org_chip_a11y must match Plan B §9 verbatim",
        )
        assertEquals(
            "Colleagues are verified by your company's server. Pair with someone when you need to be sure it is really them.",
            FlashOrgStrings.ORG_HONESTY_LINE,
            "org_honesty_line must match Plan B §9 verbatim",
        )
        assertEquals(
            "This person is not in your company directory.",
            FlashOrgStrings.ORG_START_NOT_MEMBER,
            "org_start_not_member must match Plan B §9 verbatim",
        )
        assertEquals(
            "That is you.",
            FlashOrgStrings.ORG_START_SELF,
            "org_start_self must match Plan B §9 verbatim",
        )
        assertEquals(
            "This person is no longer part of your organisation.",
            FlashOrgStrings.ORG_START_REMOVED,
            "org_start_removed must match Plan B §9 verbatim",
        )
        assertEquals(
            "Reconnect to your company network to start a chat with this colleague.",
            FlashOrgStrings.ORG_START_EXPIRED,
            "org_start_expired must match Plan B §9 verbatim",
        )
        assertEquals(
            "You are no longer part of this organisation. Your old messages stay here.",
            FlashOrgStrings.ORG_READONLY,
            "org_readonly must match Plan B §9 verbatim",
        )
        assertEquals(
            "Waiting for your next company sync.",
            FlashOrgStrings.ORG_WAITING_SYNC,
            "org_waiting_sync must match Plan B §9 verbatim",
        )
        assertEquals(
            "Group messages sent through your company's server can be read by it. Messages sent directly between phones are encrypted.",
            FlashOrgStrings.ORG_GROUP_UNSEALED,
            "org_group_unsealed must match Plan B §9 verbatim",
        )
        assertEquals(
            "This colleague can't be reached through the Hub. Their department may be hidden or closed to other departments.",
            FlashOrgStrings.HUB_PEER_NOT_VISIBLE_BODY,
            "hub_peer_not_visible_body must match CROSS-DEPARTMENT-RELAY-FIX §2.5 verbatim",
        )
        assertEquals("1 member can't be reached through the Hub", FlashOrgStrings.groupMembersNotVisibleText(1))
        assertEquals("3 members can't be reached through the Hub", FlashOrgStrings.groupMembersNotVisibleText(3))
        assertEquals("Display name", FlashOrgStrings.DEVICE_NAME_TITLE)
        assertEquals("Visible to nearby devices", FlashOrgStrings.DEVICE_NAME_SUBTITLE)
        assertEquals("Name set by your organisation", FlashOrgStrings.DEVICE_NAME_ADMIN_LOCKED)
        assertEquals("Will update when connected to your hub", FlashOrgStrings.DEVICE_NAME_QUEUED)
        assertEquals("Enter a valid name", FlashOrgStrings.DEVICE_NAME_INVALID)
    }

    @Test
    fun `ORGT_U35_chipText_formatting_with_orgName_and_fallback`() {
        // Explicit organization name
        assertEquals(
            "Colleague · verified by Acme Corp",
            FlashOrgStrings.chipText("Acme Corp"),
        )
        // Whitespace trimming
        assertEquals(
            "Colleague · verified by Initech",
            FlashOrgStrings.chipText("  Initech  "),
        )
        // Null fallback to default "company server"
        assertEquals(
            "Colleague · verified by company server",
            FlashOrgStrings.chipText(null),
        )
        // Empty string fallback
        assertEquals(
            "Colleague · verified by company server",
            FlashOrgStrings.chipText(""),
        )
        // Blank string fallback
        assertEquals(
            "Colleague · verified by company server",
            FlashOrgStrings.chipText("   \t\n  "),
        )
    }
}
