package com.droiddeck.launcher.ui

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.R

/** Pages of the launcher. The main menu lists [ROOTS]; the rest open from Settings. */
internal object DeckNav {
    const val HOME = "steam"
    const val LIBRARY = "games"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "setup"
    const val NEWS = "news"
    const val STORE = "store"
    const val FRIENDS = "friends"
    const val PROFILE = "profile"
    /** A page of Steam opened from another page, where Back returns. */
    const val WEB = "web"
    val ROOTS = listOf(HOME, LIBRARY, STORE, FRIENDS, DOWNLOADS, SETTINGS)

    fun isBrowser(page: String) = page == STORE || page == WEB

    var menuOpen by mutableStateOf(false)

    /** Set while the launcher can show its menu; returns whether the press was used. */
    @Volatile var menuKey: (() -> Boolean)? = null
}

internal object DeckColors {
    val bar = Color(0xFF0B0F14)
    val page = Color(0xFF0E141B)
    val raised = Color(0xFF23262E)
    val menu = Color(0xFF171D25)
    val play = Color(0xFF59BF40)
    val accent = Color(0xFF1A9FFF)
    val white = Color(0xFFFFFFFF)
    val dim = Color(0xFF8B929A)
    val text = Color(0xFFDCDEDF)
}

/** A tablet or a television has room for bars that read from a sofa. */
internal fun deckRoomy(smallestWidthDp: Int): Boolean = smallestWidthDp >= 600
internal fun deckFooterHeight(smallestWidthDp: Int): androidx.compose.ui.unit.Dp = if (deckRoomy(smallestWidthDp)) 50.dp else 40.dp

internal val DeckRoomy: Boolean @Composable get() = deckRoomy(LocalConfiguration.current.smallestScreenWidthDp)
internal val DeckTopBarHeight: androidx.compose.ui.unit.Dp @Composable get() = if (DeckRoomy) 60.dp else 44.dp
/** The edge every page keeps, so that the top bar, the tabs and the content start and end at the same place. */
internal val DeckSide: androidx.compose.ui.unit.Dp @Composable get() = if (DeckRoomy) 32.dp else if (LocalConfiguration.current.screenWidthDp < NarrowPaneWidth.value) 16.dp else 24.dp
internal val DeckFooterHeight: androidx.compose.ui.unit.Dp @Composable get() = deckFooterHeight(LocalConfiguration.current.smallestScreenWidthDp)

internal fun deckPageTitle(page: String): Int = when (page) {
    DeckNav.LIBRARY -> R.string.rail_games
    DeckNav.DOWNLOADS -> R.string.stores_tab_downloads
    DeckNav.SETTINGS -> R.string.setup_title
    DeckNav.NEWS -> R.string.deck_tab_news
    DeckNav.STORE, DeckNav.WEB -> R.string.deck_store
    DeckNav.FRIENDS -> R.string.deck_friends
    DeckNav.PROFILE -> R.string.deck_profile
    else -> R.string.deck_home
}

internal class DeviceStatus(val time: String, val percent: Int, val charging: Boolean)

@Composable
internal fun rememberDeviceStatus(): DeviceStatus {
    val ctx = LocalContext.current
    fun read(battery: Intent?): DeviceStatus {
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = (battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return DeviceStatus(android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date()), if (level < 0) -1 else level * 100 / scale, plugged)
    }
    var status by remember { mutableStateOf(read(null)) }
    DisposableEffect(ctx) {
        var battery: Intent? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) battery = intent
                status = read(battery)
            }
        }
        battery = ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
        })
        status = read(battery)
        onDispose { ctx.unregisterReceiver(receiver) }
    }
    return status
}

/** Hides what scrolls under the top bar, which has no colour of its own over a game's art. Goes before the scroll. [firm] takes the soft edge away. */
@Composable
internal fun Modifier.underTopBar(scroll: ScrollState, firm: () -> Float = { 0f }): Modifier {
    val bar = DeckTopBarHeight
    return drawWithContent {
        drawContent()
        val shown = (scroll.value / bar.toPx()).coerceIn(0f, 1f)
        val end = bar.toPx() * (1.35f - 0.35f * firm())
        if (shown > 0f) drawRect(Brush.verticalGradient(0f to DeckColors.page, (bar.toPx() / end).coerceAtMost(0.999f) to DeckColors.page, 1f to DeckColors.page.copy(alpha = 0f), endY = end), size = Size(size.width, end), alpha = shown)
    }
}

