package com.droiddeck.launcher.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import com.droiddeck.launcher.black.Patch
import com.droiddeck.launcher.black.Patches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class PatchRow(val patch: Patch, val state: Patch.State, val on: Boolean, val fps: Patch.Fps?)

/** The patches that fit a game with what is known about them in its installed version; null while they are read. */
@Composable
internal fun rememberPatches(appId: String, revision: Int): List<PatchRow>? {
    val context = LocalContext.current.applicationContext
    return produceState<List<PatchRow>?>(null, appId, revision) {
        value = withContext(Dispatchers.IO) {
            val build = Patches.gameBuild(context, appId)
            Patches.all(context).filter { it.fits(appId) }.map { patch ->
                val state = patch.state(appId, build)
                PatchRow(patch, state, Patches.enabled(context, appId, patch, state), patch.fps(appId, build))
            }
        }
    }.value
}

@Composable
internal fun PatchesPage(gameKey: String, s: FrontEndState) {
    val game = remember(gameKey) { GameRef.parse(gameKey) }.game(s.steamGames) ?: return
    val context = LocalContext.current.applicationContext
    var revision by remember { mutableIntStateOf(0) }
    val rows = rememberPatches(game.profileKey, revision)
    PatchesPage(StageArt.of(game), rows) { row ->
        Patches.setEnabled(context, game.profileKey, row.patch, !row.on, rows.orEmpty().map { it.patch })
        revision++
    }
}

@Composable
internal fun PatchesPage(art: StageArt, rows: List<PatchRow>?, onToggle: (PatchRow) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().bleed().background(DeckColors.page).testTag("patches-page")) {
        val cut = LocalSideCutout.current
        val side = DeckSide + maxOf(cut.first, cut.second)
        val tall = DeckRoomy || maxHeight > maxWidth
        val head = if (tall) 300.dp else 190.dp
        AsyncImage(art.hero ?: art.cover, null, contentScale = ContentScale.Crop, alignment = HeroAlignment, modifier = Modifier.fillMaxWidth().height(head).drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(0f to DeckColors.page.copy(alpha = 0.55f), 0.4f to DeckColors.page.copy(alpha = 0.25f), 1f to DeckColors.page))
        })
        val focus = LocalFrontFocus.current
        val scroll = rememberScrollState()
        val gone = with(LocalDensity.current) { (head - DeckTopBarHeight - 46.dp).toPx() }
        NameInTopBar(art.title) { ((scroll.value - gone * 0.8f) / (gone * 0.2f)).coerceIn(0f, 1f) }
        var inside by remember { mutableStateOf(false) }
        val listed = rows?.sortedBy { it.state == Patch.State.BROKEN }
        val first = listed?.firstOrNull { it.state != Patch.State.BROKEN }?.patch?.id
        LaunchedEffect(first) { if (first != null && !inside) holdFocus({ inside }) { focus?.items?.get("patch:$first") } }
        Column(Modifier.fillMaxSize().onFocusChanged { inside = it.hasFocus }.underTopBar(scroll).pageScroll(scroll, DeckTopBarHeight, DeckFooterHeight).padding(horizontal = side).padding(top = DeckTopBarHeight, bottom = 20.dp + DeckFooterHeight), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            var failed by remember(art) { mutableStateOf(false) }
            Box(Modifier.height(head - DeckTopBarHeight - 46.dp), contentAlignment = Alignment.BottomStart) {
                if (art.logo != null && !failed) AsyncImage(art.logo, art.title, contentScale = ContentScale.Fit, alignment = Alignment.BottomStart, onError = { failed = true }, modifier = Modifier.height(if (tall) 96.dp else 66.dp).widthIn(max = 300.dp))
                else Text(art.title, fontSize = 28.sp, fontWeight = FontWeight.Black, color = DeckColors.white, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(stringResource(R.string.black_patches), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = DeckColors.white, modifier = Modifier.entrance(0))
            Text(stringResource(R.string.black_patches_hint), fontSize = 14.sp, lineHeight = 20.sp, color = DeckColors.dim, modifier = Modifier.entrance(1).widthIn(max = 720.dp).padding(bottom = 6.dp))
            if (rows != null && rows.isEmpty()) Text(stringResource(R.string.patches_empty), fontSize = 15.sp, color = DeckColors.text)
            listed?.forEachIndexed { i, row -> PatchCard(row, Modifier.entrance(2 + i)) { onToggle(row) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PatchCard(row: PatchRow, modifier: Modifier, onToggle: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val broken = row.state == Patch.State.BROKEN
    val lit = hot && !broken
    val fill by animateColorAsState(if (lit) DeckColors.white else if (hot) lerp(DeckColors.raised, DeckColors.white, 0.12f) else DeckColors.raised, Motion.tw(130), label = "patchFill")
    val ink by animateColorAsState(if (lit) DeckColors.page else DeckColors.white, Motion.tw(130), label = "patchInk")
    val soft by animateColorAsState(if (lit) DeckColors.page.copy(alpha = 0.7f) else DeckColors.dim, Motion.tw(130), label = "patchSoft")
    Row(
        modifier.paneItem("patch:${row.patch.id}").testTag("patch-${row.patch.id}").fillMaxWidth().clip(Shape12).background(fill)
            .hoverable(src).then(if (broken) Modifier.focusable(interactionSource = src) else Modifier.toggleable(row.on, src, null, role = Role.Switch) { onToggle() }.controllerConfirm(onClick = onToggle)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.patch.name, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = ink)
            Text(row.patch.about, fontSize = 14.sp, lineHeight = 20.sp, color = soft)
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(30.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PatchFact(stringResource(R.string.patch_fact_tested), stringResource(when (row.state) {
                    Patch.State.WORKS -> R.string.black_patch_works
                    Patch.State.WORKED_IN_ANOTHER_BUILD -> R.string.black_patch_worked
                    Patch.State.LIKELY -> R.string.black_patch_likely
                    Patch.State.UNTESTED -> R.string.black_patch_untested
                    Patch.State.BROKEN -> R.string.black_patch_broken
                }), ink, soft, when (row.state) {
                    Patch.State.WORKS, Patch.State.LIKELY -> DeckColors.play
                    Patch.State.WORKED_IN_ANOTHER_BUILD -> AttentionAmber
                    Patch.State.UNTESTED -> null
                    Patch.State.BROKEN -> Color(0xFFE0483E)
                })
                PatchFact(stringResource(R.string.patch_fact_image), stringResource(if (row.patch.changesImage) R.string.black_patch_changes_image else R.string.black_patch_same_image), ink, soft)
                row.fps?.let { PatchFact("FPS", if (it.without == it.with) stringResource(R.string.patch_fps_same, it.with) else "${it.without} → ${it.with}", ink, soft) }
            }
        }
        if (!broken) SwitchMark(row.on)
    }
}

@Composable
private fun PatchFact(label: String, value: String, ink: Color, soft: Color, dot: Color? = null) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(label.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, color = soft, maxLines = 1)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        if (dot != null) Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
