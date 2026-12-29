package com.droiddeck.launcher.ui

import android.widget.Toast
import androidx.compose.runtime.CompositionLocalProvider
import com.droiddeck.launcher.files.AndroidGameFiles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.Shadow
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import com.droiddeck.launcher.frontend.GameRemoval
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.session.GameSaves
import com.droiddeck.launcher.stores.CatalogItem
import com.droiddeck.launcher.stores.InstalledStoreGame
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.StoreInstallRoot
import com.droiddeck.launcher.stores.StoreSizes
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.download.DownloadEntry
import com.droiddeck.launcher.stores.download.DownloadQueue
import com.droiddeck.launcher.stores.download.DownloadState
import com.droiddeck.launcher.stores.formatBytes
import com.droiddeck.launcher.stores.steam.SteamStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.graphics.vector.ImageVector

internal class GameRef(val appId: Int?, val store: Store?, val storeId: String?) {
    fun game(games: List<Library.SteamGame>): Library.SteamGame? = when {
        appId != null -> games.firstOrNull { it.appId == appId }
        store == Store.STEAM && storeId != null -> games.firstOrNull { Library.fromSteamClient(it) && it.appId.toString() == storeId }
        store != null && storeId != null -> games.firstOrNull { it.source == store.id && it.storeId == storeId }
        else -> null
    }

    companion object {
        fun parse(key: String): GameRef {
            val rest = key.removePrefix("app:")
            rest.toIntOrNull()?.let { return GameRef(it, null, null) }
            val store = Store.byId(rest.substringBefore(':'))
            return GameRef(null, store, rest.substringAfter(':', "").takeIf { store != null && it.isNotEmpty() })
        }

        fun key(game: Library.SteamGame) = "app:${game.appId}"
        fun key(item: CatalogItem) = "app:${item.key}"
    }
}

internal enum class GameTab { ABOUT, LAUNCH, SAVES }

/** A game as its page sees it: what the library, the store, the disk and the queue know about it. */
private class GameOnPage(
    val title: String, val store: Store?, val id: String?, val game: Library.SteamGame?, val item: CatalogItem?, val installed: InstalledStoreGame?,
    /** Its name among the favourites and the hidden games, the same whether it is installed or not. */
    val key: String,
) {
    val storeKey: String? = if (store != null && id != null) "${store.id}:$id" else null
    private val transfer: DownloadEntry? = storeKey?.let { StoresState.download(it) }
    val download: DownloadEntry? = transfer?.takeIf { it.isActive }
    val failed: DownloadEntry? = transfer?.takeIf { it.state == DownloadState.FAILED }
    /** How much of it is gone, while it is being uninstalled. */
    val leaving: Float? = storeKey?.let { StoresState.uninstalling[it] }
}

