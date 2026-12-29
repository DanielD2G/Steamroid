package com.droiddeck.launcher.ui

import androidx.compose.ui.platform.testTag
import com.droiddeck.launcher.R
import androidx.compose.ui.res.stringResource
import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.node.currentValueOf
import androidx.compose.foundation.focusable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.ui.GlidePopup as Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

internal object HeldKeys {
    @Volatile var confirm = false
}

internal fun Modifier.controllerConfirm(enabled: Boolean = true, onClick: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val keyEvent = event.nativeKeyEvent
    if (keyEvent.keyCode != KeyEvent.KEYCODE_BUTTON_A) {
        false
    } else {
        if (enabled && keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) onClick()
        true
    }
}

internal fun Modifier.controllerBack(onBack: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val keyEvent = event.nativeKeyEvent
    if (keyEvent.keyCode != KeyEvent.KEYCODE_BUTTON_B && keyEvent.keyCode != KeyEvent.KEYCODE_BACK) {
        false
    } else {
        if (keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) onBack()
        true
    }
}

internal fun Modifier.blockTouches(): Modifier = pointerInput(Unit) { detectTapGestures { } }

internal fun Modifier.tapOutside(onTap: () -> Unit): Modifier =
    pointerInput(onTap) { detectTapGestures(onTap = { onTap() }) }

internal fun Modifier.bumpers(onPrevious: () -> Unit, onNext: () -> Unit): Modifier = this then BumpersElement(onPrevious, onNext)

private data class BumpersElement(val onPrevious: () -> Unit, val onNext: () -> Unit) :
    androidx.compose.ui.node.ModifierNodeElement<BumpersNode>() {
    override fun create() = BumpersNode(onPrevious, onNext)
    override fun update(node: BumpersNode) {
        node.onPrevious = onPrevious
        node.onNext = onNext
    }
}

internal class BumpersNode(var onPrevious: () -> Unit, var onNext: () -> Unit) :
    Modifier.Node(), androidx.compose.ui.input.key.KeyInputModifierNode, androidx.compose.ui.node.CompositionLocalConsumerModifierNode {
    override fun onAttach() { PageBumpers.attached += this }
    override fun onDetach() { PageBumpers.attached -= this }
    override fun onPreKeyEvent(event: androidx.compose.ui.input.key.KeyEvent): Boolean = PageBumpers.handle(event.nativeKeyEvent, this)
    override fun onKeyEvent(event: androidx.compose.ui.input.key.KeyEvent): Boolean = false

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    fun step(previous: Boolean) {
        releaseFocusedTextField(currentValueOf(androidx.compose.ui.platform.LocalView))
        OpenMenus.leaveAll()
        if (previous) onPrevious() else onNext()
        // Android keeps touch mode through gamepad buttons, and the pages move the focus only outside it.
        val input = currentValueOf(LocalInputModeManager)
        if (input.inputMode != InputMode.Keyboard) input.requestInputMode(InputMode.Keyboard)
    }
}

internal object PageBumpers {
    val attached = androidx.compose.runtime.mutableStateListOf<BumpersNode>()

    fun handle(event: KeyEvent, node: BumpersNode? = attached.lastOrNull()): Boolean {
        val previous = event.keyCode == KeyEvent.KEYCODE_BUTTON_L1
        if (node == null || (!previous && event.keyCode != KeyEvent.KEYCODE_BUTTON_R1)) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) node.step(previous)
        return true
    }
}

internal val LocalRevealChecked = androidx.compose.runtime.compositionLocalOf { true }

/** Every drop-down and button of a settings row is this wide, so they line up in one column. */
internal val ControlWidth = 196.dp

class MenuHost {
    var open by mutableStateOf<String?>(null)
}

@Composable
fun rememberMenuHost(): MenuHost = remember { MenuHost() }

