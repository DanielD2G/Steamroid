package com.droiddeck.launcher.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private val LocalQuickGlide = staticCompositionLocalOf<GlideBlock?> { null }

/** The key of the row whose options are open. */
private val LocalQuickOptions = staticCompositionLocalOf<MutableState<String?>> { mutableStateOf(null) }

/** What the panel needs below its picture to show every row at once. */
private val ROOMY_LIST = 720.dp

/**
 * The panel over a running game: its art and how it runs ([shown] counts the generated pictures too), which stay in place, and one list of what can be changed while it does.
 * With [onStop] the game can be closed from beside its numbers.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun QuickMenu(open: Boolean, title: String, art: StageArt?, fps: Int, shown: Int, controller: Boolean, onClose: () -> Unit, generating: Boolean = shown > fps, onStop: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val options = remember { mutableStateOf<String?>(null) }
    val asking = remember { mutableStateOf(false) }
    val back = { if (options.value != null) options.value = null else if (asking.value) asking.value = false else onClose() }
    LaunchedEffect(open) { options.value = null; asking.value = false }
    BackHandler(enabled = open) { back() }
    val input = LocalInputModeManager.current
    val list = remember { FocusRequester() }
    val stop = remember { FocusRequester() }
    val stopSrc = remember { MutableInteractionSource() }
    LaunchedEffect(open, controller) {
        if (!open || !controller) return@LaunchedEffect
        input.requestInputMode(InputMode.Keyboard)
        focusSoon { list }
    }
    val closeLabel = stringResource(R.string.common_close)
    if (open) Box(Modifier.fillMaxSize().focusProperties { canFocus = false }.semantics { contentDescription = closeLabel }.clickable(remember { MutableInteractionSource() }, null, onClick = onClose))
    BoxWithConstraints(Modifier.fillMaxSize().exposeTestTags(), contentAlignment = Alignment.CenterEnd) {
        val width = (if (DeckRoomy) 460.dp else 400.dp).coerceAtMost(maxWidth * 0.94f)
        val low = maxHeight < 480.dp
        val head = if (low) 60.dp else if (DeckRoomy) (maxHeight - ROOMY_LIST).coerceIn(116.dp, 196.dp) else 98.dp
        AnimatedVisibility(open, enter = slideInHorizontally(Motion.tw(300)) { it }, exit = slideOutHorizontally(Motion.tw(210)) { it }) {
            Column(Modifier.fillMaxHeight().width(width).background(DeckColors.menu).blockTouches().controllerBack(back).testTag("quick-menu")) {
                val glide = remember { GlideBlock() }
                QuickHeader(title, art, head, low)
                QuickStats(fps, shown, generating, asking.value) {
                    if (onStop != null) QuickStop(asking, stopSrc, Modifier.focusRequester(stop).focusProperties {
                        down = list
                        up = FocusRequester.Cancel
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }, onStop)
                }
                CompositionLocalProvider(LocalQuickGlide provides glide, LocalQuickOptions provides options) {
                    Column(
                        Modifier.weight(1f).focusRequester(list).focusProperties {
                            exit = {
                                when (it) {
                                    FocusDirection.Next, FocusDirection.Previous -> FocusRequester.Default
                                    FocusDirection.Up -> if (onStop != null) stop else FocusRequester.Cancel
                                    else -> FocusRequester.Cancel
                                }
                            }
                        }.focusGroup()
                            .pageScroll(rememberScrollState()).glideBlock(glide, DeckColors.white).padding(bottom = 4.dp),
                    ) {
                        content()
                    }
                }
                Row(Modifier.fillMaxWidth().height(DeckFooterHeight).background(DeckColors.bar).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    FooterItem("A", stringResource(if (stopSrc.collectIsFocusedAsState().value) R.string.black_close_game else R.string.deck_hint_select), onClick = padButton(KeyEvent.KEYCODE_BUTTON_A))
                    FooterItem("B", stringResource(R.string.deck_hint_back), onClick = back)
                }
            }
        }
    }
}

/** The game's picture, going into the panel's own colour below. */
@Composable
private fun QuickHeader(title: String, art: StageArt?, height: Dp, low: Boolean) {
    val status = rememberDeviceStatus()
    val roomy = DeckRoomy
    Box(Modifier.fillMaxWidth().height(height)) {
        val picture = art?.hero ?: art?.cover
        if (picture != null) AsyncImage(picture, null, contentScale = ContentScale.Crop, alignment = HeroAlignment, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.verticalGradient(0f to DeckColors.menu.copy(alpha = 0.6f), 0.35f to Color.Transparent, 0.5f to DeckColors.menu.copy(alpha = 0.12f), 1f to DeckColors.menu))
        })
        Text(status.time, fontSize = if (roomy) 19.sp else 15.sp, fontWeight = FontWeight.SemiBold, color = DeckColors.white, maxLines = 1, modifier = Modifier.align(Alignment.TopEnd).padding(horizontal = 24.dp, vertical = if (roomy) 16.dp else 10.dp))
        var failed by remember(art) { mutableStateOf(false) }
        val place = Modifier.align(Alignment.BottomStart).padding(horizontal = 24.dp, vertical = if (low) 4.dp else 8.dp)
        if (art?.logo != null && !failed) AsyncImage(art.logo, title, contentScale = ContentScale.Fit, alignment = Alignment.BottomStart, onError = { failed = true }, modifier = place.height(if (low) 36.dp else if (roomy) 92.dp else 56.dp).widthIn(max = 250.dp))
        else Text(title, fontSize = if (roomy) 28.sp else 23.sp, lineHeight = if (roomy) 32.sp else 27.sp, fontWeight = FontWeight.Black, color = DeckColors.white, maxLines = if (low) 1 else 2, overflow = TextOverflow.Ellipsis, modifier = if (low) place.padding(end = 56.dp) else place)
    }
}

