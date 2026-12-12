@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.orgs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.orgs.MasterEndpoint
import com.transfer.flash.ui.chat.FlashConfirmHost
import com.transfer.flash.ui.settings.FlashSettingsTextButton
import com.transfer.flash.ui.settings.flashDialogFieldColors
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * The debug-only "Organisation list server" editor (MASTER-MULTITENANT-PLAN M7 decision 2): a test master's address and
 * listing key. **Save** is enabled only for a pair [MasterEndpoint.parse] accepts; **Reset to built-in** clears both.
 * The host stores them and uses them at the next start, through `MasterEndpoint.resolve(..., allowOverride = debuggable)`.
 */
@Composable
public fun FlashMasterOverrideDialog(
    currentUrl: String,
    currentKey: String,
    onSave: (url: String, key: String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FlashTheme.colors
    var url by rememberSaveable { mutableStateOf(currentUrl) }
    var key by rememberSaveable { mutableStateOf(currentKey) }
    val valid = MasterEndpoint.parse(url.trim(), key.trim()) != null
    val showInvalid = !valid && (url.isNotBlank() || key.isNotBlank())
    FlashConfirmHost(
        onDismiss = onDismiss,
        containerColor = colors.backgroundSurface,
        title = { FlashText(FlashOrgJoinCopy.SETTINGS_MASTER_SERVER, style = FlashTheme.typography.headingMedium, color = colors.textPrimary) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FlashSpacing.space12)) {
                FlashText(FlashOrgJoinCopy.SETTINGS_MASTER_NOTE, style = FlashTheme.typography.bodyDefault, color = colors.textSecondary)
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.take(512) },
                    singleLine = true,
                    label = { FlashText(FlashOrgJoinCopy.SETTINGS_MASTER_URL, style = FlashTheme.typography.captionDefault) },
                    textStyle = FlashTheme.typography.bodyDefault.copy(color = colors.textPrimary),
                    shape = FlashShapes.attachment,
                    colors = flashDialogFieldColors(),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = FlashOrgJoinCopy.SETTINGS_MASTER_URL },
                )
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.take(512) },
                    maxLines = 3,
                    label = { FlashText(FlashOrgJoinCopy.SETTINGS_MASTER_KEY, style = FlashTheme.typography.captionDefault) },
                    textStyle = FlashTheme.typography.metadataDefault.copy(color = colors.textPrimary),
                    shape = FlashShapes.attachment,
                    colors = flashDialogFieldColors(),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = FlashOrgJoinCopy.SETTINGS_MASTER_KEY },
                )
                if (showInvalid) {
                    FlashText(
                        FlashOrgJoinCopy.SETTINGS_MASTER_INVALID,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = FlashTheme.typography.bodyDefault,
                        color = colors.textError,
                    )
                }
                FlashSettingsTextButton(label = FlashOrgJoinCopy.SETTINGS_MASTER_RESET, color = colors.textLink, onClick = onReset)
            }
        },
        confirmButton = {
            FlashSettingsTextButton(
                label = FlashOrgJoinCopy.SETTINGS_MASTER_SAVE,
                color = if (valid) colors.textLink else colors.textTertiary,
                enabled = valid,
                onClick = { onSave(url.trim(), key.trim()) },
            )
        },
        dismissButton = { FlashSettingsTextButton(label = FlashOrgJoinCopy.OJR_DISMISS, color = colors.textSecondary, onClick = onDismiss) },
    )
}
