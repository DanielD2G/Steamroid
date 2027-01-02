package com.droiddeck.launcher.ui

import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.combinedClickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.droiddeck.launcher.R
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.stores.CatalogItem
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.entryTime
import com.droiddeck.launcher.stores.sortGames

internal class LibraryEntry(
    val key: String, val source: String, val title: String,
    val game: Library.SteamGame?, val item: CatalogItem?, val installed: Boolean,
) {
    val storeKey: String? get() = item?.key ?: game?.storeId?.let { "${game.source}:$it" }
    /** A Steam game keeps the key it has once the Steam client lists it, so favoriting it before the install carries over. */
    val favoriteKey: String get() = if (item?.store == Store.STEAM) "app:${item.id}" else storeKey ?: key
}

internal fun libraryEntries(
    games: List<Library.SteamGame>, owned: Map<Store, List<CatalogItem>>, installedStore: Set<String>,
): List<LibraryEntry> {
    val claimed = HashSet<String>()
    val out = ArrayList<LibraryEntry>()
    for (g in games) {
        if (Library.fromSteamClient(g)) claimed.add("${Store.STEAM.id}:${g.appId}")
        val storeKey = g.storeId?.let { "${g.source}:$it" }
        val item = storeKey?.let { k -> Store.byId(g.source)?.let { st -> owned[st]?.firstOrNull { it.key == k } } }
        if (storeKey != null) claimed.add(storeKey)
        out += LibraryEntry(GameRef.key(g), g.source, g.name, g, item, installed = true)
    }
    for (store in Store.entries) for (item in owned[store].orEmpty()) {
        if (!claimed.add(item.key)) continue
        out += LibraryEntry(GameRef.key(item), store.librarySource, item.title, null, item, installed = item.key in installedStore)
    }
    return out.distinctBy { it.key }
}

internal enum class LibraryTab(val label: Int) {
    ALL(R.string.library_all_games),
    INSTALLED(R.string.deck_tab_installed),
    FAVORITES(R.string.deck_tab_favorites),
    AVAILABLE(R.string.stores_section_not_installed),
    ADDED(R.string.deck_tab_added),
    HIDDEN(R.string.apps_filter_hidden);

    fun holds(entry: LibraryEntry, favorites: Set<String>, hidden: (LibraryEntry) -> Boolean): Boolean {
        val concealed = hidden(entry)
        return when (this) {
            HIDDEN -> concealed
            ALL -> !concealed
            INSTALLED -> !concealed && entry.installed
            FAVORITES -> !concealed && entry.favoriteKey in favorites
            AVAILABLE -> !concealed && !entry.installed
            ADDED -> !concealed && entry.source == Library.ADDED
        }
    }
}

/** The tabs worth showing: the empty ones that need something from the player stay, the rest go. */
internal fun libraryTabs(entries: List<LibraryEntry>, favorites: Set<String>, hidden: (LibraryEntry) -> Boolean): List<LibraryTab> =
    LibraryTab.entries.filter { tab ->
        when (tab) {
            LibraryTab.FAVORITES, LibraryTab.HIDDEN -> entries.any { tab.holds(it, favorites, hidden) }
            else -> true
        }
    }

internal object LibraryView {
    var tab by mutableStateOf(LibraryTab.INSTALLED)
    var query by mutableStateOf("")
    var searching by mutableStateOf(false)

    /** Every game, with no search left on. */
    fun showAll() { tab = LibraryTab.ALL; endSearch() }
    fun endSearch() { query = ""; searching = false }
}

@Composable
internal fun Modifier.paneEntry(): Modifier {
    val ff = LocalFrontFocus.current ?: return this
    return focusRequester(ff.primary).frontFocusAttach(ff, FrontFocusSlot.PRIMARY)
}

