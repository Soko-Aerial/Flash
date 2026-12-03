@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash

import com.transfer.flash.core.enterprise.DeviceNameSyncState
import com.transfer.flash.core.enterprise.EnterpriseHub
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.crypto.FlashEcKeyPair
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import com.transfer.flash.debug.DiscoveryEngineHolder
import com.transfer.flash.ui.chat.FlashOrgStrings
import com.transfer.flash.ui.settings.FlashDeviceNameSyncStatus
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies Phase 3 & Phase 4 Android host wiring in `app/`:
 * - `DeviceNameSyncState` -> `FlashDeviceNameSyncStatus` mapping and resource strings (A3.8)
 * - `DiscoveryEngineHolder.updateFriendlyName` cleaning, Hub notification, and `fromHub = true` ping-pong prevention (A3.5, A3.7)
 * - Source guards ensuring zero ad-hoc `getTrustedPeers()[` lookups remain in `app/src/main/` (A4.1)
 */
class NameChangeHostWiringTest {

    private var createdHub: EnterpriseHub? = null
    private var hubScope: CoroutineScope? = null

    @After
    fun tearDown() {
        DiscoveryEngineHolder.onLocalNameAdopted = null
        DiscoveryEngineHolder.installEnterpriseHubForTesting(null, null)
        createdHub?.shutdown()
        createdHub = null
        hubScope?.cancel()
        hubScope = null
    }

