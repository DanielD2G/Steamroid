package com.droiddeck.launcher.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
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
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import com.droiddeck.launcher.stores.CatalogItem
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.download.DownloadEntry
import com.droiddeck.launcher.stores.download.DownloadPace
import com.droiddeck.launcher.stores.download.DownloadQueue
import com.droiddeck.launcher.stores.download.DownloadState
import com.droiddeck.launcher.stores.formatBytes
import com.droiddeck.launcher.stores.formatSpeed
import com.droiddeck.launcher.stores.steam.SteamStore

/** Games half on the disk that nothing is downloading. A folder no game of the library matches is not one. */
internal fun interruptedDownloads(): List<CatalogItem> {
    val queued = StoresState.downloads.mapTo(HashSet()) { it.key }
    return StoresState.unfinished.mapNotNull { u ->
        StoresState.library[u.store]?.firstOrNull {
            u.id == it.id || (u.id == null && u.folder.name == com.droiddeck.launcher.stores.StoreInstallRoot.folderName(it.title, it.id))
        }
    }.filter { "${it.store.id}:${it.id}" !in queued }.distinctBy { "${it.store.id}:${it.id}" }
}

/** What the Downloads page puts first: what downloads now, or what would go on if asked. */
internal fun leadDownload(entries: List<DownloadEntry>): DownloadEntry? = inOrder(entries).firstOrNull { it.state == DownloadState.RUNNING || it.state == DownloadState.PAUSED } ?: inOrder(entries).firstOrNull()

private fun inOrder(entries: List<DownloadEntry>): List<DownloadEntry> = entries.filter { it.isActive }
    .sortedWith(compareBy({ when (it.state) { DownloadState.RUNNING -> 0; DownloadState.PAUSED -> 1; else -> 2 } }, { it.queuePosition }))

private fun pageOf(d: DownloadEntry): String = "app:${d.key}"

