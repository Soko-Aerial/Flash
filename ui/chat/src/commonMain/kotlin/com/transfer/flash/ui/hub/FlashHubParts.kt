package com.transfer.flash.ui.hub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import kotlin.math.roundToInt

/** Widest the content column grows (tablet portrait / large phones): design doc "Responsive behavior". */
internal val FlashHubContentMaxWidth = 640.dp

/** Height of one segment pill: the touch target, so the pill and the hit area are the same thing. */

/** Top bar: the Hub mark and title, a search toggle. Same height as the chat list bar; title and search field crossfade. */
@Composable
internal fun FlashHubTopBar(
    title: String,
    searchOpen: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onSearchOpen: () -> Unit,
    onSearchClose: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    searchFocus: FocusRequester = remember { FocusRequester() },
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    AnimatedContent(
        targetState = searchOpen,
        modifier = modifier.fillMaxWidth(),
        transitionSpec = { motion.statusCrossfade() },
        label = "hubTopBar",
    ) { open ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = FlashDimensions.headerHeight)
                .padding(horizontal = FlashSpacing.space8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (open) {
                FlashHubIconButton(FlashIcons.Back, FlashHubCopy.CLOSE_SEARCH, onSearchClose)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(HubShapes.control)
                        .background(colors.composerInputBackground)
                        .border(FlashDimensions.borderHairline, colors.borderSubtle, HubShapes.control)
                        .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                ) {
                    FlashIcon(icon = FlashIcons.Search, contentDescription = null, tint = colors.textTertiary, size = FlashDimensions.iconSm)
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(searchFocus)
                            .semantics { contentDescription = FlashHubCopy.SEARCH_HINT },
                        textStyle = FlashTheme.typography.bodyDefault.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accentFill),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                FlashText(FlashHubCopy.SEARCH_HINT, style = FlashTheme.typography.bodyDefault, color = colors.textTertiary, maxLines = 1)
                            }
                            inner()
                        },
                    )
                }
                if (query.isNotEmpty()) FlashHubIconButton(FlashIcons.Close, FlashHubCopy.CLOSE_SEARCH, { onQueryChange("") })
            } else {
                Box(
                    modifier = Modifier
                        .padding(start = FlashSpacing.space8)
                        .size(32.dp)
                        .clip(HubShapes.control)
                        .background(colors.accentFill.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) { FlashIcon(icon = FlashIcons.Hub, contentDescription = null, tint = colors.textLink, size = FlashDimensions.iconSm) }
                FlashText(
                    text = title,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = FlashSpacing.space12)
                        .semantics { heading() },
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlashHubIconButton(FlashIcons.Search, FlashHubCopy.SEARCH, onSearchOpen)
            }
        }
    }
}

@Composable
internal fun FlashHubIconButton(
    icon: FlashIconSpec,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    Box(
        modifier = modifier
            .size(FlashDimensions.minTouchTarget)
            .clip(HubShapes.control)
            .hubClickable(enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            },
        contentAlignment = Alignment.Center,
    ) {
        if (busy) FlashHubActivityIcon() else FlashIcon(icon = icon, contentDescription = null)
    }
}

@Composable
internal fun FlashHubTextAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = FlashTheme.colors
    Box(
        modifier = modifier
            .heightIn(min = FlashDimensions.minTouchTarget)
            .clip(HubShapes.control)
            .hubClickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = FlashSpacing.space12),
        contentAlignment = Alignment.Center,
    ) {
        FlashText(label, style = FlashTheme.typography.bodyEmphasis, color = if (enabled) colors.textLink else colors.textTertiary)
    }
}

/** Filled primary button (or a quiet secondary). The label crossfades when it changes (Join -> Waiting -> Open). */
@Composable
internal fun FlashHubButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: FlashIconSpec? = null,
    primary: Boolean = true,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> colors.backgroundSurfaceStrong
            primary -> colors.accentFill
            else -> colors.backgroundSurfaceSubtle
        },
        animationSpec = motion.tweenFastSpec(),
        label = "hubButtonBg",
    )
    val fg = when {
        !enabled -> colors.textTertiary
        primary -> colors.onAccentFill
        else -> colors.textPrimary
    }
    Row(
        modifier = modifier
            .heightIn(min = FlashDimensions.minTouchTarget)
            .clip(HubShapes.control)
            .background(bg)
            .then(if (!primary && enabled) Modifier.border(FlashDimensions.borderHairline, colors.borderSubtle, HubShapes.control) else Modifier)
            .hubClickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = FlashSpacing.space16),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8, Alignment.CenterHorizontally),
    ) {
        if (icon != null) FlashIcon(icon = icon, contentDescription = null, tint = fg, size = FlashDimensions.iconSm)
        AnimatedContent(targetState = label, transitionSpec = { motion.statusCrossfade() }, label = "hubButtonLabel") { text ->
            FlashText(text, style = FlashTheme.typography.bodyEmphasis, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A quiet information strip: an accent edge, an icon and one calm sentence (e.g. why a member sees no composer). */
@Composable
internal fun FlashHubNoteCard(
    icon: FlashIconSpec,
    text: String,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = FlashSpacing.space16,
) {
    val colors = FlashTheme.colors
    Row(
        modifier = modifier
            .padding(horizontal = horizontalPadding, vertical = FlashSpacing.space4)
            .fillMaxWidth()
            .clip(HubShapes.control)
            .background(colors.backgroundSurfaceSubtle)
            .padding(FlashSpacing.space12)
            .semantics(mergeDescendants = true) { contentDescription = text },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
    ) {
        FlashIcon(icon = icon, contentDescription = null, tint = colors.textLink, size = FlashDimensions.iconSm)
        FlashText(text, modifier = Modifier.weight(1f), style = FlashTheme.typography.metadataDefault, color = colors.textSecondary)
    }
}

/** A real on / off switch for the composer, squared: a 2 dp track and a square thumb that glides. The whole row is the touch target. */
@Composable
internal fun FlashHubSwitch(on: Boolean, modifier: Modifier = Modifier) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val thumbX by animateDpAsState(if (on) 18.dp else 0.dp, animationSpec = motion.springSnappySpec(), label = "hubSwitchThumb")
    val track by animateColorAsState(if (on) colors.accentFill else colors.backgroundSurfaceStrong, animationSpec = motion.tweenFastSpec(), label = "hubSwitchTrack")
    val thumb by animateColorAsState(if (on) colors.onAccentFill else colors.textTertiary, animationSpec = motion.tweenFastSpec(), label = "hubSwitchThumbColor")
    Box(
        modifier = modifier.size(width = 46.dp, height = 28.dp).clip(HubShapes.capsule)
            .background(track)
            .border(FlashDimensions.borderHairline, if (on) colors.accentFill else colors.borderStrong, HubShapes.capsule)
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.offset(x = thumbX).size(22.dp).clip(HubShapes.capsule).background(thumb))
    }
}

/** A section label inside a list ("Pinned", "Latest"): small capitals followed by a hairline that runs to the edge. */
@Composable
internal fun FlashHubSectionTitle(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space12).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
    ) {
        FlashText(
            text.uppercase(),
            style = hubCapsStyle(),
            color = FlashTheme.colors.textSecondary,
            maxLines = 1,
        )
        Box(Modifier.weight(1f).height(1.dp).background(FlashTheme.colors.borderSubtle))
    }
}

