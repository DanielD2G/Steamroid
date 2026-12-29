package com.droiddeck.launcher.ui

import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.R
import com.droiddeck.launcher.stores.Store

/** The page of a game, or one opened from it. */
internal fun ofGame(page: String) = page.startsWith("app:") || page.startsWith("$PATCHES_PAGE:")

/** The page on screen and what Back goes through from it. Each page is in it once, so going back always ends; those of the menu start over. */
internal data class Trail(val page: String, val past: List<String> = emptyList()) {
    fun to(next: String): Trail = when {
        plain(next) == plain(page) -> this
        next in DeckNav.ROOTS -> Trail(next)
        else -> Trail(next, (past + page).filterNot { plain(it) == plain(next) || plain(it) == "$PATCHES_PAGE:${plain(next)}" })
    }

    /** Null where there is nowhere to go back to. */
    fun back(): Trail? = when {
        page.startsWith("$PATCHES_PAGE:") -> page.substringAfter(':').let { game -> past.partition { plain(it) == plain(game) }.let { (same, rest) -> Trail(same.lastOrNull() ?: game, rest) } }
        past.isNotEmpty() -> Trail(past.last(), past.dropLast(1))
        page != DeckNav.HOME -> Trail(DeckNav.HOME)
        else -> null
    }

    companion object {
        /** The same for the two names a game's page has: the one of the library and the one of the store. */
        fun plain(page: String): String = page.replace("app:${Store.STEAM.id}:", "app:")

        val Saver = listSaver<Trail, String>({ listOf(it.page) + it.past }, { Trail(it.first(), it.drop(1)) })
    }
}

@Composable
internal fun DeckPages(
    s: FrontEndState, a: FrontEndActions, selected: String, before: String, onSelect: (String) -> Unit, onBack: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalNarrowPane provides (maxWidth < NarrowPaneWidth)) {
            val held = rememberSaveableStateHolder()
            AnimatedContent(selected, transitionSpec = { pageMove(initialState, targetState) }, label = "deckPage") { key ->
                val inset = Modifier.fillMaxSize().padding(top = DeckTopBarHeight)
                when {
                    key.startsWith("app:") -> DeckGamePage(key, s, a, stringResource(if (ofGame(before)) R.string.deck_hint_back else deckPageTitle(before)), onBack)
                    key.startsWith("$PATCHES_PAGE:") -> PatchesPage(key.substringAfter(':'), s)
                    key.startsWith("${DeckNav.NEWS}:") -> NewsPage(key.substringAfter(':'), s, inset)
                    key == DeckNav.LIBRARY -> held.SaveableStateProvider(key) { DeckLibrary(s, a, onSelect) }
                    key == DeckNav.DOWNLOADS -> DownloadsPage(s, a, Modifier.fillMaxSize())
                    key == DeckNav.FRIENDS -> FriendsPage(inset)
                    key == DeckNav.PROFILE -> ProfilePage(inset)
                    DeckNav.isBrowser(key) -> BrowserPage(inset.padding(bottom = DeckFooterHeight), onBack)
                    key == DeckNav.SETTINGS -> Box(inset) { SetupPanel(s, a) }
                    else -> held.SaveableStateProvider(key) { DeckHome(s, a, onSelect) }
                }
            }
        }
    }
}

private fun depth(page: String): Int = if (page.startsWith("$PATCHES_PAGE:")) 2 else if (page.startsWith("app:") || page.startsWith("${DeckNav.NEWS}:") || page == DeckNav.WEB) 1 else 0

/** Going into something comes towards the player and leaving it goes back; pages of the menu slide past each other in its order. */
private fun pageMove(from: String, to: String): ContentTransform {
    val deeper = depth(to) - depth(from)
    if (deeper != 0) {
        val (start, end) = if (deeper > 0) 0.94f to 1.05f else 1.05f to 0.95f
        return (fadeIn(Motion.tw(260, 40)) + scaleIn(Motion.tw(360), start)).togetherWith(fadeOut(Motion.tw(170)) + scaleOut(Motion.tw(300), end)).run { ContentTransform(targetContentEnter, initialContentExit, targetContentZIndex, null) }
    }
    val way = if (DeckNav.ROOTS.indexOf(to) >= DeckNav.ROOTS.indexOf(from)) 1 else -1
    return (fadeIn(Motion.tw(260, 50)) + slideInHorizontally(Motion.tw(380)) { way * it / 14 }).togetherWith(fadeOut(Motion.tw(130)) + slideOutHorizontally(Motion.tw(260)) { -way * it / 22 }).run { ContentTransform(targetContentEnter, initialContentExit, targetContentZIndex, null) }
}
