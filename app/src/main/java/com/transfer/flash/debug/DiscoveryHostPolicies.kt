package com.transfer.flash.debug

import com.transfer.flash.core.calling.model.FlashCallState
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode

/**
 * The discovery mode during and after a call: quiet (ECO) while one is on, the person's own choice otherwise.
 *
 * GHOST is kept (ERROR-1165): ECO advertises, so a hidden phone would show itself to everyone nearby for as long as the
 * call lasts.
 */
internal fun callQuietMode(callActive: Boolean, userMode: FlashDiscoveryMode): FlashDiscoveryMode =
    if (callActive && userMode != FlashDiscoveryMode.GHOST) FlashDiscoveryMode.ECO else userMode

/**
 * Whether an incoming file is accepted without asking (ERROR-1166).
 *
 * The four settings only narrow what a **paired** sender may do; they never let a stranger's file in. A verified colleague
 * (organisation trust, no pairing) may send voice messages the same way, and nothing else.
 */
internal fun shouldAutoDownload(
    peerTrusted: Boolean,
    verifiedColleague: Boolean,
    mime: String,
    voice: Boolean,
    image: Boolean,
    video: Boolean,
    file: Boolean,
): Boolean = when {
    mime.startsWith("audio/") -> voice && (peerTrusted || verifiedColleague)
    !peerTrusted -> false
    mime.startsWith("image/") -> image
    mime.startsWith("video/") -> video
    else -> file
}

/**
 * Whether a call in [state] may ring and post its notification. With "Incoming calls" off, a call nobody answered yet stays
 * silent unless Flash is on screen. A call this phone placed or answered always keeps its notification: Android needs it to
 * let the call use the microphone.
 */
internal fun callMayAlert(state: FlashCallState, callsOn: Boolean, appOpen: Boolean): Boolean =
    state != FlashCallState.RINGING || callsOn || appOpen
