package com.transfer.flash.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.chat.FlashConfirmHost
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashHaptics
import kotlinx.coroutines.delay

/** What the page around a row knows: where a search result pointed, and how much of the bottom the shell bar covers. */
internal class FlashSettingsPageScope(val navigation: FlashSettingsNavigation, val bottomInset: Dp)

internal val LocalFlashSettingsPage = staticCompositionLocalOf<FlashSettingsPageScope?> { null }

/**
 * Records what a page really drew. Null outside tests, where it proves that every setting is on its page and that every
 * page can be reached.
 */
internal class FlashSettingsRenderLog {
    val settings: MutableSet<FlashSettingId> = mutableSetOf()
    val links: MutableSet<FlashSettingsPage> = mutableSetOf()

    /** What using each setting does, exactly as a tap would. Absent for a setting that is read-only or switched off. */
    val actions: MutableMap<FlashSettingId, () -> Unit> = mutableMapOf()
}

internal val LocalFlashSettingsRenderLog = staticCompositionLocalOf<FlashSettingsRenderLog?> { null }

/** Tells the test log that [id] is on screen, and what using it does. Called directly where a page is an editor, not rows. */
@Composable
internal fun SettingRendered(id: FlashSettingId, action: (() -> Unit)? = null) {
    val log = LocalFlashSettingsRenderLog.current ?: return
    SideEffect {
        log.settings += id
        if (action != null) log.actions[id] = action
    }
}

private val GroupShape = RoundedCornerShape(FlashShapes.radius20)
internal val SettingsRowMinHeight = 52.dp
private val ValueMaxWidth = 160.dp
private val ChevronSize = 16.dp
private const val HIGHLIGHT_MS = 1_600L
private const val HIGHLIGHT_ALPHA = 0.16f

/** One card of related rows, with an optional name above and an explanation below. */
@Composable
internal fun SettingsGroup(
    modifier: Modifier = Modifier,
    label: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    Column(modifier.fillMaxWidth()) {
        if (label != null) {
            FlashText(
                text = label,
                style = type.captionEmphasis,
                color = colors.textSecondary,
                modifier = Modifier
                    .padding(start = FlashSpacing.space16, end = FlashSpacing.space16, bottom = FlashSpacing.space8)
                    .semantics { heading() },
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth().clip(GroupShape).background(colors.backgroundSurface),
            // Each row draws the line above itself in this gap; the first one falls outside the clip.
            verticalArrangement = Arrangement.spacedBy(FlashDimensions.borderHairline),
            content = content,
        )
        if (footer != null) {
            FlashText(
                text = footer,
                style = type.captionDefault,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = FlashSpacing.space16, end = FlashSpacing.space16, top = FlashSpacing.space8),
            )
        }
    }
}

/** A part of a group that is not a plain row (an editor, a preview), with the same line above and side padding. */
@Composable
internal fun SettingsGroupBlock(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val line = FlashTheme.colors.borderSubtle
    Column(
        modifier = modifier.fillMaxWidth().settingsDivider(line).padding(FlashSpacing.space16),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
        content = content,
    )
}

private fun Modifier.settingsDivider(color: Color): Modifier = drawBehind {
    val line = FlashDimensions.borderHairline.toPx()
    drawRect(color, topLeft = Offset(0f, -line), size = Size(size.width, line))
}

/** The press, focus and hover wash of a row. Rows in a card do not shrink: the card would show through at the edges. */
@Composable
internal fun Modifier.settingsInk(source: InteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val motion = FlashTheme.motion
    val target = if (pressed || focused) 1f else if (hovered) 0.6f else 0f
    val wash by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(if (target > 0f) motion.pressMillis else motion.releaseMillis),
        label = "settingsInk",
    )
    val ink = FlashTheme.colors.textPrimary
    return drawBehind { if (wash > 0f) drawRect(ink.copy(alpha = 0.06f * wash)) }
}

/** Scrolls to and tints the row a search result pointed at, and reports the row to a test that listens. */
@Composable
private fun Modifier.settingAnchor(id: FlashSettingId?, action: (() -> Unit)?): Modifier {
    if (id == null) return this
    SettingRendered(id, action)
    val page = LocalFlashSettingsPage.current ?: return this
    val highlighted = page.navigation.highlighted == id
    val requester = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    if (highlighted) {
        LaunchedEffect(id) {
            withFrameNanos { }
            with(density) {
                // Asks for room above for the group's name and below for the shell bar.
                requester.bringIntoView(
                    Rect(
                        left = 0f,
                        top = -FlashSpacing.space44.toPx(),
                        right = size.width.toFloat(),
                        bottom = size.height + (page.bottomInset + FlashSpacing.space16).toPx(),
                    ),
                )
            }
            delay(HIGHLIGHT_MS)
            page.navigation.clearHighlight(id)
        }
    }
    val accent = FlashTheme.colors.accentPrimary
    val tint by animateFloatAsState(
        targetValue = if (highlighted) HIGHLIGHT_ALPHA else 0f,
        animationSpec = tween(FlashTheme.motion.slowMillis),
        label = "settingsHighlight",
    )
    return bringIntoViewRequester(requester)
        .onSizeChanged { size = it }
        .drawBehind { if (tint > 0f) drawRect(accent.copy(alpha = tint)) }
}

