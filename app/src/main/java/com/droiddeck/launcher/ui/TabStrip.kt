package com.droiddeck.launcher.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A row of tabs: a soft pill stays on the open one and a white one follows the controller. */
internal class TabStrip {
    val open = GlideBlock()
    val focus = GlideBlock()
    /** The open tab, where the controller comes in. */
    val entry = FocusRequester()
}

private val TabCorner = 20.dp
private val PadSteps = setOf(FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right)

@Composable
internal fun rememberTabStrip(): TabStrip = remember { TabStrip() }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.tabStrip(strip: TabStrip): Modifier =
    glideBlock(strip.open, DeckColors.white.copy(alpha = 0.16f), TabCorner).glideBlock(strip.focus, DeckColors.white, TabCorner)
        .focusProperties { enter = { if (it in PadSteps) strip.entry else FocusRequester.Default } }.focusGroup()

private val TabFade = 28.dp

/** Keeps a tab [reach] away from both ends, or in the middle when it is too long for that. */
@OptIn(ExperimentalFoundationApi::class)
private class TabSnap(private val reach: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val apart = apart(size, containerSize, reach)
        return if (offset < apart) offset - apart else (offset + size + apart - containerSize).coerceAtLeast(0f)
    }

    companion object {
        fun apart(size: Float, containerSize: Float, reach: Float): Float = ((containerSize - size) / 2).coerceIn(0f, reach)
    }
}

/** The tabs in a line, which scrolls when they do not all fit: the end with more of them fades, and the one in use, marked by [open], stays clear of it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TabScroll(open: GlideBlock, modifier: Modifier, tabs: Modifier, scroll: ScrollState = rememberScrollState(), content: @Composable RowScope.() -> Unit) {
    val reach = with(LocalDensity.current) { TabFade.toPx() }
    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(reach) { TabSnap(reach) }) {
        Row(modifier.fadeEnds(scroll, open, reach).horizontalScroll(scroll).then(tabs), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

private fun Modifier.fadeEnds(scroll: ScrollState, open: GlideBlock, reach: Float): Modifier = graphicsLayer { compositingStrategy = if (scroll.maxValue > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
    .drawWithContent {
        drawContent()
        val wide = open.target?.let { TabSnap.apart(it.width, size.width, reach) } ?: reach
        fun fade(hidden: Int, edge: Float, inner: Float) {
            if (hidden <= 0 || wide < 1f) return
            val shade = Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 1f - (hidden / reach).coerceAtMost(1f)), Color.Black), edge, inner)
            drawRect(shade, Offset(minOf(edge, inner), 0f), Size(wide, size.height), blendMode = BlendMode.DstIn)
        }
        val (left, right) = (scroll.value to scroll.maxValue - scroll.value).let { (past, more) -> if (layoutDirection == LayoutDirection.Ltr) past to more else more to past }
        fade(left, 0f, wide)
        fade(right, size.width, size.width - wide)
    }

@Composable
internal fun StripTab(text: String, key: Any, on: Boolean, strip: TabStrip, modifier: Modifier = Modifier, count: Int = 0, onPick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val ink by animateColorAsState(if (hot) DeckColors.page else if (on) DeckColors.white else DeckColors.dim, Motion.tw(130), label = "tabInk")
    Row(
        modifier.then(if (on) Modifier.focusRequester(strip.entry) else Modifier).heightIn(min = 40.dp).glideSpot(strip.open, key, on).glideSpot(strip.focus, key, hot)
            .hoverable(src).selectable(selected = on, interactionSource = src, indication = null, role = Role.Tab, onClick = onPick).controllerConfirm(onClick = onPick)
            .padding(horizontal = if (DeckRoomy) 16.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, fontSize = if (DeckRoomy) 15.sp else 14.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1, softWrap = false)
        if (count > 0) Text(count.toString(), fontSize = 12.sp, color = if (hot) DeckColors.page.copy(alpha = 0.7f) else DeckColors.dim, maxLines = 1)
    }
}

/** A shoulder button beside the tabs it moves through. */
@Composable
internal fun ShoulderKey(name: String) {
    val down = PadPress.down == name
    val scale by animateFloatAsState(if (down) 0.82f else 1f, if (down) Motion.tw(60) else Motion.sp(0.4f, 900f), label = "shoulder")
    Text(name, fontSize = 11.sp, fontWeight = FontWeight.Black, color = DeckColors.page, modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(RoundedCornerShape(5.dp)).background(if (down) DeckColors.white else DeckColors.dim).padding(horizontal = 7.dp, vertical = 3.dp))
}