/** The store a game came from and its name there. */
private fun storeOf(game: Library.SteamGame): Pair<Store, String>? =
    if (Library.fromSteamClient(game)) Store.STEAM to game.appId.toString() else Store.byId(game.source)?.let { store -> game.storeId?.let { store to it } }

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun GameDetail(key: String, s: FrontEndState, a: FrontEndActions, lead: FocusRequester, backLabel: String, onBack: () -> Unit) {
    val narrow = LocalNarrowPane.current
    val ref = remember(key) { GameRef.parse(key) }
    val found = ref.game(s.steamGames)
    val known = remember(key) { arrayOfNulls<Pair<Store, String>>(1) }
    val from = if (ref.store != null && ref.storeId != null) ref.store to ref.storeId else found?.let(::storeOf) ?: known[0]
    SideEffect { if (from != null) known[0] = from }
    val store = from?.first
    val id = from?.second
    val game = found ?: from?.let { GameRef(null, it.first, it.second).game(s.steamGames) }
    val item = from?.let { StoresState.detailItem(it.first, it.second) }
    val installed = from?.let { StoresState.installedGame(it.first, it.second) }
    val nothing = game == null && (from == null || (ref.store == null && item == null && installed == null))
    LaunchedEffect(nothing) { if (nothing) onBack() }
    if (nothing) return
    val source = game?.source ?: store?.id ?: Library.SOURCE_STEAM
    val title = game?.name ?: item?.title ?: installed?.sidecar?.title ?: id.orEmpty()
    val page = GameOnPage(title, store, id, game, item, installed,
        key = if (store == Store.STEAM && id != null) "app:$id" else if (from != null) "${from.first.id}:${from.second}" else game?.let { GameRef.key(it) } ?: key)
    val scores = if (source != Library.ADDED) rememberGameScores(title.takeIf { it.isNotBlank() && it != id }) else null
    val listed = if (store == null) null else (StoresState.found[store].orEmpty() + StoresState.shelves[store]?.all.orEmpty()).firstOrNull { it.id == id }
    val facts = GameCredits(
        developer = item?.developer?.ifBlank { null } ?: listed?.developer.orEmpty(),
        publisher = item?.publisher?.ifBlank { null } ?: listed?.publisher.orEmpty(),
        released = item?.releaseDate?.ifBlank { null } ?: listed?.releaseDate.orEmpty(),
        folder = (installed?.folder ?: game?.gameFiles)?.path.orEmpty(),
    )
    val description = item?.let { com.droiddeck.launcher.stores.cleanStoreText(it.description) }.orEmpty()
        .takeUnless { it.trim().equals(title.trim(), ignoreCase = true) }.orEmpty()
    val prefix = game?.windowsPrefix?.takeIf { it.isDirectory }
    // The main button of a game to buy goes to the store already.
    val sells = item != null && !item.installable && !item.isFree && game == null && installed == null && page.download == null && page.failed == null
    val links = if (s.shortcutPicker) emptyList() else gameResources(title.takeUnless { it == id }.orEmpty(), game, store, id, item, listed, installed).filterNot { sells && it.label == R.string.stores_view_on }
    val tabs = buildList {
        if (description.isNotBlank() || !facts.empty || scores?.any == true || links.isNotEmpty()) add(GameTab.ABOUT)
        if (game != null) add(GameTab.LAUNCH)
        if (game != null && game.library == Library.ADDED && prefix != null) add(GameTab.SAVES)
    }
    val tabbed = tabs.size > 1
    var picked by remember(key) { mutableStateOf<GameTab?>(GameTab.LAUNCH) }
    val tab = picked?.takeIf { it in tabs } ?: tabs.firstOrNull()
    val tabFocus = remember(key) { GameTab.entries.associateWith { FocusRequester() } }
    var inPanel by remember(key) { mutableStateOf(false) }
    var inPage by remember(key) { mutableStateOf(false) }
    var onStrip by remember(key) { mutableStateOf(false) }
    var dropped by remember(key) { mutableStateOf(0) }
    LaunchedEffect(dropped) {
        if (dropped == 0 || !tabbed) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        val t = tab ?: return@LaunchedEffect
        if (!inPage) focusWithinFrames({ onStrip }) { tabFocus.getValue(t) }
    }
    var steppedTo by remember(key) { mutableStateOf<GameTab?>(null) }
    LaunchedEffect(steppedTo, tab) {
        val t = steppedTo ?: return@LaunchedEffect
        if (t != tab) {
            steppedTo = null
            return@LaunchedEffect
        }
        holdFocus({ onStrip }) { tabFocus.getValue(t) }
        steppedTo = null
    }
    fun cycle(step: Int) {
        val at = tabs.indexOf(tab).coerceAtLeast(0)
        val next = tabs[(at + step + tabs.size) % tabs.size]
        picked = next
        steppedTo = next
    }
    val art: Any? = game?.hero ?: item?.imageUrl ?: installed?.sidecar?.hero ?: installed?.sidecar?.cover
    val artModel: Any? = if (art is String) cardArtRequest(art, item?.tallImageUrl) else art
    val inset = LocalDetailInset.current
    val moves = LocalGamePageScroll.current
    val density = LocalDensity.current
    // A new tab starts at its first row, under the tabs, instead of where the last one was left.
    LaunchedEffect(tab) { if (moves != null && moves.state.value > moves.pin) moves.state.scrollTo(moves.pin.toInt()) }
    if (moves != null) NameInTopBar(title) { with(density) { moves.titleGone(32.dp.toPx()) } }
    fun inPart(part: GamePageScroll.Part, focused: Boolean) {
        if (moves == null || !tabbed) return
        if (focused) moves.part = part else if (moves.part == part) moves.part = GamePageScroll.Part.HEADER
    }
    GameBackdrop(artModel, art ?: game?.art, hueOf(title), fadeTop = inset.top < 8.dp, onArtPlaced = { StoresMotion.heroAt = it }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = inset.horizontal).padding(top = inset.top).onFocusChanged { inPage = it.hasFocus }
            .then(if (tabbed) Modifier.bumpers(onPrevious = { cycle(-1) }, onNext = { cycle(1) }) else Modifier)) {
            // With a controller the bottom bar says how to go back.
            Box(Modifier.fillMaxWidth().height(52.dp)) {
                if (isTouch()) Rise(0) { Box(Modifier.glass(Shape12)) { BackLink(backLabel, compact = true, onClick = onBack) } }
            }
            val header: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spacer(Modifier.height(if (narrow) 8.dp else (LocalConfiguration.current.screenHeightDp * 0.12f).dp))
                    Box(Modifier.onGloballyPositioned { c -> moves?.placeOf(c)?.let { moves.titleEnd = it + c.size.height } }) {
                        GameTitle(title, game?.logo ?: item?.logoUrl, if (narrow) 30.sp else 46.sp, game?.gameIdString)
                    }
                    page.failed?.let {
                        Text(it.error?.ifBlank { null } ?: stringResource(R.string.stores_dl_failed), fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(2.dp))
                    GameBar(page, s, a, lead)
                }
            }
            if (StoresMotion.heroLands) header() else Rise(1) { header() }
            if (tab != null) Rise(2) {
                Column(Modifier.fillMaxWidth().padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val labels = tabs.map { t ->
                        when (t) {
                            GameTab.ABOUT -> stringResource(R.string.game_tab_about)
                            GameTab.LAUNCH -> stringResource(R.string.game_settings_card)
                            GameTab.SAVES -> stringResource(R.string.games_saves)
                        }
                    }
                    if (tabbed) GameTabBar(
                        labels, tabs.indexOf(tab), { picked = tabs[it] },
                        (if (moves != null) Modifier.pinnedTabs(moves, inset.horizontal) else Modifier).onFocusChanged { onStrip = it.hasFocus; inPart(GamePageScroll.Part.TABS, it.hasFocus) },
                        focusRequesters = tabs.map { tabFocus.getValue(it) },
                    )
                    Box(Modifier.fillMaxWidth().onFocusChanged {
                        if (inPanel && !it.hasFocus) dropped++
                        inPanel = it.hasFocus
                        inPart(GamePageScroll.Part.PANEL, it.hasFocus)
                    }.focusProperties { exit = { if (tabbed && it == androidx.compose.ui.focus.FocusDirection.Up) tabFocus.getValue(tab) else FocusRequester.Default } }.focusGroup().testTag("game-tab-${tab.name.lowercase()}")) {
                        CompositionLocalProvider(LocalRevealChecked provides false) {
                            when (tab) {
                                GameTab.ABOUT -> AboutTab(description, facts, scores, links)
                                GameTab.LAUNCH -> if (game != null) LaunchTab(game, s, a)
                                GameTab.SAVES -> if (game != null && prefix != null) SavesTab(game, prefix, a)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Keeps the tabs under the top bar once the page's header has scrolled away. */
private fun Modifier.pinnedTabs(moves: GamePageScroll, side: Dp): Modifier = this
    .zIndex(1f)
    .onGloballyPositioned { c ->
        val at = moves.placeOf(c) ?: return@onGloballyPositioned
        if (kotlin.math.abs(at - moves.tabsAt) > 0.5f) moves.tabsAt = at
        moves.tabsHeight = c.size.height
    }
    .offset { androidx.compose.ui.unit.IntOffset(0, moves.tabsShift()) }
    .drawBehind {
        val solid = moves.nearPin(24.dp.toPx())
        if (solid <= 0f) return@drawBehind
        val out = side.toPx()
        val below = 10.dp.toPx()
        drawRect(DeckColors.page, Offset(-out, 0f), Size(size.width + 2 * out, size.height + below), alpha = solid)
        drawRect(Color.White, Offset(-out, size.height + below - 1.dp.toPx()), Size(size.width + 2 * out, 1.dp.toPx()), alpha = 0.08f * solid)
    }

@Composable
internal fun GameTabBar(
    tabs: List<String>, selected: Int, onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier, focusRequesters: List<FocusRequester>? = null,
) {
    val scroll = rememberScrollState()
    val spans = remember(tabs.size) { androidx.compose.runtime.mutableStateListOf<IntRange?>(*arrayOfNulls<IntRange>(tabs.size)) }
    val strip = rememberTabStrip()
    var viewport by remember { mutableStateOf(0) }
    LaunchedEffect(selected, viewport) {
        val span = spans.getOrNull(selected) ?: return@LaunchedEffect
        if (viewport > 0) scroll.animateScrollTo((span.first + span.last) / 2 - viewport / 2)
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (tabs.size > 1) ShoulderKey("L1")
        TabScroll(strip.open, Modifier.weight(1f, fill = false).onSizeChanged { viewport = it.width }, Modifier.tabStrip(strip), scroll) {
            tabs.forEachIndexed { i, label ->
                StripTab(
                    label, i, i == selected, strip,
                    Modifier.onGloballyPositioned { c -> val x = c.positionInParent().x.toInt(); val r = x..(x + c.size.width); if (spans[i] != r) spans[i] = r }
                        .testTag("tab-$i").then(focusRequesters?.getOrNull(i)?.let { Modifier.focusRequester(it) } ?: Modifier),
                ) { onSelect(i) }
            }
        }
        if (tabs.size > 1) ShoulderKey("R1")
    }
}

/** What Steam shows beside the main button: a small label over each value. While it downloads, how that goes. */
@Composable
private fun gameFacts(p: GameOnPage): List<Pair<String, String>> {
    val ctx = LocalContext.current
    val d = p.download
    val folder = p.installed?.folder ?: p.game?.gameFiles
    val size = stringResource(R.string.deck_stat_size)
    return buildList {
        if (d != null) {
            val (step, done) = downloadStep(d)
            add(step to "${(done.coerceAtLeast(0f) * 100).toInt()}%")
            downloadAmount(d)?.let { add(size to it) }
            if (d.state == DownloadState.RUNNING) add(stringResource(R.string.deck_stat_left) to if (d.etaSeconds >= 0) eta(d.etaSeconds) else "–")
        } else if (p.game != null || p.installed != null) {
            if (p.game != null) add(stringResource(R.string.deck_stat_last_played) to (playedSpan(p.game.lastPlayed) ?: stringResource(R.string.games_never_played)))
            folder?.let { diskSize(p.installed, it) }?.let { add(size to formatBytes(it)) }
            val where = if (p.installed != null) StoreInstallRoot.labelFor(ctx, p.installed.folder) else p.game?.let { libraryLabel(it) }.orEmpty()
            if (where.isNotBlank()) add(stringResource(R.string.deck_stat_where) to where)
        } else catalogSize(p.item).takeIf { it > 0 }?.let { add(size to formatBytes(it)) }
    }
}

@Composable
private fun GameTitle(title: String, logo: Any?, titleSize: TextUnit, launches: String?) {
    var failed by remember(logo) { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(launches) { onDispose { LaunchCurtain.logoOnPage = null } }
    if (logo != null && !failed) AsyncImage(
        model = logo, contentDescription = title, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
        onError = { failed = true },
        modifier = Modifier.padding(vertical = 4.dp).height((titleSize.value * 2.3f).dp).widthIn(max = (titleSize.value * 8f).dp)
            .onGloballyPositioned { if (launches != null) LaunchCurtain.logoOnPage = launches to it.boundsInRoot() }.testTag("game-logo"),
    ) else Text(
        title, fontSize = titleSize, lineHeight = titleSize * 1.12f, fontWeight = FontWeight.Black,
        color = MaterialTheme.colorScheme.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis,
        style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.55f), blurRadius = 24f)),
    )
}

/** The queue's key for a game Steam itself lists, which carries no store id. */
internal fun steamDownloadKey(game: Library.SteamGame): String? = if (Library.fromSteamClient(game)) "${Store.STEAM.id}:${game.appId}" else null

internal fun hasUpdate(game: Library.SteamGame, s: FrontEndState): Boolean = Library.fromSteamClient(game) && game.appId in s.steamUpdates

/** Its last update stopped halfway, and it does not open until that is finished. */
internal fun mustUpdate(game: Library.SteamGame, s: FrontEndState): Boolean = Library.fromSteamClient(game) && game.appId in s.steamUnfinished

/** What a press on an installed game does. With its download under way there is nothing to start, so it shows its page. */
internal fun pressOn(game: Library.SteamGame, s: FrontEndState): TileHint = when {
    steamDownloadKey(game)?.let { StoresState.download(it) }?.isActive == true -> TileHint.OPEN
    mustUpdate(game, s) -> TileHint.UPDATE
    else -> TileHint.PLAY
}

internal fun playOrUpdate(context: android.content.Context, game: Library.SteamGame, s: FrontEndState, a: FrontEndActions) {
    if (mustUpdate(game, s)) com.droiddeck.launcher.stores.steam.SteamStore.update(context, game.appId) else a.onSteamGame(game)
}

/** The main button of a game's page. It is one button whatever it says, so the focus stays on it. */
private class Lead(val text: String, val icon: ImageVector? = null, val enabled: Boolean = true, val play: Boolean = false, val progress: Float? = null, val installs: Boolean = false, val onClick: () -> Unit)

/** The one thing to do now: play it, get it, or hold the download that has to end first. */
@Composable
private fun leadOf(p: GameOnPage, s: FrontEndState, a: FrontEndActions): Lead? {
    val ctx = LocalContext.current
    val game = p.game
    val item = p.item
    val download = p.download
    return when {
        s.shortcutPicker && game != null -> Lead(stringResource(R.string.game_shortcut_choose), Icons.Filled.PlayArrow) { a.onSteamGame(game) }
        p.leaving != null -> Lead(stringResource(R.string.stores_uninstalling), enabled = false, progress = p.leaving) {}
        download != null -> {
            val paused = download.state == DownloadState.PAUSED
            Lead(stringResource(if (paused) R.string.stores_dl_resume else R.string.stores_dl_pause), if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                enabled = paused || download.interruptible, progress = steadyProgress(download)) {
                if (paused) DownloadQueue.resume(ctx, download.key) else DownloadQueue.pause(download.key)
            }
        }
        game != null && mustUpdate(game, s) -> Lead(stringResource(R.string.common_update), Icons.Filled.Download) { SteamStore.update(ctx, game.appId) }
        game != null || p.installed != null -> {
            val starting = (game?.launchKey ?: p.storeKey)?.let { it in s.preparingGames } == true
            Lead(stringResource(if (starting) R.string.store_starting else R.string.stores_play), Icons.Filled.PlayArrow, enabled = !starting, play = true) {
                if (game != null) a.onSteamGame(game) else if (p.store != null && p.id != null) launchStoreGame(p.store, p.id, s, a)
            }
        }
        p.failed != null -> Lead(stringResource(R.string.stores_dl_resume), Icons.Filled.PlayArrow) {
            if (item != null) StoresState.requestInstall(ctx, item) else DownloadQueue.retry(ctx, p.failed.key)
        }
        item?.installable == true -> Lead(stringResource(if (StoresState.isUnfinished(item)) R.string.stores_resume_install else R.string.stores_install), Icons.Filled.Download, installs = true) {
            StoresState.requestInstall(ctx, item)
        }
        item != null && item.isFree -> {
            val adding = StoresState.claiming[item.key] == true
            Lead(stringResource(if (adding) R.string.stores_claiming else R.string.stores_get_free), enabled = !adding) {
                if (StoresState.canClaim(item)) StoresState.claim(ctx, item) { openStoreUrl(ctx, item) } else openStoreUrl(ctx, item)
            }
        }
        item != null -> Lead(buyLabel(item)) { openStoreUrl(ctx, item) }
        else -> null
    }
}

/** What goes with the main button: an update that can wait, or giving up on a game that is not all here. */
@Composable
private fun SideAction(p: GameOnPage, s: FrontEndState) {
    val ctx = LocalContext.current
    val game = p.game
    val item = p.item
    when {
        s.shortcutPicker || p.leaving != null -> Unit
        game != null -> if (p.download == null && hasUpdate(game, s) && !mustUpdate(game, s)) SecondaryButton(stringResource(R.string.common_update), modifier = Modifier.testTag("game-update")) { SteamStore.update(ctx, game.appId) }
        p.installed != null -> Unit
        p.download != null -> if (p.download.interruptible) CancelAction(p.title, "game:cancel") { DownloadQueue.cancel(ctx, p.download.key) }
        p.failed != null -> CancelAction(p.title, "game:cancel") { DownloadQueue.clear(ctx, p.failed.key) }
        item != null && StoresState.isUnfinished(item) -> CancelAction(p.title, "game:cancel") { StoresState.clearUnfinished(ctx, item) }
    }
}

/** Everything that can be done with the game, in one row: the main button, what is known about the game, and the rest as icons at the end. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GameBar(p: GameOnPage, s: FrontEndState, a: FrontEndActions, focus: FocusRequester) {
    val narrow = LocalNarrowPane.current
    val lead = leadOf(p, s, a)
    val placed = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val remove = removeLabel(p)
    val facts = gameFacts(p)
    val apart = if (narrow) 16.dp else 30.dp
    var removing by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalGameButtons provides true) {
        BarLine(
            fills = narrow, apart = apart,
            start = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (lead?.play == true) PING_REACH + 2.dp else 8.dp)) {
                    if (lead != null) CompositionLocalProvider(LocalRingBeckon provides lead.play) {
                        PrimaryButton(lead.text, enabled = lead.enabled, main = true, playGame = lead.play, icon = lead.icon, progress = lead.progress,
                            modifier = Modifier.weight(1f).widthIn(min = if (narrow) 132.dp else 168.dp).onGloballyPositioned { placed[0] = it }.focusRequester(focus)) {
                            if (lead.installs) StoresMotion.markInstall(placed[0]?.takeIf { it.isAttached }?.boundsInRoot(), lead.text)
                            lead.onClick()
                        }
                    }
                    SideAction(p, s)
                }
            },
            middle = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(apart), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for ((label, value) in facts) Stat(label, value.replaceFirstChar { it.uppercase() })
                }
            },
            end = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!s.shortcutPicker) {
                        FavoriteAction(p.key)
                        if (p.game == null) HideAction(p) else if (!narrow) HomeScreenAction(p.game, a)
                        if (remove != null && !narrow) IconAction(Icons.Outlined.Delete, remove, "game:remove", danger = true, enabled = p.download == null && p.leaving == null) { removing = true }
                        if (p.game != null) GameMenu(p, p.game, a, short = narrow, remove = remove?.takeIf { p.download == null && p.leaving == null }) { removing = true }
                    }
                }
            },
        )
    }
    if (removing && remove != null) RemoveDialog(p, remove, a) { removing = false }
}

/**
 * One line with [start] and [end] at its ends and [middle] [apart] from the first one. Only when [middle] does not fit there it goes under them,
 * and [start] takes the room it leaves if it [fills].
 */
@Composable
private fun BarLine(fills: Boolean, apart: Dp, start: @Composable () -> Unit, middle: @Composable () -> Unit, end: @Composable () -> Unit) = Layout(listOf(start, middle, end), Modifier.fillMaxWidth()) { (starts, middles, ends), limits ->
    val gap = 8.dp.roundToPx()
    val loose = limits.copy(minWidth = 0, minHeight = 0)
    val last = ends.first().measure(loose)
    val room = (limits.maxWidth - last.width - gap).coerceAtLeast(0)
    val want = starts.first().maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(room)
    val facts = middles.first().maxIntrinsicWidth(Constraints.Infinity)
    val at = if (want == 0) 0 else want + apart.roundToPx()
    val beside = facts > 0 && at + facts <= room
    val first = starts.first().measure(loose.copy(maxWidth = if (fills && !beside) room else want))
    val between = middles.first().measure(loose.copy(maxWidth = if (beside) facts else limits.maxWidth))
    val line = maxOf(first.height, last.height, if (beside) between.height else 0)
    val under = if (beside || facts == 0) 0 else 16.dp.roundToPx() + between.height
    layout(limits.maxWidth, line + under) {
        first.placeRelative(0, (line - first.height) / 2)
        last.placeRelative(limits.maxWidth - last.width, (line - last.height) / 2)
        if (beside) between.placeRelative(at, (line - between.height) / 2) else between.placeRelative(0, line + under - between.height)
    }
}

@Composable
private fun buyLabel(item: CatalogItem): String = when {
    item.isFree -> stringResource(R.string.stores_get_free)
    item.hasPrice && item.finalPrice.isNotBlank() -> stringResource(R.string.stores_buy_price, item.finalPrice)
    else -> stringResource(R.string.stores_view_on, item.store.shortLabel)
}

@Composable
private fun rememberAndroidGameFiles(dir: File): (() -> Unit)? {
    val context = LocalContext.current
    val available = remember(context, dir) { AndroidGameFiles.intent(context, dir) != null }
    return if (available) {
        {
            if (!AndroidGameFiles.open(context, dir)) {
                Toast.makeText(context, R.string.games_files_android_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
    } else null
}

@Composable
internal fun rememberEditArt(g: Library.SteamGame): (() -> Unit)? {
    val ctx = LocalContext.current
    val folder = g.gameFiles
    return when {
        g.library == Library.ADDED && g.source == Library.ADDED && folder != null -> {
            { GamesDialogState.editing = EditRequest(folder.path, openTarget = false, fromSummary = false, preview = EditPreview.of(ctx, g, folder.path)) }
        }
        g.library != Library.ADDED && g.source == Library.SOURCE_STEAM -> { { GamesDialogState.steamArt = g } }
        g.library == Library.ADDED && g.source != Library.ADDED && folder != null -> { { GamesDialogState.storeArt = g } }
        else -> null
    }
}

internal fun hideKey(g: Library.SteamGame): String = g.storeId?.let { "${g.source}:$it" } ?: GameRef.key(g)

/** Whether the game is hidden from the library, and what changes it. */
@Composable
private fun rememberHidden(p: GameOnPage): Pair<Boolean, () -> Unit> {
    val ctx = LocalContext.current
    rememberHiddenSync()
    val names = listOfNotNull(p.key, p.storeKey)
    val hidden = names.any(LibraryHidden::isHidden)
    return hidden to { if (hidden) names.forEach { LibraryHidden.set(ctx, it, false) } else LibraryHidden.set(ctx, p.key, true) }
}

@Composable
private fun HideAction(p: GameOnPage) {
    val (hidden, change) = rememberHidden(p)
    IconAction(if (hidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff, stringResource(if (hidden) R.string.game_unhide else R.string.common_hide), "game:hide", onClick = change)
}

@Composable
private fun FavoriteAction(key: String) {
    val ctx = LocalContext.current
    remember { LibraryFavorites.load(ctx) }
    val on = key in LibraryFavorites.keys
    IconAction(if (on) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, stringResource(if (on) R.string.fm_favorite_remove else R.string.fm_favorite_add), "game:favorite",
        tint = if (on) FavoriteInk else DeckColors.white) { LibraryFavorites.toggle(ctx, key) }
}

private val FavoriteInk = Color(0xFFFF5C8A)

/** Puts the game on Android's home screen, from where it opens on its own. */
@Composable
private fun HomeScreenAction(game: Library.SteamGame, a: FrontEndActions) =
    IconAction(Icons.Filled.AddToHomeScreen, stringResource(R.string.game_shortcut_add), "game:home-screen") { a.onGameShortcut(game) }

/** What is done seldom. [short] when the row has no room for its icons, which are then lines here. */
@Composable
private fun GameMenu(p: GameOnPage, g: Library.SteamGame, a: FrontEndActions, short: Boolean, remove: String?, onRemove: () -> Unit) {
    var open by remember(g.gameId) { mutableStateOf(false) }
    val edit = rememberEditArt(g)
    val (hidden, hide) = rememberHidden(p)
    Box {
        IconAction(Icons.Filled.MoreHoriz, stringResource(R.string.game_more), "game-more") { open = !open }
        AnchoredMenu(open, onDismiss = { open = false }) { first ->
            var lead: FocusRequester? = first
            @Composable fun line(label: String, id: String = "", does: () -> Unit) = MenuItem(label, focusRequester = lead.also { lead = null }, modifier = Modifier.testTag(id)) { open = false; does() }
            if (short) line(stringResource(R.string.game_shortcut_add)) { a.onGameShortcut(g) }
            g.gameFiles?.takeIf { it.isDirectory }?.let { dir ->
                line(stringResource(R.string.games_files)) { a.onBrowseFiles(dir) }
                rememberAndroidGameFiles(dir)?.let { view -> line(stringResource(R.string.games_files_android), does = view) }
            }
            g.windowsPrefix?.takeIf { it.isDirectory }?.let { dir -> line(stringResource(R.string.black_game_data)) { a.onBrowseFiles(dir) } }
            line(stringResource(R.string.game_file_export)) { a.onExportGameFile(g) }
            line(stringResource(R.string.game_link_copy)) { a.onCopyGameLink(g) }
            edit?.let { line(stringResource(R.string.game_edit_art), does = it) }
            line(stringResource(if (hidden) R.string.game_unhide else R.string.common_hide), "game:hide", hide)
            if (short && remove != null) line(remove, "game:remove", onRemove)
        }
    }
}

/** How taking the game off the device is called, or null when there is nothing of it to take off. */
@Composable
private fun removeLabel(p: GameOnPage): String? = when {
    p.installed != null -> stringResource(R.string.stores_uninstall)
    p.game?.gameFiles?.isDirectory != true -> null
    GameRemoval.kind(p.game) == GameRemoval.Kind.SHORTCUT -> stringResource(R.string.edit_remove)
    else -> stringResource(R.string.common_uninstall)
}

@Composable
private fun RemoveDialog(p: GameOnPage, label: String, a: FrontEndActions, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val game = p.game
    val shortcut = p.installed == null && game != null && GameRemoval.kind(game) == GameRemoval.Kind.SHORTCUT
    ConfirmDialog(
        title = stringResource(if (shortcut) R.string.games_remove_title else R.string.stores_uninstall_title, p.title),
        text = stringResource(if (shortcut) R.string.games_remove_body else R.string.games_uninstall_body),
        confirm = label,
        onConfirm = { if (p.installed != null) StoresState.uninstall(ctx, p.installed) { StoresState.refresh(ctx); a.onLibraryChanged() } else if (game != null) a.onGameRemoved(game) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun AboutTab(description: String, facts: GameCredits, scores: GameScores?, links: List<GameResource>) {
    val details: @Composable () -> Unit = {
        SettingsGroup(stringResource(R.string.store_details)) {
            CreditRows(facts, scores)
            if (links.isNotEmpty()) GameLinks(links, Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
        }
    }
    val about: (@Composable () -> Unit)? = if (description.isBlank()) null else { {
        SettingsGroup(stringResource(R.string.game_description)) {
            val floor = LocalDetailFloor.current
            val density = LocalDensity.current
            var room by remember { mutableStateOf(AboutHeight) }
            StoreAbout(description, room, Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)
                .onGloballyPositioned { c -> room = maxOf(AboutHeight, with(density) { (floor() - c.positionInRoot().y).toDp() - 14.dp }) })
        }
    } }
    if (DeckStacked || about == null) Column(Modifier.fillMaxWidth()) {
        about?.invoke()
        details()
    } else Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1.3f)) { about() }
        Box(Modifier.weight(1f)) { details() }
    }
}

private val AboutHeight = 260.dp

/** A tab's text or facts, under a heading like the groups of settings in the tab beside it. */
@Composable
private fun StoreAbout(text: String, height: Dp, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.heightIn(max = height).clip(shape)
            .glideBorder(hot, shape, pal.focus, restColor = Color.Transparent)
            .paneItem("about")
            .focusable(interactionSource = src)
            .onPreviewKeyEvent { e ->
                val step = when (e.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> if (scroll.value < scroll.maxValue) 120f else return@onPreviewKeyEvent false
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> if (scroll.value > 0) -120f else return@onPreviewKeyEvent false
                    else -> return@onPreviewKeyEvent false
                }
                if (e.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN) scope.launch { scroll.animateScrollBy(step) }
                true
            },
    ) {
        Text(text, fontSize = 14.sp, lineHeight = 21.sp, color = colors.onSurfaceVariant, modifier = Modifier.verticalScroll(scroll).padding(horizontal = 4.dp, vertical = 6.dp))
        if (scroll.value < scroll.maxValue) Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, if (LocalGlass.current != null) colors.background.copy(alpha = 0.72f) else colors.surface))),
        )
    }
}

@Composable
private fun LaunchTab(game: Library.SteamGame, s: FrontEndState, a: FrontEndActions) {
    val host = rememberMenuHost()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        GameSettingsPanel(host, game)
        val folder = game.gameFiles
        if (game.library == Library.ADDED && game.source == Library.ADDED && !s.shortcutPicker && folder != null) ShortcutFields(game, folder)
    }
}

@Composable
private fun ShortcutFields(game: Library.SteamGame, folder: File) {
    val ctx = LocalContext.current
    val preview = remember(game.gameId, game.name, GamesDialogState.editing) { EditPreview.of(ctx, game, folder.path) }
    fun edit(target: Boolean) { GamesDialogState.editing = EditRequest(folder.path, openTarget = target, fromSummary = false, preview = EditPreview.of(ctx, game, folder.path)) }
    SettingsGroup(stringResource(R.string.game_launch_shortcut)) {
        MenuItem(stringResource(R.string.edit_name), detail = preview.name) { edit(false) }
        MenuItem(stringResource(R.string.edit_target), detail = preview.exeName ?: "—") { edit(true) }
        MenuItem(stringResource(R.string.edit_launch_options), detail = preview.launchOptions.ifEmpty { "—" }) { edit(false) }
    }
}

@Composable
private fun SavesTab(g: Library.SteamGame, prefix: File, a: FrontEndActions) {
    val context = LocalContext.current.applicationContext
    var synced by remember(g.gameId) { mutableStateOf(0) }
    val saves by produceState<List<GameSaves.SaveDir>?>(null, g.gameId, synced) {
        value = withContext(Dispatchers.IO) { runCatching { GameSaves.saves(context, prefix, g) }.getOrDefault(emptyList()) }
    }
    val found = saves
    val summary = when {
        found == null -> stringResource(R.string.games_saves_looking)
        found.isEmpty() -> stringResource(R.string.games_saves_none)
        else -> {
            val mb = found.sumOf { it.bytes } / 1048576.0
            stringResource(
                R.string.games_saves_summary,
                if (found.size == 1) found[0].relPath else stringResource(R.string.games_saves_folders, found.size),
                found.sumOf { it.files },
                if (mb < 1) stringResource(R.string.games_kb, (mb * 1024).toInt()) else stringResource(R.string.common_size_mb, mb),
            )
        }
    }
    SettingsGroup(stringResource(R.string.games_saves)) {
        Text(summary, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
        MenuItem(stringResource(R.string.games_import_saves)) { a.onSaveImport(g) }
        MenuItem(stringResource(R.string.games_export_gamehub)) { a.onSaveExport(g, GameSaves.Layout.GAMEHUB) }
        MenuItem(stringResource(R.string.games_export_winlator)) { a.onSaveExport(g, GameSaves.Layout.WINLATOR) }
        found?.firstOrNull()?.let { d ->
            MenuItem(stringResource(R.string.games_open_save_folder), detail = d.relPath) {
                a.onBrowseFiles(File(prefix, "drive_c/users/steamuser/" + d.relPath))
            }
        }
    }
}

@Composable
internal fun catalogSize(item: CatalogItem?): Long {
    val ctx = LocalContext.current
    if (item != null) LaunchedEffect(item.key, item.accessible) { StoreSizes.request(ctx, item) }
    return item?.let { StoreSizes.size(it) } ?: 0L
}

@Composable
internal fun diskSize(installed: InstalledStoreGame?, folder: File): Long? {
    val ctx = LocalContext.current
    if (installed != null) {
        LaunchedEffect(installed.key) { StoreSizes.requestDisk(ctx, installed.key, installed) }
        return StoreSizes.onDisk[installed.key]
    }
    LaunchedEffect(folder.path) { FolderSizes.request(folder) }
    return FolderSizes.known[folder.path]
}

internal object FolderSizes {
    val known = androidx.compose.runtime.mutableStateMapOf<String, Long>()
    private val asked = java.util.Collections.synchronizedSet(HashSet<String>())
    private var saved: android.content.SharedPreferences? = null

    // The last walk of each folder shows at once after a restart; a fresh walk still replaces it.
    fun load(context: android.content.Context) {
        if (saved != null) return
        val p = context.applicationContext.getSharedPreferences("folder_sizes", android.content.Context.MODE_PRIVATE)
        saved = p
        p.all.forEach { (path, bytes) -> if (bytes is Long && path !in known) known[path] = bytes }
    }

    fun request(folder: File) {
        if (!asked.add(folder.path)) return
        Thread({
            var total = 0L
            val walked = runCatching {
                java.nio.file.Files.walkFileTree(folder.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                    override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                        if (attrs.isRegularFile) total += attrs.size()
                        return java.nio.file.FileVisitResult.CONTINUE
                    }
                    override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException): java.nio.file.FileVisitResult = java.nio.file.FileVisitResult.CONTINUE
                })
            }.isSuccess
            if (walked) {
                saved?.edit()?.putLong(folder.path, total)?.apply()
                StoresState.post { known[folder.path] = total }
            } else asked.remove(folder.path)
        }, "folder-size").start()
    }
}
