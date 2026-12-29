package com.droiddeck.launcher.ui

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@Composable
internal fun headingUppercase(text: String): String =
    text.uppercase(LocalConfiguration.current.locales[0] ?: Locale.ROOT)

@Composable
internal fun Eyebrow(t: String) {
    val pal = LocalPalette.current
    val rule = remember { Animatable(0f) }
    LaunchedEffect(Unit) { rule.animateTo(1f, Motion.tw(600, 120)) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(modifier = Modifier.width(18.dp).height(1.5.dp).graphicsLayer { scaleX = rule.value; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) }.background(pal.signal))
        Text(headingUppercase(t), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp, color = pal.signal)
    }
}

@Composable internal fun Title(t: String) = Text(t, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))

@Composable internal fun Note(t: String) = Text(t, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().clip(Shape12).background(MaterialTheme.colorScheme.surface).border(1.dp, LocalPalette.current.line2, Shape12).padding(12.dp))

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Actions(content: @Composable RowScope.() -> Unit) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
) { content() }

@Composable
internal fun BackLink(label: String, compact: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val shape = Shape12
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.paneItem("back:$label").heightIn(min = if (compact) 44.dp else 48.dp)
            .clip(shape)
            .background(if (hot) pal.focus else Color.White.copy(alpha = 0.04f))
            .glideBorder(hot, shape, pal.focus)
            .hoverable(src).clickable(interactionSource = src, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .controllerConfirm(onClick = onClick)
            .padding(start = 8.dp, end = 16.dp),
    ) {
        Icon(Icons.Filled.ChevronLeft, contentDescription = null, tint = if (hot) pal.background else colors.onBackground, modifier = Modifier.size(22.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (hot) pal.background else colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun rememberHot(src: MutableInteractionSource): Boolean = src.collectIsFocusedAsState().value || src.collectIsHoveredAsState().value

@Composable
internal fun DialogToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val pal = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val flip = { onChange(!checked) }
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().clip(Shape12)
            .background(if (hot) pal.signal.copy(alpha = 0.12f) else Color.Transparent)
            .border(if (hot) 2.dp else 1.dp, if (hot) pal.signal else pal.line, Shape12)
            .hoverable(src)
            .clickable(interactionSource = src, indication = null, role = Role.Switch, onClick = flip)
            .controllerConfirm(onClick = flip)
            .padding(horizontal = 14.dp),
    ) {
        Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
        ToggleSwitch(checked, label = label, modifier = Modifier.focusProperties { canFocus = false }) { onChange(it) }
    }
}

@Composable
internal fun PrimaryButton(
    text: String,
    enabled: Boolean = true,
    main: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    icon: ImageVector? = null,
    fill: Boolean = false,
    progress: Float? = null,
    playGame: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pal = LocalPalette.current
    val shownProgress by animateFloatAsState(progress?.coerceIn(0f, 1f) ?: 0f, Motion.tw(300), label = "btnProgress")
    val onGame = LocalGameButtons.current
    val btnShape = Shape12
    val frontFocus = if (main) LocalFrontFocus.current else null
    val track = (if (frontFocus == null) Modifier.paneItem("btn:$text") else Modifier).downToFirstTile().then(if (main) Modifier.tileHint(if (enabled) TileHint.OPEN else TileHint.NONE) else Modifier)
    val src = remember { MutableInteractionSource() }
    val here = rememberHot(src)
    val hot = here && enabled
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) 0.955f else if (hot) 1.02f else 1f, Motion.sp(0.5f, Spring.StiffnessMedium), label = "btnScale")
    val lift by animateFloatAsState(if (hot) 14f else 6f, Motion.tw(300), label = "btnLift")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (fill) Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally) else Arrangement.spacedBy(8.dp),
        modifier = modifier.then(track)
            .heightIn(min = if (onGame) GameActionHeight else if (compact) 44.dp else 48.dp)
            .then(if (frontFocus != null) Modifier.focusRequester(frontFocus.primary).frontFocusAttach(frontFocus, FrontFocusSlot.PRIMARY).onFocusChanged { if (it.isFocused) frontFocus.last = FrontFocus.PRIMARY } else Modifier)
            .graphicsLayer { scaleX = scale; scaleY = scale; shadowElevation = if (enabled) lift.dp.toPx() else 0f; shape = btnShape; clip = false; ambientShadowColor = Color.Black; spotShadowColor = Color.Black }
            .clip(btnShape)
            .background(Brush.linearGradient(when {
                !enabled -> listOf(colors.surfaceVariant, colors.surfaceVariant)
                playGame -> listOf(Color(0xFF4FA83A), Color(0xFF2E8A3E))
                else -> listOf(pal.fill, pal.fill2)
            }))
            .then(if (progress != null) Modifier.drawBehind {
                val done = size.width * shownProgress
                if (enabled) drawRect(Color.Black.copy(alpha = 0.32f), topLeft = androidx.compose.ui.geometry.Offset(done, 0f), size = androidx.compose.ui.geometry.Size(size.width - done, size.height))
                else drawRect(pal.signal.copy(alpha = 0.4f), size = androidx.compose.ui.geometry.Size(done, size.height))
            } else Modifier)
            .then(if (enabled) Modifier else Modifier.border(1.dp, pal.line2, btnShape))
            .shine(hot)
            .glideBorder(here && (enabled || main), btnShape, pal.focus, hotWidth = 2.5.dp, hotFillAlpha = 0f)
            // The main one keeps the focus while it has nothing to do, or a controller would be left somewhere else on the page.
            .hoverable(src).clickable(role = Role.Button, interactionSource = src, indication = null, enabled = enabled || main) { if (enabled) onClick() }
            .semantics { if (!enabled) disabled() }
            .padding(
                start = if (fill) 12.dp else if (large) 20.dp else if (onGame) 18.dp else if (compact) 10.dp else if (icon != null) 14.dp else 18.dp,
                end = if (fill) 12.dp else if (large) 26.dp else if (onGame) 20.dp else if (compact) 10.dp else 18.dp,
                top = if (large) 16.dp else if (onGame) 8.dp else if (compact) 7.dp else 11.dp,
                bottom = if (large) 16.dp else if (onGame) 8.dp else if (compact) 7.dp else 11.dp,
            ),
    ) {
        val fg = if (!enabled) colors.onSurfaceVariant else if (playGame) Color.White else colors.onPrimary
        if (icon != null) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(if (large) 20.dp else 17.dp))
        val style = LocalTextStyle.current.merge(TextStyle(
            fontSize = if (large) 17.sp else if (compact) 12.sp else 15.sp,
            fontWeight = if (large) FontWeight.Bold else FontWeight.SemiBold, letterSpacing = 0.5.sp, color = fg,
        ))
        if (fill) FittedLabel(text, style, Modifier.weight(1f, fill = false))
        else Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FittedLabel(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val max = constraints.maxWidth
        val size = remember(text, style, max) {
            var size = style.fontSize
            while (size.value > 10f && measurer.measure(text, style.copy(fontSize = size), maxLines = 1, softWrap = false).size.width > max) size = (size.value - 0.5f).sp
            size
        }
        Text(text, style = style.copy(fontSize = size), maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun ProgressLabel(label: @Composable (Modifier) -> Unit, progress: Float?, fontSize: androidx.compose.ui.unit.TextUnit = 15.sp, ink: Color = MaterialTheme.colorScheme.onBackground) {
    val pal = LocalPalette.current
    Box(contentAlignment = Alignment.Center) {
        label(Modifier.alpha(if (progress == null) 1f else 0f))
        if (progress != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (progress > 0f) CircularProgressIndicator(progress = { progress }, strokeWidth = 2.dp, color = pal.signal, trackColor = pal.signal.copy(alpha = 0.22f), modifier = Modifier.size(16.dp))
            else CircularProgressIndicator(strokeWidth = 2.dp, color = pal.signal, modifier = Modifier.size(16.dp))
            Text("${(progress * 100).toInt()}%", fontSize = fontSize, fontWeight = FontWeight.SemiBold, maxLines = 1,
                color = ink)
        }
    }
}

internal val GameActionHeight = 40.dp
internal val GameActionBorder = Color.White.copy(alpha = 0.14f)

/**
 * The square button with only an icon. [primary] is the blue one, [bare] has nothing behind it until it is in focus, as in the bars.
 * In focus it turns white like every other button, or red when it takes something away.
 */
@Composable
internal fun IconAction(
    icon: ImageVector, label: String, id: String, modifier: Modifier = Modifier, size: Dp = GameActionHeight, glyph: Dp = size * 0.5f,
    primary: Boolean = false, bare: Boolean = false, danger: Boolean = false, enabled: Boolean = true, tint: Color = DeckColors.white, onClick: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src) && enabled
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, Motion.sp(0.5f, Spring.StiffnessMedium), label = "iconScale")
    val fill by animateColorAsState(when {
        hot -> if (danger) MaterialTheme.colorScheme.error else DeckColors.white
        primary -> DeckColors.accent
        bare -> Color.Transparent
        else -> Color.White.copy(alpha = 0.12f)
    }, Motion.tw(120), label = "iconFill")
    Box(
        modifier.paneItem("btn:$id").testTag(id).downToFirstTile().size(size).graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.4f }.clip(Shape12).background(fill)
            .glideBorder(hot, Shape12, if (danger) MaterialTheme.colorScheme.error else DeckColors.white, if (bare || primary) Color.Transparent else GameActionBorder, hotFillAlpha = 0f)
            .hoverable(src).clickable(src, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick).controllerConfirm(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (hot) DeckColors.page else tint, modifier = Modifier.size(glyph)) }
}

