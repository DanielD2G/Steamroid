package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import com.droiddeck.launcher.R
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import com.droiddeck.launcher.session.GameLaunch.Stage

/** How far the whole launch is, so one line can tell it; the game's own loading is about half of it. */
private fun launchFraction(stage: Stage, percent: Int): Float {
    val known = percent.coerceIn(0, 100) / 100f
    return when (stage) {
        Stage.OPENING -> 0.25f * known
        Stage.STARTING -> 0.25f + 0.2f * known
        Stage.LOADING -> 0.45f + 0.55f * known
    }
}

/** A game on its way to the screen, or why it stopped when there is an [error]. [percent] is how far [stage] got, -1 when nobody knows. */
@Composable
internal fun LoadingOverlay(
    title: String, stage: Stage, percent: Int, detail: String, hint: String, error: String?, endedTitle: String,
    onCancel: () -> Unit, onLog: () -> Unit, onClose: () -> Unit, art: StageArt? = null,
) {
    val furniture: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
        if (error != null) Column(
            Modifier.align(androidx.compose.ui.BiasAlignment(0f, if (art == null) 0f else 0.62f)).pageScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp).entrance(0),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(endedTitle, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(error, fontSize = 15.sp, lineHeight = 21.sp, color = DeckColors.text, textAlign = TextAlign.Center, maxLines = 12, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp).widthIn(max = 560.dp))
            EndedActions(onLog, onClose)
        } else {
            Column(
                Modifier.align(androidx.compose.ui.BiasAlignment(0f, if (art == null) 0.1f else 0.52f)).padding(horizontal = 32.dp).entrance(6, ms = 500),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (art == null) {
                    DeckSpinner()
                    Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 26.dp, bottom = 16.dp).widthIn(max = 640.dp))
                }
                val stepDescription = stringResource(R.string.load_step, stage.ordinal + 1, Stage.entries.size)
                StageProgress(launchFraction(stage, percent), Modifier.semantics { contentDescription = stepDescription }.testTag("loading-progress"))
                AnimatedContent(detail, transitionSpec = {
                    (fadeIn(Motion.tw(260, 90)) + slideInVertically(Motion.tw(320, 60)) { it / 2 }).togetherWith(fadeOut(Motion.tw(140)) + slideOutVertically(Motion.tw(200)) { -it / 2 })
                }, contentAlignment = Alignment.TopCenter, label = "loadDetail") {
                    Text(it, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, color = DeckColors.text, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp).widthIn(max = 560.dp))
                }
            }
            if (hint.isNotEmpty()) AnimatedContent(
                hint, Modifier.align(Alignment.BottomCenter).padding(start = 24.dp, end = 24.dp, bottom = DeckFooterHeight + 16.dp),
                transitionSpec = { fadeIn(Motion.tw(500, 200)).togetherWith(fadeOut(Motion.tw(300))) }, contentAlignment = Alignment.BottomCenter, label = "loadHint",
            ) {
                Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = DeckColors.text.copy(alpha = 0.8f), textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 720.dp))
            }
            Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(DeckFooterHeight).entrance(8, y = DeckFooterHeight).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                LoadingLink(stringResource(R.string.black_view_log), "loading-log", onLog)
                Spacer(Modifier.weight(1f))
                FooterItem("B", stringResource(R.string.common_cancel), modifier = Modifier.testTag("loading-cancel"), onClick = onCancel)
            }
        }
    }
    Box(Modifier.fillMaxSize().blockTouches()) {
        if (art != null) {
            val begun = remember(art) { LaunchCurtain.startedAt.takeIf { LaunchCurtain.last === art && android.os.SystemClock.uptimeMillis() - it < 10_000 } }
            val now = remember(art) { android.os.SystemClock.uptimeMillis() }
            GameStage(art, begun ?: now, if (begun != null) LaunchCurtain.logoFrom else null, furniture)
        } else Box(Modifier.fillMaxSize().background(DeckColors.page).background(Brush.radialGradient(listOf(Color(0xFF1B3A57), Color.Transparent), radius = 1500f)), content = furniture)
    }
}

@Composable
private fun LoadingLink(label: String, tag: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    Text(
        label.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp, color = if (hot) DeckColors.page else DeckColors.text, maxLines = 1,
        modifier = Modifier.testTag(tag).clip(RoundedCornerShape(4.dp)).background(if (hot) DeckColors.white else Color.Transparent)
            .hoverable(src).clickable(src, null, role = Role.Button, onClick = onClick).controllerConfirm(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

@Composable
private fun EndedActions(onLog: () -> Unit, onClose: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 22.dp)) {
        SecondaryButton(stringResource(R.string.black_view_log), modifier = Modifier.focusRequester(first), onClick = onLog)
        SecondaryButton(stringResource(R.string.mode_back), onClick = onClose)
    }
}