/** With [asking] the numbers give their place to what closing the game does. */
@Composable
private fun QuickStats(fps: Int, shown: Int, generating: Boolean, asking: Boolean, stop: @Composable () -> Unit) {
    val status = rememberDeviceStatus()
    val ctx = LocalContext.current
    val left = remember(status) {
        if (status.charging || android.os.Build.VERSION.SDK_INT < 31) null
        else runCatching { ctx.getSystemService(android.os.PowerManager::class.java)?.batteryDischargePrediction }.getOrNull()?.toMinutes()?.takeIf { it > 0 }
    }
    Row(
        Modifier.testTag("quick-stats").fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = if (DeckRoomy) 10.dp else 4.dp).height(44.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (asking) Text(stringResource(R.string.black_close_body), fontSize = 12.sp, lineHeight = 15.sp, color = DeckColors.text, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        else Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(if (generating) 18.dp else 30.dp)) {
            QuickStat("FPS", if (fps <= 0) "–" else "$shown")
            if (generating) {
                QuickStat(stringResource(R.string.fps_native), if (fps <= 0) "–" else "$fps")
                QuickStat(stringResource(R.string.fps_generated), if (fps <= 0) "–" else "${shown - fps}")
            }
            if (status.percent >= 0) QuickStat(stringResource(R.string.quick_battery), "${status.percent}%")
            if (!generating && left != null) QuickStat(stringResource(R.string.quick_battery_left), if (left >= 60) "${left / 60} h ${left % 60} min" else "$left min")
        }
        stop()
    }
}

