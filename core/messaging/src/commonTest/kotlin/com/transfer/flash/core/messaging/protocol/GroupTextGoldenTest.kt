package com.transfer.flash.core.messaging.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The exact text of every group frame. A group holds devices of different ages, so a renamed key or another order of the
 * values breaks older members. If a line here changes, the protocol changed: that needs an ADR and a new optional key next to
 * the old ones, not a new expectation (docs/protocol.md).
 */
class GroupTextGoldenTest {

    private val g = "g2-x"
    private val sixteen = ByteArray(16) { it.toByte() }
    private val thirtyTwo = ByteArray(32) { it.toByte() }
    private val nonce = "AAECAwQFBgcICQoLDA0ODw%3D%3D"
    private val mac = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8%3D"
    private val root = "ab".repeat(32)
    private val commit = "cd".repeat(32)
    private val rotationId = "ef".repeat(16)

    private val charter = GroupCharter(g, "Site team", "dev-a", "S0VZ+/A=", 7L, "Tk8=", 2, "U0lH")
    private val charterText = "cName=Site%20team cOwner=dev-a cOwnerKey=S0VZ+/A%3D cCreated=7 cNonce=Tk8%3D cProto=2 cSig=U0lH"
    private val rotation = GroupRotation(g, 3L, 2L, commit, "REMOVAL", "dev-a", rotationId, listOf("dev-x", "dev-y"), "Uk9U")
    private val rotationText = "rotNew=3 rotPrev=2 rotCommit=$commit rotReason=REMOVAL rotAdmin=dev-a rotId=$rotationId rotRmCount=2 rotRm0=dev-x rotRm1=dev-y rotSig=Uk9U"

    private fun cert(id: String, role: String, seq: Long, active: Boolean) =
        MemberCert(g, id, "S0VZ", "Bo B", role, seq, "op-$id", active, "dev-a", "Q0VSVA==")

    private fun check(vararg lines: Pair<GroupWireFrame, String>) {
        for ((frame, line) in lines) {
            assertEquals(line, GroupFrameCodec.encode(frame))
            assertEquals(frame, GroupFrameCodec.decode(line), "the line reads back: $line")
        }
    }

    @Test
    fun membershipFramesOfAnOlderGroup() = check(
        GroupWireFrame.Create("g1", "dev-a", "op1", 4L, "50% = half", listOf("dev-a", "dev-b")) to
            "FLASH_GROUP action=create groupId=g1 from=dev-a opId=op1 version=4 name=50%25%20%3D%20half memberCount=2 member0=dev-a member1=dev-b",
        GroupWireFrame.Add("g1", "dev-a", "op2", 5L, listOf("dev-c")) to
            "FLASH_GROUP action=add groupId=g1 from=dev-a opId=op2 version=5 memberCount=1 member0=dev-c",
        GroupWireFrame.Leave("g1", "dev-b", "op3", 6L, "dev-b") to
            "FLASH_GROUP action=leave groupId=g1 from=dev-b opId=op3 version=6 memberId=dev-b",
        GroupWireFrame.State("g1", "dev-a", "op4", 7L, "Team", "dev-a", listOf(GroupWireFrame.RosterEntry("dev-b", "Bo B", "member", 1L, 6L, "op3", false))) to
            "FLASH_GROUP action=state groupId=g1 from=dev-a opId=op4 version=7 name=Team creator=dev-a memberCount=1 " +
            "m0=dev-b n0=Bo%20B r0=member j0=1 v0=6 o0=op3 a0=false",
    )

    @Test
    fun aBundleOfCertificatesWithAndWithoutItsOptionalParts() {
        val certs = listOf(cert("dev-a", "owner", 1L, true), cert("dev-b", "member", 2L, false))
        val start = "FLASH_GROUP action=bundle groupId=g2-x from=dev-a opId=op5 version=0 $charterText certCount=2 " +
            "c0s=dev-a c0k=S0VZ c0l=Bo%20B c0r=owner c0q=1 c0o=op-dev-a c0a=true c0i=dev-a c0g=Q0VSVA%3D%3D " +
            "c1s=dev-b c1k=S0VZ c1l=Bo%20B c1r=member c1q=2 c1o=op-dev-b c1a=false c1i=dev-a c1g=Q0VSVA%3D%3D"
        val settings = GroupSettings(g, 9L, "OPEN", "ADMINS", 12, false, true, "op6", "dev-a", "U0VU")
        val settingsText = "setVer=9 setPolicy=OPEN setSharers=ADMINS setMax=12 setSwarm=false setMayAdd=true setOpId=op6 setSigner=dev-a setSig=U0VU"
        check(
            GroupWireFrame.Bundle(g, "dev-a", "op5", charter, certs) to start,
            GroupWireFrame.Bundle(g, "dev-a", "op5", charter, certs, rotation, settings) to "$start $rotationText $settingsText",
            GroupWireFrame.Bundle(g, "dev-a", "op5", charter, certs, null, settings.copy(historyCeiling = GroupHistoryCeiling.D7, historyCeilingSig = "SElTVA==")) to
                "$start $settingsText setHist=D7 setHistSig=SElTVA%3D%3D",
        )
    }

