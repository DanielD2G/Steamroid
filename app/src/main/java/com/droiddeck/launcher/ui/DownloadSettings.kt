package com.droiddeck.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.R
import com.droiddeck.launcher.core.DownloadSource
import com.droiddeck.launcher.stores.download.DownloadQueue
import com.droiddeck.launcher.stores.download.StoreDownloadTier

/** How games are downloaded, and where the app's own files come from. */
@Composable
internal fun DownloadSettings(host: MenuHost, s: FrontEndState, a: FrontEndActions) {
    val context = LocalContext.current
    var parallel by remember { mutableStateOf(DownloadQueue.parallel(context)) }
    var editPrefix by remember { mutableStateOf(false) }
    var editProxy by remember { mutableStateOf(false) }
    SettingsGroup(stringResource(R.string.storage_legend_games)) {
        ChoiceRow(host, "download-speed", stringResource(R.string.setup_stores_speed), stringResource(R.string.setup_stores_speed_hint),
            StoreDownloadTier.ALL.map { it.id to stringResource(it.label) }, s.gameStoresSpeedTier, onPick = a.onGameStoresSpeedTier)
        ChoiceRow(host, "download-parallel", stringResource(R.string.stores_parallel), null, listOf(1 to "1", 2 to "2", 3 to "3"), parallel) {
            parallel = it
            DownloadQueue.setParallel(context, it)
        }
    }
    SettingsGroup(stringResource(R.string.app_name)) {
        ChoiceRow(host, "download-source", stringResource(R.string.setup_download_source), null, listOf(
            DownloadSource.MODE_AUTO to stringResource(R.string.setup_download_source_auto),
            DownloadSource.MODE_DIRECT to stringResource(R.string.setup_download_source_direct),
            DownloadSource.MODE_MIRROR to stringResource(R.string.setup_download_source_mirror),
            DownloadSource.MODE_CUSTOM to stringResource(R.string.setup_download_source_custom),
        ), s.downloadSource, onPick = a.onDownloadSource)
        if (s.downloadSource == DownloadSource.MODE_MIRROR) ChoiceRow(host, "download-mirror", stringResource(R.string.setup_download_mirror), null,
            DownloadSource.MIRRORS.map { it.host to it.host }, s.downloadMirror, onPick = a.onDownloadMirror)
        if (s.downloadSource == DownloadSource.MODE_CUSTOM) ActionRow(stringResource(R.string.setup_download_prefix), s.downloadPrefix.takeIf { it.isNotEmpty() },
            stringResource(R.string.mode_sgdb_edit), onClick = { editPrefix = true })
        ActionRow(stringResource(R.string.setup_download_proxy), s.downloadProxy.takeIf { it.isNotEmpty() }, stringResource(R.string.mode_sgdb_edit), onClick = { editProxy = true })
    }
    if (editPrefix) TextEntryDialog(stringResource(R.string.setup_download_prefix), s.downloadPrefix, onDismiss = { editPrefix = false }) { a.onDownloadPrefix(it); editPrefix = false }
    if (editProxy) TextEntryDialog(stringResource(R.string.setup_download_proxy), s.downloadProxy, onDismiss = { editProxy = false }) { a.onDownloadProxy(it); editProxy = false }
}