/** Closes the game on the second press; leaving it takes the question back. */
@Composable
private fun QuickStop(asking: MutableState<Boolean>, src: MutableInteractionSource, modifier: Modifier, onStop: () -> Unit) {
    val focused by src.collectIsFocusedAsState()
    val hot = rememberHot(src)
    val now by rememberUpdatedState(focused)
    var sure by asking
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(sure) {
        ready = false
        if (!sure) return@LaunchedEffect
        val held = now
        delay(STOP_AGAIN_MS)
        ready = true
        if (held) snapshotFlow { now }.first { !it } else delay(STOP_ASKS_MS)
        sure = false
    }
    fun press() { if (!sure) sure = true else if (ready) onStop() }
    val fill by animateColorAsState(if (sure) Color(0xFFC9362E) else if (hot) DeckColors.white else Color(0xFF2B323D), Motion.tw(110), label = "quickStop")
    val ink = if (sure) DeckColors.white else if (hot) DeckColors.page else DeckColors.text
    val label = stringResource(if (sure) R.string.quick_close_sure else R.string.black_close_game)
    val shape = RoundedCornerShape(4.dp)
    Row(
        modifier.testTag("quick-close-game").height(44.dp).widthIn(min = 44.dp).clip(shape).background(fill)
            .then(if (sure && focused) Modifier.border(2.dp, DeckColors.white, shape) else Modifier)
            .hoverable(src).clickable(src, null, role = Role.Button, onClick = ::press).controllerConfirm(onClick = ::press)
            .semantics { contentDescription = label }.animateContentSize(Motion.tw(160)).padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.PowerSettingsNew, null, tint = ink, modifier = Modifier.size(22.dp))
        if (sure) Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 1)
    }
}

private const val STOP_AGAIN_MS = 400L
private const val STOP_ASKS_MS = 4_000L

@Composable
private fun QuickStat(label: String, value: String) = Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
    val number: @Composable (String) -> Unit = { Text(it, fontSize = 19.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, maxLines = 1, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")) }
    Text(label.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, color = DeckColors.dim, maxLines = 1)
    number(value)
}

/** A row that lights up whole when it has the focus, as in the launcher's menu; [content] gets how lit it is. */
@Composable
private fun QuickRow(key: String, icon: ImageVector?, label: String, src: MutableInteractionSource, enabled: Boolean, modifier: Modifier, ink: Color = DeckColors.text, detail: String? = null, low: Boolean = false, content: @Composable (Float) -> Unit) {
    val glide = LocalQuickGlide.current
    val hot = rememberHot(src)
    val lit by animateFloatAsState(if (hot) 1f else 0f, Motion.tw(110), label = "quickLit")
    val fg = lerp(ink, DeckColors.page, lit)
    Column(
        (if (glide == null) Modifier else Modifier.glideSpot(glide, key, hot)).then(modifier).testTag("quick-$key").fillMaxWidth().alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = if (DeckRoomy && !low) 56.dp else 44.dp).padding(horizontal = 24.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (icon == null) Spacer(Modifier.size(22.dp)) else Icon(icon, null, tint = fg, modifier = Modifier.size(22.dp).graphicsLayer { val k = 1f + 0.1f * lit; scaleX = k; scaleY = k })
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                AnimatedVisibility(detail != null, enter = expandVertically(Motion.tw(160)) + fadeIn(Motion.tw(160)), exit = shrinkVertically(Motion.tw(120)) + fadeOut(Motion.tw(80))) {
                    Text(detail.orEmpty(), fontSize = 12.sp, lineHeight = 16.sp, color = lerp(DeckColors.dim, DeckColors.page.copy(alpha = 0.75f), lit))
                }
            }
            content(lit)
        }
    }
}

@Composable
internal fun QuickHeading(text: String) =
    Text(text.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = DeckColors.dim, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = if (DeckRoomy) 12.dp else 5.dp, bottom = if (DeckRoomy) 4.dp else 1.dp))

@Composable
internal fun QuickNote(text: String) =
    Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = DeckColors.dim, modifier = Modifier.padding(start = 62.dp, end = 24.dp, bottom = 6.dp))

@Composable
internal fun QuickLine() = Box(Modifier.padding(horizontal = 24.dp, vertical = if (DeckRoomy) 8.dp else 3.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.1f)))

