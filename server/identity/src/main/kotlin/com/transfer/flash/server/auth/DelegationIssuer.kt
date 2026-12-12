package com.transfer.flash.server.auth

import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.HubScopes
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.security.SecureFiles
import java.nio.file.Path
import java.security.PrivateKey

/**
 * Issues a hub's delegation certificate with an organisation root key. It is shared by `keytool issue-delegation` (offline
 * root) and the master (M3, MASTER-MULTITENANT-PLAN §7.5), whose roots are sealed in its database. Both get exactly the same
 * rules and the same certificate shape. Serial bookkeeping stays with the caller: KeyTool keeps a serial file beside the root
 * key, and the master keeps `master_org_secrets.delegation_serial`.
 */
object DelegationIssuer {
    const val MAX_DEVICES: Int = 100_000
    const val MAX_VALID_DAYS: Long = 366L

    /** A delegation starts this long before "now", so a hub whose clock runs slightly behind accepts it at once. */
    const val BACKDATE_MS: Long = 60_000L

    val ALLOWED_SCOPES: Set<String> =
        setOf(HubScopes.ENROL_MEMBER, HubScopes.ENROL_DEPT_ADMIN, HubScopes.ENROL_ADMIN, HubScopes.REVOKE_MEMBER)

    /** Why a request cannot be issued; each caller words it for its own surface. */
    sealed interface Problem {
        data object NoScopes : Problem
        data class UnknownScopes(val scopes: Set<String>) : Problem
        data object MaxDevicesOutOfRange : Problem
        data object ValidDaysOutOfRange : Problem
        data object ValidityNotInFuture : Problem
        data object SerialNotPositive : Problem
    }

    fun check(scopes: Set<String>, maxDevices: Int, validDays: Long): Problem? = when {
        scopes.isEmpty() -> Problem.NoScopes
        (scopes - ALLOWED_SCOPES).isNotEmpty() -> Problem.UnknownScopes(scopes - ALLOWED_SCOPES)
        maxDevices !in 1..MAX_DEVICES -> Problem.MaxDevicesOutOfRange
        validDays !in 1..MAX_VALID_DAYS -> Problem.ValidDaysOutOfRange
        else -> null
    }

    /** Signs a delegation valid from `nowMs - BACKDATE_MS` for [validDays] days. Throws [IllegalArgumentException] on a [Problem]. */
    fun issue(
        rootPrivateKey: PrivateKey,
        rootPublicSpki: String,
        delegatePublicSpki: String,
        scopes: Set<String>,
        maxDevices: Int,
        validDays: Long,
        serial: Long,
        nowMs: Long,
    ): DelegationCert {
        check(scopes, maxDevices, validDays)?.let { throw IllegalArgumentException("Delegation not issued: $it") }
        return issueUntil(
            rootPrivateKey, rootPublicSpki, delegatePublicSpki, scopes, maxDevices,
            validToMs = nowMs + validDays * DelegationManager.DAY_MS, serial = serial, nowMs = nowMs,
        )
    }

    /**
     * Signs a delegation that ends at [validToMs]. The master uses it to change `max_devices` without moving the end of the
     * validity (§7.5). Throws [IllegalArgumentException] on a [Problem].
     */
    fun issueUntil(
        rootPrivateKey: PrivateKey,
        rootPublicSpki: String,
        delegatePublicSpki: String,
        scopes: Set<String>,
        maxDevices: Int,
        validToMs: Long,
        serial: Long,
        nowMs: Long,
    ): DelegationCert {
        check(scopes, maxDevices, validDays = 1)?.let { throw IllegalArgumentException("Delegation not issued: $it") }
        if (serial < 1) throw IllegalArgumentException("Delegation not issued: ${Problem.SerialNotPositive}")
        if (validToMs <= nowMs) throw IllegalArgumentException("Delegation not issued: ${Problem.ValidityNotInFuture}")
        if (validToMs - nowMs > MAX_VALID_DAYS * DelegationManager.DAY_MS) {
            throw IllegalArgumentException("Delegation not issued: ${Problem.ValidDaysOutOfRange}")
        }
        return DelegationCert.issue(
            rootPrivateKey = rootPrivateKey,
            rootPublicKey = rootPublicSpki,
            delegatePublicKey = delegatePublicSpki,
            scopes = scopes,
            validFrom = nowMs - BACKDATE_MS,
            validTo = validToMs,
            maxDevices = maxDevices,
            serial = serial,
        )
    }

    /** The file form a hub reads from `delegation.cert`. */
    fun encode(cert: DelegationCert): ByteArray = HubRestCodec.encode(cert).encodeToByteArray()

    /** Writes [cert] to [file] atomically (owner-only temp file, flushed to disk, moved over the old one). */
    fun write(file: Path, cert: DelegationCert) = SecureFiles.writeOwnerOnly(file, encode(cert))
}
