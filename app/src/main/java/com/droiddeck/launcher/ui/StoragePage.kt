package com.droiddeck.launcher.ui

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VideogameAsset
import com.droiddeck.launcher.ui.GlideAlertDialog as AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import com.droiddeck.launcher.files.InAppFilePicker
import com.droiddeck.launcher.session.GameStorage
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.storage.Bucket
import com.droiddeck.launcher.storage.CleanItem
import com.droiddeck.launcher.storage.GameUsage
import com.droiddeck.launcher.storage.StoreGameUsage
import com.droiddeck.launcher.storage.StorageReport
import com.droiddeck.launcher.storage.StorageState
import com.droiddeck.launcher.storage.StorageSummary
import com.droiddeck.launcher.stores.StoreInstallRoot
import java.io.File
import java.text.DateFormat
import java.util.Date
import com.droiddeck.launcher.storage.Leftover
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.black.BlackHost

private val BucketColors = mapOf(
    Bucket.GAMES to Color(0xFF4B9CF5),
    Bucket.GAME_DATA to Color(0xFF8F7CF6),
    Bucket.STORES to Color(0xFFF0B44C),
    Bucket.LINUX to Color(0xFF7D8796),
    Bucket.STEAMROID to Color(0xFF6FD08C),
)
/** Not everyone has these. */
private val OPTIONAL = setOf(Bucket.STORES, Bucket.LINUX)
private val OtherApps = Color(0xFF3A3F48)

private fun gb(bytes: Long) = StorageState.format(bytes)
private const val ONE_MB = 1024L * 1024

