package com.droiddeck.launcher.black

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.danielg.droiddeck.black.BlackActivity
import com.droiddeck.launcher.R
import com.droiddeck.launcher.core.DeviceConditions
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.quick.QuickLaunch
import com.droiddeck.launcher.session.GameLaunch.Stage
import com.droiddeck.launcher.session.GameSettings
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionDisplay
import com.droiddeck.launcher.steam.SteamFiles
import com.droiddeck.launcher.steam.SteamHost
import com.droiddeck.launcher.steam.SteamLaunch
import com.droiddeck.launcher.steam.SteamLogin
import com.droiddeck.launcher.steam.SteamRuntime
import com.droiddeck.launcher.steam.SteamWarm
import com.droiddeck.launcher.stores.steam.SteamEngine
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import com.droiddeck.launcher.storage.GamePack
import com.droiddeck.launcher.storage.StorageState
import java.io.InterruptedIOException

/** Runs one Windows game at a time: Valve's Steam next to it, Black's screen in front and Black itself, until it ends. */
object BlackHost {
    class Game(val appId: String, val name: String, val log: File, val savesKept: Boolean, val build: String,
               val notice: String? = null, val title: String = name,
               val gameBuild: String = "", val patches: List<String> = emptyList(), val displayMode: String = "",
               val returnToLibrary: Boolean = false) {
        /** What the loading screen says until Black connects, and how far it got when that is known. */
        var stage by mutableStateOf(Stage.OPENING)
            internal set
        var step by mutableStateOf<String?>(null)
            internal set
        var percent by mutableStateOf(-1)
            internal set
        /** When the game's picture took the place of the loading screen; 0 before. */
        @Volatile var shownAt = 0L
        internal var signInRequested = false
        @Volatile var ended = false
        /** Black already loads the game, but the cloud may still have a newer save, so the player does not see it yet. */
        @Volatile var held = false
            internal set
        /** It plays without Steam's servers, because a tool opened it and Steam does not take the saved login. */
        @Volatile var alone = false
            internal set
        /** Black ran, so there may be a save to upload. */
        @Volatile internal var played = false
        @Volatile var quitting = false
            private set
        /** Black and Steam stand still, with all they have in memory, until the player comes back to the game. */
        @Volatile var paused = false
            private set
        /** Something only the player can decide; the launch waits for it. */
        var question by mutableStateOf<Question?>(null)
            private set
        val ready = CountDownLatch(1)
        private var process: Process? = null
        private var steam: SteamHost? = null

        /** What to tell the player about an exit; a signal the player did not ask for is a crash. */
        fun failure(code: Int, reason: String): String? = when {
            code == 0 || quitting -> null
            else -> reason
        }

        /** False when the player already asked to close it, so it must not go on. */
        @Synchronized internal fun follow(next: SteamHost): Boolean { steam = next; return !quitting }

        @Synchronized internal fun follow(next: Process): Boolean { process = next; return !quitting }

        /** The position of the picked answer; null when the player closed the game instead. */
        internal fun ask(question: Question): Int? {
            synchronized(this) { if (quitting) return null; this.question = question }
            question.answered.await()
            this.question = null
            return question.answer
        }

        @Synchronized private fun leave() {
            quitting = true
            question?.answered?.countDown()
        }

        /** False when the game cannot wait for the player, so it has to end. */
        @Synchronized fun pause(context: Context): Boolean {
            val black = process?.takeIf { it.isAlive } ?: return false
            if (quitting || ended || held || !SessionPrefs.keepsGame(context)) return false
            val pid = ProcessTree.pid(black)
            if (pid == 0 || !ProcessTree.stop(pid)) return false
            steam?.pid?.takeIf { it != 0 }?.let(ProcessTree::stop)
            paused = true
            Log.i(TAG, "app $appId: waits for the player")
            GameService.show(context, title, paused = true)
            return true
        }

        @Synchronized fun resume(context: Context) {
            if (!paused) return
            go()
            Log.i(TAG, "app $appId: goes on")
            GameService.show(context, title, paused = false)
        }

        /** Also for one that Android ended while it waited: its Steam still has to close. */
        @Synchronized internal fun go() {
            if (!paused) return
            // Steam first: the game may ask it something at once.
            steam?.pid?.takeIf { it != 0 }?.let(ProcessTree::go)
            process?.let { ProcessTree.go(ProcessTree.pid(it)) }
            paused = false
        }

        fun quit() {
            leave()
            Thread({
                val (black, host) = synchronized(this) { process to steam }
                if (black == null) {
                    // Whoever waits for the sign-in stops waiting.
                    host?.close()
                } else {
                    black.destroy()
                    // One that stands still only learns it when it goes on.
                    go()
                    if (!black.waitFor(QUIT_SECONDS, TimeUnit.SECONDS)) black.destroyForcibly()
                }
            }, "black-quit").start()
        }
    }

