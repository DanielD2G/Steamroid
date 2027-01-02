package com.droiddeck.launcher.steam

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.droiddeck.launcher.stores.StoresNative
import com.droiddeck.launcher.stores.steam.SteamEngine
import com.droiddeck.launcher.stores.steam.SteamNative
import com.droiddeck.launcher.stores.steam.SteamStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * One sign-in to Steam at a time, by scanning a code with Steam's phone app or with name and password. A screen shows
 * [state] and calls the rest; none of it blocks.
 */
object SteamSignIn {
    sealed interface State {
        data object Idle : State
        data object Connecting : State
        /** Show [url] as a QR code. It changes every few seconds; [scanned] is true while the phone asks for confirmation. */
        data class Scan(val url: String, val scanned: Boolean) : State
        /** Steam wants a confirmation: any of [Confirm], whichever the player does first. */
        data class Waiting(val by: Set<Confirm>, val wrongCode: Boolean = false) : State
        data class SignedIn(val account: SteamLogin.Account) : State
        data class Failed(val why: Why) : State
    }

    enum class Confirm { APP, APP_CODE, EMAIL, EMAIL_CODE }
    enum class Why { WRONG_PASSWORD, EXPIRED, REFUSED, TOO_MANY_ATTEMPTS, CONNECTION, OTHER }

    private const val LIMIT_MS = 10 * 60_000L
    private val current = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = current.asStateFlow()
    private var attempt = 0

    fun scan(context: Context) = begin(context) { app, mine ->
        val answer = call { SteamNative.nativeAuthQr(device(), "") }
        if (failed(answer, mine)) return@begin
        show(mine, State.Scan(answer.optString("url"), false))
        follow(app, mine, answer.optLong("interval", 5))
    }

    /** [password] is wiped. */
    fun password(context: Context, account: String, password: ByteArray) = begin(context) { app, mine ->
        val answer = try { call { SteamNative.nativeAuthPassword(account.trim(), password, device(), "") } } finally { password.fill(0) }
        if (failed(answer, mine)) return@begin
        val by = answer.optJSONArray("confirm")
        show(mine, State.Waiting((0 until (by?.length() ?: 0)).mapNotNull { i ->
            Confirm.entries.firstOrNull { it.name.equals(by!!.optString(i), ignoreCase = true) }
        }.toSet()))
        follow(app, mine, answer.optLong("interval", 5))
    }

    /** The code of Steam's phone app or of its mail, whichever the current [State.Waiting] names. */
    fun code(text: String, kind: Confirm) {
        val mine = synchronized(this) { attempt }
        work {
            val answer = call { SteamNative.nativeAuthCode(text.trim(), kind.name.lowercase()) }
            val waiting = current.value as? State.Waiting ?: return@work
            if (answer.optBoolean("ok")) return@work
            if (answer.optString("error") == "wrong_code") show(mine, waiting.copy(wrongCode = true)) else failed(answer, mine)
        }
    }

    fun cancel() {
        synchronized(this) { attempt++; current.value = State.Idle }
        work { if (StoresNative.ensureLoaded()) SteamNative.nativeAuthCancel() }
    }

    fun signOut(context: Context) {
        val app = context.applicationContext
        work {
            // The engine may be waiting for the network, and until the login is gone a refresh would show the account again.
            SteamLogin.leave(app)
            SteamProfile.refresh(app)
            SteamStore.forgetLibrary(app)
            SteamStore.syncAccount(app)
            synchronized(this) { current.value = State.Idle }
            SteamEngine.forget()
        }
    }

    private fun work(block: () -> Unit) = Thread(block, "steam-sign-in").apply { isDaemon = true }.start()

    private fun begin(context: Context, block: (Context, Int) -> Unit) {
        val app = context.applicationContext
        val mine = synchronized(this) { current.value = State.Connecting; ++attempt }
        work { block(app, mine) }
    }

    /** The name Steam lists this device under in the account's settings. */
    private fun device() = "Steamroid (${Build.MODEL})"

    private fun call(block: () -> String): JSONObject {
        if (!StoresNative.ensureLoaded()) return SteamEngine.failure(SteamEngine.MISSING)
        return runCatching { JSONObject(block()) }.getOrElse { SteamEngine.failure(it.javaClass.simpleName) }
    }

    private fun live(mine: Int) = synchronized(this) { attempt == mine }

    private fun show(mine: Int, next: State) = synchronized(this) { if (attempt == mine) current.value = next }

    private fun failed(answer: JSONObject, mine: Int): Boolean {
        if (answer.optBoolean("ok")) return false
        show(mine, State.Failed(why(answer.optString("error"))))
        return true
    }

    internal fun why(error: String): Why = Why.entries.firstOrNull { it.name.equals(error, ignoreCase = true) } ?: Why.OTHER

    private fun follow(context: Context, mine: Int, interval: Long) {
        val end = SystemClock.elapsedRealtime() + LIMIT_MS
        while (live(mine)) {
            Thread.sleep(interval.coerceIn(1, 30) * 1000)
            if (!live(mine)) return
            if (SystemClock.elapsedRealtime() > end) return show(mine, State.Failed(Why.EXPIRED))
            val answer = call { SteamNative.nativeAuthPoll() }
            // One lost answer does not end an attempt the player may be confirming right now.
            if (answer.optString("error") == "connection") continue
            if (failed(answer, mine)) return
            if (answer.optBoolean("done")) return finish(context, mine)
            val now = current.value
            if (now is State.Scan) show(mine, State.Scan(answer.optString("url").ifEmpty { now.url }, answer.optBoolean("scanned")))
        }
    }

    private fun finish(context: Context, mine: Int) {
        val lines = SteamNative.nativeAuthLogin() ?: return show(mine, State.Failed(Why.OTHER))
        val account = try { SteamLogin.save(context, lines) } finally { lines.fill(0) }
        SteamEngine.forget()
        SteamStore.syncAccount(context)
        show(mine, if (account == null) State.Failed(Why.OTHER) else State.SignedIn(account))
    }
}
