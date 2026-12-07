@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.hub

import com.transfer.flash.core.security.crypto.FlashFingerprint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Truth-table unit tests for [HubSealingRotationPolicy.mayAutoAccept] (A3.1, D3).
 *
 * Covers every combination of:
 * - pairing state: `PAIRED_MATCH`, `PAIRED_MISMATCH`, `NO_PAIRING`
 * - org statement verification: `true`, `false`
 * - old binding verification: `true`, `false`
 * - new binding verification: `true`, `false`
 */
class HubSealingRotationPolicyTest {

    private enum class PairingState { PAIRED_MATCH, PAIRED_MISMATCH, NO_PAIRING }

    private val identityKey = ByteArray(91) { (it + 7).toByte() }
    private val otherIdentityKey = ByteArray(91) { (it + 99).toByte() }

    private val identityFp: String = FlashFingerprint.fingerprint(identityKey)
        .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        .uppercase()

    private val otherFp: String = FlashFingerprint.fingerprint(otherIdentityKey)
        .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        .uppercase()

    @Test
    fun fullTruthTableOnlyAcceptsD3Rows() {
        for (pairing in PairingState.entries) {
            val pairedFp = when (pairing) {
                PairingState.PAIRED_MATCH -> identityFp
                PairingState.PAIRED_MISMATCH -> otherFp
                PairingState.NO_PAIRING -> null
            }
            for (orgVerified in listOf(false, true)) {
                for (oldVerified in listOf(false, true)) {
                    for (newVerified in listOf(false, true)) {
                        val expected = when (pairing) {
                            PairingState.PAIRED_MATCH -> oldVerified && newVerified
                            PairingState.PAIRED_MISMATCH -> false
                            PairingState.NO_PAIRING -> orgVerified && oldVerified && newVerified
                        }
                        val actual = HubSealingRotationPolicy.mayAutoAccept(
                            identityKeyBytes = identityKey,
                            pairedFingerprint = pairedFp,
                            orgStatementVerified = orgVerified,
                            oldBindingVerified = oldVerified,
                            newBindingVerified = newVerified,
                        )
                        assertEquals(
                            expected,
                            actual,
                            "pairing=$pairing org=$orgVerified old=$oldVerified new=$newVerified",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun nullOrEmptyIdentityKeyNeverAutoAccepts() {
        assertFalse(
            HubSealingRotationPolicy.mayAutoAccept(
                identityKeyBytes = null,
                pairedFingerprint = identityFp,
                orgStatementVerified = true,
                oldBindingVerified = true,
                newBindingVerified = true,
            ),
        )
        assertFalse(
            HubSealingRotationPolicy.mayAutoAccept(
                identityKeyBytes = ByteArray(0),
                pairedFingerprint = identityFp,
                orgStatementVerified = true,
                oldBindingVerified = true,
                newBindingVerified = true,
            ),
        )
    }

    @Test
    fun pairedFingerprintNormalisesColonsAndCaseAndBlankMeansUnpaired() {
        val colonLower = identityFp.lowercase().chunked(2).joinToString(":")
        assertTrue(
            HubSealingRotationPolicy.mayAutoAccept(
                identityKeyBytes = identityKey,
                pairedFingerprint = colonLower,
                orgStatementVerified = false,
                oldBindingVerified = true,
                newBindingVerified = true,
            ),
        )
        assertFalse(
            HubSealingRotationPolicy.mayAutoAccept(
                identityKeyBytes = identityKey,
                pairedFingerprint = "   ",
                orgStatementVerified = false,
                oldBindingVerified = true,
                newBindingVerified = true,
            ),
        )
        assertTrue(
            HubSealingRotationPolicy.mayAutoAccept(
                identityKeyBytes = identityKey,
                pairedFingerprint = "",
                orgStatementVerified = true,
                oldBindingVerified = true,
                newBindingVerified = true,
            ),
        )
    }
}