    private fun repoFile(relativePath: String): File {
        val base = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath)
    }

    private fun repoDir(relativePath: String): File {
        val base = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .first { File(it, relativePath).isDirectory }
        return File(base, relativePath)
    }

    private fun androidStringValues(): Map<String, String> {
        val xml = repoFile("app/src/main/res/values/strings.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml)
        val nodes = doc.getElementsByTagName("string")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i)
            val name = el.attributes.getNamedItem("name").nodeValue
            out[name] = el.textContent.replace("\\'", "'")
        }
        return out
    }

    private fun dummyCrypto(): FlashCrypto = object : FlashCrypto {
        override val identityPublicKeyEncoded: ByteArray = ByteArray(0)
        override fun sign(data: ByteArray): ByteArray = ByteArray(0)
        override fun verify(signature: ByteArray, data: ByteArray, peerPublicKey: ByteArray): Boolean = false
        override fun generateEphemeralEcdhKeyPair(): FlashEcKeyPair =
            throw UnsupportedOperationException("Not used in name wiring test")
        override fun ecdhSessionKey(selfEphemeral: FlashEcKeyPair, peerEphemeralPublicKey: ByteArray): ByteArray = ByteArray(32)
    }

    private fun enrolledCredentials(): EnrollmentCredentials = EnrollmentCredentials(
        hubUrl = "https://hub.example.test",
        rootFingerprint = "ROOTFP",
        rootPublicKey = "ROOTPK",
        deviceCert = DeviceCert(
            deviceId = "dev-android-1",
            subjectPublicKey = "DEVPK",
            role = "MEMBER",
            department = "eng",
            validFrom = 0L,
            validTo = Long.MAX_VALUE,
            serial = 1L,
            issuerPublicKey = "ROOTPK",
            issuerSignature = "SIG",
        ),
    )

    @Test
    fun deviceNameSyncStateMapsToUiSyncStatus() {
        assertEquals(FlashDeviceNameSyncStatus.IDLE, DeviceNameSyncState.IDLE.toFlashDeviceNameSyncStatus())
        assertEquals(FlashDeviceNameSyncStatus.QUEUED, DeviceNameSyncState.QUEUED.toFlashDeviceNameSyncStatus())
        assertEquals(FlashDeviceNameSyncStatus.ADMIN_LOCKED, DeviceNameSyncState.ADMIN_LOCKED.toFlashDeviceNameSyncStatus())
        assertEquals(FlashDeviceNameSyncStatus.IDLE, (null as DeviceNameSyncState?).toFlashDeviceNameSyncStatus())
    }

    @Test
    fun androidStringsXmlContainsDeviceNameSyncAndValidationCopy() {
        val strings = androidStringValues()
        assertEquals(FlashOrgStrings.DEVICE_NAME_ADMIN_LOCKED, strings["device_name_admin_locked"])
        assertEquals(FlashOrgStrings.DEVICE_NAME_QUEUED, strings["device_name_queued"])
        assertEquals(FlashOrgStrings.DEVICE_NAME_INVALID, strings["device_name_invalid"])
    }

    @Test
    fun updateFriendlyNameCleansNotifiesHubAndPreventsPingPongWhenFromHub() {
        val store = MemoryEnterpriseTrustStore(enrolledCredentials())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        hubScope = scope
        val hub = EnterpriseHub(
            deviceId = "dev-android-1",
            friendlyNameProvider = { DiscoveryEngineHolder.currentFriendlyName() ?: "Phone" },
            crypto = dummyCrypto(),
            trustStore = store,
            scope = scope,
            allowCleartext = { true },
            onAdminLockedName = { hubName -> DiscoveryEngineHolder.updateFriendlyName(hubName, fromHub = true) },
        )
        createdHub = hub
        val adopted = mutableListOf<String>()
        DiscoveryEngineHolder.onLocalNameAdopted = { adopted += it }
        DiscoveryEngineHolder.installEnterpriseHubForTesting(hub, initialLocalName = "Phone")

        // Control-only / zero-width input is rejected without touching local name or Hub queue.
        assertFalse(DiscoveryEngineHolder.updateFriendlyName("\u0000\u200B   "))
        assertEquals("Phone", DiscoveryEngineHolder.currentFriendlyName())
        assertNull(store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.IDLE, hub.deviceNameSyncState.value)

        // Admin-locked update from Hub adopts the cleaned name locally WITHOUT queuing back to Hub.
        assertTrue(DiscoveryEngineHolder.updateFriendlyName("  Corp\u200B Device 7  ", fromHub = true))
        assertEquals("Corp Device 7", DiscoveryEngineHolder.currentFriendlyName())
        assertEquals("Corp Device 7", DiscoveryEngineHolder.localFriendlyName.value)
        assertEquals(listOf("Corp Device 7"), adopted)
        assertNull("fromHub = true must never echo back to EnterpriseHub", store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.IDLE, hub.deviceNameSyncState.value)

        // User-initiated local rename cleans input and queues to EnterpriseHub.
        assertTrue(DiscoveryEngineHolder.updateFriendlyName("  Aurora\u0007  ", fromHub = false))
        assertEquals("Aurora", DiscoveryEngineHolder.currentFriendlyName())
        assertEquals("Aurora", DiscoveryEngineHolder.localFriendlyName.value)
        assertEquals("Aurora", store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.QUEUED, hub.deviceNameSyncState.value)
    }

    @Test
    fun appMainHasZeroAdHocGetTrustedPeersBracketLookupsAndWiresNameIntegration() {
        val mainSrcRoot = repoDir("app/src/main")
        val offenders = mainSrcRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { it.readText().contains("getTrustedPeers()[") }
            .map { it.relativeTo(mainSrcRoot).path }
            .toList()
        assertEquals("Ad-hoc getTrustedPeers()[ lookups must go through PeerNameDirectory", emptyList<String>(), offenders)

        val holder = repoFile("app/src/main/java/com/transfer/flash/debug/DiscoveryEngineHolder.kt").readText()
        assertTrue(holder.contains("friendlyNameProvider = { currentFriendlyName() ?: identity.friendlyName }"))
        assertTrue(holder.contains("onAdminLockedName = { hubName -> updateFriendlyName(hubName, fromHub = true) }"))
        assertTrue(holder.contains("DefaultPeerNameDirectory("))
        assertTrue(holder.contains("refreshPeerNameIfChanged("))
        assertTrue(holder.contains("reconcilePeerNameFromDirectory("))
        assertTrue(holder.contains("onDisplayNameChanged ="))

        val mainActivity = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt").readText()
        assertTrue(mainActivity.contains("cleanName = HubNames::clean"))
        assertTrue(mainActivity.contains("isAdminLocked = deviceNameSyncStatus == FlashDeviceNameSyncStatus.ADMIN_LOCKED"))
        assertTrue(mainActivity.contains("deviceNameSyncStatus = deviceNameSyncStatus"))
    }
}