@Composable
private fun SettingsRowFrame(
    id: FlashSettingId?,
    interaction: Modifier,
    description: String,
    state: String? = null,
    action: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .settingsDivider(FlashTheme.colors.borderSubtle)
            .settingAnchor(id, action)
            .then(interaction)
            .heightIn(min = SettingsRowMinHeight)
            .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space8)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (state != null) stateDescription = state
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space14),
        content = content,
    )
}

@Composable
private fun RowScope.SettingsRowText(title: String, subtitle: String?, titleColor: Color, subtitleColor: Color) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FlashSpacing.space2)) {
        FlashText(text = title, style = FlashTheme.typography.bodyDefault, color = titleColor)
        if (subtitle != null) {
            FlashText(text = subtitle, style = FlashTheme.typography.captionDefault, color = subtitleColor)
        }
    }
}

/**
 * A row that opens something or states a fact: [onClick] null makes it read-only, without the arrow.
 *
 * [opens] names the page behind the row, so a test can walk from page to page.
 */
@Composable
internal fun SettingsRow(
    id: FlashSettingId?,
    title: String,
    onClick: (() -> Unit)?,
    subtitle: String? = null,
    value: String? = null,
    icon: FlashIconSpec? = null,
    badge: String? = null,
    danger: Boolean = false,
    valueIsProblem: Boolean = false,
    enabled: Boolean = true,
    chevron: Boolean = onClick != null && !danger,
    description: String? = null,
    opens: FlashSettingsPage? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = FlashTheme.colors
    val source = remember { MutableInteractionSource() }
    val log = LocalFlashSettingsRenderLog.current
    if (log != null && opens != null) SideEffect { log.links += opens }
    val interaction = if (onClick != null) {
        Modifier
            .settingsInk(source)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    SettingsRowFrame(
        id = id,
        interaction = interaction,
        description = description ?: listOfNotNull(title, badge, subtitle, value).joinToString(", "),
        action = onClick.takeIf { enabled },
    ) {
        if (icon != null) {
            FlashIcon(icon = icon, tint = colors.textLink, size = FlashDimensions.iconMd, contentDescription = null)
        }
        SettingsRowText(
            title = title,
            subtitle = subtitle,
            titleColor = when {
                !enabled -> colors.textTertiary
                danger -> colors.textError
                else -> colors.textPrimary
            },
            subtitleColor = if (enabled) colors.textSecondary else colors.textTertiary,
        )
        if (badge != null) SettingsBadge(badge)
        if (value != null) {
            FlashText(
                text = value,
                style = FlashTheme.typography.captionDefault,
                color = if (valueIsProblem) colors.textError else colors.textSecondary,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = ValueMaxWidth),
            )
        }
        if (trailing != null) trailing()
        if (chevron) SettingsChevron()
    }
}

@Composable
internal fun SettingsChevron() {
    FlashIcon(
        icon = FlashIcons.ChevronDown,
        tint = FlashTheme.colors.textTertiary,
        size = ChevronSize,
        contentDescription = null,
        modifier = Modifier.rotate(-90f),
    )
}

@Composable
private fun SettingsBadge(text: String) {
    val colors = FlashTheme.colors
    FlashText(
        text = text,
        style = FlashTheme.typography.metadataEmphasis,
        color = colors.textLink,
        maxLines = 1,
        modifier = Modifier
            .clip(FlashShapes.chip)
            .background(colors.accentPrimary.copy(alpha = 0.12f))
            .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space2),
    )
}

/**
 * A setting that is on or off. The whole row is the control.
 *
 * [optimistic] (OPT-O24-05) is false for a switch whose change is not the write itself, such as one that first asks for
 * confirmation. The thumb then waits for the stored value, so a cancelled question never leaves it in the wrong place.
 */
@Composable
internal fun SettingsSwitchRow(
    id: FlashSettingId,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String = id.title,
    subtitle: String? = null,
    badge: String? = null,
    enabled: Boolean = true,
    optimistic: Boolean = true,
) {
    val colors = FlashTheme.colors
    val haptics = rememberFlashHaptics()
    val source = remember { MutableInteractionSource() }
    // Re-syncs whenever the stored value arrives.
    var pending by remember(checked) { mutableStateOf(checked) }
    val shown = if (optimistic) pending else checked
    val change: (Boolean) -> Unit = { next ->
        if (optimistic) pending = next
        haptics(FlashHaptic.Tick)
        onCheckedChange(next)
    }
    SettingsRowFrame(
        id = id,
        interaction = Modifier.settingsInk(source).toggleable(
            value = shown,
            enabled = enabled,
            interactionSource = source,
            indication = null,
            role = Role.Switch,
            onValueChange = change,
        ),
        // The full name, because a short label such as "Images" means nothing without the group's heading.
        description = listOfNotNull(id.title, badge, subtitle).joinToString(", "),
        state = if (shown) "On" else "Off",
        action = { change(!shown) }.takeIf { enabled },
    ) {
        SettingsRowText(
            title = title,
            subtitle = subtitle,
            titleColor = if (enabled) colors.textPrimary else colors.textTertiary,
            subtitleColor = if (enabled) colors.textSecondary else colors.textTertiary,
        )
        if (badge != null) SettingsBadge(badge)
        FlashSwitch(checked = shown, enabled = enabled)
    }
}