/** The download under way over its game's art, then what waits, what stopped, what has an update and what is done. */
@Composable
internal fun DownloadQueueView(s: FrontEndState, a: FrontEndActions, side: Dp, top: Dp) {
    val ctx = LocalContext.current
    val entries = StoresState.downloads
    val lead = leadDownload(entries)
    val (beside, next) = inOrder(entries).filter { it.key != lead?.key }.partition { it.state == DownloadState.RUNNING }
    val failed = entries.filter { it.state == DownloadState.FAILED }
    val done = entries.filter { it.state == DownloadState.INSTALLED }
    val missing = StoresState.unfinished.map { it.store }.filter { StoresState.library[it] == null }.toSet()
    LaunchedEffect(missing) { missing.forEach { StoresState.backend(it)?.syncLibrary(ctx, false) } }
    val interrupted = interruptedDownloads()
    val updates = s.steamGames.filter { hasUpdate(it, s) && entries.none { d -> (d.isActive || d.state == DownloadState.FAILED) && d.key == steamDownloadKey(it) } }
    // The controller starts on what can be done about the first thing here.
    val start = (listOfNotNull(lead) + beside + next).firstOrNull { it.interruptible }?.key ?: failed.firstOrNull()?.key ?: interrupted.firstOrNull()?.key
        ?: updates.firstOrNull()?.gameIdString ?: done.firstOrNull()?.key
    val entry: @Composable (String) -> Modifier = { if (it == start) Modifier.paneEntry() else Modifier }
    val transfer: @Composable (DownloadEntry) -> Unit = { row ->
        val d = StoresState.download(row.key) ?: row
        DownloadRow(d.name, d.cover, d.id, rowDetail(d), pageOf(d), moving = d) {
            if (d.interruptible) CancelAction(d.name, "cancel:${d.key}") { DownloadQueue.cancel(ctx, d.key) }
            PauseAction(d, "pause:${d.key}", entry(d.key))
        }
    }
    Column(Modifier.fillMaxWidth()) {
        AnimatedContent(lead?.key, transitionSpec = { fadeIn(Motion.tw(320)).togetherWith(fadeOut(Motion.tw(200))).using(SizeTransform(clip = false) { _, _ -> Motion.tw(320) }) }, label = "leadDownload") { key ->
            val d = key?.let { StoresState.download(it) ?: entries.firstOrNull { e -> e.key == it } }
            if (d != null) LeadDownload(d, side, top, if (start == null) Modifier.paneEntry() else Modifier, entry(d.key)) else Box(Modifier.fillMaxWidth().padding(top = top))
        }
        Column(Modifier.padding(horizontal = side)) {
            if (beside.isNotEmpty()) Box(Modifier.height(12.dp))
            QueueRows(beside, { it.key }, transfer)
            QueueTitle(stringResource(R.string.downloads_up_next), next.size)
            if (next.isEmpty()) QueueEmpty(alone = start == null && lead == null)
            QueueRows(next, { it.key }, transfer)
            if (failed.isNotEmpty() || interrupted.isNotEmpty()) QueueTitle(stringResource(R.string.downloads_stopped), failed.size + interrupted.size)
            QueueRows(failed, { it.key }) { d ->
                DownloadRow(d.name, d.cover, d.id, rowDetail(d), pageOf(d), warn = true) {
                    CancelAction(d.name, "clear:${d.key}") { DownloadQueue.clear(ctx, d.key) }
                    IconAction(Icons.Filled.PlayArrow, stringResource(R.string.stores_dl_resume), "retry:${d.key}", entry(d.key)) { DownloadQueue.retry(ctx, d.key) }
                }
            }
            QueueRows(interrupted, { it.key }) { item ->
                DownloadRow(item.title, item.imageUrl ?: item.tallImageUrl, item.id, stringResource(R.string.stores_dl_interrupted), GameRef.key(item), warn = true) {
                    CancelAction(item.title, "clear:${item.key}") { StoresState.clearUnfinished(ctx, item) }
                    IconAction(Icons.Filled.PlayArrow, stringResource(R.string.stores_dl_resume), "retry:${item.key}", entry(item.key)) { StoresState.requestInstall(ctx, item) }
                }
            }
            if (updates.isNotEmpty()) QueueTitle(stringResource(R.string.downloads_updates), updates.size)
            QueueRows(updates, { it.gameIdString }) { game ->
                DownloadRow(game.name, null, game.appId.toString(), null, GameRef.key(game)) {
                    IconAction(Icons.Filled.Download, stringResource(R.string.common_update), "update:${game.gameIdString}", entry(game.gameIdString)) { SteamStore.update(ctx, game.appId) }
                }
            }
            if (done.isNotEmpty()) QueueTitle(stringResource(R.string.downloads_done), done.size) {
                CompositionLocalProvider(LocalGameButtons provides true) {
                    SecondaryButton(stringResource(R.string.stores_dl_clear_all), modifier = Modifier.testTag("downloads-clear")) { DownloadQueue.dismissFinished() }
                }
            }
            QueueRows(done, { it.key }) { d ->
                DownloadRow(d.name, d.cover, d.id, rowDetail(d), pageOf(d)) {
                    IconAction(Icons.Filled.PlayArrow, stringResource(R.string.stores_play), "play:${d.key}", entry(d.key)) { launchStoreGame(d.store, d.id, s, a) }
                }
            }
        }
    }
}

/** Nothing waits. When there is nothing else on the page either, the way to something to download. */
@Composable
private fun QueueEmpty(alone: Boolean) = Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    val show = LocalShowSection.current
    Text(stringResource(R.string.downloads_queue_empty), fontSize = 15.sp, color = DeckColors.dim, modifier = Modifier.testTag("downloads-queue-empty"))
    if (alone) SecondaryButton(stringResource(R.string.deck_see_available), compact = true, modifier = Modifier.paneEntry().testTag("downloads-library")) { LibraryView.showAll(); show(DeckNav.LIBRARY) }
}

