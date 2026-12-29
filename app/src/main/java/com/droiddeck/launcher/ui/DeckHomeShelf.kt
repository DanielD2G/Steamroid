package com.droiddeck.launcher.ui

import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.frontend.SteamFeatured
import com.droiddeck.launcher.frontend.SteamNews
import kotlinx.coroutines.launch

internal enum class ShelfTab(val title: Int) { NEWS(R.string.deck_tab_news), RECOMMENDED(R.string.deck_tab_recommended) }

/** The lower half of the home page: which tabs have something in them, and the one shown. */
internal class HomeShelfState(private val chosen: MutableState<ShelfTab>) {
    val tabs: List<ShelfTab> get() = ShelfTab.entries.filter { if (it == ShelfTab.NEWS) SteamNews.posts.isNotEmpty() else SteamFeatured.games.isNotEmpty() }
    var tab: ShelfTab?
        get() = tabs.let { if (chosen.value in it) chosen.value else it.firstOrNull() }
        set(value) { if (value != null) chosen.value = value }

    fun focusOf(focus: FrontFocus?): FocusRequester? = tab?.let { focus?.items?.get(key(it)) }
    fun key(tab: ShelfTab) = "home-tab:${tab.name}"
}

@Composable
internal fun rememberHomeShelf(): HomeShelfState {
    val chosen = rememberSaveable { mutableStateOf(ShelfTab.NEWS) }
    return remember { HomeShelfState(chosen) }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun HomeShelf(shelf: HomeShelfState, games: List<Library.SteamGame>, height: Dp, row: PaddingValues, snap: BringIntoViewSpec, up: FocusRequester?, modifier: Modifier, onOpen: (String) -> Unit) {
    val now = shelf.tab ?: return
    val ctx = LocalContext.current
    val posts = SteamNews.posts
    val featured = SteamFeatured.games
    val names = remember(games) { games.associate { it.appId to it.name } }
    Column(modifier.fillMaxWidth()) {
        val strip = rememberTabStrip()
        Row(Modifier.align(Alignment.CenterHorizontally).tabStrip(strip), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (tab in shelf.tabs) {
                val key = shelf.key(tab)
                StripTab(
                    stringResource(tab.title), tab, tab == now, strip,
                    Modifier.paneItem(key).testTag(key).onFocusChanged { if (it.isFocused) shelf.tab = tab }.focusProperties { if (up != null) this.up = up; if (tab == shelf.tabs.first()) left = FocusRequester.Cancel; if (tab == shelf.tabs.last()) right = FocusRequester.Cancel },
                ) { shelf.tab = tab }
            }
        }
        val back = shelf.focusOf(LocalFrontFocus.current)
        CompositionLocalProvider(LocalBringIntoViewSpec provides snap) {
            AnimatedContent(now, Modifier.fillMaxWidth().padding(top = 14.dp), transitionSpec = {
                val way = if (targetState > initialState) 1 else -1
                (fadeIn(Motion.tw(240, 40)) + slideInHorizontally(Motion.tw(340)) { way * it / 16 }).togetherWith(fadeOut(Motion.tw(110)))
            }, label = "homeShelf") { tab ->
                LazyRow(Modifier.fillMaxWidth().testTag("home-shelf"), contentPadding = row, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (tab == ShelfTab.NEWS) items(posts, key = { it.id }) { post ->
                        ShelfCard("news:${post.id}", post.image, post.title, listOfNotNull(names[post.appId], playedSpan(post.at)).joinToString("  ·  "), height, 16f / 9f, back, post == posts.first(), post == posts.last()) { onOpen("${DeckNav.NEWS}:${post.id}") }
                    } else items(featured, key = { it.appId }) { game ->
                        ShelfCard("featured:${game.appId}", game.art, game.name, "", height, 2f / 3f, back, game == featured.first(), game == featured.last()) { openUrl(ctx, "https://store.steampowered.com/app/${game.appId}/") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ShelfCard(key: String, art: String, title: String, detail: String, height: Dp, shape: Float, up: FocusRequester?, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val pressed by src.collectIsPressedAsState()
    Column(Modifier.width(height * shape)) {
        Capsule(
            title, art, big = hot, hot = hot, pressed = pressed, rest = 0.97f,
            modifier = Modifier.paneItem(key).testTag(key).tileHint(TileHint.OPEN).focusProperties { if (up != null) this.up = up; down = FocusRequester.Cancel; if (first) left = FocusRequester.Cancel; if (last) right = FocusRequester.Cancel }.size(height * shape, height)
                .hoverable(src).clickable(src, null, role = Role.Button, onClickLabel = title, onClick = onClick).controllerConfirm(onClick = onClick),
        )
        val light by animateFloatAsState(if (hot) 1f else 0.75f, Motion.tw(160), label = "shelfCard")
        Column(Modifier.padding(top = 8.dp).graphicsLayer { alpha = light }) {
            Text(title, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, color = DeckColors.white, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Kept when empty, so both tabs are as tall and the page does not move between them.
            Text(detail.ifEmpty { " " }, fontSize = 13.sp, lineHeight = 17.sp, color = DeckColors.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** One post, read inside the app. The stick and the d-pad scroll it. */
@Composable
internal fun NewsPage(id: String, s: FrontEndState, modifier: Modifier) {
    val post = SteamNews.posts.firstOrNull { it.id == id } ?: return
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val blocks = remember(post) { SteamNews.blocks(post.body) }
    Box(
        modifier.testTag("news-page").onPreviewKeyEvent {
            val way = when (it.nativeKeyEvent.keyCode) { KeyEvent.KEYCODE_DPAD_DOWN -> 1; KeyEvent.KEYCODE_DPAD_UP -> -1; else -> return@onPreviewKeyEvent false }
            if (it.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) scope.launch { scroll.animateScrollBy(way * scroll.viewportSize * 0.4f, Motion.tw(260)) }
            true
        }.paneItem("news-page").focusable(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 820.dp).fillMaxWidth().padding(start = DeckSide, end = DeckSide, top = 12.dp, bottom = 12.dp + DeckFooterHeight), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                AsyncImage(post.image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(CapsuleShape).background(DeckColors.raised))
                Text(post.title, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = DeckColors.white)
                Text(listOfNotNull(s.steamGames.firstOrNull { it.appId == post.appId }?.name, playedSpan(post.at)).joinToString("  ·  "), fontSize = 14.sp, color = DeckColors.dim)
                for (b in blocks) when (b) {
                    is SteamNews.Block.Heading -> Text(b.text, fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, modifier = Modifier.padding(top = 8.dp))
                    is SteamNews.Block.Text -> Text(b.text, fontSize = 16.sp, lineHeight = 25.sp, color = DeckColors.text)
                    is SteamNews.Block.Picture -> AsyncImage(b.url, null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().clip(CapsuleShape))
                }
            }
        }
    }
}
