@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import com.transfer.flash.core.common.model.FlashDevice
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashTransportType
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.discovery.FlashDiscoveredEndpoint
import com.transfer.flash.core.discovery.FlashDiscoveryState
import com.transfer.flash.core.enterprise.DeviceNameSyncState
import com.transfer.flash.core.enterprise.DirectorySyncApi
import com.transfer.flash.core.enterprise.DirectorySyncPageResult
import com.transfer.flash.core.enterprise.OrgDirectorySync
import com.transfer.flash.core.enterprise.OrgSyncOutcome
import com.transfer.flash.core.enterprise.RealOrgPeerResolver
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.certs.HubRoles
import com.transfer.flash.core.hubprotocol.certs.HubScopes
import com.transfer.flash.core.hubprotocol.certs.OrgMemberStatement
import com.transfer.flash.core.hubprotocol.rest.DirectoryMemberSyncDto
import com.transfer.flash.core.hubprotocol.rest.DirectorySyncDto
import com.transfer.flash.core.messaging.DefaultPeerNameDirectory
import com.transfer.flash.core.messaging.reconcilePeerNameFromDirectory
import com.transfer.flash.core.messaging.refreshPeerNameIfChanged
import com.transfer.flash.core.network.ws.JvmWsFlashNetwork
import com.transfer.flash.core.persistence.db.dao.ConversationDao
import com.transfer.flash.core.persistence.db.dao.GroupMemberDao
import com.transfer.flash.core.persistence.db.dao.OrgDirectoryDao
import com.transfer.flash.core.persistence.db.dao.OrgMemberSummary
import com.transfer.flash.core.persistence.db.dao.toSummary
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import com.transfer.flash.core.persistence.db.entity.HubGroupRosterEntity
import com.transfer.flash.core.persistence.db.entity.OrgDepartmentEntity
import com.transfer.flash.core.persistence.db.entity.OrgDirectoryMemberEntity
import com.transfer.flash.core.persistence.db.entity.OrgSyncStateEntity
import com.transfer.flash.core.security.crypto.PersistedFlashCrypto
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import com.transfer.flash.core.security.enterprise.FlashCryptoEcdsaVerifier
import com.transfer.flash.core.security.enterprise.HubClientAuth
import com.transfer.flash.core.security.identity.IdentityKeyVault
import com.transfer.flash.core.security.pairing.FlashTrustedPeer
import com.transfer.flash.core.security.pairing.PairingPhase
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.core.security.trust.VouchVerdict
import com.transfer.flash.ui.settings.FlashDeviceNameSyncStatus
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Phase 3 & Phase 4 verification for Desktop host wiring (`DesktopEngine`, `DesktopShell`).
 *
 * Covers:
 * - A3.7: local rename cleaning (`HubNames.clean`), live LAN hello / discovery / pairing updates,
 *   `EnterpriseHub.onLocalNameChanged` hook when enrolled, and `fromHub` no-ping-pong guard.
 * - A3.8 / Settings: `DeviceNameSyncState` -> `FlashDeviceNameSyncStatus` mapping and dialog wiring.
 * - A4.1: source guard asserting zero `getTrustedPeers()[` ad-hoc lookups in `desktop/src/jvmMain/`.
 * - A4.3: session-up peer name refresh updates trust/title/group-member once and performs zero writes
 *   when unchanged.
 * - A4.4: `OrgDirectorySync.onDisplayNameChanged` + `reconcilePeerNameFromDirectory` on Hub-vs-trust
 *   divergence.
 * - A4.6: duplicate `NearbyTrustedPeerUi` and `NearbyPeerUi` 4-char fingerprint suffix.
 */
class DesktopNameRefreshTest {

    private val tempDirs = mutableListOf<File>()
    private val engines = mutableListOf<DesktopEngine>()

    @AfterTest
    fun tearDown() {
        engines.forEach { runCatching { it.stop() } }
        engines.clear()
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
    }

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().also { tempDirs += it }

    private fun engine(label: String): DesktopEngine {
        val state = tempDir("flash-name-$label-state")
        val received = tempDir("flash-name-$label-received")
        return testDesktopEngine(receivedRoot = received, stateDir = state).also { engines += it }
    }

