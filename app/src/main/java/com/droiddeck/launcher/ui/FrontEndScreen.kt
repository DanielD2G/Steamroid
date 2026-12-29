package com.droiddeck.launcher.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import java.io.File
import com.droiddeck.launcher.R

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.core.DownloadSource
import com.droiddeck.launcher.session.FullscreenMode
import com.droiddeck.launcher.session.SessionPrefs
import kotlin.math.roundToInt

class FrontEndState(
    val offlineAccount: String?,
    val agentCommands: Boolean = false,
    val steamGames: List<Library.SteamGame>,
    val shortcutPicker: Boolean = false,
    val preparingGames: Set<String> = emptySet(),
    val shortcutLibraryScanning: Boolean = false,
    val language: String = "",
    val appScale: Int = com.droiddeck.launcher.core.AppUiPrefs.DEFAULT_SCALE,
    val launcherOrientation: Int = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER,
    val launcherFullscreenMode: FullscreenMode = FullscreenMode.ALWAYS,
    val controllerHaptics: Boolean = true,
    val uiSounds: Boolean = true,
    val downloadSource: String = DownloadSource.MODE_AUTO,
    val downloadMirror: String = "",
    val downloadPrefix: String = "",
    val downloadProxy: String = "",
    val animationsEnabled: Boolean = true,
    val launcherIcon: String = com.droiddeck.launcher.LauncherIcon.DARK,
    val gameStoresSpeedTier: String = "fast",
    val navigate: String? = null,
    val addedGamesArt: Boolean = true,
    val sgdbUserKey: Boolean = false,
    val storesSort: String = SessionPrefs.STORES_SORTS.first(),
    val storeDownloadsActive: Int = 0,
    val steamUpdates: Set<Int> = emptySet(),
    val steamUnfinished: Set<Int> = emptySet(),
    val library: LibraryPlaces = LibraryPlaces(),
)

class FrontEndActions(
    val onSteamGame: (Library.SteamGame) -> Unit,
    val onStoreGame: (com.droiddeck.launcher.stores.Store, String) -> Unit = { _, _ -> },
    val onGameShortcut: (Library.SteamGame) -> Unit = {},
    val onExportGameFile: (Library.SteamGame) -> Unit = {},
    val onAddGameExe: (path: String) -> Unit = {},
    val onAddedGamesChanged: (folders: List<String>) -> Unit = {},
    val onSteamGameArtChanged: (appId: Int) -> Unit = {},
    val onAddedGameRemoved: (folder: String, name: String) -> Unit = { _, _ -> },
    val onGameRemoved: (Library.SteamGame) -> Unit = {},
    val onAddedGamesArt: (Boolean) -> Unit = {},
    val onSgdbKey: (String) -> Unit = {},
    val onCopyGameLink: (Library.SteamGame) -> Unit = {},
    val onSaveImport: (Library.SteamGame) -> Unit = {},
    val onSaveExport: (Library.SteamGame, com.droiddeck.launcher.session.GameSaves.Layout) -> Unit = { _, _ -> },
    val onBrowseFiles: (File) -> Unit = {},
    val onAgentCommands: () -> Unit = {},
    /** The newest log when none is named. */
    val onShareLog: (File?) -> Unit = {},
    val onSaveLog: (File) -> Unit = {},
    val onDeleteLog: (File, () -> Unit) -> Unit = { _, done -> done() },
    val onClearLogs: (() -> Unit) -> Unit = {},
    val onResetSettings: () -> Unit = {},
    val onLanguage: (String) -> Unit = {},
    val onAppScale: (Int) -> Unit = {},
    val onLauncherIcon: (String) -> Unit = {},
    val onLauncherOrientation: (Int) -> Unit = {},
    val onLauncherFullscreenMode: (FullscreenMode) -> Unit = {},
    val onControllerHaptics: (Boolean) -> Unit = {},
    val onUiSounds: (Boolean) -> Unit = {},
    val onAnimationsEnabled: (Boolean) -> Unit = {},
    val onDownloadSource: (String) -> Unit = {},
    val onDownloadMirror: (String) -> Unit = {},
    val onDownloadPrefix: (String) -> Unit = {},
    val onDownloadProxy: (String) -> Unit = {},
    val onGameStoresSpeedTier: (String) -> Unit = {},
    val onNavigated: () -> Unit = {},
    val onStoresSort: (String) -> Unit = {},
    val onLibraryChanged: () -> Unit = {},
    val library: LibraryActions = LibraryActions(),
)