/** A game keeps its files busy; nothing announces its end to this screen. */
@Composable
private fun rememberPlaying(): androidx.compose.runtime.State<Boolean> = androidx.compose.runtime.produceState(BlackHost.playing) {
    while (true) {
        value = BlackHost.playing
        kotlinx.coroutines.delay(500)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun StoragePanel(s: FrontEndState, a: FrontEndActions) {
    val ctx = LocalContext.current
    var view by remember { mutableStateOf("overview") }
    var cleanup by remember { mutableStateOf(false) }
    val report = StorageState.report
    val summary = report?.let { remember(it) { StorageSummary.of(it) } } ?: StorageState.saved
    LaunchedEffect(Unit) { StorageState.refresh(ctx) }
    val playing by rememberPlaying()
    LaunchedEffect(playing) { if (!playing) StorageState.refresh(ctx, force = report != null) }
    if (summary == null) {
        Measuring()
        return
    }
    if (cleanup && report != null) CleanUpDialog(report, playing) { cleanup = false }
    val top = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(view) {
        StorageState.lastFreed = null
        StorageState.lastError = null
        runCatching { top.bringIntoView() }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).bringIntoViewRequester(top))
    // Until this run's scan lands, the overview shows the saved summary and an opened section waits under its own header.
    val waiting = SECTIONS[view]?.takeIf { report == null }
    if (waiting != null) {
        SubHeader(stringResource(waiting), null, onBack = { view = "overview" })
        Measuring()
    } else if (report == null) Overview(summary, playing, onCleanUp = { cleanup = true }, onOpen = { view = it })
    else when (view) {
        "games" -> GamesView(report, s, a, playing) { view = "overview" }
        "data" -> GameDataView(report, playing) { view = "overview" }
        "stores" -> StoreGamesView(report, playing) { view = "overview" }
        else -> Overview(summary, playing, onCleanUp = { cleanup = true }, onOpen = { view = it })
    }
}

private val SECTIONS = mapOf(
    "games" to R.string.storage_games, "data" to R.string.storage_game_data,
    "stores" to R.string.black_other_stores,
)

@Composable
private fun Measuring() {
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).card().padding(18.dp),
    ) {
        CircularProgressIndicator(strokeWidth = 3.dp, modifier = Modifier.size(28.dp), color = LocalPalette.current.signal)
        Column {
            Text(stringResource(R.string.storage_measuring), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
            Text(stringResource(R.string.storage_measuring_hint), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DefaultStorageGroup() {
    val ctx = LocalContext.current
    var value by remember { mutableStateOf(SessionPrefs.defaultStorage(ctx)) }
    var open by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val customPath = SessionPrefs.defaultStorageFolder(ctx)
    val customTarget = remember(customPath, revision) { StoreInstallRoot.customTarget(ctx) }
    val detected = remember(customPath, revision) { StoreInstallRoot.detectedExternalTarget(ctx) }
    val customLabel = SessionPrefs.defaultStorageFolderLabel(ctx).ifBlank {
        customPath.takeIf { it.isNotBlank() }?.let { File(it).name }.orEmpty()
    }
    fun warnIfFat32() {
        val target = StoreInstallRoot.externalTarget(ctx) ?: return
        if (GameStorage.isFat32(target.root.path)) Toast.makeText(ctx, R.string.main_storage_fat32, Toast.LENGTH_LONG).show()
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val path = InAppFilePicker.pickedPath(result.data) ?: return@rememberLauncherForActivityResult
        val problem = StoreInstallRoot.prepareDefaultFolder(ctx, File(path))
        if (problem != null) {
            Toast.makeText(ctx, ctx.getString(R.string.main_storage_not_usable, problem), Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        SessionPrefs.setDefaultStorageFolder(ctx, path, StoreInstallRoot.folderLabel(ctx, File(path)))
        SessionPrefs.setDefaultStorage(ctx, SessionPrefs.DEFAULT_STORAGE_EXTERNAL)
        value = SessionPrefs.DEFAULT_STORAGE_EXTERNAL
        revision++
        open = false
        warnIfFat32()
    }
    fun chooseFolder() {
        open = false
        val initial = customPath.takeIf { it.isNotBlank() && File(it).isDirectory }
            ?: detected?.root?.parentFile?.takeIf { it.isDirectory }?.absolutePath
        pickFolder.launch(InAppFilePicker.buildDirIntent(ctx, ctx.getString(R.string.storage_default_choose_folder), initial))
    }
    val title = stringResource(R.string.storage_default_title)
    val chip = when (value) {
        SessionPrefs.DEFAULT_STORAGE_INTERNAL -> stringResource(R.string.storage_default_internal)
        SessionPrefs.DEFAULT_STORAGE_EXTERNAL -> when {
            customPath.isNotBlank() -> customTarget?.label
                ?: "$customLabel · ${stringResource(R.string.storage_default_folder_missing)}"
            detected != null -> detected.label
            else -> stringResource(R.string.storage_default_external)
        }
        else -> stringResource(R.string.storage_default_ask)
    }
    fun pick(next: String) {
        SessionPrefs.setDefaultStorage(ctx, next)
        value = next
        open = false
    }
    SettingsGroup(stringResource(R.string.storage_default_group)) {
        SettingsRow(label = title, hint = stringResource(R.string.storage_default_hint)) {
            Box {
                ValueChip(chip, open, modifier = Modifier.testTag("setting-default-storage")) { open = !open }
                AnchoredMenu(
                    open, onDismiss = { open = false }, title = title,
                    note = stringResource(R.string.storage_default_note),
                ) { firstItemFocus ->
                    MenuItem(
                        stringResource(R.string.storage_default_ask), value == SessionPrefs.DEFAULT_STORAGE_ASK,
                        detail = stringResource(R.string.storage_default_ask_detail),
                        focusRequester = firstItemFocus,
                    ) { pick(SessionPrefs.DEFAULT_STORAGE_ASK) }
                    MenuItem(
                        stringResource(R.string.storage_default_internal), value == SessionPrefs.DEFAULT_STORAGE_INTERNAL,
                    ) { pick(SessionPrefs.DEFAULT_STORAGE_INTERNAL) }
                    if (detected == null && customPath.isBlank()) {
                        MenuItem(
                            stringResource(R.string.storage_default_external), value == SessionPrefs.DEFAULT_STORAGE_EXTERNAL,
                            detail = stringResource(R.string.storage_default_choose_folder_detail),
                        ) { chooseFolder() }
                    } else {
                        if (detected != null) {
                            MenuItem(
                                stringResource(R.string.storage_default_external),
                                value == SessionPrefs.DEFAULT_STORAGE_EXTERNAL && customPath.isBlank(),
                                detail = detected.let { target ->
                                    val free = target.freeBytes
                                    if (free >= 0) stringResource(R.string.storage_default_external_detail, target.label, gb(free))
                                    else target.label
                                },
                            ) {
                                SessionPrefs.clearDefaultStorageFolder(ctx)
                                pick(SessionPrefs.DEFAULT_STORAGE_EXTERNAL)
                                revision++
                                warnIfFat32()
                            }
                        }
                        if (customPath.isNotBlank()) {
                            MenuItem(
                                stringResource(R.string.storage_default_folder, customLabel),
                                value == SessionPrefs.DEFAULT_STORAGE_EXTERNAL,
                                detail = customTarget?.let { target ->
                                    val free = target.freeBytes
                                    if (free >= 0) stringResource(R.string.storage_default_folder_free, gb(free))
                                    else stringResource(R.string.storage_default_folder_missing)
                                } ?: stringResource(R.string.storage_default_folder_missing),
                            ) {
                                if (customTarget != null) {
                                    pick(SessionPrefs.DEFAULT_STORAGE_EXTERNAL)
                                    warnIfFat32()
                                } else chooseFolder()
                            }
                        }
                        MenuItem(
                            stringResource(R.string.storage_default_choose_folder), checked = false,
                            detail = stringResource(R.string.storage_default_choose_folder_detail),
                        ) { chooseFolder() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Overview(report: StorageSummary, playing: Boolean, onCleanUp: () -> Unit, onOpen: (String) -> Unit) {
    val narrowPane = LocalNarrowPane.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = !narrowPane && maxWidth >= WIDE_OVERVIEW
        Column { OverviewContent(report, playing, wide, onCleanUp, onOpen) }
    }
}

private val WIDE_OVERVIEW = 700.dp
private val NARROW_ROW = 640.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverviewContent(report: StorageSummary, playing: Boolean, wide: Boolean, onCleanUp: () -> Unit, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val used = report.total - report.free
    val safe = report.safe
    val low = report.free < StorageState.LOW_SPACE_BYTES
    ActionStatus()
    val summary = Modifier.fillMaxWidth().padding(top = 8.dp).card()
        .padding(horizontal = 18.dp, vertical = 14.dp)
    val usage: @Composable (Modifier) -> Unit = { m -> Column(m) {
            FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.storage_internal), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.onBackground)
                Text(stringResource(R.string.storage_used_of, gb(used), gb(report.total)), fontSize = 15.sp, color = colors.onSurfaceVariant)
                Pill(stringResource(R.string.storage_free, gb(report.free)), if (low) AttentionAmber else pal.good)
            }
            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(report.at))
            Text(
                stringResource(R.string.storage_droiddeck_uses, gb(report.used), time) +
                    if (StorageState.scanning) " · " + stringResource(R.string.storage_rescanning) else "",
                fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
            )
            UsageBar(report, Modifier.padding(top = 12.dp, bottom = 10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Bucket.entries.filter { it !in OPTIONAL || report.buckets.getValue(it) > 0 }.forEach { Legend(BucketColors.getValue(it), bucketLabel(it)) }
                Legend(OtherApps, stringResource(R.string.storage_other_apps))
            }
        } }
    val freeable: @Composable (Modifier) -> Unit = { m -> Column(m) {
        Text(stringResource(R.string.storage_safe_now), fontSize = 13.sp, color = colors.onSurfaceVariant)
        Text(gb(safe), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = if (safe > 0) pal.good else colors.onBackground)
        Text(stringResource(R.string.black_safe_hint), fontSize = 12.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp))
        PrimaryButton(stringResource(R.string.storage_clean_up), enabled = !playing && !StorageState.busy && StorageState.report != null, compact = true, onClick = onCleanUp)
    } }
    if (wide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp), modifier = summary) {
        usage(Modifier.weight(1f))
        Box(Modifier.width(1.dp).height(120.dp).background(pal.line))
        freeable(Modifier.widthIn(min = 170.dp, max = 210.dp))
    } else Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = summary) {
        usage(Modifier.fillMaxWidth())
        Box(Modifier.fillMaxWidth().height(1.dp).background(pal.line))
        freeable(Modifier.fillMaxWidth())
    }
    if (playing) {
        Spacer(Modifier.height(8.dp))
        Note(stringResource(R.string.black_storage_playing))
    }
    DefaultStorageGroup()
    GroupTitle(stringResource(R.string.storage_where))
    val tiles = listOfNotNull<@Composable (Modifier) -> Unit>(
        { m ->
            BucketCard(Bucket.GAMES, Icons.Outlined.VideogameAsset, stringResource(R.string.storage_games),
                pluralStringResource(R.plurals.storage_games_installed, report.games, report.games) +
                    (if (report.gamesOnSd > 0) " · " + pluralStringResource(R.plurals.storage_games_on_sd, report.gamesOnSd, report.gamesOnSd) else "") +
                    (if (report.gamesShared > 0) " · " + stringResource(R.string.storage_games_shared, report.gamesShared) else ""),
                report.buckets.getValue(Bucket.GAMES), m) { onOpen("games") }
        },
        { m ->
            BucketCard(Bucket.GAME_DATA, Icons.Outlined.SaveAlt, stringResource(R.string.storage_game_data),
                stringResource(R.string.black_storage_data_hint, gb(report.saves), gb(report.workshop), gb(report.shaders)),
                report.buckets.getValue(Bucket.GAME_DATA), m) { onOpen("data") }
        },
        if (report.buckets.getValue(Bucket.STORES) == 0L) null else { m ->
            BucketCard(Bucket.STORES, Icons.Outlined.ShoppingBag, stringResource(R.string.black_other_stores),
                pluralStringResource(R.plurals.storage_games_installed, report.storeGames, report.storeGames),
                report.buckets.getValue(Bucket.STORES), m) { onOpen("stores") }
        },
        if (report.buckets.getValue(Bucket.LINUX) == 0L) null else { m ->
            BucketCard(Bucket.LINUX, Icons.Outlined.Storage, stringResource(R.string.black_old_linux),
                stringResource(R.string.black_old_linux_hint), report.buckets.getValue(Bucket.LINUX), m)
        },
        { m ->
            BucketCard(Bucket.STEAMROID, Icons.Outlined.Folder, stringResource(R.string.storage_app_data),
                stringResource(R.string.black_storage_app_hint, gb(report.logBytes)), report.buckets.getValue(Bucket.STEAMROID), m)
        },
    )
    val columns = if (wide) 2 else 1
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                row.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun bucketLabel(bucket: Bucket) = stringResource(when (bucket) {
    Bucket.GAMES -> R.string.storage_legend_games
    Bucket.GAME_DATA -> R.string.storage_legend_data
    Bucket.STORES -> R.string.storage_legend_stores
    Bucket.LINUX -> R.string.black_old_linux
    Bucket.STEAMROID -> R.string.storage_legend_app
})

@Composable
private fun UsageBar(report: StorageSummary, modifier: Modifier) {
    val total = report.total.coerceAtLeast(1).toFloat()
    val other = (report.total - report.free - report.used).coerceAtLeast(0)
    Row(modifier.fillMaxWidth().height(14.dp).clip(Shape12).background(Color(0xFF0A0C0F))) {
        Bucket.entries.forEach { b ->
            val v = report.buckets.getValue(b)
            if (v > 0) Box(Modifier.weight(v / total).fillMaxHeight().background(BucketColors.getValue(b)))
        }
        if (other > 0) Box(Modifier.weight(other / total).fillMaxHeight().background(OtherApps))
        if (report.free > 0) Spacer(Modifier.weight(report.free / total))
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Pill(text: String, color: Color) {
    Text(
        text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1,
        modifier = Modifier.clip(Shape12).background(color.copy(alpha = 0.16f)).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun BucketCard(
    bucket: Bucket, icon: ImageVector, title: String, detail: String, bytes: Long, modifier: Modifier,
    onClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src) && onClick != null
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, Motion.sp(0.5f, Spring.StiffnessMedium), label = "bucketScale")
    val tint = BucketColors.getValue(bucket)
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier.paneItem("storage:${bucket.name}")
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(Shape12)
            .background(colors.surface).then(if (hot) Modifier.background(pal.signal.copy(alpha = 0.10f)) else Modifier)
            .glideBorder(hot, Shape12, pal.focus, Color.Transparent)
            .then(if (onClick != null) Modifier.hoverable(src)
                .clickable(interactionSource = src, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
                .controllerConfirm(onClick = onClick) else Modifier.hoverable(src))
            .heightIn(min = 64.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp).clip(RoundedCornerShape(4.dp)).background(tint)) {
            Icon(icon, contentDescription = null, tint = Color(0xFF0B0D10), modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 12.5.sp, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(gb(bytes), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground)
        when {
            onClick != null -> Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = if (hot) pal.signal else colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
            else -> Spacer(Modifier.width(16.dp))
        }
    }
}

@Composable
private fun Modifier.storageDialogWidth(): Modifier {
    val screen = LocalConfiguration.current.screenWidthDp.dp
    return width(maxOf(screen * 0.62f, minOf(420.dp, screen - 32.dp)).coerceAtMost(760.dp))
}

@Composable
private fun CleanUpDialog(report: StorageReport, playing: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val available = CleanItem.entries.filter { StorageState.bytes(report, it) > 0 }
    var picked by remember { mutableStateOf(available.filter { it in StorageState.safe(report) }.toSet()) }
    val total = picked.sumOf { StorageState.bytes(report, it) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    AlertDialog(
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.storageDialogWidth(),
        onDismissRequest = { if (!StorageState.cleaning) onDismiss() },
        title = { Text(stringResource(R.string.storage_clean_up_title)) },
        text = {
            Column(Modifier.pageScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.storage_clean_up_lede), fontSize = 13.sp, color = colors.onSurfaceVariant)
                if (available.isEmpty()) Text(stringResource(R.string.storage_nothing_to_clean), fontSize = 14.sp, color = colors.onBackground)
                available.forEachIndexed { i, item ->
                    val on = item in picked
                    CleanRow(
                        item, report, on, if (i == 0) Modifier.focusRequester(first) else Modifier,
                    ) { picked = if (on) picked - item else picked + item }
                }
                Text(
                    stringResource(R.string.storage_selected, gb(total), gb(report.free), gb(report.free + total)),
                    fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
                if (StorageState.cleaning) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp), color = pal.signal)
                    Text(stringResource(R.string.storage_cleaning), fontSize = 13.sp, color = colors.onBackground)
                }
            }
        },
        confirmButton = {
            DialogButton(stringResource(R.string.storage_free_button, gb(total)), "dialog-confirm", enabled = picked.isNotEmpty() && !playing && !StorageState.busy) {
                StorageState.clean(ctx, picked) { onDismiss() }
            }
        },
        dismissButton = {
            DialogButton(stringResource(R.string.common_cancel), "dialog-cancel") { if (!StorageState.cleaning) onDismiss() }
        },
    )
}

@Composable
private fun CleanRow(item: CleanItem, report: StorageReport, on: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val holds = item == CleanItem.OLD_LINUX && report.linuxHoldsGames
    val (title, detail) = when (item) {
        CleanItem.LOGS -> stringResource(R.string.black_old_logs) to stringResource(R.string.black_logs_detail)
        CleanItem.SHADERS -> stringResource(R.string.storage_bulk_shaders) to stringResource(R.string.storage_item_shaders_detail)
        CleanItem.OLD_LINUX -> stringResource(R.string.black_old_linux) to
            stringResource(if (holds) R.string.black_old_linux_holds else R.string.black_old_linux_detail)
    }
    ToggleRow(
        title, detail, StorageState.bytes(report, item), on, modifier,
        when {
            holds -> stringResource(R.string.storage_tag_saves) to AttentionAmber
            item == CleanItem.SHADERS -> stringResource(R.string.storage_tag_stutter) to AttentionAmber
            item == CleanItem.OLD_LINUX -> stringResource(R.string.storage_tag_unused) to pal.good
            else -> stringResource(R.string.storage_tag_safe) to pal.good
        },
        onToggle,
    )
}

@Composable
private fun ToggleRow(title: String, detail: String, bytes: Long, on: Boolean, modifier: Modifier, pill: Pair<String, Color>, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    val hot = src.collectIsFocusedAsState().value || src.collectIsHoveredAsState().value
    val shape = RoundedCornerShape(4.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxWidth().clip(shape)
            .background(if (hot) pal.signal.copy(alpha = 0.10f) else colors.surfaceVariant.copy(alpha = 0.5f))
            .glideBorder(hot, shape, pal.focus, pal.line)
            .hoverable(src).clickable(interactionSource = src, indication = LocalIndication.current, role = Role.Checkbox, onClick = onToggle)
            .controllerConfirm(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        CheckMark(on, if (on) pal.signal else colors.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Pill(pill.first, pill.second)
            }
            Text(detail, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(gb(bytes), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground)
    }
}

@Composable
private fun SubHeader(title: String, detail: String?, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp).controllerBack(onBack),
    ) {
        BackLink(stringResource(R.string.storage_back), compact = true, onClick = onBack)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun GamesView(report: StorageReport, s: FrontEndState, a: FrontEndActions, playing: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    var sort by rememberSaveable { mutableStateOf(0) }
    var confirm by remember { mutableStateOf<GameUsage?>(null) }
    fun installed(g: GameUsage) = s.steamGames.firstOrNull { it.appId == g.appId && Library.fromSteamClient(it) }
    val games = when (sort) {
        1 -> report.games.sortedBy { if (it.lastPlayed == 0L) Long.MIN_VALUE else it.lastPlayed }
        2 -> report.games.filter { !it.internal }
        else -> report.games
    }
    val max = report.games.maxOfOrNull { it.total }?.coerceAtLeast(1) ?: 1
    val measured = gb(report.games.sumOf { it.total }) + if (report.games.all { it.sized }) "" else "+"
    SubHeader(stringResource(R.string.storage_games), stringResource(R.string.storage_games_with_data, measured), onBack) {
        ChoiceChip(rememberMenuHost(), "storage-sort", stringResource(R.string.stores_sort),
            listOf(0 to stringResource(R.string.storage_sort_largest), 1 to stringResource(R.string.storage_sort_least_played), 2 to stringResource(R.string.storage_sort_sd)), sort) { sort = it }
    }
    if (playing) { Note(stringResource(R.string.black_storage_playing)); Spacer(Modifier.height(8.dp)) }
    ActionStatus()
    Column(Modifier.fillMaxWidth().card()) {
        if (games.isEmpty()) Text(stringResource(R.string.storage_no_games), fontSize = 14.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        games.forEachIndexed { i, g ->
            BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow = maxWidth < NARROW_ROW
            Row(
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Box(Modifier.size(42.dp).clip(Shape12).background(artBrush(hueOf(g.name)))) {
                    if (g.art != null) AsyncImage(model = g.art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(42.dp))
                }
                Column(Modifier.weight(1.3f)) {
                    Text(g.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            stringResource(R.string.storage_game_parts, gameSize(g), gb(g.data)).takeIf { narrow },
                            g.library.takeIf { !g.internal },
                            stringResource(R.string.storage_compressed).takeIf { g.packed },
                            if (g.lastPlayed > 0) stringResource(R.string.storage_played, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(g.lastPlayed * 1000))) else stringResource(R.string.storage_never_played),
                        ).joinToString(" · "),
                        fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = if (narrow) 2 else 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!narrow) Column(Modifier.weight(1f)) {
                    Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF0A0C0F))) {
                        listOf(g.game to BucketColors.getValue(Bucket.GAMES), g.saves to BucketColors.getValue(Bucket.GAME_DATA), g.workshop.coerceAtLeast(0) to Color(0xFFC5B8FF))
                            .forEach { (v, c) -> if (v > 0) Box(Modifier.weight(v.toFloat() / max).fillMaxHeight().background(c)) }
                        val rest = max - g.total
                        if (rest > 0) Spacer(Modifier.weight(rest.toFloat() / max))
                    }
                    Text(
                        stringResource(R.string.storage_game_parts, gameSize(g), gb(g.data)),
                        fontSize = 11.5.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp), maxLines = 2,
                    )
                }
                Text(if (g.sized) gb(g.total) else "…", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground, modifier = Modifier.widthIn(min = 72.dp))
                val packAction = @Composable {
                    SecondaryButton(
                        stringResource(if (g.packed) R.string.storage_uncompress else R.string.storage_compress), compact = true,
                        enabled = !playing && !StorageState.busy && g.gameDir != null && g.sized,
                        modifier = Modifier.widthIn(min = 104.dp),
                    ) { if (g.packed) StorageState.unpackGame(ctx, g) else StorageState.packGame(ctx, g) }
                }
                val uninstall = @Composable {
                    SecondaryButton(stringResource(R.string.storage_uninstall), compact = true, enabled = !playing && installed(g) != null) { confirm = g }
                }
                val packable = g.packed || StorageState.canPack(g)
                if (narrow) Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) { if (packable) packAction(); uninstall() }
                else { if (packable) packAction() else Spacer(Modifier.width(104.dp)); uninstall() }
            }
            }
            if (i < games.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(pal.line))
        }
    }
    confirm?.let { g ->
        ConfirmDialog(
            stringResource(R.string.storage_uninstall_title, g.name), stringResource(R.string.games_uninstall_body), stringResource(R.string.storage_uninstall),
            onConfirm = { installed(g)?.let(a.onGameRemoved) }, onDismiss = { confirm = null },
        )
    }
}

private fun gameSize(g: GameUsage): String = if (g.sized) gb(g.game) else "…"

@Composable
private fun ActionStatus() {
    val pal = LocalPalette.current
    val colors = MaterialTheme.colorScheme
    when {
        StorageState.cleaning -> Row(
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).card().padding(12.dp),
        ) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp), color = pal.signal)
            Text(StorageState.progress ?: stringResource(R.string.storage_cleaning), fontSize = 13.sp, color = colors.onBackground)
        }
        StorageState.lastError != null -> { Note(stringResource(R.string.storage_failed, StorageState.lastError ?: "")); Spacer(Modifier.height(8.dp)) }
        StorageState.lastFreed != null -> { Note(stringResource(R.string.storage_freed, gb(StorageState.lastFreed ?: 0))); Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun ListCard(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    Column(Modifier.fillMaxWidth().card()) { content() }
}

@Composable
private fun ItemRow(
    title: String, detail: String?, bytes: Long, last: Boolean, pill: (@Composable () -> Unit)? = null,
    selected: Boolean? = null, onSelect: () -> Unit = {}, selectable: Boolean = true,
    stack: Boolean = pill != null, action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tight = maxWidth < NARROW_ROW
        val narrow = tight && stack
        val size = @Composable {
            Text(if (bytes < 0) "…" else gb(bytes), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground,
                modifier = if (narrow) Modifier else Modifier.widthIn(min = 70.dp))
        }
        Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (selected != null) SelectBox(selected, selectable, onSelect)
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground, maxLines = if (narrow) 2 else 1, overflow = TextOverflow.Ellipsis)
                    if (detail != null) Text(detail, fontSize = 12.5.sp, color = colors.onSurfaceVariant, maxLines = if (tight) 2 else 1, overflow = TextOverflow.Ellipsis)
                }
                if (narrow) size() else {
                    pill?.invoke()
                    size()
                    action?.invoke()
                }
            }
            if (narrow) Row(
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                modifier = Modifier.fillMaxWidth(),
            ) {
                pill?.invoke()
                action?.invoke()
            }
        }
    }
    if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(pal.line))
}