    @Test
    fun `A3_7 rename cleans via HubNames updates live advert hello pairing and queues hub sync without ping pong`() = runBlocking {
        val alpha = engine("alpha")
        val beta = engine("beta")
        alpha.start()
        beta.start()
        assertTrue(await(BOOT_TIMEOUT_MS) { alpha.ready.value && beta.ready.value }, "engines did not boot")

        val alphaId = alpha.localDeviceId
        val betaId = beta.localDeviceId
        assertTrue(
            await(SESSION_TIMEOUT_MS) {
                alpha.network.activeSessions.value.containsKey(FlashDeviceId(betaId)) &&
                    beta.network.activeSessions.value.containsKey(FlashDeviceId(alphaId))
            },
            "engines did not connect",
        )

        val initialName = alpha.localFriendlyNameState.value

        // Control/bidi-only input is rejected without mutating any state.
        assertFalse(alpha.renameLocalDevice("  \u0000\u202E\u200B  "))
        assertFalse(alpha.updateFriendlyName("\u0007\uFEFF"))
        assertEquals(initialName, alpha.localFriendlyNameState.value)
        assertEquals(initialName, alpha.identity.friendlyName)

        // Hostile whitespace/control characters are cleaned consistently via HubNames.clean.
        assertTrue(alpha.renameLocalDevice("  Aurora\u200B  Desk\u0007  "))
        assertEquals("Aurora Desk", alpha.localFriendlyNameState.value)
        assertEquals("Aurora Desk", alpha.localFriendlyName)
        assertEquals("Aurora Desk", alpha.identity.friendlyName)
        assertEquals("Aurora Desk", (alpha.network as JvmWsFlashNetwork).localFriendlyName)

        // Pairing hello/request after rename carries the cleaned live name without restart.
        alpha.pairing.beginPair(betaId, "beta") { }
        assertTrue(
            await(PAIR_TIMEOUT_MS) { beta.pairing.pairing.value?.phase == PairingPhase.RequestReceived },
            "beta never received pairing request",
        )
        assertEquals("Aurora Desk", beta.pairing.pairing.value?.peerName)

        // Discovery advert on beta refreshes with the new name.
        assertTrue(
            await(SESSION_TIMEOUT_MS) {
                beta.discovery.discoveredEndpoints.value
                    .firstOrNull { it.deviceId.value == alphaId }
                    ?.friendlyName == "Aurora Desk"
            },
            "beta never observed updated discovery advert",
        )

        // When enrolled, user-initiated local rename calls EnterpriseHub.onLocalNameChanged -> QUEUED.
        val rootCrypto = PersistedFlashCrypto(tempDir("root-crypto"), IdentityKeyVault.PassThrough)
        val hubCrypto = PersistedFlashCrypto(tempDir("hub-crypto"), IdentityKeyVault.PassThrough)
        val rootKey = Base64.encode(rootCrypto.identityPublicKeyEncoded)
        val hubKey = Base64.encode(hubCrypto.identityPublicKeyEncoded)
        val nowMs = System.currentTimeMillis()
        val cert = signedDeviceCert(
            deviceId = alphaId,
            subjectKey = Base64.encode(alpha.crypto.identityPublicKeyEncoded),
            issuerKey = hubKey,
            signer = hubCrypto,
            nowMs = nowMs,
        )
        val delegation = signedDelegation(rootKey, hubKey, rootCrypto, nowMs)
        alpha.enterpriseTrustStore.saveCredentials(
            EnrollmentCredentials(
                hubUrl = "https://127.0.0.1:1",
                rootFingerprint = HubClientAuth.rootFingerprintHex(rootKey),
                rootPublicKey = rootKey,
                deviceCert = cert,
                delegationChain = listOf(delegation),
                enrolledAtMs = nowMs,
                hubName = "Acme Hub",
            ),
        )
        assertTrue(await(5_000L) { alpha.enterpriseTrustStore.isEnrolled })

        assertTrue(alpha.renameLocalDevice("  Beacon\u0007  PC "))
        assertEquals("Beacon PC", alpha.localFriendlyNameState.value)
        assertEquals("Beacon PC", alpha.enterpriseTrustStore.getPendingDeviceName())
        assertTrue(
            await(5_000L) { alpha.deviceNameSyncState.value == DeviceNameSyncState.QUEUED },
            "deviceNameSyncState must become QUEUED after local rename while enrolled",
        )

        // Adopting an admin-locked name (fromHub = true) updates local name WITHOUT re-calling onLocalNameChanged.
        alpha.enterpriseTrustStore.setPendingDeviceName(null)
        alpha.enterpriseTrustStore.setDeviceNameLocked(true)
        assertTrue(alpha.applyHubLockedName("  Corp\u200B Locked  "))
        assertEquals("Corp Locked", alpha.localFriendlyNameState.value)
        assertEquals("Corp Locked", alpha.identity.friendlyName)
        assertEquals("Corp Locked", (alpha.network as JvmWsFlashNetwork).localFriendlyName)
        assertNull(
            alpha.enterpriseTrustStore.getPendingDeviceName(),
            "fromHub = true must never queue an echo PUT back to the Hub",
        )
    }

