package com.droiddeck.launcher.steam

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.stores.steam.SteamEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** What Steam says starts a game. It is kept, so a game that was opened once opens again without asking. */
object SteamLaunch {
    private const val TAG = "SteamLaunch"

    /** [exe] is relative to the game's folder, with forward slashes and in whatever case the publisher wrote it. */
    data class Option(val exe: String, val args: String, val description: String)

    private class Saved(val build: String, val options: List<Option>)

    private fun file(context: Context, app: String) = File(SteamFiles.launches(context), "$app.json")

    internal fun parse(options: JSONArray?): List<Option> = (0 until (options?.length() ?: 0)).mapNotNull { i ->
        val o = options!!.optJSONObject(i) ?: return@mapNotNull null
        Option(o.optString("exe"), o.optString("args"), o.optString("description")).takeIf { it.exe.isNotBlank() }
    }

    private fun saved(context: Context, app: String): Saved? = runCatching {
        val o = JSONObject(file(context, app).readText())
        Saved(o.getString("build"), parse(o.getJSONArray("options"))).takeIf { it.options.isNotEmpty() }
    }.getOrNull()

    /** What Steam said the last time it was asked, perhaps about an older build. */
    internal fun kept(context: Context, app: String): List<Option> = saved(context, app)?.options.orEmpty()

    /** The ways to start [app], the usual one first. Reaches Steam when [build] is not the one it last asked about. */
    @Throws(IOException::class)
    fun options(context: Context, app: String, build: String): List<Option> {
        val before = saved(context, app)
        if (before != null && before.build == build) return before.options
        val answer = SteamEngine.launchOptions(context, app.toUInt().toInt())
        val options = parse(answer.optJSONArray("options"))
        if (options.isEmpty()) {
            Log.w(TAG, "app $app: ${answer.optString("error").ifEmpty { "Steam lists no Windows program" }}")
            return before?.options ?: throw IOException(answer.optString("error"))
        }
        val target = file(context, app)
        target.parentFile!!.mkdirs()
        val partial = File(target.path + ".partial")
        partial.writeText(JSONObject().put("build", build).put("options", answer.getJSONArray("options")).toString())
        partial.renameTo(target)
        return options
    }
}
