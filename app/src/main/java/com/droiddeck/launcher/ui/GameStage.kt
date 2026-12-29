package com.droiddeck.launcher.ui

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.clickable
import android.content.Context
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.frontend.SteamGameArt
import com.droiddeck.launcher.session.SessionPrefs
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a game's launch is drawn with, from the launcher's page to the game's first picture. */
internal class StageArt(val appId: String, val title: String, val hero: Any?, val cover: Any?, val logo: Any?) {
    companion object {
        fun of(game: Library.SteamGame) = StageArt(game.gameIdString, game.name, game.hero, game.art, game.logo)

        /** For a launch that did not start in the launcher. */
        fun find(context: Context, appId: String, title: String): StageArt {
            val id = appId.toIntOrNull() ?: return StageArt(appId, title, null, null, null)
            val cache = File(SessionPrefs.steamRoot(context), "appcache/librarycache")
            fun image(vararg names: String) = Library.steamCacheImage(cache, id, names.toList())
            return of(SteamGameArt.withOverrides(context, Library.SteamGame(id, title, image("library_capsule.jpg", "library_600x900.jpg"), Library.SOURCE_STEAM,
                hero = image("library_hero.jpg"), logo = image("logo.png"))))
        }
    }
}

/** The launch under way: the launcher's page gives way to the game's art, and the loading screen carries on from there. */
internal object LaunchCurtain {
    var art by mutableStateOf<StageArt?>(null)
        private set
    /** Outlives the curtain, for the loading screen that follows it. */
    @Volatile var last: StageArt? = null
        private set
    var startedAt = 0L
        private set
    var logoFrom: Rect? = null
        private set
    /** Where the page on screen draws the game's logo, if it does. */
    var logoOnPage: Pair<String, Rect>? = null

    fun raise(game: Library.SteamGame) {
        val next = StageArt.of(game)
        logoFrom = logoOnPage?.takeIf { it.first == next.appId }?.second
        startedAt = SystemClock.uptimeMillis()
        last = next
        art = next
    }

    fun drop() { art = null }
}

private const val FLIGHT_MS = 460

@Composable
internal fun rememberStageArt(appId: String, title: String): StageArt? {
    val context = LocalContext.current
    val known = LaunchCurtain.last?.takeIf { it.appId == appId }
    return produceState(known, appId, title) { if (value == null) value = withContext(Dispatchers.IO) { runCatching { StageArt.find(context, appId, title) }.getOrNull() } }.value
}

@Composable
internal fun LaunchCurtainLayer() {
    val art = LaunchCurtain.art ?: return
    // A launch that never reaches its own screen must not leave the launcher covered.
    LaunchedEffect(art) { kotlinx.coroutines.delay(8_000); if (LaunchCurtain.art === art) LaunchCurtain.drop() }
    val fade = remember(art) { Animatable(0f) }
    LaunchedEffect(art) { fade.animateTo(1f, Motion.tw(300)) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }.background(DeckColors.page).blockTouches().testTag("launch-curtain")) {
        GameStage(art, LaunchCurtain.startedAt, LaunchCurtain.logoFrom)
    }
}

/** The game's art over the whole screen with its logo in the middle. */
@Composable
internal fun GameStage(art: StageArt, startedAt: Long, logoFrom: Rect? = null, below: @Composable BoxScope.() -> Unit = {}) {
    val arrived = rememberCarriedProgress(startedAt, FLIGHT_MS)
    val drift = rememberCarriedProgress(startedAt, 40_000)
    Box(Modifier.fillMaxSize().background(DeckColors.page)) {
        val picture = art.hero ?: art.cover
        if (picture != null) AsyncImage(
            picture, null, contentScale = ContentScale.Crop, alignment = HeroAlignment,
            modifier = Modifier.fillMaxSize().graphicsLayer { val k = 1f + 0.03f * arrived() + 0.09f * drift(); scaleX = k; scaleY = k }.then(if (art.hero == null) Modifier.blur(36.dp) else Modifier),
        ) else Box(Modifier.fillMaxSize().background(artBrush(hueOf(art.title))))
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.35f + 0.65f * arrived() }.drawBehind {
            drawRect(DeckColors.page, alpha = 0.42f)
            drawRect(Brush.radialGradient(0f to DeckColors.page.copy(alpha = 0.62f), 1f to Color.Transparent, center = center, radius = size.minDimension * 0.9f))
            drawRect(Brush.verticalGradient(0.5f to Color.Transparent, 1f to DeckColors.page.copy(alpha = 0.94f)))
        })
        var landed by remember { mutableStateOf<Rect?>(null) }
        Box(
            Modifier.align(BiasAlignment(0f, -0.16f)).onGloballyPositioned { landed = it.boundsInRoot() }.graphicsLayer {
                val t = arrived()
                val to = landed
                if (logoFrom != null && to != null && to.height > 1f) {
                    val k = logoFrom.height / to.height
                    scaleX = k + (1f - k) * t; scaleY = scaleX
                    translationX = (logoFrom.center.x - to.center.x) * (1f - t)
                    translationY = (logoFrom.center.y - to.center.y) * (1f - t)
                } else {
                    alpha = t
                    scaleX = 0.88f + 0.12f * t; scaleY = scaleX
                }
            },
        ) { StageTitle(art) }
        below()
    }
}