@Composable
internal fun DeckTopBar(s: FrontEndState, page: String, modifier: Modifier = Modifier, top: PageTop? = null, onSearch: (() -> Unit)?, onDownloads: () -> Unit, onProfile: () -> Unit) {
    val status = rememberDeviceStatus()
    val roomy = DeckRoomy
    Row(
        modifier.fillMaxWidth().height(DeckTopBarHeight).padding(horizontal = DeckSide),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (roomy) 20.dp else 14.dp),
    ) {
        if (top != null) {
            val name = top.name
            val visible by remember(name) { derivedStateOf { name != null && name.shown() > 0f } }
            if (name != null && visible) Text(name.text, fontSize = if (roomy) 21.sp else 17.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).graphicsLayer { alpha = name.shown(); translationY = 8.dp.toPx() * (1f - name.shown()) }.testTag("deck-title"))
            else Spacer(Modifier.weight(1f))
        } else if (DeckNav.isBrowser(page)) BrowserBar(Modifier.weight(1f))
        else if (page == DeckNav.HOME) {
            SteamroidMark(if (roomy) 28.dp else 23.dp)
            Wordmark(if (roomy) 21.dp else 17.dp, Modifier.weight(1f), DeckColors.white)
        }
        else Text(stringResource(deckPageTitle(page)), fontSize = if (roomy) 21.sp else 17.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag("deck-title"))
        if (page == DeckNav.HOME && onSearch != null) IconAction(Icons.Filled.Search, stringResource(R.string.stores_search_library), "deck-search",
            size = if (roomy) 40.dp else 32.dp, glyph = if (roomy) 24.dp else 19.dp, bare = true, onClick = onSearch)
        if (s.storeDownloadsActive > 0 && page != DeckNav.DOWNLOADS) DownloadsButton(if (roomy) 38.dp else 28.dp, onDownloads)
        // On a narrow screen the browser leaves the room to the name of the site.
        if (status.percent >= 0 && !(top == null && DeckNav.isBrowser(page) && LocalNarrowPane.current)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${status.percent}%", fontSize = if (roomy) 16.sp else 13.sp, fontWeight = FontWeight.SemiBold, color = DeckColors.white, maxLines = 1)
            Icon(if (status.charging) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryFull, null, tint = DeckColors.white, modifier = Modifier.size(if (roomy) 22.dp else 17.dp))
        }
        Text(status.time, fontSize = if (roomy) 19.sp else 15.sp, fontWeight = FontWeight.SemiBold, color = DeckColors.white, maxLines = 1)
        AccountButton(if (roomy) 38.dp else 28.dp, onProfile)
    }
}

/** The bottom bar's glass: [page] blurred behind it, under a shade that starts above the bar and has no edge. */
@Composable
internal fun FooterGlass(page: GraphicsLayer, modifier: Modifier = Modifier) {
    val left = LocalSideCutout.current.first
    val blurs = android.os.Build.VERSION.SDK_INT >= 32
    val bar = DeckFooterHeight
    Box(modifier.fillMaxWidth().bleed().height(bar + FooterShade)) {
        if (blurs) Box(
            Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Transparent, FooterShade.toPx() / size.height to Color.Black), blendMode = BlendMode.DstIn)
            },
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { renderEffect = BlurEffect(22.dp.toPx(), 22.dp.toPx(), TileMode.Clamp); clip = true }.drawBehind {
                if (drawsLayers) translate(left.toPx(), size.height - page.size.height) { drawLayer(page) }
            })
        }
        Box(Modifier.fillMaxSize().drawBehind {
            val firm = if (blurs && drawsLayers) 0.5f else 0.86f
            drawRect(Brush.verticalGradient(0f to Color.Transparent, FooterShade.toPx() / size.height to DeckColors.bar.copy(alpha = firm), 1f to DeckColors.bar.copy(alpha = (firm + 0.22f).coerceAtMost(0.94f))))
        })
    }
}

private val FooterShade = 26.dp

/** A software canvas, as in the previews, throws on a [GraphicsLayer]. */
internal val DrawScope.drawsLayers: Boolean get() = drawContext.canvas.nativeCanvas.isHardwareAccelerated

/** A controller button and what it does, as in the bottom bar of SteamOS. */
internal class DeckHint(val button: String, val label: Int, val onClick: (() -> Unit)? = null)

