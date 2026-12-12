package com.transfer.flash.server.announcements

import com.transfer.flash.core.hubprotocol.relay.RelayFrame

/**
 * Pushes an announcement change to the connected devices (M2b-0). The runtime adapts the relay router to it, so the
 * announcements module does not depend on the relay.
 */
fun interface AnnouncementBroadcaster {
    /** Sends [event] to every connected device that can see it; returns how many sessions it was offered to. */
    fun broadcastAnnouncement(event: RelayFrame.AnnouncementEvent): Int
}
