package com.transfer.flash.debug

import android.app.Application
import android.app.NotificationManager
import com.transfer.flash.core.transfer.model.FlashTransfer
import com.transfer.flash.core.transfer.model.FlashTransferDirection
import com.transfer.flash.core.transfer.model.FlashTransferId
import com.transfer.flash.core.transfer.model.FlashTransferState
import com.transfer.flash.notifications.FlashNotificationManager
import com.transfer.flash.notifications.FlashNotificationPrefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** ERROR-1172: a file from a muted chat used to alert through the transfer cards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QuietTransferNotificationTest {
    private val app = RuntimeEnvironment.getApplication()
    private val platform = checkNotNull(app.getSystemService(NotificationManager::class.java))
    private val service = Robolectric.buildService(FlashBackgroundService::class.java).get()
    private val mutedPeers = mutableSetOf<String>()

    @Before
    fun startFresh() = FlashNotificationPrefs.forget()

    @After
    fun cleanUp() {
        FlashNotificationPrefs.forget()
        platform.cancelAll()
    }

    private fun transfer(name: String, state: FlashTransferState, direction: FlashTransferDirection) = FlashTransfer(
        id = FlashTransferId(name),
        peerName = name,
        peerDeviceId = name,
        fileName = "$name.mp4",
        direction = direction,
        bytesDone = 500L,
        bytesTotal = 1_000L,
        state = state,
    )

    private fun update(state: FlashTransferState) = runBlocking {
        service.handleTransfersChanged(
            listOf(
                transfer("quiet", state, FlashTransferDirection.Receiving),
                transfer("loud", state, FlashTransferDirection.Receiving),
                transfer("mine", state, FlashTransferDirection.Sending),
            ),
        ) { _, peer -> peer in mutedPeers }
    }

    /** Transfer cards only: the service's own "Flash is running" notice is not an alert. */
    private fun cards(): Set<String> = platform.activeNotifications
        .filter { it.notification.channelId == FlashNotificationManager.CHANNEL_TRANSFERS }
        .flatMap { shown -> listOf("quiet", "loud", "mine").filter { it in "${shown.tag} ${shown.notification.extras}" } }
        .toSet()

    @Test
    fun `a file from a muted chat shows no card at any point`() {
        mutedPeers += "quiet"
        runBlocking { service.handleTransfersChanged(emptyList()) { _, _ -> false } }
        for (state in listOf(FlashTransferState.Transferring, FlashTransferState.Paused, FlashTransferState.Completed)) {
            update(state)
            assertEquals("$state", setOf("loud", "mine"), cards())
        }
    }

    @Test
    fun `muting removes the card and unmuting brings the next one`() {
        runBlocking { service.handleTransfersChanged(emptyList()) { _, _ -> false } }
        update(FlashTransferState.Transferring)
        assertEquals(setOf("quiet", "loud", "mine"), cards())
        mutedPeers += "quiet"
        update(FlashTransferState.Paused)
        assertEquals(setOf("loud", "mine"), cards())
        mutedPeers.clear()
        update(FlashTransferState.Failed)
        assertEquals(setOf("quiet", "loud", "mine"), cards())
    }
}