    @Test
    fun messagesReceiptsAndDeletes() = check(
        GroupWireFrame.Message(g, "m1", "dev-b", "Bo B", 5L, "two\nlines") to
            "FLASH_GMSG groupId=g2-x msgId=m1 from=dev-b name=Bo%20B sentAt=5 text=two%0Alines replyTo= replyPreview= keyEpoch=0",
        GroupWireFrame.Message(g, "m2", "dev-b", "Bo", 6L, "ok", "m1", "two\nlines", 3L, "U0lH") to
            "FLASH_GMSG groupId=g2-x msgId=m2 from=dev-b name=Bo sentAt=6 text=ok replyTo=m1 replyPreview=two%0Alines keyEpoch=3 sig=U0lH",
        GroupWireFrame.Receipt(g, "m1", "dev-a", 8L, 3L) to "FLASH_GRCPT groupId=g2-x msgId=m1 from=dev-a deliveredAt=8 keyEpoch=3",
        GroupWireFrame.Read(g, "dev-a", "m1", 9L, 3L) to "FLASH_GREAD groupId=g2-x from=dev-a upTo=m1 readAt=9 keyEpoch=3",
        GroupWireFrame.DeleteForEveryone(g, "m1", "dev-b", 3L) to "FLASH_GACT action=delete groupId=g2-x msgId=m1 from=dev-b keyEpoch=3",
    )

    @Test
    fun catchUpFrames() {
        val push = "FLASH_GSYNC op=push groupId=g2-x syncId=s1 from=dev-c keyEpoch=3 msgId=m1 name=Bo sentAt=5 text=two%0Alines replyTo= replyPreview="
        fun message(from: String, signature: String?, offer: GroupWireFrame.SwarmOffer?) =
            GroupWireFrame.Message(g, "m1", from, "Bo", 5L, "two\nlines", keyEpoch = 3L, signature = signature, swarmOffer = offer)
        check(
            GroupWireFrame.SyncRequest(g, "s1", "dev-a", 4L, "m0", GroupSyncTier.LOW, 10, 200, 3L) to
                "FLASH_GSYNC op=request groupId=g2-x syncId=s1 from=dev-a sinceAt=4 sinceId=m0 tier=low maxPerSec=10 maxTotal=200 keyEpoch=3",
            GroupWireFrame.SyncRequest(g, "s1", "dev-a", 4L, "m0", GroupSyncTier.HIGH, 10, 200, 3L, 86_400_000L, false, true) to
                "FLASH_GSYNC op=request groupId=g2-x syncId=s1 from=dev-a sinceAt=4 sinceId=m0 tier=high maxPerSec=10 maxTotal=200 keyEpoch=3 " +
                "windowMs=86400000 files=false cont=true",
            GroupWireFrame.SyncClaim(g, "s1", "dev-c", listOf("m1", "m2"), GroupSyncTier.MEDIUM, 3L) to
                "FLASH_GSYNC op=claim groupId=g2-x syncId=s1 from=dev-c tier=medium keyEpoch=3 msgCount=2 msg0=m1 msg1=m2",
            GroupWireFrame.SyncPush(g, "s1", "dev-c", message("dev-c", null, null), 3L) to push,
            GroupWireFrame.SyncPush(g, "s1", "dev-c", message("dev-b", "U0lH", GroupWireFrame.SwarmOffer("a b.pdf", "application/pdf", 12L, root, 1024, "UlNJRw==")), 3L) to
                "$push author=dev-b sig=U0lH afn=a%20b.pdf amime=application/pdf asize=12 aroot=$root apsize=1024 arsig=UlNJRw%3D%3D",
            GroupWireFrame.SyncAck(g, "s1", "dev-a", listOf("m1"), true, 3L) to
                "FLASH_GSYNC op=ack groupId=g2-x syncId=s1 from=dev-a hasMore=true keyEpoch=3 msgCount=1 msg0=m1",
            GroupWireFrame.SyncPage(g, "s1", "dev-c", 2, 5, true, 6L, "m2", 3L) to
                "FLASH_GSYNC op=page groupId=g2-x syncId=s1 from=dev-c count=2 remaining=5 more=true lastAt=6 lastId=m2 keyEpoch=3",
        )
    }

