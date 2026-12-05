package com.transfer.flash.ui.calling

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import com.shepeliev.webrtckmp.VideoStreamTrack

/**
 * Live video-track surface seam — Phase 25 S3b.
 *
 * The screen was androidMain precisely because of this: it bound `SurfaceViewRenderer` (an AAR
 * type) through `AndroidView`. The BINDING LOGIC is platform-free and stays in
 * `FlashCallScreen`; what crosses this seam is only "draw [track] into this box".
 *
 * Both actuals must honour the renderer-lifetime invariant the Android version documents at
 * length (`webrtc-renderer-lifetime` memory): the surface is initialised ONCE per composable
 * instance and released only on disposal, while track changes swap sinks and must NEVER release.
 * Releasing on a track change tore down the EGL render thread and left every later frame
 * dropped — the "two black tiles while audio works" bug.
 */
@Composable
internal expect fun FlashCallVideoSurface(
    track: VideoStreamTrack?,
    fit: CallVideoFit,
    modifier: Modifier = Modifier,
    zOrderMediaOverlay: Boolean = false,
    /** Flip the picture left to right (ADR-067: the user's own preview, like a mirror). Never applied to what is sent. */
    mirror: Boolean = false,
    /**
     * UI-050h: magnification of the picture inside its box, 1 = the whole picture. The box stays the limit; the picture is
     * shrunk or grown around its centre and any excess is cropped by the box.
     */
    zoom: Float = 1f,
    /** UI-050h: which part of the magnified picture is in the middle, as a fraction of its travel (-1..1 per axis). */
    pan: Offset = Offset.Zero,
)

/** How the frame fills its box. Names are neutral; each actual maps to its own scaling enum. */
internal enum class CallVideoFit {
    /**
     * Fill the box, cropping the excess, when the picture and the box have the same orientation;
     * show the whole picture (bars on the sides or top and bottom) when they don't — the
     * full-screen remote surface and group tiles. Owner request 2026-09-29: a portrait phone
     * picture on a landscape desktop, or a landscape desktop picture on a portrait phone, is
     * shown complete rather than zoomed into its middle.
     */
    Balanced,

    /** Letterbox inside the box — the corner PiP, where cropping would hide the face. */
    Fit,
}

/**
 * Which track the **main** call tile shows (OPT-O11-06).
 *
 * The tile is the remote picture, or this device's own when the pictures are swapped. When the remote picture is not
 * shown — data saver on, or the other camera off — the tile is covered by `FlashRemoteVideoPlaceholder`, and the answer
 * is `null`: the renderer stays composed (its native surface must not be rebuilt) but nothing is bound to the track, so
 * no frame is converted, rasterised or uploaded for a picture nobody can see. The auditor measured 15–30 % of a desktop
 * core spent that way; on the phone it is a full RGBA upload per frame.
 */
internal fun mainVideoTrack(
    remoteShown: Boolean,
    swapped: Boolean,
    localTrack: VideoStreamTrack?,
    remoteTrack: VideoStreamTrack?,
    localCameraOff: Boolean = false,
): VideoStreamTrack? = when {
    !remoteShown -> null
    swapped -> localTrack.takeUnless { localCameraOff }
    else -> remoteTrack
}

/**
 * The track the small preview tile is bound to (audit 2026-12-04 §3 item 6). The preview shows the
 * other picture when the two are swapped; otherwise it shows this camera, and **nothing** while the
 * camera is off — the desktop sink would otherwise keep converting the disabled track's black
 * frames 30 times a second into a tile the user reads as "off".
 */
internal fun pipVideoTrack(
    swapped: Boolean,
    localCameraOff: Boolean,
    localTrack: VideoStreamTrack?,
    remoteTrack: VideoStreamTrack?,
): VideoStreamTrack? = when {
    swapped -> remoteTrack
    localCameraOff -> null
    else -> localTrack
}

/**
 * The size the picture is drawn at inside a [boxWidth] x [boxHeight] box, for a frame of [frameWidth] x [frameHeight] (already turned
 * upright). The box is the limit; the result never exceeds it and is centred by the caller.
 *
 * Why this exists (ERROR-748): on Android the renderer view fills whatever box it is given and the renderer then CROPS the frame to
 * that box's aspect ratio, so `SCALE_ASPECT_FIT` alone never letterboxed anything: a desktop screen (16:9) shown on a portrait phone
 * lost most of its width. The view is therefore sized to the picture, and the box around it supplies the bars.
 *
 * [CallVideoFit.Fit] always shows the whole picture. [CallVideoFit.Balanced] fills the box (cropping the excess) when the picture and
 * the box have the same orientation, and shows the whole picture when they differ. An unknown frame size (no frame yet) fills the box.
 */
internal fun callVideoSize(fit: CallVideoFit, frameWidth: Int, frameHeight: Int, boxWidth: Int, boxHeight: Int): Pair<Int, Int> {
    if (frameWidth <= 0 || frameHeight <= 0 || boxWidth <= 0 || boxHeight <= 0) return boxWidth to boxHeight
    val sameOrientation = (frameWidth >= frameHeight) == (boxWidth >= boxHeight)
    if (fit == CallVideoFit.Balanced && sameOrientation) return boxWidth to boxHeight
    // Integer arithmetic: a floating-point scale could land a pixel over the box.
    val limitedByWidth = boxWidth.toLong() * frameHeight <= boxHeight.toLong() * frameWidth
    return if (limitedByWidth) {
        boxWidth to (boxWidth.toLong() * frameHeight / frameWidth).toInt().coerceAtLeast(1)
    } else {
        (boxHeight.toLong() * frameWidth / frameHeight).toInt().coerceAtLeast(1) to boxHeight
    }
}
