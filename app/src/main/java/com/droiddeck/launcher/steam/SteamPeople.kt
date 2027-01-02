package com.droiddeck.launcher.steam

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.R
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.steam.SteamEngine
import com.droiddeck.launcher.stores.steam.SteamStore
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** The account's friends, how it shows to them and its wallet, kept fresh while the launcher is on screen. */
object SteamPeople {
    /** What the player can choose; [id] is Steam's `EPersonaState`. */
    enum class Status(val id: Int, val label: Int) {
        ONLINE(1, R.string.status_online), AWAY(3, R.string.status_away), INVISIBLE(7, R.string.status_invisible), OFFLINE(0, R.string.status_offline)
    }

    enum class Group(val label: Int) { REQUESTS(R.string.friends_requests), PLAYING(R.string.status_in_game), ONLINE(R.string.status_online), OFFLINE(R.string.status_offline) }

    data class Person(val id: Long, val name: String, val avatar: String?, val state: Int, val app: Int, val game: String, val seen: Long, val relation: Int) {
        val group: Group get() = when {
            relation == ASKS -> Group.REQUESTS
            state == 0 || state == Status.INVISIBLE.id -> Group.OFFLINE
            app != 0 || game.isNotEmpty() -> Group.PLAYING
            else -> Group.ONLINE
        }
    }

    data class Wallet(val cents: Long, val currency: Int) {
        val text: String get() {
            val code = CURRENCIES[currency] ?: return "%.2f".format(cents / 100.0)
            return NumberFormat.getCurrencyInstance(Locale.getDefault()).apply { currency = Currency.getInstance(code) }.format(cents / 100.0)
        }
    }

    private const val PREFS = "steam-people"
    private const val FRIEND = 3
    private const val ASKS = 2
    private const val WAIT_MS = 20_000
    private const val AGAIN_MS = 30_000L
    /** Many friends change at once when Steam first tells about them. */
    private const val BURST_MS = 200L

    /** Null until Steam has told. */
    var friends by mutableStateOf<List<Person>?>(null)
        private set
    var wallet by mutableStateOf<Wallet?>(null)
        private set
    var status by mutableStateOf(Status.INVISIBLE)
        private set
    var reachable by mutableStateOf(true)
        private set
    /** Steam does not answer, which says nothing about the account. */
    var offline by mutableStateOf(false)
        private set

    private val lock = Object()
    /** Changes to retire the thread that watches. */
    private var turn = 0
    private var watching: Thread? = null

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun chosen(context: Context): Status =
        prefs(context).getString("status", null)?.let { name -> Status.entries.firstOrNull { it.name == name } } ?: Status.INVISIBLE

    fun choose(context: Context, to: Status) {
        prefs(context).edit().putString("status", to.name).apply()
        status = to
        Thread({ SteamEngine.showAs(to.id) }, "steam-status").start()
    }

    /** Follows the friends of this device's account until [rest]. */
    fun watch(context: Context) {
        val app = context.applicationContext
        status = chosen(app)
        synchronized(lock) {
            if (watching?.isAlive == true) return
            val mine = ++turn
            watching = Thread({ follow(app, mine) }, "steam-people").apply { start() }
        }
    }

    /** The launcher is not on screen: others see the account offline. */
    fun rest() {
        synchronized(lock) { turn++; watching = null; lock.notifyAll() }
        Thread({ SteamEngine.showAs(Status.OFFLINE.id) }, "steam-status").start()
    }

    private fun on(mine: Int) = synchronized(lock) { turn == mine }

    private fun pause(mine: Int, ms: Long) = synchronized(lock) { if (turn == mine) lock.wait(ms) }

    private fun follow(context: Context, mine: Int) {
        var since = 0L
        var session = -1
        var owner: String? = null
        while (on(mine)) {
            val account = SteamLogin.account(context)
            if (account?.id != owner) { owner = account?.id; since = 0; show(mine, null) }
            if (account == null) { synchronized(lock) { if (turn == mine) watching = null }; return }
            val signIn = SteamEngine.signIn(context)
            if (!signIn.optBoolean("ok")) {
                val error = signIn.optString("error")
                val refusedLogin = SteamStore.isSignInError(error)
                StoresState.post { reachable = false; offline = !refusedLogin && error != SteamEngine.BUSY }
                if (refusedLogin) {
                    SteamStore.signInFailed(context, error)
                    // Asked again it refuses again, until the player signs in.
                    val refused = SteamEngine.attempted
                    while (on(mine) && SteamLogin.stamp(context) == refused) pause(mine, AGAIN_MS)
                } else pause(mine, if (error == SteamEngine.BUSY) 2_000 else AGAIN_MS)
                continue
            }
            if (SteamEngine.sessions != session) {
                session = SteamEngine.sessions
                since = 0
                StoresState.post {
                    offline = false
                    if (StoresState.problems.containsKey(Store.STEAM)) SteamStore.syncLibrary(context, false)
                }
                SteamEngine.showAs(chosen(context).id)
            }
            val answer = SteamEngine.people(since, WAIT_MS)
            if (!answer.optBoolean("ok")) { pause(mine, 1_000); continue }
            val version = answer.optLong("version")
            if (version > since) { since = version; show(mine, answer) }
            pause(mine, BURST_MS)
        }
    }

    private fun show(mine: Int, answer: JSONObject?) {
        val people = answer?.optJSONArray("friends")?.let(::parse)
        val money = answer?.optJSONObject("wallet")?.let { Wallet(it.optLong("cents"), it.optInt("currency")) }
        StoresState.post {
            if (!on(mine)) return@post
            reachable = true
            friends = people
            wallet = money
        }
    }

    internal fun parse(list: JSONArray): List<Person> = (0 until list.length()).map { list.getJSONObject(it) }
        .filter { it.optInt("relation") == FRIEND || it.optInt("relation") == ASKS }
        .map { o ->
            Person(o.optString("id").toULong().toLong(), o.optString("name"), avatarUrl(o.optString("avatar")), o.optInt("state"), o.optInt("app"),
                o.optString("game"), o.optLong("seen"), o.optInt("relation"))
        }
        .sortedWith(compareBy<Person>({ it.group }, { if (it.group == Group.OFFLINE) -it.seen else 0L }, { it.name.lowercase() }))

    private fun avatarUrl(hash: String): String? = hash.takeIf { it.length == 40 }?.let { "https://avatars.steamstatic.com/${it}_full.jpg" }

    /** For the previews. */
    internal fun sample(people: List<Person>?, money: Wallet?, as_: Status = Status.ONLINE) { friends = people; wallet = money; status = as_; reachable = true }

    /** Steam's `ECurrencyCode`. */
    private val CURRENCIES = mapOf(
        1 to "USD", 2 to "GBP", 3 to "EUR", 4 to "CHF", 5 to "RUB", 6 to "PLN", 7 to "BRL", 8 to "JPY", 9 to "NOK", 10 to "IDR", 11 to "MYR", 12 to "PHP",
        13 to "SGD", 14 to "THB", 15 to "VND", 16 to "KRW", 17 to "TRY", 18 to "UAH", 19 to "MXN", 20 to "CAD", 21 to "AUD", 22 to "NZD", 23 to "CNY",
        24 to "INR", 25 to "CLP", 26 to "PEN", 27 to "COP", 28 to "ZAR", 29 to "HKD", 30 to "TWD", 31 to "SAR", 32 to "AED", 34 to "ARS", 35 to "ILS",
        37 to "KZT", 38 to "KWD", 39 to "QAR", 40 to "CRC", 41 to "UYU",
    )
}