    @Test
    fun aFileOfferedToAGroup() {
        val file = GroupWireFrame.GroupMedia("g1", "m3", "t1", "f1", "dev-b", "Bo B", "a b.pdf", "application/pdf", 12L, 5L)
        val line = "FLASH_GMEDIA groupId=g1 msgId=m3 transferId=t1 wireFileId=f1 from=dev-b name=Bo%20B fileName=a%20b.pdf mime=application/pdf size=12 sentAt=5"
        check(
            file to line,
            file.copy(signature = "U0lH", root = root, pieceSize = 1024, swarm = 1, rootSig = "UlNJRw==") to
                "$line sig=U0lH root=$root psize=1024 swarm=1 rsig=UlNJRw%3D%3D",
        )
    }

    @Test
    fun framesThatProveMembership() = check(
        GroupWireFrame.GsHello(g, "dev-a", 3L, sixteen) to "FLASH_GMEM op=hello groupId=g2-x from=dev-a epoch=3 nonce=$nonce",
        GroupWireFrame.GsChallenge(g, "dev-b", 3L, sixteen, thirtyTwo) to "FLASH_GMEM op=challenge groupId=g2-x from=dev-b epoch=3 nonce=$nonce mac=$mac",
        GroupWireFrame.GsProof(g, "dev-a", 3L, thirtyTwo) to "FLASH_GMEM op=proof groupId=g2-x from=dev-a epoch=3 mac=$mac",
        GroupWireFrame.GsResult(g, "dev-b", false, "stale") to "FLASH_GMEM op=result groupId=g2-x from=dev-b ok=false reason=stale",
        GroupWireFrame.GsStale(g, "dev-b", 3L, rotation) to "FLASH_GMEM op=stale groupId=g2-x from=dev-b epoch=3 $rotationText",
        GroupWireFrame.GsSecretRequest(g, "dev-a", 3L) to "FLASH_GMEM op=secretRequest groupId=g2-x from=dev-a epoch=3",
        GroupWireFrame.GsSecret(g, "dev-b", 3L, thirtyTwo) to "FLASH_GMEM op=secret groupId=g2-x from=dev-b epoch=3 secret=$mac",
    )

    @Test
    fun framesOfAskingToJoin() {
        val decision = GroupWireFrame.GsJoinDecision(g, "dev-a", "dev-z", true, "approved", "dev-a", 12L, "U0lH")
        val line = "FLASH_GMEM op=join_decision groupId=g2-x from=dev-a subId=dev-z appr=true reason=approved decBy=dev-a decAt=12 sig=U0lH"
        check(
            GroupWireFrame.GsJoinRequest(g, "dev-z", 3L, "dev-z", "S0VZ", "Zed Z", 11L, "U0lH") to
                "FLASH_GMEM op=join_req groupId=g2-x from=dev-z epoch=3 subId=dev-z subKey=S0VZ label=Zed%20Z reqAt=11 sig=U0lH",
            decision to line,
            decision.copy(charter = charter, adminCert = cert("dev-a", "admin", 4L, true)) to
                "$line $charterText acSub=dev-a acKey=S0VZ acLbl=Bo%20B acRole=admin acSeq=4 acOp=op-dev-a acAct=true acIss=dev-a acSig=Q0VSVA%3D%3D",
            GroupWireFrame.GsRosterPreview(g, "dev-a", charter, 2, listOf("Ada", "Bo B")) to
                "FLASH_GMEM op=roster_prev groupId=g2-x from=dev-a $charterText mCount=2 nCount=2 n0=Ada n1=Bo%20B",
            GroupWireFrame.HubRosterOffer("hub-g", "dev-a", "{\"a\":1}", "[]") to "FLASH_GHUBR groupId=hub-g from=dev-a st=eyJhIjoxfQ%3D%3D chain=W10%3D",
        )
    }
}
