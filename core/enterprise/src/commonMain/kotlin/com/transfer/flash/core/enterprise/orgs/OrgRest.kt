@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.HubRestExecutor
import com.transfer.flash.core.enterprise.boundedBytes
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import io.ktor.client.statement.HttpResponse
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The unauthenticated calls of the organisation list and the join requests (§8.2, §9.2). They go through the same
 * [HubRestExecutor] as every device call, with no bearer and no pinned hub: a cleartext address is still refused unless the
 * debug opt-in allows it, and nothing ever attaches an `Authorization` header (the join routes refuse one with 400).
 *
 * Bodies are read with a limit, so a broken or hostile server cannot make the app buffer without bound.
 */
internal class OrgRest(private val allowCleartext: () -> Boolean, private val ioDispatcher: CoroutineDispatcher) {

    private val executor = HubRestExecutor(bearerSource = null, pinnedHubUrl = { null }, allowCleartext = allowCleartext)

    sealed interface Answer {
        /** The server answered; [body] holds at most `limit + 1` bytes, so "too long" is visible without reading it all. */
        class Reply(val status: Int, val retryAfter: String?, val body: ByteArray) : Answer {
            fun text(): String = body.decodeToString()

            /** The `code` and `message` of a hub error body, or nulls when the body is not one. */
            fun error(): ErrorBody? =
                if (body.size <= HubContract.MAX_REST_BODY_BYTES) HubRestCodec.decodeOrNull<ErrorBody>(text()) else null

            /** `Retry-After` in seconds, within 1 s .. 1 h; null when absent or not a number. */
            fun retryAfterSeconds(): Int? = retryAfter?.trim()?.toIntOrNull()?.coerceIn(1, MAX_RETRY_AFTER_SECONDS)
        }

        /** No answer: no network, DNS, TLS, a reset or a timeout. */
        data object Offline : Answer

        /** Cleartext without the debug opt-in, or not a URL at all. */
        data object Insecure : Answer
    }

    suspend fun exchange(url: String, limit: Int, send: suspend (baseUrl: String) -> HttpResponse): Answer =
        withContext(ioDispatcher) {
            when (val outcome = executor.call(url, { base, _ -> send(base) }) { it.boundedBytes(limit) }) {
                is HubRestExecutor.Outcome.Reply -> Answer.Reply(outcome.status.value, outcome.retryAfter, outcome.value)
                is HubRestExecutor.Outcome.Unreachable -> Answer.Offline
                // Neither can happen without a bearer source and a pinned hub; both mean "this address is not usable".
                HubRestExecutor.Outcome.Insecure, HubRestExecutor.Outcome.NotThisHub, HubRestExecutor.Outcome.NoBearer -> Answer.Insecure
            }
        }

    companion object {
        const val MAX_RETRY_AFTER_SECONDS: Int = 3600
    }
}
