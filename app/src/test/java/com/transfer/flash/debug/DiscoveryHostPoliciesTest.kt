package com.transfer.flash.debug

import com.transfer.flash.core.calling.model.FlashCallState
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryHostPoliciesTest {

    @Test
    fun `a call never makes a hidden phone visible`() {
        assertEquals(FlashDiscoveryMode.GHOST, callQuietMode(callActive = true, userMode = FlashDiscoveryMode.GHOST))
        assertEquals(FlashDiscoveryMode.GHOST, callQuietMode(callActive = false, userMode = FlashDiscoveryMode.GHOST))
        assertEquals(FlashDiscoveryMode.ECO, callQuietMode(callActive = true, userMode = FlashDiscoveryMode.STANDARD))
        assertEquals(FlashDiscoveryMode.ECO, callQuietMode(callActive = true, userMode = FlashDiscoveryMode.BOOST))
        assertEquals(FlashDiscoveryMode.BOOST, callQuietMode(callActive = false, userMode = FlashDiscoveryMode.BOOST))
    }

    private fun accepts(
        mime: String,
        trusted: Boolean = false,
        colleague: Boolean = false,
        on: Boolean = true,
    ) = shouldAutoDownload(trusted, colleague, mime, voice = on, image = on, video = on, file = on)

    @Test
    fun `a sender this device never paired with always waits for approval`() {
        for (mime in listOf("audio/ogg", "image/png", "video/mp4", "application/pdf", "")) {
            assertFalse(mime, accepts(mime))
            assertTrue(mime, accepts(mime, trusted = true))
            assertFalse("$mime is off", accepts(mime, trusted = true, on = false))
        }
    }

    @Test
    fun `a verified colleague may send voice messages and nothing else`() {
        assertTrue(accepts("audio/ogg", colleague = true))
        assertFalse(accepts("audio/ogg", colleague = true, on = false))
        assertFalse(accepts("image/png", colleague = true))
        assertFalse(accepts("application/pdf", colleague = true))
    }

    @Test
    fun `each kind follows its own setting`() {
        fun only(mime: String, voice: Boolean = false, image: Boolean = false, video: Boolean = false, file: Boolean = false) =
            shouldAutoDownload(peerTrusted = true, verifiedColleague = false, mime, voice, image, video, file)
        assertTrue(only("audio/mpeg", voice = true))
        assertTrue(only("image/jpeg", image = true))
        assertTrue(only("video/mp4", video = true))
        assertTrue(only("application/zip", file = true))
        assertFalse(only("image/jpeg", voice = true, video = true, file = true))
    }

    @Test
    fun `with call notifications off an incoming call rings only while Flash is open`() {
        assertTrue(callMayAlert(FlashCallState.RINGING, callsOn = true, appOpen = false))
        assertFalse(callMayAlert(FlashCallState.RINGING, callsOn = false, appOpen = false))
        assertTrue(callMayAlert(FlashCallState.RINGING, callsOn = false, appOpen = true))
        // Our own call, or one already answered, keeps its notification whatever the switch says.
        for (state in FlashCallState.entries - FlashCallState.RINGING) {
            assertTrue("$state", callMayAlert(state, callsOn = false, appOpen = false))
        }
    }
}
