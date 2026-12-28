package com.transfer.flash.notifications

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import com.transfer.flash.core.transfer.model.FlashTransfer
import com.transfer.flash.core.transfer.model.FlashTransferDirection
import com.transfer.flash.core.transfer.model.FlashTransferId
import com.transfer.flash.core.transfer.model.FlashTransferState
import com.transfer.flash.ui.settings.FlashNotificationSetting
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Settings, Notifications (ADR-409): each switch silences its own kind and nothing else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FlashNotificationSwitchesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val platform = checkNotNull(app.getSystemService(NotificationManager::class.java))

    private val offered = FlashTransfer(
        id = FlashTransferId("tx-switch"),
        peerName = "Laptop",
        direction = FlashTransferDirection.Receiving,
        fileName = "movie.mp4",
        bytesTotal = 1_000L,
        bytesDone = 0L,
        state = FlashTransferState.Offered,
    )

    // Each test gets a new app with empty storage, but the switches in memory outlive it.
    @Before
    fun startFresh() = FlashNotificationPrefs.forget()

    @After
    fun cleanUp() {
        FlashNotificationPrefs.forget()
        FlashNotificationManager.removeAllConversations(app)
        FlashNotificationManager.history.clearAll()
        platform.cancelAll()
    }

    private fun shown(): List<Notification> = platform.activeNotifications.map { it.notification }

    private fun turnOff(setting: FlashNotificationSetting) = FlashNotificationPrefs.set(app, setting, false)

    /** Every piece of text a notification carries, the lock-screen version and the message history included. */
    private fun everythingWritten(notification: Notification): String {
        val history = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)?.messages.orEmpty()
        return listOfNotNull(notification, notification.publicVersion).joinToString { "${it.tickerText} ${it.extras}" } +
            history.joinToString { "${it.person?.name}: ${it.text}" }
    }

    @Test
    fun `messages off keeps messages quiet and still reports files and pairing`() {
        turnOff(FlashNotificationSetting.MESSAGES)

        FlashNotificationManager.showMessage(app, "conv-1", "Ada", "Hello")
        assertEquals(0, shown().size)

        FlashNotificationManager.showTransferOffered(app, offered)
        FlashNotificationManager.showPairingRequest(app, "Pixel 8")
        assertEquals(2, shown().size)
    }

    @Test
    fun `transfers off takes down the notice that was already there`() {
        FlashNotificationManager.showTransferOffered(app, offered)
        assertEquals(1, shown().size)

        turnOff(FlashNotificationSetting.TRANSFERS)
        FlashNotificationManager.showTransferProgress(app, offered.copy(state = FlashTransferState.Transferring, bytesDone = 10L))

        assertEquals(0, shown().size)
    }

    @Test
    fun `pairing off keeps pairing requests quiet`() {
        turnOff(FlashNotificationSetting.PAIRING)
        FlashNotificationManager.showPairingRequest(app, "Pixel 8")
        assertEquals(0, shown().size)
    }

    @Test
    fun `hidden message text names the sender and keeps the words out of the notification`() {
        turnOff(FlashNotificationSetting.MESSAGE_TEXT)

        FlashNotificationManager.showMessage(app, "conv-1", "Ada", "the secret plan")

        val written = everythingWritten(shown().single())
        assertTrue(written, written.contains("Ada") && written.contains("New message"))
        assertFalse(written, written.contains("secret"))
    }

    @Test
    fun `a switch is stored for the next start`() {
        turnOff(FlashNotificationSetting.CALLS)
        FlashNotificationPrefs.forget()

        assertFalse(FlashNotificationPrefs.isOn(app, FlashNotificationSetting.CALLS))
        assertEquals(setOf(FlashNotificationSetting.CALLS), FlashNotificationPrefs.off(app).value)
    }
}