/** Below what opened it, or above where that has more room: over neither it nor the edges of the page. */
private class MenuPlace(private val gap: Int, private val side: Int, private val foot: Int, private val start: Boolean) : PopupPositionProvider {
    var room by mutableIntStateOf(Int.MAX_VALUE)
        private set

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val below = windowSize.height - foot - gap - anchorBounds.bottom
        val above = anchorBounds.top - 2 * gap
        room = maxOf(below, above)
        val x = if (start) anchorBounds.left else anchorBounds.right - popupContentSize.width
        val y = if (popupContentSize.height <= below || below >= above) anchorBounds.bottom + gap else anchorBounds.top - gap - popupContentSize.height
        return IntOffset(x.coerceIn(side, maxOf(side, windowSize.width - side - popupContentSize.width)), y.coerceAtLeast(gap))
    }
}

/** The menus open now, which close when the page under them changes. */
internal object OpenMenus {
    val leave = ArrayList<() -> Unit>()

    fun leaveAll() = leave.toList().forEach { it() }
}

private val StepKeys = setOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2)

private fun launcherOf(view: android.view.View) = view.context.findActivity() as? com.droiddeck.launcher.FrontEndActivity

// A popup is a window of its own, so controller input sent to it never reaches the launcher's.
private fun Modifier.passSteps(host: android.view.View): Modifier = onPreviewKeyEvent { event ->
    event.nativeKeyEvent.keyCode in StepKeys && launcherOf(host) != null && host.rootView.dispatchKeyEvent(event.nativeKeyEvent)
}

@Composable
private fun PassTriggerMotion(host: android.view.View) {
    val popup = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(popup, host) {
        val launcher = launcherOf(host)?.takeIf { it.window.decorView === host.rootView }
        if (launcher != null) popup.setOnGenericMotionListener { _, event -> launcher.onMenuMotion(event); false }
        onDispose { popup.setOnGenericMotionListener(null) }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun AnchoredMenu(
    open: Boolean, onDismiss: () -> Unit, title: String? = null, note: String? = null,
    compact: Boolean = false, maxWidth: androidx.compose.ui.unit.Dp = 340.dp,
    content: @Composable ColumnScope.(FocusRequester) -> Unit,
) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = open
    if (!state.currentState && !state.targetState && state.isIdle) return
    val dismissNow = rememberUpdatedState(onDismiss)
    if (open) androidx.compose.runtime.DisposableEffect(Unit) {
        val leave = { dismissNow.value() }
        OpenMenus.leave += leave
        onDispose { OpenMenus.leave -= leave }
    }
    val hostView = androidx.compose.ui.platform.LocalView.current
    val firstItemFocus = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current.inputMode
    LaunchedEffect(open, inputMode) {
        if (open && inputMode == InputMode.Keyboard) {
            repeat(2) { androidx.compose.runtime.withFrameNanos { } }
            runCatching { firstItemFocus.requestFocus() }
            android.util.Log.i("AnchoredMenu", "requested first option focus")
        }
    }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val gap = with(density) { 6.dp.roundToPx() }
    val side = with(density) { DeckSide.roundToPx() }
    val foot = with(density) { DeckFooterHeight.roundToPx() }
    val provider = remember(gap, side, foot, compact) { MenuPlace(gap, side, foot, start = compact) }
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
      TrackKeyWindow()
      PassTriggerMotion(hostView)
      val popupInput = LocalInputModeManager.current
      LaunchedEffect(open, inputMode) {
          if (!open || inputMode != InputMode.Keyboard) return@LaunchedEffect
          popupInput.requestInputMode(InputMode.Keyboard)
          repeat(8) {
              androidx.compose.runtime.withFrameNanos { }
              if (runCatching { firstItemFocus.captureFocus() }.getOrDefault(false)) {
                  firstItemFocus.freeFocus()
                  return@LaunchedEffect
              }
              runCatching { firstItemFocus.requestFocus() }
          }
      }
      run { CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration, LocalFrontFocus provides null) {
        AnimatedVisibility(
            visibleState = state,
            enter = fadeIn(Motion.tw(180)) + scaleIn(Motion.sp(0.7f), initialScale = 0.94f, transformOrigin = TransformOrigin(if (compact) 0f else 1f, 0f)),
            exit = fadeOut(Motion.tw(140)) + scaleOut(Motion.tw(140), targetScale = 0.96f, transformOrigin = TransformOrigin(if (compact) 0f else 1f, 0f)),
            label = "menu",
        ) {
            val maxHeight = with(density) { provider.room.coerceAtMost(configuration.screenHeightDp.dp.roundToPx()).toDp() }
            Column(
                modifier = Modifier
                    .then(if (compact) Modifier.widthIn(min = 120.dp, max = 260.dp).width(androidx.compose.foundation.layout.IntrinsicSize.Max) else Modifier.widthIn(min = 220.dp, max = minOf(maxWidth, configuration.screenWidthDp.dp - DeckSide * 2)))
                    .heightIn(max = maxHeight)
                    .shadow(24.dp, Shape12, ambientColor = Color.Black, spotColor = Color.Black)
                    .clip(Shape12)
                    .background(pal.surfaceVariant)
                    .border(1.dp, pal.signal.copy(alpha = 0.22f), Shape12)
                    .passSteps(hostView)
                    .controllerBack(onDismiss)
                    .padding(6.dp),
            ) {
                if (title != null) Text(
                    title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
                )
                val scroll = rememberScrollState()
                Box(Modifier.weight(1f, fill = false)) {
                    Column(
                        Modifier
                            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                if (scroll.canScrollForward) {
                                    val fade = 36.dp.toPx().coerceAtMost(size.height / 3)
                                    drawRect(
                                        androidx.compose.ui.graphics.Brush.verticalGradient(
                                            listOf(Color.Black, Color.Transparent), startY = size.height - fade, endY = size.height,
                                        ),
                                        topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - fade),
                                        size = androidx.compose.ui.geometry.Size(size.width, fade),
                                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                                    )
                                }
                            }
                            .pageScroll(scroll),
                    ) { androidx.compose.runtime.CompositionLocalProvider(LocalRevealChecked provides true) { content(firstItemFocus) } }
                    if (scroll.canScrollForward) Icon(
                        Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = colors.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.BottomCenter).size(20.dp),
                    )
                }
                if (note != null) {
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(pal.line))
                    Text(note, fontSize = 12.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
        }
      } }
    }
}

