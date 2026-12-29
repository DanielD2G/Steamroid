package com.droiddeck.launcher.session

import android.content.Context
import org.json.JSONArray
import java.io.File

object SessionPrefs {
    private const val SLOW_USB_WARNING_OFF = "slowUsbWarningOff"
    private const val SLOW_USB_DISMISSED = "slowUsbDismissed"

    private fun prefs(context: Context) = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    fun launcherFullscreenMode(context: Context): FullscreenMode {
        val preferences = prefs(context)
        return FullscreenMode.fromStored(preferences.getString("launcherFullscreenMode", null))
            ?: if (preferences.getBoolean("launcherFullscreen", true)) FullscreenMode.ALWAYS else FullscreenMode.OFF
    }

    fun setLauncherFullscreenMode(context: Context, mode: FullscreenMode) {
        prefs(context).edit().putString("launcherFullscreenMode", mode.name).apply()
    }

    fun controllerHaptics(context: Context): Boolean = prefs(context).getBoolean("controllerHaptics", true)

    /** Whether a game waits, stopped, when the player leaves it, instead of ending. */
    fun keepsGame(context: Context): Boolean = prefs(context).getBoolean("keepGame", false)

    fun setKeepsGame(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("keepGame", on).apply()
    }

    fun uiSounds(context: Context): Boolean = prefs(context).getBoolean("uiSounds", true)

    fun setUiSounds(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("uiSounds", on).apply()
    }

    fun setControllerHaptics(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("controllerHaptics", on).apply()
    }

    fun animationsEnabled(context: Context): Boolean = prefs(context).getBoolean("animations", true)