private fun entryArt(e: LibraryEntry, tall: Boolean): Any? {
    val side = e.storeKey?.let { k -> StoresState.installed.firstOrNull { it.key == k } }?.sidecar
    val wide: Any? = e.game?.hero ?: e.item?.imageUrl ?: side?.hero ?: side?.cover
    val portrait: Any? = e.game?.art ?: e.item?.tallImageUrl ?: side?.cover
    return if (tall) portrait ?: wide else wide ?: portrait
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun DeckLibrary(s: FrontEndState, a: FrontEndActions, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val ff = LocalFrontFocus.current
    val inputMode = LocalInputModeManager.current
    remember { LibraryFavorites.load(ctx) }
    rememberHiddenSync()
    LaunchedEffect(Unit) { StoresState.refresh(ctx) }
    val signedIn = StoresState.isSignedIn(Store.STEAM) && StoresState.expired[Store.STEAM] != true
    LaunchedEffect(signedIn, s.shortcutPicker) { if (signedIn && !s.shortcutPicker) StoresState.loadLibrary(ctx, Store.STEAM) }
    val owned = if (s.shortcutPicker) emptyMap() else mapOf(Store.STEAM to StoresState.library[Store.STEAM].orEmpty())
    val installedKeys = StoresState.installed.map { it.key }.toSet()
    val all = remember(s.steamGames, owned, installedKeys) { libraryEntries(s.steamGames, owned, installedKeys) }
    val favorites = LibraryFavorites.keys
    val hidden: (LibraryEntry) -> Boolean = LibraryHidden::isHidden
    val tabs = if (s.shortcutPicker) listOf(LibraryTab.INSTALLED) else libraryTabs(all, favorites, hidden)
    val tab = LibraryView.tab.takeIf { it in tabs } ?: LibraryTab.INSTALLED
    val query = LibraryView.query.trim().lowercase()
    val sort = s.storesSort.takeIf { it in DECK_SORTS } ?: DECK_SORTS.first()
    val shown = remember(all, tab, favorites, LibraryHidden.keys, query, sort) {
        val picked = all.filter { tab.holds(it, favorites, hidden) && (query.isEmpty() || it.title.lowercase().contains(query)) }
        sortGames(picked, sort, title = { it.title }, releaseDate = { it.item?.releaseDate.orEmpty() },
            lastPlayed = { entryTime(it.game?.lastPlayed, null) }, installedAt = { entryTime(it.game?.installedAt, null) })
            .let { if (tab == LibraryTab.ALL) it.partition { e -> e.installed }.let { (on, off) -> on + off } else it }
    }
    val grid = rememberLazyGridState()
    var last by rememberSaveable(tab) { mutableStateOf<String?>(null) }
    // Coming back from a game finds it still in focus.
    val entry = remember(tab) { last }?.takeIf { key -> shown.any { it.key == key } } ?: shown.firstOrNull()?.key
    var cycled by remember { mutableStateOf(0) }
    LaunchedEffect(tab, sort) { if (cycled > 0) grid.scrollToItem(0) }
    LaunchedEffect(cycled) {
        if (cycled == 0 || ff == null || inputMode.inputMode != InputMode.Keyboard) return@LaunchedEffect
        val chip = "libtab:${tab.name}"
        holdFocus({ ff.last == chip }) { ff.items[chip] }
    }
    BackHandler(enabled = LibraryView.searching || LibraryView.query.isNotEmpty()) { LibraryView.endSearch() }
    val cycle = { step: Int ->
        LibraryView.tab = tabs[(tabs.indexOf(tab).coerceAtLeast(0) + step + tabs.size) % tabs.size]
        cycled++
    }
    BoxWithConstraints(modifier.fillMaxSize().background(DeckColors.page)
        .then(if (tabs.size > 1) Modifier.bumpers(onPrevious = { cycle(-1) }, onNext = { cycle(1) }) else Modifier)) {
        val side = DeckSide
        val footer = DeckFooterHeight
        val tileWidth = if (maxWidth < 520.dp) 104.dp else if (maxHeight - footer > 640.dp) 156.dp else 132.dp
        Column(Modifier.fillMaxSize().padding(top = DeckTopBarHeight)) {
            LibraryBar(s, a, all, tabs, tab, side) { LibraryView.tab = it }
            (if (com.droiddeck.launcher.steam.SteamPeople.offline) stringResource(R.string.black_no_connection) else StoresState.status[Store.STEAM])?.takeIf { signedIn }?.let {
                Text(it, fontSize = 12.sp, color = DeckColors.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = side, vertical = 2.dp))
            }
            val askSignIn = !signedIn && StoresState.accountsLoaded && tab == LibraryTab.AVAILABLE
            if (shown.isEmpty() || askSignIn) LibraryEmpty(s, a, tab, query.isNotEmpty(), askSignIn, Modifier.weight(1f))
            else CompositionLocalProvider(LocalBringIntoViewSpec provides with(LocalDensity.current) { remember(density) { RowSnap(GridTop.toPx(), 1f, footer.toPx()) } }) { LazyVerticalGrid(
                GridCells.Adaptive(tileWidth), Modifier.weight(1f).fillMaxWidth().testTag("library-grid"), state = grid,
                contentPadding = PaddingValues(start = side, end = side, top = GridTop, bottom = 28.dp + footer),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(shown, key = { _, e -> e.key }, contentType = { _, _ -> "game" }) { i, e ->
                    val options = { onOpen(e.key) }
                    val does = if (s.shortcutPicker) TileHint.OPEN else e.game?.takeIf { e.installed }?.let { pressOn(it, s) } ?: TileHint.OPEN
                    DeckTile(
                        e, does, e.game?.let { hasUpdate(it, s) } == true, mixed = tab != LibraryTab.AVAILABLE,
                        (if (i < 24) Modifier.entrance(i, tab, step = 18, ms = 340) else Modifier).onFocusChanged { if (it.hasFocus) last = e.key }.then(if (e.key == entry) Modifier.firstTile().paneEntry() else Modifier), onOptions = options, shortcut = s.shortcutPicker,
                    ) { if (s.shortcutPicker) e.game?.let(a.onSteamGame) else if (does == TileHint.OPEN) options() else e.game?.let { playOrUpdate(ctx, it, s, a) } }
                }
            } }
        }
    }
}