    class Question(val title: String, val text: String, val answers: List<String>) {
        internal val answered = CountDownLatch(1)
        @Volatile internal var answer: Int? = null
            private set

        fun pick(position: Int) { answer = position; answered.countDown() }
    }

    /** Ends a launch with something to tell the player. */
    private class Stopped(message: String) : Exception(message)

    private const val TAG = "BlackHost"
    private const val SCREEN_SECONDS = 20L
    /** Tells Black what is not ready yet when it starts. */
    private const val EARLY = "BLACK_START_BEFORE"
    private const val QUIT_SECONDS = 3L

    @Volatile @JvmStatic var current: Game? = null
        private set

    val playing: Boolean get() = current?.ended == false

    /** The player looks at the page of [app], so it may be the next one to open. */
    fun prepare(context: Context, app: String) {
        SteamWarm.prepare(context, app)
        BlackAhead.read(context, app)
    }

    /** The Black that [app] would get now; null while a game is open, as another version would take the place of its own. */
    @Synchronized internal fun next(context: Context, app: String): File? = if (playing) null else ExternalBlack.resolve(context, app).binary

    /** Opens a game of the library, Steam's or one the player added. What prevents it before there is a screen to show it on goes to [refused], or to a toast. */
    fun play(context: Context, game: Library.SteamGame, refused: ((String) -> Unit)? = null) {
        val folder = game.gameFiles?.takeIf { game.library == Library.ADDED }
        play(context, if (folder != null) game.profileKey else game.gameIdString, folder, refused)
    }

    /** Opens an installed Steam game. */
    fun play(context: Context, app: String, refused: ((String) -> Unit)? = null) = play(context, app, null, refused)

    private fun play(context: Context, app: String, added: File?, refused: ((String) -> Unit)?) {
        val application = context.applicationContext
        if (current?.let { it.paused && it.appId == app } == true) return show(application)
        Thread({
            try {
                run(application, app, added)
            } catch (e: Stopped) {
                Log.w(TAG, "app $app: ${e.message}")
                QuickLaunch.refused(app, e.message.orEmpty())
                if (refused != null) refused(e.message.orEmpty())
                else Handler(Looper.getMainLooper()).post { Toast.makeText(application, e.message, Toast.LENGTH_LONG).show() }
            }
        }, "black-game").apply { isDaemon = true; start() }
    }

