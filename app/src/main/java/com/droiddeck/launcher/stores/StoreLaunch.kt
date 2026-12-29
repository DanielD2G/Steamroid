package com.droiddeck.launcher.stores

import android.content.Context
import com.droiddeck.launcher.frontend.AddedGames
import com.droiddeck.launcher.frontend.Library

object StoreLaunch {
    fun installedGame(context: Context, store: Store, id: String): Library.SteamGame? {
        val folder = StoreInstallRoot.gameFolders(context).firstOrNull { folder ->
            StoreGameSidecar.read(folder)?.let { it.store == store && it.id == id && it.isInstalled } == true
        } ?: return null
        val game = AddedGames.single(context, folder.path) ?: return null
        return Library.addedGame(context, game)
    }
}