/** A line of a menu: an option when it says whether it is [checked], or something to do when it does not. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun MenuItem(
    label: String, checked: Boolean? = null, enabled: Boolean = true, detail: String? = null,
    trailing: (@Composable () -> Unit)? = null, leading: (@Composable () -> Unit)? = null,
    focusRequester: FocusRequester? = null, modifier: Modifier = Modifier, detailLines: Int = 2, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    val hot = src.collectIsFocusedAsState().value || src.collectIsHoveredAsState().value
    val shift by animateFloatAsState(if (hot) 2f else 0f, Motion.sp(0.5f), label = "miShift")
    val reveal = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    if (checked == true && LocalRevealChecked.current) LaunchedEffect(Unit) { reveal.bringIntoView() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth()
            .bringIntoViewRequester(reveal)
            .graphicsLayer { translationX = shift.dp.toPx() }
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .clip(Shape12)
            .background(if (hot && enabled) DeckColors.white else Color.Transparent)
            .glideBorder(hot && enabled, Shape12, pal.focus)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics { if (checked != null) selected = checked }
            .hoverable(src).clickable(role = androidx.compose.ui.semantics.Role.Button, interactionSource = src, indication = LocalIndication.current, enabled = enabled, onClick = onClick)
            .controllerConfirm(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        val lit = hot && enabled
        if (checked != null) Text("✓", fontSize = 12.sp, color = if (lit) DeckColors.page else pal.signal, modifier = Modifier.width(18.dp).alpha(if (checked) 1f else 0f).clearAndSetSemantics {})
        val ink = if (lit) DeckColors.page else if (checked == true) pal.signal else colors.onBackground
        if (leading != null) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides ink) { leading() }
            Spacer(Modifier.width(8.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 13.5.sp, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, fontSize = 12.sp, color = if (lit) DeckColors.page.copy(alpha = 0.7f) else colors.onSurfaceVariant, maxLines = detailLines, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
    }
}

@Composable
fun ValueChip(text: String, open: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val hot = src.collectIsFocusedAsState().value || src.collectIsHoveredAsState().value
    val pal = LocalPalette.current
    val rot by animateFloatAsState(if (open) 180f else 0f, Motion.sp(0.6f), label = "chipCaret")
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .width(ControlWidth).heightIn(min = 44.dp)
            .clip(Shape12)
            .background(colors.surfaceVariant)
            .glideBorder(hot, Shape12, pal.focus, if (open) pal.signal else pal.line2)
            .alpha(if (enabled) 1f else 0.5f)
            .hoverable(src).clickable(role = androidx.compose.ui.semantics.Role.Button, interactionSource = src, indication = LocalIndication.current, enabled = enabled, onClick = onClick)
            .controllerConfirm(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        AnimatedContent(
            targetState = text,
            modifier = Modifier.weight(1f, fill = false),
            transitionSpec = { (fadeIn(Motion.tw(260)) + slideInVertically(Motion.tw(260)) { it / 2 }) togetherWith (fadeOut(Motion.tw(160)) + slideOutVertically(Motion.tw(160)) { -it / 2 }) },
            label = "chipText",
        ) { t -> Text(t, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Outlined.ExpandMore, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp).rotate(rot))
    }
}

@Composable
fun SettingsGroup(title: String, detail: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        GroupTitle(title, detail)
        Column(modifier = Modifier.fillMaxWidth().card()) { content() }
    }
}

/** The surface every group of rows and every card shares. */
@Composable
internal fun Modifier.card(): Modifier = clip(Shape12).background(MaterialTheme.colorScheme.surface)

