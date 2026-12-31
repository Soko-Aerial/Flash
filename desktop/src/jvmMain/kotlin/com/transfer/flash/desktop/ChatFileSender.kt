package com.transfer.flash.desktop

import com.transfer.flash.core.common.model.FlashDevice
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashTransportType
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.engine.group.GroupFileSender
import com.transfer.flash.core.messaging.FlashChatRepository
import com.transfer.flash.core.transfer.FlashTransferRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Sends a file into a chat: the bytes through the transfers, and the message through the chats.
 *
 * It asks for both at every send. The window's drop target lives as long as the window, from before the chats are ready,
 * and one that kept the first answer went on writing messages to the empty stand-in (ERROR-1187).
 */
internal class ChatFileSender(
    private val scope: CoroutineScope,
    private val transfers: () -> FlashTransferRepository,
    private val chats: () -> FlashChatRepository,
    private val transportOf: (deviceId: String) -> FlashTransportType?,
    private val groupSender: (FlashChatRepository, FlashTransferRepository) -> GroupFileSender,
) {
    fun send(
        peerId: String,
        peerName: String,
        isGroup: Boolean,
        uri: String,
        displayName: String,
        size: Long,
        mimeType: String = DesktopHelpers.guessMimeType(displayName),
        voiceDurationMs: Long = 0L,
        voiceAmplitudes: List<Int> = emptyList(),
    ) {
        val transfers = transfers()
        val chats = chats()
        if (isGroup) {
            val sender = groupSender(chats, transfers)
            scope.launch(Dispatchers.IO) {
                sender.send(
                    groupId = peerId,
                    uri = uri,
                    displayName = displayName,
                    sizeBytes = size,
                    mimeType = mimeType,
                    voiceDurationMs = voiceDurationMs,
                    voiceAmplitudes = voiceAmplitudes,
                )
            }
        } else {
            val device = device(peerId, peerName, transportOf)
            scope.launch(Dispatchers.IO) {
                val sent = transfers.sendFile(device, uri, displayName, size)
                if (sent is FlashResult.Success) {
                    chats.sendAttachment(
                        conversationId = peerId,
                        transferId = sent.value.value,
                        fileName = displayName,
                        mimeType = mimeType,
                        sizeBytes = size,
                        localPath = uri,
                        voiceDurationMs = voiceDurationMs,
                        voiceAmplitudes = voiceAmplitudes,
                    )
                }
            }
        }
    }

    companion object {
        fun of(engine: DesktopEngine, scope: CoroutineScope): ChatFileSender {
            val transportOf = { id: String ->
                engine.discovery.discoveredEndpoints.value.firstOrNull { it.deviceId.value == id }?.transportType
            }
            return ChatFileSender(
                scope = scope,
                transfers = { engine.transfers },
                chats = { engine.chats },
                transportOf = transportOf,
                groupSender = { chats, transfers -> groupSender(engine, chats, transfers, transportOf) },
            )
        }

        private fun device(id: String, name: String, transportOf: (String) -> FlashTransportType?) = FlashDevice(
            id = FlashDeviceId(id),
            friendlyName = name,
            transportType = transportOf(id) ?: FlashTransportType.LAN,
        )

        private fun groupSender(
            engine: DesktopEngine,
            chats: FlashChatRepository,
            transfers: FlashTransferRepository,
            transportOf: (String) -> FlashTransportType?,
        ) = GroupFileSender(
            localDeviceId = { engine.localDeviceId },
            groupMembers = { groupId -> chats.groupMembers(groupId) },
            deviceFor = { memberId, memberName -> device(memberId, memberName, transportOf) },
            announce = { groupId, recipientDeviceId, messageId, transferId, wireFileId, fileName, mime, sizeBytes, root, pieceSize, swarm, rootSig ->
                chats.beginGroupAttachment(
                    groupId = groupId,
                    recipientDeviceId = recipientDeviceId,
                    messageId = messageId,
                    transferId = transferId,
                    wireFileId = wireFileId,
                    fileName = fileName,
                    mimeType = mime,
                    sizeBytes = sizeBytes,
                    root = root,
                    pieceSize = pieceSize,
                    swarm = swarm,
                    rootSig = rootSig,
                )
            },
            sendFile = { targetDevice, fileUri, fileName, sizeBytes, transferId, wireFileId ->
                transfers.sendFile(
                    targetDevice,
                    fileUri,
                    fileName,
                    sizeBytes,
                    transferId = transferId,
                    wireFileId = wireFileId,
                )
            },
            sendGroupAttachment = { groupId, messageId, transferId, fileName, mime, sizeBytes, localPath, dur, amps ->
                chats.sendGroupAttachment(
                    conversationId = groupId,
                    messageId = messageId,
                    transferId = transferId,
                    fileName = fileName,
                    mimeType = mime,
                    sizeBytes = sizeBytes,
                    localPath = localPath,
                    voiceDurationMs = dur,
                    voiceAmplitudes = amps,
                )
            },
            idFactory = { java.util.UUID.randomUUID().toString() },
            isV2Group = { groupId -> chats.isV2Group(groupId) },
            peerFeatures = { id -> engine.peerFeatures(id) },
            ensureSession = { id -> engine.ensurePeerSession(id) },
            prepareSwarmOrigin = { groupId, messageId, fileName, mime, sizeBytes, fileUri ->
                engine.prepareSwarmOrigin(groupId, messageId, fileName, mime, sizeBytes, fileUri)
            },
            recordSwarmOffer = { messageId, root, pieceSize, rootSig ->
                chats.recordSwarmOffer(messageId, root, pieceSize, rootSig)
            },
            hubGroupFile = { groupId, messageId, fileUri, fileName, _, sizeBytes, recipients ->
                engine.sendGroupFileThroughHub(groupId, messageId, fileUri, fileName, sizeBytes, recipients)
            },
        )
    }
}
