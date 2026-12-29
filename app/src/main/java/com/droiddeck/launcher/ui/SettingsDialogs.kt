package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.session.SessionPrefs

@Composable
internal fun SgdbKeyDialog(hasKey: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var key by remember { mutableStateOf("") }
    com.droiddeck.launcher.ui.GlideAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mode_sgdb_key)) },
        text = {
            androidx.compose.material3.OutlinedTextField(
                key, { v -> key = v.trim() }, label = { Text(stringResource(R.string.mode_sgdb_key)) },
                singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().focusGlide(),
            )
        },
        confirmButton = { DialogButton(stringResource(R.string.common_ok), "dialog-confirm", enabled = key.isNotEmpty()) { onSave(key) } },
        dismissButton = {
            if (hasKey) DialogButton(stringResource(R.string.common_delete), "dialog-delete", danger = true) { onSave("") }
            DialogButton(stringResource(R.string.common_cancel), "dialog-cancel", onClick = onDismiss)
        },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun CustomResolutionDialog(initial: Pair<Int, Int>?, onSave: (Pair<Int, Int>) -> Unit, onDismiss: () -> Unit) {
    var w by remember { mutableStateOf(initial?.first?.toString() ?: "") }
    var h by remember { mutableStateOf(initial?.second?.toString() ?: "") }
    val parsed = SessionPrefs.parseResolution("${w}x$h")
    com.droiddeck.launcher.ui.GlideAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mode_custom_res_title)) },
        text = {
            androidx.compose.foundation.layout.Column {
                Text(
                    stringResource(R.string.mode_custom_res_text),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                androidx.compose.foundation.layout.Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 12.dp),
                ) {
                    val numbers = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                    androidx.compose.material3.OutlinedTextField(
                        w, { v -> w = v.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.mode_width)) },
                        singleLine = true, keyboardOptions = numbers, modifier = Modifier.weight(1f).focusGlide(),
                    )
                    Text("×", fontSize = 18.sp, modifier = Modifier.padding(horizontal = 10.dp))
                    androidx.compose.material3.OutlinedTextField(
                        h, { v -> h = v.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.mode_height)) },
                        singleLine = true, keyboardOptions = numbers, modifier = Modifier.weight(1f).focusGlide(),
                    )
                }
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 10.dp),
                ) {
                    for ((pw, ph, tag) in listOf(Triple(960, 720, "4:3"), Triple(1024, 768, "4:3"), Triple(1280, 960, "4:3"), Triple(1280, 800, "16:10"), Triple(1152, 648, "16:9"), Triple(1280, 720, "16:9"))) {
                        androidx.compose.material3.AssistChip(
                            onClick = { w = pw.toString(); h = ph.toString() },
                            label = { Text("$pw×$ph · $tag", fontSize = 12.sp) },
                            modifier = Modifier.focusGlide(),
                        )
                    }
                }
                if (parsed == null && (w.isNotEmpty() || h.isNotEmpty())) Text(
                    stringResource(R.string.mode_custom_res_range), fontSize = 12.sp, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = { DialogButton(stringResource(R.string.common_use), "dialog-confirm", enabled = parsed != null) { parsed?.let(onSave) } },
        dismissButton = { DialogButton(stringResource(R.string.common_cancel), "dialog-cancel", onClick = onDismiss) },
    )
}

@Composable
internal fun CustomScaleDialog(initial: Float?, onSave: (Float) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial?.let(com.droiddeck.launcher.session.SessionDisplay::formatScale) ?: "") }
    val parsed = com.droiddeck.launcher.session.SessionDisplay.parseScale(text)
    com.droiddeck.launcher.ui.GlideAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.scale_mode)) },
        text = {
            androidx.compose.material3.OutlinedTextField(
                text, { v -> text = v.filter { it.isDigit() || it == '.' || it == ',' }.take(4) },
                label = { Text("×") }, singleLine = true, isError = parsed == null && text.isNotEmpty(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                modifier = Modifier.focusGlide(),
            )
        },
        confirmButton = { DialogButton(stringResource(R.string.common_use), "dialog-confirm", enabled = parsed != null) { parsed?.let(onSave) } },
        dismissButton = { DialogButton(stringResource(R.string.common_cancel), "dialog-cancel", onClick = onDismiss) },
    )
}
