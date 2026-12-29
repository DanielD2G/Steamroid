package com.droiddeck.launcher.ui

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import com.droiddeck.launcher.frontend.Library

private const val RECENT_GAMES = 16

internal fun recentGames(games: List<Library.SteamGame>, hidden: (Library.SteamGame) -> Boolean): List<Library.SteamGame> =
    games.filterNot(hidden).sortedWith(compareByDescending<Library.SteamGame> { it.lastPlayed }.thenBy { it.name.lowercase() }).take(RECENT_GAMES)

@Composable
internal fun DeckHome(s: FrontEndState, a: FrontEndActions, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    rememberHiddenSync()
    val recent = remember(s.steamGames, LibraryHidden.keys) { recentGames(s.steamGames) { LibraryHidden.isHidden(hideKey(it)) } }
    if (recent.isEmpty()) Welcome(s, modifier) else Recent(s, a, recent, onOpen, modifier)
}

@Composable
private fun Welcome(s: FrontEndState, modifier: Modifier) {
    val frontFocus = LocalFrontFocus.current
    // Without a focus of its own the page would leave it to the top bar.
    LaunchedEffect(Unit) {
        if (frontFocus == null || frontFocus.last.let { it != null && it != FrontFocus.PRIMARY }) return@LaunchedEffect
        frontFocus.last = null
        focusWithinFrames({ frontFocus.last != null }) { frontFocus.primary }
    }
    Box(modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF1B3A57), DeckColors.page), radius = 1600f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 520.dp).pageScroll(rememberScrollState(), DeckTopBarHeight, DeckFooterHeight).padding(horizontal = 24.dp, vertical = DeckTopBarHeight + 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SteamroidMark(88.dp)
            Text(
                stringResource(if (s.offlineAccount == null) R.string.deck_welcome_sign_in else R.string.deck_welcome_no_games),
                fontSize = 16.sp, lineHeight = 23.sp, color = DeckColors.text, textAlign = TextAlign.Center,
            )
            if (s.offlineAccount == null) {
                val context = androidx.compose.ui.platform.LocalContext.current
                PrimaryButton(stringResource(R.string.deck_library_sign_in_button), main = true, large = true, modifier = Modifier.testTag("sign-in")) {
                    com.droiddeck.launcher.stores.StoresState.signIn(context, com.droiddeck.launcher.stores.Store.STEAM)
                }
            }
        }
    }
}

/** What the focused game does, for the bottom bar. */
internal enum class TileHint { PLAY, UPDATE, OPEN, PAUSE, RESUME, NONE }

internal val LocalTileHint = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.MutableState<Pair<Any, TileHint>?>?> { null }

@Composable
internal fun Modifier.tileHint(hint: TileHint): Modifier {
    val state = LocalTileHint.current ?: return this
    val owner = remember { Any() }
    LaunchedEffect(hint) { if (state.value?.first === owner) state.value = owner to hint }
    DisposableEffect(owner) { onDispose { if (state.value?.first === owner) state.value = null } }
    // The next tile takes the focus before this one hears that it lost it.
    return onFocusChanged { if (it.isFocused) state.value = owner to hint else if (state.value?.first === owner) state.value = null }
}

