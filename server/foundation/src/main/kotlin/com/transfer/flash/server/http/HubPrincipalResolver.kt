package com.transfer.flash.server.http

import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import io.ktor.server.application.ApplicationCall

/**
 * Seam: resolves the authenticated principal of a REST call from its bearer token (ADR-109: `/auth/verify` issues a
 * 15 minute opaque token). Null means "no valid credential".
 *
 * PHASE-2: SEC-03 installs the real bearer store behind this and makes every directory/admin route require it. Until
 * then the directory routes accept an optional resolver and otherwise fall back to the legacy `X-Device-Id` header.
 */
fun interface HubPrincipalResolver {
    suspend fun resolve(call: ApplicationCall): HubPrincipal?
}
