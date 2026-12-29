package com.droiddeck.launcher.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.droiddeck.launcher.BuildInfo
import com.droiddeck.launcher.R
import com.droiddeck.launcher.black.Black
import com.droiddeck.launcher.black.BlackHost
import com.droiddeck.launcher.black.BlackReleases
import com.droiddeck.launcher.black.BlackVersions
import com.droiddeck.launcher.black.ExternalBlack
import com.droiddeck.launcher.session.SessionPrefs
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The installed Blacks. [default] is the version games use, and [missing] the one chosen before it that is gone. */
internal class BlackVersionsState(val rows: List<VersionRow>, val labels: Map<String, String>, val default: String, val missing: String?, val lastGame: Pair<Int, String>?, val releases: Map<String, String> = emptyMap()) {
    companion object {
        fun read(context: Context): BlackVersionsState {
            val store = ExternalBlack.versions(context)
            val versions = store.list()
            val pick = ExternalBlack.pick(listOf(store.default())) { name -> versions.firstOrNull { it.name.equals(name, ignoreCase = true) }?.name }
            val bundled = VersionRow(
                BlackVersions.BUNDLED, context.getString(R.string.black_included),
                listOf(BuildInfo.BLACK_COMMIT, size(context, Black.bundled(context).length())).filter { it.isNotEmpty() }.joinToString(" · "), removable = false,
            )
            val game = BlackHost.current
            return BlackVersionsState(
                listOf(bundled) + versions.map { row(context, it) },
                versions.associate { it.name to it.label } + (BlackVersions.BUNDLED to ExternalBlack.bundledLabel(context)),
                pick.name ?: BlackVersions.BUNDLED, pick.missing,
                game?.let { (if (it.ended) R.string.black_version_last else R.string.black_version_playing) to it.name + " · " + it.build },
                versions.mapNotNull { v -> v.releaseDigest?.let { it to v.name } }.toMap(),
            )
        }

        private fun row(context: Context, version: BlackVersions.Version) = VersionRow(
            version.name, version.name,
            listOfNotNull(
                version.build, size(context, version.bytes),
                DateUtils.formatDateTime(context, version.addedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL),
                context.getString(R.string.black_version_own_screen).takeIf { version.screen != null },
            ).joinToString(" · "),
            removable = true,
        )

        private fun size(context: Context, bytes: Long) = context.getString(R.string.common_size_mb, bytes / 1048576.0)
    }
}

/** The state, read again when [revision] changes or the screen comes back, since push.sh changes it from outside. */
@Composable
internal fun rememberBlackVersions(revision: Int): BlackVersionsState? {
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    var resumed by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) resumed++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val state by produceState<BlackVersionsState?>(null, revision, resumed) {
        value = withContext(Dispatchers.IO) { runCatching { BlackVersionsState.read(context) }.getOrNull() } ?: value
    }
    return state
}

@Composable
internal fun BlackVersionsGroup() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf<List<BlackReleases.Release>?>(null) }
    var downloading by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    fun change(work: suspend () -> String?) {
        if (busy) return
        busy = true
        scope.launch {
            val message = withContext(Dispatchers.IO) {
                try { work() } catch (e: Exception) { problem(context, e) }
            }
            downloading = null
            busy = false
            revision++
            message?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) change {
            val versions = ExternalBlack.versions(context)
            val added = (context.contentResolver.openInputStream(uri) ?: throw IOException(uri.toString())).use { versions.add(it, fileName(context, uri)) }
            versions.select(added.name)
            context.getString(R.string.black_version_added, added.label)
        }
    }
    BlackVersionsGroup(
        rememberBlackVersions(revision), busy,
        catalog = catalog, downloading = downloading, progress = progress,
        onBrowse = {
            if (catalog != null) catalog = null
            else change {
                val releases = BlackReleases.list()
                catalog = releases.takeIf { it.isNotEmpty() }
                if (releases.isEmpty()) context.getString(R.string.black_releases_empty) else null
            }
        },
        onInstall = { release ->
            if (!busy) {
                downloading = release.tag
                progress = 0f
                change {
                    val added = BlackReleases.install(release, context.cacheDir, ExternalBlack.versions(context)) { progress = it }
                    catalog = null
                    context.getString(R.string.black_release_installed, added.name)
                }
            }
        },
        onAdd = { runCatching { picker.launch(arrayOf("*/*")) }.onFailure { Toast.makeText(context, problem(context, it), Toast.LENGTH_LONG).show() } },
        onSelect = { name -> change { ExternalBlack.versions(context).select(name); null } },
        onRename = { from, to -> change { ExternalBlack.rename(context, from, to); null } },
        onRemove = { name -> change { ExternalBlack.versions(context).remove(name); null } },
    )
}

