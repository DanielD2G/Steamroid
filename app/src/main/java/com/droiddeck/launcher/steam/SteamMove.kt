package com.droiddeck.launcher.steam

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.stores.StoresNative
import java.io.File
import java.nio.file.Files
import com.droiddeck.launcher.core.OldLinux
import com.droiddeck.launcher.stores.StoreInstallRoot

/**
 * Earlier versions kept games, saves and shaders inside the Linux system they ran Steam in. This takes them out, by
 * renaming, so no byte is copied and what could not be moved stays where it was for the next time.
 */
object SteamMove {
    private const val TAG = "SteamMove"
    private const val STEAM_ID_BASE = 76561197960265728L
    /** Valve's tools for Linux: nothing here runs them. */
    private val TOOLS = Regex("(Proton|Steam Linux Runtime)\\b.*")
    private val INSTALL_DIR = Regex("\"installdir\"\\s+\"([^\"/\\\\]+)\"")

    /** True when nothing is left to move. */
    fun run(context: Context): Boolean {
        val home = OldLinux.home(context)
        if (!home.isDirectory) return true
        val steam = SteamFiles.root(context)
        val games = File(context.filesDir, "games")
        val done = OldLinux.homes(home).map { move(it, steam, games) { id -> SteamFiles.home(context, id) } } +
            moveStores(OldLinux.stores(home), StoreInstallRoot.installRoot(context))
        if (SteamLogin.account(context) == null && StoresNative.ensureLoaded()) SteamLogin.adopt(context)
        return done.all { it }
    }

    /** The games of the other stores, each in the folder of its store. */
    internal fun moveStores(from: File, to: File): Boolean {
        var left = 0
        for (store in from.listFiles { f -> f.isDirectory }.orEmpty()) for (game in store.listFiles().orEmpty()) {
            val target = File(to, "${store.name}/${game.name}")
            target.parentFile!!.mkdirs()
            if (!target.exists() && !game.renameTo(target)) {
                left++
                Log.w(TAG, "could not move $game")
            }
        }
        return left == 0
    }

    /** [homeOf] is where Valve's client keeps the files of a SteamID64. */
    internal fun move(linuxHome: File, steam: File, games: File, homeOf: (String) -> File): Boolean {
        val old = File(linuxHome, ".local/share/Steam")
        val apps = File(old, "steamapps")
        val to = File(steam, "steamapps")
        var left = 0
        var moved = 0
        fun take(from: File, target: File) {
            if (!from.exists() || Files.isSymbolicLink(from.toPath())) return
            target.parentFile!!.mkdirs()
            // Something is there already: the newer one wins and the old one is not lost.
            if (target.exists() && !(target.isDirectory && target.list()?.isEmpty() == true && target.delete())) return
            if (from.renameTo(target)) moved++ else {
                left++
                Log.w(TAG, "could not move $from")
            }
        }
        fun takeAll(from: File, target: File) = from.listFiles().orEmpty().sortedBy { it.name }.forEach { take(it, File(target, it.name)) }

        // A game's own record goes last: until then the next start finds it and goes on.
        val records = apps.listFiles { f -> f.name.startsWith("appmanifest_") && f.name.endsWith(".acf") }.orEmpty().sortedBy { it.name }
        takeAll(File(apps, "compatdata"), File(to, "compatdata"))
        takeAll(File(apps, "workshop/content"), File(to, "workshop/content"))
        for (record in records) {
            val folder = runCatching { INSTALL_DIR.find(record.readText())?.groupValues?.get(1) }.getOrNull()
            if (folder == null || TOOLS.matches(folder)) continue
            take(File(apps, "common/$folder"), File(to, "common/$folder"))
            if (!File(apps, "common/$folder").exists()) take(record, File(to, record.name))
        }
        val own = File(linuxHome, ".local/share/steamroid")
        takeAll(File(own, "saves"), File(games, "saves"))
        take(File(own, "shaders"), File(games, "shaders"))
        takeAll(File(own, "logs"), File(games, "logs"))
        // What games keep through Steam's own calls, by account and game.
        for (account in File(old, "userdata").listFiles().orEmpty()) {
            val id = account.name.toLongOrNull()?.takeIf { it in 1..0xFFFFFFFFL } ?: continue
            for (game in account.listFiles().orEmpty())
                take(File(game, "remote"), File(homeOf((STEAM_ID_BASE + id).toString()), "Steam/userdata/$id/${game.name}/remote"))
        }
        if (moved > 0 || left > 0) Log.i(TAG, "$moved moved out of the Linux system, $left left")
        return left == 0
    }
}
