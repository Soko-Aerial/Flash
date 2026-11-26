@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.engine.group

import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.model.FlashDevice
import com.transfer.flash.core.messaging.model.FlashGroupMemberUi
import com.transfer.flash.core.swarm.model.PieceMath
import com.transfer.flash.core.swarm.model.SwarmManifest

/**
 * Sends a file or voice attachment to all members of a group (SW-1, SW-8).
 *
 * This unifies the previously duplicated fan-out loops in MainActivity and DesktopShell.
 * The loop generates a single shared message ID and wire file ID for the group attachment,
 * announces to each member with a unique recipient transfer ID, transfers the file
 * to announced members (via swarm pull or legacy direct push), and records the single sender bubble.
 */
public class GroupFileSender(
    private val localDeviceId: () -> String,
    private val groupMembers: suspend (groupId: String) -> List<FlashGroupMemberUi>,
    private val deviceFor: (memberId: String, memberName: String) -> FlashDevice,
    private val announce: suspend (
        groupId: String,
        recipientDeviceId: String,
        messageId: String,
        transferId: String,
        wireFileId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        root: String?,
        pieceSize: Int?,
        swarm: Int?,
        rootSig: String?,
    ) -> Boolean,
    private val sendFile: suspend (
        targetDevice: FlashDevice,
        uri: String,
        displayName: String,
        sizeBytes: Long,
        transferId: String,
        wireFileId: String,
    ) -> Unit,
    private val sendGroupAttachment: suspend (
        groupId: String,
        messageId: String,
        transferId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        localPath: String,
        voiceDurationMs: Long,
        voiceAmplitudes: List<Int>,
    ) -> Unit,
    private val idFactory: () -> String,
    private val isV2Group: (suspend (groupId: String) -> Boolean)? = null,
    private val peerFeatures: ((peerId: String) -> Set<String>)? = null,
    private val prepareSwarmOrigin: (suspend (
        groupId: String,
        messageId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        uri: String,
    ) -> Pair<SwarmManifest, String>?)? = null,
    /**
     * Keeps the swarm offer (root, piece size, origin signature) on the sender's row even when no member was announced
     * to as a swarm, so a member that connects later learns of the file through catch-up (ERROR-117).
     */
    private val recordSwarmOffer: ((messageId: String, root: String, pieceSize: Int, rootSig: String) -> Unit)? = null,
    /**
     * Sends the file through the hub for the members the direct pipeline could not reach (ADR-217): it uploads once, links the
     * upload to the group message [messageId] and returns the hub transfer id, or null when the hub cannot carry it now.
     */
    private val hubGroupFile: (suspend (
        groupId: String,
        messageId: String,
        uri: String,
        displayName: String,
        mimeType: String,
        sizeBytes: Long,
        recipients: List<String>,
    ) -> String?)? = null,
    /**
     * Optional bounded LAN dial-on-demand hook invoked before reading [peerFeatures] when a member
     * does not currently have a live session, avoiding premature fallback to legacy push or Hub.
     */
    private val ensureSession: (suspend (peerId: String) -> Boolean)? = null,
) {
    public constructor(
        localDeviceId: () -> String,
        groupMembers: suspend (groupId: String) -> List<FlashGroupMemberUi>,
        deviceFor: (memberId: String, memberName: String) -> FlashDevice,
        announce: suspend (
            groupId: String,
            recipientDeviceId: String,
            messageId: String,
            transferId: String,
            wireFileId: String,
            fileName: String,
            mimeType: String,
            sizeBytes: Long,
        ) -> Boolean,
        sendFile: suspend (
            targetDevice: FlashDevice,
            uri: String,
            displayName: String,
            sizeBytes: Long,
            transferId: String,
            wireFileId: String,
        ) -> Unit,
        sendGroupAttachment: suspend (
            groupId: String,
            messageId: String,
            transferId: String,
            fileName: String,
            mimeType: String,
            sizeBytes: Long,
            localPath: String,
            voiceDurationMs: Long,
            voiceAmplitudes: List<Int>,
        ) -> Unit,
        idFactory: () -> String,
    ) : this(
        localDeviceId = localDeviceId,
        groupMembers = groupMembers,
        deviceFor = deviceFor,
        announce = { g, r, m, t, w, f, mime, s, _, _, _, _ ->
            announce(g, r, m, t, w, f, mime, s)
        },
        sendFile = sendFile,
        sendGroupAttachment = sendGroupAttachment,
        idFactory = idFactory,
        isV2Group = null,
        peerFeatures = null,
        prepareSwarmOrigin = null,
    )

    public suspend fun send(
        groupId: String,
        uri: String,
        displayName: String,
        sizeBytes: Long,
        mimeType: String,
        voiceDurationMs: Long = 0L,
        voiceAmplitudes: List<Int> = emptyList(),
    ) {
        val sharedMessageId = idFactory()
        val myId = localDeviceId()
        val members = groupMembers(groupId).filter { it.id != myId }

        val isSwarmable = voiceDurationMs == 0L &&
            PieceMath.choosePieceSize(sizeBytes) != null &&
            isV2Group?.invoke(groupId) == true &&
            prepareSwarmOrigin != null

        val swarmOrigin = if (isSwarmable) {
            prepareSwarmOrigin!!.invoke(groupId, sharedMessageId, displayName, mimeType, sizeBytes, uri)
        } else {
            null
        }
        val swarmWireFileId = swarmOrigin?.let { idFactory() }

        // PROBE group.file.fanout: who got a swarm offer, who got the whole file, who got nothing and why (the owner's
        // ERROR-117 test could not tell "peer did not advertise sw1" from "peer was not connected"; both read as noFeatures).
        var swarmOffers = 0
        var wholeFiles = 0
        var notReached = 0
        var noFeatures = 0
        val unreached = mutableListOf<String>()
        for (member in members) {
            val recipientTransferId = idFactory()
            var features = peerFeatures?.invoke(member.id).orEmpty()
            if (features.isEmpty() && ensureSession != null) {
                ensureSession.invoke(member.id)
                features = peerFeatures?.invoke(member.id).orEmpty()
            }
            val useSwarmForPeer = swarmOrigin != null && "sw1" in features
            // Whole-file route ownership binds the wire ID to one recipient.
            val wireFileId = swarmWireFileId?.takeIf { useSwarmForPeer } ?: idFactory()
            if (features.isEmpty()) noFeatures++

            val announced = if (useSwarmForPeer) {
                val (manifest, rootSig) = swarmOrigin!!
                announce(
                    groupId,
                    member.id,
                    sharedMessageId,
                    recipientTransferId,
                    wireFileId,
                    displayName,
                    mimeType,
                    sizeBytes,
                    manifest.root.hex,
                    manifest.pieceSize,
                    1,
                    rootSig,
                )
            } else {
                announce(
                    groupId,
                    member.id,
                    sharedMessageId,
                    recipientTransferId,
                    wireFileId,
                    displayName,
                    mimeType,
                    sizeBytes,
                    null,
                    null,
                    null,
                    null,
                )
            }
            if (!announced) {
                notReached++
                unreached += member.id
                continue
            }
            if (useSwarmForPeer) swarmOffers++ else wholeFiles++

            // If peer is using swarm, they pull chunks themselves via FSW1 frames.
            // Only non-swarm peers receive the legacy direct push stream via sendFile.
            if (!useSwarmForPeer) {
                val targetDevice = deviceFor(member.id, member.name)
                sendFile(
                    targetDevice,
                    uri,
                    displayName,
                    sizeBytes,
                    recipientTransferId,
                    wireFileId,
                )
            }
        }
        // ADR-217: whoever could not be reached is sent the file through the hub, one upload for all of them.
        val hubTransferId = if (unreached.isEmpty()) null else hubGroupFile?.invoke(groupId, sharedMessageId, uri, displayName, mimeType, sizeBytes, unreached)
        FlashProbe.emit(
            "group.file.fanout",
            "group" to FlashProbe.short(groupId),
            "members" to members.size,
            "swarmable" to (swarmOrigin != null),
            "swarmOffers" to swarmOffers,
            "wholeFiles" to wholeFiles,
            "notReached" to notReached,
            "noFeatures" to noFeatures,
            "hub" to (hubTransferId != null),
        )
        if (swarmOrigin != null) {
            val (manifest, rootSig) = swarmOrigin
            recordSwarmOffer?.invoke(sharedMessageId, manifest.root.hex, manifest.pieceSize, rootSig)
        }
        // When nobody got the file directly, the bubble shows the hub upload's progress; otherwise it shows the direct send's.
        val bubbleTransferId = if (hubTransferId != null && swarmOffers + wholeFiles == 0) hubTransferId else sharedMessageId
        sendGroupAttachment(
            groupId,
            sharedMessageId,
            bubbleTransferId,
            displayName,
            mimeType,
            sizeBytes,
            uri,
            voiceDurationMs,
            voiceAmplitudes,
        )
    }
}
