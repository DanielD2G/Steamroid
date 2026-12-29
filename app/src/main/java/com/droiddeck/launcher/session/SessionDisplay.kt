package com.droiddeck.launcher.session

import android.content.Context
import android.view.Display
import android.view.WindowManager
import kotlin.math.roundToInt

/** The sizes the player can pick for a game's screen, by the name each is kept under. */
object SessionDisplay {
    const val MATCH_SCREEN = "screen"
    private val PRESET_HEIGHTS = listOf(720, 900, 1080, 1440, 2160)
    /** By how much each side of the screen is divided. */
    val SCALES = listOf(1.3f, 1.5f, 1.7f, 2f, 3f)
    private const val SCALE_MAX = 8f
    private const val SCALED_PREFIX = "follow/"

    fun presetHeight(choice: String): Int? =
        if (choice.endsWith("p")) choice.dropLast(1).toIntOrNull()?.takeIf { it > 0 } else null

    fun scaled(scale: Float): String = SCALED_PREFIX + formatScale(scale)

    fun formatScale(scale: Float): String =
        ((scale * 10).roundToInt() / 10f).let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }

    /** How many times smaller than the screen the game is drawn, when that is what [choice] says. */
    fun scale(choice: String): Float? =
        if (choice.startsWith(SCALED_PREFIX)) parseScale(choice.removePrefix(SCALED_PREFIX)) else null

    /** What the player typed, with a point or a comma; null when it is not more than 1 and at most [SCALE_MAX]. */
    fun parseScale(text: String): Float? =
        text.replace(',', '.').toFloatOrNull()?.let { (it * 10).roundToInt() / 10f }?.takeIf { it > 1f && it <= SCALE_MAX }

    private fun even(value: Int) = value and 1.inv()

    /** The screen lying on its long side. */
    fun screenSize(panel: Pair<Int, Int>): Pair<Int, Int> =
        even(maxOf(panel.first, panel.second)) to even(minOf(panel.first, panel.second))

    private fun custom(choice: String): Pair<Int, Int>? {
        val parts = choice.split('x').map { it.toIntOrNull() }
        return if (parts.size == 2 && parts.all { it != null && it > 0 }) parts[0]!! to parts[1]!! else null
    }

    fun valid(choice: String): Boolean =
        choice == MATCH_SCREEN || presetHeight(choice) != null || scale(choice) != null || custom(choice) != null

    /** The width and height that [choice] means on [panel]; the whole screen when it means nothing. */
    fun resolveChoice(panel: Pair<Int, Int>, choice: String): Pair<Int, Int> {
        val screen = screenSize(panel)
        presetHeight(choice)?.let { return preset(panel, it) }
        scale(choice)?.let { return even((screen.first / it).roundToInt()) to even((screen.second / it).roundToInt()) }
        return custom(choice) ?: screen
    }

    /** How large a game drawn at [size] is shown on [panel]: as much as fits without changing its shape. */
    fun shown(panel: Pair<Int, Int>, size: Pair<Int, Int>): Pair<Int, Int> {
        val screen = screenSize(panel)
        val scale = minOf(screen.first.toFloat() / size.first, screen.second.toFloat() / size.second)
        return (size.first * scale).roundToInt() to (size.second * scale).roundToInt()
    }

    /** [lines] tall, never more than the screen, and at least as wide as 16:9. */
    private fun preset(panel: Pair<Int, Int>, lines: Int): Pair<Int, Int> {
        val width = maxOf(panel.first, panel.second).toFloat()
        val height = minOf(panel.first, panel.second).toFloat().coerceAtLeast(1f)
        val tall = minOf(height, lines.toFloat()).toInt()
        return even((tall * maxOf(width / height, 16f / 9f)).toInt()) to even(tall)
    }

    fun resolutionOptions(panel: Pair<Int, Int>): List<String> =
        PRESET_HEIGHTS.map { "${it * 16 / 9}x$it" }
            .filter {
                val size = resolveChoice(panel, it)
                size != screenSize(panel) && size.first <= screenSize(panel).first && size.second <= screenSize(panel).second
            } + MATCH_SCREEN

    fun panelSize(context: Context): Pair<Int, Int> {
        val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        return panelSize(manager.defaultDisplay)
    }

    fun panelSize(display: Display): Pair<Int, Int> = display.mode.let { screenSize(it.physicalWidth to it.physicalHeight) }
}