/** How much of it is here, or only how much it is while nothing or everything is. */
@Composable
internal fun downloadAmount(d: DownloadEntry): String? = when {
    d.bytesTotal <= 0 -> null
    d.bytesDone in 1 until d.bytesTotal -> stringResource(R.string.stores_dl_amount, formatBytes(d.bytesDone), formatBytes(d.bytesTotal))
    else -> formatBytes(d.bytesTotal)
}

/** What the heading over a row does not say already. */
@Composable
private fun rowDetail(d: DownloadEntry): String? = when (d.state) {
    DownloadState.FAILED -> if (!d.error.isNullOrBlank()) stringResource(R.string.stores_dl_failed_reason, d.error)
        else if (d.bytesDone > 0) stringResource(R.string.stores_dl_failed_kept, formatBytes(d.bytesDone)) else stringResource(R.string.stores_dl_failed)
    DownloadState.RUNNING -> listOf(downloadLabel(d), formatSpeed(d.speedBps)).filter { it.isNotEmpty() }.joinToString(" · ")
    DownloadState.PAUSED -> listOfNotNull(downloadLabel(d), downloadAmount(d)).joinToString(" · ")
    else -> downloadAmount(d)
}

@Composable
private fun <T> QueueRows(items: List<T>, key: (T) -> Any, row: @Composable (T) -> Unit) = AnimatedRows(
    items, key = key,
    enter = { i, later -> val wait = if (later) 0 else 50 * i.coerceAtMost(5); expandVertically(Motion.tw(280, wait), expandFrom = Alignment.Top) + fadeIn(Motion.tw(260, wait + 40)) },
    exit = { _, _, _ -> fadeOut(Motion.tw(160)) + shrinkVertically(Motion.tw(260, 60)) },
) { item, _ -> row(item) }

/** A heading with how many there are, and a line to the end of the page. */
@Composable
private fun QueueTitle(title: String, count: Int, action: (@Composable () -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp).heightIn(min = 32.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    val roomy = DeckRoomy
    Text(title, fontSize = if (roomy) 21.sp else 17.sp, color = DeckColors.white, maxLines = 1)
    Text("($count)", fontSize = if (roomy) 17.sp else 14.sp, fontWeight = FontWeight.Bold, color = DeckColors.dim)
    Box(Modifier.weight(1f).height(1.5.dp).background(Color.White.copy(alpha = 0.12f)))
    action?.invoke()
}

@Composable
private fun DownloadRow(name: String, cover: String?, appId: String, detail: String?, page: String, warn: Boolean = false, moving: DownloadEntry? = null, actions: @Composable RowScope.() -> Unit) {
    val show = LocalShowSection.current
    Box(Modifier.padding(vertical = 4.dp)) {
        PictureCard(name, detail, "download-$page", detailInk = if (warn) LocalPalette.current.warning else DeckColors.dim, onClick = { show(page) }, actions = actions) {
            if (moving != null) DownloadPicture(moving, Modifier.matchParentSize()) else FirstArt(wideArt(cover, appId, hero = false), Modifier.matchParentSize())
        }
    }
}

/** Only the one of the download under way is [primary]. */
@Composable
internal fun PauseAction(d: DownloadEntry, id: String, modifier: Modifier = Modifier, primary: Boolean = false) {
    val ctx = LocalContext.current
    val paused = d.state == DownloadState.PAUSED
    IconAction(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, stringResource(if (paused) R.string.stores_dl_resume else R.string.stores_dl_pause), id,
        modifier.tileHint(if (paused) TileHint.RESUME else TileHint.PAUSE), primary = primary, enabled = paused || d.interruptible) {
        if (paused) DownloadQueue.resume(ctx, d.key) else DownloadQueue.pause(d.key)
    }
}

/** Asks before it throws away what is already here. */
@Composable
internal fun CancelAction(name: String, id: String, modifier: Modifier = Modifier, onDelete: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    IconAction(Icons.Filled.Close, stringResource(R.string.stores_dl_cancel), id, modifier, danger = true) { asking = true }
    if (asking) ConfirmDialog(stringResource(R.string.stores_dl_cancel_confirm), name, stringResource(R.string.common_delete), onConfirm = onDelete, onDismiss = { asking = false })
}

@Composable
internal fun DownloadBar(progress: Float, moving: Boolean, modifier: Modifier = Modifier, thick: Dp = 4.dp) {
    val shown by animateFloatAsState(progress.coerceIn(0f, 1f), Motion.tw(600), label = "downloadBar")
    val color by animateColorAsState(if (moving) DeckColors.accent else DeckColors.dim, Motion.tw(200), label = "downloadBarInk")
    Canvas(modifier.fillMaxWidth().height(thick)) {
        drawRect(Color(0xFF3A414C))
        drawRect(color, size = Size(size.width * shown, size.height))
    }
}

@Composable
private fun LeadDownload(d: DownloadEntry, side: Dp, top: Dp, onArt: Modifier, onPause: Modifier) {
    if (DeckStacked) Column(Modifier.fillMaxWidth()) {
        LeadArt(d, onArt.fillMaxWidth().height(190.dp + top), toBottom = true)
        LeadFacts(d, onPause, Modifier.padding(horizontal = side).padding(bottom = 12.dp), stacked = true)
    } else Box(Modifier.fillMaxWidth().height((if (DeckRoomy) 236.dp else 190.dp) + top * 0.5f)) {
        LeadArt(d, onArt.fillMaxHeight().fillMaxWidth(0.52f), toBottom = false)
        LeadFacts(d, onPause, Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.46f).padding(end = side, top = top, bottom = 14.dp), stacked = false)
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
    }
}

