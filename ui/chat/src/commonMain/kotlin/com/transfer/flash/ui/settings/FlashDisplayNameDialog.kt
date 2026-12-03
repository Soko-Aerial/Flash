package com.transfer.flash.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.transfer.flash.ui.chat.FlashConfirmHost
import com.transfer.flash.ui.chat.FlashOrgStrings
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/** Pure validation and save-gating helpers for [FlashDisplayNameDialog]. */
public object FlashDisplayNameMath {

    /**
     * Outcome of validating a draft device display name.
     *
     * @property cleanedName Cleaned name to pass to `onConfirm`, or `null` when saving is disallowed.
     * @property canSave True when Save should be enabled.
     * @property errorText Validation message to show when the input is blank or control-only.
     * @property statusText Organisation lock notice when [isAdminLocked] is true.
     */
    public data class ValidationResult(
        val cleanedName: String?,
        val canSave: Boolean,
        val errorText: String?,
        val statusText: String?,
    )

    /**
     * Evaluates [draft] through [cleanName] (defaulting to whitespace trim).
     *
     * Rejects blank or control-only inputs (`cleanName(draft) == null`) and disables local edits
     * when [isAdminLocked] is true.
     */
    public fun validate(
        draft: String,
        isAdminLocked: Boolean = false,
        cleanName: (String) -> String? = { it.trim().ifEmpty { null } },
    ): ValidationResult {
        if (isAdminLocked) {
            return ValidationResult(
                cleanedName = null,
                canSave = false,
                errorText = null,
                statusText = FlashOrgStrings.DEVICE_NAME_ADMIN_LOCKED,
            )
        }
        val cleaned = cleanName(draft)
        return if (cleaned == null) {
            ValidationResult(
                cleanedName = null,
                canSave = false,
                errorText = FlashOrgStrings.DEVICE_NAME_INVALID,
                statusText = null,
            )
        } else {
            ValidationResult(
                cleanedName = cleaned,
                canSave = true,
                errorText = null,
                statusText = null,
            )
        }
    }
}

/**
 * Rename this device, as other devices see it.
 *
 * Built on [FlashConfirmHost] rather than Material3's `AlertDialog` so it works on Compose Desktop:
 * that component is window-backed there (`DialogWindow`) and would open outside the app window. On
 * Android `FlashConfirmHost` **is** the real `AlertDialog`, so this renders the same either way.
 */
@Composable
fun FlashDisplayNameDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    cleanName: (String) -> String? = { it.trim().ifEmpty { null } },
    isAdminLocked: Boolean = false,
) {
    val colors = FlashTheme.colors
    var text by remember(initial) { mutableStateOf(initial) }
    var hasEdited by remember(initial) { mutableStateOf(false) }
    val validation = FlashDisplayNameMath.validate(
        draft = text,
        isAdminLocked = isAdminLocked,
        cleanName = cleanName,
    )
    val errorText = validation.errorText
    val showError = !isAdminLocked && errorText != null && (hasEdited || text.isNotEmpty())

    FlashConfirmHost(
        onDismiss = onDismiss,
        containerColor = colors.backgroundSurface,
        title = {
            FlashText(
                text = FlashOrgStrings.DEVICE_NAME_TITLE,
                style = FlashTheme.typography.headingMedium,
                color = colors.textPrimary,
            )
        },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    if (!isAdminLocked) {
                        text = it
                        hasEdited = true
                    }
                },
                enabled = !isAdminLocked,
                readOnly = isAdminLocked,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                isError = showError,
                supportingText = when {
                    isAdminLocked -> {
                        {
                            FlashText(
                                text = FlashOrgStrings.DEVICE_NAME_ADMIN_LOCKED,
                                style = FlashTheme.typography.metadataDefault,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    showError && errorText != null -> {
                        {
                            FlashText(
                                text = errorText,
                                style = FlashTheme.typography.metadataDefault,
                                color = colors.textError,
                            )
                        }
                    }
                    else -> null
                },
                textStyle = FlashTheme.typography.bodyDefault.copy(color = colors.textPrimary),
                shape = FlashShapes.attachment,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    disabledTextColor = colors.textSecondary,
                    cursorColor = colors.accentFill,
                    focusedBorderColor = colors.accentFill,
                    unfocusedBorderColor = colors.borderDefault,
                    errorBorderColor = colors.textError,
                    focusedLabelColor = colors.textLink,
                    unfocusedLabelColor = colors.textSecondary,
                    focusedContainerColor = colors.composerInputBackground,
                    unfocusedContainerColor = colors.composerInputBackground,
                ),
                label = {
                    FlashText(
                        text = FlashOrgStrings.DEVICE_NAME_SUBTITLE,
                        style = FlashTheme.typography.captionDefault,
                        color = colors.textSecondary,
                    )
                },
            )
        },
        confirmButton = {
            if (isAdminLocked) {
                FlashSettingsTextButton(
                    label = "Close",
                    color = colors.textLink,
                    onClick = onDismiss,
                )
            } else {
                FlashSettingsTextButton(
                    label = "Save",
                    // A blank or control-only name would make this device unidentifiable in every
                    // peer's list, which is worse than the name it already has — so Save is
                    // unavailable and validation feedback explains why.
                    color = if (validation.canSave) colors.textLink else colors.textTertiary,
                    enabled = validation.canSave,
                    onClick = { validation.cleanedName?.let(onConfirm) },
                )
            }
        },
        dismissButton = if (isAdminLocked) {
            null
        } else {
            {
                FlashSettingsTextButton(
                    label = "Cancel",
                    color = colors.textSecondary,
                    onClick = onDismiss,
                )
            }
        },
    )
}
