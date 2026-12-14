package com.transfer.flash.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * "Chat appearance" (ADR-355): the approved mock's wallpaper sheet and its appearance page,
 * combined into the one surface the conversation menu opens.
 *
 * Mirrors `design/chat-web/src/flash/Wallpaper.tsx`:
 * - a live preview with a day chip and two bubbles,
 * - the presets (flat, patterned, and the two Task 7d gradient washes) plus **Yours**, a flat
 *   colour of the user's own,
 * - the six named colours,
 * - an `Applied · <name>` line with **Undo** back to the value the sheet opened with, and Done.
 *
 * The one deliberate difference: the mock's separate "Chat appearance" page also carried a
 * Light/Dark control. Flash's theme is one app setting already owned by Settings, and this sheet
 * has no host callback for it, so it states "Follows the system" instead of pretending to switch it.
 */
@Composable
public fun FlashChatAppearanceSheet(
    wallpaper: FlashChatWallpaper,
    onSelect: (FlashChatWallpaper) -> Unit,
    onDismiss: () -> Unit,
    custom: String = FlashChatWallpaper.DefaultCustomColour,
    onCustom: (String) -> Unit = {},
    /**
     * Task 7b: the conversation this sheet was opened from, or null for a preview / a host with no
     * per-conversation storage. Only used to key what the sheet opened with, so Undo reverts the
     * accent as well.
     */
    conversationId: String? = null,
    /** Task 7b: the accent currently stored for [conversationId]; null means "Default". */
    accent: Color? = null,
    /**
     * Task 7b: called with the chosen chip, or null for Default. Null (the default) HIDES the
     * conversation-colour section entirely, so previews and hosts that do not persist accents are
     * unchanged.
     */
    onAccent: ((Color?) -> Unit)? = null,
    localWallpaper: FlashWallpaperChoice? = null,
    look: FlashLookControls? = null,
    peerName: String = "",
    photoHost: FlashPhotoHost? = null,
    onLocalWallpaper: ((FlashWallpaperChoice?) -> Unit)? = null,
    onGlobalWallpaper: ((FlashWallpaperChoice) -> Unit)? = null,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    // What the sheet found when it opened, so Undo is a real revert rather than a second guess.
    val global = FlashWallpaperChoice(wallpaper, custom)
    val openedGlobal = remember(conversationId) { global }
    val openedLocal = remember(conversationId) { localWallpaper }
    val thisChat = remember(conversationId) { androidx.compose.runtime.mutableStateOf(false) }
    val visible = if (thisChat.value) FlashChatWallpaperCodec.resolve(localWallpaper, global) else global
    fun setGlobal(value: FlashWallpaperChoice) {
        if (onGlobalWallpaper != null) onGlobalWallpaper(value) else {
            onCustom(value.custom)
            onSelect(value.preset)
        }
    }
    fun choose(value: FlashWallpaperChoice) {
        if (thisChat.value) onLocalWallpaper?.invoke(value) else setGlobal(value)
    }
    val openedAccent = remember(conversationId) { accent }

    FlashSheetHost(
        onDismiss = onDismiss,
        containerColor = colors.backgroundSurface,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = FlashSpacing.space12)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(colors.borderSubtle),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FlashSpacing.space20)
                .padding(bottom = FlashSpacing.space20),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlashText(
                    text = "Chat appearance",
                    style = typography.headingMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    FlashIcon(
                        icon = FlashIcons.Close,
                        contentDescription = "Close",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(FlashDimensions.iconMd),
                    )
                }
            }

            if (onLocalWallpaper != null) {
                Row(Modifier.selectableGroup()) {
                    listOf("All chats", "This chat").forEachIndexed { index, label ->
                        val selected = thisChat.value == (index == 1)
                        FlashText(
                            text = if (selected) "✓ $label" else label,
                            style = typography.metadataEmphasis,
                            color = if (selected) colors.textLink else colors.textSecondary,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = FlashDimensions.minTouchTarget)
                                .selectable(selected, role = Role.RadioButton) { thisChat.value = index == 1 }
                                .padding(FlashSpacing.space12),
                        )
                    }
                }
                if (thisChat.value && localWallpaper != null) {
                    FlashText(
                        text = "Use all chats wallpaper",
                        style = typography.metadataEmphasis,
                        color = colors.textLink,
                        modifier = Modifier.defaultMinSize(minHeight = FlashDimensions.minTouchTarget)
                            .clickable(role = Role.Button) { onLocalWallpaper(null) }.padding(FlashSpacing.space12),
                    )
                }
            }
            val wallpaper = visible.preset
            val custom = visible.custom
            val isPhoto = remember(visible) { FlashPhoto.parse(visible.custom) != null }
            val customColour = if (isPhoto) FlashChatWallpaper.DefaultCustomColour else custom
            if (photoHost != null) androidx.compose.runtime.key(conversationId, thisChat.value, visible, photoHost) {
                FlashPhotoEditor(photoHost, visible, ::choose)
            }
            if (!isPhoto) {
            // Live preview: the field with its day chip and two bubbles. Text is never placed
            // directly on the pattern — every bubble keeps its own opaque surface.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .clip(RoundedCornerShape(FlashShapes.radius16))
                    .flashChatWallpaper(wallpaper, custom)
                    .border(
                        FlashDimensions.borderHairline,
                        colors.borderSubtle,
                        RoundedCornerShape(FlashShapes.radius16),
                    )
                    .padding(FlashSpacing.space12),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.backgroundSurface)
                                .border(FlashDimensions.borderHairline, colors.borderSubtle, CircleShape)
                                .padding(horizontal = FlashSpacing.space8, vertical = 2.dp),
                        ) {
                            FlashText(
                                text = "Today",
                                style = typography.metadataEmphasis,
                                color = colors.textTertiary,
                            )
                        }
                    }
                    PreviewBubble(text = "Checksum matches here too.", incoming = true)
                    PreviewBubble(
                        text = "Archive both before Friday.",
                        incoming = false,
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            }

            }
            FlashText(
                text = "Presets",
                style = typography.metadataEmphasis,
                color = colors.textTertiary,
                modifier = Modifier.padding(top = FlashSpacing.space20, bottom = FlashSpacing.space8),
            )

            val presetRows = FlashChatWallpaperPresets.chunked(3)
            presetRows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (index == 0) 0.dp else FlashSpacing.space8),
                    horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                ) {
                    row.forEach { preset ->
                        PresetTile(
                            label = preset.label,
                            wallpaper = preset.wallpaper,
                            custom = customColour,
                            selected = preset.wallpaper == wallpaper,
                            onSelect = { choose(FlashWallpaperChoice(preset.wallpaper, customColour)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // The sixth slot: "Yours", the mock's custom colour tile.
                    if (index == presetRows.lastIndex) {
                        PresetTile(
                            label = "Yours",
                            wallpaper = FlashChatWallpaper.Custom,
                            custom = customColour,
                            selected = !isPhoto && wallpaper == FlashChatWallpaper.Custom,
                            onSelect = { choose(FlashWallpaperChoice(FlashChatWallpaper.Custom, customColour)) },
                            modifier = Modifier.weight(1f),
                        )
                        // Task 7d added two presets, so the last row (and the Yours tile with it) can
                        // be short. Fill the remaining slots so a short row keeps the same tile width
                        // as a full one instead of stretching.
                        repeat((3 - row.size - 1).coerceAtLeast(0)) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            FlashText(
                text = "A colour of your own",
                style = typography.metadataEmphasis,
                color = colors.textTertiary,
                modifier = Modifier.padding(top = FlashSpacing.space20, bottom = FlashSpacing.space8),
            )

            val colourRows = FlashChatWallpaperColours.chunked(3)
            colourRows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (index == 0) 0.dp else FlashSpacing.space4),
                    horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                ) {
                    row.forEach { colour ->
                        val colourValue = parseFlashWallpaperColour(colour.hex)
                        val isSelected = wallpaper == FlashChatWallpaper.Custom &&
                            custom.equals(colour.hex, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(FlashShapes.radius12))
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        choose(FlashWallpaperChoice(FlashChatWallpaper.Custom, colour.hex))
                                    },
                                )
                                .padding(horizontal = FlashSpacing.space4, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(colourValue ?: colors.backgroundSurface)
                                    .border(
                                        width = if (isSelected) 2.dp else FlashDimensions.borderHairline,
                                        color = if (isSelected) colors.accentPrimary else colors.borderSubtle,
                                        shape = CircleShape,
                                    ),
                            )
                            FlashText(
                                text = colour.name,
                                style = typography.metadataDefault,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }

            FlashText(
                text = "Bubbles keep their own colour and their own border, so every wallpaper stays readable. A dark wallpaper does not dim the text.",
                style = typography.metadataDefault,
                color = colors.textTertiary,
                modifier = Modifier.padding(top = FlashSpacing.space16),
            )

            // Task 7b: per-conversation accent. Absent entirely without a host callback, so a
            // preview (and any host that does not persist accents) renders exactly as before.
            val accentPicker = onAccent
            if (accentPicker != null) {
                FlashText(
                    text = "Conversation colour",
                    style = typography.metadataEmphasis,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(top = FlashSpacing.space20, bottom = FlashSpacing.space8),
                )
                val selectedAccent = accent?.copy(alpha = 1f)
                val accentOptions = remember {
                    listOf<Pair<String, Color?>>("Default" to null) +
                        FlashConversationAccentMath.pickerColours.mapIndexed { index, colour ->
                            ConversationAccentNames.getOrElse(index) { "Colour ${index + 1}" } to colour
                        }
                }
                accentOptions.chunked(3).forEachIndexed { index, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (index == 0) 0.dp else FlashSpacing.space4),
                        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
                    ) {
                        row.forEach { (label, colour) ->
                            val tint = colour?.copy(alpha = 1f)
                            AccentChip(
                                label = label,
                                // Default shows the colour it means: the theme's own sender name.
                                swatch = tint ?: colors.chatTextUsername,
                                selected = if (colour == null) selectedAccent == null else tint == selectedAccent,
                                onClick = { accentPicker?.invoke(colour) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }
                FlashText(
                    text = "Tints this chat's title, group sender names and quoted-reply bar. Colours are checked for contrast against the default chat background, in light and dark.",
                    style = typography.metadataDefault,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(top = FlashSpacing.space8),
                )
            }

            // Suggest the effective conversation, even if the user is editing the global scope.
            val effective = FlashChatWallpaperCodec.resolve(localWallpaper, global)
            if (look != null && look.repository.canSuggestLook(look.peer) && FlashLookInbox.shareable(effective)) {
                com.transfer.flash.ui.settings.FlashSettingsTextButton(
                    "Suggest to $peerName", colors.textLink, {
                        FlashLookInbox.send(look, effective, accent)
                        onDismiss()
                    },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = FlashSpacing.space20),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlashText(
                    text = if (isPhoto) "Applied · Photo" else "Applied · ${chatWallpaperLabel(wallpaper)}",
                    style = typography.metadataDefault,
                    color = colors.textTertiary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlashText(
                    text = "Undo",
                    style = typography.metadataEmphasis,
                    color = colors.textLink,
                    modifier = Modifier
                        .clip(RoundedCornerShape(FlashShapes.radius8))
                        .clickable {
                            setGlobal(openedGlobal)
                            onLocalWallpaper?.invoke(openedLocal)
                            // Task 7b: Undo reverts the whole sheet, accent included.
                            accentPicker?.invoke(openedAccent)
                        }
                        .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space4),
                )
                Spacer(modifier = Modifier.width(FlashSpacing.space8))
                Box(
                    modifier = Modifier
                        .width(96.dp)
                        .height(44.dp)
                        .clip(RoundedCornerShape(FlashShapes.radius12))
                        .background(colors.accentFill)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    FlashText(
                        text = "Done",
                        style = typography.bodyEmphasis,
                        color = colors.onAccentFill,
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetTile(
    label: String,
    wallpaper: FlashChatWallpaper,
    custom: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(FlashShapes.radius12))
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onSelect,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .clip(RoundedCornerShape(FlashShapes.radius12))
                .flashChatWallpaper(wallpaper, custom)
                .border(
                    width = if (selected) 2.dp else FlashDimensions.borderHairline,
                    color = if (selected) colors.accentPrimary else colors.borderSubtle,
                    shape = RoundedCornerShape(FlashShapes.radius12),
                ),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = FlashSpacing.space4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlashText(
                text = label,
                style = typography.metadataEmphasis,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            if (selected) {
                FlashIcon(
                    icon = FlashIcons.Check,
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/**
 * Task 7b: one conversation-colour chip — a 22 dp swatch plus its name, with the same swatch recipe
 * the wallpaper colours use and a 48 dp minimum touch target.
 */
@Composable
private fun AccentChip(
    label: String,
    swatch: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(FlashShapes.radius12))
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = FlashSpacing.space4, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(swatch)
                .border(
                    width = if (selected) 2.dp else FlashDimensions.borderHairline,
                    color = if (selected) colors.accentPrimary else colors.borderSubtle,
                    shape = CircleShape,
                ),
        )
        FlashText(
            text = label,
            style = typography.metadataDefault,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Task 7b: the names beside [FlashConversationAccentMath.pickerColours], in list order. Kept beside
 * the sheet because they are presentation; a new picker colour without a name falls back to
 * "Colour N" rather than reusing a stale label.
 */
private val ConversationAccentNames: List<String> = listOf("Teal", "Cyan", "Violet", "Amber", "Green")

@Composable
private fun PreviewBubble(
    text: String,
    incoming: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(FlashShapes.radius12))
            .background(if (incoming) colors.chatBgIncoming else colors.chatBgOutgoing)
            .then(
                if (incoming) {
                    Modifier.border(
                        FlashDimensions.borderHairline,
                        colors.chatBorderIncoming,
                        RoundedCornerShape(FlashShapes.radius12),
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = FlashSpacing.space12, vertical = 6.dp),
    ) {
        FlashText(
            text = text,
            style = FlashTheme.typography.captionDefault,
            color = if (incoming) colors.chatTextIncoming else colors.chatTextOutgoing,
        )
    }
}