    private fun run(context: Context, app: String, added: File?) {
        fun stop(text: Int, vararg args: Any): Nothing = throw Stopped(context.getString(text, *args))
        if (!Black.supported) stop(R.string.black_needs_android_12)
        val installed = if (added != null) BlackLaunch.added(context, app, added) ?: stop(R.string.black_added_missing)
            else BlackLaunch.installed(context, app)
                ?: stop(if (BlackLaunch.halfUpdated(context, app)) R.string.black_half_updated else R.string.black_not_installed)
        val login = if (installed.own != null) null else SteamLogin.account(context) ?: stop(R.string.black_sign_in_first)
        val asked = QuickLaunch.request(app)
        val build: ExternalBlack.Build
        val switched: Patches.Launch?
        val game: Game
        synchronized(this) {
            if (playing) stop(R.string.black_already_running)
            build = try {
                val chosen = ExternalBlack.resolve(context, app, asked?.black)
                if (asked?.black != null && chosen.missing == asked.black) stop(R.string.black_version_unavailable, asked.black)
                if (!BlackActivity.useScreen(chosen.screen, ExternalBlack.runDir(context))) stop(R.string.black_external_restart)
                chosen
            } catch (e: IOException) {
                Log.e(TAG, "the chosen Black cannot be used", e)
                stop(R.string.black_external_invalid)
            }
            switched = if (asked == null) Patches.forLaunch(context, app, installed.build, build.binary) else null
            if (asked != null && asked.patches.isNotEmpty()) {
                val unknown = Patches.missing(build.binary, asked.env.keys)
                if (unknown.isNotEmpty()) stop(R.string.black_patch_switches_missing, build.label, unknown.joinToString(", "))
            }
            val applied = switched?.applied.orEmpty()
            val notices = listOfNotNull(
                build.missing?.let { context.getString(R.string.black_version_missing, it) },
                applied.takeIf { it.isNotEmpty() }?.let { list -> context.getString(R.string.black_patches_on, list.joinToString(", ") { it.name }) },
                switched?.unsupported?.takeIf { it.isNotEmpty() }?.let { list -> context.getString(R.string.black_patches_unsupported, list.joinToString(", ") { it.name }) },
            )
            game = Game(app, installed.folder.name, BlackLaunch.newLog(Black.logs(context), app), true, build.label,
                notice = notices.joinToString("\n").ifEmpty { null }, title = installed.name, gameBuild = installed.build,
                patches = asked?.patches ?: applied.map { it.label }, displayMode = displayMode(context, app), returnToLibrary = asked == null)
            current = game
        }
        Log.i(TAG, "app $app: opening the screen for Black ${build.label}" + build.missing?.let { ", $it is not installed" }.orEmpty())
        var reason: String? = null
        try {
            GameService.start(context, game.title)
            show(context)
            val moreArgs = if (asked != null) asked.args else listOfNotNull(switched!!.args.ifEmpty { null }, GameSettings(context, app).arguments).joinToString(" ")
            game.alone = asked != null && login != null && SteamLogin.refused(context)
            fun follow() = follow(context, installed, game, build, login, asked?.env ?: switched!!.env, moreArgs.orEmpty())
            reason = try {
                follow()
            } catch (e: Refused) {
                game.alone = true
                game.held = false
                follow()
            }
        } catch (e: Stopped) {
            Log.w(TAG, "app $app: ${e.message}")
            reason = e.message.takeUnless { game.quitting }
            QuickLaunch.refused(app, e.message.orEmpty())
        } catch (e: Exception) {
            Log.e(TAG, "app $app did not start", e)
            reason = e.message ?: e.javaClass.simpleName
        } finally {
            QuickLaunch.ended(game, null, reason ?: "the game did not start")
            BlackActivity.gameEnded(game, reason)
            try {
                if (game.played) {
                    Library.recordPlayed(context, app)
                    if (login != null && !game.alone) CloudSave.send(context, installed, login.id, game.title)
                }
            } finally {
                GameService.stop(context)
                game.ended = true
                if (game.signInRequested) Handler(Looper.getMainLooper()).post {
                    com.droiddeck.launcher.steam.SteamSignInActivity.open(context, app)
                }
            }
        }
    }

    private class Refused : Exception()

    /** Steam does not take the saved login. A player signs in again; a tool has nobody who can, and plays without Steam's servers. */
    internal fun refused(context: Context, app: String) {
        SteamLogin.refuse(context)
        if (QuickLaunch.opened(app)) {
            Log.w(TAG, "app $app: Steam refused the saved login, so it plays without Steam's servers")
            throw Refused()
        }
    }

