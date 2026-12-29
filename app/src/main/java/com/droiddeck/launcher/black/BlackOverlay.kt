package com.droiddeck.launcher.black

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Deblur
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Speed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.R
import com.droiddeck.launcher.agent.AgentDrawer
import com.droiddeck.launcher.hud.DroidDeckHudHost
import com.droiddeck.launcher.ui.overlayNames
import com.droiddeck.launcher.hud.FrameStats
import com.droiddeck.launcher.hud.GamePicture
import com.droiddeck.launcher.input.PhysicalShortcutRouter
import com.droiddeck.launcher.input.PhysicalShortcuts
import com.droiddeck.launcher.session.FrameEngine
import com.droiddeck.launcher.session.GameSettings
import com.droiddeck.launcher.session.PictureScaler
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.ui.DroidDeckTheme
import com.droiddeck.launcher.ui.QuickAction
import com.droiddeck.launcher.ui.QuickChoice
import com.droiddeck.launcher.ui.QuickHeading
import com.droiddeck.launcher.ui.QuickMenu
import com.droiddeck.launcher.ui.QuickNote
import com.droiddeck.launcher.ui.QuickOption
import com.droiddeck.launcher.ui.QuickSlider
import com.droiddeck.launcher.ui.QuickToggle
import com.droiddeck.launcher.ui.StageArt
import com.droiddeck.launcher.ui.rememberStageArt
import com.droiddeck.launcher.ui.sizes
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** What Steamroid draws over a Black game: the performance overlay, and the panel. */
internal class BlackOverlay(
    private val activity: ComponentActivity, private val screen: BlackFrames.Screen,
    /** The limit settled on another value: the display mode has to follow. */
    private val onLimit: Runnable,
    /** The menu opened or closed. */
    private val onMenu: Runnable,
    private val closeGame: Runnable,
    /** Leaves the game for the library; null when this display library cannot come back to it. */
    private val library: () -> Runnable?,
) : AgentDrawer.Host {
    override fun drawer(open: Boolean?): org.json.JSONObject {
        if (open == true) this.open(false) else if (open == false) close()
        return org.json.JSONObject().put("open", isOpen)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val hud = DroidDeckHudHost(activity, BlackFrames(screen))
    private val shortcuts = PhysicalShortcutRouter()
    private lateinit var menu: ComposeView
    private var game: GameSettings? = null
    private var playing = false
    private var limit by mutableStateOf(0)
    private var even by mutableStateOf(true)
    private var supported by mutableStateOf(true)
    private var overlay by mutableStateOf(GameSettings.OVERLAY_OFF)
    private var scaler = PictureScaler.ANDROID
    private var sharpness by mutableStateOf(GameSettings.SHARPNESS_DEFAULT)
    private var frames by mutableStateOf(FrameEngine.OFF)
    private var scales by mutableStateOf(true)
    private var replaces by mutableStateOf(false)
    private var replacing by mutableStateOf(true)
    private var open by mutableStateOf(false)
    private var controller by mutableStateOf(false)

    val isOpen: Boolean get() = open

    fun attach(root: FrameLayout) {
        hud.onConfigChanged = { overlay = overlay() }
        // The whole screen is the game's touch controls, so a locked HUD never takes a touch.
        hud.passesTouchAt = { _, _ -> true }
        hud.attach(root, root.childCount)
        menu = ComposeView(activity).apply {
            visibility = View.GONE
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
            setContent { DroidDeckTheme { Menu() } }
        }
        root.addView(menu)
    }

    /** Applies what is saved for a game; call it before the game connects to the screen. */
    fun follow(appId: String) {
        game = GameSettings(activity, appId)
        hud.game = appId
        limit = GameSettings.limit(activity, appId)
        even = GameSettings.even(activity, appId)
        supported = screen.pace(limit, even)
        scaler = GameSettings.scaler(activity, appId)
        sharpness = GameSettings.sharpness(activity, appId)
        frames = GameSettings.frames(activity, appId)
        scales = screen.picture(scaler, sharpness, frames)
        replaces = GameSettings.replacesUpscaler(activity, appId)
        replacing = screen.replaceUpscaler(replaces)
    }

    private fun overlay() = hud.game?.let { GameSettings.overlay(activity, it) } ?: GameSettings.OVERLAY_OFF

    fun show(on: Boolean) {
        if (on && !playing) {
            overlay = overlay()
            shortcuts.buttons = PhysicalShortcuts.read(activity)
            hud.refresh()
        } else if (!on) {
            hud.stop()
            close()
        }
        playing = on
        AgentDrawer.game(this, on)
    }

    fun mode(display: Display, requested: Int): Display.Mode =
        blackDisplayMode(display.supportedModes, display.mode, if (supported) limit else 0, requested, frames != FrameEngine.OFF && scales)

    fun open(byController: Boolean) {
        if (!playing || open) return
        controller = byController
        menu.visibility = View.VISIBLE
        menu.requestFocus()
        open = true
        onMenu.run()
    }

    fun close() {
        if (!open) return
        open = false
        onMenu.run()
    }

    /** Takes the keys that open and close the menu: the guide button, and the one the player chose. */
    fun onKey(event: KeyEvent): Boolean {
        // Opened by touch, nothing has the focus: the first press only brings it.
        if (open && !controller && event.keyCode in WAKES) {
            if (event.action == KeyEvent.ACTION_DOWN) controller = true
            return true
        }
        val toggle = { if (open) close() else open(byController = true) }
        val usable = playing && !(open && (event.keyCode == KeyEvent.KEYCODE_BUTTON_A || PhysicalShortcuts.isDrawerNavigationKey(event)))
        if (shortcuts.onKey(event, enabled = usable) { toggle() }) return true
        if (!playing || event.keyCode != KeyEvent.KEYCODE_BUTTON_MODE) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) toggle()
        return true
    }

    private val settled = Runnable { onLimit.run() }

    private fun pick(fps: Int, spaced: Boolean) {
        val limited = fps != limit
        limit = fps
        even = spaced
        screen.pace(fps, spaced)
        if (limited) game?.limit = fps else game?.even = spaced
        if (!limited) return
        // Dragging the slider passes through many limits; each mode switch can blank the screen.
        handler.removeCallbacks(settled)
        handler.postDelayed(settled, SETTLE_MS)
    }

    private fun pick(sharpness: Int, frames: FrameEngine) {
        if (sharpness != this.sharpness) game?.sharpness = sharpness
        val changed = frames != this.frames
        if (changed) game?.frames = frames
        this.sharpness = sharpness
        this.frames = frames
        screen.picture(scaler, sharpness, frames)
        if (changed) onLimit.run()
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Composable
    private fun Menu() {
        val input = LocalInputModeManager.current
        LaunchedEffect(open) {
            if (open) {
                if (controller) input.requestInputMode(InputMode.Keyboard)
            } else {
                delay(CLOSE_MS)
                menu.visibility = View.GONE
            }
        }
        val now = BlackHost.current
        val running by produceState(Running(0, 0, null), open) {
            if (!open) return@produceState
            val stats = FrameStats()
            val frames = BlackFrames(screen)
            val made = GeneratedRate()
            while (true) {
                frames.poll(stats)
                val fps = stats.fps.roundToInt()
                val picture = frames.picture
                value = Running(fps, fps + (made.sample(picture) ?: 0), picture, frames.upscaler)
                delay(LOOK_MS)
            }
        }
        BlackMenu(
            open, now?.title ?: "Black", rememberStageArt(now?.appId.orEmpty(), now?.title.orEmpty()), running,
            limit, even, supported, overlay, if (scales) PictureChoice(sharpness, frames) else null, replaces, controller,
            canReplace = replacing,
            onLimit = { pick(it, even) }, onEven = { pick(limit, it) },
            onOverlay = { game?.overlay = it; overlay = it; hud.refresh() },
            onPicture = { pick(it.sharpness, it.frames) },
            onUpscaler = { game?.replacesUpscaler = it; replaces = it; if (replacing) screen.replaceUpscaler(it) },
            onStop = { close(); closeGame.run() }, onClose = ::close,
            onLibrary = remember(open) { if (SessionPrefs.keepsGame(activity)) library() else null }?.let { { close(); it.run() } },
        )
    }

    private companion object {
        val WAKES = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_A)
        const val SETTLE_MS = 600L
        const val CLOSE_MS = 600L
        const val LOOK_MS = 100L
    }
}

