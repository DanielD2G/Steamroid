package com.droiddeck.launcher.session

import android.content.Context
import com.droiddeck.launcher.hud.DroidDeckHudConfig

/** What brings a picture smaller than the screen to its size. The order is the one libscreen.so takes. */
enum class PictureScaler(val id: String, val label: String?) {
    ANDROID("android", null), FSR1("fsr1", "FSR 1"), GSR("gsr", "GSR");

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
}

/** What makes a picture between every two of the game's. The order is the one libscreen.so takes. */
enum class FrameEngine(val id: String, val label: String?) {
    OFF("off", null), ADRENO("adreno", "Adreno ×2"), ZEROFG("zerofg", "ZeroFG ×2");

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
}

/** What the player set for one game, or for every game when [game] is null. A value nobody set is null. */
class GameSettings(context: Context, private val game: String?) {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("session", Context.MODE_PRIVATE)

    private fun key(name: String) = if (game == null) "$name.all" else "$name.game.$game"

    /** The size of the game's screen, as [SessionDisplay] names it. */
    var resolution: String?
        get() = if (game == null) SessionPrefs.resolutionChoice(context) else prefs.getString(key(RESOLUTION), null)?.takeIf(SessionDisplay::valid)
        set(value) = when {
            value != null && !SessionDisplay.valid(value) -> throw IllegalArgumentException("Invalid resolution")
            game == null -> SessionPrefs.setResolutionChoice(context, value ?: SessionDisplay.MATCH_SCREEN)
            else -> put(RESOLUTION, value)
        }

    /** Frames per second; 0 for no limit. */
    var limit: Int?
        get() = key(LIMIT).let { if (prefs.contains(it)) prefs.getInt(it, 0) else null }
        set(value) = put(LIMIT, value)

    /** Whether Black spaces the frames evenly. */
    var even: Boolean?
        get() = key(EVEN).let { if (prefs.contains(it)) prefs.getBoolean(it, true) else null }
        set(value) = put(EVEN, value)

    /** How much smaller than the screen [scaler] has the game drawn: a scale, or [AUTO] for the game's resolution. */
    var multiplier: String?
        get() {
            val saved = prefs.getString(key(MULTIPLIER), null)
            if (saved == INHERIT) return null
            if (saved == AUTO || saved != null && SessionDisplay.scale(saved) != null) return saved
            return resolution?.takeIf { it != SessionDisplay.MATCH_SCREEN }?.let { if (SessionDisplay.scale(it) != null) it else AUTO }
        }
        set(value) {
            require(value == null || value == AUTO || SessionDisplay.scale(value) != null)
            put(MULTIPLIER, if (value == null && game != null && resolution != null) INHERIT else value)
        }

    var scaler: PictureScaler?
        get() = PictureScaler.of(prefs.getString(key(SCALER), null))
        set(value) = put(SCALER, value?.id)

    /** How much [scaler] sharpens, from 0 to 100. */
    var sharpness: Int?
        get() = key(SHARPNESS).let { if (prefs.contains(it)) prefs.getInt(it, SHARPNESS_DEFAULT).coerceIn(0, 100) else null }
        set(value) = put(SHARPNESS, value)

    var frames: FrameEngine?
        get() = FrameEngine.of(prefs.getString(key(FRAMES), null))
        set(value) = put(FRAMES, value?.id)

    /** Whether GSR 2 does the work of the upscaler the game has. */
    var replacesUpscaler: Boolean?
        get() = key(UPSCALER).let { if (prefs.contains(it)) prefs.getBoolean(it, false) else null }
        set(value) = put(UPSCALER, value)

    /** The performance overlay: [OVERLAY_OFF], or the token of one of its sizes. */
    var overlay: String?
        get() = if (game != null) prefs.getString(key(OVERLAY), null)
            else if (SessionPrefs.hudEnabled(context)) DroidDeckHudConfig.load(context)["hudSize"] else OVERLAY_OFF
        set(value) {
            if (game != null) return put(OVERLAY, value)
            SessionPrefs.setHudEnabled(context, value != null && value != OVERLAY_OFF)
            if (value != null && value != OVERLAY_OFF) DroidDeckHudConfig.set(context, "hudSize", value)
        }

    /** Added to the program's arguments. */
    var arguments: String?
        get() = prefs.getString(key(ARGUMENTS), null)
        set(value) = put(ARGUMENTS, value?.filterNot(Char::isISOControl)?.trim()?.take(MAX_ARGUMENTS)?.ifEmpty { null })

    fun clear() = prefs.edit().apply { for (name in NAMES) remove(key(name)) }.apply()

