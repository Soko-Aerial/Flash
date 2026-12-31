package com.transfer.flash.core.network.resilience

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select

/**
 * The next element, a closed result when the channel has ended, or null when nothing came within [timeoutMs].
 *
 * Not `withTimeoutOrNull { receive() }`: when an element arrives in the instant the time runs out, that takes it off the
 * channel and then throws it away with the cancelled wait (ERROR-1193). Here either the element or the time-out wins, and an
 * element that did not win stays in the channel. For a mere wake-up signal the difference does not matter.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T> ReceiveChannel<T>.receiveWithin(timeoutMs: Long): ChannelResult<T>? = select {
    onReceiveCatching { it }
    onTimeout(timeoutMs) { null }
}
