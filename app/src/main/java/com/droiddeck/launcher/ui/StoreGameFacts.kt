package com.droiddeck.launcher.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.stores.GameFacts
import com.droiddeck.launcher.stores.Lookup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/** What other sites say of the game. */
internal class GameScores(val metacritic: Lookup<GameFacts.Metacritic>, val hltb: Lookup<GameFacts.Hltb>) {
    /** Whether one of them knows the game, or may still answer. */
    val any: Boolean get() = metacritic != Lookup.None || hltb != Lookup.None
}

/** Who made the game, when it came out and where it is on the device; empty for what is not known. */
internal class GameCredits(val developer: String, val publisher: String, val released: String, val folder: String) {
    val empty: Boolean get() = listOf(developer, publisher, released, folder).all { it.isBlank() }
}

@Composable
internal fun rememberGameScores(title: String?): GameScores {
    val ctx = LocalContext.current.applicationContext
    var metacritic by remember(title) { mutableStateOf(title?.let { GameFacts.peekMetacritic(it) } ?: if (title == null) Lookup.None else Lookup.Pending) }
    var hltb by remember(title) { mutableStateOf(title?.let { GameFacts.peekHltb(it) } ?: if (title == null) Lookup.None else Lookup.Pending) }
    LaunchedEffect(title) {
        if (title == null) return@LaunchedEffect
        launch { metacritic = withContext(Dispatchers.IO) { GameFacts.metacritic(ctx, title) }?.let { Lookup.Found(it) } ?: Lookup.None }
        launch { hltb = withContext(Dispatchers.IO) { GameFacts.hltb(ctx, title) }?.let { Lookup.Found(it) } ?: Lookup.None }
    }
    return GameScores(metacritic, hltb)
}

@Composable
internal fun CreditRows(credits: GameCredits, scores: GameScores?) {
    val released = remember(credits.released) { GameFacts.releaseLabel(credits.released) }
    for ((label, value) in listOf(
        R.string.stores_fact_developer to credits.developer,
        R.string.stores_fact_publisher to credits.publisher.takeUnless { it.trim().equals(credits.developer.trim(), ignoreCase = true) },
        R.string.stores_fact_released to released,
    )) if (!value.isNullOrBlank()) FactRow(stringResource(label), value)
    val metacritic = stringResource(R.string.stores_fact_metacritic)
    when (val it = scores?.metacritic) {
        is Lookup.Found -> FactRow(metacritic, "${it.value.score}", link = it.value.url, mark = metacriticColour(it.value.score))
        Lookup.Pending -> FactRow(metacritic, "…")
        else -> Unit
    }
    val hltb = stringResource(R.string.stores_fact_hltb)
    when (val it = scores?.hltb) {
        is Lookup.Found -> hltbRuns(it.value).map { (secs, what) -> "$what ${hltbTime(secs)}" }.takeIf { runs -> runs.isNotEmpty() }?.let { runs -> FactRow(hltb, runs.joinToString(if (DeckStacked) "\n" else " · "), link = it.value.url) }
        Lookup.Pending -> FactRow(hltb, "…")
        else -> Unit
    }
    if (credits.folder.isNotBlank()) FactRow(stringResource(R.string.game_install_folder), credits.folder)
}

/** A fact of the game, laid out as a row of settings: what it is on the left and its value on the right. [link] is the page it comes from, which it opens. */
@Composable
internal fun FactRow(label: String, value: String, link: String? = null, mark: Color? = null) {
    val ctx = LocalContext.current
    val src = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (rememberHot(src)) Color.White.copy(alpha = 0.12f) else Color.Transparent, Motion.tw(110), label = "factFill")
    val open = { if (link != null) openUrl(ctx, link) }
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.paneItem("fact:$label").fillMaxWidth().background(fill).hoverable(src)
            .then(if (link == null) Modifier.focusable(interactionSource = src) else Modifier.clickable(src, null, role = Role.Button, onClick = open).controllerConfirm(onClick = open))
            .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
            if (link != null) Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = DeckColors.dim, modifier = Modifier.size(13.dp))
        }
        if (mark != null) Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Black, color = DeckColors.page, maxLines = 1, modifier = Modifier.clip(Shape12).background(mark).padding(horizontal = 8.dp, vertical = 3.dp))
        } else Text(value, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(LocalPalette.current.line))
}

@Composable
private fun hltbRuns(t: GameFacts.Hltb): List<Pair<Int, String>> = listOf(
    t.main to stringResource(R.string.stores_hltb_main),
    t.extras to "${stringResource(R.string.stores_hltb_main)} ${stringResource(R.string.stores_hltb_extras)}",
    t.completionist to stringResource(R.string.stores_hltb_completionist),
).filter { it.first > 0 }

@Composable
private fun hltbTime(secs: Int): String =
    GameFacts.hours(secs)?.let { stringResource(R.string.stores_hltb_hours, it) } ?: stringResource(R.string.stores_hltb_minutes, maxOf(1, secs / 60))

internal fun metacriticColour(score: Int): Color = when {
    score >= 75 -> Color(0xFF66CC33)
    score >= 50 -> Color(0xFFFFCC33)
    else -> Color(0xFFFF6874)
}