internal val HeroAlignment = BiasAlignment(0f, -0.4f)

@Composable
private fun StageTitle(art: StageArt) {
    var failed by remember(art) { mutableStateOf(false) }
    if (art.logo != null && !failed) AsyncImage(art.logo, art.title, contentScale = ContentScale.Fit, onError = { failed = true },
        modifier = Modifier.padding(horizontal = 32.dp).widthIn(max = 460.dp).height(150.dp))
    else Text(
        art.title, fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.ExtraBold, color = DeckColors.white, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
        style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 28f)), modifier = Modifier.padding(horizontal = 32.dp).widthIn(max = 720.dp),
    )
}

/** One line for the whole launch. It never goes back, and a glint runs along it so it is not taken for stuck. */
@Composable
internal fun StageProgress(fraction: Float, modifier: Modifier = Modifier) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(fraction) { if (fraction > shown.value) shown.animateTo(fraction.coerceIn(0f, 1f), Motion.tw(700)) }
    val glint = if (Motion.scale == 0f) null else rememberInfiniteTransition(label = "stage").animateFloat(-0.35f, 1.35f, infiniteRepeatable(tween(1_900, easing = LinearEasing)), label = "glint")
    Canvas(modifier.width(320.dp).height(4.dp)) {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(Color.White.copy(alpha = 0.18f), cornerRadius = round)
        val w = (size.width * shown.value).coerceAtLeast(size.height)
        drawRoundRect(Color.White.copy(alpha = 0.92f), size = Size(w, size.height), cornerRadius = round)
        val at = glint?.value ?: return@Canvas
        val x = size.width * at
        val reach = size.width * 0.16f
        drawRoundRect(
            Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFF7CC8FF), Color.Transparent), startX = x - reach, endX = x + reach), cornerRadius = round,
        )
    }
}

/** Waiting with nothing to measure: an arc that stretches and closes as it turns. */
@Composable
internal fun DeckSpinner(modifier: Modifier = Modifier, running: Boolean = true) {
    val loop = rememberInfiniteTransition(label = "spinner")
    val turn = loop.animateFloat(0f, 360f, infiniteRepeatable(tween(1_100, easing = LinearEasing)), label = "turn")
    val breath = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1_700, easing = LinearEasing)), label = "breath")
    val still = !running || Motion.scale == 0f
    Canvas(modifier.size(52.dp)) {
        val w = size.minDimension * 0.085f
        val box = Size(size.width - w, size.height - w)
        val at = Offset(w / 2, w / 2)
        drawArc(Color.White.copy(alpha = 0.14f), 0f, 360f, false, at, box, style = Stroke(w))
        val sweep = if (still) 90f else 160f - 110f * kotlin.math.cos(breath.value * 2 * Math.PI.toFloat())
        rotate(if (still) -90f else turn.value) {
            drawArc(Brush.sweepGradient(0f to Color.White.copy(alpha = 0.1f), sweep / 360f to Color.White, 1f to Color.White), 0f, sweep, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
        }
    }
}

/** A question or a form of its own screen: a card over the game's art, or over the launcher's colours when there is none. */
@Composable
internal fun DeckDialogStage(art: StageArt? = null, width: androidx.compose.ui.unit.Dp = 560.dp, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(DeckColors.page), contentAlignment = Alignment.Center) {
        val picture = art?.hero ?: art?.cover
        if (picture != null) {
            AsyncImage(picture, null, Modifier.fillMaxSize().blur(18.dp), contentScale = ContentScale.Crop, alignment = HeroAlignment)
            Box(Modifier.fillMaxSize().background(DeckColors.page.copy(alpha = 0.66f)))
        } else Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF1B3A57), Color.Transparent), radius = 1500f)))
        androidx.compose.foundation.layout.Column(
            Modifier.padding(20.dp).widthIn(max = width).entrance(0, y = 26.dp).clip(Shape12).background(DeckColors.menu.copy(alpha = 0.96f))
                .pageScroll(rememberScrollState()).padding(horizontal = 30.dp, vertical = 26.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp), content = content,
        )
    }
}

@Composable
internal fun DialogChoice(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hot = rememberHot(src)
    val fill by androidx.compose.animation.animateColorAsState(if (hot) DeckColors.white else Color.White.copy(alpha = 0.09f), Motion.tw(140), label = "choiceFill")
    val ink by androidx.compose.animation.animateColorAsState(if (hot) DeckColors.page else DeckColors.white, Motion.tw(120), label = "choiceInk")
    Box(
        modifier.fillMaxWidth().heightIn(min = 50.dp).glideBorder(hot, Shape12, DeckColors.white, hotFillAlpha = 0f).clip(Shape12).background(fill)
            .hoverable(src).clickable(src, null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).controllerConfirm(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ink) }
}