@Composable
internal fun BlackVersionsGroup(
    state: BlackVersionsState?, busy: Boolean, onAdd: () -> Unit, onSelect: (String) -> Unit,
    onRename: (String, String) -> Unit, onRemove: (String) -> Unit,
    catalog: List<BlackReleases.Release>?, downloading: String?, progress: Float,
    onBrowse: () -> Unit, onInstall: (BlackReleases.Release) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var renaming by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    SettingsGroup(stringResource(R.string.black_versions_group)) {
        ActionRow(stringResource(R.string.black_version), stringResource(R.string.black_version_hint), stringResource(R.string.black_version_add), onAdd, enabled = !busy)
        ActionRow(
            "GitHub · DanielD2G/black", stringResource(R.string.black_releases_hint),
            stringResource(if (catalog == null) R.string.black_releases_browse else R.string.black_releases_hide),
            onBrowse, enabled = !busy,
        )
        catalog?.forEach { release ->
            val installed = state?.releases?.get(release.sha256)
            val detail = listOfNotNull(
                stringResource(R.string.black_release_preview).takeIf { release.preview },
                stringResource(R.string.common_size_mb, release.bytes / 1048576.0),
                installed?.takeIf { it != release.tag },
            )
            ActionRow(
                release.tag, detail.joinToString(" · "),
                stringResource(if (installed == null) R.string.black_release_install else R.string.black_release_present),
                { onInstall(release) }, enabled = !busy && installed == null,
                progress = progress.takeIf { downloading == release.tag },
            )
        }
        state?.rows?.forEach { row ->
            InstalledRow(
                row, row.id == state.default, onSelect = { onSelect(row.id) }, onDelete = { removing = row.id },
                onRename = { renaming = row.id },
            )
        }
        val notes = listOfNotNull(
            state?.missing?.let { stringResource(R.string.black_version_default_missing, it) },
            state?.lastGame?.let { (text, game) -> stringResource(text, game) },
        )
        for (note in notes) Text(note, fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        KeepGameRow()
    }
    renaming?.let { from ->
        TextEntryDialog(stringResource(R.string.black_version_rename), from, onDismiss = { renaming = null }) { to -> if (to != from) onRename(from, to) }
    }
    removing?.let { name ->
        ConfirmDialog(stringResource(R.string.common_delete_named, name) + "?", stringResource(R.string.black_version_delete_body), stringResource(R.string.common_delete),
            onConfirm = { onRemove(name) }, onDismiss = { removing = null })
    }
}

private fun fileName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "black"

private fun problem(context: Context, error: Throwable): String = when ((error as? BlackVersions.Invalid)?.reason) {
    BlackVersions.Reason.NOT_BLACK -> context.getString(R.string.black_version_not_black)
    BlackVersions.Reason.NOT_SCREEN -> context.getString(R.string.black_version_not_screen)
    BlackVersions.Reason.NO_BLACK_IN_ZIP -> context.getString(R.string.black_version_no_black)
    BlackVersions.Reason.UNSAFE_ZIP -> context.getString(R.string.black_version_unsafe_zip)
    BlackVersions.Reason.TOO_BIG -> context.getString(R.string.black_version_too_big)
    BlackVersions.Reason.BAD_NAME -> context.getString(R.string.black_version_bad_name)
    BlackVersions.Reason.NAME_TAKEN -> context.getString(R.string.black_version_name_taken)
    null -> context.getString(R.string.black_version_failed, error.message ?: error.javaClass.simpleName)
}

@Composable
private fun KeepGameRow() {
    val context = LocalContext.current
    var keeps by remember { mutableStateOf(SessionPrefs.keepsGame(context)) }
    val label = stringResource(R.string.black_keep_game)
    SettingsRow(label, stringResource(R.string.black_keep_game_hint), sideBySide = true) {
        ToggleSwitch(keeps, label = label, modifier = Modifier.testTag("setting-keep-game")) { keeps = it; SessionPrefs.setKeepsGame(context, it) }
    }
}
