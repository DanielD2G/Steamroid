package com.droiddeck.launcher.session

import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

/** Picks the screen's refresh rate for a game. */
object PerfMode {
    private fun sameResolution(a: Display.Mode, b: Display.Mode): Boolean =
        (a.physicalWidth == b.physicalWidth && a.physicalHeight == b.physicalHeight) ||
            (a.physicalWidth == b.physicalHeight && a.physicalHeight == b.physicalWidth)

    /** Of the modes as large as [current]: one that [fpsLimit] divides evenly, or without a limit the slowest that sustains [requestedRefresh]; else the fastest. */
    internal fun selectMode(modes: Array<Display.Mode>, current: Display.Mode, fpsLimit: Int, requestedRefresh: Int = 0): Display.Mode? {
        val allowed = modes.filter { sameResolution(it, current) }
        val requested = if (fpsLimit > 0 || requestedRefresh <= 0) null else allowed
            .filter { it.refreshRate >= requestedRefresh - 0.5f }.minByOrNull { it.refreshRate }
        return requested
            ?: allowed.filter { cadenceFits(it.refreshRate, fpsLimit) }.maxByOrNull { it.refreshRate }
            ?: allowed.maxByOrNull { it.refreshRate }
    }

    fun cadenceFits(hz: Float, fpsLimit: Int): Boolean {
        if (fpsLimit <= 0) return true
        val ratio = hz / fpsLimit
        return ratio >= 0.98f && abs(ratio - ratio.roundToInt()) < 0.02f
    }
}