@Composable
internal fun SecondaryButton(text: String, enabled: Boolean = true, compact: Boolean = false, modifier: Modifier = Modifier, progress: Float? = null, fillLevel: Float? = null, danger: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // [fillLevel]: the button itself is the progress bar, filled from the left behind its text (0..1), gliding between values.
    val filled by animateFloatAsState((fillLevel ?: 0f).coerceIn(0f, 1f), Motion.tw(400), label = "secFillLevel")
    val onGame = LocalGameButtons.current
    val shape = Shape12
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src) && enabled
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.955f else if (hot) 1.02f else 1f, Motion.sp(0.5f, Spring.StiffnessMedium), label = "secScale")
    val pal = LocalPalette.current
    val fill by animateColorAsState(if (hot) (if (danger) colors.error else pal.focus) else Color.White.copy(alpha = if (onGame) 0.12f else 0.09f), Motion.tw(150), label = "secFill")
    val ink by animateColorAsState(if (hot) pal.background else if (danger) colors.error else colors.onBackground, Motion.tw(120), label = "secInk")
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.paneItem("btn:$text").downToFirstTile().heightIn(min = if (onGame) GameActionHeight else if (compact) 44.dp else 48.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(shape).background(fill)
            .then(if (fillLevel == null) Modifier else Modifier.drawBehind {
                drawRect(pal.signal.copy(alpha = 0.42f), size = androidx.compose.ui.geometry.Size(size.width * filled, size.height))
            })
            .glideBorder(hot, shape, if (danger) colors.error else pal.focus, if (onGame) GameActionBorder else pal.line2)
            // The label always gets a layer of its own: sharing one with the fill and outline, they did not draw under the agent's latest reply.
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .hoverable(src).clickable(role = androidx.compose.ui.semantics.Role.Button, interactionSource = src, indication = LocalIndication.current, enabled = enabled, onClick = onClick)
            .controllerConfirm(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (onGame) 16.dp else if (compact) 10.dp else 16.dp, vertical = if (onGame) 8.dp else if (compact) 7.dp else 11.dp),
    ) {
        ProgressLabel({ m -> Text(text, fontSize = if (compact || onGame) 13.sp else 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp, color = ink, maxLines = 1, modifier = m) },
            progress, ink = ink, fontSize = if (compact || onGame) 13.sp else 15.sp)
    }
}