    fun setAnimationsEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("animations", on).apply()
    }

    fun settingsSearches(context: Context): List<String> = runCatching {
        JSONArray(prefs(context).getString("settingsSearches", null) ?: "[]").let { a -> List(a.length()) { a.getString(it) } }
    }.getOrDefault(emptyList())

    fun setSettingsSearches(context: Context, searches: List<String>) {
        prefs(context).edit().putString("settingsSearches", JSONArray(searches).toString()).apply()
    }

    fun gameStoresSpeedTier(context: Context): String = prefs(context).getString("gameStoresSpeedTier", "fast") ?: "fast"

    fun setGameStoresSpeedTier(context: Context, tier: String) {
        prefs(context).edit().putString("gameStoresSpeedTier", tier).apply()
    }

    fun storesSort(context: Context): String =
        prefs(context).getString("storesSort", null)?.takeIf { it in STORES_SORTS } ?: STORES_SORTS.first()

    fun setStoresSort(context: Context, sort: String) {
        prefs(context).edit().putString("storesSort", if (sort in STORES_SORTS) sort else STORES_SORTS.first()).apply()
    }

    fun libraryHidden(context: Context): Set<String> = prefs(context).getStringSet("libraryHidden", null)?.toSet().orEmpty()

    fun setLibraryHidden(context: Context, keys: Set<String>) {
        prefs(context).edit().putStringSet("libraryHidden", keys.toSet()).apply()
    }

    fun developerTools(context: Context): Boolean =
        prefs(context).getBoolean("developerTools", true)

    fun setDeveloperTools(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("developerTools", on).apply()
    }

    fun libraryFavorites(context: Context): Set<String> = prefs(context).getStringSet("libraryFavorites", null)?.toSet().orEmpty()

    fun setLibraryFavorites(context: Context, keys: Set<String>) {
        prefs(context).edit().putStringSet("libraryFavorites", keys.toSet()).apply()
    }

    val RATING_SORTS = setOf("metacriticDesc", "steamRatingDesc")
    val STORES_SORTS = listOf("lastPlayed", "recentlyInstalled", "titleAsc", "titleDesc", "sizeDesc", "sizeAsc", "releaseDateDesc") + RATING_SORTS

    const val DEFAULT_STORAGE_ASK = "ask"
    const val DEFAULT_STORAGE_INTERNAL = "internal"
    const val DEFAULT_STORAGE_EXTERNAL = "external"
    private val DEFAULT_STORAGE_VALUES = setOf(DEFAULT_STORAGE_ASK, DEFAULT_STORAGE_INTERNAL, DEFAULT_STORAGE_EXTERNAL)

    fun defaultStorage(context: Context): String =
        prefs(context).getString("defaultStorage", DEFAULT_STORAGE_ASK)
            ?.takeIf { it in DEFAULT_STORAGE_VALUES } ?: DEFAULT_STORAGE_ASK

    fun setDefaultStorage(context: Context, value: String) {
        prefs(context).edit().putString("defaultStorage", value.takeIf { it in DEFAULT_STORAGE_VALUES } ?: DEFAULT_STORAGE_ASK).apply()
    }

    fun defaultStorageFolder(context: Context): String = prefs(context).getString("defaultStorageFolder", "") ?: ""

    fun defaultStorageFolderLabel(context: Context): String = prefs(context).getString("defaultStorageFolderLabel", "") ?: ""

    fun setDefaultStorageFolder(context: Context, path: String, label: String) {
        prefs(context).edit()
            .putString("defaultStorageFolder", path)
            .putString("defaultStorageFolderLabel", label)
            .apply()
    }

    fun clearDefaultStorageFolder(context: Context) {
        prefs(context).edit().remove("defaultStorageFolder").remove("defaultStorageFolderLabel").apply()
    }

    fun gameStoresParallel(context: Context): Int = prefs(context).getInt("gameStoresParallel", 1).coerceIn(1, 3)

    fun setGameStoresParallel(context: Context, count: Int) {
        prefs(context).edit().putInt("gameStoresParallel", count.coerceIn(1, 3)).apply()
    }

    fun hudEnabled(context: Context): Boolean = prefs(context).run { getBoolean("hud", getBoolean("hudDeck", false)) }

    fun setHudEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("hud", on).apply()
    }

    fun hudShowFps(context: Context): Boolean = prefs(context).getBoolean("hudFps", true)

    fun hudShowGraph(context: Context): Boolean = prefs(context).getBoolean("hudGraph", true)

    fun hudOpacity(context: Context): Int =
        prefs(context).getInt("hudOpacity", HUD_OPACITY_DEFAULT).takeIf { it in HUD_OPACITY_RANGE } ?: HUD_OPACITY_DEFAULT

    fun droidDeckHudConfig(context: Context): String? = prefs(context).getString("__KEEP_droidDeckHud__", null)

    fun setDroidDeckHudConfig(context: Context, config: String) {
        prefs(context).edit().putString("__KEEP_droidDeckHud__", config).apply()
    }

    fun droidDeckHudPosition(context: Context): Pair<Float, Float>? =
        prefs(context).getString("__KEEP_droidDeckHudPos__", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }
            ?.takeIf { it.size == 2 }?.let { it[0] to it[1] }

    fun setDroidDeckHudPosition(context: Context, x: Float, y: Float) {
        prefs(context).edit().putString("__KEEP_droidDeckHudPos__", "$x,$y").apply()
    }

    val HUD_OPACITY_RANGE = 30..100
    const val HUD_OPACITY_DEFAULT = 70

    /** The size of the games' screen, as [SessionDisplay] names it. */
    fun resolutionChoice(context: Context): String =
        prefs(context).getString(RESOLUTION, null)?.takeIf(SessionDisplay::valid) ?: SessionDisplay.MATCH_SCREEN

    fun setResolutionChoice(context: Context, choice: String) {
        require(SessionDisplay.valid(choice)) { "Invalid resolution" }
        prefs(context).edit().putString(RESOLUTION, choice).apply()
    }

    private const val RESOLUTION = "displayResolution.steam"

    fun steamRoot(context: Context): java.io.File = com.droiddeck.launcher.steam.SteamFiles.root(context)

    fun addedGamesDirs(context: Context): List<String> {
        val p = prefs(context)
        val list = p.getString("addedGamesDirs", null)
        if (list != null) return list.split('\n').filter { it.isNotEmpty() }
        val old = p.getString("addedGamesDir", "") ?: ""
        return if (old.isEmpty()) emptyList() else listOf(old)
    }

    fun setAddedGamesDirs(context: Context, dirs: List<String>) {
        prefs(context).edit().putString("addedGamesDirs", dirs.distinct().joinToString("\n")).remove("addedGamesDir").apply()
    }

    fun gameFolderBinds(context: Context): List<Pair<String, String>> =
        (prefs(context).getString("gameFolderBinds", "") ?: "").split('\n').mapNotNull { line ->
            line.split('\t').takeIf { it.size == 2 && it[0].isNotEmpty() && it[1].isNotEmpty() }?.let { it[0] to it[1] }
        }

    fun setGameFolderBinds(context: Context, binds: List<Pair<String, String>>) {
        prefs(context).edit().putString("gameFolderBinds", binds.distinctBy { it.first }.joinToString("\n") { "${it.first}\t${it.second}" }).apply()
    }

    fun gamesFoldersMigrated(context: Context): Boolean = prefs(context).getBoolean("gamesFoldersMigrated", false)

    fun setGamesFoldersMigrated(context: Context) {
        prefs(context).edit().putBoolean("gamesFoldersMigrated", true).apply()
    }

    fun removedAddedGames(context: Context): List<String> =
        (prefs(context).getString("removedAddedGames", "") ?: "").split('\n').filter { it.isNotEmpty() }

    fun setAddedGameRemoved(context: Context, folderPath: String, removed: Boolean) {
        synchronized(addedGameLock) {
            val now = removedAddedGames(context).filter { it != folderPath } + listOfNotNull(folderPath.takeIf { removed })
            prefs(context).edit().putString("removedAddedGames", now.joinToString("\n")).apply()
        }
    }

    fun addedGameName(context: Context, folderPath: String): String = prefs(context).getString("addedName:$folderPath", "") ?: ""

    fun setAddedGameName(context: Context, folderPath: String, name: String) {
        prefs(context).edit().putString("addedName:$folderPath", name.trim()).apply()
    }

    fun addedGameLaunch(context: Context, folderPath: String): String = prefs(context).getString("addedLaunch:$folderPath", "") ?: ""

    fun setAddedGameLaunch(context: Context, folderPath: String, options: String) {
        prefs(context).edit().putString("addedLaunch:$folderPath", options.trim()).apply()
    }

    fun addedGameArtSource(context: Context, folderPath: String, slot: String): String =
        prefs(context).getString("addedArt:$slot:$folderPath", "") ?: ""

    fun setAddedGameArtSource(context: Context, folderPath: String, slot: String, source: String) {
        prefs(context).edit().putString("addedArt:$slot:$folderPath", source).apply()
    }

    fun addedGamesArt(context: Context): Boolean = prefs(context).getBoolean("addedGamesArt", true)

    fun setAddedGamesArt(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("addedGamesArt", on).apply()
    }

    fun addedGameExe(context: Context, folderPath: String): String = prefs(context).getString("addedExe:$folderPath", "") ?: ""

    private val addedGameLock = Any()

    fun setAddedGameExe(context: Context, folderPath: String, path: String) {
        synchronized(addedGameLock) { prefs(context).edit().putString("addedExe:$folderPath", path).apply() }
    }

    fun addedGameFolders(context: Context): Map<Long, String> = prefs(context).all.mapNotNull { (key, value) ->
        val id = (value as? Long)?.takeIf { key.startsWith("addedAppId:") && it != 0L } ?: return@mapNotNull null
        (id and 0xFFFFFFFFL) to key.removePrefix("addedAppId:")
    }.toMap()

    fun followStoreGame(context: Context, key: String, folderPath: String, gone: (String) -> Boolean) = synchronized(addedGameLock) {
        val p = prefs(context)
        val previous = p.getString("storeFolder:$key", null)
        if (previous == folderPath) return@synchronized
        if (previous != null && !gone(previous)) return@synchronized
        val edit = p.edit().putString("storeFolder:$key", folderPath)
        if (previous != null && !p.contains("addedAppId:$folderPath")) {
            val moved = movedAddedGame(p.all, previous, folderPath)
            moved.keys.forEach { edit.remove(it) }
            moved.values.forEach { (name, value) -> edit.putValue(name, value) }
            val removed = removedAddedGames(context)
            if (previous in removed) edit.putString("removedAddedGames", removed.map { if (it == previous) folderPath else it }.joinToString("\n"))
        }
        edit.apply()
    }

    fun inheritAddedGame(context: Context, from: String, to: String) = synchronized(addedGameLock) {
        val p = prefs(context)
        val all = p.all
        val edit = p.edit()
        all.filterKeys { it.startsWith("added") && it.endsWith(":$from") }.forEach { (name, value) ->
            val key = name.removeSuffix(from) + to
            if (key !in all) edit.putValue(key, value)
        }
        edit.apply()
    }

    private fun android.content.SharedPreferences.Editor.putValue(name: String, value: Any?) {
        when (value) {
            is String -> putString(name, value)
            is Long -> putLong(name, value)
            is Int -> putInt(name, value)
            is Boolean -> putBoolean(name, value)
            is Float -> putFloat(name, value)
        }
    }

    internal fun movedAddedGame(all: Map<String, *>, from: String, to: String): Map<String, Pair<String, Any?>> =
        all.filterKeys { it.startsWith("added") && it.endsWith(":$from") }.mapValues { (name, value) ->
            val moved = if (value is String && (value == from || value.startsWith("$from/"))) to + value.removePrefix(from) else value
            name.removeSuffix(from) + to to moved
        }

    fun addedGameAppId(context: Context, folderPath: String, first: Long): Long = synchronized(addedGameLock) {
        val p = prefs(context)
        p.getLong("addedAppId:$folderPath", 0L).takeIf { it != 0L }
            ?: first.also { p.edit().putLong("addedAppId:$folderPath", it).apply() }
    }

    fun parseResolution(text: String?): Pair<Int, Int>? {
        val parts = text?.trim()?.split('x', 'X', '×', '*')?.map { it.trim() } ?: return null
        if (parts.size != 2) return null
        val w = parts[0].toIntOrNull() ?: return null
        val h = parts[1].toIntOrNull() ?: return null
        if (w !in 320..3840 || h !in 240..2160) return null
        return Pair(w and 1.inv(), h and 1.inv())
    }

    const val FPS_LIMIT_OFF = 15
    const val FPS_LIMIT_MAX = 165

    fun slowUsbWarningOff(context: Context): Boolean = prefs(context).getBoolean(SLOW_USB_WARNING_OFF, false)

    fun setSlowUsbWarningOff(context: Context) {
        prefs(context).edit().putBoolean(SLOW_USB_WARNING_OFF, true).apply()
    }

    fun slowUsbDismissed(context: Context): Set<String> = prefs(context).getStringSet(SLOW_USB_DISMISSED, null)?.toSet().orEmpty()

    fun setSlowUsbDismissed(context: Context, keys: Set<String>) {
        prefs(context).edit().putStringSet(SLOW_USB_DISMISSED, keys.toSet()).apply()
    }

    fun gameStorage(context: Context): String = prefs(context).getString("gameStorage", "") ?: ""

    const val GAME_STORAGE_OFF = "off"

    fun gameStorageLabel(context: Context): String = prefs(context).getString("gameStorageLabel", "SD Card") ?: "SD Card"

    fun setGameStorage(context: Context, path: String, label: String) {
        prefs(context).edit().putString("gameStorage", path).putString("gameStorageLabel", label).apply()
    }

    fun steamLibraries(context: Context): String = prefs(context).getString("steamLibraries", "") ?: ""

    fun setSteamLibraries(context: Context, json: String) {
        prefs(context).edit().putString("steamLibraries", json).apply()
    }

    fun steamLibraryNextId(context: Context): Int = prefs(context).getInt("steamLibraryNextId", 1)

    fun setSteamLibraryNextId(context: Context, id: Int) {
        prefs(context).edit().putInt("steamLibraryNextId", id).apply()
    }
}