@Composable
internal fun DeckFooter(hints: List<DeckHint>, modifier: Modifier = Modifier, onMenu: () -> Unit) {
    BoxWithConstraints(modifier) {
    // The tabs and the search have their own buttons on screen, so their hints are the first to go.
    val room = maxWidth
    Row(
        Modifier.fillMaxWidth().height(DeckFooterHeight).blockTouches().padding(horizontal = DeckSide - 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FooterItem("≡", stringResource(R.string.deck_menu), pill = true, modifier = Modifier.testTag("deck-menu-button"), onClick = onMenu)
        Spacer(Modifier.weight(1f))
        for (h in hints) if (room >= 600.dp || h.button.length == 1 && (room >= 480.dp || h.button != "X")) androidx.compose.runtime.key(h.button) { FooterItem(h.button, stringResource(h.label), pill = h.button.length > 1, onClick = h.onClick) }
    }
    }
}

@Composable
internal fun FooterItem(button: String, label: String, pill: Boolean = false, modifier: Modifier = Modifier, onClick: (() -> Unit)?) {
    val src = remember { MutableInteractionSource() }
    val touched by src.collectIsPressedAsState()
    val down = touched || PadPress.down != null && button.split(' ').any { it == PadPress.down }
    val scale by animateFloatAsState(if (down) 0.8f else 1f, if (down) Motion.tw(60) else Motion.sp(0.4f, 900f), label = "padGlyph")
    val roomy = DeckRoomy
    val glyph = if (roomy) 26.dp else 20.dp
    val fill by animateColorAsState(if (down) Color(0xFF7CC8FF) else DeckColors.white, Motion.tw(if (down) 40 else 260), label = "padGlyphFill")
    Row(
        modifier.fillMaxHeight().focusProperties { canFocus = false }
            .then(if (onClick == null) Modifier else Modifier.clickable(src, null, role = Role.Button, onClick = onClick))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier.graphicsLayer { scaleX = scale; scaleY = scale }.height(glyph).widthIn(min = if (pill) glyph * 1.6f else glyph).clip(CircleShape).background(fill),
            contentAlignment = Alignment.Center,
        ) { Text(button, fontSize = if (roomy) 14.sp else 11.5.sp, lineHeight = if (roomy) 15.sp else 12.sp, fontWeight = FontWeight.Black, color = DeckColors.bar, maxLines = 1, modifier = Modifier.padding(horizontal = 5.dp)) }
        // The words change with what is in focus, so they cross over instead of jumping.
        AnimatedContent(label, transitionSpec = { fadeIn(Motion.tw(140, 40)).togetherWith(fadeOut(Motion.tw(80))).using(SizeTransform(clip = false) { _, _ -> Motion.tw(160) }) }, label = "padLabel") {
            Text(it.uppercase(), fontSize = if (roomy) 15.sp else 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp, color = DeckColors.white, maxLines = 1)
        }
    }
}

@Composable
internal fun rememberBackPress(): () -> Unit {
    val owner = LocalOnBackPressedDispatcherOwner.current
    return { owner?.onBackPressedDispatcher?.onBackPressed() }
}