internal object Motion {
    var scale by mutableStateOf(1f)
        private set
    fun refresh(context: android.content.Context) {
        scale = if (SessionPrefs.animationsEnabled(context))
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        else 0f
    }
    val Ease = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
    fun ms(base: Int) = (base * scale).roundToInt()
    fun <T> tw(base: Int, delay: Int = 0, easing: Easing = Ease): FiniteAnimationSpec<T> = if (scale == 0f) snap() else tween(base, delay, easing)
    fun <T> sp(damping: Float = 0.7f, stiffness: Float = Spring.StiffnessMediumLow): FiniteAnimationSpec<T> =
        if (scale == 0f) snap() else spring(damping, stiffness)
}

internal val ControlRadius = 4.dp
internal val Shape12 = RoundedCornerShape(ControlRadius)

internal fun hueOf(name: String) = (name.hashCode().toUInt() % 360u).toFloat()

internal fun tint(h: Float, s: Float = 0.7f, v: Float = 0.58f) = Color.hsv(h, s, v)

internal fun artBrush(h: Float) = Brush.linearGradient(listOf(tint(h), tint((h + 32f) % 360f, 0.65f, 0.30f), tint((h + 64f) % 360f, 0.6f, 0.14f)))

@Composable
internal fun Rise(i: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = remember { MutableTransitionState(false) }.apply { targetState = true }
    AnimatedVisibility(
        visibleState = state, modifier = modifier,
        enter = fadeIn(Motion.tw(450, i * 60)) + slideInVertically(Motion.tw(450, i * 60)) { it / 3 },
        exit = fadeOut(Motion.tw(120)),
        label = "rise",
    ) { content() }
}

@Composable
internal fun Modifier.shine(trigger: Boolean, strength: Float = 0.22f): Modifier {
    val x = remember { Animatable(-1f) }
    LaunchedEffect(trigger) { if (trigger) { x.snapTo(-1f); x.animateTo(1f, Motion.tw(800)) } }
    return drawWithContent {
        drawContent()
        val p = x.value
        if (p > -1f && p < 1f) {
            val w = size.width
            val c = w * 0.5f + p * w * 0.9f
            drawRect(
                Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = strength), Color.Transparent),
                    start = Offset(c - w * 0.35f, 0f), end = Offset(c + w * 0.35f, size.height),
                ),
            )
        }
    }
}

internal enum class FrontFocusSlot { PRIMARY, FIRST_TILE, ITEM }

internal class FrontFocus {
    val primary = FocusRequester()
    var primaryAttached by mutableStateOf(0)
    val items = HashMap<String, FocusRequester>()
    val attached = HashMap<String, Int>()
    /** The page on screen. The one it replaces is still there, and still has its items, while it leaves. */
    var page = ""
    private val lasts = androidx.compose.runtime.mutableStateMapOf<String, String>()
    /** What had the focus on [page]. */
    var last: String?
        get() = lasts[page]
        set(value) { if (value == null) lasts.remove(page) else lasts[page] = value }
    val firstTile = FocusRequester()
    var firstTileAttached = 0
    fun adjust(slot: FrontFocusSlot, key: String, delta: Int) {
        when (slot) {
            FrontFocusSlot.PRIMARY -> primaryAttached = (primaryAttached + delta).coerceAtLeast(0)
            FrontFocusSlot.FIRST_TILE -> firstTileAttached = (firstTileAttached + delta).coerceAtLeast(0)
            FrontFocusSlot.ITEM -> {
                val next = (attached[key] ?: 0) + delta
                if (next > 0) attached[key] = next else attached.remove(key)
            }
        }
    }
    fun paneEntry(): FocusRequester {
        val id = last
        return when {
            id == PRIMARY && primaryAttached > 0 -> primary
            id != null && id != PRIMARY && (attached[id] ?: 0) > 0 -> items[id] ?: FocusRequester.Default
            primaryAttached > 0 -> primary
            firstTileAttached > 0 -> firstTile
            else -> FocusRequester.Default
        }
    }
    companion object { const val PRIMARY = "\u0000primary" }
}

