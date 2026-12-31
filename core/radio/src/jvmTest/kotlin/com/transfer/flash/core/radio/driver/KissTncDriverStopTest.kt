package com.transfer.flash.core.radio.driver

import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.radio.sim.inMemoryLinkPair
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals

/** Stopping on one thread while another hands a frame over (ERROR-1194). */
class KissTncDriverStopTest {
    /** The clock is read between the look at the state and the queue, so stopping there is the worst moment there is. */
    @Test
    fun aFrameHandedOverWhileTheDriverStopsIsRefusedInsteadOfWaitingForEver() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sender = Thread.currentThread()
        var stopNow = false
        lateinit var driver: KissTncDriver
        val clock = object : FlashTimeSource {
            override fun nowMs(): Long {
                if (stopNow && Thread.currentThread() === sender) {
                    stopNow = false
                    runBlocking(Dispatchers.Default) { driver.stop() }
                }
                return System.nanoTime() / 1_000_000
            }
        }
        val link = inMemoryLinkPair("t").first
        driver = KissTncDriver(scope, { link }, pacing = TxPacingPolicy.NONE, clock = clock)
        try {
            driver.start()
            withTimeout(10_000) { driver.state.first { it is TncLinkState.Connected } }
            stopNow = true
            assertEquals<TxResult?>(TxResult.LinkDown, withTimeoutOrNull(5_000) { driver.sendAx25(ByteArray(20)) })
        } finally {
            scope.cancel()
        }
    }
}
