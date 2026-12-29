package com.droiddeck.launcher.black

import android.content.Context
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.steam.SteamFiles
import com.droiddeck.launcher.steam.SteamLaunch
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.droiddeck.launcher.frontend.AddedGames

/** How Black is started for one game: its folders, its program and its switches. */
internal object BlackLaunch {
    /** One long session with diagnostics on writes gigabytes. */
    private const val KEEP_LOG_BYTES = 256L shl 20
    private const val REASON_BYTES = 64 * 1024
    private const val LINKER = "/system/bin/linker64"

    /**
     * What Steam passes that these games cannot use. Hades II: /steampowered makes it ask for Steam interfaces Black does
     * not have, such as SteamInput007. Ghost of Tsushima: its launcher is a Windows dialog Black does not draw, so the
     * game would wait there forever.
     */
    private val ARGS = mapOf("1145350" to "", "2215430" to "-nolauncher")

    /**
     * The game's own program where all Steam lists is the publisher's launcher. Cyberpunk 2077: REDprelauncher.exe installs
     * and opens REDlauncher, a program of windows and web pages that Black does not draw, and that one starts the game.
     */
    private val PROGRAMS = mapOf("1091500" to "bin/x64/Cyberpunk2077.exe")

    /** An installed game, by Steam's own record of it; one that is not Steam's names its program and arguments in [own]. */
    class Installed(val app: String, val name: String, val folder: File, val build: String, val own: Pair<String, String>? = null)

    /** A game the player added or got from another store, by its [folder]; [app] only names its saves and settings. */
    fun added(context: Context, app: String, folder: File): Installed? =
        AddedGames.single(context, folder.path)?.let { added(app, it.name, it.folder, it.exe, it.launchOptions) }

    internal fun added(app: String, name: String, folder: File, exe: File, args: String): Installed? {
        // The game may read files beside the folder its program is in, never above its own.
        val path = exe.absoluteFile.toRelativeString(folder.absoluteFile).takeUnless { it.startsWith("..") } ?: return null
        return Installed(app, name, folder, "", path to args).takeIf { exe.isFile }
    }

    /** Looks in the app's own library first and then in those the player added, such as a card. */
    fun installed(context: Context, app: String): Installed? =
        libraries(context).firstNotNullOfOrNull { installed(it, app) }

    /** True when [app] cannot be opened until its update ends. */
    fun halfUpdated(context: Context, app: String): Boolean = libraries(context).any { steamapps ->
        runCatching { SharedGames.halfUpdated(File(steamapps, "appmanifest_$app.acf").readText()) }.getOrDefault(false)
    }

    private fun libraries(context: Context): Sequence<File> =
        (sequenceOf(SteamFiles.root(context)) + sequence { yieldAll(Library.steamLibraries(context).map { it.first }) }).map { File(it, "steamapps") }

    internal fun installed(steamapps: File, app: String): Installed? {
        val text = runCatching { File(steamapps, "appmanifest_$app.acf").readText() }.getOrNull() ?: return null
        val manifest = SharedGames.parseManifest(app, text) ?: return null
        val folder = File(steamapps, "common/${manifest.folder}")
        return Installed(app, manifest.name, folder, SharedGames.buildId(text)).takeIf { folder.isDirectory }
    }

    /** [path] as it is written on disk: Windows does not tell cases apart and publishers count on it. */
    fun onDisk(folder: File, path: String): String? {
        var at = folder
        val out = ArrayList<String>()
        for (part in path.replace('\\', '/').split('/')) {
            if (part.isEmpty() || part == ".") continue
            if (part == "..") return null
            val names = at.list() ?: return null
            val name = names.firstOrNull { it == part } ?: names.firstOrNull { it.equals(part, ignoreCase = true) } ?: return null
            out += name
            at = File(at, name)
        }
        return out.joinToString("/").takeIf { at.isFile }
    }

