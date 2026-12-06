package com.transfer.flash.ui.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/*
 * The building blocks of every screen behind the Hub v4 home (`docs/ui/hub-v4-badge.md` "Other screens", mock
 * `design/hub-v4-screens/index.html`): a small-capital section label, then one 16dp surface card made of hairline rows.
 * Each row is its own LazyColumn item, so a card is drawn by giving each row the corners of its position.
 */

/** Side margin of the lists, the reader and the department page (the home uses its own, wider at desktop widths). */
internal val HUB_LIST_MARGIN: Dp = 16.dp

/** Where a row sits in its card: it decides which corners are rounded and whether a hairline follows it. */
internal enum class HubRowPos { SINGLE, FIRST, MIDDLE, LAST }

internal fun hubRowPos(index: Int, count: Int): HubRowPos = when {
    count <= 1 -> HubRowPos.SINGLE
    index == 0 -> HubRowPos.FIRST
    index == count - 1 -> HubRowPos.LAST
    else -> HubRowPos.MIDDLE
}

internal fun hubRowPos(first: Boolean, last: Boolean): HubRowPos = when {
    first && last -> HubRowPos.SINGLE
    first -> HubRowPos.FIRST
    last -> HubRowPos.LAST
    else -> HubRowPos.MIDDLE
}

private val CARD_RADIUS = 16.dp
private val SHAPE_SINGLE = RoundedCornerShape(CARD_RADIUS)
private val SHAPE_FIRST = RoundedCornerShape(topStart = CARD_RADIUS, topEnd = CARD_RADIUS)
private val SHAPE_LAST = RoundedCornerShape(bottomStart = CARD_RADIUS, bottomEnd = CARD_RADIUS)
private val SHAPE_MIDDLE = RoundedCornerShape(0.dp)

internal fun HubRowPos.shape(): Shape = when (this) {
    HubRowPos.SINGLE -> SHAPE_SINGLE
    HubRowPos.FIRST -> SHAPE_FIRST
    HubRowPos.LAST -> SHAPE_LAST
    HubRowPos.MIDDLE -> SHAPE_MIDDLE
}

