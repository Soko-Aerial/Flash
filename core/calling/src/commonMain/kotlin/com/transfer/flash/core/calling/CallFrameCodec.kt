package com.transfer.flash.core.calling.protocol

import com.transfer.flash.core.calling.model.FlashCallReactionKind
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.protocol.FlashTextFraming
import com.transfer.flash.core.common.perf.FlashNetworkBand

/**
 * Encodes and decodes [CallWireFrame]s to/from `FLASH_CALL` text frames (C7, ADR-025).
 *
 * Wire format (docs/protocol.md "Calling"):
 * `FLASH_CALL action=<action> callId=<uuid> from=<id> [action-specific fields]`
 *
 * SDP payloads and ICE candidates are escaped with the standard Flash rules
 * (`%25`, `%20`, `%3D`), so multi-KB offers ride the same text-frame path as chat.
 *
 * Wire quirk: the framing layer trims leading/trailing whitespace from the whole
 * frame, so an SDP's final CRLF is lost in transit. libwebrtc's SDP parser splits
 * on CRLF and tolerates the missing terminator, so this is semantically harmless —
 * but callers comparing SDP strings byte-for-byte after a round trip must trim first.
 *
 * ### SDP transport hardening (ERROR-024, ADR-027)
 *
 * `sdp` fields in [CallWireFrame.Offer] / [CallWireFrame.Answer] are base64-encoded
 * (RFC 4648, see [Base64]) before escaping. This makes SDP payloads immune to any
 * whitespace/newline/escape artifact in the text-framing layer: the wire only ever
 * carries `[A-Za-z0-9+/=]` for the SDP body. Older peers that still send raw SDP
 * (pre-hardening builds) are handled by a fallback in [decode].
 */
@OptIn(FlashInternalApi::class)
public object CallFrameCodec {

    public const val PREFIX: String = "FLASH_CALL"

    /** Encodes [frame] to a single-line text frame. */
    public fun encode(frame: CallWireFrame): String {
        val fields = when (frame) {
            is CallWireFrame.Invite -> listOf(
                "action" to "invite",
                "callId" to frame.callId,
                "from" to frame.from,
                "name" to frame.callerName,
                "video" to frame.video.toString(),
            )
            is CallWireFrame.Accept -> listOf(
                "action" to "accept",
                "callId" to frame.callId,
                "from" to frame.from,
            )
            is CallWireFrame.Decline -> listOf(
                "action" to "decline",
                "callId" to frame.callId,
                "from" to frame.from,
            )
            is CallWireFrame.Hangup -> listOf(
                "action" to "hangup",
                "callId" to frame.callId,
                "from" to frame.from,
            )
            is CallWireFrame.Offer -> listOf(
                "action" to "offer",
                "callId" to frame.callId,
                "from" to frame.from,
                // Base64-encoded so no escape/trim artifact can corrupt the SDP (ERROR-024).
                "sdp" to Base64.encodeUtf8(frame.sdp),
            )
            is CallWireFrame.Answer -> listOf(
                "action" to "answer",
                "callId" to frame.callId,
                "from" to frame.from,
                "sdp" to Base64.encodeUtf8(frame.sdp),
            )
            is CallWireFrame.IceCandidate -> listOf(
                "action" to "ice",
                "callId" to frame.callId,
                "from" to frame.from,
                "mid" to (frame.sdpMid ?: ""),
                "index" to frame.sdpMLineIndex.toString(),
                "candidate" to frame.candidate,
            )
            is CallWireFrame.GroupInvite -> buildList {
                add("action" to "ginvite")
                add("callId" to frame.callId)
                add("groupId" to frame.groupId)
                add("from" to frame.from)
                add("name" to frame.callerName)
                add("video" to frame.video.toString())
                if (frame.members.isNotEmpty()) {
                    add("members" to frame.members.joinToString(","))
                }
                frame.band?.let { add("band" to it.wire) }
                if (frame.videoRequests) add("vr" to "1")
                if (frame.sfu) add("sfu" to "1")
            }
            is CallWireFrame.GroupAccept -> listOfNotNull(
                "action" to "gaccept",
                "callId" to frame.callId,
                "groupId" to frame.groupId,
                "from" to frame.from,
                frame.band?.let { "band" to it.wire },
                vr(frame.videoRequests),
                sfuFlag(frame.sfu),
                sfuGen(frame.sfuGeneration),
            )
            is CallWireFrame.GroupDecline -> listOf(
                "action" to "gdecline",
                "callId" to frame.callId,
                "groupId" to frame.groupId,
                "from" to frame.from,
            )
            is CallWireFrame.GroupFull -> listOf(
                "action" to "gfull",
                "callId" to frame.callId,
                "groupId" to frame.groupId,
                "from" to frame.from,
                "max" to frame.max.toString(),
            )
            is CallWireFrame.GroupJoin -> listOfNotNull(
                "action" to "gjoin",
                "callId" to frame.callId,
                "groupId" to frame.groupId,
                "from" to frame.from,
                "name" to frame.participantName,
                frame.band?.let { "band" to it.wire },
                vr(frame.videoRequests),
                sfuFlag(frame.sfu),
                sfuGen(frame.sfuGeneration),
            )
            is CallWireFrame.GroupHangup -> listOf(
                "action" to "ghangup",
                "callId" to frame.callId,
                "groupId" to frame.groupId,
                "from" to frame.from,
            )
            is CallWireFrame.GroupPresence -> listOfNotNull(
                "action" to "gpresence",
                "callId" to frame.callId,
                "groupId" to frame.groupId,
                "from" to frame.from,
                "name" to frame.callerName,
                "video" to frame.video.toString(),
                "count" to frame.participantCount.toString(),
                frame.band?.let { "band" to it.wire },
                vr(frame.videoRequests),
                frame.videoFree?.let { "vfree" to it.toString() },
                sfuFlag(frame.sfu),
                sfuGen(frame.sfuGeneration),
            )
            is CallWireFrame.VideoRequest -> listOf(
                "action" to "vreq",
                "callId" to frame.callId,
                "from" to frame.from,
                "seq" to frame.seq.toString(),
                "q" to frame.quality.toString(),
                "focus" to if (frame.focus) "1" else "0",
            )
            is CallWireFrame.VideoGrant -> listOf(
                "action" to "vgrant",
                "callId" to frame.callId,
                "from" to frame.from,
                "seq" to frame.seq.toString(),
                "q" to frame.quality.toString(),
            )
            is CallWireFrame.VideoDeny -> listOf(
                "action" to "vdeny",
                "callId" to frame.callId,
                "from" to frame.from,
                "seq" to frame.seq.toString(),
                "reason" to frame.reason.wire,
            )
            is CallWireFrame.VideoRelease -> listOf(
                "action" to "vrel",
                "callId" to frame.callId,
                "from" to frame.from,
                "seq" to frame.seq.toString(),
            )
            is CallWireFrame.GroupQuery -> listOf(
                "action" to "gquery",
                "callId" to frame.callId,
                "groupId" to frame.groupId,
                "from" to frame.from,
            )
            is CallWireFrame.Status -> listOfNotNull(
                "action" to "status",
                "callId" to frame.callId,
                "from" to frame.from,
                flag("mic", frame.micOn),
                flag("cam", frame.cameraOn),
                flag("hand", frame.handRaised),
                flag("rv", frame.receiveVideo),
                frame.reaction?.let { "react" to it.wire },
                frame.reaction?.let { "rseq" to frame.reactionSeq.toString() },
                flag("vu", frame.videoUpgrade),
                flag("ss", frame.sharing),
                frame.shareStartedAt?.takeIf { frame.sharing == true }?.let { "sst" to it.toString() },
            )
        }
        return FlashTextFraming.encodeFields(PREFIX, fields)
    }

