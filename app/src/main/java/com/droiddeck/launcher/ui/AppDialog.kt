package com.droiddeck.launcher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun rememberShown(onDismiss: () -> Unit): MutableTransitionState<Boolean> {
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    LaunchedEffect(shown.currentState, shown.isIdle) { if (shown.isIdle && !shown.currentState && !shown.targetState) onDismiss() }
    return shown
}

private val DIALOG_MARGIN = 12.dp
private val SIDE_GAP = 24.dp

@Composable
internal fun AppDialog(
    shown: MutableTransitionState<Boolean>, close: () -> Unit, label: String, wide: Boolean,
    modifier: Modifier = Modifier, maxWidth: Dp? = null,
    width: Dp? = null, fitContent: Boolean = false,
    back: (() -> Unit)? = null,
    scrollable: Boolean = true,
    fillHeight: Boolean = false,
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    side: (@Composable () -> Unit)? = null,
    sideRoom: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pal = LocalPalette.current
    val panelCap = maxWidth ?: if (wide) 860.dp else 560.dp
    VeilRing()
    GlideDialog(onDismissRequest = back ?: close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
      CompositionLocalProvider(LocalFrontFocus provides null) {
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().imePadding()
                .tapOutside(close),
        ) {
            val panel = (this.maxWidth - DIALOG_MARGIN * 2).coerceAtMost(panelCap)
            val free = (this.maxWidth - panel) / 2 - SIDE_GAP
            val beside = side != null && free >= sideRoom
            AnimatedVisibility(
                visibleState = shown,
                enter = fadeIn(Motion.tw(180)) + scaleIn(Motion.sp(0.7f), initialScale = 0.94f),
                exit = fadeOut(Motion.tw(140)) + scaleOut(Motion.tw(140), targetScale = 0.96f),
                label = label,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .padding(DIALOG_MARGIN)
                        .widthIn(max = panelCap)
                        .then(
                            when {
                                width != null -> Modifier.width(width)
                                fitContent -> Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max)
                                else -> Modifier.fillMaxWidth()
                            },
                        )
                        .heightIn(max = (LocalConfiguration.current.screenHeightDp - 24).dp)
                        .then(if (fillHeight) Modifier.fillMaxHeight() else Modifier)
                        .shadow(24.dp, Shape12, ambientColor = Color.Black, spotColor = Color.Black)
                        .clip(Shape12)
                        .background(pal.surfaceVariant.copy(alpha = 0.97f))
                        .border(1.dp, pal.signal.copy(alpha = 0.22f), Shape12)
                        .blockTouches()
                        .controllerBack(back ?: close)
                        .then(modifier)
                        .then(if (scrollable) Modifier.pageScroll(scrollState) else Modifier)
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalRevealChecked provides true) { content() }
                    if (side != null && !beside) side()
                }
            }
            if (side != null && beside) {
                AnimatedVisibility(
                    visibleState = shown,
                    enter = fadeIn(Motion.tw(180)),
                    exit = fadeOut(Motion.tw(140)),
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = SIDE_GAP),
                    label = "$label-side",
                ) {
                    Box(Modifier.widthIn(max = free).blockTouches()) { side() }
                }
            }
        }
      }
    }
}

@Composable
internal fun Small(text: String, error: Boolean = false) =
    Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)

