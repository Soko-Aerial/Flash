@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.orgs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.orgs.OrgListing
import com.transfer.flash.ui.chat.FlashConfirmHost
import com.transfer.flash.ui.settings.FlashSettingsSpinner
import com.transfer.flash.ui.settings.FlashSettingsTextButton
import com.transfer.flash.ui.settings.flashDialogFieldColors
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * The join sheet (UI-080): who the organisation is, the name the admin will see, an optional note, and **Request to join**.
 * A device already in an organisation ([currentOrg] not null, D-2) sees why it cannot ask, and **Leave** instead of the form.
 *
 * [error] is the sentence of the last refusal ([FlashOrgJoinMath.failureText]); the fields keep their values after it.
 */
@Composable
public fun FlashOrgJoinSheet(
    org: OrgListing,
    deviceName: String,
    currentOrg: String?,
    sending: Boolean,
    error: String?,
    onSubmit: (name: String, note: String) -> Unit,
    onLeave: () -> Unit,
    onDismiss: () -> Unit,
    logoFiles: FlashOrgLogoFiles,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    var name by rememberSaveable(org.slug) { mutableStateOf(deviceName.take(256)) }
    var note by rememberSaveable(org.slug) { mutableStateOf("") }
    var nameTouched by remember(org.slug) { mutableStateOf(false) }
    val canSubmit = FlashOrgJoinMath.canSubmit(name, note, sending, currentOrg)
    val submit = { if (canSubmit) onSubmit(name.trim(), note.trim()) }
    val enterSubmits = Modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyUp && event.key == Key.Enter && canSubmit) {
            submit()
            true
        } else {
            false
        }
    }

    FlashConfirmHost(
        onDismiss = { if (!sending) onDismiss() },
        containerColor = colors.backgroundSurface,
        modifier = modifier,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space12)) {
                FlashOrgLogo(org.name, org.slug, org.logoSha256, logoFiles, size = 56.dp)
                FlashText(
                    org.name,
                    modifier = Modifier.weight(1f),
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FlashSpacing.space12)) {
                if (org.description.isNotBlank()) {
                    FlashText(
                        org.description,
                        style = FlashTheme.typography.bodyDefault,
                        color = colors.textSecondary,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (currentOrg != null) {
                    FlashText(FlashOrgJoinCopy.alreadyInOrg(currentOrg), style = FlashTheme.typography.bodyDefault, color = colors.textPrimary)
                } else {
                    val nameError = FlashOrgJoinMath.nameError(name, nameTouched)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(256) },
                        enabled = !sending,
                        singleLine = true,
                        isError = nameError != null,
                        label = { FlashText(FlashOrgJoinCopy.OJR_NAME_LABEL, style = FlashTheme.typography.captionDefault) },
                        textStyle = FlashTheme.typography.bodyDefault.copy(color = colors.textPrimary),
                        shape = FlashShapes.attachment,
                        colors = flashDialogFieldColors(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { if (!it.isFocused && name.isNotEmpty()) nameTouched = true }
                            .then(enterSubmits)
                            .semantics { contentDescription = FlashOrgJoinCopy.OJR_NAME_LABEL },
                    )
                    if (nameError != null) {
                        FlashText(nameError, style = FlashTheme.typography.bodyDefault, color = colors.textError)
                    }
                    val count = FlashOrgJoinMath.noteCount(note)
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(1024) },
                        enabled = !sending,
                        minLines = 2,
                        maxLines = 5,
                        isError = FlashOrgJoinMath.noteTooLong(note),
                        label = { FlashText(FlashOrgJoinCopy.OJR_NOTE_LABEL, style = FlashTheme.typography.captionDefault) },
                        textStyle = FlashTheme.typography.bodyDefault.copy(color = colors.textPrimary),
                        shape = FlashShapes.attachment,
                        colors = flashDialogFieldColors(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(enterSubmits)
                            .semantics { contentDescription = FlashOrgJoinCopy.OJR_NOTE_LABEL },
                    )
                    FlashText(
                        FlashOrgJoinCopy.noteCounter(count),
                        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {
                            contentDescription = FlashOrgJoinCopy.noteCounterSpoken(count)
                        },
                        style = FlashTheme.typography.metadataDefault,
                        color = if (FlashOrgJoinMath.noteTooLong(note)) colors.textError else colors.textTertiary,
                        textAlign = TextAlign.End,
                    )
                }
                if (error != null) {
                    FlashText(
                        error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = FlashTheme.typography.bodyDefault,
                        color = colors.textError,
                    )
                }
                FlashText(FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_FOOTER, org.name), style = FlashTheme.typography.metadataDefault, color = colors.textTertiary)
            }
        },
        confirmButton = {
            if (currentOrg != null) {
                FlashSettingsTextButton(label = FlashOrgJoinCopy.leave(currentOrg), color = colors.textError, onClick = onLeave)
            } else {
                FlashSettingsTextButton(
                    label = if (sending) FlashOrgJoinCopy.OJR_SENDING else FlashOrgJoinCopy.OJR_REQUEST,
                    color = if (canSubmit) colors.textLink else colors.textTertiary,
                    enabled = canSubmit,
                    onClick = submit,
                    leading = if (sending) {
                        { FlashSettingsSpinner(size = FlashDimensions.iconSm, tint = colors.textLink) }
                    } else {
                        null
                    },
                )
            }
        },
        dismissButton = {
            FlashSettingsTextButton(label = FlashOrgJoinCopy.OJR_DISMISS, color = colors.textSecondary, enabled = !sending, onClick = onDismiss)
        },
    )
}
