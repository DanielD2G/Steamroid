package com.droiddeck.launcher.agent

import android.content.Context
import com.droiddeck.launcher.frontend.LibraryCache
import org.json.JSONArray
import org.json.JSONObject

internal object AgentStores {
    fun library(context: Context, request: JSONObject): JSONObject {
        val query = request.optString("query").trim()
        val source = request.optString("source").trim()
        val games = JSONArray()
        LibraryCache.load(context)
            .filter { (query.isEmpty() || it.name.contains(query, ignoreCase = true)) && (source.isEmpty() || it.source.equals(source, ignoreCase = true)) }
            .forEach {
                games.put(JSONObject().put("id", it.gameIdString).put("name", it.name).put("source", it.source)
                    .put("storeId", it.storeId ?: JSONObject.NULL).put("folder", it.gameFiles?.path ?: JSONObject.NULL))
            }
        return JSONObject().put("ok", true).put("command", "library").put("games", games)
    }
}
