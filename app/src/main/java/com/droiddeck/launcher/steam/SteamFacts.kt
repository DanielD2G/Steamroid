package com.droiddeck.launcher.steam

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.stores.StoreNet
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.steam.SteamEngine
import org.json.JSONObject

/** What the profile page tells of the account beside its name: its level, and what it plays. */
object SteamFacts {
    data class Badge(val name: String, val icon: String)
    data class Played(val app: Int, val name: String, val minutes: Int, val fortnight: Int, val last: Long)
    data class Time(val games: Int, val played: Int, val minutes: Long, val fortnight: Long, val recent: List<Played>)

    private const val RECENT = 6

    var level by mutableStateOf<Int?>(null)
        private set
    var badge by mutableStateOf<Badge?>(null)
        private set
    var time by mutableStateOf<Time?>(null)
        private set
    private var owner: String? = null

    /** The number Steam gives to be found by. */
    fun friendCode(steamId: String): String = (steamId.toULongOrNull() ?: 0uL).and(0xFFFFFFFFuL).toString()

    fun load(context: Context) {
        val app = context.applicationContext
        val id = SteamLogin.account(app)?.id ?: return
        if (owner != id) { owner = id; level = null; badge = null; time = null }
        fun tell(block: () -> Unit) = StoresState.post { if (owner == id) block() }
        Thread({
            val card = StoreNet.get("https://steamcommunity.com/miniprofile/${friendCode(id)}/json")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@Thread
            tell { level = levelOf(card); badge = badgeOf(card) }
        }, "steam-level").start()
        Thread({ timeOf(SteamEngine.played(app, RECENT))?.let { tell { time = it } } }, "steam-played").start()
    }

    internal fun levelOf(card: JSONObject): Int? = if (card.has("level")) card.optInt("level") else null

    internal fun badgeOf(card: JSONObject): Badge? = card.optJSONObject("favorite_badge")
        ?.let { Badge(it.optString("name"), it.optString("icon")) }?.takeIf { it.name.isNotEmpty() && it.icon.startsWith("https://") }

    internal fun timeOf(answer: JSONObject): Time? {
        if (!answer.optBoolean("ok")) return null
        val recent = answer.optJSONArray("recent")
        return Time(answer.optInt("count"), answer.optInt("played"), answer.optLong("minutes"), answer.optLong("fortnight"),
            (0 until (recent?.length() ?: 0)).map { recent!!.getJSONObject(it) }.map { Played(it.optInt("app"), it.optString("name"), it.optInt("minutes"), it.optInt("fortnight"), it.optLong("last")) })
    }

    /** Names of games outside the library, as Steam's store has them. */
    val titles = mutableStateMapOf<Int, String>()
    private val askedTitles = mutableSetOf<Int>()

    /** Looks up the name of [app] for [titles], once. Called on the main thread. */
    fun findTitle(app: Int) {
        if (!askedTitles.add(app)) return
        Thread({
            val answer = StoreNet.get("https://store.steampowered.com/api/appdetails?appids=$app&filters=basic")
            val title = answer?.let { titleOf(app, it) }
            StoresState.post { if (title != null) titles[app] = title else if (answer == null) askedTitles -= app }
        }, "steam-title").start()
    }

    internal fun titleOf(app: Int, answer: String): String? =
        runCatching { JSONObject(answer).getJSONObject("$app").getJSONObject("data").getString("name") }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Whole hours from ten on, and with a decimal below. */
    fun hours(minutes: Long): String = if (minutes >= 600) "%,d".format(minutes / 60) else "%.1f".format(minutes / 60.0)

    internal fun sample(level: Int, badge: Badge?, time: Time) { this.level = level; this.badge = badge; this.time = time }
}
