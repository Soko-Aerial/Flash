package com.transfer.flash.core.calling.sfu

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SfuSubscriptionPlannerTest {

    @Test
    fun eightPersonCallSubscribesAllSevenAudiosAndAtMostFourVideos() {
        val peers = listOf("p1", "p2", "p3", "p4", "p5", "p6", "p7")
        val diff = SfuSubscriptionPlanner.plan(
            localDeviceId = "me",
            activePublishers = listOf("me") + peers,
            publishersWithVideo = peers.toSet(),
            currentSubscriptions = emptyList(),
            callIsVideo = true,
            visiblePeerIds = listOf("p3", "p4", "p5", "p6", "p7"),
        )

        assertEquals(peers.toSet(), diff.desiredAudioPeers)
        assertEquals(4, diff.desiredVideoPeers.size)
        assertEquals(setOf("p3", "p4", "p5", "p6"), diff.desiredVideoPeers)
        assertEquals(7, diff.toSubscribe.count { it.kind == SfuSubscriptionPlanner.KIND_AUDIO })
        assertEquals(4, diff.toSubscribe.count { it.kind == SfuSubscriptionPlanner.KIND_VIDEO })
        assertTrue(diff.toUnsubscribeMids.isEmpty())
    }

    @Test
    fun presenterPinnedAndSpeakerTakePriorityOverVisibleGrid() {
        val peers = listOf("p1", "p2", "p3", "p4", "p5", "p6")
        val diff = SfuSubscriptionPlanner.plan(
            localDeviceId = "me",
            activePublishers = peers,
            publishersWithVideo = peers.toSet(),
            currentSubscriptions = emptyList(),
            callIsVideo = true,
            presenterPeerId = "p6",
            pinnedPeerId = "p5",
            followedSpeakerPeerId = "p4",
            visiblePeerIds = listOf("p1", "p2", "p3"),
        )

        assertEquals(setOf("p6", "p5", "p4", "p1"), diff.desiredVideoPeers)
    }

    @Test
    fun visibleTileSwapUnsubscribesEvictedVideoAndKeepsAllAudio() {
        val peers = listOf("p1", "p2", "p3", "p4", "p5")
        val existing = listOf(
            SfuSubscribedSlot("m-a1", "p1", SfuSubscriptionPlanner.KIND_AUDIO, 1),
            SfuSubscribedSlot("m-a2", "p2", SfuSubscriptionPlanner.KIND_AUDIO, 1),
            SfuSubscribedSlot("m-a3", "p3", SfuSubscriptionPlanner.KIND_AUDIO, 1),
            SfuSubscribedSlot("m-a4", "p4", SfuSubscriptionPlanner.KIND_AUDIO, 1),
            SfuSubscribedSlot("m-a5", "p5", SfuSubscriptionPlanner.KIND_AUDIO, 1),
            SfuSubscribedSlot("m-v1", "p1", SfuSubscriptionPlanner.KIND_VIDEO, 1),
            SfuSubscribedSlot("m-v2", "p2", SfuSubscriptionPlanner.KIND_VIDEO, 1),
            SfuSubscribedSlot("m-v3", "p3", SfuSubscriptionPlanner.KIND_VIDEO, 1),
            SfuSubscribedSlot("m-v4", "p4", SfuSubscriptionPlanner.KIND_VIDEO, 1),
        )

        val diff = SfuSubscriptionPlanner.plan(
            localDeviceId = "me",
            activePublishers = peers,
            publishersWithVideo = peers.toSet(),
            currentSubscriptions = existing,
            callIsVideo = true,
            pinnedPeerId = "p5",
            visiblePeerIds = listOf("p1", "p2", "p3", "p4"),
        )

        assertEquals(listOf("m-v4"), diff.toUnsubscribeMids)
        assertEquals(listOf(SfuRemoteTrackSpec("p5", SfuSubscriptionPlanner.KIND_VIDEO)), diff.toSubscribe)
    }

    @Test
    fun dataSaverOrLowLimitReducesVideoWithoutDroppingAudio() {
        val peers = listOf("p1", "p2", "p3")
        val dataSaverDiff = SfuSubscriptionPlanner.plan(
            localDeviceId = "me",
            activePublishers = peers,
            publishersWithVideo = peers.toSet(),
            currentSubscriptions = emptyList(),
            callIsVideo = true,
            dataSaver = true,
        )
        assertEquals(peers.toSet(), dataSaverDiff.desiredAudioPeers)
        assertTrue(dataSaverDiff.desiredVideoPeers.isEmpty())

        val lowTierDiff = SfuSubscriptionPlanner.plan(
            localDeviceId = "me",
            activePublishers = peers,
            publishersWithVideo = peers.toSet(),
            currentSubscriptions = emptyList(),
            callIsVideo = true,
            videoReceiveLimit = 1,
            followedSpeakerPeerId = "p2",
        )
        assertEquals(setOf("p2"), lowTierDiff.desiredVideoPeers)
    }

    @Test
    fun publisherGenerationBumpUnsubscribesStaleMidAndResubscribes() {
        val existing = listOf(
            SfuSubscribedSlot("m-a1", "p1", SfuSubscriptionPlanner.KIND_AUDIO, 1),
            SfuSubscribedSlot("m-v1", "p1", SfuSubscriptionPlanner.KIND_VIDEO, 1),
        )
        val diff = SfuSubscriptionPlanner.plan(
            localDeviceId = "me",
            activePublishers = listOf("p1"),
            publishersWithVideo = setOf("p1"),
            publisherGenerations = mapOf("p1" to 2),
            currentSubscriptions = existing,
            callIsVideo = true,
        )

        assertEquals(listOf("m-a1", "m-v1"), diff.toUnsubscribeMids)
        assertEquals(
            listOf(
                SfuRemoteTrackSpec("p1", SfuSubscriptionPlanner.KIND_AUDIO),
                SfuRemoteTrackSpec("p1", SfuSubscriptionPlanner.KIND_VIDEO),
            ),
            diff.toSubscribe,
        )
    }
}