private val GridTop = 10.dp

internal val DECK_SORTS = listOf("lastPlayed", "titleAsc", "recentlyInstalled", "releaseDateDesc").filter { it in SessionPrefs.STORES_SORTS }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun LibraryBar(
    s: FrontEndState, a: FrontEndActions, all: List<LibraryEntry>, tabs: List<LibraryTab>, tab: LibraryTab, side: androidx.compose.ui.unit.Dp, onTab: (LibraryTab) -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = side), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (LibraryView.searching || LibraryView.query.isNotEmpty()) {
            Box(Modifier.weight(1f)) {
                AdbTextField(LibraryView.query, { LibraryView.query = it }, label = "", keyboardType = KeyboardType.Text, imeAction = ImeAction.Search,
                    placeholder = stringResource(R.string.stores_search_library), compact = true, showLabel = false, focusOnShow = LibraryView.searching)
            }
            BarAction(Icons.Filled.Close, stringResource(R.string.common_close), "library-search-close") { LibraryView.endSearch() }
            return@Row
        }
        val strip = rememberTabStrip()
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (tabs.size > 1) ShoulderKey("L1")
            TabScroll(strip.open, Modifier.weight(1f, fill = false), Modifier.tabStrip(strip)) {
                for (t in tabs) {
                    val count = if (s.shortcutPicker) all.size else all.count { t.holds(it, LibraryFavorites.keys, LibraryHidden::isHidden) }
                    val reveal = remember { BringIntoViewRequester() }
                    // The counts arrive with the library and widen the tabs, which are measured a frame later.
                    LaunchedEffect(t == tab, all.size) { if (t == tab) { withFrameNanos { }; reveal.bringIntoView() } }
                    StripTab(stringResource(t.label), t, t == tab, strip, Modifier.bringIntoViewRequester(reveal).paneItem("libtab:${t.name}").testTag("library-tab-${t.name.lowercase()}"), count) { onTab(t) }
                }
            }
            if (tabs.size > 1) ShoulderKey("R1")
        }
        BarAction(Icons.Filled.Search, stringResource(R.string.stores_search_library), "library-search") { LibraryView.searching = true }
        SortButton(s, a)
        if (!s.shortcutPicker) BarAction(Icons.Filled.Add, stringResource(R.string.games_add), "library-add") { GamesDialogState.adding = true }
    }
}