    @Test
    fun `A4_3 desktop session refresh updates trust title and group member once and writes nothing when unchanged`() = runBlocking {
        val alpha = engine("session-refresh")
        alpha.start()
        assertTrue(await(BOOT_TIMEOUT_MS) { alpha.ready.value }, "engine did not boot")

        val peerId = "peer-session-1"
        assertTrue(alpha.trust.trustPeer(FlashDeviceId(peerId), "Old Alice") is FlashResult.Success)
        assertEquals("Old Alice", alpha.peerNames.nameOf(peerId))

        // First session report with a changed, dirty name cleans and updates trust store + peerNames.
        assertTrue(alpha.refreshPeerNameOnSession(peerId, "  Alice\u200B  Updated\u0007 "))
        assertEquals("Alice Updated", alpha.trust.getTrustedPeers()[FlashDeviceId(peerId)])
        assertEquals("Alice Updated", alpha.peerNames.nameOf(peerId))

        // Second emission with the same cleaned name returns false (zero DB / trust writes).
        assertFalse(alpha.refreshPeerNameOnSession(peerId, "Alice Updated"))

        // Control-only / blank name never overwrites the existing trusted name.
        assertFalse(alpha.refreshPeerNameOnSession(peerId, "\u0000\u202E"))
        assertEquals("Alice Updated", alpha.trust.getTrustedPeers()[FlashDeviceId(peerId)])

        // Untrusted non-colleague peer is ignored.
        assertFalse(alpha.refreshPeerNameOnSession("stranger-peer", "Stranger"))
        assertNull(alpha.trust.getTrustedPeers()[FlashDeviceId("stranger-peer")])

        // Verify exact write counts (1 on change, 0 on unchanged) with DesktopTrustStore + counting DAOs.
        val trust = CountingTrustStore(DesktopTrustStore(tempDir("counting-trust"), IdentityKeyVault.PassThrough))
        trust.delegate.trustPeer(FlashDeviceId(peerId), "Old Alice")
        val convDao = CountingConversationDao().apply {
            rows[peerId] = ConversationEntity(id = peerId, title = "Old Alice", isGroup = false, sortOrder = 1L)
        }
        val groupDao = CountingGroupMemberDao().apply {
            rows["grp-1" to peerId] = GroupMemberEntity(
                groupId = "grp-1",
                deviceId = peerId,
                displayName = "Old Alice",
                joinedAt = 1L,
                membershipVersion = 1L,
                operationId = "op-1",
                isActive = true,
            )
        }
        val titleEvents = mutableListOf<Pair<String, String>>()

        assertTrue(
            refreshPeerNameIfChanged(
                peerId = peerId,
                rawNewName = "Alice Two",
                trustStore = trust,
                conversationDao = convDao,
                groupMemberDao = groupDao,
                onTitleChanged = { id, name -> titleEvents += id to name },
            ),
        )
        assertEquals(1, trust.trustPeerCalls)
        assertEquals(1, convDao.updateDirectTitleCalls)
        assertEquals(1, groupDao.updateMemberDisplayNameCalls)
        assertEquals(listOf(peerId to "Alice Two"), titleEvents)

        // Repeated identical emission triggers zero additional writes.
        assertFalse(
            refreshPeerNameIfChanged(
                peerId = peerId,
                rawNewName = "Alice Two",
                trustStore = trust,
                conversationDao = convDao,
                groupMemberDao = groupDao,
                onTitleChanged = { id, name -> titleEvents += id to name },
            ),
        )
        assertEquals(1, trust.trustPeerCalls)
        assertEquals(1, convDao.updateDirectTitleCalls)
        assertEquals(1, groupDao.updateMemberDisplayNameCalls)
        assertEquals(1, titleEvents.size)
    }

