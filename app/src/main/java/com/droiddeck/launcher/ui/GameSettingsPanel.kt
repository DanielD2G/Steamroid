package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.black.ExternalBlack
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.hud.DroidDeckHudSize
import com.droiddeck.launcher.session.GameProfileManager
import com.droiddeck.launcher.session.FrameEngine
import com.droiddeck.launcher.session.GameSettings
import com.droiddeck.launcher.session.PictureScaler
import com.droiddeck.launcher.session.SessionDisplay

private val LIMITS = listOf(30, 40, 45, 60, 72, 90, 120, 144, 165)
private val SHARPNESSES = listOf(0, 25, 50, 75, 100)

/** Everything that can be set for one game. Each row follows the general setting until it is changed here. */
@Composable
internal fun GameSettingsPanel(host: MenuHost, game: Library.SteamGame) {
    val context = LocalContext.current.applicationContext
    val scope = game.profileKey.takeIf { it.isNotEmpty() } ?: return
    val show = LocalShowSection.current
    var revision by remember(scope) { mutableIntStateOf(0) }
    val patches = rememberPatches(scope, revision)
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        key(revision) {
            val own = remember { GameSettings(context, scope) }
            SettingsGroup(stringResource(R.string.black_patches)) {
                val on = patches.orEmpty().filter { it.on }.joinToString(", ") { it.patch.name }
                ActionRow(on.ifEmpty { stringResource(R.string.patches_off) }, stringResource(R.string.patches_row_hint), stringResource(R.string.patches_open), { show("$PATCHES_PAGE:${GameRef.key(game)}") }, modifier = Modifier.testTag("game-patches"))
            }
            SettingsGroup(stringResource(R.string.quick_this_game), detail = stringResource(R.string.game_settings_follow)) {
                PlayRows(host, own, remember { GameSettings(context, null) })
                BlackGameRow(host, scope)
                if (game.library != Library.ADDED) ArgumentsRow(own)
                ActionRow(stringResource(R.string.game_settings_reset), stringResource(R.string.game_reset_hint), stringResource(R.string.hud_reset_button), {
                    GameProfileManager.followGeneral(context, scope)
                    revision++
                }, modifier = Modifier.testTag("game-settings-reset"))
            }
        }
    }
}

internal fun about(scaler: PictureScaler): Int = when (scaler) {
    PictureScaler.ANDROID -> R.string.picture_scaler_android
    PictureScaler.FSR1 -> R.string.picture_scaler_fsr1
    PictureScaler.GSR -> R.string.picture_scaler_gsr
}

/** The settings a game runs with: the general ones, or one game's [own] over the [general] ones. */
@Composable
internal fun PlayRows(host: MenuHost, own: GameSettings, general: GameSettings? = null) {
    val context = LocalContext.current
    val panel = remember { SessionDisplay.panelSize(context) }
    val off = stringResource(R.string.widgets_off)
    val on = stringResource(R.string.widgets_on)
    /** The first choice of a game: what it gets without one of its own. */
    @Composable fun <T> follow(value: String): List<Pair<T?, String>> = if (general == null) emptyList() else listOf(null to stringResource(R.string.game_setting_general, value))

    var resolution by remember { mutableStateOf(own.resolution) }
    var quality by remember { mutableStateOf(own.multiplier) }
    fun name(scaler: PictureScaler?) = scaler?.label ?: off
    var scaler by remember { mutableStateOf(own.scaler ?: if (general == null) PictureScaler.ANDROID else null) }
    val filter = scaler ?: general?.scaler ?: PictureScaler.ANDROID
    val scaling = filter != PictureScaler.ANDROID
    val size = SessionDisplay.resolveChoice(panel, general?.resolution ?: SessionDisplay.MATCH_SCREEN)
    ResolutionRow(host, panel, resolution, follow<String>(sizes(size, size)).firstOrNull()?.second, enabled = !scaling) {
        own.resolution = it
        resolution = own.resolution
        quality = own.multiplier
    }
    ChoiceRow(host, "picture-scaler", stringResource(R.string.picture_scaler), stringResource(if (scaling) about(filter) else R.string.picture_scaler_off_hint),
        follow<PictureScaler>(name(general?.scaler)) + PictureScaler.entries.map { it to name(it) }, scaler, details = PictureScaler.entries.associateWith { stringResource(about(it)) }) { scaler = it; own.scaler = it }
    if (scaling) {
        QualityRow(host, panel, resolution ?: general?.resolution ?: SessionDisplay.MATCH_SCREEN, quality, general?.let { it.multiplier ?: GameSettings.AUTO }) {
            own.multiplier = it
            quality = own.multiplier
        }
        var sharpness by remember { mutableStateOf(own.sharpness ?: if (general == null) GameSettings.SHARPNESS_DEFAULT else null) }
        ChoiceRow(host, "picture-sharpness", stringResource(R.string.picture_sharpness), null,
            follow<Int>("${general?.sharpness ?: GameSettings.SHARPNESS_DEFAULT}%") + (SHARPNESSES + listOfNotNull(sharpness)).distinct().sorted().map { it to "$it%" }, sharpness) { sharpness = it; own.sharpness = it }
    }
    var frames by remember { mutableStateOf(own.frames ?: if (general == null) FrameEngine.OFF else null) }
    ChoiceRow(host, "generated-frames", stringResource(R.string.picture_frames), stringResource(R.string.picture_frames_hint),
        follow<FrameEngine>(general?.frames?.label ?: off) + FrameEngine.entries.map { it to (it.label ?: off) }, frames) { frames = it; own.frames = it }

    fun fps(value: Int) = if (value > 0) "$value FPS" else off
    var limit by remember { mutableStateOf(own.limit ?: if (general == null) 0 else null) }
    ChoiceRow(host, "fps-limit", stringResource(R.string.drawer_frame_limit), null,
        follow<Int>(fps(general?.limit ?: 0)) + (listOf(0) + (LIMITS + listOfNotNull(limit?.takeIf { it > 0 })).distinct().sorted()).map { it to fps(it) }, limit) { limit = it; own.limit = it }

    var even by remember { mutableStateOf(own.even) }
    if (general == null) ToggleRow(host, "even-frames", stringResource(R.string.black_even_frames), stringResource(R.string.black_even_frames_hint), even != false) { even = it; own.even = it }
    else ChoiceRow(host, "even-frames", stringResource(R.string.black_even_frames), stringResource(R.string.black_even_frames_hint),
        follow<Boolean>(if (general.even != false) on else off) + listOf(true to on, false to off), even) { even = it; own.even = it }

    var overlay by remember { mutableStateOf(own.overlay) }
    val names = overlayNames()
    ChoiceRow(host, "overlay", stringResource(R.string.overlay_title), if (general == null) stringResource(R.string.overlay_hint) else null,
        follow<String>(names.firstOrNull { it.first == general?.overlay }?.second ?: off) + names, overlay) { overlay = it; own.overlay = it }
}

