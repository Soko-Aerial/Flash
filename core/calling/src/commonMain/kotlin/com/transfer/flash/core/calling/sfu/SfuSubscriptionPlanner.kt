package com.transfer.flash.core.calling.sfu

/** Active SFU remote track subscription tracked by its receiver-side `mid`. */
public data class SfuSubscribedSlot(
    public val mid: String,
    public val publisherDeviceId: String,
    public val kind: String,
    public val publisherGeneration: Int = 1,
)

/** Exact diff computed by [SfuSubscriptionPlanner.plan]. */
public data class SfuSubscriptionDiff(
    public val toSubscribe: List<SfuRemoteTrackSpec>,
    public val toUnsubscribeMids: List<String>,
    public val desiredVideoPeers: Set<String>,
    public val desiredAudioPeers: Set<String>,
) {
    public val isEmpty: Boolean get() = toSubscribe.isEmpty() && toUnsubscribeMids.isEmpty()
}

/**
 * Pure visible-tile SFU subscription planner (INTERNET-CALLS-CLOUDFLARE-PLAN §6.3, ADR-398):
 * - Always subscribes to **audio** from every active remote publisher in the call.
 * - Subscribes to **at most 4 videos** ([MAX_VIDEO_SUBSCRIPTIONS]), or fewer when [videoReceiveLimit]
 *   is lower (e.g. LOW tier = 1, "Show fewer" = 1) or [dataSaver] is enabled (0).
 * - Video priority order: presenter → pinned (`videoFocus`) → followed speaker → visible tiles → remaining publishers.
 * - Unsubscribes any track whose publisher left, turned off video, fell out of the top-N video window,
 *   or rotated to a newer SFU `publisherGeneration` (so stale tracks are cleanly replaced).
 */
public object SfuSubscriptionPlanner {
    public const val MAX_VIDEO_SUBSCRIPTIONS: Int = 4
    public const val KIND_AUDIO: String = "audio"
    public const val KIND_VIDEO: String = "video"

    public fun plan(
        localDeviceId: String,
        activePublishers: List<String>,
        publishersWithVideo: Set<String>,
        publisherGenerations: Map<String, Int> = emptyMap(),
        currentSubscriptions: Collection<SfuSubscribedSlot>,
        callIsVideo: Boolean,
        dataSaver: Boolean = false,
        videoReceiveLimit: Int = MAX_VIDEO_SUBSCRIPTIONS,
        presenterPeerId: String? = null,
        pinnedPeerId: String? = null,
        followedSpeakerPeerId: String? = null,
        visiblePeerIds: List<String> = emptyList(),
    ): SfuSubscriptionDiff {
        val remotePublishers = activePublishers.filter { it.isNotBlank() && it != localDeviceId }.distinct()
        val desiredAudioPeers = LinkedHashSet(remotePublishers)

        val effectiveVideoCap = if (!callIsVideo || dataSaver) {
            0
        } else {
            videoReceiveLimit.coerceIn(0, MAX_VIDEO_SUBSCRIPTIONS)
        }

        val desiredVideoPeers = LinkedHashSet<String>()
        if (effectiveVideoCap > 0) {
            val priorityOrder = buildList {
                presenterPeerId?.let(::add)
                pinnedPeerId?.let(::add)
                followedSpeakerPeerId?.let(::add)
                addAll(visiblePeerIds)
                addAll(remotePublishers)
            }
            for (peer in priorityOrder) {
                if (desiredVideoPeers.size >= effectiveVideoCap) break
                if (peer != localDeviceId && peer in desiredAudioPeers && peer in publishersWithVideo) {
                    desiredVideoPeers += peer
                }
            }
        }

        val desiredKeys = LinkedHashSet<Pair<String, String>>()
        for (peer in desiredAudioPeers) desiredKeys += peer to KIND_AUDIO
        for (peer in desiredVideoPeers) desiredKeys += peer to KIND_VIDEO

        val toUnsubscribeMids = ArrayList<String>()
        val keptKeys = HashSet<Pair<String, String>>()
        for (slot in currentSubscriptions) {
            val key = slot.publisherDeviceId to slot.kind
            val currentGen = publisherGenerations[slot.publisherDeviceId] ?: slot.publisherGeneration
            val stillWanted = key in desiredKeys && slot.publisherGeneration == currentGen
            if (stillWanted && keptKeys.add(key)) {
                // Keep this active subscription.
            } else {
                toUnsubscribeMids += slot.mid
            }
        }

        val toSubscribe = ArrayList<SfuRemoteTrackSpec>()
        for ((peer, kind) in desiredKeys) {
            if ((peer to kind) !in keptKeys) {
                toSubscribe += SfuRemoteTrackSpec(publisherDeviceId = peer, kind = kind)
            }
        }

        return SfuSubscriptionDiff(
            toSubscribe = toSubscribe,
            toUnsubscribeMids = toUnsubscribeMids,
            desiredVideoPeers = desiredVideoPeers,
            desiredAudioPeers = desiredAudioPeers,
        )
    }
}