    /** Brings the screen of the open game to the front. */
    private fun show(context: Context) = context.startActivity(Intent(context, BlackActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))

    private fun displayMode(context: Context, app: String): String {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val fastest = display.supportedModes.filter { it.physicalWidth == display.mode.physicalWidth }.maxOfOrNull { it.refreshRate }
        return displayMode(GameSettings.resolution(context, app), SessionDisplay.panelSize(context), fastest ?: display.refreshRate)
    }

    /** What the game is told the screen is: the size the player picked and the panel's own rate. */
    internal fun displayMode(choice: String, panel: Pair<Int, Int>, refresh: Float): String {
        val (width, height) = SessionDisplay.resolveChoice(panel, choice)
        val hz = if (refresh in 24f..360f) refresh.roundToInt() else 60
        return "${width.coerceIn(320, 4096)}x${height.coerceIn(200, 4096)}@$hz"
    }

    /** Null when the game ended as it should, else what to tell the player. */
    private fun follow(context: Context, installed: BlackLaunch.Installed, game: Game, build: ExternalBlack.Build,
                       account: SteamLogin.Account?, env: Map<String, String>, moreArgs: String): String? {
        fun stop(text: Int, vararg args: Any): Nothing = throw Stopped(context.getString(text, *args))
        fun step(text: Int?, percent: Int = -1) { game.step = text?.let(context::getString); game.percent = percent }
        var shared: SharedFilesServer? = null
        var steam: SteamHost? = null
        /** The program and arguments of one of Steam's own games, and what has to be installed first. */
        fun steamProgram(): Pair<String, String> {
            if (SharedGames.holds(context, game.name)) shared = try {
                SharedFilesServer(context)
            } catch (e: Exception) {
                Log.e(TAG, "DroidDeck's files cannot be read", e)
                stop(R.string.shared_games_unavailable)
            }
            try {
                SteamRuntime.install(context, { game.quitting }) { step(R.string.black_step_client, it) }
            } catch (e: IOException) {
                Log.e(TAG, "Valve's client is missing", e)
                stop(R.string.black_client_failed)
            }
            step(R.string.game_load_opening)
            val options = try {
                SteamLaunch.options(context, installed.app, installed.build)
            } catch (e: IOException) {
                stop(R.string.black_no_launch, e.message.orEmpty())
            }
            return try {
                BlackLaunch.program(installed, options)
            } catch (e: IOException) {
                stop(R.string.black_no_program, e.message.orEmpty())
            }
        }
        fun signedIn(failure: SteamHost.Failure?) {
            if (failure == null || game.quitting) return
            Log.w(TAG, "no Steam: $failure")
            if (failure.signInAgain && !game.alone) refused(context, game.appId)
            when {
                failure.signInAgain -> stop(R.string.black_sign_in_again)
                failure.noConnection -> stop(R.string.black_no_connection)
                else -> stop(R.string.black_steam_failed, failure.toString())
            }
        }
        try {
            if (GamePack.packed(installed.folder)) try {
                GamePack.unpack(installed.folder, installed.build, { game.quitting }) { step(R.string.black_step_unpack, it) }
            } catch (e: GamePack.NoSpace) {
                stop(R.string.storage_unpack_no_space, StorageState.format(e.needed))
            } catch (e: InterruptedIOException) {
                return null
            }
            val (exe, args) = installed.own ?: steamProgram()
            fun open(waits: Boolean): Process {
                step(null)
                game.stage = Stage.STARTING
                if (!game.ready.await(SCREEN_SECONDS, TimeUnit.SECONDS)) stop(R.string.black_no_screen)
                val process = start(context, installed, game, build.binary, exe, "$args $moreArgs".trim(),
                    if (waits) env + (EARLY to "steam,saves") else env, if (waits) 0 else steam?.pid, VisualCRuntime.folder(context), shared)
                if (!waits) runCatching { process.outputStream.close() }
                if (!game.follow(process)) process.destroy()
                QuickLaunch.started(game)
                return process
            }
            var early: Early? = null
            if (account != null) {
                val host = SteamWarm.take(context, installed.app, game.alone) ?: SteamHost.start(context,
                    SteamLogin.lines(context) ?: stop(R.string.black_sign_in_first), account.id, installed.app, game.alone)
                steam = host
                if (!game.follow(host)) return null
                // Both take seconds and wait for Steam's servers. A Black that can loads the game meanwhile.
                val known = if (!game.alone && DeviceConditions.hasNetwork(context) && Patches.missing(build.binary, setOf(EARLY)).isEmpty()) {
                    game.held = true
                    early = Early(open(true), host)
                    CloudSave.ask(context, installed, account.id)
                } else null
                if (!game.alone && (known == null || !CloudSave.unchanged(known))) {
                    // It has not written anything, so it can start again with the right save.
                    early?.discard()
                    early = null
                    game.held = false
                    step(R.string.black_step_cloud)
                    if (!CloudSave.bring(context, installed, account.id, game, known)) {
                        QuickLaunch.refused(game.appId, if (game.signInRequested) "Steam sign-in requested" else "Cloud sync cancelled")
                        return null
                    }
                }
                SteamEngine.handOver()
                if (early == null) {
                    step(R.string.game_load_opening)
                    signedIn(host.await())
                    if (game.quitting) return null
                }
                early?.tell("saves")
                game.held = false
            }
            val process = early?.process ?: open(false)
            game.played = true
            Library.recordPlayed(context, game.appId)
            val code = process.waitFor()
            game.go()
            signedIn(early?.failure)
            val said = if (code == 0) "" else BlackLaunch.reason(game.log)
            Log.i(TAG, "app ${game.appId}: exit $code $said")
            QuickLaunch.ended(game, code, said)
            return game.failure(code, said)?.ifEmpty { context.getString(R.string.black_exit_code, code) }
        } finally {
            steam?.close()
            if (account != null) SteamEngine.takeBack()
            shared?.close()
        }
    }

