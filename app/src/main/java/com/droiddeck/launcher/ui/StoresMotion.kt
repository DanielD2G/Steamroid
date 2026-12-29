package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.droiddeck.launcher.stores.Store

internal object StoresMotion {
    var installFrom: Rect? = null
        private set
    var installLabel: String = ""
        private set
    private var installAt = 0L

    fun markInstall(bounds: Rect?, label: String) {
        installFrom = bounds
        installLabel = label
        installAt = SystemClock.uptimeMillis()
    }

    fun takeInstall(): Rect? = installFrom.takeIf { SystemClock.uptimeMillis() - installAt < 20_000 }.also { installAt = 0L }

    var downloadsChip by mutableStateOf<Rect?>(null)

    private var touch: Offset? = null
    private var touchAt = 0L

    fun touched(at: Offset) { touch = at; touchAt = SystemClock.uptimeMillis() }

    fun recentTouch(): Offset? = touch.takeIf { SystemClock.uptimeMillis() - touchAt < 4_000 }

    var landed by mutableIntStateOf(0)

    val flights = mutableStateListOf<Flight>()

    fun fly(from: Rect) {
        if (Motion.scale == 0f || downloadsChip == null) { landed++; return }
        flights += Flight(from, to = { downloadsChip?.center }, onLand = { landed++ })
    }

    val pulses = androidx.compose.runtime.mutableStateMapOf<Store, Int>()

    fun pulse(store: Store) { pulses[store] = (pulses[store] ?: 0) + 1 }

    val dots = HashMap<Store, Rect>()

    var heroAt by mutableStateOf<Rect?>(null)
    var heroFadeTop = false
    var heroDrift: () -> Float = { 0f }

    var heroLands by mutableStateOf(false)

    private var card: CardMark? = null
    private var cardAt = 0L

    fun markCard(c: CardMark) {
        card = c
        cardAt = SystemClock.uptimeMillis()
    }

    fun takeCard(key: String): CardMark? = card?.takeIf { it.key == key && SystemClock.uptimeMillis() - cardAt < 1_000 }.also { card = null }
}

internal class CardMark(val key: String, val bounds: Rect, val corner: Float, val art: String?, val hero: String? = art)

@Composable
internal fun FlightLayer(origin: Offset) {
    for (f in StoresMotion.flights.toList()) key(f.id) { FlightDot(f, origin) { StoresMotion.flights.remove(f) } }
}

@Composable
internal fun <T> AnimatedRows(
    items: List<T>,
    key: (T) -> Any,
    enter: (index: Int, later: Boolean) -> EnterTransition,
    exit: (item: T, index: Int, count: Int) -> ExitTransition,
    content: @Composable (item: T, later: Boolean) -> Unit,
) {
    val order = remember { mutableListOf<Any>() }
    val last = remember { mutableMapOf<Any, T>() }
    val states = remember { mutableMapOf<Any, MutableTransitionState<Boolean>>() }
    val later = remember { mutableMapOf<Any, Boolean>() }
    val mounted = remember { booleanArrayOf(false) }
    val now = items.associateBy(key)
    val merged = ArrayList<Any>()
    var j = 0
    for (k in now.keys) {
        val pos = order.indexOf(k)
        if (pos >= 0) {
            while (j < pos) { val o = order[j]; if (o !in now && o !in merged) merged += o; j++ }
            j = maxOf(j, pos + 1)
        }
        merged += k
    }
    while (j < order.size) { val o = order[j]; if (o !in now && o !in merged) merged += o; j++ }
    now.forEach { (k, v) -> last[k] = v }
    val shown = merged.filter { k ->
        val st = states.getOrPut(k) { MutableTransitionState(false).also { later[k] = mounted[0] } }
        st.targetState = k in now
        val gone = k !in now && st.isIdle && !st.currentState
        if (gone) { states.remove(k); last.remove(k); later.remove(k) }
        !gone
    }
    order.clear(); order.addAll(shown)
    SideEffect { mounted[0] = true }
    shown.forEachIndexed { i, k ->
        val item = last[k] ?: return@forEachIndexed
        val st = states[k] ?: return@forEachIndexed
        key(k) {
            AnimatedVisibility(st, enter = enter(i, later[k] == true), exit = exit(item, i, shown.size)) { content(item, later[k] == true) }
        }
    }
}

@Composable
internal fun DownloadFlights() {
    val glide = LocalFocusGlide.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val active = com.droiddeck.launcher.stores.StoresState.downloads.filter { it.isActive }.map { it.key }.toSet()
    val seen = remember { mutableSetOf<String>().also { it.addAll(active) } }
    LaunchedEffect(active) {
        val fresh = active - seen
        seen.clear(); seen.addAll(active)
        if (fresh.isEmpty()) return@LaunchedEffect
        val from = StoresMotion.takeInstall() ?: focusAnchor(glide, origin)
        if (from != null) StoresMotion.fly(from) else StoresMotion.landed++
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        FlightLayer(origin)
    }
}

internal fun focusAnchor(glide: FocusGlide?, origin: Offset): Rect? {
    val ring = glide?.let { g ->
        val src = g.current ?: return@let null
        val host = g.host?.takeIf { it.isAttached } ?: return@let null
        g.boundsOf(src)?.translate(host.positionInRoot())
    }
    return ring ?: StoresMotion.recentTouch()?.let { Rect(it + origin - Offset(24f, 24f), androidx.compose.ui.geometry.Size(48f, 48f)) }
}
