package com.transfer.flash.core.calling.sfu

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GroupCallRouteSelectorTest {

    @Test
    fun allLanPeersWithoutRelayOnlySelectLanMeshEvenWhenSfuAvailable() {
        val route = GroupCallRouteSelector.selectOutgoingRoute(
            allLanReachable = true,
            userRelayOnly = false,
            hubSupportsSfu = true,
            allMembersSupportSfu = true,
            hasGroupMediaKey = true,
        )
        assertEquals(GroupCallRoute.LAN_MESH, route)
    }

    @Test
    fun internetPeerWithHubPeerCapAndGroupKeySelectsCloudflareSfu() {
        val route = GroupCallRouteSelector.selectOutgoingRoute(
            allLanReachable = false,
            userRelayOnly = false,
            hubSupportsSfu = true,
            allMembersSupportSfu = true,
            hasGroupMediaKey = true,
        )
        assertEquals(GroupCallRoute.CLOUDFLARE_SFU, route)
    }

    @Test
    fun relayOnlyOverridesLanAndSelectsSfuWhenEligible() {
        val route = GroupCallRouteSelector.selectOutgoingRoute(
            allLanReachable = true,
            userRelayOnly = true,
            hubSupportsSfu = true,
            allMembersSupportSfu = true,
            hasGroupMediaKey = true,
        )
        assertEquals(GroupCallRoute.CLOUDFLARE_SFU, route)
    }

    @Test
    fun mixedBuildsFallbackToTurnMeshSoCallNeverSplits() {
        val route = GroupCallRouteSelector.selectOutgoingRoute(
            allLanReachable = false,
            userRelayOnly = false,
            hubSupportsSfu = true,
            allMembersSupportSfu = false,
            hasGroupMediaKey = true,
        )
        assertEquals(GroupCallRoute.TURN_MESH, route)
    }

    @Test
    fun hubWithoutSfuFallsBackToTurnMesh() {
        val route = GroupCallRouteSelector.selectOutgoingRoute(
            allLanReachable = false,
            userRelayOnly = false,
            hubSupportsSfu = false,
            allMembersSupportSfu = true,
            hasGroupMediaKey = true,
        )
        assertEquals(GroupCallRoute.TURN_MESH, route)
    }

    @Test
    fun missingGroupMediaKeyFailsClosedToTurnMeshNeverCleartextSfu() {
        val route = GroupCallRouteSelector.selectOutgoingRoute(
            allLanReachable = false,
            userRelayOnly = false,
            hubSupportsSfu = true,
            allMembersSupportSfu = true,
            hasGroupMediaKey = false,
        )
        assertEquals(GroupCallRoute.TURN_MESH, route)
    }

    @Test
    fun inboundRouteMatchesInviteOrDeclinesRatherThanSplitting() {
        assertEquals(
            GroupCallRoute.TURN_MESH,
            GroupCallRouteSelector.resolveInboundRoute(
                inviteRequestsSfu = false,
                localSupportsSfu = true,
                hubSupportsSfu = true,
                hasGroupMediaKey = true,
            ),
        )
        assertEquals(
            GroupCallRoute.CLOUDFLARE_SFU,
            GroupCallRouteSelector.resolveInboundRoute(
                inviteRequestsSfu = true,
                localSupportsSfu = true,
                hubSupportsSfu = true,
                hasGroupMediaKey = true,
            ),
        )
        assertNull(
            GroupCallRouteSelector.resolveInboundRoute(
                inviteRequestsSfu = true,
                localSupportsSfu = false,
                hubSupportsSfu = true,
                hasGroupMediaKey = true,
            ),
        )
        assertNull(
            GroupCallRouteSelector.resolveInboundRoute(
                inviteRequestsSfu = true,
                localSupportsSfu = true,
                hubSupportsSfu = false,
                hasGroupMediaKey = true,
            ),
        )
        assertNull(
            GroupCallRouteSelector.resolveInboundRoute(
                inviteRequestsSfu = true,
                localSupportsSfu = true,
                hubSupportsSfu = true,
                hasGroupMediaKey = false,
            ),
        )
    }
}