private val SwitchWidth = 48.dp
private val SwitchHeight = 28.dp
private val SwitchThumb = 22.dp
private val SwitchPad = 3.dp

/** Flash-drawn switch: pill track + spring thumb, no Material Switch. */
@Composable
private fun FlashSwitch(checked: Boolean, enabled: Boolean) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val thumbOffset = animateDpAsState(
        targetValue = if (checked) SwitchWidth - SwitchThumb - SwitchPad else SwitchPad,
        animationSpec = motion.springSnappySpec(),
        label = "flashSwitchThumb",
    )
    val baseTrack = if (checked) colors.accentFill else colors.borderStrong
    val baseThumb = if (checked) colors.onAccentFill else colors.backgroundSurface
    val track by animateColorAsState(
        targetValue = if (enabled) baseTrack else baseTrack.copy(alpha = 0.45f),
        animationSpec = motion.tweenFastSpec(),
        label = "flashSwitchTrack",
    )
    val thumb by animateColorAsState(
        targetValue = if (enabled) baseThumb else baseThumb.copy(alpha = 0.75f),
        animationSpec = motion.tweenFastSpec(),
        label = "flashSwitchThumbTint",
    )
    Box(Modifier.size(SwitchWidth, SwitchHeight).clip(FlashShapes.navBar).background(track)) {
        Box(
            Modifier
                .offset { IntOffset(thumbOffset.value.roundToPx(), SwitchPad.roundToPx()) }
                .size(SwitchThumb)
                .clip(CircleShape)
                .background(thumb),
        )
    }
}

/** One answer in a list where only one can be picked. Wrap the answers in `Modifier.selectableGroup()`. */
@Composable
internal fun SettingsRadioRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val colors = FlashTheme.colors
    val haptics = rememberFlashHaptics()
    val source = remember { MutableInteractionSource() }
    SettingsRowFrame(
        id = null,
        interaction = Modifier.settingsInk(source).selectable(
            selected = selected,
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = {
                haptics(FlashHaptic.Tick)
                onSelect()
            },
        ),
        description = listOfNotNull(title, subtitle).joinToString(", "),
    ) {
        SettingsRowText(
            title = title,
            subtitle = subtitle,
            titleColor = if (enabled) colors.textPrimary else colors.textTertiary,
            subtitleColor = if (enabled) colors.textSecondary else colors.textTertiary,
        )
        val ring = if (selected) colors.accentPrimary else colors.borderStrong
        Box(
            Modifier
                .size(22.dp)
                .border(if (selected) 7.dp else 2.dp, if (enabled) ring else ring.copy(alpha = 0.45f), CircleShape),
        )
    }
}

/**
 * A setting with a few named answers: the row shows the current one and opens a small list. Picking an answer applies it and
 * closes the list. [explain] is the sentence under the list's title.
 */
@Composable
internal fun <T> SettingsChoiceRow(
    id: FlashSettingId,
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    onSelected: (T) -> Unit,
    subtitle: String? = null,
    explain: String? = null,
    hintFor: (T) -> String? = { null },
    enabled: Boolean = true,
) {
    var open by rememberSaveable(id) { mutableStateOf(false) }
    SettingsRow(
        id = id,
        title = id.title,
        subtitle = subtitle,
        value = labelFor(selected),
        enabled = enabled,
        onClick = { open = true },
    )
    if (open) {
        val colors = FlashTheme.colors
        FlashConfirmHost(
            onDismiss = { open = false },
            containerColor = colors.backgroundSurface,
            title = { FlashText(text = id.title, style = FlashTheme.typography.headingMedium, color = colors.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space12)) {
                    if (explain != null) {
                        FlashText(text = explain, style = FlashTheme.typography.captionDefault, color = colors.textSecondary)
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().clip(FlashShapes.button).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(FlashDimensions.borderHairline),
                    ) {
                        options.forEach { option ->
                            SettingsRadioRow(
                                title = labelFor(option),
                                subtitle = hintFor(option),
                                selected = option == selected,
                                onSelect = {
                                    open = false
                                    if (option != selected) onSelected(option)
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                FlashSettingsTextButton(label = "Close", color = colors.textLink, onClick = { open = false })
            },
        )
    }
}
