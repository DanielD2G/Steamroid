package com.droiddeck.launcher.steam

import android.content.Context
import android.os.SystemClock
import com.droiddeck.launcher.black.SharedGames
import com.droiddeck.launcher.stores.steam.SteamClient
import com.droiddeck.launcher.stores.steam.SteamEngine
import com.droiddeck.launcher.stores.steam.SteamLibraryFolders
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Which installed games have a newer build. [com.droiddeck.launcher.stores.steam.SteamStore.update] installs it. */
object SteamUpdates {
    private const val EVERY_MS = 6 * 3_600_000L
    private val found = MutableStateFlow<Set<Int>>(emptySet())
    private val half = MutableStateFlow<Set<Int>>(emptySet())
    /** The games with an update, by their number on Steam. */
    val available: StateFlow<Set<Int>> = found.asStateFlow()
    /** Those of [available] whose update began and did not finish. They do not open until it does. */
    val unfinished: StateFlow<Set<Int>> = half.asStateFlow()
    private var askedAt = 0L
    private var newest = emptyMap<Int, String>()

    /** Looks at the installed games every time, and asks Steam now and then or always with [force]. Reaches the network. */
    @Synchronized
    fun check(context: Context, force: Boolean = false) {
        val installed = SteamLibraryFolders.installed(SteamClient.libraries(context)).values
            .filter { it.installDir?.let { dir -> SharedGames.holds(context, dir) } == false }
        val manifests = installed.associate { it.appId to runCatching { File(it.library.host, "steamapps/appmanifest_${it.appId}.acf").readText() }.getOrDefault("") }
        val builds = manifests.mapValues { SharedGames.buildId(it.value) }
        half.value = manifests.filterValues(SharedGames::halfUpdated).keys
        found.value = newer(builds, newest) + half.value
        val now = SystemClock.elapsedRealtime()
        if (builds.isEmpty() || SteamLogin.account(context) == null || !force && askedAt != 0L && now - askedAt < EVERY_MS) return
        val answer = SteamEngine.builds(context, builds.keys.toList())
        if (!answer.optBoolean("ok")) return
        askedAt = now
        val told = answer.getJSONObject("builds")
        newest = told.keys().asSequence().associate { it.toUInt().toInt() to told.getString(it) }
        found.value = newer(builds, newest) + half.value
    }

    internal fun newer(installed: Map<Int, String>, newest: Map<Int, String>): Set<Int> =
        installed.filter { (app, build) -> newest[app]?.toLongOrNull()?.let { it > 0 && it.toString() != build } == true }.keys
}
