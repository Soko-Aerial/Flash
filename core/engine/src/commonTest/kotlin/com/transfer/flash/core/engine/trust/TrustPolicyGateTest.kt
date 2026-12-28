@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.engine.trust

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.engine.FlashTrustPolicy
import com.transfer.flash.core.engine.trust.TrustPolicyGate.Outcome
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.core.security.trust.VouchVerdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Host trust policy (FlashTrustPolicy): trust follows the proven key and the host's answer, never past the user. */
class TrustPolicyGateTest {

    private val keyA = byteArrayOf(1, 2, 3, 4)
    private val keyB = byteArrayOf(9, 9, 9, 9)
    private val fpA = TrustPolicyGate.fingerprintHex(keyA)

    private class Store : FlashTrustStore {
        val trusted = mutableMapOf<String, String>()
        val pins = mutableMapOf<String, String>()
        val revoked = mutableSetOf<String>()
        val verified = mutableSetOf<String>()

        override fun isTrusted(deviceId: FlashDeviceId) = deviceId.value in trusted
        override fun trustPeer(deviceId: FlashDeviceId, friendlyName: String): FlashResult<Unit> {
            trusted[deviceId.value] = friendlyName
            revoked -= deviceId.value
            return FlashResult.Success(Unit)
        }
        override fun revokeTrust(deviceId: FlashDeviceId): FlashResult<Unit> {
            trusted -= deviceId.value
            pins -= deviceId.value
            verified -= deviceId.value
            revoked += deviceId.value
            return FlashResult.Success(Unit)
        }
        override fun isRevoked(deviceId: FlashDeviceId) = deviceId.value in revoked
        override fun clearRevocation(deviceId: FlashDeviceId) { revoked -= deviceId.value }
        override fun getTrustedPeers() = trusted.mapKeys { FlashDeviceId(it.key) }
        override fun savePin(deviceId: FlashDeviceId, fingerprintHex: String): FlashResult<Unit> {
            if (deviceId.value !in revoked) pins[deviceId.value] = fingerprintHex.uppercase()
            return FlashResult.Success(Unit)
        }
        override fun getPin(deviceId: FlashDeviceId) = pins[deviceId.value]
        override fun markVerified(deviceId: FlashDeviceId): FlashResult<Unit> {
            verified += deviceId.value
            return FlashResult.Success(Unit)
        }
        override fun vouchingGroups(deviceId: FlashDeviceId): Set<String> = emptySet()
        override fun applyVouch(deviceId: FlashDeviceId, fingerprintHex: String, groupId: String) = VouchVerdict.INVALID
        override fun revokeVouch(deviceId: FlashDeviceId, groupId: String) = Unit
    }

    private val store = Store()
    private val ledger = InMemoryPolicyTrustLedger()
    private val removed = mutableListOf<String>()
    private var team = mapOf("alpha" to fpA)

    private fun gate(policy: FlashTrustPolicy = FlashTrustPolicy { id, fp -> team[id] == fp }) = TrustPolicyGate(
        policy = policy,
        trustStore = store,
        ledger = ledger,
        grant = { id, name -> store.trustPeer(FlashDeviceId(id), name); store.markVerified(FlashDeviceId(id)); true },
        onRemoved = { removed += it },
    )

    @Test
    fun approvedKeyIsPinnedThenTrusted() {
        assertEquals(Outcome.TRUSTED, gate().onSessionUp("alpha", "Alpha", keyA))
        assertTrue(store.isTrusted(FlashDeviceId("alpha")))
        assertEquals(fpA, store.pins["alpha"])
        assertTrue("alpha" in store.verified)
        assertTrue(ledger.contains("alpha"))
    }

    @Test
    fun theFingerprintIsTheStoredPinForm() {
        assertEquals(64, fpA.length)
        assertEquals(fpA.uppercase(), fpA)
    }

    @Test
    fun aSpoofedIdWithAnotherKeyIsDeclined() {
        assertEquals(Outcome.DECLINED, gate().onSessionUp("alpha", "Alpha", keyB))
        assertFalse(store.isTrusted(FlashDeviceId("alpha")))
        assertNull(store.pins["alpha"])
    }

    @Test
    fun aDifferentPinBlocksAutoTrust() {
        store.pins["alpha"] = TrustPolicyGate.fingerprintHex(keyB)
        assertEquals(Outcome.SKIPPED_KEY_CHANGED, gate().onSessionUp("alpha", "Alpha", keyA))
        assertFalse(store.isTrusted(FlashDeviceId("alpha")))
    }

    @Test
    fun theUsersRevokeWins() {
        store.revoked += "alpha"
        assertEquals(Outcome.SKIPPED_REVOKED, gate().onSessionUp("alpha", "Alpha", keyA))
        assertFalse(store.isTrusted(FlashDeviceId("alpha")))
    }

    @Test
    fun aManualPairingIsNeverTakenBack() {
        store.trustPeer(FlashDeviceId("alpha"), "Alpha")
        team = emptyMap()
        assertEquals(Outcome.SKIPPED_MANUAL, gate().onSessionUp("alpha", "Alpha", keyA))
        assertTrue(gate().reevaluate().isEmpty())
        assertTrue(store.isTrusted(FlashDeviceId("alpha")))
    }

    @Test
    fun leavingTheTeamRemovesPolicyTrustWithoutATombstone() {
        val gate = gate()
        gate.onSessionUp("alpha", "Alpha", keyA)
        team = emptyMap()

        assertEquals(setOf("alpha"), gate.reevaluate())
        assertFalse(store.isTrusted(FlashDeviceId("alpha")))
        assertFalse(store.isRevoked(FlashDeviceId("alpha")))
        assertNull(store.pins["alpha"])
        assertEquals(listOf("alpha"), removed)

        // Back on the team: trusted again on the next session.
        team = mapOf("alpha" to fpA)
        assertEquals(Outcome.TRUSTED, gate.onSessionUp("alpha", "Alpha", keyA))
    }

    @Test
    fun aSessionAfterLeavingTheTeamRemovesTrust() {
        val gate = gate()
        gate.onSessionUp("alpha", "Alpha", keyA)
        team = emptyMap()
        assertEquals(Outcome.REMOVED, gate.onSessionUp("alpha", "Alpha", keyA))
        assertFalse(store.isTrusted(FlashDeviceId("alpha")))
    }

    @Test
    fun aRevokeByHandDropsThePolicyRecord() {
        val gate = gate()
        gate.onSessionUp("alpha", "Alpha", keyA)
        store.revokeTrust(FlashDeviceId("alpha"))
        assertTrue(gate.reevaluate().isEmpty())
        assertFalse(ledger.contains("alpha"))
        assertEquals(Outcome.SKIPPED_REVOKED, gate.onSessionUp("alpha", "Alpha", keyA))
    }

    @Test
    fun aThrowingPolicyCountsAsNo() {
        val outcome = gate(FlashTrustPolicy { _, _ -> error("roster not loaded") }).onSessionUp("alpha", "Alpha", keyA)
        assertEquals(Outcome.DECLINED, outcome)
        assertFalse(store.isTrusted(FlashDeviceId("alpha")))
    }

    @Test
    fun noKeyNoTrust() {
        assertEquals(Outcome.SKIPPED_NO_KEY, gate().onSessionUp("alpha", "Alpha", null))
        assertFalse(store.isTrusted(FlashDeviceId("alpha")))
    }
}
