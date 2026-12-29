package com.droiddeck.launcher.frontend

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object LibraryCache {
    private const val TAG = "LibraryCache"
    private fun file(context: Context) = File(context.filesDir, "library-cache.json")

    @Synchronized
    fun load(context: Context): List<Library.SteamGame> = runCatching {
        val f = file(context)
        if (!f.isFile) return emptyList()
        val text = f.readText().trim()
        val array = if (text.startsWith("{")) JSONObject(text).getJSONArray("games") else JSONArray(text)
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            Library.SteamGame(
                appId = o.getInt("appId"), name = o.getString("name"), art = o.file("art"),
                library = o.getString("library"), gameId = o.getLong("gameId"), hero = o.file("hero"),
                lastPlayed = o.optLong("lastPlayed"), gameFiles = o.file("gameFiles"), windowsPrefix = o.file("protonPrefix"),
                icon = o.file("icon"),
                source = o.optString("source").ifEmpty { if (o.getString("library") == Library.ADDED) Library.ADDED else Library.SOURCE_STEAM },
                storeId = o.optString("storeId").ifEmpty { null },
                logo = o.file("logo"),
                installedAt = o.optLong("installedAt"),
            )
        }
    }.getOrElse { e -> Log.w(TAG, "unreadable, ignored: ${e.message}"); emptyList() }

    @Synchronized
    fun save(context: Context, games: List<Library.SteamGame>) {
        runCatching {
            val array = JSONArray()
            for (g in games) array.put(
                JSONObject().put("appId", g.appId).put("name", g.name).put("library", g.library).put("gameId", g.gameId)
                    .put("lastPlayed", g.lastPlayed).putFile("art", g.art).putFile("hero", g.hero)
                    .putFile("gameFiles", g.gameFiles).putFile("protonPrefix", g.windowsPrefix).putFile("icon", g.icon).putFile("logo", g.logo)
                    .put("source", g.source).put("installedAt", g.installedAt).apply { g.storeId?.let { put("storeId", it) } },
            )
            val f = file(context)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(JSONObject().put("games", array).toString())
            if (!tmp.renameTo(f)) {
                tmp.delete()
                f.delete()
                Log.w(TAG, "not saved: rename failed; cache dropped so the next start scans")
            }
        }.onFailure { e -> Log.w(TAG, "not saved: ${e.message}") }
    }

    private fun JSONObject.file(key: String): File? = optString(key).takeIf { it.isNotEmpty() }?.let(::File)
    private fun JSONObject.putFile(key: String, f: File?): JSONObject = if (f == null) this else put(key, f.path)
}