/** The heading over a group of rows, a card or a list. Its detail goes under it when both do not fit in a line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GroupTitle(title: String, detail: String? = null, modifier: Modifier = Modifier) = FlowRow(
    horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(2.dp),
    modifier = modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp),
) {
    val colors = MaterialTheme.colorScheme
    Text(headingUppercase(title), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(end = 10.dp).align(Alignment.CenterVertically))
    if (detail != null) Text(detail, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
}

/** [sideBySide] keeps a small control, such as a switch, beside its label on a narrow screen too. [stacked] is whether it goes under it. */
@Composable
fun SettingsRow(label: String, hint: String?, highlighted: Boolean = false, sideBySide: Boolean = false, stacked: Boolean = LocalNarrowPane.current && !sideBySide, control: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val bg by animateColorAsState(if (highlighted) pal.signal.copy(alpha = 0.10f) else Color.Transparent, Motion.tw(200), label = "rowBg")
    val hintText: @Composable (androidx.compose.ui.unit.TextUnit) -> Unit = { size ->
        if (hint != null) Text(hint, fontSize = size, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
    }
    if (stacked) Column(
        modifier = Modifier.searchTarget(label).fillMaxWidth().background(bg).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground)
        hintText(13.sp)
        Box(Modifier.padding(top = 8.dp)) { control() }
    } else Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.searchTarget(label).fillMaxWidth().background(bg).padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground)
            hintText(12.5.sp)
        }
        control()
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(pal.line))
}

@Composable
fun <T> ChoiceRow(
    host: MenuHost, key: String, label: String, hint: String?,
    options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, note: String? = null,
    chipModifier: Modifier = Modifier,
    details: Map<out T, String> = emptyMap(),
    onPick: (T) -> Unit,
) {
    SettingsRow(label, hint, highlighted = host.open == key) {
        ChoiceChip(host, key, label, options, selected, enabled, note, chipModifier, details, onPick)
    }
}

