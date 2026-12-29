package com.droiddeck.launcher.steam

import android.content.Context
import java.io.File

/** Where Steam's own files, the games and what Black writes for them live: plain folders of the app. */
object SteamFiles {
    /** Black takes its Steam from here, so the games' library and Valve's client are the ones inside. */
    fun root(context: Context) = File(context.filesDir, "steam")

    fun steamapps(context: Context) = File(root(context), "steamapps")

    fun manifest(context: Context, app: String) = File(steamapps(context), "appmanifest_$app.acf")

    /** What Valve's client keeps between launches, apart for each account. */
    fun home(context: Context, steamId: String) = File(context.filesDir, "steam-home/$steamId")

    /** The game's Windows user folder, where its saves are: the place the Linux client used, so they carry over. */
    fun userFolder(context: Context, app: String) = File(steamapps(context), "compatdata/$app/pfx/drive_c/users/steamuser")

    /** The folders Windows gives every user, spelled as Windows does. */
    internal val WINDOWS_FOLDERS = listOf("AppData/Local", "AppData/LocalLow", "AppData/Roaming", "Desktop", "Documents", "Downloads", "Saved Games")

    /** [path] below [folder] through whatever case its folders already have: a game may have made them first, in its own. */
    internal fun anyCase(folder: File, path: String): File = path.split('/').fold(folder) { at, name ->
        val exact = File(at, name)
        if (exact.exists()) exact else at.listFiles { file -> file.name.equals(name, ignoreCase = true) }?.firstOrNull() ?: exact
    }

    private fun games(context: Context) = File(context.filesDir, "games")

    fun saves(context: Context, app: String) = File(games(context), "saves/$app")

    fun shaders(context: Context) = File(games(context), "shaders")

    fun logs(context: Context) = File(games(context), "logs")

    /** What this device and the cloud last agreed on, and the saves that were replaced since. */
    fun cloud(context: Context, steamId: String) = File(games(context), "cloud/$steamId")

    /** The records of what each account's cloud last had of one game. */
    fun cloudRecords(context: Context, app: String): List<File> =
        File(games(context), "cloud").listFiles().orEmpty().map { File(it, "$app.json") }.filter { it.isFile }

    fun launches(context: Context) = File(games(context), "launches")
}
