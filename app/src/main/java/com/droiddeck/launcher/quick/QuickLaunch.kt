package com.droiddeck.launcher.quick

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.danielg.droiddeck.black.BlackActivity
import com.droiddeck.launcher.black.BlackHost
import com.droiddeck.launcher.black.BlackLaunch
import com.droiddeck.launcher.black.SharedGames
import com.droiddeck.launcher.steam.SteamFiles
import com.droiddeck.launcher.steam.SteamLogin
import com.droiddeck.launcher.storage.StorageState
import com.droiddeck.launcher.stores.steam.SteamStore
import org.json.JSONArray
import org.json.JSONObject

/** Opens a game for tools/black/play.sh without the launcher, and follows it to its first frame and its end. */
object QuickLaunch {
    private const val TAG = "QuickLaunch"
    private const val POLL_MS = 20L
    private const val CLOSE_MS = 20_000L
    private const val START_MS = 180_000L
    private const val FRAME_MS = 300_000L
    private const val PICTURE_MS = 60_000L

    class Run(val request: QuickRequest, val warm: Boolean, val at: Long) {
        @Volatile var game: BlackHost.Game? = null
        @Volatile var startedAt = 0L
        @Volatile var frameAt = 0L
        @Volatile var endedAt = 0L
        @Volatile var code: Int? = null
        @Volatile var reason: String? = null
        @Volatile var error: String? = null
        @Volatile var closing = false
        var firstCount = 0
        @Volatile var lastCount = 0
        val over: Boolean get() = error != null || endedAt != 0L

        /** Frames shown after the first one, over the time they took. */
        fun json(now: Long, count: Int): JSONObject = JSONObject().put("id", request.id).put("app", request.app).put("warm", warm)
            .put("ok", error == null && frameAt != 0L && (endedAt == 0L || closing || code == 0)).apply {
                error?.let { put("error", it) }
                game?.let { put("name", it.name).put("log", it.log.name).putOpt("black", it.build)
                    .put("game_build", it.gameBuild).put("patches", JSONArray(it.patches))
                    if (it.alone) put("offline", true) }
                if (startedAt != 0L) put("start_ms", startedAt - at)
                game?.shownAt?.takeIf { it != 0L }?.let { put("picture_ms", it - at) }
                if (frameAt != 0L) {
                    val until = if (endedAt != 0L) endedAt else now
                    val frames = (if (endedAt != 0L) lastCount else count) - firstCount
                    val seconds = (until - frameAt) / 1000.0
                    put("frame_ms", frameAt - at).put("frames", frames).put("seconds", seconds)
                    if (seconds > 0) put("fps", frames / seconds)
                }
                if (endedAt != 0L) put("exit", JSONObject().putOpt("code", code).put("reason", reason.orEmpty()).put("requested", closing))
            }
    }

    @Volatile private var run: Run? = null

    private fun openGame() = BlackHost.current?.takeIf { !it.ended }

    private fun obstacle(context: Context, request: QuickRequest): String? = when {
        SteamLogin.account(context) == null -> "nobody is signed in to Steam: open Steamroid and sign in"
        BlackLaunch.installed(context, request.app) == null -> "app ${request.app} is not in Steamroid's library"
        StorageState.cleaning -> "Steamroid is cleaning storage: wait for it to finish"
        SteamStore.downloading(request.app) -> "app ${request.app} is being downloaded: wait for it"
        else -> null
    }

    /** From an activity the shell started, so Android lets the game's screen open. */
    fun begin(activity: Activity, request: QuickRequest) {
        val context = activity.applicationContext
        val before = openGame()
        val next = Run(request, before != null, SystemClock.elapsedRealtime())
        next.error = obstacle(context, request)
        synchronized(this) {
            run?.takeIf { !it.over && it.game == null }?.error = "replaced by a newer request"
            run = next
        }
        Log.i(TAG, "request ${request.id}: app ${request.app}" + next.error?.let { ", refused: $it" }.orEmpty())
        if (next.error != null) return
        before?.quit()
        Thread({
            if (before != null && !until(CLOSE_MS, next) { before.ended }) fail(next, "the game that was open did not close")
            else if (!next.over) BlackHost.play(context, request.app)
        }, "quick-launch").apply { isDaemon = true; start() }
    }

    fun reject(id: String, message: String) {
        val rejected = Run(QuickRequest(id, ""), false, SystemClock.elapsedRealtime())
        rejected.error = message
        synchronized(this) { run = rejected }
    }

    private fun until(limit: Long, run: Run, done: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + limit
        while (!done()) {
            if (run.over || SystemClock.elapsedRealtime() >= end) return false
            Thread.sleep(POLL_MS)
        }
        return true
    }

    private fun fail(run: Run, message: String) {
        if (run.over) return
        Log.w(TAG, "request ${run.request.id}: $message")
        run.error = message
    }

    private fun waiting(app: String): Run? = run?.takeIf { it.request.app == app && it.game == null && !it.over }

    /** The request a launch answers. It gets only the patches it names: a measurement of Black must have none. */
    fun request(app: String): QuickRequest? = waiting(app)?.request