/** The game's picture and logo, which open its page. */
@Composable
private fun LeadArt(d: DownloadEntry, modifier: Modifier, toBottom: Boolean) {
    val show = LocalShowSection.current
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val stage = rememberStageArt(d.id, d.name)
    val open = { show(pageOf(d)) }
    val fade by animateFloatAsState(if (hot) 1f else 0.86f, Motion.tw(200), label = "leadArt")
    Box(modifier.testTag("download-lead").semantics { contentDescription = d.name }.hoverable(src).clickable(src, null, role = Role.Button, onClick = open).controllerConfirm(onClick = open)) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade; compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            val ends = arrayOf(0f to Color.Black, 0.45f to Color.Black, 1f to Color.Transparent)
            drawRect(if (toBottom) Brush.verticalGradient(*ends) else Brush.horizontalGradient(*ends), blendMode = BlendMode.DstIn)
        }.background(artBrush(hueOf(d.name)))) {
            FirstArt(listOfNotNull(stage?.hero) + wideArt(d.cover, d.id, hero = true), Modifier.fillMaxSize(), BiasAlignment(0f, -0.4f))
        }
        val logo = listOfNotNull(stage?.logo, d.id.toIntOrNull()?.let { "https://shared.steamstatic.com/store_item_assets/steam/apps/$it/logo.png" })
        var plain by remember(d.key, stage) { mutableStateOf(false) }
        Box(Modifier.align(if (toBottom) Alignment.Center else BiasAlignment(-0.55f, 0.35f)).fillMaxWidth(0.5f).fillMaxHeight(0.52f)) {
            var at by remember(logo) { mutableIntStateOf(0) }
            if (at < logo.size) AsyncImage(logo[at], null, Modifier.fillMaxSize().graphicsLayer { val k = if (hot) 1.03f else 1f; scaleX = k; scaleY = k }, onError = { if (at == logo.lastIndex) plain = true; at++ })
            if (plain) Text(d.name, fontSize = 24.sp, fontWeight = FontWeight.Black, color = DeckColors.white, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center))
        }
        if (hot) Box(Modifier.fillMaxSize().border(3.dp, DeckColors.white.copy(alpha = 0.85f)))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LeadFacts(d: DownloadEntry, onPause: Modifier, modifier: Modifier, stacked: Boolean) {
    val ctx = LocalContext.current
    val points = DownloadPace.points
    val running = d.state == DownloadState.RUNNING
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            val none = stringResource(R.string.downloads_no_speed)
            PaceStat(stringResource(R.string.downloads_network), formatSpeed(if (running) points.lastOrNull()?.network ?: 0 else 0).ifEmpty { none }, DeckColors.accent, bars = true, Modifier.weight(1f))
            PaceStat(stringResource(R.string.downloads_peak), formatSpeed(DownloadPace.peak).ifEmpty { none }, DeckColors.accent, bars = true, Modifier.weight(1f))
            PaceStat(stringResource(R.string.downloads_disk), formatSpeed(if (running) points.lastOrNull()?.disk ?: 0 else 0).ifEmpty { none }, DeckColors.play, bars = false, Modifier.weight(1f))
        }
        PaceGraph(points, Modifier.fillMaxWidth().then(if (stacked) Modifier.height(72.dp) else Modifier.weight(1f)))
        val words: @Composable () -> Unit = {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(downloadLabel(d), fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = DeckColors.white, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 10.dp))
                Text(listOfNotNull(downloadAmount(d), eta(d.etaSeconds).takeIf { running && d.etaSeconds >= 0 }).joinToString(" · "), fontSize = 13.sp, lineHeight = 17.sp, color = DeckColors.dim, maxLines = 1)
            }
        }
        if (stacked) words()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!stacked) words()
                DownloadBar(steadyProgress(d), moving = running, thick = 6.dp)
            }
            if (d.interruptible) CancelAction(d.name, "download-cancel") { DownloadQueue.cancel(ctx, d.key) }
            PauseAction(d, "download-pause", onPause, primary = true)
        }
    }
}

