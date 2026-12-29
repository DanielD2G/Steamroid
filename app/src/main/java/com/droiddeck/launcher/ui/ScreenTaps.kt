package com.droiddeck.launcher.ui

import android.content.Context
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first

internal object ScreenTaps {
    var count by mutableStateOf(0)
}

/** A field that opens on a heavy page can take focus after the next tap has already finished. */
@Composable
internal fun CancelPendingFocus(pending: Boolean, askedAtTap: Int, focused: Boolean, cancel: () -> Unit) {
    val focusedNow by rememberUpdatedState(focused)
    val cancelNow by rememberUpdatedState(cancel)
    LaunchedEffect(pending, askedAtTap) {
        if (!pending) return@LaunchedEffect
        snapshotFlow { ScreenTaps.count }.first { it != askedAtTap }
        if (!focusedNow) cancelNow()
    }
}

/**
 * Tapped controls do not take focus in touch mode, so a text field would otherwise keep it, and its highlight.
 * [x] and [y] share coordinates with [origin], the field's own position.
 */
internal fun releaseTextField(field: EditText, origin: IntArray, x: Float, y: Float) {
    val margin = 12 * field.resources.displayMetrics.density
    val insideX = x >= origin[0] - margin && x <= origin[0] + field.width + margin
    val insideY = y >= origin[1] - margin && y <= origin[1] + field.height + margin
    if (insideX && insideY) return
    releaseTextField(field)
}

internal fun releaseTextField(field: EditText) {
    field.clearFocus()
    (field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(field.windowToken, 0)
}

internal fun releaseFocusedTextField(view: View) {
    (view.rootView.findFocus() as? EditText)?.let(::releaseTextField)
}