    private fun start(context: Context, installed: BlackLaunch.Installed, game: Game, black: File, exe: String, args: String,
                      extra: Map<String, String>, steamPid: Int?, crt: File?, shared: SharedFilesServer?): Process {
        for (folder in listOf(SteamFiles.saves(context, installed.app), SteamFiles.shaders(context), SteamFiles.userFolder(context, installed.app)))
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("could not create $folder")
        for (name in SteamFiles.WINDOWS_FOLDERS) SteamFiles.anyCase(SteamFiles.userFolder(context, installed.app), name).mkdirs()
        FileOutputStream(game.log).use { it.write("steamroid patches: ${game.patches.joinToString(" ").ifEmpty { "none" }}\nsteamroid display: ${game.displayMode}\n".toByteArray()) }
        val switches = BlackLaunch.environment(context, installed, exe, args, mapOf("BLACK_DISPLAY_MODE" to game.displayMode) + extra, steamPid, crt)
        return BlackLaunch.process(context, black, installed.folder, exe, switches, shared)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(game.log)).start()
    }

    /** A game that loads while its Steam signs in and the cloud answers; src/win/waits.rs in Black says how it learns of each. */
    private class Early(val process: Process, private val host: SteamHost) {
        @Volatile var failure: SteamHost.Failure? = null
            private set

        init {
            Thread({
                failure = host.await()
                if (failure == null) tell("steam ${host.pid}") else process.destroyForcibly()
            }, "black-sign-in").apply { isDaemon = true; start() }
        }

        @Synchronized fun tell(line: String) {
            runCatching { process.outputStream.write("$line\n".toByteArray()); process.outputStream.flush() }
        }

        /** Ends it before it changes anything of the player. */
        fun discard() {
            process.destroyForcibly().waitFor()
        }
    }
}
