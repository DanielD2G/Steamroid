package com.droiddeck.launcher.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import com.droiddeck.launcher.steam.SteamFacts
import com.droiddeck.launcher.steam.SteamPeople
import com.droiddeck.launcher.steam.SteamPeople.Group
import com.droiddeck.launcher.steam.SteamPeople.Person
import com.droiddeck.launcher.steam.SteamProfile
import com.droiddeck.launcher.steam.SteamWeb
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.StoresState

/** The account's friends: who asks to be one, who plays, who is there and who is not. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FriendsPage(modifier: Modifier) {
    val me = SteamProfile.current
    if (me == null || StoresState.steamRefused) { SignInFirst(R.string.friends_sign_in, modifier); return }
    val web = rememberSteamPage()
    val side = DeckSide
    val footer = DeckFooterHeight
    val density = LocalDensity.current
    val off = SteamPeople.status == SteamPeople.Status.OFFLINE
    val friends = SteamPeople.friends?.takeIf { !off }
    val groups = remember(friends) { friends.orEmpty().groupBy { it.group } }
    val status: @Composable (Modifier) -> Unit = { choice ->
        Column(Modifier.fillMaxWidth().card()) {
            StatusRow(choice) { RowButton(stringResource(R.string.profile_add_friends), "friends-add") { web(SteamWeb.addFriends(me.id)) } }
        }
    }
    if (friends.isNullOrEmpty()) Column(modifier.padding(horizontal = side).padding(top = 10.dp, bottom = footer)) {
        status(Modifier.paneEntry())
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(stringResource(when {
                off -> R.string.friends_offline
                !SteamPeople.reachable -> R.string.friends_unreachable
                friends == null -> R.string.friends_loading
                else -> R.string.friends_none
            }), fontSize = 17.sp, lineHeight = 24.sp, color = DeckColors.dim, textAlign = TextAlign.Center, modifier = Modifier.testTag("friends-empty"))
        }
    } else CompositionLocalProvider(LocalBringIntoViewSpec provides with(density) { remember(density, footer) { RowSnap(56.dp.toPx(), 1f, footer.toPx() + 24.dp.toPx()) } }) {
        val first = groups[Group.entries.first { it in groups }]?.first()?.id
        LazyVerticalGrid(
            GridCells.Adaptive(300.dp), modifier.testTag("friends-list"),
            contentPadding = PaddingValues(start = side, top = 10.dp, end = side, bottom = 28.dp + footer),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "status", span = { GridItemSpan(maxLineSpan) }) { status(Modifier) }
            for (group in Group.entries) {
                val people = groups[group] ?: continue
                item(key = group.name, span = { GridItemSpan(maxLineSpan) }) { GroupTitle(stringResource(group.label), people.size.toString()) }
                items(people, key = { it.id }, contentType = { "friend" }) { FriendCard(it, me.id, if (it.id == first) Modifier.paneEntry() else Modifier, web) }
            }
        }
    }
}

@Composable
private fun FriendCard(person: Person, me: String, modifier: Modifier, web: (String) -> Unit) {
    val game = rememberGamePage()
    if (person.app != 0 && gameName(person) == null) LaunchedEffect(person.app) { SteamFacts.findTitle(person.app) }
    val group = person.group
    val ink = when (group) { Group.PLAYING -> StatusInk.playing; Group.ONLINE -> StatusInk.online; else -> StatusInk.offline }
    val id = person.id.toULong().toString()
    val profile = { web(SteamWeb.profile(id)) }
    // With only one thing to do there is nothing to choose.
    val choice = group == Group.REQUESTS || person.app != 0
    var open by remember(choice) { mutableStateOf(false) }
    Box {
        PictureCard(person.name, doing(person), "friend-$id", modifier, shape = 1f, lit = open, faint = group == Group.OFFLINE, mark = ink,
            titleInk = if (group == Group.PLAYING || group == Group.ONLINE) ink else DeckColors.text, detailInk = if (group == Group.PLAYING) ink else DeckColors.dim,
            onClick = { if (choice) open = true else profile() }) {
            if (person.avatar != null) AsyncImage(person.avatar, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
        if (choice) AnchoredMenu(open, onDismiss = { open = false }, title = person.name) { first ->
            if (group == Group.REQUESTS) MenuItem(stringResource(R.string.friends_requests), focusRequester = first) { open = false; web("${SteamWeb.profile(me)}friends/pending") }
            MenuItem(stringResource(R.string.profile_view), focusRequester = first.takeUnless { group == Group.REQUESTS }, modifier = Modifier.testTag("friend-profile")) { open = false; profile() }
            if (person.app != 0) MenuItem(stringResource(R.string.friends_game_page), detail = gameName(person)) {
                open = false
                game(person.app)
            }
        }
    }
}

private fun gameName(person: Person): String? = person.game.ifEmpty { StoresState.library[Store.STEAM]?.firstOrNull { it.id == person.app.toString() }?.title ?: SteamFacts.titles[person.app] }

@Composable
private fun doing(person: Person): String = when (person.group) {
    Group.REQUESTS -> stringResource(R.string.friends_request)
    Group.PLAYING -> gameName(person) ?: stringResource(R.string.status_in_game)
    Group.ONLINE -> stringResource(when (person.state) { 2 -> R.string.status_busy; 3 -> R.string.status_away; 4 -> R.string.status_snooze; else -> R.string.status_online })
    Group.OFFLINE -> if (person.seen > 0) stringResource(R.string.friends_last_online, android.text.format.DateUtils.getRelativeTimeSpanString(
        person.seen * 1000, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()) else stringResource(R.string.status_offline)
}