@Composable
private fun PaceStat(label: String, value: String, color: Color, bars: Boolean, modifier: Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Canvas(Modifier.padding(top = 3.dp).size(13.dp, 11.dp)) {
        if (!bars) drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx())
        else for ((i, k) in listOf(0.55f, 1f, 0.75f).withIndex()) { val x = (i * 5f + 1f).dp.toPx(); drawLine(color, Offset(x, size.height), Offset(x, size.height * (1 - k)), 2.dp.toPx()) }
    }
    Stat(label, value)
}

/** The network as bars and the disk as a line, the newest at the right. */
@Composable
private fun PaceGraph(points: List<DownloadPace.Point>, modifier: Modifier) {
    val most by animateFloatAsState((points.maxOfOrNull { maxOf(it.network, it.disk) } ?: 0L).coerceAtLeast(1L).toFloat(), Motion.tw(500), label = "paceTop")
    Canvas(modifier) {
        val step = size.width / DownloadPace.POINTS
        val from = DownloadPace.POINTS - points.size
        for (y in listOf(0f, 0.5f, 1f)) drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, size.height * y), Offset(size.width, size.height * y), 1.dp.toPx())
        val shade = Brush.verticalGradient(listOf(DeckColors.accent, DeckColors.accent.copy(alpha = 0.45f)))
        points.forEachIndexed { i, p ->
            val h = size.height * (p.network / most).coerceIn(0f, 1f)
            if (h > 0f) drawRect(shade, Offset((from + i) * step, size.height - h), Size(step * 0.72f, h))
        }
        val line = Path()
        points.forEachIndexed { i, p ->
            val x = (from + i + 0.36f) * step
            val y = size.height * (1f - (p.disk / most).coerceIn(0f, 1f))
            if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        if (points.size > 1) drawPath(line, DeckColors.play, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round))
    }
}

internal fun eta(seconds: Long): String = when {
    seconds < 60 -> "<1 min"
    seconds < 3600 -> "~${seconds / 60} min"
    else -> "~${seconds / 3600} h ${(seconds % 3600) / 60} m"
}