@Composable
private fun BarAction(icon: ImageVector, label: String, id: String, onClick: () -> Unit) =
    IconAction(icon, label, id, bare = true, tint = MaterialTheme.colorScheme.onSurfaceVariant, onClick = onClick)

@Composable
private fun SortButton(s: FrontEndState, a: FrontEndActions) {
    val title = stringResource(R.string.stores_sort)
    var open by remember { mutableStateOf(false) }
    Box {
        BarAction(Icons.Filled.Sort, title, "sort") { open = !open }
        AnchoredMenu(open, onDismiss = { open = false }, title = title) { first ->
            val now = s.storesSort.takeIf { it in DECK_SORTS } ?: DECK_SORTS.first()
            for (sort in DECK_SORTS) MenuItem(stringResource(when (sort) {
                "lastPlayed" -> R.string.stores_sort_last_played
                "recentlyInstalled" -> R.string.stores_sort_recently_installed
                "titleAsc" -> R.string.stores_sort_title_asc
                else -> R.string.stores_sort_release_date
            }), checked = sort == now, focusRequester = first.takeIf { sort == now }, modifier = Modifier.testTag("sort-$sort")) { open = false; a.onStoresSort(sort) }
        }
    }
}

@Composable
private fun LibraryEmpty(s: FrontEndState, a: FrontEndActions, tab: LibraryTab, searching: Boolean, signIn: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    Column(
        modifier.fillMaxWidth().pageScroll(rememberScrollState(), bottom = DeckFooterHeight).padding(bottom = DeckFooterHeight).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            stringResource(when {
                signIn -> R.string.deck_library_sign_in
                s.shortcutPicker && s.shortcutLibraryScanning -> R.string.game_shortcut_scanning
                searching -> R.string.stores_nothing_matches
                tab == LibraryTab.ADDED -> R.string.deck_library_added_empty
                tab == LibraryTab.INSTALLED -> R.string.deck_library_installed_empty
                else -> R.string.stores_nothing_matches
            }),
            fontSize = 15.sp, lineHeight = 22.sp, color = DeckColors.text, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 460.dp),
        )
        when {
            signIn -> PrimaryButton(stringResource(R.string.deck_library_sign_in_button), main = true, modifier = Modifier.testTag("library-sign-in")) { StoresState.signIn(ctx, Store.STEAM) }
            searching || s.shortcutPicker -> Unit
            tab == LibraryTab.ADDED -> PrimaryButton(stringResource(R.string.games_add), main = true, icon = Icons.Filled.Add) { GamesDialogState.adding = true }
            tab == LibraryTab.INSTALLED -> PrimaryButton(stringResource(R.string.deck_see_available), main = true) { LibraryView.showAll() }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DeckTile(e: LibraryEntry, does: TileHint, update: Boolean, mixed: Boolean, modifier: Modifier, shortcut: Boolean, onOptions: () -> Unit, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val pressed by src.collectIsPressedAsState()
    val download = (e.storeKey ?: e.game?.let(::steamDownloadKey))?.let { StoresState.download(it) }?.takeIf { it.isActive }
    // Where every game is missing, none has to say so.
    val absent = mixed && !e.installed && download == null
    Box(modifier.zIndex(if (hot) 1f else 0f)) {
        Capsule(
            e.title, entryArt(e, tall = true), big = hot, hot = hot, pressed = pressed, rest = 0.95f, dim = if (absent) 0.5f else 0.94f,
            modifier = Modifier.paneItem("card:${e.key}").testTag("tile-${e.key}").tileHint(does).fillMaxWidth().aspectRatio(2f / 3f)
                .hoverable(src).combinedClickable(src, null, role = Role.Button, onClickLabel = e.title, onClick = if (shortcut) onClick else onOptions)
                .controllerConfirm(onClick = onClick).controllerOptions(onOptions),
        ) {
            val corner = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(Shape12)
            if (download != null) Text(
                "${(steadyProgress(download) * 100).toInt()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DeckColors.white,
                modifier = corner.background(Color(0xFF1A73C9)).padding(horizontal = 6.dp, vertical = 2.dp),
            ) else if (absent || update) Icon(
                Icons.Outlined.Download, stringResource(if (absent) R.string.stores_section_not_installed else R.string.deck_update_available), tint = DeckColors.white,
                modifier = corner.background(if (absent) Color.Black.copy(alpha = 0.6f) else Color(0xFF1A73C9)).size(22.dp).padding(3.dp),
            )
        }
    }
}

internal val LocalDetailFloor = compositionLocalOf<() -> Float> { { Float.MAX_VALUE } }

internal class DetailInset(val horizontal: Dp, val top: Dp)
internal val LocalDetailInset = compositionLocalOf { DetailInset(0.dp, 0.dp) }

/** A game's page over the library or the home page. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun DeckGamePage(key: String, s: FrontEndState, a: FrontEndActions, backLabel: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ff = LocalFrontFocus.current
    val lead = remember(key) { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    var focused by remember(key) { mutableStateOf(false) }
    val scroll = rememberScrollState()
    var top by remember { mutableStateOf(0f) }
    var height by remember { mutableStateOf(0) }
    LaunchedEffect(key) {
        if (inputMode.inputMode != InputMode.Keyboard || ff == null) return@LaunchedEffect
        repeat(60) { if (!HeldKeys.confirm) return@repeat; androidx.compose.runtime.withFrameNanos { } }
        focusWithinFrames({ focused }) { lead }
    }
    val cut = LocalSideCutout.current
    BoxWithConstraints(modifier.fillMaxSize().bleed().background(DeckColors.page).pointerInput(Unit) { detectTapGestures { } }.onGloballyPositioned { top = it.boundsInRoot().top; height = it.size.height }) {
        val side = DeckSide + maxOf(cut.first, cut.second)
        val defaultScroll = LocalBringIntoViewSpec.current
        val density = LocalDensity.current
        val bar = DeckTopBarHeight
        val footer = DeckFooterHeight
        val under = with(density) { footer.toPx() }
        val moves = remember(density, bar, footer) { with(density) { GamePageScroll(scroll, bar.toPx(), 28.dp.toPx(), footer.toPx()) } }
        CompositionLocalProvider(LocalBringIntoViewSpec provides moves, LocalGamePageScroll provides moves) {
            Column(Modifier.fillMaxSize().underTopBar(scroll) { moves.titleGone(48.dp.value * density.density) }.verticalScroll(scroll).onGloballyPositioned { moves.page = it }.padding(bottom = 16.dp + footer).onFocusChanged { focused = it.hasFocus }.testTag("deck-game")) {
                CompositionLocalProvider(
                    LocalBringIntoViewSpec provides defaultScroll,
                    LocalFocusTopInset provides DeckTopBarHeight,
                    LocalDetailFloor provides { top + height - under - scroll.value },
                    LocalDetailInset provides DetailInset(side, DeckTopBarHeight),
                ) { GameDetail(key, s, a, lead, backLabel, onBack = onBack) }
            }
        }
    }
}
