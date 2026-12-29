package com.droiddeck.launcher.black

import androidx.compose.foundation.layout.fillMaxWidth
import com.droiddeck.launcher.ui.rememberStageArt
import com.droiddeck.launcher.ui.StageArt
import com.droiddeck.launcher.ui.DialogChoice
import com.droiddeck.launcher.ui.DeckDialogStage
import com.droiddeck.launcher.ui.DeckColors
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.session.GameLaunch.Stage
import com.droiddeck.launcher.session.LaunchTimes
import com.droiddeck.launcher.ui.DroidDeckTheme
import com.droiddeck.launcher.ui.LoadingOverlay
import kotlinx.coroutines.delay

/** The session's loading screen, kept over a Black game until the game shows something other than black. */
internal class BlackLoading(
    private val activity: ComponentActivity, private val screen: Screen,
    /** The game can be seen and played from now on. */
    private val onShown: Runnable,
    private val onCancel: Runnable, private val onLog: Runnable, private val onBack: Runnable,
) {
    interface Screen {
        /** 1 once the connected game showed something, 0 before, -1 when the display library cannot tell. */
        fun picture(): Int
        fun frames(): Int
    }

    private val handler = Handler(Looper.getMainLooper())
    private val times = LaunchTimes(activity)
    private lateinit var view: ComposeView
    private var game by mutableStateOf<BlackHost.Game?>(null)
    private var stage by mutableStateOf(Stage.STARTING)
    private var since by mutableStateOf(0L)
    private var error by mutableStateOf<String?>(null)
    /** Nothing is composed, so nothing animates, while the game is on screen. */
    private var drawn by mutableStateOf(true)
    private var firstFrames = 0
    private var firstFrameAt = 0L

    /** The game cannot be seen yet, or no more. */
    var covering = true
        private set

    fun attach(root: FrameLayout) {
        view = ComposeView(activity).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
            setContent { DroidDeckTheme { if (drawn) Progress() } }
        }
        root.addView(view)
    }

    fun follow(next: BlackHost.Game) {
        game = next
        error = null
        enter(next.stage)
        // Android may have ended the screen of a game that waited for the player.
        if (next.shownAt == 0L || next.ended) return cover()
        covering = false
        drawn = false
        view.visibility = View.GONE
    }

    /** Steam is signed in and Black starts. */
    private fun entered(next: Stage) {
        if (stage != Stage.OPENING || next == Stage.OPENING) return
        learn(Stage.OPENING)
        enter(next)
    }

    fun connected() {
        handler.removeCallbacks(again)
        if (!covering) return
        entered(Stage.STARTING)
        learn(Stage.STARTING)
        enter(Stage.LOADING)
        firstFrames = screen.frames()
        firstFrameAt = 0L
        handler.removeCallbacks(watch)
        handler.post(watch)
    }

    /** A game may connect again, as when a launcher starts the real one; one that is closing does not. */
    fun disconnected() {
        handler.removeCallbacks(watch)
        if (covering) enter(Stage.STARTING) else handler.postDelayed(again, AGAIN_MS)
    }

    fun failed(reason: String) {
        handler.removeCallbacks(watch)
        handler.removeCallbacks(again)
        error = reason
        cover()
    }

    fun stop() {
        handler.removeCallbacks(watch)
        handler.removeCallbacks(again)
    }

    private val again = Runnable {
        if (game?.ended != false) return@Runnable
        enter(Stage.STARTING)
        cover()
    }

    private val watch = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val picture = screen.picture()
            if (firstFrameAt == 0L && screen.frames() != firstFrames) firstFrameAt = now
            if (game?.held == true || !shows(picture, if (firstFrameAt == 0L) -1 else now - firstFrameAt)) {
                handler.postDelayed(this, POLL_MS)
                return
            }
            if (picture > 0) learn(Stage.LOADING)
            uncover(now)
        }
    }

    private fun enter(next: Stage) {
        stage = next
        since = SystemClock.elapsedRealtime()
    }

    private fun learn(done: Stage) {
        val of = game ?: return
        if (stage == done && of.appId != "0") times.learn(of.appId, done, SystemClock.elapsedRealtime() - since)
    }

    private fun cover() {
        covering = true
        drawn = true
        view.animate().cancel()
        view.alpha = 1f
        view.scaleX = 1f
        view.scaleY = 1f
        view.visibility = View.VISIBLE
        view.requestFocus()
    }

    private fun uncover(now: Long) {
        covering = false
        game?.let { if (it.shownAt == 0L) it.shownAt = now }
        // The picture comes from behind the art, which goes past the player.
        view.animate().alpha(0f).scaleX(1.06f).scaleY(1.06f).setDuration(FADE_MS).withEndAction {
            if (covering) return@withEndAction
            view.visibility = View.GONE
            drawn = false
        }.start()
        onShown.run()
    }

    @Composable
    private fun Progress() {
        val shown = game ?: return
        var percent by remember(shown, stage) { mutableIntStateOf(-1) }
        var hint by remember(shown) { mutableStateOf("") }
        LaunchedEffect(shown, shown.stage) { entered(shown.stage) }
        LaunchedEffect(shown, stage, since) {
            val usual = times.usual(shown.appId, stage)
            while (true) {
                percent = LaunchTimes.percent(SystemClock.elapsedRealtime() - since, usual)
                delay(TICK_MS)
            }
        }
        LaunchedEffect(shown) {
            val hints = hints(shown)
            var i = 0
            while (true) {
                hint = hints[i++ % hints.size]
                delay(HINT_MS)
            }
        }
        val art = rememberStageArt(shown.appId, shown.title)
        shown.question?.let { return QuestionScreen(it, art) }
        BlackLoadingScreen(shown.title, stage, if (stage == Stage.OPENING && shown.percent >= 0) shown.percent else percent, hint, error, shown.step, onCancel::run, onLog::run, onBack::run, art)
    }

    private fun hints(of: BlackHost.Game): List<String> = listOfNotNull(
        of.notice,
        activity.getString(R.string.black_first_start).takeIf { times.usual(of.appId, Stage.LOADING) == 0L },
        activity.getString(if (of.savesKept) R.string.black_saves_kept else R.string.black_saves_none),
        activity.getString(R.string.black_menu_hint),
        activity.getString(R.string.black_external, of.build),
    )

    companion object {
        private const val POLL_MS = 50L
        private const val TICK_MS = 250L
        private const val HINT_MS = 8_000L
        private const val FADE_MS = 520L
        private const val AGAIN_MS = 1_500L
        /** A game that draws nothing but black this long after its first frame is shown as it is. */
        private const val BLACK_MS = 45_000L

        /** [presenting] is the time since the first frame, or negative before it. */
        internal fun shows(picture: Int, presenting: Long): Boolean =
            presenting >= 0 && (picture != 0 || presenting >= BLACK_MS)
    }
}