@Composable
internal fun <T> ChoiceChip(host: MenuHost, key: String, label: String, options: List<Pair<T, String>>, selected: T,
    enabled: Boolean = true, note: String? = null, modifier: Modifier = Modifier, details: Map<out T, String> = emptyMap(), onPick: (T) -> Unit) {
    val open = host.open == key
    Box {
        ValueChip(options.firstOrNull { it.first == selected }?.second ?: "-", open, enabled,
            modifier = modifier.testTag("setting-$key")) { host.open = if (open) null else key }
        AnchoredMenu(open, onDismiss = { if (host.open == key) host.open = null }, title = label, note = note) { firstItemFocus ->
            val start = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
            options.forEachIndexed { index, (value, text) ->
                MenuItem(text, checked = value == selected, detail = details[value], focusRequester = firstItemFocus.takeIf { index == start }) {
                    onPick(value)
                    host.open = null
                }
            }
        }
    }
}

@Composable
fun UncertainMark(description: String) {
    val colors = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(22.dp).clip(CircleShape).background(colors.surfaceVariant)
            .semantics { contentDescription = description },
    ) {
        Text("?", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.onSurfaceVariant)
    }
}

@Composable
fun ToggleRow(host: MenuHost, key: String, label: String, hint: String?, checked: Boolean, enabled: Boolean = true, chipModifier: Modifier = Modifier, onChange: (Boolean) -> Unit) =
    SettingsRow(label, hint, sideBySide = true) {
        ToggleSwitch(checked, enabled, label, chipModifier.testTag("setting-$key")) { host.open = null; onChange(it) }
    }

@Composable
fun ToggleSwitch(checked: Boolean, enabled: Boolean = true, label: String? = null, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = src.collectIsFocusedAsState().value || src.collectIsHoveredAsState().value
    val flip = { onChange(!checked) }
    val onLabel = stringResource(R.string.widgets_on)
    val offLabel = stringResource(R.string.widgets_off)
    Box(
        contentAlignment = Alignment.CenterEnd,
        modifier = modifier
            .heightIn(min = 48.dp).widthIn(min = 64.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .hoverable(src)
            .clickable(interactionSource = src, indication = null, enabled = enabled, role = Role.Switch, onClick = flip)
            .controllerConfirm(enabled = enabled, onClick = flip)
            .semantics { stateDescription = if (checked) onLabel else offLabel; if (label != null) contentDescription = label },
    ) { SwitchMark(checked, hot) }
}

/** What a switch looks like, for a card that is switched as a whole too. */
@Composable
internal fun SwitchMark(checked: Boolean, hot: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val track by animateColorAsState(if (checked) pal.signal else colors.surfaceVariant, Motion.tw(180), label = "switchTrack")
    val knob by animateFloatAsState(if (checked) 1f else 0f, Motion.sp(0.7f), label = "switchKnob")
    Box(
        Modifier.size(width = 52.dp, height = 30.dp).clip(CircleShape).background(track)
            .glideBorder(hot, CircleShape, if (checked) colors.onBackground else pal.focus, if (checked) pal.signal else pal.line2),
    ) {
        Box(
            Modifier.padding(4.dp).size(22.dp)
                .graphicsLayer { translationX = knob * 22.dp.toPx() }
                .clip(CircleShape)
                .background(if (checked) DeckColors.white else colors.onSurfaceVariant),
        )
    }
}

@Composable
fun ActionRow(label: String, hint: String?, button: String, onClick: () -> Unit, progress: Float? = null, modifier: Modifier = Modifier, fill: Float? = null, enabled: Boolean = true) {
    SettingsRow(label, hint) {
        SecondaryButton(button, enabled = enabled, compact = true, modifier = Modifier.width(ControlWidth).then(modifier), progress = progress, fillLevel = fill, onClick = onClick)
    }
}
