package com.droiddeck.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import com.droiddeck.launcher.steam.SteamFacts
import com.droiddeck.launcher.steam.SteamLogin
import com.droiddeck.launcher.steam.SteamPeople
import com.droiddeck.launcher.steam.SteamProfile
import com.droiddeck.launcher.steam.SteamWeb
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.StoresState

internal object StatusInk {
    val playing = Color(0xFF90BA3C)
    val online = Color(0xFF57CBDE)
    val offline = DeckColors.dim

    fun of(status: SteamPeople.Status) = if (status == SteamPeople.Status.ONLINE || status == SteamPeople.Status.AWAY) online else offline
}

/** Opens one of Steam's pages over this one. */
@Composable
internal fun rememberSteamPage(): (String) -> Unit {
    val activity = LocalContext.current.findActivity()
    val show = LocalShowSection.current
    return { url -> if (activity != null) { SteamBrowser.visit(activity, url); show(DeckNav.WEB) } }
}

/** Opens the page of a game: the one here when the account has it, or else Steam's. */
@Composable
internal fun rememberGamePage(): (Int) -> Unit {
    val show = LocalShowSection.current
    val web = rememberSteamPage()
    return { app -> if (StoresState.library[Store.STEAM]?.any { it.id == app.toString() } == true) show("app:${Store.STEAM.id}:$app") else web(SteamWeb.app(app)) }
}

/** How the account shows to other people, with what else goes at the end of the row. */
@Composable
internal fun StatusRow(choice: Modifier = Modifier, more: (@Composable RowScope.() -> Unit)? = null) = SettingsRow(
    stringResource(R.string.status_title), stringResource(R.string.status_hint), stacked = if (more == null) LocalNarrowPane.current else DeckStacked,
) {
    val ctx = LocalContext.current
    val host = rememberMenuHost()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f, fill = false)) {
            ChoiceChip(host, "status", stringResource(R.string.status_title), SteamPeople.Status.entries.map { it to stringResource(it.label) }, SteamPeople.status, modifier = choice,
                details = mapOf(SteamPeople.Status.INVISIBLE to stringResource(R.string.status_invisible_hint), SteamPeople.Status.OFFLINE to stringResource(R.string.status_offline_hint))) { SteamPeople.choose(ctx, it) }
        }
        more?.invoke(this)
    }
}

/** A button at the end of a row, as wide as every control there, or as wide as fits when there are two. */
@Composable
internal fun RowScope.RowButton(text: String, id: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    SecondaryButton(text, compact = true, modifier = modifier.weight(1f, fill = false).width(ControlWidth).testTag(id), onClick = onClick)

/** The account as Steam's own page of it shows it: who it is, how it shows, its money, and what it plays. */
@Composable
internal fun ProfilePage(modifier: Modifier) {
    val ctx = LocalContext.current
    val profile = SteamProfile.current
    if (profile == null || StoresState.steamRefused) { SignInFirst(R.string.deck_welcome_sign_in, modifier); return }
    val web = rememberSteamPage()
    val open = rememberGamePage()
    val stacked = DeckStacked
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(profile.id) { SteamFacts.load(ctx) }
    val login = remember(profile.id) { SteamLogin.account(ctx)?.name }
    val time = SteamFacts.time
    Column(
        modifier.pageScroll(rememberScrollState(), bottom = DeckFooterHeight).padding(horizontal = DeckSide).padding(top = 10.dp, bottom = 24.dp + DeckFooterHeight),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val view: @Composable RowScope.() -> Unit = { RowButton(stringResource(R.string.profile_view), "profile-view", Modifier.paneEntry()) { web(SteamWeb.profile(profile.id)) } }
        Column(Modifier.fillMaxWidth().entrance(0).card()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(profile, 104.dp, shape = RectangleShape)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(profile.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (SteamPeople.offline) Text(stringResource(R.string.black_no_connection), fontSize = 15.sp, color = DeckColors.dim)
                    else Text(stringResource(SteamPeople.status.label), fontSize = 15.sp, color = StatusInk.of(SteamPeople.status))
                    SteamFacts.level?.let { Level(it, SteamFacts.badge) }
                }
                if (!stacked) Row(Modifier.padding(end = 14.dp), content = view)
            }
            if (stacked) Row(Modifier.padding(14.dp), content = view)
        }
        Column(Modifier.fillMaxWidth().entrance(1).card()) { StatusRow() }
        if (time != null) Facts(listOf(
            stringResource(R.string.profile_games) to "%,d".format(time.games),
            stringResource(R.string.profile_played) to "%,d".format(time.played),
            stringResource(R.string.profile_time) to stringResource(R.string.profile_hours, SteamFacts.hours(time.minutes)),
            stringResource(R.string.profile_fortnight) to stringResource(R.string.profile_hours, SteamFacts.hours(time.fortnight)),
        ), Modifier.entrance(2))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).entrance(3), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val balance = SteamPeople.wallet?.let { stringResource(R.string.profile_balance, it.text) } ?: stringResource(R.string.profile_balance_unknown)
            Tile(Icons.Filled.CreditCard, stringResource(R.string.profile_funds), balance, "profile-funds", Modifier.weight(1f)) { web(SteamWeb.FUNDS) }
            Tile(Icons.Filled.VisibilityOff, stringResource(R.string.profile_privacy), stringResource(R.string.profile_privacy_hint), "profile-privacy", Modifier.weight(1f)) { web(SteamWeb.privacy(profile.id)) }
            Tile(Icons.Filled.Edit, stringResource(R.string.profile_details), stringResource(R.string.profile_details_hint), "profile-details", Modifier.weight(1f)) { web(SteamWeb.ACCOUNT) }
        }
        Column(Modifier.fillMaxWidth().entrance(4).card()) {
            SettingsRow(stringResource(R.string.profile_friend_code, SteamFacts.friendCode(profile.id)), null) {
                Row { RowButton(stringResource(R.string.profile_add_friends), "profile-add-friends") { web(SteamWeb.addFriends(profile.id)) } }
            }
            SettingsRow(stringResource(R.string.profile_account, login ?: profile.name), null, stacked = DeckStacked) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RowButton(stringResource(R.string.account_sign_out), "account-sign-out") { leaving = true }
                    RowButton(stringResource(R.string.account_switch), "account-switch") { StoresState.signIn(ctx, Store.STEAM) }
                }
            }
        }
        if (time != null && time.recent.isNotEmpty()) {
            GroupTitle(stringResource(R.string.profile_recent))
            for ((i, game) in time.recent.withIndex()) RecentGame(game, Modifier.entrance(5 + i)) { open(game.app) }
        }
    }
    if (leaving) SignOutDialog { leaving = false }
}

