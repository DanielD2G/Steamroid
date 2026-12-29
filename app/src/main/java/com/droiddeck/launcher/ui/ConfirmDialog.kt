package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R

/** A button at the foot of a dialog. The [first] one has the focus when it opens. */
@Composable
internal fun DialogButton(text: String, id: String, first: Boolean = false, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val focus = remember { FocusRequester() }
    if (first) LaunchedEffect(Unit) { focusSoon { focus } }
    SecondaryButton(text, compact = true, danger = danger, enabled = enabled, modifier = Modifier.widthIn(min = 96.dp).focusRequester(focus).testTag(id), onClick = onClick)
}

/** The one question before something that takes a thing away. The way out comes first and has the focus. */
@Composable
internal fun ConfirmDialog(title: String, text: String?, confirm: String, danger: Boolean = true, onConfirm: () -> Unit, onDismiss: () -> Unit) = GlideAlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = text?.takeIf { it.isNotBlank() }?.let { { Text(it) } },
    confirmButton = { DialogButton(confirm, "dialog-confirm", danger = danger) { onDismiss(); onConfirm() } },
    dismissButton = { DialogButton(stringResource(R.string.common_cancel), "dialog-cancel", first = true, onClick = onDismiss) },
)

@Composable
fun ResetSettingsDialog(onConfirm: (gameProfiles: Boolean) -> Unit, onDismiss: () -> Unit) {
    var gameProfiles by remember { mutableStateOf(false) }
    GlideAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.setup_reset_settings_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.setup_reset_settings_body))
                DialogToggleRow(stringResource(R.string.black_reset_profiles), gameProfiles) { gameProfiles = it }
            }
        },
        confirmButton = { DialogButton(stringResource(R.string.setup_reset_settings_button), "dialog-confirm", danger = true) { onDismiss(); onConfirm(gameProfiles) } },
        dismissButton = { DialogButton(stringResource(R.string.common_cancel), "dialog-cancel", first = true, onClick = onDismiss) },
    )
}
