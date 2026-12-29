package com.droiddeck.launcher.black

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.quick.QuickRequest
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * A change that makes games run better, for any game or for some of them, made of Black's general switches and of
 * arguments for the game. Black itself has no exceptions per game. tools/black/patches.py reads the same files.
 */
class Patch(
    val id: String, val version: Int, val name: String, val about: String, val changesImage: Boolean,
    val games: Set<String>, val env: Map<String, String>, val args: String, val results: List<Result>,
) {
    /** What happened with version [patch] of the patch in one [build] of a game, which is empty when nobody wrote it down. */
    data class Result(val app: String, val build: String, val patch: Int, val works: Boolean, val fps: Fps? = null)

    /** The same scene without and with the patch. */
    data class Fps(val without: Int, val with: Int)

    enum class State { WORKS, WORKED_IN_ANOTHER_BUILD, LIKELY, UNTESTED, BROKEN }

    val label: String get() = "$id@$version"

    fun fits(app: String) = games.isEmpty() || app in games

    /** Results are in the order they were found, so the last one of a game counts. A failure stays until a newer result. */
    fun state(app: String, build: String): State {
        val valid = results.filter { it.patch == version }
        val own = valid.filter { it.app == app }
        own.lastOrNull { it.build.isNotEmpty() && it.build == build }?.let { return if (it.works) State.WORKS else State.BROKEN }
        own.lastOrNull()?.let { return if (it.works) State.WORKED_IN_ANOTHER_BUILD else State.BROKEN }
        val others = valid.groupBy { it.app }.values.map { it.last().works }
        return if (others.size >= LIKELY_GAMES && others.all { it }) State.LIKELY else State.UNTESTED
    }

    /** What it was measured to change in a game, in the installed build when it was measured there. */
    fun fps(app: String, build: String): Fps? = results.filter { it.patch == version && it.app == app && it.fps != null }.let { own -> own.lastOrNull { it.build == build } ?: own.lastOrNull() }?.fps

    /** Without the player's choice only a patch that leaves the image alone is used, and only where it is known to work. */
    fun onByDefault(state: State) = !changesImage && (state == State.WORKS || state == State.LIKELY)

    fun clashes(other: Patch) = id != other.id && env.keys.any { it in other.env }

    companion object {
        const val LIKELY_GAMES = 3

        fun parse(text: String, language: String): Patch {
            val o = JSONObject(text)
            fun words(field: String) = o.getJSONObject(field).let { it.optString(language).ifEmpty { it.getString("en") } }
            val env = o.getJSONObject("env").let { e -> e.keys().asSequence().associateWith { e.getString(it) } }
            env.keys.forEach { require(QuickRequest.mayBeSet(it)) { "$it is not a patch's to set" } }
            val games = o.getJSONArray("games")
            val results = o.getJSONArray("results")
            return Patch(
                o.getString("id"), o.getInt("version"), words("name"), words("about"), o.getBoolean("changes_image"),
                (0 until games.length()).map(games::getString).toSet(), env, o.getString("args"),
                (0 until results.length()).map(results::getJSONObject).map {
                    Result(it.getString("app"), it.getString("build"), it.getInt("patch"), it.getString("result") == "works",
                        it.optJSONArray("fps")?.let { fps -> Fps(fps.getInt(0), fps.getInt(1)) })
                },
            )
        }
    }
}

object Patches {
    /** What a launch gets. [unsupported] are the patches left out because this Black lacks one of their switches. */
    class Launch(val applied: List<Patch>, val unsupported: List<Patch>) {
        val env: Map<String, String> get() = applied.fold(emptyMap()) { all, patch -> all + patch.env }
        val args: String get() = applied.map { it.args }.filter { it.isNotEmpty() }.joinToString(" ")
    }

    private const val TAG = "Patches"
    private const val PREFS = "patches"
    private const val FOLDER = "patches"

    fun all(context: Context): List<Patch> = context.assets.list(FOLDER).orEmpty().filter { it.endsWith(".json") }.sorted().mapNotNull { file ->
        try {
            Patch.parse(context.assets.open("$FOLDER/$file").use { it.readBytes().toString(Charsets.UTF_8) }, Locale.getDefault().language)
        } catch (e: Exception) {
            Log.e(TAG, "$file cannot be used", e)
            null
        }
    }

    /** Steam's number for the installed version of a game, empty when it is not known. */
    fun gameBuild(context: Context, app: String): String =
        BlackLaunch.installed(context, app)?.build.orEmpty()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(app: String, patch: Patch) = "$app.${patch.id}"

    fun enabled(context: Context, app: String, patch: Patch, state: Patch.State): Boolean = state != Patch.State.BROKEN &&
        prefs(context).run { if (contains(key(app, patch))) getBoolean(key(app, patch), false) else patch.onByDefault(state) }

    /** Two patches that set the same switch cannot go together, so turning one on turns the others off. */
    fun setEnabled(context: Context, app: String, patch: Patch, on: Boolean, all: List<Patch>) = prefs(context).edit().apply {
        putBoolean(key(app, patch), on)
        if (on) all.filter(patch::clashes).forEach { putBoolean(key(app, it), false) }
    }.apply()

    /** Forgets what the player chose for a game. */
    fun reset(context: Context, app: String) = prefs(context).edit().apply {
        prefs(context).all.keys.filter { it.startsWith("$app.") }.forEach(::remove)
    }.apply()

    /** The patches turned on for a game. Reads the whole Black, so not for the main thread. */
    fun forLaunch(context: Context, app: String, build: String, black: File): Launch {
        val chosen = ArrayList<Patch>()
        for (patch in all(context)) if (patch.fits(app) && enabled(context, app, patch, patch.state(app, build)) && chosen.none(patch::clashes)) chosen += patch
        if (chosen.isEmpty()) return Launch(chosen, emptyList())
        val missing = missing(black, chosen.flatMap { it.env.keys })
        val (unsupported, applied) = chosen.partition { patch -> patch.env.keys.any { it in missing } }
        return Launch(applied, unsupported)
    }

    /** Which switches each Black has, as it takes reading all of it to tell. */
    private val known = ConcurrentHashMap<String, Boolean>()

    /** The switches that a Black does not know: it would ignore them without a word. */
    fun missing(black: File, names: Collection<String>): Set<String> {
        val build = "${black.path} ${black.length()} ${black.lastModified()} "
        if (names.any { !known.containsKey(build + it) }) {
            val text = black.readBytes().toString(Charsets.ISO_8859_1)
            for (name in names) known[build + name] = name in text
        }
        return names.filterTo(LinkedHashSet()) { known[build + it] == false }
    }
}