    /** Whether a tool opened [app], also once its game started. */
    fun opened(app: String): Boolean = run?.let { it.request.app == app && !it.over } == true

    fun refused(app: String, message: String) { waiting(app)?.let { fail(it, message) } }

    /** Ties the waiting request to the game that just started. */
    fun started(game: BlackHost.Game) {
        val run = waiting(game.appId) ?: return
        run.firstCount = BlackActivity.shownFrames()
        run.startedAt = SystemClock.elapsedRealtime()
        run.game = game
        Thread({ watch(run, game) }, "quick-first-frame").apply { isDaemon = true; start() }
    }

    private fun watch(run: Run, game: BlackHost.Game) {
        while (!run.over && !game.ended) {
            if (BlackActivity.shownFrames() != run.firstCount) {
                run.firstCount = BlackActivity.shownFrames()
                run.frameAt = SystemClock.elapsedRealtime()
                Log.i(TAG, "app ${game.appId}: first frame ${run.frameAt - run.at} ms after the request")
                return
            }
            Thread.sleep(POLL_MS)
        }
    }

    fun ended(game: BlackHost.Game, code: Int?, reason: String) {
        val run = run?.takeIf { it.game === game && !it.over } ?: return
        // Closed on the tablet, which ends Black with a signal like any other close.
        if (code != null && code != 0 && game.failure(code, "") == null) run.closing = true
        run.code = code
        run.reason = reason
        run.lastCount = BlackActivity.shownFrames()
        run.endedAt = SystemClock.elapsedRealtime()
    }

    private fun find(id: String): Run? {
        val end = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < end) {
            run?.takeIf { it.request.id == id }?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun report(run: Run): JSONObject =
        run.json(SystemClock.elapsedRealtime(), if (run.game != null) BlackActivity.shownFrames() else 0)

    private fun unknown() = JSONObject().put("ok", false).put("error", "Steamroid has no such request: it was replaced or the app restarted")

    /** Blocks until the first frame, or until the launch cannot get there. */
    fun awaitFrame(id: String): JSONObject {
        val run = find(id) ?: return unknown()
        while (!run.over && run.frameAt == 0L) {
            val now = SystemClock.elapsedRealtime()
            when {
                run.startedAt == 0L && now - run.at > START_MS ->
                    fail(run, "the game did not start in ${START_MS / 1000} s")
                run.startedAt != 0L && now - run.startedAt > FRAME_MS -> fail(run, "no picture in ${FRAME_MS / 1000} s")
            }
            Thread.sleep(POLL_MS)
        }
        if (run.endedAt != 0L && run.frameAt == 0L && run.error == null) run.error = "the game stopped before its first frame"
        return report(run)
    }

    /** Blocks until the game took the place of the loading screen, which some do seconds after a black first frame. */
    fun awaitPicture(id: String): JSONObject {
        val run = find(id) ?: return unknown()
        val end = SystemClock.elapsedRealtime() + PICTURE_MS
        while (!run.over && run.game?.shownAt == 0L && SystemClock.elapsedRealtime() < end) Thread.sleep(POLL_MS)
        return report(run)
    }

    /** Blocks until the game ends; after [seconds] of play, when there is a limit, closes it. */
    fun awaitEnd(id: String, seconds: Long?): JSONObject {
        val run = find(id) ?: return unknown()
        val game = run.game ?: return report(run)
        val end = seconds?.let { run.frameAt + it * 1000 }
        while (!run.over) {
            if (end != null && SystemClock.elapsedRealtime() >= end) {
                val played = report(run)
                run.closing = true
                game.quit()
                until(CLOSE_MS, run) { run.over }
                val closed = report(run)
                for (key in listOf("frames", "seconds", "fps")) closed.put(key, played.opt(key))
                return closed
            }
            Thread.sleep(POLL_MS)
        }
        return report(run)
    }

    /** Closes the open game as its own Close button does. */
    fun stop(): JSONObject {
        val game = openGame() ?: return JSONObject().put("ok", true).put("open", false)
        run?.takeIf { it.game === game }?.closing = true
        game.quit()
        val end = SystemClock.elapsedRealtime() + CLOSE_MS
        while (!game.ended && SystemClock.elapsedRealtime() < end) Thread.sleep(POLL_MS)
        val result = JSONObject().put("ok", game.ended).put("open", true).put("name", game.name)
        return if (game.ended) result else result.put("error", "the game did not close in ${CLOSE_MS / 1000} s")
    }

    /** The game of a request once it has one; null when it never got that far. */
    fun gameOf(id: String): BlackHost.Game? {
        val run = find(id) ?: return null
        while (run.game == null && !run.over) Thread.sleep(POLL_MS)
        return run.game
    }

    fun installed(context: Context): Map<String, String> = SteamFiles.steamapps(context).listFiles().orEmpty().mapNotNull { file ->
        val app = Regex("appmanifest_([0-9]+)\\.acf").matchEntire(file.name)?.groupValues?.get(1) ?: return@mapNotNull null
        runCatching { SharedGames.parseManifest(app, file.readText()) }.getOrNull()?.let { app to it.name }
    }.toMap()
}