    /**
     * Parses a text frame into a [CallWireFrame]. Returns null when [text] is not a
     * `FLASH_CALL` frame or carries an unknown action (forward compatibility: unknown
     * actions are ignored by callers).
     */
    public fun decode(text: String): CallWireFrame? {
        val fields = FlashTextFraming.parseFields(text, PREFIX) ?: return null
        val action = fields["action"] ?: return null
        val callId = fields["callId"] ?: return null
        val from = fields["from"] ?: return null
        return when (action) {
            "invite" -> CallWireFrame.Invite(
                callId = callId,
                from = from,
                callerName = fields["name"] ?: "Peer",
                video = fields["video"]?.toBooleanStrictOrNull() ?: false,
            )
            "accept" -> CallWireFrame.Accept(callId, from)
            "decline" -> CallWireFrame.Decline(callId, from)
            "hangup" -> CallWireFrame.Hangup(callId, from)
            "offer" -> CallWireFrame.Offer(
                callId = callId,
                from = from,
                sdp = decodeSdp(fields["sdp"]) ?: return null,
            )
            "answer" -> CallWireFrame.Answer(
                callId = callId,
                from = from,
                sdp = decodeSdp(fields["sdp"]) ?: return null,
            )
            "ice" -> CallWireFrame.IceCandidate(
                callId = callId,
                from = from,
                sdpMid = fields["mid"]?.ifBlank { null },
                sdpMLineIndex = fields["index"]?.toIntOrNull() ?: 0,
                candidate = fields["candidate"] ?: return null,
            )
            "ginvite" -> CallWireFrame.GroupInvite(
                callId = callId,
                from = from,
                groupId = fields["groupId"] ?: return null,
                callerName = fields["name"] ?: "Group Member",
                video = fields["video"]?.toBooleanStrictOrNull() ?: false,
                members = fields["members"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
                band = FlashNetworkBand.fromWire(fields["band"]),
                videoRequests = fields["vr"] == "1",
                sfu = fields["sfu"] == "1",
            )
            "gaccept" -> CallWireFrame.GroupAccept(
                callId = callId,
                from = from,
                groupId = fields["groupId"] ?: return null,
                band = FlashNetworkBand.fromWire(fields["band"]),
                videoRequests = fields["vr"] == "1",
                sfu = fields["sfu"] == "1",
                sfuGeneration = fields["sg"]?.toIntOrNull()?.takeIf { it > 0 },
            )
            "gdecline" -> CallWireFrame.GroupDecline(
                callId = callId,
                from = from,
                groupId = fields["groupId"] ?: return null,
            )
            "gfull" -> CallWireFrame.GroupFull(
                callId = callId,
                from = from,
                groupId = fields["groupId"] ?: return null,
                max = fields["max"]?.toIntOrNull()?.coerceAtLeast(0) ?: return null,
            )
            "gjoin" -> CallWireFrame.GroupJoin(
                callId = callId,
                from = from,
                groupId = fields["groupId"] ?: return null,
                participantName = fields["name"] ?: "Group Member",
                band = FlashNetworkBand.fromWire(fields["band"]),
                videoRequests = fields["vr"] == "1",
                sfu = fields["sfu"] == "1",
                sfuGeneration = fields["sg"]?.toIntOrNull()?.takeIf { it > 0 },
            )
            "ghangup" -> CallWireFrame.GroupHangup(
                callId = callId,
                from = from,
                groupId = fields["groupId"] ?: return null,
            )
            "gpresence" -> CallWireFrame.GroupPresence(
                callId = callId,
                from = from,
                groupId = fields["groupId"] ?: return null,
                callerName = fields["name"] ?: "Group Member",
                video = fields["video"]?.toBooleanStrictOrNull() ?: false,
                participantCount = fields["count"]?.toIntOrNull() ?: 1,
                band = FlashNetworkBand.fromWire(fields["band"]),
                videoRequests = fields["vr"] == "1",
                videoFree = fields["vfree"]?.toIntOrNull()?.coerceAtLeast(0),
                sfu = fields["sfu"] == "1",
                sfuGeneration = fields["sg"]?.toIntOrNull()?.takeIf { it > 0 },
            )
            "vreq" -> CallWireFrame.VideoRequest(
                callId = callId,
                from = from,
                seq = fields["seq"]?.toLongOrNull() ?: return null,
                quality = fields["q"]?.toIntOrNull() ?: return null,
                focus = fields["focus"] == "1",
            )
            "vgrant" -> CallWireFrame.VideoGrant(
                callId = callId,
                from = from,
                seq = fields["seq"]?.toLongOrNull() ?: return null,
                quality = fields["q"]?.toIntOrNull() ?: return null,
            )
            "vdeny" -> CallWireFrame.VideoDeny(
                callId = callId,
                from = from,
                seq = fields["seq"]?.toLongOrNull() ?: return null,
                reason = VideoDenyReason.fromWire(fields["reason"]),
            )
            "vrel" -> CallWireFrame.VideoRelease(
                callId = callId,
                from = from,
                seq = fields["seq"]?.toLongOrNull() ?: return null,
            )
            "gquery" -> CallWireFrame.GroupQuery(
                callId = callId,
                from = from,
                groupId = fields["groupId"] ?: return null,
            )
            "status" -> CallWireFrame.Status(
                callId = callId,
                from = from,
                micOn = fields["mic"].toFlag(),
                cameraOn = fields["cam"].toFlag(),
                handRaised = fields["hand"].toFlag(),
                receiveVideo = fields["rv"].toFlag(),
                reaction = FlashCallReactionKind.fromWire(fields["react"]),
                reactionSeq = fields["rseq"]?.toLongOrNull() ?: 0L,
                videoUpgrade = fields["vu"].toFlag(),
                sharing = fields["ss"].toFlag(),
                shareStartedAt = fields["sst"]?.toLongOrNull()?.takeIf { it >= 0L },
            )
            else -> null
        }
    }

    /** A status flag on the wire: `1` / `0`, written only when stated. */
    private fun flag(name: String, value: Boolean?): Pair<String, String>? =
        value?.let { name to if (it) "1" else "0" }

    /** The inverse of [flag]: anything but `1` or `0` reads as "not stated". */
    private fun String?.toFlag(): Boolean? = when (this) {
        "1" -> true
        "0" -> false
        else -> null
    }

    /** The G3 capability flag: written only when set, so an old client's frame reads as false. */
    private fun vr(on: Boolean): Pair<String, String>? = if (on) "vr" to "1" else null

    /** Stream C (C3): SFU route flag (`sfu=1`), written only when set so old builds ignore it. */
    private fun sfuFlag(on: Boolean): Pair<String, String>? = if (on) "sfu" to "1" else null

    /** Stream C (C3): SFU session generation (`sg=<n>`), written only when positive. */
    private fun sfuGen(gen: Int?): Pair<String, String>? = gen?.takeIf { it > 0 }?.let { "sg" to it.toString() }

    /**
     * Decodes a [raw] `sdp` field.
     *
     * Newer builds base64-encode the SDP (see [Base64]). Older builds send raw text.
     * Try base64 first; if that fails (not valid base64), fall back to the raw value.
     * Returns null if the field is absent or empty.
     */
    private fun decodeSdp(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        // Try base64 first (newer encoding).
        try {
            return Base64.decodeUtf8(raw)
        } catch (_: IllegalArgumentException) {
            // Not valid base64 — probably sent by a pre-hardening peer.
            return raw
        }
    }
}
