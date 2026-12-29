package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.stores.CatalogItem
import com.droiddeck.launcher.stores.StoreInstallRoot
import com.droiddeck.launcher.stores.StoreSizes
import com.droiddeck.launcher.stores.formatBytes
import com.droiddeck.launcher.stores.steam.SteamClient
import com.droiddeck.launcher.stores.steam.SteamStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SteamInstallWhereDialog(item: CatalogItem, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val targets by produceState<List<SteamClient.Target>?>(null, item.key) {
        value = withContext(Dispatchers.IO) { runCatching { SteamClient.destinations(ctx) }.getOrDefault(emptyList()) }
    }
    val needed by produceState(StoreSizes.size(item), item.key) {
        val bytes = withContext(Dispatchers.IO) { runCatching { SteamStore.plannedBytes(ctx, item) }.getOrDefault(0L) }
        if (bytes > 0L) value = bytes
    }
    InstallWhereDialog(item.title, targets, needed, onDismiss) { SteamStore.install(ctx, item, it) }
}

/** The places a game fits in, with what is free in each; null while they are read. */
@Composable
internal fun InstallWhereDialog(title: String, targets: List<SteamClient.Target>?, needed: Long, onDismiss: () -> Unit, onPick: (SteamClient.Target) -> Unit) {
    val shown = rememberShown(onDismiss)
    val close = { shown.targetState = false }
    val first = remember { FocusRequester() }
    var inside by remember { mutableStateOf(false) }
    val fits = { t: SteamClient.Target -> !StoreInstallRoot.insufficientSpace(needed, t.freeBytes) }
    val start = targets?.indexOfFirst(fits) ?: -1
    LaunchedEffect(start) {
        withFrameNanos { }
        if (start >= 0 && !inside) focusSoon { first }
    }
    AppDialog(shown, close, "steamInstallWhere", wide = false, maxWidth = 440.dp) {
        Rise(0) { DialogTitleRow(stringResource(R.string.stores_install_title, title), close) }
        Rise(1) {
            when {
                targets == null -> LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
                targets.isEmpty() -> Note(stringResource(R.string.game_sync_err_steam_library))
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().onFocusChanged { inside = it.hasFocus }) {
                    targets.forEachIndexed { i, t -> TargetRow(t, needed, fits(t), first.takeIf { i == start }) { onPick(t); close() } }
                }
            }
        }
    }
}

@Composable
private fun TargetRow(target: SteamClient.Target, needed: Long, fits: Boolean, focus: FocusRequester?, onPick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val seen = if (fits) 1f else 0.4f
    ListRow(enabled = fits, tall = true, focus = focus, faded = false, onClick = onPick) { hot ->
        Icon(
            if (target.folder) Icons.Outlined.Folder else if (target.removable) Icons.Outlined.SdCard else Icons.Outlined.Smartphone, null,
            tint = if (hot) LocalPalette.current.signal else colors.onBackground, modifier = Modifier.size(28.dp).alpha(seen),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(target.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(seen))
            Text(
                when {
                    target.freeBytes < 0L -> stringResource(R.string.stores_target_free_unknown)
                    !fits -> stringResource(R.string.stores_storage_low, formatBytes(target.freeBytes), formatBytes(needed))
                    else -> stringResource(R.string.stores_target_free, formatBytes(target.freeBytes))
                },
                fontSize = 12.sp, color = if (fits) colors.onSurfaceVariant else colors.error, maxLines = 2,
            )
        }
    }
}
