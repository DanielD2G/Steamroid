package com.droiddeck.launcher.ui

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** What the camera takes from the left and right edges, which only pictures and backgrounds may use. */
internal val LocalSideCutout = staticCompositionLocalOf { 0.dp to 0.dp }

/** Draws up to the edges of the screen, past the space kept clear of the camera. */
@Composable
internal fun Modifier.bleed(): Modifier {
    val (start, end) = LocalSideCutout.current
    if (start == 0.dp && end == 0.dp) return this
    return layout { measurable, constraints ->
        val left = start.roundToPx()
        val width = constraints.maxWidth + left + end.roundToPx()
        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(constraints.maxWidth, placeable.height) { placeable.place(-left, 0) }
    }
}

/** The controller button held down, so its picture in the bottom bar goes down with it. */
internal object PadPress {
    var down by mutableStateOf<String?>(null)
        private set

    fun offer(event: KeyEvent) {
        val name = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> "A"
            KeyEvent.KEYCODE_BUTTON_B -> "B"
            KeyEvent.KEYCODE_BUTTON_X -> "X"
            KeyEvent.KEYCODE_BUTTON_Y -> "Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "L1"
            KeyEvent.KEYCODE_BUTTON_R1 -> "R1"
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> "≡"
            else -> return
        }
        if (event.action == KeyEvent.ACTION_DOWN) down = name else if (down == name) down = null
    }
}

internal fun Modifier.controllerOptions(onPress: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val key = event.nativeKeyEvent
    if (key.keyCode != KeyEvent.KEYCODE_BUTTON_Y) return@onPreviewKeyEvent false
    if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) onPress()
    true
}

/** A block of colour behind a list that travels to the item in focus, its front edge ahead of its back one. */
internal class GlideBlock {
    var host: LayoutCoordinates? = null
    private val placed = HashMap<Any, LayoutCoordinates>()
    private val claims = ArrayList<Any>()
    var target by mutableStateOf<Rect?>(null)
        private set

    fun place(key: Any, at: LayoutCoordinates) { placed[key] = at; if (claims.lastOrNull() == key) update() }
    fun claim(key: Any) { claims.remove(key); claims.add(key); update() }
    fun release(key: Any) { claims.remove(key); update() }
    fun forget(key: Any) { placed.remove(key); release(key) }
    fun update() {
        val h = host?.takeIf { it.isAttached }
        val at = claims.lastOrNull()?.let(placed::get)?.takeIf { it.isAttached }
        target = if (h == null || at == null) null else h.localBoundingBoxOf(at, clipBounds = false)
    }
}

@Composable
internal fun Modifier.glideBlock(block: GlideBlock, color: Color, corner: Dp = 0.dp): Modifier {
    val edges = remember { List(4) { Animatable(0f) } }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(block) {
        snapshotFlow { block.target }.collectLatest { to ->
            if (to == null) {
                delay(50)
                alpha.animateTo(0f, Motion.tw(120))
                return@collectLatest
            }
            val ends = listOf(to.left, to.top, to.right, to.bottom)
            if (alpha.value < 0.05f || Motion.scale == 0f) {
                edges.forEachIndexed { i, e -> e.snapTo(ends[i]) }
                alpha.animateTo(1f, Motion.tw(110))
                return@collectLatest
            }
            val dx = to.center.x - (edges[0].value + edges[2].value) / 2
            val dy = to.center.y - (edges[1].value + edges[3].value) / 2
            val front = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) (if (dx > 0) 2 else 0) else (if (dy > 0) 3 else 1)
            coroutineScope {
                launch { alpha.animateTo(1f, Motion.tw(80)) }
                edges.forEachIndexed { i, e -> launch { e.animateTo(ends[i], Motion.sp(0.86f, if (i == front) 1500f else 620f)) } }
            }
        }
    }
    return onGloballyPositioned { block.host = it; block.update() }.drawBehind {
        if (alpha.value <= 0.01f) return@drawBehind
        val (l, t, r, b) = edges.map { it.value }
        drawRoundRect(color, Offset(l, t), Size((r - l).coerceAtLeast(0f), (b - t).coerceAtLeast(0f)), CornerRadius(corner.toPx()), alpha = alpha.value)
    }
}

@Composable
internal fun Modifier.glideSpot(block: GlideBlock, key: Any, on: Boolean): Modifier {
    DisposableEffect(block, key, on) {
        if (on) block.claim(key)
        onDispose { if (on) block.release(key) }
    }
    DisposableEffect(block, key) { onDispose { block.forget(key) } }
    return onGloballyPositioned { block.place(key, it) }
}

