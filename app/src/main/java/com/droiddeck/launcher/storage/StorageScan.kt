package com.droiddeck.launcher.storage

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.droiddeck.launcher.black.BlackLogs
import com.droiddeck.launcher.black.SharedGames
import com.droiddeck.launcher.core.OldLinux
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.frontend.SteamAppInfo
import com.droiddeck.launcher.session.GameStorage
import com.droiddeck.launcher.session.SecondaryLibrary
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.steam.SteamFiles
import com.droiddeck.launcher.stores.InstalledStoreGame
import com.droiddeck.launcher.stores.StoreGameSidecar
import com.droiddeck.launcher.stores.StoreInstallRoot
import java.io.File

enum class Bucket { GAMES, GAME_DATA, STORES, LINUX, STEAMROID }

/** One Steam game: its files, what players added from its workshop and what it saved. */
class GameUsage(
    val appId: Int, val name: String, val art: File?, val library: String, val internal: Boolean, val lastPlayed: Long,
    val game: Long, val workshop: Long, val saves: Long,
    val gameDir: File? = null, val workshopDir: File? = null, val sizeKey: String? = null, val shared: Boolean = false,
) {
    /** False while the install folder on removable storage is still being measured: [game] and [workshop] are then -1. */
    val sized: Boolean get() = game >= 0
    val data: Long get() = saves + workshop.coerceAtLeast(0)
    val total: Long get() = game.coerceAtLeast(0) + data
    val packed: Boolean = gameDir != null && GamePack.packed(gameDir)

    fun withSizes(game: Long, workshop: Long) =
        GameUsage(appId, name, art, library, internal, lastPlayed, game, workshop, saves, gameDir, workshopDir, sizeKey, shared)
}

/** What a game that is not installed any more left: its saves and Windows folders. */
class Leftover(val app: String, val name: String?, val folders: List<File>, val bytes: Long)

class StoreGameUsage(val game: InstalledStoreGame, val bytes: Long, val internal: Boolean)

class StorageReport(
    val at: Long,
    val total: Long,
    val free: Long,
    val buckets: Map<Bucket, Long>,
    val saves: Long,
    val shaders: Long,
    val workshop: Long,
    val games: List<GameUsage>,
    /** Null when a library could not be read, so its games cannot be told from uninstalled ones. */
    val leftovers: List<Leftover>?,
    val logs: List<File>,
    val logBytes: Long,
    val storeGames: List<StoreGameUsage>,
    /** Whether [OldLinux] still holds games or saves. */
    val linuxHoldsGames: Boolean,
) {
    fun withGames(games: List<GameUsage>) =
        StorageReport(at, total, free, buckets, saves, shaders, workshop, games, leftovers, logs, logBytes, storeGames, linuxHoldsGames)

    val linux: Long get() = buckets.getValue(Bucket.LINUX)
    val used: Long get() = buckets.values.sum()
    val gamesOnSd: Int get() = games.count { !it.internal }
}

object StorageScan {
    private const val TAG = "StorageScan"

    /** Bytes a file takes on disk. Tests swap it: Robolectric reports no blocks. */
    @VisibleForTesting
    internal var diskBytes: (StructStat) -> Long = { it.st_blocks * 512 }

    private class Walker(
        private val list: (File) -> Array<String>? = { it.list() },
        private val vanished: (File) -> Boolean = ::vanished,
    ) {
        private val seen = HashSet<Long>()
        private val known = HashMap<String, Long>()
        /** Something other than an entry vanishing mid-walk could not be read, so the total is short. */
        var failed = false
            private set

        private fun size(file: File): Long {
            known[file.path]?.let { return it }
            val st = try {
                Os.lstat(file.path)
            } catch (e: Exception) {
                if ((e as? ErrnoException)?.errno != OsConstants.ENOENT) failed = true
                return 0
            }
            if (st.st_nlink > 1 && !OsConstants.S_ISDIR(st.st_mode)) {
                if (!seen.add(st.st_ino xor (st.st_dev shl 40))) return 0
            }
            var total = diskBytes(st)
            if (OsConstants.S_ISDIR(st.st_mode)) {
                val names = list(file)
                if (names == null && !vanished(file)) failed = true
                names?.forEach { total += size(File(file, it)) }
            }
            return total
        }

        fun measure(file: File): Long = size(file).also { known[file.path] = it }
    }

    fun measure(file: File): Long = Walker().measure(file)

    // File.exists() is also false when the check itself fails, so only ENOENT counts as gone.
    internal fun vanished(file: File, lstat: (String) -> Unit = { Os.lstat(it) }): Boolean = try {
        lstat(file.path)
        false
    } catch (e: ErrnoException) {
        e.errno == OsConstants.ENOENT
    }

    /** Null when [dir] or anything in it could not be read, so an unreadable or ejected card is not taken for a smaller folder. */
    fun measureFolder(
        dir: File, list: (File) -> Array<String>? = { it.list() }, vanished: (File) -> Boolean = ::vanished,
    ): Long? {
        if (list(dir) == null) return null
        val walker = Walker(list, vanished)
        val total = walker.measure(dir)
        return if (walker.failed || list(dir) == null) null else total
    }

    private fun sizeKey(manifest: SteamStorage.Manifest) = "${manifest.file.path}|${manifest.file.lastModified()}"

