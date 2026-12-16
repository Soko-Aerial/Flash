package com.transfer.flash.ui.chat

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import com.transfer.flash.ui.settings.FlashSettingsTextButton
import com.transfer.flash.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun FlashPhotoEditor(host: FlashPhotoHost, visible: FlashWallpaperChoice, onApply: (FlashWallpaperChoice) -> Unit) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val scope = rememberCoroutineScope()
    val original = remember(visible) { FlashPhoto.parse(visible.custom) }
    var photo by remember(visible) { mutableStateOf(original) }
    var error by remember { mutableStateOf<String?>(null) }
    var processing by remember { mutableStateOf(false) }
    val pick = rememberPhotoPicker(host, onResult = {
        processing = false
        error = if (it == null) "Couldn’t open or save this photo. Check its format and free space." else null
        if (it != null) {
            wallpaperRevision++
            photo = it
        }
    }, onCancel = { processing = false })
    FlashSettingsTextButton("Choose a photo", colors.textLink, {
        processing = true
        pick()
    }, enabled = !processing)
    error?.let { FlashText(it, style = typography.metadataDefault, color = colors.textPrimary) }
    if (processing) FlashText("Preparing photo…", color = colors.textSecondary)
    val draft = photo ?: return
    val frame = rememberPhotoFrame(host, draft.choice(), FlashWallpaperChoice())
    val flat = FlashTheme.ultraLowUi
    val description = if (flat) "Only the average colour is shown in Ultra Low." else "Drag to position the photo."
    FlashText(description, style = typography.metadataDefault, color = colors.textSecondary)
    if (frame.choice != draft.choice()) {
        FlashText("This photo is unavailable. Choose it again.", color = colors.textPrimary)
        return
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1.7f).clip(FlashShapes.bubbleGrouped)
            .flashChatWallpaper(frame.choice.preset, frame.choice.custom, frame.image)
            .pointerInput(host, draft.hash, processing, flat) {
                var x = 0f
                var y = 0f
                if (!flat && !processing) detectDragGestures(onDragStart = {
                    x = photo?.x?.toFloat() ?: 50f
                    y = photo?.y?.toFloat() ?: 50f
                }) { change, delta ->
                    change.consume()
                    x = (x - delta.x * 100f / size.width).coerceIn(0f, 100f)
                    y = (y - delta.y * 100f / size.height).coerceIn(0f, 100f)
                    photo = photo?.copy(x = x.roundToInt(), y = y.roundToInt())
                }
            },
    )
    if (!flat) {
        PhotoSlider("Horizontal focus", draft.x, 100, !processing) { photo = draft.copy(x = it) }
        PhotoSlider("Vertical focus", draft.y, 100, !processing) { photo = draft.copy(y = it) }
        val toggle: (Boolean) -> Unit = { enabled ->
            if (!enabled || draft.blurred != null) photo = draft.copy(blur = enabled)
            else {
                processing = true
                scope.launch {
                    val hash = withContext(Dispatchers.Default) { runCatching { blurPhoto(host, draft.hash) }.getOrNull() }
                    if (hash == null) error = "Couldn’t save the blurred photo. Check free space."
                    else photo = draft.copy(blurred = hash, blur = true)
                    processing = false
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = FlashDimensions.minTouchTarget)
                .toggleable(draft.blur, enabled = !processing, role = Role.Switch, onValueChange = toggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlashText("Blur", Modifier.weight(1f), color = colors.textPrimary)
            Switch(checked = draft.blur, onCheckedChange = null, enabled = !processing)
        }
    }
    PhotoSlider("Dark mode dimming", draft.dim, 60, !processing) { photo = draft.copy(dim = it) }
    FlashSettingsTextButton("Apply photo", colors.textLink, { onApply(draft.choice()) }, enabled = !processing)
}

@Composable
private fun PhotoSlider(label: String, number: Int, max: Int, enabled: Boolean, change: (Int) -> Unit) {
    FlashText("$label · $number%", style = FlashTheme.typography.metadataEmphasis, color = FlashTheme.colors.textSecondary)
    Slider(
        value = number.toFloat(), onValueChange = { change(it.roundToInt()) }, enabled = enabled,
        valueRange = 0f..max.toFloat(),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label; stateDescription = "$number%" },
    )
}
