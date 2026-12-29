package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.BuildInfo
import com.droiddeck.launcher.R
import com.droiddeck.launcher.lab.LabOverlay
import com.droiddeck.launcher.session.GameStorage
import com.droiddeck.launcher.session.GameSettings
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SteamLibraries

/** Where games may live, as the library settings show it. */
class LibraryPlaces(
    val storage: String = "",
    val options: List<GameStorage.Option> = emptyList(),
    val fat32: Boolean = false,
    val added: List<SteamLibraries.Entry> = emptyList(),
    val found: List<SteamLibraries.Found> = emptyList(),
    /** Whether DroidDeck's games are linked; null when it is not installed. */
    val shared: Boolean? = null,
    val allFilesMissing: Boolean = false,
)

class LibraryActions(
    val onGameStorage: (path: String, label: String) -> Unit = { _, _ -> },
    val onPickGameStorage: () -> Unit = {},
    val onAddLibrary: () -> Unit = {},
    val onAddFound: (path: String) -> Unit = {},
    val onShared: () -> Unit = {},
    val onAllowAllFiles: () -> Unit = {},
    val onRename: (id: String, label: String) -> Unit = { _, _ -> },
    val onRemove: (id: String) -> Unit = {},
)

/** Where the app comes from. FusionHUD's licence asks for its author and link on a screen of the app. */
@Composable
internal fun AboutGroup() {
    val context = LocalContext.current
    SettingsGroup(stringResource(R.string.about_title), detail = LabOverlay.active?.label ?: BuildInfo.LABEL) {
        for ((name, by, url) in listOf(
            Triple("DroidDeck", R.string.about_droiddeck, "https://github.com/Droid-Deck/DroidDeck"),
            Triple("FusionHUD", R.string.about_fusionhud, "https://github.com/The412Banner/FusionHUD"),
            Triple("WinNative, Bannerlator", R.string.about_steam, "https://github.com/WinNative-Emu/WinNative"),
        )) ActionRow(name, stringResource(by) + "\n" + url.removePrefix("https://"), stringResource(R.string.store_open), { openUrl(context, url) })
    }
}

@Composable
internal fun DisplaySettings(host: MenuHost) {
    val context = LocalContext.current
    SettingsGroup(stringResource(R.string.play_settings)) {
        PlayRows(host, remember { GameSettings(context, null) })
    }
    OverlaySettings(host)
}

@Composable
internal fun ControllerSettings(host: MenuHost, haptics: Boolean, onHaptics: (Boolean) -> Unit) {
    SettingsGroup(stringResource(R.string.setup_tab_controller)) {
        MenuButtonRow()
        ToggleRow(host, "controller-haptics", stringResource(R.string.setup_controller_haptics),
            stringResource(R.string.setup_controller_haptics_hint), haptics, onChange = onHaptics)
    }
}

@Composable
internal fun LibrarySettings(host: MenuHost, s: LibraryPlaces, a: LibraryActions) {
    SettingsGroup(stringResource(R.string.mode_storage)) { StorageRow(host, s, a) }
    SettingsGroup(stringResource(R.string.libraries_title)) {
        val room = s.added.size < SteamLibraries.MAX
        var renaming by remember { mutableStateOf<SteamLibraries.Entry?>(null) }
        for (library in s.added) {
            SettingsRow(library.label, if (library.host.isDirectory) library.path else stringResource(R.string.libraries_missing, library.path)) {
                Row(Modifier.width(ControlWidth), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SecondaryButton(stringResource(R.string.libraries_rename), compact = true, modifier = Modifier.weight(1f)) { renaming = library }
                    SecondaryButton(stringResource(R.string.edit_remove), compact = true, modifier = Modifier.weight(1f)) { a.onRemove(library.id) }
                }
            }
        }
        if (room) for (found in s.found) {
            ActionRow(found.label, stringResource(R.string.libraries_found_hint, pluralStringResource(R.plurals.mode_added_count, found.games, found.games), found.shown), stringResource(R.string.libraries_add_found), { a.onAddFound(found.path) })
        }
        if (room && s.allFilesMissing) ActionRow(stringResource(R.string.libraries_access_title), stringResource(R.string.libraries_access_hint), stringResource(R.string.libraries_access_allow), a.onAllowAllFiles)
        s.shared?.let { linked ->
            ActionRow(stringResource(R.string.shared_games_title), stringResource(R.string.shared_games_hint), stringResource(if (linked) R.string.shared_games_sync else R.string.shared_games_link), a.onShared)
        }
        ActionRow(stringResource(R.string.libraries_add), if (room) stringResource(R.string.libraries_hint) else stringResource(R.string.libraries_full, SteamLibraries.MAX), stringResource(R.string.mode_choose_folder), a.onAddLibrary, enabled = room)
        renaming?.let { library ->
            TextEntryDialog(stringResource(R.string.libraries_rename_title), library.label, onDismiss = { renaming = null }) { a.onRename(library.id, it) }
        }
    }
}

private class StorageChoice(val path: String, val label: String, val chip: String, val saved: String)

@Composable
private fun StorageRow(host: MenuHost, s: LibraryPlaces, a: LibraryActions) {
    val internal = stringResource(R.string.mode_storage_internal)
    val options = buildList {
        add(StorageChoice("", stringResource(if (s.options.isEmpty()) R.string.mode_storage_auto_none else R.string.mode_storage_auto), stringResource(R.string.mode_storage_auto_short), ""))
        add(StorageChoice(SessionPrefs.GAME_STORAGE_OFF, internal, internal, ""))
        for (o in s.options) add(StorageChoice(o.path, o.label, o.label, o.name))
        if (none { it.path == s.storage }) stringResource(R.string.mode_storage_folder, s.storage).let { add(StorageChoice(s.storage, it, it, it)) }
    }
    val open = host.open == "storage"
    SettingsRow(stringResource(R.string.mode_second_library), stringResource(R.string.second_library_import_hint), highlighted = open) {
        Box {
            ValueChip(options.first { it.path == s.storage }.chip, open) { host.open = if (open) null else "storage" }
            AnchoredMenu(
                open, onDismiss = { if (host.open == "storage") host.open = null }, title = stringResource(R.string.mode_second_library),
                note = stringResource(R.string.mode_storage_note).let { if (s.fat32) stringResource(R.string.main_storage_fat32) + "\n" + it else it },
            ) { first ->
                val start = options.indexOfFirst { it.path == s.storage }.coerceAtLeast(0)
                options.forEachIndexed { i, choice ->
                    MenuItem(choice.label, checked = choice.path == s.storage, focusRequester = first.takeIf { i == start }) {
                        host.open = null
                        a.onGameStorage(choice.path, choice.saved)
                    }
                }
                MenuItem(stringResource(R.string.mode_choose_folder), checked = false) { host.open = null; a.onPickGameStorage() }
            }
        }
    }
}
