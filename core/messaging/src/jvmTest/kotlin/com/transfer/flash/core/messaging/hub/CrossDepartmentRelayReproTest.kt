@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.hub

import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashLogLevel
import com.transfer.flash.core.common.logging.FlashLogSink
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.DirectoryPrivacyApi
import com.transfer.flash.core.enterprise.EnterpriseDepartment
import com.transfer.flash.core.enterprise.EnterpriseDirectoryGroup
import com.transfer.flash.core.enterprise.EnterpriseDirectoryMember
import com.transfer.flash.core.enterprise.EnterpriseJoinRequest
import com.transfer.flash.core.enterprise.EnterpriseJoinResult
import com.transfer.flash.core.enterprise.EnterpriseJoinStatus
import com.transfer.flash.core.enterprise.HubDirectoryApi
import com.transfer.flash.core.enterprise.HubPeerDirectory
import com.transfer.flash.core.enterprise.HubPeerStanding
import com.transfer.flash.core.enterprise.PeoplePage
import com.transfer.flash.core.messaging.model.FlashHubNoticeKind
import com.transfer.flash.core.messaging.protocol.GroupWireFrame
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.crypto.FlashEcKeyPair
import com.transfer.flash.core.security.enterprise.HubSealing
import com.transfer.flash.core.security.enterprise.HubSealingFingerprint
import com.transfer.flash.core.security.enterprise.HubSealingKeyPair
import com.transfer.flash.core.security.enterprise.HubSealingPin
import com.transfer.flash.core.security.enterprise.HubSealingPins
import com.transfer.flash.core.security.enterprise.MemoryHubGroupEpochKeyStore
import com.transfer.flash.core.security.enterprise.MemoryHubSealingPinStore
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 0 reproduction suite for `docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md` (§4 step 2).
 *
 * Exercises the real [HubPeerDirectory], [DirectoryHubSealing], [HubSealingPins], [HubChatBridge],
 * [HubNoticeMath], and [HubGroupE2eeCoordinator] wired with [FakeHubRelay] and a scripted
 * [HubDirectoryApi] + [DirectoryPrivacyApi] to pin down the current failure modes:
 * - R1: stale 10-minute directory cache seals to discarded K1 (dropped by recipient) and reports KEY_CHANGED after TTL.
 * - R2: key rotation signed by the same identity key triggers KEY_CHANGED and holds messages for unpaired peers.
 * - R3: hidden department yields standing UNKNOWN -> silent wait (no HubWaitReason, no HubNoticeMath banner) and
 *       misclassifies the member as LEGACY_MEMBERS_PRESENT on Hub group E2EE (ERROR-1096).
 * - R4: inbound delivery from a peer invisible in the directory is rejected with "neither paired" and acked away.
 */
class CrossDepartmentRelayReproTest {

    private class JdkCrypto : FlashCrypto {
        private val pair: KeyPair = KeyPairGenerator.getInstance("EC")
            .apply { initialize(ECGenParameterSpec("secp256r1")) }
            .generateKeyPair()

        override val identityPublicKeyEncoded: ByteArray get() = pair.public.encoded

        override fun sign(data: ByteArray): ByteArray =
            Signature.getInstance("SHA256withECDSA").apply {
                initSign(pair.private)
                update(data)
            }.sign()

