package com.droiddeck.launcher.session

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlin.math.exp

/** The stages of a game's launch, from Play until the game shows something. */
object GameLaunch {
    enum class Stage { OPENING, STARTING, LOADING }
}

/** How long each stage of a game's launch took before, which is all there is to fill a progress bar with. */
class LaunchTimes(context: Context) {
    private val prefs = context.getSharedPreferences("launch_times", Context.MODE_PRIVATE)

    private fun key(gameId: String, stage: GameLaunch.Stage) = "$gameId.${stage.name}"

    /** 0 when the game never got through this stage. */
    fun usual(gameId: String, stage: GameLaunch.Stage): Long = prefs.getLong(key(gameId, stage), 0L)

    fun learn(gameId: String, stage: GameLaunch.Stage, ms: Long) {
        if (ms <= 0) return
        val before = usual(gameId, stage)
        prefs.edit().putLong(key(gameId, stage), if (before == 0L) ms else (before + ms) / 2).apply()
    }

    companion object {
        /** -1 without a time to compare with. A launch slower than usual keeps moving and never reaches the end. */
        fun percent(elapsed: Long, usual: Long): Int {
            if (usual <= 0) return -1
            val part = elapsed.coerceAtLeast(0).toDouble() / usual
            return (if (part <= 0.8) part * 100 else 80 + 19 * (1 - exp((0.8 - part) * 2))).toInt()
        }
    }
}