    /** Everything kept for the games by their id: their saves, and the Windows folders of the player in them. */
    internal fun dataFolders(context: Context, libraries: List<File>): Map<String, List<File>> {
        val prefixes = (libraries + libraries.map { SecondaryLibrary.privateRoot(context.filesDir, it) }).map { File(it, "steamapps/compatdata") }
        return (listOf(SteamFiles.saves(context, "x").parentFile!!) + prefixes).distinctBy { it.path }
            .flatMap { it.listFiles { f -> f.isDirectory && f.name.toLongOrNull() != null }.orEmpty().toList() }
            .groupBy { java.lang.Long.toString(it.name.toLong() and 0xFFFFFFFFL) }
    }

    /** [known] holds the game and workshop bytes of removable-storage games already measured, by their size key. */
    fun scan(context: Context, known: Map<String, LongArray> = emptyMap()): StorageReport {
        val began = SystemClock.elapsedRealtime()
        val walker = Walker()
        fun m(file: File): Long = if (file.exists()) walker.measure(file) else 0
        fun canonical(f: File) = runCatching { f.canonicalPath }.getOrDefault(f.path)
        val files = context.filesDir
        val appData = canonical(files.parentFile ?: files) + File.separator
        val steam = SessionPrefs.steamRoot(context)
        val listing = runCatching { Library.steamGames(context) }.getOrDefault(emptyList()).associateBy { it.appId }
        val libraries = Library.steamLibraries(context)
        val data = dataFolders(context, libraries.map { it.first })

        val games = ArrayList<GameUsage>()
        var installed: Set<Int>? = if (GameStorage.disconnected(context)) null else emptySet()
        for ((root, label) in libraries) {
            val apps = File(root, "steamapps")
            // A library that never got a game has no steamapps folder.
            val ids = SteamStorage.listed(apps) ?: if (apps.exists() || !root.isDirectory) null else emptySet()
            installed = if (ids == null) null else installed?.plus(ids)
            // Shared and removable storage go through FUSE, where walking a game's folder takes tens of seconds.
            val slow = !canonical(root).startsWith(appData)
            for (manifest in SteamStorage.manifests(apps)) {
                if (SteamStorage.isTool(manifest) || !manifest.installed || games.any { it.appId == manifest.appId }) continue
                val gameDir = manifest.installDir?.let { File(apps, "common/$it") }?.takeIf { it.isDirectory }
                val workshopDir = File(apps, "workshop/content/${manifest.appId}").takeIf { it.isDirectory }
                // Compressing changes the folder but not the manifest.
                val sizeKey = if (slow) sizeKey(manifest) + (if (gameDir != null && GamePack.packed(gameDir)) "|packed" else "") else null
                val measured = sizeKey?.let { known[it] }
                val listed = listing[manifest.appId]
                games += GameUsage(
                    manifest.appId, listed?.name ?: manifest.name, listed?.art, label, canonical(root) == canonical(steam),
                    maxOf(manifest.lastPlayed, listed?.lastPlayed ?: 0L),
                    if (sizeKey == null) gameDir?.let(walker::measure) ?: 0 else measured?.get(0) ?: -1,
                    if (sizeKey == null) workshopDir?.let(walker::measure) ?: 0 else measured?.get(1) ?: -1,
                    data[manifest.appId.toString()].orEmpty().sumOf(walker::measure),
                    gameDir, workshopDir, sizeKey, manifest.installDir?.let { SharedGames.holds(context, it) } == true,
                )
            }
        }

        val added = SessionPrefs.addedGameFolders(context).filterValues { File(it).exists() }.keys.map { it.toString() }.toSet()
        val leftovers = installed?.let { ids ->
            val gone = data.filterKeys { app -> app != "0" && app.toIntOrNull() !in ids && app !in added }
            val names = runCatching { SteamAppInfo.infos(context, gone.keys.mapNotNull { it.toIntOrNull() }) }.getOrDefault(emptyMap())
            gone.map { (app, folders) -> Leftover(app, names[app.toIntOrNull()]?.name?.ifEmpty { null }, folders, folders.sumOf(walker::measure)) }
                .sortedByDescending { it.bytes }
        }

        val storeGames = StoreInstallRoot.gameFolders(context).mapNotNull { folder ->
            StoreGameSidecar.read(folder)?.takeIf { it.isInstalled || it.state == StoreGameSidecar.STATE_UPDATING }?.let { InstalledStoreGame(it, folder) }
        }.map { game ->
            val internal = game.folder.path.startsWith(files.path + "/")
            StoreGameUsage(game, if (internal) walker.measure(game.folder) else -1L, internal)
        }.sortedByDescending { it.bytes }

        val logs = BlackLogs.list(context).filterNot(BlackLogs::inUse)
        val logBytes = logs.sumOf(walker::measure)
        val apps = File(steam, "steamapps")
        val installs = listOf("common", "downloading", "temp").sumOf { m(File(apps, it)) }
        val workshop = m(File(apps, "workshop"))
        val shaders = m(SteamFiles.shaders(context))
        val saves = data.values.flatten().sumOf(walker::measure)
        val stores = m(StoreInstallRoot.installRoot(context))
        val linux = m(OldLinux.root(context))
        val rest = m(files) + m(context.cacheDir) - installs - workshop - shaders - saves - stores - linux
        Log.i(TAG, "measured in ${SystemClock.elapsedRealtime() - began} ms")
        val stat = StatFs(files.path)
        return StorageReport(
            System.currentTimeMillis(), stat.totalBytes, stat.availableBytes,
            mapOf(
                Bucket.GAMES to installs, Bucket.GAME_DATA to saves + workshop + shaders, Bucket.STORES to stores,
                Bucket.LINUX to linux, Bucket.STEAMROID to rest.coerceAtLeast(0),
            ),
            saves, shaders, workshop, games.sortedByDescending { it.total }, leftovers, logs, logBytes, storeGames,
            linux > 0 && OldLinux.holdsGames(context),
        )
    }
}
