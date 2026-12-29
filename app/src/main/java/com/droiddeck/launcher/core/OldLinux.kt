package com.droiddeck.launcher.core

import android.content.Context
import com.droiddeck.launcher.storage.SteamStorage
import java.io.File

/** The Linux system that earlier versions of the app ran Steam in. Nothing runs it now; what it held is moved out. */
object OldLinux {
    fun root(context: Context) = File(context.filesDir, "linuxfs")

    fun home(context: Context) = File(root(context), "root")

    /** The homes that hold a Steam: its own, and that of a second one for x86-64. */
    internal fun homes(home: File) = listOf(home, File(home, ".droiddeck-x64"))

    /** Where the games of other stores were. */
    internal fun stores(home: File) = File(home, "Games/Stores")

    /** True while games or saves are still inside, because the app has newer ones or could not move them. */
    fun holdsGames(context: Context): Boolean = holdsGames(home(context))

    internal fun holdsGames(home: File): Boolean = homes(home).any { own ->
        val apps = File(own, ".local/share/Steam/steamapps")
        SteamStorage.manifests(apps).any { !SteamStorage.isTool(it) } || File(apps, "compatdata").list().orEmpty().any { it != "0" }
    } || stores(home).listFiles().orEmpty().any { !it.list().isNullOrEmpty() }
}