@Composable
internal fun QuickToggle(key: String, icon: ImageVector, label: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val src = remember { MutableInteractionSource() }
    val knob by animateFloatAsState(if (on) 1f else 0f, Motion.sp(0.72f, 700f), label = "quickKnob")
    val fill by animateColorAsState(if (on) DeckColors.accent else Color(0xFF5B626C), Motion.tw(160), label = "quickTrack")
    val state = stringResource(if (on) R.string.widgets_on else R.string.widgets_off)
    QuickRow(
        key, icon, label, src, enabled,
        Modifier.hoverable(src).clickable(src, null, enabled, role = Role.Switch) { onChange(!on) }.controllerConfirm(enabled) { onChange(!on) }.semantics { stateDescription = state },
    ) {
        Box(Modifier.size(44.dp, 24.dp).clip(CircleShape).background(fill).padding(3.dp)) {
            Box(Modifier.size(18.dp).graphicsLayer { translationX = 20.dp.toPx() * knob }.clip(CircleShape).background(DeckColors.white))
        }
    }
}

internal data class QuickOption<T>(val value: T, val label: String, val detail: String? = null)

/** What is chosen, on a button that opens the options under the row. A popup would be a window of its own and take the controller from the game's. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun <T> QuickChoice(key: String, icon: ImageVector, label: String, options: List<QuickOption<T>>, selected: T, enabled: Boolean = true, onPick: (T) -> Unit) {
    val src = remember { MutableInteractionSource() }
    var choosing by LocalQuickOptions.current
    val open = choosing == key && enabled
    val row = remember { FocusRequester() }
    val current = remember { FocusRequester() }
    val list = remember { BringIntoViewRequester() }
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (open == opened) return@LaunchedEffect
        opened = open
        if (!open && choosing != null) return@LaunchedEffect
        withFrameNanos { }
        runCatching { (if (open) current else row).requestFocus() }
        if (open) list.bringIntoView()
    }
    fun press() { choosing = if (open) null else key }
    val chosen = options.firstOrNull { it.value == selected }?.label.orEmpty()
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.tw(160), label = "quickCaret")
    QuickRow(
        key, icon, label, src, enabled,
        Modifier.focusRequester(row).hoverable(src).clickable(src, null, enabled, role = Role.DropdownList, onClick = ::press).controllerConfirm(enabled, ::press).semantics { stateDescription = chosen },
    ) { lit ->
        val ink = lerp(DeckColors.white, DeckColors.page, lit)
        Row(
            Modifier.width(148.dp).height(38.dp).clip(RoundedCornerShape(4.dp)).background(lerp(Color(0xFF2B323D), Color(0xFFD9DEE4), lit)).padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val long = chosen.length > 13
            Text(chosen, modifier = Modifier.weight(1f), overflow = TextOverflow.Ellipsis, fontSize = if (long) 12.sp else 14.sp, lineHeight = if (long) 14.sp else 18.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = if (long) 2 else 1)
            Icon(Icons.Filled.ExpandMore, null, tint = ink, modifier = Modifier.padding(start = 8.dp).size(20.dp).graphicsLayer { rotationZ = turn })
        }
    }
    if (open) Column(Modifier.bringIntoViewRequester(list).padding(bottom = 6.dp)) {
        options.forEach { option ->
            val on = option.value == selected
            val each = remember(option.value) { MutableInteractionSource() }
            fun pick() { choosing = null; if (!on) onPick(option.value) }
            QuickRow(
                "$key:${option.value}", if (on) Icons.Filled.Check else null, option.label, each, true,
                (if (on) Modifier.focusRequester(current) else Modifier).hoverable(each).clickable(each, null, role = Role.RadioButton, onClick = ::pick).controllerConfirm(onClick = ::pick).semantics { this.selected = on },
                ink = if (on) DeckColors.accent else DeckColors.text, detail = option.detail, low = true,
            ) {}
        }
    }
}

/** Left and right move it. With [stops] the track is cut into its steps. */
@Composable
internal fun QuickSlider(
    key: String, icon: ImageVector, label: String, value: Int, range: IntRange, step: Int = 1, enabled: Boolean = true, stops: Boolean = false,
    format: (Int) -> String = { it.toString() }, onChange: (Int) -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val change by rememberUpdatedState(onChange)
    val now by rememberUpdatedState(value)
    val span = (range.last - range.first).coerceAtLeast(1)
    fun nearest(raw: Float) = (range.first + ((raw - range.first) / step).roundToInt() * step).coerceIn(range)
    fun at(x: Float, width: Int, knob: Float) = nearest(range.first + ((x - knob) / (width - 2 * knob).coerceAtLeast(1f)).coerceIn(0f, 1f) * span)
    val knob = if (stops) 0.dp else 10.dp
    fun go(to: Int) { if (to != now) change(to) }
    val shown by animateFloatAsState((value - range.first).toFloat() / span, Motion.sp(0.85f, 900f), label = "quickSlider")
    QuickRow(
        key, icon, label, src, enabled,
        Modifier.hoverable(src).onPreviewKeyEvent {
            val way = when (it.nativeKeyEvent.keyCode) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> return@onPreviewKeyEvent false }
            if (enabled && it.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) go((now + way * step).coerceIn(range))
            true
        }.focusable(enabled, src).semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat())
            if (enabled) setProgress { go(nearest(it)); true }
        },
    ) { lit ->
        val roomy = DeckRoomy
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(if (roomy) 170.dp else 138.dp).height(36.dp)
                    .then(if (!enabled) Modifier else Modifier.pointerInput(range, step) { detectTapGestures { go(at(it.x, size.width, knob.toPx())) } }
                        .pointerInput(range, step) { detectHorizontalDragGestures { p, _ -> p.consume(); go(at(p.position.x, size.width, knob.toPx())) } })
                    .drawBehind {
                        val line = (7f + 2f * lit).dp.toPx()
                        val y = size.height / 2
                        val round = CornerRadius(line / 2)
                        val rest = lerp(Color(0xFF353C47), Color(0xFFD3D8DE), lit)
                        val fill = Brush.horizontalGradient(listOf(Color(0xFF0F6FC6), DeckColors.accent, Color(0xFF55C1FF)))
                        val until = size.width * shown
                        if (stops) {
                            val gap = 5.dp.toPx()
                            val each = (size.width - gap * (span - 1)) / span
                            for (i in 0 until span) {
                                val from = i * (each + gap)
                                val part = (shown * span - i).coerceIn(0f, 1f)
                                drawRoundRect(rest, Offset(from, y - line / 2), Size(each, line), round)
                                if (part > 0.01f) clipRect(from, 0f, from + each * part, size.height) { drawRoundRect(fill, Offset(from, y - line / 2), Size(each, line), round) }
                            }
                            return@drawBehind
                        }
                        val r = (8.5f + 1.5f * lit).dp.toPx()
                        val x = r + (size.width - 2 * r) * shown
                        drawRoundRect(rest, Offset(0f, y - line / 2), Size(size.width, line), round)
                        clipRect(0f, 0f, x, size.height) { drawRoundRect(fill, Offset(0f, y - line / 2), Size(size.width, line), round) }
                        val under = r * 1.55f
                        drawCircle(Brush.radialGradient(0.55f to Color.Black.copy(alpha = 0.38f), 1f to Color.Transparent, center = Offset(x, y + 1.5.dp.toPx()), radius = under), under, Offset(x, y + 1.5.dp.toPx()))
                        drawCircle(DeckColors.white, r, Offset(x, y))
                        drawCircle(DeckColors.accent, r * 0.42f * lit, Offset(x, y))
                    },
            )
            Text(
                format(value), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = lerp(DeckColors.white, DeckColors.page, lit), textAlign = TextAlign.End, maxLines = 1, softWrap = false,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.width(52.dp),
            )
        }
    }
}

/** Does something; one that ends the game says so and waits for a second press. */
@Composable
internal fun QuickAction(key: String, icon: ImageVector, label: String, sure: String? = null, detail: String? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(hot) { if (!hot) { delay(2_500); asking = false } }
    fun press() { if (sure == null || asking) onClick() else asking = true }
    QuickRow(
        key, icon, if (asking && sure != null) sure else label, src, true,
        Modifier.hoverable(src).clickable(src, null, role = Role.Button, onClick = ::press).controllerConfirm(onClick = ::press),
        ink = if (asking) Color(0xFFFF8A75) else DeckColors.text, detail = detail?.takeIf { asking },
    ) {}
}
