package com.droiddeck.launcher.hud

import android.os.SystemClock
import java.io.File

/** The share of time each core was busy between two reads: from /proc/stat, or from the cores' idle times where Android hides it. */
internal class CpuLoad(
    private val cpus: File = File("/sys/devices/system/cpu"),
    private val stat: File = File("/proc/stat"),
    private val nowUs: () -> Long = { SystemClock.elapsedRealtimeNanos() / 1000 },
) {
    class Load(val percent: Int, val perCore: IntArray)

    /** Busy time and all time of a core so far. */
    private class Core(val busy: Long, val total: Long)

    private var last: Map<Int, Core> = emptyMap()

    /** The next read starts over; the time in between counts for nothing. */
    fun pause() { last = emptyMap() }

    fun read(): Load? {
        val now = fromStat() ?: fromIdle()
        val before = last
        last = now
        if (now.isEmpty() || before.isEmpty()) return null
        var busy = 0L
        var total = 0L
        val cores = IntArray(now.keys.max() + 1) { core ->
            val a = before[core]
            val b = now[core]
            val time = if (a != null && b != null) b.total - a.total else 0L
            if (time <= 0L) return@IntArray 0
            val used = (b!!.busy - a!!.busy).coerceIn(0L, time)
            busy += used
            total += time
            (used * 100 / time).toInt()
        }
        return if (total > 0L) Load((busy * 100 / total).toInt(), cores) else null
    }

    private fun fromStat(): Map<Int, Core>? = runCatching {
        stat.useLines { lines ->
            lines.takeWhile { it.startsWith("cpu") }.mapNotNull { line ->
                val words = line.split(' ').filter { it.isNotEmpty() }
                val core = words[0].drop(3).toIntOrNull() ?: return@mapNotNull null
                // user nice system idle iowait irq softirq steal; the guests' time is already in user and nice.
                val times = words.subList(1, minOf(words.size, 9)).map { it.toLong() }
                val total = times.sum()
                core to Core(total - times[3] - times[4], total)
            }.toMap()
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun fromIdle(): Map<Int, Core> = buildMap {
        for (core in 0 until Runtime.getRuntime().availableProcessors()) {
            val states = File(cpus, "cpu$core/cpuidle").listFiles { f -> f.name.startsWith("state") } ?: continue
            val idle = states.map { state -> runCatching { File(state, "time").readText().trim().toLong() }.getOrNull() ?: return@buildMap }
            if (idle.isEmpty()) continue
            val now = nowUs()
            put(core, Core(now - idle.sum(), now))
        }
    }
}