/** Steam's own home: the last game wide, the rest as covers, the picture of the one in focus dim behind them, and news below. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Recent(s: FrontEndState, a: FrontEndActions, recent: List<Library.SteamGame>, onOpen: (String) -> Unit, modifier: Modifier) {
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val game = recent.firstOrNull { it.launchKey == picked } ?: recent.first()
    // Coming back from a game finds it still in focus.
    val entry = remember { picked }?.takeIf { key -> recent.any { it.launchKey == key } } ?: recent.first().launchKey
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val focus = LocalFrontFocus.current
    val options: (Library.SteamGame) -> Unit = { g -> onOpen(GameRef.key(g)) }
    val press: (Library.SteamGame) -> Unit = { g -> if (pressOn(g, s) == TileHint.OPEN) options(g) else if (g.launchKey !in s.preparingGames) playOrUpdate(ctx, g, s, a) }
    val shelf = rememberHomeShelf()
    val scroll = rememberScrollState()
    // Whether the focus is in the lower half, which the page then shows whole.
    var below by remember { mutableStateOf(false) }
    LaunchedEffect(below, scroll.maxValue) { if (below) scroll.animateScrollTo(scroll.maxValue, Motion.tw(360)) else scroll.animateScrollTo(0, Motion.tw(320)) }
    BoxWithConstraints(modifier.fillMaxSize().background(DeckColors.page)) {
        val side = DeckSide
        val tall = maxHeight > maxWidth
        val room = maxHeight - DeckFooterHeight
        val coverHeight = (room * if (tall) 0.27f else 0.35f).coerceIn(118.dp, 380.dp).coerceAtMost((maxWidth - side * 2) / WIDE_TILE)
        val coverWidth = coverHeight * 2 / 3
        val cardHeight = (room * if (tall) 0.2f else 0.26f).coerceIn(104.dp, 260.dp)
        Box(Modifier.fillMaxSize().bleed()) { HomeArt(game, tall) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val cut = LocalSideCutout.current
        val snap = remember(side, cut, density) { RowSnap(with(density) { (side + cut.first).toPx() }, 0.8f) }
        val row = PaddingValues(start = side + cut.first, end = side + cut.second)
        // The page decides how far down it is, not the item that took the focus.
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides StayPut) {
            // Its own clip leaves little room at the sides, so all of it reaches the edges.
            Column(Modifier.fillMaxSize().bleed().verticalScroll(scroll).padding(top = DeckTopBarHeight + if (tall) 20.dp else 6.dp, bottom = 16.dp + DeckFooterHeight)) {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides snap) {
                    LazyRow(
                        contentPadding = row, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().testTag("deck-recent").onFocusChanged { if (it.hasFocus) below = false }
                            .focusProperties { down = shelf.focusOf(focus) ?: FocusRequester.Default },
                    ) {
                        itemsIndexed(recent, key = { _, g -> g.launchKey }) { i, g ->
                            HomeTile(
                                g, g == game, wide = i == 0, if (i == 0) coverHeight * WIDE_TILE else coverWidth, coverHeight,
                                Modifier.entrance(i + 1, x = 70.dp, y = 0.dp).then(if (g.launchKey == entry) Modifier.firstTile() else Modifier),
                                does = pressOn(g, s), first = i == 0, down = shelf.focusOf(focus), onFocus = { picked = g.launchKey }, onOptions = { options(g) },
                            ) { press(g) }
                        }
                        item(key = "library") { LibraryTile(coverWidth, coverHeight, Modifier.entrance(recent.size + 1, x = 70.dp, y = 0.dp), shelf.focusOf(focus)) { onOpen(DeckNav.LIBRARY) } }
                    }
                }
                HomeShelf(
                    shelf, recent, cardHeight, row, snap, up = focus?.items?.get("recent:${game.launchKey}"),
                    modifier = Modifier.padding(top = if (tall) 26.dp else 10.dp).entrance(5).onFocusChanged { if (it.hasFocus) below = true }, onOpen = onOpen,
                )
            }
        }
        // Tiles going up fade before they reach the clock.
        Box(Modifier.fillMaxWidth().bleed().height(DeckTopBarHeight * 1.5f).graphicsLayer { alpha = (scroll.value / 60.dp.toPx()).coerceIn(0f, 1f) }
            .background(Brush.verticalGradient(0.45f to DeckColors.page, 1f to Color.Transparent)))
    }
}

/** A Steam store header is 460 by 215. */
private const val WIDE_TILE = 460f / 215f

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private val StayPut = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

@Composable
private fun HomeArt(game: Library.SteamGame, tall: Boolean) {
    var settled by remember { mutableStateOf(game) }
    // Passing over a row of covers does not load every picture on the way.
    LaunchedEffect(game) { if (settled != game) { kotlinx.coroutines.delay(110); settled = game } }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Crossfade(settled, animationSpec = Motion.tw(620, easing = androidx.compose.animation.core.LinearOutSlowInEasing), label = "deckHero") { g ->
        val page = DeckColors.page
        Box(Modifier.fillMaxSize().background(page)) {
            val art = g.hero ?: g.art
            if (art == null) Box(Modifier.fillMaxSize().background(artBrush(hueOf(g.name))))
            else {
                // Loaded tiny and drawn large, it is only the game's colours.
                AsyncImage(remember(art) { coil.request.ImageRequest.Builder(ctx).data(art).size(24).build() }, null, contentScale = ContentScale.Crop, filterQuality = androidx.compose.ui.graphics.FilterQuality.High, modifier = Modifier.fillMaxSize())
                if (g.hero != null) AsyncImage(
                    art, null, contentScale = ContentScale.Crop, alignment = HeroAlignment,
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(if (tall) 0.42f else 0.66f)
                        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                        .drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0.35f to Color.Black, 1f to Color.Transparent), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn) },
                )
            }
            Box(Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.verticalGradient(0f to page.copy(alpha = 0.5f), 0.3f to page.copy(alpha = 0.62f), 0.62f to page.copy(alpha = 0.9f), 1f to page.copy(alpha = 0.96f)))
                drawRect(Brush.horizontalGradient(0f to page.copy(alpha = 0.55f), 0.55f to Color.Transparent))
            })
        }
    }
}

@Composable
internal fun isTouch(): Boolean = androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Touch