// Placed after focusRequester() so attach runs after the requester registers and detach runs
// before it unregisters, synchronously inside LayoutNode detach prior to FocusInvalidationManager.
internal fun Modifier.frontFocusAttach(focus: FrontFocus, slot: FrontFocusSlot, key: String = ""): Modifier =
    this then FrontFocusAttachElement(focus, slot, key)

private data class FrontFocusAttachElement(
    val focus: FrontFocus,
    val slot: FrontFocusSlot,
    val key: String,
) : androidx.compose.ui.node.ModifierNodeElement<FrontFocusAttachNode>() {
    override fun create() = FrontFocusAttachNode(focus, slot, key)
    override fun update(node: FrontFocusAttachNode) = node.rebind(focus, slot, key)
    override fun androidx.compose.ui.platform.InspectorInfo.inspectableProperties() {
        name = "frontFocusAttach"
        properties["slot"] = slot
        properties["key"] = key
    }
}

private class FrontFocusAttachNode(
    private var focus: FrontFocus,
    private var slot: FrontFocusSlot,
    private var key: String,
) : Modifier.Node() {
    private var counted = false

    override fun onAttach() {
        if (!counted) {
            focus.adjust(slot, key, 1)
            counted = true
        }
    }

    override fun onDetach() {
        if (counted) {
            focus.adjust(slot, key, -1)
            counted = false
        }
    }

    fun rebind(nextFocus: FrontFocus, nextSlot: FrontFocusSlot, nextKey: String) {
        if (focus === nextFocus && slot == nextSlot && key == nextKey) return
        if (counted) focus.adjust(slot, key, -1)
        focus = nextFocus
        slot = nextSlot
        key = nextKey
        if (counted) focus.adjust(slot, key, 1)
    }
}

@Composable
internal fun Modifier.downToFirstTile(): Modifier {
    val ff = LocalFrontFocus.current ?: return this
    return this.focusProperties { down = if (ff.firstTileAttached > 0) ff.firstTile else FocusRequester.Default }
}

@Composable
internal fun Modifier.firstTile(): Modifier {
    val ff = LocalFrontFocus.current ?: return this
    return this.focusRequester(ff.firstTile).frontFocusAttach(ff, FrontFocusSlot.FIRST_TILE)
}

@Composable
internal fun Modifier.paneItem(id: String): Modifier {
    val ff = LocalFrontFocus.current ?: return this
    val req = remember(ff, id) { ff.items.getOrPut(id) { FocusRequester() } }
    return this.focusRequester(req).frontFocusAttach(ff, FrontFocusSlot.ITEM, id).onFocusChanged { if (it.isFocused) ff.last = id }
}

internal val LocalFrontFocus = staticCompositionLocalOf<FrontFocus?> { null }

private const val PAGE_EXIT_MS = 200
private const val ASTRAY_MS = 120L

internal suspend fun focusWithinFrames(done: () -> Boolean, target: () -> FocusRequester) {
    repeat(30) {
        androidx.compose.runtime.withFrameNanos { }
        if (done()) return
        if (runCatching { target().requestFocus() }.isSuccess && done()) return
    }
}

internal suspend fun holdFocus(held: () -> Boolean, target: () -> FocusRequester?) {
    val since = MainTabSteps.otherKeys
    repeat(RAIL_HOLD_FRAMES) { frame ->
        androidx.compose.runtime.withFrameNanos { }
        if (MainTabSteps.otherKeys != since) return
        if (frame == 0 || !held()) runCatching { target()?.requestFocus() }
    }
}

internal suspend fun focusSoon(target: () -> FocusRequester) {
    repeat(30) {
        androidx.compose.runtime.withFrameNanos { }
        if (runCatching { target().requestFocus() }.isSuccess) return
    }
}