    /** The program and arguments of a launch: Steam's usual choice among the ones that are really there. */
    @Throws(IOException::class)
    fun program(game: Installed, options: List<SteamLaunch.Option>): Pair<String, String> {
        // The arguments of Steam's entry are for the launcher.
        PROGRAMS[game.app]?.let { onDisk(game.folder, it) }?.let { return it to ARGS[game.app].orEmpty() }
        for (option in options) {
            val exe = onDisk(game.folder, option.exe) ?: continue
            return exe to (ARGS[game.app] ?: option.args)
        }
        throw IOException(options.joinToString(", ") { it.exe })
    }

    /** Black's own switches, which a patch or tools/black/play.sh may change. */
    private val DEFAULTS = mapOf(
        "BLACK_LOCAL_GPU" to "1", "BLACK_EXPERIMENTAL_AVX" to "1", "BLACK_EXPERIMENTAL_D3D12" to "1", "BLACK_STEAM_GAPS" to "1",
        "BLACK_SURVEY" to "1", "BLACK_MAX_BLOCKS" to ULong.MAX_VALUE.toString(),
    )

    fun environment(context: Context, game: Installed, exe: String, args: String, extra: Map<String, String>, steamPid: Int?, crt: File?): Map<String, String> =
        DEFAULTS + buildMap {
            put("BLACK_SHADER_CACHE", SteamFiles.shaders(context).path)
            put("BLACK_USER_FILES", SteamFiles.userFolder(context, game.app).path)
            put("BLACK_SAVE_DIR", SteamFiles.saves(context, game.app).path)
            crt?.let { put("BLACK_CRT_DIR", it.path) }
        } + extra + mapOf("BLACK_GAME_ROOT" to game.folder.path, "BLACK_GAME_EXE" to exe, "BLACK_GAME_ARGS" to args) +
            if (steamPid == null) emptyMap()
            else mapOf("BLACK_STEAM_ROOT" to SteamFiles.root(context).path, "BLACK_STEAM_PID" to steamPid.toString(), "SteamAppId" to game.app, "SteamGameId" to game.app)

    /** Black is not in the folder Android lets programs run from, so the system's linker loads it. */
    fun command(black: File, folder: File, exe: String): List<String> = listOf(LINKER, black.path, File(folder, exe).path)

    /** Black, about to start with [switches] and none of the app's own. */
    fun process(context: Context, black: File, folder: File, exe: String, switches: Map<String, String>, shared: SharedFilesServer?): ProcessBuilder =
        ProcessBuilder(command(black, folder, exe)).directory(folder).redirectErrorStream(true).apply {
            environment().apply {
                keys.removeAll { it.startsWith("BLACK_") || it.startsWith("LD_") }
                putAll(switches)
                put("HOME", context.filesDir.path)
                put("TMPDIR", context.cacheDir.path)
                shared?.let {
                    put("LD_PRELOAD", File(context.applicationInfo.nativeLibraryDir, "libsharedfiles.so").path)
                    put("STEAMROID_FILES_SOCKET", it.name)
                }
            }
        }

    /** A new log's file, after dropping the oldest ones. */
    fun newLog(folder: File, app: String, at: Date = Date()): File {
        folder.mkdirs()
        var kept = 0L
        folder.listFiles { file -> file.name.endsWith(".log") }.orEmpty().sortedByDescending { it.name }.forEachIndexed { i, old ->
            kept += old.length()
            if (i >= BlackLogs.KEEP - 1 || kept > KEEP_LOG_BYTES) old.delete()
        }
        return File(folder, "${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(at)}-$app.log")
    }

    private val REASONS = listOf("stopped:", "Error:", "panic", "thread '", "CANNOT LINK")

    /** The last thing Black said that explains why it ended. */
    fun reason(log: File): String {
        val lines = try {
            RandomAccessFile(log, "r").use { file ->
                val bytes = ByteArray(minOf(file.length(), REASON_BYTES.toLong()).toInt())
                file.seek(file.length() - bytes.size)
                file.readFully(bytes)
                String(bytes).lines()
            }
        } catch (e: IOException) {
            return ""
        }
        return lines.lastOrNull { line -> REASONS.any(line::startsWith) || ".exe: " in line }?.trim()?.take(300).orEmpty()
    }
}
