package com.droiddeck.launcher.frontend

import android.content.Context
import com.droiddeck.launcher.R
import com.droiddeck.launcher.session.GameStorage
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SteamLibraries
import com.droiddeck.launcher.stores.steam.SteamClient
import com.droiddeck.launcher.session.SecondaryLibrary
import java.io.File

object Library {
    class SteamGame(
        val appId: Int, val name: String, val art: File?, val library: String, val gameId: Long = appId.toLong(),
        val hero: File? = null, val lastPlayed: Long = 0L,
        val gameFiles: File? = null, val windowsPrefix: File? = null,
        val icon: File? = null,
        val source: String = SOURCE_STEAM,
        val storeId: String? = null,
        val logo: File? = null,
        val installedAt: Long = 0L,
    ) {
        fun withArt(art: File?, hero: File?, icon: File?, logo: File? = this.logo) =
            SteamGame(appId, name, art, library, gameId, hero, lastPlayed, gameFiles, windowsPrefix, icon, source, storeId, logo, installedAt)

        val gameIdString: String get() = java.lang.Long.toUnsignedString(gameId)
        val launchKey: String get() = if (storeId != null) "$source:$storeId" else gameIdString
        val profileKey: String get() = when {
            library == ADDED -> java.lang.Integer.toUnsignedString(appId)
            else -> appId.toString()
        }
    }
    const val ADDED = "added"
    private const val PLAYED = "added_games_played"
    const val SOURCE_STEAM = "steam"

    private val NOT_GAMES = setOf(
        858280,
        961940,
        993090,
        1054830,
        1070560,
        1113280,
        1161040,
        1245040,
        1391110,
        1420170,
        1493710,
        1580130,
        1628350,
        1826330,
        1887720,
        2180100,
        228980,
        2348590,
        2805730,
        3029110,
        3127680,
        3658110,
        4183110,
        4185400,
        4427310,
        4628710,
        4628740,
        4690330,
    )
    private val STEAM_CAPSULES = listOf("library_capsule.jpg", "library_600x900.jpg")
    private val STEAM_HEROES = listOf("library_hero.jpg")
    internal val STEAM_LOGOS = listOf("logo.png")
    private val STEAM_ICON = Regex("[a-fA-F0-9]{40}\\.(jpg|png)")
    private val NAME = Regex("^\\s*\"name\"\\s*\"([^\"]*)\"", RegexOption.MULTILINE)
    private val STATE = Regex("^\\s*\"StateFlags\"\\s*\"(\\d+)\"", RegexOption.MULTILINE)
    private val LAST_PLAYED = Regex("^\\s*\"LastPlayed\"\\s*\"(\\d+)\"", RegexOption.MULTILINE)
    private val INSTALL_DIR = Regex("^\\s*\"installdir\"\\s*\"([^\"]*)\"", RegexOption.MULTILINE)

    internal fun steamLibraries(context: Context): List<Pair<File, String>> {
        val card = GameStorage.effective(context)
        val added = SteamLibraries.list(context).filter { it.host.isDirectory }
        val configured = listOfNotNull(SessionPrefs.steamRoot(context) to "internal", card?.let { File(it.path) to it.label }) +
            added.map { it.host to it.label } + GameStorage.gamesFolderLibraries(context).map { it.host to it.label }
        val registered = SteamClient.libraries(context).filter { it.host.isDirectory }
            .map { it.host to it.label.ifBlank { File(it.guest).name } }
        return (configured + registered).distinctBy { SteamLibraries.canonical(it.first) }
    }

    fun windowsPrefix(
        context: Context, appId: Long, preferredLibrary: File? = null,
        libraries: List<File> = steamLibraries(context).map { it.first },
    ): File? {
        val ids = listOf(appId.toString(), java.lang.Integer.toString(appId.toInt())).distinct()
        return prefixRoots(context, libraries, preferredLibrary).asSequence()
            .flatMap { root -> ids.asSequence().map { id -> File(root, "steamapps/compatdata/$id/pfx") } }
            .firstOrNull { it.isDirectory }
    }

    private fun prefixRoots(context: Context, libraries: List<File>, preferredLibrary: File? = null): List<File> {
        val secondary = libraries.drop(1).mapNotNull { runCatching { it.canonicalPath }.getOrNull() }.toSet()
        fun prefixRoot(root: File): File = if (runCatching { root.canonicalPath }.getOrNull() in secondary)
            SecondaryLibrary.privateRoot(context.filesDir, root).takeIf { File(it, "steamapps/compatdata").isDirectory } ?: root
            else root
        return (listOfNotNull(preferredLibrary) + libraries).map(::prefixRoot)
            .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
    }