@Composable
fun FrontEndScreen(s: FrontEndState, a: FrontEndActions) {
    val frontFocus = remember { FrontFocus() }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                e.changes.firstOrNull { it.pressed && !it.previousPressed }?.let { StoresMotion.touched(it.position) }
            }
        }
    }) {
        CompositionLocalProvider(
            LocalFrontFocus provides frontFocus,
            LocalNarrowPane provides (maxWidth < NarrowPaneWidth),
        ) { FrontEndScreenBody(s, a, frontFocus) }
        DownloadFlights()
    }
}

private val SETTINGS_NAV = SettingsSection.entries.map { "settings:${it.key}" }.toSet() + "settings"

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FrontEndScreenBody(s: FrontEndState, a: FrontEndActions, frontFocus: FrontFocus) {
    val ctx = LocalContext.current
    val inputModeManager = LocalInputModeManager.current
    var trail by rememberSaveable(stateSaver = Trail.Saver) { mutableStateOf(Trail(if (s.shortcutPicker) DeckNav.LIBRARY else DeckNav.HOME)) }
    val selected by remember { derivedStateOf { trail.page } }
    fun go(to: Trail) {
        if (to.page == DeckNav.STORE && selected != DeckNav.STORE) ctx.findActivity()?.let { SteamBrowser.visit(it, null) }
        trail = to
    }
    val show: (String) -> Unit = { key ->
        if (key in DeckNav.ROOTS || key == DeckNav.PROFILE || key == DeckNav.WEB || ofGame(key) || key.startsWith("${DeckNav.NEWS}:")) go(trail.to(key))
    }
    LaunchedEffect(s.shortcutPicker) { if (s.shortcutPicker) trail = Trail(DeckNav.LIBRARY) }
    LaunchedEffect(selected) { if (selected.startsWith("app:")) com.droiddeck.launcher.black.BlackHost.prepare(ctx, selected.removePrefix("app:")) }
    LaunchedEffect(s.navigate) {
        val target = s.navigate ?: return@LaunchedEffect
        when (target) {
            "stores:downloads" -> show(DeckNav.DOWNLOADS)
            "storage" -> { SetupTabs.openSection = SettingsSection.STORAGE; show(DeckNav.SETTINGS) }
            "setup:launcher" -> { SetupTabs.openSection = SettingsSection.LAUNCHER; show(DeckNav.SETTINGS) }
            in SETTINGS_NAV -> { SetupTabs.openSection = SettingsSection.of(target.removePrefix("settings:")) ?: SettingsSection.OVERVIEW; show(DeckNav.SETTINGS) }
            else -> show(target)
        }
        a.onNavigated()
    }
    LaunchedEffect(com.droiddeck.launcher.storage.StorageState.openRequests) {
        if (com.droiddeck.launcher.storage.StorageState.openPending) {
            com.droiddeck.launcher.storage.StorageState.openPending = false
            SetupTabs.openSection = SettingsSection.STORAGE
            show(DeckNav.SETTINGS)
        }
    }
    LaunchedEffect(com.droiddeck.launcher.stores.StoresState.openDownloads) {
        if (com.droiddeck.launcher.stores.StoresState.openDownloads) {
            com.droiddeck.launcher.stores.StoresState.openDownloads = false
            show(DeckNav.DOWNLOADS)
        }
    }
    LaunchedEffect(RailRequest.key) {
        RailRequest.key?.let(show)
        RailRequest.key = null
    }
    LaunchedEffect(SetupTabs.openSection) {
        if (SetupTabs.openSection != null && selected != DeckNav.SETTINGS) show(DeckNav.SETTINGS)
    }

    remember { Motion.refresh(ctx); true }

    val back: () -> Unit = {
        val to = trail.back()
        if (to != null) go(to) else DeckNav.menuOpen = true
    }
    // Registered before the pages, so their own handlers go first.
    BackHandler { back() }
    DisposableEffect(Unit) {
        val handler: () -> Boolean = {
            DeckNav.menuOpen = !DeckNav.menuOpen
            if (DeckNav.menuOpen && inputModeManager.inputMode != InputMode.Keyboard) inputModeManager.requestInputMode(InputMode.Keyboard)
            true
        }
        DeckNav.menuKey = handler
        onDispose { if (DeckNav.menuKey === handler) { DeckNav.menuKey = null; DeckNav.menuOpen = false } }
    }

    remember(selected) { frontFocus.page = selected; selected }
    val menu = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(DeckNav.menuOpen) { menu.animateTo(if (DeckNav.menuOpen) 1f else 0f, Motion.tw(if (DeckNav.menuOpen) MENU_MS else 220)) }
    val tile = remember { mutableStateOf<Pair<Any, TileHint>?>(null) }
    val search = { LibraryView.tab = LibraryTab.ALL; LibraryView.searching = true; show(DeckNav.LIBRARY) }
    val searchable = !s.shortcutPicker && (selected == DeckNav.HOME || selected == DeckNav.LIBRARY)

    val window = LocalWindowInfo.current
    val paneRequester = remember { FocusRequester() }
    var paneFocused by remember { mutableStateOf(false) }
    suspend fun focusPane() = focusWithinFrames({ paneFocused }) {
        when {
            frontFocus.paneEntry() != FocusRequester.Default -> frontFocus.paneEntry()
            frontFocus.firstTileAttached > 0 -> frontFocus.firstTile
            else -> paneRequester
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { window.isWindowFocused }.first { it }
        if (inputModeManager.inputMode != InputMode.Keyboard) inputModeManager.requestInputMode(InputMode.Keyboard)
        focusPane()
    }
    LaunchedEffect(selected, DeckNav.menuOpen) {
        if (DeckNav.menuOpen) return@LaunchedEffect
        kotlinx.coroutines.delay(Motion.ms(PAGE_EXIT_MS).toLong())
        if (inputModeManager.inputMode == InputMode.Keyboard) focusPane()
    }

    val launcherFullscreen = s.launcherFullscreenMode.hidesSystemBars(androidx.compose.ui.platform.LocalConfiguration.current.orientation)
    val barPage = if (ofGame(selected)) trail.past.lastOrNull { !ofGame(it) } ?: DeckNav.HOME else if (selected.startsWith("${DeckNav.NEWS}:")) DeckNav.NEWS else selected
    var turning by remember { mutableStateOf(false) }
    LaunchedEffect(selected) { turning = true; kotlinx.coroutines.delay(Motion.ms(PAGE_EXIT_MS + 60).toLong()); turning = false }
    if (DeckNav.menuOpen || turning) VeilRing()
    // What had the focus can take it away: the page that leaves, a download that ends, a game that is removed.
    var barFocused by remember { mutableStateOf(false) }
    val astray = inputModeManager.inputMode == InputMode.Keyboard && !paneFocused && !barFocused && !turning && !DeckNav.menuOpen && !KeyWindows.any && !DeckNav.isBrowser(selected)
    LaunchedEffect(astray) {
        if (!astray) return@LaunchedEffect
        kotlinx.coroutines.delay(ASTRAY_MS)
        focusPane()
    }
    val pageTop = remember { PageTop() }
    val cut = WindowInsets.displayCutout.asPaddingValues()
    val sides = if (launcherFullscreen) cut.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) to cut.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) else 0.dp to 0.dp
    CompositionLocalProvider(LocalShowSection provides show, LocalTileHint provides tile, LocalSideCutout provides sides, LocalPageTop provides pageTop) {
        Box(
            Modifier.onKeyEvent {
                val key = it.nativeKeyEvent
                if (key.keyCode != android.view.KeyEvent.KEYCODE_BUTTON_X || !searchable || LibraryView.searching) return@onKeyEvent false
                if (key.action == android.view.KeyEvent.ACTION_DOWN && key.repeatCount == 0) search()
                true
            },
        ) {
        Box(
            Modifier.fillMaxSize().background(DeckColors.bar)
                .windowInsetsPadding(if (launcherFullscreen) WindowInsets.displayCutout else WindowInsets.systemBars),
        ) {
            Box(Modifier.fillMaxSize()) {
                val page = androidx.compose.ui.graphics.rememberGraphicsLayer()
                Box(Modifier.fillMaxSize().drawWithContent {
                    // The web view draws itself, once.
                    if (!drawsLayers || DeckNav.isBrowser(selected)) return@drawWithContent drawContent()
                    page.record { this@drawWithContent.drawContent() }
                    drawLayer(page)
                }) {
                Box(Modifier.fillMaxSize().bleed().background(DeckColors.page))
                Box(Modifier.fillMaxSize().graphicsLayer {
                    // The page gives way to the menu.
                    val t = menu.value
                    translationX = 72.dp.toPx() * t
                    val k = 1f - 0.03f * t
                    scaleX = k; scaleY = k
                }) {
                    Box(Modifier.fillMaxSize().onFocusChanged { paneFocused = it.hasFocus }.focusRequester(paneRequester)
                        .focusProperties { enter = { frontFocus.paneEntry() } }.focusGroup()) {
                        DeckPages(s, a, selected, trail.past.lastOrNull() ?: DeckNav.HOME, show, back)
                    }
                    // What has the focus in the bar is not what the page goes back to.
                    CompositionLocalProvider(LocalFrontFocus provides null) { DeckTopBar(
                        s, barPage,
                        // The bar lies over the page, so nothing in the page counts as below it.
                        Modifier.onFocusChanged { barFocused = it.hasFocus }.focusProperties { down = paneRequester }
                            .then(if (barPage == DeckNav.HOME || barPage == DeckNav.DOWNLOADS || ofGame(selected)) Modifier else Modifier.background(if (DeckNav.isBrowser(barPage)) DeckColors.bar else DeckColors.page)),
                        top = pageTop.takeIf { ofGame(selected) },
                        onSearch = search.takeIf { searchable },
                        onDownloads = { show(DeckNav.DOWNLOADS) },
                        onProfile = { show(DeckNav.PROFILE) },
                    ) }
                }
                }
                // Over a menu or a dialog, only what it answers to.
                val over = DeckNav.menuOpen || KeyWindows.any
                val hints = buildList {
                    if (!over && PageBumpers.attached.isNotEmpty()) add(DeckHint("L1 R1", R.string.deck_hint_tabs))
                    if (!over && searchable) add(DeckHint("X", R.string.deck_hint_search, search))
                    val hint = tile.value?.second.takeUnless { over }
                    if (hint == TileHint.PLAY || hint == TileHint.UPDATE) add(DeckHint("Y", R.string.deck_hint_options, padButton(android.view.KeyEvent.KEYCODE_BUTTON_Y)))
                    if (hint != TileHint.NONE) add(DeckHint("A", when (hint) { TileHint.PLAY -> R.string.deck_hint_play; TileHint.UPDATE -> R.string.common_update; TileHint.PAUSE -> R.string.stores_dl_pause; TileHint.RESUME -> R.string.stores_dl_resume; else -> R.string.deck_hint_select }, padButton(android.view.KeyEvent.KEYCODE_BUTTON_A)))
                    if (selected != DeckNav.HOME || over) add(DeckHint("B", R.string.deck_hint_back, rememberBackPress()))
                }
                if (DeckNav.isBrowser(selected)) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().bleed().height(DeckFooterHeight).background(DeckColors.bar))
                else FooterGlass(page, Modifier.align(Alignment.BottomCenter))
                DeckFooter(hints, Modifier.align(Alignment.BottomCenter)) { DeckNav.menuOpen = !DeckNav.menuOpen }
            }
            DeckMenu(s, a, barPage, DeckNav.menuOpen, { menu.value }, onClose = { DeckNav.menuOpen = false }) { key: String ->
                DeckNav.menuOpen = false
                show(key)
            }
            GamesDialogs(a, s.steamGames)
            com.droiddeck.launcher.stores.StoresState.steamPicking?.let { item -> SteamInstallWhereDialog(item) { com.droiddeck.launcher.stores.StoresState.steamPicking = null } }
        }
        LaunchCurtainLayer()
        }
    }
}

internal object MainTabSteps {
    @Volatile var otherKeys = 0
}

private const val RAIL_HOLD_FRAMES = 60