        override fun verify(signature: ByteArray, data: ByteArray, peerPublicKey: ByteArray): Boolean = try {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerPublicKey))
            Signature.getInstance("SHA256withECDSA").apply {
                initVerify(key)
                update(data)
            }.verify(signature)
        } catch (_: Throwable) {
            false
        }

        override fun generateEphemeralEcdhKeyPair(): FlashEcKeyPair = throw UnsupportedOperationException()
        override fun ecdhSessionKey(selfEphemeral: FlashEcKeyPair, peerEphemeralPublicKey: ByteArray): ByteArray =
            throw UnsupportedOperationException()
    }

    private class DeviceState(
        val id: String,
        var department: String,
        var hiddenFromCaller: Boolean = false,
    ) {
        val crypto = JdkCrypto()
        var sealingKey: HubSealingKeyPair = HubSealingKeyPair.generate()

        fun reEnrollInto(newDepartment: String, hidden: Boolean = false): HubSealingKeyPair {
            // Re-enrolment preserves deviceId and identity key (F1), discards old sealing key and creates K2 (F2).
            department = newDepartment
            hiddenFromCaller = hidden
            val next = HubSealingKeyPair.generate()
            sealingKey = next
            return next
        }

        fun directoryMember(): EnterpriseDirectoryMember = EnterpriseDirectoryMember(
            deviceId = id,
            friendlyName = id.replaceFirstChar { it.uppercase() },
            department = department,
            role = "member",
            online = true,
            subjectPublicKey = Base64.encode(crypto.identityPublicKeyEncoded),
            sealingPublicKey = Base64.encode(sealingKey.publicKeyEncoded),
            sealingSignature = sealingKey.bindingSignature(crypto, id),
            hidden = hiddenFromCaller,
        )
        fun redactedGroupMember(): EnterpriseDirectoryMember = EnterpriseDirectoryMember(
            deviceId = id,
            friendlyName = id,
            department = "",
            role = "",
            online = false,
            subjectPublicKey = Base64.encode(crypto.identityPublicKeyEncoded),
            sealingPublicKey = Base64.encode(sealingKey.publicKeyEncoded),
            sealingSignature = sealingKey.bindingSignature(crypto, id),
            hidden = hiddenFromCaller,
        )
    }

    private class ScriptedOrgDirectory(
        private val members: MutableMap<String, DeviceState>,
        private val hubLinkedGroups: MutableMap<String, Set<String>> = mutableMapOf(),
    ) : HubDirectoryApi, DirectoryPrivacyApi {
        var departmentListingCalls: Int = 0
        var lookupPersonCalls: Int = 0
        var lookupGroupMemberCalls: Int = 0

        override suspend fun fetchVisibleGroups(
            hubUrl: String,
            deviceId: String,
            department: String?,
        ): FlashResult<List<EnterpriseDirectoryGroup>> = FlashResult.Success(emptyList())

        override suspend fun fetchDepartmentMembers(
            hubUrl: String,
            departmentId: String,
        ): FlashResult<List<EnterpriseDirectoryMember>> {
            departmentListingCalls++
            val rows = members.values
                .filter { it.department == departmentId }
                .map { it.directoryMember() }
            return FlashResult.Success(rows)
        }

        override suspend fun fetchDepartments(hubUrl: String): FlashResult<List<EnterpriseDepartment>> =
            FlashResult.Success(emptyList())

        override suspend fun requestJoin(
            hubUrl: String,
            groupId: String,
            message: String?,
        ): FlashResult<EnterpriseJoinResult> =
            FlashResult.Success(EnterpriseJoinResult(EnterpriseJoinStatus.PENDING, groupId))

        override suspend fun fetchJoinRequests(
            hubUrl: String,
            groupId: String?,
        ): FlashResult<List<EnterpriseJoinRequest>> = FlashResult.Success(emptyList())

        override suspend fun decideJoinRequest(
            hubUrl: String,
            requestId: String,
            approve: Boolean,
            reason: String?,
        ): FlashResult<EnterpriseJoinResult> =
            FlashResult.Success(EnterpriseJoinResult(EnterpriseJoinStatus.JOINED, requestId))

        override suspend fun fetchPeople(
            hubUrl: String,
            cursor: String?,
            limit: Int,
            q: String?,
            departmentId: String?,
        ): FlashResult<PeoplePage> {
            val rows = members.values
                .filter { !it.hiddenFromCaller }
                .filter { departmentId.isNullOrBlank() || it.department == departmentId }
                .map { it.directoryMember() }
            return FlashResult.Success(PeoplePage(rows, nextCursor = null))
        }

        override suspend fun lookupPerson(
            hubUrl: String,
            deviceId: String,
        ): FlashResult<EnterpriseDirectoryMember?> {
            lookupPersonCalls++
            val row = members[deviceId]?.takeUnless { it.hiddenFromCaller }?.directoryMember()
            return FlashResult.Success(row)
        }

        override suspend fun lookupGroupMember(
            hubUrl: String,
            deviceId: String,
        ): FlashResult<EnterpriseDirectoryMember?> {
            lookupGroupMemberCalls++
            val target = members[deviceId] ?: return FlashResult.Success(null)
            if (!target.hiddenFromCaller) return FlashResult.Success(target.directoryMember())
            val inSharedHubGroup = hubLinkedGroups.values.any { deviceId in it }
            return FlashResult.Success(if (inSharedHubGroup) target.redactedGroupMember() else null)
        }

        override suspend fun fetchGroupMembers(
            hubUrl: String,
            groupId: String,
        ): FlashResult<List<EnterpriseDirectoryMember>> {
            val ids = hubLinkedGroups[groupId].orEmpty()
            val list = ids.mapNotNull { id ->
                val state = members[id] ?: return@mapNotNull null
                if (state.hiddenFromCaller) state.redactedGroupMember() else state.directoryMember()
            }
            return FlashResult.Success(list)
        }
    }

    private class RecordingSink : HubInboundSink {
        val direct = mutableListOf<Pair<MessageWireFrame, String>>()
        val group = mutableListOf<Pair<GroupWireFrame, String>>()

        override suspend fun direct(frame: MessageWireFrame, from: String) {
            direct += frame to from
        }

        override suspend fun group(frame: GroupWireFrame, from: String) {
            group += frame to from
        }
    }

    private fun buildNode(
        device: DeviceState,
        serverDirectory: ScriptedOrgDirectory,
        nowMs: () -> Long,
        pinStore: MemoryHubSealingPinStore = MemoryHubSealingPinStore(),
        isPaired: (String) -> Boolean = { false },
        contentViaHub: () -> Boolean = { false },
        pairedIdentityFingerprint: (String) -> String? = { null },
        orgStatementIdentityFingerprint: (String) -> String? = { null },
        onAutoRotated: (suspend (HubKeyRotationEvent) -> Unit)? = null,
        groupLinked: (String) -> Boolean = { false },
        groupE2ee: HubGroupE2eeCoordinator? = null,
        groupMembershipProvider: suspend (String) -> Pair<Set<String>, Long>? = { null },
        groupMemberAllowed: suspend (String, String) -> Boolean = { _, _ -> false },
    ): NodeHarness {
        val clock = object : FlashTimeSource {
            override fun nowMs(): Long = nowMs()
        }
        val relay = FakeHubRelay()
        val pins = HubSealingPins(pinStore)
        val peers = HubPeerDirectory(
            directory = serverDirectory,
            hubUrl = { "https://hub.example" },
            clock = nowMs,
            departmentId = { device.department },
        )
        val sealing = DirectoryHubSealing(
            crypto = device.crypto,
            localDeviceId = device.id,
            ownKey = { device.sealingKey },
            pins = pins,
            pairedIdentityFingerprint = pairedIdentityFingerprint,
            orgStatementIdentityFingerprint = orgStatementIdentityFingerprint,
            refresh = { id -> peers.refresh(id) },
            onAutoRotated = onAutoRotated,
            groupMemberLookup = { groupId, id -> peers.lookupGroupMember(groupId, id) },
            groupMemberRefresh = { groupId, id -> peers.refreshGroupMember(groupId, id) },
            lookup = { id -> peers.lookup(id) },
        )
        val bridge = HubChatBridge(
            localDeviceId = device.id,
            port = relay,
            timeSource = clock,
            contentViaHub = contentViaHub,
            sealing = sealing,
            standing = { id -> peers.standing(id) },
            isPaired = isPaired,
            groupLinked = groupLinked,
            groupE2ee = groupE2ee,
            groupMembershipProvider = groupMembershipProvider,
            groupMemberAllowed = groupMemberAllowed,
            refreshPeer = { id -> peers.refresh(id) },
        )
        return NodeHarness(
            device = device,
            relay = relay,
            pins = pins,
            peers = peers,
            sealing = sealing,
            bridge = bridge,
            sink = RecordingSink(),
        )
    }

    private class NodeHarness(
        val device: DeviceState,
        val relay: FakeHubRelay,
        val pins: HubSealingPins,
        val peers: HubPeerDirectory,
        val sealing: DirectoryHubSealing,
        val bridge: HubChatBridge,
        val sink: RecordingSink,
    )

    @Test
    fun r1_staleCache_sealsToDiscardedK1WithinTtlAndHitsKeyChangedAfterTtl() = runTest {
        var now = 1_700_000_000_000L
        val desktop = DeviceState("desktop-d", "dept-a")
        val phone = DeviceState("phone-p", "dept-a")
        val serverDir = ScriptedOrgDirectory(mutableMapOf(desktop.id to desktop, phone.id to phone))

        val d = buildNode(desktop, serverDir, nowMs = { now })
        val p = buildNode(phone, serverDir, nowMs = { now })

        // 1. Before re-enrolment: D caches P with K1 and delivers m-1 cleanly.
        val k1 = phone.sealingKey
        assertTrue(d.bridge.canCarry(phone.id))
        assertTrue(
            d.bridge.sendDirect(
                phone.id,
                "m-1",
                now,
                MessageWireFrame.TextMessage("m-1", phone.id, desktop.id, "Desktop", "before move", now),
            ),
        )
        val firstWire = d.relay.sent.single()
        assertEquals(HubSealing.ENVELOPE_TYPE, firstWire.type)
        assertEquals(
            HubInboundOutcome.STORED,
            p.bridge.handleInbound(HubInbound(desktop.id, firstWire.id, firstWire.type, firstWire.sentAt, firstWire.payload), p.sink),
        )
        assertEquals(1, p.sink.direct.size)

        // 2. P leaves and re-enrols into dept-b with K2 (same deviceId and identity key, K1 discarded).
        now += 60_000L // 1 minute (< HubPeerDirectory.DEFAULT_TTL_MS = 10 minutes)
        val k2 = phone.reEnrollInto("dept-b")
        assertNotEquals(
            HubSealingFingerprint.of(k1.publicKeyEncoded),
            HubSealingFingerprint.of(k2.publicKeyEncoded),
        )
        val lookupsBefore = serverDir.lookupPersonCalls

        // Within the 10-minute TTL, D's HubPeerDirectory serves stale K1 and seals m-2 to the discarded key.
        assertTrue(d.bridge.canCarry(phone.id))
        assertTrue(
            d.bridge.sendDirect(
                phone.id,
                "m-2",
                now,
                MessageWireFrame.TextMessage("m-2", phone.id, desktop.id, "Desktop", "during stale cache", now),
            ),
        )
        assertEquals(lookupsBefore, serverDir.lookupPersonCalls, "stale cache skipped lookupPerson within 10m TTL")
        assertEquals(2, d.relay.sent.size)
        val staleWire = d.relay.sent.last()

        // P opens with K2 -> fails AEAD -> dropped as unverified and RECV_ACKed (permanent loss).
        val staleOutcome = p.bridge.handleInbound(
            HubInbound(desktop.id, staleWire.id, staleWire.type, staleWire.sentAt, staleWire.payload),
            p.sink,
        )
        assertEquals(HubInboundOutcome.REJECTED, staleOutcome)
        assertEquals(1, p.bridge.droppedUnverified.value)
        assertEquals(listOf("m-1", "m-2"), p.relay.recvAcks)
        assertEquals(1, p.sink.direct.size, "m-2 must not be readable by P once K1 is gone")

        // 3. After the 10-minute TTL expires, D fetches P from dept-b via lookupPerson and hits KEY_CHANGED
        // (note: P's D2(b) open-failure refresh of D also added +1 lookupPerson call on the shared server directory).
        now += HubPeerDirectory.DEFAULT_TTL_MS
        val lookupsBeforeTtl = serverDir.lookupPersonCalls
        assertFalse(d.bridge.canCarry(phone.id))
        assertEquals(lookupsBeforeTtl + 1, serverDir.lookupPersonCalls)
        assertEquals(HubSealingStatus.KEY_CHANGED, d.sealing.statusFor(phone.id))
        assertEquals(HubWaitReason.KEY_CHANGED, d.bridge.waiting.value[phone.id])
    }

    @Test
    fun r1_targetedRefreshWithinTtl_sealsToK2WithoutWaitingTenMinutes() = runTest {
        var now = 1_700_000_000_000L
        val desktop = DeviceState("desktop-d", "dept-a")
        val phone = DeviceState("phone-p", "dept-a")
        val serverDir = ScriptedOrgDirectory(mutableMapOf(desktop.id to desktop, phone.id to phone))

        val d = buildNode(desktop, serverDir, nowMs = { now })
        val p = buildNode(phone, serverDir, nowMs = { now })

        // D caches P in dept-a with K1 (standing check before first send, no pin recorded yet).
        assertEquals(HubPeerStanding.MEMBER, d.peers.standing(phone.id))
        assertEquals("dept-a", d.peers.lookup(phone.id)?.department)

        // Within 1 minute (< 10m TTL), P leaves and re-enrols into dept-b with K2.
        now += 60_000L
        val k2 = phone.reEnrollInto("dept-b")
        val k2Fp = HubSealingFingerprint.of(k2.publicKeyEncoded)
        val lookupsBefore = serverDir.lookupPersonCalls

        // One targeted refresh (e.g. triggered by D2d sync/presence) fetches K2 via lookupPerson
        // without waiting 10 minutes, and D's next send immediately seals to K2.
        val refreshed = d.peers.refresh(phone.id)
        assertEquals("dept-b", refreshed?.department)
        assertEquals(lookupsBefore + 1, serverDir.lookupPersonCalls)
        assertTrue(d.bridge.canCarry(phone.id))
        assertTrue(
            d.bridge.sendDirect(
                phone.id,
                "m-after-refresh",
                now,
                MessageWireFrame.TextMessage("m-after-refresh", phone.id, desktop.id, "Desktop", "hello in dept-b", now),
            ),
        )
        assertEquals(HubSealingPin(pinned = k2Fp, pending = null), d.pins.pinOf(phone.id)?.copy(identity = null))

        val wire = d.relay.sent.single()
        assertEquals(HubSealing.ENVELOPE_TYPE, wire.type)
        assertEquals(
            HubInboundOutcome.STORED,
            p.bridge.handleInbound(HubInbound(desktop.id, wire.id, wire.type, wire.sentAt, wire.payload), p.sink),
        )
        assertEquals(1, p.sink.direct.size)
        assertEquals(
            "hello in dept-b",
            (p.sink.direct.single().first as MessageWireFrame.TextMessage).text,
        )
    }

    @Test
    fun r2_keyRotation_sameIdentityTriggersKeyChangedAndHoldsForUnpairedPeer() = runTest {
        var now = 1_700_000_000_000L
        val desktop = DeviceState("desktop-d", "dept-a")
        val phone = DeviceState("phone-p", "dept-b")
        val serverDir = ScriptedOrgDirectory(mutableMapOf(desktop.id to desktop, phone.id to phone))

        val d = buildNode(desktop, serverDir, nowMs = { now }, isPaired = { false })

        // 1. D pins P's initial sealing key K1 on first send.
        val k1Fp = HubSealingFingerprint.of(phone.sealingKey.publicKeyEncoded)
        assertTrue(d.bridge.canCarry(phone.id))
        assertTrue(
            d.bridge.sendDirect(
                phone.id,
                "m-1",
                now,
                MessageWireFrame.TextMessage("m-1", phone.id, desktop.id, "Desktop", "initial", now),
            ),
        )
        assertEquals(HubSealingPin(pinned = k1Fp, pending = null), d.pins.pinOf(phone.id)?.copy(identity = null))

        // 2. P rotates to K2 signed by the exact same identity key, and D's directory cache expires.
        val k2 = phone.reEnrollInto("dept-b")
        val k2Fp = HubSealingFingerprint.of(k2.publicKeyEncoded)
        val k2BindingSig = requireNotNull(phone.directoryMember().sealingSignature)
        assertTrue(
            HubSealingKeyPair.verifyBinding(
                phone.crypto.identityPublicKeyEncoded,
                phone.id,
                k2.publicKeyEncoded,
                k2BindingSig,
            ),
            "precondition: K2 binding signature verifies under P's unchanged identity key",
        )
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L

        // Today: DirectoryHubSealing flags KEY_CHANGED and HubChatBridge holds the message.
        assertEquals(HubSealingStatus.KEY_CHANGED, d.sealing.statusFor(phone.id))
        assertFalse(d.bridge.canCarry(phone.id))
        assertEquals(HubWaitReason.KEY_CHANGED, d.bridge.waiting.value[phone.id])
        assertFalse(
            d.bridge.sendDirect(
                phone.id,
                "m-2",
                now,
                MessageWireFrame.TextMessage("m-2", phone.id, desktop.id, "Desktop", "after rotation", now),
            ),
        )
        assertEquals(1, d.relay.sent.size, "m-2 must be held while KEY_CHANGED is unconfirmed")
        assertTrue(d.bridge.wouldHold("m-2", phone.id))
        assertEquals(HubSealingPin(pinned = k1Fp, pending = k2Fp), d.pins.pinOf(phone.id)?.copy(identity = null))
    }

    @Test
    fun r2_keyRotation_anchoredByOrgStatement_autoAcceptsAndEmitsProbeAndLine() = runTest {
        var now = 1_700_000_000_000L
        val desktop = DeviceState("desktop-d-org", "dept-a")
        val phone = DeviceState("phone-p-org", "dept-a")
        val serverDir = ScriptedOrgDirectory(mutableMapOf(desktop.id to desktop, phone.id to phone))
        val phoneIdentityFp = HubSealingRotationPolicy.sha256Hex(phone.crypto.identityPublicKeyEncoded)
        val rotations = mutableListOf<HubKeyRotationEvent>()
        val capturedProbes = mutableListOf<String>()
        val previousLevel = FlashLog.minLevel()
        FlashLog.setMinLevel(FlashLogLevel.INFO)
        FlashLog.installSink(
            FlashLogSink { _, tag, message, _ ->
                if (tag == com.transfer.flash.core.common.logging.FlashProbe.TAG) capturedProbes += message
            },
        )
        try {
            val d = buildNode(
                device = desktop,
                serverDirectory = serverDir,
                nowMs = { now },
                isPaired = { false },
                orgStatementIdentityFingerprint = { id -> if (id == phone.id) phoneIdentityFp else null },
                onAutoRotated = { rotations += it },
            )
            val p = buildNode(phone, serverDir, nowMs = { now })

            val k1Fp = HubSealingFingerprint.of(phone.sealingKey.publicKeyEncoded)
            assertTrue(d.bridge.canCarry(phone.id))
            assertTrue(
                d.bridge.sendDirect(
                    phone.id,
                    "m-1",
                    now,
                    MessageWireFrame.TextMessage("m-1", phone.id, desktop.id, "Desktop", "before move", now),
                ),
            )
            assertEquals(HubSealingPin(pinned = k1Fp, pending = null), d.pins.pinOf(phone.id)?.copy(identity = null))

            // P re-enrols into dept-b with K2 signed by the same ORG-anchored identity key.
            now += 60_000L
            val k2 = phone.reEnrollInto("dept-b")
            val k2Fp = HubSealingFingerprint.of(k2.publicKeyEncoded)
            now += HubPeerDirectory.DEFAULT_TTL_MS + 1L

            // Phase 3 (D3): auto-accepted without user confirmation, pin updated to K2, probe + system event emitted once.
            assertTrue(d.bridge.canCarry(phone.id))
            assertNull(d.bridge.waiting.value[phone.id])
            assertTrue(d.sealing.pendingKeyChanges.value.isEmpty())
            assertEquals(HubSealingPin(pinned = k2Fp, pending = null), d.pins.pinOf(phone.id)?.copy(identity = null))
            assertTrue(
                d.bridge.sendDirect(
                    phone.id,
                    "m-2",
                    now,
                    MessageWireFrame.TextMessage("m-2", phone.id, desktop.id, "Desktop", "after anchored rotation", now),
                ),
            )
            assertEquals(2, d.relay.sent.size)
            val rotatedWire = d.relay.sent.last()
            assertEquals(
                HubInboundOutcome.STORED,
                p.bridge.handleInbound(
                    HubInbound(desktop.id, rotatedWire.id, rotatedWire.type, rotatedWire.sentAt, rotatedWire.payload),
                    p.sink,
                ),
            )
            assertEquals(
                "after anchored rotation",
                (p.sink.direct.single().first as MessageWireFrame.TextMessage).text,
            )
            assertEquals(1, rotations.size)
            assertEquals(k1Fp, rotations.single().oldFingerprint)
            assertEquals(k2Fp, rotations.single().newFingerprint)
            val rotatedProbes = capturedProbes.filter { it.startsWith("hub.sealing.rotated ") }
            assertEquals(1, rotatedProbes.size)
            val probe = rotatedProbes.single()
            assertTrue("auto=true" in probe, "expected auto=true in $probe")
            assertTrue("peer=phone-p-" in probe, "expected 8-char peer id in $probe")
            assertFalse(phone.id in probe, "probe must truncate peer id to 8 chars: $probe")
            assertFalse(k2Fp in probe, "probe must truncate fingerprints to 16 chars: $probe")
        } finally {
            FlashLog.setMinLevel(previousLevel)
            FlashLog.installSink(
                FlashLogSink { level, tag, message, throwable ->
                    System.err.println("${level.name.first()}/$tag: $message")
                    throwable?.printStackTrace(System.err)
                },
            )
        }
    }

    @Test
    fun r2_keyRotation_anchoredByPairing_autoAcceptsWithoutUserAction() = runTest {
        var now = 1_700_000_000_000L
        val desktop = DeviceState("desktop-d-pair", "dept-a")
        val phone = DeviceState("phone-p-pair", "dept-a")
        val serverDir = ScriptedOrgDirectory(mutableMapOf(desktop.id to desktop, phone.id to phone))
        val phoneIdentityFp = HubSealingRotationPolicy.sha256Hex(phone.crypto.identityPublicKeyEncoded)
        val rotations = mutableListOf<HubKeyRotationEvent>()

        val d = buildNode(
            device = desktop,
            serverDirectory = serverDir,
            nowMs = { now },
            isPaired = { it == phone.id },
            pairedIdentityFingerprint = { id -> if (id == phone.id) phoneIdentityFp else null },
            onAutoRotated = { rotations += it },
        )
        val p = buildNode(phone, serverDir, nowMs = { now }, isPaired = { it == desktop.id })

        assertTrue(d.bridge.canCarry(phone.id))
        assertTrue(
            d.bridge.sendDirect(
                phone.id,
                "m-1",
                now,
                MessageWireFrame.TextMessage("m-1", phone.id, desktop.id, "Desktop", "before move", now),
            ),
        )

        val k2 = phone.reEnrollInto("dept-b")
        val k2Fp = HubSealingFingerprint.of(k2.publicKeyEncoded)
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L

        assertTrue(d.bridge.canCarry(phone.id))
        assertTrue(
            d.bridge.sendDirect(
                phone.id,
                "m-2",
                now,
                MessageWireFrame.TextMessage("m-2", phone.id, desktop.id, "Desktop", "after paired move", now),
            ),
        )
        assertEquals(HubSealingPin(pinned = k2Fp, pending = null), d.pins.pinOf(phone.id)?.copy(identity = null))
        assertEquals(1, rotations.size)
        val wire = d.relay.sent.last()
        assertEquals(
            HubInboundOutcome.STORED,
            p.bridge.handleInbound(HubInbound(desktop.id, wire.id, wire.type, wire.sentAt, wire.payload), p.sink),
        )
    }

    @Test
    fun r3_hiddenDepartment_setsNotVisibleReasonAndHandlesGroupVisibilityWithoutLegacyMisclassification() = runTest {
        var now = 1_700_000_000_000L
        val desktop = DeviceState("desktop-d", "dept-a")
        val alice = DeviceState("alice-a", "dept-a")
        val phone = DeviceState("phone-p", "dept-b", hiddenFromCaller = true)
        val serverDir = ScriptedOrgDirectory(
            mutableMapOf(desktop.id to desktop, alice.id to alice, phone.id to phone),
        )

        val d = buildNode(desktop, serverDir, nowMs = { now })

        // Verify directory is online/loaded (alice is visible in dept-a -> loadedAtMs is set).
        assertEquals(HubPeerStanding.MEMBER, d.peers.standing(alice.id))

        // 1:1 path: P is hidden -> standing UNKNOWN -> canSignal/canCarry false and waiting is NOT_VISIBLE (never silent).
        assertEquals(HubPeerStanding.UNKNOWN, d.peers.standing(phone.id))
        assertFalse(d.bridge.canSignal(phone.id))
        assertEquals(HubWaitReason.NOT_VISIBLE, d.bridge.waiting.value[phone.id])
        assertFalse(d.bridge.canCarry(phone.id))
        assertFalse(
            d.bridge.sendDirect(
                phone.id,
                "m-r3",
                now,
                MessageWireFrame.TextMessage("m-r3", phone.id, desktop.id, "Desktop", "hello", now),
            ),
        )
        assertTrue(d.relay.sent.isEmpty())
        assertEquals(HubWaitReason.NOT_VISIBLE, d.bridge.waiting.value[phone.id])
        val notice = HubNoticeMath.notice(
            conversationId = phone.id,
            isGroup = false,
            groupLinkedToHub = false,
            contentViaHub = false,
            peerName = "Phone",
            peerOnline = false,
            waiting = d.bridge.waiting.value[phone.id],
            changedKey = null,
        )
        assertEquals(FlashHubNoticeKind.PEER_NOT_VISIBLE, notice?.kind)

        // Group path (ERROR-1096): when a member has no visible group-directory key either,
        // DirectoryHubSealing reports NOT_VISIBLE (never NOT_PUBLISHED), and HubGroupE2eeCoordinator
        // reports NOT_VISIBLE (never LEGACY_MEMBERS_PRESENT) while still allowing sends to visible members.
        assertEquals(HubSealingStatus.NOT_VISIBLE, d.sealing.statusFor(phone.id))
        val groupCoordinator = HubGroupE2eeCoordinator(desktop.id, desktop.crypto, MemoryHubGroupEpochKeyStore())
        val groupBridge = buildNode(
            desktop,
            serverDir,
            nowMs = { now },
            groupLinked = { it == "g-cross" },
            groupE2ee = groupCoordinator,
            groupMembershipProvider = { if (it == "g-cross") setOf(desktop.id, alice.id, phone.id) to 1L else null },
            groupMemberAllowed = { gid, id -> gid == "g-cross" && id in setOf(desktop.id, alice.id, phone.id) },
        )
        val groupStateWithoutSharedHubGrant = groupCoordinator.evaluateGroup(
            groupId = "g-cross",
            activeMembers = setOf(desktop.id, alice.id, phone.id),
            sealing = groupBridge.sealing,
        )
        assertEquals(GroupE2eeCompatStatus.NOT_VISIBLE, groupStateWithoutSharedHubGrant.status)
        assertEquals(listOf(phone.id), groupStateWithoutSharedHubGrant.notVisibleMembers)
        assertTrue(groupStateWithoutSharedHubGrant.legacyMembers.isEmpty())
        assertTrue(groupStateWithoutSharedHubGrant.canSendEncrypted)
        assertTrue(groupStateWithoutSharedHubGrant.userDisclosure().contains("1 member can't be reached through the Hub"))
        val grpFrame = GroupWireFrame.Message("g-cross", "gm-r3", desktop.id, "Desktop", now, "team update")
        assertTrue(groupBridge.bridge.sendGroup(alice.id, "gm-r3", now, grpFrame), "visible member alice still receives")
        assertFalse(groupBridge.bridge.sendGroup(phone.id, "gm-r3", now, grpFrame), "not-visible phone is skipped")

        // Q2b: when the server's group-aware /members?deviceId= route returns the redacted key for a shared hub group,
        // groupMemberStatusFor resolves AVAILABLE while 1:1 standing remains UNKNOWN / NOT_VISIBLE.
        val q2bDir = ScriptedOrgDirectory(
            mutableMapOf(desktop.id to desktop, alice.id to alice, phone.id to phone),
            hubLinkedGroups = mutableMapOf("g-cross" to setOf(desktop.id, alice.id, phone.id)),
        )
        val q2bNode = buildNode(
            desktop,
            q2bDir,
            nowMs = { now },
            groupLinked = { it == "g-cross" },
            groupE2ee = HubGroupE2eeCoordinator(desktop.id, desktop.crypto, MemoryHubGroupEpochKeyStore()),
            groupMembershipProvider = { if (it == "g-cross") setOf(desktop.id, alice.id, phone.id) to 1L else null },
            groupMemberAllowed = { gid, id -> gid == "g-cross" && id in setOf(desktop.id, alice.id, phone.id) },
        )
        assertEquals(HubSealingStatus.AVAILABLE, q2bNode.sealing.groupMemberStatusFor("g-cross", phone.id))
        assertEquals(GroupE2eeCompatStatus.ENCRYPTED, q2bNode.bridge.evaluateGroupE2ee("g-cross")?.status)
        assertTrue(q2bNode.bridge.canCarry(phone.id, group = true, groupId = "g-cross"))
        assertTrue(q2bNode.bridge.sendGroup(phone.id, "gm-q2b", now, grpFrame))
        assertEquals(HubPeerStanding.UNKNOWN, q2bNode.peers.standing(phone.id))
        assertFalse(q2bNode.bridge.canCarry(phone.id))
        assertEquals(HubWaitReason.NOT_VISIBLE, q2bNode.bridge.waiting.value[phone.id])
    }

    @Test
    fun r3_hiddenDepartment_updatesStaleWaitingReasonToNotVisibleWhenPeerBecomesUnknown() = runTest {
        var now = 1_700_000_000_000L
        val desktop = DeviceState("desktop-d", "dept-a")
        val phone = DeviceState("phone-p", "dept-a")
        val serverDir = ScriptedOrgDirectory(mutableMapOf(desktop.id to desktop, phone.id to phone))
        val d = buildNode(desktop, serverDir, nowMs = { now })

        // First trigger a KEY_CHANGED wait while P is visible.
        assertTrue(d.bridge.canCarry(phone.id))
        phone.reEnrollInto("dept-b", hidden = false)
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L
        assertFalse(d.bridge.canCarry(phone.id))
        assertEquals(HubWaitReason.KEY_CHANGED, d.bridge.waiting.value[phone.id])

        // Now P moves to a hidden department and cache expires -> standing becomes UNKNOWN.
        // Phase 4 replaces the stale waiting reason with HubWaitReason.NOT_VISIBLE.
        phone.hiddenFromCaller = true
        now += HubPeerDirectory.DEFAULT_TTL_MS + 1L
        assertEquals(HubPeerStanding.UNKNOWN, d.peers.standing(phone.id))
        assertFalse(d.bridge.canCarry(phone.id))
        assertEquals(HubWaitReason.NOT_VISIBLE, d.bridge.waiting.value[phone.id])
    }

    @Test
    fun r4_inboundReject_unpairedHiddenSenderIsRejectedWithNeitherPairedAndAcked() = runTest {
        val now = 1_700_000_000_000L
        val desktop = DeviceState("desktop-d", "dept-a")
        val phone = DeviceState("phone-p", "dept-b", hiddenFromCaller = true)
        val serverDir = ScriptedOrgDirectory(mutableMapOf(desktop.id to desktop, phone.id to phone))

        val d = buildNode(desktop, serverDir, nowMs = { now }, isPaired = { false })
        val p = buildNode(phone, serverDir, nowMs = { now }, isPaired = { false })

        // P can see D (dept-a is visible), so P seals a real 1:1 message to D's sealing key.
        assertTrue(p.bridge.canCarry(desktop.id))
        assertTrue(
            p.bridge.sendDirect(
                desktop.id,
                "m-r4",
                now,
                MessageWireFrame.TextMessage("m-r4", desktop.id, phone.id, "Phone", "can you see me?", now),
            ),
        )
        val wire = p.relay.sent.single()
        assertEquals(HubSealing.ENVELOPE_TYPE, wire.type)

        // D cannot see P in directory (hidden dept-b) and is not paired -> HubChatBridge.process rejects before open.
        val capturedLogs = mutableListOf<Pair<FlashLogLevel, String>>()
        val previousLevel = FlashLog.minLevel()
        FlashLog.setMinLevel(FlashLogLevel.INFO)
        FlashLog.installSink(FlashLogSink { level, tag, message, _ ->
            if (tag == "HUB") capturedLogs += level to message
        })
        val outcome = try {
            d.bridge.handleInbound(
                HubInbound(phone.id, wire.id, wire.type, wire.sentAt, wire.payload),
                d.sink,
            )
        } finally {
            FlashLog.setMinLevel(previousLevel)
            FlashLog.installSink(FlashLogSink { level, tag, message, throwable ->
                System.err.println("${level.name.first()}/$tag: $message")
                throwable?.printStackTrace(System.err)
            })
        }

        assertEquals(HubInboundOutcome.REJECTED, outcome)
        assertTrue(d.sink.direct.isEmpty(), "rejected inbound message must not reach sink")
        assertEquals(listOf("m-r4"), d.relay.recvAcks, "rejected message is acknowledged so hub deletes it")
        assertTrue(
            capturedLogs.any { (level, msg) ->
                level == FlashLogLevel.WARN &&
                    "sender is neither paired nor in the organisation directory" in msg
            },
            "expected 'neither paired' rejection log, got: $capturedLogs",
        )
    }
}
