package com.droiddeck.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.R
import com.droiddeck.launcher.session.GameSettings
import com.droiddeck.launcher.session.SessionDisplay

private const val CUSTOM = "custom"
private const val OTHER_SCALE = "other-scale"

/** From the size a game draws to the one it is shown at. */
internal fun sizes(drawn: Pair<Int, Int>, shown: Pair<Int, Int>): String =
    "${drawn.first}×${drawn.second}" + if (drawn == shown) "" else " → ${shown.first}×${shown.second}"

/** The size a game is told the screen has. With [general], the first option is null: what every game gets. */
@Composable
internal fun ResolutionRow(host: MenuHost, panel: Pair<Int, Int>, picked: String?, general: String? = null, enabled: Boolean = true, onPick: (String?) -> Unit) {
    val choice = picked ?: SessionDisplay.MATCH_SCREEN
    val size = SessionDisplay.resolveChoice(panel, choice)
    val choices = SessionDisplay.resolutionOptions(panel)
    val selected = choices.firstOrNull { SessionDisplay.resolveChoice(panel, it) == size } ?: CUSTOM
    var editCustom by remember { mutableStateOf(false) }
    val options: List<Pair<String?, String>> = listOfNotNull(general?.let { null to it }) + choices.map { value ->
        val pixels = SessionDisplay.resolveChoice(panel, value)
        value to if (value == SessionDisplay.MATCH_SCREEN) stringResource(R.string.scale_native) + " · " + sizes(pixels, pixels)
            else sizes(pixels, pixels)
    } + (CUSTOM to if (selected == CUSTOM) sizes(size, size) else stringResource(R.string.mode_res_custom))
    ChoiceRow(host, "resolution", stringResource(R.string.quick_resolution), stringResource(if (enabled) R.string.black_next_launch else R.string.resolution_locked), options,
        if (general != null && picked == null) null else selected, enabled = enabled) { value ->
        if (value == CUSTOM) editCustom = true else onPick(value)
    }
    if (editCustom) CustomResolutionDialog(size, onSave = { editCustom = false; onPick("${it.first}x${it.second}") }, onDismiss = { editCustom = false })
}

/** What players call each scale, from AMD's names for its modes. */
@Composable
internal fun qualityName(quality: String): String {
    val scale = SessionDisplay.scale(quality) ?: return stringResource(R.string.scale_own_resolution)
    val name = when (scale) {
        1.3f -> R.string.scale_ultra_quality
        1.5f -> R.string.scale_quality
        1.7f -> R.string.scale_balanced
        2f -> R.string.scale_performance
        3f -> R.string.scale_ultra_performance
        else -> null
    }
    return listOfNotNull(name?.let { stringResource(it) }, "×" + SessionDisplay.formatScale(scale)).joinToString(" ")
}

/** Every quality a scaler can start from, with the size each draws at. The game's [resolution] is one when it is smaller than the screen. */
internal fun qualities(panel: Pair<Int, Int>, resolution: String, chosen: String?): List<Pair<String, String>> {
    val scales = (SessionDisplay.SCALES + listOfNotNull(chosen?.let(SessionDisplay::scale))).distinct().sorted().map(SessionDisplay::scaled)
    val own = listOf(GameSettings.AUTO).filter { GameSettings.quality(resolution, it) == GameSettings.AUTO }
    return (scales + own).map { it to SessionDisplay.resolveChoice(panel, if (it == GameSettings.AUTO) resolution else it).let { size -> sizes(size, size) } }
}

/** How large the game is drawn while a scaler brings it up to the screen. With [general], the first option is null: what every game gets. */
@Composable
internal fun QualityRow(host: MenuHost, panel: Pair<Int, Int>, resolution: String, picked: String?, general: String?, onPick: (String?) -> Unit) {
    var edit by remember { mutableStateOf(false) }
    val now = GameSettings.quality(resolution, picked ?: general)
    val choices = qualities(panel, resolution, now)
    val options: List<Pair<String?, String>> = listOfNotNull(general?.let { null to stringResource(R.string.game_setting_general, qualityName(GameSettings.quality(resolution, it))) }) +
        choices.map { (value, _) -> value to qualityName(value) } + (OTHER_SCALE to stringResource(R.string.mode_res_custom))
    ChoiceRow(host, "picture-quality", stringResource(R.string.scale_mode), stringResource(R.string.scale_mode_hint, choices.first { it.first == now }.second), options,
        if (general != null && picked == null) null else now, details = choices.toMap()) {
        if (it == OTHER_SCALE) edit = true else onPick(it)
    }
    if (edit) CustomScaleDialog(SessionDisplay.scale(now), onSave = { edit = false; onPick(SessionDisplay.scaled(it)) }, onDismiss = { edit = false })
}
