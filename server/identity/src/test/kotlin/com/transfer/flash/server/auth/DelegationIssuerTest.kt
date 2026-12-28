package com.transfer.flash.server.auth

import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.HubScopes
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.security.crypto.FlashCrypto
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The delegation issuer shared by KeyTool and the master (M3, MASTER-MULTITENANT-PLAN §7.5). */
class DelegationIssuerTest {
    private val root = FlashCrypto.generateEcKeyPair()
    private val hub = FlashCrypto.generateEcKeyPair()
    private val scopes = setOf(HubScopes.ENROL_MEMBER, HubScopes.ENROL_DEPT_ADMIN, HubScopes.REVOKE_MEMBER)
    private val now = 1_765_000_000_000L
    private val day = DelegationManager.DAY_MS

    private fun issue(maxDevices: Int = 1000, validDays: Long = 90, serial: Long = 1) = DelegationIssuer.issue(
        root.private, root.toBase64Spki(), hub.toBase64Spki(), scopes, maxDevices, validDays, serial, now,
    )

    @Test
    fun aDelegationIsSignedByTheRootAndCoversExactlyWhatWasAsked() {
        val cert = issue(maxDevices = 250, validDays = 90, serial = 7)
        assertEquals(root.toBase64Spki(), cert.rootPublicKey)
        assertEquals(hub.toBase64Spki(), cert.delegatePublicKey)
        assertEquals(scopes, cert.scopes)
        assertEquals(now - DelegationIssuer.BACKDATE_MS, cert.validFrom)
        assertEquals(now + 90 * day, cert.validTo)
        assertEquals(250, cert.maxDevices)
        assertEquals(7, cert.serial)
        assertTrue(FlashCrypto.verifySignature(root.toBase64Spki(), cert.canonicalBytes(), cert.signature))
        assertFalse(FlashCrypto.verifySignature(hub.toBase64Spki(), cert.canonicalBytes(), cert.signature), "only the root verifies it")
    }

    @Test
    fun theBoundsAreTheKeyToolBoundsAndEachProblemIsNamed() {
        assertNull(DelegationIssuer.check(scopes, 1, 1))
        assertNull(DelegationIssuer.check(scopes, DelegationIssuer.MAX_DEVICES, DelegationIssuer.MAX_VALID_DAYS))
        assertEquals(DelegationIssuer.Problem.NoScopes, DelegationIssuer.check(emptySet(), 1, 1))
        assertEquals(DelegationIssuer.Problem.UnknownScopes(setOf("enrol:everyone")), DelegationIssuer.check(scopes + "enrol:everyone", 1, 1))
        assertEquals(DelegationIssuer.Problem.MaxDevicesOutOfRange, DelegationIssuer.check(scopes, 0, 1))
        assertEquals(DelegationIssuer.Problem.MaxDevicesOutOfRange, DelegationIssuer.check(scopes, DelegationIssuer.MAX_DEVICES + 1, 1))
        assertEquals(DelegationIssuer.Problem.ValidDaysOutOfRange, DelegationIssuer.check(scopes, 1, 0))
        assertEquals(DelegationIssuer.Problem.ValidDaysOutOfRange, DelegationIssuer.check(scopes, 1, DelegationIssuer.MAX_VALID_DAYS + 1))
        assertFailsWith<IllegalArgumentException> { issue(maxDevices = 0) }
        assertFailsWith<IllegalArgumentException> { issue(serial = 0) }
    }

    @Test
    fun aReissueWithAnotherDeviceLimitKeepsTheEndOfTheValidity() {
        val first = issue(maxDevices = 1000, validDays = 90, serial = 1)
        val later = now + 10 * day
        val second = DelegationIssuer.issueUntil(
            root.private, root.toBase64Spki(), hub.toBase64Spki(), scopes, 400, first.validTo, serial = 2, nowMs = later,
        )
        assertEquals(first.validTo, second.validTo)
        assertEquals(400, second.maxDevices)
        assertEquals(2, second.serial)
        assertEquals(later - DelegationIssuer.BACKDATE_MS, second.validFrom)
        assertFailsWith<IllegalArgumentException>("an end in the past") {
            DelegationIssuer.issueUntil(root.private, root.toBase64Spki(), hub.toBase64Spki(), scopes, 1, now, 2, now)
        }
        val longest = now + DelegationIssuer.MAX_VALID_DAYS * day
        assertEquals(
            longest,
            DelegationIssuer.issueUntil(root.private, root.toBase64Spki(), hub.toBase64Spki(), scopes, 1, longest, 2, now).validTo,
            "the longest allowed delegation is allowed",
        )
        assertFailsWith<IllegalArgumentException>("one millisecond longer") {
            DelegationIssuer.issueUntil(root.private, root.toBase64Spki(), hub.toBase64Spki(), scopes, 1, longest + 1, 2, now)
        }
        assertFailsWith<IllegalArgumentException>("longer than a key tool delegation could be") {
            DelegationIssuer.issueUntil(root.private, root.toBase64Spki(), hub.toBase64Spki(), scopes, 1, now + 367 * day, 2, now)
        }
    }

    @Test
    fun theWrittenFileIsWhatAHubReadsAndAFailedWriteKeepsTheOldFile() {
        val dir = Files.createTempDirectory("delegation-issuer")
        try {
            val file = dir.resolve("delegation.cert")
            val first = issue(serial = 1)
            DelegationIssuer.write(file, first)
            assertEquals(first, HubRestCodec.decode<DelegationCert>(Files.readString(file)))

            // A directory where the file should be: the move fails and nothing else changes.
            val blocked = dir.resolve("blocked.cert")
            Files.createDirectories(blocked.resolve("child"))
            assertFailsWith<java.io.IOException> { DelegationIssuer.write(blocked, issue(serial = 2)) }
            assertEquals(first, HubRestCodec.decode<DelegationCert>(Files.readString(file)))
            assertEquals(setOf("delegation.cert", "blocked.cert"), Files.list(dir).use { s -> s.map { it.fileName.toString() }.toList().toSet() })
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
