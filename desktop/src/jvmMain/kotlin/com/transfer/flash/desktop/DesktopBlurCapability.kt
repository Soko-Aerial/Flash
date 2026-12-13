package com.transfer.flash.desktop

import com.transfer.flash.ui.theme.FlashBlurCapability
import org.jetbrains.skiko.GraphicsApi

/**
 * Whether the desktop can blur the chat bars cheaply (docs/plans/CHROME-BACKDROP-BLUR.md section 14).
 *
 * Skiko reports the active renderer through `ComposeWindow.renderApi`. Only a GPU renderer is
 * trusted: on `SOFTWARE_FAST` / `SOFTWARE_COMPAT` the spike measured +10..14 ms per frame (EXP-148),
 * and `UNKNOWN` (the renderer is not initialised yet, or Skiko could not tell) is treated as not
 * capable, so a failed probe gives the tint rather than a slow blur.
 */
internal fun desktopBlurCapability(api: GraphicsApi?): FlashBlurCapability = FlashBlurCapability(
    when (api) {
        GraphicsApi.OPENGL, GraphicsApi.DIRECT3D, GraphicsApi.VULKAN, GraphicsApi.METAL -> true
        else -> false
    },
)
