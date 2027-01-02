package com.droiddeck.launcher.steam

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.stores.CredentialCipher
import com.droiddeck.launcher.stores.StoresNative
import com.droiddeck.launcher.stores.steam.SteamNative
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.droiddeck.launcher.core.OldLinux

/**
 * The Steam account of this device. What signs it in is a token of Steam's that lasts months, never the password, and it
 * is kept encrypted with a key Android does not let out of the device.
 */
object SteamLogin {
    private const val TAG = "SteamLogin"

    data class Account(val name: String, val id: String)

    private fun file(context: Context) = File(context.filesDir, "steam-login.json")

    /** Changes with the account and with each new sign-in; empty when there is none. */
    fun stamp(context: Context): String = file(context).let { if (it.isFile) "${it.lastModified()}:${it.length()}" else "" }

    /** The sign-in that Steam no longer takes, by its [stamp]. */
    @Volatile private var refused: String? = null

    fun refuse(context: Context) { refused = stamp(context) }

    fun refused(context: Context): Boolean = refused.let { it != null && it == stamp(context) }

    fun account(context: Context): Account? {
        val o = runCatching { JSONObject(file(context).readText()) }.getOrNull() ?: return null
        return Account(o.optString("account"), o.optString("id")).takeIf { it.name.isNotEmpty() && it.id.isNotEmpty() }
    }

    /** Account, SteamID64 and token, a line each, as libsteamhost.so and the store engine read them. Wipe it after use. */
    fun lines(context: Context): ByteArray? = try {
        val sealed = JSONObject(file(context).readText()).getJSONObject("login")
        CredentialCipher.open(sealed, CredentialCipher.Keystore).toByteArray()
    } catch (e: java.io.FileNotFoundException) {
        null
    } catch (e: Exception) {
        Log.w(TAG, "the saved sign-in cannot be read: ${e.javaClass.simpleName}")
        if (CredentialCipher.isPermanent(e)) forget(context)
        null
    }

    @Synchronized
    internal fun save(context: Context, lines: ByteArray): Account? {
        val parts = String(lines).split('\n')
        val account = Account(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" })
        if (account.name.isEmpty() || account.id.toULongOrNull() == null || parts.getOrElse(2) { "" }.isEmpty()) return null
        val target = file(context)
        val partial = File(target.path + ".partial")
        partial.writeText(JSONObject().put("account", account.name).put("id", account.id)
            .put("login", CredentialCipher.seal(String(lines), CredentialCipher.Keystore)).toString())
        return account.takeIf { partial.renameTo(target) }
    }

    fun forget(context: Context) {
        val account = account(context)
        file(context).delete()
        SteamWeb.forget()
        account?.let { SteamFiles.home(context, it.id).deleteRecursively() }
    }

    /** The player signs out: what an earlier version of the app had saved is not taken over again either. */
    fun leave(context: Context) {
        prefs(context).edit().putBoolean(LEFT, true).commit()
        forget(context)
    }

    private const val LEFT = "left"
    private fun prefs(context: Context) = context.getSharedPreferences("steam-login", Context.MODE_PRIVATE)

    /** Takes over the sign-in of the Linux client that earlier versions of the app ran. */
    fun adopt(context: Context): Boolean {
        if (file(context).exists()) return true
        if (prefs(context).getBoolean(LEFT, false)) return false
        val home = OldLinux.home(context)
        if (!File(home, ".local/share/Steam/config/loginusers.vdf").isFile || !StoresNative.ensureLoaded()) return false
        val lines = SteamNative.nativeSavedLogin(JSONArray().put(File(home, ".local/share/Steam").path).toString(),
            File(home, ".steam/registry.vdf").path) ?: return false
        return try {
            save(context, lines) != null
        } finally {
            lines.fill(0)
        }
    }
}