private const val NEW_FOR_S = 14L * 24 * 3600

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun HomeTile(game: Library.SteamGame, current: Boolean, wide: Boolean, width: Dp, height: Dp, modifier: Modifier, does: TileHint, first: Boolean, down: FocusRequester?, onFocus: () -> Unit, onOptions: () -> Unit, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val pressed by src.collectIsPressedAsState()
    val halfway = does != TileHint.PLAY
    // Its hero with the logo on it is the store's header, only sharp on a large screen.
    val composed = wide && game.hero != null && game.logo != null
    val fresh = remember(game) { game.lastPlayed == 0L && System.currentTimeMillis() / 1000 - game.installedAt in 0 until NEW_FOR_S }
    Column(modifier.width(width)) {
        Capsule(
            game.name, if (wide) game.hero ?: game.art else game.art ?: game.hero, big = current, hot = hot, pressed = pressed, rest = 0.95f,
            modifier = Modifier.paneItem("recent:${game.launchKey}").testTag("recent-${game.launchKey}").onFocusChanged { if (it.isFocused) onFocus() }.tileHint(does)
                .focusProperties { if (down != null) this.down = down; if (first) left = FocusRequester.Cancel }
                .size(width, height).hoverable(src).combinedClickable(src, null, role = Role.Button, onClickLabel = game.name, onClick = onOptions)
                .controllerConfirm(onClick = onClick).controllerOptions(onOptions),
        ) {
            if (composed) {
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.6f), 0.62f to Color.Transparent)))
                AsyncImage(game.logo, null, contentScale = ContentScale.Fit, modifier = Modifier.align(Alignment.CenterStart).padding(start = width * 0.06f).size(width * 0.42f, height * 0.62f))
            }
            if (fresh) Text(
                stringResource(R.string.deck_new_to_library).uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp, color = DeckColors.white, maxLines = 1,
                modifier = Modifier.align(Alignment.TopCenter).background(DeckColors.accent).padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        val shown by animateFloatAsState(if (current) 1f else 0f, Motion.tw(if (current) 260 else 90, if (current) 60 else 0), label = "tileName")
        // The name may run past its cover, over the ones that show none.
        Column(Modifier.height(56.dp).wrapContentWidth(Alignment.Start, unbounded = true).widthIn(max = maxOf(width, height * 1.6f)).padding(top = 8.dp).graphicsLayer { alpha = shown; translationY = -6.dp.toPx() * (1f - shown) }) {
            if (!current) return@Column
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).background(if (halfway) DeckColors.accent else DeckColors.play).clickable(remember { MutableInteractionSource() }, null, onClick = onClick).focusProperties { canFocus = false }, contentAlignment = Alignment.Center) {
                    Icon(if (halfway) Icons.Filled.Download else Icons.Filled.PlayArrow, null, tint = DeckColors.white, modifier = Modifier.size(28.dp))
                }
                Column {
                    Text(game.name, fontSize = 19.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("deck-game-name"))
                    Text((playedSpan(game.lastPlayed)?.let { stringResource(R.string.deck_last_played, it) } ?: stringResource(R.string.games_never_played)).uppercase(),
                        fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, color = DeckColors.text, maxLines = 1)
                }
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun LibraryTile(width: Dp, height: Dp, modifier: Modifier, down: FocusRequester?, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.93f else if (hot) 1f else 0.93f, Motion.sp(0.62f, 520f), label = "libraryTile")
    val fill by animateColorAsState(if (hot) DeckColors.white else DeckColors.raised.copy(alpha = 0.78f), Motion.tw(160), label = "libraryTileFill")
    val ink by animateColorAsState(if (hot) DeckColors.page else DeckColors.text, Motion.tw(160), label = "libraryTileInk")
    Column(
        modifier.paneItem("recent:library").testTag("deck-open-library").tileHint(TileHint.OPEN).focusProperties { if (down != null) this.down = down; right = FocusRequester.Cancel }.size(width, height).glideBorder(hot, CapsuleShape, DeckColors.white, hotWidth = 3.dp, hotFillAlpha = 0f)
            .graphicsLayer { scaleX = scale; scaleY = scale }.clip(CapsuleShape).background(fill)
            .hoverable(src).clickable(src, null, role = Role.Button, onClick = onClick).controllerConfirm(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Icon(Icons.Filled.GridView, null, tint = ink, modifier = Modifier.size(28.dp))
        Text(stringResource(R.string.deck_see_library), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 6.dp))
    }
}

@Composable
internal fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, key: String, modifier: Modifier = Modifier, size: Dp = 48.dp, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, Motion.sp(0.5f, 700f), label = "roundScale")
    val fill by animateColorAsState(if (hot) DeckColors.white else DeckColors.raised.copy(alpha = 0.85f), Motion.tw(150), label = "roundFill")
    val ink by animateColorAsState(if (hot) DeckColors.page else DeckColors.white, Motion.tw(150), label = "roundInk")
    val turn by animateFloatAsState(if (hot && icon == Icons.Filled.Settings) 60f else 0f, Motion.sp(0.55f, 260f), label = "roundTurn")
    Box(
        modifier.paneItem("btn:$key").testTag(key).size(size).glideBorder(hot, Shape12, DeckColors.white, hotFillAlpha = 0f).graphicsLayer { scaleX = scale; scaleY = scale }.clip(Shape12).background(fill)
            .hoverable(src).clickable(src, null, role = Role.Button, onClick = onClick).controllerConfirm(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = ink, modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = turn }) }
}
