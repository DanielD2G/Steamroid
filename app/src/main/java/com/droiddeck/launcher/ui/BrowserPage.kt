package com.droiddeck.launcher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.droiddeck.launcher.R
import com.droiddeck.launcher.stores.Store

/** A page of Steam between the launcher's bars. */
@Composable
internal fun BrowserPage(modifier: Modifier, onBack: () -> Unit) {
    val activity = LocalContext.current.findActivity() ?: return
    val show = rememberUpdatedState(LocalShowSection.current)
    val leave = rememberUpdatedState(onBack)
    val focus = LocalFocusManager.current
    val pad = remember { FocusRequester() }
    BackHandler(enabled = SteamBrowser.canBack) { SteamBrowser.back() }
    DisposableEffect(Unit) {
        val host = object : SteamBrowser.Host {
            override fun openGame(appId: Int) = show.value("app:${Store.STEAM.id}:$appId")
            override fun leave() = leave.value()
            override fun above() { runCatching { pad.requestFocus() }; focus.moveFocus(FocusDirection.Up) }
        }
        SteamBrowser.host = host
        SteamBrowser.resume()
        onDispose { if (SteamBrowser.host === host) { SteamBrowser.host = null; SteamBrowser.pause(activity) } }
    }
    val src = remember { MutableInteractionSource() }
    Box(modifier.consumeWindowInsets(PaddingValues(bottom = DeckFooterHeight)).imePadding().testTag("browser").onPreviewKeyEvent { SteamBrowser.key(it.nativeKeyEvent) }.paneEntry().focusRequester(pad).focusable(interactionSource = src)) {
        // A view that lost its process is replaced by another one.
        key(SteamBrowser.failed) {
            if (!SteamBrowser.failed) AndroidView({ SteamBrowser.attach(activity).also { (it.parent as? android.view.ViewGroup)?.removeView(it) } }, Modifier.fillMaxSize())
            else Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.browser_failed), fontSize = 18.sp, color = DeckColors.text)
                SecondaryButton(stringResource(R.string.browser_reload), modifier = Modifier.testTag("browser-retry")) { SteamBrowser.reload() }
            }
        }
        LoadLine()
    }
}

@Composable
private fun LoadLine() {
    val part by animateFloatAsState(SteamBrowser.progress, Motion.tw(260), label = "pageLoad")
    val seen by animateFloatAsState(if (SteamBrowser.progress < 1f) 1f else 0f, Motion.tw(260, 160), label = "pageLoadSeen")
    if (seen > 0f) Canvas(Modifier.fillMaxWidth().height(3.dp).alpha(seen)) { drawRect(DeckColors.accent, size = Size(size.width * part, size.height)) }
}

/** What the top bar shows in place of a title: where the page is and the ways out of it. */
@Composable
internal fun BrowserBar(modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    val roomy = DeckRoomy
    // On a narrow screen the room is for the name of the site.
    val narrow = LocalNarrowPane.current
    BarIcon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.browser_back), "browser-back", SteamBrowser.canBack) { SteamBrowser.back() }
    if (!narrow || SteamBrowser.canForward) BarIcon(Icons.AutoMirrored.Filled.ArrowForward, stringResource(R.string.browser_forward), "browser-forward", SteamBrowser.canForward) { SteamBrowser.forward() }
    BarIcon(Icons.Filled.Refresh, stringResource(R.string.browser_reload), "browser-reload") { SteamBrowser.reload() }
    Spacer(Modifier.width(4.dp))
    val url = SteamBrowser.url
    if (!narrow && url.startsWith("https://")) Icon(Icons.Filled.Lock, null, tint = DeckColors.dim, modifier = Modifier.size(if (roomy) 18.dp else 14.dp))
    val host = SteamBrowser.hostOf(url)
    Text(buildAnnotatedString {
        withStyle(SpanStyle(color = DeckColors.white, fontWeight = FontWeight.SemiBold)) { append(host) }
        if (!narrow) append(url.substringAfter(host, "").substringBefore('?'))
    }, fontSize = if (roomy) 16.sp else 13.sp, color = DeckColors.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("browser-url"))
}

@Composable
private fun BarIcon(icon: ImageVector, label: String, id: String, enabled: Boolean = true, onClick: () -> Unit) {
    val size = if (DeckRoomy) 40.dp else 32.dp
    IconAction(icon, label, id, size = size, glyph = size * 0.56f, bare = true, enabled = enabled, onClick = onClick)
}
