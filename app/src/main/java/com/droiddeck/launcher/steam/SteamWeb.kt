package com.droiddeck.launcher.steam

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.webkit.CookieManager
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.steam.SteamEngine
import java.security.SecureRandom

/** The account's session in Steam's pages, and what their links mean to the launcher. */
object SteamWeb {
    const val STORE = "https://store.steampowered.com/"
    const val FUNDS = "https://store.steampowered.com/steamaccount/addfunds"
    const val ACCOUNT = "https://store.steampowered.com/account/"
    fun profile(id: String) = "https://steamcommunity.com/profiles/$id/"
    fun privacy(id: String) = "https://steamcommunity.com/profiles/$id/edit/settings"
    fun addFriends(id: String) = "https://steamcommunity.com/profiles/$id/friends/add"
    fun app(appId: Int) = "https://store.steampowered.com/app/$appId/"

    private val HOSTS = listOf("store.steampowered.com", "checkout.steampowered.com", "help.steampowered.com", "steamcommunity.com")
    /** Steam gives a day to each token. */
    private const val FRESH_MS = 12 * 3_600_000L

    private var account: String? = null
    private var at = 0L

    /** Signs the browser in, off the main thread, and then calls [ready] on it. Without a session the pages open signed out. */
    fun signIn(context: Context, again: Boolean = false, ready: () -> Unit) {
        val app = context.applicationContext
        val now = SteamLogin.account(app)?.id
        if (now != null && now == account && !again && SystemClock.elapsedRealtime() - at < FRESH_MS) return ready()
        Thread({
            val token = now?.let { SteamEngine.webToken(app) }
            StoresState.post {
                val cookies = CookieManager.getInstance()
                if (now != account) cookies.removeAllCookies(null)
                if (token != null) {
                    val session = ByteArray(12).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
                    // Without an expiry they stay in memory and are gone with the process.
                    for (host in HOSTS) {
                        cookies.setCookie("https://$host", "steamLoginSecure=$now%7C%7C$token; Path=/; Secure; HttpOnly; SameSite=None")
                        cookies.setCookie("https://$host", "sessionid=$session; Path=/; Secure; SameSite=None")
                    }
                    account = now
                    at = SystemClock.elapsedRealtime()
                } else if (now == null) account = null
                ready()
            }
        }, "steam-web").start()
    }

    /** Steam's chat page connects by itself and shows the account as Online for as long as it is open. */
    fun isChat(link: String): Boolean = Uri.parse(link).let { it.host == "steamcommunity.com" && it.path.orEmpty().startsWith("/chat") }

    fun isSteam(link: String): Boolean = Uri.parse(link).let { it.scheme == "https" && it.host in HOSTS }

    fun forget() {
        if (account == null) return
        account = null
        CookieManager.getInstance().removeAllCookies(null)
    }

    /** The game a `steam://` link opens or installs. */
    fun game(link: Uri): Int? {
        if (link.scheme != "steam") return null
        val parts = listOfNotNull(link.host) + link.pathSegments
        if (parts.firstOrNull() !in setOf("run", "rungameid", "install", "store", "nav", "launch")) return null
        return parts.drop(1).firstNotNullOfOrNull { it.toIntOrNull() }?.takeIf { it > 0 }
    }

    /** Whether loading [url] may have changed what the account owns. */
    fun changesLibrary(url: Uri): Boolean {
        val host = url.host.orEmpty()
        if (!host.endsWith("steampowered.com")) return false
        val path = url.path.orEmpty()
        return "freelicense" in path || "finalizetransaction" in path || "registerkey" in path || path.startsWith("/account/ajaxregisterkey")
    }
}