/** Presses a controller button for a finger, so a hint in the bottom bar does what the button does. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun padButton(key: Int): () -> Unit {
    val view = androidx.compose.ui.platform.LocalView.current
    val mode = androidx.compose.ui.platform.LocalInputModeManager.current
    return {
        mode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
        view.post { for (action in intArrayOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) view.rootView.dispatchKeyEvent(android.view.KeyEvent(action, key)) }
    }
}

internal const val MENU_MS = 320

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DeckMenu(s: FrontEndState, a: FrontEndActions, page: String, open: Boolean, progress: () -> Float, onClose: () -> Unit, onPage: (String) -> Unit) {
    val first = remember { FocusRequester() }
    BackHandler(enabled = open) { onClose() }
    LaunchedEffect(open) { if (open) focusSoon { first } }
    val shown by remember { derivedStateOf { progress() > 0f } }
    if (!shown && !open) return
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().bleed().graphicsLayer { alpha = progress() }.background(Color.Black.copy(alpha = 0.55f)).then(if (open) Modifier.tapOutside(onClose) else Modifier))
        val glide = remember { GlideBlock() }
        if (LocalSideCutout.current.first > 0.dp) Box(Modifier.fillMaxSize().bleed()) {
            Box(Modifier.fillMaxHeight().width(LocalSideCutout.current.first + 1.dp).graphicsLayer { alpha = progress() }.background(DeckColors.menu))
        }
        Column(
            Modifier.fillMaxHeight().width(if (LocalConfiguration.current.screenWidthDp < 420) 270.dp else 330.dp).graphicsLayer { translationX = -size.width * (1f - progress()) }
                .background(DeckColors.menu).then(if (open) Modifier.blockTouches() else Modifier)
                // Held in, the focus takes the back key for a way out and eats it.
                .controllerBack(onClose).testTag("deck-menu").focusProperties { exit = { FocusRequester.Cancel }; canFocus = open }.focusGroup()
                .pageScroll(rememberScrollState()).glideBlock(glide, DeckColors.white).padding(top = 18.dp, bottom = DeckFooterHeight + 8.dp),
        ) {
            AccountRow(glide, open) { onPage(DeckNav.PROFILE) }
            val icons = mapOf(DeckNav.HOME to Icons.Filled.Home, DeckNav.LIBRARY to Icons.Filled.GridView, DeckNav.STORE to Icons.Filled.LocalOffer, DeckNav.FRIENDS to Icons.Filled.People,
                DeckNav.DOWNLOADS to Icons.Filled.Download, DeckNav.SETTINGS to Icons.Filled.Settings)
            val here = page.takeIf { it in DeckNav.ROOTS } ?: if (page == DeckNav.WEB) DeckNav.STORE else if (page == DeckNav.SETTINGS) page else DeckNav.HOME
            var order = 1
            fun turn() = order++
            for (key in DeckNav.ROOTS) DeckMenuItem(
                stringResource(deckPageTitle(key)), icons.getValue(key), key, glide, open, turn(), current = key == here,
                count = if (key == DeckNav.DOWNLOADS) s.storeDownloadsActive else if (key == DeckNav.FRIENDS) friendsAround() else 0, attention = key == DeckNav.SETTINGS && setupNeedsAttention(s),
                modifier = if (key == here) Modifier.focusRequester(first) else Modifier,
            ) { onPage(key) }
        }
    }
}

/** Whose Steam this is, with what can be done about it. */
@Composable
private fun AccountRow(glide: GlideBlock, open: Boolean, onProfile: () -> Unit) {
    val profile = com.droiddeck.launcher.steam.SteamProfile.current
    val ctx = LocalContext.current
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val fg by animateColorAsState(if (hot) DeckColors.page else DeckColors.white, Motion.tw(110), label = "accountInk")
    val press = { if (profile == null) com.droiddeck.launcher.stores.StoresState.signIn(ctx, com.droiddeck.launcher.stores.Store.STEAM) else onProfile() }
    Box(Modifier.padding(bottom = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).glideSpot(glide, "account", hot).testTag("menu-account").hoverable(src).clickable(src, null, role = Role.Button, onClick = press)
                .controllerConfirm(onClick = press).entrance(0, open, x = (-26).dp, y = 0.dp, step = 26, ms = 300).padding(horizontal = 26.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Avatar(profile, 42.dp)
            Column {
                Text(profile?.name ?: stringResource(R.string.deck_library_sign_in_button), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val status = com.droiddeck.launcher.steam.SteamPeople.status
                if (profile != null) Text(stringResource(status.label), fontSize = 13.sp, color = if (hot) fg else StatusInk.of(status), maxLines = 1)
            }
        }
    }
}

@Composable
private fun DeckMenuItem(
    label: String, icon: ImageVector, key: String, glide: GlideBlock, open: Boolean, order: Int, modifier: Modifier = Modifier, current: Boolean = false, detail: String? = null,
    count: Int = 0, attention: Boolean = false, enabled: Boolean = true, onClick: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src) && enabled
    val fg by animateColorAsState(if (hot) DeckColors.page else if (!enabled) DeckColors.dim.copy(alpha = 0.6f) else if (current) DeckColors.white else DeckColors.text, Motion.tw(110), label = "menuInk")
    val nudge by animateFloatAsState(if (hot) 1f else 0f, Motion.sp(0.6f, 600f), label = "menuNudge")
    Row(
        modifier.fillMaxWidth().heightIn(min = 54.dp).glideSpot(glide, key, hot).testTag("menu-$key")
            .hoverable(src).clickable(src, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .controllerConfirm(enabled = enabled, onClick = onClick).entrance(order, open, x = (-34).dp, y = 0.dp, step = 26, ms = 320).padding(horizontal = 26.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(24.dp).graphicsLayer { val k = 1f + 0.1f * nudge; scaleX = k; scaleY = k })
        Column(Modifier.weight(1f).graphicsLayer { translationX = 4.dp.toPx() * nudge }) {
            Text(label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, fontSize = 12.sp, color = if (hot) fg else DeckColors.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (count > 0) Text(count.toString(), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg)
        if (attention) Box(Modifier.size(9.dp).clip(CircleShape).background(AttentionAmber))
        else if (current && !hot) Box(Modifier.width(4.dp).height(22.dp).clip(RoundedCornerShape(2.dp)).background(DeckColors.white))
    }
}

internal val AttentionAmber: Color @Composable get() = LocalPalette.current.warning

internal fun setupNeedsAttention(s: FrontEndState): Boolean = s.offlineAccount == null

/** Friends playing or online. */
private fun friendsAround(): Int = com.droiddeck.launcher.steam.SteamPeople.friends?.count {
    it.group == com.droiddeck.launcher.steam.SteamPeople.Group.PLAYING || it.group == com.droiddeck.launcher.steam.SteamPeople.Group.ONLINE
}?.takeIf { com.droiddeck.launcher.steam.SteamPeople.status != com.droiddeck.launcher.steam.SteamPeople.Status.OFFLINE } ?: 0
