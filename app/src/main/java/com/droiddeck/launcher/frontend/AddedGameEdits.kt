package com.droiddeck.launcher.frontend

import android.content.Context
import com.droiddeck.launcher.session.SessionPrefs
import java.io.File

object AddedGameEdits {
    fun game(context: Context, folder: String): AddedGames.Game? = AddedGames.single(context, folder)

    fun setName(context: Context, folder: String, name: String): AddedGames.Game? {
        SessionPrefs.setAddedGameName(context, folder, name)
        return game(context, folder)
    }

    fun setExe(context: Context, folder: String, exe: File): Boolean {
        if (!exe.isFile || !exe.canRead()) return false
        SessionPrefs.setAddedGameExe(context, folder, exe.path)
        return true
    }

    fun setLaunchOptions(context: Context, folder: String, options: String): AddedGames.Game? {
        SessionPrefs.setAddedGameLaunch(context, folder, options)
        return game(context, folder)
    }

    fun setArt(context: Context, folder: String, slot: AddedGameArt.Slot, option: AddedGameArt.Option): Boolean =
        game(context, folder)?.let { AddedGameArt.choose(context, it, slot, option) } ?: false

    fun resetArt(context: Context, folder: String, slot: AddedGameArt.Slot) {
        AddedGameArt.reset(context, game(context, folder) ?: return, slot)
    }
}