@Composable
internal fun QuestionScreen(question: BlackHost.Question, art: StageArt? = null) {
    val first = remember(question) { FocusRequester() }
    LaunchedEffect(question) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    DeckDialogStage(art) {
        Text(question.title, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, color = DeckColors.white)
        Text(question.text, fontSize = 15.sp, lineHeight = 22.sp, color = DeckColors.text)
        Column(Modifier.padding(top = 10.dp).fillMaxWidth().testTag("black-question"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            question.answers.forEachIndexed { i, answer -> DialogChoice(answer, if (i == 0) Modifier.focusRequester(first) else Modifier) { question.pick(i) } }
        }
    }
}

@Composable
internal fun BlackLoadingScreen(
    name: String, stage: Stage, percent: Int, hint: String, error: String?, step: String?,
    onCancel: () -> Unit, onLog: () -> Unit, onBack: () -> Unit, art: StageArt? = null,
) = LoadingOverlay(
    title = stringResource(R.string.session_starting_named, name), stage = stage, percent = percent,
    detail = when (stage) {
        Stage.OPENING -> step ?: stringResource(R.string.game_load_opening)
        Stage.STARTING -> stringResource(R.string.game_load_starting)
        Stage.LOADING -> stringResource(R.string.game_load_loading)
    },
    hint = hint, error = error, endedTitle = stringResource(R.string.black_stopped, name),
    onCancel = onCancel, onLog = onLog, onClose = onBack, art = art,
)
