package com.transfer.flash.core.messaging

import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.core.messaging.model.FlashSelfMembership
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * F5: when a chat header may offer its call buttons.
 *
 * The relay-only switch with no TURN server is an absolute veto because `resolveCallIce` refuses
 * every path in that state — LAN included — so the button would be a dead tap. Everything else
 * keeps the pre-existing rule: a LAN peer is always callable, a relayed or colleague peer needs the
 * hub route, and an unknown transport is optimistic.
 */
class CallActionVisibilityTest {

    @Test
    fun `the relay-only veto hides calls on every transport`() {
        for (transport in FlashNetworkTransport.entries) {
            assertFalse(
                directCallActionsVisible(
                    transport = transport,
                    isColleaguePeer = true,
                    offLanCallSupported = true,
                    forbiddenByRelayOnly = true,
                ),
                "transport=$transport must be hidden under relay-only without TURN",
            )
        }
    }

    @Test
    fun `a LAN peer stays callable without the hub`() {
        assertTrue(
            directCallActionsVisible(
                transport = FlashNetworkTransport.Lan,
                isColleaguePeer = false,
                offLanCallSupported = false,
                forbiddenByRelayOnly = false,
            ),
        )
    }

    @Test
    fun `a relayed peer needs the hub route`() {
        assertFalse(
            directCallActionsVisible(
                transport = FlashNetworkTransport.Relay,
                isColleaguePeer = false,
                offLanCallSupported = false,
                forbiddenByRelayOnly = false,
            ),
        )
        assertTrue(
            directCallActionsVisible(
                transport = FlashNetworkTransport.Relay,
                isColleaguePeer = false,
                offLanCallSupported = true,
                forbiddenByRelayOnly = false,
            ),
        )
    }

    @Test
    fun `a colleague needs the hub route but an unknown peer is optimistic`() {
        assertFalse(
            directCallActionsVisible(
                transport = FlashNetworkTransport.Unknown,
                isColleaguePeer = true,
                offLanCallSupported = false,
                forbiddenByRelayOnly = false,
            ),
        )
        assertTrue(
            directCallActionsVisible(
                transport = FlashNetworkTransport.Unknown,
                isColleaguePeer = false,
                offLanCallSupported = false,
                forbiddenByRelayOnly = false,
            ),
        )
    }

    @Test
    fun `a group needs an active membership and no relay-only veto`() {
        assertTrue(groupCallActionsVisible(FlashSelfMembership.Active, forbiddenByRelayOnly = false))
        assertFalse(groupCallActionsVisible(FlashSelfMembership.Active, forbiddenByRelayOnly = true))
        assertFalse(groupCallActionsVisible(FlashSelfMembership.Left, forbiddenByRelayOnly = false))
        assertFalse(groupCallActionsVisible(FlashSelfMembership.Removed, forbiddenByRelayOnly = false))
    }
}