@Composable
internal fun SignInFirst(text: Int, modifier: Modifier) {
    val why = if (StoresState.steamRefused) R.string.steam_sign_in_again else text
    val ctx = LocalContext.current
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp).padding(horizontal = DeckSide), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(stringResource(why), fontSize = 17.sp, lineHeight = 24.sp, color = DeckColors.text, textAlign = TextAlign.Center)
            PrimaryButton(stringResource(R.string.deck_library_sign_in_button), modifier = Modifier.paneEntry().testTag("sign-in")) { StoresState.signIn(ctx, Store.STEAM) }
        }
    }
}

/** What the account has played, all in one row or in two where there is no room. */
@Composable
private fun Facts(facts: List<Pair<String, String>>, modifier: Modifier) = Column(modifier.fillMaxWidth().card().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    for (row in facts.chunked(if (LocalNarrowPane.current) 2 else facts.size)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((label, value) in row) Stat(label, value, Modifier.weight(1f))
    }
}

@Composable
private fun Level(level: Int, badge: SteamFacts.Badge?) = Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Box(Modifier.size(if (level < 100) 28.dp else if (level < 1000) 34.dp else 42.dp).border(2.dp, levelInk(level), CircleShape), contentAlignment = Alignment.Center) {
        Text("$level", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = DeckColors.white)
    }
    if (badge == null) Text(stringResource(R.string.profile_level), fontSize = 13.sp, color = DeckColors.dim)
    else {
        AsyncImage(badge.icon, null, Modifier.size(28.dp))
        Text(badge.name, fontSize = 13.sp, color = DeckColors.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Steam colours the ring of a level by its tens. */
internal fun levelInk(level: Int): Color = listOf(
    0xFF9B9B9B, 0xFFC02942, 0xFFD95B43, 0xFFFECC23, 0xFF467A3C, 0xFF4E8DDB, 0xFF7652C9, 0xFFC252C9, 0xFF542437, 0xFF997C52,
)[level / 10 % 10].let(::Color)

@Composable
private fun Tile(icon: ImageVector, title: String, detail: String, id: String, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    Column(
        modifier.fillMaxHeight().testTag(id).card().then(if (hot) Modifier.background(DeckColors.white) else Modifier)
            .hoverable(src).clickable(src, null, role = Role.Button, onClick = onClick).controllerConfirm(onClick = onClick).padding(horizontal = 10.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val ink = if (hot) DeckColors.page else DeckColors.white
        Icon(icon, null, tint = ink, modifier = Modifier.padding(bottom = 4.dp).size(30.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center, maxLines = 2)
        Text(detail, fontSize = 12.sp, color = if (hot) ink.copy(alpha = 0.7f) else DeckColors.dim, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecentGame(game: SteamFacts.Played, modifier: Modifier, onClick: () -> Unit) {
    val total = SteamFacts.hours(game.minutes.toLong())
    val time = if (game.fortnight > 0) stringResource(R.string.profile_game_recent, SteamFacts.hours(game.fortnight.toLong()), total) else stringResource(R.string.profile_game_time, total)
    PictureCard(game.name, listOfNotNull(playedSpan(game.last)?.replaceFirstChar { it.uppercase() }, time).joinToString(" · "), "profile-game-${game.app}", modifier, onClick = onClick) {
        FirstArt(wideArt(null, game.app.toString(), hero = false), Modifier.matchParentSize())
    }
}
