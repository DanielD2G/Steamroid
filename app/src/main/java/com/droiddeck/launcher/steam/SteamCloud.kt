package com.droiddeck.launcher.steam

import android.content.Context
import android.os.Build
import android.util.Log
import com.droiddeck.launcher.black.BlackLaunch
import com.droiddeck.launcher.black.SharedGames
import com.droiddeck.launcher.core.DeviceConditions
import com.droiddeck.launcher.stores.steam.SteamEngine
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/** Keeps a game's saves the same here and in Steam's cloud. Everything blocks and reaches the network. */
object SteamCloud {
    private const val TAG = "SteamCloud"

    /** When both sides have something new. Times are in seconds. */
    data class Conflict(val here: Long, val there: Long, val machine: String)

    sealed interface Answer {
        /** [left] files are only here and go up when the game closes; [dropped] ones went away here because the cloud has them no more. */
        data class Done(val downloaded: Int, val uploaded: Int, val left: Int, val dropped: Int = 0) : Answer
        data class Differs(val conflict: Conflict) : Answer
        /** [machine] is [playing] the game now, or played it and has not uploaded its save. */
        data class Elsewhere(val machine: String, val playing: Boolean) : Answer
        data class Failed(val why: String) : Answer
    }

    enum class Pick { ASK, LOCAL, CLOUD }

    /** Before the game opens. [anyway] is true once the player accepted what another device has pending. */
    internal fun opening(context: Context, game: BlackLaunch.Installed, steamId: String, pick: Pick = Pick.ASK, anyway: Boolean = false): Answer =
        sync(context, game, steamId, "opening", pick, anyway)

    /** Once the game ended. */
    internal fun closed(context: Context, game: BlackLaunch.Installed, steamId: String): Answer =
        sync(context, game, steamId, "closed", Pick.ASK, true)

    private fun sync(context: Context, game: BlackLaunch.Installed, steamId: String, phase: String, pick: Pick, anyway: Boolean): Answer {
        if (!DeviceConditions.hasNetwork(context)) return Answer.Failed("no network")
        val folder = SteamFiles.cloud(context, steamId)
        val answer = SteamEngine.cloud(context, game.app.toUInt().toInt(), JSONObject()
            .put("steamId", steamId).put("phase", phase).put("choice", pick.name.lowercase()).put("ignorePending", anyway)
            .put("build", game.build).put("machine", Build.MODEL).put("client", client(context))
            .put("roots", JSONObject(roots(context, game, steamId).mapValues { it.value.path }))
            .put("state", File(folder, "${game.app}.json").path).put("backups", File(folder, "backups/${game.app}").path))
        Log.i(TAG, "app ${game.app} $phase: $answer")
        return parse(answer)
    }

    internal fun parse(answer: JSONObject): Answer {
        if (!answer.optBoolean("ok")) return Answer.Failed(answer.optString("error"))
        answer.optJSONObject("conflict")?.let {
            val there = it.getJSONObject("cloud")
            return Answer.Differs(Conflict(it.getJSONObject("local").optLong("time"), there.optLong("time"), there.optString("machine")))
        }
        answer.optJSONArray("pending")?.optJSONObject(0)?.let {
            // 1 it is playing, 4 it sleeps with the game open.
            return Answer.Elsewhere(it.optString("machine"), it.optInt("operation") in setOf(1, 4))
        }
        return Answer.Done(answer.optInt("downloaded"), answer.optInt("uploaded"), answer.optInt("left"), answer.optInt("dropped"))
    }

    /** The folder behind each root of Steam's, by its name in lower case; "" is what the game keeps through Steam's own calls. */
    internal fun roots(context: Context, game: BlackLaunch.Installed, steamId: String): Map<String, File> {
        val user = SteamFiles.userFolder(context, game.app)
        val account = steamId.toULong().toUInt()
        return buildMap {
            put("winsavedgames", SteamFiles.anyCase(user, "Saved Games"))
            put("winmydocuments", SteamFiles.anyCase(user, "Documents"))
            put("winappdatalocal", SteamFiles.anyCase(user, "AppData/Local"))
            put("winappdatalocallow", SteamFiles.anyCase(user, "AppData/LocalLow"))
            put("winappdataroaming", SteamFiles.anyCase(user, "AppData/Roaming"))
            put("winprogramdata", File(user.parentFile!!.parentFile, "ProgramData"))
            put("", File(SteamFiles.home(context, steamId), "Steam/userdata/$account/${game.app}/remote"))
            // The files of a game shared by DroidDeck are not here: what is, is empty.
            if (!SharedGames.holds(context, game.folder.name)) put("gameinstall", game.folder)
        }
    }

    /** Tells this installation from the account's other devices. */
    private fun client(context: Context): String {
        val prefs = context.getSharedPreferences("steam_cloud", Context.MODE_PRIVATE)
        return prefs.getString("client", null) ?: (SecureRandom().nextLong() ushr 1).coerceAtLeast(1).toString().also {
            prefs.edit().putString("client", it).apply()
        }
    }
}
