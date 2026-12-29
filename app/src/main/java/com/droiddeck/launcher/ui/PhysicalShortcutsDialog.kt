package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.width
import android.util.Log
import android.view.KeyEvent
import android.view.Window
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.droiddeck.launcher.R
import com.droiddeck.launcher.input.PhysicalShortcuts

/** The button that opens the menu over a game. */
@Composable
internal fun MenuButtonRow(onChanged: () -> Unit = {}) {
    val context = LocalContext.current
    var buttons by remember { mutableStateOf(PhysicalShortcuts.read(context)) }
    var editing by remember { mutableStateOf(false) }
    SettingsRow(stringResource(R.string.shortcuts_dd_menu), buttons.joinToString { "${it.label} · ${it.name}" }.ifEmpty { null }) {
        SecondaryButton(
            buttons.map { it.label }.distinct().joinToString(" / ").ifEmpty { stringResource(R.string.input_shortcut_guide) },
            compact = true, modifier = Modifier.width(ControlWidth).testTag("menu-button"),
        ) { editing = true }
    }
    if (editing) PhysicalShortcutsDialog(onDismiss = { editing = false }, onChanged = {
        buttons = PhysicalShortcuts.read(context)
        onChanged()
    })
}

@Composable
internal fun PhysicalShortcutsDialog(
    onDismiss: () -> Unit,
    onChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val buttons = remember { PhysicalShortcuts.read(context) }
    var candidate by remember { mutableStateOf<PhysicalShortcuts.Button?>(null) }
    var listening by remember { mutableStateOf(true) }
    var capturedDevice by remember { mutableStateOf(-1) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = !listening, usePlatformDefaultWidth = false),
    ) {
        CaptureShortcutKeys { event ->
            if (listening && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_BUTTON_B)) {
                listening = false
                onDismiss()
                true
            } else if (!listening || PhysicalShortcuts.isVolumeKey(event)) {
                false
            } else {
                if (candidate == null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    PhysicalShortcuts.button(event)?.let { button ->
                        candidate = button
                        capturedDevice = event.deviceId
                        Log.i("PhysicalShortcuts", "capture device=${button.name} key=${event.keyCode} " +
                            "scan=${event.scanCode} source=0x${event.source.toString(16)}")
                    }
                } else if (event.action == KeyEvent.ACTION_UP && event.deviceId == capturedDevice &&
                    candidate?.matches(event) == true) {
                    listening = false
                    candidate?.let { button ->
                        PhysicalShortcuts.assign(context, button)
                        onChanged()
                        onDismiss()
                    }
                }
                true
            }
        }
        CompositionLocalProvider(LocalFrontFocus provides null) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.padding(12.dp).widthIn(max = 560.dp).fillMaxWidth()
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp - 24).dp),
            ) {
                Column(
                    Modifier.pageScroll(rememberScrollState()).padding(18.dp).controllerBack(onDismiss),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.shortcuts_capture, stringResource(R.string.shortcuts_dd_menu)),
                        style = MaterialTheme.typography.titleLarge)
                    val pressed = candidate
                    if (pressed == null) {
                        Text(stringResource(R.string.shortcuts_press))
                    } else {
                        Text(stringResource(R.string.shortcuts_detected, pressed.name, pressed.label))
                        Text(stringResource(R.string.shortcuts_release))
                        SecondaryButton(stringResource(R.string.shortcuts_retry), modifier = Modifier.testTag("shortcuts-retry")) {
                            candidate = null
                            capturedDevice = -1
                            listening = true
                        }
                    }
                    Text(stringResource(R.string.shortcuts_limitations), style = MaterialTheme.typography.bodySmall)
                    for (button in buttons) {
                        ActionRow(
                            stringResource(R.string.shortcuts_detected, button.name, button.label),
                            null, stringResource(R.string.ctrl_reset), {
                                PhysicalShortcuts.remove(context, button)
                                onChanged()
                                onDismiss()
                            },
                            modifier = Modifier.testTag("shortcuts-remove"),
                        )
                    }
                    SecondaryButton(stringResource(R.string.input_restore_shortcut), enabled = buttons.isNotEmpty(),
                        modifier = Modifier.testTag("shortcuts-restore-default")) {
                        PhysicalShortcuts.restoreDefault(context)
                        onChanged()
                        onDismiss()
                    }
                    SecondaryButton(stringResource(R.string.common_close), modifier = Modifier.testTag("shortcuts-cancel"),
                        onClick = onDismiss)
                }
            }
        }
    }
}

@Composable
internal fun CaptureShortcutKeys(onKey: (KeyEvent) -> Boolean) {
    val currentOnKey by rememberUpdatedState(onKey)
    val window = (LocalView.current.parent as DialogWindowProvider).window
    DisposableEffect(window) {
        val previous = window.callback
        window.callback = object : Window.Callback by previous {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                currentOnKey(event) || previous.dispatchKeyEvent(event)
        }
        onDispose { window.callback = previous }
    }
}