/** What the panel says of the game: its own frames, all the pictures on screen, what is done to them, and the game's own upscaler. */
internal data class Running(val fps: Int, val shown: Int, val picture: GamePicture?, val upscaler: GameUpscaler? = null)

internal data class PictureChoice(val sharpness: Int, val frames: FrameEngine)

@Composable
internal fun BlackMenu(
    open: Boolean, title: String, art: StageArt?, running: Running, limit: Int, even: Boolean, supported: Boolean, overlay: String, choice: PictureChoice?, replaces: Boolean? = null, controller: Boolean = false,
    onLimit: (Int) -> Unit = {}, onEven: (Boolean) -> Unit = {}, onOverlay: (String) -> Unit = {}, onPicture: (PictureChoice) -> Unit = {}, onUpscaler: (Boolean) -> Unit = {}, onStop: () -> Unit = {}, onClose: () -> Unit = {},
    onLibrary: (() -> Unit)? = null, canReplace: Boolean = true,
) = QuickMenu(open, title, art, running.fps, running.shown, controller, onClose, generating = running.picture?.frames == GamePicture.Frames.ON, onStop = onStop) {
    val off = stringResource(R.string.quick_off)
    QuickHeading(stringResource(R.string.quick_this_game))
    QuickSlider(
        "fps-limit", Icons.Filled.Speed, stringResource(R.string.drawer_frame_limit), limit.takeIf { it > 0 } ?: SessionPrefs.FPS_LIMIT_OFF, SessionPrefs.FPS_LIMIT_OFF..SessionPrefs.FPS_LIMIT_MAX, step = 5,
        enabled = supported, format = { if (it <= SessionPrefs.FPS_LIMIT_OFF) off else "$it" },
    ) { onLimit(if (it <= SessionPrefs.FPS_LIMIT_OFF) 0 else it) }
    QuickToggle("even-frames", Icons.Filled.GraphicEq, stringResource(R.string.black_even_frames), even, supported, onEven)
    if (!supported) QuickNote(stringResource(R.string.black_pacing_unavailable))
    QuickChoice("hud-level", Icons.Filled.BarChart, stringResource(R.string.overlay_title),
        overlayNames().map { (value, name) -> QuickOption(value, name) }, overlay, onPick = onOverlay)
    if (onLibrary != null) QuickAction("library", Icons.Filled.GridView, stringResource(R.string.black_open_library), onClick = onLibrary)
    if (choice != null) PictureRows(choice, running.picture, onPicture)
    // Older Black versions can still clear a choice saved with a newer one.
    if (replaces != null && (canReplace || replaces)) UpscalerRows(replaces, canReplace, running.upscaler, onUpscaler)
    QuickHeading(stringResource(R.string.quick_device))
    DeviceRows()
}