/** Steam's levels with what each shows, then the shapes outside them. */
@Composable
internal fun overlayNames(): List<Pair<String, String>> = listOf(GameSettings.OVERLAY_OFF to stringResource(R.string.widgets_off)) + listOf(
    DroidDeckHudSize.STRIP to "1 · " + stringResource(R.string.hud_size_strip), DroidDeckHudSize.MINIMAL to "2 · " + stringResource(R.string.hud_size_minimal),
    DroidDeckHudSize.TILES to "3 · " + stringResource(R.string.hud_size_tiles), DroidDeckHudSize.FULL to "4 · " + stringResource(R.string.hud_size_full),
    DroidDeckHudSize.PILL to stringResource(R.string.hud_size_pill), DroidDeckHudSize.MEGA to stringResource(R.string.hud_size_mega), DroidDeckHudSize.SIDE_STRIP to stringResource(R.string.hud_size_side_strip),
).map { it.first.token to it.second }

@Composable
private fun ArgumentsRow(own: GameSettings) {
    var text by remember { mutableStateOf(own.arguments.orEmpty()) }
    var editing by remember { mutableStateOf(false) }
    ActionRow(stringResource(R.string.edit_launch_options), text.ifEmpty { stringResource(R.string.game_arguments_hint) }, stringResource(R.string.game_arguments_edit),
        onClick = { editing = true }, modifier = Modifier.testTag("setting-arguments"))
    if (editing) TextEntryDialog(stringResource(R.string.edit_launch_options), text, onDismiss = { editing = false }) { own.arguments = it; text = own.arguments.orEmpty() }
}

/** Which Black runs the game, with the build it stands for. */
@Composable
private fun BlackGameRow(host: MenuHost, appId: String) {
    val context = LocalContext.current.applicationContext
    val state = rememberBlackVersions(if (host.open == BLACK_VERSION) 1 else 0)
    var choice by remember { mutableStateOf(ExternalBlack.gameChoice(context, appId)) }
    val installed = choice?.let { name -> state?.labels?.keys?.firstOrNull { it.equals(name, ignoreCase = true) } }
    val byDefault = state?.labels?.get(state.default).orEmpty()
    val gone = choice?.takeIf { state != null && installed == null }
    val options = listOf(null to stringResource(R.string.game_setting_general, byDefault)) + state?.rows.orEmpty().map { it.id to it.name } +
        listOfNotNull(gone?.let { it to stringResource(R.string.black_version_removed, it) })
    ChoiceRow(host, BLACK_VERSION, stringResource(R.string.black_version), if (gone != null) stringResource(R.string.black_version_removed_hint) else null, options, if (gone != null) gone else installed) {
        ExternalBlack.setGameChoice(context, appId, it)
        choice = it
    }
}

private const val BLACK_VERSION = "black-version"
internal const val PATCHES_PAGE = "patches"
