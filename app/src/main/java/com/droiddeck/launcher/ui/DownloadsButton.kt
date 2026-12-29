package com.droiddeck.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.download.DownloadEntry
import com.droiddeck.launcher.stores.download.DownloadState
import com.droiddeck.launcher.stores.formatSpeed

/** The download under way in the top bar: its game's picture, with how far it is along the bottom. A press shows it right there. */
@Composable
internal fun DownloadsButton(size: Dp, onAll: () -> Unit) {
    val lead = leadDownload(StoresState.downloads)?.let { StoresState.download(it.key) ?: it } ?: return
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.stores_tab_downloads)
    val press = { open = !open }
    DisposableEffect(Unit) { onDispose { StoresMotion.downloadsChip = null } }
    Box {
        Box(
            Modifier.testTag("deck-downloads").onGloballyPositioned { StoresMotion.downloadsChip = it.boundsInRoot() }
                .hoverable(src).clickable(src, null, role = Role.Button, onClick = press).controllerConfirm(onClick = press).semantics { contentDescription = label }
                .size(size).border(2.dp, if (hot || open) DeckColors.white else Color.Transparent, Shape12),
        ) { DownloadPicture(lead, Modifier.fillMaxSize().clip(Shape12)) }
        AnchoredMenu(open, onDismiss = { open = false }, title = label, maxWidth = 420.dp) { first ->
            val shown = StoresState.downloads.filter { it.isActive }.sortedBy { if (it.key == lead.key) 0 else 1 + it.queuePosition }.take(SHOWN).map { StoresState.download(it.key) ?: it }
            val start = shown.firstOrNull { it.interruptible }?.key
            val input = LocalInputModeManager.current
            var inside by remember { mutableStateOf(false) }
            LaunchedEffect(shown.map { it.key to it.interruptible }) {
                withFrameNanos { }
                if (!inside && input.inputMode == InputMode.Keyboard) focusSoon { first }
            }
            Column(Modifier.onFocusChanged { inside = it.hasFocus }) {
                for (d in shown) key(d.key) { PanelRow(d, if (d.key == start) Modifier.focusRequester(first) else Modifier, primary = d.key == lead.key) }
                MenuItem(stringResource(R.string.downloads_view), focusRequester = first.takeIf { start == null }, modifier = Modifier.testTag("downloads-view")) { open = false; onAll() }
            }
        }
    }
}

private const val SHOWN = 4

/** A game's picture with its download along the bottom, as every place that shows one has it. */
@Composable
internal fun DownloadPicture(d: DownloadEntry, modifier: Modifier) = Box(modifier.background(artBrush(hueOf(d.name)))) {
    FirstArt(wideArt(d.cover, d.id, hero = false), Modifier.matchParentSize())
    if (d.state == DownloadState.PAUSED) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Pause, null, tint = DeckColors.white, modifier = Modifier.size(18.dp))
    }
    if (d.state != DownloadState.QUEUED) DownloadBar(steadyProgress(d), moving = d.state == DownloadState.RUNNING, Modifier.align(Alignment.BottomCenter))
}

@Composable
private fun PanelRow(d: DownloadEntry, onPause: Modifier, primary: Boolean) = Row(
    Modifier.testTag("panel-${d.key}").padding(horizontal = 10.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    DownloadPicture(d, Modifier.size(44.dp * GAME_PICTURE, 44.dp).clip(Shape12))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(d.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = DeckColors.white, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val running = d.state == DownloadState.RUNNING
        val pace = if (running) listOf(formatSpeed(d.speedBps), if (d.etaSeconds >= 0) eta(d.etaSeconds) else "").filter { it.isNotEmpty() }.joinToString(" · ") else ""
        Text(listOf(downloadLabel(d), pace).filter { it.isNotEmpty() }.joinToString("\n"), fontSize = 12.sp, color = DeckColors.dim, minLines = if (running) 2 else 1, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    PauseAction(d, "panel-pause:${d.key}", onPause, primary)
}