    private fun put(name: String, value: Any?) = prefs.edit().apply {
        when (value) {
            null -> remove(key(name))
            is Int -> putInt(key(name), value)
            is Boolean -> putBoolean(key(name), value)
            else -> putString(key(name), value as String)
        }
    }.apply()

    companion object {
        const val OVERLAY_OFF = "off"
        const val MAX_ARGUMENTS = 1024
        const val SHARPNESS_DEFAULT = 50
        private const val RESOLUTION = "displayResolution"
        private const val LIMIT = "fpsLimit"
        private const val EVEN = "evenFrames"
        private const val INHERIT = "inherit"
        const val AUTO = "auto"
        private const val QUALITY_DEFAULT = 1.5f
        private const val MULTIPLIER = "pictureMultiplier"
        private const val SCALER = "pictureScaler"
        private const val SHARPNESS = "pictureSharpness"
        private const val FRAMES = "frameEngine"
        private const val UPSCALER = "replacesUpscaler"
        private const val OVERLAY = "hudLevel"
        private const val ARGUMENTS = "gameArguments"
        private val NAMES = listOf(RESOLUTION, LIMIT, EVEN, SCALER, MULTIPLIER, SHARPNESS, FRAMES, UPSCALER, OVERLAY, ARGUMENTS)
        internal val PREFIXES = NAMES.map { "$it." }

        fun resolution(context: Context, game: String): String {
            val own = GameSettings(context, game)
            val general = GameSettings(context, null)
            return renderChoice(own.resolution ?: general.resolution, own.scaler ?: general.scaler, own.multiplier ?: general.multiplier)
        }

        /** The size a game draws at: its own resolution, or a smaller one while a scaler brings it up to the screen's. */
        fun renderChoice(resolution: String?, scaler: PictureScaler?, multiplier: String?): String {
            val own = resolution ?: SessionDisplay.MATCH_SCREEN
            if (scaler == null || scaler == PictureScaler.ANDROID) return own
            return quality(resolution, multiplier).takeIf { it != AUTO } ?: own
        }

        /** What a scaler starts from: a scale of the screen, or [AUTO] for the game's resolution, which has to be smaller than the screen. */
        fun quality(resolution: String?, multiplier: String?): String = when {
            multiplier != null && SessionDisplay.scale(multiplier) != null -> multiplier
            resolution == null || resolution == SessionDisplay.MATCH_SCREEN -> SessionDisplay.scaled(QUALITY_DEFAULT)
            else -> AUTO
        }
        fun quality(context: Context, game: String): String {
            val own = GameSettings(context, game)
            val general = GameSettings(context, null)
            return quality(own.resolution ?: general.resolution, own.multiplier ?: general.multiplier)
        }

        /** Scales used to be saved as the resolution, so turning the scaler off left the game drawing small. */
        fun separateScales(context: Context) {
            val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)
            val general = GameSettings(context, null)
            val games = prefs.all.keys.filter { it.startsWith("$RESOLUTION.game.") }.map { GameSettings(context, it.removePrefix("$RESOLUTION.game.")) }
            for (settings in games + general) {
                val scale = settings.resolution?.takeIf { SessionDisplay.scale(it) != null } ?: continue
                if ((settings.scaler ?: general.scaler ?: PictureScaler.ANDROID) == PictureScaler.ANDROID) continue
                val chosen = settings.multiplier ?: scale
                settings.resolution = null
                settings.multiplier = chosen
            }
        }
        fun limit(context: Context, game: String): Int = GameSettings(context, game).limit ?: GameSettings(context, null).limit ?: 0
        fun even(context: Context, game: String): Boolean = GameSettings(context, game).even ?: GameSettings(context, null).even ?: true
        fun scaler(context: Context, game: String): PictureScaler = GameSettings(context, game).scaler ?: GameSettings(context, null).scaler ?: PictureScaler.ANDROID
        fun sharpness(context: Context, game: String): Int = GameSettings(context, game).sharpness ?: GameSettings(context, null).sharpness ?: SHARPNESS_DEFAULT
        fun frames(context: Context, game: String): FrameEngine = GameSettings(context, game).frames ?: GameSettings(context, null).frames ?: FrameEngine.OFF
        fun replacesUpscaler(context: Context, game: String): Boolean = GameSettings(context, game).replacesUpscaler ?: GameSettings(context, null).replacesUpscaler ?: false
        fun overlay(context: Context, game: String): String = GameSettings(context, game).overlay ?: GameSettings(context, null).overlay ?: OVERLAY_OFF
    }
}