/** Draws this row as its part of a card: margin, corners, the card colour and the hairline under every row but the last. */
@Composable
internal fun Modifier.hubCardRow(pos: HubRowPos, margin: Dp = HUB_LIST_MARGIN, color: Color = FlashTheme.colors.backgroundSurface): Modifier {
    val rule = FlashTheme.colors.borderSubtle
    val ruled = pos == HubRowPos.FIRST || pos == HubRowPos.MIDDLE
    return this
        .padding(horizontal = margin)
        .fillMaxWidth()
        .clip(pos.shape())
        .background(color)
        .then(
            if (ruled) {
                Modifier.drawBehind {
                    val y = size.height - 0.5.dp.toPx()
                    drawLine(rule, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                }
            } else {
                Modifier
            },
        )
}

/** The design's 13/18 second line of a row. */
@Composable
internal fun hubLineStyle(): TextStyle = FlashTheme.typography.captionDefault.copy(fontSize = 13.sp, lineHeight = 18.sp)

/** A row title: 16/22 SemiBold. */
@Composable
internal fun hubTitleStyle(): TextStyle = FlashTheme.typography.bodyEmphasis

/** "PINNED", "YOURS", a letter: 12/16 SemiBold capitals, 20dp above and 8dp above its card. */
@Composable
internal fun FlashHubEyebrow(
    text: String,
    modifier: Modifier = Modifier,
    margin: Dp = HUB_LIST_MARGIN,
    color: Color = FlashTheme.colors.textTertiary,
    top: Dp = 20.dp,
) {
    FlashText(
        text.uppercase(),
        modifier = modifier.fillMaxWidth().padding(horizontal = margin + 4.dp).padding(top = top, bottom = 8.dp).semantics { heading() },
        style = FlashTheme.typography.eyebrow,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Small print under a list (the plain-text notice of News, the group limitation). */
@Composable
internal fun FlashHubFootnote(text: String, modifier: Modifier = Modifier, margin: Dp = HUB_LIST_MARGIN) {
    FlashText(
        text,
        modifier = modifier.fillMaxWidth().padding(horizontal = margin + 4.dp).padding(top = 16.dp, bottom = 8.dp),
        style = FlashTheme.typography.metadataDefault,
        color = FlashTheme.colors.textTertiary,
    )
}

/** A 40dp rounded tile with an icon on the accent wash (the doors' tile). [tint]/[wash] change it for a tone. */
@Composable
internal fun FlashHubIconTile(
    icon: FlashIconSpec,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    tint: Color = FlashTheme.colors.textLink,
    wash: Color = hubWash(),
) {
    Box(modifier.size(size).clip(HubShapes.control).background(wash).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        FlashIcon(icon, contentDescription = null, tint = tint, size = 20.dp)
    }
}

/** A department's or group's tile: initials on the avatar colour of [seed], corners 12dp (16dp at 56dp). */
@Composable
internal fun FlashHubInitialsTile(name: String, seed: String, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val (bg, fg) = com.transfer.flash.ui.avatar.flashAvatarColorsFor(seed)
    val shape = RoundedCornerShape(if (size >= 56.dp) 16.dp else 12.dp)
    Box(modifier.size(size).clip(shape).background(bg).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        val fs = (size.value * 0.36f).sp
        FlashText(
            FlashHubMath.initials(name).take(2).uppercase(),
            style = FlashTheme.typography.bodyEmphasis.copy(fontSize = fs, lineHeight = fs),
            color = fg,
            maxLines = 1,
        )
    }
}

/** The end chevron of a row that opens something; mirrored in right-to-left layouts. Decoration. */
@Composable
internal fun FlashHubChevron() {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    FlashIcon(
        FlashIcons.ChevronDown,
        contentDescription = null,
        tint = FlashTheme.colors.textTertiary,
        size = 18.dp,
        modifier = Modifier.rotate(if (rtl) 90f else -90f).clearAndSetSemantics { },
    )
}

/** "Head", "Admin", "Paired": 12/16 SemiBold on the accent wash, corners 6dp. [quiet] is the neutral version. */
@Composable
internal fun FlashHubBadgeLabel(text: String, modifier: Modifier = Modifier, quiet: Boolean = false, icon: FlashIconSpec? = null) {
    val colors = FlashTheme.colors
    val fg = if (quiet) colors.textSecondary else colors.textLink
    Row(
        modifier.clip(HubShapes.chip).background(if (quiet) colors.backgroundSurfaceSubtle else hubWash()).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) FlashIcon(icon, contentDescription = null, tint = fg, size = 12.dp)
        FlashText(text, style = FlashTheme.typography.metadataEmphasis, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Kind of the small row button: filled (Join, Request), quiet wash (Open, Message) or waiting (disabled). */
internal enum class HubSmallButtonKind { PRIMARY, QUIET }

/** The 32dp button at the end of a row, inside a 44dp touch target. Grows with large text. */
@Composable
internal fun FlashHubSmallButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: HubSmallButtonKind = HubSmallButtonKind.QUIET,
    enabled: Boolean = true,
) {
    val colors = FlashTheme.colors
    val (bg, fg) = when {
        !enabled -> colors.backgroundSurfaceSubtle to colors.textTertiary
        kind == HubSmallButtonKind.PRIMARY -> colors.accentFill to colors.onAccentFill
        else -> hubWash() to colors.textLink
    }
    Box(
        modifier.heightIn(min = FlashDimensions.minTouchTarget).hubClickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            FlashText(
                label,
                style = FlashTheme.typography.captionEmphasis.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
                color = fg,
                maxLines = 1,
            )
        }
    }
}

/** The 48dp full-width button of sheets and pages: filled for the main action, accent wash for the others. */
@Composable
internal fun FlashHubWideButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: FlashIconSpec? = null,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val colors = FlashTheme.colors
    val (bg, fg) = when {
        !enabled -> colors.backgroundSurfaceSubtle to colors.textTertiary
        primary -> colors.accentFill to colors.onAccentFill
        else -> hubWash() to colors.textLink
    }
    Row(
        modifier.heightIn(min = 48.dp).clip(HubShapes.control).background(bg).hubClickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) FlashIcon(icon, contentDescription = null, tint = fg, size = 20.dp)
        FlashText(label, style = FlashTheme.typography.bodyEmphasis, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A row that opens something: a leading tile or face, a title, an optional second line and (by default) a chevron. The whole
 * row is one button whose label is [spoken] (or the title and line).
 */
@Composable
internal fun FlashHubNavRow(
    title: String,
    pos: HubRowPos,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    line: String? = null,
    spoken: String? = null,
    margin: Dp = HUB_LIST_MARGIN,
    cardColor: Color = FlashTheme.colors.backgroundSurface,
    titleColor: Color = FlashTheme.colors.textPrimary,
    titleStyle: TextStyle = hubTitleStyle(),
    lineColor: Color = FlashTheme.colors.textSecondary,
    chevron: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier
            .hubCardRow(pos, margin, cardColor)
            .heightIn(min = 56.dp)
            .hubInkClickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken ?: listOfNotNull(title, line).joinToString(", ") }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            FlashText(title, style = titleStyle, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (line != null) FlashText(line, style = hubLineStyle(), color = lineColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke(this)
        if (chevron) FlashHubChevron()
    }
}

/** One action of the reader's action card: an icon tile and a label. [danger] draws it in the error colour (Delete). */
@Composable
internal fun FlashHubActionRow(
    icon: FlashIconSpec,
    label: String,
    pos: HubRowPos,
    onClick: () -> Unit,
    margin: Dp = HUB_LIST_MARGIN,
    danger: Boolean = false,
) {
    val colors = FlashTheme.colors
    val tint = if (danger) colors.textError else colors.textLink
    Row(
        Modifier.hubCardRow(pos, margin)
            .heightIn(min = 52.dp)
            .hubInkClickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FlashHubIconTile(icon, size = 36.dp, tint = tint, wash = if (danger) Color.Transparent else hubWash())
        FlashText(
            label,
            modifier = Modifier.weight(1f),
            style = FlashTheme.typography.bodyDefault.copy(fontWeight = FontWeight.Medium),
            color = if (danger) colors.textError else colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A card row holding one quiet sentence (an empty section, a group join result). */
@Composable
internal fun FlashHubNoteRow(text: String, modifier: Modifier = Modifier, margin: Dp = HUB_LIST_MARGIN, pos: HubRowPos = HubRowPos.SINGLE) {
    FlashText(
        text,
        modifier = modifier.hubCardRow(pos, margin).padding(horizontal = 16.dp, vertical = 14.dp),
        style = FlashTheme.typography.bodyDefault,
        color = FlashTheme.colors.textSecondary,
    )
}

/** An 8dp accent dot that marks an unread item. Decoration: the row's label says "Unread". */
@Composable
internal fun FlashHubUnreadDot(modifier: Modifier = Modifier) {
    Box(modifier.size(8.dp).clip(CircleShape).background(FlashTheme.colors.accentFill).clearAndSetSemantics { })
}

/** A presence dot ringed in [ring] (the card or sheet colour) at the bottom end of a face. Drawn only when presence is known. */
@Composable
internal fun FlashHubFaceDot(online: Boolean?, ring: Color, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    if (online == null) return
    val colors = FlashTheme.colors
    Box(
        modifier.size(size + 4.dp).clip(CircleShape).background(ring).padding(2.dp).clip(CircleShape)
            .background(if (online) colors.statusOnline else colors.textTertiary).clearAndSetSemantics { },
    )
}
