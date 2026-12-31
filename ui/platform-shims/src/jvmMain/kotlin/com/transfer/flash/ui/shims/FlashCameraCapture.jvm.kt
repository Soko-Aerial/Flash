package com.transfer.flash.ui.shims

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/**
 * JVM / Desktop has no camera capture: [FlashCameraCaptureLauncher.capturesFromCamera] is false so the chat does not
 * offer a Camera action. [launch] still lets a caller choose an existing photo from disk.
 */
@Composable
public actual fun rememberFlashCameraCaptureLauncher(
    onCaptured: (FlashPickedFile) -> Unit,
    onFailure: (String) -> Unit,
): FlashCameraCaptureLauncher {
    val dialogs = LocalFlashFileDialogs.current
    val owner = LocalFlashHostWindow.current
    val scope = rememberCoroutineScope()
    return remember(onCaptured, dialogs, owner, scope) {
        object : FlashCameraCaptureLauncher {
            // No capture UI on desktop: the chat hides its Camera action, so this window is not reached from there.
            override val capturesFromCamera: Boolean = false

            override fun launch() {
                scope.launch {
                    val type = FlashFileType("Photos", listOf("jpg", "jpeg", "png", "webp", "gif"))
                    dialogs.openFiles("Choose a photo", type, owner = owner).toPicked().firstOrNull()?.let(onCaptured)
                }
            }
        }
    }
}