/** Comes in once, after those before it. */
@Composable
internal fun Modifier.entrance(order: Int, key: Any = Unit, x: Dp = 0.dp, y: Dp = 18.dp, step: Int = 34, ms: Int = 420): Modifier {
    val t = remember(key) { Animatable(if (Motion.scale == 0f) 1f else 0f) }
    LaunchedEffect(key) { t.animateTo(1f, Motion.tw(ms, order.coerceIn(0, 16) * step)) }
    return graphicsLayer {
        alpha = t.value
        translationX = x.toPx() * (1f - t.value)
        translationY = y.toPx() * (1f - t.value)
    }
}

/** Keeps the item in focus between the row's start and its middle, so there is always more to see ahead. */
@OptIn(ExperimentalFoundationApi::class)
internal class RowSnap(private val start: Float, private val far: Float, private val end: Float = 0f) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
        offset < start -> offset - start
        offset + size > containerSize * far - end -> offset + size - containerSize * far + end
        else -> 0f
    }
}

/**
 * A vertical scroll that keeps what has the focus away from its edges, so it moves a row at a time and what comes next is in sight.
 * Titles and art take no focus: the last step up goes on to them. [top] and [bottom] are what the bars over it hide.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.pageScroll(state: ScrollState, top: Dp = 0.dp, bottom: Dp = 0.dp): Modifier {
    val density = LocalDensity.current
    val responder = remember(state, top, bottom, density) {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect = with(density) { pageRoom(localRect, state.viewportSize.toFloat(), top.toPx(), bottom.toPx()) }

            override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
        }
    }
    return verticalScroll(state).bringIntoViewResponder(responder)
}

/** [item] with the room it gets in a page [height] tall, of which [covered] is hidden above and [under] below. Never taller than that, or the scroll could not settle. */
internal fun pageRoom(item: Rect, height: Float, covered: Float = 0f, under: Float = 0f): Rect {
    val view = height - under
    if (item.height + covered >= view) return item
    val above = (view * 0.5f).coerceAtMost(view - item.height)
    val near = item.top - above
    val top = if (near < view * 0.25f && item.bottom <= view) 0f else near
    val below = (view * 0.25f).coerceAtMost(view - (item.bottom - top)).coerceAtLeast(0f)
    return Rect(item.left, top, item.right, item.bottom + below + under)
}

@Composable
internal fun rememberFadedArt(art: Any?): Any? {
    val context = LocalContext.current
    return remember(art) { art?.let { ImageRequest.Builder(context).data(it).crossfade(220).build() } }
}

internal val CapsuleShape = RoundedCornerShape(6.dp)

/** A game's cover. Its place never changes size, so the travelling ring lands on it; the picture inside grows into that place. */
@Composable
internal fun Capsule(
    title: String, art: Any?, big: Boolean, hot: Boolean, pressed: Boolean, modifier: Modifier = Modifier,
    rest: Float = 0.93f, dim: Float = 1f, over: @Composable BoxScope.() -> Unit = {},
) {
    val scale by animateFloatAsState(if (pressed) 0.93f else if (big) 1f else rest, if (pressed) Motion.tw(90) else Motion.sp(0.62f, 520f), label = "capsule")
    val light by animateFloatAsState(if (big) 1f else dim, Motion.tw(220), label = "capsuleLight")
    Box(modifier.glideBorder(hot, CapsuleShape, DeckColors.white, hotWidth = 3.dp, hotFillAlpha = 0f)) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale
                shadowElevation = (if (big) 20.dp else 5.dp).toPx()
                shape = CapsuleShape
                clip = true
            }.background(DeckColors.raised).shine(hot, 0.26f),
            contentAlignment = Alignment.Center,
        ) {
            var failed by remember(art) { mutableStateOf(false) }
            if (art == null || failed) Box(Modifier.fillMaxSize().background(artBrush(hueOf(title))), contentAlignment = Alignment.Center) {
                Text(title, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, textAlign = TextAlign.Center,
                    maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(10.dp))
            } else AsyncImage(rememberFadedArt(art), title, Modifier.fillMaxSize().graphicsLayer { alpha = light }, contentScale = ContentScale.Crop, onError = { failed = true })
            over()
        }
    }
}

/** How far a movement that began at [startedAt] is, so a second screen can go on with it where the first one left it. */
@Composable
internal fun rememberCarriedProgress(startedAt: Long, ms: Int): () -> Float {
    val total = Motion.ms(ms).coerceAtLeast(1)
    val t = remember(startedAt) { Animatable(((SystemClock.uptimeMillis() - startedAt).toFloat() / total).coerceIn(0f, 1f)) }
    LaunchedEffect(startedAt) { if (Motion.scale == 0f) t.snapTo(1f) else t.animateTo(1f, tween(((1f - t.value) * total).toInt(), easing = LinearEasing)) }
    return { Motion.Ease.transform(t.value) }
}
