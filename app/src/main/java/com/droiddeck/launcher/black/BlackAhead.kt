package com.droiddeck.launcher.black

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.frontend.LibraryCache
import com.droiddeck.launcher.steam.SteamLaunch
import com.droiddeck.launcher.storage.GamePack
import java.util.concurrent.Executors

/**
 * A large game reads gigabytes as it starts, and the storage takes a second or more to give them. Black writes down what
 * each game read, so the next time it brings that to memory while the player still looks at the page of the game. Nothing
 * of the game runs, and the system takes the memory back when something else needs it.
 */
internal object BlackAhead {
    private const val TAG = "BlackAhead"
    /** Black reads the files and ends. One that does not know this switch would run the game. */
    private const val READ = "BLACK_START_READ"

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "black-ahead").apply { isDaemon = true } }
    private var wanted = ""
    private var reading: Process? = null

    /** The player looks at [app], and no longer at the one before. */
    @Synchronized fun read(context: Context, app: String) {
        val application = context.applicationContext
        if (app != wanted) reading?.destroyForcibly()
        wanted = app
        worker.execute { runCatching { bring(application, app) }.onFailure { Log.w(TAG, "app $app: ${it.message}") } }
    }

    @Synchronized private fun follow(app: String, process: Process?): Boolean {
        reading = process
        return app == wanted
    }

    private fun bring(context: Context, app: String) {
        if (!follow(app, null) || !Black.supported) return
        val game = installed(context, app)?.takeUnless { GamePack.packed(it.folder) } ?: return
        val exe = (game.own ?: BlackLaunch.program(game, SteamLaunch.kept(context, game.app).ifEmpty { return })).first
        val black = BlackHost.next(context, game.app) ?: return
        if (Patches.missing(black, setOf(READ)).isNotEmpty()) return
        val began = System.nanoTime()
        val shared = if (SharedGames.holds(context, game.folder.name)) SharedFilesServer(context, "ahead") else null
        shared.use {
            val switches = mapOf("BLACK_GAME_ROOT" to game.folder.path, "BLACK_GAME_EXE" to exe, READ to "1")
            val process = BlackLaunch.process(context, black, game.folder, exe, switches, shared).start()
            if (!follow(app, process)) process.destroyForcibly()
            val said = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val code = process.waitFor()
            follow(app, null)
            Log.i(TAG, "app $app: exit $code after ${(System.nanoTime() - began) / 1_000_000} ms $said")
        }
    }

    private fun installed(context: Context, app: String): BlackLaunch.Installed? = BlackLaunch.installed(context, app)
        ?: LibraryCache.load(context).firstOrNull { it.library == Library.ADDED && (it.appId.toString() == app || it.launchKey == app) }
            ?.let { game -> game.gameFiles?.let { BlackLaunch.added(context, game.profileKey, it) } }
}