@Composable
private fun SelectBox(on: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    val hot = enabled && (src.collectIsFocusedAsState().value || src.collectIsHoveredAsState().value)
    val edge = when {
        on || hot -> pal.signal
        enabled -> colors.onSurfaceVariant
        else -> colors.onSurfaceVariant.copy(alpha = 0.35f)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(4.dp))
            .background(if (hot) pal.signal.copy(alpha = 0.12f) else Color.Transparent)
            .then(if (enabled) Modifier.hoverable(src)
                .clickable(interactionSource = src, indication = LocalIndication.current, role = Role.Checkbox, onClick = onToggle)
                .controllerConfirm(onClick = onToggle) else Modifier),
    ) {
        CheckMark(on, edge)
    }
}

@Composable
private fun CheckMark(on: Boolean, edge: Color) = Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier.size(22.dp).clip(Shape12).background(if (on) LocalPalette.current.signal else Color.Transparent).border(2.dp, edge, Shape12),
) { if (on) Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp)) }

/** What the games keep apart from their files, those that are gone included. */
@Composable
private fun GameDataView(report: StorageReport, playing: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val busy = playing || StorageState.busy
    var confirm by remember { mutableStateOf<Leftover?>(null) }
    val games = report.games.filter { it.data >= ONE_MB || !it.sized }.sortedByDescending { it.data }
    val leftovers = report.leftovers
    SubHeader(stringResource(R.string.storage_game_data), stringResource(R.string.black_storage_data_hint, gb(report.saves), gb(report.workshop), gb(report.shaders)), onBack)
    ActionStatus()
    if (playing) { Note(stringResource(R.string.black_storage_playing)); Spacer(Modifier.height(4.dp)) }
    ListCard {
        ItemRow(
            stringResource(R.string.storage_bulk_shaders), stringResource(R.string.storage_item_shaders_detail), report.shaders, last = true,
            action = {
                SecondaryButton(stringResource(R.string.storage_clear), compact = true, enabled = !busy && report.shaders >= ONE_MB) {
                    StorageState.clean(ctx, setOf(CleanItem.SHADERS)) { }
                }
            },
        )
    }
    GroupTitle(stringResource(R.string.storage_data_installed), gb(games.sumOf { it.data }) + if (games.all { it.sized }) "" else "+")
    ListCard {
        if (games.isEmpty()) Text(stringResource(R.string.storage_no_games), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        games.forEachIndexed { i, g ->
            ItemRow(g.name, stringResource(R.string.black_storage_game_data, gb(g.saves), if (g.sized) gb(g.workshop) else "…"), if (g.sized) g.data else -1, i == games.lastIndex)
        }
    }
    if (leftovers == null) {
        GroupTitle(stringResource(R.string.storage_data_leftovers))
        Note(stringResource(R.string.black_leftovers_unchecked))
    } else if (leftovers.isNotEmpty()) {
        GroupTitle(stringResource(R.string.storage_data_leftovers), gb(leftovers.sumOf { it.bytes }))
        ListCard {
            leftovers.forEachIndexed { i, l ->
                ItemRow(
                    leftoverName(l), stringResource(R.string.black_leftover_detail), l.bytes, i == leftovers.lastIndex,
                    pill = { Pill(stringResource(R.string.storage_tag_saves), AttentionAmber) },
                    action = { SecondaryButton(stringResource(R.string.storage_remove), compact = true, enabled = !busy) { confirm = l } },
                )
            }
        }
    }
    confirm?.let { l ->
        ConfirmDialog(
            stringResource(R.string.storage_remove_title, leftoverName(l)),
            stringResource(R.string.black_leftover_confirm, gb(l.bytes)), stringResource(R.string.storage_remove),
            onConfirm = { StorageState.removeLeftover(ctx, l) }, onDismiss = { confirm = null },
        )
    }
}

@Composable
private fun leftoverName(l: Leftover): String = l.name ?: stringResource(
    if (l.app.toIntOrNull() == null) R.string.storage_shortcut_app else R.string.black_storage_app, l.app,
)

@Composable
private fun StoreGamesView(report: StorageReport, playing: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val uninstalling = com.droiddeck.launcher.stores.StoresState.uninstalling
    val busy = playing || StorageState.busy || uninstalling.isNotEmpty()
    var confirm by remember { mutableStateOf<List<StoreGameUsage>>(emptyList()) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val games = report.storeGames
    val chosen = games.filter { it.game.folder.path in picked && !com.droiddeck.launcher.stores.download.DownloadQueue.isActive(it.game.key) }
    SubHeader(stringResource(R.string.black_other_stores),
        pluralStringResource(R.plurals.storage_games_installed, games.size, games.size) + " · " + gb(games.sumOf { StorageState.storeBytes(it).coerceAtLeast(0) }), onBack) {
        if (chosen.isNotEmpty()) PrimaryButton(stringResource(R.string.storage_uninstall_selected, gb(chosen.sumOf { StorageState.storeBytes(it).coerceAtLeast(0) })), compact = true, enabled = !busy) { confirm = chosen }
    }
    ActionStatus()
    if (playing) { Note(stringResource(R.string.black_storage_playing)); Spacer(Modifier.height(4.dp)) }
    ListCard {
        if (games.isEmpty()) Text(stringResource(R.string.storage_no_games), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        games.forEachIndexed { i, g ->
            val removing = g.game.key in uninstalling
            val downloading = com.droiddeck.launcher.stores.download.DownloadQueue.isActive(g.game.key)
            val key = g.game.folder.path
            ItemRow(
                g.game.sidecar.title,
                if (g.internal) g.game.sidecar.store.label else g.game.sidecar.store.label + " · " + stringResource(R.string.fm_drive_sd),
                StorageState.storeBytes(g), i == games.lastIndex,
                selected = key in picked && !downloading, selectable = !busy && !downloading, onSelect = { picked = if (key in picked) picked - key else picked + key },
                action = {
                    SecondaryButton(stringResource(if (removing) R.string.stores_uninstalling else R.string.storage_uninstall), compact = true,
                        enabled = !busy && !downloading) { confirm = listOf(g) }
                },
            )
        }
    }
    if (confirm.isNotEmpty()) {
        val list = confirm
        val total = gb(list.sumOf { StorageState.storeBytes(it).coerceAtLeast(0) })
        ConfirmDialog(
            if (list.size == 1) stringResource(R.string.stores_uninstall_title, list[0].game.sidecar.title) else stringResource(R.string.storage_uninstall_selected, total),
            (if (list.size == 1) "" else list.joinToString("\n") { "• " + it.game.sidecar.title } + "\n\n") + stringResource(R.string.games_uninstall_body),
            stringResource(R.string.storage_uninstall),
            onConfirm = { StorageState.uninstallStoreGames(ctx, list); picked = emptySet() }, onDismiss = { confirm = emptyList() },
        )
    }
}
