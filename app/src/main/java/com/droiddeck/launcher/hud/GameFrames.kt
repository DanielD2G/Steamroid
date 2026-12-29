package com.droiddeck.launcher.hud

import kotlin.math.roundToInt

internal class FrameStats {
    private val graph = FloatArray(GRAPH_FRAMES)
    private var graphHead = 0
    private var graphFrames = 0L
    private var lastPresentNs = 0L
    private var lastFpsUpdateNs = 0L
    private var framesSinceUpdate = 0

    private val lowsRing = LongArray(LOWS_FRAMES)
    private var lowsHead = 0
    private var lowsSize = 0
    private var cachedLows = Lows.EMPTY
    private var cachedLowsNs = 0L

    private var sessionStartNs = 0L
    private var sessionFrames = 0L

    private val slowTimes = LongArray(SLOW_FRAMES)
    private var slowHead = 0
    private var slowSize = 0

    @Volatile var fps = 0f
        private set

    @Volatile var fpsUpdates = 0L
        private set

    @Volatile var count = 0L
        private set

    @Synchronized
    fun add(frametimeNs: Long, timeNs: Long) {
        if (frametimeNs <= 0L) return
        if (lastPresentNs != 0L) {
            graph[graphHead] = frametimeNs / 1e6f
            graphHead = (graphHead + 1) % GRAPH_FRAMES
            graphFrames++
        }
        val elapsed = timeNs - lastFpsUpdateNs
        if (elapsed >= FPS_PERIOD_NS) {
            fps = (1e9 * framesSinceUpdate / elapsed).toFloat()
            framesSinceUpdate = 0
            lastFpsUpdateNs = timeNs
            fpsUpdates++
        }
        lastPresentNs = timeNs
        framesSinceUpdate++

        if (frametimeNs < PAUSE_NS) {
            lowsRing[lowsHead] = frametimeNs
            lowsHead = (lowsHead + 1) % LOWS_FRAMES
            if (lowsSize < LOWS_FRAMES) lowsSize++
            if (sessionStartNs == 0L) sessionStartNs = timeNs - frametimeNs
            sessionFrames++
            if (frametimeNs > SLOW_NS) {
                slowTimes[slowHead] = timeNs
                slowHead = (slowHead + 1) % SLOW_FRAMES
                if (slowSize < SLOW_FRAMES) slowSize++
            }
        }
        count++
    }

    @Synchronized
    fun reset() {
        graph.fill(0f)
        graphHead = 0
        graphFrames = 0L
        lastPresentNs = 0L
        lastFpsUpdateNs = 0L
        framesSinceUpdate = 0
        lowsHead = 0
        lowsSize = 0
        cachedLows = Lows.EMPTY
        cachedLowsNs = 0L
        sessionStartNs = 0L
        sessionFrames = 0L
        slowHead = 0
        slowSize = 0
        fps = 0f
        count++
    }

    fun frametimeMs(): Float = 1000f / maxOf(fps, 1f)

    @Synchronized
    fun graph(out: FloatArray): Long {
        graph.copyInto(out, startIndex = graphHead)
        graph.copyInto(out, destinationOffset = GRAPH_FRAMES - graphHead, endIndex = graphHead)
        return graphFrames
    }

    @Synchronized
    fun graphMinMs(): Float = graph.min()

    @Synchronized
    fun graphMaxMs(): Float = graph.max()

    @Synchronized
    fun averageFps(): Float {
        if (sessionFrames < 2 || lastPresentNs <= sessionStartNs) return 0f
        return (1e9 * sessionFrames / (lastPresentNs - sessionStartNs)).toFloat()
    }

    @Synchronized
    fun sessionSeconds(nowNs: Long): Float = if (sessionStartNs == 0L) 0f else (nowNs - sessionStartNs) / 1e9f

    @Synchronized
    fun slowFrames(nowNs: Long, windowNs: Long): Int {
        var n = 0
        for (i in 0 until slowSize) {
            if (nowNs - slowTimes[(slowHead - 1 - i + SLOW_FRAMES) % SLOW_FRAMES] > windowNs) break
            n++
        }
        return n
    }

    class Lows(val low1Fps: Float, val low01Fps: Float, val low001Fps: Float) {
        companion object {
            val EMPTY = Lows(0f, 0f, 0f)
        }
    }

    fun lows(nowNs: Long): Lows {
        val copy: LongArray
        synchronized(this) {
            if (cachedLows !== Lows.EMPTY && nowNs - cachedLowsNs < LOWS_RECOMPUTE_NS) return cachedLows
            if (lowsSize < 2) return Lows.EMPTY
            copy = lowsRing.copyOf(lowsSize)
        }
        copy.sort()
        fun at(p: Double): Float {
            val ft = copy[(p * (copy.size - 1)).roundToInt().coerceIn(0, copy.size - 1)]
            return if (ft > 0) (1e9 / ft).toFloat() else 0f
        }
        val result = Lows(at(0.99), at(0.999), at(0.9999))
        synchronized(this) {
            cachedLows = result
            cachedLowsNs = nowNs
        }
        return result
    }

    companion object {
        const val GRAPH_FRAMES = 200
        const val GRAPH_MAX_MS = 50f
        const val FPS_PERIOD_NS = 500_000_000L
        const val LOWS_FRAMES = 8192
        private const val PAUSE_NS = 1_000_000_000L
        const val SLOW_NS = 33_333_334L
        private const val SLOW_FRAMES = 2048
        private const val LOWS_RECOMPUTE_NS = 250_000_000L
    }
}
