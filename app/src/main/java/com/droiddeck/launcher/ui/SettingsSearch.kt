package com.droiddeck.launcher.ui

import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.animateFloatAsState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SettingsPillSearch(
    modifier: Modifier, searching: Boolean, query: String, onQuery: (String) -> Unit,
    onOpen: () -> Unit, onClose: () -> Unit, keepOpen: Boolean = false, onSearch: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val open by animateFloatAsState(if (searching) 1f else 0f, Motion.sp(0.75f, 420f), label = "settingsSearch")
    val icon = remember { FocusRequester() }
    var toIcon by remember { mutableStateOf(false) }
    var focusOnOpen by remember { mutableStateOf(false) }
    var focusTap by remember { mutableStateOf(0) }
    var fieldFocused by remember { mutableStateOf(false) }
    CancelPendingFocus(focusOnOpen, focusTap, fieldFocused) {
        focusOnOpen = false
        if (query.isEmpty() && !keepOpen) onClose()
    }
    val close = { toIcon = true; focusOnOpen = false; onClose() }
    BackHandler(enabled = searching) { close() }
    LaunchedEffect(keepOpen) { if (!keepOpen && searching && !fieldFocused && !focusOnOpen && query.isEmpty()) close() }
    LaunchedEffect(toIcon, searching, open <= 0.01f) {
        if (searching) toIcon = false
        else if (toIcon && open <= 0.01f) { focusSoon { icon }; toIcon = false }
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterEnd) {
        val full = maxWidth
        if (searching || open > 0.01f) {
            val w = lerp(44.dp, (full - 44.dp).coerceIn(44.dp, 640.dp), open)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.width(w).graphicsLayer { alpha = (open * 1.6f).coerceAtMost(1f) }) {
                    AdbTextField(
                        value = query, onValueChange = onQuery, label = "", keyboardType = KeyboardType.Text, imeAction = ImeAction.Search,
                        placeholder = stringResource(R.string.settings_search), compact = true, showLabel = false, focusOnShow = focusOnOpen, focusAtTap = focusTap,
                        clearFocus = !searching, onDone = onSearch,
                        onFocusChange = { focused ->
                            fieldFocused = focused
                            if (!focused && query.isEmpty() && searching) {
                                focusOnOpen = false
                                if (!keepOpen) onClose()
                            }
                        },
                    )
                }
                SmallIconButton(Icons.Filled.Close, stringResource(R.string.settings_search_clear), tint = colors.onSurfaceVariant) { close() }
            }
        } else {
            val start = { focusTap = ScreenTaps.count; focusOnOpen = true; onOpen() }
            if (full >= 150.dp) SearchField(stringResource(R.string.settings_search), Modifier.focusRequester(icon), start)
            else Box(Modifier.focusRequester(icon)) { SmallIconButton(Icons.Filled.Search, stringResource(R.string.settings_search), tint = colors.onSurfaceVariant, onClick = start) }
        }
    }
}

/** What the search looks like until it is opened. */
@Composable
private fun SearchField(text: String, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val ink = if (hot) DeckColors.page else DeckColors.dim
    Row(
        modifier.fillMaxWidth().height(44.dp).testTag("settings-search").clip(Shape12).background(if (hot) DeckColors.white else DeckColors.white.copy(alpha = 0.06f))
            .hoverable(src).clickable(src, null, role = Role.Button, onClick = onClick).controllerConfirm(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.Search, null, tint = ink, modifier = Modifier.size(19.dp))
        Text(text, fontSize = 14.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SettingsSearchResults(query: String, focusFirst: Boolean = false, onSearched: () -> Unit = {}, onOpen: (SettingsSection) -> Unit) {
    val ctx = LocalContext.current
    val found = remember(query) { SettingsIndex.search(ctx, query) }
    if (found.isEmpty()) {
        Note(stringResource(R.string.settings_search_none, query.trim()))
        return
    }
    val first = remember { FocusRequester() }
    val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
    LaunchedEffect(Unit) {
        if (focusFirst && inputMode.inputMode == androidx.compose.ui.input.InputMode.Keyboard) focusSoon { first }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalSearchTargets provides false) {
        SettingsGroup(stringResource(R.string.settings_place_settings)) {
            found.forEachIndexed { i, entry ->
                val title = stringResource(entry.title)
                ActionRow(title, stringResource(entry.section.title), stringResource(R.string.store_open), modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                    onClick = { onSearched(); SettingsJump.to(title); onOpen(entry.section) })
            }
        }
    }
}