/** A designed empty / error state: a square icon medallion, headline, optional body, optional single action. Never blank. */
@Composable
internal fun FlashHubEmptyState(
    icon: FlashIconSpec,
    headline: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionBusy: Boolean = false,
) {
    val colors = FlashTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = FlashSpacing.space32, vertical = FlashSpacing.space32),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp),
            contentAlignment = Alignment.Center,
        ) { FlashIcon(icon = icon, contentDescription = null, tint = colors.textLink, size = FlashDimensions.iconLg) }
        FlashText(
            headline,
            modifier = Modifier.semantics { heading() },
            style = FlashTheme.typography.headingSmall,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        if (body != null) FlashText(body, style = FlashTheme.typography.bodyDefault, color = colors.textSecondary, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            FlashHubButton(
                label = if (actionBusy) FlashHubCopy.REFRESHING else actionLabel,
                onClick = onAction,
                enabled = !actionBusy,
            )
        }
    }
}

@Composable
private fun FlashHubActivityIcon() {
    if (!hubLoopAllowed()) {
        FlashIcon(FlashIcons.Clock, contentDescription = null, tint = FlashTheme.colors.textLink)
        return
    }
    val turn = rememberHubPhase(periodMs = 1100)
    Box(Modifier.graphicsLayer { rotationZ = turn.value * 360f }) {
        FlashIcon(FlashIcons.Retry, contentDescription = null, tint = FlashTheme.colors.textLink)
    }
}

/** Keeps a quick local snapshot read from flashing a placeholder. */
@Composable
internal fun FlashHubLoading(modifier: Modifier = Modifier) {
    var showFeedback by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(160L)
        showFeedback = true
    }
    if (showFeedback) {
        Row(
            modifier.fillMaxWidth().padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space12)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
        ) {
            FlashHubActivityIcon()
            FlashText(FlashHubCopy.LOADING, style = FlashTheme.typography.bodyEmphasis, color = FlashTheme.colors.textSecondary)
        }
    }
}

/** Revoked: the whole tab is replaced by the notice and the one action (design doc "States"). */
@Composable
internal fun FlashHubRevokedView(onSignOut: () -> Unit, modifier: Modifier = Modifier) {
    FlashHubEmptyState(
        icon = FlashIcons.Hub,
        headline = FlashHubCopy.REVOKED_TITLE,
        body = FlashHubCopy.REVOKED_BODY,
        actionLabel = FlashHubCopy.SIGN_OUT_ORG,
        onAction = onSignOut,
        modifier = modifier.fillMaxSize(),
    )
}

/** Small chip (role, scope, "Paired"): text always present, never colour alone. An optional icon leads. */
@Composable
internal fun FlashHubChip(text: String, modifier: Modifier = Modifier, emphasised: Boolean = false, icon: FlashIconSpec? = null) {
    val colors = FlashTheme.colors
    val fg = if (emphasised) colors.textLink else colors.textSecondary
    Row(
        modifier = modifier
            .clip(FlashShapes.chip)
            .background(if (emphasised) colors.accentFill.copy(alpha = 0.14f) else colors.backgroundSurfaceStrong)
            .then(if (emphasised) Modifier.border(FlashDimensions.borderHairline, colors.accentFill.copy(alpha = 0.45f), FlashShapes.chip) else Modifier)
            .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
    ) {
        if (icon != null) FlashIcon(icon = icon, contentDescription = null, tint = fg, size = 14.dp)
        FlashText(
            text,
            style = FlashTheme.typography.metadataEmphasis,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The online dot: drawn only when presence is known (design doc: withheld presence shows no dot, not a grey one). */
@Composable
internal fun FlashHubPresenceDot(online: Boolean?, modifier: Modifier = Modifier) {
    if (online == null) return
    val colors = FlashTheme.colors
    Box(
        modifier = modifier.size(14.dp).clip(HubShapes.capsule).background(colors.backgroundApp),
        contentAlignment = Alignment.Center,
    ) {
        HubLiveDot(color = if (online) colors.statusOnline else colors.statusOffline, live = false, size = 10.dp)
    }
}
