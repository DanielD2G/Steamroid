package com.droiddeck.launcher.ui

import com.droiddeck.launcher.R
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import com.droiddeck.launcher.frontend.Library
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

internal object GamesDialogState {
    var adding by androidx.compose.runtime.mutableStateOf(false)
    var summary by androidx.compose.runtime.mutableStateOf<Pair<List<com.droiddeck.launcher.frontend.AddedGames.Game>, Int>?>(null)
    var editing by androidx.compose.runtime.mutableStateOf<EditRequest?>(null)
    var checking by androidx.compose.runtime.mutableStateOf<String?>(null)
    var steamArt by androidx.compose.runtime.mutableStateOf<Library.SteamGame?>(null)
    var storeArt by androidx.compose.runtime.mutableStateOf<Library.SteamGame?>(null)
    var behindEditor: Pair<List<com.droiddeck.launcher.frontend.AddedGames.Game>, Int>? = null
}

@Composable
internal fun GamesDialogs(a: FrontEndActions, games: List<Library.SteamGame>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val st = GamesDialogState
    if (st.adding) ExePickerDialog(
        stringResource(R.string.games_add_title),
        onAddAll = { dir, showHidden ->
            st.summary = emptyList<com.droiddeck.launcher.frontend.AddedGames.Game>() to 0
            st.checking = dir.name
            scope.launch {
                val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.droiddeck.launcher.frontend.AddedGames.addFolder(
                        ctx.applicationContext, dir,
                        onGame = { g -> scope.launch { st.summary?.let { (list, n) -> st.summary = (list + g) to n } } },
                        onChecking = { name -> scope.launch { st.checking = name } },
                        showHidden = showHidden,
                    )
                }
                st.checking = null
                a.onAddedGamesChanged(result.added.map { it.folder.path })
                st.summary?.let { (list, _) -> st.summary = list to result.already }
            }
        },
        onPick = { a.onAddGameExe(it.path) },
        onDismiss = { st.adding = false },
    )
    st.summary?.let { (added, already) ->
        AddedGamesSummaryDialog(added, already, checking = st.checking, onOpen = { folder, uncertain, preview ->
            st.behindEditor = added to already
            st.editing = EditRequest(folder, openTarget = uncertain, fromSummary = true, preview = preview)
        }, onRemove = { folder, name ->
            st.summary = st.summary?.let { (list, n) -> list.filterNot { it.folder.path == folder } to n }
            a.onAddedGameRemoved(folder, name)
        }, onDismiss = { st.summary = null; st.checking = null })
    }
    st.steamArt?.let { game ->
        SteamGameArtEditor(games.firstOrNull { it.appId == game.appId && it.library != Library.ADDED } ?: game, onClose = { st.steamArt = null }, onChanged = { a.onSteamGameArtChanged(game.appId) })
    }
    st.storeArt?.let { game ->
        val folder = game.gameFiles?.path
        if (folder != null) StoreGameArtEditor(folder, game.name, onClose = { st.storeArt = null }, onChanged = { a.onAddedGamesChanged(listOf(folder)) })
    }
    st.editing?.let { request ->
        AddedGameEditor(
            request,
            onBack = { st.behindEditor?.let { st.summary = it }; st.behindEditor = null },
            onClose = { st.editing = null },
            onChanged = { a.onAddedGamesChanged(listOf(request.folder)) },
            onRemove = { folder, name -> a.onAddedGameRemoved(folder, name) },
        )
    }
}

internal fun playedSpan(lastPlayed: Long): String? {
    if (lastPlayed <= 0L) return null
    return android.text.format.DateUtils.getRelativeTimeSpanString(
        lastPlayed * 1000L, System.currentTimeMillis(), android.text.format.DateUtils.DAY_IN_MILLIS,
    ).toString()
}

@Composable
internal fun libraryLabel(g: Library.SteamGame): String = when {
    g.library != Library.ADDED -> if (g.library == "internal") stringResource(R.string.games_internal) else g.library
    g.source != Library.ADDED -> stringResource(R.string.games_store_storage)
    else -> ""
}
