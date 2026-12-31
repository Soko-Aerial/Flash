@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.server.relay

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.server.auth.AuthRejected
import com.transfer.flash.server.auth.ChallengeResponseAuth

/** Outcome of a relay handshake attempt. */
sealed interface AuthResult {
    /** The device proved who it is; [principal] is what the hub stamps on everything it sends. */
    data class Accepted(
        val principal: HubPrincipal,
        /**
         * When the credential that proved the identity stops being valid (the earlier of the device certificate and its delegation,
         * epoch ms), or null when unknown (test authenticators). The relay closes the session then (REV-05).
         */
        val validUntilMs: Long? = null,
    ) : AuthResult

    /**
     * The device is refused. [code] is a [HubErrorCodes] value sent to the client; [logDetail] stays in the server log
     * (never on the wire: SEC-16).
     */
    data class Rejected(val code: String, val logDetail: String) : AuthResult
}

/**
 * Seam: decides whether a relay `FLASH_HUB_HELLO` is acceptable (ADR-109). Production uses
 * [CertChainRelayAuthenticator]; tests may substitute their own to exercise the router without cryptography.
 */
fun interface RelayAuthenticator {
    /**
     * @param challenge the `FLASH_HUB_CHALLENGE` this connection was sent (its nonce is single-use by construction:
     *   one socket, one challenge).
     * @param hello the client's answer.
     * @param nowMs server time used for every validity-window check.
     */
    suspend fun authenticate(challenge: RelayFrame.Challenge, hello: RelayFrame.Hello, nowMs: Long): AuthResult

    /** False when the device's role or department is no longer what [principal] says, or it may no longer sign in. Asked once its session can be found. */
    suspend fun isCurrent(principal: HubPrincipal): Boolean = true
}

/**
 * Production [RelayAuthenticator]: verifies the certificate chain against the pinned root, revocation, the closed role
 * set and the possession signature, exactly as the REST `/auth/verify` does ([ChallengeResponseAuth.verifyIdentity]).
 */
class CertChainRelayAuthenticator(private val auth: ChallengeResponseAuth) : RelayAuthenticator {
    override suspend fun authenticate(
        challenge: RelayFrame.Challenge,
        hello: RelayFrame.Hello,
        nowMs: Long,
    ): AuthResult {
        if (hello.delegationChain.size > MAX_CHAIN_LENGTH) {
            return AuthResult.Rejected(HubErrorCodes.ERR_AUTH, "delegation chain too long (${hello.delegationChain.size})")
        }
        val result = auth.verifyIdentity(
            serverNonce = challenge.serverNonce,
            clientNonce = hello.clientNonce,
            deviceId = hello.deviceId,
            signature = hello.signature,
            deviceCert = hello.deviceCert,
            delegationCert = hello.delegationChain.firstOrNull(),
            currentTimeMs = nowMs,
        )
        return result.fold(
            onSuccess = {
                AuthResult.Accepted(
                    it.toHubPrincipal(),
                    validUntilMs = minOf(hello.deviceCert.validTo, hello.delegationChain.firstOrNull()?.validTo ?: Long.MAX_VALUE),
                )
            },
            onFailure = {
                val code = (it as? AuthRejected)?.code ?: HubErrorCodes.ERR_AUTH
                AuthResult.Rejected(code, it.message ?: "authentication failed")
            },
        )
    }

    override suspend fun isCurrent(principal: HubPrincipal): Boolean = auth.refreshed(principal) == principal

    private companion object {
        /** Root -> delegate -> leaf is the only shape this version issues; a longer chain is never valid. */
        const val MAX_CHAIN_LENGTH = 1
    }
}
