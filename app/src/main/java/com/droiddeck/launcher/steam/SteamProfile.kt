package com.droiddeck.launcher.steam

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.stores.StoreNet

/** The name and the picture the signed-in account shows in Steam. */
object SteamProfile {
    /** [name] is the login until Steam has said the other one. */
    data class Profile(val id: String, val name: String, val avatar: String?)

    private const val FRESH_MS = 6 * 3_600_000L

    var current by mutableStateOf<Profile?>(null)
        private set

    private fun prefs(context: Context) = context.getSharedPreferences("steam-profile", Context.MODE_PRIVATE)

    /** Follows the account of this device, and asks Steam about it when what is known is old. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        val account = SteamLogin.account(app)
        if (account == null) { current = null; return }
        val prefs = prefs(app)
        val known = prefs.getString("id", null) == account.id
        current = Profile(account.id, prefs.getString("name", null)?.takeIf { known } ?: account.name, prefs.getString("avatar", null)?.takeIf { known })
        if (known && System.currentTimeMillis() - prefs.getLong("at", 0L) in 0 until FRESH_MS) return
        Thread({
            val (name, avatar) = StoreNet.get("https://steamcommunity.com/profiles/${account.id}/?xml=1")?.let(::parse) ?: return@Thread
            if (SteamLogin.account(app)?.id != account.id) return@Thread
            prefs.edit().putString("id", account.id).putString("name", name).putString("avatar", avatar).putLong("at", System.currentTimeMillis()).apply()
            current = Profile(account.id, name, avatar)
        }, "steam-profile").start()
    }

    internal fun parse(xml: String): Pair<String, String?>? {
        fun field(name: String) = Regex("<$name>\\s*(?:<!\\[CDATA\\[(.*?)]]>|([^<]*))\\s*</$name>", RegexOption.DOT_MATCHES_ALL).find(xml)
            ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.trim()?.ifEmpty { null }
        return (field("steamID") ?: return null) to field("avatarFull")?.takeIf { it.startsWith("https://") }
    }

    /** For the previews. */
    internal fun sample(profile: Profile?) { current = profile }
}