    @Test
    fun `A4_4 directory onDisplayNameChanged and reconcilePeerNameFromDirectory align Hub vs trust divergence`() = runBlocking {
        val rootCrypto = PersistedFlashCrypto(tempDir("dir-root"), IdentityKeyVault.PassThrough)
        val hubCrypto = PersistedFlashCrypto(tempDir("dir-hub"), IdentityKeyVault.PassThrough)
        val localCrypto = PersistedFlashCrypto(tempDir("dir-local"), IdentityKeyVault.PassThrough)
        val peerCrypto = PersistedFlashCrypto(tempDir("dir-peer"), IdentityKeyVault.PassThrough)
        val rootKey = Base64.encode(rootCrypto.identityPublicKeyEncoded)
        val hubKey = Base64.encode(hubCrypto.identityPublicKeyEncoded)
        val nowMs = System.currentTimeMillis()
        val delegation = signedDelegation(rootKey, hubKey, rootCrypto, nowMs)
        val localCert = signedDeviceCert(
            deviceId = "local-desktop",
            subjectKey = Base64.encode(localCrypto.identityPublicKeyEncoded),
            issuerKey = hubKey,
            signer = hubCrypto,
            nowMs = nowMs,
        )
        val creds = EnrollmentCredentials(
            hubUrl = "https://hub.example.test",
            rootFingerprint = HubClientAuth.rootFingerprintHex(rootKey),
            rootPublicKey = rootKey,
            deviceCert = localCert,
            delegationChain = listOf(delegation),
            enrolledAtMs = nowMs,
            hubName = "Acme Hub",
        )

        val peerId = "colleague-1"
        val trust = CountingTrustStore(DesktopTrustStore(tempDir("dir-trust"), IdentityKeyVault.PassThrough))
        trust.delegate.trustPeer(FlashDeviceId(peerId), "Stale LAN Alice")

        val convDao = CountingConversationDao().apply {
            rows[peerId] = ConversationEntity(id = peerId, title = "Stale LAN Alice", isGroup = false, sortOrder = 1L)
        }
        val groupDao = CountingGroupMemberDao().apply {
            rows["grp-1" to peerId] = GroupMemberEntity(
                groupId = "grp-1",
                deviceId = peerId,
                displayName = "Stale LAN Alice",
                joinedAt = 1L,
                membershipVersion = 1L,
                operationId = "op-1",
                isActive = true,
            )
        }
        val orgDao = FakeOrgDirectoryDao()
        val resolver = RealOrgPeerResolver(
            dao = orgDao,
            trustStore = trust,
            isEnrolled = { true },
            localDeviceId = "local-desktop",
            clock = { nowMs },
        )
        val peerNames = DefaultPeerNameDirectory(trustStore = trust, orgPeerResolver = resolver)

        val pages = ArrayDeque<DirectorySyncDto>()
        val api = object : DirectorySyncApi {
            override suspend fun fetchDirectorySync(
                hubUrl: String,
                since: Long,
                epoch: String?,
                cursor: String?,
                limit: Int,
            ): DirectorySyncPageResult = DirectorySyncPageResult.Success(pages.removeFirst())
        }

        val sync = OrgDirectorySync(
            directoryClient = api,
            orgDirectoryDao = orgDao,
            credentialsProvider = { creds },
            verifier = FlashCryptoEcdsaVerifier(hubCrypto),
            scope = this,
            clock = { nowMs },
            onDisplayNameChanged = { deviceId, newDisplayName ->
                refreshPeerNameIfChanged(
                    peerId = deviceId,
                    rawNewName = newDisplayName,
                    trustStore = trust,
                    conversationDao = convDao,
                    groupMemberDao = groupDao,
                    orgPeerResolver = resolver,
                    fromHubDirectory = true,
                )
            },
        )

        // 1. Initial snapshot seeds "Hub Alice" while trustStore still holds "Stale LAN Alice" (ADDED does not fire onDisplayNameChanged).
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "epoch-1",
                version = 1L,
                fromVersion = 0L,
                fullResync = true,
                serverTimeMs = nowMs,
                delegationChain = listOf(delegation),
                members = listOf(signedMember(peerId, "Hub Alice", peerCrypto, hubCrypto, nowMs, serial = 1L)),
            ),
        )
        assertTrue(sync.syncOnce() is OrgSyncOutcome.Success)
        resolver.refreshFromSnapshot()

        // D8: PeerNameDirectory already shows Hub name and reports conflict so refreshResolver reconciles it.
        assertEquals("Hub Alice", peerNames.nameOf(peerId))
        assertEquals("Hub Alice", peerNames.conflictingDirectoryName(peerId))
        assertTrue(
            reconcilePeerNameFromDirectory(
                peerId = peerId,
                trustStore = trust,
                conversationDao = convDao,
                groupMemberDao = groupDao,
                orgPeerResolver = resolver,
            ),
        )
        assertNull(peerNames.conflictingDirectoryName(peerId))
        assertEquals("Hub Alice", trust.getTrustedPeers()[FlashDeviceId(peerId)])
        assertEquals("Hub Alice", convDao.get(peerId)?.title)
        assertEquals("Hub Alice", groupDao.member("grp-1", peerId)?.displayName)
        assertEquals(1, trust.trustPeerCalls)

        // 2. Delta batch renames colleague to "Hub Alicia" -> onDisplayNameChanged updates all stores once.
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "epoch-1",
                version = 2L,
                fromVersion = 1L,
                fullResync = false,
                serverTimeMs = nowMs,
                delegationChain = listOf(delegation),
                members = listOf(signedMember(peerId, "  Hub\u200B  Alicia ", peerCrypto, hubCrypto, nowMs, serial = 2L)),
            ),
        )
        assertTrue(sync.syncOnce(force = true) is OrgSyncOutcome.Success)
        resolver.refreshFromSnapshot()
        assertEquals("Hub Alicia", trust.getTrustedPeers()[FlashDeviceId(peerId)])
        assertEquals("Hub Alicia", convDao.get(peerId)?.title)
        assertEquals("Hub Alicia", groupDao.member("grp-1", peerId)?.displayName)
        assertEquals(2, trust.trustPeerCalls)

        // 3. Unchanged batch triggers zero extra writes.
        pages.addLast(
            DirectorySyncDto(
                directoryEpoch = "epoch-1",
                version = 3L,
                fromVersion = 2L,
                fullResync = false,
                serverTimeMs = nowMs,
                delegationChain = listOf(delegation),
                members = listOf(signedMember(peerId, "Hub Alicia", peerCrypto, hubCrypto, nowMs, serial = 3L)),
            ),
        )
        assertTrue(sync.syncOnce(force = true) is OrgSyncOutcome.Success)
        assertEquals(2, trust.trustPeerCalls)
        assertEquals(2, convDao.updateDirectTitleCalls)
        assertEquals(2, groupDao.updateMemberDisplayNameCalls)
    }

    @Test
    fun `A3_8 and A4_6 settings sync status mapping and duplicate Nearby peer 4-char fingerprint suffix`() {
        assertEquals(FlashDeviceNameSyncStatus.IDLE, DeviceNameSyncState.IDLE.toFlashSettingsStatus())
        assertEquals(FlashDeviceNameSyncStatus.QUEUED, DeviceNameSyncState.QUEUED.toFlashSettingsStatus())
        assertEquals(FlashDeviceNameSyncStatus.ADMIN_LOCKED, DeviceNameSyncState.ADMIN_LOCKED.toFlashSettingsStatus())

        val fingerprints = mapOf(
            "peer-1" to "0011:2233:A1F3",
            "peer-2" to "4455:6677:9E04",
            "peer-3" to "8899:AABB:CCDD",
            "disc-1" to "1234:5678:DEAD",
            "disc-2" to "9ABC:DEF0:BEEF",
        )
        val state = nearbyUiStateOf(
            trusted = listOf(
                FlashTrustedPeer(id = "peer-1", name = "Sam", verified = true),
                FlashTrustedPeer(id = "peer-2", name = "Sam", verified = true),
                FlashTrustedPeer(id = "peer-3", name = "Bob", verified = true),
            ),
            discovered = listOf(
                FlashDiscoveredEndpoint(
                    device = FlashDevice(FlashDeviceId("disc-1"), "Pixel 9", FlashTransportType.LAN),
                    hostAddress = "192.168.1.10",
                    port = 45822,
                    serviceName = "Flash Pixel 9",
                ),
                FlashDiscoveredEndpoint(
                    device = FlashDevice(FlashDeviceId("disc-2"), "Pixel 9", FlashTransportType.LAN),
                    hostAddress = "192.168.1.11",
                    port = 45822,
                    serviceName = "Flash Pixel 9",
                ),
            ),
            discoveryState = FlashDiscoveryState(isDiscovering = true, advertisedPort = 45822),
            ui = null,
            ready = true,
            localFriendlyName = "Desktop",
            localDeviceId = "local-1",
            liveSessions = 0,
            peerFingerprint = { fingerprints[it] },
        )

        assertEquals(
            mapOf(
                "peer-1" to "Sam (a1f3)",
                "peer-2" to "Sam (9e04)",
                "peer-3" to "Bob",
            ),
            state.trustedPeers.associate { it.id to it.name },
        )
        assertEquals(
            mapOf(
                "disc-1" to "Pixel 9 (dead)",
                "disc-2" to "Pixel 9 (beef)",
            ),
            state.peers.associate { it.id to it.name },
        )
    }

    @Test
    fun `A4_1 source guard enforces zero ad-hoc getTrustedPeers bracket lookups and checks Desktop host wiring`() {
        val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "desktop/src/jvmMain").isDirectory }
        val jvmMain = File(root, "desktop/src/jvmMain")
        val ktFiles = jvmMain.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(ktFiles.isNotEmpty())

        val adHocPattern = Regex("""getTrustedPeers\(\)\s*\[""")
        val offending = ktFiles.mapNotNull { file ->
            val lines = file.readLines()
            val hits = lines.mapIndexedNotNull { idx, line ->
                if (adHocPattern.containsMatchIn(line)) "${file.name}:${idx + 1}" else null
            }
            hits.takeIf { it.isNotEmpty() }
        }.flatten()
        assertTrue(
            offending.isEmpty(),
            "Found ad-hoc getTrustedPeers()[ lookups in desktop/src/jvmMain: $offending",
        )

        val engineSrc = File(jvmMain, "kotlin/com/transfer/flash/desktop/DesktopEngine.kt").readText()
        assertTrue(engineSrc.contains("friendlyNameProvider = { effectiveFriendlyName() }"))
        assertTrue(engineSrc.contains("onAdminLockedName = { hubName -> applyHubLockedName(hubName) }"))
        assertTrue(engineSrc.contains("enterpriseHubRef?.onLocalNameChanged(cleaned)"))
        assertTrue(engineSrc.contains("onDisplayNameChanged ="))
        assertTrue(engineSrc.contains("reconcilePeerNameFromDirectory("))
        assertTrue(engineSrc.contains("refreshPeerNameOnSession("))
        assertFalse(engineSrc.contains("val friendlyName = effectiveFriendlyName()"))

        val shellSrc = File(jvmMain, "kotlin/com/transfer/flash/desktop/DesktopShell.kt").readText()
        assertTrue(shellSrc.contains("cleanName = HubNames::clean"))
        assertTrue(shellSrc.contains("isAdminLocked ="))
        assertTrue(shellSrc.contains("deviceNameSyncStatus = deviceNameSyncStatus"))
        assertTrue(shellSrc.contains("PeerNameDisambiguator.disambiguate("))
    }

    private fun signedDelegation(
        rootKey: String,
        hubKey: String,
        rootCrypto: PersistedFlashCrypto,
        nowMs: Long,
    ): DelegationCert {
        val unsigned = DelegationCert(
            rootPublicKey = rootKey,
            delegatePublicKey = hubKey,
            scopes = setOf(HubScopes.ENROL_MEMBER, HubScopes.REVOKE_MEMBER),
            validFrom = nowMs - 60_000L,
            validTo = nowMs + 86_400_000L,
            maxDevices = 100,
            serial = 1L,
            signature = "",
        )
        return unsigned.copy(signature = Base64.encode(rootCrypto.sign(unsigned.canonicalBytes())))
    }

    private fun signedDeviceCert(
        deviceId: String,
        subjectKey: String,
        issuerKey: String,
        signer: PersistedFlashCrypto,
        nowMs: Long,
    ): DeviceCert {
        val unsigned = DeviceCert(
            deviceId = deviceId,
            subjectPublicKey = subjectKey,
            role = HubRoles.MEMBER,
            department = "dept-1",
            validFrom = nowMs - 60_000L,
            validTo = nowMs + 86_400_000L,
            serial = 10L,
            issuerPublicKey = issuerKey,
            issuerSignature = "",
        )
        return unsigned.copy(issuerSignature = Base64.encode(signer.sign(unsigned.canonicalBytes())))
    }

    private fun signedMember(
        deviceId: String,
        displayName: String,
        subjectCrypto: PersistedFlashCrypto,
        hubCrypto: PersistedFlashCrypto,
        nowMs: Long,
        serial: Long,
    ): DirectoryMemberSyncDto {
        val unsigned = OrgMemberStatement(
            deviceId = deviceId,
            subjectPublicKey = Base64.encode(subjectCrypto.identityPublicKeyEncoded),
            departmentId = "dept-1",
            role = HubRoles.MEMBER,
            issuedAtMs = nowMs,
            statementSerial = serial,
            issuerSignature = "",
        )
        val sig = Base64.encode(hubCrypto.sign(unsigned.canonicalBytes()))
        return DirectoryMemberSyncDto(
            deviceId = deviceId,
            displayName = displayName,
            departmentId = "dept-1",
            role = HubRoles.MEMBER,
            statement = unsigned.copy(issuerSignature = sig),
        )
    }

    private class CountingTrustStore(val delegate: DesktopTrustStore) : FlashTrustStore by delegate {
        var trustPeerCalls = 0
        override fun trustPeer(deviceId: FlashDeviceId, friendlyName: String): FlashResult<Unit> {
            trustPeerCalls++
            return delegate.trustPeer(deviceId, friendlyName)
        }
    }

    private class CountingConversationDao : ConversationDao {
        val rows = LinkedHashMap<String, ConversationEntity>()
        var updateDirectTitleCalls = 0
        override suspend fun upsert(conversation: ConversationEntity) { rows[conversation.id] = conversation }
        override fun observeAll(): Flow<List<ConversationEntity>> = flowOf(rows.values.toList())
        override suspend fun get(id: String): ConversationEntity? = rows[id]
        override suspend fun getByIds(ids: List<String>): List<ConversationEntity> = ids.mapNotNull { rows[it] }
        override suspend fun setArchived(id: String, archived: Boolean) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setMuted(id: String, muted: Boolean) = Unit
        override suspend fun setRadioPolicy(id: String, radioPolicy: String) = Unit
        override suspend fun updateLastReadCursor(id: String, cursor: String) = Unit
        override suspend fun clearLastReadCursor(id: String) = Unit
        override suspend fun deleteConversations(ids: List<String>) { ids.forEach { rows.remove(it) } }
        override suspend fun updateDirectTitle(id: String, title: String) {
            updateDirectTitleCalls++
            rows[id]?.takeIf { !it.isGroup }?.let { rows[id] = it.copy(title = title) }
        }
    }

    private class CountingGroupMemberDao : GroupMemberDao {
        val rows = LinkedHashMap<Pair<String, String>, GroupMemberEntity>()
        var updateMemberDisplayNameCalls = 0
        override suspend fun upsert(member: GroupMemberEntity) { rows[member.groupId to member.deviceId] = member }
        override fun observeMembers(groupId: String): Flow<List<GroupMemberEntity>> =
            flowOf(rows.values.filter { it.groupId == groupId })
        override suspend fun activeMembers(groupId: String): List<GroupMemberEntity> =
            rows.values.filter { it.groupId == groupId && it.isActive }
        override suspend fun allActiveMembers(): List<GroupMemberEntity> =
            rows.values.filter { it.isActive }
        override suspend fun allMembers(groupId: String): List<GroupMemberEntity> =
            rows.values.filter { it.groupId == groupId }
        override suspend fun member(groupId: String, deviceId: String): GroupMemberEntity? =
            rows[groupId to deviceId]
        override suspend fun activeCount(groupId: String): Int =
            rows.values.count { it.groupId == groupId && it.isActive }
        override suspend fun activeGroupIdsFor(deviceId: String): List<String> =
            rows.values.filter { it.deviceId == deviceId && it.isActive }.map { it.groupId }.distinct()
        override suspend fun updateMemberDisplayName(deviceId: String, newName: String) {
            updateMemberDisplayNameCalls++
            for ((key, row) in rows.entries.toList()) {
                if (key.second == deviceId && row.certSig == null) {
                    rows[key] = row.copy(displayName = newName)
                }
            }
        }
    }

    private class FakeOrgDirectoryDao : OrgDirectoryDao {
        val members = LinkedHashMap<String, OrgDirectoryMemberEntity>()
        val rosters = LinkedHashMap<String, HubGroupRosterEntity>()
        var syncState: OrgSyncStateEntity? = null
        override suspend fun upsertMembers(members: List<OrgDirectoryMemberEntity>) {
            members.forEach { this.members[it.deviceId] = it }
        }
        override suspend fun deleteMembers(deviceIds: List<String>) {
            deviceIds.forEach { members.remove(it) }
        }
        override suspend fun findMemberByDeviceId(deviceId: String): OrgDirectoryMemberEntity? = members[deviceId]
        override suspend fun findMemberByFingerprint(fingerprint: String): OrgDirectoryMemberEntity? =
            members.values.firstOrNull { it.subjectPublicKeyFingerprint == fingerprint }
        override suspend fun searchMembers(prefix: String, limit: Int): List<OrgDirectoryMemberEntity> =
            members.values.take(limit)
        override suspend fun listMembersByDepartment(departmentId: String): List<OrgDirectoryMemberEntity> =
            members.values.filter { it.departmentId == departmentId }
        override suspend fun listAllMembers(): List<OrgDirectoryMemberEntity> = members.values.toList()
        override suspend fun listMemberSummaries(): List<OrgMemberSummary> = members.values.map { it.toSummary() }
        override suspend fun upsertDepartments(departments: List<OrgDepartmentEntity>) = Unit
        override suspend fun deleteDepartments(ids: List<String>) = Unit
        override suspend fun listDepartments(): List<OrgDepartmentEntity> = emptyList()
        override suspend fun getSyncState(): OrgSyncStateEntity? = syncState
        override suspend fun setSyncState(state: OrgSyncStateEntity) { syncState = state }
        override suspend fun clearMembers() = members.clear()
        override suspend fun clearDepartments() = Unit
        override suspend fun clearSyncState() { syncState = null }
        override suspend fun allGroupRosters(): List<HubGroupRosterEntity> = rosters.values.toList()
        override suspend fun groupRoster(groupId: String): HubGroupRosterEntity? = rosters[groupId]
        override suspend fun upsertGroupRosters(rosters: List<HubGroupRosterEntity>) {
            rosters.forEach { this.rosters[it.groupId] = it }
        }
        override suspend fun clearGroupRosters() = rosters.clear()
    }

    private suspend fun await(timeoutMs: Long, condition: () -> Boolean): Boolean =
        withTimeoutOrNull(timeoutMs) {
            while (!condition()) delay(POLL_MS)
            true
        } == true

    private companion object {
        const val BOOT_TIMEOUT_MS = 30_000L
        const val SESSION_TIMEOUT_MS = 30_000L
        const val PAIR_TIMEOUT_MS = 15_000L
        const val POLL_MS = 100L
    }
}
