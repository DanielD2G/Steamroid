package com.droiddeck.launcher.black

import android.view.Display
import com.droiddeck.launcher.hud.FrameStats
import com.droiddeck.launcher.hud.GameFrameSource
import com.droiddeck.launcher.hud.GamePicture
import com.droiddeck.launcher.session.FrameEngine
import com.droiddeck.launcher.session.PerfMode
import com.droiddeck.launcher.session.PictureScaler

/** The frames of a Black game that Android latched, for the HUD. */
internal class BlackFrames(private val screen: Screen, private val clock: () -> Long = System::nanoTime) : GameFrameSource {
    /** Black's display library; an external Black can bring one without [pace] and [latches]. */
    interface Screen {
        /** Limits the game to [fps] (0 for no limit), live; false when the library cannot. */
        fun pace(fps: Int, even: Boolean): Boolean
        /** Latch times from frame [since] on, and the count so far; -1 when the library only counts. */
        fun latches(since: Int, times: LongArray): Int
        fun count(): Int
        /** Scales and adds pictures, live; false when the library cannot. */
        fun picture(scaler: PictureScaler, sharpness: Int, frames: FrameEngine): Boolean = false
        /** What libscreen.so's outputInfo fills in; false before the first frame, or when it cannot tell. */
        fun pictureInfo(into: LongArray): Boolean = false
        /** Puts GSR 2 in the place of the game's own upscaler, live; false when the library cannot. */
        fun replaceUpscaler(on: Boolean): Boolean = false
        /** What libscreen.so's gameScaler fills in; false while the game uses no upscaler that Black knows. */
        fun upscalerInfo(into: IntArray): Boolean = false
    }

    override val engine = "BLACK"
    private val times = LongArray(256)
    private var seen = 0
    private var last = 0L
    private var looked = Long.MIN_VALUE

    override val picture: GamePicture?
        get() = LongArray(INFO).takeIf(screen::pictureInfo)?.let { info ->
            fun size(at: Int) = info[at].toInt() to info[at + 1].toInt()
            GamePicture(size(0), size(2), PictureScaler.entries[info[4].toInt()], GamePicture.Frames.entries[info[5].toInt()], info[6].toInt(), info[7], info[8])
        }

    val upscaler: GameUpscaler?
        get() = IntArray(UPSCALER).takeIf(screen::upscalerInfo)?.let(GameUpscaler::of)

    override fun poll(stats: FrameStats): Boolean {
        val now = clock()
        val timed = screen.latches(seen, times)
        val count = if (timed >= 0) timed else screen.count()
        val fresh = count - seen
        // Nothing looks while the HUD is hidden; that gap is not a frame.
        val resumed = looked == Long.MIN_VALUE || now - looked > GAP_NS
        looked = now
        if (resumed) {
            seen = count
            last = now
            return false
        }
        if (fresh <= 0) return false
        val kept = minOf(fresh, times.size)
        // Without latch times the frames since the last look are taken as evenly spread.
        if (timed < 0) for (i in 0 until kept) times[i] = last + (now - last) * (fresh - kept + i + 1) / fresh
        for (i in 0 until kept) {
            if (times[i] > last) stats.add(times[i] - last, times[i])
            last = times[i]
        }
        seen = count
        return true
    }

    private companion object {
        const val GAP_NS = 500_000_000L
        const val INFO = 9
        const val UPSCALER = 6
    }
}

/** The upscaler that a game uses by itself, from [drawn] to [shown], and what Black does with it. */
internal data class GameUpscaler(val library: Library, val state: State, val drawn: Pair<Int, Int>, val shown: Pair<Int, Int>) {
    /** The order is the one Black sends, from 1. */
    enum class Library(val label: String) { XESS("XeSS"), FSR("FSR") }

    /** The order is the one Black sends. The last two leave the game's own at work. */
    enum class State { OWN, REPLACED, NO_DEPTH, UNSUPPORTED }

    val replaceable get() = state == State.OWN || state == State.REPLACED

    companion object {
        /** Null for what a newer Black may send. */
        fun of(info: IntArray): GameUpscaler? {
            val library = Library.entries.getOrNull(info[0] - 1) ?: return null
            val state = State.entries.getOrNull(info[1]) ?: return null
            return GameUpscaler(library, state, info[2] to info[3], info[4] to info[5])
        }
    }
}

/** Generated pictures per second, over the last second. */
internal class GeneratedRate {
    private val seen = ArrayDeque<Pair<Long, Int>>()

    fun sample(picture: GamePicture?): Int? {
        if (picture?.frames == GamePicture.Frames.ON) return add(System.nanoTime(), picture.generated)
        seen.clear()
        return null
    }

    fun add(now: Long, generated: Int): Int {
        if (seen.lastOrNull()?.let { now - it.first > 2_000_000_000L || generated < it.second } == true) seen.clear()
        seen.addLast(now to generated)
        while (seen.size > 2 && now - seen[1].first >= 1_000_000_000L) seen.removeFirst()
        val (since, before) = seen.first()
        return if (now > since) (((generated - before) * 1_000_000_000L + (now - since) / 2) / (now - since)).toInt() else 0
    }
}

/** The display mode for a game: one the limit divides evenly, or without a limit the one that sustains what Black asked for. With
 *  generated pictures there are two for each frame. */
internal fun blackDisplayMode(modes: Array<Display.Mode>, current: Display.Mode, limit: Int, requested: Int, generate: Boolean = false): Display.Mode =
    PerfMode.selectMode(modes, current, if (generate) 2 * limit else limit, if (generate) 0 else requested) ?: current
