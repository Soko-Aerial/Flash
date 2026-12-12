package com.transfer.flash.ui.settings

import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import com.transfer.flash.ui.theme.FlashTheme

/** The colours of a text field inside a Flash dialog or sheet: composer-input fill, accent focus, error border, tertiary placeholder. */
@Composable
internal fun flashDialogFieldColors(): TextFieldColors {
    val colors = FlashTheme.colors
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.textPrimary,
        unfocusedTextColor = colors.textPrimary,
        disabledTextColor = colors.textSecondary,
        cursorColor = colors.accentFill,
        focusedBorderColor = colors.accentFill,
        unfocusedBorderColor = colors.borderDefault,
        errorBorderColor = colors.textError,
        focusedLabelColor = colors.textLink,
        unfocusedLabelColor = colors.textSecondary,
        focusedPlaceholderColor = colors.textTertiary,
        unfocusedPlaceholderColor = colors.textTertiary,
        focusedContainerColor = colors.composerInputBackground,
        unfocusedContainerColor = colors.composerInputBackground,
        errorContainerColor = colors.composerInputBackground,
    )
}