private fun about(frames: FrameEngine) = when (frames) {
    FrameEngine.OFF -> null
    FrameEngine.ADRENO -> R.string.picture_frames_adreno
    FrameEngine.ZEROFG -> R.string.picture_frames_zerofg
}

@Composable
private fun PictureRows(choice: PictureChoice, picture: GamePicture?, onChange: (PictureChoice) -> Unit) {
    val off = stringResource(R.string.quick_off)
    QuickHeading(stringResource(R.string.picture_title))
    if (picture != null) QuickNote(sizes(picture.drawn, picture.shown) + picture.scaler.label?.let { " · $it" }.orEmpty())
    QuickNote(stringResource(R.string.picture_scaler_at_launch))
    if (picture != null && picture.scaler != PictureScaler.ANDROID) QuickSlider(
        "picture-sharpness", Icons.Filled.Deblur, stringResource(R.string.picture_sharpness), choice.sharpness, 0..100, step = 10, format = { "$it%" },
    ) { onChange(choice.copy(sharpness = it)) }
    QuickChoice(
        "generated-frames", Icons.Filled.Animation, stringResource(R.string.picture_frames),
        FrameEngine.entries.map { QuickOption(it, it.label ?: off, about(it)?.let { about -> stringResource(about) }) }, choice.frames,
    ) { onChange(choice.copy(frames = it)) }
    if (picture?.frames == GamePicture.Frames.UNSUPPORTED) QuickNote(stringResource(R.string.picture_frames_unsupported))
}

@Composable
private fun UpscalerRows(replaces: Boolean, canReplace: Boolean, upscaler: GameUpscaler?, onChange: (Boolean) -> Unit) {
    QuickHeading(stringResource(R.string.upscaler_title))
    // The preference survives menus and loading screens where the game stops upscaling.
    val enabled = replaces || upscaler?.replaceable == true
    QuickToggle("game-upscaler", Icons.Filled.AutoAwesome, stringResource(R.string.upscaler_replace), replaces, enabled, onChange)
    if (!canReplace) return QuickNote(stringResource(R.string.upscaler_unavailable))
    if (upscaler == null) return QuickNote(stringResource(if (replaces) R.string.upscaler_waiting else R.string.upscaler_none))
    val name = upscaler.library.label
    QuickNote(when (upscaler.state) {
        GameUpscaler.State.OWN -> stringResource(R.string.upscaler_found, name)
        GameUpscaler.State.REPLACED -> stringResource(R.string.upscaler_replaced, name)
        GameUpscaler.State.NO_DEPTH -> stringResource(R.string.upscaler_no_depth, name)
        GameUpscaler.State.UNSUPPORTED -> stringResource(R.string.upscaler_unsupported, name)
    } + " · " + sizes(upscaler.drawn, upscaler.shown))
}

@Composable
private fun DeviceRows() {
    val context = LocalContext.current
    val window = (context as? ComponentActivity)?.window
    var bright by remember {
        val own = window?.attributes?.screenBrightness ?: -1f
        val system = runCatching { android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
        mutableStateOf(((if (own >= 0f) own else system) * 100).toInt().coerceIn(1, 100))
    }
    QuickSlider("brightness", Icons.Filled.BrightnessMedium, stringResource(R.string.quick_brightness), bright, 0..100, 5, format = { "$it%" }) {
        bright = it.coerceAtLeast(1)
        window?.attributes = window?.attributes?.apply { screenBrightness = bright / 100f }
    }
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager } ?: return
    val most = remember { audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) }
    var volume by remember { mutableStateOf(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)) }
    QuickSlider("volume", Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.quick_volume), volume, 0..most, format = { "${it * 100 / most.coerceAtLeast(1)}%" }) {
        volume = it
        runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, it, 0) }
    }
}
