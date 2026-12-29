package com.droiddeck.launcher.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.R

internal enum class SettingsSection(val key: String, @StringRes val title: Int) {
    OVERVIEW("overview", R.string.deck_settings_system),
    DISPLAY("display", R.string.drawer_page_display),
    CONTROLLER("controller", R.string.setup_tab_controller),
    STORAGE("storage", R.string.rail_storage),
    DOWNLOADS("downloads", R.string.setup_group_download),
    LAUNCHER("launcher", R.string.deck_settings_interface),
    DEVELOPER("developer", R.string.setup_tab_diagnostics);

    companion object {
        fun of(key: String?): SettingsSection? = entries.firstOrNull { it.key == key }
    }
}

internal object RailRequest {
    var key by androidx.compose.runtime.mutableStateOf<String?>(null)
}

internal class SettingsEntry(
    val section: SettingsSection,
    @StringRes val title: Int,
    val words: List<String> = emptyList(),
    val developer: Boolean = false,
) {
    fun shown(): Boolean = !developer || DeveloperTools.on

    fun path(context: Context): List<String> = listOf(R.string.settings_place_settings, section.title, title).map(context::getString)

    fun matches(context: Context, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return false
        val text = (path(context) + words).joinToString(" ").lowercase()
        return q.split(Regex("\\s+")).all { it in text }
    }
}

internal object SettingsIndex {
    private fun s(section: SettingsSection, @StringRes title: Int, vararg words: String) =
        SettingsEntry(section, title, words.toList())

    val entries: List<SettingsEntry> = listOf(
        s(SettingsSection.OVERVIEW, R.string.black_version, "windows", "default", "commit", "import"),
        s(SettingsSection.OVERVIEW, R.string.black_keep_game, "pause", "resume", "background", "suspend"),
        s(SettingsSection.OVERVIEW, R.string.setup_account, "steam", "login", "sign in"),

        s(SettingsSection.CONTROLLER, R.string.setup_tab_controller, "gamepad", "buttons", "mapping", "profile", "remap"),
        s(SettingsSection.CONTROLLER, R.string.setup_controller_haptics, "vibration", "rumble"),
        s(SettingsSection.STORAGE, R.string.rail_storage, "sd card", "space", "uninstall", "disk"),

        s(SettingsSection.DOWNLOADS, R.string.setup_stores_speed, "download", "speed", "bandwidth", "slow"),
        s(SettingsSection.DOWNLOADS, R.string.stores_parallel, "download", "parallel", "queue", "at once"),
        s(SettingsSection.DOWNLOADS, R.string.setup_download_source, "mirror", "china"),
        s(SettingsSection.DOWNLOADS, R.string.setup_download_proxy),

        s(SettingsSection.LAUNCHER, R.string.setup_app_scale, "size", "zoom"),
        s(SettingsSection.LAUNCHER, R.string.setup_launcher_icon),
        s(SettingsSection.LAUNCHER, R.string.setup_animations),
        s(SettingsSection.LAUNCHER, R.string.setup_language, "translate"),
        s(SettingsSection.LAUNCHER, R.string.setup_launcher_orientation, "rotate", "portrait"),
        s(SettingsSection.LAUNCHER, R.string.setup_launcher_fullscreen, "status bar", "navigation bar", "portrait"),
        s(SettingsSection.LAUNCHER, R.string.setup_ui_sounds, "audio", "clicks", "mute"),
        s(SettingsSection.LAUNCHER, R.string.mode_sgdb_key, "artwork", "steamgriddb"),

        s(SettingsSection.DEVELOPER, R.string.setup_latest_logs, "logs", "log", "bug", "report", "crash", "zip"),
        s(SettingsSection.DEVELOPER, R.string.setup_reset_settings, "default"),
        s(SettingsSection.DEVELOPER, R.string.dev_tools_show, "debugging"),
        SettingsEntry(SettingsSection.DEVELOPER, R.string.setup_agent_commands, listOf("debugging tools", "cli"), developer = true),

        s(SettingsSection.DISPLAY, R.string.quick_resolution, "resolution", "size", "scale"),
        s(SettingsSection.DISPLAY, R.string.picture_scaler, "fsr", "gsr", "sgsr", "upscale", "upscaling", "sharpness"),
        s(SettingsSection.DISPLAY, R.string.picture_frames, "frame generation", "framegen", "zerofg", "fps", "interpolation"),
        s(SettingsSection.DISPLAY, R.string.drawer_frame_limit, "fps", "cap", "limit"),
        s(SettingsSection.DISPLAY, R.string.black_even_frames, "fps", "pacing", "stutter"),
        s(SettingsSection.DISPLAY, R.string.overlay_title, "hud", "fps", "counter", "overlay", "performance"),
        s(SettingsSection.DISPLAY, R.string.hud_group_metrics, "overlay", "hud", "cpu", "gpu"),
        s(SettingsSection.DISPLAY, R.string.hud_scale, "overlay", "hud"),
        s(SettingsSection.DISPLAY, R.string.drawer_hud_opacity, "overlay", "hud"),
        s(SettingsSection.DISPLAY, R.string.drawer_hud_color, "overlay", "hud"),
        s(SettingsSection.DISPLAY, R.string.hud_outline, "overlay", "hud"),
        s(SettingsSection.DISPLAY, R.string.hud_metric_graph, "overlay", "hud", "fps"),
        s(SettingsSection.DISPLAY, R.string.hud_locked, "overlay", "hud"),
        s(SettingsSection.DISPLAY, R.string.hud_temp_bands, "overlay", "hud", "temperature"),
        s(SettingsSection.STORAGE, R.string.stores_tab_library, "second library", "sd card", "steam library"),
    )

    fun search(context: Context, query: String): List<SettingsEntry> =
        entries.filter { it.shown() && it.matches(context, query) }
}