    fun steamGames(context: Context): List<SteamGame> {
        val cache = File(SessionPrefs.steamRoot(context), "appcache/librarycache")
        val libraries = steamLibraries(context)
        val roots = libraries.map { it.first }
        val out = LinkedHashMap<Int, SteamGame>()
        for ((library, label) in libraries) {
            val steamapps = File(library, "steamapps")
            val manifests = steamapps.listFiles { f -> f.isFile && f.name.startsWith("appmanifest_") && f.name.endsWith(".acf") }
            manifests?.sortedBy { it.name }?.forEach { manifest ->
                    val appId = manifest.name.removePrefix("appmanifest_").removeSuffix(".acf").toIntOrNull() ?: return@forEach
                    if (appId in NOT_GAMES || out.containsKey(appId)) return@forEach
                    val text = try { manifest.readText() } catch (e: Exception) { return@forEach }
                    val name = NAME.find(text)?.groupValues?.get(1)?.trim().orEmpty()
                    val flags = STATE.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    if (name.isEmpty() || flags and 4 == 0) return@forEach
                    val installDir = INSTALL_DIR.find(text)?.groupValues?.get(1)?.trim()
                        ?.takeIf { it.isNotEmpty() && it != "." && it != ".." && '/' !in it && '\\' !in it }
                    val gameFiles = installDir?.let { File(steamapps, "common/$it").takeIf(File::isDirectory) }
                    if (gameFiles == null && installDir != null && File(steamapps, "music/$installDir").isDirectory) return@forEach
                    val images = SteamCacheImages(File(cache, appId.toString()))
                    val art = images.find(STEAM_CAPSULES)
                    val hero = images.find(STEAM_HEROES)
                    val lastPlayed = maxOf(LAST_PLAYED.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L, recordedPlay(context, appId.toLong()))
                    out[appId] = SteamGameArt.withOverrides(context, SteamGame(
                        appId, name, art, label, hero = hero, lastPlayed = lastPlayed,
                        gameFiles = gameFiles,
                        windowsPrefix = windowsPrefix(context, appId.toLong(), library, roots),
                        icon = images.icon(),
                        logo = images.find(STEAM_LOGOS),
                    ))
                }
        }
        return out.values.toList()
    }

    fun steamLibraryArt(context: Context): List<Pair<Int, File>> {
        val cache = File(SessionPrefs.steamRoot(context), "appcache/librarycache")
        return cache.listFiles().orEmpty().mapNotNull { dir ->
            val appId = dir.name.toIntOrNull()?.takeIf { it !in NOT_GAMES } ?: return@mapNotNull null
            steamCacheImage(cache, appId, STEAM_CAPSULES)?.let { appId to it }
        }
    }

    fun fromSteamClient(g: SteamGame): Boolean = g.library != ADDED && g.source == SOURCE_STEAM

    fun launchableGames(context: Context, added: List<AddedGames.Game>? = null): List<SteamGame> {
        val roots = steamLibraries(context).map { it.first }
        val list = added ?: AddedGames.scan(context)
        val steam = steamGames(context)
        val claimed = claimedFolders(steam)
        val own = list.filter { g -> runCatching { g.folder.canonicalPath }.getOrDefault(g.folder.absolutePath) !in claimed }
        return (steam + own.map { g -> addedGame(context, g, roots) }).distinctBy { it.gameId }
    }

    fun recordPlayed(context: Context, game: SteamGame) {
        if (game.library == ADDED) recordPlayed(context, game.gameIdString)
    }

    fun recordPlayed(context: Context, gameId: String) {
        context.getSharedPreferences(PLAYED, Context.MODE_PRIVATE).edit()
            .putLong(gameId, System.currentTimeMillis() / 1000).apply()
    }

    internal fun recordedPlay(context: Context, gameId: Long): Long =
        context.getSharedPreferences(PLAYED, Context.MODE_PRIVATE).getLong(java.lang.Long.toUnsignedString(gameId), 0L)

    fun claimedFolders(steam: List<SteamGame>): Set<String> = steam.filter(::fromSteamClient).flatMap { g ->
        listOfNotNull(g.gameFiles?.let { runCatching { it.canonicalPath }.getOrNull() })
    }.toSet()

    fun addedGame(context: Context, g: AddedGames.Game, roots: List<File> = steamLibraries(context).map { it.first }): SteamGame =
        AddedGameArt.resolve(context, g).let { art ->
            SteamGame(
                g.appId.toInt(), g.name, art.portrait ?: art.header, ADDED, g.gameId,
                hero = art.hero ?: art.header, lastPlayed = recordedPlay(context, g.gameId), gameFiles = g.folder,
                windowsPrefix = windowsPrefix(context, g.appId, libraries = roots),
                icon = art.icon?.takeIf { it.extension.lowercase() != "ico" },
                source = g.source, storeId = g.storeId,
                logo = art.logo,
                installedAt = g.folder.lastModified(),
            )
        }

    internal fun steamCacheImage(cache: File, appId: Int, names: List<String>): File? =
        SteamCacheImages(File(cache, appId.toString())).find(names)

    internal class SteamCacheImages(appDir: File) {
        private val entries = appDir.listFiles().orEmpty()
        private val dirs = listOf(appDir) + entries.filter { it.isDirectory }.sortedBy { it.name }

        fun find(names: List<String>): File? = names.asSequence()
            .flatMap { name -> dirs.asSequence().map { File(it, name) } }
            .firstOrNull { it.isFile && it.length() > 0L }

        fun icon(): File? = find(listOf("icon.jpg", "icon.png"))
            ?: entries.firstOrNull { it.isFile && STEAM_ICON.matches(it.name) }
    }
}
